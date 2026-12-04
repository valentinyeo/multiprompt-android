package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.multiprompt.companion.reader.MultibotPermissionDecision
import dev.multiprompt.companion.reader.MultibotPermissionPrompt

@Composable
internal fun PermissionApprovalCard(
    prompt: MultibotPermissionPrompt,
    sending: Boolean,
    onRespond: (MultibotPermissionDecision) -> Unit,
    modifier: Modifier = Modifier,
) {
    var denyNote by remember(prompt.requestId) { mutableStateOf("") }
    val respond: (MultibotPermissionDecision) -> Unit = onRespond
    Column(
        modifier.fillMaxWidth().testTag("permission-card")
            .kitSurface(Kit.CardShape, Kit.Surface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KitApprovalPill(prompt.toolName)
            Text("Approval needed", style = Kit.BodyStrong, color = Kit.Text, maxLines = 1)
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 144.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                prompt.summary,
                style = Kit.Body.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp),
                color = Kit.Text,
            )
            prompt.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                Text(
                    detail,
                    style = Kit.Hint.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp),
                    color = Kit.TextMuted,
                )
            }
        }
        prompt.reason?.takeIf { it.isNotBlank() }?.let { reason ->
            Text(reason, style = Kit.Hint, color = Kit.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        KitNameField(
            value = denyNote,
            onValueChange = { denyNote = it },
            label = "Deny note (optional)",
            modifier = Modifier.testTag("permission-deny-note"),
        )
        KitPrimaryButton(
            text = "Allow once",
            onClick = { respond(MultibotPermissionDecision.AllowOnce) },
            modifier = Modifier.fillMaxWidth().testTag("permission-allow-once"),
            enabled = !sending,
        )
        if (prompt.canAllowForSession) {
            KitSecondaryButton(
                text = "Allow for session",
                onClick = { respond(MultibotPermissionDecision.AllowForSession) },
                modifier = Modifier.fillMaxWidth().testTag("permission-allow-session"),
                enabled = !sending,
            )
        }
        KitSecondaryButton(
            text = "Deny",
            onClick = { respond(MultibotPermissionDecision.Deny(denyNote.trim().takeIf { it.isNotEmpty() })) },
            modifier = Modifier.fillMaxWidth().testTag("permission-deny"),
            enabled = !sending,
            destructive = true,
        )
    }
}
