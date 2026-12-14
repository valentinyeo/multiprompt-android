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

    private val liveModels = listOf(
        MultibotModelChoice("codex", "gpt-6.2-sol", "GPT-6.2-Sol"),
        MultibotModelChoice("codex", "gpt-6.1-sol", "GPT-6.1 Sol"),
        MultibotModelChoice("claude", "claude-opus-5-5", "Opus 5.5"),
        MultibotModelChoice("codex", "gpt-6.2-sol", "GPT-6.2-Sol again"),
        MultibotModelChoice("codex", "", "No id"),
    )

    @Test fun liveHostModelsWinInDaemonOrderWithoutDuplicates() {
        assertEquals(
            listOf("GPT-6.2-Sol" to "gpt-6.2-sol", "GPT-6.1 Sol" to "gpt-6.1-sol"),
            MultibotOptions.modelChoices("codex", emptyList(), liveModels).map { it.label to it.id },
        )
        assertEquals(
            listOf("Opus 5.5" to "claude-opus-5-5"),
            MultibotOptions.modelChoices("claude", piHarnesses, liveModels).map { it.label to it.id },
        )
        assertEquals(
            listOf("pi-35" to "pi-35", "No label" to "pi-unlabelled"),
            MultibotOptions.modelChoices("pi", emptyList(), listOf(
                MultibotModelChoice("pi", "pi-35", ""),
                MultibotModelChoice("pi", "pi-unlabelled", "No label"),
            )).map { it.label to it.id },
        )
    }

    @Test fun providersWithoutLiveModelsKeepTheBuiltInAliases() {
        assertEquals(
            listOf("Opus" to "opus", "Sonnet" to "sonnet", "Fable" to "fable", "Haiku" to "haiku"),
            MultibotOptions.modelChoices("claude", emptyList(), liveModels.filter { it.agent == "pi" }).map { it.label to it.id },
        )
        assertEquals("gemini-4-neon", MultibotOptions.modelChoices("antigravity", emptyList(), liveModels).first().id)
        assertEquals(listOf("pi-35", "pi-5"), MultibotOptions.modelChoices("pi", piHarnesses, liveModels).map { it.id })
        assertTrue(MultibotOptions.modelChoices("cursor", emptyList(), liveModels).isEmpty())
    }

    @Test fun liveModelsSurviveASwitchAndKeepTheirDaemonLabel() {
        val carried = MultibotOptions.carryOptionsTo("codex", MultibotSessionOptions(model = "gpt-6.2-sol", effort = "high"), emptyList(), null, liveModels)
        assertEquals("gpt-6.2-sol", carried.first.model)
        assertEquals("high", carried.first.effort)
        assertEquals(
            "gpt-6.1-sol",
            MultibotOptions.carryOptionsTo("codex", MultibotSessionOptions(), emptyList(), "gpt-6.1-sol", liveModels).first.model,
        )
        assertNull(MultibotOptions.carryOptionsTo("codex", MultibotSessionOptions(model = "gpt-5.4"), emptyList(), null, liveModels).first.model)
        assertNull(MultibotOptions.carryOptionsTo("codex", MultibotSessionOptions(), emptyList(), "gpt-5.4", liveModels).first.model)
        assertEquals("GPT-6.2-Sol", MultibotOptions.modelLabel("codex", MultibotSessionOptions(model = "gpt-6.2-sol"), null, emptyList(), liveModels))
        assertEquals("gpt-6.2-sol", MultibotOptions.modelLabel("codex", MultibotSessionOptions(model = "gpt-6.2-sol")))
    }

    private val defaultedModels = listOf(
        MultibotOptions.ModelChoice("GPT-6.3 Astra", "gpt-6.3-astra"),
        MultibotOptions.ModelChoice("GPT-6.1 Sol", "gpt-6.1-sol", isDefault = true),
    )

    @Test fun effectiveModelPrefersExplicitThenSessionThenTheHostDefault() {
        assertEquals(
            "gpt-6.3-astra",
            MultibotOptions.effectiveModel("codex", MultibotSessionOptions(model = "gpt-6.3-astra"), "gpt-6.1-sol", defaultedModels),
        )
        assertEquals("gpt-6.1-sol", MultibotOptions.effectiveModel("codex", MultibotSessionOptions(), "gpt-6.1-sol", defaultedModels))
        assertEquals("gpt-6.1-sol", MultibotOptions.effectiveModel("codex", MultibotSessionOptions(), "   ", defaultedModels))
        assertEquals("gpt-6.1-sol", MultibotOptions.effectiveModel("codex", MultibotSessionOptions(), null, defaultedModels))
        assertNull(
            MultibotOptions.effectiveModel(
                "codex",
                MultibotSessionOptions(),
                null,
                listOf(MultibotOptions.ModelChoice("GPT-6.3 Astra", "gpt-6.3-astra")),
            ),
        )
    }

    @Test fun anExactSessionModelBeatsAContainingAlias() {
        assertEquals(
            "gpt-6.2-sol",
            MultibotOptions.effectiveModel("codex", MultibotSessionOptions(), "GPT-6.2-SOL", liveModels.map { MultibotOptions.ModelChoice(it.label, it.id) }),
        )
        assertEquals("gpt-6.1-sol", MultibotOptions.effectiveModel("codex", MultibotSessionOptions(), "openai/gpt-6.1-sol-preview", emptyList()))
        assertEquals("opus", MultibotOptions.effectiveModel("claude", MultibotSessionOptions(), "Opus latest", emptyList()))
        assertEquals("some-unknown-model", MultibotOptions.effectiveModel("codex", MultibotSessionOptions(), "some-unknown-model", emptyList()))
    }

    @Test fun theModelLabelFallsBackToTheHostDefaultAndTheSessionModel() {
        val reported = MultibotSessionSummary("s1", "codex", "demo", "/repo", "/p.jsonl", 1000, false, model = "gpt-6.1-sol")
        val defaultModels = listOf(
            MultibotModelChoice("codex", "gpt-6.3-astra", "GPT-6.3 Astra"),
            MultibotModelChoice("codex", "gpt-6.1-sol", "GPT-6.1 Sol", isDefault = true),
        )
        assertEquals("GPT-6.1 Sol", MultibotOptions.modelLabel("codex", MultibotSessionOptions(), null, emptyList(), defaultModels))
        assertEquals("System default", MultibotOptions.modelLabel("codex", MultibotSessionOptions()))
        assertEquals("System default", MultibotOptions.modelLabel("codex", MultibotSessionOptions(), reported.copy(model = null)))
        assertEquals("System default", MultibotOptions.modelLabel("codex", MultibotSessionOptions(), reported.copy(model = " ")))
        assertEquals("GPT-6.1 Sol", MultibotOptions.modelLabel("codex", MultibotSessionOptions(), reported, emptyList(), liveModels))
        assertEquals("GPT-6.1-SOL", MultibotOptions.modelLabel("codex", MultibotSessionOptions(), reported.copy(model = "GPT-6.1-SOL"), emptyList(), liveModels))
    }
}
