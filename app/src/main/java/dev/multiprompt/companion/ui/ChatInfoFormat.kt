package dev.multiprompt.companion.ui

import dev.multiprompt.companion.model.TmuxSession
import java.util.Locale

object ChatInfoFormat {
    const val NOT_REPORTED = "Not reported"

    fun tokenCount(count: Long): String = when {
        count >= 1_000_000 -> trimmed(count / 1_000_000.0) + "M"
        count >= 1_000 -> trimmed(count / 1_000.0) + "k"
        else -> count.toString()
    }

    fun percent(used: Long?, limit: Long?): Int? {
        if (used == null || limit == null || limit <= 0 || used < 0) return null
        val scaled = used * 100.0 / limit
        if (!scaled.isFinite()) return null
        return scaled.toLong().coerceIn(0L, 100L).toInt()
    }

    fun contextUsage(used: Long?, limit: Long?): String? {
        if (used == null && limit == null) return null
        val reportedLimit = limit?.takeIf { it > 0 }
        val reportedUsed = used?.takeIf { it >= 0 }
        return when {
            reportedUsed != null && reportedLimit != null ->
                "${tokenCount(reportedUsed)} / ${tokenCount(reportedLimit)} (${percent(reportedUsed, reportedLimit)}%)"
            reportedUsed != null -> "${tokenCount(reportedUsed)} used · limit not reported"
            else -> NOT_REPORTED
        }
    }

    fun runtimeLine(session: TmuxSession, hostLabel: String): String =
        "${session.agent.label.ifBlank { NOT_REPORTED }} · ${hostLabel.ifBlank { NOT_REPORTED }}"

    fun modelLine(session: TmuxSession, optionsModel: String?, modelLabel: String?): String? =
        optionsModel?.takeIf { it.isNotBlank() }
            ?: session.multibotModel?.takeIf { it.isNotBlank() }
            ?: modelLabel?.takeIf { it.isNotBlank() }

    fun effortLine(session: TmuxSession, optionsEffort: String?): String? =
        optionsEffort?.takeIf { it.isNotBlank() } ?: session.multibotEffort?.takeIf { it.isNotBlank() }

    fun modelAndEffort(session: TmuxSession, optionsModel: String?, modelLabel: String?, optionsEffort: String?): String? {
        val model = modelLine(session, optionsModel, modelLabel) ?: return null
        return effortLine(session, optionsEffort)?.let { "$model · $it" } ?: model
    }

    fun todoProgress(done: Int, total: Int): String? =
        if (total <= 0) null else "${done.coerceIn(0, total)} / $total done"

    private fun trimmed(value: Double): String {
        val whole = value.toLong()
        if (value == whole.toDouble()) return whole.toString()
        return String.format(Locale.US, "%.1f", value)
    }
}
