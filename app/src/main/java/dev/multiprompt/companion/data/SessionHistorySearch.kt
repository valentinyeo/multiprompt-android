package dev.multiprompt.companion.data

import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.MultibotSearchHit

data class SessionHistoryHit(val session: TmuxSession, val hit: MultibotSearchHit) {
    val key: String get() = SessionReadStore.key(session.hostId, session.name)
    val label: String get() = hit.snippet.ifBlank { session.displayName }
}

object SessionHistorySearch {
    const val MIN_QUERY_CHARS = 2
    const val MAX_CHATS = 6
    const val MAX_HITS = 20

    fun targets(sessions: List<TmuxSession>, hosts: List<HostProfile>): List<TmuxSession> {
        val multibot = hosts.filter { it.backend == HostBackend.MULTIBOT }.mapTo(HashSet()) { it.id }
        return sessions
            .filter { it.hostId in multibot && it.isMultibot && !it.multibotArchived }
            .distinctBy { SessionReadStore.key(it.hostId, it.name) }
            .sortedByDescending { it.lastActivityEpochSeconds }
            .take(MAX_CHATS)
    }

    suspend fun results(targets: List<TmuxSession>, query: String, search: suspend (TmuxSession) -> List<MultibotSearchHit>): List<SessionHistoryHit> {
        val needle = query.trim()
        if (needle.length < MIN_QUERY_CHARS) return emptyList()
        val hits = ArrayList<SessionHistoryHit>()
        for (session in targets) {
            if (hits.size >= MAX_HITS) break
            val found = search(session)
            for (hit in found) {
                hits += SessionHistoryHit(session, hit)
                if (hits.size >= MAX_HITS) break
            }
        }
        return hits.take(MAX_HITS)
    }

    fun matchedKeys(hits: List<SessionHistoryHit>): Set<String> = hits.mapTo(HashSet()) { it.key }

    fun describe(count: Int): String = when (count) {
        0 -> ""
        1 -> "1 earlier message"
        else -> "$count earlier messages"
    }
}
