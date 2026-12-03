package dev.multiprompt.companion.account

import dev.multiprompt.companion.model.TmuxSession
import java.util.Locale

object MultibotSyncKeys {
    fun canonical(hostLabel: String, session: TmuxSession): String =
        "${normHost(hostLabel)}:${normAgent(session)}:${normSid(session)}"

    fun agent(session: TmuxSession): String = when {
        session.isMultibot && session.multibotAgent.isNotBlank() -> session.multibotAgent
        else -> session.agent?.hostProvider ?: session.agent?.label?.lowercase() ?: "shell"
    }

    private fun normHost(hostLabel: String): String =
        hostLabel.trim().ifEmpty { "local" }.lowercase(Locale.ROOT).replace(':', '_')

    private fun normAgent(session: TmuxSession): String =
        agent(session).trim().ifEmpty { "claude" }.lowercase(Locale.ROOT).replace(':', '_')

    private fun normSid(session: TmuxSession): String = session.name.trim()
}
