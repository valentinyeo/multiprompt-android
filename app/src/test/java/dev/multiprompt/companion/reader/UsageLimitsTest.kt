package dev.multiprompt.companion.reader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageLimitsTest {
    private fun window(label: String, kind: QuotaWindowKind, used: Float, resetsAtMs: Long?) =
        QuotaWindow(label, kind, used, 100f - used, resetsAtMs)

    private fun fiveHour(used: Float) = window("5-hour", QuotaWindowKind.FIVE_HOUR, used, 9_000)

    private fun weekly(used: Float) = window("Weekly", QuotaWindowKind.WEEKLY, used, 90_000)

    private fun reading(agent: String, account: String?, updatedAtMs: Long, vararg windows: QuotaWindow, pool: String = agent) =
        ProviderQuotaSnapshot(agent, pool, accountKey = account, windows = windows.toList(), updatedAtMs = updatedAtMs, source = "test")

    @Test fun requestsUseTheDesktopWireNames() {
        for (refresh in listOf(false, true)) {
            val json = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.GetUsageLimits(refresh)))
            assertEquals("get_usage_limits", json.getString("op"))
            assertEquals(refresh, json.getBoolean("refresh"))
        }
        for (enabled in listOf(false, true)) {
            val json = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.SetAgentUsageLimitsVisible(enabled)))
            assertEquals("set_agent_usage_limits_visible", json.getString("op"))
            assertEquals(enabled, json.getBoolean("enabled"))
        }
    }

    @Test fun usageLimitsEventDecodesEveryFieldAndFutureWindowKinds() {
        val event = MultibotProtocol.decodeEvent(
            """{"event":"usage_limits","host_label":"contabo","snapshots":[{"agent":"codex","pool_label":"Codex Spark","account_key":"a","plan_label":"plus","windows":[{"label":"5-hour","window_kind":"five_hour","used_percent":7.0,"remaining_percent":93.0,"resets_at_ms":1798540527000,"read_at_ms":5},{"label":"Weekly","window_kind":"weekly","used_percent":1.5,"remaining_percent":98.5,"resets_text":"Friday"},{"label":"Monthly","window_kind":"monthly","used_percent":0,"remaining_percent":100}],"updated_at_ms":10,"source":"rollout","error":"partial"}]}""",
        )
        assertEquals(
            MultibotProtocol.Event.UsageLimits(
                "contabo",
                listOf(
                    ProviderQuotaSnapshot(
                        "codex", "Codex Spark", "a", "plus",
                        listOf(
                            QuotaWindow("5-hour", QuotaWindowKind.FIVE_HOUR, 7f, 93f, 1_798_540_527_000, readAtMs = 5),
                            QuotaWindow("Weekly", QuotaWindowKind.WEEKLY, 1.5f, 98.5f, resetsText = "Friday"),
                            QuotaWindow("Monthly", QuotaWindowKind.OTHER, 0f, 100f),
                        ),
                        10, "rollout", "partial",
                    ),
                ),
            ),
            event,
        )
        assertEquals(
            MultibotProtocol.Event.UsageLimits(null, emptyList()),
            MultibotProtocol.decodeEvent("""{"event":"usage_limits"}"""),
        )
    }

    @Test fun aWindowIsFullAgainOnceItsResetTimeHasPassed() {
        val window = window("Weekly", QuotaWindowKind.WEEKLY, 80f, 1_000)
        assertEquals(window, window.asOf(999))
        assertEquals(
            QuotaWindow("Weekly", QuotaWindowKind.WEEKLY, 0f, 100f, null, "Reset since the last reading"),
            window.asOf(1_000),
        )
    }

    @Test fun oneAccountOnTwoHostsIsOneRowWithTheFreshestNumbers() {
        val pooled = poolUsageLimits(
            listOf(
                "Contabo" to listOf(reading("codex", "a", 10, fiveHour(20f))),
                "Hetzner" to listOf(reading("codex", "a", 20, fiveHour(60f))),
            ),
        ).single()
        assertEquals(listOf("Contabo", "Hetzner"), pooled.hosts)
        assertEquals(listOf(fiveHour(60f)), pooled.quota.windows)
        assertEquals(20L, pooled.quota.updatedAtMs)
    }

    @Test fun differentAccountsPoolsAndProvidersStayApartInDesktopOrder() {
        val pooled = poolUsageLimits(
            listOf(
                "Hetzner" to listOf(reading("codex", "b", 10, weekly(1f)), reading("antigravity", "a", 10, weekly(1f))),
                "Contabo" to listOf(
                    reading("codex", "a", 10, weekly(1f)),
                    reading("codex", "a", 10, weekly(1f), pool = "codex spark"),
                    reading("claude", "a", 10, weekly(1f)),
                ),
            ),
        )
        assertEquals(
            listOf("claude/claude/a", "antigravity/antigravity/a", "codex/codex/a", "codex/codex/b", "codex/codex spark/a"),
            pooled.map { "${it.quota.agent}/${it.quota.poolLabel}/${it.quota.accountKey}" },
        )
        assertTrue(pooled.all { it.hosts.size == 1 })
    }

    @Test fun hostsThatCannotNameTheirAccountNeverMerge() {
        val pooled = poolUsageLimits(
            listOf(
                "Contabo" to listOf(reading("antigravity", null, 10, weekly(1f))),
                "Hetzner" to listOf(reading("antigravity", null, 10, weekly(2f))),
                "Laptop" to listOf(reading("antigravity", "Contabo", 10, weekly(3f))),
            ),
        )
        assertEquals(listOf(listOf("Laptop"), listOf("Contabo"), listOf("Hetzner")), pooled.map { it.hosts })
    }

    @Test fun anOlderReadingOnlyAddsAMissingWindowThatHasNotReset() {
        val perHost = listOf(
            "Contabo" to listOf(reading("claude", "a", 10, fiveHour(40f), weekly(5f))),
            "Hetzner" to listOf(reading("claude", "a", 20, weekly(18f))),
        )
        assertEquals(listOf(fiveHour(40f), weekly(18f)), poolUsageLimits(perHost).single().quota.windows)
        assertEquals(listOf(fiveHour(40f), weekly(18f)), poolUsageLimits(perHost, 8_999).single().quota.windows)
        assertEquals(listOf(weekly(18f)), poolUsageLimits(perHost, 9_000).single().quota.windows)
    }

    @Test fun aWindowCarriedIntoANewerSnapshotLosesToALaterReading() {
        val pooled = poolUsageLimits(
            listOf(
                "Contabo" to listOf(reading("claude", "a", 30, fiveHour(10f).copy(readAtMs = 10), weekly(18f))),
                "Hetzner" to listOf(reading("claude", "a", 20, fiveHour(90f), weekly(5f))),
            ),
        )
        assertEquals(listOf(fiveHour(90f), weekly(18f)), pooled.single().quota.windows)
    }

    @Test fun aFailedReadingNeverReplacesRealNumbers() {
        val pooled = poolUsageLimits(
            listOf(
                "Contabo" to listOf(reading("codex", "a", 0).copy(error = "timed out")),
                "Hetzner" to listOf(reading("codex", "a", 5, weekly(3f))),
            ),
        ).single()
        assertNull(pooled.quota.error)
        assertEquals(listOf(weekly(3f)), pooled.quota.windows)
    }

    @Test fun windowsAreSortedShortestFirst() {
        val other = window("Monthly", QuotaWindowKind.OTHER, 1f, 900_000)
        val pooled = poolUsageLimits(listOf("Contabo" to listOf(reading("claude", "a", 1, other, weekly(1f), fiveHour(1f)))))
        assertEquals(listOf(fiveHour(1f), weekly(1f), other), pooled.single().quota.windows)
    }

    @Test fun durationsAndResetLabelsMatchDesktop() {
        val minute = 60_000L
        assertEquals("1m", formatUsageDuration(0))
        assertEquals("1m", formatUsageDuration(-minute))
        assertEquals("2h 14m", formatUsageDuration(134 * minute))
        assertEquals("3d 4h", formatUsageDuration((3 * 1_440 + 250) * minute))
        val plain = window("Weekly", QuotaWindowKind.WEEKLY, 5f, null)
        assertNull(formatResetLabel(plain, 0))
        val text = plain.copy(resetsText = "2027-01-02 23:56 CET")
        assertEquals("Resets 2027-01-02 23:56 CET", formatResetLabel(text, 0))
        val timed = text.copy(resetsAtMs = 2 * minute)
        assertEquals("Resets in 1m", formatResetLabel(timed, minute))
        assertEquals("Reset since the last reading", formatResetLabel(timed.asOf(2 * minute), 0))
        assertNull(formatReadAge(0, minute))
        assertEquals("Read 4m ago", formatReadAge(minute, 5 * minute))
    }

    @Test fun titlesNameThePoolOnlyWhenItDiffersFromTheAgent() {
        val codex = ProviderQuotaSnapshot("codex", "Codex")
        assertEquals("Codex", formatPoolTitle(codex))
        assertEquals("Codex (plus)", formatPoolTitle(codex.copy(planLabel = "plus")))
        assertEquals("Codex · Codex Spark (plus)", formatPoolTitle(codex.copy(poolLabel = "Codex Spark", planLabel = "plus")))
        assertEquals("93% left", formatRemainingPercent(fiveHour(7f)))
    }
}
