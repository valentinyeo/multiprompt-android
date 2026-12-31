package dev.multiprompt.companion

import android.app.Application
import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import dev.multiprompt.companion.account.DWELL
import dev.multiprompt.companion.account.VisitDwell
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.reader.MultibotConnection
import dev.multiprompt.companion.reader.MultibotDirectory
import dev.multiprompt.companion.reader.MultibotDisconnected
import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.model.HostDraft
import dev.multiprompt.companion.model.PlanUsage
import dev.multiprompt.companion.network.NetworkReturnWatcher
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.LauncherFolderSignals
import dev.multiprompt.companion.model.LauncherScope
import dev.multiprompt.companion.model.launcherFolderSignals
import dev.multiprompt.companion.model.MultibotHarness
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.activeProactive
import dev.multiprompt.companion.model.proactiveNotice
import dev.multiprompt.companion.model.AgentHarness
import dev.multiprompt.companion.model.AgentKind
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.model.createdSession
import dev.multiprompt.companion.data.SessionLifecycle
import dev.multiprompt.companion.model.DissolvedSession
import dev.multiprompt.companion.model.RecentFolder
import dev.multiprompt.companion.model.RecentFolders
import dev.multiprompt.companion.model.ProjectDirs
import dev.multiprompt.companion.model.RemoteDirectory
import dev.multiprompt.companion.model.RefreshMerge
import dev.multiprompt.companion.model.SessionWake
import dev.multiprompt.companion.model.SlashSkillFrecency
import dev.multiprompt.companion.data.UnreadCount
import dev.multiprompt.companion.room.RoomHosts
import dev.multiprompt.companion.room.RoomLoadPolicy
import dev.multiprompt.companion.room.RoomLoadTrigger
import dev.multiprompt.companion.notify.ReplyNotificationPolicy
import dev.multiprompt.companion.notify.ReplyNotifier
import dev.multiprompt.companion.data.InboxOrder
import dev.multiprompt.companion.data.ReadStatePlan
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.data.SessionBucketFilter
import dev.multiprompt.companion.data.RetiredHosts
import dev.multiprompt.companion.data.SessionSearch
import dev.multiprompt.companion.data.SessionHistoryHit
import dev.multiprompt.companion.data.SessionHistorySearch
import dev.multiprompt.companion.data.WorkspaceStore
import dev.multiprompt.companion.data.VoiceModeStore
import dev.multiprompt.companion.voicecall.AndroidVoiceCallAudioRouter
import dev.multiprompt.companion.voicecall.VoiceAgentModel
import dev.multiprompt.companion.voicecall.VoiceCallController
import dev.multiprompt.companion.voicecall.VoiceCallImages
import dev.multiprompt.companion.voicecall.VoiceCallUiState
import dev.multiprompt.companion.voicecall.VoiceComposerImages
import dev.multiprompt.companion.voicecall.VoiceSpeed
import dev.multiprompt.companion.voicecall.VoiceTranscriptReceipts
import dev.multiprompt.companion.voicecall.VoiceTurnPace
import dev.multiprompt.companion.data.CrashReport
import dev.multiprompt.companion.model.Workspace
import dev.multiprompt.companion.dictation.DeepgramDictation
import dev.multiprompt.companion.reader.ChatHistory
import dev.multiprompt.companion.reader.ChatHistoryPrefetch
import dev.multiprompt.companion.reader.ChatHistoryProtocol
import dev.multiprompt.companion.reader.ChatUploadedFiles
import dev.multiprompt.companion.reader.UploadedRemoteFile
import dev.multiprompt.companion.reader.ChatMention
import dev.multiprompt.companion.reader.BridgeHostReconciler
import dev.multiprompt.companion.reader.HostBackendDetector
import dev.multiprompt.companion.reader.HostCliVersions
import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.model.ProjectCreate
import dev.multiprompt.companion.reader.MultibotFork
import dev.multiprompt.companion.reader.MultibotGitHubRepoSummary
import dev.multiprompt.companion.reader.MultibotHandoverContext
import dev.multiprompt.companion.reader.MultibotHarnessChoice
import dev.multiprompt.companion.reader.MultibotMentions
import dev.multiprompt.companion.reader.MultibotOptions
import dev.multiprompt.companion.reader.MultibotRestart
import dev.multiprompt.companion.reader.MultibotRewind
import dev.multiprompt.companion.reader.MultibotSearchHit
import dev.multiprompt.companion.reader.MultibotVoiceTurnImage
import dev.multiprompt.companion.reader.SECRET_STAGE_NOT_CONNECTED
import dev.multiprompt.companion.reader.SecretInput
import dev.multiprompt.companion.reader.SecretStageFailed
import dev.multiprompt.companion.reader.StagedSecretRef
import dev.multiprompt.companion.reader.ProviderQuotaSnapshot
import dev.multiprompt.companion.reader.hubVersionNotice
import dev.multiprompt.companion.reader.userMessage
import dev.multiprompt.companion.reader.ReaderStatus
import dev.multiprompt.companion.reader.RepoFaviconCache
import dev.multiprompt.companion.reader.RestartNewest
import dev.multiprompt.companion.reader.SessionReaderConnection
import dev.multiprompt.companion.reader.SwitchAi
import dev.multiprompt.companion.reader.toMultibotSummary
import dev.multiprompt.companion.auth.SyncAuthManager
import android.content.Intent
import android.widget.Toast
import dev.multiprompt.companion.account.AccountHosts
import dev.multiprompt.companion.account.BotPhotoCache
import dev.multiprompt.companion.account.AccountHostMap
import dev.multiprompt.companion.account.AccountLayout
import dev.multiprompt.companion.account.FREQUENT_SPLIT_ID
import dev.multiprompt.companion.account.PROACTIVE_SPLIT_SETTING
import dev.multiprompt.companion.account.PROACTIVE_WORKSPACE_ID
import dev.multiprompt.companion.account.VIEW_SPLIT_IDS
import dev.multiprompt.companion.account.frequentSessions
import dev.multiprompt.companion.account.UsedStampThrottle
import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.account.inboxSplitIds
import dev.multiprompt.companion.account.isFavoriteSession
import dev.multiprompt.companion.account.isHiddenAsMuted
import dev.multiprompt.companion.account.isHiddenFromInbox
import dev.multiprompt.companion.account.isInboxExcludedSession
import dev.multiprompt.companion.account.isMutedSession
import dev.multiprompt.companion.account.AccountLayoutStore
import dev.multiprompt.companion.account.AccountTab
import dev.multiprompt.companion.account.LocalHibernation
import dev.multiprompt.companion.account.MultibotFaviconStore
import dev.multiprompt.companion.account.MultibotLocalState
import dev.multiprompt.companion.account.MultibotSyncApply
import dev.multiprompt.companion.account.MultibotSyncClient
import dev.multiprompt.companion.account.MultibotSyncEngine
import dev.multiprompt.companion.account.MultibotSyncReads
import dev.multiprompt.companion.account.SyncFrequentActivity
import dev.multiprompt.companion.account.SyncInboxValue
import dev.multiprompt.companion.account.SyncApplied
import dev.multiprompt.companion.account.SyncLocalState
import dev.multiprompt.companion.account.MultibotSyncExport
import dev.multiprompt.companion.account.MultibotSyncStore
import dev.multiprompt.companion.account.SyncSnapshot
import dev.multiprompt.companion.account.mergeFrequentVisits
import dev.multiprompt.companion.account.MultibotSyncTokens
import dev.multiprompt.companion.account.SyncRun
import dev.multiprompt.companion.account.PendingLayout
import dev.multiprompt.companion.account.DeviceKeyEntry
import dev.multiprompt.companion.account.DeviceKeyStatus
import dev.multiprompt.companion.ui.PendingDevice
import dev.multiprompt.companion.ui.sshKeyFingerprint
import dev.multiprompt.companion.ui.roomSendError
import org.json.JSONObject
import dev.multiprompt.companion.ssh.PresentedHostKey
import dev.multiprompt.companion.ssh.SshProblem
import dev.multiprompt.companion.ssh.SshRepository
import dev.multiprompt.companion.ssh.TmuxText
import dev.multiprompt.companion.terminal.SessionCliResume
import dev.multiprompt.companion.terminal.TerminalConnection
import dev.multiprompt.companion.terminal.buildRemoteCliResumeCommand
import dev.multiprompt.companion.terminal.cliBusyNotice
import dev.multiprompt.companion.update.UpdateManager
import dev.multiprompt.companion.update.UpdateRelease
import dev.multiprompt.companion.upload.ScreencastUploader
import dev.multiprompt.companion.ui.AppTheme
import dev.multiprompt.companion.ui.isWorking
import dev.multiprompt.companion.ui.SessionGroups
import dev.multiprompt.companion.ui.SmartSection
import dev.multiprompt.companion.ui.SmartSectionsConfig
import dev.multiprompt.companion.ui.capturePinnedSmartSection
import dev.multiprompt.companion.ui.isSmartSectionCollapsed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.UUID

enum class AppSection { SESSIONS, UPDATE }

enum class SessionBucket { OPEN, WAITING, ARCHIVE, DISSOLVED }

data class AppUiState(
    val section: AppSection = AppSection.SESSIONS,
    val hosts: List<HostProfile> = emptyList(),
    val sessions: List<TmuxSession> = emptyList(),
    val hostErrors: Map<String, String> = emptyMap(),
    val cachedHostIds: Set<String> = emptySet(),
    val updatingHostIds: Set<String> = emptySet(),
    val pendingHostKeys: Map<String, PresentedHostKey> = emptyMap(),
    val refreshing: Boolean = false,
    val editorHost: HostProfile? = null,
    val editorVisible: Boolean = false,
    val editorError: String? = null,
    val terminal: TerminalConnection? = null,
    val terminalSession: TmuxSession? = null,
    val userSelectedSessionKey: String? = null,
    val reader: SessionReaderConnection? = null,
    val readerSession: TmuxSession? = null,
    val readerUnreadMessageKey: String? = null,
    val readerUnreadSince: Long? = null,
    val readerNotice: String? = null,
    val unreadSessionKeys: Set<String> = emptySet(),
    val unreadCounts: Map<String, Int> = emptyMap(),
    val repliedSessionKeys: Set<String> = emptySet(),
    val archivedSessionKeys: Set<String> = emptySet(),
    val syncedHibernatedSessionKeys: Set<String> = emptySet(),
    val sessionLifecycles: Map<String, SessionLifecycle> = emptyMap(),
    val reminderDueSessionKeys: Set<String> = emptySet(),
    val pinnedSessionKeys: List<String> = emptyList(),
    val allPinnedSessionKeys: List<String> = emptyList(),
    val sessionBucket: SessionBucket = SessionBucket.OPEN,
    val unreadOnly: Boolean = false,
    val dissolvedSessions: List<DissolvedSession> = emptyList(),
    val crashReport: CrashReport? = null,
    val signedIn: Boolean = false,
    val accountLayout: AccountLayout? = null,
    val botPhotoRevision: Long = 0,
    val sessionFavicons: Map<String, String> = emptyMap(),
    val repoFavicons: Map<String, String> = emptyMap(),
    val multibotCliVersions: HostCliVersions = emptyMap(),
    val accountSyncing: Boolean = false,
    val accountPending: Boolean = false,
    val accountError: String? = null,
    val accountHosts: Map<Int, HostProfile> = emptyMap(),
    val rooms: List<dev.multiprompt.companion.room.RoomEntry> = emptyList(),
    val roomId: String? = null,
    val roomHostId: String? = null,
    val roomEvents: List<dev.multiprompt.companion.room.RoomEvent> = emptyList(),
    val roomEventsNextAfter: Long = 0L,
    val roomEventsLoading: Boolean = false,
    val roomEventsExhausted: Boolean = false,
    val roomEventsError: String? = null,
    val roomSending: Boolean = false,
    val roomSent: Int = 0,
    val roomEditor: dev.multiprompt.companion.room.RoomEditorTarget? = null,
    val roomEditorError: String? = null,
    val roomEditorSaving: Boolean = false,
    val pendingDevice: PendingDevice? = null,
    val deviceApprovalBusy: Boolean = false,
    val deviceApprovalError: String? = null,
    val workspaces: List<Workspace> = emptyList(),
    val workspaceSplitIds: List<String?> = listOf(null),
    val archivedWorkspaceIds: Set<String> = emptySet(),
    val selectedWorkspaceId: String? = null,
    val workspaceSelectionInitialized: Boolean = false,
    val sessionWorkspaceIds: Map<String, String> = emptyMap(),
    val syncedWorkspaces: List<String> = emptyList(),
    val syncedSessionWorkspaces: Map<String, String> = emptyMap(),
    val exportedSessionWorkspaces: Map<String, String> = emptyMap(),
    val syncedFavoriteSessionKeys: Set<String> = emptySet(),
    val syncedUnfavoritedSessionKeys: Set<String> = emptySet(),
    val syncedMutedSessionKeys: Set<String> = emptySet(),
    val syncedUnmutedSessionKeys: Set<String> = emptySet(),
    val syncedInboxExcludedSessionKeys: Set<String> = emptySet(),
    val syncedInboxIncludedSessionKeys: Set<String> = emptySet(),
    val syncedFrequentActivity: Map<String, SyncFrequentActivity> = emptyMap(),
    val syncedInboxSplits: SyncInboxValue? = null,
    val sessionInteractionEpochSeconds: Map<String, Long> = emptyMap(),
    val creatingSession: Boolean = false,
    val sessionActionError: String? = null,
    val sessionEtas: Map<String, TmuxText.SessionEta> = emptyMap(),
    val etaAccuracy: List<TmuxText.AgentAccuracy>? = null,
    val etaAccuracyLoading: Boolean = false,
    val etaAccuracyError: String? = null,
    val aiUsage: AiUsageState? = null,
    val usageLimitsVisible: Boolean = false,
    val allowAgentUsageLimits: Boolean = false,
    val usageLimitsByHost: Map<String, List<ProviderQuotaSnapshot>> = emptyMap(),
    val usageLimitsPendingHosts: Set<String> = emptySet(),
    val usageLimitsNotices: Map<String, String> = emptyMap(),
    val newestSessionsAtBottom: Boolean = true,
    val allSplitOnRight: Boolean = true,
    val collapsedSectionKeys: Set<String> = emptySet(),
    val readerDefaultFontScale: Float = 1f,
    val readerTechnicalMode: Boolean = false,
    val foldOldBackgroundUpdates: Boolean = true,
    val showSidebarGroups: Boolean = true,
    val smartSectionsConfig: SmartSectionsConfig = SmartSectionsConfig(),
    val smartSectionCollapsed: Map<String, Boolean> = emptyMap(),
    val pinnedSmartSection: Pair<String, SmartSection>? = null,
    val shellFontSize: Float? = null,
    val appTheme: AppTheme = AppTheme.SYSTEM,
    val waitingIdleObservations: Map<String, Int> = emptyMap(),
    val readerSwipeOrder: List<String> = emptyList(),
    val terminalFromReader: Boolean = false,
    val newSession: NewSessionPicker? = null,
    val daemonHistory: List<SessionHistoryHit> = emptyList(),
) {
    val configuredHosts: List<HostProfile> get() = hosts.filterNot { it.isBridged }
    val bridgedHosts: List<HostProfile> get() = hosts.filter { it.isBridged }
    val inboxSessions: List<TmuxSession> get() = AccountHostMap.withAccountSessions(sessions, accountLayout, accountHosts)

    fun mentionChats(current: TmuxSession): List<MentionChat> =
        if (current.isMultibot) MultibotMentions.chats(inboxSessions, hosts, current) else ChatMention.chats(inboxSessions, current)

    fun allMentionChats(): List<MentionChat> =
        inboxSessions.flatMap { mentionChats(it) }.distinctBy { it.name }
    val showFrequentSplit: Boolean get() = syncedInboxSplits?.frequent ?: accountLayout?.settings?.get("frequent") ?: true
    val showFavoritesSplit: Boolean get() = syncedInboxSplits?.favorites ?: accountLayout?.settings?.get("favorites") ?: true
    val showAllSplit: Boolean get() = syncedInboxSplits?.all ?: accountLayout?.settings?.get("all") ?: true
    val frequentFirst: Boolean get() = syncedInboxSplits?.frequentFirst ?: accountLayout?.settings?.get("frequent_first") ?: false
    val showProactiveSplit: Boolean get() = syncedInboxSplits?.proactive ?: accountLayout?.settings?.get(PROACTIVE_SPLIT_SETTING) ?: true
    val inboxSplits: SyncInboxValue get() = syncedInboxSplits
        ?: SyncInboxValue(showFrequentSplit, showFavoritesSplit, showAllSplit, frequentFirst, showProactiveSplit)
    val activeWorkspaces: List<Workspace> get() = workspaces.filterNot { it.id in archivedWorkspaceIds }
    val archivedWorkspaces: List<Workspace> get() = workspaces.filter { it.id in archivedWorkspaceIds }
    val visibleWorkspaceSplitIds: List<String?> get() = inboxSplitIds(
        workspaceSplitIds.filter { it == null || it !in archivedWorkspaceIds }, allSplitOnRight, showFrequentSplit, showFavoritesSplit, showAllSplit, frequentFirst, showProactiveSplit,
    )
    val fallbackSplitId: String? get() = visibleWorkspaceSplitIds.let { visible ->
        visible.filterNot { it == PROACTIVE_WORKSPACE_ID }.ifEmpty { visible }.first()
    }

    fun isLastVisibleSplit(setting: String): Boolean {
        val split = when (setting) {
            "frequent" -> FREQUENT_SPLIT_ID
            "favorites" -> FAVORITES_SPLIT_ID
            "all" -> null
            PROACTIVE_SPLIT_SETTING -> PROACTIVE_WORKSPACE_ID
            else -> return false
        }
        return visibleWorkspaceSplitIds == listOf(split)
    }

    fun withVisibleSelection(): AppUiState =
        if (selectedWorkspaceId in visibleWorkspaceSplitIds) this else copy(selectedWorkspaceId = fallbackSplitId)

    fun withArchivedWorkspaceIds(ids: Set<String>): AppUiState =
        copy(archivedWorkspaceIds = ids).withVisibleSelection()
}

data class AiUsageState(
    val loading: Boolean = false,
    val error: String? = null,
    val plans: List<PlanUsage.Plan> = emptyList(),
)

enum class NewSessionStep { HOST, PATH, HARNESS, EXISTING }

enum class NewSessionMode { NEW, EXISTING }

