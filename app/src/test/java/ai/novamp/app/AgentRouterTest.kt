package ai.novamp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRouterTest {
    @Test
    fun catalogContainsExactlySixAgents() {
        assertEquals(6, AgentCatalog.all.size)
        assertEquals(6, AgentCatalog.all.map { it.id }.toSet().size)
    }

    @Test
    fun imageTaskRoutesToVision() {
        assertEquals(AgentId.VISION, AgentRouter.route(
            TaskSignals("Please explain this", hasImage = true)
        ).agent)
    }

    @Test
    fun documentTaskRoutesToScholar() {
        assertEquals(AgentId.SCHOLAR, AgentRouter.route(
            TaskSignals("Find this in my textbook", hasDocument = true)
        ).agent)
    }

    @Test
    fun voiceInputRoutesToVoice() {
        assertEquals(AgentId.VOICE, AgentRouter.route(
            TaskSignals("What is the weather?", isVoiceInput = true)
        ).agent)
    }

    @Test
    fun translationRoutesToLingua() {
        assertEquals(AgentId.LINGUA, AgentRouter.route(
            TaskSignals("Translate this into Hindi")
        ).agent)
    }

    @Test
    fun reasoningTaskRoutesToLogic() {
        assertEquals(AgentId.LOGIC, AgentRouter.route(
            TaskSignals("Solve this equation step by step")
        ).agent)
    }

    @Test
    fun ordinaryChatStaysWithCore() {
        val dispatch = AgentRouter.route(TaskSignals("Hello Novamp"))
        assertEquals(AgentId.CORE, dispatch.agent)
        assertTrue(dispatch.returnToCore)
    }
}
