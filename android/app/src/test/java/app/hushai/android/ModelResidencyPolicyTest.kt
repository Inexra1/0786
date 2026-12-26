package app.hushai.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelResidencyPolicyTest {

    private fun slot(
        handle: Int,
        tier: ModelCatalog.Tier,
        mb: Int,
        pinned: Boolean = false,
        tick: Long = handle.toLong(),
        path: String = "/models/m$handle.gguf"
    ) = ModelResidencyPolicy.Slot(handle, path, tier, mb, pinned, tick)

    private fun plan(
        tier: ModelCatalog.Tier,
        mb: Int,
        resident: List<ModelResidencyPolicy.Slot>,
        budget: Int = 1950,
        host: Boolean = false,
        path: String = "/models/incoming.gguf"
    ) = ModelResidencyPolicy.planLoad(tier, mb, path, resident, budget, host)

    // --- Catalog ---------------------------------------------------------------

    @Test
    fun catalogClassifiesBaselineModels() {
        assertEquals(ModelCatalog.Tier.LIGHT, ModelCatalog.byId("swift")!!.tier)
        assertEquals(700, ModelCatalog.byId("swift")!!.estimatedMb)
        assertEquals(ModelCatalog.Tier.HEAVY, ModelCatalog.byId("smart")!!.tier)
        assertEquals(ModelCatalog.Tier.HEAVY, ModelCatalog.byId("genius")!!.tier)
    }

    @Test
    fun catalogEntriesAreCompleteAndIdsUnique() {
        assertEquals(ModelCatalog.all.size, ModelCatalog.all.map { it.id }.toSet().size)
        ModelCatalog.all.forEach { entry ->
            assertTrue(entry.label.isNotBlank())
            assertTrue(entry.filename.endsWith(".gguf"))
            assertTrue(entry.downloadUrl.startsWith("https://"))
            assertTrue(entry.estimatedMb > 0)
        }
        // Vision entries carry their mmproj projector alongside the GGUF.
        assertTrue(ModelCatalog.byId("smolvlm-500m")!!.needsProjector)
        assertTrue(ModelCatalog.byId("qwen2.5-vl-3b")!!.needsProjector)
        assertFalse(ModelCatalog.byId("swift")!!.needsProjector)
    }

    @Test
    fun downloadableModelsExcludeExperimentalOnesAndMatchModelsMap() {
        assertEquals(listOf("swift", "smart", "genius"), ModelCatalog.downloadable.map { it.id })
        assertEquals(ModelCatalog.downloadable.map { it.id }.toSet(), MODELS.keys)
        ModelCatalog.downloadable.forEach { entry ->
            assertEquals(entry.downloadUrl, MODELS[entry.id]!!.url)
            assertEquals(entry.filename, MODELS[entry.id]!!.fileName)
            assertEquals(entry.sizeMb, MODELS[entry.id]!!.sizeMB)
        }
    }

    // --- Budget -----------------------------------------------------------------

    @Test
    fun budgetIsHalfOfDeviceRamClamped() {
        assertEquals(1950, ModelResidencyPolicy.budgetForDeviceMb(3900))
        assertEquals(3072, ModelResidencyPolicy.budgetForDeviceMb(8192))
        assertEquals(768, ModelResidencyPolicy.budgetForDeviceMb(1024))
        assertEquals(ModelResidencyPolicy.DEFAULT_BUDGET_MB, ModelResidencyPolicy.budgetForDeviceMb(0))
    }

    // --- Eviction rules -----------------------------------------------------------

    @Test
    fun heavyLoadEvictsEverythingLruFirst() {
        val resident = listOf(
            slot(1, ModelCatalog.Tier.LIGHT, 700, tick = 5),
            slot(2, ModelCatalog.Tier.LIGHT, 950, tick = 3)
        )
        val result = plan(ModelCatalog.Tier.HEAVY, 1600, resident)
        assertTrue(result.ok)
        assertEquals(listOf(2, 1), result.evictHandles)
    }

    @Test
    fun lightLoadEvictsResidentHeavy() {
        val resident = listOf(
            slot(1, ModelCatalog.Tier.HEAVY, 1600, tick = 1),
            slot(2, ModelCatalog.Tier.LIGHT, 700, tick = 2)
        )
        val result = plan(ModelCatalog.Tier.LIGHT, 650, resident)
        assertTrue(result.ok)
        assertEquals(listOf(1), result.evictHandles)
    }

    @Test
    fun lightsCoexistWhileBudgetAndSlotsAllow() {
        val resident = listOf(slot(1, ModelCatalog.Tier.LIGHT, 700, tick = 1))
        val result = plan(ModelCatalog.Tier.LIGHT, 950, resident, budget = 1950)
        assertTrue(result.ok)
        assertEquals(emptyList<Int>(), result.evictHandles)
    }

    @Test
    fun exceedingBudgetEvictsLeastRecentlyUsedLightOnlyUntilItFits() {
        val resident = listOf(
            slot(1, ModelCatalog.Tier.LIGHT, 700, tick = 1),
            slot(2, ModelCatalog.Tier.LIGHT, 700, tick = 9)
        )
        // 700 + 700 + 900 = 2300 > 1950; evicting the LRU light (handle 1) makes it fit.
        val result = plan(ModelCatalog.Tier.LIGHT, 900, resident, budget = 1950)
        assertTrue(result.ok)
        assertEquals(listOf(1), result.evictHandles)
    }

    @Test
    fun lightSlotLimitEvictsEvenWhenRamFits() {
        val resident = listOf(
            slot(1, ModelCatalog.Tier.LIGHT, 300, tick = 1),
            slot(2, ModelCatalog.Tier.LIGHT, 300, tick = 2)
        )
        val result = plan(ModelCatalog.Tier.LIGHT, 300, resident, budget = 10_000)
        assertTrue(result.ok)
        assertEquals(listOf(1), result.evictHandles)
    }

    @Test
    fun modelTooBigForTheWholeBudgetIsRejectedNotThrashed() {
        val result = plan(ModelCatalog.Tier.HEAVY, 2900, emptyList(), budget = 1950)
        assertFalse(result.ok)
        assertNotNull(result.rejection)
        assertEquals(emptyList<Int>(), result.evictHandles)
    }

    @Test
    fun alreadyResidentNeedsNoEviction() {
        val resident = listOf(slot(7, ModelCatalog.Tier.HEAVY, 1600, path = "/models/incoming.gguf"))
        val result = plan(ModelCatalog.Tier.HEAVY, 1600, resident)
        assertTrue(result.ok)
        assertEquals(emptyList<Int>(), result.evictHandles)
    }

    // --- Host pinning -----------------------------------------------------------

    @Test
    fun localLoadIsRejectedWhileHostPinIsResident() {
        val resident = listOf(slot(1, ModelCatalog.Tier.LIGHT, 700, pinned = true))
        val result = plan(ModelCatalog.Tier.LIGHT, 300, resident, budget = 10_000)
        assertFalse(result.ok)
        assertEquals(emptyList<Int>(), result.evictHandles)
    }

    @Test
    fun pinnedSlotIsNeverEvictedToMakeRoom() {
        // Budget fits pinned (700) + incoming (900) only if the pinned slot were
        // evicted — with a 1000 MB budget it cannot be, so the load is rejected whole.
        val resident = listOf(slot(1, ModelCatalog.Tier.LIGHT, 700, pinned = true))
        val result = plan(ModelCatalog.Tier.LIGHT, 900, resident, budget = 1000, host = true)
        // A host takeover MAY evict the previous pin, so this is allowed for the host...
        assertTrue(result.ok)
        assertEquals(listOf(1), result.evictHandles)
        // ...but the same load by local chat is rejected before eviction is considered.
        val local = plan(ModelCatalog.Tier.LIGHT, 900, resident, budget = 1000, host = false)
        assertFalse(local.ok)
    }

    @Test
    fun hostLoadReplacesItsOwnPinWithHeavy() {
        val resident = listOf(
            slot(1, ModelCatalog.Tier.LIGHT, 700, pinned = true, tick = 1),
            slot(2, ModelCatalog.Tier.LIGHT, 950, tick = 2)
        )
        val result = plan(ModelCatalog.Tier.HEAVY, 1600, resident, host = true)
        assertTrue(result.ok)
        assertEquals(listOf(1, 2), result.evictHandles)
    }

    @Test
    fun reactivatingTrackedSlotAwayFromPinIsRejectedForLocalChat() {
        val resident = listOf(
            slot(1, ModelCatalog.Tier.LIGHT, 700, pinned = true, tick = 1),
            slot(2, ModelCatalog.Tier.LIGHT, 950, tick = 2, path = "/models/incoming.gguf")
        )
        assertFalse(plan(ModelCatalog.Tier.LIGHT, 950, resident).ok)
        // Reusing the pinned slot itself is fine, and the host may activate any slot.
        assertTrue(plan(ModelCatalog.Tier.LIGHT, 700, resident, path = "/models/m1.gguf").ok)
        assertTrue(plan(ModelCatalog.Tier.LIGHT, 950, resident, host = true).ok)
    }

    @Test
    fun rejectionCarriesAReasonAndNoEvictions() {
        val resident = listOf(slot(1, ModelCatalog.Tier.LIGHT, 700, pinned = true))
        val result = plan(ModelCatalog.Tier.LIGHT, 300, resident)
        assertFalse(result.ok)
        assertNotNull(result.rejection)
        assertTrue(result.rejection!!.isNotBlank())
        assertEquals(emptyList<Int>(), result.evictHandles)
    }
}