data class NewSessionPicker(
    val hostId: String? = null,
    val accountWorkspace: String? = null,
    val mode: NewSessionMode = NewSessionMode.NEW,
    val path: String = "",
    val directories: List<RemoteDirectory> = emptyList(),
    val usage: Map<String, Int> = emptyMap(),
    val sessions: List<TmuxSession> = emptyList(),
    val openSessionKeys: Set<String> = emptySet(),
    val needsAttentionOnly: Boolean = true,
    val loading: Boolean = false,
    val error: String? = null,
    val chosenPath: String? = null,
    val recentFolders: List<RecentFolder> = emptyList(),
    val projectPaths: List<String> = emptyList(),
    val otherHostGitRemotes: Map<String, String> = emptyMap(),
    val githubRepos: List<MultibotGitHubRepoSummary> = emptyList(),
    val creatingProject: Boolean = false,
    val allHostProjectDirs: Map<String, List<String>> = emptyMap(),
    val allHostGitRemotes: Map<String, Map<String, String>> = emptyMap(),
    val initialScope: LauncherScope = LauncherScope.All,
    val folderSignals: LauncherFolderSignals = LauncherFolderSignals(),
) {
    val step: NewSessionStep
        get() = when {
            hostId == null -> NewSessionStep.HOST
            mode == NewSessionMode.EXISTING -> NewSessionStep.EXISTING
            chosenPath == null -> NewSessionStep.PATH
            else -> NewSessionStep.HARNESS
        }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MultipromptApplication
    private val hosts = app.hostStore
    private val secrets = app.secretStore
    private val sessionReads = app.sessionReadStore
    private val pinnedChats = app.pinnedChatStore
    private val botPhotos = BotPhotoCache(java.io.File(app.filesDir, "bot-photos"))
    private val syncFavicons = MultibotFaviconStore(java.io.File(app.filesDir, "multibot-favicons"))
    private val syncJournal = MultibotSyncStore(java.io.File(app.filesDir, "multibot-sync"))
    private val repoFaviconCache = RepoFaviconCache(java.io.File(app.filesDir, "repo-favicons"))
    private val repoFaviconRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val syncEngine = MultibotSyncEngine(
        MultibotSyncClient(
            app.multibotSyncTransport,
            dev.multiprompt.companion.account.AccountHttpClient.ORIGIN,
            MultibotSyncTokens({ app.syncAuth.accessToken() }, { app.syncAuth.invalidateAccess() }),
        ),
        syncJournal,
        syncFavicons,
    )
    private var multibotSyncRunning = false
    private var lastSyncedSnapshot: SyncSnapshot? = null
    private var lastSyncedIconFiles: Map<String, String> = emptyMap()
    private var lastSyncedSignature: Pair<List<String>, List<String>>? = null
    private var syncJournalPresent: Boolean? = null
    private val sessionCache = app.sessionCacheStore
    private val dissolvedStore = app.dissolvedSessionStore
    private val crashReportStore = app.crashReportStore
    private val workspaceStore = app.workspaceStore
    val slashSkillUsage = app.slashSkillUsageStore
    private val ssh = app.sshRepository
    internal var roomAccess: dev.multiprompt.companion.room.RoomAccess =
        dev.multiprompt.companion.room.RoomService(app, ssh) { host -> multibotConnection(host) }
    val dictation: DeepgramDictation = app.deepgramDictation
    val updates: UpdateManager = app.updateManager
    val screencast: ScreencastUploader = app.screencastUploader
    val syncAuth: SyncAuthManager = app.syncAuth

    private val accountStore = AccountLayoutStore(application)
    private var pendingLayout = accountStore.load(syncAuth.accountId())
    private var usedStampThrottle = UsedStampThrottle(pendingLayout?.base)
    private val foreground = MutableStateFlow(false)
    private val inboxVisible = MutableStateFlow(false)
    private val inboxInteraction = MutableStateFlow(0L)
    private var sessionRefreshIntervalMs = SESSION_REFRESH_INTERVAL_MS
    private var sessionRefreshJob: kotlinx.coroutines.Job? = null
    private var daemonHistorySearchJob: kotlinx.coroutines.Job? = null
    private var daemonHistorySearchGen = 0
    private var lastSessionResults: Map<String, HostRefresh> = emptyMap()
    private val probedHostIds: MutableSet<String> = java.util.concurrent.CopyOnWriteArraySet<String>()
    internal var daemonReader: suspend (HostProfile) -> List<TmuxSession> = { host ->
        multibotConnection(host).listLifecycleSessions(limit = 100).map { it.toTmuxSession(host.id) }
    }
    internal var legacyLister: suspend (HostProfile) -> SshRepository.HostSessions = { host -> ssh.listSessions(host) }
    internal var sessionLister: suspend (HostProfile) -> SshRepository.HostSessions = { host ->
        when {
            host.backend == HostBackend.MULTIBOT -> SshRepository.HostSessions(daemonReader(host))
            HostBackendDetector.shouldProbe(host, probedHostIds) -> {
                probedHostIds += host.id
                when (val probe = HostBackendDetector.probe(host, daemonReader)) {
                    is HostBackendDetector.ProbeResult.Available -> {
                        adoptMultibotBackend(host, probe)
                        SshRepository.HostSessions(probe.sessions)
                    }
                    HostBackendDetector.ProbeResult.Unavailable -> {
                        multibotConnections.remove(host.id)?.second?.close()
                        legacyLister(host)
                    }
                    is HostBackendDetector.ProbeResult.Deferred -> {
                        probedHostIds -= host.id
                        multibotConnections.remove(host.id)?.second?.close()
                        throw probe.cause
                    }
                }
            }
            else -> legacyLister(host)
        }
    }
    internal var notificationHistoryReader: suspend (HostProfile, TmuxSession) -> dev.multiprompt.companion.reader.ChatHistory? = { host, session ->
        ssh.readChatHistory(host, session, app.chatHistoryScript)
    }
    internal var daemonHistorySearcher: suspend (TmuxSession, String) -> List<MultibotSearchHit> = search@{ session, query ->
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: return@search emptyList()
        multibotConnection(host).searchHistory(session, query).hits
    }
    internal var historyPrefetcher: suspend (HostProfile, List<TmuxSession>) -> Unit = { host, sessions ->
        ssh.prefetchChatHistories(host, sessions, app.chatHistoryScript, app.chatHistoryCache)
    }
    internal var historyWarmer: suspend (HostProfile, List<TmuxSession>) -> Unit = { host, sessions ->
        withContext(Dispatchers.IO) {
            ChatHistoryPrefetch.warm(app.chatHistoryCache, host,
                sessions.map { ChatHistoryProtocol.Identity(it.agent, it.name, it.workingDirectory, it.hostSessionId) })
        }
    }
    private val prefetchedActivity = mutableMapOf<String, Long>()
    private val prefetchedHostAt = mutableMapOf<String, Long>()
    private var warmRunning = false
    private var prefetchRunning = false
    private var inboxReadyMarked = false
    private var replyNotificationsBaselined = false
    private var urgentReplyKeys: Set<String> = emptySet()
    private var pendingNotificationKey: String? = null
    private var trustRefreshQueued = false
    private var roomsLoading = false
    private var accountRequestRunning = false
    private var lastRemoteRevision: Long? = null
    private var accountGeneration = 0
    private val deviceKeyMutex = Mutex()
    private var deviceKeyRefreshRunning = false
    private var pendingDeviceEntry: DeviceKeyEntry? = null
    private val initialWorkspaces = pendingLayout?.edited?.workspaces.orEmpty().map { Workspace(id = it, name = it, hostId = "", remotePath = "") }
    private val _state = MutableStateFlow(
        AppUiState(
            hosts = hosts.load(),
            workspaces = initialWorkspaces,
            workspaceSplitIds = listOf(null) + initialWorkspaces.map { it.id },
            archivedWorkspaceIds = workspaceStore.archivedIds(),
            signedIn = syncAuth.hasSession(),
            accountLayout = pendingLayout?.edited,
            accountPending = pendingLayout?.dirty == true,
            accountHosts = AccountHostMap.resolve(hosts.load(), accountStore.hostOverrides()),
            newestSessionsAtBottom = sessionReads.newestSessionsAtBottom(),
            pinnedSessionKeys = pinnedChats.load(),
            allPinnedSessionKeys = pinnedChats.loadAll(),
            allSplitOnRight = sessionReads.allSplitOnRight(),
            allowAgentUsageLimits = sessionReads.allowAgentUsageLimits(),
            collapsedSectionKeys = sessionReads.collapsedInboxSections(),
            readerDefaultFontScale = sessionReads.readerDefaultFontScale(),
            readerTechnicalMode = sessionReads.readerTechnicalMode(),
            foldOldBackgroundUpdates = sessionReads.foldOldBackgroundUpdates(),
            showSidebarGroups = sessionReads.showSidebarGroups(),
            smartSectionsConfig = sessionReads.smartSectionsConfig(),
            smartSectionCollapsed = sessionReads.smartSectionCollapsed(),
            shellFontSize = sessionReads.shellFontSize(),
            appTheme = sessionReads.appTheme(),
            sessionBucket = SessionBucket.entries.firstOrNull { it.name == sessionReads.sessionBucket() } ?: SessionBucket.OPEN,
            unreadOnly = sessionReads.unreadOnly(),
            dissolvedSessions = dissolvedStore.load(),
            sessionLifecycles = sessionReads.lifecycleRecords().mapNotNull { (key, raw) ->
                SessionLifecycle.parse(raw)?.let { key to it }
            }.toMap(),
            crashReport = crashReportStore.loadForDisplay(),
        ).let { initial ->
            val saved = workspaceStore.selectedSplitId()
            val visible = initial.visibleWorkspaceSplitIds
            initial.copy(selectedWorkspaceId = when {
                saved in visible -> saved
                FAVORITES_SPLIT_ID in visible -> FAVORITES_SPLIT_ID
                else -> initial.fallbackSplitId
            })
        },
    )
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private val forkingSessionKeys = mutableSetOf<String>()
    private val multibotConnections = mutableMapOf<String, Pair<HostProfile, MultibotConnection>>()
    private val announcedBridges = mutableMapOf<String, List<MultibotProtocol.BridgeMachineInfo>>()
    private val multibotProjectDirs = mutableMapOf<String, List<String>>()
    private val multibotGitRemotes = mutableMapOf<String, Map<String, String>>()
    private val multibotGitHubRepos = mutableMapOf<String, List<MultibotGitHubRepoSummary>>()

    private fun recordProjectDirs(hostId: String, event: MultibotProtocol.Event.ProjectDirs) {
        multibotProjectDirs[hostId] = event.directories
        if (event.gitRemotes.isEmpty()) multibotGitRemotes.remove(hostId) else multibotGitRemotes[hostId] = event.gitRemotes
        if (event.githubRepos.isEmpty()) multibotGitHubRepos.remove(hostId) else multibotGitHubRepos[hostId] = event.githubRepos
        val mergedRepos = ProjectCreate.mergeGitHubRepos(multibotGitHubRepos)
        _state.update { current ->
            val picker = current.newSession?.copy(
                allHostProjectDirs = multibotProjectDirs.toMap(),
                allHostGitRemotes = multibotGitRemotes.toMap(),
            ) ?: return@update current
            if (picker.hostId == hostId) {
                current.copy(newSession = picker.copy(
                    projectPaths = event.directories,
                    otherHostGitRemotes = otherHostGitRemotes(hostId),
                    githubRepos = mergedRepos,
                ))
            } else {
                current.copy(newSession = picker.copy(githubRepos = mergedRepos))
            }
        }
    }

    private fun recordCliVersions(hostId: String, event: MultibotProtocol.Event.Harnesses) {
        if (event.cliVersions.isEmpty()) return
        _state.update { current ->
            if (current.hosts.none { it.id == hostId }) current
            else current.copy(multibotCliVersions = current.multibotCliVersions + (hostId to event.cliVersions))
        }
    }

    private val usageLimitsJobs = mutableMapOf<String, kotlinx.coroutines.Job>()

    private fun AppUiState.withoutUsageLimits(hostIds: Set<String>): AppUiState = copy(
        usageLimitsByHost = usageLimitsByHost - hostIds,
        usageLimitsPendingHosts = usageLimitsPendingHosts - hostIds,
        usageLimitsNotices = usageLimitsNotices - hostIds,
    )

    private fun forgetUsageLimits(hostId: String) {
        usageLimitsJobs.remove(hostId)?.cancel()
        _state.update { it.withoutUsageLimits(setOf(hostId)) }
    }

    private fun recordUsageLimits(hostId: String, event: MultibotProtocol.Event.UsageLimits) {
        _state.update { current ->
            if (current.hosts.none { it.id == hostId }) current
            else current.withoutUsageLimits(setOf(hostId)).copy(usageLimitsByHost = current.usageLimitsByHost + (hostId to event.snapshots))
        }
    }

    private fun requestUsageLimits(hostId: String, connection: MultibotConnection, forceRefresh: Boolean) {
        usageLimitsJobs.remove(hostId)?.cancel()
        _state.update {
            it.copy(usageLimitsPendingHosts = it.usageLimitsPendingHosts + hostId, usageLimitsNotices = it.usageLimitsNotices - hostId)
        }
        usageLimitsJobs[hostId] = viewModelScope.launch {
            try {
                connection.requestUsageLimits(forceRefresh)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val notice = failure.userMessage() ?: "Could not read usage limits"
                _state.update {
                    it.copy(usageLimitsPendingHosts = it.usageLimitsPendingHosts - hostId, usageLimitsNotices = it.usageLimitsNotices + (hostId to notice))
                }
            }
        }
    }

    private fun sendAgentUsageLimitsVisible(connection: MultibotConnection, enabled: Boolean) {
        viewModelScope.launch {
            try {
                connection.setAgentUsageLimitsVisible(enabled)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.i("UsageLimits", "agent visibility not sent: ${failure.message}")
            }
        }
    }

    private fun connectedMultibotHosts(): List<Pair<String, MultibotConnection>> = _state.value.hosts.mapNotNull { host ->
        val connection = multibotConnections[host.id]?.second ?: return@mapNotNull null
        if (host.backend == HostBackend.MULTIBOT && connection.activeLink.value != null) host.id to connection else null
    }

    private fun usageLimitsLinkChanged(hostId: String, connection: MultibotConnection, connected: Boolean) {
        forgetUsageLimits(hostId)
        if (!connected) return
        if (_state.value.allowAgentUsageLimits) sendAgentUsageLimitsVisible(connection, true)
        if (_state.value.usageLimitsVisible) requestUsageLimits(hostId, connection, forceRefresh = false)
    }

    fun refreshUsageLimits(forceRefresh: Boolean) {
        connectedMultibotHosts().forEach { (hostId, connection) -> requestUsageLimits(hostId, connection, forceRefresh) }
    }

    fun showUsageLimits() {
        _state.update { it.copy(usageLimitsVisible = true) }
        refreshUsageLimits(forceRefresh = false)
    }

    fun dismissUsageLimits() {
        _state.update { it.copy(usageLimitsVisible = false) }
    }

    fun setAllowAgentUsageLimits(enabled: Boolean) {
        sessionReads.setAllowAgentUsageLimits(enabled)
        _state.update { it.copy(allowAgentUsageLimits = enabled) }
        connectedMultibotHosts().forEach { (_, connection) -> sendAgentUsageLimitsVisible(connection, enabled) }
    }

    private fun otherHostGitRemotes(hostId: String): Map<String, String> =
        multibotGitRemotes.filterKeys { it != hostId }.values.fold(emptyMap()) { merged, remotes -> merged + remotes }

    private fun multibotConnection(host: HostProfile): MultibotConnection =
        if (host.isBridged) bridgedConnection(host) else pooledConnection(host, relay = null)

    private fun bridgedConnection(host: HostProfile): MultibotConnection {
        val profiles = _state.value.hosts
        val current = profiles.firstOrNull { it.id == host.id }
        val relay = profiles.firstOrNull { it.id == current?.bridgeRelayHostId }
        if (current == null || relay == null) return app.multibotConnection(host).also { it.close() }
        return pooledConnection(current, relay)
    }

    private fun pooledConnection(host: HostProfile, relay: HostProfile?): MultibotConnection {
        val existing = multibotConnections[host.id]
        if (existing?.first == host) return existing.second
        existing?.second?.close()
        return app.multibotConnection(host, relay).also { connection ->
            connection.onPromptAccepted = { sessionId -> voiceTranscripts.clear(host.id, sessionId) }
            multibotConnections[host.id] = host to connection
        }
    }

    private suspend fun syncRepoFavicons(sessions: List<TmuxSession>) {
        val hosts = _state.value.hosts
        val cached = mutableMapOf<String, String>()
        val pending = mutableListOf<Triple<HostProfile, String, String>>()
        withContext(Dispatchers.IO) {
            sessions.forEach { session ->
                if (!session.isMultibot) return@forEach
                val hash = session.multibotRepoFaviconHash?.takeIf { RepoFaviconCache.isHash(it) } ?: return@forEach
                if (hash in cached) return@forEach
                repoFaviconCache.path(hash)?.let { path ->
                    cached[hash] = path
                    return@forEach
                }
                val cwd = session.workingDirectory.takeIf { it.isNotBlank() } ?: return@forEach
                val host = hosts.firstOrNull { it.id == session.hostId } ?: return@forEach
                if (repoFaviconRequests.add("${host.id}|$cwd|$hash")) pending += Triple(host, cwd, hash)
            }
        }
        if (cached.isNotEmpty()) _state.update { current ->
            val missing = cached.filterKeys { it !in current.repoFavicons }
            if (missing.isEmpty()) current else current.copy(repoFavicons = current.repoFavicons + missing)
        }
        pending.forEach { (host, cwd, hash) -> fetchRepoFavicon(host, cwd, hash) }
    }

    private fun fetchRepoFavicon(host: HostProfile, cwd: String, hash: String) {
        viewModelScope.launch {
            val path = runCatching {
                val favicon = multibotConnection(host).getRepoFavicon(cwd)
                val announced = favicon.hash
                if (announced != null && announced != hash) return@runCatching null
                val ext = favicon.ext
                val base64 = favicon.dataBase64 ?: return@runCatching null
                val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                withContext(Dispatchers.IO) { repoFaviconCache.store(hash, ext, bytes) }
            }.getOrNull() ?: return@launch
            _state.update { it.copy(repoFavicons = it.repoFavicons + (hash to path)) }
        }
    }

    private fun adoptMultibotBackend(host: HostProfile, probe: HostBackendDetector.ProbeResult.Available) {
        val promoted = HostBackendDetector.upgraded(host, probe) ?: return
        multibotConnections.remove(host.id)?.second?.close()
        hosts.upsert(promoted)
        lastSessionResults = lastSessionResults - host.id
        _state.update { current ->
            current.copy(hosts = current.hosts.map { if (it.id == promoted.id) promoted else it })
        }
    }

    private fun rejectMultibot(hostId: String): Boolean {
        if (_state.value.hosts.none { it.id == hostId && it.backend == HostBackend.MULTIBOT }) return false
        _state.update { it.copy(sessionActionError = MultibotProtocol.READ_ONLY) }
        return true
    }

    private fun rejectBridgedTerminal(hostId: String): Boolean {
        if (_state.value.bridgedHosts.none { it.id == hostId }) return false
        _state.update { it.copy(sessionActionError = "Terminal is not available for bridged laptops") }
        return true
    }

    private val warmReaders = LinkedHashMap<String, SessionReaderConnection>()
    private val warmReaderTouchedAt = mutableMapOf<String, Long>()
    private val voiceModeStore = VoiceModeStore(app)
    val voiceTranscripts = VoiceTranscriptReceipts()
    val voiceComposerImages = VoiceComposerImages()
    val voiceCall: VoiceCallController = VoiceCallController(
        voiceTurn = { hostId, requestId, targetSessionId, prompt, cwd, model, effort, images ->
            val host = _state.value.hosts.firstOrNull { it.id == hostId && it.backend == HostBackend.MULTIBOT }
                ?: error("Host is offline")
            withContext(Dispatchers.Main.immediate) { multibotConnection(host) }
                .voiceTurn(requestId, targetSessionId, prompt, cwd = cwd, model = model, effort = effort, images = images)
        },
        sendPromptToSession = { hostId, sessionId, text ->
            runCatching {
                val host = _state.value.hosts.firstOrNull { it.id == hostId && it.backend == HostBackend.MULTIBOT }
                    ?: error("Host is offline")
                val session = _state.value.sessions.firstOrNull { it.hostId == hostId && it.multibotSessionId == sessionId }
                    ?: error("Session not found")
                withContext(Dispatchers.Main.immediate) { multibotConnection(host) }.sendPrompt(session, text)
                Unit
            }
        },
        saveTranscript = { hostId, sessionId, sessionTitle, turns ->
            runCatching {
                val host = _state.value.hosts.firstOrNull { it.id == hostId && it.backend == HostBackend.MULTIBOT }
                    ?: error("Host is offline")
                withContext(Dispatchers.Main.immediate) { multibotConnection(host) }
                    .saveVoiceTranscript(sessionId, sessionTitle, turns)
            }.onSuccess { saved ->
                voiceTranscripts.record(hostId, saved)
            }.onFailure { failure ->
                val reason = failure.userMessage() ?: "connection closed"
                _state.update { it.copy(sessionActionError = "Could not save the voice call transcript: $reason") }
            }
        },
        sessionsProvider = { _state.value.sessions },
        recentMessagesProvider = { hostId, sessionId -> voiceCallRecentMessages(hostId, sessionId) },
        loadChatImages = ::loadVoiceCallImages,
        cohereApiKey = { dictation.cohereApiKey() },
        deepgramApiKey = { dictation.deepgramApiKey() },
        loadSpeed = { VoiceSpeed.fromId(voiceModeStore.callSpeedId()) },
        saveSpeed = { voiceModeStore.setCallSpeedId(it.id) },
        loadTurnPace = { VoiceTurnPace.fromId(voiceModeStore.callTurnPaceId()) },
        saveTurnPace = { voiceModeStore.setCallTurnPaceId(it.id) },
        loadAgentModel = { VoiceAgentModel.fromId(voiceModeStore.callAgentModelId()) },
        saveAgentModel = { voiceModeStore.setCallAgentModelId(it.id) },
        audioRouter = AndroidVoiceCallAudioRouter(app.getSystemService(AudioManager::class.java)),
    )
    val voiceCallState: StateFlow<VoiceCallUiState> = voiceCall.state

    private fun voiceCallHistory(hostId: String, sessionId: String): ChatHistory? {
        val readers = listOfNotNull(_state.value.reader) + warmReaders.values.toList()
        val reader = readers.firstOrNull { candidate ->
            val session = candidate.multibotSession
            session != null && session.hostId == hostId && session.multibotSessionId == sessionId
        }
        return reader?.chatHistorySource?.value?.state?.value?.history
    }

    private suspend fun loadVoiceCallImages(session: TmuxSession): List<MultibotVoiceTurnImage> {
        val messages = runCatching { voiceCallHistory(session.hostId, session.multibotSessionId)?.messages }
            .getOrNull().orEmpty()
        val candidates = VoiceCallImages.candidates(voiceComposerImages.pending(session), messages)
        return VoiceCallImages.load(candidates) { image ->
            image.remoteFile?.let { loadMultibotUploadedFile(session, it, VoiceCallImages.MAX_IMAGE_BYTES) }
                ?: image.localPath?.let { loadMultibotImage(session, it) }
                ?: image.url?.let { VoiceCallImages.download(it, java.io.File(app.cacheDir, "voice-images")) }
        }
    }

    private fun voiceCallRecentMessages(hostId: String, sessionId: String): List<Pair<String, String>> = runCatching {
        val messages = voiceCallHistory(hostId, sessionId)?.multibotMessages.orEmpty()
        messages.mapNotNull { message ->
            val role = message.role.trim().lowercase()
            if (role != "user" && role != "assistant") return@mapNotNull null
            val text = message.text.ifBlank {
                message.blocks.filterIsInstance<dev.multiprompt.companion.reader.MultibotMessageBlock.Text>()
                    .joinToString("\n") { it.text }
            }.trim()
            if (text.isEmpty()) null else role to text
        }
    }.getOrDefault(emptyList())

    fun startVoiceCall(): Boolean {
        dictation.discard()
        val current = _state.value.readerSession?.takeIf { it.isMultibot && it.multibotAgent != "shell" }
        val started = voiceCall.start(current)
        val snapshot = voiceCall.state.value
        val error = snapshot.error
        if (error != null && !snapshot.isActive) {
            Toast.makeText(getApplication(), error, Toast.LENGTH_SHORT).show()
        }
        return started
    }

    fun endVoiceCall() = voiceCall.end()

    fun toggleVoiceCall() {
        if (voiceCall.state.value.isActive) endVoiceCall() else startVoiceCall()
    }

    fun toggleVoiceCallMute() = voiceCall.toggleMute()

    fun cycleVoiceCallSpeed() = voiceCall.cycleSpeed()

    fun cycleVoiceCallTurnPace() = voiceCall.cycleTurnPace()

    fun cycleVoiceCallAgentModel() = voiceCall.cycleAgentModel()

    fun toggleVoiceCallDrawer() = voiceCall.toggleDrawer()

    fun toggleVoiceCallSettings() = voiceCall.toggleSettings()

    fun followCurrentSessionInVoiceCall() {
        _state.value.readerSession?.takeIf { it.isMultibot && it.multibotAgent != "shell" }?.let(voiceCall::followSession)
    }

    fun sendVoiceCallSummary() = voiceCall.sendSummary()
    private val networkReturn = NetworkReturnWatcher(app.getSystemService(ConnectivityManager::class.java)) {
        viewModelScope.launch {
            ssh.dropServerLinks()
            multibotConnections.values.forEach { (_, connection) -> connection.disconnect() }
            nudgeWarmReaders()
            if (inboxVisible.value) refresh()
        }
    }

    init {
        viewModelScope.launch {
            _state.map { it.sessions }.distinctUntilChanged().collect { sessions -> syncRepoFavicons(sessions) }
        }
        listOf(false, true).forEach { bridged ->
            viewModelScope.launch {
                combine(_state.map { state -> state.hosts.filter { it.isBridged == bridged } }.distinctUntilChanged(), foreground) { profiles, active ->
                    profiles.filter { active && it.backend == HostBackend.MULTIBOT }
                }.distinctUntilChanged().collectLatest { profiles ->
                    kotlinx.coroutines.coroutineScope {
                        profiles.forEach { host -> launch { watchDaemonHost(host) } }
                    }
                }
            }
        }
        viewModelScope.launch {
            _state.map { it.configuredHosts }.distinctUntilChanged().collect { reconcileBridges() }
        }
        viewModelScope.launch {
            _state.map { state ->
                state.accountLayout?.tabs.orEmpty().filter { it.favorite == true }.map { it.identity }.toSet() to state.accountHosts
            }.distinctUntilChanged().collectLatest {
                val active = ReplyNotifier.activeKeys(app)
                ReplyNotifier.cancel(app, active - favoriteReplyKeys(_state.value, active))
            }
        }
        viewModelScope.launch {
            combine(_state, foreground) { state, active ->
                (state.terminalSession ?: state.readerSession)?.takeIf {
                    active && SessionReadStore.key(it.hostId, it.name) == state.userSelectedSessionKey
                }?.let {
                    it.hostId to it.name.lowercase(java.util.Locale.ROOT)
                }
            }.distinctUntilChanged().collectLatest { front ->
                if (front == null) return@collectLatest
                val dwell = VisitDwell(System.currentTimeMillis(), SystemClock.elapsedRealtime())
                delay(DWELL)
                val startedAt = dwell.visitAt(SystemClock.elapsedRealtime()) ?: return@collectLatest
                val session = _state.value.terminalSession ?: _state.value.readerSession ?: return@collectLatest
                if (!foreground.value || front != (session.hostId to session.name.lowercase(java.util.Locale.ROOT))) return@collectLatest
                recordSessionVisit(session, startedAt)
            }
        }
        RetiredHosts.hostsToRemove(_state.value.hosts).forEach(::deleteHost)
        uploadCrashReport()
        updates.check()
        if (syncAuth.hasSession()) loadCachedMultibotSnapshot(accountGeneration)
        if (_state.value.hosts.isNotEmpty()) refresh()
        if (BuildConfig.DEBUG) Log.i(MultipromptApplication.STARTUP_TAG, "view-model-ready")
        viewModelScope.launch {
            combine(_state, foreground, inboxVisible, inboxInteraction) { state, active, visible, interaction ->
                (active && visible && state.hosts.isNotEmpty() && state.section == AppSection.SESSIONS &&
                    state.readerSession == null && state.terminalSession == null && state.roomId == null &&
                    !state.editorVisible && state.newSession == null) to interaction
            }.distinctUntilChanged().collectLatest { (visible, _) ->
                sessionRefreshIntervalMs = SESSION_REFRESH_INTERVAL_MS
                if (!visible) return@collectLatest
                var waitMs = SESSION_REFRESH_INTERVAL_MS
                while (true) {
                    delay(waitMs)
                    val started = SystemClock.elapsedRealtime()
                    sweepWarmReaders()
                    refreshSessions(silent = true)?.join()
                    waitMs = (sessionRefreshIntervalMs - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(0L)
                }
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(5_000)
                if (foreground.value) syncAccount()
            }
        }
    }

    private suspend fun watchDaemonHost(host: HostProfile) {
        val connection = multibotConnection(host)
        while (true) {
            try {
                kotlinx.coroutines.coroutineScope {
                    val directory = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        connection.directory.collect { event ->
                            if (event is MultibotProtocol.Event.ProjectDirs) { recordProjectDirs(host.id, event); return@collect }
                            if (event is MultibotProtocol.Event.Harnesses) { recordCliVersions(host.id, event); return@collect }
                            if (event is MultibotProtocol.Event.UsageLimits) { recordUsageLimits(host.id, event); return@collect }
                            if (event is MultibotProtocol.Event.BridgeMachines) return@collect
                            val previous = _state.value.sessions.filter { it.hostId == host.id }
                            val sessions = MultibotDirectory.sessions(previous, event, host.id)
                            val result = HostRefresh(host.id, sessions)
                            if (_state.value.hosts.none { it.id == host.id }) return@collect
                            if (event is MultibotProtocol.Event.Sessions) sessionReads.seedHostHistoryRead(host.id, sessions)
                            val latest = lastSessionResults + (host.id to result)
                            lastSessionResults = latest
                            _state.update { current -> applyRefresh(current, current.hosts, emptyMap(), latest, final = true) }
                            val updatedSessions = sessions.filter { it.isMultibot }.associateBy { it.multibotSessionId }
                            for (reader in (listOfNotNull(_state.value.reader) + warmReaders.values).distinct()) {
                                val current = reader.multibotSession?.takeIf { it.hostId == host.id } ?: continue
                                updatedSessions[current.multibotSessionId]?.let { reader.syncMultibotSession(it) }
                            }
                            sessionCache.save(host.id, sessions)
                        }
                    }
                    val failures = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        connection.failures.collect { throw it }
                    }
                    val bridges = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        if (!host.isBridged) connection.bridges.collectLatest { machines ->
                            if (machines == null) {
                                delay(BRIDGE_RECONNECT_MS)
                                connection.watchDirectory()
                                delay(BRIDGE_ANNOUNCE_MS)
                            }
                            announceBridges(host.id, machines.orEmpty())
                        }
                    }
                    val rooms = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        connection.rooms.collect { applyRoomEvent(host.id, it) }
                    }
                    val usageLimits = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        connection.activeLink.collect { usageLimitsLinkChanged(host.id, connection, it != null) }
                    }
                    try {
                        connection.watchDirectory()
                        _state.update { current ->
                            if (host.id in current.hostErrors) current.copy(hostErrors = current.hostErrors - host.id) else current
                        }
                        refreshRoomsOn(host)
                        launch { runCatching { connection.listHarnessesCatalog() } }
                        kotlinx.coroutines.awaitCancellation()
                    } finally { directory.cancel(); failures.cancel(); rooms.cancel(); bridges.cancel(); usageLimits.cancel() }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                announceBridges(host.id, emptyList())
                val quiet = failure is MultibotDisconnected && _state.value.sessions.any { it.hostId == host.id }
                if (!quiet && _state.value.hosts.any { it.id == host.id }) _state.update { it.copy(hostErrors = it.hostErrors + (host.id to (failure.userMessage() ?: "Multibot daemon disconnected"))) }
                delay(3_000)
            } finally {
                forgetUsageLimits(host.id)
                withContext(kotlinx.coroutines.NonCancellable) { kotlinx.coroutines.withTimeoutOrNull(2_000) { runCatching { connection.unwatchDirectory() } } }
            }
        }
    }

    private fun announceBridges(relayId: String, machines: List<MultibotProtocol.BridgeMachineInfo>) {
        if (machines.isEmpty()) announcedBridges.remove(relayId) else announcedBridges[relayId] = machines
        reconcileBridges()
    }

    private fun reconcileBridges() {
        val before = _state.value
        val diff = BridgeHostReconciler.reconcile(
            before.configuredHosts,
            announcedBridges,
            before.bridgedHosts.associateBy { it.bridgeMachine.orEmpty() },
        )
        if (!diff.changed) return
        val removedIds = diff.removed.mapTo(mutableSetOf()) { it.id }
        val movedIds = diff.relayChanged.mapTo(mutableSetOf()) { it.id }
        val openChat = before.readerSession?.takeIf { it.hostId in movedIds }
        (removedIds + movedIds).forEach { hostId ->
            multibotConnections.remove(hostId)?.second?.close()
            closeWarmReaders(hostId)
        }
        if (before.readerSession?.hostId.orEmpty() in removedIds + movedIds) before.reader?.close()
        removedIds.forEach { hostId ->
            multibotProjectDirs.remove(hostId)
            multibotGitRemotes.remove(hostId)
            multibotGitHubRepos.remove(hostId)
            sessionCache.removeHost(hostId)
        }
        lastSessionResults = lastSessionResults - removedIds
        _state.update { withBridgedHosts(it, diff.activeHosts, removedIds) }
        openChat?.let { session ->
            val key = SessionReadStore.key(session.hostId, session.name)
            openReader(session, userInitiated = before.userSelectedSessionKey == key)
        }
        if (diff.added.isEmpty() && diff.relayChanged.isEmpty()) return
        if (sessionRefreshJob?.isActive == true || _state.value.refreshing) trustRefreshQueued = true
        else refreshSessions(silent = false)
    }

    private fun withBridgedHosts(state: AppUiState, bridged: List<HostProfile>, removedIds: Set<String>): AppUiState {
        val next = state.copy(hosts = state.configuredHosts + bridged)
        if (removedIds.isEmpty()) return next
        fun gone(key: String): Boolean = removedIds.any { key.startsWith(SessionReadStore.key(it, "")) }
        val readerGone = state.readerSession?.hostId.orEmpty() in removedIds
        val terminalGone = state.terminalSession?.hostId.orEmpty() in removedIds
        val roomGone = state.roomId != null && state.roomHostId.orEmpty() in removedIds
        val closedLabel = state.hosts.firstOrNull { readerGone && it.id == state.readerSession?.hostId }?.label
        return next.copy(
            newSession = state.newSession?.takeUnless { it.hostId.orEmpty() in removedIds }?.copy(
                allHostProjectDirs = multibotProjectDirs.toMap(),
                allHostGitRemotes = multibotGitRemotes.toMap(),
            ),
            reader = if (readerGone) null else state.reader,
            readerSession = if (readerGone) null else state.readerSession,
            pinnedSmartSection = if (readerGone) null else state.pinnedSmartSection,
            readerNotice = if (readerGone) null else state.readerNotice,
            terminal = if (terminalGone) null else state.terminal,
            terminalSession = if (terminalGone) null else state.terminalSession,
            roomId = if (roomGone) null else state.roomId,
            roomHostId = if (roomGone) null else state.roomHostId,
            readerSwipeOrder = state.readerSwipeOrder.filterNot(::gone),
            sessions = state.sessions.filterNot { it.hostId in removedIds },
            unreadSessionKeys = state.unreadSessionKeys.filterNot(::gone).toSet(),
            unreadCounts = state.unreadCounts.filterKeys { !gone(it) },
            hostErrors = state.hostErrors - removedIds,
            multibotCliVersions = state.multibotCliVersions - removedIds,
            cachedHostIds = state.cachedHostIds - removedIds,
            updatingHostIds = state.updatingHostIds - removedIds,
            pendingHostKeys = state.pendingHostKeys - removedIds,
            rooms = state.rooms.filterNot { it.hostId in removedIds },
            sessionActionError = closedLabel?.let { "$it disconnected, so its chat was closed" } ?: state.sessionActionError,
        ).withoutUsageLimits(removedIds)
    }

    fun setInboxVisible(visible: Boolean) {
        inboxVisible.value = visible
    }

    fun onUserInteraction() {
        sessionRefreshIntervalMs = SESSION_REFRESH_INTERVAL_MS
        inboxInteraction.update { it + 1 }
    }

    fun onResume() {
        foreground.value = true
        markOpenSessionReadOnReturn()
        onUserInteraction()
        networkReturn.start()
        if (networkReturn.resumed()) nudgeWarmReaders()
        updates.check()
        if (inboxVisible.value) refresh()
        refreshRooms(RoomLoadTrigger.APP_RESUMED)
        syncAccount()
    }

    fun onPause() {
        foreground.value = false
        networkReturn.stop()
    }

    private fun markOpenSessionReadOnReturn() {
        val state = _state.value
        val session = state.terminalSession ?: state.readerSession ?: return
        if (sessionReads.storedReadState(session).manualUnread || !sessionReads.isUnread(session)) return
        val pinned = pinnedSectionBeforeRead(state, session, state.archivedSessionKeys, state.accountHosts)
        sessionReads.markRead(session)
        if (sessionReads.isUnread(session)) return
        val key = SessionReadStore.key(session.hostId, session.name)
        ReplyNotifier.cancel(app, key)
        _state.update { it.copy(pinnedSmartSection = pinned, unreadSessionKeys = it.unreadSessionKeys - key, unreadCounts = it.unreadCounts - key) }
    }

    private fun pinnedSectionBeforeRead(
        state: AppUiState,
        session: TmuxSession,
        archivedKeys: Set<String>,
        mapping: Map<Int, HostProfile>,
    ): Pair<String, SmartSection>? {
        val key = SessionReadStore.key(session.hostId, session.name)
        val openKey = state.readerSession?.let { SessionReadStore.key(it.hostId, it.name) }
        val unread = computeUnreadSessionKeys(listOf(session), archivedKeys, state, mapping)
        if (key != openKey || unread.isEmpty()) return state.pinnedSmartSection
        return capturePinnedSmartSection(
            state.copy(unreadSessionKeys = state.unreadSessionKeys + unread), session, System.currentTimeMillis(),
        )
    }

    private fun nudgeWarmReaders() = warmReaders.values.forEach { it.nudge() }

    fun onStop() {
        dictation.onAppBackgrounded()
        ssh.closeServerLinks()
        multibotConnections.values.forEach { (_, connection) -> viewModelScope.launch { connection.disconnect() } }
    }

    fun select(section: AppSection) {
        _state.update { it.copy(section = section) }
    }

    fun openReleaseNotes() {
        _state.value.terminal?.close()
        _state.update {
            it.copy(
                terminal = null,
                terminalSession = null,
                terminalFromReader = false,
                editorVisible = false,
                section = AppSection.UPDATE,
            )
        }
        closeReader()
    }

    fun showEtaAccuracy(session: TmuxSession) {
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: return
        _state.update {
            it.copy(etaAccuracy = emptyList(), etaAccuracyLoading = true, etaAccuracyError = null)
        }
        viewModelScope.launch {
            runCatching { ssh.etaAccuracy(host) }
                .onSuccess { rows ->
                    _state.update { it.copy(etaAccuracy = rows, etaAccuracyLoading = false) }
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(
                            etaAccuracyLoading = false,
                            etaAccuracyError = throwable.message ?: "Could not read the estimate log",
                        )
                    }
                }
        }
    }

    fun dismissEtaAccuracy() {
        _state.update { it.copy(etaAccuracy = null, etaAccuracyLoading = false, etaAccuracyError = null) }
    }

    private var aiUsageGeneration = 0

    fun showAiUsage() {
        val generation = ++aiUsageGeneration
        val hosts = usageHosts(_state.value)
        _state.update { it.copy(aiUsage = AiUsageState(loading = true)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { fetchAiUsage(hosts) }
            if (generation != aiUsageGeneration) return@launch
            _state.update { state ->
                if (state.aiUsage == null) state else state.copy(
                    aiUsage = when (result) {
                        is AiUsageFetch.Ready -> AiUsageState(plans = result.plans)
                        is AiUsageFetch.Failed -> AiUsageState(error = result.message)
                    },
                )
            }
        }
    }

    fun dismissAiUsage() {
        aiUsageGeneration++
        _state.update { it.copy(aiUsage = null) }
    }

    private fun usageHosts(state: AppUiState): List<HostProfile> {
        val trusted = (state.configuredHosts + state.accountHosts.values)
            .distinctBy { it.id }
            .filter { it.hostKeyFingerprint != null || it.hostKeys.isNotEmpty() }
        return trusted.sortedWith(compareBy { host ->
            if (host.label == "remote-2" || host.hostname == "remote-2") 0 else 1
        })
    }

    private suspend fun fetchAiUsage(hosts: List<HostProfile>): AiUsageFetch {
        if (hosts.isEmpty()) return AiUsageFetch.Failed("Could not read AI usage")
        var sawStale = false
        var lastError = "Could not read AI usage"
        val now = System.currentTimeMillis() / 1000
        for (host in hosts) {
            try {
                val parsed = PlanUsage.parse(ssh.readTokenLadderStatus(host), now)
                if (parsed == null) continue
                if (parsed.fresh) return AiUsageFetch.Ready(parsed.plans)
                sawStale = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SshProblem.HostKeyRequired) {
                continue
            } catch (thrown: Throwable) {
                val message = thrown.message?.takeIf { it.isNotBlank() }
                if (message != null) lastError = message
            }
        }
        return if (sawStale) AiUsageFetch.Failed("Usage is out of date") else AiUsageFetch.Failed(lastError)
    }

    private sealed interface AiUsageFetch {
        data class Ready(val plans: List<PlanUsage.Plan>) : AiUsageFetch
        data class Failed(val message: String) : AiUsageFetch
    }

    fun clearSessionActionError() {
        _state.update { it.copy(sessionActionError = null) }
    }

    private fun syncDictationKey(generation: Int) {
        syncDeepgramAccountKey(generation)
        syncCohereAccountKey(generation)
    }

    private fun syncDeepgramAccountKey(generation: Int) {
        if (dictation.state.value.deepgramConfigured) return
        viewModelScope.launch(Dispatchers.IO) {
            val key = syncAuth.deepgramKey() ?: return@launch
            if (generation == accountGeneration && syncAuth.hasSession()) dictation.adoptAccountKey(key)
        }
    }

    private fun syncCohereAccountKey(generation: Int) {
        if (dictation.state.value.cohereConfigured) return
        viewModelScope.launch(Dispatchers.IO) {
            val key = syncAuth.cohereKey() ?: return@launch
            if (generation == accountGeneration && syncAuth.hasSession()) dictation.adoptCohereAccountKey(key)
        }
    }

    fun uploadCohereAccountKey(key: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (syncAuth.hasSession()) syncAuth.saveCohereKey(key)
        }
    }

    private fun uploadCrashReport() {
        viewModelScope.launch(Dispatchers.IO) {
            crashReportStore.awaitExitCollection()
            crashReportStore.loadPending().forEach { report ->
                syncAuth.uploadCrashReport(report, crashReportStore::markUploaded)
            }
        }
    }

    fun clearCrashReport() {
        crashReportStore.dismiss()
        uploadCrashReport()
        _state.update { it.copy(crashReport = null) }
    }

    fun setNewestSessionsAtBottom(enabled: Boolean) {
        sessionReads.setNewestSessionsAtBottom(enabled)
        _state.update { it.copy(newestSessionsAtBottom = enabled) }
    }

    fun setAllSplitOnRight(enabled: Boolean) {
        sessionReads.setAllSplitOnRight(enabled)
        _state.update { it.copy(allSplitOnRight = enabled) }
    }

    fun toggleInboxSection(key: String) {
        val keys = _state.updateAndGet { it.copy(collapsedSectionKeys = SessionGroups.toggle(it.collapsedSectionKeys, key)) }.collapsedSectionKeys
        sessionReads.setCollapsedInboxSections(keys)
    }

    fun setSessionListSetting(key: String, enabled: Boolean) {
        val current = _state.value
        if (!enabled && current.isLastVisibleSplit(key)) return
        if (!current.signedIn || (current.syncedInboxSplits == null && key != PROACTIVE_SPLIT_SETTING)) {
            editAccountLayout { it.setSetting(key, enabled) }?.let { error -> _state.update { it.copy(accountError = error) } }
            return
        }
        _state.update { it.copy(syncedInboxSplits = it.inboxSplits.with(key, enabled)).withVisibleSelection() }
        stageSyncedLocalChanges()
        syncMultibot(accountGeneration)
    }

    fun setReaderDefaultFontScale(scale: Float) {
        sessionReads.setReaderDefaultFontScale(scale)
        _state.update { it.copy(readerDefaultFontScale = sessionReads.readerDefaultFontScale()) }
    }

    fun setReaderTechnicalMode(enabled: Boolean) {
        sessionReads.setReaderTechnicalMode(enabled)
        _state.update { it.copy(readerTechnicalMode = enabled) }
    }

    fun setFoldOldBackgroundUpdates(enabled: Boolean) {
        sessionReads.setFoldOldBackgroundUpdates(enabled)
        _state.update { it.copy(foldOldBackgroundUpdates = enabled) }
    }

    fun setShowSidebarGroups(show: Boolean) {
        sessionReads.setShowSidebarGroups(show)
        _state.update { it.copy(showSidebarGroups = show) }
    }

    fun setSmartSectionsEnabled(enabled: Boolean) = updateSmartSections { it.withEnabled(enabled) }

    fun setSmartSectionShown(section: SmartSection, shown: Boolean) = updateSmartSections { it.withSection(section, shown) }

    private fun updateSmartSections(change: (SmartSectionsConfig) -> SmartSectionsConfig) {
        val config = _state.updateAndGet {
            it.copy(smartSectionsConfig = change(it.smartSectionsConfig), pinnedSmartSection = null)
        }.smartSectionsConfig
        sessionReads.setSmartSectionsConfig(config)
    }

    fun toggleSmartSection(sectionId: String) {
        val section = SmartSection.fromId(sectionId) ?: return
        val collapsed = _state.updateAndGet {
            val next = !isSmartSectionCollapsed(it.smartSectionCollapsed, section)
            it.copy(smartSectionCollapsed = it.smartSectionCollapsed + (section.id to next))
        }.smartSectionCollapsed.getValue(section.id)
        sessionReads.setSmartSectionCollapsed(section, collapsed)
    }

    fun setShellFontSize(size: Float) {
        sessionReads.setShellFontSize(size)
        _state.update { it.copy(shellFontSize = sessionReads.shellFontSize()) }
    }

    fun setAppTheme(theme: AppTheme) {
        sessionReads.setAppTheme(theme)
        _state.update { it.copy(appTheme = theme) }
    }

    fun showHostEditor(host: HostProfile? = null) {
        if (host?.isBridged == true) return
        _state.update { it.copy(editorHost = host, editorVisible = true, editorError = null) }
    }

    fun hideHostEditor() {
        _state.update { it.copy(editorVisible = false, editorHost = null, editorError = null) }
    }

    fun saveHost(draft: HostDraft, importedKey: ByteArray?) {
        val port = draft.port.toIntOrNull()
        val existing = draft.id?.let { id -> _state.value.hosts.firstOrNull { it.id == id } }
        if (existing?.isBridged == true) return
        val error = when {
            draft.label.isBlank() -> "Enter a label"
            draft.hostname.isBlank() -> "Enter a hostname"
            port == null || port !in 1..65535 -> "Enter a valid SSH port"
            draft.username.isBlank() -> "Enter an SSH username"
            importedKey == null && existing == null -> "Import an OpenSSH private key"
            importedKey != null && importedKey.size > MAX_PRIVATE_KEY_BYTES -> "Private key is too large"
            else -> null
        }
        if (error != null) {
            _state.update { it.copy(editorError = error) }
            return
        }

        val id = existing?.id ?: UUID.randomUUID().toString()
        val keySecretId = existing?.keySecretId ?: "host_key_$id"
        val passphraseSecretId = when {
            draft.passphrase.isNotEmpty() -> "host_passphrase_$id"
            importedKey != null -> null
            else -> existing?.passphraseSecretId
        }
        importedKey?.let { secrets.put(keySecretId, it) }
        if (draft.passphrase.isNotEmpty()) {
            secrets.put(passphraseSecretId!!, draft.passphrase.toByteArray())
        } else if (importedKey != null) {
            secrets.remove(existing?.passphraseSecretId)
        }
        val connectionIdentityChanged = existing != null &&
            (existing.hostname != draft.hostname.trim() || existing.port != port)
        val profile = HostProfile(
            id = id,
            label = draft.label.trim(),
            hostname = draft.hostname.trim(),
            port = port!!,
            username = draft.username.trim(),
            keySecretId = keySecretId,
            passphraseSecretId = passphraseSecretId,
            hostKeyType = if (connectionIdentityChanged) null else existing?.hostKeyType,
            hostKeyFingerprint = if (connectionIdentityChanged) null else existing?.hostKeyFingerprint,
            hostKeys = if (connectionIdentityChanged) emptyList() else existing?.hostKeys.orEmpty(),
            dismissedHostKeyFingerprint = if (connectionIdentityChanged) null else existing?.dismissedHostKeyFingerprint,
            backend = draft.backend,
            backendPinned = true,
        )
        if (existing != profile) {
            multibotConnections.remove(id)?.second?.close()
            if (connectionIdentityChanged || importedKey != null) {
                probedHostIds -= id
            }
            closeWarmReaders()
            if (existing?.backend != profile.backend) {
                sessionCache.removeHost(id)
                lastSessionResults = lastSessionResults - id
                _state.update { it.copy(sessions = it.sessions.filterNot { session -> session.hostId == id }, reader = null, readerSession = null, pinnedSmartSection = null) }
            }
        }
        hosts.upsert(profile)
        _state.update {
            it.copy(
                hosts = hosts.load() + it.bridgedHosts,
                editorVisible = false,
                editorHost = null,
                editorError = null,
                section = AppSection.SESSIONS,
            )
        }
        sessionRefreshJob?.cancel()
        sessionRefreshJob = null
        refresh()
    }

    fun addUserOnHost(source: HostProfile, username: String) {
        if (source.isBridged) return
        val user = username.trim()
        val key = secrets.get(source.keySecretId)
        if (user.isEmpty() || key == null) {
            _state.update { it.copy(hostErrors = it.hostErrors + (source.id to "Could not copy this host's key")) }
            return
        }
        val id = UUID.randomUUID().toString()
        val keySecretId = "host_key_$id"
        secrets.put(keySecretId, key)
        val passphraseSecretId = source.passphraseSecretId?.let { sourceId ->
            secrets.get(sourceId)?.let { passphrase ->
                "host_passphrase_$id".also { secrets.put(it, passphrase) }
            }
        }
        hosts.upsert(
            source.copy(
                id = id,
                label = "${source.label} ($user)",
                username = user,
                dismissedHostKeyFingerprint = null,
                keySecretId = keySecretId,
                passphraseSecretId = passphraseSecretId,
            ),
        )
        _state.update { it.copy(hosts = hosts.load() + it.bridgedHosts, section = AppSection.SESSIONS) }
        refresh()
    }

    fun deleteHost(host: HostProfile) {
        if (host.isBridged) return
        sessionRefreshJob?.cancel()
        sessionRefreshJob = null
        multibotConnections.remove(host.id)?.second?.close()
        hosts.delete(host.id)
        val remainingHosts = hosts.load()
        listOfNotNull(host.keySecretId, host.passphraseSecretId).distinct().forEach { secretId ->
            if (remainingHosts.none { it.keySecretId == secretId || it.passphraseSecretId == secretId }) {
                secrets.remove(secretId)
            }
        }
        accountStore.hostOverrides().filterValues { it == host.id }.keys.forEach { slot ->
            accountStore.setHost(slot, null)
        }
        sessionReads.removeHost(host.id)
        val remainingPins = pinnedChats.removeHost(host.id)
        val remainingAllPins = pinnedChats.loadAll()
        dissolvedStore.removeHost(host.id)
        workspaceStore.removeHost(host.id)
        sessionCache.removeHost(host.id)
        val sessionPrefix = SessionReadStore.key(host.id, "")
        closeWarmReaders(host.id)
        val current = _state.value
        if (current.readerSession?.hostId == host.id) current.reader?.close()
        if (current.terminalSession?.hostId == host.id) current.terminal?.close()
        _state.update {
            val workspaces = it.workspaces.filterNot { workspace -> workspace.hostId == host.id }
            val workspaceIds = workspaces.mapTo(mutableSetOf()) { workspace -> workspace.id }
            it.copy(
                hosts = remainingHosts + it.bridgedHosts,
                accountHosts = AccountHostMap.resolve(remainingHosts, accountStore.hostOverrides()),
                editorHost = it.editorHost?.takeUnless { profile -> profile.id == host.id },
                editorVisible = it.editorVisible && it.editorHost?.id != host.id,
                editorError = it.editorError.takeUnless { _ -> it.editorHost?.id == host.id },
                newSession = it.newSession?.takeUnless { picker -> picker.hostId == host.id },
                reader = it.reader.takeUnless { _ -> it.readerSession?.hostId == host.id },
                readerSession = it.readerSession?.takeUnless { session -> session.hostId == host.id },
                pinnedSmartSection = it.pinnedSmartSection.takeUnless { _ -> it.readerSession?.hostId == host.id },
                terminal = it.terminal.takeUnless { _ -> it.terminalSession?.hostId == host.id },
                terminalSession = it.terminalSession?.takeUnless { session -> session.hostId == host.id },
                terminalFromReader = it.terminalFromReader && it.terminalSession?.hostId != host.id,
                readerSwipeOrder = it.readerSwipeOrder.filterNot { key -> key.startsWith(sessionPrefix) },
                unreadSessionKeys = it.unreadSessionKeys.filterNot { key -> key.startsWith(sessionPrefix) }.toSet(),
                unreadCounts = it.unreadCounts.filterKeys { key -> !key.startsWith(sessionPrefix) },
                archivedSessionKeys = it.archivedSessionKeys.filterNot { key -> key.startsWith(sessionPrefix) }.toSet(),
                syncedHibernatedSessionKeys = it.syncedHibernatedSessionKeys.filterNot { key -> key.startsWith(sessionPrefix) }.toSet(),
                sessionLifecycles = it.sessionLifecycles.filterKeys { key -> !key.startsWith(sessionPrefix) },
                pinnedSessionKeys = remainingPins,
                allPinnedSessionKeys = remainingAllPins,
                sessionWorkspaceIds = it.sessionWorkspaceIds.filterKeys { key -> !key.startsWith(sessionPrefix) },
                syncedSessionWorkspaces = it.syncedSessionWorkspaces.filterKeys { key -> !key.startsWith(sessionPrefix) },
                exportedSessionWorkspaces = it.exportedSessionWorkspaces.filterKeys { key -> !key.startsWith(sessionPrefix) },
                sessionInteractionEpochSeconds = it.sessionInteractionEpochSeconds.filterKeys { key -> !key.startsWith(sessionPrefix) },
                waitingIdleObservations = it.waitingIdleObservations.filterKeys { key -> !key.startsWith(sessionPrefix) },
                sessionEtas = it.sessionEtas.filterKeys { key -> !key.startsWith(sessionPrefix) },
                workspaces = workspaces,
                workspaceSplitIds = it.workspaceSplitIds.filter { id -> id == null || id in workspaceIds },
                sessions = it.sessions.filterNot { session -> session.hostId == host.id },
                hostErrors = it.hostErrors - host.id,
                multibotCliVersions = it.multibotCliVersions - host.id,
                cachedHostIds = it.cachedHostIds - host.id,
                updatingHostIds = it.updatingHostIds - host.id,
                dissolvedSessions = it.dissolvedSessions.filterNot { session -> session.hostId == host.id },
                rooms = it.rooms.filterNot { room -> room.hostId == host.id },
                pendingHostKeys = it.pendingHostKeys - host.id,
            ).withoutUsageLimits(setOf(host.id)).let { next ->
                next.copy(selectedWorkspaceId = if (it.selectedWorkspaceId in next.visibleWorkspaceSplitIds) it.selectedWorkspaceId else next.fallbackSplitId)
            }
        }
    }

    fun trustHostKey(hostId: String) {
        val presented = _state.value.pendingHostKeys[hostId] ?: return
        val host = _state.value.configuredHosts.firstOrNull { it.id == hostId } ?: return
        probedHostIds -= hostId
        hosts.upsert(
            host.copy(
                hostKeyType = presented.type,
                hostKeyFingerprint = presented.fingerprint,
                hostKeys = listOfNotNull(presented.publicKey),
                dismissedHostKeyFingerprint = null,
            ),
        )
        _state.update {
            it.copy(
                hosts = hosts.load() + it.bridgedHosts,
                pendingHostKeys = it.pendingHostKeys - hostId,
                hostErrors = it.hostErrors - hostId,
            )
        }
        if (_state.value.refreshing) trustRefreshQueued = true else refresh()
    }

    fun dismissHostKey(hostId: String) {
        val presented = _state.value.pendingHostKeys[hostId] ?: return
        val host = _state.value.configuredHosts.firstOrNull { it.id == hostId } ?: return
        hosts.upsert(host.copy(dismissedHostKeyFingerprint = "${presented.type} ${presented.fingerprint}"))
        _state.update {
            it.copy(
                hosts = hosts.load() + it.bridgedHosts,
                pendingHostKeys = it.pendingHostKeys - hostId,
            )
        }
    }

    fun refreshRooms(trigger: RoomLoadTrigger = RoomLoadTrigger.ROOMS_SCREEN) {
        val accountId = syncAuth.accountId().orEmpty()
        val signedIn = accountId.isNotEmpty()
        val hosts = RoomHosts.candidates(_state.value.accountHosts.values, _state.value.hosts)
            .filter { signedIn || roomAccess.native(it) }
        if (!RoomLoadPolicy.shouldLoad(trigger, hosts.isNotEmpty(), hosts.size, roomsLoading)) return
        roomsLoading = true
        viewModelScope.launch {
            try {
                val loaded = hosts.map { host ->
                    async { runCatching { roomAccess.load(host, accountId) }.getOrNull()?.let { host.id to it } }
                }.awaitAll().filterNotNull()
                if (loaded.isEmpty()) return@launch
                _state.update { it.copy(rooms = RoomHosts.merge(loaded)) }
            } finally {
                roomsLoading = false
            }
        }
    }

    private fun roomHost(roomId: String?): HostProfile? =
        RoomHosts.hostFor(_state.value.rooms.firstOrNull { it.id == roomId }, _state.value.accountHosts.values, _state.value.hosts)

    private fun roomAccountId(host: HostProfile): String? =
        if (roomAccess.native(host)) "" else syncAuth.accountId()

    private fun refreshRoomsOn(host: HostProfile) {
        val accountId = roomAccountId(host) ?: return
        viewModelScope.launch {
            val rooms = runCatching { roomAccess.load(host, accountId) }.getOrNull() ?: return@launch
            _state.update { current ->
                current.copy(rooms = (current.rooms.filterNot { it.hostId == host.id } + rooms.map { it.copy(hostId = host.id) })
                    .sortedByDescending { it.updatedAtMs })
            }
        }
    }

    fun openRoom(roomId: String) {
        _state.update {
            it.copy(
                roomId = roomId,
                pinnedSmartSection = null,
                roomHostId = roomHost(roomId)?.id,
                roomEvents = emptyList(),
                roomEventsNextAfter = 0L,
                roomEventsExhausted = false,
                roomEventsError = null,
            )
        }
        loadRoomEvents(older = false)
        roomPoll?.cancel()
        roomPoll = viewModelScope.launch {
            while (_state.value.roomId == roomId) {
                delay(ROOM_POLL_MS)
                if (_state.value.roomId != roomId) break
                pollRoomEvents(roomId)
            }
        }
    }

    private var roomPoll: kotlinx.coroutines.Job? = null

    private suspend fun pollRoomEvents(roomId: String) {
        val current = _state.value
        val host = roomHost(roomId) ?: return
        if (current.roomEventsLoading || current.roomSending || roomAccess.native(host)) return
        val accountId = roomAccountId(host) ?: return
        val page = runCatching { roomAccess.page(host, accountId, roomId) }.getOrNull() ?: return
        _state.update { state ->
            if (state.roomId != roomId || page.events.isEmpty()) return@update state
            state.copy(
                roomEvents = dev.multiprompt.companion.room.RoomMapping.merged(state.roomEvents, page.events),
                roomEventsNextAfter = maxOf(state.roomEventsNextAfter, page.nextAfter),
            )
        }
    }

    fun sendRoomMessage(text: String) {
        val current = _state.value
        val roomId = current.roomId ?: return
        if (current.roomEventsLoading || current.roomSending) return
        val host = roomHost(roomId) ?: return
        val accountId = roomAccountId(host) ?: return
        _state.update { it.copy(roomEventsError = null, roomSending = true) }
        viewModelScope.launch {
            runCatching { roomAccess.post(host, accountId, roomId, text) }
                .onFailure { failure ->
                    val code = (failure as? dev.multiprompt.companion.room.RoomFailure)?.code
                    _state.update { it.copy(roomSending = false, roomEventsError = failure.hubVersionNotice() ?: roomSendError(code)) }
                    return@launch
                }
            slashSkillUsage.record(SlashSkillFrecency.extractSentSlashCommands(text))
            _state.update { it.copy(roomSending = false, roomSent = it.roomSent + 1) }
            if (roomAccess.native(host)) return@launch
            pollRoomEvents(roomId)
        }
    }

    fun closeRoom() {
        roomPoll?.cancel()
        roomPoll = null
        _state.update {
            it.copy(roomId = null, roomHostId = null, roomEvents = emptyList(), roomEventsNextAfter = 0L, roomEventsExhausted = false, roomEventsError = null)
        }
    }

    fun loadOlderRoomEvents() = loadRoomEvents(older = true)

    private fun loadRoomEvents(older: Boolean) {
        val current = _state.value
        val roomId = current.roomId ?: return
        if (current.roomEventsLoading) return
        val host = roomHost(roomId) ?: return
        if (older && (current.roomEventsExhausted || roomAccess.native(host))) return
        val accountId = roomAccountId(host) ?: return
        _state.update { it.copy(roomEventsLoading = true, roomEventsError = null) }
        viewModelScope.launch {
            val page = runCatching { roomAccess.page(host, accountId, roomId) }.getOrElse { failure ->
                _state.update { it.copy(roomEventsLoading = false, roomEventsError = failure.userMessage() ?: "Could not load room messages") }
                return@launch
            }
            _state.update { state ->
                state.copy(
                    roomEvents = dev.multiprompt.companion.room.RoomMapping.merged(state.roomEvents, page.events),
                    roomEventsNextAfter = page.nextAfter,
                    roomEventsLoading = false,
                    roomEventsExhausted = roomAccess.native(host) || page.events.isEmpty(),
                )
            }
        }
    }

    fun openRoomEditor(roomId: String? = null) {
        val current = _state.value
        val room = current.rooms.firstOrNull { it.id == roomId }
        val host = roomHost(roomId)?.takeIf { roomAccess.native(it) }
            ?: RoomHosts.candidates(current.accountHosts.values, current.hosts).firstOrNull { roomAccess.native(it) }
            ?: return
        val candidates = roomEditorCandidates(host, room)
        _state.update {
            it.copy(
                roomEditor = dev.multiprompt.companion.room.RoomEditorTarget(
                    hostId = host.id,
                    hostLabel = host.label,
                    roomId = room?.id,
                    name = room?.name.orEmpty(),
                    members = room?.members?.map { member -> member.id }.orEmpty(),
                    candidates = candidates,
                ),
                roomEditorError = null,
                roomEditorSaving = false,
            )
        }
    }

    fun dismissRoomEditor() {
        _state.update { it.copy(roomEditor = null, roomEditorError = null, roomEditorSaving = false) }
    }

    private fun roomEditorCandidates(host: HostProfile, room: dev.multiprompt.companion.room.RoomEntry?): List<dev.multiprompt.companion.room.RoomCandidate> =
        dev.multiprompt.companion.room.RoomMembers.candidates(
            host,
            _state.value.hosts,
            _state.value.sessions,
            room?.members.orEmpty(),
        )

    fun createRoom(name: String, memberSessionIds: List<String>) {
        val editor = _state.value.roomEditor ?: return
        val host = _state.value.hosts.firstOrNull { it.id == editor.hostId } ?: return
        if (!dev.multiprompt.companion.room.RoomDraft.valid(name, memberSessionIds)) {
            _state.update { it.copy(roomEditorError = dev.multiprompt.companion.room.RoomDraft.nameError(name) ?: dev.multiprompt.companion.room.RoomDraft.MEMBERS_REQUIRED) }
            return
        }
        _state.update { it.copy(roomEditorSaving = true, roomEditorError = null) }
        viewModelScope.launch {
            runCatching { roomAccess.create(host, name, memberSessionIds) }
                .onSuccess { created ->
                    _state.update { current ->
                        current.copy(
                            rooms = (current.rooms.filterNot { it.id == created.id && it.hostId == host.id } + created.copy(hostId = host.id))
                                .sortedByDescending { it.updatedAtMs },
                            roomEditor = null,
                            roomEditorSaving = false,
                            roomEditorError = null,
                        )
                    }
                    openRoom(created.id)
                }
                .onFailure { failure ->
                    _state.update { it.copy(roomEditorSaving = false, roomEditorError = failure.userMessage() ?: "Could not create the room") }
                }
        }
    }

    fun updateRoom(name: String, memberSessionIds: List<String>) {
        val editor = _state.value.roomEditor ?: return
        val roomId = editor.roomId ?: return
        val host = _state.value.hosts.firstOrNull { it.id == editor.hostId } ?: return
        val renamed = dev.multiprompt.companion.room.RoomDraft.renamed(name, memberSessionIds)
        if (renamed == null) {
            _state.update { it.copy(roomEditorError = dev.multiprompt.companion.room.RoomDraft.nameError(name) ?: dev.multiprompt.companion.room.RoomDraft.MEMBERS_REQUIRED) }
            return
        }
        _state.update { it.copy(roomEditorSaving = true, roomEditorError = null) }
        viewModelScope.launch {
            runCatching { roomAccess.update(host, roomId, renamed, memberSessionIds) }
                .onSuccess { updated ->
                    _state.update { current ->
                        current.copy(
                            rooms = (current.rooms.filterNot { it.id == updated.id && it.hostId == host.id } + updated.copy(hostId = host.id))
                                .sortedByDescending { it.updatedAtMs },
                            roomEditor = null,
                            roomEditorSaving = false,
                            roomEditorError = null,
                        )
                    }
                }
                .onFailure { failure ->
                    _state.update { it.copy(roomEditorSaving = false, roomEditorError = failure.userMessage() ?: "Could not save the room") }
                }
        }
    }

    fun deleteRoom() {
        val editor = _state.value.roomEditor ?: return
        val roomId = editor.roomId ?: return
        val host = _state.value.hosts.firstOrNull { it.id == editor.hostId } ?: return
        _state.update { it.copy(roomEditorSaving = true, roomEditorError = null) }
        viewModelScope.launch {
            runCatching { roomAccess.delete(host, roomId) }
                .onSuccess {
                    if (_state.value.roomId == roomId) closeRoom()
                    _state.update { current ->
                        current.copy(
                            rooms = current.rooms.filterNot { it.id == roomId && it.hostId == host.id },
                            roomEditor = null,
                            roomEditorSaving = false,
                            roomEditorError = null,
                        )
                    }
                }
                .onFailure { failure ->
                    _state.update { it.copy(roomEditorSaving = false, roomEditorError = failure.userMessage() ?: "Could not delete the room") }
                }
        }
    }

    private fun applyRoomEvent(hostId: String, event: MultibotProtocol.Event) {
        _state.update { current ->
            val rooms = dev.multiprompt.companion.room.RoomMapping.apply(current.rooms, event, hostId) ?: return@update current
            val thread = if (event is MultibotProtocol.Event.RoomMessageAppend && event.roomId == current.roomId) {
                val mapped = dev.multiprompt.companion.room.RoomMapping.event(event.message)
                if (current.roomEvents.any { it.id == mapped.id }) current.roomEvents
                else dev.multiprompt.companion.room.RoomMapping.merged(current.roomEvents, listOf(mapped))
            } else current.roomEvents
            if (event is MultibotProtocol.Event.RoomDeleted && event.roomId == current.roomId) {
                roomPoll?.cancel()
                current.copy(rooms = rooms, roomId = null, roomHostId = null, roomEvents = emptyList())
            } else {
                current.copy(rooms = rooms, roomEvents = thread)
            }
        }
    }

    fun refresh() {
        onUserInteraction()
        refreshSessions(silent = false)
    }

    private fun refreshSessions(silent: Boolean): kotlinx.coroutines.Job? {
        if (sessionRefreshJob?.isActive == true || _state.value.refreshing) return null
        val snapshot = _state.value.hosts
        if (snapshot.isEmpty()) return null
        val interaction = inboxInteraction.value
        return viewModelScope.launch {
            try {
                val cachedByHost = if (silent) emptyMap() else {
                    _state.update { it.copy(refreshing = true) }
                    withContext(Dispatchers.IO) { snapshot.associate { host -> host.id to sessionCache.load(host.id) } }
                }
                val results = mutableMapOf<String, HostRefresh>()
                if (!silent) {
                    _state.update { applyRefresh(it, snapshot, cachedByHost, emptyMap(), final = false) }
                    openPendingNotificationSession()
                }
                snapshot.map { host ->
                    async {
                        val result = runCatching { sessionLister(host) }
                            .fold(
                                onSuccess = { HostRefresh(host.id, it.sessions, it.etaStates) },
                                onFailure = { throwable ->
                                    if (throwable is CancellationException) throw throwable
                                    HostRefresh(
                                        hostId = host.id,
                                        error = throwable.message ?: "SSH failed",
                                        hostKey = (throwable as? SshProblem.HostKeyRequired)?.presented,
                                    )
                                },
                            )
                        if (result.error == null) sessionReads.seedHostHistoryRead(host.id, result.sessions.filter { it.isMultibot })
                        results[host.id] = result
                        if (!silent && RefreshMerge.publishesWhileWaiting(snapshot.size, results.size)) {
                            _state.update { applyRefresh(it, snapshot, cachedByHost, results, final = false) }
                        }
                    }
                }.awaitAll()
                val changed = results != lastSessionResults
                results.values.filter { it.error == null && it != lastSessionResults[it.hostId] }.forEach { result ->
                    sessionCache.save(result.hostId, result.sessions)
                }
                val settled = results.filterKeys { hostId -> _state.value.hosts.any { it.id == hostId } }
                if (!silent || changed || _state.value.archivedSessionKeys.isNotEmpty()) {
                    _state.update { applyRefresh(it, snapshot, cachedByHost, settled, final = true) }
                }
                lastSessionResults = settled.toMap()
                if (!silent) {
                    sessionRefreshIntervalMs = SESSION_REFRESH_INTERVAL_MS
                } else {
                    sessionRefreshIntervalMs = if (changed || interaction != inboxInteraction.value) {
                        SESSION_REFRESH_INTERVAL_MS
                    } else {
                        (sessionRefreshIntervalMs * 2).coerceAtMost(MAX_SESSION_REFRESH_INTERVAL_MS)
                    }
                }
                markInboxReady()
                openPendingNotificationSession()
                pendingNotificationKey = null
                syncReplyNotifications()
                warmRecentHistories()
            } finally {
                if (!silent && sessionRefreshJob?.isActive != true) _state.update { it.copy(refreshing = false) }
                sessionRefreshJob = null
            }
            if (trustRefreshQueued) {
                trustRefreshQueued = false
                refresh()
            }
        }.also { sessionRefreshJob = it }
    }

    private fun markInboxReady() {
        if (inboxReadyMarked || _state.value.sessions.isEmpty()) return
        inboxReadyMarked = true
        if (BuildConfig.DEBUG) Log.i(MultipromptApplication.STARTUP_TAG, "inbox-ready")
    }

    private fun recentPrefetchSessions(state: AppUiState): List<TmuxSession> {
        val open = warmReaders.keys + listOfNotNull(state.readerSession?.let { SessionReadStore.key(it.hostId, it.name) })
        return state.sessions
            .filter { !it.isMultibot && state.hosts.any { host -> host.id == it.hostId && host.backend == HostBackend.LEGACY } && ChatHistoryProtocol.supports(it.agent, it.hostSessionId) && SessionReadStore.key(it.hostId, it.name) !in open }
            .sortedByDescending { maxOf(state.sessionInteractionEpochSeconds[SessionReadStore.key(it.hostId, it.name)] ?: 0L, it.lastActivityEpochSeconds) }
            .take(PREFETCH_SESSIONS)
    }

    private fun warmRecentHistories() {
        if (warmRunning || !foreground.value) return
        val state = _state.value
        val recent = recentPrefetchSessions(state)
        if (recent.isEmpty()) return
        warmRunning = true
        viewModelScope.launch {
            try {
                recent.groupBy { it.hostId }.forEach { (hostId, sessions) ->
                    val host = state.hosts.firstOrNull { it.id == hostId } ?: return@forEach
                    try {
                        historyWarmer(host, sessions)
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                    }
                }
            } finally {
                warmRunning = false
            }
        }
    }

    private fun prefetchRecentHistories() {
        if (prefetchRunning || !foreground.value) return
        val state = _state.value
        val recent = recentPrefetchSessions(state)
        if (recent.isEmpty()) return
        val now = System.currentTimeMillis()
        val due = recent.filter { session ->
            prefetchedActivity[SessionReadStore.key(session.hostId, session.name)] != session.lastActivityEpochSeconds &&
                now - (prefetchedHostAt[session.hostId] ?: 0L) >= PREFETCH_HOST_GAP_MS
        }
        due.forEach { prefetchedActivity[SessionReadStore.key(it.hostId, it.name)] = it.lastActivityEpochSeconds }
        due.mapTo(mutableSetOf()) { it.hostId }.forEach { prefetchedHostAt[it] = now }
        prefetchRunning = true
        viewModelScope.launch {
            try {
                recent.groupBy { it.hostId }.forEach { (hostId, sessions) ->
                    val host = state.hosts.firstOrNull { it.id == hostId } ?: return@forEach
                    try {
                        historyWarmer(host, sessions)
                        val fetch = sessions.filter { it in due }
                        if (fetch.isNotEmpty()) historyPrefetcher(host, fetch)
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                    }
                }
            } finally {
                prefetchRunning = false
            }
        }
    }

    private fun favoriteReplyKeys(state: AppUiState, keys: Set<String>): Set<String> = keys.filterTo(linkedSetOf()) { key ->
        val session = TmuxSession(key.substringBefore("::"), key.substringAfter("::"), 1, 0, 0)
        isFavoriteSession(
            session,
            state.accountLayout,
            state.accountHosts,
            state.syncedFavoriteSessionKeys,
            state.syncedUnfavoritedSessionKeys,
        )
    }

    private fun urgentReplyKeysNow(state: AppUiState): Set<String> {
        val mapping = AccountHostMap.resolve(state.hosts, accountStore.hostOverrides())
        val dissolved = state.dissolvedSessions.mapTo(HashSet()) { it.key }
        val now = System.currentTimeMillis()
        return AccountHostMap.withAccountSessions(state.sessions, state.accountLayout, mapping)
            .filterTo(linkedSetOf()) { session ->
                val key = SessionReadStore.key(session.hostId, session.name)
                val lifecycle = state.sessionLifecycles[key]
                ReplyNotificationPolicy.urgencyKey(
                    waitingForPermission = session.multibotWaitingForPermission,
                    escalation = session.multibotEscalation,
                    muted = isMutedSession(session, state.accountLayout, mapping, state.syncedMutedSessionKeys, state.syncedUnmutedSessionKeys),
                    inboxExcluded = key in state.archivedSessionKeys || session.multibotArchived,
                    dissolved = key in dissolved || lifecycle?.dissolved == true,
                    hibernating = key in state.syncedHibernatedSessionKeys || lifecycle?.isHibernating(now) == true,
                )
            }
            .mapTo(linkedSetOf()) { SessionReadStore.key(it.hostId, it.name) }
    }

    private fun syncReplyNotifications() {
        val state = _state.value
        val front = if (foreground.value) {
            (state.terminalSession ?: state.readerSession)?.let { SessionReadStore.key(it.hostId, it.name) }
        } else {
            null
        }
        val active = ReplyNotifier.activeKeys(app)
        val urgent = urgentReplyKeysNow(state)
        val previous = urgentReplyKeys
        urgentReplyKeys = urgent
        val plan = ReplyNotificationPolicy.plan(
            replyNotificationsBaselined,
            state.repliedSessionKeys + (urgent - previous),
            state.unreadCounts,
            front,
            active,
            favoriteReplyKeys(state, state.unreadCounts.keys + active),
            urgent,
        )
        replyNotificationsBaselined = true
        _state.update { it.copy(repliedSessionKeys = emptySet()) }
        ReplyNotifier.cancel(app, plan.cancel)
        plan.notify.forEach { key ->
            val session = state.sessions.firstOrNull { SessionReadStore.key(it.hostId, it.name) == key } ?: return@forEach
            val urgent = ReplyNotificationPolicy.urgentText(session.multibotWaitingForPermission, session.multibotEscalation, null)
            val favorite = key in favoriteReplyKeys(state, setOf(key))
            if (urgent == null && !favorite) return@forEach
            if (session.isMultibot || state.hosts.any { it.id == session.hostId && it.backend == HostBackend.MULTIBOT } || !ChatHistoryProtocol.supports(session.agent, session.hostSessionId)) {
                urgent?.let { ReplyNotifier.show(app, session.hostId, session.name, session.displayName, it) }
                return@forEach
            }
            val host = state.hosts.firstOrNull { it.id == session.hostId } ?: return@forEach
            viewModelScope.launch {
                val history = try {
                    notificationHistoryReader(host, session)
                } catch (failure: Exception) {
                    if (failure is kotlinx.coroutines.CancellationException) throw failure
                    null
                }
                val current = _state.value
                val front = if (foreground.value) current.terminalSession ?: current.readerSession else null
                if (current.sessions.none { it.hostId == session.hostId && it.name == session.name && it.replyActivityEpochSeconds == session.replyActivityEpochSeconds }) return@launch
                if (key == front?.let { SessionReadStore.key(it.hostId, it.name) }) return@launch
                val alert = ReplyNotificationPolicy.urgentText(session.multibotWaitingForPermission, session.multibotEscalation, history)
                if (alert != null) {
                    ReplyNotifier.show(app, session.hostId, session.name, session.displayName, alert)
                    return@launch
                }
                if (key !in favoriteReplyKeys(current, setOf(key)) || (current.unreadCounts[key] ?: 0) <= 0) return@launch
                val reply = history?.let(ReplyNotificationPolicy::text) ?: return@launch
                ReplyNotifier.show(app, session.hostId, session.name, session.displayName, reply)
            }
        }
    }

    fun openSessionFromNotification(hostId: String, sessionName: String) {
        pendingNotificationKey = SessionReadStore.key(hostId, sessionName)
        openPendingNotificationSession()
    }

    private fun openPendingNotificationSession() {
        val key = pendingNotificationKey ?: return
        val session = _state.value.sessions.firstOrNull { SessionReadStore.key(it.hostId, it.name) == key } ?: return
        pendingNotificationKey = null
        openReader(session, userInitiated = true)
    }

    private fun applyRefresh(
        current: AppUiState,
        snapshot: List<HostProfile>,
        cachedByHost: Map<String, List<TmuxSession>>,
        answered: Map<String, HostRefresh>,
        final: Boolean,
    ): AppUiState {
        val results = snapshot.mapNotNull { answered[it.id] }
            .filter { result -> current.hosts.any { it.id == result.hostId } }
        val merged = RefreshMerge.merge(
            hostIds = current.hosts.map { it.id },
            currentSessions = current.sessions,
            cachedByHost = cachedByHost,
            results = answered.mapValues { (_, result) -> RefreshMerge.HostResult(result.sessions, result.error) },
            final = final,
            currentUpdatingHostIds = current.updatingHostIds,
        )
        val sessions = RefreshMerge.stabilizeHostedIdentity(current.sessions, merged.sessions, final).map { session ->
            sessionReads.displayName(session)?.let { session.copy(title = it) } ?: session
        }
        val mapping = AccountHostMap.resolve(current.hosts, accountStore.hostOverrides())
        val legacyAssignments: Map<String, String> = if (isMultibotSynced(current)) emptyMap()
        else AccountHostMap.workspaceAssignments(sessions, current.accountLayout, mapping)
        val sessionWorkspaceIds = legacyAssignments + current.syncedSessionWorkspaces
        val interactionEpochSeconds = current.sessionInteractionEpochSeconds + sessions
            .mapNotNull { session ->
                sessionReads.lastInteractedAt(session).takeIf { it > 0 }?.let {
                    SessionReadStore.key(session.hostId, session.name) to it
                }
            }
            .toMap()
        val idleObservations = if (!final) current.waitingIdleObservations else sessions.mapNotNull { session ->
            val key = SessionReadStore.key(session.hostId, session.name)
            val observations = if (SessionWake.idleObservation(session, sessionReads.archivedAt(session))) {
                ((current.waitingIdleObservations[key] ?: 0) + 1).coerceAtMost(IDLE_OBSERVATIONS_TO_RELEASE)
            } else {
                0
            }
            observations.takeIf { it > 0 }?.let { key to it }
        }.toMap()
        val needsAttentionNow = AccountHostMap.withAccountSessions(sessions, current.accountLayout, mapping)
            .filter { session ->
                val key = SessionReadStore.key(session.hostId, session.name)
                SessionWake.needsAttention(
                    session = session,
                    archivedAtEpochSeconds = sessionReads.archivedAt(session),
                    replyWaitingNow = SessionWake.waitingForReplyNow(session),
                ) || (idleObservations[key] ?: 0) >= IDLE_OBSERVATIONS_TO_RELEASE
            }
            .mapTo(mutableSetOf()) { SessionReadStore.key(it.hostId, it.name) }
        val archivedKeys = AccountHostMap.withAccountSessions(sessions, current.accountLayout, mapping)
            .filter { session ->
                sessionReads.isArchived(
                    session,
                    needsAttention = SessionReadStore.key(session.hostId, session.name) in needsAttentionNow,
                    restoreReleased = false,
                )
            }
            .mapTo(mutableSetOf()) { SessionReadStore.key(it.hostId, it.name) }
        if (final) sessions.forEach { session ->
            val key = SessionReadStore.key(session.hostId, session.name)
            if (key in archivedKeys || sessionReads.archivedAt(session) == null) return@forEach
            val woke = session.isMultibot && SessionReadStore.waitingForReply(session)
            sessionReads.restore(session)
            if (woke && !sessionReads.isUnread(session)) sessionReads.markUnread(session, preserveReadBoundary = true)
        }
        val orderedWorkspaces = workspaceModels(current, current.workspaces.map { it.name })
        val workspaceSplitIds = listOf(null) + orderedWorkspaces.map { it.id }
        val selectedWorkspaceId = current.copy(workspaceSplitIds = workspaceSplitIds).withVisibleSelection().selectedWorkspaceId
        val etaNow = System.currentTimeMillis()
        val sessionEtas = results
            .filter { it.error == null }
            .flatMap { result ->
                result.etaStates.mapNotNull { (name, state) ->
                    SessionReadStore.key(result.hostId, name) to state.toEta(etaNow)
                }
            }
            .toMap()
        val frontKey = if (foreground.value) (current.terminalSession ?: current.readerSession)?.let {
            SessionReadStore.key(it.hostId, it.name)
        } else null
        val frontUnread = sessions.filter { SessionReadStore.key(it.hostId, it.name) == frontKey && sessionReads.isUnread(it) }
        val front = frontUnread.firstOrNull()
        val pinnedSmartSection = if (front == null) current.pinnedSmartSection
        else pinnedSectionBeforeRead(current, front, archivedKeys, mapping)
        frontUnread.forEach(sessionReads::markRead)
        val unreadKeys = computeUnreadSessionKeys(sessions, archivedKeys, current, mapping)
        val replied = mutableSetOf<String>()
        val unreadCounts = sessions.associate { session ->
            val key = SessionReadStore.key(session.hostId, session.name)
            val stored = sessionReads.unreadCountState(session)
            val unread = sessionReads.isUnread(session)
            val counted = if (answered[session.hostId]?.error == null && session.hostId in answered) UnreadCount.step(
                stored,
                activity = session.replyActivityEpochSeconds,
                waiting = (session.isMultibot && key in unreadKeys) || SessionReadStore.waitingForReply(session),
                unread = unread,
            ) else stored
            if (counted != stored) sessionReads.saveUnreadCountState(session, counted)
            if (counted.count > stored.count) replied += key
            key to UnreadCount.displayed(
                counted.count,
                key in unreadKeys && key !in current.syncedInboxExcludedSessionKeys,
            )
        }
        return reapplySyncedSnapshot(current.copy(
            sessions = sessions,
            sessionEtas = if (final) sessionEtas else current.sessionEtas + sessionEtas,
            accountHosts = mapping,
            readerSession = current.readerSession?.let { open ->
                val tab = current.accountLayout?.let { AccountHostMap.tabFor(open, it, mapping) }
                tab?.let { AccountHostMap.sessionFor(it, sessions, mapping, current.accountLayout) }
                    ?: sessions.firstOrNull { it.hostId == open.hostId && it.name == open.name } ?: open
            },
            terminalSession = current.terminalSession?.let { open ->
                val tab = current.accountLayout?.let { AccountHostMap.tabFor(open, it, mapping) }
                tab?.let { AccountHostMap.sessionFor(it, sessions, mapping, current.accountLayout) }
                    ?: sessions.firstOrNull { it.hostId == open.hostId && it.name == open.name } ?: open
            },
            pinnedSmartSection = pinnedSmartSection,
            hostErrors = results.mapNotNull { result ->
                result.error?.let { result.hostId to it }
            }.toMap(),
            cachedHostIds = merged.cachedHostIds,
            updatingHostIds = merged.updatingHostIds,
            pendingHostKeys = current.pendingHostKeys.filterKeys { hostId ->
                hostId !in answered && current.hosts.any { it.id == hostId }
            } + results.mapNotNull { result ->
                val host = current.configuredHosts.firstOrNull { it.id == result.hostId } ?: return@mapNotNull null
                result.hostKey?.takeUnless { key ->
                    (host.hostKeyType == key.type && host.hostKeyFingerprint == key.fingerprint) ||
                        host.dismissedHostKeyFingerprint == "${key.type} ${key.fingerprint}"
                }?.let { result.hostId to it }
            }.toMap(),
            unreadSessionKeys = unreadKeys,
            unreadCounts = unreadCounts,
            repliedSessionKeys = current.repliedSessionKeys + replied,
            archivedSessionKeys = archivedKeys,
            reminderDueSessionKeys = sessionReads.dueReminderKeys(),
            workspaces = orderedWorkspaces,
            workspaceSplitIds = workspaceSplitIds,
            selectedWorkspaceId = selectedWorkspaceId,
            workspaceSelectionInitialized = orderedWorkspaces.isNotEmpty() ||
                current.workspaceSelectionInitialized,
            sessionWorkspaceIds = sessionWorkspaceIds,
            sessionInteractionEpochSeconds = interactionEpochSeconds,
            pinnedSessionKeys = if (final) pinnedChats.prune(
                results.filter { it.error == null }.associate { result -> result.hostId to result.sessions.map { it.name } },
            ) else current.pinnedSessionKeys,
            allPinnedSessionKeys = if (final) pinnedChats.loadAll() else current.allPinnedSessionKeys,
            waitingIdleObservations = if (final) idleObservations.filterKeys { it in archivedKeys }
                else current.waitingIdleObservations,
            refreshing = !final,
        ))
    }

    private fun computeUnreadSessionKeys(
        sessions: List<TmuxSession>,
        archivedKeys: Set<String>,
        state: AppUiState,
        mapping: Map<Int, HostProfile>,
    ): Set<String> = sessions
        .filterNot { isInboxExcludedSession(it, state.syncedInboxExcludedSessionKeys) }
        .filterNot {
            isMutedSession(
                it,
                state.accountLayout,
                mapping,
                state.syncedMutedSessionKeys,
                state.syncedUnmutedSessionKeys,
            )
        }
        .filter { SessionReadStore.key(it.hostId, it.name) !in archivedKeys }
        .filter { session ->
            if (session.isMultibot) sessionReads.isUnread(session)
            else SessionReadStore.waitingForReply(session) && sessionReads.isUnread(session)
        }
        .mapTo(mutableSetOf()) { SessionReadStore.key(it.hostId, it.name) }

    private fun warmReader(key: String, create: () -> SessionReaderConnection): SessionReaderConnection {
        sweepWarmReaders(except = key)
        val existing = warmReaders[key]
        val reader = if (existing != null && existing.state.value.status != ReaderStatus.Closed) {
            existing
        } else {
            existing?.close()
            create().also { it.start() }
        }
        warmReaders.remove(key)
        warmReaders[key] = reader
        warmReaderTouchedAt[key] = System.currentTimeMillis()
        while (warmReaders.size > MAX_WARM_READERS) {
            val oldest = warmReaders.keys.first()
            if (oldest == key) break
            warmReaders.remove(oldest)?.close()
            warmReaderTouchedAt.remove(oldest)
        }
        return reader
    }

    private fun sweepWarmReaders(except: String? = null) {
        val now = System.currentTimeMillis()
        warmReaders.keys.toList().forEach { key ->
            if (key == except || key == _state.value.readerSession?.let {
                    SessionReadStore.key(it.hostId, it.name)
                }
            ) {
                return@forEach
            }
            if (now - (warmReaderTouchedAt[key] ?: 0) >= READER_CACHE_TTL_MS) {
                warmReaders.remove(key)?.close()
                warmReaderTouchedAt.remove(key)
            }
        }
    }

    private fun closeWarmReaders(hostId: String) {
        val prefix = SessionReadStore.key(hostId, "")
        warmReaders.keys.filter { it.startsWith(prefix) }.forEach { key ->
            warmReaders.remove(key)?.close()
            warmReaderTouchedAt.remove(key)
        }
    }

    private fun closeWarmReaders() {
        warmReaders.values.forEach { it.close() }
        warmReaders.clear()
        warmReaderTouchedAt.clear()
    }

    fun openReader(session: TmuxSession, userInitiated: Boolean = false) {
        if (session.isMultibot && session.multibotAgent == "shell") { openTerminal(session, userInitiated); return }
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: return
        if (host.backend == HostBackend.MULTIBOT && !session.isMultibot) { rejectMultibot(host.id); return }
        val swipeOrder = _state.value.readerSwipeOrder.ifEmpty {
            inboxTopToBottom(_state.value).map { SessionReadStore.key(it.hostId, it.name) }
        }
        val pinned = capturePinnedSmartSection(_state.value, session, System.currentTimeMillis())
        noteSessionInteraction(session)
        val unreadMessageKey = sessionReads.unreadMessageKey(session)
        val unreadSince = if (unreadMessageKey == null && sessionReads.isUnread(session)) sessionReads.readAt(session).takeIf { it > 0L } else null
        sessionReads.markRead(session)
        val key = SessionReadStore.key(session.hostId, session.name)
        ReplyNotifier.cancel(app, key)
        _state.value.terminal?.close()
        warmReaders[key]?.takeUnless { it.matches(host, session.agent, session.hostSessionId) }?.let {
            warmReaders.remove(key)
            warmReaderTouchedAt.remove(key)
            it.close()
        }
        val reader = warmReader(key) {
            SessionReaderConnection(
                repository = ssh,
                host = host,
                tmuxSessionName = session.name,
                agent = session.agent,
                historyScript = app.chatHistoryScript,
                historyCache = app.chatHistoryCache,
                messageJournal = app.messageJournal,
                messageGate = app.messageGate,
                hostSessionId = session.hostSessionId,
                multibotSession = session.takeIf { host.backend == HostBackend.MULTIBOT },
                multibotConnection = if (host.backend == HostBackend.MULTIBOT) multibotConnection(host) else null,
            ).also { connection ->
                if (session.isMultibot || ChatHistoryProtocol.supports(session.agent, session.hostSessionId)) {
                    connection.chatHistory(session.agent, session.workingDirectory)
                }
            }
        }
        if (session.isMultibot || ChatHistoryProtocol.supports(session.agent, session.hostSessionId)) reader.chatHistory(session.agent, session.workingDirectory)
        _state.update {
            it.copy(
                terminal = null,
                terminalSession = null,
                reader = reader,
                readerSession = session,
                pinnedSmartSection = pinned,
                readerUnreadMessageKey = unreadMessageKey,
                readerUnreadSince = unreadSince,
                readerNotice = null,
                sessionActionError = null,
                userSelectedSessionKey = key.takeIf { userInitiated },
                readerSwipeOrder = swipeOrder,
                unreadSessionKeys = it.unreadSessionKeys - key,
                unreadCounts = it.unreadCounts - key,
            )
        }
        if (ChatHistoryProtocol.supports(session.agent, session.hostSessionId)) {
            prefetchRecentHistories()
        }
    }

    fun markReaderRead() {
        val session = _state.value.readerSession ?: return
        sessionReads.markRead(session)
        val key = SessionReadStore.key(session.hostId, session.name)
        ReplyNotifier.cancel(app, key)
        _state.update { it.copy(readerUnreadMessageKey = null, readerUnreadSince = null, unreadSessionKeys = it.unreadSessionKeys - key, unreadCounts = it.unreadCounts - key) }
    }

    fun markReaderUnreadFrom(messageKey: String) {
        val session = _state.value.readerSession ?: return
        sessionReads.markUnreadFrom(session, messageKey)
        markSessionUnread(session)
        _state.update { it.copy(readerUnreadMessageKey = messageKey, readerUnreadSince = null) }
    }

    fun markSessionUnread(session: TmuxSession) {
        sessionReads.markUnread(session)
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update {
            it.copy(
                unreadSessionKeys = it.unreadSessionKeys + key,
                unreadCounts = it.unreadCounts + (key to sessionReads.unreadCountState(session).count),
            )
        }
    }

    fun archiveSession(session: TmuxSession) {
        sessionReads.archive(session)
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update {
            it.copy(
                archivedSessionKeys = it.archivedSessionKeys + key,
                unreadSessionKeys = it.unreadSessionKeys - key,
                unreadCounts = it.unreadCounts - key,
            )
        }
    }

    fun archiveSessionUntil(session: TmuxSession, resumeAtEpochSeconds: Long?) {
        hibernateSession(
            session = session,
            indefinitely = resumeAtEpochSeconds == null,
            remindAtMs = resumeAtEpochSeconds?.times(1000),
            note = null,
            wakeOnReply = false,
        )
    }

    fun hibernateSession(
        session: TmuxSession,
        indefinitely: Boolean,
        remindAtMs: Long?,
        note: String?,
        wakeOnReply: Boolean,
    ) {
        val key = SessionReadStore.key(session.hostId, session.name)
        sessionReads.restore(session)
        _state.update { current ->
            val record = SessionLifecycle(
                hibernatedIndefinitely = indefinitely,
                remindAtMs = if (indefinitely) null else remindAtMs,
                hibernateWakeOnReply = wakeOnReply,
                reminderNote = SessionLifecycle.cleanNote(note),
                wokeAtMs = current.sessionLifecycles[key]?.wokeAtMs,
            )
            sessionReads.saveLifecycle(key, record.toJson())
            current.copy(
                sessionLifecycles = current.sessionLifecycles + (key to record),
                archivedSessionKeys = current.archivedSessionKeys - key,
                unreadSessionKeys = current.unreadSessionKeys - key,
                unreadCounts = current.unreadCounts - key,
            )
        }
    }

    fun hibernateSessionIndefinitely(session: TmuxSession, wakeOnReply: Boolean, note: String?) {
        hibernateSession(session, indefinitely = true, remindAtMs = null, note = note, wakeOnReply = wakeOnReply)
    }

    fun wakeSession(session: TmuxSession) {
        val key = SessionReadStore.key(session.hostId, session.name)
        sessionReads.restore(session)
        sessionReads.cancelReminder(session)
        _state.update { current ->
            val woken = (current.sessionLifecycles[key] ?: SessionLifecycle.NONE).wake(System.currentTimeMillis())
            sessionReads.saveLifecycle(key, woken.toJson())
            current.copy(
                sessionLifecycles = current.sessionLifecycles + (key to woken),
                archivedSessionKeys = current.archivedSessionKeys - key,
                syncedHibernatedSessionKeys = current.syncedHibernatedSessionKeys - key,
                unreadSessionKeys = current.unreadSessionKeys - key,
                unreadCounts = current.unreadCounts - key,
            )
        }
    }

    fun dissolveMultibotSession(session: TmuxSession) {
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update { current ->
            val dissolved = (current.sessionLifecycles[key] ?: SessionLifecycle.NONE)
                .copy(dissolvedAtMs = System.currentTimeMillis())
            sessionReads.saveLifecycle(key, dissolved.toJson())
            current.copy(sessionLifecycles = current.sessionLifecycles + (key to dissolved))
        }
        setMultibotArchived(session, archived = true, killProcess = true)
    }

    private fun setMultibotArchived(session: TmuxSession, archived: Boolean, killProcess: Boolean = false) {
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: return
        if (!session.isMultibot) return
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null) }
            runCatching {
                val connection = multibotConnection(host)
                if (archived) connection.archiveSession(session, killProcess) else connection.unarchiveSession(session.multibotSessionId)
            }.onSuccess { event ->
                if (!event.archived) sessionReads.restore(session)
                val key = SessionReadStore.key(session.hostId, session.name)
                _state.update { current ->
                    current.copy(
                        sessions = current.sessions.map {
                            if (it.hostId == session.hostId && it.name == session.name) {
                                it.copy(multibotArchived = event.archived, multibotArchiveKillProcess = event.archived && killProcess)
                            } else {
                                it
                            }
                        },
                        readerSession = current.readerSession?.let {
                            if (it.hostId == session.hostId && it.name == session.name) {
                                it.copy(multibotArchived = event.archived, multibotArchiveKillProcess = event.archived && killProcess)
                            } else {
                                it
                            }
                        },
                        archivedSessionKeys = if (!event.archived) current.archivedSessionKeys - key else current.archivedSessionKeys,
                    )
                }
                sessionCache.save(host.id, _state.value.sessions.filter { it.hostId == host.id })
                if (killProcess && _state.value.readerSession?.let { it.hostId == session.hostId && it.name == session.name } == true) closeReader()
                refresh()
            }.onFailure { failure ->
                _state.update { it.copy(sessionActionError = failure.userMessage() ?: "Could not update the session") }
            }
        }
    }

    fun restoreSession(session: TmuxSession) {
        if (session.isMultibot && session.multibotArchived) {
            clearDissolved(session)
            setMultibotArchived(session, archived = false)
            return
        }
        clearDissolved(session)
        sessionReads.restore(session)
        sessionReads.cancelReminder(session)
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update { current ->
            val kept = current.sessionLifecycles[key]?.takeUnless { it.hasNothingLeft() }
            if (kept == null) sessionReads.clearLifecycle(key) else sessionReads.saveLifecycle(key, kept.toJson())
            current.copy(
                archivedSessionKeys = current.archivedSessionKeys - key,
                sessionLifecycles = if (kept == null) current.sessionLifecycles - key
                else current.sessionLifecycles + (key to kept),
            )
        }
    }

    private fun clearDissolved(session: TmuxSession) {
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update { current ->
            val dissolved = current.sessionLifecycles[key]?.takeIf { it.dissolved } ?: return@update current
            val cleared = dissolved.copy(dissolvedAtMs = null)
            if (cleared.hasNothingLeft()) sessionReads.clearLifecycle(key) else sessionReads.saveLifecycle(key, cleared.toJson())
            current.copy(
                sessionLifecycles = if (cleared.hasNothingLeft()) current.sessionLifecycles - key
                else current.sessionLifecycles + (key to cleared),
            )
        }
    }

    fun setSessionPinned(session: TmuxSession, pinned: Boolean) {
        val updated = if (pinned) pinnedChats.pin(session) else pinnedChats.unpin(session)
        _state.update { it.copy(pinnedSessionKeys = updated) }
    }

    fun setSessionPinnedInAll(session: TmuxSession, pinned: Boolean) {
        val updated = if (pinned) pinnedChats.pinInAll(session) else pinnedChats.unpinInAll(session)
        _state.update { it.copy(allPinnedSessionKeys = updated) }
    }

    fun toggleArchivedSessions() {
        _state.update {
            it.copy(
                sessionBucket = when (it.sessionBucket) {
                    SessionBucket.OPEN -> SessionBucket.WAITING
                    SessionBucket.WAITING -> SessionBucket.ARCHIVE
                    SessionBucket.ARCHIVE -> SessionBucket.DISSOLVED
                    SessionBucket.DISSOLVED -> SessionBucket.OPEN
                },
            )
        }
    }

    fun setUnreadOnly(enabled: Boolean) {
        sessionReads.setUnreadOnly(enabled)
        _state.update { it.copy(unreadOnly = enabled, pinnedSmartSection = null) }
    }

    fun selectSessionBucket(bucket: SessionBucket) {
        sessionReads.setSessionBucket(bucket.name)
        _state.update { it.copy(sessionBucket = bucket) }
    }

    fun selectWorkspace(workspaceId: String?) {
        _state.update {
            it.copy(selectedWorkspaceId = if (workspaceId in it.visibleWorkspaceSplitIds) workspaceId else it.fallbackSplitId, workspaceSelectionInitialized = true, pinnedSmartSection = null)
        }
        workspaceStore.saveSelectedSplitId(_state.value.selectedWorkspaceId)
    }

    fun archiveWorkspace(workspaceId: String) {
        if (_state.value.workspaces.none { it.id == workspaceId }) return
        val archived = workspaceStore.archive(workspaceId)
        _state.update { it.withArchivedWorkspaceIds(archived) }
        workspaceStore.saveSelectedSplitId(_state.value.selectedWorkspaceId)
        noteWorkspaceArchiveChoice(workspaceId, archived = true)
    }

    fun restoreWorkspace(workspaceId: String) {
        val archived = workspaceStore.restore(workspaceId)
        _state.update { it.withArchivedWorkspaceIds(archived) }
        noteWorkspaceArchiveChoice(workspaceId, archived = false)
    }

    private fun noteWorkspaceArchiveChoice(workspaceId: String, archived: Boolean) {
        if (_state.value.syncedWorkspaces.none { it == workspaceId }) return
        workspaceStore.setArchiveOverride(workspaceId, archived)
        stageSyncedLocalChanges()
        if (_state.value.signedIn) syncMultibot(accountGeneration)
    }

    fun noteSessionInteraction(session: TmuxSession) {
        val key = SessionReadStore.key(session.hostId, session.name)
        val at = System.currentTimeMillis() / 1000
        sessionReads.markInteracted(session, at)
        _state.update { current ->
            val interactions = current.sessionInteractionEpochSeconds + (key to at)
            current.copy(
                sessionInteractionEpochSeconds = interactions,
                workspaceSplitIds = listOf(null) + current.workspaces.map { it.id },
            )
        }
    }

    fun stampSessionInput(session: TmuxSession) {
        if (!_state.value.signedIn) return
        val now = System.currentTimeMillis()
        _state.update { current -> current.copy(syncedFrequentActivity = current.syncedFrequentActivity.stamped(session, now)) }
        val pending = pendingLayout
        val tab = pending?.let { AccountHostMap.tabFor(session, it.edited, _state.value.accountHosts) }
        if (pending != null && tab != null) {
            try {
                saveAccountLayout(pending.copy(edited = pending.edited.stampInput(tab.identity, now))) {
                    if (usedStampThrottle.shouldPush(pendingLayout!!)) syncAccount()
                }
            } catch (e: Exception) {
                _state.update { it.copy(accountError = e.message ?: "Could not save session use") }
            }
        } else {
            stageSyncedLocalChanges()
            syncMultibot(accountGeneration)
        }
    }

    private fun recordSessionVisit(session: TmuxSession, startedAt: Long) {
        if (!_state.value.signedIn) return
        _state.update { current -> current.copy(syncedFrequentActivity = current.syncedFrequentActivity.visited(session, startedAt)) }
        val pending = pendingLayout
        val tab = pending?.let { AccountHostMap.tabFor(session, it.edited, _state.value.accountHosts) }
        if (pending != null && tab != null) {
            try {
                saveAccountLayout(pending.copy(edited = pending.edited.recordVisit(tab.identity, startedAt)))
                syncAccount()
            } catch (e: Exception) {
                _state.update { it.copy(accountError = e.message ?: "Could not save session visit") }
            }
        } else {
            stageSyncedLocalChanges()
            syncMultibot(accountGeneration)
        }
    }

    fun setSessionFavorite(session: TmuxSession, favorite: Boolean) {
        if (!_state.value.signedIn) return
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update { current ->
            current.copy(
                syncedFavoriteSessionKeys = if (favorite) current.syncedFavoriteSessionKeys + key
                else current.syncedFavoriteSessionKeys - key,
                syncedUnfavoritedSessionKeys = if (favorite) current.syncedUnfavoritedSessionKeys - key
                else current.syncedUnfavoritedSessionKeys + key,
            )
        }
        val pending = pendingLayout
        val tab = pending?.let { AccountHostMap.tabFor(session, it.edited, _state.value.accountHosts) }
        if (pending != null && tab != null) {
            try {
                saveAccountLayout(pending.copy(edited = pending.edited.setFavorite(tab.identity, favorite)))
            } catch (e: Exception) {
                _state.update { it.copy(accountError = e.message ?: "Could not save the favorite") }
            }
        }
        stageSyncedLocalChanges()
        syncMultibot(accountGeneration)
    }

    fun setSessionMuted(session: TmuxSession, muted: Boolean) {
        if (!_state.value.signedIn) return
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update { current ->
            current.copy(
                syncedMutedSessionKeys = if (muted) current.syncedMutedSessionKeys + key
                else current.syncedMutedSessionKeys - key,
                syncedUnmutedSessionKeys = if (muted) current.syncedUnmutedSessionKeys - key
                else current.syncedUnmutedSessionKeys + key,
            )
        }
        val pending = pendingLayout
        val tab = pending?.let { AccountHostMap.tabFor(session, it.edited, _state.value.accountHosts) }
        if (pending != null && tab != null) {
            try {
                saveAccountLayout(pending.copy(edited = pending.edited.setMuted(tab.identity, muted)))
            } catch (e: Exception) {
                _state.update { it.copy(accountError = e.message ?: "Could not save the mute") }
            }
        }
        stageSyncedLocalChanges()
        syncMultibot(accountGeneration)
    }

    fun setSessionInboxExcluded(session: TmuxSession, excluded: Boolean) {
        if (!_state.value.signedIn) return
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update { current ->
            current.copy(
                syncedInboxExcludedSessionKeys = if (excluded) current.syncedInboxExcludedSessionKeys + key
                else current.syncedInboxExcludedSessionKeys - key,
                syncedInboxIncludedSessionKeys = if (excluded) current.syncedInboxIncludedSessionKeys - key
                else current.syncedInboxIncludedSessionKeys + key,
            )
        }
        stageSyncedLocalChanges()
        syncMultibot(accountGeneration)
    }

    private fun Map<String, SyncFrequentActivity>.stamped(session: TmuxSession, now: Long): Map<String, SyncFrequentActivity> {
        val key = SessionReadStore.key(session.hostId, session.name)
        val current = this[key] ?: SyncFrequentActivity()
        return this + (key to current.copy(lastInputMs = maxOf(current.lastInputMs ?: 0L, now)))
    }

    private fun Map<String, SyncFrequentActivity>.visited(session: TmuxSession, startedAt: Long): Map<String, SyncFrequentActivity> {
        val key = SessionReadStore.key(session.hostId, session.name)
        val current = this[key] ?: SyncFrequentActivity()
        return this + (key to current.copy(visits = mergeFrequentVisits(current.visits, listOf(startedAt))))
    }

    fun moveWorkspaceSplit(workspaceId: String?, delta: Int) {
        if (workspaceId == null || workspaceId in VIEW_SPLIT_IDS) return
        val syncedIndex = _state.value.syncedWorkspaces.indexOf(workspaceId)
        if (syncedIndex >= 0) moveSyncedWorkspaceSplit(syncedIndex, delta)
        if (syncedIndex < 0 || pendingLayout?.edited?.workspaces.orEmpty().contains(workspaceId)) {
            editAccountLayout { layout ->
                val index = layout.workspaces.indexOf(workspaceId)
                if (index < 0) layout else layout.copy(workspaces = layout.workspaces.toMutableList().apply {
                    add((index + delta).coerceIn(indices), removeAt(index))
                })
            }?.let { error -> _state.update { it.copy(accountError = error) } }
        } else {
            syncMultibot(accountGeneration)
        }
    }

    private fun moveSyncedWorkspaceSplit(index: Int, delta: Int) {
        updateSyncedWorkspaces(_state.value.syncedWorkspaces.toMutableList().apply {
            add((index + delta).coerceIn(indices), removeAt(index))
        })
    }

    fun resetWorkspaceSplitOrder() { publishAccountLayout() }

    fun openAdjacentWorkspace(delta: Int) {
        val splits = _state.value.visibleWorkspaceSplitIds
        val index = splits.indexOf(_state.value.selectedWorkspaceId).coerceAtLeast(0)
        selectWorkspace(splits[Math.floorMod(index + delta, splits.size)])
    }

    fun createWorkspace(name: String): String? {
        val trimmed = name.trim()
        val synced = _state.value.syncedWorkspaces
        if (synced.isEmpty()) return editAccountLayout { it.copy(workspaces = it.workspaces + trimmed) }
        val error = when {
            trimmed.isEmpty() -> "Enter a workspace name"
            trimmed in synced || trimmed.length > 32 || trimmed.toByteArray(Charsets.UTF_8).size > 31 ->
                "Workspace names must be unique and at most 31 UTF-8 bytes"
            else -> null
        }
        if (error != null) return error
        updateSyncedWorkspaces(synced + trimmed)
        val pending = pendingLayout
        if (pending != null && pending.edited.workspaces.size < 9) {
            return editAccountLayout { layout ->
                if (trimmed in layout.workspaces) layout else layout.copy(workspaces = layout.workspaces + trimmed)
            }
        }
        syncMultibot(accountGeneration)
        return null
    }

    fun moveSession(session: TmuxSession, workspace: Workspace) {
        if (session.isMultibot) {
            val key = SessionReadStore.key(session.hostId, session.name)
            _state.update {
                it.copy(
                    syncedSessionWorkspaces = it.syncedSessionWorkspaces + (key to workspace.name),
                    exportedSessionWorkspaces = it.exportedSessionWorkspaces + (key to workspace.name),
                    sessionWorkspaceIds = it.sessionWorkspaceIds + (key to workspace.name),
                )
            }
            stageSyncedLocalChanges()
            if (_state.value.accountHosts.none { (_, host) -> host.id == session.hostId }) {
                syncMultibot(accountGeneration)
                return
            }
        }
        addAccountSession(session, workspace.name)?.let { error -> _state.update { it.copy(accountError = error) } }
    }

    fun setProactive(session: TmuxSession, proactive: MultibotProactiveConfig?, runNow: Boolean = false) {
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: return
        if (!session.isMultibot || session.multibotAgent == "shell") return
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null) }
            val notice = try {
                val saved = multibotConnection(host).setProactive(session, proactive, runNow).session.proactive
                fun updated(chat: TmuxSession) =
                    if (chat.hostId == host.id && chat.name == session.name) chat.copy(multibotProactive = saved) else chat
                _state.update { it.copy(sessions = it.sessions.map(::updated), readerSession = it.readerSession?.let(::updated)) }
                sessionCache.save(host.id, _state.value.sessions.filter { it.hostId == host.id })
                proactiveNotice(session, proactive, runNow)
            } catch (failure: Exception) {
                if (failure is CancellationException && failure !is kotlinx.coroutines.TimeoutCancellationException) throw failure
                failure.hubVersionNotice()?.let { hubNotice ->
                    _state.update { it.copy(sessionActionError = hubNotice) }
                    return@launch
                }
                (failure as? MultibotProtocol.DaemonError)?.message ?: "Could not update proactive mode. Check the connection and try again."
            }
            Toast.makeText(getApplication(), notice, Toast.LENGTH_LONG).show()
        }
    }

    fun renameSession(session: TmuxSession, requestedName: String): String? {
        val displayName = requestedName.trim()
        val tab = _state.value.accountLayout?.let { AccountHostMap.tabFor(session, it, _state.value.accountHosts) }
        if (!session.isMultibot && tab != null) return editAccountLayout { it.renameTab(tab.identity, displayName) }
        val error = when {
            displayName.isBlank() -> "Enter a session name"
            displayName.length > MAX_DISPLAY_NAME_LENGTH ->
                "Use $MAX_DISPLAY_NAME_LENGTH characters or fewer"
            displayName.any { it == '\n' || it == '\r' || it.code < 32 } ->
                "The name contains unsupported characters"
            else -> null
        }
        if (error != null) return error
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId }
            ?: return "The session VPS is missing"
        if (session.isMultibot) {
            viewModelScope.launch {
                _state.update { it.copy(sessionActionError = null) }
                runCatching { multibotConnection(host).renameSession(session, displayName) }
                    .onSuccess { event ->
                        val updated = event.session.toTmuxSession(host.id)
                        _state.update { current -> current.copy(
                            sessions = current.sessions.map { if (it.hostId == host.id && it.name == session.name) updated else it },
                            readerSession = current.readerSession?.let { if (it.hostId == host.id && it.name == session.name) updated else it },
                        ) }
                        sessionCache.save(host.id, _state.value.sessions.filter { it.hostId == host.id })
                        refresh()
                    }
                    .onFailure { failure -> _state.update { it.copy(sessionActionError = failure.userMessage() ?: "Could not rename the session") } }
            }
            return null
        }
        if (rejectMultibot(session.hostId)) return MultibotProtocol.READ_ONLY
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null) }
            val tellAgent = session.agent != AgentKind.OTHER && !session.liveChat
            runCatching { ssh.renameSession(host, session.name, displayName, tellAgent) }
                .onSuccess {
                    if (session.liveChat && session.agent != AgentKind.OTHER) {
                        _state.value.reader?.takeIf {
                            _state.value.readerSession?.let { open -> open.hostId == session.hostId && open.name == session.name } == true
                        }?.let { reader -> runCatching { reader.sendPrompt("/rename $displayName") } }
                    }
                    sessionReads.setDisplayName(session, displayName)
                    _state.update { current ->
                        current.copy(
                            sessions = current.sessions.map { candidate ->
                                if (candidate.hostId == session.hostId && candidate.name == session.name) {
                                    candidate.copy(title = displayName)
                                } else {
                                    candidate
                                }
                            },
                            readerSession = current.readerSession?.let { open ->
                                if (open.hostId == session.hostId && open.name == session.name) {
                                    open.copy(title = displayName)
                                } else {
                                    open
                                }
                            },
                            terminalSession = current.terminalSession?.let { open ->
                                if (open.hostId == session.hostId && open.name == session.name) {
                                    open.copy(title = displayName)
                                } else {
                                    open
                                }
                            },
                        )
                    }
                    refresh()
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(sessionActionError = throwable.message ?: "Could not rename the session")
                    }
                }
        }
        return null
    }

    suspend fun loadMultibotImage(session: TmuxSession, remotePath: String): java.io.File? = withContext(Dispatchers.IO) {
        val host = _state.value.configuredHosts.firstOrNull { it.id == session.hostId && it.backend == HostBackend.MULTIBOT }
            ?: return@withContext null
        if (!session.isMultibot || remotePath.isBlank()) return@withContext null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("${host.id}::$remotePath".toByteArray()).joinToString("") { "%02x".format(it) }
        val directory = java.io.File(app.cacheDir, "multibot-images").apply { mkdirs() }
        val cached = java.io.File(directory, digest)
        if (cached.isFile && cached.length() in 1L..(5L * 1024 * 1024)) return@withContext cached
        try {
            val bytes = ssh.readRemoteImage(host, remotePath, maxBytes = 5 * 1024 * 1024)
            val temporary = java.io.File.createTempFile("image-", ".tmp", directory)
            try {
                temporary.writeBytes(bytes)
                check(temporary.renameTo(cached))
            } finally { temporary.delete() }
            cached
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }

    suspend fun loadMultibotUploadedFile(
        session: TmuxSession,
        file: UploadedRemoteFile,
        maxBytes: Int = ChatUploadedFiles.MAX_DOWNLOAD_BYTES,
    ): java.io.File? = withContext(Dispatchers.IO) {
        val host = _state.value.configuredHosts.firstOrNull { it.id == session.hostId && it.backend == HostBackend.MULTIBOT }
            ?: return@withContext null
        if (!session.isMultibot) return@withContext null
        if (!ChatUploadedFiles.isSafeUploadSegment(file.fileName)) return@withContext null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("${host.id}::${file.sessionDir}::${file.fileName}".toByteArray()).joinToString("") { "%02x".format(it) }
        val directory = java.io.File(java.io.File(app.cacheDir, "multibot-uploads"), digest).apply { mkdirs() }
        val cached = java.io.File(directory, file.fileName)
        if (cached.isFile && cached.length() <= ChatUploadedFiles.MAX_DOWNLOAD_BYTES.toLong()) return@withContext cached
        try {
            val bytes = ssh.downloadUploadedFile(host, file, maxBytes)
            val temporary = java.io.File.createTempFile("upload-", ".tmp", directory)
            try {
                temporary.writeBytes(bytes)
                check(temporary.renameTo(cached))
            } finally { temporary.delete() }
            cached
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
    }

    fun readerFontScale(session: TmuxSession): Float = sessionReads.fontScale(session)

    fun saveReaderFontScale(session: TmuxSession, scale: Float) {
        sessionReads.setFontScale(session, scale)
    }

    fun resetReaderFontScale(session: TmuxSession): Float {
        sessionReads.clearFontScale(session)
        return sessionReads.fontScale(session)
    }

    fun dissolveSession(session: TmuxSession) {
        if (session.isMultibot) {
            dissolveMultibotSession(session)
            return
        }
        if (rejectMultibot(session.hostId)) {
            _state.update { it.copy(sessionActionError = MultibotProtocol.READ_ONLY) }; return
        }
        val current = _state.value
        val key = SessionReadStore.key(session.hostId, session.name)
        viewModelScope.launch {
            val claudeSessionId = if (session.agent == AgentKind.CLAUDE &&
                !session.liveChat &&
                session.workingDirectory.isNotBlank()
            ) {
                current.hosts.firstOrNull { it.id == session.hostId }
                    ?.let { host -> ssh.latestClaudeSessionId(host, session.workingDirectory) }
            } else {
                null
            }
            destroySession(
                session,
                DissolvedSession.from(
                    session = session,
                    workspaceId = current.sessionWorkspaceIds[key],
                    workspaceName = current.sessionWorkspaceIds[key]
                        ?.let { id -> current.workspaces.firstOrNull { it.id == id }?.name }
                        .orEmpty(),
                    claudeSessionId = claudeSessionId,
                ),
            )
        }
    }

    fun endSession(session: TmuxSession) {
        destroySession(session, dissolved = null)
    }

    fun forgetSession(session: TmuxSession) {
        _state.value.accountLayout?.let { AccountHostMap.tabFor(session, it, _state.value.accountHosts) }?.let(::closeAccountTab)
        val key = SessionReadStore.key(session.hostId, session.name)
        sessionCache.save(
            session.hostId,
            sessionCache.load(session.hostId).filterNot { it.name == session.name },
        )
        warmReaders.remove(key)?.close()
        warmReaderTouchedAt.remove(key)
        val readerWasOpen = _state.value.readerSession?.let {
            it.hostId == session.hostId && it.name == session.name
        } == true
        val terminalWasOpen = _state.value.terminalSession?.let {
            it.hostId == session.hostId && it.name == session.name
        } == true
        if (terminalWasOpen) _state.value.terminal?.close()
        _state.update {
            it.copy(
                sessions = it.sessions.filterNot { item ->
                    item.hostId == session.hostId && item.name == session.name
                },
                sessionWorkspaceIds = it.sessionWorkspaceIds - key,
                unreadSessionKeys = it.unreadSessionKeys - key,
                unreadCounts = it.unreadCounts - key,
                archivedSessionKeys = it.archivedSessionKeys - key,
                sessionLifecycles = it.sessionLifecycles - key,
                sessionInteractionEpochSeconds = it.sessionInteractionEpochSeconds - key,
                reader = if (readerWasOpen) null else it.reader,
                readerSession = if (readerWasOpen) null else it.readerSession,
                pinnedSmartSection = if (readerWasOpen) null else it.pinnedSmartSection,
                terminal = if (terminalWasOpen) null else it.terminal,
                terminalSession = if (terminalWasOpen) null else it.terminalSession,
                sessionActionError = null,
            )
        }
    }

    private fun destroySession(session: TmuxSession, dissolved: DissolvedSession?) {
        if (session.isMultibot || rejectMultibot(session.hostId)) {
            _state.update { it.copy(sessionActionError = MultibotProtocol.READ_ONLY) }; return
        }
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId }
        if (host == null) {
            _state.update { it.copy(sessionActionError = "The session VPS is missing") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null) }
            runCatching { ssh.dissolveSession(host, session.name) }
                .onSuccess {
                    val key = SessionReadStore.key(session.hostId, session.name)
                    val readerWasOpen = _state.value.readerSession?.let {
                        it.hostId == session.hostId && it.name == session.name
                    } == true
                    val terminalWasOpen = _state.value.terminalSession?.let {
                        it.hostId == session.hostId && it.name == session.name
                    } == true
                    warmReaders.remove(key)?.close()
                    warmReaderTouchedAt.remove(key)
                    if (terminalWasOpen) _state.value.terminal?.close()
                    dissolved?.let(dissolvedStore::upsert)
                    sessionReads.restore(session)
                    sessionCache.save(
                        session.hostId,
                        sessionCache.load(session.hostId).filterNot { it.name == session.name },
                    )
                    val successor = if (readerWasOpen) neighbourAfterRemoving(key) else null
                    _state.update {
                        it.copy(
                            sessions = it.sessions.filterNot { candidate ->
                                candidate.hostId == session.hostId && candidate.name == session.name
                            },
                            reader = if (readerWasOpen) null else it.reader,
                            readerSession = if (readerWasOpen) null else it.readerSession,
                            pinnedSmartSection = if (readerWasOpen) null else it.pinnedSmartSection,
                            terminal = if (terminalWasOpen) null else it.terminal,
                            terminalSession = if (terminalWasOpen) null else it.terminalSession,
                            unreadSessionKeys = it.unreadSessionKeys - key,
                            unreadCounts = it.unreadCounts - key,
                            archivedSessionKeys = it.archivedSessionKeys - key,
                            sessionWorkspaceIds = it.sessionWorkspaceIds - key,
                            dissolvedSessions = dissolved?.let { record ->
                                it.dissolvedSessions.filterNot { old -> old.key == record.key } + record
                            } ?: it.dissolvedSessions,
                        )
                    }
                    _state.value.accountLayout?.let { AccountHostMap.tabFor(session, it, _state.value.accountHosts) }?.let(::closeAccountTab)
                    successor?.let { openReader(it) }
                    refresh()
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(
                            sessionActionError = throwable.message ?: "Could not end the session",
                        )
                    }
                }
        }
    }

    private val restoringDissolved = mutableSetOf<String>()
    private var restartingIdleChats = false

    fun restoreDissolvedSession(session: DissolvedSession) {
        if (rejectMultibot(session.hostId)) return
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId }
        if (host == null) {
            _state.update { it.copy(sessionActionError = "The session VPS is missing") }
            return
        }
        if (!restoringDissolved.add(session.key)) return
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null) }
            runCatching { ssh.resurrectSession(host, session) }
                .also { restoringDissolved.remove(session.key) }
                .onSuccess {
                    dissolvedStore.remove(session)
                    _state.update { it.copy(dissolvedSessions = it.dissolvedSessions.filterNot { item -> item.key == session.key }) }
                    refresh()
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(sessionActionError = throwable.message ?: "Could not restore the archived session")
                    }
                }
        }
    }

    fun forgetDissolvedSession(session: DissolvedSession) {
        dissolvedStore.remove(session)
        _state.update { it.copy(dissolvedSessions = it.dissolvedSessions.filterNot { item -> item.key == session.key }) }
    }

    fun reattachReader(session: TmuxSession) {
        val key = SessionReadStore.key(session.hostId, session.name)
        warmReaders.remove(key)?.close()
        warmReaderTouchedAt.remove(key)
        _state.update { it.copy(reader = null, readerSession = null) }
        openReader(session, userInitiated = true)
    }

    fun switchAi(session: TmuxSession, to: String) {
        if (session.isMultibot || rejectMultibot(session.hostId)) {
            _state.update { it.copy(sessionActionError = MultibotProtocol.READ_ONLY) }; return
        }
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: return
        val key = SessionReadStore.key(session.hostId, session.name)
        val reader = warmReaders[key] ?: _state.value.reader?.takeIf {
            _state.value.readerSession?.let { open -> open.hostId == session.hostId && open.name == session.name } == true
        } ?: return
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null) }
            when (val outcome = reader.switchAi(to)) {
                is SwitchAi.Outcome.Failed -> _state.update { it.copy(sessionActionError = outcome.message) }
                is SwitchAi.Outcome.Unknown -> {
                    val updated = runCatching { ssh.listSessions(host) }.getOrNull()
                        ?.sessions?.firstOrNull { it.name == session.name }
                    if (updated != null && updated.hostProvider == to && updated.hostSessionId.isNotEmpty() &&
                        updated.hostSessionId != session.hostSessionId
                    ) {
                        followSwitch(session, session.copy(hostProvider = updated.hostProvider, hostSessionId = updated.hostSessionId), key)
                        Toast.makeText(getApplication(), SwitchAi.notice(to), Toast.LENGTH_SHORT).show()
                    } else {
                        _state.update { it.copy(sessionActionError = SwitchAi.UNKNOWN) }
                    }
                    refresh()
                }
                is SwitchAi.Outcome.Switched -> {
                    followSwitch(session, session.copy(hostProvider = outcome.provider, hostSessionId = outcome.sid), key)
                    Toast.makeText(getApplication(), SwitchAi.notice(outcome.provider), Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }
        }
    }

    fun switchMultibotHarness(session: TmuxSession, target: MultibotHarnessChoice) {
        if (!session.isMultibot || session.multibotAgent == "shell") {
            _state.update { it.copy(sessionActionError = SWITCH_UNAVAILABLE) }
            return
        }
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId }
        if (host == null || host.backend != HostBackend.MULTIBOT) {
            _state.update { it.copy(sessionActionError = SWITCH_UNAVAILABLE) }
            return
        }
        val reader = openMultibotReader(session) ?: return
        if (reader.state.value.working) {
            _state.update { it.copy(sessionActionError = SWITCH_BUSY) }
            return
        }
        runSwitchMultibotHarness(session, reader, host, target, restart = false)
    }

    private fun runSwitchMultibotHarness(
        session: TmuxSession,
        reader: SessionReaderConnection,
        host: HostProfile,
        target: MultibotHarnessChoice,
        restart: Boolean,
    ) {
        val key = SessionReadStore.key(session.hostId, session.name)
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null) }
            try {
                val history = reader.chatHistory(session.agent, session.workingDirectory).state.value.history
                val context = MultibotHandoverContext.fromMessages(history.multibotMessages)
                val switched = multibotConnection(host).switchHarness(session.toMultibotSummary(), target, context)
                val updated = switched.session.toTmuxSession(host.id)
                val dropped = reader.carryMultibotOptions(updated.multibotAgent, targetModel = target.model)
                reader.resubscribeMultibot(updated)
                reader.loadHarnesses()
                moveWarmReader(key, SessionReadStore.key(updated.hostId, updated.name))
                migrateSessionState(session, updated)
                val head = if (restart) "Restarted ${target.label}" else "Switched to ${target.label}"
                val notice = if (dropped.isEmpty()) head else "$head. ${dropped.joinToString(" and ")} reset"
                _state.update { it.copy(readerNotice = notice) }
                Toast.makeText(getApplication(), notice, Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _state.update { it.copy(sessionActionError = failure.userMessage() ?: RESTART_FAILED) }
            }
        }
    }

    fun forkMultibotSession(session: TmuxSession, title: String? = null): Boolean {
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId && it.backend == HostBackend.MULTIBOT }
        val reader = openMultibotReader(session)
        if (session.isMultibot && session.multibotAgent == "shell") return refuseFork(MultibotFork.SHELL)
        if (!session.isMultibot || host == null || reader == null) return refuseFork(MultibotFork.NO_CHAT)
        val current = reader.state.value
        val history = reader.chatHistory(session.agent, session.workingDirectory).state.value.history
        val context = MultibotFork.forkContext(history.messages, current.working)
        if (context.turns.isEmpty()) return refuseFork(MultibotFork.EMPTY)
        val key = SessionReadStore.key(session.hostId, session.name)
        if (!forkingSessionKeys.add(key)) return false
        val source = session.copy(
            title = sessionReads.displayName(session) ?: session.accountName ?: session.title,
            workspaceName = _state.value.syncedSessionWorkspaces[key] ?: session.workspaceName,
        )
        val options = MultibotOptions.sendable(current.multibotOptions, session)
        _state.update { it.copy(sessionActionError = null, readerNotice = MultibotFork.FORKING) }
        Toast.makeText(getApplication(), MultibotFork.FORKING, Toast.LENGTH_SHORT).show()
        viewModelScope.launch {
            try {
                val event = multibotConnection(host).forkSession(source, context, title, options)
                val forked = event.session.toTmuxSession(host.id)
                addForkedSession(key, forked)
                openReader(forked)
                if (options != null) openMultibotReader(forked)?.setMultibotOptions(current.multibotOptions)
                refresh()
            } catch (failure: Exception) {
                if (failure is CancellationException && failure !is kotlinx.coroutines.TimeoutCancellationException) throw failure
                val message = failure.takeUnless { it is CancellationException }?.userMessage() ?: MultibotFork.FAILED
                _state.update {
                    it.copy(
                        sessionActionError = message,
                        readerNotice = it.readerNotice.takeUnless { notice -> notice == MultibotFork.FORKING },
                    )
                }
                Toast.makeText(getApplication(), message, Toast.LENGTH_SHORT).show()
            } finally {
                forkingSessionKeys.remove(key)
            }
        }
        return true
    }

    private fun refuseFork(reason: String): Boolean {
        _state.update { it.copy(sessionActionError = reason) }
        Toast.makeText(getApplication(), reason, Toast.LENGTH_SHORT).show()
        return false
    }

    private fun addForkedSession(sourceKey: String, forked: TmuxSession) {
        val forkKey = SessionReadStore.key(forked.hostId, forked.name)
        val explicit = _state.value.exportedSessionWorkspaces[sourceKey]
        fun inherit(assignments: Map<String, String>): Map<String, String> =
            assignments[sourceKey]?.let { assignments + (forkKey to it) } ?: assignments
        _state.update {
            it.copy(
                sessions = it.sessions.filterNot { item -> SessionReadStore.key(item.hostId, item.name) == forkKey } + forked,
                syncedSessionWorkspaces = inherit(it.syncedSessionWorkspaces),
                exportedSessionWorkspaces = inherit(it.exportedSessionWorkspaces),
                sessionWorkspaceIds = inherit(it.sessionWorkspaceIds),
            )
        }
        if (explicit != null && (_state.value.signedIn || lastSyncedSnapshot != null)) {
            stageSyncedLocalChanges()
            syncMultibot(accountGeneration)
        }
    }

    fun restartMultibotSession(session: TmuxSession) {
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId && it.backend == HostBackend.MULTIBOT }
        val reader = host?.let { openMultibotReader(session) }
        val refusal = if (host == null || reader == null) {
            MultibotRestart.UNAVAILABLE
        } else {
            MultibotRestart.refused(session.isMultibot, session.multibotAgent, reader.state.value.working)
        }
        if (refusal != null || host == null || reader == null) {
            _state.update { it.copy(sessionActionError = refusal ?: MultibotRestart.UNAVAILABLE) }
            return
        }
        val target = MultibotRestart.target(session.multibotAgent, reader.state.value.multibotOptions.model)
        _state.update { it.copy(sessionActionError = null, readerNotice = RESTARTING) }
        runSwitchMultibotHarness(session, reader, host, target, restart = true)
    }

    fun rewindMultibotSession(session: TmuxSession, messageId: String, onRestored: (String) -> Unit) {
        if (!session.isMultibot || !MultibotRewind.supports(session.multibotAgent) || messageId.isBlank()) return
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId && it.backend == HostBackend.MULTIBOT }
        val reader = host?.let { openMultibotReader(session) }
        if (host == null || reader == null) {
            Toast.makeText(getApplication(), "Not connected, so the chat was not rewound.", Toast.LENGTH_SHORT).show()
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null, readerNotice = "Rewinding chat…") }
            try {
                val rewound = multibotConnection(host).rewindSession(session, messageId)
                val updated = MultibotRewind.applyRewoundSession(session, rewound)
                reader.resubscribeMultibot(updated)
                reader.publishQueued(emptyList())
                val oldKey = SessionReadStore.key(session.hostId, session.name)
                val newKey = SessionReadStore.key(updated.hostId, updated.name)
                moveWarmReader(oldKey, newKey)
                migrateSessionState(session, updated)
                _state.update { it.copy(readerNotice = "Rewound chat.") }
                onRestored(rewound.restoredText)
                Toast.makeText(getApplication(), "Rewound chat.", Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val message = failure.userMessage() ?: "Could not rewind chat"
                _state.update { it.copy(sessionActionError = message) }
                Toast.makeText(getApplication(), message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openMultibotReader(session: TmuxSession): SessionReaderConnection? {
        val key = SessionReadStore.key(session.hostId, session.name)
        return warmReaders[key] ?: _state.value.reader?.takeIf {
            _state.value.readerSession?.let { open -> open.hostId == session.hostId && open.name == session.name } == true
        }
    }

    suspend fun stageSecrets(session: TmuxSession, secrets: List<SecretInput>): List<StagedSecretRef> {
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: throw SecretStageFailed(SECRET_STAGE_NOT_CONNECTED)
        return withContext(Dispatchers.Main.immediate) { multibotConnection(host) }.stageSecrets(secrets)
    }

    fun sendCrossSession(fromSession: TmuxSession, targets: List<MultibotMentions.Target>, text: String) {
        if (!fromSession.isMultibot || targets.isEmpty() || text.isBlank()) return
        viewModelScope.launch {
            var deliverError: String? = null
            var hubNotice: String? = null
            for (target in targets) {
                val host = _state.value.hosts.firstOrNull { it.id == target.hostId }
                if (host == null || host.backend != HostBackend.MULTIBOT) {
                    deliverError = deliverError ?: "Could not deliver to ${target.label}: the host is offline"
                    continue
                }
                try {
                    multibotConnection(host).sendCrossSession(
                        fromSessionId = if (target.hostId == fromSession.hostId) {
                            fromSession.multibotSessionId
                        } else {
                            "${fromSession.hostId}:${fromSession.multibotSessionId}"
                        },
                        targetSessionId = target.sessionId,
                        text = text,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (problem: Exception) {
                    if (problem.hubVersionNotice() != null) {
                        hubNotice = hubNotice ?: "Could not deliver to ${target.label}: ${problem.userMessage()}"
                        continue
                    }
                    deliverError = deliverError ?: "Could not deliver to ${target.label}: ${problem.message ?: "connection closed"}"
                }
            }
            hubNotice?.let { shown -> _state.update { it.copy(sessionActionError = shown) } }
            deliverError?.let { Toast.makeText(getApplication(), it, Toast.LENGTH_LONG).show() }
        }
    }

    private fun moveWarmReader(from: String, to: String) {
        if (from == to) {
            if (to in warmReaders) warmReaderTouchedAt[to] = System.currentTimeMillis()
            return
        }
        val reader = warmReaders.remove(from) ?: return
        warmReaderTouchedAt.remove(from)
        warmReaders[to] = reader
        warmReaderTouchedAt[to] = System.currentTimeMillis()
    }

    private fun migrateSessionState(previous: TmuxSession, updated: TmuxSession) {
        if (previous.hostId != updated.hostId) return
        sessionReads.migrateSession(previous, updated)
        pinnedChats.migrateSession(previous, updated)
        workspaceStore.migrateSession(previous, updated)
        _state.update { it.migrateSession(previous, updated) }
    }

    fun restartNewest(session: TmuxSession) {
        if (session.isMultibot || rejectMultibot(session.hostId)) {
            _state.update { it.copy(sessionActionError = MultibotProtocol.READ_ONLY) }; return
        }
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: return
        val key = SessionReadStore.key(session.hostId, session.name)
        val reader = warmReaders[key] ?: _state.value.reader?.takeIf {
            _state.value.readerSession?.let { open -> open.hostId == session.hostId && open.name == session.name } == true
        }
        viewModelScope.launch {
            _state.update { it.copy(sessionActionError = null) }
            val outcome = if (reader != null) {
                reader.restartNewest()
            } else {
                val target = RestartNewest.target(session)
                if (target == null) {
                    RestartNewest.Outcome.Failed(RestartNewest.NOT_HOSTED)
                } else {
                    runCatching {
                        val batch = ssh.restartNewestBatch(host, app.chatHistoryScript, listOf(target))
                        when {
                            batch.restarted > 0 -> RestartNewest.Outcome.Restarted
                            batch.restarting > 0 -> RestartNewest.Outcome.Restarting
                            batch.waiting > 0 -> RestartNewest.Outcome.Waiting
                            else -> RestartNewest.Outcome.Failed(RestartNewest.NO_ANSWER)
                        }
                    }.getOrElse { throwable ->
                        RestartNewest.Outcome.Failed(throwable.message ?: RestartNewest.NO_ANSWER)
                    }
                }
            }
            when (outcome) {
                is RestartNewest.Outcome.Failed -> _state.update { it.copy(sessionActionError = outcome.message) }
                else -> {
                    Toast.makeText(getApplication(), RestartNewest.notice(outcome), Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }
        }
    }

    fun restartIdleChats() {
        if (restartingIdleChats) return
        restartingIdleChats = true
        viewModelScope.launch {
            try {
                _state.update { it.copy(sessionActionError = null) }
                val snapshot = _state.value
                val workingKeys = buildSet {
                    warmReaders.forEach { (key, reader) ->
                        if (reader.state.value.isWorking()) add(key)
                    }
                    val openReader = snapshot.reader
                    val openSession = snapshot.readerSession
                    if (openReader != null && openSession != null && openReader.state.value.isWorking()) {
                        add(SessionReadStore.key(openSession.hostId, openSession.name))
                    }
                }
                val freshSessions = snapshot.hosts.filter { it.backend == HostBackend.LEGACY }.map { host ->
                    async {
                        runCatching { ssh.listSessions(host).sessions }
                            .getOrElse { snapshot.sessions.filter { it.hostId == host.id } }
                    }
                }.awaitAll().flatten()
                val targets = RestartNewest.selectIdle(freshSessions, workingKeys)
                if (targets.isEmpty()) {
                    Toast.makeText(getApplication(), RestartNewest.batchNotice(RestartNewest.BatchResult()), Toast.LENGTH_SHORT).show()
                    return@launch
                }
                var restarted = 0
                var restarting = 0
                var waiting = 0
                var failed = 0
                val hostResults = targets.groupBy { it.hostId }.mapNotNull { (hostId, hostTargets) ->
                    val host = snapshot.hosts.firstOrNull { it.id == hostId } ?: return@mapNotNull null
                    async {
                        runCatching { ssh.restartNewestBatch(host, app.chatHistoryScript, hostTargets) }
                            .getOrElse { RestartNewest.BatchResult(failed = hostTargets.size) }
                    }
                }.awaitAll()
                hostResults.forEach { result ->
                    restarted += result.restarted
                    restarting += result.restarting
                    waiting += result.waiting
                    failed += result.failed
                }
                val combined = RestartNewest.BatchResult(restarted, restarting, waiting, failed)
                val message = RestartNewest.batchNotice(combined)
                if (combined.started == 0 && combined.waiting == 0 && combined.failed > 0) {
                    _state.update { it.copy(sessionActionError = message) }
                } else {
                    Toast.makeText(getApplication(), message, Toast.LENGTH_SHORT).show()
                }
                refresh()
            } finally {
                restartingIdleChats = false
            }
        }
    }

    private fun followSwitch(previous: TmuxSession, switched: TmuxSession, key: String) {
        _state.update { state ->
            state.copy(sessions = state.sessions.map { item ->
                if (item.hostId == previous.hostId && item.name == previous.name) {
                    item.copy(hostProvider = switched.hostProvider, hostSessionId = switched.hostSessionId)
                } else {
                    item
                }
            })
        }
        val stillOpen = _state.value.readerSession?.let { it.hostId == previous.hostId && it.name == previous.name } == true
        if (stillOpen) {
            reattachReader(switched)
        } else {
            warmReaders.remove(key)?.close()
            warmReaderTouchedAt.remove(key)
        }
    }

    fun closeReader() {
        _state.update { it.copy(reader = null, readerSession = null, pinnedSmartSection = null, readerSwipeOrder = emptyList(), readerNotice = null) }
        sweepWarmReaders()
    }

    fun clearReaderNotice() {
        _state.update { it.copy(readerNotice = null) }
    }

    fun startNewSession() {
        val recent = _state.value.let { current ->
            RecentFolders.collect(
                hosts = current.hosts,
                sessions = current.sessions,
                dissolved = current.dissolvedSessions,
                usageByHost = current.hosts.associate { host -> host.id to workspaceStore.pathUsage(host.id) },
            )
        }
        val signals = currentFolderSignals(_state.value)
        if (_state.value.reader != null) closeReader()
        _state.update {
            val workspace = it.selectedWorkspaceId?.takeUnless { id -> id in VIEW_SPLIT_IDS }
            it.copy(newSession = launcherPicker(workspace, recent, signals), sessionActionError = null)
        }
        val hosts = _state.value.hosts
        hosts.singleOrNull()?.takeIf { it.backend != HostBackend.MULTIBOT }?.let { host -> chooseNewSessionHost(host.id) }
        hosts.filter { it.backend == HostBackend.MULTIBOT }.forEach { host ->
            viewModelScope.launch {
                runCatching { multibotConnection(host).listProjectDirsWithRemotes() }
                    .onSuccess { listing -> recordProjectDirs(host.id, listing) }
            }
        }
    }

    fun startNewSessionFromShortcut(): Boolean {
        val current = _state.value
        if (current.terminal != null) return false
        if (current.newSession == null || current.reader != null) startNewSession()
        return true
    }

    private fun currentFolderSignals(state: AppUiState): LauncherFolderSignals {
        val snapshot = lastSyncedSnapshot
        return launcherFolderSignals(
            selectedWorkspace = state.selectedWorkspaceId,
            generalWorkspace = snapshot?.let(MultibotSyncApply::generalWorkspaceName),
            sessions = state.sessions,
            sessionWorkspaces = state.sessionWorkspaceIds,
            dissolvedKeys = state.sessionLifecycles.filterValues { it.dissolved }.keys,
            currentChat = state.readerSession ?: state.terminalSession,
            folderRules = snapshot?.let { MultibotSyncApply.launcherFolderRules(it, state.hosts) }.orEmpty(),
        )
    }

    private fun launcherPicker(
        accountWorkspace: String?,
        recentFolders: List<RecentFolder>,
        folderSignals: LauncherFolderSignals,
    ) = NewSessionPicker(
        accountWorkspace = accountWorkspace,
        recentFolders = recentFolders,
        githubRepos = ProjectCreate.mergeGitHubRepos(multibotGitHubRepos),
        allHostProjectDirs = multibotProjectDirs.toMap(),
        allHostGitRemotes = multibotGitRemotes.toMap(),
        folderSignals = folderSignals,
    )

    fun closeNewSession() {
        _state.update { it.copy(newSession = null) }
    }

    fun chooseNewSessionHost(hostId: String) {
        if (_state.value.hosts.none { it.id == hostId }) return
        _state.update {
            it.copy(
                newSession = NewSessionPicker(
                    hostId = hostId,
                    accountWorkspace = it.newSession?.accountWorkspace,
                    recentFolders = it.newSession?.recentFolders.orEmpty(),
                    folderSignals = it.newSession?.folderSignals ?: LauncherFolderSignals(),
                    projectPaths = multibotProjectDirs[hostId].orEmpty(),
                    otherHostGitRemotes = otherHostGitRemotes(hostId),
                    githubRepos = ProjectCreate.mergeGitHubRepos(multibotGitHubRepos),
                    loading = true,
                ),
            )
        }
        loadNewSessionDirectory(hostId, null)
    }

    fun chooseNewSessionRecentFolder(folder: RecentFolder) {
        if (_state.value.hosts.none { it.id == folder.hostId }) return
        _state.update {
            it.copy(
                newSession = NewSessionPicker(
                    hostId = folder.hostId,
                    accountWorkspace = it.newSession?.accountWorkspace,
                    chosenPath = folder.path,
                    recentFolders = it.newSession?.recentFolders.orEmpty(),
                    folderSignals = it.newSession?.folderSignals ?: LauncherFolderSignals(),
                    projectPaths = multibotProjectDirs[folder.hostId].orEmpty(),
                    otherHostGitRemotes = otherHostGitRemotes(folder.hostId),
                    githubRepos = ProjectCreate.mergeGitHubRepos(multibotGitHubRepos),
                ),
                sessionActionError = null,
            )
        }
    }

    fun browseNewSessionDirectory(path: String) {
        val picker = _state.value.newSession ?: return
        val hostId = picker.hostId ?: return
        loadNewSessionDirectory(hostId, path)
    }

    fun chooseNewSessionFolder(path: String) {
        _state.update { it.copy(newSession = it.newSession?.copy(chosenPath = path, error = null)) }
    }

    fun backToNewSessionFolder() {
        val picker = _state.value.newSession ?: return
        if (picker.path.isBlank()) {
            _state.update {
                it.copy(newSession = launcherPicker(picker.accountWorkspace, picker.recentFolders, picker.folderSignals), sessionActionError = null)
            }
            return
        }
        _state.update { it.copy(newSession = it.newSession?.copy(chosenPath = null)) }
    }

    fun setNewSessionMode(mode: NewSessionMode) {
        val picker = _state.value.newSession ?: return
        _state.update { it.copy(newSession = it.newSession?.copy(mode = mode, error = null)) }
        val hostId = picker.hostId ?: return
        when (mode) {
            NewSessionMode.EXISTING -> loadHostSessions(hostId)
            NewSessionMode.NEW -> if (picker.path.isBlank()) loadNewSessionDirectory(hostId, null)
        }
    }

    fun setNewSessionNeedsAttentionOnly(needsAttentionOnly: Boolean) {
        _state.update {
            it.copy(newSession = it.newSession?.copy(needsAttentionOnly = needsAttentionOnly))
        }
    }

    private fun loadHostSessions(hostId: String) {
        val host = _state.value.hosts.firstOrNull { it.id == hostId } ?: return
        viewModelScope.launch {
            _state.update { it.copy(newSession = it.newSession?.copy(loading = true, error = null)) }
            runCatching { sessionLister(host) }
                .onSuccess { hostSessions ->
                    val sessions = hostSessions.sessions
                    val openKeys = warmReaders.keys.toMutableSet()
                    _state.value.let { current ->
                        (current.terminalSession ?: current.readerSession)?.let { open ->
                            openKeys += SessionReadStore.key(open.hostId, open.name)
                        }
                    }
                    _state.update {
                        it.copy(
                            newSession = it.newSession?.copy(
                                sessions = sessions,
                                openSessionKeys = openKeys,
                                loading = false,
                                error = null,
                            ),
                        )
                    }
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(
                            newSession = it.newSession?.copy(
                                loading = false,
                                error = throwable.message ?: "Could not list the sessions",
                            ),
                        )
                    }
                }
        }
    }

    fun openMentionedSession(sessionName: String) {
        val current = _state.value
        val session = resolveMentionedSession(sessionName, current.sessions, current.hosts)
            ?: resolveMentionedSession(sessionName, current.inboxSessions, current.hosts)
            ?: return
        openExistingSession(session)
    }

    fun openExistingSession(session: TmuxSession) {
        val key = SessionReadStore.key(session.hostId, session.name)
        _state.update { current ->
            current.copy(
                sessions = (current.sessions.filterNot {
                    SessionReadStore.key(it.hostId, it.name) == key
                } + session),
                archivedSessionKeys = current.archivedSessionKeys - key,
                unreadSessionKeys = current.unreadSessionKeys - key,
                unreadCounts = current.unreadCounts - key,
                newSession = null,
                sessionActionError = null,
            )
        }
        if (session.agent == AgentKind.OTHER) openTerminal(session) else openReader(session)
        refresh()
    }

    fun createNewSession(harness: AgentHarness) {
        val picker = _state.value.newSession ?: return
        val hostId = picker.hostId ?: return
        val path = picker.chosenPath ?: return
        if (_state.value.creatingSession) return
        val host = _state.value.hosts.firstOrNull { it.id == hostId } ?: return
        if (host.backend == HostBackend.MULTIBOT) {
            createMultibotSession(host, path, harness)
            return
        }
        if (rejectMultibot(hostId)) return
        viewModelScope.launch {
            _state.update { it.copy(creatingSession = true, sessionActionError = null) }
            runCatching { ssh.createAgentSession(host, path, harness, app.chatHistoryScript) }
                .onSuccess { created ->
                    val session = createdSession(host.id, created, path, System.currentTimeMillis() / 1000)
                    workspaceStore.bumpPathUsage(host.id, path)
                    _state.update {
                        it.copy(
                            sessions = (it.sessions + session).distinctBy { item -> SessionReadStore.key(item.hostId, item.name) },
                            creatingSession = false,
                            newSession = null,
                        )
                    }
                    picker.accountWorkspace?.let { workspace ->
                        addAccountSession(session, workspace)?.let { error -> _state.update { it.copy(accountError = error) } }
                    }
                    if (harness == AgentHarness.SHELL) openTerminal(session) else openReader(session)
                    refresh()
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(
                            creatingSession = false,
                            sessionActionError = throwable.message ?: "Could not create the session",
                        )
                    }
                }
        }
    }

    private fun createMultibotSession(host: HostProfile, path: String, harness: AgentHarness) {
        val wire = MultibotHarness.wire(harness) ?: run {
            _state.update { it.copy(sessionActionError = MultibotHarness.unsupported(harness)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(creatingSession = true, sessionActionError = null) }
            runCatching { multibotConnection(host).spawnSession(agent = wire, cwd = path, title = null) }
                .onSuccess { spawned ->
                    val session = spawned.session.toTmuxSession(host.id)
                    workspaceStore.bumpPathUsage(host.id, path)
                    _state.update {
                        it.copy(
                            sessions = (it.sessions + session).distinctBy { item -> SessionReadStore.key(item.hostId, item.name) },
                            creatingSession = false,
                            newSession = null,
                            sessionActionError = null,
                        )
                    }
                    if (wire == "shell") openTerminal(session) else openReader(session)
                    refresh()
                }
                .onFailure { throwable ->
                    val reason = throwable.userMessage()
                        ?: "Could not create the session"
                    _state.update { it.copy(creatingSession = false, sessionActionError = reason) }
                }
        }
    }

    private fun loadNewSessionDirectory(hostId: String, path: String?) {
        val host = _state.value.hosts.firstOrNull { it.id == hostId } ?: return
        viewModelScope.launch {
            _state.update { it.copy(newSession = it.newSession?.copy(loading = true, error = null)) }
            if (host.backend == HostBackend.MULTIBOT) loadDaemonDirectory(host, path) else loadSshDirectory(host, path)
        }
    }

    private suspend fun loadSshDirectory(host: HostProfile, path: String?) {
        runCatching { ssh.listDirectories(host, path) }
            .onSuccess { listing ->
                _state.update {
                    it.copy(
                        newSession = it.newSession?.copy(
                            path = listing.root,
                            directories = listing.directories,
                            usage = workspaceStore.pathUsage(host.id),
                            loading = false,
                            error = null,
                        ),
                    )
                }
            }
            .onFailure { throwable ->
                _state.update {
                    it.copy(
                        newSession = it.newSession?.copy(
                            loading = false,
                            error = throwable.message ?: "Could not list the folders",
                        ),
                    )
                }
            }
    }

    private suspend fun loadDaemonDirectory(host: HostProfile, path: String?) {
        val listing = runCatching { multibotConnection(host).listProjectDirsWithRemotes() }.getOrNull()
        if (listing == null) {
            loadSshDirectory(host, path)
            return
        }
        recordProjectDirs(host.id, listing)
        val paths = listing.directories
        if (paths.isEmpty()) {
            loadSshDirectory(host, path)
            return
        }
        val directory = if (path.isNullOrBlank()) ProjectDirs.listing(paths) else ProjectDirs.browse(paths, path)
        if (!path.isNullOrBlank() && directory.directories.isEmpty()) {
            loadSshDirectory(host, path)
            return
        }
        _state.update {
            it.copy(
                newSession = it.newSession?.copy(
                    path = directory.root,
                    directories = directory.directories,
                    usage = workspaceStore.pathUsage(host.id),
                    loading = false,
                    error = null,
                ),
            )
        }
    }

    fun createProjectFolder(name: String, cloneUrl: String? = null) {
        _state.value.newSession?.hostId?.let { hostId -> createProjectFolderOnHost(hostId, name, cloneUrl) }
    }

    fun createProjectFolderOnHost(hostId: String, name: String, cloneUrl: String? = null) {
        val picker = _state.value.newSession ?: return
        if (picker.creatingProject) return
        val host = _state.value.hosts.firstOrNull { it.id == hostId } ?: return
        if (host.backend != HostBackend.MULTIBOT) return
        _state.update { it.copy(newSession = it.newSession?.copy(creatingProject = true, error = null)) }
        viewModelScope.launch {
            try {
                val ready = multibotConnection(host).createProjectDir(name, cloneUrl)
                val cached = multibotProjectDirs[host.id].orEmpty()
                if (ready.path !in cached) multibotProjectDirs[host.id] = (cached + ready.path).distinct().sorted()
                _state.update {
                    it.copy(
                        newSession = it.newSession?.let { open ->
                            if (!open.creatingProject) open else open.copy(
                                hostId = host.id,
                                chosenPath = ready.path,
                                creatingProject = false,
                                error = null,
                                projectPaths = multibotProjectDirs[host.id].orEmpty(),
                                otherHostGitRemotes = otherHostGitRemotes(host.id),
                                allHostProjectDirs = multibotProjectDirs.toMap(),
                            )
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val reason = failure.userMessage()
                    ?: "Could not create project folder"
                _state.update {
                    val open = it.newSession?.takeIf(NewSessionPicker::creatingProject) ?: return@update it
                    it.copy(newSession = open.copy(creatingProject = false, error = reason))
                }
            }
        }
    }

    fun searchDaemonHistory(query: String) {
        val trimmed = query.trim()
        val gen = ++daemonHistorySearchGen
        daemonHistorySearchJob?.cancel()
        daemonHistorySearchJob = null
        val targets = SessionHistorySearch.targets(_state.value.inboxSessions, _state.value.hosts)
        _state.update { it.copy(daemonHistory = emptyList()) }
        if (trimmed.length < SessionHistorySearch.MIN_QUERY_CHARS || targets.isEmpty()) return
        daemonHistorySearchJob = viewModelScope.launch {
            val hits = withContext(Dispatchers.IO) {
                SessionHistorySearch.results(targets, trimmed) { session ->
                    runCatching { daemonHistorySearcher(session, trimmed) }.getOrDefault(emptyList())
                }
            }
            if (gen != daemonHistorySearchGen) return@launch
            _state.update { it.copy(daemonHistory = hits) }
        }
    }

    fun clearDaemonHistory() {
        daemonHistorySearchGen++
        daemonHistorySearchJob?.cancel()
        daemonHistorySearchJob = null
        _state.update { it.copy(daemonHistory = emptyList()) }
    }

    fun archiveReaderAndOpenNext() {
        archiveReaderUntilAndOpenNext(null)
    }

    fun archiveReaderUntilAndOpenNext(resumeAtEpochSeconds: Long?) {
        val current = _state.value.readerSession ?: return
        val visible = inboxTopToBottom(_state.value)
        val currentIndex = visible.indexOfFirst {
            it.hostId == current.hostId && it.name == current.name
        }
        archiveSessionUntil(current, resumeAtEpochSeconds)
        val next = InboxOrder.nextAfterRemoving(visible, currentIndex)
        if (next == null) closeReader() else openReader(next)
    }

    private fun neighbourAfterRemoving(key: String): TmuxSession? {
        val state = _state.value
        val live = inboxTopToBottom(state).associateBy { SessionReadStore.key(it.hostId, it.name) }
        val order = state.readerSwipeOrder.ifEmpty { live.keys.toList() }
        val successor = InboxOrder.nextAfterRemoving(order, order.indexOf(key)) ?: return null
        return live[successor]
    }

    fun openAdjacentReaderSession(delta: Int) {
        val state = _state.value
        val current = state.readerSession ?: return
        val live = inboxTopToBottom(state).associateBy { SessionReadStore.key(it.hostId, it.name) }
        val sessions = state.readerSwipeOrder.mapNotNull { live[it] }
            .ifEmpty { inboxTopToBottom(state) }
        if (sessions.size < 2) return
        val index = sessions.indexOfFirst { it.hostId == current.hostId && it.name == current.name }
        if (index < 0) return
        openReader(sessions[Math.floorMod(index + delta, sessions.size)])
    }

    fun openTerminal(session: TmuxSession, userInitiated: Boolean = false) {
        if (rejectBridgedTerminal(session.hostId)) return
        if (session.isMultibot && session.multibotAgent != "shell") { rejectMultibot(session.hostId); return }
        if (!session.isMultibot && _state.value.hosts.any { it.id == session.hostId && it.backend == HostBackend.MULTIBOT }) { rejectMultibot(session.hostId); return }
        val host = _state.value.hosts.firstOrNull { it.id == session.hostId } ?: return
        showTerminal(host, session, userInitiated, execCommand = null)
    }

    fun openReaderInCliFromShortcut(): Boolean {
        val state = _state.value
        if (state.terminal != null) return false
        val session = state.readerSession?.let(::latestSession) ?: return false
        val host = state.hosts.firstOrNull { it.id == session.hostId } ?: return false
        if (host.isBridged || SessionCliResume.forSession(session) == null) return false
        openSessionInCli(session)
        return true
    }

    private fun latestSession(session: TmuxSession): TmuxSession =
        _state.value.sessions.firstOrNull { it.hostId == session.hostId && it.name == session.name } ?: session

    fun openSessionInCli(session: TmuxSession) {
        if (rejectBridgedTerminal(session.hostId)) return
        val current = latestSession(session)
        val resume = SessionCliResume.forSession(current) ?: return
        val host = _state.value.hosts.firstOrNull { it.id == current.hostId } ?: return
        val busy = cliBusyNotice(current, openMultibotReader(current)?.state?.value)
        if (busy != null) {
            Toast.makeText(getApplication(), busy, Toast.LENGTH_SHORT).show()
            return
        }
        showTerminal(host, current, userInitiated = true, execCommand = buildRemoteCliResumeCommand(resume, current.workingDirectory))
    }

    private fun showTerminal(host: HostProfile, session: TmuxSession, userInitiated: Boolean, execCommand: String?) {
        val fromReader = _state.value.readerSession?.let {
            it.hostId == session.hostId && it.name == session.name
        } == true
        noteSessionInteraction(session)
        ReplyNotifier.cancel(app, SessionReadStore.key(session.hostId, session.name))
        _state.value.terminal?.close()
        val terminal = TerminalConnection(
            repository = ssh,
            host = host,
            tmuxSessionName = session.name,
            execCommand = execCommand,
        ).also { it.start() }
        _state.update {
            it.copy(
                terminal = terminal,
                terminalSession = session,
                sessionActionError = null,
                userSelectedSessionKey = SessionReadStore.key(session.hostId, session.name).takeIf { userInitiated },
                terminalFromReader = fromReader,
                reader = null,
                readerSession = null,
                pinnedSmartSection = null,
            )
        }
    }

    fun openAdjacentSession(delta: Int) {
        val current = _state.value.terminalSession ?: return
        val sessions = _state.value.sessions
        if (sessions.size < 2) return
        val index = sessions.indexOfFirst { it.hostId == current.hostId && it.name == current.name }
        if (index < 0) return
        val next = Math.floorMod(index + delta, sessions.size)
        openTerminal(sessions[next])
    }

    fun closeTerminal() {
        val state = _state.value
        val session = state.terminalSession.takeIf { state.terminalFromReader }
        state.terminal?.close()
        _state.update { it.copy(terminal = null, terminalSession = null, terminalFromReader = false) }
        session?.let { if (state.terminal?.attachesTmux == false) reattachReader(it) else openReader(it) }
        refresh()
    }

    fun installUpdate(release: UpdateRelease) = updates.install(release)

    fun signInAccount(launch: (Intent) -> Unit) {
        val generation = accountGeneration
        viewModelScope.launch {
            try {
                val intent = syncAuth.buildAuthorizationIntent()
                if (generation == accountGeneration) launch(intent)
            } catch (e: Exception) {
                _state.update { it.copy(accountError = e.message ?: "Could not open the sign-in browser") }
            }
        }
    }

    fun onAuthRedirect(intent: Intent) {
        val generation = accountGeneration
        viewModelScope.launch {
            val result = syncAuth.handleAuthorizationResponse(intent)
            if (generation != accountGeneration) return@launch
            when (result) {
                SyncAuthManager.TokenResult.Success -> {
                    syncJournalPresent = null
                    pendingLayout = accountStore.load(syncAuth.accountId())
                    usedStampThrottle = UsedStampThrottle(pendingLayout?.base)
                    _state.update { it.copy(signedIn = true, accountError = null) }
                    publishAccountLayout()
                    uploadCrashReport()
                    syncAccount()
                }
                is SyncAuthManager.TokenResult.Failure ->
                    _state.update { it.copy(accountError = result.message) }
            }
        }
    }

    fun signOutAccount() {
        accountGeneration++
        pendingLayout = null
        pendingDeviceEntry = null
        usedStampThrottle = UsedStampThrottle()
        lastSyncedSnapshot = null
        lastSyncedIconFiles = emptyMap()
        lastSyncedSignature = null
        syncJournalPresent = null
        _state.update { it.copy(signedIn = false, accountLayout = null, accountPending = false,
            accountError = null, pendingDevice = null, deviceApprovalBusy = false, deviceApprovalError = null,
            workspaces = emptyList(), workspaceSplitIds = listOf(null), sessionWorkspaceIds = emptyMap(),
            syncedWorkspaces = emptyList(), syncedSessionWorkspaces = emptyMap(),
            exportedSessionWorkspaces = emptyMap(),
            syncedFavoriteSessionKeys = emptySet(), syncedUnfavoritedSessionKeys = emptySet(),
            syncedMutedSessionKeys = emptySet(), syncedUnmutedSessionKeys = emptySet(),
            syncedInboxExcludedSessionKeys = emptySet(), syncedInboxIncludedSessionKeys = emptySet(),
            syncedFrequentActivity = emptyMap(), syncedInboxSplits = null,
            sessionFavicons = emptyMap()) }
        viewModelScope.launch { syncAuth.signOut() }
    }

    fun mapAccountHost(slot: Int, hostId: String?) {
        accountStore.setHost(slot, hostId)
        publishAccountLayout()
    }

    private fun workspaceModels(current: AppUiState, names: List<String>): List<Workspace> =
        current.syncedWorkspaces.ifEmpty { names }.distinct()
            .map { Workspace(id = it, name = it, hostId = "", remotePath = "") }

    private fun updateSyncedWorkspaces(names: List<String>, remap: (AppUiState) -> AppUiState = { it }) {
        _state.update { current ->
            val next = remap(current).copy(syncedWorkspaces = names.distinct())
            val workspaces = workspaceModels(next, emptyList())
            next.copy(workspaces = workspaces, workspaceSplitIds = listOf(null) + workspaces.map { it.id })
        }
    }

    private fun publishAccountLayout(photosChanged: Boolean = false) {
        val layout = pendingLayout?.edited
        _state.update { current ->
            val mapping = AccountHostMap.resolve(current.hosts, accountStore.hostOverrides())
            val synced = isMultibotSynced(current)
            val workspaces = workspaceModels(current, if (synced) emptyList() else layout?.workspaces.orEmpty())
            val activeWorkspaceNames = workspaces.mapTo(mutableSetOf()) { it.name }
            val legacyAssignments: Map<String, String> = if (synced) emptyMap()
            else AccountHostMap.workspaceAssignments(current.sessions, layout, mapping)
            val assignments = (legacyAssignments + current.syncedSessionWorkspaces)
                .filterValues { it in activeWorkspaceNames }
            if (layout != null) {
                sessionReads.applySharedBotLooks(layout.tabs.mapNotNull { tab ->
                    AccountHostMap.sessionKey(tab, current.sessions, mapping)?.let { it to (tab.face to tab.color) }
                }.toMap())
                sessionReads.applySyncedBotPhotos(layout.tabs.mapNotNull { tab ->
                    AccountHostMap.sessionKey(tab, current.sessions, mapping)?.let { it to botPhotos.file(tab)?.absolutePath }
                }.toMap())
            }
            current.copy(accountLayout = layout, botPhotoRevision = current.botPhotoRevision + if (photosChanged) 1 else 0,
                accountPending = pendingLayout?.dirty == true, accountHosts = mapping,
                workspaces = workspaces, workspaceSplitIds = listOf(null) + workspaces.map { it.id }, sessionWorkspaceIds = assignments,
                readerSession = current.readerSession?.let { open ->
                    layout?.let { AccountHostMap.tabFor(open, it, mapping) }?.let { AccountHostMap.sessionFor(it, current.sessions, mapping, layout) } ?: open
                },
                terminalSession = current.terminalSession?.let { open ->
                    layout?.let { AccountHostMap.tabFor(open, it, mapping) }?.let { AccountHostMap.sessionFor(it, current.sessions, mapping, layout) } ?: open
                },
            ).let { next ->
                next.copy(selectedWorkspaceId = if (current.selectedWorkspaceId in next.visibleWorkspaceSplitIds) current.selectedWorkspaceId else next.fallbackSplitId)
            }
        }
    }

    private fun saveAccountLayout(value: PendingLayout, afterSaved: (() -> Unit)? = null) {
        val account = syncAuth.accountId() ?: throw IllegalStateException("Sign in before editing account workspaces")
        val mapping = AccountHostMap.resolve(_state.value.hosts, accountStore.hostOverrides())
        val next = value.copy(
            base = if (syncAuth.supportsHosts) value.base else value.base.copy(hosts = null),
            edited = value.edited.copy(hosts = if (syncAuth.supportsHosts) AccountHosts.publish(value.edited.hosts, mapping) else null),
        )
        if (afterSaved == null) {
            accountStore.save(account, next)
        } else {
            val generation = accountGeneration
            val persisted = accountStore.saveAsync(account, next)
            viewModelScope.launch {
                try {
                    withContext(Dispatchers.IO) { persisted.get() }
                    if (generation == accountGeneration) afterSaved()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failed: Exception) {
                    if (generation == accountGeneration) _state.update {
                        it.copy(accountError = failed.cause?.message ?: failed.message ?: "Could not save session use")
                    }
                }
            }
        }
        pendingLayout = next
        publishAccountLayout()
        stageSyncedLocalChanges()
    }

    fun editAccountLayout(edit: (AccountLayout) -> AccountLayout): String? {
        if (!_state.value.signedIn) return "Sign in before editing account workspaces"
        val pending = pendingLayout ?: return "Pull the account layout before editing"
        return try {
            saveAccountLayout(pending.edit(edit(pending.edited).validate()))
            syncAccount()
            null
        } catch (e: Exception) { e.message ?: "Could not save account edit" }
    }

    fun setAccountBotAppearance(identity: String, face: Int?, color: Int?) {
        editAccountLayout { it.setAppearance(identity, face, color) }?.let { error -> _state.update { it.copy(accountError = error) } }
    }

    fun setAccountWorkspaceColor(name: String, color: Int?) {
        editAccountLayout { it.setWorkspaceColor(name, color) }?.let { error -> _state.update { it.copy(accountError = error) } }
    }

    fun renameAccountWorkspace(old: String, name: String): String? {
        if (!_state.value.signedIn) return "Sign in before editing account workspaces"
        val pending = pendingLayout ?: return "Pull the account layout before editing"
        val trimmed = name.trim()
        val synced = _state.value.syncedWorkspaces
        if (old in synced && trimmed != old) {
            if (trimmed.isEmpty()) return "Enter a workspace name"
            if (trimmed in synced || trimmed.length > 32 || trimmed.toByteArray(Charsets.UTF_8).size > 31) {
                return "Workspace names must be unique and at most 31 UTF-8 bytes"
            }
        }
        return try {
            saveAccountLayout(pending.renameWorkspace(old, trimmed))
            if (old in synced) renameSyncedWorkspace(old, trimmed)
            syncAccount()
            if (old !in pending.edited.workspaces) syncMultibot(accountGeneration)
            null
        } catch (e: Exception) { e.message ?: "Could not save account edit" }
    }

    private fun renameSyncedWorkspace(old: String, name: String) {
        updateSyncedWorkspaces(_state.value.syncedWorkspaces.map { if (it == old) name else it }) { current ->
            current.copy(
                syncedSessionWorkspaces = current.syncedSessionWorkspaces.mapValues { (_, workspace) ->
                    if (workspace == old) name else workspace
                },
                exportedSessionWorkspaces = current.exportedSessionWorkspaces.mapValues { (_, workspace) ->
                    if (workspace == old) name else workspace
                },
                sessionWorkspaceIds = current.sessionWorkspaceIds.mapValues { (_, workspace) ->
                    if (workspace == old) name else workspace
                },
                selectedWorkspaceId = if (current.selectedWorkspaceId == old) name else current.selectedWorkspaceId,
            )
        }
    }

    fun renameAccountGroup(old: String, name: String): String? = editAccountLayout { it.renameGroup(old, name.trim()) }

    fun addAccountSession(session: TmuxSession, workspace: String): String? {
        val slot = _state.value.accountHosts.entries.firstOrNull { it.value.id == session.hostId }?.key
            ?: return "Map this SSH profile to an account host first; direct inne/agent tmux is not host 0"
        return editAccountLayout { layout ->
            val existing = AccountHostMap.tabFor(session, layout, _state.value.accountHosts)
            if (existing != null) layout.moveTab(existing.identity, workspace)
            else layout.addTab(AccountTab(session.displayName.take(64), session.name, slot, workspace))
        }
    }

    fun closeAccountTab(tab: AccountTab) {
        editAccountLayout { it.closeTab(tab.identity) }?.let { error -> _state.update { it.copy(accountError = error) } }
    }

    private fun importAccountHosts(layout: AccountLayout) {
        if (!syncAuth.supportsHosts) return
        val local = hosts.load()
        val overrides = accountStore.hostOverrides()
        val merged = AccountHosts.merge(layout.hosts.orEmpty(), local, overrides)
        merged.profiles.filter { profile -> local.none { it.id == profile.id && it.label == profile.label } }.forEach(hosts::upsert)
        merged.overrides.filter { (slot, id) -> overrides[slot] != id }.forEach { (slot, id) -> accountStore.setHost(slot, id) }
        _state.update { it.copy(hosts = hosts.load() + it.bridgedHosts) }
    }

    private fun syncDeviceKeys() {
        if (!syncAuth.hasSession() || deviceKeyRefreshRunning || _state.value.deviceApprovalBusy) return
        deviceKeyRefreshRunning = true
        val generation = accountGeneration
        viewModelScope.launch {
            try {
                deviceKeyMutex.withLock {
                    if (generation != accountGeneration || _state.value.deviceApprovalBusy) return@withLock
                    val listing = withContext(Dispatchers.IO) {
                        val publicKey = app.deviceKeyStore.ensure()
                        if (app.deviceKeyClient.publish(publicKey) == null) null else app.deviceKeyClient.list()
                    }
                    if (generation != accountGeneration || _state.value.deviceApprovalBusy) return@withLock
                    val entry = listing?.keys?.firstOrNull {
                        it.status == DeviceKeyStatus.PENDING && it.deviceId != listing.deviceId
                    }
                    pendingDeviceEntry = entry
                    _state.update { current ->
                        current.copy(
                            pendingDevice = entry?.let { PendingDevice(it.deviceId, it.name, sshKeyFingerprint(it.publicKey)) },
                            deviceApprovalError = current.deviceApprovalError.takeIf { current.pendingDevice?.id == entry?.deviceId },
                        )
                    }
                    if (listing != null) withContext(Dispatchers.IO) {
                        app.deviceApproval.cleanupRevoked(listing, hosts.load()).forEach {
                            Log.w("DeviceKeys", "Could not remove a revoked device key from ${it.host.label}")
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            } finally {
                deviceKeyRefreshRunning = false
            }
        }
    }

    fun approveDevice() {
        val entry = pendingDeviceEntry ?: return
        if (!_state.value.signedIn || _state.value.deviceApprovalBusy) return
        val generation = accountGeneration
        _state.update { it.copy(deviceApprovalBusy = true, deviceApprovalError = null) }
        viewModelScope.launch {
            var approved = false
            try {
                val result = deviceKeyMutex.withLock {
                    if (generation != accountGeneration) return@launch
                    withContext(Dispatchers.IO) { app.deviceApproval.approve(entry, hosts.load()) }
                }
                if (generation != accountGeneration) return@launch
                approved = result.approved
                if (approved) {
                    pendingDeviceEntry = null
                    _state.update { it.copy(pendingDevice = null) }
                } else {
                    val names = result.failures.map { it.host.label }.distinct().joinToString(", ")
                    val error = if (names.isEmpty()) "Could not approve this device. Try again."
                        else "Could not add it to $names. Try again."
                    _state.update { it.copy(deviceApprovalError = error) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == accountGeneration) _state.update {
                    it.copy(deviceApprovalError = "Could not approve this device. Try again.")
                }
            } finally {
                if (generation == accountGeneration) {
                    _state.update { it.copy(deviceApprovalBusy = false) }
                    if (approved) syncDeviceKeys()
                }
            }
        }
    }

    fun denyDevice() {
        val entry = pendingDeviceEntry ?: return
        if (!_state.value.signedIn || _state.value.deviceApprovalBusy) return
        val generation = accountGeneration
        _state.update { it.copy(deviceApprovalBusy = true, deviceApprovalError = null) }
        viewModelScope.launch {
            try {
                val denied = deviceKeyMutex.withLock {
                    if (generation != accountGeneration) return@launch
                    withContext(Dispatchers.IO) { app.deviceApproval.deny(entry, hosts.load()) }
                }
                if (generation != accountGeneration) return@launch
                if (denied) {
                    pendingDeviceEntry = null
                    _state.update { it.copy(pendingDevice = null) }
                } else _state.update { it.copy(deviceApprovalError = "Could not decline this device. Try again.") }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation == accountGeneration) _state.update {
                    it.copy(deviceApprovalError = "Could not decline this device. Try again.")
                }
            } finally {
                if (generation == accountGeneration) _state.update { it.copy(deviceApprovalBusy = false) }
            }
        }
    }

    fun syncAccount() {
        if (accountRequestRunning) return
        accountRequestRunning = true
        val generation = accountGeneration
        viewModelScope.launch {
            _state.update { it.copy(accountSyncing = true) }
            try {
                val finishedLogin = syncAuth.finishPending()
                if (generation != accountGeneration) return@launch
                if (finishedLogin) {
                    pendingLayout = accountStore.load(syncAuth.accountId())
                    usedStampThrottle = UsedStampThrottle(pendingLayout?.base)
                    publishAccountLayout()
                    loadCachedMultibotSnapshot(generation)
                }
                if (!syncAuth.hasSession()) return@launch
                uploadCrashReport()
                syncDictationKey(generation)
                _state.update { it.copy(signedIn = true) }
                syncDeviceKeys()
                try {
                    val remote = syncLegacyLayout(generation)
                    if (remote != null && generation == accountGeneration) syncLegacyPhotos(remote)
                } catch (legacyError: Exception) {
                    if (legacyError is CancellationException) throw legacyError
                    if (generation == accountGeneration) {
                        _state.update { it.copy(signedIn = syncAuth.hasSession(), accountError = legacyError.message ?: "Account offline; pending edits saved") }
                    }
                }
                if (generation == accountGeneration && syncAuth.hasSession()) syncMultibot(generation)
            } catch (e: Exception) {
                if (generation == accountGeneration) _state.update {
                    it.copy(signedIn = syncAuth.hasSession(), accountError = e.message ?: "Account offline; pending edits saved")
                }
            } finally {
                accountRequestRunning = false
                _state.update { it.copy(accountSyncing = false) }
            }
        }
    }

    private suspend fun syncLegacyLayout(generation: Int): AccountLayout? {
        var remote = AccountLayout.response(syncAuth.request("GET", "/v1/layout").json)
        if (generation != accountGeneration) return null
        importAccountHosts(remote)
        usedStampThrottle.observe(remote)
        saveAccountLayout(pendingLayout?.pull(remote) ?: PendingLayout(remote))
        val layoutChanged = lastRemoteRevision?.let { it != remote.revision } == true
        lastRemoteRevision = remote.revision
        if (layoutChanged && foreground.value && inboxVisible.value) refresh()
        var retries = 0
        var retryConflict = false
        while (pendingLayout?.let { it.dirty && (retryConflict || usedStampThrottle.shouldPush(it)) } == true && retries++ < 4) {
            val sentPending = pendingLayout!!
            val sent = sentPending.edited
            val reply = syncAuth.request("PUT", "/v1/layout", JSONObject().put("base_revision", remote.revision).put("layout", sent.copy(hosts = if (syncAuth.supportsHosts) AccountHosts.publish(remote.hosts, _state.value.accountHosts) else null).json(includeWorkspaceColors = syncAuth.supportsWorkspaceColors)))
            if (generation != accountGeneration) return null
            retryConflict = reply.status == 409
            if (retryConflict) {
                remote = AccountLayout.response(syncAuth.request("GET", "/v1/layout").json)
                if (generation != accountGeneration) return null
                importAccountHosts(remote)
                usedStampThrottle.observe(remote)
                saveAccountLayout(pendingLayout!!.pull(remote))
            } else {
                remote = AccountLayout.response(reply.json)
                importAccountHosts(remote)
                usedStampThrottle.observe(remote)
                saveAccountLayout(pendingLayout!!.acknowledge(sentPending, remote))
            }
        }
        _state.update { it.copy(accountError = if (pendingLayout?.let { usedStampThrottle.shouldPush(it) } == true) "Account changed repeatedly; pending edits will retry" else null) }
        return remote
    }

    private suspend fun syncLegacyPhotos(remote: AccountLayout) {
        val generation = accountGeneration
        val photoTabs = if (syncAuth.supportsBotPhotos) remote.tabs else emptyList()
        if (withContext(Dispatchers.IO) { botPhotos.sync(photoTabs, syncAuth::botPhoto) } && generation == accountGeneration) {
            publishAccountLayout(photosChanged = true)
        }
    }

    private fun localState(state: AppUiState): SyncLocalState {
        val mapping = AccountHostMap.resolve(state.hosts, accountStore.hostOverrides())
        return MultibotLocalState.build(
            pendingLayout?.edited ?: state.accountLayout,
            state.hosts,
            mapping,
            state.sessions,
            state.pinnedSessionKeys,
            collapsedSections = state.collapsedSectionKeys,
            reads = state.sessions.associate { SessionReadStore.key(it.hostId, it.name) to sessionReads.storedReadState(it) },
            syncedWorkspaces = state.syncedWorkspaces,
            syncedSessionWorkspaces = state.exportedSessionWorkspaces,
            hibernations = state.sessionLifecycles.mapValues { (_, lifecycle) ->
                LocalHibernation(
                    indefinitely = lifecycle.hibernatedIndefinitely,
                    remindAtMs = lifecycle.remindAtMs,
                    note = lifecycle.reminderNote,
                    wakeOnReply = lifecycle.hibernateWakeOnReply,
                    dissolvedAtMs = lifecycle.dissolvedAtMs,
                    wokeAtMs = lifecycle.wokeAtMs,
                )
            },
            syncedFavorites = state.syncedFavoriteSessionKeys,
            syncedUnfavorited = state.syncedUnfavoritedSessionKeys,
            syncedMuted = state.syncedMutedSessionKeys,
            syncedUnmuted = state.syncedUnmutedSessionKeys,
            syncedFrequentActivity = state.syncedFrequentActivity,
            syncedInboxSplits = state.syncedInboxSplits,
            workspaceArchiveChoices = workspaceStore.archiveOverrides(),
            syncedInboxExcluded = state.syncedInboxExcludedSessionKeys,
            syncedInboxIncluded = state.syncedInboxIncludedSessionKeys,
            multibotSynced = isMultibotSynced(state),
        )
    }

    private fun stageSyncedLocalChanges() {
        val state = _state.value
        val previous = lastSyncedSnapshot ?: SyncSnapshot.EMPTY
        val local = localState(state)
        val live = previous.favorites.filterValues { !it.deleted && it.value == true }.keys
        val liveExcluded = previous.inboxExcluded.filterValues { !it.deleted && it.value == true }.keys
        val staged = local.copy(
            removedFavorites = (live intersect local.unfavorited) - local.favorites,
            removedInboxExcluded = (liveExcluded intersect local.inboxIncluded) - local.inboxExcluded,
        )
        lastSyncedSnapshot = MultibotSyncExport.snapshot(previous, staged, System.currentTimeMillis())
        lastSyncedSignature = null
    }

    private fun syncMultibot(generation: Int) {
        if (multibotSyncRunning || !syncAuth.hasSession()) return
        val account = syncAuth.accountId() ?: return
        val local = localState(_state.value)
        multibotSyncRunning = true
        viewModelScope.launch {
            try {
                val run = withContext(Dispatchers.IO) { runCatching { syncEngine.run(account, local) }.getOrNull() }
                if (generation == accountGeneration && run is SyncRun.Done) applyMultibotRun(run)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            } finally {
                multibotSyncRunning = false
            }
        }
    }

    private fun applyMultibotRun(run: SyncRun.Done) {
        val state = _state.value
        lastSyncedSnapshot = run.merged
        lastSyncedIconFiles = run.iconFiles
        val mapping = AccountHostMap.resolve(state.hosts, accountStore.hostOverrides())
        val current = pendingLayout?.edited ?: state.accountLayout
        val applied = MultibotSyncApply.apply(run.merged, state.hosts, current, mapping, state.sessions)
        applied.hosts.filter { updated -> !updated.isBridged && state.hosts.firstOrNull { it.id == updated.id } != updated }
            .forEach(hosts::upsert)
        val layout = applied.layout
        val pending = pendingLayout
        if (layout != null && current != null && pending != null && !layout.sameContent(current)) {
            pendingLayout = pending.copy(edited = layout)
            syncAuth.accountId()?.let { account -> runCatching { accountStore.save(account, pendingLayout!!) } }
        }
        val iconPaths = applied.favicons.mapNotNull { (android, basename) ->
            run.iconFiles[basename]?.let { android to it }
        }.toMap()
        val resolvedIcons = if (run.merged.sessionMeta.isNotEmpty() || run.merged.workspaces.isNotEmpty()) {
            state.sessions.filter { it.isMultibot }.associate { session ->
                val key = SessionReadStore.key(session.hostId, session.name)
                val synced = applied.favicons[key]?.let(run.iconFiles::get) ?: sessionReads.syncedFavicon(session)
                key to synced.takeIf { key in applied.favicons }
            }
        } else {
            iconPaths
        }
        sessionReads.applySyncedFavicons(resolvedIcons)
        val clearedFavicons = resolvedIcons.filterValues { it == null }.keys
        val pins = if (applied.pins.isEmpty()) state.pinnedSessionKeys else pinnedChats.applySynced(applied.pins)
        if (layout != null) publishAccountLayout()
        val collapsed = applied.sectionCollapse?.applyTo(state.collapsedSectionKeys)
            ?.takeIf { it != state.collapsedSectionKeys }
            ?.also(sessionReads::setCollapsedInboxSections)
        val plans = LinkedHashMap<String, ReadStatePlan>()
        state.sessions.forEach { session ->
            val key = SessionReadStore.key(session.hostId, session.name)
            if (key !in applied.unreadBoundaries && key !in applied.waitingSessions) return@forEach
            val plan = MultibotSyncReads.plan(
                sessionReads.storedReadState(session),
                applied.unreadBoundaries[key],
                applied.waitingSessions[key],
            )
            if (plan.empty) return@forEach
            sessionReads.applyReadStatePlan(session, plan)
            plans[key] = plan
        }
        val archived = plans.filterValues { it.archive != null }.keys
        val restored = plans.filterValues { it.restore }.keys
        finishedWorkspaceArchiveChoices(applied)
        val archivedWorkspaces = applied.syncedWorkspaceNames.takeIf { it.isNotEmpty() }
            ?.let { workspaceStore.syncHidden(applied.hiddenWorkspaces) } ?: state.archivedWorkspaceIds
        _state.update { current ->
            val base = current.withSynced(
                applied,
                applied.syncedWorkspaces,
                mapping,
            ).copy(
                hosts = hosts.load() + current.bridgedHosts,
                pinnedSessionKeys = pins,
                sessionFavicons = (current.sessionFavicons - clearedFavicons) + iconPaths,
                collapsedSectionKeys = collapsed ?: current.collapsedSectionKeys,
                archivedSessionKeys = current.archivedSessionKeys - restored + archived,
                syncedHibernatedSessionKeys = applied.hibernatedSessionKeys,
                sessionLifecycles = current.sessionLifecycles + applied.sessionLifecycle.mapValues { (_, synced) ->
                    SessionLifecycle(
                        hibernatedIndefinitely = synced.hibernatedIndefinitely,
                        remindAtMs = synced.remindAtMs,
                        hibernateWakeOnReply = synced.hibernateWakeOnReply,
                        reminderNote = synced.reminderNote,
                        wokeAtMs = synced.wokeAtMs,
                        dissolvedAtMs = synced.dissolvedAtMs,
                    )
                },
            )
            val unreadKeys = computeUnreadSessionKeys(base.sessions, base.archivedSessionKeys, base, mapping)
            val synced = base.copy(
                unreadSessionKeys = unreadKeys,
                unreadCounts = current.unreadCounts.filterKeys { it in unreadKeys },
            )
            if (archivedWorkspaces != synced.archivedWorkspaceIds) synced.withArchivedWorkspaceIds(archivedWorkspaces)
            else synced.withVisibleSelection()
        }
        if (archivedWorkspaces != state.archivedWorkspaceIds || _state.value.selectedWorkspaceId != state.selectedWorkspaceId) {
            workspaceStore.saveSelectedSplitId(_state.value.selectedWorkspaceId)
        }
    }

    private fun finishedWorkspaceArchiveChoices(applied: SyncApplied) {
        val overrides = workspaceStore.archiveOverrides()
        if (overrides.isEmpty()) return
        val hidden = applied.hiddenWorkspaces
        val converged = overrides.filter { (name, archived) -> name in applied.syncedWorkspaceNames && (name in hidden) == archived }
        if (converged.isNotEmpty()) workspaceStore.clearArchiveOverrides(converged.keys)
    }

    private fun loadCachedMultibotSnapshot(generation: Int) {
        if (lastSyncedSnapshot != null) return
        val account = syncAuth.accountId() ?: return
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { runCatching { syncJournal.load(account) }.getOrNull() }
            if (generation != accountGeneration || cached == null || lastSyncedSnapshot != null) return@launch
            lastSyncedSnapshot = cached
            lastSyncedSignature = null
            _state.update { current -> reapplySyncedSnapshot(current) }
        }
    }

    private fun reapplySyncedSnapshot(state: AppUiState): AppUiState {
        val snapshot = lastSyncedSnapshot ?: return state
        val signature = state.hosts.map { "${it.id}:${it.label}" } to state.sessions.map {
            "${SessionReadStore.key(it.hostId, it.name)}|${it.workingDirectory}|${it.workspaceName}"
        }
        if (signature == lastSyncedSignature) return state
        lastSyncedSignature = signature
        return state.withSyncedCached(snapshot)
    }

    private fun AppUiState.withSyncedCached(snapshot: SyncSnapshot): AppUiState {
        val mapping = AccountHostMap.resolve(hosts, accountStore.hostOverrides())
        val applied = MultibotSyncApply.apply(snapshot, hosts, pendingLayout?.edited ?: accountLayout, mapping, sessions)
        return withSynced(applied, applied.syncedWorkspaces, mapping).withVisibleSelection()
    }

    private fun AppUiState.withSynced(
        applied: SyncApplied,
        syncedWorkspaces: List<String>,
        mapping: Map<Int, HostProfile>,
    ): AppUiState {
        val next = copy(
            syncedWorkspaces = syncedWorkspaces,
            syncedSessionWorkspaces = applied.sessionWorkspaces,
            exportedSessionWorkspaces = applied.explicitSessionWorkspaces,
            syncedFavoriteSessionKeys = applied.favoriteSessionKeys,
            syncedUnfavoritedSessionKeys = applied.unfavoritedSessionKeys,
            syncedMutedSessionKeys = applied.mutedSessionKeys,
            syncedUnmutedSessionKeys = applied.unmutedSessionKeys,
            syncedInboxExcludedSessionKeys = applied.inboxExcludedSessionKeys,
            syncedInboxIncludedSessionKeys = applied.inboxIncludedSessionKeys,
            syncedFrequentActivity = applied.frequentActivity,
            syncedInboxSplits = applied.inboxSplits ?: syncedInboxSplits,
        )
        val synced = isMultibotSynced(next)
        val workspaces = workspaceModels(next, if (synced) emptyList() else next.accountLayout?.workspaces.orEmpty())
        val activeWorkspaceNames = workspaces.mapTo(mutableSetOf()) { it.name }
        val legacyAssignments: Map<String, String> = if (synced) emptyMap()
        else AccountHostMap.workspaceAssignments(next.sessions, next.accountLayout, mapping)
        return next.copy(
            workspaces = workspaces,
            workspaceSplitIds = listOf(null) + workspaces.map { it.id },
            sessionWorkspaceIds = (legacyAssignments + applied.sessionWorkspaces)
                .filterValues { it in activeWorkspaceNames },
        )
    }

    private fun isMultibotSynced(state: AppUiState = _state.value): Boolean =
        lastSyncedSnapshot != null || state.syncedWorkspaces.isNotEmpty() || hasSyncJournal()

    private fun hasSyncJournal(): Boolean {
        syncJournalPresent?.let { return it }
        val account = syncAuth.accountId() ?: return false
        return syncJournal.hasJournal(account).also { syncJournalPresent = it }
    }

    override fun onCleared() {
        voiceCall.close()
        networkReturn.stop()
        _state.value.terminal?.close()
        closeWarmReaders()
        multibotConnections.values.forEach { it.second.close() }
        multibotConnections.clear()
        super.onCleared()
    }

    private data class HostRefresh(
        val hostId: String,
        val sessions: List<TmuxSession> = emptyList(),
        val etaStates: Map<String, TmuxText.SessionEtaState> = emptyMap(),
        val error: String? = null,
        val hostKey: PresentedHostKey? = null,
    )

    private fun inboxTopToBottom(state: AppUiState): List<TmuxSession> = SessionBucketFilter.visible(
        sessions = state.inboxSessions,
        bucket = state.sessionBucket,
        archivedKeys = state.archivedSessionKeys,
        unreadKeys = state.unreadSessionKeys,
        unreadOnly = state.unreadOnly,
        hibernatedKeys = state.syncedHibernatedSessionKeys,
        dissolvedKeys = state.sessionLifecycles.filterValues { it.dissolved }.keys,
        lifecycle = { state.sessionLifecycles[SessionReadStore.key(it.hostId, it.name)] },
    )
        .filterNot { isHiddenAsMuted(it, state) }
        .filterNot { isHiddenFromInbox(it, state) }
        .filter { session ->
            val key = SessionReadStore.key(session.hostId, session.name)
            when (state.selectedWorkspaceId) {
                null -> true
                FAVORITES_SPLIT_ID -> isFavoriteSession(session, state)
                FREQUENT_SPLIT_ID -> true
                PROACTIVE_WORKSPACE_ID -> session.activeProactive() != null
                else -> state.sessionWorkspaceIds[key] == state.selectedWorkspaceId
            }
        }
        .let { sessions ->
            if (state.selectedWorkspaceId == FREQUENT_SPLIT_ID) {
                frequentSessions(sessions, state.accountLayout, state.accountHosts, System.currentTimeMillis(), state.syncedFrequentActivity)
            } else SessionSearch.newestFirst(
                sessions, state.sessionInteractionEpochSeconds, state.accountLayout, state.accountHosts,
                state.syncedFrequentActivity, state.sessionLifecycles, System.currentTimeMillis(),
            )
        }
        .let { sessions ->
            InboxOrder.topToBottom(sessions, state.inboxPinnedKeys(), state.newestSessionsAtBottom)
        }

    private companion object {
        const val ROOM_POLL_MS = 4_000L
        const val MAX_WARM_READERS = 3
        const val READER_CACHE_TTL_MS = 15 * 60 * 1000L
        const val MAX_PRIVATE_KEY_BYTES = 256 * 1024
        const val MAX_DISPLAY_NAME_LENGTH = 63
        const val IDLE_OBSERVATIONS_TO_RELEASE = 2
        const val SESSION_REFRESH_INTERVAL_MS = 2_000L
        const val BRIDGE_RECONNECT_MS = 5_000L
        const val BRIDGE_ANNOUNCE_MS = 20_000L
        const val MAX_SESSION_REFRESH_INTERVAL_MS = 8_000L
        const val PREFETCH_SESSIONS = 4
        const val PREFETCH_HOST_GAP_MS = 45_000L
        const val SWITCH_UNAVAILABLE = "Switch AI is not available for this chat"
        const val SWITCH_BUSY = "Wait for the current reply to finish before switching AI"
        const val RESTARTING = "Restarting session…"
        const val RESTART_FAILED = "Could not restart the session"
    }
}

internal fun resolveMentionedSession(
    target: String,
    sessions: List<TmuxSession>,
    hosts: List<HostProfile>,
): TmuxSession? {
    val exact = sessions.firstOrNull { it.name == target || it.multibotSessionId == target }
    if (exact != null) return exact
    val colon = target.indexOf(':')
    val prefixed = colon > 0 && colon < target.length - 1
    val label = if (prefixed) target.substring(0, colon) else ""
    val id = if (prefixed) target.substring(colon + 1) else target
    if (prefixed) {
        val byHost = sessions.firstOrNull { session ->
            hosts.firstOrNull { it.id == session.hostId }?.label?.equals(label, ignoreCase = true) == true &&
                (session.name == id || session.multibotSessionId == id)
        }
        if (byHost != null) return byHost
        val byId = sessions.firstOrNull { it.name == id || it.multibotSessionId == id }
        if (byId != null) return byId
    }
    return sessions.firstOrNull { it.displayName.equals(target, ignoreCase = true) }
}
