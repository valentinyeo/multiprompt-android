package dev.multiprompt.companion.account

import dev.multiprompt.companion.data.InboxSplitFilter
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class InboxExcludedSyncTest {

    private val now = 1_700_000_000_000L
    private val account = "account-1"
    private val work = "hetzner vps:claude:work"

    private val profile = HostProfile(
        id = "host-1",
        label = "Hetzner VPS",
        hostname = "vps.example",
        username = "dev",
    )

    private val mapping = mapOf(0 to profile)

    private fun chat(name: String, hostId: String = "host-1") = TmuxSession(
        hostId = hostId,
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 1,
        multibotSessionId = "session-$name",
        multibotAgent = "claude",
    )

    private fun key(name: String, hostId: String = "host-1") = SessionReadStore.key(hostId, name)

    private fun live(id: String, clock: Long = 10L) = SyncEntity(id, clock, null, true)

    private fun tombstone(id: String, clock: Long = 20L) = SyncEntity(id, clock, clock, null)

    private fun applied(
        snapshot: SyncSnapshot,
        sessions: List<TmuxSession>,
        profiles: List<HostProfile> = listOf(profile),
        hosts: Map<Int, HostProfile> = mapping,
    ) = MultibotSyncApply.apply(snapshot, profiles, null, hosts, sessions, now)

    private fun tempDir(): File = Files.createTempDirectory("inbox-excluded").toFile()

    private fun localState(
        sessions: List<TmuxSession>,
        excluded: Set<String> = emptySet(),
        included: Set<String> = emptySet(),
    ) = MultibotLocalState.build(
        layout = null,
        profiles = listOf(profile),
        mapping = mapping,
        sessions = sessions,
        pinnedKeys = emptyList(),
        syncedInboxExcluded = excluded,
        syncedInboxIncluded = included,
    )

    private class Server(start: SyncSnapshot = SyncSnapshot.EMPTY) : MultibotSyncTransport {
        var state = start
        val pushes = mutableListOf<SyncSnapshot>()

        override fun send(method: String, url: String, token: String, json: ByteArray?, png: ByteArray?): MultibotSyncReply {
            if (method == "GET") return MultibotSyncReply(200, state.encoded(), "application/json")
            val pushed = SyncSnapshot.parse(json!!)
            pushes += pushed
            state = MultibotSyncMerge.merge(pushed, state)
            return MultibotSyncReply(200, state.encoded(), "application/json")
        }
    }

    private fun engine(transport: MultibotSyncTransport, journal: MultibotSyncStore) = MultibotSyncEngine(
        MultibotSyncClient(transport, "https://account.example", MultibotSyncTokens({ "token" }, {})),
        journal,
        MultibotFaviconStore(tempDir()),
        { now },
    )

    @Test
    fun liveInboxExcludedEntryExcludesOnlyTheMatchingChat() {
        val result = applied(
            SyncSnapshot(inboxExcluded = mapOf(work to live(work))),
            listOf(chat("work"), chat("other")),
        )
        assertEquals(setOf(key("work")), result.inboxExcludedSessionKeys)
        assertTrue(result.inboxIncludedSessionKeys.isEmpty())
        assertTrue(isInboxExcludedSession(chat("work"), result.inboxExcludedSessionKeys))
        assertFalse(isInboxExcludedSession(chat("other"), result.inboxExcludedSessionKeys))
    }

    @Test
    fun aFalseOrTombstonedEntryNeverExcludesTheChat() {
        val off = applied(SyncSnapshot(inboxExcluded = mapOf(work to SyncEntity(work, 10L, null, false))), listOf(chat("work")))
        assertTrue(off.inboxExcludedSessionKeys.isEmpty())
        assertTrue(off.inboxIncludedSessionKeys.isEmpty())
        val restored = applied(SyncSnapshot(inboxExcluded = mapOf(work to tombstone(work))), listOf(chat("work")))
        assertTrue(restored.inboxExcludedSessionKeys.isEmpty())
        assertEquals(setOf(key("work")), restored.inboxIncludedSessionKeys)
        assertFalse(isInboxExcludedSession(chat("work"), restored.inboxExcludedSessionKeys))
    }

    @Test
    fun aLiveEntryWinsOverATombstoneForTheSameChat() {
        val result = applied(
            SyncSnapshot(
                inboxExcluded = mapOf(
                    work to live(work),
                    "Hetzner VPS:claude:work" to tombstone("Hetzner VPS:claude:work"),
                ),
            ),
            listOf(chat("work")),
        )
        assertEquals(setOf(key("work")), result.inboxExcludedSessionKeys)
        assertTrue(result.inboxIncludedSessionKeys.isEmpty())
    }

    @Test
    fun aDesktopHostLabelThatDiffersFromAndroidStillExcludesTheChat() {
        val desktopHost = SyncHostValue("VPS", "vps.example", "dev", 22, true)
        val result = applied(
            SyncSnapshot(
                hosts = mapOf("VPS" to SyncEntity("VPS", 10L, null, desktopHost.json())),
                inboxExcluded = mapOf("vps:claude:work" to live("vps:claude:work")),
            ),
            listOf(chat("work")),
        )
        assertEquals(setOf(key("work")), result.inboxExcludedSessionKeys)
    }

    @Test
    fun anUnknownDesktopHostResolvesTheExclusionByItsUniqueMultibotId() {
        val unknown = HostProfile(
            id = "host-9",
            label = "Desktop Box",
            hostname = "other.example",
            username = "root",
            backend = HostBackend.MULTIBOT,
        )
        val result = applied(
            SyncSnapshot(inboxExcluded = mapOf("local:claude:session-work" to live("local:claude:session-work"))),
            listOf(chat("work", hostId = "host-9")),
            profiles = listOf(profile, unknown),
            hosts = mapOf(0 to profile, 1 to unknown),
        )
        assertEquals(setOf(key("work", "host-9")), result.inboxExcludedSessionKeys)
    }

    @Test
    fun anAmbiguousMultibotIdNeverGuessesWhichChatToExclude() {
        val result = applied(
            SyncSnapshot(inboxExcluded = mapOf("local:claude:session-work" to live("local:claude:session-work"))),
            listOf(chat("work"), chat("work", hostId = "host-9")),
        )
        assertTrue(result.inboxExcludedSessionKeys.isEmpty())
    }

    @Test
    fun localStateExportsTheExclusionUnderItsCanonicalKey() {
        val local = localState(listOf(chat("work")), excluded = setOf(key("work")))
        assertEquals(setOf(work), local.inboxExcluded)
        assertTrue(local.inboxIncluded.isEmpty())
        val exported = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, now)
        assertTrue(exported.inboxExcluded.getValue(work).value == true)
        assertFalse(exported.inboxExcluded.getValue(work).deleted)
        assertEquals(now, exported.inboxExcluded.getValue(work).updatedAtMs)
    }

    @Test
    fun restoringAChatTombstonesItAndKeepsUnrelatedDesktopKeys() {
        val previous = SyncSnapshot(
            inboxExcluded = mapOf(
                work to live(work, 10L),
                "desktop box:codex:keep" to live("desktop box:codex:keep", 11L),
            ),
        )
        val local = localState(listOf(chat("work")), included = setOf(key("work")))
        assertEquals(setOf(work), local.inboxIncluded)
        assertTrue(local.inboxExcluded.isEmpty())
        val exported = MultibotSyncExport.snapshot(
            previous = previous,
            local = local.copy(removedInboxExcluded = setOf(work)),
            now = now,
        )
        assertTrue(exported.inboxExcluded.getValue(work).deleted)
        assertNull(exported.inboxExcluded.getValue(work).value)
        assertEquals(previous.inboxExcluded.getValue("desktop box:codex:keep"), exported.inboxExcluded["desktop box:codex:keep"])
    }

    @Test
    fun anUnchangedLiveExclusionKeepsItsClock() {
        val previous = MultibotSyncExport.snapshot(
            SyncSnapshot.EMPTY,
            localState(listOf(chat("work")), excluded = setOf(key("work"))),
            1_000L,
        )
        val again = MultibotSyncExport.snapshot(previous, localState(listOf(chat("work")), excluded = setOf(key("work"))), 9_999L)
        assertEquals(1_000L, again.inboxExcluded.getValue(work).updatedAtMs)
    }

    @Test
    fun aTombstoneAlreadyOnTheServerIsNotRewritten() {
        val previous = SyncSnapshot(inboxExcluded = mapOf(work to tombstone(work, 500L)))
        val exported = MultibotSyncExport.snapshot(
            previous,
            localState(listOf(chat("work")), included = setOf(key("work"))).copy(removedInboxExcluded = setOf(work)),
            now,
        )
        assertEquals(previous.inboxExcluded.getValue(work), exported.inboxExcluded.getValue(work))
    }

    @Test
    fun exportLeavesExclusionsItDoesNotOwnUntouched() {
        val previous = SyncSnapshot(inboxExcluded = mapOf("desktop box:codex:keep" to live("desktop box:codex:keep", 11L)))
        val exported = MultibotSyncExport.snapshot(previous, SyncLocalState(), now)
        assertEquals(previous.inboxExcluded, exported.inboxExcluded)
    }

    @Test
    fun enginePushesALiveExclusionAndJournalsIt() {
        val journal = MultibotSyncStore(tempDir())
        val server = Server()
        val run = engine(server, journal).run(account, localState(listOf(chat("work")), excluded = setOf(key("work"))))
        assertTrue(run is SyncRun.Done)
        val pushed = server.pushes.single().inboxExcluded.getValue(work)
        assertTrue(pushed.value == true)
        assertFalse(pushed.deleted)
        assertTrue(journal.load(account)!!.inboxExcluded.containsKey(work))
        assertEquals(setOf(key("work")), applied(server.state, listOf(chat("work"))).inboxExcludedSessionKeys)
    }

    @Test
    fun engineRoundTripRestoresAndAppliesTheTombstoneBackAsIncluded() {
        val journal = MultibotSyncStore(tempDir())
        val start = MultibotSyncExport.snapshot(
            SyncSnapshot.EMPTY,
            localState(listOf(chat("work")), excluded = setOf(key("work"))),
            1_000L,
        )
        val server = Server(start)
        journal.save(account, start)
        val run = engine(server, journal).run(account, localState(listOf(chat("work")), included = setOf(key("work"))))
        assertTrue(run is SyncRun.Done)
        assertTrue(server.pushes.single().inboxExcluded.getValue(work).deleted)
        val reapplied = applied((run as SyncRun.Done).merged, listOf(chat("work")))
        assertTrue(reapplied.inboxExcludedSessionKeys.isEmpty())
        assertEquals(setOf(key("work")), reapplied.inboxIncludedSessionKeys)
        assertTrue(journal.load(account)!!.inboxExcluded.getValue(work).deleted)
    }

    @Test
    fun engineNeverClobbersADesktopExclusionItDoesNotOwn() {
        val journal = MultibotSyncStore(tempDir())
        val start = SyncSnapshot(inboxExcluded = mapOf("desktop box:codex:keep" to live("desktop box:codex:keep", 11L)))
        val server = Server(start)
        journal.save(account, start)
        val run = engine(server, journal).run(account, localState(listOf(chat("work")), excluded = setOf(key("work"))))
        assertTrue(run is SyncRun.Done)
        val merged = (run as SyncRun.Done).merged
        assertTrue(merged.inboxExcluded.getValue("desktop box:codex:keep").value == true)
        assertTrue(merged.inboxExcluded.getValue(work).value == true)
    }

    @Test
    fun exclusionHidesTheChatFromEveryInboxSplitButSearchStillFindsIt() {
        val sessions = listOf(chat("work"), chat("other"))
        val excluded = setOf(key("work"))
        fun count(keys: Set<String>) = InboxSplitFilter.activeSessionCount(
            sessions = sessions,
            splitId = null,
            archivedKeys = emptySet(),
            sessionWorkspaceIds = emptyMap(),
            isMuted = { false },
            isExcluded = { isHiddenFromInbox(it, keys) },
        )
        assertEquals(1, count(excluded))
        assertEquals(2, count(emptySet()))
        assertEquals(listOf("other"), sessions.filterNot { isHiddenFromInbox(it, excluded) }.map { it.name })
        assertEquals(
            listOf("work", "other"),
            sessions.filterNot { isHiddenFromInbox(it, excluded, searching = true) }.map { it.name },
        )
    }

    @Test
    fun anExcludedChatLosesItsUnreadBadgeUntilTheTombstoneArrives() {
        val excluded = applied(SyncSnapshot(inboxExcluded = mapOf(work to live(work))), listOf(chat("work")))
        val unread = setOf(key("work"), key("other"))
        assertEquals(setOf(key("other")), unread.filterNot { it in excluded.inboxExcludedSessionKeys }.toSet())
        val restored = applied(SyncSnapshot(inboxExcluded = mapOf(work to tombstone(work))), listOf(chat("work")))
        assertEquals(unread, unread.filterNot { it in restored.inboxExcludedSessionKeys }.toSet())
    }
}
