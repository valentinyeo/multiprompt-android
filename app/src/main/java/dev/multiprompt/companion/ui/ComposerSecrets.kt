package dev.multiprompt.companion.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.reader.DetectedSecret
import dev.multiprompt.companion.reader.StagedSecretRef
import dev.multiprompt.companion.reader.detectPastedSecrets
import dev.multiprompt.companion.reader.parseSecretSlashCommand
import dev.multiprompt.companion.reader.stagedSecretPromptLine
import kotlinx.coroutines.Job

internal const val SECRET_SHELL_NOTICE = "/secret works in agent chats, not in a shell."
internal const val SECRET_STORED_NOTICE = "The secret is stored. Send your message when ready."
internal const val SECRET_PARTIAL_NOTICE = "The server did not store every secret. Try again."
internal const val SECRET_CHAT_CHANGED_NOTICE = "The chat changed before the secret was stored. Try again."

internal data class PendingSecret(val id: Long, val secret: DetectedSecret)

internal data class InsertedTextDelta(val start: Int, val text: String) {
    val end: Int get() = start + text.length

    override fun toString(): String = "InsertedTextDelta(start=$start, length=${text.length})"
}

internal class HeldPaste(val field: TextFieldValue, val secrets: List<DetectedSecret>)

internal fun detectInsertedPaste(previous: TextFieldValue, next: TextFieldValue): InsertedTextDelta? {
    val before = previous.text
    val after = next.text
    if (before == after) return null
    val selectionPrefix = previous.selection.min
    val selectionSuffix = before.length - previous.selection.max
    val atSelection = after.length >= selectionPrefix + selectionSuffix &&
        after.startsWith(before.substring(0, selectionPrefix)) &&
        after.endsWith(before.substring(previous.selection.max))
    val prefix = if (atSelection) selectionPrefix else before.commonPrefixWith(after).length
    val suffix = if (atSelection) {
        selectionSuffix
    } else {
        before.substring(prefix).commonSuffixWith(after.substring(prefix)).length
    }
    val inserted = after.substring(prefix, after.length - suffix)
    return if (inserted.length > 1) InsertedTextDelta(prefix, inserted) else null
}

internal fun holdPastedSecrets(previous: TextFieldValue, next: TextFieldValue): HeldPaste? {
    val delta = detectInsertedPaste(previous, next) ?: return null
    if (parseSecretSlashCommand(previous.text) != null || parseSecretSlashCommand(delta.text) != null) return null
    val scan = detectPastedSecrets(delta.text)
    if (scan.secrets.isEmpty()) return null
    val text = next.text.replaceRange(delta.start, delta.end, scan.cleanedText)
    return HeldPaste(TextFieldValue(text, TextRange(delta.start + scan.cleanedText.length)), scan.secrets)
}

internal fun isPlainPasteShortcut(event: KeyEvent): Boolean =
    event.type == KeyEventType.KeyDown && event.key == Key.V && event.isCtrlPressed && event.isShiftPressed

internal fun insertAtSelection(field: TextFieldValue, text: String): TextFieldValue {
    val start = field.selection.min
    return TextFieldValue(field.text.replaceRange(start, field.selection.max, text), TextRange(start + text.length))
}

internal fun appendStagedSecrets(text: String, references: List<StagedSecretRef>): String {
    val lines = references.joinToString("\n", transform = ::stagedSecretPromptLine)
    return if (text.isBlank()) lines else "$text\n\n$lines"
}

internal class SecretStage(val secrets: List<PendingSecret>, var send: SentDraft?) {
    var job: Job? = null
}

internal class ComposerSecrets {
    var pending by mutableStateOf(emptyList<PendingSecret>())
        private set
    var securingIds by mutableStateOf(emptySet<Long>())
        private set
    private var stage: SecretStage? = null
    private var lastId = 0L

    val securing: Boolean get() = securingIds.isNotEmpty()

    fun hold(secret: DetectedSecret): Long {
        lastId++
        pending = pending + PendingSecret(lastId, secret)
        return lastId
    }

    fun take(id: Long): DetectedSecret? {
        if (id in securingIds) cancelStage()
        val taken = pending.firstOrNull { it.id == id } ?: return null
        pending = pending - taken
        return taken.secret
    }

    fun begin(ids: Set<Long>, send: SentDraft?): SecretStage? {
        stage?.let { running ->
            if (send != null) running.send = send
            return null
        }
        val chosen = pending.filter { it.id in ids }
        if (chosen.isEmpty()) return null
        securingIds = chosen.map { it.id }.toSet()
        return SecretStage(chosen, send).also { stage = it }
    }

    fun finish(finished: SecretStage, stored: Boolean): Boolean {
        if (stage !== finished) return false
        val ids = securingIds
        stage = null
        securingIds = emptySet()
        if (stored) pending = pending.filterNot { it.id in ids }
        return true
    }

    fun clear(): Boolean {
        val interrupted = securing
        cancelStage()
        pending = emptyList()
        return interrupted
    }

    private fun cancelStage() {
        val running = stage
        stage = null
        securingIds = emptySet()
        running?.job?.cancel()
    }
}

@Composable
internal fun PendingSecretsBar(
    secrets: ComposerSecrets,
    enabled: Boolean,
    onSecure: (Set<Long>) -> Unit,
    onKeepRaw: (Long) -> Unit,
    onRemove: (Long) -> Unit,
) {
    val pending = secrets.pending
    if (pending.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("pending-secrets-bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        pending.forEach { item ->
            androidx.compose.runtime.key(item.id) {
                Row(
                    Modifier.kitSurface(Kit.CardShape).padding(horizontal = Kit.ControlGap),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(item.secret.maskedLabel(), style = Kit.Hint, color = Kit.Text, maxLines = 1)
                    if (item.id in secrets.securingIds) {
                        Text("Securing…", style = Kit.Hint, color = Kit.TextMuted, maxLines = 1)
                    } else {
                        SecretAction("Secure", Kit.AccentUnread, enabled && !secrets.securing) { onSecure(setOf(item.id)) }
                        SecretAction("Keep raw", Kit.AccentQueued, enabled) { onKeepRaw(item.id) }
                    }
                    KitMiniButton(onClick = { onRemove(item.id) }, icon = Icons.Default.Close, description = "Remove secret")
                }
            }
        }
        if (pending.size > 1 && !secrets.securing) {
            SecretAction("Secure all", Kit.AccentUnread, enabled) { onSecure(pending.map { it.id }.toSet()) }
        }
    }
}

@Composable
private fun SecretAction(label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 40.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Kit.ControlTextInset),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Kit.Hint, color = if (enabled) color else Kit.TextMuted, maxLines = 1)
    }
}
