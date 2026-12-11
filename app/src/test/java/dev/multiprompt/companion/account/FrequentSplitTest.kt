package dev.multiprompt.companion.account

import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import java.math.BigDecimal
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FrequentSplitTest {
    private val hour = 60 * 60 * 1000L
    private val now = 100 * hour
    private val host = HostProfile("v", "Hetzner", "vps", username = "valentin", keySecretId = "key")
    private val mapping = mapOf(0 to host, 1 to host.copy(id = "c"))
    private val session = TmuxSession(host.id, "one", 1, 0, 0)
    private val tab = AccountTab("One", "one", 0, "Other")
    private val layout = AccountLayout(1, listOf("Other"), listOf(tab))

    @Test fun usedRoundTripsWithoutInventingAbsentValues() {
        for (used in listOf(null, 0L, now, 9_007_199_254_740_991L)) {
            val original = layout.copy(tabs = listOf(tab.copy(used = used)))
            val json = JSONObject(original.json().toString())
            assertEquals(used != null, json.getJSONArray("tabs").getJSONObject(0).has("used"))
            val parsed = AccountLayout.response(JSONObject().put("revision", 1).put("layout", json))
            assertEquals(original, parsed)
            assertEquals(used, parsed.tabs.single().used)
        }
    }

    @Test fun usedRejectsNegativeFractionalUnsafeAndNonNumericValues() {
        for (used in listOf(-1, 0.5, BigDecimal("9007199254740990.5"), 9_007_199_254_740_992L,
            Long.MAX_VALUE, "123", true, JSONObject.NULL, JSONObject())) {
            val json = layout.json()
            json.getJSONArray("tabs").getJSONObject(0).put("used", used)
            assertThrows("used=$used", IllegalArgumentException::class.java) { AccountLayout.parse(json) }
        }
        for (used in listOf(-1L, 9_007_199_254_740_992L)) {
            assertThrows(IllegalArgumentException::class.java) { layout.copy(tabs = listOf(tab.copy(used = used))).validate() }
        }
    }

    @Test fun rebaseAlwaysKeepsMaximumUsedIncludingAbsentAndUnchangedValues() {
        for (baseUsed in listOf(null, 0L, now)) {
            for (localUsed in listOf(null, now - hour, now + hour)) {
                for (remoteUsed in listOf(null, now - 2 * hour, now + 2 * hour)) {
                    val base = layout.copy(tabs = listOf(tab.copy(used = baseUsed)))
                    val edited = base.copy(tabs = listOf(tab.copy(name = "Phone", used = localUsed)))
                    val remote = base.copy(revision = 2, tabs = listOf(tab.copy(favorite = true, used = remoteUsed)))
                    val pulled = PendingLayout(base, edited).pull(remote)
                    assertEquals(listOfNotNull(baseUsed, localUsed, remoteUsed).maxOrNull(), pulled.edited.tabs.single().used)
                    assertEquals("Phone", pulled.edited.tabs.single().name)
                    assertEquals(true, pulled.edited.tabs.single().favorite)
                    assertEquals(pulled, PendingLayout.parse(JSONObject(pulled.json().toString())))
                }
            }
        }
    }

    @Test fun concurrentTabAdditionAndPutAcknowledgementKeepNewerStamps() {
        val empty = layout.copy(tabs = emptyList())
        val added = layout.stampUsed(tab.identity, now)
        val remote = layout.stampUsed(tab.identity, now + hour).copy(revision = 2)
        assertEquals(now + hour, AccountLayout.rebase(empty, added, remote).tabs.single().used)
        assertEquals(now + hour, AccountLayout.rebase(empty, remote, added).tabs.single().used)
        val later = added.stampUsed(tab.identity, now + 2 * hour)
        val ack = PendingLayout(layout, later).acknowledge(added, remote)
        assertEquals(now + 2 * hour, ack.edited.tabs.single().used)
        assertTrue(ack.dirty)
        assertFalse(ack.acknowledge(ack.edited, ack.edited.copy(revision = 3)).dirty)
    }

    @Test fun oneLookInTwelveHoursQualifiesWithInclusiveBoundaryAndFuture() {
        val newest = tab.copy(session = "elsewhere", visits = listOf(now + 2 * hour))
        for ((visits, included) in listOf(
            listOf(now - hour) to true,
            listOf(now - LOOK_WINDOW) to true,
            listOf(now - LOOK_WINDOW - 1) to false,
            listOf(now - 13 * hour, now - LOOK_WINDOW - 1) to false,
            listOf(now - 13 * hour, now - 2 * hour) to true,
            listOf(now + 1) to true,
            emptyList<Long>() to false,
            null to false,
        )) {
            val stamped = layout.copy(tabs = listOf(tab.copy(visits = visits), newest))
            assertEquals("visits=$visits", included, frequentSessions(listOf(session), stamped, mapping, now).isNotEmpty())
        }
        assertTrue(frequentSessions(listOf(session), layout.stampUsed(tab.identity, now), mapping, now).isEmpty())
        assertTrue(frequentSessions(listOf(session), null, mapping, now).isEmpty())
    }

    @Test fun usedWithoutRecentLookOrInputNeverQualifiesEvenIfNewestAnywhere() {
        for (visits in listOf(null, emptyList(), listOf(now - LOOK_WINDOW - 1))) {
            val stamped = layout.copy(tabs = listOf(tab.copy(used = now, visits = visits)))
            assertTrue(frequentSessions(listOf(session), stamped, mapping, now).isEmpty())
        }
    }

    @Test fun inputWindowIsInclusiveFutureCountsAndOldUsedDoesNot() {
        for ((input, included) in listOf(now - INPUT_WINDOW to true, now - INPUT_WINDOW - 1 to false,
            now to true, now + hour to true, null to false)) {
            val stamped = layout.copy(tabs = listOf(tab.copy(input = input, used = now)))
            assertEquals("input=$input", included, frequentSessions(listOf(session), stamped, mapping, now).isNotEmpty())
        }
    }

    @Test fun latestInputOrLookRanksAndMatchingUsesAccountHostAndCase() {
        val typedThenOpened = session.copy(name = "two", lastActivityEpochSeconds = Long.MAX_VALUE)
        val openedThenTyped = session.copy(name = "three")
        val openedLongAgo = session.copy(name = "four")
        val stamped = layout.copy(tabs = listOf(
            tab.copy(input = now - 10, visits = listOf(now - 3 * hour)),
            tab.copy(session = "two", input = now - 2 * hour, visits = listOf(now - 7 * hour, now - 5)),
            tab.copy(session = "three", input = now - 1, visits = listOf(now - hour)),
            tab.copy(session = "four", input = now - INPUT_WINDOW - 1, visits = listOf(now - 2 * hour)),
        ))
        val sessions = listOf(session.copy(name = "ONE"), typedThenOpened, openedThenTyped, openedLongAgo,
            session.copy(hostId = "c"), session.copy(name = "missing"))
        assertEquals(listOf(typedThenOpened, openedThenTyped, sessions.first(), openedLongAgo),
            frequentSessions(sessions, stamped, mapping, now))
        assertTrue(frequentSessions(sessions, stamped, emptyMap(), now).isEmpty())
    }

    @Test fun effectiveHumanInputTakesTheNewestOfTabSyncedAndServer() {
        assertNull(effectiveHumanInputMs(null, null, null))
        assertEquals(now, effectiveHumanInputMs(now - 2, now - 1, now))
        assertEquals(now, effectiveHumanInputMs(now, null, null))
        assertEquals(now, effectiveHumanInputMs(null, now, null))
        assertEquals(now, effectiveHumanInputMs(null, null, now))
    }

    @Test fun serverHumanInputQualifiesAndRanksWithoutLegacyTabOrSyncedActivity() {
        val typed = session.copy(name = "typed", multibotLastHumanInputMs = now - hour)
        val visited = session.copy(name = "visited")
        assertEquals(listOf("typed"), frequentSessions(listOf(typed, visited), null, mapping, now).map { it.name })
        assertEquals(listOf("typed"), frequentSessions(listOf(visited, typed), null, mapping, now).map { it.name })
        val visitedTab = layout.copy(tabs = listOf(tab.copy(session = "visited", visits = listOf(now - 10))))
        assertEquals(listOf("typed", "visited"), frequentSessions(listOf(visited, typed), visitedTab, mapping, now).map { it.name })
        val stale = session.copy(name = "stale", multibotLastHumanInputMs = now - INPUT_WINDOW - 1)
        assertTrue(frequentSessions(listOf(stale), null, mapping, now).isEmpty())
        assertEquals(listOf("stale"), frequentSessions(
            listOf(stale), layout.copy(tabs = listOf(tab.copy(session = "stale", visits = listOf(now - hour)))), mapping, now,
        ).map { it.name })
    }

    @Test fun decayHalvesEveryTwentyFourHoursAndHumanInputWeighsFour() {
        assertEquals(1000L, frequentScore(listOf(now), null, now))
        assertEquals(500L, frequentScore(listOf(now - 24 * hour), null, now))
        assertEquals(250L, frequentScore(listOf(now - 48 * hour), null, now))
        assertEquals(4000L, frequentScore(emptyList(), now, now))
        assertEquals(2000L, frequentScore(emptyList(), now - 24 * hour, now))
        assertTrue(frequentScore(emptyList(), now - 24 * hour, now) > frequentScore(listOf(now), null, now))
        assertEquals(1000L, frequentScore(listOf(now + 5 * hour), null, now))
        assertEquals(4000L, frequentScore(emptyList(), now + 5 * hour, now))
        assertEquals(0.0, frequentDecayWeight(now - FREQUENT_HABIT_WINDOW_MS - 1, now), 0.0)
        assertEquals(1.0, frequentDecayWeight(now + hour, now), 0.0)
    }

    @Test fun rapidDoubleClicksInsideOneMinuteBucketCountOnce() {
        val earlier = now - 2 * 60 * 1000L
        val later = earlier + 1_000L
        assertEquals(frequentScore(listOf(later), null, now), frequentScore(listOf(earlier, later), null, now))
        assertEquals(frequentScore(listOf(earlier), null, now), frequentScore(listOf(earlier, earlier), null, now))
        val chained = frequentScore(listOf(earlier, later), null, now)
        val separated = frequentScore(listOf(earlier, later + 60_000L), null, now)
        assertTrue("separate minutes must outweigh one bucket", separated > chained)
    }

    @Test fun inputWindowIsFortyEightHoursAndVisitWindowIsTwelveHours() {
        assertTrue(qualifiesForFrequent(emptyList(), now - INPUT_WINDOW, now))
        assertFalse(qualifiesForFrequent(emptyList(), now - INPUT_WINDOW - 1, now))
        assertTrue(qualifiesForFrequent(listOf(now - LOOK_WINDOW), null, now))
        assertFalse(qualifiesForFrequent(listOf(now - LOOK_WINDOW - 1), null, now))
        assertEquals(48 * 60 * 60 * 1000L, INPUT_WINDOW)
        assertEquals(12 * 60 * 60 * 1000L, LOOK_WINDOW)
        assertEquals(24 * 60 * 60 * 1000L, FREQUENT_HALF_LIFE_MS)
        assertEquals(14 * 24 * 60 * 60 * 1000L, FREQUENT_HABIT_WINDOW_MS)
    }

    @Test fun threeDistinctMinuteVisitsInsideFourteenDaysQualifyWhenOlderThanTwelveHours() {
        val habit = listOf(now - 13 * hour, now - 20 * hour, now - 30 * hour)
        assertTrue(qualifiesForFrequent(habit, null, now))
        assertFalse(qualifiesForFrequent(habit.take(2), null, now))
        assertTrue(qualifiesForFrequent(listOf(now - 13 * hour, now - 13 * hour + 1_000L, now - 20 * hour, now - 30 * hour), null, now))
        assertFalse(qualifiesForFrequent(listOf(now - 13 * hour, now - 13 * hour + 1_000L, now - 20 * hour), null, now))
        assertFalse(qualifiesForFrequent(listOf(now - FREQUENT_HABIT_WINDOW_MS - 1, now - 20 * hour, now - 30 * hour), null, now))
        assertEquals(listOf("habit"), frequentSessions(listOf(session.copy(name = "habit")),
            layout.copy(tabs = listOf(tab.copy(session = "habit", visits = habit))), mapping, now).map { it.name })
    }

    @Test fun frequentVisitsCapAtOneHundredTwentyEightWhileLegacyLayoutKeepsEight() {
        assertEquals(128, mergeFrequentVisits((1L..200L).toList()).size)
        assertEquals((73L..200L).toList(), mergeFrequentVisits((1L..200L).toList()))
        assertEquals(listOf(1L, 2L, 3L), mergeFrequentVisits(listOf(3L, 1L), null, listOf(2L, 1L)))
        assertEquals(8, mergeVisits((1L..200L).toList())!!.size)
        assertEquals((193L..200L).toList(), mergeVisits((1L..200L).toList()))
        assertNull(mergeVisits(null, null))
        assertEquals(frequentOrderKey(listOf(now - hour), now - 2), now - 2)
        assertEquals(frequentOrderKey(listOf(now - hour), null), now - hour)
    }

    @Test fun sharedV2FixtureRanksByFrecencyGammaAlphaBetaEpsilonDelta() {
        val fixture = JSONObject(javaClass.getResource("/igsh-415-frequent.json")!!.readText())
        val layout = AccountLayout.parse(fixture.getJSONObject("layout"))
        val sessions = layout.tabs.map { session.copy(name = it.session) }
        val newestFirst = frequentSessions(sessions, layout, mapping, fixture.getLong("now"))
        val screenTopToBottom = newestFirst.asReversed().map { it.name }
        val expected = fixture.getJSONArray("expected")
        assertEquals((0 until expected.length()).map { expected.getString(it) }, screenTopToBottom)
        assertEquals("gamma", screenTopToBottom.last())
    }

    @Test fun newVisitBypassesUsedThrottleEvenWhenUsedWasJustSent() {
        val received = layout.stampUsed(tab.identity, now)
        val throttle = UsedStampThrottle(received)
        val recent = received.stampUsed(tab.identity, now + 1)
        assertFalse(throttle.shouldPush(PendingLayout(received, recent)))
        val visited = recent.recordVisit(tab.identity, now)
        assertTrue(throttle.shouldPush(PendingLayout(received, visited)))
        assertFalse(throttle.shouldPush(PendingLayout(visited)))
    }

    @Test fun localStampNeverMovesBackwardsOrTouchesOtherTabs() {
        val original = layout.copy(tabs = listOf(tab.copy(used = now + hour), tab.copy(session = "two")))
        assertEquals(original, original.stampUsed(tab.identity, now))
        val stamped = original.stampUsed(tab.identity, now + 2 * hour)
        assertEquals(now + 2 * hour, stamped.tabs[0].used)
        assertEquals(original.tabs[1], stamped.tabs[1])
        assertEquals(original, original.stampUsed("0:missing", now))
    }

    @Test fun throttleUsesStrictTenMinuteBoundaryPerTabAndLastSentOrReceivedNotLastLocalStamp() {
        val received = layout.stampUsed(tab.identity, now)
        val throttle = UsedStampThrottle(received)
        for (delta in listOf(1L, 599_999L, 600_000L, 600_001L)) {
            val pending = PendingLayout(received, received.stampUsed(tab.identity, now + delta))
            assertEquals(delta > 600_000, throttle.shouldPush(pending))
        }
        val sent = received.stampUsed(tab.identity, now + 600_001)
        throttle.observe(sent)
        assertFalse(throttle.shouldPush(PendingLayout(received, sent)))
        assertFalse(throttle.shouldPush(PendingLayout(received, sent.stampUsed(tab.identity, now + 1_200_001))))
        assertTrue(throttle.shouldPush(PendingLayout(received, sent.stampUsed(tab.identity, now + 1_200_002))))
        throttle.observe(received)
        assertFalse(throttle.shouldPush(PendingLayout(received, sent)))
        val newerRemote = received.stampUsed(tab.identity, now + hour)
        throttle.observe(newerRemote)
        assertFalse(throttle.shouldPush(PendingLayout(received, sent)))
        val twoTabs = received.copy(tabs = received.tabs + tab.copy(session = "two"))
        assertTrue(throttle.shouldPush(PendingLayout(twoTabs, twoTabs.stampUsed("0:two", now))))
    }

    @Test fun throttleAllowsFirstStampAndDoesNotDelayOtherLayoutEdits() {
        val throttle = UsedStampThrottle(layout)
        assertTrue(throttle.shouldPush(PendingLayout(layout, layout.stampUsed(tab.identity, now))))
        val received = layout.stampUsed(tab.identity, now)
        throttle.observe(received)
        val recent = received.stampUsed(tab.identity, now + 1)
        assertFalse(throttle.shouldPush(PendingLayout(received, recent)))
        assertTrue(throttle.shouldPush(PendingLayout(received, recent.setFavorite(tab.identity, true))))
        assertTrue(throttle.shouldPush(PendingLayout(received, recent.renameTab(tab.identity, "New"))))
        assertTrue(throttle.shouldPush(PendingLayout(received, recent.closeTab(tab.identity))))
        assertFalse(throttle.shouldPush(PendingLayout(received)))
        assertFalse(throttle.shouldPush(PendingLayout(layout, layout.stampUsed(tab.identity, 0))))
    }

    @Test fun frequentFollowsFavoritesByDefaultAndLeadsOnlyWhenAsked() {
        assertFalse(AppUiState().frequentFirst)
        assertTrue(AppUiState(accountLayout = layout.copy(settings = mapOf("frequent_first" to true))).frequentFirst)
        assertFalse(AppUiState(accountLayout = layout.copy(settings = mapOf("frequent" to true))).frequentFirst)
        val splits = listOf(null, "Other", "Frequent")
        for (right in listOf(false, true)) {
            assertEquals(FREQUENT_SPLIT_ID, inboxSplitIds(splits, right, frequentFirst = true).first())
            val displayed = inboxSplitIds(splits, right)
            assertEquals(displayed.indexOf(FAVORITES_SPLIT_ID) + if (right) -1 else 1, displayed.indexOf(FREQUENT_SPLIT_ID))
            assertEquals(1, displayed.count { it == FREQUENT_SPLIT_ID })
            assertEquals(if (right) splits.asReversed() else splits,
                displayed.filterNot { it == FAVORITES_SPLIT_ID || it == FREQUENT_SPLIT_ID })
        }
        assertThrows(IllegalArgumentException::class.java) { layout.copy(workspaces = listOf(FREQUENT_SPLIT_ID)).validate() }
    }
}
