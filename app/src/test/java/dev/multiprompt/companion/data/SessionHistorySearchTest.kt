package dev.multiprompt.companion.data

import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotSearchHit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionHistorySearchTest {
    private fun chat(id: String, hostId: String = "bot", activity: Long = 100, archived: Boolean = false) = TmuxSession(
        hostId = hostId, name = id, windows = 1, attachedClients = 0, lastActivityEpochSeconds = activity,
        multibotSessionId = id, multibotAgent = "claude", multibotSourcePath = "/p-$id.jsonl", multibotArchived = archived,
    )

    private val hosts = listOf(
        HostProfile("bot", "VPS", "example.com", username = "user", backend = HostBackend.MULTIBOT),
        HostProfile("legacy", "Old VPS", "old.example.com", username = "user"),
    )

    @Test
    fun onlyLiveMultibotChatsAreSearched() {
        val targets = SessionHistorySearch.targets(
            listOf(
                chat("newest", activity = 900),
                chat("archived", activity = 800, archived = true),
                chat("legacy-chat", hostId = "legacy", activity = 700),
                TmuxSession("bot", "plain", 1, 0, 600),
                chat("older", activity = 500),
            ),
            hosts,
        )

        assertEquals(listOf("newest", "older"), targets.map { it.name })
    }

    @Test
    fun aShortQueryRunsNoDaemonSearch() {
        assertEquals(emptyList<SessionHistoryHit>(), runBlocking { SessionHistorySearch.results(listOf(chat("s1")), "a") { error("must not search") } })
        assertEquals(2, SessionHistorySearch.MIN_QUERY_CHARS)
    }

    @Test
    fun hitsCarryTheChatTheyCameFrom() {
        val targets = listOf(chat("s1"), chat("s2"))
        val hits = runBlocking { SessionHistorySearch.results(targets, "needle") { session ->
            if (session.name != "s2") emptyList() else listOf(MultibotSearchHit("m1", 10, "needle in a haystack", "assistant"))
        } }

        assertEquals(1, hits.size)
        assertEquals("s2", hits.single().session.name)
        assertEquals("needle in a haystack", hits.single().label)
        assertEquals(SessionReadStore.key("bot", "s2"), hits.single().key)
    }

    @Test
    fun hitsAreCollectedAcrossEveryMatchingChat() {
        val targets = listOf(chat("s1"), chat("s2", activity = 50), chat("s3", activity = 40))
        val asked = mutableListOf<String>()
        val hits = runBlocking { SessionHistorySearch.results(targets, "needle") { session ->
            asked += session.name
            listOf(MultibotSearchHit("${session.name}-1", 1, "needle ${session.name}"))
        } }

        assertEquals(listOf("s1", "s2", "s3"), asked)
        assertEquals(listOf("s1", "s2", "s3"), hits.map { it.session.name })
        assertEquals(3, SessionHistorySearch.matchedKeys(hits).size)
    }

    @Test
    fun aChatWithNoHitsDoesNotStopTheSearch() {
        val targets = listOf(chat("s1"), chat("s2", activity = 50))
        val hits = runBlocking { SessionHistorySearch.results(targets, "needle") { session ->
            if (session.name == "s1") emptyList() else listOf(MultibotSearchHit("m2", 2, "needle"))
        } }

        assertEquals(listOf("s2"), hits.map { it.session.name })
    }

    @Test
    fun theHitListStopsAtTheCapAndSearchesNoFurtherChats() {
        val targets = (1..20).map { chat("s$it", activity = (100 - it).toLong()) }
        val asked = mutableListOf<String>()
        val hits = runBlocking { SessionHistorySearch.results(targets, "needle") { session ->
            asked += session.name
            (0 until 50).map { MultibotSearchHit("${session.name}-$it", it.toLong(), "needle $it") }
        } }

        assertEquals(SessionHistorySearch.MAX_HITS, hits.size)
        assertEquals(listOf("s1"), asked)
        assertTrue(hits.all { it.session.name == "s1" })
        assertTrue(SessionHistorySearch.targets((1..20).map { chat("s$it", activity = it.toLong()) }, hosts).size <= SessionHistorySearch.MAX_CHATS)
    }

    @Test
    fun theBannerCountsEarlierMessages() {
        assertEquals("", SessionHistorySearch.describe(0))
        assertEquals("1 earlier message", SessionHistorySearch.describe(1))
        assertEquals("4 earlier messages", SessionHistorySearch.describe(4))
        assertEquals(
            setOf(SessionReadStore.key("bot", "s1"), SessionReadStore.key("bot", "s2")),
            SessionHistorySearch.matchedKeys(
                listOf(
                    SessionHistoryHit(chat("s1"), MultibotSearchHit("m1", 0, "a")),
                    SessionHistoryHit(chat("s1"), MultibotSearchHit("m2", 1, "b")),
                    SessionHistoryHit(chat("s2"), MultibotSearchHit("m3", 2, "c")),
                ),
            ),
        )
    }
}
