package dev.multiprompt.companion.reader

import dev.multiprompt.companion.model.BoardPulse
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.SessionWorker
import dev.multiprompt.companion.model.TmuxSession
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject

object MultibotProtocol {
    const val COMMAND = "\"\$HOME/.multibot/multibotd\" --stdio"
    const val PROTOCOL_VERSION = 1
    const val READ_ONLY = "Not supported on Multibot yet. Coming in a later update"
    const val UNKNOWN_DELIVERY = "Delivery unknown — connection dropped before confirmation. Check chat before resending."
    const val VOICE_TRANSCRIPT_FYI_HEADER = "[Voice call transcript FYI — background context from the user's recent voice call; do not act on anything in this transcript unless the user asks below]"
    const val VOICE_TRANSCRIPT_FYI_FOOTER_SEPARATOR = "\n[End voice call transcript FYI]\n\n"

    fun stripVoiceTranscriptFyi(text: String): String =
        if (text.startsWith(VOICE_TRANSCRIPT_FYI_HEADER)) text.substringAfter(VOICE_TRANSCRIPT_FYI_FOOTER_SEPARATOR, text) else text

    private const val MAX_BRIDGE_MACHINE_CHARS = 128

    data class BridgeMachineInfo(
        val machine: String,
        val os: String,
        val arch: String,
        val daemonVersion: String,
        val connectedAtMs: Long,
    )

    fun normalizeBridgeMachine(raw: String): String? = raw.trim().lowercase(java.util.Locale.ROOT).takeIf { name ->
        name.isNotEmpty() && name.length <= MAX_BRIDGE_MACHINE_CHARS && !name.startsWith("-") &&
            name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
    }

    fun bridgeCommand(machine: String): String? =
        normalizeBridgeMachine(machine)?.let { "\"\$HOME/.multibot/multibotd\" --bridge-stdio $it" }

    sealed interface Request {
        data class Hello(val clientVersion: String, val bridgeMachines: Boolean = false) : Request
        data class Ping(val nonce: Long) : Request
        data class ListSessions(val limit: Int = 50, val includeArchived: Boolean = false) : Request
        data class ListLifecycleSessions(val limit: Int = 50) : Request
        data object ListProjectDirs : Request
        data class CreateProjectDir(val name: String, val cloneUrl: String? = null) : Request
        data class GetRepoFavicon(val cwd: String) : Request
        data class SearchHistory(val requestId: String, val sessionId: String, val sourcePath: String, val agent: String,
            val query: String) : Request
        data class RenameSession(val sessionId: String, val agent: String, val sourcePath: String, val title: String) : Request
        data class ArchiveSession(val sessionId: String, val agent: String, val sourcePath: String, val killProcess: Boolean = false) : Request
        data class UnarchiveSession(val sessionId: String) : Request
        data object WatchDirectory : Request
        data object UnwatchDirectory : Request
        data class ReadHistory(val sessionId: String, val sourcePath: String, val agent: String,
            val tail: Int? = null, val beforeOffset: Long? = null, val maxBytes: Int? = null, val knownProbe: String? = null) : Request
        data class WatchSession(val sessionId: String, val sourcePath: String, val agent: String) : Request
        data class UnwatchSession(val sessionId: String) : Request
        data class SendPrompt(val clientRequestId: String, val sessionId: String, val agent: String, val cwd: String? = null,
            val text: String, val options: MultibotSessionOptions? = null) : Request
        data class SteerSession(val sessionId: String, val agent: String, val cwd: String? = null, val text: String,
            val options: MultibotSessionOptions? = null) : Request
        data class CancelQueuedPrompt(val sessionId: String, val messageId: String) : Request
        data class ForceSendQueuedPrompt(val sessionId: String, val messageId: String) : Request
        data class InterruptSession(val sessionId: String, val agent: String) : Request
        data class RewindSession(
            val sessionId: String,
            val agent: String,
            val sourcePath: String,
            val messageId: String,
        ) : Request
        data class SpawnSession(val agent: String, val cwd: String, val title: String? = null, val initialPrompt: String? = null,
            val options: MultibotSessionOptions? = null) : Request
        data class SetSessionOptions(
            val sessionId: String,
            val agent: String,
            val sourcePath: String? = null,
            val options: MultibotSessionOptions = MultibotSessionOptions(),
        ) : Request
        data class SetProactive(
            val sessionId: String,
            val agent: String,
            val sourcePath: String?,
            val proactive: MultibotProactiveConfig?,
            val runNow: Boolean = false,
        ) : Request
        data class ListCommands(val agent: String, val cwd: String? = null) : Request
        data object ListHarnesses : Request
        data class SwitchHarness(val session: MultibotSessionSummary, val target: MultibotHarnessChoice,
            val context: MultibotHandoverContext) : Request
        data class ForkSession(
            val session: MultibotSessionSummary,
            val context: MultibotHandoverContext,
            val title: String? = null,
            val options: MultibotSessionOptions? = null,
        ) : Request
        data class SendCrossSession(val fromSessionId: String, val targetSessionId: String, val text: String) : Request
        data class RespondPermission(val sessionId: String, val requestId: String, val decision: MultibotPermissionDecision) : Request
        data object ListRooms : Request
        data class CreateRoom(val name: String, val memberSessionIds: List<String>) : Request
        data class UpdateRoomMembers(val roomId: String, val name: String? = null, val memberSessionIds: List<String>) : Request
        data class DeleteRoom(val roomId: String) : Request
        data class GetRoomHistory(val roomId: String, val limit: Int? = null) : Request
        data class SendRoomMessage(val roomId: String, val text: String) : Request
        data class VoiceTurn(
            val requestId: String,
            val targetSessionId: String,
            val prompt: String,
            val cwd: String? = null,
            val model: String? = null,
            val effort: String? = null,
            val images: List<MultibotVoiceTurnImage> = emptyList(),
        ) : Request
        data class SaveVoiceTranscript(
            val sessionId: String,
            val sessionTitle: String,
            val turns: List<MultibotVoiceTranscriptEntry>,
        ) : Request
        data class GetUsageLimits(val refresh: Boolean = false) : Request
        data class SetAgentUsageLimitsVisible(val enabled: Boolean) : Request
        data class StageSecrets(val requestId: String, val secrets: List<SecretInput>) : Request {
            override fun toString(): String = "StageSecrets(requestId=$requestId, secrets=${secrets.map { it.name }})"
        }
    }

