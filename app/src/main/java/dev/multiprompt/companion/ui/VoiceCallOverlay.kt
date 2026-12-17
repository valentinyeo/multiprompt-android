package dev.multiprompt.companion.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.dictation.DeepgramDictation
import dev.multiprompt.companion.voice.VoiceCallController
import dev.multiprompt.companion.voice.VoiceCallPhase
import dev.multiprompt.companion.voice.VoiceCallRole
import dev.multiprompt.companion.voice.VoiceCallSpeed
import dev.multiprompt.companion.voice.VoiceCallTurn
import dev.multiprompt.companion.voice.VoiceCallUiState
import dev.multiprompt.companion.voice.VoiceCallVoice

internal data class VoiceCallControls(
    val onToggleMute: () -> Unit,
    val onToggleDrawer: () -> Unit,
    val onToggleSettings: () -> Unit,
    val onHangUp: () -> Unit,
    val onInterrupt: () -> Unit,
    val onRetry: () -> Unit,
    val onVoice: (String) -> Unit,
    val onSpeed: (Float) -> Unit,
    val onAddKey: () -> Unit,
)

internal data class VoiceCallPaletteEntry(val active: Boolean, val toggle: () -> Unit)

internal val LocalVoiceCallPalette = compositionLocalOf<VoiceCallPaletteEntry?> { null }

internal fun PaletteActions.withVoiceCall(entry: VoiceCallPaletteEntry?): PaletteActions =
    if (entry == null) this else copy(voiceCall = entry.toggle, voiceCallActive = entry.active)

internal object VoiceCallTags {
    const val PILL = "voice-call-pill"
    const val DRAWER = "voice-call-drawer"
    const val DRAWER_TOGGLE = "voice-call-drawer-toggle"
    const val SETTINGS_TOGGLE = "voice-call-settings-toggle"
    const val SETTINGS = "voice-call-settings"
    const val TURNS = "voice-call-turns"
    const val MUTE = "voice-call-mute"
    const val HANG_UP = "voice-call-hang-up"
}

private val ConsumeRemainingScroll = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = available
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
}

private fun Modifier.blockPointerFallthrough(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
        }
    }
}

