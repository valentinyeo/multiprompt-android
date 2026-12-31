package dev.multiprompt.companion.ui

import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.account.PROACTIVE_WORKSPACE_ID
import dev.multiprompt.companion.account.SyncFrequentActivity
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.SessionWorker
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.room.RoomEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartSectionsTest {
    private val now = 1_800_000_000_000L
    private val old = now - IDLE_SESSION_CUTOFF_MS
    private val recent = now - 60L * 60L * 1_000L
    private val all = SmartSectionsConfig(enabled = true)

    private fun chat(name: String, atMs: Long) = TmuxSession(
        "h", name, 1, 0, atMs / 1_000L, multibotSessionId = name, multibotAgent = "claude", multibotUpdatedAtMs = atMs,
    )

    private fun TmuxSession.proactive(enabled: Boolean = true) =
        copy(multibotProactive = MultibotProactiveConfig(enabled = enabled, intervalMins = 60))

    private fun key(name: String) = SessionReadStore.key("h", name)

    private fun names(groups: List<SessionGroup<TmuxSession>>) = groups.map { group -> group.name to group.items.map { it.name } }

    @Test fun startsOffWithEverySectionReady() {
        assertEquals(SmartSectionsConfig(enabled = false, unread = true, proactive = true, idle = true), SmartSectionsConfig())
        SmartSection.entries.forEach { assertFalse(it.label, SmartSectionsConfig().shows(it)) }
        SmartSection.entries.forEach { assertTrue(it.label, all.shows(it)) }
        assertTrue(SmartSectionsConfig(true, unread = false, proactive = false, idle = false).shows(SmartSection.ACTIVE))
    }

    @Test fun sectionsKeepDesktopIdsAndOrderAndOnlyIdleStartsCollapsed() {
        assertEquals(
            listOf("__smart_unread__", "__smart_active__", "__smart_proactive__", "__smart_idle__"),
            SmartSection.entries.map { it.id },
        )
        assertEquals(listOf("Unread", "Active", "Proactive", "Idle"), SmartSection.entries.map { it.label })
        assertEquals(listOf(SmartSection.IDLE), SmartSection.entries.filter { it.collapsedByDefault })
        SmartSection.entries.forEach { assertEquals(it, SmartSection.fromId(it.id)) }
        assertNull(SmartSection.fromId("Runners"))
        assertEquals(setOf(SmartSection.IDLE.groupKey), collapsedSmartSectionKeys(emptyMap()))
        assertEquals(
            setOf(SmartSection.UNREAD.groupKey),
            collapsedSmartSectionKeys(mapOf(SmartSection.IDLE.id to false, SmartSection.UNREAD.id to true)),
        )
    }

    @Test fun onlyThePlainAllListIsSplit() {
        assertTrue(all.appliesTo(null, unreadOnly = false, searching = false))
        assertFalse(SmartSectionsConfig().appliesTo(null, unreadOnly = false, searching = false))
        listOf("Work", FAVORITES_SPLIT_ID, FREQUENT_SPLIT_ID, PROACTIVE_WORKSPACE_ID).forEach {
            assertFalse(it, all.appliesTo(it, unreadOnly = false, searching = false))
        }
        assertFalse(all.appliesTo(null, unreadOnly = true, searching = false))
        assertFalse(all.appliesTo(null, unreadOnly = false, searching = true))
    }

    @Test fun unreadWinsThenProactiveThenIdleThenActive() {
        assertEquals(SmartSection.UNREAD, all.sectionFor(unread = true, proactive = true, idleSleeping = true))
        assertEquals(SmartSection.PROACTIVE, all.sectionFor(unread = false, proactive = true, idleSleeping = true))
        assertEquals(SmartSection.IDLE, all.sectionFor(unread = false, proactive = false, idleSleeping = true))
        assertEquals(SmartSection.ACTIVE, all.sectionFor(unread = false, proactive = false, idleSleeping = false))
        assertEquals(SmartSection.PROACTIVE, all.copy(unread = false).sectionFor(unread = true, proactive = true, idleSleeping = false))
    }

    @Test fun aDisabledSectionSendsItsChatsToActive() {
        val chats = listOf(chat("fresh", recent), chat("new", recent), chat("auto", old).proactive(), chat("old", old))
        val unread = setOf(key("new"))
        assertEquals(
            listOf("Unread" to listOf("new"), "Active" to listOf("fresh"), "Proactive" to listOf("auto"), "Idle" to listOf("old")),
            names(smartSectionGroups(chats, all, unread, now)),
        )
        assertEquals(
            listOf("Active" to listOf("fresh", "new"), "Proactive" to listOf("auto"), "Idle" to listOf("old")),
            names(smartSectionGroups(chats, all.copy(unread = false), unread, now)),
        )
        assertEquals(
            listOf("Unread" to listOf("new"), "Active" to listOf("fresh", "auto"), "Idle" to listOf("old")),
            names(smartSectionGroups(chats, all.copy(proactive = false), unread, now)),
        )
        assertEquals(
            listOf("Unread" to listOf("new"), "Active" to listOf("fresh", "old"), "Proactive" to listOf("auto")),
            names(smartSectionGroups(chats, all.copy(idle = false), unread, now)),
        )
        assertTrue(smartSectionGroups(emptyList(), all, unread, now).isEmpty())
    }

    @Test fun showingASectionWhileOffTurnsOnThatSectionAlone() {
        val none = SmartSectionsConfig(enabled = true, unread = false, proactive = false, idle = false)
        val alone = mapOf(
            SmartSection.UNREAD to none.copy(unread = true),
            SmartSection.PROACTIVE to none.copy(proactive = true),
            SmartSection.IDLE to none.copy(idle = true),
        )
        alone.forEach { (section, expected) ->
            val config = SmartSectionsConfig().withSection(section, true)
            assertEquals(expected, config)
            assertEquals(setOf(section, SmartSection.ACTIVE), SmartSection.entries.filter { config.shows(it) }.toSet())
            assertTrue(config.appliesTo(null, unreadOnly = false, searching = false))
            assertEquals(SmartSectionsConfig(), SmartSectionsConfig().withSection(section, false))
        }
        assertEquals(SmartSectionsConfig(), SmartSectionsConfig().withSection(SmartSection.ACTIVE, true))
    }

    @Test fun hidingTheLastSectionReturnsToTheFlatListAndTurningOnRestoresAll() {
        val off = listOf(SmartSection.UNREAD, SmartSection.PROACTIVE, SmartSection.IDLE)
            .fold(all) { config, section -> config.withSection(section, false) }
        assertEquals(SmartSectionsConfig(enabled = false, unread = false, proactive = false, idle = false), off)
        assertFalse(off.appliesTo(null, unreadOnly = false, searching = false))
        assertFalse(off.copy(enabled = true).appliesTo(null, unreadOnly = false, searching = false))
        assertEquals(all, off.withEnabled(true))
    }

    @Test fun turningSmartSectionsOffAndOnKeepsTheChosenSections() {
        val chosen = all.copy(proactive = false)
        assertEquals(chosen.copy(enabled = false), chosen.withEnabled(false))
        assertEquals(chosen, chosen.withEnabled(false).withEnabled(true))
    }

    @Test fun hidingASectionLeavesTheRest() {
        assertEquals(all.copy(unread = false), all.withSection(SmartSection.UNREAD, false))
        assertEquals(all.copy(proactive = false), all.withSection(SmartSection.PROACTIVE, false))
        assertEquals(all, all.withSection(SmartSection.ACTIVE, false))
    }

    private fun held(
        chats: List<TmuxSession>,
        pinned: Pair<String, SmartSection>?,
        active: String?,
        unread: Set<String> = emptySet(),
        config: SmartSectionsConfig = all,
    ) = names(smartSectionGroups(chats, config, unread, now, activeSessionKey = active, pinnedSmartSection = pinned))

    @Test fun anOpenChatStaysInItsSectionUntilTheUserSwitchesAway() {
        val chats = listOf(chat("fresh", recent), chat("open", recent))
        for (section in listOf(SmartSection.UNREAD, SmartSection.IDLE)) {
            val pinned = key("open") to section
            assertEquals(
                setOf(section.label to listOf("open"), "Active" to listOf("fresh")),
                held(chats, pinned, key("open")).toSet(),
            )
            val released = listOf("Active" to listOf("fresh", "open"))
            assertEquals(released, held(chats, pinned, key("fresh")))
            assertEquals(released, held(chats, pinned, null))
            assertEquals(released, held(chats, null, key("open")))
        }
        assertEquals(
            listOf("Active" to listOf("fresh", "open")),
            held(chats, key("open") to SmartSection.IDLE, key("open"), config = all.copy(idle = false)),
        )
    }

    @Test fun aFreshAlertMovesAHeldChatUpToUnread() {
        val chats = listOf(chat("open", recent))
        assertEquals(
            listOf("Unread" to listOf("open")),
            held(chats, key("open") to SmartSection.IDLE, key("open"), unread = setOf(key("open"))),
        )
    }

    @Test fun openingAnUnreadOrIdleChatCapturesItsSection() {
        val open = AppUiState(smartSectionsConfig = all, smartSectionCollapsed = mapOf(SmartSection.IDLE.id to false))
        val unread = open.copy(unreadSessionKeys = setOf(key("c")))
        assertEquals(key("c") to SmartSection.UNREAD, capturePinnedSmartSection(unread, chat("c", recent), now))
        assertEquals(key("c") to SmartSection.IDLE, capturePinnedSmartSection(open, chat("c", old), now))
        assertNull(capturePinnedSmartSection(open, chat("c", recent), now))
        assertNull(capturePinnedSmartSection(open, chat("c", old).proactive(), now))
        listOf(
            unread.copy(smartSectionsConfig = SmartSectionsConfig()),
            unread.copy(selectedWorkspaceId = "Work"),
            unread.copy(unreadOnly = true),
        ).forEach {
            assertNull(capturePinnedSmartSection(it.copy(pinnedSmartSection = key("c") to SmartSection.UNREAD), chat("c", recent), now))
        }
    }

    @Test fun aCollapsedSectionNeverHoldsAChat() {
        val state = AppUiState(smartSectionsConfig = all)
        assertNull(capturePinnedSmartSection(state, chat("c", old), now))
        val unread = state.copy(
            unreadSessionKeys = setOf(key("c")),
            smartSectionCollapsed = mapOf(SmartSection.UNREAD.id to true),
            pinnedSmartSection = key("c") to SmartSection.IDLE,
        )
        assertNull(capturePinnedSmartSection(unread, chat("c", old), now))
    }

    @Test fun reselectingAHeldChatKeepsItsSectionUnlessItIsUnreadAgain() {
        val held = AppUiState(smartSectionsConfig = all, pinnedSmartSection = key("c") to SmartSection.IDLE)
        assertEquals(key("c") to SmartSection.IDLE, capturePinnedSmartSection(held, chat("c", recent), now))
        assertEquals(
            key("c") to SmartSection.UNREAD,
            capturePinnedSmartSection(held.copy(unreadSessionKeys = setOf(key("c"))), chat("c", recent), now),
        )
        assertNull(capturePinnedSmartSection(held, chat("other", recent), now))
    }

    @Test fun smartHeadersHaveTheirOwnKeysAndCannotBeRenamed() {
        val groups = smartSectionGroups(listOf(chat("fresh", recent)), all, emptySet(), now)
        assertEquals("smart:__smart_active__", SessionGroups.key(groups.single()))
        assertNull(SessionGroups.renameTarget(groups.single()))
        assertEquals("Active", SessionGroups.renameTarget(SessionGroup("Active", listOf("a"))))
    }

    @Test fun roomsSitInActiveInBothListDirections() {
        val room = RoomEntry(id = "r1", name = "Yard", updatedAtMs = recent, members = emptyList(), hostId = "h")
        val groups = smartSectionGroups(listOf(chat("new", recent), chat("old", old)), all, setOf(key("new")), now)
        val down = InboxTimeline.interleaveGroups(groups, listOf(room), reversed = false)
        assertEquals(listOf(SmartSection.UNREAD, SmartSection.ACTIVE, SmartSection.IDLE), down.map { it.smart })
        assertTrue(down[1].items.single() is InboxRow.Room)
        val up = InboxTimeline.interleaveGroups(groups.asReversed(), listOf(room), reversed = true)
        assertEquals(listOf(SmartSection.IDLE, SmartSection.ACTIVE, SmartSection.UNREAD), up.map { it.smart })
        assertEquals(groups.map { it.smart }, InboxTimeline.interleaveGroups(groups, emptyList(), reversed = false).map { it.smart })
    }

    @Test fun aReadQuietChatSleepsAtTwentyFourHours() {
        val session = chat("old", old)
        assertTrue(isSessionIdleSleeping(session, unread = false, nowMs = now))
        assertFalse(isSessionIdleSleeping(session, unread = false, nowMs = now - 1L))
        assertFalse(isSessionIdleSleeping(session, unread = true, nowMs = now))
        assertFalse(isSessionIdleSleeping(session, unread = false, nowMs = now, dueReminder = true))
        assertFalse(isSessionIdleSleeping(session, unread = false, nowMs = now, lastUsedMs = old + 1L))
        assertTrue(isSessionIdleSleeping(session.proactive(enabled = false), unread = false, nowMs = now))
        listOf(
            session.copy(multibotWorking = true),
            session.copy(multibotSubworkers = listOf(SessionWorker(1L, "worker"))),
            session.copy(multibotWaitingForPermission = true),
            session.copy(multibotBlockedReason = "Needs login"),
            session.copy(multibotUpdatedAtMs = old + 1L),
            session.copy(multibotLastAssistantMs = old + 1L),
            session.copy(multibotLastHumanInputMs = old + 1L),
            session.proactive(),
            chat("unknown", 0L),
        ).forEachIndexed { index, awake ->
            assertFalse("case $index", isSessionIdleSleeping(awake, unread = false, nowMs = now))
        }
    }

    @Test fun openingOrMessagingAChatWakesIt() {
        val session = chat("old", old)
        val state = AppUiState()
        assertEquals(setOf(key("old")), idleSleepingKeys(listOf(session), state, now))
        listOf(
            state.copy(sessionInteractionEpochSeconds = mapOf(key("old") to recent / 1_000L)),
            state.copy(syncedFrequentActivity = mapOf(key("old") to SyncFrequentActivity(visits = listOf(recent)))),
            state.copy(syncedFrequentActivity = mapOf(key("old") to SyncFrequentActivity(lastInputMs = recent))),
            state.copy(reminderDueSessionKeys = setOf(key("old"))),
            state.copy(unreadSessionKeys = setOf(key("old"))),
        ).forEach { assertTrue(idleSleepingKeys(listOf(session), it, now).isEmpty()) }
    }

    @Test fun sleepingRowsFadeAndSelectedRowsStayCrisp() {
        assertEquals(
            SessionRowTone(SessionRowTitle.MUTED, 0.65f),
            sessionRowTone(isSelected = false, isIdleSleeping = true, muted = false, recede = true),
        )
        assertEquals(
            SessionRowTone(SessionRowTitle.PRIMARY, 1f),
            sessionRowTone(isSelected = true, isIdleSleeping = true, muted = false, recede = false),
        )
        assertEquals(
            SessionRowTone(SessionRowTitle.MUTED, 1f),
            sessionRowTone(isSelected = false, isIdleSleeping = false, muted = true, recede = true),
        )
        assertEquals(
            SessionRowTone(SessionRowTitle.SECONDARY, 1f),
            sessionRowTone(isSelected = false, isIdleSleeping = false, muted = false, recede = true),
        )
        assertEquals(
            SessionRowTone(SessionRowTitle.PRIMARY, 1f),
            sessionRowTone(isSelected = false, isIdleSleeping = false, muted = false, recede = false),
        )
    }

    @Test fun pinnedChatsLeaveTheirSectionsAndSitOnTopInPinOrder() {
        val news = chat("news", recent)
        val auto = chat("auto", old).proactive()
        val sleeper = chat("sleeper", old)
        val chats = listOf(sleeper, news, auto, chat("fresh", recent), chat("unread", recent), chat("checker", old).proactive(), chat("old", old))
        val unread = setOf(key("news"), key("unread"))
        val pinned = listOf(sleeper, news, auto)
        val expected = listOf(
            "Pinned" to listOf("sleeper", "news", "auto"),
            "Unread" to listOf("unread"),
            "Active" to listOf("fresh"),
            "Proactive" to listOf("checker"),
            "Idle" to listOf("old"),
        )
        val groups = smartSectionGroups(chats, all, unread, now, pinned)
        assertEquals(expected, names(groups))
        assertEquals(SessionGroups.PINNED_KEY, SessionGroups.key(groups.first()))
        assertEquals(SmartSection.entries.toList(), groups.drop(1).map { it.smart })
        assertEquals(expected.reversed(), names(smartSectionGroups(chats, all, unread, now, pinned, atEnd = true)))
        assertEquals(listOf("Pinned" to listOf("news")), names(smartSectionGroups(listOf(news), all, unread, now, listOf(news))))
    }

    @Test fun roomsKeepPinnedAtTheTopInBothListDirections() {
        val room = RoomEntry(id = "r1", name = "Yard", updatedAtMs = recent, members = emptyList(), hostId = "h")
        val pin = chat("pin", old)
        val chats = listOf(pin, chat("old", old))
        val down = InboxTimeline.interleaveGroups(smartSectionGroups(chats, all, emptySet(), now, listOf(pin)), listOf(room), reversed = false)
        assertEquals(listOf("Pinned", "Active", "Idle"), down.map { it.name })
        val up = InboxTimeline.interleaveGroups(
            smartSectionGroups(chats, all, emptySet(), now, listOf(pin), atEnd = true), listOf(room), reversed = true,
        )
        assertEquals(listOf("Idle", "Active", "Pinned"), up.map { it.name })
        val onlyPins = listOf(SessionGroup("Pinned", listOf(pin), pinned = true))
        assertEquals(listOf("Pinned", null), InboxTimeline.interleaveGroups(onlyPins, listOf(room), reversed = false).map { it.name })
        assertEquals(listOf(null, "Pinned"), InboxTimeline.interleaveGroups(onlyPins, listOf(room), reversed = true).map { it.name })
    }

    @Test fun aChatPinnedInTheOpenSplitNeverSleeps() {
        val session = chat("old", old)
        val inAll = AppUiState(sessions = listOf(session), allPinnedSessionKeys = listOf(key("old")))
        val inWorkspaces = AppUiState(sessions = listOf(session), pinnedSessionKeys = listOf(key("old")))
        fun sleeping(state: AppUiState) = idleSleepingKeys(listOf(session), state, now)
        assertEquals(emptySet<String>(), sleeping(inAll))
        assertEquals(setOf(key("old")), sleeping(inAll.copy(selectedWorkspaceId = "Work")))
        assertEquals(setOf(key("old")), sleeping(inWorkspaces))
        assertEquals(emptySet<String>(), sleeping(inWorkspaces.copy(selectedWorkspaceId = "Work")))
    }
}
