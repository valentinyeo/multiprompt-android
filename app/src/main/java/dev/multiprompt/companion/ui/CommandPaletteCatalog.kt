package dev.multiprompt.companion.ui

import dev.multiprompt.companion.BuildConfig
import dev.multiprompt.companion.model.activeProactive
import dev.multiprompt.companion.terminal.SessionCliResume

internal data class PaletteActions(
    val newSession: () -> Unit,
    val newRoom: (() -> Unit)? = null,
    val newWorkspace: () -> Unit,
    val openSettings: () -> Unit,
    val voiceSettings: () -> Unit,
    val setTheme: (AppTheme) -> Unit,
    val selectBucket: (dev.multiprompt.companion.SessionBucket) -> Unit,
    val unreadOnly: Boolean,
    val toggleUnreadOnly: () -> Unit,
    val refresh: () -> Unit,
    val restartIdleChats: () -> Unit = {},
    val arrangeSplits: () -> Unit = {},
    val aiUsage: () -> Unit,
    val usageLimits: () -> Unit = {},
    val releaseNotes: () -> Unit,
    val account: PaletteAccount,
    val theme: AppTheme,
    val voiceCallActive: Boolean = false,
    val toggleVoiceCall: (() -> Unit)? = null,
    val foldOldBackgroundUpdates: Boolean = true,
    val toggleFoldOldBackgroundUpdates: (() -> Unit)? = null,
    val showSidebarGroups: Boolean = true,
    val toggleSidebarGroups: (() -> Unit)? = null,
    val smartSections: PaletteSmartSections? = null,
    val switchToAll: (() -> Unit)? = null,
    val switchToProactive: (() -> Unit)? = null,
)

internal data class PaletteAccount(
    val signedIn: Boolean,
    val onSignIn: () -> Unit,
    val onSignOut: () -> Unit,
)

internal object PaletteIds {
    const val NEW_SESSION = "new-session"
    const val NEW_ROOM = "new-room"
    const val NEW_WORKSPACE = "new-workspace"
    const val OPEN_SETTINGS = "open-settings"
    const val VOICE_SETTINGS = "voice-settings"
    const val THEME_DAY = "theme-day"
    const val THEME_NIGHT = "theme-night"
    const val FOLD_UPDATES = "fold-updates"
    const val SIDEBAR_GROUPS = "sidebar-groups"
    const val SMART_SECTIONS = "smart-sections"
    const val SMART_SECTION_UNREAD = "smart-section-unread"
    const val SMART_SECTION_PROACTIVE = "smart-section-proactive"
    const val SMART_SECTION_IDLE = "smart-section-idle"
    const val WORKSPACE_ALL = "workspace-all"
    const val WORKSPACE_PROACTIVE = "workspace-proactive"
    const val VIEW_INBOX = "view-inbox"
    const val VIEW_DONE = "view-done"
    const val VIEW_HIBERNATE = "view-hibernate"
    const val VIEW_DISSOLVED = "view-dissolved"
    const val TOGGLE_UNREAD_ONLY = "toggle-unread-only"
    const val REFRESH_SESSIONS = "refresh-sessions"
    const val REFRESH = "refresh"
    const val AI_USAGE = "ai-usage"
    const val USAGE_LIMITS = "usage-limits"
    const val RELEASE_NOTES = "release-notes"
    const val ACCOUNT_AUTH = "account-auth"
    const val ARRANGE_SPLITS = "arrange-splits"
    const val RESTART_IDLE_CHATS = "restart-idle-chats"
    const val EDIT_ROOM = "edit-room"
    const val PAGE_OPEN_BROWSER = "page-open-browser"
    const val PAGE_CLOSE = "page-close"
    const val COMPUTER_VIEWER_ADDRESS = "computer-viewer-address"
    const val COMPUTER_FULL_SCREEN = "computer-full-screen"
    const val COMPUTER_HIDE = "computer-hide"
    const val VOICE_CALL = "voice-call"
    const val PROACTIVE_MODE = "proactive-mode"
}

