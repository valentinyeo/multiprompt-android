package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.model.AgentHarness
import dev.multiprompt.companion.model.MultibotHarness
import dev.multiprompt.companion.reader.HostCliVersions
import dev.multiprompt.companion.reader.MultibotCliVersions
import dev.multiprompt.companion.reader.MultibotHarnessChoice

internal fun cliVersionTag(agent: String): String = "cli-version-$agent"

@Composable
internal fun CliVersionBadge(agent: String, hostId: String, hostCliVersions: HostCliVersions, modifier: Modifier = Modifier) {
    val info = hostCliVersions[hostId]?.get(agent) ?: return
    val outdated = MultibotCliVersions.hasUpdate(agent, info, hostCliVersions)
    val newest = MultibotCliVersions.newestVersionForAgent(agent, hostCliVersions, info)
    KitVersionBadge(MultibotCliVersions.formatBadge(info, outdated, newest), outdated, cliVersionTag(agent), modifier)
}

@Composable
internal fun MultibotHarnessRows(
    choices: List<MultibotHarnessChoice>,
    hostId: String,
    hostCliVersions: HostCliVersions,
    onChoose: (MultibotHarnessChoice) -> Unit,
) {
    choices.forEach { choice ->
        KitListRow(
            label = choice.label,
            trailing = { CliVersionBadge(choice.agent, hostId, hostCliVersions) },
            onClick = { onChoose(choice) },
        )
    }
}

@Composable
internal fun NewSessionHarnessButtons(
    multibot: Boolean,
    hostId: String,
    hostCliVersions: HostCliVersions,
    enabled: Boolean,
    onChoose: (AgentHarness) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MultibotHarness.choices(multibot).forEach { harness ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (harness == AgentHarness.CLAUDE) {
                    KitPrimaryButton(harness.label, onClick = { onChoose(harness) }, enabled = enabled, modifier = Modifier.weight(1f))
                } else {
                    KitSecondaryButton(harness.label, onClick = { onChoose(harness) }, enabled = enabled, modifier = Modifier.weight(1f))
                }
                val agent = MultibotHarness.wire(harness)
                if (multibot && agent != null) CliVersionBadge(agent, hostId, hostCliVersions, Modifier.widthIn(max = 128.dp))
            }
        }
    }
}
