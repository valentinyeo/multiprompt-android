package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.multiprompt.companion.dictation.CohereKey
import dev.multiprompt.companion.dictation.DeepgramDictation
import dev.multiprompt.companion.dictation.VoiceProvider

internal const val VOICE_KEY_SYNC_HINT =
    "Synced via your Multiprompt account when available, or stored encrypted on this device."

@Composable
internal fun DictationKeySheet(
    dictation: DeepgramDictation,
    configured: Boolean,
    saveLabel: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onUploadAccountKey: (String) -> Unit = {},
) {
    val provider = dictation.state.collectAsState().value.provider
    if (provider == VoiceProvider.COHERE) {
        CohereKeySheet(dictation, configured, saveLabel, onDismiss, onSaved, onUploadAccountKey)
    } else {
        DeepgramKeySheet(dictation, configured, saveLabel, onDismiss, onSaved)
    }
}

@Composable
internal fun CohereKeySheet(
    dictation: DeepgramDictation,
    configured: Boolean,
    saveLabel: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onUploadAccountKey: (String) -> Unit = {},
) {
    KitSheet(onDismiss = onDismiss) {
        CohereKeyBody(dictation, configured, saveLabel, onDismiss, onSaved, onUploadAccountKey)
    }
}

@Composable
internal fun CohereKeyBody(
    dictation: DeepgramDictation,
    configured: Boolean,
    saveLabel: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onUploadAccountKey: (String) -> Unit = {},
) {
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
        Text("Cohere Transcribe 2", style = Kit.Heading, color = Kit.Text)
        Text("Paste the API key on its own, without a Bearer prefix.", style = Kit.Body, color = Kit.TextMuted)
        KitNameField(
            value = draft,
            onValueChange = {
                draft = it
                error = null
            },
            label = if (configured) "Replacement API key" else "Cohere API key",
            error = error,
            visualTransformation = PasswordVisualTransformation(),
        )
        Text(VOICE_KEY_SYNC_HINT, style = Kit.Hint, color = Kit.TextMuted)
        KitSecondaryButton("Cancel", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        KitPrimaryButton(if (configured) "Replace key" else saveLabel, onClick = {
            val key = CohereKey.normalize(draft)
            if (key != null && dictation.saveCohereApiKey(key)) {
                onUploadAccountKey(key)
                onSaved()
            } else {
                error = "This is not a Cohere API key. Copy the key without the Bearer prefix."
            }
        }, modifier = Modifier.fillMaxWidth(), enabled = draft.isNotBlank())
    }
}

@Composable
internal fun VoiceSettingsSheet(
    dictation: DeepgramDictation,
    onDismiss: () -> Unit,
    onUploadAccountKey: (String) -> Unit = {},
) {
    val state by dictation.state.collectAsState()
    val provider = state.provider
    val configured = if (provider == VoiceProvider.COHERE) state.cohereConfigured else state.deepgramConfigured
    var editing by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val closeEditor = {
        editing = false
        confirmRemove = false
    }
    KitSheet(onDismiss = onDismiss) {
        if (editing) {
            if (provider == VoiceProvider.COHERE) {
                CohereKeyBody(dictation, configured, "Save key", closeEditor, closeEditor, onUploadAccountKey)
            } else {
                DeepgramKeyBody(dictation, configured, "Save key", closeEditor, closeEditor)
            }
        } else {
            Text("Voice", style = Kit.Heading, color = Kit.Text)
            Text("Voice engine", style = Kit.Label, color = Kit.TextMuted)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
                VoiceProvider.entries.forEach { option ->
                    KitOptionPill(
                        text = option.label,
                        selected = option == provider,
                        onClick = {
                            dictation.setProvider(option)
                            closeEditor()
                        },
                    )
                }
            }
            Text(
                if (provider == VoiceProvider.COHERE) "Dictation sends your recording to Cohere Transcribe 2."
                else "Dictation streams your voice to Deepgram.",
                style = Kit.Hint,
                color = Kit.TextMuted,
            )
            KitListGroup {
                KitListRow(
                    "${provider.label} key",
                    trailing = {
                        Text(
                            if (configured) "Configured" else "Not set",
                            style = Kit.Body,
                            color = Kit.TextMuted,
                        )
                    },
                )
                KitListRow(if (configured) "Replace key" else "Add key", onClick = {
                    confirmRemove = false
                    editing = true
                })
                if (configured) {
                    KitListRow(
                        if (confirmRemove) "Tap again to remove" else "Remove key",
                        destructive = true,
                        onClick = {
                            if (confirmRemove) {
                                if (provider == VoiceProvider.COHERE) dictation.removeCohereApiKey()
                                else dictation.removeApiKey()
                                confirmRemove = false
                            } else {
                                confirmRemove = true
                            }
                        },
                    )
                }
            }
            Text(VOICE_KEY_SYNC_HINT, style = Kit.Hint, color = Kit.TextMuted)
            KitSecondaryButton("Done", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}