internal fun globalPaletteCommands(actions: PaletteActions): List<PaletteCommand> = buildList {
    add(
        PaletteCommand(
            id = PaletteIds.NEW_SESSION,
            label = "New session",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("new chat", "start", "create", "claude", "codex", "pi"),
            onRun = actions.newSession,
        ),
    )
    actions.newRoom?.let { newRoom ->
        add(
            PaletteCommand(
                id = PaletteIds.NEW_ROOM,
                label = "New Room",
                category = PaletteCategory.WORKSPACES,
                contexts = setOf(PaletteContext.INBOX, PaletteContext.ROOM),
                keywords = listOf("group chat", "create room", "multi bot"),
                onRun = newRoom,
            ),
        )
    }
    add(
        PaletteCommand(
            id = PaletteIds.NEW_WORKSPACE,
            label = "New workspace",
            category = PaletteCategory.WORKSPACES,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("folder", "project", "split"),
            onRun = actions.newWorkspace,
        ),
    )
    actions.switchToAll?.let { switchToAll ->
        add(
            PaletteCommand(
                id = PaletteIds.WORKSPACE_ALL,
                label = "Switch to All workspace",
                category = PaletteCategory.WORKSPACES,
                keywords = listOf("all sessions", "all chats", "all workspace", "flat list"),
                onRun = switchToAll,
            ),
        )
    }
    actions.switchToProactive?.let { switchToProactive ->
        add(
            PaletteCommand(
                id = PaletteIds.WORKSPACE_PROACTIVE,
                label = "Switch to Proactive workspace",
                category = PaletteCategory.WORKSPACES,
                keywords = listOf("proactive", "proactive chats", "scheduled", "autopilot", "heartbeat"),
                onRun = switchToProactive,
            ),
        )
    }
    actions.toggleVoiceCall?.let { toggleVoiceCall ->
        add(
            PaletteCommand(
                id = PaletteIds.VOICE_CALL,
                label = if (actions.voiceCallActive) "End voice call" else "Start voice call",
                category = PaletteCategory.CHAT,
                keywords = listOf("voice", "call", "talk", "phone", "mic", "cohere", "aura"),
                detail = if (actions.voiceCallActive) "Live" else null,
                onRun = toggleVoiceCall,
            ),
        )
    }
    add(
        PaletteCommand(
            id = PaletteIds.OPEN_SETTINGS,
            label = "Open Settings",
            category = PaletteCategory.SETTINGS,
            keywords = listOf("preferences", "config", "hosts", "servers"),
            onRun = actions.openSettings,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.VOICE_SETTINGS,
            label = "Voice & dictation settings",
            category = PaletteCategory.SETTINGS,
            keywords = listOf("deepgram", "cohere", "transcribe", "mic", "api key"),
            onRun = actions.voiceSettings,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.THEME_DAY,
            label = "Theme: Day (Alabaster Paper)",
            category = PaletteCategory.SETTINGS,
            keywords = listOf("light", "sunlight", "bright", "alabaster", "day"),
            detail = if (actions.theme == AppTheme.DAY) "Day" else null,
            onRun = { actions.setTheme(AppTheme.DAY) },
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.THEME_NIGHT,
            label = "Theme: Night (Obsidian OLED)",
            category = PaletteCategory.SETTINGS,
            keywords = listOf("dark", "black", "oled", "night"),
            detail = if (actions.theme != AppTheme.DAY) "Night" else null,
            onRun = { actions.setTheme(AppTheme.DARK) },
        ),
    )
    actions.toggleFoldOldBackgroundUpdates?.let { toggleFold ->
        add(
            PaletteCommand(
                id = PaletteIds.FOLD_UPDATES,
                label = FOLD_UPDATES_LABEL,
                category = PaletteCategory.SETTINGS,
                keywords = listOf("collapse status replies", "fold updates", "background updates"),
                detail = if (actions.foldOldBackgroundUpdates) "On" else "Off",
                onRun = toggleFold,
            ),
        )
    }
    actions.toggleSidebarGroups?.let { toggleGroups ->
        add(
            PaletteCommand(
                id = PaletteIds.SIDEBAR_GROUPS,
                label = SIDEBAR_GROUPS_LABEL,
                category = PaletteCategory.SETTINGS,
                keywords = listOf("hide groups", "ungroup", "flat list", "grouping", "sidebar groups"),
                detail = if (actions.showSidebarGroups) "On" else "Off",
                onRun = toggleGroups,
            ),
        )
    }
    actions.smartSections?.let { smart ->
        add(
            PaletteCommand(
                id = PaletteIds.SMART_SECTIONS,
                label = SMART_SECTIONS_LABEL,
                category = PaletteCategory.SETTINGS,
                keywords = listOf("auto sections", "split all sidebar"),
                detail = if (smart.config.enabled) "On" else "Off",
                onRun = smart.toggleAll,
            ),
        )
        add(
            PaletteCommand(
                id = PaletteIds.SMART_SECTION_UNREAD,
                label = "Smart section: Unread",
                category = PaletteCategory.SETTINGS,
                keywords = listOf("unread section"),
                detail = if (smart.config.shows(SmartSection.UNREAD)) "On" else "Off",
                onRun = { smart.toggleSection(SmartSection.UNREAD) },
            ),
        )
        add(
            PaletteCommand(
                id = PaletteIds.SMART_SECTION_PROACTIVE,
                label = "Smart section: Proactive",
                category = PaletteCategory.SETTINGS,
                keywords = listOf("proactive section"),
                detail = if (smart.config.shows(SmartSection.PROACTIVE)) "On" else "Off",
                onRun = { smart.toggleSection(SmartSection.PROACTIVE) },
            ),
        )
        add(
            PaletteCommand(
                id = PaletteIds.SMART_SECTION_IDLE,
                label = "Smart section: Idle (24h+)",
                category = PaletteCategory.SETTINGS,
                keywords = listOf("idle section", "sleeping chats"),
                detail = if (smart.config.shows(SmartSection.IDLE)) "On" else "Off",
                onRun = { smart.toggleSection(SmartSection.IDLE) },
            ),
        )
    }
    add(
        PaletteCommand(
            id = PaletteIds.VIEW_INBOX,
            label = "View: Inbox",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("open", "active", "sessions"),
            onRun = { actions.selectBucket(dev.multiprompt.companion.SessionBucket.OPEN) },
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.VIEW_DONE,
            label = "View: Done",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("archive", "waiting", "completed"),
            onRun = { actions.selectBucket(dev.multiprompt.companion.SessionBucket.WAITING) },
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.VIEW_HIBERNATE,
            label = "View: Hibernate",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("snooze", "remind", "later"),
            onRun = { actions.selectBucket(dev.multiprompt.companion.SessionBucket.ARCHIVE) },
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.VIEW_DISSOLVED,
            label = "View: Dissolved",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("deleted", "closed"),
            onRun = { actions.selectBucket(dev.multiprompt.companion.SessionBucket.DISSOLVED) },
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.TOGGLE_UNREAD_ONLY,
            label = "Toggle Unread-only filter",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("unread", "filter", "new"),
            detail = if (actions.unreadOnly) "On" else "Off",
            onRun = actions.toggleUnreadOnly,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.REFRESH_SESSIONS,
            label = "Refresh sessions",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("sync", "reload", "poll"),
            onRun = actions.refresh,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.ARRANGE_SPLITS,
            label = "Arrange Inbox splits",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("order", "move", "workspace", "tabs"),
            onRun = actions.arrangeSplits,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.RESTART_IDLE_CHATS,
            label = dev.multiprompt.companion.reader.RestartNewest.INBOX_LABEL,
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.INBOX),
            keywords = listOf("restart", "idle", "reload", "version"),
            onRun = actions.restartIdleChats,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.AI_USAGE,
            label = "AI usage & cost",
            category = PaletteCategory.ACCOUNT,
            keywords = listOf("spend", "tokens", "burn", "billing"),
            onRun = actions.aiUsage,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.USAGE_LIMITS,
            label = "Usage limits",
            category = PaletteCategory.ACCOUNT,
            keywords = listOf("quota", "subscription", "5-hour", "weekly", "rate limit"),
            onRun = actions.usageLimits,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.RELEASE_NOTES,
            label = "Release notes",
            category = PaletteCategory.ACCOUNT,
            keywords = listOf("changelog", "version", "update", "whats new"),
            detail = BuildConfig.VERSION_NAME,
            onRun = actions.releaseNotes,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.ACCOUNT_AUTH,
            label = if (actions.account.signedIn) "Account: Sign out" else "Account: Sign in",
            category = PaletteCategory.ACCOUNT,
            keywords = listOf("sync", "login", "logout", "account"),
            onRun = { if (actions.account.signedIn) actions.account.onSignOut() else actions.account.onSignIn() },
        ),
    )
}

