package dev.multiprompt.companion.data

import android.content.Context
import dev.multiprompt.companion.ui.PaletteUsage
import org.json.JSONArray
import org.json.JSONObject

class CommandPaletteStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun record(commandId: String, nowMs: Long = System.currentTimeMillis()) {
        val usage = usage().toMutableMap()
        val current = usage[commandId] ?: PaletteUsage()
        usage[commandId] = PaletteUsage(count = current.count + 1, lastUsedAtMs = nowMs)
        val capped = usage.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, PaletteUsage>> { it.value.count }
                    .thenByDescending { it.value.lastUsedAtMs },
            )
            .take(MAX_ENTRIES)
            .associate { it.key to it.value }
        preferences.edit()
            .putString(KEY_LAST_USED, commandId)
            .putString(KEY_USAGE, encode(capped))
            .apply()
    }

    fun lastUsedId(): String? = preferences.getString(KEY_LAST_USED, null)?.takeIf { it.isNotBlank() }

    fun usage(): Map<String, PaletteUsage> = decode(preferences.getString(KEY_USAGE, null))

    companion object {
        const val PREFERENCES = "command_palette"
        const val KEY_LAST_USED = "last_used_id"
        const val KEY_USAGE = "usage"
        const val MAX_ENTRIES = 100

        fun encode(usage: Map<String, PaletteUsage>): String {
            val array = JSONArray()
            usage.forEach { (id, entry) ->
                array.put(
                    JSONObject()
                        .put("id", id)
                        .put("count", entry.count)
                        .put("lastUsedAtMs", entry.lastUsedAtMs),
                )
            }
            return array.toString()
        }

        fun decode(raw: String?): Map<String, PaletteUsage> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val array = JSONArray(raw)
                buildMap {
                    for (index in 0 until array.length()) {
                        if (size >= MAX_ENTRIES) break
                        val item = array.optJSONObject(index) ?: continue
                        val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                        put(id, PaletteUsage(item.optInt("count", 0), item.optLong("lastUsedAtMs", 0L)))
                    }
                }
            }.getOrDefault(emptyMap())
        }
    }
}
