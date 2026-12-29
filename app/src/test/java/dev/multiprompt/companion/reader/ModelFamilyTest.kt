package dev.multiprompt.companion.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFamilyTest {
    private val claude = listOf("claude-opus-5-6", "claude-fable-5-2", "claude-sonnet-5-6", "claude-haiku-5-5")
    private val antigravity = listOf(
        "gemini-5-neon", "gemini-5-carbon", "gemini-helium", "gemini-4-hydrogen", "gemini-pro-orchestrator-neon",
    )

    @Test fun familiesCoverAliasesDisplayNamesAndSlugs() {
        listOf(
            Triple("claude", "opus", "opus"),
            Triple("claude", " Opus 5.5 ", "opus"),
            Triple("claude", "claude-opus-5-5", "opus"),
            Triple("claude", "claude-opus-4-6-20250929", "opus"),
            Triple("claude", "claude-sonnet-5-6", "sonnet"),
            Triple("claude", "Fable 5.2", "fable"),
            Triple("claude", "haiku", "haiku"),
            Triple("claude", "opus[1m]", null),
            Triple("claude", "opusplan", null),
            Triple("claude", "opus sonnet", null),
            Triple("claude", "my-opus-proxy", null),
            Triple("claude", "anthropic/claude-opus-5-5", null),
            Triple("claude", "", null),
            Triple("antigravity", "gemini-4-neon-high", "neon"),
            Triple("antigravity", "Gemini 4 Neon", "neon"),
            Triple("antigravity", "neon", "neon"),
            Triple("antigravity", "gemini-4-carbon", "carbon"),
            Triple("antigravity", "gemini-helium", "helium"),
            Triple("antigravity", "gemini-4-hydrogen", "hydrogen"),
            Triple("antigravity", "gemini-pro-orchestrator-neon", "orchestrator"),
            Triple("antigravity", "claude-opus-5-5", null),
            Triple("codex", "opus", null),
            Triple("pi", "custom/neon", null),
        ).forEach { (agent, raw, family) ->
            assertEquals("$agent $raw", family, ModelFamily.modelFamily(agent, raw))
        }
    }

    @Test fun effortSuffixSplitsSlugsAndDisplayNames() {
        listOf(
            Triple("gemini-5-neon-high", "gemini-5-neon", "high"),
            Triple("gemini-5-neon-HIGH", "gemini-5-neon", "high"),
            Triple("gemini-5-neon-xhigh", "gemini-5-neon", "max"),
            Triple("gemini-4-carbon-low", "gemini-4-carbon", "low"),
            Triple("Gemini 5 Neon (High)", "Gemini 5 Neon", "high"),
            Triple("Gemini 5 Neon Medium", "Gemini 5 Neon", "medium"),
            Triple("gemini-5-neon", "gemini-5-neon", null),
            Triple("Orchestrator (Neon)", "Orchestrator (Neon)", null),
            Triple("high", "high", null),
            Triple("-high", "-high", null),
        ).forEach { (raw, base, effort) ->
            assertEquals(raw, base to effort, ModelFamily.stripAntigravityEffortSuffix(raw))
        }
    }

    @Test fun olderModelsUpgradeToTheNewestReleaseOfTheirFamily() {
        listOf(
            "claude-opus-5-5" to "claude-opus-5-6",
            "Opus 5.5" to "claude-opus-5-6",
            "opus" to "claude-opus-5-6",
            "claude-opus-5" to "claude-opus-5-6",
            "claude-opus-4-6-20250929" to "claude-opus-5-6",
            "claude-sonnet-4-6" to "claude-sonnet-5-6",
            "fable" to "claude-fable-5-2",
            "claude-haiku-4-5-20251001" to "claude-haiku-5-5",
            "CLAUDE-OPUS-5-6" to "claude-opus-5-6",
        ).forEach { (raw, newest) -> assertEquals(raw, newest, ModelFamily.upgradeModelId("claude", raw, claude)) }
        listOf(
            "gemini-4-neon" to "gemini-5-neon",
            "gemini-3-neon-high" to "gemini-5-neon",
            "neon" to "gemini-5-neon",
            "gemini-4-carbon" to "gemini-5-carbon",
            "helium" to "gemini-helium",
            "gemini-3-hydrogen" to "gemini-4-hydrogen",
            "gemini-pro-orchestrator-neon" to "gemini-pro-orchestrator-neon",
        ).forEach { (raw, newest) -> assertEquals(raw, newest, ModelFamily.upgradeModelId("antigravity", raw, antigravity)) }
    }

    @Test fun numberedReleasesBeatAliasesDatesAndCatalogOrder() {
        assertEquals(
            "claude-opus-5-6",
            ModelFamily.upgradeModelId(
                "claude",
                "opus",
                listOf("opus", "claude-opus-5-20251101", "claude-opus-5-6", "claude-opus-5-5"),
            ),
        )
        assertEquals("opus", ModelFamily.upgradeModelId("claude", "claude-opus-4-6", listOf("opus", "sonnet")))
    }

    @Test fun unknownNewerAndUncataloguedModelsStayAsTheyAre() {
        listOf("my-proxy-model", "opus[1m]", "claude-opus-6").forEach {
            assertEquals(it, ModelFamily.upgradeModelId("claude", it, claude))
        }
        listOf("claude-opus-5-5", "gpt-oss-120b-medium", "gemini-pro-orchestrator", "gemini-6-neon-high").forEach {
            assertEquals(it, ModelFamily.upgradeModelId("antigravity", it, antigravity))
        }
        assertEquals("opus", ModelFamily.upgradeModelId("claude", "opus", emptyList()))
        assertEquals("gpt-6.1-sol", ModelFamily.upgradeModelId("codex", "GPT-6.1-SOL", listOf("gpt-6.1-sol")))
    }

    @Test fun choicesOfOtherHarnessesNeverMatch() {
        val available = listOf(
            MultibotModelChoice("pi", "claude-opus-6", "claude-opus-6"),
            MultibotModelChoice("claude", "claude-opus-5-6", "claude-opus-5-6"),
        )
        assertEquals("claude-opus-5-6", ModelFamily.upgradeModelChoice("claude", "opus", available))
        assertEquals("gemini-4-neon", ModelFamily.upgradeModelChoice("antigravity", "gemini-4-neon", available))
    }

    @Test fun newerMeansALaterReleaseOfTheSameFamily() {
        assertTrue(ModelFamily.isNewerModel("claude", "Opus 5.6", "Opus 5.5"))
        assertFalse(ModelFamily.isNewerModel("claude", "opus", "Opus 5.5"))
        assertFalse(ModelFamily.isNewerModel("claude", "claude-opus-5-6", "Opus 5.6"))
        assertFalse(ModelFamily.isNewerModel("claude", "claude-opus-5-6", "Fable 5.2"))
        assertTrue(ModelFamily.isNewerModel("antigravity", "gemini-5-neon", "gemini-4-neon-high"))
    }
}