internal fun chatPaletteCommands(
    session: dev.multiprompt.companion.model.TmuxSession,
    actions: PaletteActions,
    chat: PaletteChatActions,
    extras: List<PaletteCommand> = emptyList(),
): List<PaletteCommand> = buildList {
    addAll(globalPaletteCommands(actions))
    if (chat.infoAvailable) {
        add(
            PaletteCommand(
                id = "chat-info",
                label = "Chat info",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("context", "tokens", "cwd", "folder", "model", "details"),
                onRun = chat.info,
            ),
        )
    }
    if (chat.todosAvailable) {
        add(
            PaletteCommand(
                id = "toggle-todos",
                label = chat.todoLabel,
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("tasks", "checklist", "progress"),
                onRun = chat.todos,
            ),
        )
    }
    chat.copyChatId?.let { copyId ->
        add(
            PaletteCommand(
                id = "copy-chat-id",
                label = "Copy Chat ID",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("id", "session", "uuid"),
                onRun = copyId,
            ),
        )
    }
    add(
        PaletteCommand(
            id = "copy-latest-code",
            label = "Copy latest code block",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("code", "snippet", "clipboard"),
            onRun = chat.copyCode,
        ),
    )
    add(
        PaletteCommand(
            id = "toggle-dictation",
            label = "Toggle dictation",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("mic", "voice", "speak", "record"),
            detail = if (chat.dictating) "On" else "Off",
            onRun = chat.dictation,
        ),
    )
    add(
        PaletteCommand(
            id = "search-in-chat",
            label = "Search in chat",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("find", "grep", "search"),
            onRun = chat.search,
        ),
    )
    add(
        PaletteCommand(
            id = "model-options",
            label = chat.modelLabel ?: "Model & options",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("model", "effort", "change", "runtime", "harness"),
            detail = "Change ›",
            onRun = chat.modelOptions,
        ),
    )
    add(
        PaletteCommand(
            id = "enter-approve",
            label = "Enter / approve",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("enter", "approve", "confirm", "send"),
            enabled = chat.enterEnabled,
            onRun = chat.enter,
        ),
    )
    add(
        PaletteCommand(
            id = "interrupt-session",
            label = "Interrupt session",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("interrupt", "cancel", "abort", "stop"),
            enabled = chat.interruptEnabled,
            onRun = chat.interrupt,
        ),
    )
    if (chat.interruptAvailable) {
        add(
            PaletteCommand(
                id = "interrupt-turn",
                label = "Stop / interrupt turn",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("cancel", "abort", "stop", "working"),
                onRun = chat.stopTurn,
            ),
        )
    }
    if (chat.historyAvailable) {
        add(
            PaletteCommand(
                id = "session-history",
                label = "Session history",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("history", "scrollback", "alternate"),
                onRun = chat.history,
            ),
        )
    }
    add(
        PaletteCommand(
            id = "read-reply",
            label = if (chat.reading) "Stop reading" else "Read reply",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("speak", "read aloud", "voice", "tts"),
            onRun = chat.readReply,
        ),
    )
    add(
        PaletteCommand(
            id = "voice-mode",
            label = "Voice Mode",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("voice", "speak", "dictate", "hands free"),
            detail = if (chat.voiceMode) "On" else "Off",
            onRun = chat.voiceModeToggle,
        ),
    )
    if (chat.unread) {
        add(
            PaletteCommand(
                id = "mark-read",
                label = "Mark read",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("read", "seen"),
                onRun = chat.markRead,
            ),
        )
    }
    if (chat.resetAvailable) {
        add(
            PaletteCommand(
                id = "reset-chat",
                label = "Reset this chat",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("reset", "clear", "sync", "resync"),
                onRun = chat.reset,
            ),
        )
    }
    if (chat.switchAiAvailable) {
        add(
            PaletteCommand(
                id = "switch-ai",
                label = "Switch AI / harness",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("ai", "provider", "model", "harness", "claude", "codex", "pi", "antigravity"),
                onRun = chat.switchAi,
            ),
        )
    }
    if (session.isMultibot && session.multibotAgent != "shell") {
        add(
            PaletteCommand(
                id = PaletteIds.PROACTIVE_MODE,
                label = "Proactive mode",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("proactive", "grokbot", "grok bot", "dots", "duet", "autonomous", "autopilot", "schedule", "heartbeat", "always on", "watch"),
                detail = session.activeProactive()?.scheduleLabel() ?: "Schedule periodic check-ins",
                onRun = chat.proactive,
            ),
        )
        add(
            PaletteCommand(
                id = "fork-chat",
                label = "Fork chat",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("fork", "fork chat", "/fork", "branch", "split"),
                onRun = chat.fork,
            ),
        )
        add(
            PaletteCommand(
                id = "restart-session",
                label = "Restart session",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("reload", "reboot"),
                enabled = chat.restartEnabled,
                onRun = chat.restartSession,
            ),
        )
    }
    if (chat.freshStartAvailable) {
        add(
            PaletteCommand(
                id = "fresh-start",
                label = dev.multiprompt.companion.reader.FreshStart.LABEL,
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("new conversation", "clear", "fresh"),
                onRun = chat.freshStart,
            ),
        )
    }
    if (chat.restartNewestAvailable) {
        add(
            PaletteCommand(
                id = "restart-newest",
                label = dev.multiprompt.companion.reader.RestartNewest.CHAT_LABEL,
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("restart", "newest", "version", "update"),
                onRun = chat.restartNewest,
            ),
        )
    }
    if (chat.activeWorkers) {
        add(
            PaletteCommand(
                id = "active-workers",
                label = "Active workers",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("robots", "subworkers", "agents"),
                onRun = chat.workers,
            ),
        )
    }
    if (chat.archived) {
        add(
            PaletteCommand(
                id = "chat-restore",
                label = "Restore",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("restore", "return", "inbox"),
                onRun = chat.restore,
            ),
        )
    }
    if (chat.renameAvailable) {
        add(
            PaletteCommand(
                id = "rename-chat",
                label = "Rename",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("name", "title"),
                onRun = chat.rename,
            ),
        )
    }
    add(
        PaletteCommand(
            id = "toggle-favorite",
            label = if (chat.favorite) "Unfavorite" else "Favorite",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("star", "bookmark", "favorite"),
            detail = if (chat.favorite) "On" else "Off",
            onRun = chat.favoriteToggle,
        ),
    )
    add(
        PaletteCommand(
            id = "toggle-pin",
            label = if (chat.pinned) "Unpin" else "Pin",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("pin", "stick", "top"),
            detail = if (chat.pinned) "On" else "Off",
            onRun = chat.pinToggle,
        ),
    )
    add(
        PaletteCommand(
            id = "toggle-mute",
            label = if (chat.muted) "Unmute" else "Mute",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("mute", "silent", "notifications"),
            detail = if (chat.muted) "On" else "Off",
            onRun = chat.muteToggle,
        ),
    )
    add(
        PaletteCommand(
            id = "toggle-inbox-excluded",
            label = if (chat.inboxExcluded) "Show in Inbox" else "Never show in Inbox",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("hide", "inbox", "exclude"),
            onRun = chat.inboxExcludeToggle,
        ),
    )
    add(
        PaletteCommand(
            id = "move-workspace",
            label = "Move to workspace…",
            category = PaletteCategory.WORKSPACES,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("folder", "project", "move", "workspace"),
            onRun = chat.moveWorkspace,
        ),
    )
    add(
        PaletteCommand(
            id = "mark-unread",
            label = "Mark unread",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("unread", "new"),
            onRun = chat.markUnread,
        ),
    )
    add(
        PaletteCommand(
            id = "chat-done",
            label = if (chat.archived) "Return to Inbox" else "Done",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("archive", "finished", "complete", "done"),
            onRun = chat.done,
        ),
    )
    add(
        PaletteCommand(
            id = "chat-hibernate",
            label = if (chat.hibernated) "Wake" else "Hibernate…",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("snooze", "remind", "later", "hibernate"),
            onRun = chat.hibernate,
        ),
    )
    add(
        PaletteCommand(
            id = "pin-page",
            label = if (chat.pinnedPage) "Change pinned page…" else "Pin a page…",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("page", "pin", "browser", "url"),
            onRun = chat.pinPage,
        ),
    )
    add(
        PaletteCommand(
            id = "toggle-computer",
            label = "Toggle Computer view",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("browser", "screen", "vnc", "desktop", "computer"),
            onRun = chat.computer,
        ),
    )
    if (chat.terminalAvailable) {
        add(
            PaletteCommand(
                id = "open-terminal",
                label = "Open live terminal",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("tmux", "shell", "terminal", "open"),
                onRun = chat.terminal,
            ),
        )
    }
    if (SessionCliResume.forSession(session) != null) {
        add(
            PaletteCommand(
                id = "terminal-open-cli",
                label = "Terminal: Open session in CLI",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("open in cli", "cli", "resume cli", "tui", "attach cli"),
                onRun = chat.openInCli,
            ),
        )
    }
    add(
        PaletteCommand(
            id = "font-size",
            label = "Text size",
            category = PaletteCategory.SETTINGS,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("zoom", "larger", "smaller", "font", "text"),
            detail = if (chat.fontScale > 1f) "Larger" else "Default",
            onRun = chat.fontSize,
        ),
    )
    add(
        PaletteCommand(
            id = "hide-from-sidebar",
            label = "Hide from sidebar",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("hide", "sidebar", "remove"),
            onRun = chat.forget,
        ),
    )
    add(
        PaletteCommand(
            id = "load-older",
            label = "Load older history",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("scroll", "messages", "older"),
            onRun = chat.loadOlder,
        ),
    )
    add(
        PaletteCommand(
            id = "reattach",
            label = "Reattach / reconnect",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("refresh", "reload", "connection", "reconnect"),
            onRun = chat.reattach,
        ),
    )
    addAll(extras)
    if (chat.endAvailable) {
        add(
            PaletteCommand(
                id = "end-tmux",
                label = "End tmux session",
                category = PaletteCategory.CHAT,
                contexts = setOf(PaletteContext.CHAT),
                keywords = listOf("kill", "end", "tmux", "stop"),
                destructive = true,
                onRun = chat.end,
            ),
        )
    }
    add(
        PaletteCommand(
            id = "chat-dissolve",
            label = "Dissolve",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("delete", "remove", "destroy", "dissolve"),
            destructive = true,
            onRun = chat.dissolve,
        ),
    )
}

