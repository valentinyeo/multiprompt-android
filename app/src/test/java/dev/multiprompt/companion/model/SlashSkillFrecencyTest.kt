package dev.multiprompt.companion.model

import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.NativeSkills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlashSkillFrecencyTest {
    private val dayMs = 24L * 60 * 60 * 1000
    private val now = 1_000 * dayMs

    private fun used(count: Int, ageDays: Long) = SlashSkillUsage(count, now - ageDays * dayMs)

    private fun ranked(names: List<String>, query: String, usage: Map<String, SlashSkillUsage>, builtins: Boolean = false) =
        NativeSkills.menu(names.map { NativeSkill(it, "") }, query, includeBuiltin = builtins, usage = usage, nowMs = now).map { it.name }

    @Test fun recordingNormalizesCountsAndUpdatesTheTime() {
        var usage = emptyMap<String, SlashSkillUsage>()
        listOf("/Poteto-Mode", " \$poteto-mode ", "poteto-mode", "pstack:poteto-mode").forEachIndexed { index, name ->
            usage = SlashSkillFrecency.record(usage, name, 42L + index)
        }
        usage = SlashSkillFrecency.record(usage, " / ", 99)
        assertEquals(mapOf("poteto-mode" to SlashSkillUsage(4, 45)), usage)
    }

    @Test fun recordingPrunesTheWeakestButKeepsTheNewest() {
        var usage = (0 until SlashSkillFrecency.MAX_ENTRIES).associate { "habit-$it" to SlashSkillUsage(2, 0) }
        usage = usage + ("habit-7" to SlashSkillUsage(1, 0))
        usage = SlashSkillFrecency.record(usage, "newcomer", 0)
        assertEquals(SlashSkillFrecency.MAX_ENTRIES, usage.size)
        assertFalse("habit-7" in usage)
        usage = SlashSkillFrecency.record(usage, "newcomer", 0)
        usage = SlashSkillFrecency.record(usage, "latest", 0)
        assertEquals(SlashSkillFrecency.MAX_ENTRIES, usage.size)
        assertTrue("latest" in usage)
    }

    @Test fun scoreUsesTheDesktopRecencySteps() {
        fun score(count: Int, ageDays: Long) = SlashSkillFrecency.score(used(count, ageDays), now)
        assertEquals(listOf(200L, 200L, 150L, 150L, 115L, 115L, 100L), listOf(0L, 1L, 2L, 7L, 8L, 30L, 31L).map { score(1, it) })
        assertTrue(score(10, 365) > score(1, 0))
        assertEquals(0L, score(0, 0))
    }

    @Test fun habitBeatsOneRecentPickButNeverMatchQuality() {
        val names = listOf("poteto-help", "poteto-mode")
        val usage = mapOf("poteto-mode" to used(10, 6), "poteto-help" to used(1, 0))
        assertEquals(listOf("poteto-mode", "poteto-help"), ranked(names, "pot", usage))
        assertEquals("poteto-help", ranked(names, "poteto-h", usage).first())
        assertEquals("poteto-help", ranked(names, "poteto-help", usage).first())
        assertEquals(
            listOf("plan", "plan-review", "explanation"),
            ranked(listOf("explanation", "plan-review", "plan"), "plan", mapOf("explanation" to used(50, 0), "plan-review" to used(9, 0))),
        )
    }

    @Test fun unusedSkillsStayAlphabeticalBelowUsedOnes() {
        val names = listOf("delta", "Bravo", "zulu", "alpha", "yankee", "charlie")
        val usage = mapOf("zulu" to used(2, 400), "yankee" to used(2, 500))
        assertEquals(listOf("zulu", "yankee", "alpha", "Bravo", "charlie", "delta"), ranked(names, "", usage))
    }

    @Test fun aUsedBuiltinRisesAboveUnusedSessionSkills() {
        val order = ranked(listOf("alpha"), "", mapOf("compact" to used(1, 0)), builtins = true)
        assertEquals(listOf("compact", "alpha"), order.take(2))
    }

    @Test fun pluginPrefixedNamesShareTheBareNamesHabit() {
        val names = listOf("pstack:poteto-help", "pstack:poteto-mode")
        assertEquals("pstack:poteto-mode", ranked(names, "pot", mapOf("poteto-mode" to used(3, 0))).first())
    }

    @Test fun sentCommandsAreKnownNamesCountedOnce() {
        val known = listOf("pstack:poteto-mode", "unslop")
        fun sent(text: String) = SlashSkillFrecency.extractSentSlashCommands(text, known)
        assertEquals(listOf("poteto-mode"), sent("/poteto-mode fix /tmp"))
        assertEquals(
            listOf("poteto-mode", "unslop"),
            sent("/poteto-mode: fix it, /pstack:poteto-mode then /Unslop"),
        )
        assertEquals(emptyList<String>(), sent("look in /tmp and /unslop/file, `/unslop`"))
        assertEquals(listOf("verify"), SlashSkillFrecency.extractSentSlashCommands("\$verify \$HOME", listOf("verify")))
    }

    @Test fun leadingCommandsAreFoundWithoutACatalogue() {
        assertEquals(listOf("review"), SlashSkillFrecency.extractSentSlashCommands("/review the diff"))
        assertEquals(listOf("unslop", "review"), SlashSkillFrecency.extractSentSlashCommands("/unslop /review\nthe diff"))
    }

    @Test fun pathsUrlsCodeAndLinksAreNotCommands() {
        listOf(
            "",
            "/",
            "/home/me",
            "and/or src/review",
            "see https://example.com/review and http://x/review",
            "`/review` and ``a ` /review``",
            "```\n/review\n```",
            "~~~sh\n/review\n~~~",
            "    /review",
            "\t/review",
            "[ /review ](x)",
            "[x]( /review )",
            "\\/review",
        ).forEach { text ->
            assertEquals(text, emptyList<String>(), SlashSkillFrecency.extractSentSlashCommands(text))
        }
        assertEquals(listOf("review"), SlashSkillFrecency.extractSentSlashCommands("```\n/unslop\n```\n/review"))
    }
}