    sealed interface Event {
        data class HelloAck(val protocolVersion: Int, val daemonVersion: String, val hostname: String, val pid: Long, val binaryHash: String) : Event
        data class Pong(val nonce: Long, val serverTimeMs: Long) : Event
        data class Sessions(val sessions: List<MultibotSessionSummary>) : Event
        data class ProjectDirs(
            val directories: List<String>,
            val gitRemotes: Map<String, String> = emptyMap(),
            val githubRepos: List<MultibotGitHubRepoSummary> = emptyList(),
        ) : Event
        data class ProjectDirReady(val path: String, val created: Boolean = false, val cloned: Boolean = false) : Event
        data class RepoFavicon(val cwd: String, val hash: String?, val ext: String?, val dataBase64: String?) : Event
        data class SearchResults(val requestId: String, val sessionId: String, val hits: List<MultibotSearchHit>,
            val truncated: Boolean = false) : Event
        data class History(val sessionId: String, val messages: List<MultibotMessage>, val oldestOffset: Long? = null,
            val latestOffset: Long? = null, val hasMore: Boolean = false, val fileSize: Long? = null,
            val fileMtimeMs: Long? = null, val probeSha256: String? = null, val todos: List<MultibotTodoItem> = emptyList()) : Event
        data class HistoryAppend(val sessionId: String, val messages: List<MultibotMessage>, val latestOffset: Long? = null,
            val working: Boolean? = null, val todos: List<MultibotTodoItem> = emptyList(), val probeSha256: String? = null) : Event
        data class SessionUpdated(val session: MultibotSessionSummary) : Event
        data class SessionArchived(val sessionId: String, val archived: Boolean) : Event
        data class SendAccepted(val queueId: String?, val clientRequestId: String?, val sessionId: String, val detail: String) : Event
        data class PromptStatus(val sessionId: String, val messageId: String, val status: String, val detail: String,
            val preview: String? = null) : Event
        data class PromptQueueSnapshot(val sessionId: String, val items: List<MultibotQueuedPrompt>) : Event
        data class SessionInterrupted(val sessionId: String, val ok: Boolean, val detail: String) : Event
        data class SessionRewound(
            val sessionId: String,
            val agent: String,
            val sourcePath: String,
            val restoredText: String,
            val newSessionId: String? = null,
            val newSourcePath: String? = null,
        ) : Event
        data class SessionSpawned(val session: MultibotSessionSummary) : Event
        data class Commands(val agent: String, val cwd: String?, val items: List<MultibotSlashCommand>) : Event
        data class Harnesses(
            val choices: List<MultibotHarnessChoice>,
            val models: List<MultibotModelChoice> = emptyList(),
            val cliVersions: Map<String, MultibotCliVersionInfo> = emptyMap(),
        ) : Event
        data class HarnessSwitched(val previous: MultibotSessionSummary, val session: MultibotSessionSummary) : Event
        data class SessionForked(val sourceId: String, val session: MultibotSessionSummary) : Event
        data class PermissionRequest(val prompt: MultibotPermissionPrompt) : Event
        data class PermissionResolved(val sessionId: String, val requestId: String) : Event
        data class Rooms(val rooms: List<RoomSummary>) : Event
        data class RoomCreated(val room: RoomSummary) : Event
        data class RoomUpdated(val room: RoomSummary) : Event
        data class RoomDeleted(val roomId: String) : Event
        data class RoomHistory(val roomId: String, val messages: List<RoomMessage>) : Event
        data class RoomMessageAppend(val roomId: String, val message: RoomMessage) : Event
        data class VoiceTurnReply(val requestId: String, val reply: String, val error: String? = null) : Event
        data class VoiceTranscriptSaved(val sessionId: String, val transcriptId: String, val turnCount: Int, val savedAtMs: Long) : Event
        data class SecretsStaged(val requestId: String, val references: List<StagedSecretRef>) : Event
        data class UsageLimits(val hostLabel: String?, val snapshots: List<ProviderQuotaSnapshot>) : Event
        data class Error(val code: String, val message: String) : Event
        data class BridgeMachines(val machines: List<BridgeMachineInfo>) : Event
        data class Unknown(val event: String) : Event
    }

    class IncompatibleProtocol(val actual: Int) : Exception("Multibot daemon is incompatible on this host (protocol $actual; Android requires $PROTOCOL_VERSION). Update the host daemon.")

    class DaemonError(val code: String, override val message: String, val notice: String? = null) : Exception("Multibot daemon: $message ($code)") {
        override fun toString(): String = "Multibot daemon: $message ($code)"
    }

    fun validateHelloAck(ack: Event.HelloAck): Result<Unit> =
        if (ack.protocolVersion == PROTOCOL_VERSION) Result.success(Unit) else Result.failure(IncompatibleProtocol(ack.protocolVersion))