internal data class PaletteChatActions(
    val infoAvailable: Boolean = false,
    val info: () -> Unit = {},
    val todosAvailable: Boolean = false,
    val todoLabel: String = "Toggle Todo list",
    val todos: () -> Unit = {},
    val copyChatId: (() -> Unit)? = null,
    val copyCode: () -> Unit = {},
    val dictating: Boolean = false,
    val dictation: () -> Unit = {},
    val search: () -> Unit = {},
    val modelLabel: String? = null,
    val modelOptions: () -> Unit = {},
    val enterEnabled: Boolean = true,
    val enter: () -> Unit = {},
    val interruptEnabled: Boolean = true,
    val interrupt: () -> Unit = {},
    val interruptAvailable: Boolean = false,
    val stopTurn: () -> Unit = {},
    val historyAvailable: Boolean = false,
    val history: () -> Unit = {},
    val reading: Boolean = false,
    val readReply: () -> Unit = {},
    val voiceMode: Boolean = false,
    val voiceModeToggle: () -> Unit = {},
    val unread: Boolean = false,
    val markRead: () -> Unit = {},
    val resetAvailable: Boolean = false,
    val reset: () -> Unit = {},
    val switchAiAvailable: Boolean = false,
    val switchAi: () -> Unit = {},
    val restartEnabled: Boolean = true,
    val restartSession: () -> Unit = {},
    val fork: () -> Unit = {},
    val proactive: () -> Unit = {},
    val freshStartAvailable: Boolean = false,
    val freshStart: () -> Unit = {},
    val restartNewestAvailable: Boolean = false,
    val restartNewest: () -> Unit = {},
    val activeWorkers: Boolean = false,
    val workers: () -> Unit = {},
    val archived: Boolean = false,
    val restore: () -> Unit = {},
    val renameAvailable: Boolean = false,
    val rename: () -> Unit = {},
    val favorite: Boolean = false,
    val favoriteToggle: () -> Unit = {},
    val pinned: Boolean = false,
    val pinToggle: () -> Unit = {},
    val muted: Boolean = false,
    val muteToggle: () -> Unit = {},
    val inboxExcluded: Boolean = false,
    val inboxExcludeToggle: () -> Unit = {},
    val moveWorkspace: () -> Unit = {},
    val markUnread: () -> Unit = {},
    val done: () -> Unit = {},
    val hibernated: Boolean = false,
    val hibernate: () -> Unit = {},
    val pinnedPage: Boolean = false,
    val pinPage: () -> Unit = {},
    val computer: () -> Unit = {},
    val terminalAvailable: Boolean = false,
    val terminal: () -> Unit = {},
    val openInCli: () -> Unit = {},
    val fontScale: Float = 1f,
    val fontSize: () -> Unit = {},
    val forget: () -> Unit = {},
    val loadOlder: () -> Unit = {},
    val reattach: () -> Unit = {},
    val endAvailable: Boolean = false,
    val end: () -> Unit = {},
    val dissolve: () -> Unit = {},
)

