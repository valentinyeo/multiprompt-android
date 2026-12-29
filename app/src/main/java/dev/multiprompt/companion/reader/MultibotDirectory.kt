package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.TmuxSession

object MultibotDirectory {
    fun sessions(previous: List<TmuxSession>, event: MultibotProtocol.Event, hostId: String): List<TmuxSession> = when (event) {
        is MultibotProtocol.Event.Sessions -> event.sessions.map { it.toTmuxSession(hostId) }.distinctBy { it.name }
        is MultibotProtocol.Event.SessionSpawned -> replace(previous, event.session.id, event.session.toTmuxSession(hostId))
        is MultibotProtocol.Event.SessionForked -> replace(previous, event.session.id, event.session.toTmuxSession(hostId))
        is MultibotProtocol.Event.SessionUpdated -> replace(previous, event.session.id, event.session.toTmuxSession(hostId))
        is MultibotProtocol.Event.HarnessSwitched -> replace(previous, event.previous.id, event.session.toTmuxSession(hostId))
        is MultibotProtocol.Event.SessionArchived -> previous.map {
            if (it.name == event.sessionId) it.copy(multibotArchived = event.archived) else it
        }
        else -> previous
    }

    private fun replace(previous: List<TmuxSession>, name: String, session: TmuxSession): List<TmuxSession> =
        previous.filterNot { it.name == name || it.name == session.name } + session
}
