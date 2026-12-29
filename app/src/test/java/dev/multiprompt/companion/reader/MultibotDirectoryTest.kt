package dev.multiprompt.companion.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class MultibotDirectoryTest {
    private val previous = MultibotSessionSummary("old", "claude", "Chat", "/repo", "/old.jsonl", 1000, false)
    private val updated = previous.copy(id = "new", agent = "codex", sourcePath = "/new.jsonl")
    private val other = previous.copy(id = "other")

    @Test fun spawningBeforeSwitchingKeepsTheReplacementOnlyOnce() {
        val initial = listOf(previous.toTmuxSession("host"), other.toTmuxSession("host"))
        val spawned = MultibotDirectory.sessions(initial, MultibotProtocol.Event.SessionSpawned(updated), "host")
        val switched = MultibotDirectory.sessions(spawned, MultibotProtocol.Event.HarnessSwitched(previous, updated), "host")

        assertEquals(listOf(other.toTmuxSession("host"), updated.toTmuxSession("host")), switched)
        assertEquals(switched.size, switched.distinctBy { it.name }.size)
    }

    @Test fun switchingBeforeSpawningAlsoKeepsTheReplacementOnlyOnce() {
        val initial = listOf(previous.toTmuxSession("host"))
        val switched = MultibotDirectory.sessions(initial, MultibotProtocol.Event.HarnessSwitched(previous, updated), "host")
        val spawned = MultibotDirectory.sessions(switched, MultibotProtocol.Event.SessionSpawned(updated), "host")

        assertEquals(listOf(updated.toTmuxSession("host")), spawned)
    }

    @Test fun forkingAddsTheNewChatOnceAndKeepsTheSource() {
        val initial = listOf(previous.toTmuxSession("host"))
        val event = MultibotProtocol.Event.SessionForked("old", previous.copy(id = "fork", title = "Chat (fork)"))
        val forked = MultibotDirectory.sessions(initial, event, "host")

        assertEquals(initial + event.session.toTmuxSession("host"), forked)
        assertEquals(forked, MultibotDirectory.sessions(forked, event, "host"))
    }

    @Test fun sessionSnapshotsRemoveDuplicateIds() {
        val event = MultibotProtocol.Event.Sessions(listOf(previous, previous, other, other))
        val sessions = MultibotDirectory.sessions(emptyList(), event, "host")

        assertEquals(listOf(previous.toTmuxSession("host"), other.toTmuxSession("host")), sessions)
        assertEquals(sessions.size, sessions.distinctBy { it.name }.size)
    }
}