    fun encodeRequest(request: Request): String {
        val json = JSONObject()
        fun op(name: String) { json.put("op", name) }
        fun session(id: String, path: String, agent: String) {
            json.put("session_id", id).put("source_path", path).put("agent", agent)
        }
        when (request) {
            is Request.Hello -> {
                op("hello")
                json.put("client_version", request.clientVersion).put("queue_snapshots", true)
                if (request.bridgeMachines) json.put("bridge_machines", true)
            }
            is Request.Ping -> { op("ping"); json.put("nonce", request.nonce) }
            is Request.ListSessions -> { op("list_sessions"); json.put("limit", request.limit).put("include_archived", request.includeArchived) }
            is Request.ListLifecycleSessions -> { op("list_lifecycle_sessions"); json.put("limit", request.limit) }
            Request.ListProjectDirs -> op("list_project_dirs")
            is Request.CreateProjectDir -> {
                op("create_project_dir"); json.put("name", request.name)
                request.cloneUrl?.let { json.put("clone_url", it) }
            }
            is Request.GetRepoFavicon -> { op("get_repo_favicon"); json.put("cwd", request.cwd) }
            is Request.SearchHistory -> {
                op("search_history"); session(request.sessionId, request.sourcePath, request.agent)
                json.put("request_id", request.requestId).put("query", request.query)
            }
            is Request.RenameSession -> { op("rename_session"); session(request.sessionId, request.sourcePath, request.agent); json.put("title", request.title) }
            is Request.ArchiveSession -> { op("archive_session"); session(request.sessionId, request.sourcePath, request.agent); json.put("kill_process", request.killProcess) }
            is Request.UnarchiveSession -> { op("unarchive_session"); json.put("session_id", request.sessionId) }
            Request.WatchDirectory -> op("watch_directory")
            Request.UnwatchDirectory -> op("unwatch_directory")
            is Request.ReadHistory -> {
                op("read_history"); session(request.sessionId, request.sourcePath, request.agent)
                json.put("tail", request.tail).put("before_offset", request.beforeOffset)
                    .put("max_bytes", request.maxBytes).put("known_probe", request.knownProbe)
            }
            is Request.WatchSession -> { op("watch_session"); session(request.sessionId, request.sourcePath, request.agent) }
            is Request.UnwatchSession -> { op("unwatch_session"); json.put("session_id", request.sessionId) }
            is Request.SendPrompt -> {
                op("send_prompt")
                json.put("client_request_id", request.clientRequestId).put("session_id", request.sessionId)
                    .put("agent", request.agent).put("cwd", request.cwd).put("text", request.text)
                json.attachOptions("options", request.options)
            }
            is Request.SteerSession -> {
                op("steer_session")
                json.put("session_id", request.sessionId).put("agent", request.agent).put("cwd", request.cwd).put("text", request.text)
                json.attachOptions("options", request.options)
            }
            is Request.CancelQueuedPrompt -> { op("cancel_queued_prompt"); json.put("session_id", request.sessionId).put("message_id", request.messageId) }
            is Request.ForceSendQueuedPrompt -> { op("force_send_queued_prompt"); json.put("session_id", request.sessionId).put("message_id", request.messageId) }
            is Request.InterruptSession -> { op("interrupt_session"); json.put("session_id", request.sessionId).put("agent", request.agent) }
            is Request.RewindSession -> {
                op("rewind_session")
                session(request.sessionId, request.sourcePath, request.agent)
                json.put("message_id", request.messageId)
            }
            is Request.SpawnSession -> {
                op("spawn_session")
                json.put("agent", request.agent).put("cwd", request.cwd).put("title", request.title).put("initial_prompt", request.initialPrompt)
                json.attachOptions("options", request.options)
            }
            is Request.SetSessionOptions -> {
                op("set_session_options")
                json.put("session_id", request.sessionId).put("agent", request.agent)
                request.sourcePath?.takeIf { it.isNotBlank() }?.let { json.put("source_path", it) }
                val payload = JSONObject()
                request.options.model?.let { payload.put("model", it) }
                request.options.effort?.let { payload.put("effort", it) }
                request.options.permission?.let { payload.put("permission", it) }
                json.put("options", payload)
            }
            is Request.SetProactive -> {
                op("set_session_proactive")
                json.put("session_id", request.sessionId).put("agent", request.agent)
                request.sourcePath?.takeIf { it.isNotBlank() }?.let { json.put("source_path", it) }
                request.proactive?.let { json.put("proactive", it.sanitized().toWireJson()) }
                json.put("run_now", request.runNow)
            }
            is Request.ListCommands -> { op("list_commands"); json.put("agent", request.agent).put("cwd", request.cwd) }
            Request.ListHarnesses -> op("list_harnesses")
            is Request.SwitchHarness -> {
                op("switch_harness")
                json.put("session", request.session.wire())
                    .put("target", request.target.wire())
                    .put("context", request.context.wire())
            }
            is Request.ForkSession -> {
                op("fork_session")
                json.put("session", request.session.wire()).put("context", request.context.wire())
                request.title?.takeIf { it.isNotBlank() }?.let { json.put("title", it) }
                json.attachOptions("options", request.options)
            }
            is Request.SendCrossSession -> {
                op("send_cross_session")
                json.put("from_session_id", request.fromSessionId).put("target_session_id", request.targetSessionId).put("text", request.text)
            }
            is Request.RespondPermission -> {
                op("respond_permission")
                json.put("session_id", request.sessionId).put("request_id", request.requestId).put("decision", request.decision.json())
            }
            Request.ListRooms -> op("list_rooms")
            is Request.CreateRoom -> {
                op("create_room")
                json.put("name", request.name).put("member_session_ids", JSONArray(request.memberSessionIds))
            }
            is Request.UpdateRoomMembers -> {
                op("update_room_members")
                json.put("room_id", request.roomId)
                request.name?.let { json.put("name", it) }
                json.put("member_session_ids", JSONArray(request.memberSessionIds))
            }
            is Request.DeleteRoom -> { op("delete_room"); json.put("room_id", request.roomId) }
            is Request.GetRoomHistory -> {
                op("get_room_history")
                json.put("room_id", request.roomId)
                request.limit?.let { json.put("limit", it) }
            }
            is Request.SendRoomMessage -> { op("send_room_message"); json.put("room_id", request.roomId).put("text", request.text) }
            is Request.VoiceTurn -> {
                op("voice_turn")
                json.put("request_id", request.requestId)
                    .put("target_session_id", request.targetSessionId)
                    .put("prompt", request.prompt)
                request.cwd?.takeIf { it.isNotBlank() }?.let { json.put("cwd", it) }
                request.model?.let { json.put("model", it) }
                request.effort?.let { json.put("effort", it) }
                if (request.images.isNotEmpty()) {
                    json.put("images", JSONArray().apply { request.images.forEach { put(it.wire()) } })
                }
            }
            is Request.SaveVoiceTranscript -> {
                op("save_voice_transcript")
                json.put("session_id", request.sessionId)
                    .put("session_title", request.sessionTitle)
                    .put("turns", JSONArray().apply { request.turns.forEach { put(it.wire()) } })
            }
            is Request.GetUsageLimits -> { op(GET_USAGE_LIMITS_VARIANT); json.put("refresh", request.refresh) }
            is Request.SetAgentUsageLimitsVisible -> { op(SET_AGENT_USAGE_LIMITS_VARIANT); json.put("enabled", request.enabled) }
            is Request.StageSecrets -> {
                op("stage_secrets")
                json.put("request_id", request.requestId)
                    .put("secrets", JSONArray().apply { request.secrets.forEach { put(it.wire()) } })
            }
        }
        return json.toString() + "\n"
    }

