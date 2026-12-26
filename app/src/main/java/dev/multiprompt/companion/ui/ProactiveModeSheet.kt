package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.model.MultibotProactiveConfig

internal val PROACTIVE_INTERVALS = listOf(5, 15, 30, 60, 240, 1440)

@Composable
internal fun ProactiveModeSheet(
    current: MultibotProactiveConfig?,
    onSetProactive: (MultibotProactiveConfig?, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val active = current?.takeIf { it.enabled }
    var interval by rememberSaveable {
        mutableIntStateOf(active?.intervalMins ?: MultibotProactiveConfig.DEFAULT_INTERVAL_MINS)
    }
    var goal by rememberSaveable { mutableStateOf(active?.goal.orEmpty()) }
    val submit = { runNow: Boolean ->
        onSetProactive(
            MultibotProactiveConfig(
                enabled = true,
                intervalMins = interval,
                goal = goal,
                lastRunMs = active?.lastRunMs,
            ).sanitized(),
            runNow,
        )
        onDismiss()
    }
    KitSheet(onDismiss = onDismiss) {
        Text("Proactive mode", style = Kit.Heading, color = Kit.Text)
        KitSheetScrollColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                active?.let { "On · ${it.scheduleLabel()}" } ?: "This chat checks in on its own and tells you when something needs you.",
                style = Kit.Hint,
                color = Kit.TextMuted,
            )
            KitSectionLabel("Check in every")
            KitRowPills {
                (PROACTIVE_INTERVALS + listOfNotNull(active?.intervalMins)).distinct().sorted().forEach { mins ->
                    KitOptionPill(
                        text = MultibotProactiveConfig(true, mins).cadenceLabel(),
                        selected = interval == mins,
                        onClick = { interval = mins },
                        modifier = Modifier.testTag("proactive-cadence-$mins"),
                    )
                }
            }
            KitNameField(
                value = goal,
                onValueChange = { goal = it },
                label = "Goal (optional)",
                modifier = Modifier.testTag("proactive-goal-field"),
            )
        }
        KitPrimaryButton(
            if (active == null) "Enable" else "Update",
            onClick = { submit(false) },
            modifier = Modifier.fillMaxWidth().testTag("proactive-save"),
        )
        KitSecondaryButton(
            "Run now",
            onClick = { submit(true) },
            modifier = Modifier.fillMaxWidth().testTag("proactive-run-now"),
        )
        if (active != null) {
            KitSecondaryButton(
                "Turn off",
                onClick = {
                    onSetProactive(null, false)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().testTag("proactive-turn-off"),
                destructive = true,
            )
        }
    }
}
