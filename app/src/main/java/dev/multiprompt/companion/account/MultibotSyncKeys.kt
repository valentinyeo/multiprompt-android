package dev.multiprompt.companion.account

import dev.multiprompt.companion.model.TmuxSession

object MultibotSyncKeys {
    fun canonical(hostLabel: String, session: TmuxSession): String = "$hostLabel:${agent(session)}:${session.name}"

    fun agent(session: TmuxSession): String = when {
        session.isMultibot && session.multibotAgent.isNotBlank() -> session.multibotAgent
        else -> session.agent?.hostProvider ?: session.agent?.label?.lowercase() ?: "shell"
    }
}