    fun decodeEvent(line: String): Event {
        val json = JSONObject(line)
        return when (val event = json.getString("event")) {
            "hello_ack" -> Event.HelloAck(json.getInt("protocol_version"), json.getString("daemon_version"), json.getString("hostname"), json.getLong("pid"), json.optString("binary_hash"))
            "pong" -> Event.Pong(json.getLong("nonce"), json.getLong("server_time_ms"))
            "sessions" -> Event.Sessions(json.objects("sessions", ::summary))
            "project_dirs" -> Event.ProjectDirs(
                json.strings("directories"),
                json.remotes("git_remotes"),
                json.objects("github_repos", ::githubRepo).filter { it.nameWithOwner.isNotBlank() },
            )
            "project_dir_ready" -> Event.ProjectDirReady(json.getString("path"), json.optBoolean("created"), json.optBoolean("cloned"))
            "repo_favicon" -> Event.RepoFavicon(json.getString("cwd"), json.string("hash"), json.string("ext"), json.string("data_base64"))
            "search_results" -> Event.SearchResults(json.getString("request_id"), json.getString("session_id"),
                json.objects("hits", ::searchHit), json.optBoolean("truncated"))
            "history" -> Event.History(json.getString("session_id"), json.objects("messages", ::message), json.long("oldest_offset"),
                json.long("latest_offset"), json.optBoolean("has_more"), json.long("file_size"), json.long("file_mtime_ms"), json.string("probe_sha256"), json.objects("todos", ::todo))
            "history_append" -> Event.HistoryAppend(json.getString("session_id"), json.objects("messages", ::message), json.long("latest_offset"),
                if (json.isNull("working")) null else json.getBoolean("working"), json.objects("todos", ::todo), json.string("probe_sha256"))
            "session_updated" -> Event.SessionUpdated(summary(json.getJSONObject("session")))
            "session_archived" -> Event.SessionArchived(json.getString("session_id"), json.getBoolean("archived"))
            "send_accepted" -> Event.SendAccepted(json.string("queue_id"), json.string("client_request_id"), json.getString("session_id"), json.optString("detail"))
            "prompt_status" -> Event.PromptStatus(json.getString("session_id"), json.optString("message_id"), json.getString("status"), json.optString("detail"), json.string("preview")?.let(::stripVoiceTranscriptFyi))
            "prompt_queue_snapshot" -> Event.PromptQueueSnapshot(json.getString("session_id"),
                json.objects("items") {
                    val fullText = if (it.has("text") && !it.isNull("text")) it.getString("text") else null
                    val visibleText = fullText?.let(::stripVoiceTranscriptFyi)?.takeIf { value -> value.isNotBlank() }
                    MultibotQueuedPrompt(it.getString("message_id"), visibleText ?: stripVoiceTranscriptFyi(it.optString("preview")))
                })
            "session_interrupted" -> Event.SessionInterrupted(json.getString("session_id"), json.optBoolean("ok"), json.optString("detail"))
            "session_rewound" -> Event.SessionRewound(
                sessionId = json.getString("session_id"),
                agent = json.getString("agent"),
                sourcePath = json.getString("source_path"),
                restoredText = stripVoiceTranscriptFyi(json.optString("restored_text", "")),
                newSessionId = json.string("new_session_id"),
                newSourcePath = json.string("new_source_path"),
            )
            "session_spawned" -> Event.SessionSpawned(summary(json.getJSONObject("session")))
            "commands" -> Event.Commands(json.getString("agent"), json.string("cwd"), json.objects("items", ::slashCommand))
            "harnesses" -> Event.Harnesses(json.objects("choices", ::harnessChoice), json.objects("models", ::modelChoice), json.cliVersions("cli_versions"))
            "harness_switched" -> Event.HarnessSwitched(summary(json.getJSONObject("previous")), summary(json.getJSONObject("session")))
            "session_forked" -> Event.SessionForked(json.getString("source_id"), summary(json.getJSONObject("session")))
            "permission_request" -> Event.PermissionRequest(permissionPrompt(json.getJSONObject("prompt")))
            "permission_resolved" -> Event.PermissionResolved(json.getString("session_id"), json.getString("request_id"))
            "rooms" -> Event.Rooms(json.objects("rooms", ::roomSummary))
            "room_created" -> Event.RoomCreated(roomSummary(json.getJSONObject("room")))
            "room_updated" -> Event.RoomUpdated(roomSummary(json.getJSONObject("room")))
            "room_deleted" -> Event.RoomDeleted(json.getString("room_id"))
            "room_history" -> Event.RoomHistory(json.getString("room_id"), json.objects("messages", ::roomMessage))
            "room_message_append" -> Event.RoomMessageAppend(json.getString("room_id"), roomMessage(json.getJSONObject("message")))
            "voice_turn_reply" -> Event.VoiceTurnReply(
                requestId = json.getString("request_id"),
                reply = json.optString("reply", ""),
                error = (if (json.has("error") && !json.isNull("error")) json.getString("error") else null)?.takeIf { it.isNotBlank() },
            )
            "voice_transcript_saved" -> Event.VoiceTranscriptSaved(
                sessionId = json.getString("session_id"),
                transcriptId = json.getString("transcript_id"),
                turnCount = json.getInt("turn_count"),
                savedAtMs = json.getLong("saved_at_ms"),
            )
            "secrets_staged" -> Event.SecretsStaged(json.getString("request_id"), json.objects("references", ::stagedSecretRef))
            "bridge_machines" -> Event.BridgeMachines(json.objects("machines", ::bridgeMachine))
            "usage_limits" -> Event.UsageLimits(json.string("host_label"), json.objects("snapshots", ::quotaSnapshot))
            "error" -> Event.Error(json.getString("code"), json.getString("message"))
            else -> Event.Unknown(event)
        }
    }

