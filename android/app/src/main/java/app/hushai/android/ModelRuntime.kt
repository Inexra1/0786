package app.hushai.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Which feature asked for a model slot. A Wi-Fi host pins its slot so local chat cannot swap it out. */
enum class ModelOwner { LOCAL_CHAT, WIFI_HOST }

/** Thrown when a generation could not start within the caller's wait budget. */
class ModelBusyException(message: String) : Exception(message)

/**
 * One tracked resident model slot. [handle] is the native slot id returned by
 * [NativeBridge.loadModel]; slots are the unit the residency policy evicts by.
 */
data class ResidentModel(
    val handle: Int,
    val path: String,
    val catalogId: String?,
    val tier: ModelCatalog.Tier,
    val estimatedMb: Int,
    val pinnedByHost: Boolean,
    val lastUsedTick: Long
)

/**
 * The single owner of every native llama.cpp slot.
 *
 * The native bridge can now hold several slots (one per handle), but this object still owns
 * all of them: [mutex] serializes every load, unload, activation, and generation, so a slot
 * can never be evicted underneath a running generation and two generations never interleave.
 * Which slots may coexist is decided by [ModelResidencyPolicy] before anything is unloaded:
 * at most one HEAVY model, and LIGHT models only while their estimated sizes fit the RAM
 * budget. The ACTIVE slot is the one that generates; loading or reusing a slot activates it.
 *
 * Host pinning is preserved exactly as before this upgrade: while the Wi-Fi host has a
 * pinned slot, local chat cannot load any other model (the policy rejects it), and local
 * Stop can never cancel a host generation.
 */
object ModelRuntime {
    private val bridge = NativeBridge()
    private val mutex = Mutex()

    private val _residentModels = MutableStateFlow<List<ResidentModel>>(emptyList())
    /** All tracked resident slots, oldest-used first. */
    val residentModels: StateFlow<List<ResidentModel>> = _residentModels.asStateFlow()

    private val _resident = MutableStateFlow<String?>(null)
    /** Absolute path of the ACTIVE slot (the one [generate] runs on), or null when none is active. */
    val resident: StateFlow<String?> = _resident.asStateFlow()

    // Guarded by `mutex` for writes during load/generate; reads for pin checks happen under it too.
    private var slots: MutableMap<Int, ResidentModel> = mutableMapOf()
    private var activeHandle: Int? = null
    private var hostPinnedHandle: Int? = null
    private var tick: Long = 0

    @Volatile private var ramBudgetMb: Int = ModelResidencyPolicy.DEFAULT_BUDGET_MB
    /** Identifies which UI/service may cancel the currently executing native generation. */
    @Volatile private var activeGenerationOwner: ModelOwner? = null

    /**
     * Sets the resident-model RAM budget from the device's total RAM. Call once at startup
     * (MainActivity and AiHostService do) before loading large models; until then the
     * conservative [ModelResidencyPolicy.DEFAULT_BUDGET_MB] applies, which already rejects
     * models that cannot fit a 4 GB phone.
     */
    fun configureForDevice(totalDeviceRamMb: Long) {
        ramBudgetMb = ModelResidencyPolicy.budgetForDeviceMb(totalDeviceRamMb)
    }

    /** Current resident-model RAM budget in MB (for UI/diagnostics). */
    fun currentRamBudgetMb(): Int = ramBudgetMb

    /** True only when [path] is the active slot and the native side still reports it loaded. */
    fun isResident(path: String): Boolean =
        activeHandle?.let { handle ->
            slots[handle]?.path == path && bridge.isSlotLoaded(handle)
        } ?: false

    /** True when [path] has a tracked slot (active or not) that the native side still holds. */
    fun isTracked(path: String): Boolean =
        slots.values.any { it.path == path && bridge.isSlotLoaded(it.handle) }

    /** The host-pinned slot's path, or null when the Wi-Fi host is not pinning a model. */
    fun hostPinnedPath(): String? = hostPinnedHandle?.let { slots[it]?.path }

