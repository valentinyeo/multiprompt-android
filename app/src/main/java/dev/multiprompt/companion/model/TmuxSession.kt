package dev.multiprompt.companion.model

data class SessionWorker(
    val pid: Long,
    val label: String,
    val ticket: String? = null,
    val cwd: String? = null,
    val runtime: String? = null,
    val model: String? = null,
    val startedAtMs: Long? = null,
)

data class BoardPulse(
    val board: String = "",
    val updatedAtMs: Long = 0L,
    val open: Int = 0,
    val todo: Int = 0,
    val doing: Int = 0,
    val review: Int = 0,
    val other: Int = 0,
    val done1h: Int = 0,
    val done3h: Int = 0,
    val done12h: Int = 0,
    val loopArmed: Boolean = false,
    val loopName: String = "",
    val loopEvery: String = "",
)

data class TmuxSession(
    val hostId: String,
    val name: String,
    val windows: Int,
    val attachedClients: Int,
    val lastActivityEpochSeconds: Long,
    val columns: Int = 0,
    val rows: Int = 0,
    val workingDirectory: String = "",
    val title: String = "",
    val windowName: String = "",
    val preview: String = "",
    val paneCommand: String = "",
    val hostSessionId: String = "",
    val accountName: String? = null,
    val workspaceName: String = "",
    val workspaceColor: Int = 0,
    val outputActivityEpochSeconds: Long = 0,
    val replyAtEpochSeconds: Long? = null,
    val replyWaiting: Boolean? = null,
    val hostProvider: String = "",
    val multibotSessionId: String = "",
    val multibotAgent: String = "",
    val multibotSourcePath: String = "",
    val multibotWorking: Boolean = false,
    val multibotNeedsAttention: Boolean = false,
    val multibotArchived: Boolean = false,
    val multibotArchiveKillProcess: Boolean = false,
    val multibotSubworkers: List<SessionWorker> = emptyList(),
    val multibotModel: String? = null,
    val multibotEffort: String? = null,
    val multibotUpdatedAtMs: Long = 0L,
    val multibotRepoFaviconHash: String? = null,
    val multibotLastTurnOrigin: String = "human",
    val multibotWaitingForPermission: Boolean = false,
    val multibotLastAssistantId: String? = null,
    val multibotLastAssistantMs: Long? = null,
    val multibotLastHumanInputMs: Long? = null,
    val multibotEscalation: String? = null,
    val multibotBlockedReason: String? = null,
    val multibotEffectivePermission: String? = null,
    val multibotFullAccessDisabled: Boolean = false,
    val multibotContextTokens: Long? = null,
    val multibotContextLimit: Long? = null,
    val multibotTodosDone: Int = 0,
    val multibotTodosTotal: Int = 0,
    val multibotBoardPulse: BoardPulse? = null,
    val multibotProactive: MultibotProactiveConfig? = null,
    val multibotNativeSessionId: String? = null,
) {
    val isMultibot: Boolean get() = multibotSessionId.isNotBlank()

    val replyActivityEpochSeconds: Long
        get() = replyAtEpochSeconds ?: outputActivityEpochSeconds.takeIf { it > 0 } ?: lastActivityEpochSeconds

    val agent: AgentKind
        get() = if (isMultibot) AgentKind.fromMultibotWire(multibotAgent) else (if (liveChat) AgentKind.registered(hostProvider) else null)
            ?: AgentKind.detect(name, title, preview, paneCommand)

    val liveChat: Boolean
        get() = AgentKind.liveChat(name, paneCommand)

    val displayName: String
        get() {
            if (isMultibot) return accountName ?: title.ifBlank { multibotSessionId }
            accountName?.let { return it }
            val rawName = when {
                usefulWindowName(windowName) -> windowName
                title.isNotBlank() -> title
                else -> name
            }
            if (agent == AgentKind.OTHER) return rawName
            return AGENT_TITLE_PREFIX.replaceFirst(rawName, "").ifBlank { rawName }
        }

    private companion object {
        private val GENERIC_WINDOW_NAMES = setOf(
            "bash", "codex", "fish", "hax", "ksh", "nu", "pwsh", "sh", "zsh", "node",
        )
        private val AGENT_TITLE_PREFIX = Regex("""^\s*[✳✱✢✦✶✻＊*·•●○◉⬡⬢⬣☾☽π›▌]\s+""")

        private fun usefulWindowName(value: String): Boolean =
            value.isNotBlank() && value.trim().lowercase() !in GENERIC_WINDOW_NAMES
    }
}

