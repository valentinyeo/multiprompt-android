package dev.multiprompt.companion.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.voicecall.VoiceCallTurn
import dev.multiprompt.companion.voicecall.VoiceCallUiState
import dev.multiprompt.companion.voicecall.VoiceTurnRole

private const val VOICE_CALL_DOTS = 8
private val PillControlSize = 32.dp

@Composable
internal fun VoiceCallOverlay(
    state: VoiceCallUiState,
    currentSession: TmuxSession?,
    onToggleSettings: () -> Unit,
    onToggleDrawer: () -> Unit,
    onToggleMute: () -> Unit,
    onEndCall: () -> Unit,
    onCycleSpeed: () -> Unit,
    onCycleTurnPace: () -> Unit,
    onCycleAgentModel: () -> Unit,
    onFollowCurrentSession: () -> Unit,
    onSendSummary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.isActive) return
    Column(
        modifier.statusBarsPadding().padding(top = 8.dp, start = 12.dp, end = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VoiceCallPill(
            state = state,
            onToggleSettings = onToggleSettings,
            onToggleDrawer = onToggleDrawer,
            onToggleMute = onToggleMute,
            onEndCall = onEndCall,
        )
        if (!state.drawerOpen) {
            state.error?.let { error ->
                Row(
                    Modifier
                        .testTag("voice-call-pill-error")
                        .widthIn(max = 320.dp)
                        .shadow(8.dp, Kit.CardShape)
                        .kitSurface(Kit.CardShape, Kit.Surface)
                        .clickable(role = Role.Button, onClick = onToggleDrawer)
                        .blockTouchesBelow()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        error,
                        style = Kit.Hint,
                        color = Kit.Danger,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (state.settingsOpen) {
            VoiceCallSettings(
                state = state,
                currentSession = currentSession,
                onCycleSpeed = onCycleSpeed,
                onCycleTurnPace = onCycleTurnPace,
                onCycleAgentModel = onCycleAgentModel,
                onFollowCurrentSession = onFollowCurrentSession,
            )
        }
        if (state.drawerOpen) {
            VoiceCallChatWindow(state = state, onSendSummary = onSendSummary)
        }
    }
}

private fun Modifier.blockTouchesBelow(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent()
        }
    }
}

@Composable
private fun VoiceCallPill(
    state: VoiceCallUiState,
    onToggleSettings: () -> Unit,
    onToggleDrawer: () -> Unit,
    onToggleMute: () -> Unit,
    onEndCall: () -> Unit,
) {
    Row(
        Modifier
            .testTag("voice-call-pill")
            .shadow(8.dp, Kit.PillShape)
            .kitSurface(Kit.PillShape, Kit.Surface)
            .blockTouchesBelow()
            .height(44.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .testTag("voice-call-target")
                .size(PillControlSize)
                .background(Kit.SurfaceRaised, Kit.PillShape)
                .semantics { contentDescription = "Talking to ${state.targetSessionTitle}" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.SmartToy, contentDescription = null, tint = Kit.Text, modifier = Modifier.size(18.dp))
        }
        VoiceCallLevelDots(state.levels)
        Text(
            state.phaseText,
            style = Kit.Hint,
            color = Kit.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 72.dp).testTag("voice-call-phase"),
        )
        VoiceCallPillButton(
            icon = Icons.Default.Settings,
            description = "Call settings",
            active = state.settingsOpen,
            onClick = onToggleSettings,
            tag = "voice-call-settings-btn",
        )
        VoiceCallPillButton(
            icon = if (state.drawerOpen) Icons.Default.Forum else Icons.Default.ChatBubbleOutline,
            description = "Call transcript",
            active = state.drawerOpen,
            onClick = onToggleDrawer,
            tag = "voice-call-drawer-btn",
        )
        VoiceCallPillButton(
            icon = if (state.muted) Icons.Default.MicOff else Icons.Default.Mic,
            description = if (state.muted) "Unmute" else "Mute",
            active = state.muted,
            onClick = onToggleMute,
            tag = "voice-call-mute-btn",
        )
        Box(
            Modifier
                .testTag("voice-call-hangup-btn")
                .size(PillControlSize)
                .background(Kit.Danger, Kit.PillShape)
                .clickable(role = Role.Button, onClick = onEndCall)
                .semantics { contentDescription = "End call" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.CallEnd, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun VoiceCallLevelDots(levels: List<Float>) {
    Row(
        Modifier.testTag("voice-call-dots").height(PillControlSize),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (i in 0 until VOICE_CALL_DOTS) {
            val level = levels.getOrElse(i) { 0f }.let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            val height by animateDpAsState((5f + level * 13f).dp, tween(90), label = "voice-call-dot")
            Box(
                Modifier
                    .testTag("voice-call-dot-$i")
                    .width(4.dp)
                    .height(height)
                    .background(if (level > 0.05f) Kit.Text else Kit.TextMuted.copy(alpha = 0.35f), Kit.PillShape),
            )
        }
    }
}

@Composable
private fun VoiceCallPillButton(
    icon: ImageVector,
    description: String,
    active: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Box(
        Modifier
            .testTag(tag)
            .size(PillControlSize)
            .background(if (active) Kit.SurfaceRaised else Color.Transparent, Kit.PillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) Kit.Text else Kit.TextMuted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun VoiceCallSettings(
    state: VoiceCallUiState,
    currentSession: TmuxSession?,
    onCycleSpeed: () -> Unit,
    onCycleTurnPace: () -> Unit,
    onCycleAgentModel: () -> Unit,
    onFollowCurrentSession: () -> Unit,
) {
    val canFollow = currentSession != null &&
        currentSession.isMultibot &&
        currentSession.multibotAgent != "shell" &&
        (currentSession.multibotSessionId != state.targetSessionId || currentSession.hostId != state.targetHostId)
    Column(
        Modifier
            .testTag("voice-call-settings")
            .widthIn(max = 280.dp)
            .fillMaxWidth()
            .shadow(8.dp, Kit.CardShape)
            .kitSurface(Kit.CardShape, Kit.Surface)
            .blockTouchesBelow()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VoiceCallSettingRow("Voice speed", state.speed.label, "voice-call-speed-btn", onCycleSpeed)
        VoiceCallSettingRow("Turn pause", state.turnPace.label, "voice-call-turn-pace", onCycleTurnPace)
        VoiceCallSettingRow("Voice brain", state.agentModel.label, "voice-call-agent-model", onCycleAgentModel)
        KitSecondaryButton(
            "Use current session",
            onClick = onFollowCurrentSession,
            modifier = Modifier.fillMaxWidth().testTag("voice-call-follow-btn"),
            enabled = canFollow,
        )
    }
}

@Composable
private fun VoiceCallSettingRow(title: String, value: String, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = Kit.Body, color = Kit.Text, modifier = Modifier.weight(1f))
        Box(
            Modifier
                .testTag(tag)
                .heightIn(min = PillControlSize)
                .kitSurface(Kit.PillShape, Kit.SurfaceRaised)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(value, style = Kit.BodyStrong, color = Kit.Text, maxLines = 1)
        }
    }
}

@Composable
private fun VoiceCallChatWindow(state: VoiceCallUiState, onSendSummary: () -> Unit) {
    val isolateScroll = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = available
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(state.drawerOpen, state.turns.size) {
        if (state.drawerOpen && state.turns.isNotEmpty()) {
            listState.scrollToItem(state.turns.lastIndex)
        }
    }
    Column(
        Modifier
            .testTag("voice-call-drawer")
            .widthIn(max = 380.dp)
            .fillMaxWidth()
            .shadow(10.dp, Kit.CardShape)
            .kitSurface(Kit.CardShape, Kit.Surface)
            .nestedScroll(isolateScroll)
            .blockTouchesBelow(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.targetSessionTitle,
                    style = Kit.BodyStrong,
                    color = Kit.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("voice-call-drawer-title"),
                )
                Text(state.phaseText, style = Kit.Hint, color = Kit.TextMuted, maxLines = 1)
            }
            if (state.hasUserTurns && !state.summaryPosted) {
                KitSecondaryButton(
                    "Send summary",
                    onClick = onSendSummary,
                    modifier = Modifier.testTag("voice-call-summary-btn"),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Kit.Divider))
        state.error?.let { error ->
            Text(
                error,
                style = Kit.Hint,
                color = Kit.Danger,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).testTag("voice-call-error"),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 320.dp).testTag("voice-call-turns"),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.turns.isEmpty()) {
                item {
                    Text(
                        "Speak naturally. Say any session's name to check or message it.",
                        style = Kit.Body,
                        color = Kit.TextMuted,
                        modifier = Modifier.testTag("voice-call-empty"),
                    )
                }
            }
            itemsIndexed(state.turns) { index, turn -> VoiceCallTurnRow(index, turn) }
        }
    }
}

@Composable
private fun VoiceCallTurnRow(index: Int, turn: VoiceCallTurn) {
    when (turn.role) {
        VoiceTurnRole.USER -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(
                Modifier
                    .widthIn(max = 280.dp)
                    .kitSurface(Kit.CardShape, Kit.SurfaceRaised)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("voice-call-turn-$index"),
            ) {
                Text(turn.text, style = Kit.Body, color = Kit.Text)
            }
        }
        VoiceTurnRole.AGENT -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
            Box(
                Modifier
                    .widthIn(max = 280.dp)
                    .kitSurface(Kit.CardShape, Kit.Surface)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("voice-call-turn-$index"),
            ) {
                Text(turn.text, style = Kit.Body, color = Kit.Text)
            }
        }
        VoiceTurnRole.SYSTEM -> Box(
            Modifier
                .fillMaxWidth()
                .background(Kit.SurfaceRaised, Kit.CardShape)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("voice-call-turn-$index"),
            contentAlignment = Alignment.Center,
        ) {
            Text(turn.text, style = Kit.Hint, color = Kit.TextMuted)
        }
    }
}