    private fun bridgeMachine(j: JSONObject) = BridgeMachineInfo(
        machine = j.optString("machine"), os = j.optString("os"), arch = j.optString("arch"),
        daemonVersion = j.optString("daemon_version"), connectedAtMs = j.optLong("connected_at_ms"),
    )

    private fun stagedSecretRef(j: JSONObject) = StagedSecretRef(
        name = j.getString("name"), path = j.getString("path"), expiresAtMs = j.getLong("expires_at_ms"),
    )

    private fun quotaSnapshot(j: JSONObject) = ProviderQuotaSnapshot(
        agent = j.getString("agent"), poolLabel = j.optString("pool_label"),
        accountKey = j.string("account_key"), planLabel = j.string("plan_label"),
        windows = j.objects("windows", ::quotaWindow), updatedAtMs = j.optLong("updated_at_ms"),
        source = j.optString("source"), error = j.string("error"),
    )

    private fun quotaWindow(j: JSONObject) = QuotaWindow(
        label = j.getString("label"), windowKind = QuotaWindowKind.fromWire(j.optString("window_kind")),
        usedPercent = j.getDouble("used_percent").toFloat(), remainingPercent = j.getDouble("remaining_percent").toFloat(),
        resetsAtMs = j.long("resets_at_ms"), resetsText = j.string("resets_text"), readAtMs = j.long("read_at_ms"),
    )

    private fun SecretInput.wire(): JSONObject = JSONObject().put("name", name).apply {
        value?.let { put("value", it) }
        opRef?.let { put("op_ref", it) }
    }

    private fun githubRepo(j: JSONObject) = MultibotGitHubRepoSummary(
        nameWithOwner = j.optString("name_with_owner"),
        url = j.optString("url"),
        description = j.optString("description"),
        isPrivate = j.optBoolean("is_private"),
        updatedAt = j.string("updated_at"),
    )

    private fun searchHit(j: JSONObject) = MultibotSearchHit(
        messageId = j.getString("message_id"), byteOffset = j.getLong("byte_offset"),
        snippet = j.optString("snippet"), role = j.optString("role"),
    )

    private fun slashCommand(j: JSONObject) = MultibotSlashCommand(
        name = j.getString("name"), description = j.optString("description"), trigger = j.optString("trigger", "/"),
        source = j.optString("source"), opensInTerminal = j.optBoolean("opens_in_terminal"),
    )

    private fun harnessChoice(j: JSONObject) = MultibotHarnessChoice(
        agent = j.getString("agent"), model = j.string("model"), label = j.getString("label"),
    )

    private fun modelChoice(j: JSONObject): MultibotModelChoice {
        val id = j.getString("id")
        return MultibotModelChoice(
            agent = j.getString("agent"), id = id, label = j.string("label") ?: id,
            isDefault = j.optBoolean("is_default", false),
        )
    }

    private fun permissionPrompt(j: JSONObject) = MultibotPermissionPrompt(
        sessionId = j.getString("session_id"), requestId = j.getString("request_id"), agent = j.optString("agent"),
        toolName = j.getString("tool_name"), summary = j.optString("summary"), detail = j.string("detail"),
        reason = j.string("reason"), canAllowForSession = j.optBoolean("can_allow_for_session"),
        createdAtMs = j.optLong("created_at_ms"),
    )

    private fun summary(j: JSONObject) = MultibotSessionSummary(
        id = j.getString("id"), agent = j.getString("agent"), title = j.getString("title"), cwd = j.string("cwd"),
        sourcePath = j.getString("source_path"), updatedAtMs = j.getLong("updated_at_ms"), working = j.getBoolean("working"),
        lastAssistantId = j.string("last_assistant_id"), lastAssistantPreview = j.string("last_assistant_preview"), lastAssistantMs = j.long("last_assistant_ms"),
        lastHumanInputMs = j.long("last_human_input_ms"),
        needsAttention = j.optBoolean("needs_attention"), archived = j.optBoolean("archived"), workspace = j.string("workspace"),
        subworkers = j.objects("subworkers") { s -> MultibotSubworker(s.getLong("pid"), s.getString("label"), s.string("ticket"), s.string("cwd"), s.string("runtime"), s.string("model"), s.long("started_at_ms")) },
        model = j.string("model"), effort = j.string("effort"), contextTokens = j.long("context_tokens"), contextLimit = j.long("context_limit"),
        todosDone = j.optInt("todos_done"), todosTotal = j.optInt("todos_total"), cwdExists = if (j.isNull("cwd_exists")) null else j.getBoolean("cwd_exists"),
        shellAttached = if (j.isNull("shell_attached")) null else j.getBoolean("shell_attached"), archiveKillProcess = j.optBoolean("archive_kill_process"),
        repoFaviconHash = j.string("repo_favicon_hash"),
        lastTurnOrigin = j.string("last_turn_origin") ?: "human",
        waitingForPermission = j.optBoolean("waiting_for_permission"),
        escalation = j.string("escalation"), blockedReason = j.string("blocked_reason"),
        effectivePermission = j.string("effective_permission"), fullAccessDisabled = j.optBoolean("full_access_disabled"),
        boardPulse = j.optJSONObject("board_pulse")?.let { p -> BoardPulse(
            board = p.string("board").orEmpty(), updatedAtMs = p.optLong("updated_at_ms", 0L),
            open = p.optInt("open", 0), todo = p.optInt("todo", 0), doing = p.optInt("doing", 0),
            review = p.optInt("review", 0), other = p.optInt("other", 0),
            done1h = p.optInt("done_1h", 0), done3h = p.optInt("done_3h", 0), done12h = p.optInt("done_12h", 0),
            loopArmed = p.optBoolean("loop_armed", false),
            loopName = p.string("loop_name").orEmpty(), loopEvery = p.string("loop_every").orEmpty(),
        ) },
        proactive = j.optJSONObject("proactive")?.let { MultibotProactiveConfig.fromWireJson(it) },
        nativeSessionId = j.string("native_session_id"),
    )

    private fun message(j: JSONObject): MultibotMessage {
        val range = j.optJSONArray("source_byte_range")
        val role = j.getString("role")
        val fromUser = role == "user"
        val text = j.optString("text")
        val blocks = j.objects("blocks", ::block)
        return MultibotMessage(j.getString("id"), role, if (fromUser) stripVoiceTranscriptFyi(text) else text, j.long("timestamp_ms"),
            if (fromUser) blocks.map(::withoutVoiceTranscriptFyi) else blocks, j.objects("todos", ::todo), range?.let { it.getLong(0) to it.getLong(1) }, j.string("quoted_message_id"))
    }

