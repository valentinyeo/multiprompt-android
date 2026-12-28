package dev.multiprompt.companion.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class MultibotOptionsTest {
    @Test fun antigravityFallbackOffersOnlyCurrentModels() {
        assertEquals(
            listOf(
                "Gemini 4 Neon" to "gemini-4-neon",
                "Gemini 4 Carbon" to "gemini-4-carbon",
                "Gemini Helium" to "gemini-helium",
                "Gemini 4 Hydrogen" to "gemini-4-hydrogen",
                "Orchestrator" to "gemini-pro-orchestrator-neon",
            ),
            MultibotOptions.modelChoices("antigravity").map { it.label to it.id },
        )
    }
}
