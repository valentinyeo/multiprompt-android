package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession

object MultibotMentions {
    data class Target(val hostId: String, val sessionId: String, val label: String)

    private val SESSION = Regex("[A-Za-z0-9_.:-]{1,64}")
    private const val MAX_NAME = 192
    private const val MAX_ID = 65
    private const val FENCE = "```"

    fun chats(sessions: List<TmuxSession>, hosts: List<HostProfile>, current: TmuxSession): List<MentionChat> {
        val multibotHosts = hosts.filter { it.backend == HostBackend.MULTIBOT }
        if (multibotHosts.isEmpty()) return emptyList()
        val qualified = multibotHosts.size > 1
        return sessions
            .filter { it.isMultibot && it.multibotAgent != "shell" && !it.multibotArchived && SESSION.matches(it.name) }
            .mapNotNull { session ->
                val host = multibotHosts.firstOrNull { it.id == session.hostId } ?: return@mapNotNull null
                val name = session.displayName.trim().takeIf { it.isNotEmpty() && it.length < MAX_NAME } ?: return@mapNotNull null
                MentionChat(name, session.name, session.hostId, session.workspaceColor, host.label.takeIf { qualified }.orEmpty(), session.multibotRepoFaviconHash)
            }
            .distinct()
    }

    fun targets(
        text: String,
        picks: List<MentionChat>,
        chats: List<MentionChat>,
        currentHostId: String,
        currentSessionId: String,
    ): List<Target> {
        if (text.isEmpty() || (picks.isEmpty() && chats.isEmpty())) return emptyList()
        val names = (picks + chats).map { it.name }.filter(String::isNotEmpty).distinct().sortedByDescending(String::length)
        val used = BooleanArray(picks.size)
        val found = LinkedHashSet<Target>()
        var index = 0
        while (index < text.length) {
            if (text[index] != '@' || (index > 0 && !text[index - 1].isWhitespace())) {
                index++
                continue
            }
            val marker = markerAt(text, index)
            val name = marker?.first ?: nameAt(text, index, names)
            if (name == null) {
                index++
                continue
            }
            var end = index + 1 + name.length
            if (marker != null) end = text.indexOf('}', index + 1 + name.length + 1) + 1
            if (end <= index) {
                index++
                continue
            }
            if (excluded(text, index)) {
                index = end
                continue
            }
            resolve(name, marker?.second, picks, used, chats)?.let(found::add)
            index = end
        }
        return found.filterNot { it.sessionId == currentSessionId && it.hostId == currentHostId }.filter { it.sessionId.isNotBlank() }
    }

    private fun resolve(
        name: String,
        id: String?,
        picks: List<MentionChat>,
        used: BooleanArray,
        chats: List<MentionChat>,
    ): Target? {
        for (index in picks.indices) {
            val pick = picks[index]
            if (used[index] || pick.name != name) continue
            if (id != null && pick.session != id) continue
            used[index] = true
            return Target(pick.hostId, pick.session, pick.name)
        }
        val matches = chats.filter { it.name == name && (id == null || it.session == id) }
            .distinctBy { it.hostId to it.session }
        if (matches.size != 1) return null
        val chat = matches.single()
        return Target(chat.hostId, chat.session, chat.name)
    }

    private fun markerAt(text: String, pos: Int): Pair<String, String>? {
        val first = text.getOrNull(pos + 1) ?: return null
        if (first == '{' || first.isWhitespace()) return null
        var end = pos + 1
        while (end < text.length && text[end] != '{' && text[end] != '\n' && text[end] != '\r' && end - pos <= MAX_NAME) end++
        if (end >= text.length || text[end] != '{' || text[end - 1].isWhitespace()) return null
        val close = text.indexOf('}', end + 1).takeIf { it > end && it - end <= MAX_ID } ?: return null
        val id = text.substring(end + 1, close)
        if (!SESSION.matches(id)) return null
        return text.substring(pos + 1, end) to id
    }

    private fun nameAt(text: String, pos: Int, names: List<String>): String? = names.firstOrNull { name ->
        text.startsWith(name, pos + 1) && (pos + 1 + name.length).let { next -> next == text.length || text[next].isWhitespace() }
    }

    private fun excluded(text: String, at: Int): Boolean {
        val lineStart = if (at == 0) 0 else text.lastIndexOf('\n', at - 1) + 1
        val prefix = text.substring(lineStart, at).trimStart()
        if (prefix.startsWith(">")) return true
        if (prefix.startsWith(FENCE)) return true
        var fence = false
        var start = 0
        while (start < lineStart) {
            val end = text.indexOf('\n', start).takeIf { it >= 0 } ?: text.length
            if (text.substring(start, end).trim().startsWith(FENCE)) fence = !fence
            start = end + 1
        }
        return fence
    }
}