@Composable
internal fun VoiceCallHost(controller: VoiceCallController, dictation: DeepgramDictation, modifier: Modifier = Modifier) {
    val state by controller.state.collectAsState()
    var keySheetOpen by remember { mutableStateOf(false) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.onMicPermissionResult(granted)
    }
    LaunchedEffect(state.needsMicPermission) {
        if (state.needsMicPermission) micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val controls = remember(controller) {
        VoiceCallControls(
            onToggleMute = controller::toggleMute,
            onToggleDrawer = controller::toggleDrawer,
            onToggleSettings = controller::toggleSettings,
            onHangUp = controller::hangUp,
            onInterrupt = controller::interrupt,
            onRetry = controller::start,
            onVoice = controller::setVoice,
            onSpeed = controller::setSpeed,
            onAddKey = { keySheetOpen = true },
        )
    }
    VoiceCallOverlay(state, controls, modifier)
    if (keySheetOpen) {
        DeepgramKeySheet(
            dictation = dictation,
            configured = dictation.deepgramApiKey() != null,
            saveLabel = "Save and call",
            onDismiss = { keySheetOpen = false },
            onSaved = {
                keySheetOpen = false
                controller.start()
            },
        )
    }
}

@Composable
internal fun VoiceCallOverlay(state: VoiceCallUiState, controls: VoiceCallControls, modifier: Modifier = Modifier) {
    if (!state.phase.active) return
    Column(
        modifier.fillMaxWidth().padding(horizontal = Kit.ScreenEdge),
        verticalArrangement = Arrangement.spacedBy(Kit.ControlGap),
    ) {
        if (state.drawerOpen) VoiceCallDrawer(state)
        if (state.settingsOpen) VoiceCallSettings(state, controls)
        VoiceCallPill(state, controls)
    }
}

@Composable
private fun VoiceCallPill(state: VoiceCallUiState, controls: VoiceCallControls) {
    val colors = kit()
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(VoiceCallTags.PILL)
            .kitSurface(Kit.PillShape, colors.surfaceRaised)
            .blockPointerFallthrough()
            .padding(start = 14.dp, end = Kit.InnerInset, top = Kit.InnerInset, bottom = Kit.InnerInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier
                .weight(1f)
                .clickable(
                    enabled = state.phase == VoiceCallPhase.SPEAKING,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = controls.onInterrupt,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VoiceCallDot(state)
            Column(Modifier.weight(1f)) {
                Text(state.phase.label, style = Kit.Label, color = if (state.phase == VoiceCallPhase.ERROR) colors.danger else colors.text, maxLines = 1)
                Text(
                    state.error?.takeIf { state.phase == VoiceCallPhase.ERROR } ?: state.activeSessionTitle ?: "No chat selected",
                    style = Kit.Hint,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (state.phase == VoiceCallPhase.ERROR) {
            KitRoundButton(onClick = controls.onRetry, icon = Icons.Default.Refresh, description = "Retry call")
        } else {
            KitRoundButton(
                onClick = controls.onToggleMute,
                icon = if (state.muted) Icons.Default.MicOff else Icons.Default.Mic,
                description = if (state.muted) "Unmute" else "Mute",
                modifier = Modifier.testTag(VoiceCallTags.MUTE),
            )
        }
        KitRoundButton(
            onClick = controls.onToggleDrawer,
            icon = Icons.Outlined.Forum,
            description = if (state.drawerOpen) "Hide call chat" else "Show call chat",
            modifier = Modifier.testTag(VoiceCallTags.DRAWER_TOGGLE),
        )
        KitRoundButton(
            onClick = controls.onToggleSettings,
            icon = Icons.Default.Settings,
            description = "Call settings",
            modifier = Modifier.testTag(VoiceCallTags.SETTINGS_TOGGLE),
        )
        KitRoundButton(
            onClick = controls.onHangUp,
            icon = Icons.Default.CallEnd,
            description = "Hang up",
            tint = colors.danger,
            modifier = Modifier.testTag(VoiceCallTags.HANG_UP),
        )
    }
}

@Composable
private fun VoiceCallDot(state: VoiceCallUiState) {
    val colors = kit()
    val color = when (state.phase) {
        VoiceCallPhase.ERROR -> colors.danger
        VoiceCallPhase.MUTED, VoiceCallPhase.CONNECTING -> colors.textMuted
        VoiceCallPhase.SPEAKING, VoiceCallPhase.THINKING -> colors.accentQueued
        else -> colors.accentUnread
    }
    val scale = if (state.phase == VoiceCallPhase.LISTENING) 1f + state.inputLevel * 0.6f else 1f
    Box(
        Modifier
            .size(10.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .background(color, CircleShape),
    )
}

@Composable
private fun VoiceCallDrawer(state: VoiceCallUiState) {
    val colors = kit()
    val listState = rememberLazyListState()
    val partial = state.partialTranscript.takeIf { it.isNotBlank() }
    val count = state.turns.size + if (partial != null) 1 else 0
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(state.turns.size, state.turns.lastOrNull()?.id, state.partialTranscript, state.drawerOpen) {
        if (count == 0) return@LaunchedEffect
        if (opened) listState.animateScrollToItem(count - 1) else listState.scrollToItem(count - 1)
        opened = true
    }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp, max = 360.dp)
            .testTag(VoiceCallTags.DRAWER)
            .kitSurface(Kit.CardShape, colors.sheet)
            .blockPointerFallthrough()
            .nestedScroll(ConsumeRemainingScroll)
            .padding(vertical = Kit.ControlGap),
    ) {
        Text(
            "Call chat".uppercase(),
            style = Kit.Label,
            color = colors.textMuted,
            modifier = Modifier.padding(horizontal = Kit.SideChange, vertical = 4.dp),
        )
        if (count == 0) {
            Text(
                "Say something to start talking.",
                style = Kit.Hint,
                color = colors.textMuted,
                modifier = Modifier.padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth().testTag(VoiceCallTags.TURNS),
            verticalArrangement = Arrangement.spacedBy(Kit.BubbleGap),
        ) {
            items(state.turns, key = { it.id }) { turn -> VoiceCallTurnRow(turn) }
            if (partial != null) {
                item(key = "partial") {
                    Text(
                        partial,
                        style = Kit.Body.copy(fontStyle = FontStyle.Italic),
                        color = colors.textMuted,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Kit.SideChange),
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceCallTurnRow(turn: VoiceCallTurn) {
    val colors = kit()
    when (turn.role) {
        VoiceCallRole.USER -> Box(Modifier.fillMaxWidth().padding(start = 48.dp, end = Kit.ControlGap), contentAlignment = Alignment.CenterEnd) {
            KitUserBubble(turn.text)
        }
        VoiceCallRole.ASSISTANT -> Box(Modifier.fillMaxWidth().padding(start = Kit.ControlGap, end = 48.dp), contentAlignment = Alignment.CenterStart) {
            KitAssistantBubble(turn.text)
        }
        VoiceCallRole.ACTION, VoiceCallRole.NOTICE -> Text(
            turn.text,
            style = Kit.Hint,
            color = if (turn.role == VoiceCallRole.ACTION) colors.text else colors.textMuted,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Kit.SideChange),
        )
    }
}

@Composable
private fun VoiceCallSettings(state: VoiceCallUiState, controls: VoiceCallControls) {
    val colors = kit()
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(VoiceCallTags.SETTINGS)
            .kitSurface(Kit.CardShape, colors.sheet)
            .blockPointerFallthrough()
            .padding(vertical = Kit.ControlGap),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        KitSectionLabel("Voice")
        KitRowPills(Modifier.padding(horizontal = Kit.ControlGap)) {
            VoiceCallVoice.entries.forEach { voice ->
                KitOptionPill(voice.label, selected = state.voiceId == voice.id, onClick = { controls.onVoice(voice.id) })
            }
        }
        KitSectionLabel("Speed")
        KitRowPills(Modifier.padding(horizontal = Kit.ControlGap)) {
            VoiceCallSpeed.entries.forEach { speed ->
                KitOptionPill(speed.label, selected = state.speed == speed.value, onClick = { controls.onSpeed(speed.value) })
            }
        }
        if (state.keyMissing) {
            Row(Modifier.padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap)) {
                KitSecondaryButton("Add Deepgram key", onClick = controls.onAddKey)
            }
        }
    }
}

internal val VoiceCallBottomInset = 72.dp
