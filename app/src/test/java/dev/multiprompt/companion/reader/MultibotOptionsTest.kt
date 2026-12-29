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

    private val claudeModels = listOf(
        MultibotModelChoice("claude", "claude-opus-5-6", "Opus 5.6"),
        MultibotModelChoice("claude", "claude-sonnet-5-6", "Sonnet 5.6"),
    )

    private fun effective(agent: String, sessionModel: String?, picked: String? = null, models: List<MultibotModelChoice> = claudeModels) =
        MultibotOptions.effectiveModel(
            agent,
            MultibotSessionOptions(model = picked),
            sessionModel,
            MultibotOptions.modelChoices(agent, emptyList(), models),
        )

    @Test fun olderClaudeModelsResolveToTheNewestOfferedReleaseAndItsLabel() {
        listOf("claude-opus-5-5", "claude-opus-4-5", "Opus 5.5", "opus").forEach { old ->
            assertEquals(old, "claude-opus-5-6", effective("claude", old))
            assertEquals(old, "claude-opus-5-6", effective("claude", null, picked = old))
            assertEquals(
                old,
                "Opus 5.6",
                MultibotOptions.modelLabel("claude", MultibotSessionOptions(model = old), null, emptyList(), claudeModels),
            )
        }
    }

    @Test fun olderAntigravityModelsResolveToTheOfferedReleaseWithoutTheirEffort() {
        listOf("gemini-3-neon", "gemini-4-neon-high", "gemini-3-neon-low").forEach { old ->
            assertEquals(old, "gemini-4-neon", effective("antigravity", old))
            assertEquals(old, "gemini-4-neon", effective("antigravity", null, picked = old))
            assertEquals(old, "Gemini 4 Neon", MultibotOptions.modelLabel("antigravity", MultibotSessionOptions(model = old)))
        }
        assertEquals("gemini-pro-orchestrator-neon", effective("antigravity", "gemini-pro-orchestrator-neon"))
    }

    @Test fun aReleaseNewerThanTheCatalogKeepsItsOwnId() {
        assertEquals("claude-opus-5-7", effective("claude", "claude-opus-5-7"))
        assertEquals("claude-opus-5-7", effective("claude", null, picked = "claude-opus-5-7"))
        assertEquals("Opus 5.7", effective("claude", "Opus 5.7"))
        assertEquals(
            "claude-opus-5-7",
            MultibotOptions.modelLabel("claude", MultibotSessionOptions(model = "claude-opus-5-7"), null, emptyList(), claudeModels),
        )
    }

    private fun carried(agent: String, picked: String?, target: String? = null, effort: String? = null) =
        MultibotOptions.carryOptionsTo(
            agent,
            MultibotSessionOptions(model = picked, effort = effort),
            emptyList(),
            target,
            claudeModels,
        ).first

    @Test fun carriedModelsUpgradeWithinTheTargetAgent() {
        assertEquals("claude-opus-5-6", carried("claude", "claude-opus-5-5").model)
        assertEquals("claude-opus-5-6", carried("claude", null, target = "opus").model)
        assertEquals("claude-opus-5-7", carried("claude", "claude-opus-5-7").model)
        assertEquals(null, carried("claude", "gemini-4-neon").model)
        assertEquals(null, carried("codex", "claude-opus-5-5").model)
    }

    @Test fun carryingAnAntigravitySlugKeepsItsEffort() {
        assertEquals(MultibotSessionOptions(model = "gemini-4-neon", effort = "low"), carried("antigravity", "gemini-3-neon-low"))
        assertEquals(
            MultibotSessionOptions(model = "gemini-4-neon", effort = "medium"),
            carried("antigravity", "gemini-4-neon-high", effort = "medium"),
        )
        assertEquals(MultibotSessionOptions(model = "gemini-4-neon"), carried("antigravity", "gemini-3-neon"))
    }

    private fun effort(agent: String, sessionModel: String?, sessionEffort: String? = null, options: MultibotSessionOptions = MultibotSessionOptions()) =
        MultibotOptions.effectiveEffort(agent, options, sessionModel, sessionEffort, MultibotOptions.modelChoices(agent))

    @Test fun antigravityEffortComesFromThePickThenTheSessionThenTheSlugThenTheModelDefault() {
        listOf(
            "gemini-4-neon" to "high",
            "gemini-helium" to "high",
            "gemini-4-hydrogen" to "high",
            "claude-opus-5-5" to "high",
            "gemini-4-carbon" to "medium",
            "gemini-pro-orchestrator-neon" to "medium",
            "gpt-oss-120b-medium" to "medium",
            "gemini-4-neon-low" to "low",
            "gemini-4-neon-xhigh" to "max",
        ).forEach { (model, expected) -> assertEquals(model, expected, effort("antigravity", model)) }
        assertEquals("low", effort("antigravity", "gemini-4-neon-high", sessionEffort = "low"))
        assertEquals("max", effort("antigravity", "gemini-4-neon-high", "low", MultibotSessionOptions(effort = "max")))
        assertEquals("low", effort("antigravity", "gemini-4-neon-high", options = MultibotSessionOptions(model = "gemini-4-neon-low")))
    }

    @Test fun otherAgentsOnlyShowThePickedEffort() {
        assertEquals(null, effort("claude", "claude-opus-5-5", sessionEffort = "high"))
        assertEquals("low", effort("claude", "claude-opus-5-5", options = MultibotSessionOptions(effort = "low")))
    }
}