    private fun publish() {
        val ordered = slots.values.sortedBy { it.lastUsedTick }
        _residentModels.value = ordered
        _resident.value = activeHandle?.let { slots[it]?.path }
    }

    private fun touchLocked(handle: Int) {
        val slot = slots[handle] ?: return
        tick++
        slots[handle] = slot.copy(lastUsedTick = tick)
    }

    /**
     * Loads [path] unless a slot for it is already tracked (then it is re-activated and
     * nCtx/nThreads are ignored). Which other slots are evicted first is decided by
     * [ModelResidencyPolicy.planLoad]; a policy rejection is returned as a failure with the
     * reason, and a native load failure after evictions is reported the same way (evicted
     * models stay evicted — reload them from the model picker, exactly as a failed load
     * behaved when the native layer freed the previous model first).
     *
     * [catalog] overrides path-based catalog lookup; when null the entry is resolved from
     * the file name, and unknown (sideloaded) files are treated as LIGHT models sized by
     * their on-disk length rounded up.
     */
    suspend fun load(
        path: String,
        nCtx: Int,
        nThreads: Int,
        owner: ModelOwner,
        catalog: ModelCatalog.Entry? = null
    ): Result<Unit> =
        mutex.withLock {
            val entry = catalog ?: ModelCatalog.byPath(path)
            val tier = entry?.tier ?: ModelCatalog.Tier.LIGHT
            val estimatedMb = entry?.estimatedMb ?: defaultEstimateMb(path)

            // Drop tracked slots the native side no longer holds (e.g. after a failed
            // native load partly freed state) so the policy never plans around ghosts.
            val deadHandles = slots.values.filter { !bridge.isSlotLoaded(it.handle) }.map { it.handle }
            // The just-checked slot for `path` itself is re-validated below; other dead
            // slots are forgotten before planning. A dead slot for `path` falls through
            // to a fresh load.
            val existing = slots.values.firstOrNull { it.path == path }
            if (existing != null && existing.handle !in deadHandles) {
                // Re-activating a tracked slot is still a load for pinning purposes:
                // local chat must not switch the active slot away from the host's
                // pinned model, even when its own slot is already resident.
                if (owner == ModelOwner.LOCAL_CHAT && hostPinnedHandle != null && hostPinnedHandle != existing.handle) {
                    return@withLock Result.failure(
                        IllegalStateException("The Wi-Fi host is serving a different model. Stop hosting before switching models.")
                    )
                }
                if (!bridge.activateModel(existing.handle)) {
                    return@withLock Result.failure(
                        IllegalStateException("The model could not be activated. It may need more free RAM.")
                    )
                }
                if (owner == ModelOwner.WIFI_HOST) pinLocked(existing.handle)
                activeHandle = existing.handle
                touchLocked(existing.handle)
                publish()
                return@withLock Result.success(Unit)
            }
            deadHandles.forEach { handle ->
                if (handle == activeHandle) activeHandle = null
                if (handle == hostPinnedHandle) hostPinnedHandle = null
                slots.remove(handle)
            }

            val plan = ModelResidencyPolicy.planLoad(
                incomingTier = tier,
                incomingMb = estimatedMb,
                incomingPath = path,
                resident = slots.values.map { slot ->
                    ModelResidencyPolicy.Slot(
                        handle = slot.handle,
                        path = slot.path,
                        tier = slot.tier,
                        estimatedMb = slot.estimatedMb,
                        pinnedByHost = slot.handle == hostPinnedHandle,
                        lastUsedTick = slot.lastUsedTick
                    )
                },
                ramBudgetMb = ramBudgetMb,
                incomingIsHost = owner == ModelOwner.WIFI_HOST
            )
            if (!plan.ok) {
                publish()
                return@withLock Result.failure(IllegalStateException(plan.rejection))
            }

            // Evict exactly what the policy planned (LRU-first), nothing else.
            for (handle in plan.evictHandles) {
                bridge.releaseModel(handle)
                if (handle == activeHandle) activeHandle = null
                if (handle == hostPinnedHandle) hostPinnedHandle = null
                slots.remove(handle)
            }

            val handle = withContext(Dispatchers.IO) { bridge.loadModel(path, nCtx, nThreads) }
            if (handle == 0) {
                publish()
                return@withLock Result.failure(
                    IllegalStateException("The model could not be loaded. It may need more free RAM, or the file may be damaged.")
                )
            }
            tick++
            slots[handle] = ResidentModel(
                handle = handle,
                path = path,
                catalogId = entry?.id,
                tier = tier,
                estimatedMb = estimatedMb,
                pinnedByHost = false,
                lastUsedTick = tick
            )
            activeHandle = handle
            if (owner == ModelOwner.WIFI_HOST) pinLocked(handle)
            publish()
            Result.success(Unit)
        }

