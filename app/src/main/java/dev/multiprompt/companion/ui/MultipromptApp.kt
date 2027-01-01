package dev.multiprompt.companion.ui

import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Image as OutlinedImage
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import android.text.format.DateUtils
import androidx.compose.foundation.lazy.rememberLazyListState
import dev.multiprompt.companion.reader.AiStopped
import dev.multiprompt.companion.reader.ChatHistoryProtocol
import dev.multiprompt.companion.reader.MessageIdentity
import dev.multiprompt.companion.reader.HostCliVersions
import dev.multiprompt.companion.reader.MultibotFork
import dev.multiprompt.companion.reader.MultibotHarnessChoice
import dev.multiprompt.companion.reader.SECRET_COMMAND_USAGE
import dev.multiprompt.companion.reader.SECRET_STAGE_NOT_CONNECTED
import dev.multiprompt.companion.reader.SecretInput
import dev.multiprompt.companion.reader.SecretSlashCommand
import dev.multiprompt.companion.reader.SecretStageFailed
import dev.multiprompt.companion.reader.StagedSecretRef
import dev.multiprompt.companion.reader.parseSecretSlashCommand
import dev.multiprompt.companion.reader.userMessage
import androidx.compose.ui.input.key.onPreviewKeyEvent
import dev.multiprompt.companion.reader.MultibotMentions
import dev.multiprompt.companion.reader.MultibotModelChoice
import dev.multiprompt.companion.reader.MultibotOptions
import dev.multiprompt.companion.reader.MultibotRewind
import dev.multiprompt.companion.reader.MultibotQueuedPrompt
import dev.multiprompt.companion.reader.MultibotSessionOptions
import dev.multiprompt.companion.reader.TranscriptMessage
import dev.multiprompt.companion.reader.ChatMention
import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.reader.MentionQuery
import androidx.compose.foundation.layout.ColumnScope
import android.Manifest
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicNone
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.focus.focusRequester
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ContentInfoCompat
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.multiprompt.companion.account.AccountTab
import dev.multiprompt.companion.account.AccountHostMap
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.account.frequentSessions
import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.PROACTIVE_SPLIT_SETTING
import dev.multiprompt.companion.account.PROACTIVE_WORKSPACE_ID
import dev.multiprompt.companion.account.VIEW_SPLIT_IDS
import dev.multiprompt.companion.account.isFavoriteSession
import dev.multiprompt.companion.account.isHiddenAsMuted
import dev.multiprompt.companion.account.isHiddenFromInbox
import dev.multiprompt.companion.account.isMutedSession
import dev.multiprompt.companion.AppSection
import dev.multiprompt.companion.computer.ComputerState
import dev.multiprompt.companion.computer.ComputerStatus
import dev.multiprompt.companion.computer.ComputerStore
import dev.multiprompt.companion.computer.ComputerTarget
import dev.multiprompt.companion.computer.ComputerViewer
import dev.multiprompt.companion.computer.ComputerViewerPage
import dev.multiprompt.companion.AppUiState
import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.BuildConfig
import dev.multiprompt.companion.MainViewModel
import dev.multiprompt.companion.NewSessionMode
import dev.multiprompt.companion.NewSessionPicker
import dev.multiprompt.companion.NewSessionStep
import dev.multiprompt.companion.R
import dev.multiprompt.companion.inboxPinnedKeys
import dev.multiprompt.companion.isPinnedInSplit
import dev.multiprompt.companion.pinsInAll
import dev.multiprompt.companion.splitPinnedKeys
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.DirectoryRanking
import dev.multiprompt.companion.model.RecentFolder
import dev.multiprompt.companion.model.RecentFolders
import dev.multiprompt.companion.model.SessionFinder
import dev.multiprompt.companion.model.SlashSkillFrecency
import dev.multiprompt.companion.model.SlashSkillUsage
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostDraft
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.model.activeProactive
import dev.multiprompt.companion.model.DissolvedSession
import dev.multiprompt.companion.data.CrashReport
import dev.multiprompt.companion.model.Workspace
import dev.multiprompt.companion.dictation.DeepgramDictation
import dev.multiprompt.companion.dictation.DictationStatus
import dev.multiprompt.companion.dictation.DictationState
import dev.multiprompt.companion.reader.HostChange
import dev.multiprompt.companion.reader.ModelMenu
import dev.multiprompt.companion.reader.PiModel
import dev.multiprompt.companion.reader.PiModels
import dev.multiprompt.companion.reader.MessageActionResult
import dev.multiprompt.companion.reader.QueuedEdit
import dev.multiprompt.companion.reader.ReaderStatus
import dev.multiprompt.companion.reader.SessionReaderConnection
import dev.multiprompt.companion.skills.NativeSkill
import dev.multiprompt.companion.skills.NativeSkills
import dev.multiprompt.companion.skills.SlashToken
import dev.multiprompt.companion.data.ReminderTimeParser
import dev.multiprompt.companion.data.SessionBucketFilter
import dev.multiprompt.companion.data.InboxOrder
import dev.multiprompt.companion.data.InboxOrderFreeze
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import dev.multiprompt.companion.data.InboxSplitFilter
import dev.multiprompt.companion.data.PinnedChats
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.data.SessionSearch
import dev.multiprompt.companion.data.SnippetStore
import dev.multiprompt.companion.data.Snippets
import dev.multiprompt.companion.ssh.HostKeyWarning
import dev.multiprompt.companion.ssh.SshProblem
import dev.multiprompt.companion.ssh.TmuxText
import dev.multiprompt.companion.terminal.TerminalConnection
import dev.multiprompt.companion.terminal.TerminalStatus
import dev.multiprompt.companion.update.ReleaseNoteLines
import dev.multiprompt.companion.update.UpdateBannerPolicy
import dev.multiprompt.companion.update.UpdateRelease
import dev.multiprompt.companion.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import dev.multiprompt.companion.reader.MultibotTodoItem
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import dev.multiprompt.companion.upload.DeviceFile
import dev.multiprompt.companion.upload.ScreencastUploader
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import org.connectbot.terminal.Terminal
import dev.multiprompt.companion.terminal.TerminalInputTracker
import dev.multiprompt.companion.terminal.TerminalKeys

@Composable
fun MultipromptApp(viewModel: MainViewModel) {
    if (TypingProbe.enabled) androidx.compose.runtime.SideEffect { TypingProbe.composed("MultipromptApp") }
    val state by viewModel.state.collectAsState()
    val updateState by viewModel.updates.state.collectAsState()
    val dismissedVersion by viewModel.updates.dismissedVersion.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            viewModel.updates.check(force = true)
            delay(UPDATE_POLL_INTERVAL_MS)
        }
    }
    var permissionLaunchVersion by remember { mutableStateOf<Long?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        permissionLaunchVersion = null
        val pending = viewModel.updates.state.value as? UpdateState.PermissionRequired
        if (pending != null) viewModel.updates.resumeAfterPermission(pending.release)
    }
    val openUpdateSettings: () -> Unit = {
        permissionLaunchVersion = null
        permissionLauncher.launch(viewModel.updates.unknownSourcesSettingsIntent())
    }
    LaunchedEffect(updateState) {
        val required = updateState as? UpdateState.PermissionRequired
        if (required == null) {
            permissionLaunchVersion = null
            return@LaunchedEffect
        }
        if (permissionLaunchVersion != required.release.versionCode) {
            permissionLaunchVersion = required.release.versionCode
            permissionLauncher.launch(viewModel.updates.unknownSourcesSettingsIntent())
        }
    }
    val voiceCallState by viewModel.voiceCallState.collectAsState()
    val voiceCallView = LocalView.current
    DisposableEffect(voiceCallView, voiceCallState.isActive) {
        val previousKeepScreenOn = voiceCallView.keepScreenOn
        if (voiceCallState.isActive) voiceCallView.keepScreenOn = true
        onDispose {
            if (voiceCallState.isActive) voiceCallView.keepScreenOn = previousKeepScreenOn
        }
    }
    val readerSessionForCall = state.readerSession
    val voiceCallContext = LocalContext.current
    val voiceCallPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.startVoiceCall()
        } else {
            android.widget.Toast.makeText(
                voiceCallContext,
                "Microphone permission is needed for voice calls",
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val handleToggleVoiceCall: () -> Unit = {
        when {
            viewModel.voiceCallState.value.isActive -> viewModel.endVoiceCall()
            ContextCompat.checkSelfPermission(voiceCallContext, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED -> viewModel.toggleVoiceCall()
            else -> voiceCallPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val onUpdateScreen = state.section == AppSection.UPDATE
    Column(
        Modifier.fillMaxSize()
            .newSessionShortcut(viewModel::startNewSessionFromShortcut)
            .openInCliShortcut(viewModel::openReaderInCliFromShortcut),
    ) {
        UpdateBanner(
            onUpdateScreen = onUpdateScreen,
            state = updateState,
            dismissedVersion = dismissedVersion,
            onInstall = { release -> viewModel.updates.install(release) },
            onLater = { release -> viewModel.updates.dismissBanner(release.versionCode) },
            onOpenSettings = openUpdateSettings,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CompositionLocalProvider(
                LocalSessionFavicons provides state.sessionFavicons,
                LocalRepoFavicons provides state.repoFavicons,
                LocalSessionRepoFavicons provides remember(state.sessions, state.repoFavicons) {
                    state.sessions.mapNotNull { session ->
                        val hash = session.multibotRepoFaviconHash ?: return@mapNotNull null
                        state.repoFavicons[hash]?.let { path -> session.name to path }
                    }.toMap()
                },
            ) {
                AppScreens(
                    viewModel = viewModel,
                    onOpenSettings = openUpdateSettings,
                    voiceCallActive = voiceCallState.isActive,
                    onToggleVoiceCall = handleToggleVoiceCall,
                )
            }
            VoiceCallOverlay(
                state = voiceCallState,
                currentSession = readerSessionForCall,
                onToggleSettings = viewModel::toggleVoiceCallSettings,
                onToggleDrawer = viewModel::toggleVoiceCallDrawer,
                onToggleMute = viewModel::toggleVoiceCallMute,
                onEndCall = viewModel::endVoiceCall,
                onCycleSpeed = viewModel::cycleVoiceCallSpeed,
                onCycleTurnPace = viewModel::cycleVoiceCallTurnPace,
                onCycleAgentModel = viewModel::cycleVoiceCallAgentModel,
                onFollowCurrentSession = viewModel::followCurrentSessionInVoiceCall,
                onSendSummary = viewModel::sendVoiceCallSummary,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            if (state.usageLimitsVisible) {
                UsageLimitsSheet(
                    state = state,
                    onRefresh = { viewModel.refreshUsageLimits(forceRefresh = true) },
                    onSetAllowAgents = viewModel::setAllowAgentUsageLimits,
                    onDismiss = viewModel::dismissUsageLimits,
                )
            }
            if (state.signedIn) state.pendingDevice?.let { device ->
                DeviceApprovalPrompt(
                    device = device,
                    busy = state.deviceApprovalBusy,
                    error = state.deviceApprovalError,
                    onApprove = viewModel::approveDevice,
                    onDeny = viewModel::denyDevice,
                )
            }
        }
    }
}

@Composable
private fun UpdateBanner(
    onUpdateScreen: Boolean,
    state: UpdateState,
    dismissedVersion: Long,
    onInstall: (UpdateRelease) -> Unit,
    onLater: (UpdateRelease) -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (!UpdateBannerPolicy.shouldShowBanner(onUpdateScreen, state, dismissedVersion)) return
    val release = UpdateBannerPolicy.bannerRelease(state) ?: return
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .background(Kit.Surface)
            .border(Kit.OutlineWidth, Kit.Outline, RoundedCornerShape(0.dp))
            .padding(horizontal = Kit.ScreenEdge, vertical = Kit.ControlGap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
    ) {
        Text(
            when (state) {
                is UpdateState.Downloading -> "Downloading v${release.versionName}… ${(state.progress * 100).toInt()}%"
                is UpdateState.PermissionRequired -> "Allow installs to update to v${release.versionName}"
                else -> "v${release.versionName} is ready"
            },
            modifier = Modifier.weight(1f),
            style = Kit.BodyStrong,
            color = Kit.Text,
        )
        if (state is UpdateState.Available) {
            KitSecondaryButton("Later", onClick = { onLater(release) })
            KitPrimaryButton("Update now", onClick = { onInstall(release) })
        }
        if (state is UpdateState.PermissionRequired) {
            KitPrimaryButton("Open settings", onClick = onOpenSettings)
        }
    }
}

@Composable
private fun AppScreens(
    viewModel: MainViewModel,
    onOpenSettings: () -> Unit,
    voiceCallActive: Boolean = false,
    onToggleVoiceCall: (() -> Unit)? = null,
) {
    val state by viewModel.state.collectAsState()
    val updateState by viewModel.updates.state.collectAsState()
    val dismissedVersion by viewModel.updates.dismissedVersion.collectAsState()
    val updateBannerVisible = UpdateBannerPolicy.shouldShowBanner(
        onUpdateScreen = state.section == AppSection.UPDATE,
        state = updateState,
        dismissedVersionCode = dismissedVersion,
    )
    val context = LocalContext.current
    var hostsOpen by remember { mutableStateOf(false) }
    var inboxRequest by remember { mutableStateOf<InboxRequest?>(null) }
    var useWithoutAccount by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val systemDark = isSystemInDarkTheme()
    val sunlight = when (state.appTheme) {
        AppTheme.SYSTEM -> !systemDark
        AppTheme.DARK -> false
        AppTheme.DAY -> true
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (!state.signedIn && !(BuildConfig.DEBUG && useWithoutAccount)) {
        SignInScreen(
            error = state.accountError,
            onSignIn = { viewModel.signInAccount { context.startActivity(it) } },
            onUseWithoutAccount = if (BuildConfig.DEBUG) ({ useWithoutAccount = true }) else null,
            onReleaseNotes = viewModel::openReleaseNotes,
        )
        return
    }

    BackHandler(
        enabled = state.terminal == null &&
            state.reader == null &&
            state.section != AppSection.SESSIONS,
        onBack = {
            viewModel.select(AppSection.SESSIONS)
        },
    )

    val terminal = state.terminal
    if (terminal != null) {
        TerminalScreen(
            connection = terminal,
            title = state.terminalSession?.displayName ?: terminal.tmuxSessionName,
            dictation = viewModel.dictation,
            dictationKey = state.terminalSession?.let { SessionReadStore.key(it.hostId, it.name) }.orEmpty(),

            savedFontSize = state.shellFontSize,
            onFontSizeChange = viewModel::setShellFontSize,
            onBack = viewModel::closeTerminal,
            onReleaseNotes = viewModel::openReleaseNotes,
            onSessionInput = { state.terminalSession?.let(viewModel::stampSessionInput) },
        )
        return
    }

    val reader = state.reader
    val readerSession = state.readerSession
    if (reader != null && readerSession != null) {
        val readerPalette = PaletteActions(
            newSession = { viewModel.startNewSession() },
            newRoom = { viewModel.closeReader(); inboxRequest = InboxRequest.NEW_ROOM },
            newWorkspace = { viewModel.closeReader(); inboxRequest = InboxRequest.NEW_WORKSPACE },
            openSettings = { viewModel.closeReader(); inboxRequest = InboxRequest.SETTINGS },
            voiceSettings = { viewModel.closeReader(); inboxRequest = InboxRequest.SETTINGS },
            setTheme = viewModel::setAppTheme,
            selectBucket = { bucket ->
                viewModel.closeReader()
                viewModel.selectSessionBucket(bucket)
                viewModel.select(AppSection.SESSIONS)
            },
            unreadOnly = state.unreadOnly,
            toggleUnreadOnly = { viewModel.setUnreadOnly(!state.unreadOnly) },
            refresh = viewModel::refresh,
            restartIdleChats = viewModel::restartIdleChats,
            arrangeSplits = { viewModel.closeReader(); inboxRequest = InboxRequest.ARRANGE_SPLITS },
            aiUsage = { viewModel.closeReader(); viewModel.showAiUsage() },
            usageLimits = viewModel::showUsageLimits,
            releaseNotes = viewModel::openReleaseNotes,
            account = PaletteAccount(
                signedIn = state.signedIn,
                onSignIn = { viewModel.signInAccount { context.startActivity(it) } },
                onSignOut = viewModel::signOutAccount,
            ),
            theme = state.appTheme,
            voiceCallActive = voiceCallActive,
            toggleVoiceCall = onToggleVoiceCall,
            foldOldBackgroundUpdates = state.foldOldBackgroundUpdates,
            toggleFoldOldBackgroundUpdates = {
                val fold = !state.foldOldBackgroundUpdates
                viewModel.setFoldOldBackgroundUpdates(fold)
                announceFoldUpdates(context, fold)
            },
            smartSections = paletteSmartSections(context, state.smartSectionsConfig, viewModel::setSmartSectionsEnabled, viewModel::setSmartSectionShown),
            showSidebarGroups = state.showSidebarGroups,
            toggleSidebarGroups = {
                val show = !state.showSidebarGroups
                viewModel.setShowSidebarGroups(show)
                announceSidebarGroups(context, show)
            },
            switchToAll = {
                switchToAllWorkspace(context, state) { split ->
                    viewModel.closeReader()
                    viewModel.selectWorkspace(split)
                    viewModel.select(AppSection.SESSIONS)
                    inboxRequest = InboxRequest.CLEAR_SEARCH
                }
            },
            switchToProactive = {
                switchToProactiveWorkspace(context, state) { split ->
                    viewModel.closeReader()
                    viewModel.selectWorkspace(split)
                    viewModel.select(AppSection.SESSIONS)
                    inboxRequest = InboxRequest.CLEAR_SEARCH
                }
            },
        )
        val voiceTranscriptReceipts by viewModel.voiceTranscripts.bySession.collectAsState()
        ReaderScreen(
            connection = reader,
            voiceTranscriptReceipt = voiceTranscriptReceipts[SessionReadStore.key(readerSession.hostId, readerSession.multibotSessionId)],
            onVoiceTranscriptDelivered = {
                viewModel.voiceTranscripts.clear(readerSession.hostId, readerSession.multibotSessionId)
            },
            onComposerAttachmentsChanged = { paths -> viewModel.voiceComposerImages.update(readerSession, paths) },
            dictation = viewModel.dictation,
            screencast = viewModel.screencast,

            signedIn = state.signedIn,
            onSignIn = { viewModel.signInAccount { context.startActivity(it) } },
            onSignOut = viewModel::signOutAccount,
            session = readerSession,
            hostLabel = state.hosts.firstOrNull { it.id == readerSession.hostId }?.label ?: readerSession.hostId,
            hostCliVersions = state.multibotCliVersions,
            mentionChats = state.mentionChats(readerSession),
            onOpenMentionedSession = viewModel::openMentionedSession,
            unread = SessionReadStore.key(readerSession.hostId, readerSession.name) in state.unreadSessionKeys,
            archived = SessionReadStore.key(readerSession.hostId, readerSession.name) in state.archivedSessionKeys,
            pinned = state.isPinnedInSplit(readerSession),
            pinEnabled = state.isPinnedInSplit(readerSession) ||
                state.sessionBucket != SessionBucket.ARCHIVE,
            inboxExcluded = SessionReadStore.key(readerSession.hostId, readerSession.name) in
                state.syncedInboxExcludedSessionKeys,
            onToggleInboxExcluded = {
                val key = SessionReadStore.key(readerSession.hostId, readerSession.name)
                viewModel.setSessionInboxExcluded(readerSession, key !in state.syncedInboxExcludedSessionKeys)
            },
            onTogglePin = {
                val pin = !state.isPinnedInSplit(readerSession)
                if (state.pinsInAll(readerSession)) viewModel.setSessionPinnedInAll(readerSession, pin)
                else viewModel.setSessionPinned(readerSession, pin)
            },
            initialFontScale = viewModel.readerFontScale(readerSession),
            onBack = viewModel::closeReader,
            onReleaseNotes = viewModel::openReleaseNotes,
            onMarkRead = viewModel::markReaderRead,
            unreadMessageKey = state.readerUnreadMessageKey,
            unreadSinceEpochSeconds = state.readerUnreadSince,
            onMarkUnreadFrom = viewModel::markReaderUnreadFrom,
            onArchiveToggle = {
                if (SessionReadStore.key(readerSession.hostId, readerSession.name) in
                    state.archivedSessionKeys
                ) {
                    viewModel.restoreSession(readerSession)
                } else {
                    viewModel.archiveReaderAndOpenNext()
                }
            },
            hibernated = readerSession.let { session ->
                state.sessionLifecycles[SessionReadStore.key(session.hostId, session.name)]
                    ?.isHibernating(System.currentTimeMillis()) == true
            },
            onHibernate = { choice ->
                viewModel.hibernateSession(
                    session = readerSession,
                    indefinitely = choice.indefinitely,
                    remindAtMs = choice.remindAtEpochSeconds?.times(1000),
                    note = choice.note,
                    wakeOnReply = choice.wakeOnReply,
                )
                viewModel.closeReader()
            },
            onWake = {
                viewModel.wakeSession(readerSession)
                viewModel.closeReader()
            },
            onOpenTerminal = { viewModel.openTerminal(readerSession, userInitiated = true) },
            onOpenInCli = { viewModel.openSessionInCli(readerSession) },
            onFontScaleChanged = { scale -> viewModel.saveReaderFontScale(readerSession, scale) },
            onRename = { name -> viewModel.renameSession(readerSession, name) },
            onRestore = { viewModel.restoreSession(readerSession) },
            remoteImageLoader = remember(viewModel, readerSession.hostId, readerSession.name) {
                { path -> viewModel.loadMultibotImage(readerSession, path) }
            },
            uploadedFileLoader = remember(viewModel, readerSession.hostId, readerSession.name) {
                { file -> viewModel.loadMultibotUploadedFile(readerSession, file) }
            },
            onDissolve = { viewModel.dissolveSession(readerSession) },
            onEnd = { viewModel.endSession(readerSession) },
            onReattach = { viewModel.reattachReader(readerSession) },
            onSwitchAi = { to -> viewModel.switchAi(readerSession, to) },
            onSwitchMultibotHarness = { target -> viewModel.switchMultibotHarness(readerSession, target) },
            onRestartMultibotSession = { session -> viewModel.restartMultibotSession(session) },
            onForkSession = { title -> viewModel.forkMultibotSession(readerSession, title) },
            onRewindMultibotMessage = viewModel::rewindMultibotSession,
            onSendCrossSession = { targets, text -> viewModel.sendCrossSession(readerSession, targets, text) },
            onStageSecrets = { secrets -> viewModel.stageSecrets(readerSession, secrets) },
            slashSkillUsage = viewModel.slashSkillUsage.usage.collectAsState().value,
            onSlashSkillsUsed = { names -> viewModel.slashSkillUsage.record(names) },
            onSetProactive = { proactive, runNow -> viewModel.setProactive(readerSession, proactive, runNow) },
            onRestartNewest = { viewModel.restartNewest(readerSession) },
            onSessionInteraction = { viewModel.noteSessionInteraction(readerSession) },
            onSessionInput = { viewModel.stampSessionInput(readerSession) },
            technicalMode = state.readerTechnicalMode,
            foldOldBackgroundUpdates = state.foldOldBackgroundUpdates,
            onTechnicalModeChanged = viewModel::setReaderTechnicalMode,
            sunlightMode = sunlight,
            onSetAppTheme = viewModel::setAppTheme,
            onResetFontScale = { viewModel.resetReaderFontScale(readerSession) },
            sessionActionError = state.sessionActionError,
            onClearSessionActionError = viewModel::clearSessionActionError,
            readerNotice = state.readerNotice,
            onClearReaderNotice = viewModel::clearReaderNotice,
            onForget = { viewModel.forgetSession(readerSession) },
            onShowEtaAccuracy = { viewModel.showEtaAccuracy(readerSession) },
            material3 = BuildConfig.MATERIAL3,
            palette = readerPalette,
            favorited = isFavoriteSession(readerSession, state),
            onToggleFavorite = {
                viewModel.setSessionFavorite(readerSession, !isFavoriteSession(readerSession, state))
            },
            muted = isMutedSession(readerSession, state),
            onToggleMute = {
                viewModel.setSessionMuted(readerSession, !isMutedSession(readerSession, state))
            },
            onMarkUnread = { viewModel.markSessionUnread(readerSession) },
            workspaces = state.activeWorkspaces,
            onMoveToWorkspace = { workspace -> viewModel.moveSession(readerSession, workspace) },
        )
        state.etaAccuracy?.let { rows ->
            EstimateAccuracySheet(
                rows, state.etaAccuracyLoading, state.etaAccuracyError, viewModel::dismissEtaAccuracy,
            )
        }
        return
    }

    val newSession = state.newSession
    if (newSession != null && newSession.step == NewSessionStep.HOST) {
        MultipromptTheme(sunlight = sunlight, readerStyle = true) { NewSessionLauncherScreen(
            picker = newSession,
            hosts = state.hosts,
            onChooseFolder = viewModel::chooseNewSessionRecentFolder,
            onBrowseHost = viewModel::chooseNewSessionHost,
            onCreateProject = viewModel::createProjectFolderOnHost,
            onClose = viewModel::closeNewSession,
        ) }
        return
    }
    if (newSession != null && newSession.step == NewSessionStep.PATH) {
        MultipromptTheme(sunlight = sunlight, readerStyle = true) { NewSessionFolderScreen(
            sunlight = sunlight,
            picker = newSession,
            hosts = state.hosts,
            onBrowse = viewModel::browseNewSessionDirectory,
            onChoose = viewModel::chooseNewSessionFolder,
            onModeChange = viewModel::setNewSessionMode,
            onClose = viewModel::closeNewSession,
            onCreateProject = viewModel::createProjectFolder,
        ) }
        return
    }
    if (newSession != null && newSession.step == NewSessionStep.EXISTING) {
        MultipromptTheme(sunlight = sunlight, readerStyle = true) { ExistingSessionScreen(
            sunlight = sunlight,
            picker = newSession,
            hosts = state.hosts,
            archivedKeys = state.archivedSessionKeys,
            onModeChange = viewModel::setNewSessionMode,
            onNeedsAttentionChange = viewModel::setNewSessionNeedsAttentionOnly,
            onOpen = viewModel::openExistingSession,
            onClose = viewModel::closeNewSession,
        ) }
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = if (state.section == AppSection.SESSIONS)
            WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            Column(if (state.section == AppSection.SESSIONS || updateBannerVisible) Modifier else Modifier.statusBarsPadding()) {
                if (state.section != AppSection.SESSIONS) {
                    Header(
                        refreshing = state.refreshing,
                        onRefresh = viewModel::refresh,
                        section = state.section,
                        onSelect = viewModel::select,
                        onReleaseNotes = viewModel::openReleaseNotes,
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)
            .then(if (state.section == AppSection.SESSIONS) Modifier.consumeWindowInsets(PaddingValues(top = padding.calculateTopPadding())) else Modifier)
            .fillMaxSize()) {
            when (state.section) {
                AppSection.SESSIONS -> SessionsScreen(
                    voiceCallActive = voiceCallActive,
                    onToggleVoiceCall = onToggleVoiceCall,
                    inboxRequest = inboxRequest,
                    onInboxRequestHandled = { inboxRequest = null },
                    dictation = viewModel.dictation,
                    onUploadCohereKey = viewModel::uploadCohereAccountKey,
                    state = state,
                    signedIn = state.signedIn,
                    onSignIn = { viewModel.signInAccount { context.startActivity(it) } },
                    onSignOut = viewModel::signOutAccount,
                    onOpen = { viewModel.openReader(it, userInitiated = true) },
                    onOpenTerminal = { viewModel.openTerminal(it, userInitiated = true) },
                    onArchive = viewModel::archiveSession,
                    onHibernate = { session, choice ->
                        viewModel.hibernateSession(
                            session = session,
                            indefinitely = choice.indefinitely,
                            remindAtMs = choice.remindAtEpochSeconds?.times(1000),
                            note = choice.note,
                            wakeOnReply = choice.wakeOnReply,
                        )
                    },
                    onWake = viewModel::wakeSession,
                    onRestore = viewModel::restoreSession,
                    onDissolve = viewModel::dissolveSession,
                    onEnd = viewModel::endSession,
                    onRestoreDissolved = viewModel::restoreDissolvedSession,
                    onForgetDissolved = viewModel::forgetDissolvedSession,
                    onMarkUnread = viewModel::markSessionUnread,
                    onToggleArchived = viewModel::toggleArchivedSessions,
                    onSelectSessionBucket = viewModel::selectSessionBucket,
                    onSetUnreadOnly = viewModel::setUnreadOnly,
                    onSelectWorkspace = viewModel::selectWorkspace,
                    onSwitchWorkspace = viewModel::openAdjacentWorkspace,
                    onMoveWorkspaceSplit = viewModel::moveWorkspaceSplit,
                    onResetWorkspaceSplitOrder = viewModel::resetWorkspaceSplitOrder,
                    onArchiveWorkspace = viewModel::archiveWorkspace,
                    onRestoreWorkspace = viewModel::restoreWorkspace,
                    onCreateWorkspace = viewModel::createWorkspace,
                    onMoveSession = viewModel::moveSession,
                    onRenameSession = viewModel::renameSession,
                    onSetFavorite = { session, _, value -> viewModel.setSessionFavorite(session, value) },
                    onSetPinned = viewModel::setSessionPinned,
                    onSetPinnedInAll = viewModel::setSessionPinnedInAll,
                    onSetMuted = { session, _, value -> viewModel.setSessionMuted(session, value) },
                    onSetInboxExcluded = viewModel::setSessionInboxExcluded,
                    onRefresh = viewModel::refresh,
                    onRefreshRooms = { viewModel.refreshRooms() },
                    onInboxVisibilityChanged = viewModel::setInboxVisible,
                    onRestartIdleChats = viewModel::restartIdleChats,
                    onSelectSection = viewModel::select,
                    onReleaseNotes = viewModel::openReleaseNotes,
                    onOpenRoom = viewModel::openRoom,
                    onCloseRoom = viewModel::closeRoom,
                    onOpenMentionedSession = viewModel::openMentionedSession,
                    onLoadOlderRoomEvents = viewModel::loadOlderRoomEvents,
                    onSendRoomMessage = viewModel::sendRoomMessage,
                    onOpenRoomEditor = viewModel::openRoomEditor,
                    onDismissRoomEditor = viewModel::dismissRoomEditor,
                    onCreateRoom = viewModel::createRoom,
                    onUpdateRoom = viewModel::updateRoom,
                    onDeleteRoom = viewModel::deleteRoom,
                    onForgetSession = viewModel::forgetSession,
                    onStartNewSession = viewModel::startNewSession,
                    onSetNewestSessionsAtBottom = viewModel::setNewestSessionsAtBottom,
                    onSetAllSplitOnRight = viewModel::setAllSplitOnRight,
                    onSetFoldOldBackgroundUpdates = viewModel::setFoldOldBackgroundUpdates,
                    onSetShowSidebarGroups = viewModel::setShowSidebarGroups,
                    onSetSmartSectionsEnabled = viewModel::setSmartSectionsEnabled,
                    onSetSmartSectionShown = viewModel::setSmartSectionShown,
                    onToggleSmartSection = viewModel::toggleSmartSection,
                    onToggleSection = viewModel::toggleInboxSection,
                    onSetSessionListSetting = viewModel::setSessionListSetting,
                    onSetWorkspaceColor = viewModel::setAccountWorkspaceColor,
                    onRenameGroup = viewModel::renameAccountGroup,
                    onSetChatGroup = { tab, name, favorites -> viewModel.editAccountLayout { it.setGroup(tab.identity, name, favorites) } },
                    onUngroup = { name, favorites -> viewModel.editAccountLayout { it.ungroup(name, favorites) } },
                    appTheme = state.appTheme,
                    onSetAppTheme = viewModel::setAppTheme,
                    onClearSessionActionError = viewModel::clearSessionActionError,
                    onSetReaderDefaultFontScale = viewModel::setReaderDefaultFontScale,
                    readerDefaultFontScale = state.readerDefaultFontScale,
                    crashReport = state.crashReport,
                    onClearCrashReport = viewModel::clearCrashReport,
                    material3 = BuildConfig.MATERIAL3,
                    onMapAccountHost = viewModel::mapAccountHost,
                    onManageHosts = { hostsOpen = true },
                    onShowAiUsage = viewModel::showAiUsage,
                    onDismissAiUsage = viewModel::dismissAiUsage,
                    onShowUsageLimits = viewModel::showUsageLimits,
                )
                AppSection.UPDATE -> UpdateScreen(
                    state = updateState,
                    onCheck = { viewModel.updates.check(force = true) },
                    onInstall = viewModel::installUpdate,
                    onOpenSettings = onOpenSettings,
                )
            }
        }
    }


    state.newSession?.let { picker ->
        when (picker.step) {
            NewSessionStep.HOST -> Unit

            NewSessionStep.PATH -> Unit

            NewSessionStep.EXISTING -> Unit

            NewSessionStep.HARNESS -> KitSheet(onDismiss = viewModel::closeNewSession) {
                Text("Start in ${picker.chosenPath?.substringAfterLast('/').orEmpty()}", style = Kit.Heading, color = Kit.Text)
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(picker.chosenPath.orEmpty(), style = Kit.Hint, color = Kit.TextMuted)
                    val multibot = state.hosts.any { it.id == picker.hostId && it.backend == HostBackend.MULTIBOT }
                    state.sessionActionError?.let { message -> Text(message, color = Kit.Danger, style = Kit.Hint) }
                    NewSessionHarnessButtons(
                        multibot = multibot,
                        hostId = picker.hostId.orEmpty(),
                        hostCliVersions = state.multibotCliVersions,
                        enabled = !state.creatingSession,
                        onChoose = viewModel::createNewSession,
                    )
                    KitSecondaryButton("Back", onClick = viewModel::backToNewSessionFolder)
                }
            }
        }
    }

    if (hostsOpen && !state.editorVisible) {
        KitSheet(onDismiss = { hostsOpen = false }) {
            Text("Hosts", style = Kit.Heading, color = Kit.Text)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
                state.configuredHosts.forEach { host ->
                    KitListRow(host.label, onClick = { viewModel.showHostEditor(host) }, trailing = {
                        Text(
                            when {
                                host.backend == HostBackend.MULTIBOT -> "Multibot daemon"
                                host.allowsBackendProbe -> "Legacy, checking for the Multibot daemon"
                                else -> "Legacy"
                            },
                            style = Kit.Hint,
                            color = Kit.TextMuted,
                        )
                    })
                }
                KitSecondaryButton("Add host", onClick = { viewModel.showHostEditor() }, modifier = Modifier.semantics { contentDescription = "Add host" })
            }
        }
    }
    if (state.editorVisible) {
        HostEditorSheet(state.editorHost, state.editorError, onDismiss = viewModel::hideHostEditor,
            onSave = { draft, key -> hostsOpen = false; viewModel.saveHost(draft, key) })
    }

    state.pendingHostKeys.entries.firstOrNull()?.let { (hostId, key) ->
        val host = state.hosts.firstOrNull { it.id == hostId }
        val warning = HostKeyWarning.text(host, key)
        KitSheet(onDismiss = {}, dismissible = false) {
            Text(warning.title, style = Kit.Heading, color = Kit.Text)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(warning.body, style = Kit.Body, color = Kit.Text)
                Text(warning.server, fontFamily = FontFamily.Monospace, style = Kit.Hint, color = Kit.Text)
                warning.saved?.let { saved -> Text(saved, fontFamily = FontFamily.Monospace, style = Kit.Hint, color = Kit.Text) }
                Text(warning.presented, fontFamily = FontFamily.Monospace, style = Kit.Hint, color = Kit.Text)
                KitPrimaryButton(warning.confirm, onClick = { viewModel.trustHostKey(hostId) })
                KitSecondaryButton("Not now", onClick = { viewModel.dismissHostKey(hostId) })
            }
        }
    }
}

@Composable
private fun HostEditorSheet(
    host: HostProfile?,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (HostDraft, ByteArray?) -> Unit,
) {
    var draft by remember(host) { mutableStateOf(HostDraft(id = host?.id, label = host?.label.orEmpty(),
        hostname = host?.hostname.orEmpty(), port = (host?.port ?: 22).toString(), username = host?.username.orEmpty(),
        backend = host?.backend ?: HostBackend.LEGACY)) }
    var keyBytes by remember(host) { mutableStateOf<ByteArray?>(null) }
    var keyError by remember(host) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = ByteArray(256 * 1024 + 1)
                var size = 0
                while (size < bytes.size) {
                    val count = input.read(bytes, size, bytes.size - size)
                    if (count < 0) break
                    size += count
                }
                require(size < bytes.size) { "Private key is too large" }
                bytes.copyOf(size)
            }
        }.onSuccess { keyBytes = it; keyError = null }.onFailure { keyError = it.message }
    }
    KitSheet(onDismiss = onDismiss) {
        Text(if (host == null) "Add VPS" else "Edit VPS", style = Kit.Heading, color = Kit.Text)
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
            KitNameField(draft.label, { draft = draft.copy(label = it) }, "Label")
            KitNameField(draft.hostname, { draft = draft.copy(hostname = it) }, "Hostname or IP")
            KitNameField(draft.username, { draft = draft.copy(username = it) }, "Username")
            KitNameField(draft.port, { draft = draft.copy(port = it) }, "Port")
            Text("Backend", style = Kit.Label, color = Kit.Text)
            KitSegmented(listOf(HostBackend.LEGACY to "Legacy", HostBackend.MULTIBOT to "Multibot daemon"), draft.backend, { draft = draft.copy(backend = it) })
            if (draft.backend == HostBackend.MULTIBOT) Text("Chat, queue and stop through the Multibot daemon installed on this host.", style = Kit.Hint, color = Kit.TextMuted)
            KitSecondaryButton(if (keyBytes == null) "Import private key" else "Private key imported", onClick = { picker.launch(arrayOf("*/*")) })
            OutlinedTextField(
                value = draft.passphrase,
                onValueChange = { draft = draft.copy(passphrase = it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Key passphrase") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            (keyError ?: error)?.let { Text(it, style = Kit.Hint, color = Kit.Danger) }
            KitPrimaryButton("Save and connect", onClick = { onSave(draft, keyBytes) })
            KitSecondaryButton("Cancel", onClick = onDismiss)
        }
    }
}

@Composable
private fun SignInScreen(
    error: String?,
    onSignIn: () -> Unit,
    onUseWithoutAccount: (() -> Unit)?,
    onReleaseNotes: () -> Unit,
) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp)) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
                Text(
                    "Sign in to see your servers, workspaces and sessions.",
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                KitPrimaryButton("Sign in", onClick = onSignIn)
                if (BuildConfig.DEBUG && onUseWithoutAccount != null) {
                    KitSecondaryButton("Use without account (debug)", onClick = onUseWithoutAccount)
                }
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                }
            }
            VersionLabel(onClick = onReleaseNotes, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Header(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    section: AppSection,
    onSelect: (AppSection) -> Unit,
    onReleaseNotes: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Column {
                Text(
                    when (section) {
                        AppSection.SESSIONS -> "Sessions"
                        AppSection.UPDATE -> "Update"
                    },
                    fontWeight = FontWeight.Bold,
                )
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelSmall)
            }
        },
        actions = {
            if (refreshing) {
                CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), strokeWidth = 2.dp)
            } else {
                KitRoundButton(onClick = onRefresh, icon = Icons.Default.Refresh, description = "Refresh", modifier = Modifier.minimumInteractiveComponentSize())
            }
            VersionLabel(onClick = onReleaseNotes)
            Box {
                val store = rememberCommandPaletteStore()
                KitRoundButton(onClick = { menuExpanded = true }, icon = Icons.Default.MoreVert, description = "Open navigation", modifier = Modifier.minimumInteractiveComponentSize())
                if (menuExpanded) {
                    CommandPaletteSheet(
                        commands = listOf(
                            PaletteCommand(
                                id = "nav-sessions",
                                label = "Sessions",
                                category = PaletteCategory.SESSIONS,
                                keywords = listOf("inbox", "sessions", "navigation"),
                                detail = if (section == AppSection.SESSIONS) "Current" else null,
                                onRun = { onSelect(AppSection.SESSIONS) },
                            ),
                            PaletteCommand(
                                id = "nav-update",
                                label = "Update",
                                category = PaletteCategory.ACCOUNT,
                                keywords = listOf("update", "release", "version"),
                                detail = if (section == AppSection.UPDATE) "Current" else null,
                                onRun = { onSelect(AppSection.UPDATE) },
                            ),
                            PaletteCommand(
                                id = "nav-refresh",
                                label = "Refresh",
                                category = PaletteCategory.SESSIONS,
                                keywords = listOf("sync", "reload", "poll"),
                                onRun = onRefresh,
                            ),
                            PaletteCommand(
                                id = "nav-release-notes",
                                label = "Release notes",
                                category = PaletteCategory.ACCOUNT,
                                keywords = listOf("changelog", "version", "whats new"),
                                onRun = onReleaseNotes,
                            ),
                        ),
                        context = PaletteContext.INBOX,
                        store = store,
                        onDismiss = { menuExpanded = false },
                    )
                }
            }
        },
    )
}