    private fun withoutVoiceTranscriptFyi(block: MultibotMessageBlock): MultibotMessageBlock =
        if (block is MultibotMessageBlock.Text) MultibotMessageBlock.Text(stripVoiceTranscriptFyi(block.text)) else block

    private fun block(j: JSONObject): MultibotMessageBlock = when (val type = j.getString("type")) {
        "text" -> MultibotMessageBlock.Text(j.getString("text"))
        "tool_use" -> MultibotMessageBlock.ToolUse(j.optString("call_id"), j.getString("name"), j.optString("summary"), j.optString("detail"), j.optString("status", "completed"),
            j.optJSONObject("diff")?.let { d -> MultibotDiffBlock(d.string("path"), d.optInt("added"), d.optInt("removed"), d.optJSONArray("lines")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(), d.optInt("truncated_lines")) }, j.string("output"))
        "image" -> MultibotMessageBlock.Image(j.string("url"), j.string("local_path"), j.optString("alt"))
        "question_prompt" -> MultibotMessageBlock.QuestionPrompt(j.getString("prompt_id"), j.optString("provider"), j.objects("questions") { q ->
            MultibotPromptQuestion(q.getString("question"), q.optString("header"), q.optBoolean("multi_select", q.optBoolean("multiSelect")),
                q.objects("options") { o -> MultibotPromptOption(o.getString("label"), o.optString("description")) })
        })
        else -> MultibotMessageBlock.Unknown(type, j.toString())
    }

    private fun todo(j: JSONObject) = MultibotTodoItem(j.getString("content"), j.optString("status", "pending"))

    private fun roomMember(j: JSONObject) = RoomMember(
        sessionId = j.getString("session_id"), alias = j.getString("alias"),
        displayName = j.getString("display_name"), agent = j.getString("agent"),
    )

    private fun roomSummary(j: JSONObject) = RoomSummary(
        id = j.getString("id"), name = j.getString("name"), members = j.objects("members", ::roomMember),
        updatedAtMs = j.getLong("updated_at_ms"), lastPreview = j.string("last_preview"),
        messageCount = j.optInt("message_count"),
    )

    private fun roomMessage(j: JSONObject) = RoomMessage(
        id = j.getString("id"), roomId = j.getString("room_id"), seq = j.getLong("seq"),
        senderKind = j.getString("sender_kind"), senderSessionId = j.string("sender_session_id"),
        senderName = j.getString("sender_name"), senderAgent = j.string("sender_agent"),
        text = j.getString("text"), targets = j.strings("targets"), timestampMs = j.getLong("timestamp_ms"),
    )

    private fun MultibotSessionSummary.wire(): JSONObject = JSONObject()
        .put("id", id).put("agent", agent).put("title", title).put("cwd", cwd ?: JSONObject.NULL)
        .put("source_path", sourcePath).put("updated_at_ms", updatedAtMs).put("working", working)
        .put("todos_done", todosDone).put("todos_total", todosTotal)
        .put("last_turn_origin", lastTurnOrigin).put("waiting_for_permission", waitingForPermission)
        .putOpt("escalation", escalation).putOpt("blocked_reason", blockedReason)
        .put("needs_attention", needsAttention).put("archived", archived).put("archive_kill_process", archiveKillProcess)
        .putOpt("cwd_exists", cwdExists).putOpt("shell_attached", shellAttached)
        .putOpt("last_assistant_id", lastAssistantId).putOpt("last_assistant_preview", lastAssistantPreview)
        .putOpt("last_assistant_ms", lastAssistantMs).putOpt("model", model).putOpt("effort", effort)
        .putOpt("last_human_input_ms", lastHumanInputMs)
        .putOpt("context_tokens", contextTokens).putOpt("context_limit", contextLimit).putOpt("workspace", workspace)
        .putOpt("repo_favicon_hash", repoFaviconHash)
        .putOpt("effective_permission", effectivePermission).putOpt("full_access_disabled", fullAccessDisabled.takeIf { it })
        .putOpt("proactive", proactive?.toWireJson())
        .putOpt("native_session_id", nativeSessionId)
        .put("subworkers", JSONArray().apply { subworkers.forEach { put(it.wire()) } })

    private fun MultibotVoiceTranscriptEntry.wire(): JSONObject = JSONObject().put("role", role).put("text", text).apply {
        sessionTitle?.let { put("session_title", it) }
    }

    private fun MultibotVoiceTurnImage.wire(): JSONObject =
        JSONObject().put("media_type", mediaType).put("data_base64", dataBase64).putOpt("label", label)

    private fun MultibotSubworker.wire(): JSONObject = JSONObject()
        .put("pid", pid).put("label", label)
        .putOpt("ticket", ticket).putOpt("cwd", cwd).putOpt("runtime", runtime).putOpt("model", model).putOpt("started_at_ms", startedAtMs)

    private fun MultibotHarnessChoice.wire(): JSONObject = JSONObject()
        .put("agent", agent).put("model", model ?: JSONObject.NULL).put("label", label)

    private fun MultibotHandoverContext.wire(): JSONObject = JSONObject().put("turns", JSONArray().apply {
        turns.forEach { turn -> put(JSONObject().put("role", turn.role).put("text", turn.text)) }
    })
    private fun JSONObject.attachOptions(key: String, options: MultibotSessionOptions?) {
        val serialized = options?.takeUnless { it.isEmpty } ?: return
        val payload = JSONObject()
        serialized.model?.let { payload.put("model", it) }
        serialized.effort?.let { payload.put("effort", it) }
        serialized.permission?.let { payload.put("permission", it) }
        put(key, payload)
    }