enum class AgentKind(val label: String, val hostProvider: String? = null) {
    CLAUDE("Claude", "claude"),
    CODEX("Codex", "codex"),
    ANTIGRAVITY("Antigravity", "antigravity"),
    PI("Pi", "pi"),
    KIMI("Kimi"),
    HAX("Hax", "hax"),
    CURSOR("Cursor", "cursor"),
    OTHER("Shell");

    companion object {
        fun fromMultibotWire(wire: String): AgentKind = when (wire) {
            "claude" -> CLAUDE
            "antigravity" -> ANTIGRAVITY
            "codex" -> CODEX
            "pi" -> PI
            "cursor" -> CURSOR
            else -> OTHER
        }

        fun detect(name: String, title: String = "", preview: String = "", paneCommand: String = ""): AgentKind {
            val command = paneCommand.lowercase().substringAfterLast('/').substringAfterLast('\\')
            if (liveChat(name, paneCommand)) return liveAgent(name)
            when {
                command == "codex" || command.startsWith("codex-") -> return CODEX
                command == "claude" || command.startsWith("claude-") -> return CLAUDE
                command == "pi" || command.startsWith("pi-") -> return PI
                command == "kimi" || command.startsWith("kimi-") -> return KIMI
                command == "hax" || command.startsWith("hax-") -> return HAX
                command == "cursor-agent" || command == "agent" || command.startsWith("cursor") -> return CURSOR
            }

            val normalized = name.lowercase()
            val namedAgent = when {
                "codex" in normalized || normalized.startsWith("cx-") -> CODEX
                "kimi" in normalized -> KIMI
                HAX_NAME.containsMatchIn(normalized) -> HAX
                "claude" in normalized || normalized.startsWith("cl-") -> CLAUDE
                PI_NAME.containsMatchIn(normalized) -> PI
                else -> OTHER
            }
            if (namedAgent != OTHER) return namedAgent

            val terminalText = "$title\n$preview".lowercase()
            if ("cursor agent" in terminalText) return CURSOR
            return when {
                "openai codex" in terminalText || "codex>" in terminalText -> CODEX
                "claude code" in terminalText || "shift+tab to cycle" in terminalText ||
                    "bypass permissions" in terminalText -> CLAUDE
                "kimi code" in terminalText || "kimi cli" in terminalText -> KIMI
                "pi coding agent" in terminalText -> PI
                "hax ›" in terminalText || "hax v0." in terminalText -> HAX
                else -> OTHER
            }
        }

        fun liveChat(name: String, paneCommand: String): Boolean =
            paneCommand.lowercase().substringAfterLast('/').substringAfterLast('\\') == "sleep" &&
                name.lowercase().startsWith(LIVE_CHAT_PREFIX)

        fun liveChatName(agent: AgentKind, project: String, stamp: String): String {
            val provider = requireNotNull(agent.hostProvider)
            return if (agent == CLAUDE) "$LIVE_CHAT_PREFIX$project-$stamp" else "$LIVE_CHAT_PREFIX${provider}_$project-$stamp"
        }

        fun registered(provider: String): AgentKind? =
            if (provider.isEmpty()) null else entries.firstOrNull { it.hostProvider == provider }

        fun liveAgent(name: String): AgentKind {
            val tag = name.lowercase().removePrefix(LIVE_CHAT_PREFIX).substringBefore('_', "")
            return AgentKind.entries.firstOrNull { it != CLAUDE && it.hostProvider == tag } ?: CLAUDE
        }

        private const val LIVE_CHAT_PREFIX = "live-"
        private val PI_NAME = Regex("(^|[-_])pi($|[-_])")
        private val HAX_NAME = Regex("(^|[-_])hax($|[-_])")
    }
}

data class CreatedSession(val name: String, val liveSessionId: String = "")

fun createdSession(hostId: String, created: CreatedSession, path: String, nowSeconds: Long): TmuxSession =
    TmuxSession(
        hostId = hostId,
        name = created.name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = nowSeconds,
        workingDirectory = path,
        paneCommand = if (created.liveSessionId.isEmpty()) "" else "sleep",
        hostSessionId = created.liveSessionId,
    )
