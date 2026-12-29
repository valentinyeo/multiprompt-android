package dev.multiprompt.companion.reader

import java.util.Locale

enum class QuotaWindowKind(val wire: String) {
    FIVE_HOUR("five_hour"),
    WEEKLY("weekly"),
    OTHER("other");

    companion object {
        fun fromWire(raw: String): QuotaWindowKind = entries.firstOrNull { it.wire == raw } ?: OTHER
    }
}

data class QuotaWindow(
    val label: String,
    val windowKind: QuotaWindowKind,
    val usedPercent: Float,
    val remainingPercent: Float,
    val resetsAtMs: Long? = null,
    val resetsText: String? = null,
    val readAtMs: Long? = null,
) {
    fun asOf(nowMs: Long): QuotaWindow =
        if (resetsAtMs != null && resetsAtMs <= nowMs) {
            copy(usedPercent = 0f, remainingPercent = 100f, resetsAtMs = null, resetsText = "Reset since the last reading")
        } else {
            this
        }
}

data class ProviderQuotaSnapshot(
    val agent: String,
    val poolLabel: String,
    val accountKey: String? = null,
    val planLabel: String? = null,
    val windows: List<QuotaWindow> = emptyList(),
    val updatedAtMs: Long = 0L,
    val source: String = "",
    val error: String? = null,
)

data class PooledProviderQuota(val quota: ProviderQuotaSnapshot, val hosts: List<String>)

private sealed interface QuotaAccount {
    data class KnownAccount(val accountKey: String) : QuotaAccount
    data class HostOnly(val host: String) : QuotaAccount
}

private data class QuotaPoolKey(val agent: String, val poolLabel: String, val account: QuotaAccount)

private val AGENT_ORDER = listOf("claude", "antigravity", "codex", "shell", "pi", "cursor")

private val POOL_ORDER = compareBy<QuotaPoolKey>(
    { key -> AGENT_ORDER.indexOf(key.agent).let { if (it < 0) AGENT_ORDER.size else it } },
    { key -> key.agent },
    { key -> key.poolLabel },
    { key -> if (key.account is QuotaAccount.KnownAccount) 0 else 1 },
    { key ->
        when (val account = key.account) {
            is QuotaAccount.KnownAccount -> account.accountKey
            is QuotaAccount.HostOnly -> account.host
        }
    },
)

fun poolUsageLimits(
    perHost: List<Pair<String, List<ProviderQuotaSnapshot>>>,
    nowMs: Long? = null,
): List<PooledProviderQuota> {
    val pools = sortedMapOf<QuotaPoolKey, MutableList<Pair<String, ProviderQuotaSnapshot>>>(POOL_ORDER)
    for ((host, snapshots) in perHost) {
        for (snapshot in snapshots) {
            val account = snapshot.accountKey?.let { QuotaAccount.KnownAccount(it) } ?: QuotaAccount.HostOnly(host)
            val current = if (nowMs == null) snapshot else snapshot.copy(windows = snapshot.windows.map { it.asOf(nowMs) })
            pools.getOrPut(QuotaPoolKey(snapshot.agent, snapshot.poolLabel, account)) { mutableListOf() }.add(host to current)
        }
    }
    return pools.values.map { readings ->
        val newestFirst = readings.map { it.second }.sortedByDescending { it.updatedAtMs }
        PooledProviderQuota(mergeReadings(newestFirst), readings.map { it.first }.distinct())
    }
}

private fun mergeReadings(newestFirst: List<ProviderQuotaSnapshot>): ProviderQuotaSnapshot {
    val base = newestFirst.first()
    val windows = base.windows.toMutableList()
    val readAt = base.windows.mapTo(mutableListOf()) { it.readAtMs ?: base.updatedAtMs }
    for (older in newestFirst.drop(1)) {
        for (window in older.windows) {
            if (window.resetsAtMs == null) continue
            val at = window.readAtMs ?: older.updatedAtMs
            val index = windows.indexOfFirst { it.label == window.label }
            if (index < 0) {
                windows.add(window)
                readAt.add(at)
            } else if (at > readAt[index]) {
                windows[index] = window
                readAt[index] = at
            }
        }
    }
    return base.copy(windows = windows.sortedBy { it.windowKind })
}

fun formatUsageDuration(ms: Long): String {
    val minutes = (ms / 60_000).coerceAtLeast(1)
    val hours = minutes / 60
    val days = minutes / 1_440
    return when {
        days > 0 -> "${days}d ${hours % 24}h"
        hours > 0 -> "${hours}h ${minutes % 60}m"
        else -> "${minutes}m"
    }
}

fun formatResetLabel(window: QuotaWindow, nowMs: Long): String? {
    val text = window.resetsText
    return when {
        window.resetsAtMs != null -> "Resets in ${formatUsageDuration(window.resetsAtMs - nowMs)}"
        text == null -> null
        text.startsWith("Reset") -> text
        else -> "Resets $text"
    }
}

fun formatReadAge(updatedAtMs: Long, nowMs: Long): String? =
    if (updatedAtMs > 0) "Read ${formatUsageDuration(nowMs - updatedAtMs)} ago" else null

fun formatRemainingPercent(window: QuotaWindow): String =
    String.format(Locale.ROOT, "%.0f%% left", window.remainingPercent)

fun formatPoolTitle(quota: ProviderQuotaSnapshot): String {
    val agent = MultibotOptions.agentLabel(quota.agent)
    val pool = if (quota.poolLabel.isBlank() || quota.poolLabel == agent) "" else " · ${quota.poolLabel}"
    val plan = quota.planLabel?.let { " ($it)" }.orEmpty()
    return "$agent$pool$plan"
}