internal fun roomPaletteCommands(
    actions: PaletteActions,
    onEditRoom: (() -> Unit)?,
): List<PaletteCommand> = buildList {
    addAll(globalPaletteCommands(actions))
    onEditRoom?.let { edit ->
        add(
            PaletteCommand(
                id = PaletteIds.EDIT_ROOM,
                label = "Edit room",
                category = PaletteCategory.WORKSPACES,
                contexts = setOf(PaletteContext.ROOM),
                keywords = listOf("rename", "members", "delete room", "room"),
                onRun = edit,
            ),
        )
    }
    add(
        PaletteCommand(
            id = PaletteIds.REFRESH,
            label = "Refresh",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.ROOM),
            keywords = listOf("sync", "reload", "poll"),
            onRun = actions.refresh,
        ),
    )
}

internal fun computerPaletteCommands(
    actions: PaletteActions,
    target: String,
    fullScreen: Boolean,
    onEditTarget: () -> Unit,
    onToggleFullScreen: () -> Unit,
    onBack: () -> Unit,
): List<PaletteCommand> = buildList {
    addAll(globalPaletteCommands(actions))
    add(
        PaletteCommand(
            id = PaletteIds.COMPUTER_VIEWER_ADDRESS,
            label = "Viewer address",
            category = PaletteCategory.SETTINGS,
            contexts = setOf(PaletteContext.COMPUTER),
            keywords = listOf("address", "port", "vnc", "target"),
            detail = target,
            onRun = onEditTarget,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.COMPUTER_FULL_SCREEN,
            label = if (fullScreen) "Leave full screen" else "Open full screen",
            category = PaletteCategory.SETTINGS,
            contexts = setOf(PaletteContext.COMPUTER),
            keywords = listOf("screen", "full", "maximise", "maximize"),
            onRun = onToggleFullScreen,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.COMPUTER_HIDE,
            label = "Hide computer",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.COMPUTER),
            keywords = listOf("close", "back", "exit"),
            onRun = onBack,
        ),
    )
}

internal fun pagePaletteCommands(
    actions: PaletteActions,
    onOpenInBrowser: () -> Unit,
    onBack: () -> Unit,
): List<PaletteCommand> = buildList {
    addAll(globalPaletteCommands(actions))
    add(
        PaletteCommand(
            id = PaletteIds.PAGE_OPEN_BROWSER,
            label = "Open in browser",
            category = PaletteCategory.SETTINGS,
            contexts = setOf(PaletteContext.COMPUTER),
            keywords = listOf("browser", "external", "open"),
            onRun = onOpenInBrowser,
        ),
    )
    add(
        PaletteCommand(
            id = PaletteIds.PAGE_CLOSE,
            label = "Close page",
            category = PaletteCategory.SESSIONS,
            contexts = setOf(PaletteContext.COMPUTER),
            keywords = listOf("close", "back", "exit"),
            onRun = onBack,
        ),
    )
}
