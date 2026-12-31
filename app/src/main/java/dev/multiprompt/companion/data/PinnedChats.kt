package dev.multiprompt.companion.data

import android.content.Context
import dev.multiprompt.companion.model.TmuxSession
import org.json.JSONArray

object PinnedChats {
    const val PIN_LABEL = "Pin to top"
    const val UNPIN_LABEL = "Unpin"

    fun key(hostId: String, sessionName: String): String = SessionReadStore.key(hostId, sessionName)

    fun key(session: TmuxSession): String = key(session.hostId, session.name)

    fun isPinned(pinnedKeys: List<String>, session: TmuxSession): Boolean = key(session) in pinnedKeys

    fun pin(pinnedKeys: List<String>, key: String): List<String> {
        if (key.isBlank() || key in pinnedKeys) return pinnedKeys
        return pinnedKeys + key
    }

    fun unpin(pinnedKeys: List<String>, key: String): List<String> =
        pinnedKeys.filterNot { it == key }

    fun rename(pinnedKeys: List<String>, from: String, to: String): List<String> =
        pinnedKeys.map { if (it == from) to else it }.distinct()

    fun removeHost(pinnedKeys: List<String>, hostId: String): List<String> {
        val prefix = SessionReadStore.key(hostId, "")
        return pinnedKeys.filterNot { it.startsWith(prefix) }
    }

    fun prune(pinnedKeys: List<String>, hostId: String, listedNames: Collection<String>): List<String> {
        if (pinnedKeys.isEmpty()) return pinnedKeys
        val prefix = SessionReadStore.key(hostId, "")
        val listed = listedNames.mapTo(mutableSetOf()) { key(hostId, it) }
        return pinnedKeys.filterNot { it.startsWith(prefix) && it !in listed }
    }

    fun <T> order(items: List<T>, pinnedKeys: List<String>, keyOf: (T) -> String, atEnd: Boolean = false): List<T> {
        if (pinnedKeys.isEmpty() || items.size <= 1) return items
        val position = pinnedKeys.withIndex().associate { (index, key) -> key to index }
        val pinned = items.filter { keyOf(it) in position }.sortedBy { position.getValue(keyOf(it)) }
        if (pinned.isEmpty()) return items
        val unpinned = items.filter { keyOf(it) !in position }
        return if (atEnd) unpinned + pinned.asReversed() else pinned + unpinned
    }

    fun order(sessions: List<TmuxSession>, pinnedKeys: List<String>, atEnd: Boolean = false): List<TmuxSession> =
        order(sessions, pinnedKeys, ::key, atEnd)

    fun encode(pinnedKeys: List<String>): String {
        val array = JSONArray()
        pinnedKeys.filter(String::isNotBlank).distinct().forEach(array::put)
        return array.toString()
    }

    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val value = array.opt(index) as? String ?: continue
                    if (value.isNotBlank() && value !in this) add(value)
                }
            }
        }.getOrDefault(emptyList())
    }
}

class PinnedChatStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): List<String> = PinnedChats.decode(preferences.getString(KEY, null))

    fun pin(session: TmuxSession): List<String> = save(PinnedChats.pin(load(), PinnedChats.key(session)))

    fun unpin(session: TmuxSession): List<String> = save(PinnedChats.unpin(load(), PinnedChats.key(session)))

    fun loadAll(): List<String> = PinnedChats.decode(preferences.getString(ALL_KEY, null))

    fun pinInAll(session: TmuxSession): List<String> = saveAll(PinnedChats.pin(loadAll(), PinnedChats.key(session)))

    fun unpinInAll(session: TmuxSession): List<String> = saveAll(PinnedChats.unpin(loadAll(), PinnedChats.key(session)))

    fun migrateSession(previous: TmuxSession, updated: TmuxSession): List<String> {
        val from = PinnedChats.key(previous)
        val to = PinnedChats.key(updated)
        return updateBoth { keys -> if (from == to || from !in keys) keys else PinnedChats.rename(keys, from, to) }
    }

    fun removeHost(hostId: String): List<String> = updateBoth { PinnedChats.removeHost(it, hostId) }

    fun applySynced(pins: Map<String, Boolean>): List<String> {
        val current = load()
        var next = current
        pins.forEach { (key, pinned) ->
            next = if (pinned) PinnedChats.pin(next, key) else PinnedChats.unpin(next, key)
        }
        return if (next == current) current else save(next)
    }

    fun prune(listedNames: Map<String, Collection<String>>): List<String> = updateBoth { current ->
        listedNames.entries.fold(current) { keys, (hostId, names) -> PinnedChats.prune(keys, hostId, names) }
    }

    private fun updateBoth(change: (List<String>) -> List<String>): List<String> {
        val all = loadAll()
        change(all).takeIf { it != all }?.let(::saveAll)
        val current = load()
        val next = change(current)
        return if (next == current) current else save(next)
    }

    private fun save(keys: List<String>): List<String> = write(KEY, keys)

    private fun saveAll(keys: List<String>): List<String> = write(ALL_KEY, keys)

    private fun write(preferenceKey: String, keys: List<String>): List<String> {
        preferences.edit().putString(preferenceKey, PinnedChats.encode(keys)).apply()
        return keys
    }

    private companion object {
        const val PREFS_NAME = "pinned_chats"
        const val KEY = "pinned_keys_json"
        const val ALL_KEY = "all_pinned_keys_json"
    }
}