internal val PickerControlHeight = ReaderControlSize

@Composable
private fun pickerSelectedFill(sunlight: Boolean): Color =
    if (sunlight) MaterialTheme.colorScheme.surfaceContainerHigh else ReaderSelected

@Composable
private fun Modifier.pickerSurface(shape: androidx.compose.ui.graphics.Shape = CircleShape): Modifier =
    background(MaterialTheme.colorScheme.surfaceContainer, shape)
        .border(ReaderOutlineWidth, MaterialTheme.colorScheme.outline, shape)
        .clip(shape)

@Composable
internal fun PickerSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    focusRequester: FocusRequester,
    placeholder: String,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(PickerControlHeight)
                .pickerSurface()
                .clickable(role = Role.Button, onClick = onClose)
                .testTag("picker-back"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(20.dp), tint = colors.onSurface)
        }
        Row(
            Modifier
                .weight(1f)
                .height(PickerControlHeight)
                .testTag("picker-search")
                .pickerSurface()
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Search, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 16.sp, color = colors.onSurface),
                cursorBrush = SolidColor(colors.onSurface),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) Text(placeholder, fontSize = 16.sp, color = colors.onSurfaceVariant, maxLines = 1)
                        field()
                    }
                },
            )
            if (query.isNotEmpty()) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button) { onQueryChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Close, "Clear", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun PickerModeRow(mode: NewSessionMode, sunlight: Boolean, onModeChange: (NewSessionMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val selectedFill = pickerSelectedFill(sunlight)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .height(PickerControlHeight)
            .testTag("picker-mode")
            .pickerSurface()
            .padding(3.dp),
    ) {
        listOf(NewSessionMode.NEW to "New session", NewSessionMode.EXISTING to "Existing").forEach { (value, label) ->
            val isSelected = value == mode
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(if (isSelected) selectedFill else Color.Transparent, CircleShape)
                    .selectable(isSelected, role = Role.Tab) { if (!isSelected) onModeChange(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isSelected) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PickerToggle(checked: Boolean, sunlight: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .width(52.dp)
            .height(32.dp)
            .background(if (checked) pickerSelectedFill(sunlight) else colors.surfaceContainer, CircleShape)
            .border(ReaderOutlineWidth, colors.outline, CircleShape)
            .clip(CircleShape)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(4.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(22.dp).background(if (checked) colors.onSurface else colors.onSurfaceVariant, CircleShape))
    }
}

@Composable
internal fun PickerRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, fontSize = 12.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

internal fun pickerEntrySubtitle(isRepo: Boolean, uses: Int): String =
    listOfNotNull(if (isRepo) "git" else null, if (uses > 0) "used ${uses}×" else null).joinToString(" · ")

@Composable
private fun ExistingSessionScreen(
    sunlight: Boolean,
    picker: NewSessionPicker,
    hosts: List<HostProfile>,
    archivedKeys: Set<String>,
    onModeChange: (NewSessionMode) -> Unit,
    onNeedsAttentionChange: (Boolean) -> Unit,
    onOpen: (TmuxSession) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember(picker.hostId) { mutableStateOf("") }
    val hostLabel = hosts.firstOrNull { it.id == picker.hostId }?.label ?: "Host"
    val ranked = remember(picker.sessions, picker.openSessionKeys, picker.needsAttentionOnly, query) {
        SessionFinder.rank(
            sessions = picker.sessions,
            isOpen = { session ->
                SessionReadStore.key(session.hostId, session.name) in picker.openSessionKeys
            },
            needsAttentionOnly = picker.needsAttentionOnly,
            query = query,
        )
    }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(onBack = onClose)
    LaunchedEffect(picker.hostId) {
        focusRequester.requestFocus()
        delay(120)
        keyboard?.show()
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        PickerSearchBar(
            query = query,
            onQueryChange = { query = it },
            onSubmit = { ranked.firstOrNull()?.let(onOpen) },
            focusRequester = focusRequester,
            placeholder = "Find a session",
            onClose = onClose,
        )
        PickerModeRow(mode = picker.mode, sunlight = sunlight, onModeChange = onModeChange)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$hostLabel · ${picker.sessions.size} session${if (picker.sessions.size == 1) "" else "s"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("Needs attention", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            PickerToggle(
                checked = picker.needsAttentionOnly,
                sunlight = sunlight,
                onCheckedChange = onNeedsAttentionChange,
            )
        }
        if (picker.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant, trackColor = MaterialTheme.colorScheme.surfaceContainer)
        picker.error?.let { message ->
            Text(
                message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
        if (ranked.isEmpty() && !picker.loading && picker.error == null) {
            Text(
                if (picker.needsAttentionOnly && picker.sessions.isNotEmpty()) {
                    "Nothing needs attention. Turn the switch off to see connected sessions."
                } else {
                    "No tmux sessions on this host."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(ranked, key = { SessionReadStore.key(it.hostId, it.name) }) { session ->
                val key = SessionReadStore.key(session.hostId, session.name)
                val openInApp = key in picker.openSessionKeys
                val archived = key in archivedKeys
                PickerRow(
                    title = session.displayName,
                    subtitle = listOf(
                        session.workingDirectory.ifBlank { session.name },
                        buildString {
                            if (session.attachedClients > 0) append("desktop attached")
                            if (openInApp) {
                                if (isNotEmpty()) append(" · ")
                                append("open here")
                            }
                            if (archived) {
                                if (isNotEmpty()) append(" · ")
                                append("archived")
                            }
                            if (isEmpty()) append("detached")
                        },
                    ).joinToString(" · "),
                    onClick = { onOpen(session) },
                    leading = { AgentIcon(session.agent, Modifier.size(20.dp)) },
                )
            }
        }
    }
}

@Composable
internal fun NewSessionFolderScreen(
    sunlight: Boolean,
    picker: NewSessionPicker,
    hosts: List<HostProfile>,
    onBrowse: (String) -> Unit,
    onChoose: (String) -> Unit,
    onModeChange: (NewSessionMode) -> Unit,
    onClose: () -> Unit,
    onCreateProject: (String, String?) -> Unit = { _, _ -> },
) {
    var query by remember(picker.hostId) { mutableStateOf("") }
    val canCreate = ProjectCreatePicker.isMultibot(hosts, picker.hostId)
    val ranked = remember(picker.directories, picker.usage, query, picker.path) {
        DirectoryRanking.rank(picker.directories, picker.usage, query, picker.path)
    }
    val hostLabel = hosts.firstOrNull { it.id == picker.hostId }?.label ?: "Host"
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(onBack = onClose)
    LaunchedEffect(picker.hostId) {
        focusRequester.requestFocus()
        delay(120)
        keyboard?.show()
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        PickerSearchBar(
            query = query,
            onQueryChange = { query = it },
            onSubmit = {
                val repo = ranked.firstOrNull { it.isRepo }
                if (repo != null) {
                    onChoose(joinRemotePath(picker.path, repo.name))
                } else if (canCreate) {
                    ProjectCreatePicker.actions(picker, query).firstOrNull()?.let { action ->
                        ProjectCreatePicker.request(action).let { (name, cloneUrl) -> onCreateProject(name, cloneUrl) }
                    }
                }
            },
            focusRequester = focusRequester,
            placeholder = if (canCreate) "Filter, new folder name, or repo URL" else "Find a repo",
            onClose = onClose,
        )
        if (canCreate) {
            ProjectCreateField(
                value = query,
                onValueChange = { query = it },
                onSubmit = {
                    ProjectCreatePicker.actions(picker, query).firstOrNull()?.let { action ->
                        ProjectCreatePicker.request(action).let { (name, cloneUrl) -> onCreateProject(name, cloneUrl) }
                    }
                },
            )
        }
        PickerModeRow(mode = picker.mode, sunlight = sunlight, onModeChange = onModeChange)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "$hostLabel · ${picker.path.ifBlank { "…" }}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            KitSecondaryButton("Use this folder", onClick = { onChoose(picker.path) }, enabled = picker.path.isNotBlank())
        }
        if (picker.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant, trackColor = MaterialTheme.colorScheme.surfaceContainer)
        picker.error?.let { message ->
            Text(
                message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (canCreate) {
                item(key = "new-project-actions") {
                    ProjectCreateSection(picker, query) { action ->
                        ProjectCreatePicker.request(action).let { (name, cloneUrl) -> onCreateProject(name, cloneUrl) }
                    }
                }
            }
            if (query.isBlank() && picker.path.isNotBlank() && picker.path != "/") {
                item {
                    PickerRow(title = "..", subtitle = "", onClick = { onBrowse(parentRemotePath(picker.path)) })
                }
            }
            if (query.startsWith("/")) {
                val typed = query.trim()
                if (typed.length > 1) {
                    item {
                        PickerRow(title = "Go to $typed", subtitle = "", onClick = { onBrowse(typed) })
                    }
                }
            }
            items(ranked, key = { it.name }) { entry ->
                val full = joinRemotePath(picker.path, entry.name)
                PickerRow(
                    title = entry.name,
                    subtitle = pickerEntrySubtitle(entry.isRepo, entry.uses),
                    onClick = { if (entry.isRepo) onChoose(full) else onBrowse(full) },
                )
            }
            if (canCreate && query.isBlank()) {
                val githubBrowse = ProjectCreatePicker.browseGitHubRepos(picker)
                if (githubBrowse.isNotEmpty()) {
                    item(key = "github-repos-title") { KitSectionLabel("GitHub repositories") }
                    items(githubBrowse, key = { "gh-${it.folder}" }) { action ->
                        ProjectCreateRow(action, picker.creatingProject) { clicked ->
                            ProjectCreatePicker.request(clicked).let { (name, cloneUrl) -> onCreateProject(name, cloneUrl) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NewSessionRecentScreen(
    picker: NewSessionPicker,
    hosts: List<HostProfile>,
    onChooseFolder: (RecentFolder) -> Unit,
    onBrowseHost: (String) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val matches = remember(picker.recentFolders, query) { RecentFolders.filter(picker.recentFolders, query) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        delay(120)
        keyboard?.show()
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        PickerSearchBar(
            query = query,
            onQueryChange = { query = it },
            onSubmit = { matches.firstOrNull()?.let(onChooseFolder) },
            focusRequester = focusRequester,
            placeholder = "Find a project folder",
            onClose = onClose,
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("new-session-folders"),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (query.isBlank()) {
                item(key = "browse-title") { KitSectionLabel("Browse by server") }
                items(hosts, key = { "host-${it.id}" }) { host ->
                    PickerRow(title = host.label, subtitle = "Browse its folders", onClick = { onBrowseHost(host.id) })
                }
                item(key = "recent-title") { KitSectionLabel("Recent folders from every server") }
            }
            if (matches.isEmpty()) {
                item(key = "recent-empty") {
                    Text(
                        when {
                            hosts.isEmpty() -> "Add a server first."
                            query.isBlank() -> "No recent folders yet. Pick a server to browse."
                            else -> "No recent folder matches. Clear the search to browse a server."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
            items(matches, key = { "folder-${it.hostId}\n${it.path}" }) { folder ->
                PickerRow(
                    title = folder.name,
                    subtitle = folder.hostLabel,
                    onClick = { onChooseFolder(folder) },
                )
            }
        }
    }
}

private enum class SettingsPage { HIDDEN, PREFERENCES, MAPPING }

internal enum class InboxRequest { NEW_ROOM, NEW_WORKSPACE, SETTINGS, ARRANGE_SPLITS, CLEAR_SEARCH }

internal fun bucketTitle(bucket: SessionBucket): String = when (bucket) {
    SessionBucket.OPEN -> "Inbox"
    SessionBucket.WAITING -> "Done"
    SessionBucket.ARCHIVE -> "Hibernated"
    SessionBucket.DISSOLVED -> "Dissolved"
}

@Composable
internal fun SessionsScreen(
    state: AppUiState,
    signedIn: Boolean,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onRefreshRooms: () -> Unit = {},
    onInboxVisibilityChanged: (Boolean) -> Unit = {},
    onOpen: (TmuxSession) -> Unit,
    onOpenTerminal: (TmuxSession) -> Unit,
    onArchive: (TmuxSession) -> Unit,
    onHibernate: (TmuxSession, HibernateChoice) -> Unit = { _, _ -> },
    onWake: (TmuxSession) -> Unit = {},
    onRestore: (TmuxSession) -> Unit,
    onDissolve: (TmuxSession) -> Unit,
    onEnd: (TmuxSession) -> Unit,
    onRestoreDissolved: (DissolvedSession) -> Unit,
    onForgetDissolved: (DissolvedSession) -> Unit,
    onMarkUnread: (TmuxSession) -> Unit,
    onToggleArchived: () -> Unit,
    onSelectSessionBucket: (SessionBucket) -> Unit,
    onSelectWorkspace: (String?) -> Unit,
    onSwitchWorkspace: (Int) -> Unit,
    onMoveWorkspaceSplit: (String?, Int) -> Unit,
    onResetWorkspaceSplitOrder: () -> Unit,
    onCreateWorkspace: (String) -> String?,
    onMoveSession: (TmuxSession, Workspace) -> Unit,
    onRenameSession: (TmuxSession, String) -> String?,
    onSetFavorite: (TmuxSession, AccountTab?, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onSelectSection: (AppSection) -> Unit,
    onReleaseNotes: () -> Unit = { onSelectSection(AppSection.UPDATE) },
    onSetMuted: (TmuxSession, AccountTab?, Boolean) -> Unit = { _, _, _ -> },
    onSetInboxExcluded: (TmuxSession, Boolean) -> Unit = { _, _ -> },
    onArchiveWorkspace: (String) -> Unit = {},
    onRestoreWorkspace: (String) -> Unit = {},
    onOpenRoom: (String) -> Unit = {},
    onCloseRoom: () -> Unit = {},
    onOpenMentionedSession: (String) -> Unit = {},
    onLoadOlderRoomEvents: () -> Unit = {},
    onSendRoomMessage: (String) -> Unit = {},
    onOpenRoomEditor: (String?) -> Unit = {},
    onDismissRoomEditor: () -> Unit = {},
    onCreateRoom: (String, List<String>) -> Unit = { _, _ -> },
    onUpdateRoom: (String, List<String>) -> Unit = { _, _ -> },
    onDeleteRoom: () -> Unit = {},
    onForgetSession: (TmuxSession) -> Unit,
    onStartNewSession: () -> Unit,
    onSetNewestSessionsAtBottom: (Boolean) -> Unit,
    onSetAllSplitOnRight: (Boolean) -> Unit,
    appTheme: AppTheme,
    onSetAppTheme: (AppTheme) -> Unit,
    onClearSessionActionError: () -> Unit,
    readerDefaultFontScale: Float,
    onSetReaderDefaultFontScale: (Float) -> Unit,
    crashReport: CrashReport?,
    onClearCrashReport: () -> Unit,
    onMapAccountHost: (Int, String?) -> Unit,
    onManageHosts: () -> Unit = {},
    nowMillis: () -> Long = System::currentTimeMillis,
    onSetSessionListSetting: (String, Boolean) -> Unit = { _, _ -> },
    onSetWorkspaceColor: (String, Int?) -> Unit = { _, _ -> },
    onRenameGroup: (String, String) -> String? = { _, _ -> null },
    dictation: DeepgramDictation? = null,
    onUploadCohereKey: (String) -> Unit = {},
    material3: Boolean = LocalMaterial3.current,
    onSetUnreadOnly: (Boolean) -> Unit = {},
    onSetChatGroup: (AccountTab, String?, Boolean) -> String? = { _, _, _ -> null },
    onUngroup: (String, Boolean) -> String? = { _, _ -> null },
    onShowAiUsage: () -> Unit = {},
    onDismissAiUsage: () -> Unit = {},
    onShowUsageLimits: () -> Unit = {},
    onRestartIdleChats: () -> Unit = {},
    onSetPinned: (TmuxSession, Boolean) -> Unit = { _, _ -> },
    onSetPinnedInAll: (TmuxSession, Boolean) -> Unit = { _, _ -> },
    sessionListState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
    onToggleSection: (String) -> Unit = {},
    inboxRequest: InboxRequest? = null,
    onInboxRequestHandled: () -> Unit = {},
    voiceCallActive: Boolean = false,
    onToggleVoiceCall: (() -> Unit)? = null,
    onSetFoldOldBackgroundUpdates: (Boolean) -> Unit = {},
    onSetShowSidebarGroups: (Boolean) -> Unit = {},
    onSetSmartSectionsEnabled: (Boolean) -> Unit = {},
    onSetSmartSectionShown: (SmartSection, Boolean) -> Unit = { _, _ -> },
    onToggleSmartSection: (String) -> Unit = {},
) = MultipromptTheme(
    sunlight = when (appTheme) {
        AppTheme.SYSTEM -> !isSystemInDarkTheme()
        AppTheme.DARK -> false
        AppTheme.DAY -> true
    },
    material3 = material3,
    readerStyle = !material3,
) {
    val sunlight = appTheme == AppTheme.DAY || (appTheme == AppTheme.SYSTEM && !isSystemInDarkTheme())
    var workspaceDialogVisible by remember { mutableStateOf(false) }
    var workspaceName by remember { mutableStateOf("") }
    var workspaceError by remember { mutableStateOf<String?>(null) }
    var splitOrderDialogVisible by remember { mutableStateOf(false) }
    var hibernatePromptSession by remember { mutableStateOf<TmuxSession?>(null) }
    var movedToDone by remember { mutableStateOf<TmuxSession?>(null) }
    var doneTabBounds by remember { mutableStateOf(Rect.Zero) }
    var scaffoldOrigin by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(movedToDone) {
        if (movedToDone != null) {
            delay(DONE_UNDO_TAB_MS)
            movedToDone = null
        }
    }
    var moveSessionTarget by remember { mutableStateOf<TmuxSession?>(null) }
    var endPromptSession by remember { mutableStateOf<TmuxSession?>(null) }
    var renamePromptSession by remember { mutableStateOf<TmuxSession?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var renameGroupPrompt by remember { mutableStateOf<String?>(null) }
    var groupDraft by remember { mutableStateOf("") }
    var groupError by remember { mutableStateOf<String?>(null) }
    var groupMoveTarget by remember { mutableStateOf<AccountTab?>(null) }
    var newGroupTarget by remember { mutableStateOf<AccountTab?>(null) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var bucketMenuExpanded by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf(SettingsPage.HIDDEN) }
    LaunchedEffect(inboxRequest) {
        when (inboxRequest) {
            InboxRequest.NEW_ROOM -> onOpenRoomEditor(null)
            InboxRequest.NEW_WORKSPACE -> {
                workspaceError = null
                workspaceDialogVisible = true
            }
            InboxRequest.SETTINGS -> settingsPage = SettingsPage.PREFERENCES
            InboxRequest.ARRANGE_SPLITS -> splitOrderDialogVisible = true
            InboxRequest.CLEAR_SEARCH -> {
                searchQuery = ""
                searchVisible = false
            }
            null -> Unit
        }
        if (inboxRequest != null) onInboxRequestHandled()
    }
    var voiceSettingsOpen by remember { mutableStateOf(false) }
    var crashReportVisible by remember { mutableStateOf(false) }
    var openRoom by remember { mutableStateOf<RoomSummary?>(null) }
    LaunchedEffect(state.roomId) {
        if (state.roomId == null) openRoom = null else {
            val known = state.rooms.firstOrNull { it.id == state.roomId }
            if (known != null) openRoom = roomSummary(known)
        }
    }
    val inboxVisible = settingsPage == SettingsPage.HIDDEN && openRoom == null && !state.editorVisible
    val roomAllMentionChats = remember(state.inboxSessions, state.hosts) { state.allMentionChats() }
    val dissolvedKeys = state.sessionLifecycles.filterValues { it.dissolved }.keys
    DisposableEffect(inboxVisible) {
        onInboxVisibilityChanged(inboxVisible)
        onDispose { onInboxVisibilityChanged(false) }
    }
    var selectingBots by remember { mutableStateOf(false) }
    val chosenBots = remember { mutableStateListOf<String>() }
    var moveSelectionOpen by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val splitScrollState = rememberScrollState()
    val hostLabels = state.hosts.associate { it.id to it.label }
    val displayedWorkspaceSplitIds = state.visibleWorkspaceSplitIds
    val splitBarWidth = remember { intArrayOf(0) }
    val splitPillSpans = remember { mutableMapOf<String?, Pair<Float, Float>>() }
    val splitRevealInset = with(LocalDensity.current) { Kit.ScreenEdge.toPx() }
    LaunchedEffect(state.selectedWorkspaceId, displayedWorkspaceSplitIds) {
        var frames = 0
        while (splitPillSpans[state.selectedWorkspaceId] == null && frames < 3) {
            withFrameNanos { }
            frames++
        }
        val span = splitPillSpans[state.selectedWorkspaceId] ?: return@LaunchedEffect
        if (splitBarWidth[0] == 0) return@LaunchedEffect
        val scroll = splitScrollState.value
        val far = splitBarWidth[0] - 2 * splitRevealInset
        val target = when {
            span.first < scroll -> span.first
            span.second > scroll + far -> span.second - far
            else -> scroll.toFloat()
        }.toInt().coerceIn(0, splitScrollState.maxValue)
        if (target != scroll) splitScrollState.animateScrollTo(target)
    }
    val arrangedWorkspaceSplitIds = displayedWorkspaceSplitIds.filterNot { it in VIEW_SPLIT_IDS }
    LaunchedEffect(searchVisible) {
        if (searchVisible) searchFocusRequester.requestFocus()
    }
    LaunchedEffect(signedIn) { onRefreshRooms() }
    renamePromptSession?.let { session ->
        RenameSessionSheet(
            draft = renameDraft,
            onDraftChange = {
                renameDraft = it
                renameError = null
            },
            error = renameError,
            onDismiss = {
                renamePromptSession = null
                renameError = null
            },
            onRename = {
                renameError = onRenameSession(session, renameDraft)
                if (renameError == null) renamePromptSession = null
            },
        )
    }
    renameGroupPrompt?.let { group ->
        KitSheet(onDismiss = {
            renameGroupPrompt = null
            groupError = null
        }) {
            Text("Rename group", style = Kit.Heading, color = Kit.Text)
            OutlinedTextField(
                value = groupDraft,
                onValueChange = {
                    groupDraft = it
                    groupError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Name") },
                supportingText = groupError?.let { message -> { Text(message) } },
                isError = groupError != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    groupError = onRenameGroup(group, groupDraft)
                    if (groupError == null) renameGroupPrompt = null
                }),
            )
            KitSecondaryButton("Cancel", onClick = {
                renameGroupPrompt = null
                groupError = null
            }, modifier = Modifier.fillMaxWidth())
            KitSecondaryButton("Ungroup", onClick = {
                groupError = onUngroup(group, state.selectedWorkspaceId == FAVORITES_SPLIT_ID)
                if (groupError == null) renameGroupPrompt = null
            }, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton("Rename", onClick = {
                groupError = onRenameGroup(group, groupDraft)
                if (groupError == null) renameGroupPrompt = null
            }, modifier = Modifier.fillMaxWidth())
        }
    }
    groupMoveTarget?.let { tab ->
        val favorites = state.selectedWorkspaceId == FAVORITES_SPLIT_ID
        KitSheet(onDismiss = { groupMoveTarget = null }) {
            Text("Move to group", style = Kit.Heading, color = Kit.Text)
            state.accountLayout?.groupNames(favorites).orEmpty().forEach { name ->
                KitMenuRow(
                    label = name,
                    trailingText = if (tab.groupIn(favorites) == name) "Current" else null,
                    onClick = {
                        groupMoveTarget = null
                        onSetChatGroup(tab, name, favorites)
                    },
                )
            }
            KitMenuRow(
                label = "New group",
                onClick = {
                    groupMoveTarget = null
                    groupDraft = ""
                    groupError = null
                    newGroupTarget = tab
                },
            )
            KitMenuRow(
                label = "No group",
                onClick = {
                    groupMoveTarget = null
                    onSetChatGroup(tab, null, favorites)
                },
            )
            KitSecondaryButton("Cancel", onClick = { groupMoveTarget = null }, modifier = Modifier.fillMaxWidth())
        }
    }
    newGroupTarget?.let { tab ->
        val favorites = state.selectedWorkspaceId == FAVORITES_SPLIT_ID
        KitSheet(onDismiss = {
            newGroupTarget = null
            groupError = null
        }) {
            Text("New group", style = Kit.Heading, color = Kit.Text)
            OutlinedTextField(
                value = groupDraft,
                onValueChange = {
                    groupDraft = it
                    groupError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Name") },
                supportingText = groupError?.let { message -> { Text(message) } },
                isError = groupError != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    groupError = onSetChatGroup(tab, groupDraft.trim(), favorites)
                    if (groupError == null) newGroupTarget = null
                }),
            )
            KitSecondaryButton("Cancel", onClick = {
                newGroupTarget = null
                groupError = null
            }, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton("Create", onClick = {
                groupError = onSetChatGroup(tab, groupDraft.trim(), favorites)
                if (groupError == null) newGroupTarget = null
            }, modifier = Modifier.fillMaxWidth())
        }
    }
    if (settingsPage != SettingsPage.HIDDEN) {
        BackHandler { settingsPage = SettingsPage.HIDDEN }
        MultipromptTheme(sunlight = sunlight, material3 = false) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {
                    Row(
                        Modifier.fillMaxWidth().statusBarsPadding().padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KitRoundButton(onClick = { settingsPage = SettingsPage.HIDDEN }, icon = Icons.AutoMirrored.Filled.ArrowBack, description = "Back", modifier = Modifier.minimumInteractiveComponentSize())
                        Text("Session list settings", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        VersionLabel(onClick = {
                            settingsPage = SettingsPage.HIDDEN
                            onReleaseNotes()
                        })
                    }
                },
            ) { padding ->
                Column(
                    Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(Kit.ControlGap),
                ) {
                    KitListGroup {
                        KitListRow(if (signedIn) "Switch / renew login" else "Sign in", onClick = onSignIn)
                        if (signedIn) KitListRow("Sign out", destructive = true, onClick = onSignOut)
                        KitListRow("Hosts", onClick = onManageHosts)
                        KitListRow("Host mapping", onClick = { settingsPage = SettingsPage.MAPPING })
                        if (dictation != null) {
                            val voice = dictation.state.collectAsState().value
                            KitListRow(
                                "Voice",
                                trailing = {
                                    Text(
                                        "${voice.provider.label}, ${if (voice.configured) "configured" else "not set"}",
                                        style = Kit.Body,
                                        color = Kit.TextMuted,
                                    )
                                },
                                onClick = { voiceSettingsOpen = true },
                            )
                        }
                        KitListRow("Usage limits", onClick = onShowUsageLimits)
                        KitListRow("Update", onClick = { settingsPage = SettingsPage.HIDDEN; onSelectSection(AppSection.UPDATE) })
                    }
                    state.accountError?.let { error ->
                        KitListGroup { Text(error, Modifier.padding(Kit.SideChange), style = Kit.Body, color = Kit.Danger) }
                    }
                    KitListGroup {
                        listOf(
                            Triple("frequent", "Show Frequent split", state.showFrequentSplit),
                            Triple("frequent_first", "Frequent as first tab", state.frequentFirst),
                            Triple("favorites", "Show Favorites split", state.showFavoritesSplit),
                            Triple("all", "Show All split", state.showAllSplit),
                            Triple(PROACTIVE_SPLIT_SETTING, "Show Proactive split", state.showProactiveSplit),
                        ).forEach { (key, label, checked) ->
                            val enabled = if (key == "frequent_first") state.showFrequentSplit else !checked || !state.isLastVisibleSplit(key)
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = Kit.RowHeight).padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Kit.ScreenEdge),
                            ) {
                                Text(label, Modifier.weight(1f), style = Kit.Body, color = Kit.Text)
                                KitToggle(
                                    checked = checked,
                                    onCheckedChange = if (enabled) { value -> onSetSessionListSetting(key, value) } else null,
                                    modifier = Modifier.semantics {
                                        contentDescription = label
                                        if (!enabled) {
                                            role = Role.Switch
                                            toggleableState = ToggleableState(checked)
                                            disabled()
                                        }
                                    },
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = Kit.RowHeight).padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Kit.ScreenEdge),
                        ) {
                            Text("Newest sessions at bottom", Modifier.weight(1f), style = Kit.Body, color = Kit.Text)
                            KitToggle(state.newestSessionsAtBottom, onSetNewestSessionsAtBottom)
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = Kit.RowHeight).padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Kit.ScreenEdge),
                        ) {
                            Text("All split on right", Modifier.weight(1f), style = Kit.Body, color = Kit.Text)
                            KitToggle(state.allSplitOnRight, onSetAllSplitOnRight)
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = Kit.RowHeight).padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Kit.ScreenEdge),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(FOLD_UPDATES_LABEL, style = Kit.Body, color = Kit.Text)
                                Text(FOLD_UPDATES_DETAIL, style = Kit.Hint, color = Kit.TextMuted)
                            }
                            KitToggle(
                                state.foldOldBackgroundUpdates,
                                onSetFoldOldBackgroundUpdates,
                                Modifier.semantics { contentDescription = FOLD_UPDATES_LABEL },
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = Kit.RowHeight).padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Kit.ScreenEdge),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(SIDEBAR_GROUPS_LABEL, style = Kit.Body, color = Kit.Text)
                                Text(SIDEBAR_GROUPS_DETAIL, style = Kit.Hint, color = Kit.TextMuted)
                            }
                            KitToggle(
                                state.showSidebarGroups,
                                onSetShowSidebarGroups,
                                Modifier.semantics { contentDescription = SIDEBAR_GROUPS_LABEL },
                            )
                        }
                        SmartSectionsSetting(state.smartSectionsConfig, onSetSmartSectionsEnabled, onSetSmartSectionShown)
                    }
                    if (state.activeWorkspaces.isNotEmpty()) {
                        KitListGroup {
                            Text(
                                "Workspace colors",
                                Modifier.padding(horizontal = Kit.SideChange, vertical = 8.dp),
                                style = Kit.Label,
                                color = Kit.TextMuted,
                            )
                            state.activeWorkspaces.forEach { workspace ->
                                val picked = state.accountLayout?.workspaceColors?.get(workspace.name)
                                val shown = state.accountLayout?.workspaceColor(workspace.name) ?: 0
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = Kit.SideChange, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(workspace.name, style = Kit.Body, color = Kit.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        (0 until BOT_COLORS).forEach { index ->
                                            val chosen = if (picked == null) shown == index else picked == index
                                            Box(
                                                Modifier
                                                    .size(28.dp)
                                                    .background(botColor(index), CircleShape)
                                                    .border(if (chosen) 3.dp else 1.dp, if (chosen) Kit.Text else Kit.Outline, CircleShape)
                                                    .clickable { onSetWorkspaceColor(workspace.name, index) },
                                            )
                                        }
                                        Text(
                                            "Auto",
                                            modifier = Modifier.clickable { onSetWorkspaceColor(workspace.name, null) }.padding(start = 4.dp),
                                            style = Kit.Label,
                                            color = if (picked == null) Kit.Text else Kit.TextMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    KitListGroup {
                        Column(Modifier.padding(vertical = Kit.SideChange), verticalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
                            Text("Theme", Modifier.padding(horizontal = Kit.SideChange), style = Kit.Body, color = Kit.Text)
                            KitSegmented(
                                listOf(AppTheme.SYSTEM to "System", AppTheme.DARK to "Night", AppTheme.DAY to "Day"),
                                appTheme,
                                onSetAppTheme,
                            )
                            Text("Default Reader font size", Modifier.padding(horizontal = Kit.SideChange), style = Kit.Body, color = Kit.Text)
                            val fontOptions = listOf(0.9f to "Small", 1f to "Normal", 1.15f to "Large")
                            KitSegmented(
                                fontOptions,
                                fontOptions.firstOrNull { kotlin.math.abs(readerDefaultFontScale - it.first) < 0.01f }?.first
                                    ?: readerDefaultFontScale,
                                onSetReaderDefaultFontScale,
                            )
                        }
                    }
                    crashReport?.let {
                        KitListGroup {
                            Column(Modifier.padding(Kit.SideChange), verticalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
                                Text(
                                    "A crash report from the previous launch is available.",
                                    color = Kit.TextMuted,
                                    style = Kit.Hint,
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
                                    KitSecondaryButton("View report", onClick = { crashReportVisible = true })
                                    KitSecondaryButton("Dismiss", onClick = onClearCrashReport)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    BackHandler(enabled = selectingBots) {
        selectingBots = false
        chosenBots.clear()
    }
    if (moveSelectionOpen) {
        KitSheet(onDismiss = { moveSelectionOpen = false }) {
            Text("Move to", style = Kit.Heading, color = Kit.Text)
            state.activeWorkspaces.forEach { workspace ->
                KitMenuRow(
                    label = workspace.name,
                    onClick = {
                        val moving = state.inboxSessions.filter { SessionReadStore.key(it.hostId, it.name) in chosenBots }
                        moving.forEach { onMoveSession(it, workspace) }
                        moveSelectionOpen = false
                        selectingBots = false
                        chosenBots.clear()
                    },
                )
            }
            KitSecondaryButton("Cancel", onClick = { moveSelectionOpen = false }, modifier = Modifier.fillMaxWidth())
        }
    }
    if (crashReportVisible) {
        crashReport?.let { report ->
            val displayName = stringResource(R.string.app_name)
            val reportText = report.asText(displayName)
            KitSheet(onDismiss = { crashReportVisible = false }) {
                Text("Crash report", style = Kit.BodyStrong, color = Kit.Text)
                SelectionContainer(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        reportText,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        style = Kit.Body.copy(fontSize = 11.sp),
                        color = Kit.Text,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(Kit.ControlGap)) {
                    KitSecondaryButton("Copy report", onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("$displayName crash report", reportText))
                        crashReportVisible = false
                    })
                    KitSecondaryButton("Close", onClick = { crashReportVisible = false })
                }
            }
        }
    }
    if (settingsPage == SettingsPage.MAPPING && state.pendingHostKeys.isEmpty()) {
        HostMappingDialog(state, onMapAccountHost, onDismiss = { settingsPage = SettingsPage.PREFERENCES })
    }
    val inboxDictation = dictation
    if (voiceSettingsOpen && inboxDictation != null) {
        VoiceSettingsSheet(
            dictation = inboxDictation,
            onDismiss = { voiceSettingsOpen = false },
            onUploadAccountKey = onUploadCohereKey,
        )
    }
    if (settingsPage != SettingsPage.HIDDEN) return@MultipromptTheme
    state.roomEditor?.let { editor ->
        RoomEditorSheet(
            target = editor,
            onDismiss = onDismissRoomEditor,
            onCreate = onCreateRoom,
            onSave = onUpdateRoom,
            onDelete = onDeleteRoom,
        )
    }
    openRoom?.let { room ->
        Scaffold(modifier = Modifier.fillMaxSize().imePadding(), containerColor = MaterialTheme.colorScheme.background) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                RoomScreen(
                    room = room,
                    lines = roomLines(state.roomEvents, room.members),
                    loading = state.roomEventsLoading,
                    exhausted = state.roomEventsExhausted,
                    error = state.roomEventsError,
                    onLoadOlder = onLoadOlderRoomEvents,
                    onSend = onSendRoomMessage,
                    sending = state.roomSending,
                    sent = state.roomSent,
                    onEdit = { onOpenRoomEditor(room.id) },
                    palette = PaletteActions(
                        newSession = onStartNewSession,
                        newRoom = { onOpenRoomEditor(null) },
                        newWorkspace = {
                            openRoom = null
                            onCloseRoom()
                            workspaceError = null
                            workspaceDialogVisible = true
                        },
                        openSettings = {
                            openRoom = null
                            onCloseRoom()
                            settingsPage = SettingsPage.PREFERENCES
                        },
                        voiceSettings = { if (dictation != null) voiceSettingsOpen = true },
                        setTheme = onSetAppTheme,
                        selectBucket = { bucket ->
                            openRoom = null
                            onCloseRoom()
                            onSelectSessionBucket(bucket)
                        },
                        unreadOnly = state.unreadOnly,
                        toggleUnreadOnly = { onSetUnreadOnly(!state.unreadOnly) },
                        refresh = {
                            onRefresh()
                            onRefreshRooms()
                        },
                        arrangeSplits = {
                            openRoom = null
                            onCloseRoom()
                            splitOrderDialogVisible = true
                        },
                        restartIdleChats = onRestartIdleChats,
                        aiUsage = onShowAiUsage,
                        usageLimits = onShowUsageLimits,
                        releaseNotes = onReleaseNotes,
                        account = PaletteAccount(signedIn, onSignIn, onSignOut),
                        theme = appTheme,
                        voiceCallActive = voiceCallActive,
                        toggleVoiceCall = onToggleVoiceCall,
                        foldOldBackgroundUpdates = state.foldOldBackgroundUpdates,
                        toggleFoldOldBackgroundUpdates = {
                            val fold = !state.foldOldBackgroundUpdates
                            onSetFoldOldBackgroundUpdates(fold)
                            announceFoldUpdates(context, fold)
                        },
                        smartSections = paletteSmartSections(context, state.smartSectionsConfig, onSetSmartSectionsEnabled, onSetSmartSectionShown),
                        showSidebarGroups = state.showSidebarGroups,
                        toggleSidebarGroups = {
                            val show = !state.showSidebarGroups
                            onSetShowSidebarGroups(show)
                            announceSidebarGroups(context, show)
                        },
                        switchToAll = {
                            switchToAllWorkspace(context, state) { split ->
                                openRoom = null
                                onCloseRoom()
                                searchQuery = ""
                                searchVisible = false
                                onSelectWorkspace(split)
                            }
                        },
                        switchToProactive = {
                            switchToProactiveWorkspace(context, state) { split ->
                                openRoom = null
                                onCloseRoom()
                                searchQuery = ""
                                searchVisible = false
                                onSelectWorkspace(split)
                            }
                        },
                    ),
                    onRefresh = {
                        onRefresh()
                        onRefreshRooms()
                    },
                    onBack = {
                        openRoom = null
                        onCloseRoom()
                    },
                    dictation = dictation,
                    onRequireDictationKey = { voiceSettingsOpen = true },
                    fontScale = readerDefaultFontScale,
                    extraMentionChats = roomAllMentionChats,
                    onSessionLink = { target ->
                        openRoom = null
                        onCloseRoom()
                        onOpenMentionedSession(target)
                    },
                )
            }
        }
        return@MultipromptTheme
    }
    hibernatePromptSession?.let { session ->
        HibernateDialog(
            session = session,
            onDismiss = { hibernatePromptSession = null },
            onHibernate = { choice ->
                hibernatePromptSession = null
                onHibernate(session, choice)
            },
        )
    }
    moveSessionTarget?.let { session ->
        KitSheet(onDismiss = { moveSessionTarget = null }) {
            Text("Move to", style = Kit.Heading, color = Kit.Text)
            state.activeWorkspaces.forEach { workspace ->
                KitMenuRow(
                    label = workspace.name,
                    onClick = {
                        moveSessionTarget = null
                        onMoveSession(session, workspace)
                    },
                )
            }
            KitSecondaryButton("Cancel", onClick = { moveSessionTarget = null }, modifier = Modifier.fillMaxWidth())
        }
    }
    endPromptSession?.let { session ->
        DestructiveConfirmationSheet(
            title = "End ${session.displayName} completely?",
            warning = "This kills the coding agent and tmux session without saving a restore record.",
            confirmLabel = "End session",
            onDismiss = { endPromptSession = null },
            onConfirm = {
                endPromptSession = null
                onEnd(session)
            },
        )
    }
    if (splitOrderDialogVisible) {
        KitSheet(onDismiss = { splitOrderDialogVisible = false }) {
            Text("Arrange splits", style = Kit.Heading, color = Kit.Text)
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    if (state.allSplitOnRight) {
                        "Automatic order keeps All on the right, beside the most recently active splits."
                    } else {
                        "Automatic order keeps All on the left, then the most recently active splits."
                    },
                    style = Kit.Hint,
                    color = Kit.TextMuted,
                )
                arrangedWorkspaceSplitIds.forEachIndexed { index, splitId ->
                    val workspace = splitId?.let { id ->
                        state.workspaces.firstOrNull { it.id == id }
                    }
                    val splitName = workspace?.name ?: "All"
                    val sessionCount = InboxSplitFilter.activeSessionCount(
                        sessions = state.inboxSessions,
                        splitId = splitId,
                        archivedKeys = state.archivedSessionKeys,
                        sessionWorkspaceIds = state.sessionWorkspaceIds,
                        isMuted = { isMutedSession(it, state) },
                        hibernatedKeys = state.syncedHibernatedSessionKeys,
                        dissolvedKeys = dissolvedKeys,
                        lifecycle = { session -> state.sessionLifecycles[SessionReadStore.key(session.hostId, session.name)] },
                        isExcluded = { isHiddenFromInbox(it, state) },
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(splitName, style = Kit.Body, color = Kit.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "$sessionCount",
                            style = Kit.Label,
                            color = Kit.TextMuted,
                        )
                        if (workspace != null) {
                            Text(
                                "Archive",
                                modifier = Modifier.clickable { onArchiveWorkspace(workspace.id) }.padding(horizontal = 8.dp, vertical = 12.dp),
                                style = Kit.Label,
                                color = Kit.Text,
                            )
                        }
                        KitSecondaryButton(
                            text = "↑",
                            onClick = {
                                onMoveWorkspaceSplit(splitId, if (state.allSplitOnRight) 1 else -1)
                            },
                            enabled = index > 0,
                        )
                        KitSecondaryButton(
                            text = "↓",
                            onClick = {
                                onMoveWorkspaceSplit(splitId, if (state.allSplitOnRight) -1 else 1)
                            },
                            enabled = index < arrangedWorkspaceSplitIds.lastIndex,
                        )
                    }
                }
                if (state.archivedWorkspaces.isNotEmpty()) {
                    KitSectionLabel("Archived workspaces")
                    state.archivedWorkspaces.forEach { archived ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(archived.name, style = Kit.Body, color = Kit.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "Restore",
                                modifier = Modifier.clickable { onRestoreWorkspace(archived.id) }.padding(horizontal = 8.dp, vertical = 12.dp),
                                style = Kit.Label,
                                color = Kit.Text,
                            )
                        }
                    }
                }
            }
            KitSecondaryButton("Automatic order", onClick = onResetWorkspaceSplitOrder, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton("Done", onClick = { splitOrderDialogVisible = false }, modifier = Modifier.fillMaxWidth())
        }
    }
    state.aiUsage?.let { usage ->
        AiUsageSheet(usage, onDismissAiUsage)
    }
    if (workspaceDialogVisible) {
        KitSheet(onDismiss = { workspaceDialogVisible = false }) {
            Text("New workspace", style = Kit.Heading, color = Kit.Text)
            OutlinedTextField(
                workspaceName,
                { workspaceName = it; workspaceError = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Name") },
                singleLine = true,
            )
            workspaceError?.let { InlineError(it) }
            KitSecondaryButton("Cancel", onClick = { workspaceDialogVisible = false }, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton("Create", onClick = {
                workspaceError = onCreateWorkspace(workspaceName)
                if (workspaceError == null) {
                    workspaceDialogVisible = false
                    workspaceName = ""
                }
            }, modifier = Modifier.fillMaxWidth())
        }
    }
    val anyEta = state.sessionEtas.isNotEmpty() || state.selectedWorkspaceId == FREQUENT_SPLIT_ID
    var etaNowMillis by remember { mutableStateOf(nowMillis()) }
    LaunchedEffect(anyEta) {
        while (anyEta) {
            etaNowMillis = nowMillis()
            delay(1_000)
        }
    }
    val normalizedQuery = searchQuery.trim()
    val searching = normalizedQuery.isNotBlank()
    val matchingSessions = if (searching) emptyList() else SessionBucketFilter.visible(
        sessions = state.inboxSessions,
        bucket = state.sessionBucket,
        archivedKeys = state.archivedSessionKeys,
        unreadKeys = state.unreadSessionKeys,
        unreadOnly = state.unreadOnly,
        hibernatedKeys = state.syncedHibernatedSessionKeys,
        dissolvedKeys = dissolvedKeys,
        lifecycle = { session -> state.sessionLifecycles[SessionReadStore.key(session.hostId, session.name)] },
    )
        .filterNot { isHiddenAsMuted(it, state) }
        .filterNot { isHiddenFromInbox(it, state) }
        .filter { session ->
            InboxSplitFilter.accepts(
                selectedWorkspaceId = state.selectedWorkspaceId,
                workspaceId = state.sessionWorkspaceIds[SessionReadStore.key(session.hostId, session.name)],
                searching = false,
                favorite = isFavoriteSession(session, state),
                proactive = session.activeProactive() != null,
            )
        }
    val inboxPinnedKeys = state.inboxPinnedKeys()
    val splitPinnedKeys = state.splitPinnedKeys()
    val reversedSessions = !searching && state.newestSessionsAtBottom
    val sortedSessions = when {
        searching -> SessionSearch.rankPalette(
            state.inboxSessions, normalizedQuery, state.sessionInteractionEpochSeconds, state.accountLayout, state.accountHosts,
        )
        state.selectedWorkspaceId == FREQUENT_SPLIT_ID -> frequentSessions(
            matchingSessions, state.accountLayout, state.accountHosts, etaNowMillis, state.syncedFrequentActivity,
        )
        else -> SessionSearch.newestFirst(
            matchingSessions, state.sessionInteractionEpochSeconds, state.accountLayout, state.accountHosts,
            state.syncedFrequentActivity, state.sessionLifecycles, System.currentTimeMillis(),
        )
    }
    val matchingWorkspaces = if (searching) {
        SessionSearch.rankWorkspaces(state.workspaces, state.archivedWorkspaceIds, normalizedQuery)
    } else {
        emptyList()
    }
    var frozenOrder by remember(
        state.sessionBucket, state.selectedWorkspaceId, normalizedQuery, state.unreadOnly,
        state.newestSessionsAtBottom, state.readerSession != null, state.terminalSession != null,
        inboxVisible,
    ) { mutableStateOf(InboxOrderFreeze.snapshot(sortedSessions)) }
    var refreshOrderWhenSettled by remember { mutableStateOf(false) }
    LaunchedEffect(state.refreshing, refreshOrderWhenSettled) {
        if (refreshOrderWhenSettled && !state.refreshing) {
            frozenOrder = frozenOrder.refresh(sortedSessions)
            refreshOrderWhenSettled = false
        }
    }
    val freezeInbox = state.sessionBucket == SessionBucket.OPEN && normalizedQuery.isBlank() && !refreshOrderWhenSettled
    val frozenDisplay = remember(frozenOrder, sortedSessions, reversedSessions) {
        frozenOrder.display(sortedSessions, prependNew = reversedSessions)
    }
    SideEffect {
        if (freezeInbox) frozenOrder = frozenOrder.includeNew(sortedSessions, prependNew = reversedSessions)
    }
    val visibleSessions = if (searching) sortedSessions else InboxOrder.display(
        if (freezeInbox) frozenDisplay.sessions else sortedSessions, inboxPinnedKeys, reversedSessions,
    )
    val reorderInbox by rememberUpdatedState<() -> Unit> {
        if (frozenDisplay.pendingUpdatesCount > 0) {
            frozenOrder = frozenOrder.refresh(sortedSessions)
        }
    }
    var idleNowMs by remember { mutableStateOf(nowMillis()) }
    LaunchedEffect(freezeInbox) {
        if (!freezeInbox) {
            idleNowMs = nowMillis()
            return@LaunchedEffect
        }
        while (true) {
            delay(INBOX_REORDER_INTERVAL_MS)
            idleNowMs = nowMillis()
            reorderInbox()
        }
    }
    val refreshInbox = {
        movedToDone = null
        frozenOrder = frozenOrder.refresh(sortedSessions)
        refreshOrderWhenSettled = true
        onRefresh()
        onRefreshRooms()
    }
    val doneWorkingCount = DoneWorkingCount.count(state.inboxSessions) { session ->
        SessionBucketFilter.inBucket(
            session, SessionBucket.WAITING, state.archivedSessionKeys, state.syncedHibernatedSessionKeys, dissolvedKeys,
            lifecycle = state.sessionLifecycles[SessionReadStore.key(session.hostId, session.name)],
        )
    }
    val doneTitle = doneWorkingTitle(doneWorkingCount)
    LaunchedEffect(state.sessionBucket, state.selectedWorkspaceId, state.readerSession != null, state.terminalSession != null, inboxVisible) {
        movedToDone = null
    }
    val visibleDissolvedSessions = if (state.sessionBucket == SessionBucket.DISSOLVED && state.selectedWorkspaceId !in VIEW_SPLIT_IDS) {
        state.dissolvedSessions.filter { session ->
            normalizedQuery.isBlank() ||
                session.displayName.contains(normalizedQuery, ignoreCase = true) ||
                session.tmuxSessionName.contains(normalizedQuery, ignoreCase = true) ||
                session.workspaceName.contains(normalizedQuery, ignoreCase = true)
        }
    } else {
        emptyList()
    }
    val roomsContext = LocalContext.current.applicationContext
    val drafts = remember(roomsContext) { SessionReadStore(roomsContext) }
    var draftKeys by remember(drafts) { mutableStateOf(drafts.draftKeys()) }
    DisposableEffect(drafts) {
        draftKeys = drafts.draftKeys()
        val stopObserving = drafts.observeDrafts { draftKeys = drafts.draftKeys() }
        onDispose { stopObserving() }
    }
    val rooms = remember(state.rooms, state.sessionBucket, state.selectedWorkspaceId, state.unreadOnly, searching, normalizedQuery) {
        InboxTimeline.visibleRooms(
            rooms = state.rooms,
            bucket = state.sessionBucket,
            selectedWorkspaceId = state.selectedWorkspaceId,
            unreadOnly = state.unreadOnly,
            searching = searching,
            query = normalizedQuery,
        )
    }
    val pinnedSessions = if (inboxPinnedKeys.isEmpty()) emptyList() else visibleSessions.filter {
        SessionReadStore.key(it.hostId, it.name) in inboxPinnedKeys
    }
    val pinnedInAll = pinnedSessions.any(state::pinsInAll)
    val sleepingKeys = remember(
        visibleSessions, state.unreadSessionKeys, state.reminderDueSessionKeys, state.sessionInteractionEpochSeconds,
        state.syncedFrequentActivity, state.accountLayout, state.accountHosts, idleNowMs, splitPinnedKeys,
    ) { idleSleepingKeys(visibleSessions, state, idleNowMs) }
    val smartSectionsShown = state.sessionBucket == SessionBucket.OPEN &&
        state.smartSectionsConfig.appliesTo(state.selectedWorkspaceId, state.unreadOnly, searching)
    val savedGroups = remember(visibleSessions, state.accountLayout, state.accountHosts, state.selectedWorkspaceId, pinnedSessions, reversedSessions, searching, state.showSidebarGroups) {
        if (searching) listOfNotNull(SessionGroup(null, visibleSessions).takeIf { visibleSessions.isNotEmpty() }) else SessionGroups.sections(
            items = visibleSessions,
            pinned = if (state.showSidebarGroups || state.selectedWorkspaceId != null || pinnedInAll) pinnedSessions else emptyList(),
            order = state.accountLayout?.groupOrder?.let { if (reversedSessions) it.asReversed() else it },
            showGroups = state.showSidebarGroups,
            atEnd = reversedSessions,
            alwaysHeadPinned = pinnedInAll,
        ) { session ->
            val tab = state.accountLayout?.let { AccountHostMap.tabFor(session, it, state.accountHosts) }
            tab?.groupIn(state.selectedWorkspaceId == FAVORITES_SPLIT_ID)
        }
    }
    val listOpenSession = state.readerSession?.let { SessionReadStore.key(it.hostId, it.name) }
    val sessionGroups = remember(
        visibleSessions, savedGroups, smartSectionsShown, state.smartSectionsConfig, state.unreadSessionKeys, sleepingKeys, pinnedSessions, reversedSessions,
        listOpenSession, state.pinnedSmartSection,
    ) {
        if (!smartSectionsShown) savedGroups else smartSectionGroups(
            visibleSessions, state.smartSectionsConfig, state.unreadSessionKeys, idleNowMs,
            pinned = pinnedSessions,
            atEnd = reversedSessions,
            activeSessionKey = listOpenSession,
            pinnedSmartSection = state.pinnedSmartSection,
        ) { SessionReadStore.key(it.hostId, it.name) in sleepingKeys }
    }
    val inboxGroups = remember(sessionGroups, rooms, reversedSessions) {
        InboxTimeline.interleaveGroups(sessionGroups, rooms, reversedSessions)
    }
    val collapsedKeys = remember(state.collapsedSectionKeys, state.smartSectionCollapsed, smartSectionsShown, normalizedQuery) {
        when {
            normalizedQuery.isNotBlank() -> emptySet()
            smartSectionsShown -> collapsedSmartSectionKeys(state.smartSectionCollapsed) +
                state.collapsedSectionKeys.filter { it == SessionGroups.PINNED_KEY }
            else -> state.collapsedSectionKeys
        }
    }
    val sessionListEntries = inboxGroups.sumOf { group ->
        (if (SessionGroups.collapsed(group, inboxGroups, collapsedKeys)) 0 else group.items.size) +
            if (SessionGroups.heading(group, inboxGroups) != null) 1 else 0
    } + matchingWorkspaces.size +
        state.hostErrors.count { (hostId, error) -> hostId !in state.cachedHostIds && !SshProblem.isKeyRejected(error) }
    val listEnd = remember { InboxListEnd() }
    val openSplitId = state.selectedWorkspaceId.takeIf { it == null || it in displayedWorkspaceSplitIds }
    LaunchedEffect(sessionListState, listEnd, openSplitId, sessionListEntries) {
        if (listEnd.revealsNewest(openSplitId, sessionListEntries, sessionListState.firstVisibleItemIndex)) {
            sessionListState.scrollToItem(0)
        }
    }
    val newestRowKey = inboxGroups.firstNotNullOfOrNull { group ->
        group.items.firstOrNull()?.takeUnless { SessionGroups.collapsed(group, inboxGroups, collapsedKeys) }
    }?.let(::inboxRowKey)
    SideEffect {
        val atNewest = sessionListState.firstVisibleItemIndex == 0 && sessionListState.firstVisibleItemScrollOffset == 0
        if (listEnd.keepsNewestAtEnd(newestRowKey, atNewest)) sessionListState.requestScrollToItem(0)
    }
    val listHostErrors = remember(state.hostErrors) { state.hostErrors }
    val listCachedHostIds = remember(state.cachedHostIds) { state.cachedHostIds }
    val listAccountLayout = remember(state.accountLayout) { state.accountLayout }
    val listAccountHosts = remember(state.accountHosts) { state.accountHosts }
    val listSyncedFavorites = remember(state.syncedFavoriteSessionKeys) { state.syncedFavoriteSessionKeys }
    val listSyncedUnfavorited = remember(state.syncedUnfavoritedSessionKeys) { state.syncedUnfavoritedSessionKeys }
    val listSyncedMuted = remember(state.syncedMutedSessionKeys) { state.syncedMutedSessionKeys }
    val listSyncedUnmuted = remember(state.syncedUnmutedSessionKeys) { state.syncedUnmutedSessionKeys }
    val listSyncedInboxExcluded = remember(state.syncedInboxExcludedSessionKeys) { state.syncedInboxExcludedSessionKeys }
    val listWorkspaces = remember(state.workspaces, state.archivedWorkspaceIds) { state.activeWorkspaces }
    val listUnreadKeys = remember(state.unreadSessionKeys) { state.unreadSessionKeys }
    val listUnreadCounts = remember(state.unreadCounts) { state.unreadCounts }
    val listArchivedKeys = remember(state.archivedSessionKeys) { state.archivedSessionKeys }
    val listHibernatedKeys = remember(state.syncedHibernatedSessionKeys) { state.syncedHibernatedSessionKeys }
    val listDissolvedKeys = remember(dissolvedKeys) { dissolvedKeys }
    val listLifecycles = remember(state.sessionLifecycles) { state.sessionLifecycles }
    val listReminderDueKeys = remember(state.reminderDueSessionKeys) { state.reminderDueSessionKeys }
    val listPinnedKeys = remember(splitPinnedKeys) { splitPinnedKeys }
    val listInAll = state.selectedWorkspaceId == null
    val listWorkspaceNames = remember(state.workspaces) { state.workspaces.associate { it.id to it.name } }
    val listSessionWorkspaceIds = remember(state.sessionWorkspaceIds) { state.sessionWorkspaceIds }
    val listSearching = searching
    val listWorkspaceMatches = remember(matchingWorkspaces) { matchingWorkspaces }
    val listArchivedWorkspaceIds = remember(state.archivedWorkspaceIds) { state.archivedWorkspaceIds }
    val openWorkspaceMatch = { workspace: Workspace ->
        if (workspace.id in listArchivedWorkspaceIds) onRestoreWorkspace(workspace.id)
        onSelectWorkspace(workspace.id)
        searchQuery = ""
        searchVisible = false
        focusManager.clearFocus()
    }
    val listSignedIn = state.signedIn
    val listBucket = state.sessionBucket
    val listShowGroups = state.showSidebarGroups
    val listFavorites = state.selectedWorkspaceId == FAVORITES_SPLIT_ID
    val listDissolved = remember(visibleDissolvedSessions) { visibleDissolvedSessions }
    val listEmpty = visibleSessions.isEmpty() && rooms.isEmpty() && listWorkspaceMatches.isEmpty() && listDissolved.isEmpty() && !state.refreshing
    val listEmptyLabel = when {
        searching -> "No sessions match “$normalizedQuery”"
        listFavorites -> "No starred sessions"
        state.selectedWorkspaceId == FREQUENT_SPLIT_ID -> "No frequent sessions"
        state.selectedWorkspaceId == PROACTIVE_WORKSPACE_ID -> "No proactive chats"
        listBucket == SessionBucket.ARCHIVE -> "Nothing hibernated yet"
        listBucket == SessionBucket.WAITING -> "Nothing done yet"
        listBucket == SessionBucket.DISSOLVED -> "Nothing dissolved yet"
        state.unreadOnly -> "No unread sessions"
        else -> "This split is clear"
    }
    val storedPins = (if (listInAll) state.allPinnedSessionKeys.map { it to true } else emptyList()) + state.pinnedSessionKeys.map { it to false }
    var lastStoredPins by remember(listInAll) { mutableStateOf(storedPins) }
    LaunchedEffect(storedPins, reversedSessions, sessionListEntries) {
        val added = storedPins - lastStoredPins.toSet()
        lastStoredPins = storedPins
        if (added.any { it.first in splitPinnedKeys } && sessionListEntries > 0) {
            sessionListState.scrollToItem(if (reversedSessions) sessionListEntries - 1 else 0)
        }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding()
            .onGloballyPositioned { scaffoldOrigin = it.positionInRoot() }
            .pointerInput(movedToDone) {
                if (movedToDone != null) awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed && !doneTabBounds.contains(it.position + scaffoldOrigin) }) {
                            movedToDone = null
                            break
                        }
                    }
                }
            },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Box(Modifier.fillMaxWidth()) {
            TopFade {
                Row(
                    Modifier.fillMaxWidth()
                        .then(if (LocalMaterial3.current) Modifier.height(64.dp) else Modifier)
                        .padding(horizontal = 8.dp, vertical = if (LocalReaderStyle.current) ReaderScreenPadding else if (LocalMaterial3.current) 0.dp else 2.dp)
                        .then(if (LocalReaderStyle.current) Modifier.offset(y = (-6).dp) else Modifier),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        KitInboxPill(
                            text = (if (state.sessionBucket == SessionBucket.WAITING) doneTitle else bucketTitle(state.sessionBucket)) + if (state.unreadOnly) " · Unread" else "",
                            count = visibleSessions.size,
                            onClick = { movedToDone = null; bucketMenuExpanded = true },
                            modifier = Modifier.semantics { contentDescription = "Switch session bucket" },
                        )
                        KitMenu(
                            expanded = bucketMenuExpanded,
                            onDismissRequest = { bucketMenuExpanded = false },
                        ) {
                            SessionBucket.entries.forEach { bucket ->
                                KitMenuRow(
                                    label = if (bucket == SessionBucket.WAITING) doneTitle else bucketTitle(bucket),
                                    onClick = {
                                        bucketMenuExpanded = false
                                        onSelectSessionBucket(bucket)
                                    },
                                )
                            }
                            KitMenuRow(
                                label = "Unread only",
                                trailingText = if (state.unreadOnly) "On" else "Off",
                                onClick = {
                                    bucketMenuExpanded = false
                                    onSetUnreadOnly(!state.unreadOnly)
                                },
                            )
                        }
                    }
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.refreshing && state.sessions.isEmpty()) {
                            CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
                        }
                        KitRoundButton(onClick = {
                                movedToDone = null
                                searchVisible = !searchVisible
                                if (!searchVisible) {
                                    searchQuery = ""
                                    focusManager.clearFocus()
                                }
                            }, icon = if (searchVisible) Icons.Default.Close else Icons.Default.Search, description = if (searchVisible) "Close session search" else "Search sessions", modifier = Modifier.minimumInteractiveComponentSize())
                        if (state.creatingSession) {
                            CircularProgressIndicator(Modifier.minimumInteractiveComponentSize().size(Kit.ControlHeight), strokeWidth = 2.dp)
                        } else {
                            KitRoundButton(onClick = onStartNewSession, icon = Icons.Default.Add, description = "New session", modifier = Modifier.minimumInteractiveComponentSize())
                        }
                        InboxOverflowMenu(
                            PaletteActions(
                                newSession = onStartNewSession,
                                newRoom = if (state.hosts.any { it.backend == HostBackend.MULTIBOT }) {
                                    { onOpenRoomEditor(null) }
                                } else null,
                                newWorkspace = {
                                    workspaceError = null
                                    workspaceDialogVisible = true
                                },
                                openSettings = { settingsPage = SettingsPage.PREFERENCES },
                                voiceSettings = {
                                    if (dictation != null) voiceSettingsOpen = true else settingsPage = SettingsPage.PREFERENCES
                                },
                                setTheme = onSetAppTheme,
                                selectBucket = onSelectSessionBucket,
                                unreadOnly = state.unreadOnly,
                                toggleUnreadOnly = { onSetUnreadOnly(!state.unreadOnly) },
                                refresh = refreshInbox,
                                restartIdleChats = onRestartIdleChats,
                                arrangeSplits = { splitOrderDialogVisible = true },
                                aiUsage = onShowAiUsage,
                                usageLimits = onShowUsageLimits,
                                releaseNotes = onReleaseNotes,
                                account = PaletteAccount(signedIn, onSignIn, onSignOut),
                                theme = appTheme,
                                voiceCallActive = voiceCallActive,
                                toggleVoiceCall = onToggleVoiceCall,
                                foldOldBackgroundUpdates = state.foldOldBackgroundUpdates,
                                toggleFoldOldBackgroundUpdates = {
                                    val fold = !state.foldOldBackgroundUpdates
                                    onSetFoldOldBackgroundUpdates(fold)
                                    announceFoldUpdates(context, fold)
                                },
                                smartSections = paletteSmartSections(context, state.smartSectionsConfig, onSetSmartSectionsEnabled, onSetSmartSectionShown),
                                showSidebarGroups = state.showSidebarGroups,
                                toggleSidebarGroups = {
                                    val show = !state.showSidebarGroups
                                    onSetShowSidebarGroups(show)
                                    announceSidebarGroups(context, show)
                                },
                                switchToAll = {
                                    switchToAllWorkspace(context, state) { split ->
                                        searchQuery = ""
                                        searchVisible = false
                                        focusManager.clearFocus()
                                        onSelectWorkspace(split)
                                    }
                                },
                                switchToProactive = {
                                    switchToProactiveWorkspace(context, state) { split ->
                                        searchQuery = ""
                                        searchVisible = false
                                        focusManager.clearFocus()
                                        onSelectWorkspace(split)
                                    }
                                },
                            ),
                        )
                    }
                }
                if (searchVisible) {
                    Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .then(if (LocalReaderStyle.current) Modifier.border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), ReaderComposerShape) else Modifier)
                                .focusRequester(searchFocusRequester),
                            filled = true,
                            search = true,
                            placeholder = { Text("Search all sessions") },
                            leadingIcon = { Icon(Icons.Default.Search, null) },
                            trailingIcon = if (searchQuery.isNotEmpty()) {
                                {
                                    KitRoundButton(onClick = { searchQuery = "" }, icon = Icons.Default.Close, description = "Clear search", modifier = Modifier.minimumInteractiveComponentSize())
                                }
                            } else {
                                null
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        )
                    }
                }
                if (LocalMaterial3.current) {
                    ScrollableTabRow(
                        selectedTabIndex = displayedWorkspaceSplitIds.indexOf(state.selectedWorkspaceId).coerceAtLeast(0),
                        edgePadding = 16.dp,
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.primary,
                        indicator = { positions ->
                            val index = displayedWorkspaceSplitIds.indexOf(state.selectedWorkspaceId).coerceAtLeast(0)
                            Box(
                                Modifier.tabIndicatorOffset(positions[index]).height(3.dp)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
                            )
                        },
                        divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) },
                    ) {
                        displayedWorkspaceSplitIds.forEach { id ->
                            Tab(
                                selected = state.selectedWorkspaceId == id,
                                onClick = { onSelectWorkspace(id) },
                                modifier = Modifier.height(Kit.ControlHeight),
                                selectedContentColor = MaterialTheme.colorScheme.primary,
                                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (id == FAVORITES_SPLIT_ID) {
                                            FavoriteBookmark()
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            when (id) {
                                                null -> "All"
                                                FAVORITES_SPLIT_ID -> "Favorites"
                                                FREQUENT_SPLIT_ID -> "Frequent"
                                                PROACTIVE_WORKSPACE_ID -> "Proactive"
                                                else -> state.workspaces.firstOrNull { it.id == id }?.name.orEmpty()
                                            },
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
                if (state.cachedHostIds.isNotEmpty()) {
                    CachedSessionsNotice(
                        hostLabels = state.cachedHostIds.mapNotNull { hostLabels[it] },
                        onRetry = refreshInbox,
                        retryEnabled = !state.refreshing,
                    )
                }
                state.sessionActionError?.let { error ->
                    DismissibleError(message = error, onDismiss = onClearSessionActionError)
                }
            }
            if (selectingBots) {
                Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${chosenBots.size} selected",
                            modifier = Modifier.weight(1f),
                            style = Kit.BodyStrong,
                            color = Kit.Text,
                        )
                        KitSecondaryButton("Cancel", onClick = {
                            selectingBots = false
                            chosenBots.clear()
                        })
                        KitPrimaryButton("Move to…", onClick = { moveSelectionOpen = true }, enabled = chosenBots.isNotEmpty())
                    }
                }
            }
            }
        },
        bottomBar = {
            if (!LocalMaterial3.current) {
                FloatingBottomBar {
                    val fadeColor = kit().text
                    Box(
                        Modifier.fillMaxWidth()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                val edge = Kit.ScreenEdge.toPx()
                                drawRect(
                                    Brush.horizontalGradient(
                                        0f to fadeColor.copy(alpha = 0f),
                                        (edge / size.width) to fadeColor,
                                        (1f - edge / size.width) to fadeColor,
                                        1f to fadeColor.copy(alpha = 0f),
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                            .onGloballyPositioned { splitBarWidth[0] = it.size.width }
                            .horizontalScroll(splitScrollState),
                        contentAlignment = if (state.allSplitOnRight) Alignment.CenterEnd else Alignment.CenterStart,
                    ) {
                        Row(
                            Modifier.padding(horizontal = Kit.ScreenEdge, vertical = Kit.ControlGap),
                            horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            displayedWorkspaceSplitIds.forEach { id ->
                                val name = when (id) {
                                    null -> "All"
                                    FAVORITES_SPLIT_ID -> "Favorites"
                                    FREQUENT_SPLIT_ID -> "Frequent"
                                    PROACTIVE_WORKSPACE_ID -> "Proactive"
                                    else -> state.workspaces.firstOrNull { it.id == id }?.name.orEmpty()
                                }
                                key(id, displayedWorkspaceSplitIds) {
                                    Box(Modifier.onGloballyPositioned { coordinates ->
                                        val origin = coordinates.parentLayoutCoordinates?.localPositionOf(coordinates, Offset.Zero)?.x ?: 0f
                                        splitPillSpans[id] = origin to origin + coordinates.size.width
                                    }) {
                                        if (state.selectedWorkspaceId == id) {
                                            KitSplitPill(name, selected = true, onClick = { onSelectWorkspace(id) }, modifier = Modifier.semantics { selected = true })
                                        } else {
                                            KitSplitPill(name, selected = false, onClick = { onSelectWorkspace(id) }, modifier = Modifier.semantics { selected = false })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
        if (state.hosts.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState("No sessions yet", "Configure servers through the CLI, then check Host mapping in Settings.") { settingsPage = SettingsPage.MAPPING }
            }
        } else PullToRefreshBox(
            isRefreshing = refreshOrderWhenSettled && state.refreshing,
            onRefresh = refreshInbox,
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .horizontalSwipe(onSwitchWorkspace, PointerEventPass.Final),
                state = sessionListState,
                contentPadding = PaddingValues(top = padding.calculateTopPadding() + 4.dp, bottom = padding.calculateBottomPadding() + Kit.ControlGap + 4.dp),
                reverseLayout = reversedSessions,
            ) {
                listHostErrors.forEach { (hostId, error) ->
                    if (hostId !in listCachedHostIds && !SshProblem.isKeyRejected(error)) {
                        item(key = "error-$hostId") { InlineError(error) }
                    }
                }
                inboxGroups.forEach { group ->
                    val collapsed = SessionGroups.collapsed(group, inboxGroups, collapsedKeys)
                    val heading: () -> Unit = {
                        val title = SessionGroups.heading(group, inboxGroups)
                        if (title != null) {
                            item(key = SessionGroups.key(group)) {
                                val name = SessionGroups.renameTarget(group)
                                val sectionKey = SessionGroups.key(group)
                                val toggleSection = { group.smart?.let { onToggleSmartSection(it.id) } ?: onToggleSection(sectionKey) }
                                val toggleLabel = if (collapsed) "Expand section" else "Collapse section"
                                KitSectionLabel(
                                    if (collapsed) "$title · ${group.items.size}" else title,
                                    if (name == null) Modifier.clickable(onClickLabel = toggleLabel, role = Role.Button, onClick = toggleSection)
                                    else Modifier.combinedClickable(
                                        onClickLabel = toggleLabel,
                                        role = Role.Button,
                                        onClick = toggleSection,
                                        onLongClickLabel = "Rename group",
                                        onLongClick = {
                                            groupDraft = name
                                            groupError = null
                                            renameGroupPrompt = name
                                        },
                                    ),
                                )
                            }
                        }
                    }
                    if (!reversedSessions) heading()
                    if (!collapsed) items(group.items, key = ::inboxRowKey) { row ->
                        if (row is InboxRow.Room) {
                            RoomRow(row.summary) {
                                openRoom = row.summary
                                onOpenRoom(row.entry.id)
                            }
                            return@items
                        }
                        val session = (row as InboxRow.Session).session
                        val key = SessionReadStore.key(session.hostId, session.name)
                        val tab = listAccountLayout?.let { AccountHostMap.tabFor(session, it, listAccountHosts) }
                        val starred = isFavoriteSession(session, listAccountLayout, listAccountHosts, listSyncedFavorites, listSyncedUnfavorited)
                        val muted = isMutedSession(session, listAccountLayout, listAccountHosts, listSyncedMuted, listSyncedUnmuted)
                        val pinned = key in listPinnedKeys
                        val archived = key in listArchivedKeys
                        val searchCue = if (listSearching) {
                            when (
                                val bucket = SessionBucketFilter.bucketOf(
                                    session, listArchivedKeys, listHibernatedKeys, listDissolvedKeys,
                                    lifecycle = listLifecycles[SessionReadStore.key(session.hostId, session.name)],
                                )
                            ) {
                                SessionBucket.OPEN, SessionBucket.DISSOLVED -> null
                                else -> listWorkspaceNames[listSessionWorkspaceIds[key]]
                                    ?.let { "$it · ${bucketTitle(bucket)}" } ?: bucketTitle(bucket)
                            }
                        } else null
                        CompositionLocalProvider(
                            LocalOpenSession provides listOpenSession,
                            LocalBotSelection provides if (selectingBots) BotSelection(chosenBots.toSet()) { session ->
                                val key = SessionReadStore.key(session.hostId, session.name)
                                if (key in chosenBots) chosenBots.remove(key) else chosenBots.add(key)
                            } else null,
                            LocalStartSelection provides { session ->
                                selectingBots = true
                                chosenBots.clear()
                                chosenBots.add(SessionReadStore.key(session.hostId, session.name))
                            },
                        ) {
                            val lifecycle = listLifecycles[key]
                            val hibernated = lifecycle?.let { it.isHibernating(System.currentTimeMillis()) && !it.dissolved } == true
                            SessionCard(
                                session = session,
                                workspaces = listWorkspaces,
                                unread = key in listUnreadKeys,
                                unreadCount = listUnreadCounts[key] ?: 1,
                                archived = archived || session.multibotArchived || lifecycle?.dissolved == true,
                                hibernated = hibernated,
                                pinned = pinned,
                                pinEnabled = pinned || listBucket != SessionBucket.ARCHIVE,
                                onTogglePin = {
                                    if (listInAll && session.isMultibot) onSetPinnedInAll(session, !pinned) else onSetPinned(session, !pinned)
                                },
                                starred = starred,
                                hasDraft = key in draftKeys,
                                dueReminder = key in listReminderDueKeys,
                                idleSleeping = key in sleepingKeys,
                                onToggleFavorite = if (listSignedIn) {
                                    { onSetFavorite(session, tab, !starred) }
                                } else null,
                                muted = muted,
                                onToggleMute = if (listSignedIn) {
                                    { onSetMuted(session, tab, !muted) }
                                } else null,
                                inboxExcluded = key in listSyncedInboxExcluded,
                                onToggleInboxExcluded = if (listSignedIn) {
                                    { onSetInboxExcluded(session, key !in listSyncedInboxExcluded) }
                                } else null,
                                onClick = { movedToDone = null; onOpen(session) },
                                onOpenTerminal = { movedToDone = null; onOpenTerminal(session) },
                                onArchive = {
                                    onArchive(session)
                                    if (listBucket == SessionBucket.OPEN) movedToDone = session
                                },
                                onHibernate = { movedToDone = null; hibernatePromptSession = session },
                                onWake = { onWake(session) },
                                onSwipeWake = {
                                    movedToDone = null
                                    if (hibernated) onWake(session) else hibernatePromptSession = session
                                },
                                onArchiveToggle = {
                                    movedToDone = null
                                    if (archived || session.multibotArchived) onRestore(session) else onArchive(session)
                                },
                                onMarkUnread = { onMarkUnread(session) },
                                onMove = { moveSessionTarget = session },
                                onRename = {
                                    renameDraft = session.displayName
                                    renameError = null
                                    renamePromptSession = session
                                },
                                onDissolve = { onDissolve(session) },
                                onEnd = { endPromptSession = session },
                                onForget = { onForgetSession(session) },
                                onMoveToGroup = if (tab != null && listSignedIn) ({ if (listShowGroups) groupMoveTarget = tab else announceSidebarGroupsOff(context) }) else null,
                                inFavoritesView = listFavorites,
                                searchCue = searchCue,
                            )
                        }
                    }
                    if (reversedSessions) heading()
                }
                items(listWorkspaceMatches, key = { "workspace:${it.id}" }) { workspace ->
                    KitListRow(
                        label = workspace.name,
                        modifier = Modifier.semantics { contentDescription = "Workspace result ${workspace.name}" },
                        trailing = {
                            Text(
                                if (workspace.id in listArchivedWorkspaceIds) "Archived workspace" else "Workspace",
                                style = Kit.Hint,
                                color = Kit.TextMuted,
                            )
                        },
                        onClick = { openWorkspaceMatch(workspace) },
                    )
                }
                items(listDissolved, key = { "dissolved:${it.key}" }) { session ->
                    DissolvedSessionCard(
                        session = session,
                        onRestore = { onRestoreDissolved(session) },
                        onForget = { onForgetDissolved(session) },
                    )
                }
                if (listEmpty) {
                    item(key = "empty-sessions") {
                        Text(listEmptyLabel, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        movedToDone?.let { session ->
            DoneUndoTab(
                onUndo = {
                    movedToDone = null
                    onRestore(session)
                },
                modifier = Modifier.align(Alignment.CenterEnd).onGloballyPositioned { doneTabBounds = it.boundsInRoot() },
            )
        }
        }
    }
}

@Composable
private fun DoneUndoTab(onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val day = LocalSunlight.current
    val dark = kitPalette(sunlight = false)
    val shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp, topEnd = 0.dp, bottomEnd = 0.dp)
    Row(
        modifier
            .widthIn(min = 88.dp)
            .clip(shape)
            .background(if (day) Kit.Text else Kit.SurfaceRaised, shape)
            .then(if (day) Modifier else Modifier.border(Kit.OutlineWidth, Kit.Outline, shape))
            .clickable(onClickLabel = "Undo", role = Role.Button, onClick = onUndo)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Marked\ndone", color = dark.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
        Text("UNDO", color = dark.accentUnread, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DestructiveConfirmationSheet(
    title: String,
    warning: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    KitSheet(onDismiss = onDismiss) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Kit.ControlGap),
        ) {
            Text(title, style = Kit.Heading, color = Kit.Text)
            Text(warning, style = Kit.Body, color = Kit.Text)
            KitSecondaryButton("Cancel", onDismiss, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton(confirmLabel, onConfirm, modifier = Modifier.fillMaxWidth(), destructive = true)
        }
    }
}

data class HibernateChoice(
    val indefinitely: Boolean = false,
    val remindAtEpochSeconds: Long? = null,
    val wakeOnReply: Boolean = false,
    val note: String? = null,
)

@Composable
private fun HibernateDialog(
    session: TmuxSession,
    onDismiss: () -> Unit,
    onHibernate: (HibernateChoice) -> Unit,
) {
    val now = remember(session.hostId, session.name) { ZonedDateTime.now() }
    var customTime by remember(session.hostId, session.name) { mutableStateOf("") }
    var note by remember(session.hostId, session.name) { mutableStateOf("") }
    var wakeOnReply by remember(session.hostId, session.name) { mutableStateOf(false) }
    var customError by remember(session.hostId, session.name) { mutableStateOf<String?>(null) }
    val later = remember(now) { ReminderTimeParser.laterToday(now) }
    val presets = remember(now) {
        listOf(
            "Later today · ${ReminderTimeParser.format(later)}" to later,
            "In 30 minutes" to now.plusMinutes(30),
            "In 1 hour" to now.plusHours(1),
            "In 2 hours" to now.plusHours(2),
            "In 5 hours" to now.plusHours(5),
            "Tomorrow · 9:00 AM" to ReminderTimeParser.tomorrowMorning(now),
            "In 2 days · 9:00 AM" to ReminderTimeParser.inDaysMorning(2, now),
        )
    }
    val submit = { dueAt: Long? ->
        onHibernate(
            HibernateChoice(
                indefinitely = dueAt == null,
                remindAtEpochSeconds = dueAt,
                wakeOnReply = wakeOnReply,
                note = note.trim().take(200).takeIf(String::isNotBlank),
            ),
        )
    }
    val submitCustom = {
        val parsed = ReminderTimeParser.parse(customTime, ZonedDateTime.now())
        if (parsed == null) {
            customError = "Try “in 30 minutes”, “tomorrow at 3pm”, or “Friday 9:30”."
        } else {
            submit(parsed.toEpochSecond())
        }
    }

    KitSheet(onDismiss = onDismiss) {
        Text("Hibernate", style = Kit.Heading, color = Kit.Text)
        Text(
            session.displayName,
            style = Kit.Hint,
            color = Kit.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KitListGroup {
                KitListRow(
                    label = "Until I wake it",
                    onClick = { submit(null) },
                )
                presets.forEach { (label, dueAt) ->
                    KitListRow(label, onClick = { submit(dueAt.toEpochSecond()) })
                }
            }
            OutlinedTextField(
                value = customTime,
                onValueChange = {
                    customTime = it
                    customError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Wake at") },
                placeholder = { Text("tomorrow at 3pm") },
                supportingText = customError?.let { message -> { Text(message) } },
                isError = customError != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitCustom() }),
            )
            KitListGroup {
                KitListRow(
                    label = "Wake on reply",
                    trailing = { KitToggle(wakeOnReply, { wakeOnReply = it }) },
                )
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(200) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Note") },
                placeholder = { Text("Why is this waiting?") },
                supportingText = { Text("${note.length}/200") },
                singleLine = true,
            )
        }
        KitSecondaryButton("Cancel", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        KitPrimaryButton("Hibernate", onClick = submitCustom, modifier = Modifier.fillMaxWidth(), enabled = customTime.isNotBlank())
    }
}

@Composable
internal fun Modifier.roundOutlined(): Modifier = if (LocalReaderStyle.current) {
    minimumInteractiveComponentSize().size(ReaderControlSize)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
} else {
    this
}

@Composable
private fun AgentIcon(
    agent: AgentKind,
    modifier: Modifier = Modifier.size(20.dp),
) {
    val glyph = when (agent) {
        AgentKind.CLAUDE -> "✳"
        AgentKind.ANTIGRAVITY -> "◈"
        AgentKind.CODEX -> "⬡"
        AgentKind.PI -> "π"
        AgentKind.KIMI -> "☾"
        AgentKind.HAX -> "▌"
        AgentKind.CURSOR -> "▲"
        AgentKind.OTHER -> "›"
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            glyph,
            color = agentAccent(agent),
            fontFamily = FontFamily.SansSerif,
            fontSize = if (LocalMaterial3.current) MaterialTheme.typography.titleMedium.fontSize else 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun agentAccent(agent: AgentKind): Color = if (LocalMaterial3.current || MaterialTheme.colorScheme.background.luminance() > 0.5f) MaterialTheme.colorScheme.primary else when (agent) {
    AgentKind.ANTIGRAVITY -> Kit.TextMuted
    AgentKind.CLAUDE -> Color(0xFFD97757)
    AgentKind.CODEX -> Color(0xFF10A37F)
    AgentKind.PI -> Color(0xFFA78BFA)
    AgentKind.KIMI -> Color(0xFF4C8DFF)
    AgentKind.HAX -> Color(0xFFE0A458)
    AgentKind.CURSOR -> Color(0xFF34D399)
    AgentKind.OTHER -> Color(0xFFAFB8C8)
}

@Composable
private fun AgentBadge(agent: AgentKind) {
    Row(
        Modifier
            .background(
                agentAccent(agent).copy(alpha = 0.16f),
                chromeShape(RoundedCornerShape(percent = 50)),
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        AgentIcon(agent, Modifier.size(18.dp))
        Text(
            agent.label,
            modifier = Modifier.padding(end = 9.dp),
            style = MaterialTheme.typography.labelMedium,
            color = agentAccent(agent),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private val LocalOpenSession = staticCompositionLocalOf<String?> { null }

private val LocalSessionFavicons = staticCompositionLocalOf<Map<String, String>> { emptyMap() }

private class BotSelection(val keys: Set<String>, val onToggle: (TmuxSession) -> Unit)

private val LocalBotSelection = staticCompositionLocalOf<BotSelection?> { null }

private val LocalStartSelection = staticCompositionLocalOf<((TmuxSession) -> Unit)?> { null }

@Composable
private fun SessionLeadingIcon(session: TmuxSession) {
    val glyph = when {
        session.isMultibot -> Icons.Outlined.SmartToy
        session.liveChat -> Icons.Outlined.Terminal
        else -> Icons.Outlined.FolderOpen
    }
    val tint = Kit.TextMuted
    val favicon = LocalSessionFavicons.current[SessionReadStore.key(session.hostId, session.name)]
        ?: session.multibotRepoFaviconHash?.let { LocalRepoFavicons.current[it] }
    Box(
        Modifier
            .size(16.dp)
            .semantics { contentDescription = "Session icon ${session.name}" },
        contentAlignment = Alignment.Center,
    ) {
        if (favicon != null) {
            RepoFaviconImage(favicon, 16.dp)
        } else {
            Icon(glyph, null, Modifier.size(16.dp), tint = tint)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionCard(
    session: TmuxSession,
    workspaces: List<Workspace>,
    unread: Boolean,
    unreadCount: Int,
    archived: Boolean,
    starred: Boolean,
    hasDraft: Boolean = false,
    dueReminder: Boolean = false,
    idleSleeping: Boolean = false,
    hibernated: Boolean = false,
    onToggleFavorite: (() -> Unit)?,
    onClick: () -> Unit,
    onOpenTerminal: () -> Unit,
    onArchive: () -> Unit,
    onHibernate: () -> Unit,
    onWake: () -> Unit,
    onSwipeWake: () -> Unit,
    onArchiveToggle: () -> Unit,
    onMarkUnread: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDissolve: () -> Unit,
    onEnd: () -> Unit,
    onForget: () -> Unit,
    muted: Boolean = false,
    onToggleMute: (() -> Unit)? = null,
    onMoveToGroup: (() -> Unit)? = null,
    inFavoritesView: Boolean = false,
    pinned: Boolean = false,
    pinEnabled: Boolean = false,
    onTogglePin: (() -> Unit)? = null,
    searchCue: String? = null,
    inboxExcluded: Boolean = false,
    onToggleInboxExcluded: (() -> Unit)? = null,
) {
    var menuExpanded by remember(session.hostId, session.name) { mutableStateOf(false) }
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (!archived) {
                when (value) {
                    SwipeToDismissBoxValue.EndToStart -> onArchive()
                    SwipeToDismissBoxValue.StartToEnd -> onSwipeWake()
                    SwipeToDismissBoxValue.Settled -> Unit
                }
            }
            false
        },
    )
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = !archived,
        enableDismissFromEndToStart = !archived,
        backgroundContent = {
            val reminding = dismissState.targetValue == SwipeToDismissBoxValue.StartToEnd
            Row(
                Modifier
                    .fillMaxSize()
                    .clearAndSetSemantics {}
                    .background(Kit.SurfaceRaised)
                    .padding(horizontal = 20.dp),
                horizontalArrangement = if (reminding) Arrangement.Start else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (reminding) Icons.Default.Schedule else Icons.Default.Check,
                    null,
                    tint = Kit.TextSecondary,
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    if (reminding) "Hibernate" else "Done",
                    color = Kit.TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
    ) {
        val selection = LocalBotSelection.current
        val rowKey = SessionReadStore.key(session.hostId, session.name)
        val chosen = selection?.keys?.contains(rowKey) == true
        val active = LocalOpenSession.current == rowKey
        val highlighted = chosen || active
        val recede = shouldRecedeSessionRow(
            isSelected = highlighted,
            isUnread = unread,
            isWorking = session.multibotWorking,
            needsPermissionOrBlocked = session.multibotWaitingForPermission || session.multibotBlockedReason != null || dueReminder,
        )
        val tone = sessionRowTone(highlighted, idleSleeping, muted, recede)
        val rowShape = RoundedCornerShape(14.dp)
        Box(
            Modifier.fillMaxWidth().let { row ->
                if (highlighted) {
                    row.padding(horizontal = 6.dp)
                        .clip(rowShape)
                        .background(if (active) Kit.SurfaceRaised else Kit.Surface, rowShape)
                        .border(Kit.OutlineWidth, Kit.Outline, rowShape)
                } else {
                    row.background(Kit.Page).padding(horizontal = 6.dp)
                }
            },
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = if (selection != null) ({ selection.onToggle(session) }) else onClick,
                        onLongClickLabel = "Session actions",
                        onLongClick = { menuExpanded = true },
                    )
                    .semantics { contentDescription = "Session row ${session.name}" }
                    .alpha(tone.contentAlpha)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
                    SessionLeadingIcon(session)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            session.displayName,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = tone.titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (dueReminder) KitDuePill()
                        if (session.multibotWaitingForPermission) {
                            KitApprovalPill("Approval", Modifier.testTag("session-approval-pill"))
                        }
                        if (session.multibotSubworkers.isNotEmpty()) {
                            Row(
                                Modifier.testTag("Session workers"),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.SmartToy,
                                    "${session.multibotSubworkers.size} active workers",
                                    Modifier.size(12.dp),
                                    tint = Kit.TextMuted,
                                )
                                Text(
                                    session.multibotSubworkers.size.toString(),
                                    style = Kit.Hint.copy(fontSize = 13.sp, lineHeight = 16.sp),
                                    color = Kit.TextMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        session.activeProactive()?.let { SessionProactiveMarker(it) }
                        if (RowDotRule.showsBookmark(starred, inFavoritesView)) {
                            FavoriteBookmark(Modifier.semantics { contentDescription = "Session favorite dot" })
                        }
                        if (RowDotRule.showsUnreadDot(unread)) {
                            Box(
                                Modifier
                                    .size(6.5.dp)
                                    .background(Kit.AccentUnread, CircleShape)
                                    .semantics { contentDescription = "${unreadCount.coerceAtLeast(1)} unread messages" }
                                    .testTag("Session unread badge"),
                            )
                        }
                        if (searchCue != null) {
                            Text(
                                searchCue,
                                modifier = Modifier.widthIn(max = 160.dp).testTag("Session search cue"),
                                color = Kit.TextMuted,
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val displayActivitySeconds = if (session.isMultibot) {
                            ((session.multibotLastAssistantMs ?: session.multibotUpdatedAtMs) / 1000L)
                                .takeIf { it > 0L } ?: session.lastActivityEpochSeconds
                        } else {
                            session.lastActivityEpochSeconds
                        }
                        val activityLabel = sessionActivityLabel(displayActivitySeconds, System.currentTimeMillis() / 1000)
                        if (activityLabel.isNotEmpty()) {
                            Text(
                                activityLabel,
                                modifier = Modifier.testTag("Session activity"),
                                color = Kit.TextMuted,
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    val previewLine = remember(session.isMultibot, session.preview, session.agent, session.replyWaiting) {
                        SessionPreview.plainText(
                            if (session.isMultibot) session.preview.ifBlank { "New chat" } else SessionPreview.line(
                                session.preview,
                                agent = session.agent,
                                replyWaiting = session.replyWaiting,
                            ),
                        )
                    }
                    if (hasDraft || previewLine.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (hasDraft) {
                            Text(
                                "Draft",
                                modifier = Modifier.testTag("Session draft"),
                                style = Kit.Label,
                                color = Kit.Text,
                                maxLines = 1,
                            )
                        }
                        Text(
                            previewLine,
                            modifier = Modifier.weight(1f).testTag("Session preview"),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = if (unread) Kit.TextSecondary else Kit.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Box(Modifier.align(Alignment.TopEnd)) {
                KitMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    if (pinEnabled) {
                        onTogglePin?.let { toggle ->
                            KitMenuRow(
                                label = if (pinned) PinnedChats.UNPIN_LABEL else PinnedChats.PIN_LABEL,
                                onClick = {
                                    menuExpanded = false
                                    toggle()
                                },
                            )
                        }
                    }
                    onToggleFavorite?.let { toggle ->
                        KitMenuRow(
                            label = if (starred) "Unfavorite" else "Favorite",
                            onClick = {
                                menuExpanded = false
                                toggle()
                            },
                        )
                    }
                    onToggleMute?.let { toggle ->
                        KitMenuRow(
                            label = if (muted) "Unmute" else "Mute",
                            onClick = {
                                menuExpanded = false
                                toggle()
                            },
                        )
                    }
                    onToggleInboxExcluded?.let { toggle ->
                        KitMenuRow(
                            label = if (inboxExcluded) "Show in Inbox" else "Never show in Inbox",
                            modifier = Modifier.testTag("session-inbox-exclude"),
                            onClick = {
                                menuExpanded = false
                                toggle()
                            },
                        )
                    }
                    if (!archived && workspaces.isNotEmpty()) {
                        KitMenuRow(
                            label = "Move to workspace",
                            onClick = {
                                menuExpanded = false
                                onMove()
                            },
                        )
                    }
                    if (!archived) {
                        onMoveToGroup?.let { moveToGroup ->
                            KitMenuRow(
                                label = "Move to group",
                                onClick = {
                                    menuExpanded = false
                                    moveToGroup()
                                },
                            )
                        }
                    }
                    if (!unread && !archived) {
                        KitMenuRow(
                            label = "Mark as unread",
                            onClick = {
                                menuExpanded = false
                                onMarkUnread()
                            },
                        )
                    }
                    if (!archived && session.agent != dev.multiprompt.companion.model.AgentKind.OTHER) {
                        KitMenuRow(
                            label = "Rename",
                            onClick = {
                                menuExpanded = false
                                onRename()
                            },
                        )
                    }
                    KitMenuRow(
                        label = "Hide from sidebar",
                        onClick = {
                            menuExpanded = false
                            onForget()
                        },
                    )
                    KitMenuRow(
                        label = if (session.multibotArchived) "Restore" else if (archived) "Return to Inbox" else "Done",
                        onClick = {
                            menuExpanded = false
                            onArchiveToggle()
                        },
                    )
                    if (hibernated) {
                        KitMenuRow(
                            label = "Wake",
                            onClick = {
                                menuExpanded = false
                                onWake()
                            },
                        )
                    } else if (!archived && !session.multibotArchived) {
                        KitMenuRow(
                            label = "Hibernate…",
                            onClick = {
                                menuExpanded = false
                                onHibernate()
                            },
                        )
                    }
                    LocalStartSelection.current?.let { start ->
                        KitMenuRow(
                            label = "Select bots",
                            onClick = {
                                menuExpanded = false
                                start(session)
                            },
                        )
                    }
                    if (!session.isMultibot || session.multibotAgent == "shell") {
                        KitMenuRow(
                            label = "Pure terminal output",
                            onClick = {
                                menuExpanded = false
                                onOpenTerminal()
                            },
                        )
                    }
                    if (!session.isMultibot || session.multibotAgent == "shell") {
                        KitMenuRow(
                            label = "End tmux session",
                            onClick = {
                                menuExpanded = false
                                onEnd()
                            },
                        )
                    }
                    KitDivider()
                    KitMenuRow(
                        label = if (session.multibotArchived) "Restore" else "Dissolve",
                        destructive = !session.multibotArchived,
                        onClick = {
                            menuExpanded = false
                            if (session.multibotArchived) onArchiveToggle() else onDissolve()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DissolvedSessionCard(
    session: DissolvedSession,
    onRestore: () -> Unit,
    onForget: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgentIcon(session.agent)
                Spacer(Modifier.size(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(session.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(session.agent.label, session.workspaceName.takeIf(String::isNotBlank), "Archived")
                            .joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                if (session.resumeCommand.isBlank()) {
                    "Resume command unavailable for this agent"
                } else {
                    "Ready to resume with ${session.resumeCommand}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                KitSecondaryButton("Forget", onClick = onForget, destructive = true)
                KitSecondaryButton("Resume", onClick = onRestore, enabled = session.resumeCommand.isNotBlank())
            }
        }
    }
}

private const val TERMINAL_COMMAND_NOTICE = "This command opens in a terminal — open the terminal to run it"

@Composable
private fun ReaderSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    countLabel: String,
    onClose: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    focusRequester: FocusRequester,
) {
    TopFade {
        Row(
            Modifier.fillMaxWidth().testTag("reader-search-bar").padding(ReaderScreenPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ReaderControlSpacing),
        ) {
            KitRoundButton(onClose, Icons.AutoMirrored.Filled.ArrowBack, "Close search")
            KitSearchBox(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f).testTag("chat-search"),
                placeholder = "Search this chat",
                onSearch = onNext,
                focusRequester = focusRequester,
            )
            KitMatchCount(countLabel, Modifier.testTag("chat-search-count"))
            KitRoundButton(onPrevious, Icons.Default.KeyboardArrowUp, "Previous match")
            KitRoundButton(onNext, Icons.Default.KeyboardArrowDown, "Next match")
        }
    }
}

@Composable
private fun Modifier.findPin(active: Boolean): Modifier {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) {
        if (active) {
            withFrameNanos { }
            runCatching { requester.bringIntoView() }
        }
    }
    return this.bringIntoViewRequester(requester)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderTopBar(
    session: TmuxSession,
    modelLabel: String?,
    statusLabel: String? = null,
    onModelCommand: (String) -> Unit,
    onOpenTerminal: () -> Unit,
    onReleaseNotes: () -> Unit,
    onMenuClick: () -> Unit,
    menuContent: @Composable () -> Unit,
    onBack: () -> Unit = {},
    onWorkers: (() -> Unit)? = null,
    onBoardPulse: (() -> Unit)? = null,
    onProactive: () -> Unit = {},
) {
    var modelMenuExpanded by remember(session.hostId, session.name) { mutableStateOf(false) }
    val proactive = session.activeProactive().takeIf { session.multibotAgent != "shell" }
    if (LocalReaderStyle.current) {
        val workerCount = session.multibotSubworkers.size
        TopFade {
            Box(
                Modifier.fillMaxWidth().testTag("reader-floating-controls").padding(ReaderScreenPadding),
            ) {
                Row(
                    Modifier.align(Alignment.CenterStart),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KitRoundButton(onClick = onBack, modifier = Modifier.minimumInteractiveComponentSize(), icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft, description = "Back")
                }
                Row(
                    Modifier.align(Alignment.Center).padding(horizontal = Kit.ControlHeight + ReaderScreenPadding + Kit.ControlGap),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Row(
                        Modifier.height(Kit.ControlHeight).widthIn(max = 260.dp)
                            .kitSurface(Kit.PillShape)
                            .let { if (workerCount > 0 && onWorkers != null) it.clickable(role = Role.Button, onClick = onWorkers) else it }
                            .padding(horizontal = 14.dp).testTag("reader-title-pill"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SessionLeadingIcon(session)
                        Text(
                            session.displayName,
                            modifier = Modifier.weight(1f, fill = false),
                            style = Kit.BodyStrong,
                            color = Kit.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (workerCount > 0 && onWorkers != null) {
                            Row(
                                Modifier.testTag("reader-workers-count"),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.SmartToy, null, Modifier.size(16.dp), tint = Kit.TextSecondary)
                                Text(workerCount.toString(), style = Kit.Hint, color = Kit.TextSecondary, maxLines = 1)
                            }
                        }
                    }
                }
                Row(
                    Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box {
                        KitRoundButton(onClick = onMenuClick, modifier = Modifier.minimumInteractiveComponentSize(), icon = Icons.Default.MoreVert, description = "Session actions")
                        menuContent()
                    }
                }
            }
            val boardPulse = session.multibotBoardPulse
            if (boardPulse != null || proactive != null) Row(
                Modifier.fillMaxWidth().padding(start = ReaderScreenPadding, end = ReaderScreenPadding, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (boardPulse != null) {
                    val warning = boardPulseIsWarning(boardPulse)
                    val warningTint = Kit.AccentQueued
                    val openSheet = onBoardPulse
                    Row(
                        Modifier.weight(1f, fill = false)
                            .testTag("reader-board-pulse-pill")
                            .kitSurface(Kit.PillShape, border = if (warning) warningTint else null)
                            .let { surface -> if (openSheet != null) surface.clickable(role = Role.Button, onClick = openSheet) else surface }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            boardPulseLabel(boardPulse),
                            style = Kit.Hint.copy(fontSize = 12.sp, lineHeight = 16.sp),
                            color = if (warning) warningTint else Kit.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                proactive?.let { HeaderProactiveChip(it, onProactive) }
            }
        }
        return
    }
    TopAppBar(
        expandedHeight = if (LocalMaterial3.current) 64.dp else androidx.compose.material3.TopAppBarDefaults.TopAppBarExpandedHeight,
        navigationIcon = {
            if (LocalMaterial3.current) {
                KitRoundButton(onClick = onBack, modifier = Modifier.semantics { onClick(label = "Back", action = null) }.minimumInteractiveComponentSize(), icon = Icons.AutoMirrored.Filled.ArrowBack, description = "Back")
            }
        },
        modifier = Modifier.testTag("reader-top-bar").statusBarsPadding().pointerInput(onOpenTerminal, session.isMultibot, session.multibotAgent) {
            detectTapGestures(onDoubleTap = { if (!session.liveChat && (!session.isMultibot || session.multibotAgent == "shell")) onOpenTerminal() })
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { modelMenuExpanded = true }
                            .then(if (LocalMaterial3.current) Modifier.heightIn(min = Kit.ControlHeight) else Modifier),
                    ) {
                        Text(
                            session.displayName,
                            style = if (LocalMaterial3.current) MaterialTheme.typography.titleLarge else androidx.compose.material3.LocalTextStyle.current,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOfNotNull(modelLabel, statusLabel).joinToString(" · ").ifEmpty { "Model / effort" },
                            style = if (LocalMaterial3.current) MaterialTheme.typography.bodySmall else MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    KitMenu(
                        expanded = modelMenuExpanded,
                        onDismissRequest = { modelMenuExpanded = false },
                    ) {
                        KitMenuRow(
                            label = "Current: ${modelLabel ?: "Unknown"}",
                            enabled = false,
                            onClick = {},
                        )
                        KitMenuRow(
                            label = "Open model picker (/model)",
                            onClick = {
                                modelMenuExpanded = false
                                onModelCommand("/model")
                            },
                        )
                        if (session.agent == AgentKind.CLAUDE) {
                            KitMenuRow(
                                label = "Use Claude Opus",
                                onClick = {
                                    modelMenuExpanded = false
                                    onModelCommand("/model opus")
                                },
                            )
                            KitMenuRow(
                                label = "Use Claude Sonnet",
                                onClick = {
                                    modelMenuExpanded = false
                                    onModelCommand("/model sonnet")
                                },
                            )
                            KitMenuRow(
                                label = "Use Claude Fable",
                                onClick = {
                                    modelMenuExpanded = false
                                    onModelCommand("/model fable")
                                },
                            )
                            listOf("low", "medium", "high", "xhigh", "max").forEach { level ->
                                KitMenuRow(
                                    label = "Set effort: $level",
                                    onClick = {
                                        modelMenuExpanded = false
                                        onModelCommand("/effort $level")
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        actions = {
            proactive?.let { HeaderProactiveChip(it, onProactive) }
            Box {
                KitRoundButton(onClick = onMenuClick, modifier = Modifier.minimumInteractiveComponentSize().size(ReaderControlSize), icon = Icons.Default.MoreVert, description = "Session actions")
                menuContent()
            }
        },
    )
}

private data class ComposerFills(val softInk: Color, val strong: Color, val strongInk: Color)

@Composable
private fun composerFills(): ComposerFills = ComposerFills(Kit.Text, Kit.Text, Kit.Page)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderScreen(
    connection: SessionReaderConnection,
    dictation: DeepgramDictation,
    screencast: ScreencastUploader,
    signedIn: Boolean,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    session: TmuxSession,
    hostLabel: String = session.hostId,
    unread: Boolean,
    archived: Boolean,
    initialFontScale: Float,
    onBack: () -> Unit,
    onMarkRead: () -> Unit,
    onArchiveToggle: () -> Unit,
    onHibernate: (HibernateChoice) -> Unit = {},
    onWake: () -> Unit = {},
    hibernated: Boolean = false,
    onOpenTerminal: () -> Unit,
    onOpenInCli: () -> Unit = {},
    onFontScaleChanged: (Float) -> Unit,
    onRename: (String) -> String?,
    onDissolve: () -> Unit,
    onEnd: () -> Unit,
    onReattach: () -> Unit = {},
    onSwitchAi: (String) -> Unit = {},
    onSwitchMultibotHarness: (MultibotHarnessChoice) -> Unit = {},
    onRestartMultibotSession: (TmuxSession) -> Unit = {},
    onForkSession: (String?) -> Boolean = { false },
    onRewindMultibotMessage: ((TmuxSession, String, (String) -> Unit) -> Unit)? = null,
    onSendCrossSession: (List<MultibotMentions.Target>, String) -> Unit = { _, _ -> },
    onStageSecrets: suspend (List<SecretInput>) -> List<StagedSecretRef> = { throw SecretStageFailed(SECRET_STAGE_NOT_CONNECTED) },
    slashSkillUsage: Map<String, SlashSkillUsage> = emptyMap(),
    onSlashSkillsUsed: (Collection<String>) -> Unit = {},
    onSetProactive: (MultibotProactiveConfig?, Boolean) -> Unit = { _, _ -> },
    onRestartNewest: () -> Unit = {},
    onSessionInteraction: () -> Unit,
    onSessionInput: () -> Unit,
    technicalMode: Boolean,
    onTechnicalModeChanged: (Boolean) -> Unit,
    sunlightMode: Boolean,
    onSetAppTheme: (AppTheme) -> Unit,
    onResetFontScale: () -> Float,
    sessionActionError: String?,
    onClearSessionActionError: () -> Unit,
    readerNotice: String? = null,
    onClearReaderNotice: () -> Unit = {},
    onForget: () -> Unit,
    onShowEtaAccuracy: () -> Unit,
    onReleaseNotes: () -> Unit,
    material3: Boolean = LocalMaterial3.current,
    unreadMessageKey: String? = null,
    onMarkUnreadFrom: (String) -> Unit = {},
    mentionChats: List<MentionChat> = emptyList(),
    hostCliVersions: HostCliVersions = emptyMap(),
    onOpenMentionedSession: (String) -> Unit = {},
    unreadSinceEpochSeconds: Long? = null,
    pinned: Boolean = false,
    pinEnabled: Boolean = false,
    onTogglePin: (() -> Unit)? = null,
    inboxExcluded: Boolean = false,
    onToggleInboxExcluded: (() -> Unit)? = null,
    onRestore: () -> Unit = {},
    remoteImageLoader: (suspend (String) -> java.io.File?)? = null,
    uploadedFileLoader: (suspend (dev.multiprompt.companion.reader.UploadedRemoteFile) -> java.io.File?)? = null,
    palette: PaletteActions? = null,
    favorited: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    muted: Boolean = false,
    onToggleMute: (() -> Unit)? = null,
    onMarkUnread: (() -> Unit)? = null,
    workspaces: List<dev.multiprompt.companion.model.Workspace> = emptyList(),
    onMoveToWorkspace: (dev.multiprompt.companion.model.Workspace) -> Unit = {},
    voiceTranscriptReceipt: dev.multiprompt.companion.voicecall.VoiceTranscriptReceipt? = null,
    onVoiceTranscriptDelivered: () -> Unit = {},
    onComposerAttachmentsChanged: (List<String>) -> Unit = {},
    foldOldBackgroundUpdates: Boolean = false,
) = key(connection) {
    MultipromptTheme(sunlight = sunlightMode, material3 = material3, readerStyle = true) {
    if (TypingProbe.enabled) androidx.compose.runtime.SideEffect { TypingProbe.composed("ReaderScreen") }
    val reader by connection.state.collectAsState()
    VoiceTranscriptDeliveryEffect(connection, voiceTranscriptReceipt, onVoiceTranscriptDelivered)
    val piModels by connection.piModels.collectAsState()
    val displayName = stringResource(R.string.app_name)
    val working = reader.isWorking()
    LaunchedEffect(connection, working) {
        android.util.Log.i("SessionWorking", "session=${session.name} visible=$working hook=${reader.hookState?.active} status=${reader.status} sending=${reader.sending}")
    }
    var aiClockMillis by remember(connection) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(connection, reader.aiRestartRequestedAtMillis) {
        if (reader.aiRestartRequestedAtMillis > 0) {
            delay(AiStopped.RESTART_GRACE_MILLIS + 250)
            aiClockMillis = System.currentTimeMillis()
        }
    }
    val aiStopped = AiStopped.stopped(connection.agent, session.paneCommand, reader.aiRestartRequestedAtMillis, aiClockMillis)
    var workersOpen by remember(session.hostId, session.name) { mutableStateOf(false) }
    if (workersOpen) ActiveWorkersSheet(session.multibotSubworkers, session.multibotWorking) { workersOpen = false }
    var proactiveOpen by remember(session.hostId, session.name) { mutableStateOf(false) }
    if (proactiveOpen) ProactiveModeSheet(session.multibotProactive, onSetProactive) { proactiveOpen = false }
    var boardPulseOpen by remember(session.hostId, session.name) { mutableStateOf(false) }
    if (boardPulseOpen) {
        session.multibotBoardPulse?.let { BoardPulseSheet(it) { boardPulseOpen = false } }
    }
    var chatInfoOpen by remember(session.hostId, session.name) { mutableStateOf(false) }
    if (chatInfoOpen) ChatInfoSheet(
        session = session,
        hostLabel = hostLabel,
        onDismiss = { chatInfoOpen = false },
        optionsModel = reader.multibotOptions.model,
        optionsEffort = reader.multibotOptions.effort,
    )
    var todoDrawerOpen by remember(session.hostId, session.name) { mutableStateOf(false) }
    var sessionTodos by remember(session.hostId, session.name) { mutableStateOf(emptyList<MultibotTodoItem>()) }
    LaunchedEffect(connection) {
        connection.chatHistorySource.collectLatest { source ->
            if (source == null) {
                sessionTodos = emptyList()
            } else {
                source.state.map { it.history.multibotTodos }.distinctUntilChanged().collect { sessionTodos = it }
            }
        }
    }
    if (todoDrawerOpen) TodoDrawerSheet(
        todos = sessionTodos,
        onDismiss = { todoDrawerOpen = false },
        doneTotal = session.multibotTodosDone,
        totalTotal = session.multibotTodosTotal,
    )
    var terminalCommandNotice by remember(session.hostId, session.name) { mutableStateOf<String?>(null) }
    val transcript = reader.transcript.takeUnless { technicalMode }
    val historyAgent = session.isMultibot || ChatHistoryProtocol.supports(session.agent, session.hostSessionId)
    val historyChat = historyAgent && (session.isMultibot || !technicalMode)
    val chatListState = key(connection) { rememberLazyListState() }
    val sessionKey = SessionReadStore.key(session.hostId, session.name)
    val sharedDictationState by dictation.state.collectAsState()
    val dictationState = sharedDictationState.takeIf { it.sessionKey == sessionKey }
        ?: DictationState(configured = sharedDictationState.configured)
    val draftHostContext = LocalContext.current
    val draftContext = draftHostContext.applicationContext
    val draftStore = remember(draftContext) { SessionReadStore(draftContext) }
    val draftLifecycle = remember(draftHostContext) { draftHostContext.findLifecycle() }
    var pinnedPage by remember(session.hostId, session.name) { mutableStateOf(draftStore.pinnedPage(session)) }
    var pinPageOpen by remember(session.hostId, session.name) { mutableStateOf(false) }
    var pageOpen by remember(session.hostId, session.name) { mutableStateOf(false) }
    val promptField = remember(connection) {
        mutableStateOf(TextFieldValue(draftStore.composerDraft(session)))
    }
    var editingMessageId by remember(connection, session.hostId, session.name) { mutableStateOf<String?>(null) }
    var queuedSelection by remember(sessionKey) { mutableStateOf<QueuedPromptSelection?>(null) }
    val queuedPrompts = if (session.isMultibot) reader.queued else emptyList()
    LaunchedEffect(sessionKey, queuedPrompts) {
        queuedSelection = reconcileQueuedSelection(queuedSelection, queuedPrompts).selection
    }
    LaunchedEffect(connection, session.hostId, session.name) {
        snapshotFlow { promptField.value.text }.collectLatest { text ->
            if (text.isBlank()) editingMessageId = null
            delay(DRAFT_SAVE_DEBOUNCE_MS)
            TypingProbe.measure("draftSave") { draftStore.setComposerDraft(session, text) }
        }
    }
    DisposableEffect(connection, session.hostId, session.name, draftLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                draftStore.setComposerDraft(session, promptField.value.text)
            }
        }
        draftLifecycle?.lifecycle?.addObserver(observer)
        onDispose {
            draftLifecycle?.lifecycle?.removeObserver(observer)
            draftStore.setComposerDraft(session, promptField.value.text)
        }
    }
    var replyTo by remember(connection, session.hostId, session.name) { mutableStateOf<String?>(null) }
    val replyGate = remember(connection, session.hostId, session.name) { ReplySwipeGate() }
    val promptFocusRequester = remember { FocusRequester() }
    val chooseReply: (String, Boolean) -> Unit = { text, _ ->
        replyTo = text
        promptFocusRequester.requestFocus()
    }
    val forkable = MultibotFork.supports(session)
    val pillSkills = remember(reader.nativeSkills, session.agent, session.isMultibot, forkable) {
        when {
            session.agent == AgentKind.CLAUDE && !session.isMultibot -> NativeSkills.catalogue(reader.nativeSkills)
            forkable -> MultibotFork.withCommand(reader.nativeSkills)
            else -> reader.nativeSkills
        }
    }
    val setPrompt: (String) -> Unit = { value ->
        promptField.value = TextFieldValue(value, selection = TextRange(value.length))
    }
    val shellSession = session.agent == AgentKind.OTHER || session.multibotAgent == "shell"
    val composerSecrets = remember(connection, session.hostId, session.name) { ComposerSecrets() }
    DisposableEffect(composerSecrets) {
        onDispose {
            if (composerSecrets.clear()) {
                android.widget.Toast.makeText(draftContext, SECRET_CHAT_CHANGED_NOTICE, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    val usageLimitsAgent = if (shellSession) "shell" else session.multibotAgent
    val composerSkills = remember(pillSkills, shellSession, usageLimitsAgent) {
        NativeSkills.withUsageLimitsCommand(NativeSkills.withSecretCommand(pillSkills, shellSession), usageLimitsAgent)
    }
    val pickerSkills = remember(pillSkills, reader.nativeSkills, session.isMultibot, shellSession, usageLimitsAgent) {
        NativeSkills.withUsageLimitsCommand(
            NativeSkills.withSecretCommand(if (session.isMultibot) pillSkills else reader.nativeSkills, shellSession),
            usageLimitsAgent,
        )
    }
    var mentionPicks by remember(connection) { mutableStateOf(emptyList<MentionChat>()) }
    var dictationBefore by remember(connection) { mutableStateOf(DictationDraft.captured("")) }
    val dictationSubmissionStarted = remember(connection) { AtomicBoolean(false) }
    var pendingPromptAction by remember(connection) { mutableStateOf<Long?>(null) }
    var recordingPrompt by remember(connection) { mutableStateOf(false) }
    var sendMarkPending by remember(connection) { mutableStateOf(false) }
    var sentDraft by remember(connection) { mutableStateOf<SentDraft?>(null) }
    var menuExpanded by remember(connection) { mutableStateOf(false) }
    var switchAiOpen by remember(connection) { mutableStateOf(false) }
    var moveWorkspaceOpen by remember(connection) { mutableStateOf(false) }
    val paletteStore = remember(draftContext) { dev.multiprompt.companion.data.CommandPaletteStore(draftContext) }
    var searchOpen by remember(connection) { mutableStateOf(false) }
    var searchQuery by remember(connection) { mutableStateOf("") }
    var searchIndex by remember(connection) { mutableStateOf(Int.MAX_VALUE) }
    var historyFindCount by remember(connection) { mutableStateOf(0) }
    val searchFocus = remember { FocusRequester() }
    fun closeSearch() {
        searchOpen = false
        searchQuery = ""
        searchIndex = Int.MAX_VALUE
        historyFindCount = 0
    }
    LaunchedEffect(searchOpen) {
        if (searchOpen) runCatching { searchFocus.requestFocus() }
    }
    var showToolCalls by remember(session.hostId, session.name) { mutableStateOf(false) }
    val multibotHarnesses by connection.harnesses.collectAsState()
    val multibotModels by connection.harnessModels.collectAsState()
    val readerCliVersions by connection.harnessCliVersions.collectAsState()
    val knownCliVersions = mapOf(session.hostId to readerCliVersions) + hostCliVersions
    var multibotOptionsOpen by remember(connection) { mutableStateOf(false) }
    var apiKeyDialogVisible by remember(connection) { mutableStateOf(false) }
    val screenPalette = palette ?: PaletteActions(
        newSession = {},
        newWorkspace = {},
        openSettings = {},
        voiceSettings = { apiKeyDialogVisible = true },
        setTheme = onSetAppTheme,
        selectBucket = {},
        unreadOnly = false,
        toggleUnreadOnly = {},
        refresh = {},
        aiUsage = {},
        releaseNotes = onReleaseNotes,
        account = PaletteAccount(signedIn, onSignIn, onSignOut),
        theme = if (sunlightMode) AppTheme.DAY else AppTheme.DARK,
    )
    var microphoneError by remember(connection) { mutableStateOf<String?>(null) }
    var sendAfterDictation by remember(connection) { mutableStateOf(false) }
    var imageKeyDialogVisible by remember(connection) { mutableStateOf(false) }
    var imageKeyDraft by remember(connection) { mutableStateOf("") }
    var imageKeyError by remember(connection) { mutableStateOf<String?>(null) }
    var imageUploads by remember(connection) { mutableIntStateOf(0) }
    val imageUploading = imageUploads > 0
    var imageUploadError by remember(connection) { mutableStateOf<String?>(null) }
    var dismissedComposerError by remember(connection) { mutableStateOf<String?>(null) }
    LaunchedEffect(microphoneError, dictationState.error, imageUploadError) {
        if (microphoneError == null && dictationState.error == null && imageUploadError == null) dismissedComposerError = null
    }
    var imageAttachments by remember(connection) { mutableStateOf(emptyList<String>()) }
    DisposableEffect(imageAttachments) {
        onComposerAttachmentsChanged(imageAttachments)
        onDispose { onComposerAttachmentsChanged(emptyList()) }
    }
    var attachMenuExpanded by remember(connection) { mutableStateOf(false) }
    var attachMenuSection by remember(connection) { mutableStateOf<String?>(null) }
    val snippetStore = remember(draftContext) { SnippetStore(draftContext) }
    var snippets by remember(draftContext) { mutableStateOf(snippetStore.load()) }
    var savedToken by remember(connection) { mutableStateOf(0) }
    val computerStore = remember(draftContext) { ComputerStore(draftContext) }
    var computerTarget by remember(session.hostId) { mutableStateOf(computerStore.target(session.hostId)) }
    var computerOpen by remember(session.hostId, session.name) {
        mutableStateOf(computerStore.showsComputer(session))
    }
    var computerState by remember(connection) { mutableStateOf(ComputerState()) }
    var computerTargetOpen by remember(session.hostId, session.name) { mutableStateOf(false) }
    val computerViewer = remember(connection) {
        ComputerViewer(
            opener = { target -> connection.openComputerTunnel(target) },
            publish = { computerState = it },
        )
    }
    DisposableEffect(computerViewer) { onDispose { computerViewer.close() } }
    LaunchedEffect(computerOpen, computerTarget) {
        if (computerOpen) computerViewer.wake(computerTarget) else computerViewer.sleep()
    }
    LaunchedEffect(reader.status, computerOpen) {
        if (!computerOpen) return@LaunchedEffect
        if (reader.status == ReaderStatus.Live) computerViewer.wake(computerTarget) else computerViewer.invalidate()
    }
    val computerHostContext = LocalContext.current
    val computerLifecycle = remember(computerHostContext) { computerHostContext.findLifecycle() }
    val computerScope = rememberCoroutineScope()
    DisposableEffect(computerLifecycle, computerOpen, computerTarget) {
        if (computerLifecycle == null) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> computerViewer.sleep()
                Lifecycle.Event.ON_START -> if (computerOpen) computerScope.launch { computerViewer.wake(computerTarget) }
                else -> Unit
            }
        }
        computerLifecycle.lifecycle.addObserver(observer)
        onDispose { computerLifecycle.lifecycle.removeObserver(observer) }
    }
    val setComputerOpen: (Boolean) -> Unit = { value ->
        computerOpen = value
        computerStore.setShowsComputer(session, value)
    }
    var historyDialogOpen by remember(connection) { mutableStateOf(false) }
    var endDialogVisible by remember(connection) { mutableStateOf(false) }
    var renameDialogVisible by remember(connection) { mutableStateOf(false) }
    var hibernateDialogVisible by remember(connection) { mutableStateOf(false) }
    var renameDraft by remember(connection) { mutableStateOf(session.displayName) }
    var renameError by remember(connection) { mutableStateOf<String?>(null) }
    var transcriptZoom by remember(connection, session.hostId, session.name) {
        mutableFloatStateOf(initialFontScale)
    }
    val previewRuntimeDetails = remember(session.preview) { TmuxText.runtimeDetails(session.preview) }
    val streamRuntime = ModelMenu.displayRuntime(reader.runtimeDetails, reader.output)
    val sessionRuntime = TmuxText.RuntimeDetails(session.multibotModel, session.multibotEffort)
    val runtimeDetails = when {
        session.isMultibot && sessionRuntime.model != null -> sessionRuntime
        streamRuntime.model != null -> streamRuntime
        else -> previewRuntimeDetails
    }
    val hostSettingsNow = connection.hostSettings()
    val settingsProviderKey = HostChange.providerOf(session.agent) ?: "claude"
    val menuRuntimeLabel = ModelMenu.menuRuntimeLabel(
        hostSettingsNow,
        runtimeDetails,
        reader.pendingModelFamily,
        settingsProviderKey,
    )
    val transcriptTransform = rememberTransformableState { _, zoomChange, _, _ ->
        val nextScale = (transcriptZoom * zoomChange).coerceIn(0.75f, 5f)
        transcriptZoom = nextScale
        onFontScaleChanged(nextScale)
    }
    val scrollState = rememberReaderScrollState(connection)
    var followRequest by remember(connection) { mutableStateOf(0) }
    var newBelow by remember(connection) { mutableStateOf(0) }
    val scrollLive: () -> Unit = {
        onSessionInteraction()
        followRequest++
        connection.scrollLive()
    }
    val density = LocalDensity.current
    val context = LocalContext.current
    val readerScope = rememberCoroutineScope()
    var speakableReplies by remember { mutableStateOf<List<dev.multiprompt.companion.reader.ReadAloud.Spoken>>(emptyList()) }
    var chatReady by remember(session.hostId, session.name) { mutableStateOf(false) }
    var queuedDraft by remember(connection) { mutableStateOf<Pair<String, SentDraft>?>(null) }
    val acceptedQueuedPrompts by connection.pendingPrompts.accepted.collectAsState()
    var replyCursor by remember { mutableStateOf(0) }
    var reading by remember { mutableStateOf(false) }
    var speakingKey by remember { mutableStateOf<String?>(null) }
    val speech = remember { android.speech.tts.TextToSpeech(context.applicationContext) { } }
    val voiceModeStore = remember(context) { dev.multiprompt.companion.data.VoiceModeStore(context.applicationContext) }
    var voiceModeOn by remember { mutableStateOf(voiceModeStore.enabled()) }
    val voiceTracker = remember(session.hostId, session.name) { dev.multiprompt.companion.reader.VoiceMode.Tracker() }
    val playback = remember { dev.multiprompt.companion.reader.VoiceMode.Playback() }
    val voiceLifecycle = remember(context) { context.findLifecycle() }
    var appForeground by remember(voiceLifecycle) {
        mutableStateOf(voiceLifecycle?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true)
    }
    LaunchedEffect(session.hostId, session.name) {
        speech.stop()
        playback.clear()
        reading = false
        replyCursor = 0
    }
    DisposableEffect(speech) {
        speech.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (playback.end(utteranceId.orEmpty())) reading = false
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (playback.end(utteranceId.orEmpty())) reading = false
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (playback.end(utteranceId.orEmpty())) reading = false
            }
        })
        onDispose {
            speech.stop()
            speech.shutdown()
        }
    }
    DisposableEffect(connection, voiceLifecycle, historyChat) {
        var readerLease = if (voiceLifecycle?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false) connection.observe(pane = !historyChat) else null
        if (voiceLifecycle == null) return@DisposableEffect onDispose { readerLease?.close() }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    readerLease?.close()
                    readerLease = null
                    appForeground = false
                    speech.stop()
                    playback.clear()
                    reading = false
                }
                Lifecycle.Event.ON_START -> {
                    readerLease = readerLease ?: connection.observe(pane = !historyChat)
                    appForeground = true
                }
                else -> Unit
            }
        }
        voiceLifecycle.lifecycle.addObserver(observer)
        onDispose {
            voiceLifecycle.lifecycle.removeObserver(observer)
            readerLease?.close()
        }
    }
    LaunchedEffect(speakableReplies, chatReady, voiceModeOn, appForeground, session.hostId, session.name) {
        val enabled = voiceModeOn && appForeground
        voiceTracker.memory = dev.multiprompt.companion.reader.VoiceMode.observe(voiceTracker.memory, speakableReplies, chatReady, enabled, false).memory
        if (!enabled || !chatReady) return@LaunchedEffect
        delay(dev.multiprompt.companion.reader.VoiceMode.STABLE_MS)
        val step = dev.multiprompt.companion.reader.VoiceMode.observe(voiceTracker.memory, speakableReplies, chatReady, enabled, true)
        voiceTracker.memory = step.memory
        step.speak.forEach { reply ->
            val id = playback.begin(false)
            if (speech.speak(reply.text, android.speech.tts.TextToSpeech.QUEUE_ADD, null, id) == android.speech.tts.TextToSpeech.SUCCESS) {
                reading = true
            } else {
                playback.end(id)
            }
        }
    }
    var loadingOlder by remember(connection) { mutableStateOf(false) }
    var noOlderHistory by remember(connection) { mutableStateOf(false) }
    val loadOlder: () -> Unit = {
        if (!historyAgent && transcript == null && reader.alternateOn && !loadingOlder && !noOlderHistory) {
            loadingOlder = true
            readerScope.launch {
                val loaded = connection.loadOlderIntoTranscript()
                if (!loaded) noOlderHistory = true
                loadingOlder = false
            }
        }
    }
    val loadOlderRef = rememberUpdatedState(loadOlder)
    val pullThresholdPx = with(density) { 72.dp.toPx() }
    val overscrollLoader = remember(connection, scrollState, pullThresholdPx) {
        object : NestedScrollConnection {
            private var pulledPx = 0f
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (scrollState.value == 0 && available.y > 0f) {
                    pulledPx += available.y
                    if (pulledPx >= pullThresholdPx) {
                        pulledPx = 0f
                        loadOlderRef.value()
                    }
                } else {
                    pulledPx = 0f
                }
                return Offset.Zero
            }
        }
    }
    val heldPastes = remember(connection) { mutableSetOf<ContentInfoCompat>() }
    fun attachImageUris(uris: List<Uri>, pasted: Boolean = true, onFinished: () -> Unit = {}) {
        val selected = uris.take(MAX_IMAGE_SELECTION)
        if (selected.isEmpty()) {
            onFinished()
            return
        }
        val direct = session.isMultibot && !connection.bridged
        fun failureText(error: Throwable): String = when {
            pasted -> pastedImageFailure(error)
            error.message != null -> error.message.orEmpty()
            session.isMultibot -> "Could not send the image to the server"
            else -> "Image upload failed"
        }
        imageUploads += 1
        imageUploadError = null
        readerScope.launch {
            try {
                val ready = direct || runCatching { screencast.prepare() }.getOrElse {
                    imageUploadError = failureText(it)
                    return@launch
                }
                if (!ready) {
                    imageKeyDialogVisible = true
                    return@launch
                }
                val uploadedUrls = buildList {
                    selected.forEach { uri ->
                        runCatching {
                            if (direct) {
                                withContext(Dispatchers.IO) {
                                    val image = DeviceFile.from(draftContext.contentResolver, uri)
                                    check(image.size != 0L) { "The image is empty" }
                                    connection.sendFile(image)
                                }
                            } else {
                                screencast.upload(uri)
                            }
                        }
                            .onSuccess(::add)
                            .onFailure { imageUploadError = failureText(it) }
                    }
                }
                if (uploadedUrls.isNotEmpty()) {
                    imageAttachments = (imageAttachments + uploadedUrls).distinct()
                }
            } finally {
                imageUploads -= 1
                onFinished()
            }
        }
    }
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_IMAGE_SELECTION),
    ) { uris -> attachImageUris(uris, pasted = false) }
    val pickImages: () -> Unit = {
        if (session.isMultibot && !connection.bridged) {
            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } else {
            readerScope.launch {
                imageUploads += 1
                try {
                    if (screencast.prepare()) {
                        imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } else {
                        imageKeyDialogVisible = true
                    }
                } finally {
                    imageUploads -= 1
                }
            }
            Unit
        }
    }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            imageUploads += 1
            imageUploadError = null
            readerScope.launch {
                val serverPaths = buildList {
                    uris.take(MAX_IMAGE_SELECTION).forEach { uri ->
                        runCatching {
                            withContext(Dispatchers.IO) {
                                connection.sendFile(DeviceFile.from(draftContext.contentResolver, uri))
                            }
                        }
                            .onSuccess(::add)
                            .onFailure { imageUploadError = it.message ?: "Could not send the file to the server" }
                    }
                }
                if (serverPaths.isNotEmpty()) {
                    imageAttachments = (imageAttachments + serverPaths).distinct()
                }
                imageUploads -= 1
            }
        }
    }
    val dictationActive = dictationState.status.active
    val clipboardImageUris: () -> List<Uri> = {
        val clipboard = draftContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        extractClipboardImageUris(clipboard.primaryClip) { uri -> draftContext.contentResolver.getType(uri) }
    }
    val pasteClipboardImage: () -> Unit = {
        val uris = clipboardImageUris()
        if (uris.isEmpty()) {
            imageUploadError = CLIPBOARD_IMAGE_MISSING
        } else {
            attachImageUris(uris)
        }
    }
    val pasteImageOffered = remember(attachMenuExpanded, multibotOptionsOpen, shellSession) {
        !shellSession && (attachMenuExpanded || multibotOptionsOpen) && clipboardOffersImage(
            (draftContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClipDescription,
        )
    }
    ImageContentReceiver(enabled = !shellSession) { uris, payload ->
        heldPastes += payload
        attachImageUris(uris) { heldPastes -= payload }
    }
    val readerView = LocalView.current
    DisposableEffect(readerView, dictationActive) {
        val previousKeepScreenOn = readerView.keepScreenOn
        if (dictationActive) readerView.keepScreenOn = true
        onDispose {
            if (dictationActive) readerView.keepScreenOn = previousKeepScreenOn
        }
    }
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            microphoneError = null
            dictation.start(sessionKey)
        } else {
            microphoneError = "Microphone permission is required for voice input"
        }
    }
    val startDictation = {
        dictationBefore = DictationDraft.captured(promptField.value.text)
        dictationSubmissionStarted.set(false)
        microphoneError = null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            dictation.start(sessionKey)
        } else {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(acceptedQueuedPrompts, queuedDraft) {
        val (id, draft) = queuedDraft ?: return@LaunchedEffect
        if (id !in acceptedQueuedPrompts) return@LaunchedEffect
        if (promptField.value.text == draft.prompt && imageAttachments == draft.images && replyTo == draft.replyTo) {
            setPrompt("")
            mentionPicks = emptyList()
            imageAttachments = emptyList()
            replyTo = null
        }
        queuedDraft = null
    }
    LaunchedEffect(reader.completedActions) {
        val pending = pendingPromptAction
        if (pending != null && reader.completedActions > pending) {
            sentDraft = null
            pendingPromptAction = null
        }
    }
    LaunchedEffect(reader.failedActions) {
        if (reader.failedActions > 0) {
            pendingPromptAction = null
            sentDraft?.let { draft ->
                setPrompt(draft.restoredPrompt(promptField.value.text))
                imageAttachments = draft.restoredImages(imageAttachments)
                replyTo = replyTo ?: draft.replyTo
            }
            sentDraft = null
        }
    }
    LaunchedEffect(dictationState.transcript, dictationState.status) {
        val live = dictation.state.value.takeIf { it.sessionKey == sessionKey }?.status
            ?: DictationStatus.IDLE
        val next = DictationDraft.spokenPrompt(dictationBefore, dictationState.transcript, live, canceled = false)
            ?: return@LaunchedEffect
        setPrompt(next)
    }
    DisposableEffect(connection) {
        onDispose {
            if (dictation.state.value.sessionKey == sessionKey) {
                if (dictation.state.value.status.active) {
                    android.widget.Toast.makeText(context, "Dictation stopped: session changed", android.widget.Toast.LENGTH_SHORT).show()
                }
                dictation.discard()
            }
        }
    }
    val loadSkills = { connection.loadSkills(context.assets.open("native_skills.py").use { it.readBytes() }, session.workingDirectory) }
    val loadCommands = { connection.loadMultibotCommands() }
    val reloadSkills = if (session.isMultibot) loadCommands else loadSkills
    val composerPicker = remember(promptField, session.agent, session.isMultibot, mentionChats) {
        derivedStateOf {
            val skillsEnabled = session.agent == AgentKind.CLAUDE || (session.isMultibot && session.agent != AgentKind.OTHER)
            composerPickerQuery(promptField.value, skillsEnabled, mentionChats)
        }
    }
    LaunchedEffect(sessionKey, composerPicker) {
        snapshotFlow { composerPicker.value.open || searchOpen }.collect { open -> if (open) queuedSelection = null }
    }
    LaunchedEffect(connection) {
        if (session.isMultibot) {
            if (session.agent != AgentKind.OTHER) loadCommands()
        } else if (session.agent == AgentKind.CLAUDE) {
            loadSkills()
        }
    }
    val recordSentSlashSkills: (String) -> Unit = { text ->
        onSlashSkillsUsed(SlashSkillFrecency.extractSentSlashCommands(text, pillSkills.map { it.name }.ifEmpty { null }))
    }
    val routeSlashCommand: (String) -> Boolean = { draftText ->
        val route = if (replyTo != null || imageAttachments.isNotEmpty()) {
            dev.multiprompt.companion.model.SlashCommand.Route.SEND
        } else {
            val command = dev.multiprompt.companion.model.SlashCommand.commandName(draftText)
            dev.multiprompt.companion.model.SlashCommand.decide(
                (session.liveChat && session.agent == AgentKind.CLAUDE) || (session.agent == AgentKind.PI && command == "model"),
                draftText,
                command != null && reader.nativeSkills.any { it.name == command },
            )
        }
        val pickerSection = when (route) {
            dev.multiprompt.companion.model.SlashCommand.Route.MODEL -> HostChange.OPUS.section
            dev.multiprompt.companion.model.SlashCommand.Route.PLAN,
            dev.multiprompt.companion.model.SlashCommand.Route.PERMISSIONS -> HostChange.ASK.section
            else -> null
        }
        if (pickerSection != null) {
            recordSentSlashSkills(draftText)
            val piModelSection = !session.isMultibot && session.agent == AgentKind.PI && pickerSection == PiModels.SECTION
            if (piModelSection || (!session.isMultibot && HostChange.sections(connection.hostSettings() != null).any { it.first == pickerSection })) {
                attachMenuSection = pickerSection
                attachMenuExpanded = true
            } else {
                android.widget.Toast.makeText(context, "Chat settings are not ready", android.widget.Toast.LENGTH_SHORT).show()
            }
        } else if (route == dev.multiprompt.companion.model.SlashCommand.Route.UNAVAILABLE) {
            android.widget.Toast.makeText(context, "Not available in live chat", android.widget.Toast.LENGTH_SHORT).show()
        }
        route != dev.multiprompt.companion.model.SlashCommand.Route.SEND
    }
    val sendDraft: (String) -> Unit = { draftText ->
        val annotatedPrompt = ChatMention.annotate(draftText, mentionPicks, mentionChats)
        val composedPrompt = PromptComposer.composeMessage(annotatedPrompt, imageAttachments, replyTo, reader.nativeSkills)
        val wirePrompt = if (session.isMultibot) ChatMention.visible(composedPrompt) else composedPrompt
        val terminalCommand = if (session.isMultibot) NativeSkills.terminalCommand(draftText, reader.nativeSkills) else null
        val fork = if (forkable && replyTo == null && imageAttachments.isEmpty()) MultibotFork.parseCommand(draftText) else null
        if (fork != null) {
            if (onForkSession(fork.title)) {
                recordSentSlashSkills(draftText)
                terminalCommandNotice = null
                editingMessageId = null
                setPrompt("")
            }
        } else if (terminalCommand != null) {
            terminalCommandNotice = TERMINAL_COMMAND_NOTICE
            android.widget.Toast.makeText(context, TERMINAL_COMMAND_NOTICE, android.widget.Toast.LENGTH_LONG).show()
        } else if (composedPrompt.isNotBlank() &&
            !reader.sending &&
            pendingPromptAction == null && !recordingPrompt &&
            !routeSlashCommand(draftText)
        ) {
            terminalCommandNotice = null
            onClearReaderNotice()
            val actionCount = reader.completedActions
            val draft = SentDraft(draftText, imageAttachments, replyTo)
            recordingPrompt = true
            val editing = editingMessageId
            readerScope.launch {
                val sent = if (editing == null) connection.sendPrompt(wirePrompt) else when (val edit = connection.editWaiting(editing, wirePrompt)) {
                    is QueuedEdit.Outcome.Sent -> edit.admission
                    is QueuedEdit.Outcome.TooLate -> dev.multiprompt.companion.reader.PromptAdmission.Rejected(QueuedEdit.TOO_LATE_NOTICE)
                    is QueuedEdit.Outcome.Lost -> dev.multiprompt.companion.reader.PromptAdmission.Rejected(edit.reason)
                }
                if (sent !is dev.multiprompt.companion.reader.PromptAdmission.Rejected) {
                    if (editing == null) recordSentSlashSkills(draftText) else editingMessageId = null
                }
                when (val admission = sent) {
                    is dev.multiprompt.companion.reader.PromptAdmission.Rejected -> {
                        android.widget.Toast.makeText(context, admission.reason, android.widget.Toast.LENGTH_SHORT).show()
                    }
                    is dev.multiprompt.companion.reader.PromptAdmission.WaitingForConnection -> {
                        followRequest++
                        queuedDraft = admission.id to draft
                        android.widget.Toast.makeText(context, "Will send when the chat reconnects", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        followRequest++
                        SendTiming.mark("message_added")
                        if (session.isMultibot) {
                            val targets = MultibotMentions.targets(annotatedPrompt, mentionPicks, mentionChats, session.hostId, session.multibotSessionId)
                            if (targets.isNotEmpty()) onSendCrossSession(targets, wirePrompt)
                        }
                        if (admission is dev.multiprompt.companion.reader.PromptAdmission.LegacyEnqueued) {
                            sentDraft = draft
                            pendingPromptAction = actionCount
                        }
                        if (promptField.value.text == draft.prompt && imageAttachments == draft.images && replyTo == draft.replyTo) {
                            setPrompt("")
                            mentionPicks = emptyList()
                            imageAttachments = emptyList()
                            replyTo = null
                        }
                        sendMarkPending = true
                        onSessionInteraction()
                        onSessionInput()
                    }
                }
                recordingPrompt = false
            }
        }
    }
    fun stageSecrets(ids: Set<Long>, send: SentDraft?) {
        terminalCommandNotice = null
        val stage = composerSecrets.begin(ids, send) ?: return
        stage.job = readerScope.launch {
            var problem: String? = null
            val references = try {
                onStageSecrets(stage.secrets.map { it.secret.toInput() })
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problem = failure.userMessage() ?: SECRET_STAGE_NOT_CONNECTED
                emptyList()
            }
            if (problem == null && references.size != stage.secrets.size) problem = SECRET_PARTIAL_NOTICE
            if (!composerSecrets.finish(stage, stored = problem == null)) return@launch
            if (problem != null) {
                terminalCommandNotice = problem
                return@launch
            }
            val requested = stage.send
            val unchanged = requested == SentDraft(promptField.value.text, imageAttachments, replyTo)
            val nextText = appendStagedSecrets(promptField.value.text, references)
            setPrompt(nextText)
            when {
                requested == null -> Unit
                !unchanged || reader.sending || pendingPromptAction != null || recordingPrompt -> terminalCommandNotice = SECRET_STORED_NOTICE
                composerSecrets.pending.isNotEmpty() ->
                    stageSecrets(composerSecrets.pending.map { it.id }.toSet(), SentDraft(nextText, imageAttachments, replyTo))
                else -> sendDraft(nextText)
            }
        }
    }
    val sendSecurely: (String) -> Unit = { draftText ->
        val command = parseSecretSlashCommand(draftText)
        when {
            !shellSession && NativeSkills.isUsageLimitsCommand(draftText) -> {
                terminalCommandNotice = null
                editingMessageId = null
                setPrompt("")
                screenPalette.usageLimits()
            }
            command != null && shellSession -> terminalCommandNotice = SECRET_SHELL_NOTICE
            command is SecretSlashCommand.Stage -> {
                setPrompt("")
                stageSecrets(setOf(composerSecrets.hold(command.secret)), null)
            }
            command != null -> terminalCommandNotice = SECRET_COMMAND_USAGE
            composerSecrets.pending.isNotEmpty() ->
                stageSecrets(composerSecrets.pending.map { it.id }.toSet(), SentDraft(draftText, imageAttachments, replyTo))
            else -> sendDraft(draftText)
        }
    }
    val sendAgainPrompt: (MultibotQueuedPrompt) -> Unit = { queued ->
        if (queued.text.isNotBlank() && !reader.sending) {
            if (connection.forceSendQueued(queued)) {
                onSessionInteraction()
                onSessionInput()
            } else {
                android.widget.Toast.makeText(context, "Could not send now", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    val cancelQueuedPrompt: (MultibotQueuedPrompt) -> Unit = { queued ->
        if (!connection.cancelQueuedPrompt(queued)) {
            android.widget.Toast.makeText(context, "Could not delete the queued message", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val editQueuedPrompt: (MultibotQueuedPrompt) -> Unit = { queued ->
        if (promptField.value.text.isNotBlank()) {
            android.widget.Toast.makeText(context, "Send or clear your draft first", android.widget.Toast.LENGTH_SHORT).show()
        } else if (queued.text.isNotBlank()) {
            setPrompt(dev.multiprompt.companion.reader.ChatMention.visible(queued.text))
            editingMessageId = queued.queueId
            promptFocusRequester.requestFocus()
        }
    }
    val applyPiModel: (PiModel) -> Unit = { model ->
        readerScope.launch {
            val result = connection.changePiModel(model)
            if (result == MessageActionResult.Applied) onSessionInteraction()
            android.widget.Toast.makeText(context, PiModels.resultMessage(result, model), android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val sendModelCommand: (String) -> Unit = { command ->
        if (!reader.sending && pendingPromptAction == null) {
            if (connection.sendRuntimeCommand(command)) {
                onSessionInteraction()
                onSessionInput()
            } else {
                android.widget.Toast.makeText(context, "Could not send command", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    val submitPrompt = {
        if (!reader.sending && pendingPromptAction == null) {
            SendTiming.tap()
            if (dictationActive) {
                if (dictationSubmissionStarted.compareAndSet(false, true)) {
                    sendAfterDictation = true
                    dictation.stop()
                }
            } else {
                val renameTo = dev.multiprompt.companion.model.RenameCommand.parse(promptField.value.text)
                if (renameTo == null) {
                    sendSecurely(promptField.value.text)
                } else {
                    val error = onRename(renameTo)
                    if (error == null) {
                        recordSentSlashSkills(promptField.value.text)
                        setPrompt("")
                    } else android.widget.Toast.makeText(context, error, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    LaunchedEffect(dictationState.status, sendAfterDictation) {
        if (!sendAfterDictation) return@LaunchedEffect
        when (dictationState.status) {
            DictationStatus.IDLE -> {
                if (!dictationSubmissionStarted.compareAndSet(true, false)) return@LaunchedEffect
                val finalPrompt = dictationBefore.withSpoken(dictationState.transcript)
                setPrompt(finalPrompt)
                sendAfterDictation = false
                sendSecurely(finalPrompt)
            }
            DictationStatus.FAILED -> {
                dictationSubmissionStarted.set(false)
                sendAfterDictation = false
            }
            else -> Unit
        }
    }
    if (renameDialogVisible) {
        RenameSessionSheet(
            draft = renameDraft,
            onDraftChange = {
                renameDraft = it
                renameError = null
            },
            error = renameError,
            onDismiss = {
                renameDialogVisible = false
                renameError = null
            },
            onRename = {
                renameError = onRename(renameDraft)
                if (renameError == null) renameDialogVisible = false
            },
        )
    }
    if (endDialogVisible) {
        DestructiveConfirmationSheet(
            title = "End ${session.displayName} completely?",
            warning = "This kills the coding agent and tmux session without saving a restore record.",
            confirmLabel = "End session",
            onDismiss = { endDialogVisible = false },
            onConfirm = {
                endDialogVisible = false
                onEnd()
            },
        )
    }
    if (hibernateDialogVisible) {
        HibernateDialog(
            session = session,
            onDismiss = { hibernateDialogVisible = false },
            onHibernate = { choice ->
                hibernateDialogVisible = false
                onHibernate(choice)
            },
        )
    }
    if (switchAiOpen) {
        KitSheet(onDismiss = { switchAiOpen = false }) {
            Text("Switch AI", style = Kit.Heading, color = Kit.Text)
            KitListGroup {
                if (session.isMultibot && session.multibotAgent != "shell") {
                    val choices = multibotHarnesses.ifEmpty { MultibotOptions.defaultHarnesses }
                    MultibotHarnessRows(
                        choices = choices.filterNot { it.agent == session.multibotAgent && it.model == null },
                        hostId = session.hostId,
                        hostCliVersions = knownCliVersions,
                        onChoose = { choice ->
                            switchAiOpen = false
                            onSwitchMultibotHarness(choice)
                        },
                    )
                } else {
                    dev.multiprompt.companion.reader.SwitchAi.targets(
                        ChatHistoryProtocol.hostedProvider(session.agent, session.hostSessionId),
                    ).forEach { target ->
                        KitMenuRow(
                            label = target.label,
                            onClick = {
                                switchAiOpen = false
                                onSwitchAi(target.provider)
                            },
                        )
                    }
                }
            }
        }
    }
    if (moveWorkspaceOpen) {
        KitSheet(onDismiss = { moveWorkspaceOpen = false }) {
            Text("Move to", style = Kit.Heading, color = Kit.Text)
            KitListGroup {
                workspaces.forEach { workspace ->
                    KitMenuRow(
                        label = workspace.name,
                        onClick = {
                            moveWorkspaceOpen = false
                            onMoveToWorkspace(workspace)
                        },
                    )
                }
            }
            KitSecondaryButton("Cancel", onClick = { moveWorkspaceOpen = false }, modifier = Modifier.fillMaxWidth())
        }
    }
    if (apiKeyDialogVisible) {
        DictationKeySheet(
            dictation = dictation,
            configured = dictationState.configured,
            saveLabel = "Save and dictate",
            onDismiss = { apiKeyDialogVisible = false },
            onSaved = {
                apiKeyDialogVisible = false
                startDictation()
            },
        )
    }
    if (imageKeyDialogVisible) {
        KitSheet(onDismiss = { imageKeyDialogVisible = false }) {
            Text("Screencast2 uploads", style = Kit.Heading, color = Kit.Text)
            Text("Your account upload key is used when available. A key entered here is encrypted on this device as a fallback.", style = Kit.Body, color = Kit.TextMuted)
            OutlinedTextField(
                value = imageKeyDraft,
                onValueChange = {
                    imageKeyDraft = it
                    imageKeyError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Screencast2 upload key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                isError = imageKeyError != null,
                supportingText = imageKeyError?.let { message -> { Text(message) } },
            )
            KitSecondaryButton("Cancel", onClick = { imageKeyDialogVisible = false }, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton("Save and choose image", onClick = {
                if (screencast.saveSecret(imageKeyDraft)) {
                    imageKeyDialogVisible = false
                    imageKeyDraft = ""
                    imagePicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                } else {
                    imageKeyError = "Enter a valid upload key"
                }
            }, modifier = Modifier.fillMaxWidth(), enabled = imageKeyDraft.isNotBlank())
        }
    }
    if (computerTargetOpen) {
        var targetDraft by remember(session.hostId) { mutableStateOf(computerTarget.value) }
        var targetError by remember(session.hostId) { mutableStateOf<String?>(null) }
        KitSheet(onDismiss = { computerTargetOpen = false }) {
            Text("Viewer address", style = Kit.Heading, color = Kit.Text)
            Text(
                "Read on the server through this chat's own connection. Nothing opens to the internet.",
                style = Kit.Hint,
                color = Kit.TextMuted,
            )
            OutlinedTextField(
                value = targetDraft,
                onValueChange = { targetDraft = it; targetError = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Address and port") },
                singleLine = true,
                isError = targetError != null,
                supportingText = targetError?.let { message -> { Text(message) } },
            )
            KitSecondaryButton("Cancel", onClick = { computerTargetOpen = false }, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton(
                "Save address",
                onClick = {
                    val parsed = ComputerTarget.parse(targetDraft)
                    if (parsed == null) {
                        targetError = "Use an address like 127.0.0.1:6080"
                    } else {
                        computerStore.setTarget(session.hostId, parsed)
                        computerTarget = parsed
                        computerTargetOpen = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (pinPageOpen) {
        var pageDraft by remember(session.hostId, session.name) { mutableStateOf(pinnedPage.orEmpty()) }
        var pageError by remember(session.hostId, session.name) { mutableStateOf<String?>(null) }
        KitSheet(onDismiss = { pinPageOpen = false }) {
            Text("Pin a page", style = Kit.Heading, color = Kit.Text)
            Text("This chat keeps its own page. One tap opens it in your browser.", style = Kit.Hint, color = Kit.TextMuted)
            OutlinedTextField(
                value = pageDraft,
                onValueChange = { pageDraft = it; pageError = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Page address") },
                singleLine = true,
                isError = pageError != null,
                supportingText = pageError?.let { message -> { Text(message) } },
            )
            KitSecondaryButton("Cancel", onClick = { pinPageOpen = false }, modifier = Modifier.fillMaxWidth())
            KitPrimaryButton(
                "Pin page",
                onClick = {
                    val cleaned = pageDraft.trim()
                    if (!pinnablePage(cleaned)) {
                        pageError = "Use a full address that starts with https://"
                    } else {
                        draftStore.setPinnedPage(session, cleaned)
                        pinnedPage = cleaned
                        pinPageOpen = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (historyDialogOpen) {
        SessionHistorySheet(connection.historyPages, connection::loadOlderHistoryPage) {
            historyDialogOpen = false
            readerScope.launch { connection.exitHistory() }
        }
    }
    val statusLabel = "waiting for input".takeIf { reader.waitingForInput }
    val searchVisibleBlocks = remember(transcript, reader.output, reader.status, session.agent, reader.sentPrompts, technicalMode) {
        if (transcript != null) emptyList()
        else {
            val displayed = reader.output.ifBlank {
                if (reader.status !is ReaderStatus.Failed && reader.status != ReaderStatus.Connecting) "No recent output" else ""
            }
            TmuxText.readerBlocks(displayed, session.agent, reader.sentPrompts).filterNot { block ->
                !technicalMode && !TmuxText.containsLink(block.text) && (
                    block.kind == TmuxText.ReaderBlockKind.PROGRESS ||
                        block.kind == TmuxText.ReaderBlockKind.CODE
                    )
            }
        }
    }
    val searchPieces = remember(transcript, searchVisibleBlocks) { fallbackFindPieces(transcript, searchVisibleBlocks) }
    val searchHits = if (!historyChat && searchOpen) ChatFind.find(searchPieces.map { it.text }, searchQuery) else emptyList()
    val findCount = if (historyChat) historyFindCount else searchHits.size
    val findShown = if (findCount == 0) 0 else searchIndex.coerceIn(0, findCount - 1)
    fun stepSearch(previous: Boolean) {
        val current = if (findCount == 0) 0 else searchIndex.coerceIn(0, findCount - 1)
        searchIndex = ChatFind.step(current, findCount, previous)
    }
    BackHandler {
        when {
            searchOpen -> closeSearch()
            multibotOptionsOpen -> multibotOptionsOpen = false
            pageOpen -> pageOpen = false
            computerOpen -> setComputerOpen(false)
            else -> onBack()
        }
    }
    Scaffold(
        floatingActionButtonPosition = androidx.compose.material3.FabPosition.End,
        floatingActionButton = {
            if (!pageOpen && !computerOpen && !(composerPicker.value.open && !dictationActive) && (if (historyChat) chatListState.canScrollBackward else scrollState.canScrollForward)) {
                val count = if (historyChat) newBelow else 0
                if (count > 0) {
                    KitSecondaryButton("↓ ${jumpCountLabel(count)}", onClick = scrollLive, modifier = Modifier.semantics { contentDescription = "Jump to newest, $count new" })
                } else {
                    KitRoundButton(onClick = scrollLive, icon = Icons.Default.KeyboardArrowDown, description = "Jump to newest", modifier = Modifier.minimumInteractiveComponentSize())
                }
            }
        },
        topBar = {
            if (!pageOpen && !computerOpen && searchOpen) ReaderSearchBar(
                query = searchQuery,
                onQueryChange = {
                    searchQuery = it
                    searchIndex = Int.MAX_VALUE
                },
                countLabel = ChatFind.label(findShown, findCount),
                onClose = ::closeSearch,
                onPrevious = { stepSearch(true) },
                onNext = { stepSearch(false) },
                focusRequester = searchFocus,
            ) else if (!pageOpen && !computerOpen) ReaderTopBar(
                onWorkers = { workersOpen = true },
                onBoardPulse = { boardPulseOpen = true },
                onProactive = { proactiveOpen = true },
                onBack = onBack,
                session = session,
                modelLabel = menuRuntimeLabel ?: runtimeDetails.label,
                statusLabel = statusLabel,
                onModelCommand = sendModelCommand,
                onOpenTerminal = onOpenTerminal,
                onReleaseNotes = onReleaseNotes,
                onMenuClick = { menuExpanded = true },
                menuContent = {
                    if (menuExpanded) {
                        val chatActions = PaletteChatActions(
                            infoAvailable = session.isMultibot,
                            info = { chatInfoOpen = true },
                            todosAvailable = sessionTodos.isNotEmpty() || session.multibotTodosTotal > 0,
                            todoLabel = todoMenuLabel(
                                done = if (sessionTodos.isEmpty()) session.multibotTodosDone else sessionTodos.count { it.status == "completed" },
                                total = if (sessionTodos.isEmpty()) session.multibotTodosTotal else sessionTodos.size,
                            ),
                            todos = { todoDrawerOpen = true },
                            copyChatId = dev.multiprompt.companion.model.ChatId.of(session)?.let { chatId ->
                                {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("$displayName chat ID", chatId))
                                    android.widget.Toast.makeText(context, dev.multiprompt.companion.model.ChatId.COPIED, android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                            copyCode = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val transcript = reader.transcript?.filter { it.role == "assistant" }?.map { it.text }.orEmpty()
                                val block = LatestCodeBlock.latest(transcript + reader.output)
                                if (block == null) {
                                    android.widget.Toast.makeText(context, "No code block found", android.widget.Toast.LENGTH_SHORT).show()
                                } else {
                                    clipboard.setPrimaryClip(ClipData.newPlainText("$displayName code block", block))
                                    android.widget.Toast.makeText(context, "Copied code block", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                            dictating = dictationActive,
                            dictation = { if (dictationActive) dictation.stop() else startDictation() },
                            search = {
                                pageOpen = false
                                searchQuery = ""
                                searchIndex = Int.MAX_VALUE
                                searchOpen = true
                            },
                            modelLabel = if (session.isMultibot) {
                                "Model & options"
                            } else {
                                listOfNotNull(runtimeDetails.label, statusLabel).joinToString(" · ").ifEmpty { "Model / effort" }
                            },
                            modelOptions = {
                                if (session.isMultibot) {
                                    connection.loadHarnesses()
                                    multibotOptionsOpen = true
                                } else {
                                    sendModelCommand("/model")
                                }
                            },
                            enterEnabled = !reader.sending,
                            enter = {
                                onSessionInteraction()
                                onSessionInput()
                                connection.sendEnter()
                            },
                            interruptEnabled = !reader.sending,
                            interrupt = {
                                onSessionInteraction()
                                if (!connection.interruptHost()) connection.interrupt()
                            },
                            interruptAvailable = working,
                            stopTurn = {
                                onSessionInteraction()
                                if (!connection.interruptHost()) connection.interrupt()
                            },
                            historyAvailable = reader.alternateOn,
                            history = {
                                onSessionInteraction()
                                historyDialogOpen = true
                                readerScope.launch { connection.enterHistory() }
                            },
                            reading = reading,
                            readReply = {
                                if (reading) {
                                    speech.stop()
                                    playback.clear()
                                    reading = false
                                    speakingKey = null
                                } else {
                                    val next = dev.multiprompt.companion.reader.ReadAloud.next(speakableReplies, replyCursor)
                                    if (next != null) {
                                        speech.speak(next.first.text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, playback.begin(true))
                                        speakingKey = next.first.key
                                        replyCursor = next.second
                                        reading = true
                                    } else {
                                        android.widget.Toast.makeText(context, "No reply to read yet", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            voiceMode = voiceModeOn,
                            voiceModeToggle = {
                                val next = !voiceModeOn
                                voiceModeOn = next
                                voiceModeStore.setEnabled(next)
                                if (!next && reading) {
                                    speech.stop()
                                    playback.clear()
                                    reading = false
                                    speakingKey = null
                                }
                            },
                            unread = unread,
                            markRead = onMarkRead,
                            resetAvailable = !session.isMultibot || session.multibotAgent == "shell",
                            reset = {
                                val reset = if (session.agent == AgentKind.CLAUDE || session.agent == AgentKind.CODEX || session.agent == AgentKind.PI) connection.resetConversation() else null
                                readerScope.launch {
                                    if (reset != null) {
                                        val result = reset.await()
                                        val message = when (result) {
                                            dev.multiprompt.companion.reader.MessageActionResult.Applied -> "Chat reset"
                                            dev.multiprompt.companion.reader.MessageActionResult.BlockedRecovery -> "Resolve unknown messages before reset"
                                            dev.multiprompt.companion.reader.MessageActionResult.Unknown -> "Reset confirmation unknown"
                                            is dev.multiprompt.companion.reader.MessageActionResult.Rejected -> result.reason
                                        }
                                        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                                    } else {
                                        val confirmed = connection.resyncChat()
                                        followRequest++
                                        android.widget.Toast.makeText(context, if (confirmed) "Synced" else "Some messages could not be confirmed", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            switchAiAvailable = dev.multiprompt.companion.reader.SwitchAi.supported(
                                ChatHistoryProtocol.hostedProvider(session.agent, session.hostSessionId),
                                session.hostSessionId,
                            ) || (session.isMultibot && session.multibotAgent != "shell"),
                            switchAi = {
                                connection.loadHarnesses()
                                switchAiOpen = true
                            },
                            fork = { onForkSession(null) },
                            proactive = { proactiveOpen = true },
                            restartEnabled = !reader.sending && !working,
                            restartSession = {
                                if (reader.sending || working) {
                                    android.widget.Toast.makeText(context, "Wait for the current turn before restarting.", android.widget.Toast.LENGTH_SHORT).show()
                                } else {
                                    onRestartMultibotSession(session)
                                }
                            },
                            freshStartAvailable = dev.multiprompt.companion.reader.FreshStart.supported(
                                ChatHistoryProtocol.hostedProvider(session.agent, session.hostSessionId),
                                session.hostSessionId,
                            ),
                            freshStart = {
                                val sent = connection.freshStart()
                                android.widget.Toast.makeText(
                                    context,
                                    if (sent) dev.multiprompt.companion.reader.FreshStart.REQUESTED else "Fresh start is unavailable",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            },
                            restartNewestAvailable = dev.multiprompt.companion.reader.RestartNewest.supported(
                                ChatHistoryProtocol.hostedProvider(session.agent, session.hostSessionId),
                                session.hostSessionId,
                            ),
                            restartNewest = onRestartNewest,
                            activeWorkers = session.multibotSubworkers.isNotEmpty(),
                            workers = { workersOpen = true },
                            archived = session.multibotArchived || archived,
                            restore = if (session.multibotArchived) onRestore else onArchiveToggle,
                            renameAvailable = session.agent != dev.multiprompt.companion.model.AgentKind.OTHER,
                            rename = {
                                renameDraft = session.displayName
                                renameError = null
                                renameDialogVisible = true
                            },
                            favorite = favorited,
                            favoriteToggle = { onToggleFavorite?.invoke() },
                            pinned = pinned,
                            pinToggle = { onTogglePin?.invoke() },
                            muted = muted,
                            muteToggle = { onToggleMute?.invoke() },
                            inboxExcluded = inboxExcluded,
                            inboxExcludeToggle = { onToggleInboxExcluded?.invoke() },
                            moveWorkspace = { moveWorkspaceOpen = true },
                            markUnread = { onMarkUnread?.invoke() },
                            done = onArchiveToggle,
                            hibernated = hibernated,
                            hibernate = { if (hibernated) onWake() else hibernateDialogVisible = true },
                            pinnedPage = pinnedPage != null,
                            pinPage = { pinPageOpen = true },
                            computer = { setComputerOpen(!computerOpen) },
                            terminalAvailable = !session.isMultibot || session.multibotAgent == "shell",
                            terminal = onOpenTerminal,
                            openInCli = onOpenInCli,
                            fontScale = transcriptZoom,
                            fontSize = { transcriptZoom = onResetFontScale() },
                            forget = onForget,
                            loadOlder = { if (session.isMultibot) connection.chatHistorySource.value?.requestOlder() else loadOlder() },
                            reattach = onReattach,
                            endAvailable = !session.isMultibot || session.multibotAgent == "shell",
                            end = { endDialogVisible = true },
                            dissolve = onDissolve,
                        )
                        val extras = buildList {
                            add(
                                PaletteCommand(
                                    id = "model-current",
                                    label = "Current: ${menuRuntimeLabel ?: runtimeDetails.label ?: "Unknown"}",
                                    category = PaletteCategory.CHAT,
                                    contexts = setOf(PaletteContext.CHAT),
                                    keywords = listOf("model", "effort", "current"),
                                    enabled = false,
                                    onRun = {},
                                ),
                            )
                            add(
                                PaletteCommand(
                                    id = "model-picker",
                                    label = "Open model picker (/model)",
                                    category = PaletteCategory.CHAT,
                                    contexts = setOf(PaletteContext.CHAT),
                                    keywords = listOf("model", "picker", "choose"),
                                    onRun = { sendModelCommand("/model") },
                                ),
                            )
                            if (session.agent == AgentKind.CLAUDE) {
                                listOf("Opus", "Sonnet", "Fable").forEach { model ->
                                    add(
                                        PaletteCommand(
                                            id = "model-${model.lowercase()}",
                                            label = "Use Claude $model",
                                            category = PaletteCategory.CHAT,
                                            contexts = setOf(PaletteContext.CHAT),
                                            keywords = listOf("model", "claude", model.lowercase()),
                                            onRun = { sendModelCommand("/model ${model.lowercase()}") },
                                        ),
                                    )
                                }
                                listOf("low", "medium", "high", "xhigh", "max").forEach { level ->
                                    add(
                                        PaletteCommand(
                                            id = "effort-$level",
                                            label = "Set effort: $level",
                                            category = PaletteCategory.CHAT,
                                            contexts = setOf(PaletteContext.CHAT),
                                            keywords = listOf("effort", "thinking", "reasoning", level),
                                            onRun = { sendModelCommand("/effort $level") },
                                        ),
                                    )
                                }
                            }
                            if (session.isMultibot) {
                                add(
                                    PaletteCommand(
                                        id = "toggle-tool-calls",
                                        label = if (showToolCalls) "Hide tool calls" else "Show tool calls",
                                        category = PaletteCategory.CHAT,
                                        contexts = setOf(PaletteContext.CHAT),
                                        keywords = listOf("tools", "calls", "details"),
                                        detail = if (showToolCalls) "On" else "Off",
                                        onRun = { showToolCalls = !showToolCalls },
                                    ),
                                )
                            }
                            add(
                                PaletteCommand(
                                    id = "terminal-details",
                                    label = if (technicalMode) "Hide terminal details" else "Show terminal details",
                                    category = PaletteCategory.SETTINGS,
                                    contexts = setOf(PaletteContext.CHAT),
                                    keywords = listOf("terminal", "details", "technical"),
                                    onRun = { onTechnicalModeChanged(!technicalMode) },
                                ),
                            )
                            add(
                                PaletteCommand(
                                    id = "default-font",
                                    label = "Use default font size",
                                    category = PaletteCategory.SETTINGS,
                                    contexts = setOf(PaletteContext.CHAT),
                                    keywords = listOf("font", "size", "reset", "text"),
                                    onRun = { transcriptZoom = onResetFontScale() },
                                ),
                            )
                            add(
                                PaletteCommand(
                                    id = "estimate-accuracy",
                                    label = "Estimate accuracy",
                                    category = PaletteCategory.SETTINGS,
                                    contexts = setOf(PaletteContext.CHAT),
                                    keywords = listOf("eta", "estimate", "accuracy"),
                                    onRun = onShowEtaAccuracy,
                                ),
                            )
                            add(
                                PaletteCommand(
                                    id = "copy-transcript",
                                    label = "Copy raw transcript (${reader.output.count { it == '\n' } + 1} lines)",
                                    category = PaletteCategory.CHAT,
                                    contexts = setOf(PaletteContext.CHAT),
                                    keywords = listOf("copy", "transcript", "raw"),
                                    onRun = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("$displayName transcript", reader.output))
                                    },
                                ),
                            )
                            add(
                                PaletteCommand(
                                    id = "dictation-key",
                                    label = "Dictation API key",
                                    category = PaletteCategory.SETTINGS,
                                    contexts = setOf(PaletteContext.CHAT),
                                    keywords = listOf("deepgram", "dictation", "key", "mic", "voice"),
                                    onRun = { apiKeyDialogVisible = true },
                                ),
                            )
                            add(
                                PaletteCommand(
                                    id = "screencast-key",
                                    label = "Screencast2 upload key",
                                    category = PaletteCategory.SETTINGS,
                                    contexts = setOf(PaletteContext.CHAT),
                                    keywords = listOf("screencast", "upload", "key", "image"),
                                    onRun = {
                                        imageKeyDraft = ""
                                        imageKeyError = null
                                        imageKeyDialogVisible = true
                                    },
                                ),
                            )
                        }
                        CommandPaletteSheet(
                            commands = chatPaletteCommands(session, screenPalette, chatActions, extras),
                            context = PaletteContext.CHAT,
                            store = paletteStore,
                            onDismiss = { menuExpanded = false },
                        )
                    }
                },

            )
        },
        bottomBar = {
            val prompt = promptField.value.text
            if (!pageOpen && !computerOpen) FloatingBottomBar(
                Modifier.imePadding()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = ReaderScreenPadding, vertical = ReaderControlSpacing),
                verticalArrangement = Arrangement.spacedBy(ReaderControlSpacing),
            ) {
                if (savedToken > 0 && !attachMenuExpanded) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        key(savedToken) { KitSavedNote(onFinished = { savedToken = 0 }) }
                    }
                }
                if (aiStopped) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(AiStopped.NOTICE, Modifier.weight(1f), style = Kit.Body, color = Kit.Text)
                        KitSecondaryButton("Restart", onClick = { connection.restartAi(session.workingDirectory) })
                    }
                }
                PendingSecretsBar(
                    secrets = composerSecrets,
                    enabled = !dictationActive && !sendAfterDictation,
                    onSecure = { ids -> stageSecrets(ids, null) },
                    onKeepRaw = { id ->
                        composerSecrets.take(id)?.let { secret -> promptField.value = insertAtSelection(promptField.value, secret.rawText()) }
                    },
                    onRemove = { id -> composerSecrets.take(id) },
                )
                if (imageAttachments.isNotEmpty()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        imageAttachments.forEachIndexed { index, url ->
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                ),
                            ) {
                                Row(
                                    Modifier.padding(start = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    val serverFile = PromptComposer.isServerFile(url)
                                    Icon(
                                        if (serverFile) Icons.Outlined.AttachFile else Icons.Default.Image,
                                        if (serverFile) "File attachment" else "Image attachment",
                                        Modifier.size(if (LocalMaterial3.current) 20.dp else 18.dp),
                                    )
                                    Text(
                                        PromptComposer.attachmentLabel(url, index),
                                        modifier = Modifier.widthIn(max = 160.dp).padding(horizontal = 5.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    KitRoundButton(onClick = {
                                            imageAttachments = imageAttachments.filterNot { it == url }
                                        }, modifier = Modifier.size(if (LocalMaterial3.current) 48.dp else 30.dp), icon = Icons.Default.Close, description = if (serverFile) "Remove file ${PromptComposer.attachmentLabel(url, index)}" else "Remove image ${index + 1}")
                                }
                            }
                        }
                    }
                }
                val inlineNotice = terminalCommandNotice ?: readerNotice
                if (inlineNotice != null) {
                    Text(
                        inlineNotice,
                        style = Kit.Hint,
                        color = if (terminalCommandNotice != null) Kit.Danger else Kit.TextMuted,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Kit.SideChange, vertical = 2.dp),
                    )
                }
                pinnedPage?.let { page ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            pinnedPageLabel(page),
                            modifier = Modifier.weight(1f),
                            style = Kit.Hint,
                            color = Kit.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        KitSecondaryButton("Open", onClick = { pageOpen = true })
                        KitSecondaryButton("Remove", onClick = {
                            draftStore.setPinnedPage(session, null)
                            pinnedPage = null
                        }, destructive = true)
                    }
                }
                VoiceTranscriptReceiptLine(voiceTranscriptReceipt)
                QueuedPromptTray(
                    prompts = queuedPrompts,
                    onSendNow = { queued ->
                        queuedSelection = null
                        sendAgainPrompt(queued)
                    },
                    onEdit = { queued ->
                        queuedSelection = null
                        editQueuedPrompt(queued)
                    },
                    onDelete = { queued ->
                        queuedSelection = null
                        cancelQueuedPrompt(queued)
                    },
                    selectedQueueId = queuedSelection?.queueId,
                )
                if (session.isMultibot && multibotOptionsOpen) {
                    MultibotOptionsPanel(
                        agent = session.multibotAgent,
                        options = reader.multibotOptions,
                        harnesses = multibotHarnesses,
                        models = multibotModels,
                        sessionModel = session.multibotModel,
                        sessionEffort = session.multibotEffort,
                        hostId = session.hostId,
                        hostCliVersions = knownCliVersions,
                        workers = session.multibotSubworkers.size,
                        fullAccessDisabled = MultibotOptions.fullAccessDisabled(session),
                        hostPermission = session.multibotEffectivePermission,
                        onSelect = { connection.setMultibotOptions(it) },
                        onAddImage = {
                            multibotOptionsOpen = false
                            pickImages()
                        },
                        onPasteImage = if (pasteImageOffered) {
                            {
                                multibotOptionsOpen = false
                                pasteClipboardImage()
                            }
                        } else {
                            null
                        },
                        onAddFile = {
                            multibotOptionsOpen = false
                            filePicker.launch(arrayOf("*/*"))
                        },
                        onSwitchAi = {
                            multibotOptionsOpen = false
                            connection.loadHarnesses()
                            switchAiOpen = true
                        },
                        onWorkers = {
                            multibotOptionsOpen = false
                            workersOpen = true
                        },
                    )
                }
                reader.pendingPermissions.firstOrNull()?.let { prompt ->
                    PermissionApprovalCard(
                        prompt = prompt,
                        sending = reader.respondingPermissionId != null,
                        onRespond = { decision -> connection.respondPermission(prompt, decision) },
                    )
                }
                val fills = composerFills()
                KitComposerPill(Modifier.testTag("composer-pill"), fill = MaterialTheme.colorScheme.surfaceContainer) {
                    Box {
                        if (imageUploading) {
                            CircularProgressIndicator(Modifier.size(Kit.ControlInnerSize), strokeWidth = 2.dp)
                        } else {
                            KitInnerButton(
                                onClick = {
                                    if (session.isMultibot) {
                                        if (multibotOptionsOpen) {
                                            multibotOptionsOpen = false
                                        } else {
                                            connection.loadHarnesses()
                                            multibotOptionsOpen = true
                                        }
                                    } else {
                                        attachMenuSection = null
                                        attachMenuExpanded = true
                                    }
                                },
                                enabled = !reader.sending,
                                icon = if (session.isMultibot && multibotOptionsOpen) Icons.Default.Close else Icons.Default.Add,
                                description = when {
                                    !session.isMultibot -> "Attach"
                                    multibotOptionsOpen -> "Close chat options"
                                    else -> "Chat options"
                                },
                                fill = Color.Transparent,
                                outlined = false,
                                tint = fills.softInk,
                            )
                        }
                        KitMenu(
                            expanded = attachMenuExpanded,
                            onDismissRequest = { attachMenuExpanded = false },
                            contentResetKey = attachMenuSection.orEmpty(),
                            footer = if (savedToken > 0 && attachMenuExpanded) {
                                {
                                    Box(Modifier.fillMaxWidth().padding(top = Kit.ControlGap), contentAlignment = Alignment.Center) {
                                        key(savedToken) { KitSavedNote(onFinished = { savedToken = 0 }) }
                                    }
                                }
                            } else {
                                null
                            },
                        ) {
                            val settingsProvider = if (session.isMultibot) null else HostChange.providerOf(session.agent)
                            val openSection = if (settingsProvider != null) {
                                HostChange.sections(connection.hostSettings() != null, settingsProvider).firstOrNull { it.first == attachMenuSection }
                            } else null
                            val piModelMenu = !session.isMultibot && session.agent == AgentKind.PI && attachMenuSection == PiModels.SECTION
                            if (attachMenuSection == "Snippets") {
                                KitMenuRow(
                                    label = "Snippets",
                                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                                    onClick = { attachMenuSection = null },
                                )
                                KitDivider()
                                KitMenuRow(
                                    label = "Save current text",
                                    enabled = prompt.isNotBlank(),
                                    onClick = {
                                        val next = Snippets.add(snippets, prompt)
                                        val stored = prompt.trim().take(Snippets.TEXT_LIMIT)
                                        if (stored.isNotEmpty() && next.any { it.text == stored }) {
                                            if (next != snippets) {
                                                snippetStore.write(next)
                                                snippets = next
                                            }
                                            savedToken += 1
                                        }
                                    },
                                )
                                if (snippets.isEmpty()) {
                                    Text(
                                        "No snippets yet",
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = Kit.SideChange, vertical = 14.dp),
                                        style = Kit.Body,
                                        color = Kit.TextMuted,
                                    )
                                } else {
                                    KitDivider()
                                    snippets.forEach { snippet ->
                                        key(snippet.text) {
                                            Row(
                                                Modifier.fillMaxWidth().heightIn(min = Kit.RowHeight),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                KitListRow(
                                                    label = snippet.name,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        setPrompt(snippet.text)
                                                        attachMenuSection = null
                                                        attachMenuExpanded = false
                                                        promptFocusRequester.requestFocus()
                                                    },
                                                )
                                                Box(
                                                    Modifier
                                                        .heightIn(min = Kit.RowHeight)
                                                        .clickable(role = Role.Button) {
                                                            val next = Snippets.delete(snippets, snippet.text)
                                                            snippetStore.write(next)
                                                            snippets = next
                                                        }
                                                        .padding(end = Kit.SideChange),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text("Delete", style = Kit.Hint, color = Kit.Danger)
                                                }
                                            }
                                        }
                                    }
                                }
                            } else if (piModelMenu) {
                                val currentModel = runtimeDetails.model
                                    ?: connection.hostSettings()?.model?.takeIf { it.isNotEmpty() }
                                LaunchedEffect(connection) { if (!session.isMultibot) connection.loadPiModels() }
                                KitMenuRow(
                                    label = PiModels.SECTION,
                                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                                    onClick = { attachMenuSection = null },
                                )
                                KitDivider()
                                when {
                                    piModels.models.isNotEmpty() -> piModels.models.forEach { model ->
                                        KitMenuRow(
                                            label = model.name,
                                            trailingText = PiModels.trailing(model, currentModel),
                                            onClick = {
                                                attachMenuExpanded = false
                                                applyPiModel(model)
                                            },
                                        )
                                    }
                                    piModels.loading || piModels.error == null -> KitMenuRow(
                                        label = PiModels.LOADING,
                                        enabled = false,
                                        onClick = {},
                                    )
                                    else -> KitMenuRow(
                                        label = piModels.error ?: PiModels.FAILED,
                                        onClick = { connection.loadPiModels() },
                                    )
                                }
                            } else if (openSection != null) {
                                val hostSettings = connection.hostSettings()
                                KitMenuRow(
                                    label = openSection.first,
                                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                                    onClick = { attachMenuSection = null },
                                )
                                KitDivider()
                                openSection.second.forEach { change ->
                                    KitMenuRow(
                                        label = change.label,
                                        trailingText = if (change.active(hostSettings, runtimeDetails.model, runtimeDetails.effort)) "✓" else null,
                                        onClick = {
                                            attachMenuExpanded = false
                                            if (hostSettings == null) change.command?.let(sendModelCommand)
                                            else readerScope.launch {
                                                if (change.key == "model") connection.markModelPick(change.value)
                                                val applied = connection.changeHost(change) == MessageActionResult.Applied
                                                if (applied) onSessionInteraction()
                                                else if (change.key == "model") connection.markModelPickFailed(change.failure)
                                                android.widget.Toast.makeText(context, if (applied) change.notice else change.failure, android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                    )
                                }
                            } else {
                                if (session.isMultibot) {
                                    KitMenuRow(
                                        label = "Chat options",
                                        trailingText = "›",
                                        onClick = {
                                            attachMenuExpanded = false
                                            connection.loadHarnesses()
                                            multibotOptionsOpen = true
                                        },
                                    )
                                    KitDivider()
                                }
                                KitMenuRow(
                                    label = "Add image",
                                    icon = Icons.Outlined.OutlinedImage,
                                    onClick = {
                                        attachMenuExpanded = false
                                        pickImages()
                                    }
                                )
                                if (pasteImageOffered) {
                                    KitMenuRow(
                                        label = "Paste image",
                                        icon = Icons.Outlined.OutlinedImage,
                                        onClick = {
                                            attachMenuExpanded = false
                                            pasteClipboardImage()
                                        },
                                    )
                                }
                                KitMenuRow(
                                    label = "Add file",
                                    icon = Icons.Outlined.AttachFile,
                                    onClick = {
                                        attachMenuExpanded = false
                                        filePicker.launch(arrayOf("*/*"))
                                    },
                                )
                                if (session.agent == AgentKind.CLAUDE) {
                                    KitMenuRow(
                                        label = "Skill",
                                        icon = Icons.Outlined.AutoAwesome,
                                        onClick = {
                                            attachMenuExpanded = false
                                            promptField.value = TextFieldValue(NativeSkills.open(prompt), selection = TextRange(1))
                                            promptFocusRequester.requestFocus()
                                        },
                                    )
                                }
                                KitMenuRow(
                                    label = "Snippets",
                                    trailingText = "›",
                                    onClick = {
                                        snippets = snippetStore.load()
                                        attachMenuSection = "Snippets"
                                    },
                                )
                                if (session.agent == AgentKind.PI && !session.isMultibot) {
                                    KitDivider()
                                    KitMenuRow(
                                        label = PiModels.SECTION,
                                        trailingText = "›",
                                        onClick = { attachMenuSection = PiModels.SECTION },
                                    )
                                }
                                if (settingsProvider != null) {
                                    val hostSettings = connection.hostSettings()
                                    val sections = HostChange.sections(hostSettings != null, settingsProvider)
                                    if (sections.isNotEmpty()) KitDivider()
                                    sections.forEach { (title, changes) ->
                                        val current = if (title == "Model") {
                                            ModelMenu.modelRowLabel(
                                                hostSettings,
                                                runtimeDetails,
                                                reader.pendingModelFamily,
                                                settingsProviderKey,
                                            )
                                        } else {
                                            changes.firstOrNull { it.active(hostSettings, runtimeDetails.model, runtimeDetails.effort) }?.label
                                        }
                                        KitMenuRow(
                                            label = title,
                                            trailingText = listOfNotNull(current, "›").joinToString(" "),
                                            onClick = { attachMenuSection = title },
                                        )
                                    }
                                    ModelMenu.switchFailureLine(reader.modelSwitchFailure)?.let { failure ->
                                        KitMenuRow(label = failure, enabled = false, onClick = {})
                                    }
                                }
                            }
                        }
                    }
                    val sendEnabled = !reader.sending &&
                        pendingPromptAction == null &&
                        !sendAfterDictation &&
                        (prompt.isNotBlank() || imageAttachments.isNotEmpty() || dictationActive || composerSecrets.pending.isNotEmpty())
                    val stopShown = composerSlot(
                        working = working,
                        busy = reader.sending || sendAfterDictation || pendingPromptAction != null || recordingPrompt,
                        draftEmpty = prompt.isEmpty() && imageAttachments.isEmpty() && !dictationActive && composerSecrets.pending.isEmpty(),
                    ) == ComposerSlot.STOP
                    val composerText = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontFamily = chatFontFamily(),
                    )
                    val skillSpans = remember(prompt, composerSkills) { TypingProbe.measure("skillSpans") { NativeSkills.spans(prompt, composerSkills) } }
                    val skillText = remember(skillSpans, sunlightMode) {
                        if (skillSpans.isEmpty()) VisualTransformation.None else SkillPillText(skillSpans, skillAccent(sunlightMode))
                    }
                    if (TypingProbe.enabled) androidx.compose.runtime.SideEffect { TypingProbe.composed("Composer") }
                    ImageKeyboardInput(enabled = !shellSession) {
                        BasicTextField(
                            value = promptField.value,
                            onValueChange = {
                                if (TypingProbe.enabled && it.text != promptField.value.text) TypingProbe.edited()
                                if (it.text != promptField.value.text) terminalCommandNotice = null
                                if (it.text != promptField.value.text) connection.clearActionError()
                                if (it.text != promptField.value.text) queuedSelection = null
                                val held = if (shellSession) null else holdPastedSecrets(promptField.value, it)
                                held?.secrets?.forEach { secret -> composerSecrets.hold(secret) }
                                promptField.value = held?.field ?: it
                            },
                            modifier = Modifier.weight(1f).heightIn(min = Kit.ControlInnerSize).focusRequester(promptFocusRequester)
                                .onPreviewKeyEvent { event ->
                                    if (!shellSession && isImagePasteShortcut(event)) {
                                        val images = clipboardImageUris()
                                        if (images.isNotEmpty()) {
                                            if (event.nativeKeyEvent.repeatCount == 0) attachImageUris(images)
                                            return@onPreviewKeyEvent true
                                        }
                                    }
                                    val pasted = if (isPlainPasteShortcut(event)) {
                                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                            .primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                    } else {
                                        ""
                                    }
                                    if (pasted.isNotEmpty()) {
                                        promptField.value = insertAtSelection(promptField.value, pasted)
                                        queuedSelection = null
                                        true
                                    } else {
                                        val result = reduceQueuedPromptKey(
                                            event = event,
                                            selection = queuedSelection,
                                            prompts = if (session.isMultibot) connection.state.value.queued else emptyList(),
                                            field = promptField.value,
                                            pickerOpen = composerPicker.value.open || searchOpen || menuExpanded || attachMenuExpanded,
                                        )
                                        queuedSelection = result.nextSelection
                                        when (val action = result.action) {
                                            is QueuedNavAction.Edit -> editQueuedPrompt(action.prompt)
                                            is QueuedNavAction.SendNow -> sendAgainPrompt(action.prompt)
                                            is QueuedNavAction.Delete -> cancelQueuedPrompt(action.prompt)
                                            null -> Unit
                                        }
                                        result.consumed
                                    }
                                }
                                .drawWithContent {
                                    drawContent()
                                    if (sendMarkPending && prompt.isEmpty()) {
                                        SendTiming.mark("box_cleared_frame")
                                        sendMarkPending = false
                                    }
                                },
                            textStyle = composerText,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            visualTransformation = skillText,
                            onTextLayout = { TypingProbe.laidOut("ComposerText") },
                            minLines = 1,
                            maxLines = ReaderComposerMaxLines,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { submitPrompt() }),
                            readOnly = false,
                            decorationBox = { inner ->
                                Column(Modifier.padding(horizontal = Kit.InnerInset)) {
                                    replyTo?.let { quoted ->
                                        ReplyQuoteBar(
                                            message = quoted,
                                            sunlight = sunlightMode,
                                            onCancel = { replyTo = null },
                                            modifier = Modifier.padding(top = Kit.InnerInset),
                                        )
                                    }
                                    Box(Modifier.fillMaxWidth().heightIn(min = Kit.ControlInnerSize).padding(vertical = Kit.ControlTextInset)) {
                                        if (prompt.isEmpty()) {
                                            Text(
                                                if (working) "Queue another message..." else "Message ${session.displayName}",
                                                style = composerText,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        inner()
                                    }
                                }
                            },
                        )
                    }
                    if (dictationState.status in listOf(DictationStatus.CONNECTING, DictationStatus.FINISHING)) {
                        CircularProgressIndicator(Modifier.size(Kit.ControlInnerSize), strokeWidth = 2.dp)
                    } else if (dictationActive) {
                        DictationPill(
                            level = dictation.level,
                            enabled = !reader.sending && !sendAfterDictation && pendingPromptAction == null && !recordingPrompt,
                            onStop = { dictation.stop() },
                        )
                    } else {
                        KitInnerButton(onClick = {
                                if (dictationState.configured) startDictation()
                                else apiKeyDialogVisible = true
                            }, enabled = !reader.sending && !composerSecrets.securing, icon = Icons.Default.Mic, description = "Start dictation", fill = Color.Transparent, outlined = false, tint = fills.softInk)
                    }
                    KitInnerControl(
                        modifier = Modifier.semantics { contentDescription = if (stopShown) "Stop" else "Send prompt" },
                        fill = if (stopShown || sendEnabled) fills.strong else Kit.SurfaceRaised,
                        outlined = false,
                        enabled = stopShown || sendEnabled,
                        onClick = {
                            if (stopShown) {
                                onSessionInteraction()
                                if (!connection.interruptHost()) connection.interrupt()
                            } else {
                                submitPrompt()
                            }
                        },
                    ) {
                        if (stopShown) {
                            Icon(Icons.Default.Stop, null, Modifier.size(Kit.ControlIconSize), tint = fills.strongInk)
                        } else if (reader.sending || sendAfterDictation) {
                            CircularProgressIndicator(Modifier.size(Kit.ControlIconSize), strokeWidth = 2.dp, color = fills.strongInk)
                        } else {
                            Icon(
                                Icons.Default.ArrowUpward,
                                null,
                                Modifier.size(Kit.ControlIconSize),
                                tint = if (sendEnabled) fills.strongInk else Kit.TextMuted,
                            )
                        }
                    }
                }
                val composerError = microphoneError ?: dictationState.error ?: imageUploadError
                if (composerError != null && composerError != dismissedComposerError) {
                    DismissibleError(message = composerError, onDismiss = {
                        dismissedComposerError = composerError
                        microphoneError = null
                        imageUploadError = null
                    })
                }
                sessionActionError?.let { message ->
                    DismissibleError(message = message, onDismiss = onClearSessionActionError)
                }
                reader.actionError?.let { message ->
                    DismissibleError(message = message, onDismiss = { connection.clearActionError() })
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            if (pageOpen && pinnedPage != null) {
                PagePane(
                    title = pinnedPageLabel(pinnedPage!!),
                    onBack = { pageOpen = false },
                    onOpenInBrowser = { openPage(context, pinnedPage!!) },
                    palette = screenPalette,
                    screen = { modifier -> PageScreen(pinnedPage!!, modifier) },
                )
            } else if (computerOpen) {
                ComputerPane(
                    hostLabel = hostLabel,
                    state = computerState,
                    target = computerTarget,
                    picture = computerStore.lastPicture(session),
                    onBack = { setComputerOpen(false) },
                    onWake = { readerScope.launch { computerViewer.wake(computerTarget) } },
                    onSleep = { computerViewer.sleep() },
                    onEditTarget = { computerTargetOpen = true },
                    palette = screenPalette,
                    screen = { modifier ->
                        computerState.localPort?.takeIf { computerState.status == ComputerStatus.Live }?.let { port ->
                            ComputerScreen(
                                url = ComputerViewerPage.url(port),
                                onPicture = { computerStore.saveLastPicture(session, it) },
                                modifier = modifier,
                                onUnreachable = { computerViewer.fail("Cannot reach the VPS") },
                            )
                        }
                    },
                )
            } else if (historyChat) {
                val rewindMessage = onRewindMultibotMessage?.takeIf {
                    session.isMultibot && MultibotRewind.supports(session.multibotAgent)
                }
                ChatHistoryView(
                    connection = connection,
                    remoteImageLoader = remoteImageLoader,
                    uploadedFileLoader = uploadedFileLoader,
                    reader = reader,
                    agent = session.agent,
                    workingDirectory = session.workingDirectory,
                    fontScale = transcriptZoom,
                    sunlight = sunlightMode,
                    replyGate = replyGate,
                    onReply = chooseReply,
                    onEditPending = { message ->
                        if (promptField.value.text.isNotBlank()) {
                            android.widget.Toast.makeText(context, "Send or clear your draft first", android.widget.Toast.LENGTH_SHORT).show()
                        } else {
                            setPrompt(dev.multiprompt.companion.reader.ChatMention.visible(message.text))
                            editingMessageId = message.requestId
                            promptFocusRequester.requestFocus()
                        }
                    },
                    onRewind = if (rewindMessage != null) {
                        { message ->
                            rewindMessage(session, message.requestId) { restored ->
                                setPrompt(dev.multiprompt.companion.reader.ChatMention.visible(restored))
                                editingMessageId = null
                                promptFocusRequester.requestFocus()
                            }
                        }
                    } else null,
                    onSpeakableReplies = { speakableReplies = it; if (it.isEmpty()) { reading = false; replyCursor = 0 } },
                    onChatReady = { chatReady = it },
                    focusKey = speakingKey,
                    onReaction = { message, emoji ->
                        val line = dev.multiprompt.companion.reader.ChatReactions.format(emoji, message.requestId, message.text)
                        if (line != null) readerScope.launch {
                            when (connection.sendPrompt(line)) {
                                is dev.multiprompt.companion.reader.PromptAdmission.Rejected -> android.widget.Toast.makeText(context, "Could not send the reaction", android.widget.Toast.LENGTH_SHORT).show()
                                else -> { onSessionInteraction(); onSessionInput() }
                            }
                        }
                    },
                    onSelectPromptOption = answerPromptChoice@{ reply, onResult ->
                        if (reply.isBlank() || reader.sending) {
                            onResult(false)
                            return@answerPromptChoice
                        }
                        readerScope.launch {
                            val admission = connection.sendPrompt(reply)
                            when (admission) {
                                is dev.multiprompt.companion.reader.PromptAdmission.Rejected -> {
                                    onResult(false)
                                    android.widget.Toast.makeText(context, admission.reason, android.widget.Toast.LENGTH_SHORT).show()
                                }
                                is dev.multiprompt.companion.reader.PromptAdmission.WaitingForConnection -> onResult(false)
                                else -> {
                                    onResult(true)
                                    onSessionInteraction()
                                    onSessionInput()
                                }
                            }
                        }
                    },
                    sessionName = session.displayName,
                    unreadMessageKey = unreadMessageKey,
                    unreadSinceEpochSeconds = unreadSinceEpochSeconds,
                    onMarkUnread = onMarkUnreadFrom,
                    onSessionUsed = { onSessionInteraction(); onSessionInput() },
                    listState = chatListState,
                    followRequest = followRequest,
                    onNewBelow = { newBelow = it },
                    findQuery = if (searchOpen) searchQuery else "",
                    findIndex = searchIndex,
                    onFindCount = { historyFindCount = it },
                    mentionChats = mentionChats,
                    onSessionLink = onOpenMentionedSession,
                    showToolCalls = showToolCalls,
                    foldOldBackgroundUpdates = foldOldBackgroundUpdates,
                    bottomPadding = padding.calculateBottomPadding(),
                    modifier = Modifier.padding(horizontal = ReaderScreenPadding)
                        .transformable(state = transcriptTransform, canPan = { false })
                        .pointerInput(onOpenTerminal, session.liveChat, session.isMultibot, session.multibotAgent) {
                            if (!session.liveChat && (!session.isMultibot || session.multibotAgent == "shell")) detectEarlyDoubleTap(onOpenTerminal)
                        },
                )
            } else Column(
                Modifier
                    .fillMaxSize()
                    .nestedScroll(overscrollLoader)
                    .readerScroll(scrollState, followRequest, pinToBottom = !(searchOpen && searchQuery.isNotBlank()))
                    .pointerInput(onOpenTerminal, session.liveChat, session.isMultibot, session.multibotAgent) {
                        if (!session.liveChat && (!session.isMultibot || session.multibotAgent == "shell")) detectEarlyDoubleTap(onOpenTerminal)
                    }
                    .padding(horizontal = ReaderScreenPadding).padding(top = ReaderFloatingInset + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), bottom = ReaderMessageSpacing + padding.calculateBottomPadding()),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(ReaderMessageSpacing),
            ) {
                if (!historyAgent && transcript == null && reader.alternateOn) {
                    KitSecondaryButton(
                        text = when {
                            loadingOlder -> "Loading older messages…"
                            noOlderHistory -> "No older messages"
                            else -> "Load older messages"
                        },
                        onClick = loadOlder,
                        enabled = !loadingOlder && !noOlderHistory && !reader.sending,
                    )
                }
                if (reader.status == ReaderStatus.Connecting && reader.output.isBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Column {
                            Text("Connecting to live output…")
                            reader.lastFailure?.let { reason ->
                                Text(
                                    reason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Kit.TextMuted,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                val failure = reader.status as? ReaderStatus.Failed
                val displayedOutput = reader.output.ifBlank {
                    if (failure == null && reader.status != ReaderStatus.Connecting) {
                        "No recent output"
                    } else {
                        ""
                    }
                }
                val waitingForInput = reader.hookState?.isReady(System.currentTimeMillis())
                    ?: reader.waitingForInput
                val connectionLabel = when {
                    failure != null || reader.status == ReaderStatus.Connecting -> "Connecting"
                    reader.sending -> "Live · Sending"
                    reader.output.isBlank() -> "Live"
                    waitingForInput -> "Live · Ready"
                    else -> "Live · Working"
                }
                val connectionColor = when {
                    failure != null || reader.status == ReaderStatus.Connecting -> MaterialTheme.colorScheme.surfaceVariant
                    waitingForInput -> MaterialTheme.colorScheme.secondaryContainer
                    else -> MaterialTheme.colorScheme.primaryContainer
                }
                val connectionTextColor = when {
                    failure != null || reader.status == ReaderStatus.Connecting -> MaterialTheme.colorScheme.onSurfaceVariant
                    waitingForInput -> MaterialTheme.colorScheme.onSecondaryContainer
                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                }
                val visibleReaderBlocks = searchVisibleBlocks
                var expandedReaderBlocks by remember(connection) { mutableStateOf(emptySet<String>()) }
                val findFrame = FindFrame(
                    searchHits,
                    searchHits.getOrNull(if (searchHits.isEmpty()) -1 else searchIndex.coerceIn(0, searchHits.lastIndex)),
                )
                LaunchedEffect(searchOpen, searchIndex, searchQuery, searchHits) {
                    if (!searchOpen) return@LaunchedEffect
                    val hit = searchHits.getOrNull(if (searchHits.isEmpty()) -1 else searchIndex.coerceIn(0, searchHits.lastIndex)) ?: return@LaunchedEffect
                    val key = searchPieces.getOrNull(hit.message)?.expandKey ?: return@LaunchedEffect
                    if (key !in expandedReaderBlocks) expandedReaderBlocks = expandedReaderBlocks + key
                }
                val transcriptFontSize = chatFontSize((14f * transcriptZoom).sp, transcriptZoom)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, chromeShape(RoundedCornerShape(10.dp)))
                        .padding(6.dp)
                        .transformable(state = transcriptTransform, canPan = { false }),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AgentBadge(session.agent)
                        Text(
                            when {
                                technicalMode -> "Terminal detail"
                                transcript != null -> "Transcript chat · recent messages"
                                else -> "Clean chat"
                            },
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            Modifier
                                .background(connectionColor, chromeShape(RoundedCornerShape(percent = 50)))
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            if (reader.status == ReaderStatus.Connecting || failure != null || reader.sending) {
                                CircularProgressIndicator(
                                    Modifier.size(11.dp),
                                    strokeWidth = 1.5.dp,
                                    color = connectionTextColor,
                                )
                            } else {
                                Box(
                                    Modifier
                                        .size(7.dp)
                                        .background(connectionTextColor, CircleShape),
                                )
                            }
                            Text(
                                connectionLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = connectionTextColor,
                                maxLines = 1,
                            )
                        }
                    }
                    if (working) WorkingDots()
                    if (reader.modelPickerOptions.isNotEmpty()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            ),
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    "Choose model or effort",
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text(
                                    "Select an option from the active agent picker.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                reader.modelPickerOptions.forEach { option ->
                                    KitSecondaryButton(
                                        text = option.label + if (option.current) " · current" else "",
                                        onClick = {
                                            if (connection.selectModelPickerOption(option.index)) {
                                                onSessionInteraction()
                                                onSessionInput()
                                            }
                                        },
                                        enabled = !reader.sending,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                    val batchStart = transcript?.let { messages -> lastBatchStart(messages.map { it.role }) }
                    val batchLabel = batchStart?.let { start -> batchTimeLabel(transcript?.getOrNull(start)?.timestamp, System.currentTimeMillis()) }
                    transcript?.forEachIndexed { index, message ->
                        val isUser = message.role == "user"
                        val bodyColor = chatTextColor(sunlightMode, isUser)
                        val (hits, active) = findFrame.next()
                        key(connection, message.role, message.timestamp, message.text) {
                            if (unreadMessageKey == MessageIdentity.unread(message.role, message.timestamp, message.text)) Text("New", color = MaterialTheme.colorScheme.primary)
                            if (index == batchStart && batchLabel != null) BatchTimeLine(batchLabel, sunlightMode)
                            ReplyableBubble(
                                isUser = isUser,
                                sunlight = sunlightMode,
                                text = message.text,
                                onReply = { chooseReply(it, isUser) },
                                gate = replyGate,
                                sessionName = session.displayName,
                                onMarkUnread = { onMarkUnreadFrom(MessageIdentity.unread(message.role, message.timestamp, message.text)) },
                                modifier = Modifier.findPin(active != null),
                            ) {
                                if (isUser) {
                                    ChatLinkText(message.text) { line, start ->
                                        SkillMessageText(
                                            text = line,
                                            skills = pillSkills,
                                            color = bodyColor,
                                            fontSize = transcriptFontSize,
                                            lineHeight = chatLineHeight((transcriptFontSize.value * 1.5f).sp, transcriptZoom),
                                            sunlight = sunlightMode,
                                            linkColor = chatLinkColor(sunlightMode),
                                            matchBase = start,
                                            matchHits = hits,
                                            activeHit = active,
                                            mentionChats = mentionChats,
                                            onSessionLink = onOpenMentionedSession,
                                        )
                                    }
                                } else {
                                    MarkdownText(
                                        text = message.text,
                                        fontSize = transcriptFontSize,
                                        color = bodyColor,
                                        linkColor = chatLinkColor(sunlightMode),
                                        imagePreviews = true,
                                        matchHits = hits,
                                        activeHit = active,
                                        mentionChats = mentionChats,
                                        onSessionLink = onOpenMentionedSession,
                                        skills = pillSkills,
                                    )
                                }
                            }
                        }
                    }
                    if (transcript?.isEmpty() ?: visibleReaderBlocks.isEmpty()) {
                        Text(
                            "No recent output",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = transcriptFontSize,
                        )
                    }
                    visibleReaderBlocks.forEachIndexed { index, block ->
                        val blockKey = readerBlockKey(block)
                        when (block.kind) {
                            TmuxText.ReaderBlockKind.PROSE -> {
                                if (index > 0 && visibleReaderBlocks[index - 1].kind == TmuxText.ReaderBlockKind.PROSE) {
                                    return@forEachIndexed
                                }
                                val run = visibleReaderBlocks.drop(index)
                                    .takeWhile { it.kind == TmuxText.ReaderBlockKind.PROSE }
                                val text = run.joinToString("\n\n") { it.text }
                                val marked = run.map { part ->
                                    val (hits, active) = findFrame.next()
                                    Triple(part, hits, active)
                                }
                                key(connection, blockKey) {
                                    if (unreadMessageKey == MessageIdentity.unread(blockKey)) Text("New", color = MaterialTheme.colorScheme.primary)
                                    ReplyableBubble(
                                        isUser = false,
                                        sunlight = sunlightMode,
                                        text = text,
                                        onReply = { chooseReply(it, false) },
                                        gate = replyGate,
                                        sessionName = session.displayName,
                                        onMarkUnread = { onMarkUnreadFrom(MessageIdentity.unread(blockKey)) },
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            marked.forEach { (part, hits, active) ->
                                                ChatLinkText(part.text) { line, start ->
                                                    Text(
                                                        terminalLinks(line, sunlightMode, linkColor = chatLinkColor(sunlightMode)).marking(start, hits, active, kit()),
                                                        fontFamily = chatFontFamily(),
                                                        fontSize = transcriptFontSize,
                                                        lineHeight = chatLineHeight((transcriptFontSize.value * 1.5f).sp, transcriptZoom),
                                                        color = chatTextColor(sunlightMode),
                                                        modifier = Modifier.findPin(active != null),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            TmuxText.ReaderBlockKind.USER_PROMPT -> {
                                val (hits, active) = findFrame.next()
                                key(connection, blockKey) {
                                if (unreadMessageKey == MessageIdentity.unread(blockKey)) Text("New", color = MaterialTheme.colorScheme.primary)
                                ReplyableBubble(
                                    isUser = true,
                                    sunlight = sunlightMode,
                                    text = block.text,
                                    onReply = { chooseReply(it, true) },
                                    gate = replyGate,
                                    sessionName = session.displayName,
                                    onMarkUnread = { onMarkUnreadFrom(MessageIdentity.unread(blockKey)) },
                                    modifier = Modifier.findPin(active != null),
                                ) {
                                    ChatLinkText(block.text) { line, start ->
                                        SkillMessageText(
                                            text = line,
                                            skills = pillSkills,
                                            color = chatTextColor(sunlightMode),
                                            fontSize = transcriptFontSize,
                                            lineHeight = chatLineHeight((transcriptFontSize.value * 1.5f).sp, transcriptZoom),
                                            sunlight = sunlightMode,
                                            linkColor = chatLinkColor(sunlightMode),
                                            matchBase = start,
                                            matchHits = hits,
                                            activeHit = active,
                                            mentionChats = mentionChats,
                                            onSessionLink = onOpenMentionedSession,
                                        )
                                    }
                                }
                                }
                            }
                            TmuxText.ReaderBlockKind.CODE,
                            TmuxText.ReaderBlockKind.PROGRESS -> {
                                val (hits, active) = findFrame.next()
                                ReaderCollapsibleBlock(
                                    block = block,
                                    expanded = blockKey in expandedReaderBlocks || active != null,
                                    fontScale = transcriptZoom,
                                    sunlightMode = sunlightMode,
                                    findHits = hits,
                                    activeHit = active,
                                    onToggle = {
                                        expandedReaderBlocks = if (blockKey in expandedReaderBlocks) {
                                            expandedReaderBlocks - blockKey
                                        } else {
                                            expandedReaderBlocks + blockKey
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (!pageOpen && !computerOpen) ComposerPickerOverlay(
                picker = composerPicker,
                skills = pickerSkills,
                skillsLoading = reader.skillsLoading,
                skillsError = reader.skillsError,
                includeBuiltinSkills = !session.isMultibot,
                slashSkillUsage = slashSkillUsage,
                shown = !dictationActive,
                reloadKey = connection,
                onReloadSkills = reloadSkills,
                onSkill = { skill ->
                    val field = promptField.value
                    val inserted = NativeSkills.insert(field.text, skill, field.selection.start)
                    onSlashSkillsUsed(listOf(skill.name))
                    promptField.value = TextFieldValue(inserted.text, selection = TextRange(inserted.cursor.coerceIn(0, inserted.text.length)))
                    promptFocusRequester.requestFocus()
                },
                onMention = { query, chat ->
                    val field = promptField.value
                    val (value, cursor) = ChatMention.pick(field.text, query, field.selection.start, chat)
                    promptField.value = TextFieldValue(value, selection = TextRange(cursor))
                    mentionPicks = mentionPicks + chat
                    promptFocusRequester.requestFocus()
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(
                    start = ReaderScreenPadding,
                    end = ReaderScreenPadding,
                    bottom = padding.calculateBottomPadding() + ReaderControlSpacing,
                ),
            )
        }
    }
}
}

@Composable
private fun ReaderCollapsibleBlock(
    block: TmuxText.ReaderBlock,
    expanded: Boolean,
    fontScale: Float,
    sunlightMode: Boolean,
    onToggle: () -> Unit,
    findHits: List<ChatFind.Hit> = emptyList(),
    activeHit: ChatFind.Hit? = null,
) {
    val isCode = block.kind == TmuxText.ReaderBlockKind.CODE
    val lineCount = block.text.lineSequence().count()
    val preview = block.text.lineSequence().firstOrNull().orEmpty().trim()
    val metadata = listOfNotNull(
        if (isCode) "Code" else "Activity",
        block.language,
        block.filePath,
        "$lineCount lines",
    ).joinToString(" · ")
    Card(
        modifier = Modifier.fillMaxWidth().findPin(activeHit != null),
        shape = chatShape(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(Modifier.fillMaxWidth()) {
            KitListRow(
                label = if (isCode) {
                    if (expanded) "Hide code" else "Show code"
                } else {
                    if (expanded) "Hide activity" else "Show activity"
                },
                onClick = onToggle,
                trailing = { Text(if (expanded) "▲" else "▼", color = Kit.Text) },
            )
            Text("$metadata · $preview", modifier = Modifier.padding(horizontal = Kit.SideChange), maxLines = 1, overflow = TextOverflow.Ellipsis, style = Kit.Hint, color = Kit.TextMuted)
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                SelectionContainer {
                    if (isCode) {
                        Text(
                            syntaxHighlightCode(block).marking(0, findHits, activeHit, kit()),
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            fontFamily = ReaderFontFamily,
                            fontSize = (10f * fontScale).sp,
                            lineHeight = (1.35f * 10f * fontScale).sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    } else {
                        Text(
                            terminalLinks(block.text, sunlightMode).marking(0, findHits, activeHit, kit()),
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            fontFamily = FontFamily.Default,
                            fontSize = chatFontSize((12f * fontScale).sp, fontScale),
                            lineHeight = chatLineHeight((1.45f * 12f * fontScale).sp, fontScale),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

private data class FallbackPiece(val text: String, val expandKey: String?)

private class FindFrame(val hits: List<ChatFind.Hit>, val active: ChatFind.Hit?) {
    private var index = 0
    fun next(): Pair<List<ChatFind.Hit>, ChatFind.Hit?> {
        val mine = hits.filter { it.message == index }
        val current = active?.takeIf { it.message == index }
        index++
        return mine to current
    }
}

private fun fallbackFindPieces(
    transcript: List<TranscriptMessage>?,
    blocks: List<TmuxText.ReaderBlock>,
): List<FallbackPiece> {
    val pieces = ArrayList<FallbackPiece>()
    transcript?.forEach { message ->
        pieces += FallbackPiece(ChatFind.display(message.role, message.text), null)
    }
    var index = 0
    while (index < blocks.size) {
        val block = blocks[index]
        when (block.kind) {
            TmuxText.ReaderBlockKind.PROSE -> {
                if (index == 0 || blocks[index - 1].kind != TmuxText.ReaderBlockKind.PROSE) {
                    blocks.drop(index).takeWhile { it.kind == TmuxText.ReaderBlockKind.PROSE }.forEach { part ->
                        pieces += FallbackPiece(ChatMention.visible(part.text), null)
                    }
                }
                index++
            }
            TmuxText.ReaderBlockKind.USER_PROMPT -> {
                pieces += FallbackPiece(ChatMention.visible(block.text), null)
                index++
            }
            else -> {
                pieces += FallbackPiece(block.text, readerBlockKey(block))
                index++
            }
        }
    }
    return pieces
}

private fun readerBlockKey(block: TmuxText.ReaderBlock): String = listOf(
    block.kind.name,
    block.language.orEmpty(),
    block.filePath.orEmpty(),
    block.text,
).joinToString("\u0000")

private const val MAX_IMAGE_SELECTION = 8

private fun syntaxHighlightCode(block: TmuxText.ReaderBlock): AnnotatedString = buildAnnotatedString {
    block.text.lineSequence().forEachIndexed { index, line ->
        val color = when {
            block.language == "diff" && line.startsWith("+") -> Color(0xFF86EFAC)
            block.language == "diff" && line.startsWith("-") -> Color(0xFFFCA5A5)
            block.language == "diff" && line.startsWith("@@") -> Color(0xFF93C5FD)
            else -> null
        }
        if (color != null) {
            withStyle(SpanStyle(color = color)) { append(line) }
        } else {
            appendHighlightedCodeLine(line)
        }
        if (index < block.text.lineSequence().count() - 1) append('\n')
    }
}

private fun AnnotatedString.Builder.appendHighlightedCodeLine(line: String) {
    val tokenPattern = Regex("\\b(fun|class|interface|object|val|var|const|return|if|else|for|while|import|package|true|false|null)\\b")
    var cursor = 0
    tokenPattern.findAll(line).forEach { match ->
        append(line.substring(cursor, match.range.first))
        withStyle(SpanStyle(color = Color(0xFF93C5FD), fontWeight = FontWeight.SemiBold)) {
            append(match.value)
        }
        cursor = match.range.last + 1
    }
    append(line.substring(cursor))
}

@Composable
private fun UpdateScreen(
    state: UpdateState,
    onCheck: () -> Unit,
    onInstall: (UpdateRelease) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("App updates", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Installed: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        when (state) {
            UpdateState.Idle -> Text("Updates have not been checked yet.")
            UpdateState.Checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Text("Checking GitHub Releases…")
            }
            is UpdateState.Current -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("You have the latest version.", color = MaterialTheme.colorScheme.secondary)
                ChangelogNotes(state.notes)
            }
            is UpdateState.Available -> UpdateAvailableCard(state.release) { onInstall(state.release) }
            is UpdateState.PermissionRequired -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Allow app installs to update to v${state.release.versionName}.")
                Text(
                    "Android must let Multi Bot install updates before it can finish.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                KitPrimaryButton("Open settings", onClick = onOpenSettings)
            }
            is UpdateState.Downloading -> {
                Text("Downloading v${state.release.versionName}…")
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                Text("${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            }
            is UpdateState.Installing -> Text("APK verified. Installing v${state.release.versionName}…", color = MaterialTheme.colorScheme.secondary)
            is UpdateState.Failed -> {
                InlineError(state.message)
                state.release?.let { release -> KitPrimaryButton("Try update again", onClick = { onInstall(release) }) }
            }
        }
        KitSecondaryButton("Check now", onClick = onCheck, enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading && state !is UpdateState.Installing)
        val history = when (state) {
            UpdateState.Idle, UpdateState.Checking -> emptyList()
            is UpdateState.Current -> state.history
            is UpdateState.Available -> state.release.history
            is UpdateState.PermissionRequired -> state.release.history
            is UpdateState.Downloading -> state.release.history
            is UpdateState.Installing -> state.release.history
            is UpdateState.Failed -> state.release?.history.orEmpty()
        }
        if (history.isNotEmpty()) {
            HorizontalDivider()
            Text("Release history", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            history.forEach { entry ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        listOfNotNull("v${entry.versionName}", entry.date.ifBlank { null })
                            .joinToString(" · "),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    entry.notes.lineSequence().map(String::trim).filter(String::isNotBlank)
                        .forEach { line ->
                            NoteLine(
                                line,
                                MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                }
            }
        }
        HorizontalDivider()
        Text(
            "The app downloads only the fixed android-latest release, verifies SHA-256, package name, version, and the installed signing certificate, then asks Android to update itself. Android may still require a final system confirmation.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun android.content.Context.findLifecycle(): androidx.lifecycle.LifecycleOwner? {
    var context: android.content.Context? = this
    while (context != null) {
        if (context is androidx.lifecycle.LifecycleOwner) return context
        context = (context as? android.content.ContextWrapper)?.baseContext
    }
    return null
}

private fun pinnablePage(value: String): Boolean =
    value.length in 8..2048 && (value.startsWith("https://") || value.startsWith("http://")) &&
        value.none { it.isWhitespace() || it.code < 32 }

private fun pinnedPageLabel(value: String): String =
    value.substringAfter("://").removePrefix("www.").let { if (it.length <= 48) it else it.take(45) + "…" }

private fun openPage(context: android.content.Context, value: String) {
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(value))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        android.widget.Toast.makeText(context, "No app can open that page", android.widget.Toast.LENGTH_SHORT).show()
    }
}

private val noteLink = Regex("(https?://\\S+)|\\b(IGSH-\\d+)\\b")

private fun ticketUrl(number: String) = "https://app.hypertask.ai/detail/project-2060/$number"

@Composable
private fun NoteLine(line: String, style: TextStyle, color: Color = Color.Unspecified) {
    val linkColor = Kit.AccentUnread
    val annotated = remember(line, linkColor) {
        buildAnnotatedString {
            var last = 0
            noteLink.findAll(line).forEach { match ->
                append(line.substring(last, match.range.first))
                val url = match.groupValues[1].ifBlank { ticketUrl(match.groupValues[2].removePrefix("IGSH-")) }
                withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) {
                    append(match.value)
                }
                last = match.range.last + 1
            }
            append(line.substring(last))
        }
    }
    Text(annotated, style = style, color = color)
}

@Composable
private fun ChangelogNotes(notes: String) {
    if (notes.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("What's new", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        notes.lineSequence().map(String::trim).filter(String::isNotBlank).forEach { line ->
            NoteLine(line, MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun UpdateAvailableCard(release: UpdateRelease, onInstall: () -> Unit) {
    val changes = remember(release.notes) { ReleaseNoteLines.changes(release.notes) }
    val preview = remember(release.notes) { ReleaseNoteLines.preview(release.notes) }
    var expanded by remember(release.versionName) { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("v${release.versionName} available", fontWeight = FontWeight.Bold)
            if (changes.isNotEmpty()) {
                Text("What's new", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                (if (expanded) changes else preview).forEach { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall)
                }
                KitSecondaryButton(if (expanded) "Show less" else "See all", onClick = { expanded = !expanded })
            }
            Text("${release.sizeBytes / 1024 / 1024} MB", style = MaterialTheme.typography.labelMedium)
            KitPrimaryButton("Download and update", onClick = onInstall)
        }
    }
}

private fun imeRunning(manager: InputMethodManager?): Boolean {
    val running = manager ?: return false
    return runCatching { running.isAcceptingText }.getOrDefault(false)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TerminalTopBar(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    onReleaseNotes: () -> Unit,
    onOpenHistory: () -> Unit,
    onLiveView: () -> Unit,
    onShowKeyboard: () -> Unit,
    onDictate: () -> Unit = {},
    dictating: Boolean = false,
    historyAvailable: Boolean = true,
) {
    TopAppBar(
        modifier = Modifier
            .statusBarsPadding()
            .pointerInput(onBack) { detectTapGestures(onDoubleTap = { onBack() }) },
        title = {
            Column {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            VersionLabel(onClick = onReleaseNotes)
            if (historyAvailable) {
                KitRoundButton(onClick = onOpenHistory, icon = Icons.Default.KeyboardArrowUp, description = "Open shell history", modifier = Modifier.minimumInteractiveComponentSize())
                KitRoundButton(onClick = onLiveView, icon = Icons.Default.KeyboardArrowDown, description = "Back to the live view", modifier = Modifier.minimumInteractiveComponentSize())
            }
            KitRoundButton(onClick = onDictate, icon = if (dictating) Icons.Default.Mic else Icons.Default.MicNone, description = if (dictating) "Stop dictation" else "Dictate into the shell", modifier = Modifier.minimumInteractiveComponentSize())
            KitRoundButton(onClick = onShowKeyboard, icon = Icons.Default.Keyboard, description = "Show keyboard", modifier = Modifier.minimumInteractiveComponentSize())
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TerminalScreen(
    connection: TerminalConnection,
    title: String,
    dictation: DeepgramDictation,
    dictationKey: String,
    savedFontSize: Float?,
    onFontSizeChange: (Float) -> Unit,
    onBack: () -> Unit,
    onSessionInput: () -> Unit,
    onReleaseNotes: () -> Unit,
) {
    val status by connection.status.collectAsState()
    val currentOnSessionInput by rememberUpdatedState(onSessionInput)
    val inputTracker = remember(connection) { TerminalInputTracker { currentOnSessionInput() } }
    val context = LocalContext.current
    val density = LocalDensity.current
    val terminalTypeface = remember(context) {
        ResourcesCompat.getFont(context, R.font.ibm_plex_mono_regular) ?: Typeface.MONOSPACE
    }
    val fontSize = savedFontSize?.sp ?: defaultShellFontSize(MaterialTheme.typography.bodyMedium.fontSize)
    var historyVisible by remember(connection) { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hostView = LocalView.current
    val ime = remember(hostView) { hostView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager }
    val imeScope = rememberCoroutineScope()
    val openKeyboard: () -> Unit = {
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
        imeScope.launch {
            withFrameNanos { }
            ime?.showSoftInput(hostView, InputMethodManager.SHOW_IMPLICIT)
            delay(120)
            if (!imeRunning(ime)) ime?.showSoftInput(hostView, InputMethodManager.SHOW_FORCED)
        }
    }
    val sharedDictation by dictation.state.collectAsState()
    val dictationState = sharedDictation.takeIf { it.sessionKey == dictationKey } ?: DictationState(configured = sharedDictation.configured)
    val dictating = dictationState.status in setOf(DictationStatus.CONNECTING, DictationStatus.LISTENING, DictationStatus.FINISHING)
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) dictation.start(dictationKey) }
    val toggleDictation = {
        if (dictating) {
            dictation.stop()
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            dictation.start(dictationKey)
        } else {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(dictationState.status) {
        if (dictationState.status == DictationStatus.IDLE && dictationState.sessionKey == dictationKey) {
            val spoken = dictationState.transcript.trim()
            if (spoken.isNotBlank()) {
                connection.paste(spoken)
                currentOnSessionInput()
            }
        }
    }
    DisposableEffect(connection) { onDispose { if (dictation.state.value.sessionKey == dictationKey) dictation.discard() } }
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TerminalTopBar(
                title = title,
                subtitle = "${if (connection.attachesTmux) connection.tmuxSessionName else "CLI"} · ${statusLabel(status)}",
                onBack = onBack,
                onReleaseNotes = onReleaseNotes,
                onOpenHistory = { historyVisible = true },
                onLiveView = { historyVisible = false },
                onShowKeyboard = openKeyboard,
                onDictate = toggleDictation,
                dictating = dictating,
                historyAvailable = connection.attachesTmux,
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().background(Kit.Page).navigationBarsPadding().imePadding()
                    .horizontalScroll(rememberScrollState())
                    .padding(Kit.ControlGap),
                horizontalArrangement = Arrangement.spacedBy(Kit.ControlGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TerminalKeys.Key.entries.forEach { key ->
                    if (key == TerminalKeys.Key.Up) {
                        listOf("Ctrl", "Alt").forEach { label ->
                            val active = if (label == "Ctrl") inputTracker.isCtrlActive() else inputTracker.isAltActive()
                            val toggle = if (label == "Ctrl") inputTracker::toggleCtrl else inputTracker::toggleAlt
                            KitSegmented(
                                options = listOf(true to label),
                                selected = active,
                                onSelect = { toggle() },
                                modifier = Modifier.width(Kit.ControlHeight + Kit.SideChange * 2)
                                    .clearAndSetSemantics {
                                        contentDescription = "$label key"
                                        selected = active
                                        role = Role.Button
                                        onClick { toggle(); true }
                                    },
                            )
                        }
                    }
                    KitSecondaryButton(
                        text = key.label,
                        onClick = {
                            historyVisible = false
                            connection.sendRaw(key.bytes())
                            inputTracker.clearTransients()
                        },
                        modifier = Modifier.semantics { contentDescription = "${key.label} key" },
                    )
                }
            }
        },
    ) { padding ->
        BoxWithConstraints(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .fillMaxSize()
                .imePadding()
                .background(TerminalBackground)
                .clipToBounds()
                .pointerInput(onBack) { detectPassiveDoubleTap(onBack) },
        ) {
            val shellMetrics = remember(fontSize, terminalTypeface, density) {
                val paint = Paint().apply {
                    typeface = terminalTypeface
                    textSize = with(density) { fontSize.toPx() }
                }
                val lineHeight = (paint.fontMetrics.descent - paint.fontMetrics.ascent).coerceAtLeast(1f)
                paint.measureText("M").coerceAtLeast(1f) to lineHeight
            }
            val grid = shellGrid(
                widthPx = with(density) { maxWidth.toPx() },
                heightPx = with(density) { maxHeight.toPx() },
                charWidthPx = shellMetrics.first,
                lineHeightPx = shellMetrics.second,
            )
            ShellContent(
                historyVisible = historyVisible,
                onOpenHistory = { historyVisible = true },
                onJumpToLive = { historyVisible = false },
                loadHistory = connection::history,
                fontSize = fontSize,
                onFontSizeChange = onFontSizeChange,
                contentWidth = maxWidth,
                onLiveTap = openKeyboard,
                historyAvailable = connection.attachesTmux,
            ) { liveModifier ->
                Terminal(
                    terminalEmulator = connection.emulator,
                    modifier = liveModifier.fillMaxSize(),
                    initialFontSize = fontSize,
                    minFontSize = fontSize,
                    maxFontSize = fontSize,
                    forcedSize = grid.rows to grid.columns,
                    focusRequester = focusRequester,
                    onTerminalTap = openKeyboard,
                    typeface = terminalTypeface,
                    backgroundColor = TerminalBackground,
                    foregroundColor = TerminalForeground,
                    keyboardEnabled = true,
                    showSoftKeyboard = true,
                    modifierManager = inputTracker,
                    onPasteRequest = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.let { text ->
                            if (text.isNotEmpty()) onSessionInput()
                            connection.paste(text)
                        }
                    },
                )
            }
            if (status is TerminalStatus.Connecting) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
            if (status is TerminalStatus.Failed) {
                Card(Modifier.align(Alignment.Center).padding(24.dp)) {
                    Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text((status as TerminalStatus.Failed).message, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(title: String, body: String, action: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Default.Computer, null, Modifier.size(52.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        KitPrimaryButton("Host mapping", onClick = action)
    }
}

@Composable
private fun InlineError(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun DismissibleError(
    message: String,
    onDismiss: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .kitSurface(Kit.CardShape, Kit.Surface)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.labelSmall,
            color = Kit.Danger,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        KitRoundButton(onClick = onDismiss, modifier = Modifier.size(28.dp), icon = Icons.Default.Close, description = "Dismiss error")
    }
}

@Composable
private fun CachedSessionsNotice(
    hostLabels: List<String>,
    onRetry: () -> Unit,
    retryEnabled: Boolean,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val message = when {
            hostLabels.size == 1 -> "Cached · ${hostLabels.first()} unreachable"
            hostLabels.isEmpty() -> "Cached · your VPS is unreachable"
            else -> "Cached · ${hostLabels.joinToString(", ")} unreachable"
        }
        Text(
            message,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        KitRoundButton(onClick = onRetry, enabled = retryEnabled, modifier = Modifier.size(28.dp), icon = Icons.Default.Refresh, description = "Retry connection")
    }
}

private fun tomorrowMorningEpochSeconds(): Long = ZonedDateTime.now()
    .plusDays(1)
    .withHour(8)
    .withMinute(0)
    .withSecond(0)
    .withNano(0)
    .toEpochSecond()

internal fun Modifier.horizontalSwipe(
    onSwipe: (Int) -> Unit,
    eventPass: PointerEventPass = PointerEventPass.Initial,
    suppressRight: () -> Boolean = { false },
) = pointerInput(eventPass, suppressRight) {
    val threshold = 72.dp.toPx()
    awaitPointerEventScope {
        while (true) {
            val first = awaitPointerEvent(eventPass).changes.firstOrNull { it.pressed }
                ?: continue
            var totalX = 0f
            var totalY = 0f
            var lastPosition = first.position
            var claimed = false
            while (true) {
                val event = awaitPointerEvent(eventPass)
                val change = event.changes.firstOrNull { it.id == first.id } ?: break
                if (!change.pressed) break
                val positionDelta = change.position - lastPosition
                lastPosition = change.position
                totalX += positionDelta.x
                totalY += positionDelta.y
                if (!claimed && !change.isConsumed &&
                    kotlin.math.abs(totalX) > threshold &&
                    kotlin.math.abs(totalX) > kotlin.math.abs(totalY) * 2 &&
                    (totalX < 0 || !suppressRight())
                ) {
                    claimed = true
                    onSwipe(if (totalX < 0) 1 else -1)
                }
                if (claimed) change.consume()
            }
        }
    }
}


private fun joinRemotePath(parent: String, name: String): String = when {
    parent.isBlank() || parent == "/" -> "/$name"
    else -> "${parent.trimEnd('/')}/$name"
}

private fun parentRemotePath(path: String): String {
    val trimmed = path.trimEnd('/')
    if (trimmed.isBlank() || trimmed == "/") return "/"
    return trimmed.substringBeforeLast('/', "").ifBlank { "/" }
}
private const val DOUBLE_TAP_TIMEOUT_MS = 320L
private const val UPDATE_POLL_INTERVAL_MS = 5 * 60 * 1000L
private const val INBOX_REORDER_INTERVAL_MS = 30_000L
private const val DRAFT_SAVE_DEBOUNCE_MS = 600L
private const val DONE_UNDO_TAB_MS = 3_500L

private fun statusLabel(status: TerminalStatus): String = when (status) {
    TerminalStatus.Connecting -> "Connecting…"
    TerminalStatus.Connected -> "SSH · tmux attached"
    TerminalStatus.Closed -> "Closed"
    is TerminalStatus.Failed -> "Connection failed"
}

private fun Context.readSmallFile(uri: Uri, maxBytes: Int): ByteArray {
    val input = contentResolver.openInputStream(uri) ?: error("Could not open selected key")
    return input.use {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            require(output.size() + count <= maxBytes) { "Selected key is too large" }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }
}

internal fun terminalLinks(
    value: String,
    sunlight: Boolean,
    onDark: Boolean = false,
    linkColor: Color = if (onDark) LinkOnDark else terminalBlue(sunlight),
): AnnotatedString {
    val builder = AnnotatedString.Builder(value)
    value.lineSequence().fold(0) { offset, line ->
        val trimmed = line.trimStart()
        val color = when {
            TERMINAL_ERROR.containsMatchIn(trimmed) -> terminalRed(sunlight)
            TERMINAL_WARNING.containsMatchIn(trimmed) -> terminalYellow(sunlight)
            TERMINAL_SUCCESS.containsMatchIn(trimmed) -> terminalGreen(sunlight)
            TERMINAL_PROMPT.containsMatchIn(trimmed) -> if (onDark) LinkOnDark else terminalBlue(sunlight)
            else -> null
        }
        if (color != null && line.isNotEmpty()) {
            builder.addStyle(SpanStyle(color = color), offset, offset + line.length)
        }
        offset + line.length + 1
    }
    TERMINAL_URL.findAll(value).forEach { match ->
        val url = match.value.trimEnd('.', ',', ';', ':', '!', '?')
        if (url.isNotEmpty()) {
            builder.addLink(
                LinkAnnotation.Url(
                    url,
                    TextLinkStyles(
                        style = SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline,
                        ),
                    ),
                ),
                match.range.first,
                match.range.first + url.length,
            )
        }
    }
    return builder.toAnnotatedString()
}

private val TERMINAL_URL = Regex("https?://[^\\s<>()\\[\\]{}]+")
private val TERMINAL_ERROR = Regex("(?i)(^|\\b)(error|failed|failure|fatal|exception|denied)(\\b|:)")
private val TERMINAL_WARNING = Regex("(?i)(^|\\b)(warning|warn)(\\b|:)")
private val TERMINAL_SUCCESS = Regex("(?i)(^|\\b)(success|successful|passed|complete|completed)(\\b|:)")
private val TERMINAL_PROMPT = Regex("^[>$❯›#]")

private suspend fun PointerInputScope.detectPassiveDoubleTap(onDoubleTap: () -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        waitForUpOrCancellation() ?: return@awaitEachGesture
        withTimeoutOrNull(DOUBLE_TAP_TIMEOUT_MS) {
            awaitFirstDown(requireUnconsumed = false)
        } ?: return@awaitEachGesture
        waitForUpOrCancellation() ?: return@awaitEachGesture
        onDoubleTap()
    }
}

private suspend fun PointerInputScope.detectEarlyDoubleTap(onDoubleTap: () -> Unit) {
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!awaitTapUp(first)) return@awaitEachGesture
        val second = withTimeoutOrNull(DOUBLE_TAP_TIMEOUT_MS) {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        } ?: return@awaitEachGesture
        if ((second.position - first.position).getDistance() > viewConfiguration.touchSlop * 4) return@awaitEachGesture
        if (awaitTapUp(second)) onDoubleTap()
    }
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.awaitTapUp(
    down: androidx.compose.ui.input.pointer.PointerInputChange,
): Boolean {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.changes.size > 1) return false
        val change = event.changes.firstOrNull { it.id == down.id } ?: return false
        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return false
        if (change.uptimeMillis - down.uptimeMillis > viewConfiguration.longPressTimeoutMillis) return false
        if (!change.pressed) return true
    }
}

internal data class ComposerPickerQuery(
    val skill: SlashToken? = null,
    val mention: MentionQuery? = null,
    val mentionOptions: List<MentionChat> = emptyList(),
) {
    val open: Boolean get() = skill != null || (mention != null && mentionOptions.isNotEmpty())
}

internal fun composerPickerQuery(field: TextFieldValue, skillsEnabled: Boolean, mentionChats: List<MentionChat>): ComposerPickerQuery {
    if (!field.selection.collapsed) return ComposerPickerQuery()
    val cursor = field.selection.start
    val skill = if (skillsEnabled) NativeSkills.token(field.text, cursor) else null
    if (skill != null) return ComposerPickerQuery(skill = skill)
    val mention = if (mentionChats.isNotEmpty()) ChatMention.query(field.text, cursor) else null
    return ComposerPickerQuery(mention = mention, mentionOptions = mention?.let { ChatMention.options(mentionChats, it.text) }.orEmpty())
}

@Composable
private fun ComposerPickerOverlay(
    picker: State<ComposerPickerQuery>,
    skills: List<NativeSkill>,
    skillsLoading: Boolean,
    skillsError: String?,
    includeBuiltinSkills: Boolean,
    slashSkillUsage: Map<String, SlashSkillUsage>,
    shown: Boolean,
    reloadKey: Any,
    onReloadSkills: () -> Unit,
    onSkill: (NativeSkill) -> Unit,
    onMention: (MentionQuery, MentionChat) -> Unit,
    modifier: Modifier = Modifier,
) {
    val query = picker.value
    val skill = query.skill
    val mention = query.mention
    LaunchedEffect(reloadKey, skill != null) {
        if (skill != null) onReloadSkills()
    }
    if (!shown || !query.open) return
    Box(modifier.fillMaxWidth().testTag("composer-picker")) {
        if (skill != null) {
            NativeSkillPicker(
                skills = NativeSkills.menu(skills, skill.text, skill.trigger, includeBuiltinSkills, slashSkillUsage),
                loading = skillsLoading,
                error = skillsError,
                onRetry = onReloadSkills,
                onSelect = onSkill,
            )
        } else if (mention != null) {
            ChatMentionPicker(chats = query.mentionOptions, onSelect = { chat -> onMention(mention, chat) })
        }
    }
}

@Composable
private fun NativeSkillPicker(
    skills: List<NativeSkill>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit = {},
    onSelect: (NativeSkill) -> Unit,
) {
    ComposerList {
        if (skills.isEmpty()) {
            when {
                loading -> ComposerListNote("Loading session skills…")
                error != null -> ComposerListNote(error, onClick = onRetry)
                else -> ComposerListNote("No matching session skills")
            }
        } else {
            if (error != null) ComposerListNote(error, onClick = onRetry)
            else if (loading && skills.all { it in NativeSkills.appCommands || it.description == MultibotFork.DESCRIPTION }) ComposerListNote("Loading session skills…")
            skills.forEach { skill ->
                Column(
                    Modifier.fillMaxWidth().heightIn(min = Kit.RowHeight).clickable(role = Role.Button) { onSelect(skill) }
                        .padding(horizontal = Kit.SideChange, vertical = 8.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("${skill.trigger}${skill.name}", style = Kit.Body, color = Kit.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (skill.description.isNotBlank()) {
                        Text(skill.description, style = Kit.Hint, color = Kit.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MultibotOptionsPanel(
    agent: String,
    options: MultibotSessionOptions,
    harnesses: List<MultibotHarnessChoice>,
    workers: Int,
    onSelect: (MultibotSessionOptions) -> Unit,
    onAddImage: () -> Unit,
    onAddFile: () -> Unit,
    onSwitchAi: () -> Unit,
    onWorkers: () -> Unit,
    modifier: Modifier = Modifier,
    fullAccessDisabled: Boolean = false,
    hostPermission: String? = null,
    models: List<MultibotModelChoice> = emptyList(),
    sessionModel: String? = null,
    sessionEffort: String? = null,
    hostId: String = "",
    hostCliVersions: HostCliVersions = emptyMap(),
    onPasteImage: (() -> Unit)? = null,
) {
    val caps = MultibotOptions.capabilities(agent)
    val modelsList = remember(agent, harnesses, models) { MultibotOptions.modelChoices(agent, harnesses, models) }
    val activeModel = MultibotOptions.effectiveModel(agent, options, sessionModel, modelsList)
    val activeEffort = MultibotOptions.effectiveEffort(agent, options, sessionModel, sessionEffort, modelsList)
    val displayedModels = if (activeModel != null && modelsList.none { it.id.equals(activeModel, ignoreCase = true) }) {
        modelsList + MultibotOptions.ModelChoice(activeModel, activeModel)
    } else {
        modelsList
    }
    val permissionPills = MultibotOptions.composerPermissionChoices
    val effectivePermission = MultibotOptions.effectivePermission(options, fullAccessDisabled, hostPermission)
    Column(
        modifier.fillMaxWidth().kitSurface(Kit.CardShape).padding(horizontal = Kit.SideChange, vertical = Kit.ControlGap),
        verticalArrangement = Arrangement.spacedBy(Kit.ControlGap),
    ) {
        if (hostCliVersions[hostId]?.containsKey(agent) == true) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                KitSectionLabel(MultibotOptions.agentLabel(agent), Modifier.weight(1f))
                CliVersionBadge(agent, hostId, hostCliVersions)
            }
        }
        if (caps.model || modelsList.isNotEmpty()) {
            KitSectionLabel("Model")
            KitRowPills(Modifier.testTag("options-model-pills")) {
                displayedModels.forEach { model ->
                    KitOptionPill(
                        text = model.label,
                        selected = activeModel != null && activeModel.equals(model.id, ignoreCase = true),
                        onClick = { onSelect(MultibotOptions.toggleModel(options, model.id, activeModel)) },
                    )
                }
            }
        }
        if (caps.effort) {
            KitSectionLabel("Effort")
            KitRowPills(Modifier.testTag("options-effort-pills")) {
                MultibotOptions.effortChoices.forEach { choice ->
                    KitOptionPill(
                        text = choice.label,
                        selected = activeEffort == choice.value,
                        onClick = { onSelect(MultibotOptions.toggleEffort(options, choice.value)) },
                    )
                }
            }
        }
        if (caps.permission && permissionPills.isNotEmpty()) {
            KitSectionLabel("Permission")
            KitRowPills(Modifier.testTag("options-permission-pills")) {
                permissionPills.forEach { choice ->
                    KitOptionPill(
                        text = choice.label,
                        selected = effectivePermission == choice.value,
                        onClick = { onSelect(MultibotOptions.togglePermission(options, choice.value)) },
                        enabled = !(fullAccessDisabled && choice.value == MultibotOptions.FULL_ACCESS),
                    )
                }
            }
            if (fullAccessDisabled) {
                Text(
                    MultibotOptions.fullAccessDisabledHint(effectivePermission),
                    style = Kit.Hint,
                    color = Kit.TextMuted,
                    modifier = Modifier.testTag("options-permission-host-hint"),
                )
            }
        }
        if (onPasteImage != null) {
            KitOptionPill(text = "Paste image", selected = false, onClick = onPasteImage, modifier = Modifier.fillMaxWidth())
        }
        Row(
            Modifier.fillMaxWidth().testTag("options-quick-actions"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KitOptionPill(text = "Add image", selected = false, onClick = onAddImage, modifier = Modifier.weight(1f))
            KitOptionPill(text = "Add file", selected = false, onClick = onAddFile, modifier = Modifier.weight(1f))
            KitOptionPill(text = "Switch AI", selected = false, onClick = onSwitchAi, modifier = Modifier.weight(1f))
            if (workers > 0) {
                KitOptionPill(text = "Workers ($workers)", selected = false, onClick = onWorkers, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun QueuedPromptTray(
    prompts: List<MultibotQueuedPrompt>,
    onSendNow: (MultibotQueuedPrompt) -> Unit,
    onEdit: (MultibotQueuedPrompt) -> Unit,
    onDelete: (MultibotQueuedPrompt) -> Unit,
    modifier: Modifier = Modifier,
    selectedQueueId: String? = null,
) {
    if (prompts.isEmpty()) return
    KitQueuedTray(modifier.testTag("queued-tray")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Kit.SideChange),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Queued · ${prompts.size}",
                style = Kit.Hint.copy(fontWeight = FontWeight.Medium),
                color = Kit.TextSecondary,
                modifier = Modifier.weight(1f),
            )
        }
        prompts.forEach { prompt ->
            key(prompt.queueId) {
                val isSelected = prompt.queueId == selectedQueueId
                val highlight = if (isSelected) {
                    Modifier.background(Kit.SurfaceRaised, Kit.OptionShape)
                        .border(Kit.OutlineWidth, Kit.AccentQueued, Kit.OptionShape)
                } else {
                    Modifier
                }
                Row(
                    Modifier.fillMaxWidth()
                        .findPin(isSelected)
                        .padding(horizontal = Kit.SideChange / 2)
                        .then(highlight)
                        .padding(horizontal = Kit.SideChange / 2)
                        .testTag("queued-item")
                        .semantics { selected = isSelected },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        KitQueuedTag(Modifier.padding(top = 2.dp))
                        Text(
                            prompt.text.replace('\n', ' ').ifBlank { "Waiting for the message" },
                            style = Kit.Hint,
                            color = Kit.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    KitMiniButton(onClick = { onSendNow(prompt) }, icon = Icons.Default.ArrowUpward, description = "Send now")
                    KitMiniButton(onClick = { onEdit(prompt) }, icon = Icons.Outlined.Edit, description = "Edit queued message")
                    KitMiniButton(onClick = { onDelete(prompt) }, icon = Icons.Outlined.Delete, description = "Delete queued message", tint = Kit.Danger)
                }
            }
        }
    }
}

@Composable
internal fun ChatMentionPicker(
    chats: List<MentionChat>,
    onSelect: (MentionChat) -> Unit,
) {
    ComposerList {
        chats.forEach { chat ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = Kit.RowHeight).testTag("mention-row")
                    .clickable(role = Role.Button) { onSelect(chat) }
                    .padding(horizontal = Kit.SideChange),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                chat.faviconHash?.let { hash -> LocalRepoFavicons.current[hash] }?.let { path ->
                    RepoFaviconImage(path, 16.dp)
                }
                Text(chat.name, style = Kit.Body, color = Kit.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(chat.hostLabel.ifEmpty { "Bot" }, style = Kit.Hint, color = Kit.TextMuted)
            }
        }
    }
}

@Composable
private fun ComposerList(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().kitSurface(Kit.CardShape).heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
        content = content,
    )
}

@Composable
private fun ComposerListNote(text: String, onClick: (() -> Unit)? = null) {
    Text(
        text,
        style = Kit.Hint,
        color = Kit.TextMuted,
        modifier = Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = Kit.SideChange, vertical = 14.dp),
    )
}

@Composable
internal fun BatchTimeLine(label: String, sunlight: Boolean) {
    Text(
        label,
        modifier = Modifier.fillMaxWidth().testTag("batch-time").padding(vertical = ReaderMessageSpacing),
        textAlign = TextAlign.Center,
        fontSize = ReaderMetaTextSize,
        color = if (sunlight) MaterialTheme.colorScheme.onSurfaceVariant else ReaderHint,
    )
}
