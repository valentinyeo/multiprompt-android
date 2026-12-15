package dev.multiprompt.companion.data

import dev.multiprompt.companion.account.AccountHostMap
import dev.multiprompt.companion.account.AccountLayout
import dev.multiprompt.companion.account.SyncFrequentActivity
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.model.Workspace
import java.util.Locale

object SessionSearch {
    fun newestFirst(
        sessions: List<TmuxSession>,
        interactionEpochSeconds: Map<String, Long> = emptyMap(),
        layout: AccountLayout? = null,
        mapping: Map<Int, HostProfile> = emptyMap(),
        frequentActivity: Map<String, SyncFrequentActivity> = emptyMap(),
        lifecycles: Map<String, SessionLifecycle> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis(),
    ): List<TmuxSession> = sessions
        .map { session -> session to rank(session, interactionEpochSeconds, layout, mapping, frequentActivity, lifecycles, nowMillis) }
        .sortedWith(
            compareByDescending<Pair<TmuxSession, Rank>> { it.second.used }
                .thenBy { it.second.position }
                .thenComparator { a, b ->
                    if (a.first.isMultibot && b.first.isMultibot) compareMultibot(a.first, b.first)
                    else compareLegacy(a.first, b.first)
                },
        )
        .map { it.first }

    private fun compareMultibot(a: TmuxSession, b: TmuxSession): Int {
        if (a.multibotWorking != b.multibotWorking) return if (a.multibotWorking) -1 else 1
        val host = a.hostId.compareTo(b.hostId)
        return if (host != 0) host else a.name.compareTo(b.name)
    }

    private fun compareLegacy(a: TmuxSession, b: TmuxSession): Int {
        val waiting = SessionReadStore.waitingForReply(a).compareTo(SessionReadStore.waitingForReply(b))
        if (waiting != 0) return -waiting
        val workspace = a.workspaceName.compareTo(b.workspaceName)
        if (workspace != 0) return workspace
        val sessionId = compareHostSessionId(a, b)
        if (sessionId != 0) return sessionId
        val host = a.hostId.compareTo(b.hostId)
        return if (host != 0) host else a.name.compareTo(b.name)
    }

    private fun compareHostSessionId(a: TmuxSession, b: TmuxSession): Int {
        val na = a.hostSessionId.toLongOrNull()
        val nb = b.hostSessionId.toLongOrNull()
        return if (na != null && nb != null) na.compareTo(nb) else a.hostSessionId.compareTo(b.hostSessionId)
    }

    private data class Rank(val used: Long, val position: Int)

    private fun rank(
        session: TmuxSession,
        interactionEpochSeconds: Map<String, Long>,
        layout: AccountLayout?,
        mapping: Map<Int, HostProfile>,
        frequentActivity: Map<String, SyncFrequentActivity> = emptyMap(),
        lifecycles: Map<String, SessionLifecycle> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis(),
    ): Rank {
        val sessionKey = SessionReadStore.key(session.hostId, session.name)
        val tab = layout?.let { AccountHostMap.tabFor(session, it, mapping) }
        val layoutUsed = (tab?.used ?: 0L) / 1000
        val localUsed = interactionEpochSeconds[sessionKey] ?: 0L
        val position = if (layout != null && tab != null) layout.tabs.indexOf(tab) else Int.MAX_VALUE
        val used = if (session.isMultibot) {
            val activity = frequentActivity[sessionKey]
            val syncedVisitMs = maxOf(activity?.lastInputMs ?: 0L, activity?.visits?.maxOrNull() ?: 0L)
            val lastActivityMs = session.multibotLastAssistantMs ?: session.multibotUpdatedAtMs
            val lastVisitMs = maxOf(
                localUsed * 1000L,
                layoutUsed * 1000L,
                session.multibotLastHumanInputMs ?: 0L,
                syncedVisitMs,
            )
            val lifecycle = lifecycles[sessionKey]
            val wakeMs = lifecycle?.let { it.remindAtMs?.takeIf { at -> at <= nowMillis } ?: it.wokeAtMs } ?: 0L
            maxOf(lastActivityMs, lastVisitMs, wakeMs)
        } else {
            maxOf(localUsed, layoutUsed) * 1000L
        }
        return Rank(used, position)
    }

    fun paletteTextMatchRank(text: String, query: String): Int {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return 0
        val t = text.lowercase(Locale.ROOT)
        if (t.length < q.length) return 0
        return when {
            t == q -> EXACT
            t.startsWith(q) -> PREFIX
            t.indices.any { i -> !t[i].isWhitespace() && (i == 0 || !t[i - 1].isLetterOrDigit()) && t.startsWith(q, i) } -> WORD_START
            q in t -> SUBSTRING
            else -> 0
        }
    }

    fun matchRank(session: TmuxSession, query: String): Int {
        val fields = paletteFields(session)
        val phrase = fields.maxOf { paletteTextMatchRank(it, query) }
        if (phrase > 0) return phrase
        val terms = query.trim().split(WHITESPACE).filter(String::isNotBlank)
        if (terms.size < 2) return 0
        return terms.minOf { term -> fields.maxOf { paletteTextMatchRank(it, term) } }
    }

    fun rankPalette(
        sessions: List<TmuxSession>,
        query: String,
        interactionEpochSeconds: Map<String, Long> = emptyMap(),
        layout: AccountLayout? = null,
        mapping: Map<Int, HostProfile> = emptyMap(),
    ): List<TmuxSession> = sessions
        .map { session -> Triple(session, matchRank(session, query), rank(session, interactionEpochSeconds, layout, mapping).used) }
        .filter { it.second > 0 }
        .sortedWith(
            compareByDescending<Triple<TmuxSession, Int, Long>> { it.second }
                .thenByDescending { it.third }
                .thenBy { it.first.displayName.lowercase(Locale.ROOT) },
        )
        .map { it.first }

    fun rankWorkspaces(workspaces: List<Workspace>, archivedIds: Set<String>, query: String): List<Workspace> = workspaces
        .map { it to paletteTextMatchRank(it.name, query) }
        .filter { it.second > 0 }
        .sortedWith(
            compareBy<Pair<Workspace, Int>> { it.first.id in archivedIds }
                .thenByDescending { it.second }
                .thenBy { it.first.name.lowercase(Locale.ROOT) },
        )
        .map { it.first }

    private fun paletteFields(session: TmuxSession): List<String> = listOf(
        session.displayName,
        session.name,
        session.workingDirectory.trimEnd('/').substringAfterLast('/'),
        session.agent.label,
    )

    fun matches(
        session: TmuxSession,
        query: String,
        hostLabel: String = "",
        workspaceName: String = "",
    ): Boolean {
        val terms = query
            .trim()
            .lowercase(Locale.ROOT)
            .split(WHITESPACE)
            .filter(String::isNotBlank)
        if (terms.isEmpty()) return true

        val searchable = listOf(
            session.displayName,
            session.name,
            session.title,
            session.preview,
            session.workingDirectory,
            session.agent.label,
            hostLabel,
            workspaceName,
        ).joinToString("\n").lowercase(Locale.ROOT)
        return terms.all { term -> term in searchable }
    }

    private const val EXACT = 4
    private const val PREFIX = 3
    private const val WORD_START = 2
    private const val SUBSTRING = 1
    private val WHITESPACE = Regex("\\s+")
}
