package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.NewSessionPicker
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.ProjectCreate
import dev.multiprompt.companion.model.ProjectCreateAction

object ProjectCreatePicker {
    fun actions(picker: NewSessionPicker, query: String): List<ProjectCreateAction> =
        ProjectCreate.projectCreateActions(query, picker.projectPaths, picker.otherHostGitRemotes, picker.githubRepos)

    fun browseGitHubRepos(picker: NewSessionPicker): List<ProjectCreateAction.Clone> =
        ProjectCreate.unclonedGitHubRepos(picker.projectPaths, picker.otherHostGitRemotes, picker.githubRepos)

    fun isMultibot(hosts: List<HostProfile>, hostId: String?): Boolean =
        hosts.any { it.id == hostId && it.backend == HostBackend.MULTIBOT }

    fun request(action: ProjectCreateAction): Pair<String, String?> = action.folder to (action as? ProjectCreateAction.Clone)?.cloneUrl

    fun rowTag(action: ProjectCreateAction): String = when (action) {
        is ProjectCreateAction.Clone -> "new-project-action-clone-${action.folder}"
        is ProjectCreateAction.Create -> "new-project-action-create-${action.folder}"
    }

    fun rowLabel(action: ProjectCreateAction, busy: Boolean): String = when {
        !busy -> action.label
        action is ProjectCreateAction.Clone -> "Cloning…"
        else -> "Creating…"
    }
}

@Composable
internal fun ProjectCreateField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    KitNameField(
        value = value,
        onValueChange = onValueChange,
        label = "Filter, new folder name, or repo URL",
        modifier = Modifier.fillMaxWidth().testTag("new-project-field"),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
    )
}

@Composable
internal fun ProjectCreateSection(
    picker: NewSessionPicker,
    query: String,
    onCreate: (ProjectCreateAction) -> Unit,
) {
    val actions = ProjectCreatePicker.actions(picker, query)
    if (actions.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        actions.forEach { action ->
            ProjectCreateRow(action, picker.creatingProject, onCreate)
        }
    }
}

@Composable
internal fun ProjectCreateRow(
    action: ProjectCreateAction,
    busy: Boolean,
    onCreate: (ProjectCreateAction) -> Unit,
) {
    val subtitle = (action as? ProjectCreateAction.Clone)?.subtitle?.takeIf { it.isNotBlank() }
    val label = ProjectCreatePicker.rowLabel(action, busy)
    val modifier = Modifier.testTag(ProjectCreatePicker.rowTag(action))
    if (subtitle == null) {
        KitListRow(label = label, modifier = modifier, enabled = !busy, onClick = { onCreate(action) })
    } else {
        KitListRow(
            label = label,
            modifier = modifier,
            enabled = !busy,
            trailing = {
                Text(
                    subtitle,
                    style = Kit.Hint,
                    color = Kit.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 160.dp),
                )
            },
            onClick = { onCreate(action) },
        )
    }
}
