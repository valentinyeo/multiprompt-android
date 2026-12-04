package dev.multiprompt.companion.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.model.ChatId
import dev.multiprompt.companion.model.TmuxSession

internal const val CHAT_INFO_SHEET = "chat-info-sheet"
internal const val CHAT_INFO_FOLDER = "chat-info-folder"
internal const val CHAT_INFO_SESSION_ID = "chat-info-session-id"
internal const val FOLDER_COPIED = "Folder copied"
private const val SESSION_ID_LABEL = "Session ID"

internal data class ChatInfoRow(
    val label: String,
    val value: String,
    val copyToast: String? = null,
    val tag: String? = null,
)

internal fun chatInfoRows(
    session: TmuxSession,
    hostLabel: String,
    optionsModel: String? = null,
    optionsEffort: String? = null,
    modelLabel: String? = null,
): List<ChatInfoRow> = buildList {
    add(ChatInfoRow("Runtime", ChatInfoFormat.runtimeLine(session, hostLabel)))
    ChatInfoFormat.modelAndEffort(session, optionsModel, modelLabel, optionsEffort)?.let {
        add(ChatInfoRow("Model", it))
    }
    ChatInfoFormat.contextUsage(session.multibotContextTokens, session.multibotContextLimit)?.let {
        add(ChatInfoRow("Context window", it))
    }
    session.workingDirectory.takeIf { it.isNotBlank() }?.let {
        add(ChatInfoRow("Working directory", it, FOLDER_COPIED, CHAT_INFO_FOLDER))
    }
    ChatId.of(session)?.let { add(ChatInfoRow(SESSION_ID_LABEL, it, ChatId.COPIED, CHAT_INFO_SESSION_ID)) }
}

@Composable
internal fun ChatInfoSheet(
    session: TmuxSession,
    hostLabel: String,
    optionsModel: String? = null,
    optionsEffort: String? = null,
    modelLabel: String? = null,
    onDismiss: () -> Unit = {},
) {
    val context = LocalContext.current
    val rows = chatInfoRows(session, hostLabel, optionsModel, optionsEffort, modelLabel)
    KitSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().testTag(CHAT_INFO_SHEET), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                session.displayName.ifBlank { ChatInfoFormat.NOT_REPORTED },
                style = Kit.Heading,
                color = Kit.Text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            KitSheetScrollColumn {
                KitListGroup {
                    rows.forEach { row -> ChatInfoField(row) { copy(context, row) } }
                }
            }
        }
        KitPrimaryButton("Close", onClick = onDismiss)
    }
}

private fun copy(context: Context, row: ChatInfoRow) {
    val toast = row.copyToast ?: return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(row.label, row.value))
    Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
}

@Composable
private fun ChatInfoField(row: ChatInfoRow, onCopy: () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .then(if (row.tag != null) Modifier.testTag(row.tag) else Modifier)
            .then(if (row.copyToast != null) Modifier.clickable(role = Role.Button, onClickLabel = "Copy", onClick = onCopy) else Modifier)
            .padding(horizontal = Kit.SideChange, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(row.label, style = Kit.Label, color = Kit.TextMuted)
        Text(row.value, style = Kit.Body, color = Kit.Text)
    }
}
