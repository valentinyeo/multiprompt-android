package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.reader.PooledProviderQuota
import dev.multiprompt.companion.reader.QuotaWindow
import dev.multiprompt.companion.reader.formatPoolTitle
import dev.multiprompt.companion.reader.formatReadAge
import dev.multiprompt.companion.reader.formatRemainingPercent
import dev.multiprompt.companion.reader.formatResetLabel
import dev.multiprompt.companion.reader.poolUsageLimits
import kotlinx.coroutines.delay

internal const val USAGE_LIMITS_READING = "Reading subscription limits from connected servers…"
internal const val USAGE_LIMITS_EMPTY = "No subscription limits available yet."
internal const val USAGE_LIMITS_AGENT_TOGGLE = "Let agents read usage limits"

@Composable
internal fun UsageLimitsSheet(
    state: AppUiState,
    onRefresh: () -> Unit,
    onSetAllowAgents: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    KitSheet(onDismiss = onDismiss) {
        KitSheetScrollColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UsageLimitsContent(state, onRefresh, onSetAllowAgents)
        }
    }
}

@Composable
internal fun UsageLimitsContent(
    state: AppUiState,
    onRefresh: () -> Unit,
    onSetAllowAgents: (Boolean) -> Unit,
    nowMillis: () -> Long = System::currentTimeMillis,
) {
    var now by remember { mutableStateOf(nowMillis()) }
    LaunchedEffect(state.usageLimitsByHost) {
        while (true) {
            now = nowMillis()
            delay(30_000)
        }
    }
    val pools = remember(state.usageLimitsByHost, now) { poolUsageLimits(state.usageLimitsByHost.toList(), now) }
    val hostLabels = remember(state.hosts) { state.hosts.associate { it.id to it.label } }
    val reading = state.usageLimitsPendingHosts.isNotEmpty()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Usage limits", Modifier.weight(1f), style = Kit.Heading, color = Kit.Text)
            KitSecondaryButton(if (reading) "Refreshing…" else "Refresh", onClick = onRefresh, enabled = !reading)
        }
        if (pools.isEmpty()) {
            Text(usageLimitsStatus(state), style = Kit.Hint, color = Kit.TextMuted)
        }
        pools.forEach { pool -> UsagePoolCard(pool, pool.hosts.map { hostLabels[it] ?: it }, now) }
        AgentUsageToggle(state.allowAgentUsageLimits, onSetAllowAgents)
    }
}

internal fun usageLimitsStatus(state: AppUiState): String = when {
    state.usageLimitsPendingHosts.isNotEmpty() -> USAGE_LIMITS_READING
    state.usageLimitsByHost.isEmpty() && state.usageLimitsNotices.isNotEmpty() -> state.usageLimitsNotices.values.distinct().joinToString("\n")
    else -> USAGE_LIMITS_EMPTY
}

@Composable
private fun AgentUsageToggle(allowed: Boolean, onSetAllowAgents: (Boolean) -> Unit) {
    KitListGroup {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(USAGE_LIMITS_AGENT_TOGGLE, style = Kit.Body, color = Kit.Text)
                Text(
                    "Agents on connected servers can then run multibotd usage-limits.",
                    style = Kit.Hint,
                    color = Kit.TextMuted,
                )
            }
            KitToggle(allowed, onSetAllowAgents, Modifier.semantics { contentDescription = USAGE_LIMITS_AGENT_TOGGLE })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UsagePoolCard(pool: PooledProviderQuota, hosts: List<String>, now: Long) {
    val quota = pool.quota
    KitListGroup(Modifier.testTag("usage-pool")) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(formatPoolTitle(quota), style = Kit.BodyStrong, color = Kit.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                hosts.forEach { host -> UsageHostChip(host) }
            }
            quota.windows.forEach { window -> UsageWindowRow(window, now) }
            quota.error?.let { Text(it, style = Kit.Hint, color = Kit.AccentQueued) }
            formatReadAge(quota.updatedAtMs, now)?.let { Text(it, style = Kit.Hint, color = Kit.TextMuted) }
        }
    }
}

@Composable
private fun UsageHostChip(label: String) {
    Text(
        label,
        Modifier.kitSurface(fill = Kit.SurfaceRaised).padding(horizontal = 8.dp, vertical = 2.dp),
        style = Kit.Hint,
        color = Kit.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun UsageWindowRow(window: QuotaWindow, now: Long) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(window.label, Modifier.weight(1f), style = Kit.Hint, color = Kit.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(formatRemainingPercent(window), style = Kit.Hint, color = Kit.Text, maxLines = 1)
        }
        KitUsageBar(window.remainingPercent / 100f, color = usageBarColor(window.remainingPercent))
        formatResetLabel(window, now)?.let { Text(it, style = Kit.Hint, color = Kit.TextMuted) }
    }
}

@Composable
private fun usageBarColor(remainingPercent: Float): Color = when {
    remainingPercent <= 10f -> Kit.Danger
    remainingPercent <= 25f -> Kit.AccentQueued
    else -> Kit.AccentUnread
}