    private fun pinLocked(handle: Int) {
        // Transfer the pin: only one slot is host-pinned at a time.
        val previous = hostPinnedHandle
        if (previous != null && previous != handle) {
            slots[previous]?.let { slots[previous] = it.copy(pinnedByHost = false) }
        }
        hostPinnedHandle = handle
        slots[handle]?.let { slots[handle] = it.copy(pinnedByHost = true) }
    }

    private fun defaultEstimateMb(path: String): Int {
        val fileMb = runCatching { File(path).length() / (1024L * 1024L) }.getOrDefault(0L)
        // On-disk size plus a conservative resident overhead allowance (~35%, min 256 MB).
        val withOverhead = (fileMb * 1.35).toInt()
        return maxOf(256, withOverhead)
    }

    /** Releases the host-pinned slot if the Wi-Fi host pinned one. Other slots are kept. */
    suspend fun releaseHostModel() {
        mutex.withLock {
            val handle = hostPinnedHandle ?: return@withLock
            bridge.releaseModel(handle)
            slots.remove(handle)
            if (activeHandle == handle) activeHandle = null
            hostPinnedHandle = null
            publish()
        }
    }

    /** Releases every tracked slot. Used on shutdown paths that own the whole runtime. */
    suspend fun releaseAllModels() {
        mutex.withLock {
            slots.keys.toList().forEach { bridge.releaseModel(it) }
            slots.clear()
            activeHandle = null
            hostPinnedHandle = null
            publish()
        }
    }

    /**
     * Runs one generation on the active slot and returns the raw text. [maxWaitMs] null means
     * wait as long as needed (local chat); a value makes the caller give up with
     * [ModelBusyException] (Wi-Fi host). The active slot is touched so the policy's LRU
     * order reflects real use.
     */
    suspend fun generate(
        formattedPrompt: String,
        maxTokens: Int,
        maxWaitMs: Long? = null,
        owner: ModelOwner = ModelOwner.LOCAL_CHAT,
        onToken: ((String) -> Unit)? = null
    ): String {
        val acquired = if (maxWaitMs == null) {
            mutex.lock()
            true
        } else {
            withTimeoutOrNull(maxWaitMs) { mutex.lock(); true } == true
        }
        if (!acquired) throw ModelBusyException("The AI model is busy with another request. Try again in a moment.")
        try {
            val handle = activeHandle
            if (handle == null || !bridge.isSlotLoaded(handle)) throw IllegalStateException("No model is loaded.")
            touchLocked(handle)
            publish()
            activeGenerationOwner = owner
            bridge.tokenCallback = onToken
            val raw = withContext(Dispatchers.IO) { bridge.generate(formattedPrompt, maxTokens) }
            // The native layer reports failures as "[Error: ...]" text instead of throwing.
            if (raw.startsWith("[Error:")) throw IllegalStateException(raw.removePrefix("[").removeSuffix("]"))
            return raw
        } finally {
            bridge.tokenCallback = null
            activeGenerationOwner = null
            mutex.unlock()
        }
    }

    /** Cancels only a generation owned by the caller; local UI Stop cannot cancel a Wi-Fi request. */
    fun stopGeneration(owner: ModelOwner = ModelOwner.LOCAL_CHAT) {
        if (activeGenerationOwner == owner) bridge.stopGeneration()
    }
}
