package dev.multiprompt.companion.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotCliVersionsTest {
    private fun host(installed: String, latest: String? = null): Map<String, MultibotCliVersionInfo> =
        mapOf("codex" to MultibotCliVersionInfo(installed, latest))

    private fun label(local: Map<String, MultibotCliVersionInfo>, peer: Map<String, MultibotCliVersionInfo>? = null): String {
        val hosts = listOfNotNull("local" to local, peer?.let { "peer" to it }).toMap()
        val info = local.getValue("codex")
        return MultibotCliVersions.formatBadge(
            info,
            MultibotCliVersions.hasUpdate("codex", info, hosts),
            MultibotCliVersions.newestVersionForAgent("codex", hosts, info),
        )
    }

    @Test fun parsesEveryHarnessFormatAndRejectsGarbage() {
        listOf(
            "2.1.358 (Claude Code)\n" to "2.1.358",
            "codex-cli 0.180.0\n" to "0.180.0",
            "1.6.4\n" to "1.6.4",
            "hax v0.8.0-16-gabc1234" to "0.8.0",
            "Update ready.\nVersion 3.4.5." to "3.4.5",
            "" to null,
            "command not found" to null,
            "version 1.2" to null,
            "listening on 127.0.0.1" to null,
            "build2.1.3" to null,
        ).forEach { (raw, expected) -> assertEquals(raw, expected, MultibotCliVersions.parseCliVersion(raw)) }
    }

    @Test fun comparesVersionsNumericallyAndStrictly() {
        listOf(
            Triple("2.1.9", "2.1.10", true),
            Triple("0.160.0", "0.180.0", true),
            Triple("1.99.99", "2.0.0", true),
            Triple("1.6.4", "1.6.4", false),
            Triple("2.0.0", "1.99.99", false),
            Triple("unknown", "1.0.0", false),
            Triple("1.0.0", "latest", false),
        ).forEach { (installed, candidate, expected) ->
            assertEquals("$installed -> $candidate", expected, MultibotCliVersions.isNewerSemver(installed, candidate))
        }
    }

    @Test fun anUpdateComesFromTheRegistryOrAnyOtherHost() {
        assertEquals("v0.180.0", label(host("0.180.0", "0.180.0")))
        assertEquals("v0.160.0 · 0.180.0 available", label(host("0.160.0", "0.180.0")))
        assertEquals("v0.160.0 · 0.170.0 available", label(host("0.160.0"), host("0.170.0")))
        assertEquals("v0.160.0 · 0.180.0 available", label(host("0.160.0", "0.170.0"), host("0.150.0", "0.180.0")))
        assertEquals("v0.180.0", label(host("0.180.0"), host("0.160.0", "0.170.0")))
    }

    @Test fun invalidOrUnrelatedVersionsNeverFlagAnUpdate() {
        assertFalse(MultibotCliVersions.hasUpdate("codex", MultibotCliVersionInfo("0.160.0", "latest")))
        assertFalse(MultibotCliVersions.hasUpdate("codex", MultibotCliVersionInfo("unknown", "0.180.0")))
        val claudeOnly = mapOf("peer" to mapOf("claude" to MultibotCliVersionInfo("9.0.0")))
        assertFalse(MultibotCliVersions.hasUpdate("codex", MultibotCliVersionInfo("0.160.0"), claudeOnly))
        assertTrue(MultibotCliVersions.hasUpdate("codex", MultibotCliVersionInfo("0.160.0", "0.180.0")))
        assertNull(MultibotCliVersions.newestVersionForAgent("codex", claudeOnly, null))
    }
}
