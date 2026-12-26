package app.hushai.android

/**
 * Pure RAM-aware residency policy for [ModelRuntime]'s model slots.
 *
 * Rules (all evaluated before any native load/unload happens):
 *  - At most one HEAVY model is resident at a time. Loading a HEAVY model evicts every
 *    other resident model first.
 *  - Loading a LIGHT model evicts any resident HEAVY model, then evicts least-recently-used
 *    LIGHT models until `sum(residentMb) + incomingMb <= ramBudgetMb` and the LIGHT slot
 *    limit hold.
 *  - A model that by itself exceeds the RAM budget is rejected outright instead of
 *    thrashing evictions and then OOMing in the native loader.
 *  - A slot pinned by the Wi-Fi host is never an eviction candidate for local chat.
 *    Only a new Wi-Fi-host load may replace a pinned slot (the host is taking over);
 *    local chat loading anything else while the host is pinned is rejected.
 *
 * This file has no Android dependencies so the policy is unit-testable on the JVM.
 */
object ModelResidencyPolicy {

    /** Maximum number of simultaneously tracked LIGHT slots. */
    const val MAX_LIGHT_SLOTS = 2

    /** Fraction of total device RAM the resident-model budget may occupy. */
    const val BUDGET_FRACTION = 0.50

    const val MIN_BUDGET_MB = 768
    const val MAX_BUDGET_MB = 3072

    /**
     * Conservative budget before the device is measured (e.g. very early startup).
     * Fits Swift (700 MB) and Smart (1600 MB) alone, rejects Genius (2900 MB) —
     * Genius also requires a 6 GB+ device, which raises the budget via [budgetForDeviceMb].
     */
    const val DEFAULT_BUDGET_MB = 1800

    /** Residency budget for a device with [totalRamMb] of RAM. */
    fun budgetForDeviceMb(totalRamMb: Long): Int {
        if (totalRamMb <= 0) return DEFAULT_BUDGET_MB
        return (totalRamMb * BUDGET_FRACTION).toInt().coerceIn(MIN_BUDGET_MB, MAX_BUDGET_MB)
    }

    /** One tracked resident slot, as the policy needs to see it. [lastUsedTick] grows monotonically. */
    data class Slot(
        val handle: Int,
        val path: String,
        val tier: ModelCatalog.Tier,
        val estimatedMb: Int,
        val pinnedByHost: Boolean,
        val lastUsedTick: Long
    )

    /**
     * Outcome of planning a load.
     * @param evictHandles Handles to unload (oldest-first) before loading the incoming model.
     * @param rejection Human-readable reason when the load must not happen; null on success.
     */
    data class Plan(
        val evictHandles: List<Int>,
        val rejection: String?
    ) {
        val ok: Boolean get() = rejection == null
    }

    /**
     * @param incomingTier Residency tier of the model being loaded.
     * @param incomingMb Estimated resident MB of the incoming model.
     * @param incomingPath Absolute path of the incoming model (already-resident check).
     * @param resident Currently tracked slots (any order).
     * @param ramBudgetMb Budget from [budgetForDeviceMb], or a configured override.
     * @param incomingIsHost True when the Wi-Fi host is asking to load.
     */
    fun planLoad(
        incomingTier: ModelCatalog.Tier,
        incomingMb: Int,
        incomingPath: String,
        resident: List<Slot>,
        ramBudgetMb: Int,
        incomingIsHost: Boolean
    ): Plan {
        val pinned = resident.filter { it.pinnedByHost }

        // Already resident: no eviction, no load. ModelRuntime just re-activates/touches
        // it — unless re-activating it would switch the active slot away from a pinned
        // host model, which local chat may never do.
        if (resident.any { it.path == incomingPath }) {
            if (!incomingIsHost && pinned.any { it.path != incomingPath }) {
                return Plan(
                    emptyList(),
                    "The Wi-Fi host is serving a model on this phone. Stop hosting before switching or loading another model here."
                )
            }
            return Plan(emptyList(), null)
        }

        // Host pinning: local chat may never swap out (or add beside) the pinned host model.
        // A new host load may replace the pin — it is the host taking over from itself.
        if (pinned.isNotEmpty() && !incomingIsHost) {
            return Plan(
                emptyList(),
                "The Wi-Fi host is serving a model on this phone. Stop hosting before switching or loading another model here."
            )
        }

        // A single model that can never fit the budget is rejected, not loaded-to-OOM.
        if (incomingMb > ramBudgetMb) {
            return Plan(
                emptyList(),
                "This model needs about $incomingMb MB of RAM but only $ramBudgetMb MB is budgeted for resident models on this device. " +
                    "Close other apps, or choose a smaller (LIGHT) model."
            )
        }

        val evictions = ArrayList<Slot>()
        // Slots that may never be evicted by this load: pinned slots, except when the
        // host itself is replacing its own pin with a different model.
        fun evictable(slot: Slot): Boolean = !slot.pinnedByHost || incomingIsHost

        if (incomingTier == ModelCatalog.Tier.HEAVY) {
            // HEAVY is exclusive: everything else goes (LRU-first for a stable unload order).
            evictions += resident.filter { evictable(it) }.sortedBy { it.lastUsedTick }
        } else {
            // LIGHT: a resident HEAVY is exclusive in the other direction, so it goes first.
            evictions += resident
                .filter { it.tier == ModelCatalog.Tier.HEAVY && evictable(it) }
                .sortedBy { it.lastUsedTick }

            val remaining = resident.filter { it !in evictions }
            var residentMb = remaining.sumOf { it.estimatedMb }
            // Evict LRU LIGHT slots until both the RAM budget and the slot limit hold.
            // Pinned LIGHT slots are skipped; if only pinned slots remain and it still
            // does not fit, the final check below rejects instead of evicting the pin.
            val lruLights = remaining
                .filter { it.tier == ModelCatalog.Tier.LIGHT }
                .sortedBy { it.lastUsedTick }
            var lightCount = remaining.count { it.tier == ModelCatalog.Tier.LIGHT }
            for (candidate in lruLights) {
                val fitsBudget = residentMb + incomingMb <= ramBudgetMb
                val fitsSlots = lightCount + 1 <= MAX_LIGHT_SLOTS
                if (fitsBudget && fitsSlots) break
                if (!evictable(candidate)) continue
                evictions += candidate
                residentMb -= candidate.estimatedMb
                lightCount--
            }
            if (residentMb + incomingMb > ramBudgetMb || lightCount + 1 > MAX_LIGHT_SLOTS) {
                // Only reachable when pinned slots cannot be evicted (host takeover is
                // handled above) or the incoming LIGHT alone fits but pinned residents
                // block it. Rejecting preserves the pin; the caller surfaces the reason.
                return Plan(
                    emptyList(),
                    if (!incomingIsHost && pinned.isNotEmpty())
                        "The Wi-Fi host is serving a model on this phone. Stop hosting before loading another model here."
                    else
                        "Not enough resident-model RAM budget (${ramBudgetMb} MB) for this model alongside the models already loaded."
                )
            }
        }

        // After HEAVY evictions nothing else remains by construction. For LIGHT the
        // loop above either made room or rejected. One more guard for the HEAVY-host
        // case where a pinned slot was not evictable is unnecessary: host loads may
        // evict the previous pin.
        return Plan(evictions.map { it.handle }, null)
    }
}