    private fun JSONObject.string(key: String): String? = if (isNull(key)) null else getString(key)
    private fun JSONObject.strings(key: String): List<String> =
        optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
    private fun JSONObject.long(key: String): Long? = if (isNull(key)) null else getLong(key)
    private fun JSONObject.cliVersions(key: String): Map<String, MultibotCliVersionInfo> {
        val obj = optJSONObject(key) ?: return emptyMap()
        return obj.keys().asSequence().mapNotNull { agent ->
            val entry = obj.optJSONObject(agent) ?: return@mapNotNull null
            val installed = (entry.opt("installed") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val latest = (entry.opt("latest") as? String)?.takeIf { it.isNotBlank() }
            agent.lowercase(java.util.Locale.ROOT) to MultibotCliVersionInfo(installed, latest)
        }.toMap()
    }
    private fun JSONObject.remotes(key: String): Map<String, String> {
        val obj = optJSONObject(key) ?: return emptyMap()
        return obj.keys().asSequence().mapNotNull { name ->
            (obj.opt(name) as? String)?.takeIf { it.isNotBlank() }?.let { name to it }
        }.toMap()
    }
    private fun <T> JSONObject.objects(key: String, convert: (JSONObject) -> T): List<T> =
        optJSONArray(key)?.let { a -> (0 until a.length()).map { convert(a.getJSONObject(it)) } }.orEmpty()
}

data class MultibotSessionSummary(
    val id: String, val agent: String, val title: String, val cwd: String?, val sourcePath: String, val updatedAtMs: Long, val working: Boolean,
    val lastAssistantId: String? = null, val lastAssistantPreview: String? = null, val lastAssistantMs: Long? = null,
    val lastHumanInputMs: Long? = null,
    val needsAttention: Boolean = false, val archived: Boolean = false, val workspace: String? = null,
    val subworkers: List<MultibotSubworker> = emptyList(), val model: String? = null, val effort: String? = null,
    val contextTokens: Long? = null, val contextLimit: Long? = null, val todosDone: Int = 0, val todosTotal: Int = 0,
    val cwdExists: Boolean? = null, val shellAttached: Boolean? = null, val archiveKillProcess: Boolean = false,
    val repoFaviconHash: String? = null,
    val lastTurnOrigin: String = "human", val waitingForPermission: Boolean = false,
    val escalation: String? = null, val blockedReason: String? = null,
    val effectivePermission: String? = null, val fullAccessDisabled: Boolean = false,
    val boardPulse: BoardPulse? = null,
    val proactive: MultibotProactiveConfig? = null,
    val nativeSessionId: String? = null,
) {
    fun toTmuxSession(hostId: String): TmuxSession = TmuxSession(
        hostId = hostId, name = id, windows = 1, attachedClients = if (shellAttached == true) 1 else 0,
        lastActivityEpochSeconds = updatedAtMs / 1000, workingDirectory = cwd.orEmpty(), title = title,
        preview = lastAssistantPreview?.takeIf { it.isNotBlank() } ?: blockedReason?.takeIf { it.isNotBlank() } ?: "New chat", workspaceName = workspace.orEmpty(),
        outputActivityEpochSeconds = (lastAssistantMs ?: updatedAtMs) / 1000,
        replyAtEpochSeconds = lastAssistantMs?.div(1000), replyWaiting = !working && (lastAssistantId != null || lastAssistantMs != null),
        multibotSessionId = id, multibotAgent = agent, multibotSourcePath = sourcePath,
        multibotWorking = working, multibotNeedsAttention = needsAttention, multibotArchived = archived,
        multibotArchiveKillProcess = archiveKillProcess,
        multibotSubworkers = subworkers.map { SessionWorker(it.pid, it.label, it.ticket, it.cwd, it.runtime, it.model, it.startedAtMs) },
        multibotModel = model, multibotEffort = effort,
        multibotUpdatedAtMs = maxOf(updatedAtMs, lastAssistantMs ?: 0L),
        multibotRepoFaviconHash = repoFaviconHash,
        multibotLastTurnOrigin = lastTurnOrigin, multibotWaitingForPermission = waitingForPermission,
        multibotEscalation = escalation, multibotBlockedReason = blockedReason,
        multibotLastAssistantId = lastAssistantId, multibotLastAssistantMs = lastAssistantMs,
        multibotLastHumanInputMs = lastHumanInputMs,
        multibotEffectivePermission = effectivePermission, multibotFullAccessDisabled = fullAccessDisabled,
        multibotContextTokens = contextTokens, multibotContextLimit = contextLimit,
        multibotTodosDone = todosDone, multibotTodosTotal = todosTotal,
        multibotBoardPulse = boardPulse,
        multibotProactive = proactive,
        multibotNativeSessionId = nativeSessionId,
    )
}

sealed interface MultibotPermissionDecision {
    fun json(): JSONObject

    data object AllowOnce : MultibotPermissionDecision {
        override fun json(): JSONObject = JSONObject().put("behavior", "allow_once")
    }

    data object AllowForSession : MultibotPermissionDecision {
        override fun json(): JSONObject = JSONObject().put("behavior", "allow_for_session")
    }

