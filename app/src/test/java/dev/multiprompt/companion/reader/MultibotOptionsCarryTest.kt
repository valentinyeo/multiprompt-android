package dev.multiprompt.companion.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotOptionsCarryTest {
    private val piHarnesses = listOf(
        MultibotHarnessChoice("claude", null, "Claude"),
        MultibotHarnessChoice("pi", "pi-35", "Pi 3.5"),
        MultibotHarnessChoice("pi", "pi-5", "Pi 5"),
    )

    @Test fun aModelTheTargetAgentDoesNotOfferIsCleared() {
        val carried = MultibotOptions.carryOptionsTo("codex", MultibotSessionOptions(model = "opus", effort = "high"))
        assertNull(carried.first.model)
        assertEquals("high", carried.first.effort)
        assertTrue(carried.second.isEmpty())

        assertEquals(null, MultibotOptions.carryOptionsTo("antigravity", MultibotSessionOptions(model = "gpt-6.1-sol")).first.model)
        assertEquals(null, MultibotOptions.carryOptionsTo("claude", MultibotSessionOptions(model = "gemini-4-neon")).first.model)
        assertEquals(null, MultibotOptions.carryOptionsTo("pi", MultibotSessionOptions(model = "opus"), piHarnesses).first.model)
    }

    @Test fun aModelTheTargetAgentAlsoOffersSurvivesTheSwitch() {
        val carried = MultibotOptions.carryOptionsTo("pi", MultibotSessionOptions(model = "opus"), listOf(MultibotHarnessChoice("pi", "opus", "Opus")))
        assertEquals("opus", carried.first.model)
    }

    @Test fun theChosenHarnessModelReplacesThePreviousModel() {
        val carried = MultibotOptions.carryOptionsTo("pi", MultibotSessionOptions(model = "opus", effort = "max"), piHarnesses, targetModel = "pi-5")
        assertEquals("pi-5", carried.first.model)
        assertEquals("max", carried.first.effort)
        assertEquals("fable", MultibotOptions.carryOptionsTo("claude", MultibotSessionOptions(model = "picked-elsewhere"), targetModel = "fable").first.model)
        assertEquals("sonnet", MultibotOptions.carryOptionsTo("claude", MultibotSessionOptions(model = "sonnet")).first.model)
    }

    @Test fun displayLabelModelsAreNeverCarriedAsCliOverrides() {
        assertNull(MultibotOptions.carryOptionsTo("pi", MultibotSessionOptions(), targetModel = "Sonnet 4.5").first.model)
        assertNull(MultibotOptions.carryOptionsTo("claude", MultibotSessionOptions(model = "Sonnet 4.5")).first.model)
        assertEquals("opus", MultibotOptions.carryOptionsTo("claude", MultibotSessionOptions(model = "opus"), targetModel = "Opus 4.5").first.model)
        assertEquals("claude-sonnet-4-6", MultibotOptions.carryOptionsTo("pi", MultibotSessionOptions(), targetModel = "claude-sonnet-4-6").first.model)
        assertEquals("sonnet", MultibotOptions.carryOptionsTo("claude", MultibotSessionOptions(), targetModel = "sonnet").first.model)
        assertNull(MultibotOptions.wireModel("Sonnet 4.5"))
        assertNull(MultibotOptions.wireModel("opus\t"))
        assertEquals("claude-sonnet-4-6", MultibotOptions.wireModel("claude-sonnet-4-6"))
        assertEquals("sonnet", MultibotOptions.wireModel("sonnet"))
    }

    @Test fun switchingKeepsTheFieldsTheTargetAgentStillSupports() {
        val carried = MultibotOptions.carryOptionsTo(
            "codex",
            MultibotSessionOptions(model = "opus", effort = "high", permission = "ask"),
        )
        assertEquals(MultibotSessionOptions(model = null, effort = "high", permission = "ask"), carried.first)

        val downToCursor = MultibotOptions.carryOptionsTo("cursor", MultibotSessionOptions(model = "opus", effort = "max", permission = "auto"))
        assertEquals(MultibotSessionOptions(model = null, effort = null, permission = "auto"), downToCursor.first)
        assertEquals(listOf("Effort"), downToCursor.second)
    }
}
