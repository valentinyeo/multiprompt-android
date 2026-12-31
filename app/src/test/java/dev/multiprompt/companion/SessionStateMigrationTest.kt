package dev.multiprompt.companion

import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.ui.SmartSection
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionStateMigrationTest {
    private val previous = TmuxSession("host", "old", 1, 0, 0, title = "Claude")
    private val updated = previous.copy(name = "new", title = "Codex")
    private val otherHost = updated.copy(hostId = "other-host")
    private val from = SessionReadStore.key(previous.hostId, previous.name)
    private val to = SessionReadStore.key(updated.hostId, updated.name)
    private val otherKey = SessionReadStore.key(otherHost.hostId, otherHost.name)

    @Test fun anAlreadySpawnedReplacementHasUniqueSessionsPinsAndSwipeOrder() {
        val state = AppUiState(
            sessions = listOf(previous, updated.copy(title = "Spawned"), otherHost, updated),
            readerSession = previous,
            userSelectedSessionKey = from,
            pinnedSmartSection = from to SmartSection.IDLE,
            unreadSessionKeys = setOf(from),
            unreadCounts = mapOf(from to 3),
            repliedSessionKeys = setOf(from),
            archivedSessionKeys = setOf(from),
            pinnedSessionKeys = listOf(from, otherKey, to, from),
            allPinnedSessionKeys = listOf(otherKey, from, to),
            sessionWorkspaceIds = mapOf(from to "workspace"),
            exportedSessionWorkspaces = mapOf(from to "workspace"),
            sessionInteractionEpochSeconds = mapOf(from to 42L),
            waitingIdleObservations = mapOf(from to 2),
            readerSwipeOrder = listOf(otherKey, to, from, to),
        )

        val migrated = state.migrateSession(previous, updated)

        assertEquals(listOf(updated, otherHost), migrated.sessions)
        assertEquals(listOf(to, otherKey), migrated.sessions.map { SessionReadStore.key(it.hostId, it.name) })
        assertEquals(listOf(to, otherKey), migrated.pinnedSessionKeys)
        assertEquals(listOf(otherKey, to), migrated.allPinnedSessionKeys)
        assertEquals(listOf(otherKey, to), migrated.readerSwipeOrder)
        assertEquals(updated, migrated.readerSession)
        assertEquals(to, migrated.userSelectedSessionKey)
        assertEquals(Pair(to, SmartSection.IDLE), migrated.pinnedSmartSection)
        assertEquals(setOf(to), migrated.unreadSessionKeys)
        assertEquals(mapOf(to to 3), migrated.unreadCounts)
        assertEquals(setOf(to), migrated.repliedSessionKeys)
        assertEquals(setOf(to), migrated.archivedSessionKeys)
        assertEquals(mapOf(to to "workspace"), migrated.sessionWorkspaceIds)
        assertEquals(mapOf(to to "workspace"), migrated.exportedSessionWorkspaces)
        assertEquals(mapOf(to to 42L), migrated.sessionInteractionEpochSeconds)
        assertEquals(mapOf(to to 2), migrated.waitingIdleObservations)
        assertEquals(migrated, migrated.migrateSession(previous, updated))
    }

    @Test fun anAlreadyReplacedSessionIsNotLostWhenThePreviousIdIsAbsent() {
        val state = AppUiState(
            sessions = listOf(otherHost, updated.copy(title = "Spawned"), updated),
            pinnedSessionKeys = listOf(from, to),
            readerSwipeOrder = listOf(to, from),
        )

        val migrated = state.migrateSession(previous, updated)

        assertEquals(listOf(otherHost, updated), migrated.sessions)
        assertEquals(listOf(to), migrated.pinnedSessionKeys)
        assertEquals(listOf(to), migrated.readerSwipeOrder)
    }

    @Test fun aSwitchWithoutASpawnEventKeepsTheReplacementInThePreviousPosition() {
        val state = AppUiState(sessions = listOf(previous, otherHost))

        assertEquals(listOf(updated, otherHost), state.migrateSession(previous, updated).sessions)
    }

    @Test fun aSwitchWithTheSameIdUpdatesMetadataWithoutDuplicatingTheSession() {
        val replacement = previous.copy(title = "Codex")
        val state = AppUiState(
            sessions = listOf(previous, otherHost, previous),
            pinnedSessionKeys = listOf(from, from, otherKey),
            readerSwipeOrder = listOf(otherKey, from, from),
        )

        val migrated = state.migrateSession(previous, replacement)

        assertEquals(listOf(replacement, otherHost), migrated.sessions)
        assertEquals(listOf(from, otherKey), migrated.pinnedSessionKeys)
        assertEquals(listOf(otherKey, from), migrated.readerSwipeOrder)
    }

    @Test fun sessionsCannotMigrateAcrossHosts() {
        val state = AppUiState(sessions = listOf(previous, otherHost), pinnedSessionKeys = listOf(from))

        assertEquals(state, state.migrateSession(previous, otherHost))
    }
}
