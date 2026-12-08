package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.multiprompt.companion.dictation.DeepgramDictation
import dev.multiprompt.companion.dictation.KeySave
import kotlinx.coroutines.launch

@Composable
internal fun DeepgramKeySheet(
    dictation: DeepgramDictation,
    configured: Boolean,
    saveLabel: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    KitSheet(onDismiss = onDismiss) {
        DeepgramKeyBody(dictation, configured, saveLabel, onDismiss, onSaved)
    }
}

@Composable
internal fun DeepgramKeyBody(
    dictation: DeepgramDictation,
    configured: Boolean,
    saveLabel: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
        Text("Deepgram dictation", style = Kit.Heading, color = Kit.Text)
        Text("The key is encrypted with Android Keystore and stays on this device.", style = Kit.Body, color = Kit.TextMuted)
        KitNameField(
            value = draft,
            onValueChange = {
                draft = it
                error = null
            },
            label = if (configured) "Replacement API key" else "API key",
            error = error,
            visualTransformation = PasswordVisualTransformation(),
        )
        KitSecondaryButton("Cancel", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        KitPrimaryButton(if (checking) "Checking key" else saveLabel, onClick = {
            checking = true
            scope.launch {
                val result = dictation.saveCheckedApiKey(draft)
                checking = false
                when (result) {
                    KeySave.SAVED -> onSaved()
                    KeySave.NOT_A_KEY -> error = "This is not a Deepgram API key. Copy the 40 character key."
                    KeySave.REJECTED -> error = "Deepgram rejected this key. Copy it again from Deepgram."
                }
            }
        }, modifier = Modifier.fillMaxWidth(), enabled = draft.isNotBlank() && !checking)
    }
}
