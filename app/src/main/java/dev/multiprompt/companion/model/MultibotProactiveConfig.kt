package dev.multiprompt.companion.model

import org.json.JSONObject

data class MultibotProactiveConfig(
    val enabled: Boolean,
    val intervalMins: Int,
    val goal: String = "",
    val lastRunMs: Long? = null,
    val nextRunMs: Long? = null,
) {
    fun sanitized(): MultibotProactiveConfig = copy(
        intervalMins = intervalMins.coerceIn(MIN_INTERVAL_MINS, MAX_INTERVAL_MINS),
        goal = goal.trim().takeUtf8Bytes(MAX_GOAL_BYTES).trimEnd(),
    )

    fun cadenceLabel(): String = when {
        intervalMins == MAX_INTERVAL_MINS -> "Daily"
        intervalMins > 0 && intervalMins % 60 == 0 -> "${intervalMins / 60}h"
        else -> "${intervalMins}m"
    }

    fun scheduleLabel(): String = cadenceLabel().let { if (it == "Daily") it else "Every $it" }

    fun toWireJson(): JSONObject = JSONObject()
        .put("enabled", enabled)
        .put("interval_mins", intervalMins)
        .putOpt("goal", goal.takeIf { it.isNotEmpty() })
        .putOpt("last_run_ms", lastRunMs)
        .putOpt("next_run_ms", nextRunMs)

    companion object {
        const val MIN_INTERVAL_MINS = 5
        const val DEFAULT_INTERVAL_MINS = 60
        const val MAX_INTERVAL_MINS = 1440
        const val MAX_GOAL_BYTES = 512

        fun fromWireJson(json: JSONObject): MultibotProactiveConfig = MultibotProactiveConfig(
            enabled = json.optBoolean("enabled"),
            intervalMins = json.optInt("interval_mins", DEFAULT_INTERVAL_MINS),
            goal = if (json.isNull("goal")) "" else json.optString("goal"),
            lastRunMs = if (json.isNull("last_run_ms")) null else json.optLong("last_run_ms"),
            nextRunMs = if (json.isNull("next_run_ms")) null else json.optLong("next_run_ms"),
        ).sanitized()
    }
}

private fun String.takeUtf8Bytes(limit: Int): String {
    var bytes = 0
    var end = 0
    while (end < length) {
        val codePoint = codePointAt(end)
        bytes += when {
            codePoint < 0x80 -> 1
            codePoint < 0x800 -> 2
            codePoint < 0x10000 -> 3
            else -> 4
        }
        if (bytes > limit) break
        end += Character.charCount(codePoint)
    }
    return substring(0, end)
}

fun TmuxSession.activeProactive(): MultibotProactiveConfig? = multibotProactive?.takeIf { it.enabled }

fun proactiveDescription(config: MultibotProactiveConfig): String {
    val cadence = config.cadenceLabel().let { if (it == "Daily") "daily" else "every $it" }
    val goal = config.goal.trim()
    return if (goal.isEmpty()) "Proactive · $cadence" else "Proactive · $cadence\nGoal: $goal"
}

fun proactiveNotice(session: TmuxSession, proactive: MultibotProactiveConfig?, runNow: Boolean): String {
    if (proactive == null || !proactive.enabled) return "Proactive mode off."
    val status = "Proactive mode on (${proactive.scheduleLabel().lowercase()})."
    return when {
        !runNow -> status
        session.multibotWorking || !session.multibotBlockedReason.isNullOrBlank() ->
            "Chat is busy or paused. The next check-in runs on schedule."
        else -> "$status Starting a check-in."
    }
}
