package ai.novamp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCatalogTest {
    @Test
    fun exposesSimpleHumanReadableAgentNames() {
        assertEquals(
            listOf("Novamp AI", "Reasoning AI", "Vision AI", "Library AI", "Language AI", "Voice AI"),
            AgentCatalog.all.map { it.displayName }
        )
        assertTrue(AgentCatalog.all.none { it.displayName.matches(Regex("[A-F]")) })
    }
}