    data class Deny(val message: String? = null) : MultibotPermissionDecision {
        override fun json(): JSONObject = JSONObject().put("behavior", "deny")
            .putOpt("message", message?.takeIf { it.isNotBlank() })
    }
}

data class MultibotPermissionPrompt(
    val sessionId: String,
    val requestId: String,
    val agent: String,
    val toolName: String,
    val summary: String,
    val detail: String? = null,
    val reason: String? = null,
    val canAllowForSession: Boolean = false,
    val createdAtMs: Long = 0,
)

data class MultibotGitHubRepoSummary(
    val nameWithOwner: String,
    val url: String,
    val description: String = "",
    val isPrivate: Boolean = false,
    val updatedAt: String? = null,
)

data class MultibotSessionOptions(val model: String? = null, val effort: String? = null, val permission: String? = null) {
    val isEmpty: Boolean get() = model == null && effort == null && permission == null
}

data class MultibotSearchHit(
    val messageId: String,
    val byteOffset: Long,
    val snippet: String = "",
    val role: String = "",
)

data class MultibotSlashCommand(
    val name: String,
    val description: String = "",
    val trigger: String = "/",
    val source: String = "",
    val opensInTerminal: Boolean = false,
)

data class MultibotHarnessChoice(val agent: String, val model: String? = null, val label: String)

data class MultibotModelChoice(val agent: String, val id: String, val label: String, val isDefault: Boolean = false)

data class MultibotHandoverTurn(val role: String, val text: String)

data class MultibotHandoverContext(val turns: List<MultibotHandoverTurn>) {
    companion object {
        const val MAX_TURNS = 24
        const val MAX_TURN_CHARS = 4_000
        const val MAX_TOTAL_CHARS = 16_000

        fun fromMessages(messages: List<MultibotMessage>): MultibotHandoverContext {
            var remaining = MAX_TOTAL_CHARS
            var seen = 0
            val turns = ArrayDeque<MultibotHandoverTurn>()
            for (message in messages.asReversed()) {
                if (seen >= MAX_TURNS || remaining == 0) break
                if (message.role != "user" && message.role != "assistant") continue
                seen++
                val full = message.text.ifBlank {
                    message.blocks.filterIsInstance<MultibotMessageBlock.Text>().joinToString("\n") { it.text }
                }
                val text = full.take(remaining.coerceAtMost(MAX_TURN_CHARS))
                remaining -= text.length
                if (text.isNotEmpty()) turns.addFirst(MultibotHandoverTurn(message.role, text))
            }
            return MultibotHandoverContext(turns.toList())
        }
    }
}

data class RoomMember(val sessionId: String, val alias: String, val displayName: String, val agent: String)

data class RoomSummary(
    val id: String,
    val name: String,
    val members: List<RoomMember>,
    val updatedAtMs: Long,
    val lastPreview: String? = null,
    val messageCount: Int = 0,
)

data class RoomMessage(
    val id: String,
    val roomId: String,
    val seq: Long,
    val senderKind: String,
    val senderSessionId: String?,
    val senderName: String,
    val senderAgent: String?,
    val text: String,
    val targets: List<String> = emptyList(),
    val timestampMs: Long,
) {
    val fromHuman: Boolean get() = senderKind == "human"
}

data class MultibotSubworker(val pid: Long, val label: String, val ticket: String?, val cwd: String?, val runtime: String?, val model: String?, val startedAtMs: Long?)
data class MultibotMessage(val id: String, val role: String, val text: String, val timestampMs: Long? = null,
    val blocks: List<MultibotMessageBlock> = emptyList(), val todos: List<MultibotTodoItem> = emptyList(),
    val sourceByteRange: Pair<Long, Long>? = null, val quotedMessageId: String? = null)
sealed interface MultibotMessageBlock {
    data class Text(val text: String) : MultibotMessageBlock
    data class ToolUse(val callId: String, val name: String, val summary: String, val detail: String, val status: String,
        val diff: MultibotDiffBlock?, val output: String?) : MultibotMessageBlock
    data class Image(val url: String?, val localPath: String?, val alt: String) : MultibotMessageBlock
    data class QuestionPrompt(val promptId: String, val provider: String, val questions: List<MultibotPromptQuestion>) : MultibotMessageBlock
    data class Unknown(val type: String, val json: String) : MultibotMessageBlock
}
data class MultibotPromptQuestion(val question: String, val header: String, val multiSelect: Boolean, val options: List<MultibotPromptOption>)
data class MultibotPromptOption(val label: String, val description: String)
data class MultibotVoiceTranscriptEntry(val role: String, val text: String, val sessionTitle: String? = null)
data class MultibotVoiceTurnImage(val mediaType: String, val dataBase64: String, val label: String? = null)

data class MultibotQueuedPrompt(val queueId: String, val text: String)
data class MultibotDiffBlock(val path: String?, val added: Int, val removed: Int, val lines: List<String>, val truncatedLines: Int)
data class MultibotTodoItem(val content: String, val status: String)

fun TmuxSession.toMultibotSummary(): MultibotSessionSummary = MultibotSessionSummary(
    id = multibotSessionId,
    agent = multibotAgent,
    title = title,
    cwd = workingDirectory.takeIf { it.isNotBlank() },
    sourcePath = multibotSourcePath,
    updatedAtMs = multibotUpdatedAtMs.takeIf { it > 0 } ?: (lastActivityEpochSeconds * 1000),
    working = multibotWorking,
    needsAttention = multibotNeedsAttention,
    lastTurnOrigin = multibotLastTurnOrigin,
    waitingForPermission = multibotWaitingForPermission,
    escalation = multibotEscalation, blockedReason = multibotBlockedReason,
    lastAssistantId = multibotLastAssistantId,
    lastAssistantMs = multibotLastAssistantMs,
    lastHumanInputMs = multibotLastHumanInputMs,
    lastAssistantPreview = preview.takeIf { it.isNotBlank() } ?: "New chat",
    archived = multibotArchived,
    workspace = workspaceName.takeIf { it.isNotBlank() },
    subworkers = multibotSubworkers.map { MultibotSubworker(it.pid, it.label, it.ticket, it.cwd, it.runtime, it.model, it.startedAtMs) },
    model = multibotModel,
    effort = multibotEffort,
    repoFaviconHash = multibotRepoFaviconHash,
    effectivePermission = multibotEffectivePermission,
    fullAccessDisabled = multibotFullAccessDisabled,
    contextTokens = multibotContextTokens,
    contextLimit = multibotContextLimit,
    todosDone = multibotTodosDone,
    todosTotal = multibotTodosTotal,
    boardPulse = multibotBoardPulse,
    proactive = multibotProactive,
    nativeSessionId = multibotNativeSessionId,
)

class LineAccumulator(private val maxLineBytes: Int = 8 * 1024 * 1024) {
    private val pending = ByteArrayOutputStream()

    init { require(maxLineBytes > 0) }

    fun append(chunk: ByteArray): List<String> = buildList {
        chunk.forEach { byte ->
            if (byte == '\n'.code.toByte()) {
                val bytes = pending.toByteArray()
                pending.reset()
                val size = bytes.size - if (bytes.lastOrNull() == '\r'.code.toByte()) 1 else 0
                if (size > 0) add(String(bytes, 0, size, Charsets.UTF_8))
            } else {
                require(pending.size() < maxLineBytes) { "Multibot daemon sent a line exceeding $maxLineBytes bytes" }
                pending.write(byte.toInt())
            }
        }
    }

    fun finish() { require(pending.size() == 0) { "Multibot daemon closed during a JSONL message" } }
}
