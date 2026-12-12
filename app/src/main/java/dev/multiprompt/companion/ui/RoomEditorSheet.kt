package dev.multiprompt.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.room.RoomCandidate
import dev.multiprompt.companion.room.RoomDraft
import dev.multiprompt.companion.room.RoomEditorTarget

internal fun roomEditorCandidates(sessions: List<RoomCandidate>, members: List<RoomCandidate>): List<RoomCandidate> =
    (sessions + members).distinctBy { it.sessionId }

internal fun roomCandidateColors(candidates: List<RoomCandidate>): List<RoomCandidate> =
    candidates.mapIndexed { index, candidate -> candidate.copy(color = index.mod(BOT_COLORS)) }

internal fun roomEditorError(target: RoomEditorTarget, name: String, selected: Collection<String>): String? =
    RoomDraft.nameError(name) ?: RoomDraft.membersError(selected)

internal fun roomEditorHostLabel(target: RoomEditorTarget): String {
    val labels = target.candidates
        .map { it.hostLabel.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
    return if (labels.size > 1) "Bots across your servers" else target.hostLabel
}

internal fun roomCandidateDetail(candidate: RoomCandidate, hostLabel: String): String =
    if (candidate.hostLabel.isNotBlank() && !candidate.hostLabel.equals(hostLabel, ignoreCase = true)) {
        "${candidate.hostLabel} \u00b7 ${candidate.agent}"
    } else {
        candidate.agent
    }

@Composable
internal fun RoomEditorSheet(
    target: RoomEditorTarget,
    onDismiss: () -> Unit,
    onCreate: (String, List<String>) -> Unit,
    onSave: (String, List<String>) -> Unit,
    onDelete: () -> Unit = {},
) {
    val editing = target.editing
    var name by remember(target) { mutableStateOf(target.name) }
    var selected by remember(target) { mutableStateOf(target.members.toSet()) }
    var confirmingDelete by remember(target) { mutableStateOf(false) }
    var showError by remember(target) { mutableStateOf(false) }
    val rows = remember(target.candidates) { roomCandidateColors(target.candidates) }
    val canSubmit = RoomDraft.valid(name, selected)
    val error = roomEditorError(target, name, selected).takeIf { showError }
    KitSheet(onDismiss = onDismiss) {
        Text(
            if (editing) "Edit Room" else "New Room",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            roomEditorHostLabel(target),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        KitNameField(value = name, onValueChange = { name = it }, label = "Room name", error = error)
        KitSectionLabel("Chats in this room")
        KitSheetScrollColumn(Modifier.testTag("room-editor-members")) {
            if (rows.isEmpty()) {
                Text(
                    "No chats on this computer yet.",
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            rows.forEach { candidate ->
                val picked = candidate.sessionId in selected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .background(if (picked) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surface)
                        .clickable(role = Role.Checkbox, onClickLabel = if (picked) "Remove ${candidate.name}" else "Add ${candidate.name}") {
                            selected = if (picked) selected - candidate.sessionId else selected + candidate.sessionId
                            showError = true
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        Modifier.size(18.dp).background(
                            if (picked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHighest,
                            CircleShape,
                        ),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (picked) Icon(Icons.Default.Check, "Selected", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.surface)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            candidate.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            roomCandidateDetail(candidate, target.hostLabel),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    Text(
                        "@${candidate.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = botColor(candidate.color),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        KitPrimaryButton(
            if (editing) "Save" else "Create",
            onClick = {
                if (canSubmit) {
                    if (editing) onSave(name.trim(), selected.toList()) else onCreate(name.trim(), selected.toList())
                } else {
                    showError = true
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        KitSecondaryButton("Cancel", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        if (editing) {
            KitSecondaryButton(
                if (confirmingDelete) "Tap again to delete" else "Delete Room",
                onClick = { if (confirmingDelete) onDelete() else confirmingDelete = true },
                destructive = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
