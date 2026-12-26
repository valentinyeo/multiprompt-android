package dev.multiprompt.companion.data

import android.content.Context
import android.content.SharedPreferences
import dev.multiprompt.companion.model.BoardPulse
import dev.multiprompt.companion.model.MultibotProactiveConfig
import dev.multiprompt.companion.model.SessionWorker
import dev.multiprompt.companion.model.TmuxSession
import org.json.JSONArray
import org.json.JSONObject

internal interface SessionCacheBacking {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
}

private class PreferencesBacking(private val preferences: SharedPreferences) : SessionCacheBacking {
    override fun read(key: String): String? = preferences.getString(key, null)

    override fun write(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        preferences.edit().remove(key).apply()
    }
}

internal object SessionCacheCodec {
    fun decode(hostId: String, raw: String): List<TmuxSession> = runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                add(
                    TmuxSession(
                        hostId = hostId,
                        name = item.getString("name"),
                        windows = item.optInt("windows"),
                        attachedClients = item.optInt("attachedClients"),
                        lastActivityEpochSeconds = item.optLong("lastActivityEpochSeconds"),
                        columns = item.optInt("columns"),
                        rows = item.optInt("rows"),
                        workingDirectory = item.optString("workingDirectory"),
                        title = item.optString("title"),
                        windowName = item.optString("windowName"),
                        preview = item.optString("preview").takeUnless { item.isNull("preview") }.orEmpty()
                            .let { preview ->
                                if (item.optString("multibotSessionId").isNotBlank()) preview.ifBlank {
                                    item.optString("multibotBlockedReason").takeUnless { item.isNull("multibotBlockedReason") || it.isBlank() } ?: "New chat"
                                } else preview
                            },
                        paneCommand = item.optString("paneCommand"),
                        hostSessionId = item.optString("hostSessionId"),
                        outputActivityEpochSeconds = item.optLong("outputActivityEpochSeconds"),
                        replyAtEpochSeconds = if (item.has("replyAtEpochSeconds")) item.optLong("replyAtEpochSeconds") else null,
                        replyWaiting = if (item.has("replyWaiting")) item.optBoolean("replyWaiting") else null,
                        hostProvider = item.optString("hostProvider"),
                        multibotSessionId = item.optString("multibotSessionId"),
                        multibotAgent = item.optString("multibotAgent"),
                        multibotSourcePath = item.optString("multibotSourcePath"),
                        multibotWorking = item.optBoolean("multibotWorking"),
                        multibotNeedsAttention = item.optBoolean("multibotNeedsAttention"),
                        multibotLastTurnOrigin = if (item.isNull("multibotLastTurnOrigin")) "human" else item.getString("multibotLastTurnOrigin"),
                        multibotWaitingForPermission = item.optBoolean("multibotWaitingForPermission"),
                        multibotEscalation = if (item.isNull("multibotEscalation")) null else item.getString("multibotEscalation"),
                        multibotBlockedReason = if (item.isNull("multibotBlockedReason")) null else item.getString("multibotBlockedReason"),
                        multibotEffectivePermission = if (item.isNull("multibotEffectivePermission")) null else item.getString("multibotEffectivePermission"),
                        multibotFullAccessDisabled = item.optBoolean("multibotFullAccessDisabled"),
                        multibotLastAssistantId = if (item.isNull("multibotLastAssistantId")) null else item.getString("multibotLastAssistantId"),
                        multibotLastAssistantMs = if (item.isNull("multibotLastAssistantMs")) null else item.getLong("multibotLastAssistantMs"),
                        multibotLastHumanInputMs = if (item.isNull("multibotLastHumanInputMs")) null else item.getLong("multibotLastHumanInputMs"),
                        multibotArchived = item.optBoolean("multibotArchived"),
                        multibotArchiveKillProcess = item.optBoolean("multibotArchiveKillProcess"),
                        multibotUpdatedAtMs = item.optLong("multibotUpdatedAtMs"),
                        multibotRepoFaviconHash = item.optString("multibotRepoFaviconHash").takeIf { it.isNotEmpty() },
                        multibotContextTokens = if (item.isNull("multibotContextTokens")) null else item.getLong("multibotContextTokens"),
                        multibotContextLimit = if (item.isNull("multibotContextLimit")) null else item.getLong("multibotContextLimit"),
                        multibotTodosDone = item.optInt("multibotTodosDone"),
                        multibotTodosTotal = item.optInt("multibotTodosTotal"),
                        multibotBoardPulse = item.optJSONObject("multibotBoardPulse")?.let { p ->
                            BoardPulse(
                                board = p.optString("board"), updatedAtMs = p.optLong("updatedAtMs"),
                                open = p.optInt("open"), todo = p.optInt("todo"), doing = p.optInt("doing"),
                                review = p.optInt("review"), other = p.optInt("other"),
                                done1h = p.optInt("done1h"), done3h = p.optInt("done3h"), done12h = p.optInt("done12h"),
                                loopArmed = p.optBoolean("loopArmed"),
                                loopName = p.optString("loopName"), loopEvery = p.optString("loopEvery"),
                            )
                        },
                        multibotProactive = item.optJSONObject("multibotProactive")?.let { MultibotProactiveConfig.fromWireJson(it) },
                        multibotNativeSessionId = if (item.isNull("multibotNativeSessionId")) null else item.getString("multibotNativeSessionId"),
                        multibotSubworkers = item.optJSONArray("multibotSubworkers")?.let { workers ->
                            (0 until workers.length()).map { workerIndex ->
                                val worker = workers.getJSONObject(workerIndex)
                                SessionWorker(
                                    worker.getLong("pid"), worker.getString("label"),
                                    worker.optString("ticket").takeIf { !worker.isNull("ticket") },
                                    worker.optString("cwd").takeIf { !worker.isNull("cwd") },
                                    worker.optString("runtime").takeIf { !worker.isNull("runtime") },
                                    worker.optString("model").takeIf { !worker.isNull("model") },
                                    if (worker.isNull("startedAtMs")) null else worker.getLong("startedAtMs"),
                                )
                            }
                        }.orEmpty(),
                        workspaceName = item.optString("multibotWorkspace"),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    fun encode(sessions: List<TmuxSession>): String {
        val array = JSONArray()
        sessions.forEach { session ->
            array.put(
                JSONObject()
                    .put("name", session.name)
                    .put("windows", session.windows)
                    .put("attachedClients", session.attachedClients)
                    .put("lastActivityEpochSeconds", session.lastActivityEpochSeconds)
                    .put("columns", session.columns)
                    .put("rows", session.rows)
                    .put("workingDirectory", session.workingDirectory)
                    .put("title", session.title)
                    .put("windowName", session.windowName)
                    .put("preview", session.preview)
                    .put("paneCommand", session.paneCommand)
                    .put("hostSessionId", session.hostSessionId)
                    .put("outputActivityEpochSeconds", session.outputActivityEpochSeconds)
                    .put("replyAtEpochSeconds", session.replyAtEpochSeconds)
                    .put("replyWaiting", session.replyWaiting)
                    .put("hostProvider", session.hostProvider)
                    .put("multibotSessionId", session.multibotSessionId)
                    .put("multibotAgent", session.multibotAgent)
                    .put("multibotSourcePath", session.multibotSourcePath)
                    .put("multibotWorking", session.multibotWorking)
                    .put("multibotNeedsAttention", session.multibotNeedsAttention)
                    .put("multibotLastTurnOrigin", session.multibotLastTurnOrigin)
                    .put("multibotWaitingForPermission", session.multibotWaitingForPermission)
                    .put("multibotEscalation", session.multibotEscalation)
                    .put("multibotBlockedReason", session.multibotBlockedReason)
                    .put("multibotEffectivePermission", session.multibotEffectivePermission)
                    .put("multibotFullAccessDisabled", session.multibotFullAccessDisabled)
                    .put("multibotLastAssistantId", session.multibotLastAssistantId)
                    .put("multibotLastAssistantMs", session.multibotLastAssistantMs)
                    .put("multibotLastHumanInputMs", session.multibotLastHumanInputMs)
                    .put("multibotArchived", session.multibotArchived)
                    .put("multibotArchiveKillProcess", session.multibotArchiveKillProcess)
                    .put("multibotUpdatedAtMs", session.multibotUpdatedAtMs)
                    .put("multibotRepoFaviconHash", session.multibotRepoFaviconHash)
                    .put("multibotContextTokens", session.multibotContextTokens)
                    .put("multibotContextLimit", session.multibotContextLimit)
                    .put("multibotTodosDone", session.multibotTodosDone)
                    .put("multibotTodosTotal", session.multibotTodosTotal)
                    .put("multibotBoardPulse", session.multibotBoardPulse?.let { pulse ->
                        JSONObject()
                            .put("board", pulse.board)
                            .put("updatedAtMs", pulse.updatedAtMs)
                            .put("open", pulse.open)
                            .put("todo", pulse.todo)
                            .put("doing", pulse.doing)
                            .put("review", pulse.review)
                            .put("other", pulse.other)
                            .put("done1h", pulse.done1h)
                            .put("done3h", pulse.done3h)
                            .put("done12h", pulse.done12h)
                            .put("loopArmed", pulse.loopArmed)
                            .put("loopName", pulse.loopName)
                            .put("loopEvery", pulse.loopEvery)
                    })
                    .put("multibotProactive", session.multibotProactive?.toWireJson())
                    .put("multibotNativeSessionId", session.multibotNativeSessionId)
                    .put("multibotSubworkers", JSONArray().apply {
                        session.multibotSubworkers.forEach { worker ->
                            put(JSONObject().put("pid", worker.pid).put("label", worker.label)
                                .put("ticket", worker.ticket).put("cwd", worker.cwd).put("runtime", worker.runtime)
                                .put("model", worker.model).put("startedAtMs", worker.startedAtMs))
                        }
                    })
                    .put("multibotWorkspace", session.workspaceName.takeIf { session.isMultibot }.orEmpty()),
            )
        }
        return array.toString()
    }

    fun persisted(hostId: String, session: TmuxSession): TmuxSession = session.copy(
        hostId = hostId,
        accountName = null,
        preview = if (session.isMultibot) session.preview.ifBlank { session.multibotBlockedReason?.takeIf { it.isNotBlank() } ?: "New chat" } else session.preview,
        workspaceName = session.workspaceName.takeIf { session.isMultibot }.orEmpty(),
        workspaceColor = 0,
    )
}

class SessionCacheStore internal constructor(
    private val backing: SessionCacheBacking,
    private val decode: (String, String) -> List<TmuxSession> = SessionCacheCodec::decode,
    private val encode: (List<TmuxSession>) -> String = SessionCacheCodec::encode,
) {
    constructor(context: Context) : this(
        PreferencesBacking(context.getSharedPreferences("session_cache", Context.MODE_PRIVATE)),
    )

    private class Entry(val raw: String?, val sessions: List<TmuxSession>)

    private val lock = Any()
    private val entries = HashMap<String, Entry>()

    fun load(hostId: String): List<TmuxSession> = synchronized(lock) {
        entries.getOrPut(hostId) {
            val raw = backing.read(key(hostId))
            Entry(raw, if (raw == null) emptyList() else decode(hostId, raw))
        }.sessions
    }

    fun save(hostId: String, sessions: List<TmuxSession>) {
        val persisted = sessions.map { SessionCacheCodec.persisted(hostId, it) }
        synchronized(lock) {
            entries[hostId]?.takeIf { it.sessions == persisted }?.let { return }
            val encoded = encode(sessions)
            if (backing.read(key(hostId)) == encoded) {
                entries[hostId] = Entry(encoded, persisted)
                return
            }
            backing.write(key(hostId), encoded)
            entries[hostId] = Entry(encoded, persisted)
        }
    }

    fun removeHost(hostId: String) {
        synchronized(lock) {
            backing.remove(key(hostId))
            entries[hostId] = Entry(null, emptyList())
        }
    }

    private fun key(hostId: String): String = "host::$hostId"
}
