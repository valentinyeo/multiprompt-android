package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession

object MultibotRewind {
    private val SUPPORTED_AGENTS = setOf("claude", "antigravity", "codex")

    fun supports(agent: String): Boolean = agent.lowercase() in SUPPORTED_AGENTS

    fun canRewind(session: TmuxSession?, message: ChatHistoryMessage): Boolean {
        if (session == null || !session.isMultibot || !supports(session.multibotAgent)) return false
        if (message.role != "user" || message.pending) return false
        if (message.multibot == null) return false
        if (message.requestId.isBlank()) return false
        return message.delivery == null
    }

    fun applyRewoundSession(
        session: TmuxSession,
        event: MultibotProtocol.Event.SessionRewound,
    ): TmuxSession {
        val nextId = event.newSessionId?.takeIf { it.isNotBlank() } ?: session.multibotSessionId
        val nextPath = event.newSourcePath?.takeIf { it.isNotBlank() } ?: session.multibotSourcePath
        return session.copy(
            name = if (nextId != session.multibotSessionId) nextId else session.name,
            multibotSessionId = nextId,
            multibotSourcePath = nextPath,
        )
    }
}
