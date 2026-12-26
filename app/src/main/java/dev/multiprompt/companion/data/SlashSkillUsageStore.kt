package dev.multiprompt.companion.data

import android.content.Context
import dev.multiprompt.companion.model.SlashSkillFrecency
import dev.multiprompt.companion.model.SlashSkillUsage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

class SlashSkillUsageStore(context: Context) {
    private val preferences = context.getSharedPreferences("slash_skill_usage", Context.MODE_PRIVATE)
    private val _usage = MutableStateFlow(decode(preferences.getString(KEY, null)))
    val usage: StateFlow<Map<String, SlashSkillUsage>> = _usage.asStateFlow()

    @Synchronized
    fun record(names: Collection<String>, nowMs: Long = System.currentTimeMillis()) {
        val updated = names.fold(_usage.value) { usage, name -> SlashSkillFrecency.record(usage, name, nowMs) }
        if (updated == _usage.value) return
        _usage.value = updated
        preferences.edit().putString(KEY, encode(updated)).apply()
    }

    private fun encode(usage: Map<String, SlashSkillUsage>): String {
        val json = JSONObject()
        usage.toSortedMap().forEach { (name, entry) ->
            json.put(name, JSONObject().put(COUNT, entry.count).put(LAST_USED, entry.lastUsedMs))
        }
        return json.toString()
    }

    private fun decode(raw: String?): Map<String, SlashSkillUsage> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            buildMap<String, SlashSkillUsage> {
                for (name in json.keys()) {
                    val entry = json.optJSONObject(name) ?: continue
                    val count = entry.optInt(COUNT)
                    if (count > 0) put(name, SlashSkillUsage(count, entry.optLong(LAST_USED)))
                }
            }
        }.getOrDefault(emptyMap())
    }

    private companion object {
        const val KEY = "slash_command_usage"
        const val COUNT = "count"
        const val LAST_USED = "last_used_ms"
    }
}
