package dev.multiprompt.companion.voice

import kotlin.math.abs

enum class VoiceCallPhase(val label: String) {
    IDLE(""),
    CONNECTING("Connecting"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    SPEAKING("Speaking"),
    MUTED("Muted"),
    ERROR("Call problem"),
    ;

    val active: Boolean get() = this != IDLE
}

enum class VoiceCallRole { USER, ASSISTANT, ACTION, NOTICE }

data class VoiceCallTurn(
    val id: Long,
    val role: VoiceCallRole,
    val text: String,
    val sessionTitle: String? = null,
    val timestampMs: Long,
)

enum class VoiceCallVoice(val id: String, val label: String) {
    THALIA("aura-2-thalia-en", "Thalia"),
    APOLLO("aura-2-apollo-en", "Apollo"),
    HELENA("aura-2-helena-en", "Helena"),
    ORION("aura-2-orion-en", "Orion"),
    ;

    companion object {
        val DEFAULT = THALIA
        fun fromId(id: String?): VoiceCallVoice = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class VoiceCallSpeed(val value: Float, val label: String) {
    SLOWER(0.85f, "0.85x"),
    NORMAL(1.0f, "1x"),
    QUICK(1.15f, "1.15x"),
    FAST(1.3f, "1.3x"),
    FASTEST(1.5f, "1.5x"),
    ;

    companion object {
        val DEFAULT = NORMAL
        fun nearest(value: Float): VoiceCallSpeed = entries.minBy { abs(it.value - value) }
    }
}

sealed interface VoiceCallAction {
    data class SendToSession(val prompt: String) : VoiceCallAction
    data class SwitchSession(val query: String) : VoiceCallAction
    data object HangUp : VoiceCallAction
}

data class VoiceCallUiState(
    val phase: VoiceCallPhase = VoiceCallPhase.IDLE,
    val muted: Boolean = false,
    val drawerOpen: Boolean = false,
    val settingsOpen: Boolean = false,
    val activeHostId: String? = null,
    val activeSessionId: String? = null,
    val activeSessionTitle: String? = null,
    val activeSessionCwd: String? = null,
    val turns: List<VoiceCallTurn> = emptyList(),
    val partialTranscript: String = "",
    val error: String? = null,
    val voiceId: String = VoiceCallVoice.DEFAULT.id,
    val speed: Float = VoiceCallSpeed.DEFAULT.value,
    val inputLevel: Float = 0f,
    val needsMicPermission: Boolean = false,
    val keyMissing: Boolean = false,
)

sealed interface VoiceCallEvent {
    data object Start : VoiceCallEvent
    data object Connected : VoiceCallEvent
    data class Partial(val text: String) : VoiceCallEvent
    data class UserSaid(val text: String, val atMs: Long) : VoiceCallEvent
    data class Reply(val spoken: String, val atMs: Long) : VoiceCallEvent
    data class ActionDone(val text: String, val atMs: Long) : VoiceCallEvent
    data class TurnFailed(val message: String, val atMs: Long) : VoiceCallEvent
    data object SpeakingDone : VoiceCallEvent
    data object BargeIn : VoiceCallEvent
    data object ToggleMute : VoiceCallEvent
    data class Failed(val message: String, val keyMissing: Boolean = false) : VoiceCallEvent
    data object HangUp : VoiceCallEvent
    data object ToggleDrawer : VoiceCallEvent
    data object ToggleSettings : VoiceCallEvent
    data class Level(val value: Float) : VoiceCallEvent
    data class VoiceChosen(val id: String) : VoiceCallEvent
    data class SpeedChosen(val value: Float) : VoiceCallEvent
    data class SessionChanged(
        val hostId: String,
        val sessionId: String,
        val title: String,
        val cwd: String?,
        val atMs: Long,
    ) : VoiceCallEvent
}

object VoiceCallMachine {
    fun reduce(state: VoiceCallUiState, event: VoiceCallEvent): VoiceCallUiState = when (event) {
        VoiceCallEvent.Start -> if (state.phase.active && state.phase != VoiceCallPhase.ERROR) state else state.copy(
            phase = VoiceCallPhase.CONNECTING,
            muted = false,
            turns = emptyList(),
            partialTranscript = "",
            error = null,
            keyMissing = false,
            needsMicPermission = false,
        )
        VoiceCallEvent.Connected -> if (state.phase == VoiceCallPhase.CONNECTING) state.copy(phase = state.resting()) else state
        is VoiceCallEvent.Partial -> if (state.hearing()) state.copy(partialTranscript = event.text.trim()) else state
        is VoiceCallEvent.UserSaid -> {
            val text = event.text.trim()
            if (!state.hearing() || text.isEmpty()) state else state.copy(
                phase = VoiceCallPhase.THINKING,
                partialTranscript = "",
                turns = state.turns + state.turn(VoiceCallRole.USER, text, event.atMs),
            )
        }
        is VoiceCallEvent.Reply -> {
            if (state.phase != VoiceCallPhase.THINKING) state else {
                val spoken = event.spoken.trim()
                if (spoken.isEmpty()) state.copy(phase = state.resting()) else state.copy(
                    phase = VoiceCallPhase.SPEAKING,
                    turns = state.turns + state.turn(VoiceCallRole.ASSISTANT, spoken, event.atMs),
                )
            }
        }
        is VoiceCallEvent.ActionDone -> if (!state.phase.active) state else
            state.copy(turns = state.turns + state.turn(VoiceCallRole.ACTION, event.text, event.atMs))
        is VoiceCallEvent.TurnFailed -> if (!state.phase.active) state else state.copy(
            phase = if (state.phase == VoiceCallPhase.THINKING) state.resting() else state.phase,
            turns = state.turns + state.turn(VoiceCallRole.NOTICE, event.message, event.atMs),
        )
        VoiceCallEvent.SpeakingDone, VoiceCallEvent.BargeIn ->
            if (state.phase == VoiceCallPhase.SPEAKING) state.copy(phase = state.resting()) else state
        VoiceCallEvent.ToggleMute -> when {
            !state.phase.active || state.phase == VoiceCallPhase.ERROR -> state
            state.muted -> state.copy(
                muted = false,
                phase = if (state.phase == VoiceCallPhase.MUTED) VoiceCallPhase.LISTENING else state.phase,
            )
            else -> state.copy(
                muted = true,
                partialTranscript = "",
                phase = if (state.phase == VoiceCallPhase.LISTENING) VoiceCallPhase.MUTED else state.phase,
            )
        }
        is VoiceCallEvent.Failed -> state.copy(
            phase = VoiceCallPhase.ERROR,
            error = event.message,
            keyMissing = event.keyMissing,
            partialTranscript = "",
            inputLevel = 0f,
            needsMicPermission = false,
        )
        VoiceCallEvent.HangUp -> state.copy(
            phase = VoiceCallPhase.IDLE,
            muted = false,
            drawerOpen = false,
            settingsOpen = false,
            partialTranscript = "",
            error = null,
            keyMissing = false,
            inputLevel = 0f,
            needsMicPermission = false,
        )
        VoiceCallEvent.ToggleDrawer -> state.copy(drawerOpen = !state.drawerOpen, settingsOpen = false)
        VoiceCallEvent.ToggleSettings -> state.copy(settingsOpen = !state.settingsOpen, drawerOpen = false)
        is VoiceCallEvent.Level -> if (state.phase.active) state.copy(inputLevel = event.value.coerceIn(0f, 1f)) else state
        is VoiceCallEvent.VoiceChosen -> state.copy(voiceId = VoiceCallVoice.fromId(event.id).id)
        is VoiceCallEvent.SpeedChosen -> state.copy(speed = VoiceCallSpeed.nearest(event.value).value)
        is VoiceCallEvent.SessionChanged -> {
            val switched = state.phase.active && state.activeSessionId != null && state.activeSessionId != event.sessionId
            state.copy(
                activeHostId = event.hostId,
                activeSessionId = event.sessionId,
                activeSessionTitle = event.title,
                activeSessionCwd = event.cwd,
                turns = if (switched) state.turns + state.turn(VoiceCallRole.NOTICE, "Switched to ${event.title}", event.atMs, event.title) else state.turns,
            )
        }
    }

    private fun VoiceCallUiState.resting(): VoiceCallPhase = if (muted) VoiceCallPhase.MUTED else VoiceCallPhase.LISTENING

    private fun VoiceCallUiState.hearing(): Boolean = !muted && (
        phase == VoiceCallPhase.LISTENING || phase == VoiceCallPhase.SPEAKING || phase == VoiceCallPhase.THINKING
        )

    private fun VoiceCallUiState.turn(role: VoiceCallRole, text: String, atMs: Long, title: String? = activeSessionTitle) =
        VoiceCallTurn((turns.lastOrNull()?.id ?: 0L) + 1, role, text, title, atMs)
}

private val ACTION_TAG = Regex("""\[\[\s*(SEND|SWITCH|HANGUP)\s*(?::([\s\S]*?))?]]""", RegexOption.IGNORE_CASE)
private val WHITESPACE = Regex("""\s+""")
private val CODE_FENCE = Regex("""```[\s\S]*?(```|$)""")
private val MARKDOWN_LINK = Regex("""!?\[([^\]]*)]\(([^)]*)\)""")
private val RAW_URL = Regex("""https?://\S+""")
private val HEADING = Regex("""^\s{0,3}#{1,6}\s*""")
private val BULLET = Regex("""^\s*(?:[-*+•]|\d+[.)])\s+""")
private val EMPHASIS = Regex("""\*\*|__|\*|~~""")
private val WORD = Regex("""[a-z0-9']+""")
private const val SPEECH_MAX_CHARS = 600

fun parseVoiceActions(raw: String): Pair<String, List<VoiceCallAction>> {
    val actions = ACTION_TAG.findAll(raw).mapNotNull { match ->
        val payload = match.groupValues[2].trim()
        when (match.groupValues[1].uppercase()) {
            "SEND" -> payload.takeIf { it.isNotEmpty() }?.let { VoiceCallAction.SendToSession(it) }
            "SWITCH" -> payload.takeIf { it.isNotEmpty() }?.let { VoiceCallAction.SwitchSession(it) }
            else -> VoiceCallAction.HangUp
        }
    }.toList()
    val spoken = ACTION_TAG.replace(raw, " ").replace(WHITESPACE, " ").trim()
    return spoken to actions
}

fun cleanForSpeech(text: String): String {
    val lines = CODE_FENCE.replace(text, "\n").lines().mapNotNull { line ->
        var cleaned = line.replace(HEADING, "").replace(BULLET, "")
        cleaned = MARKDOWN_LINK.replace(cleaned) { it.groupValues[1] }
        cleaned = RAW_URL.replace(cleaned, "")
        cleaned = cleaned.replace("`", "").replace(EMPHASIS, "")
        cleaned.replace(WHITESPACE, " ").trim().takeIf { it.isNotEmpty() }
    }
    val joined = lines.joinToString(" ") { line ->
        if (line.last() in ".!?:;,") line else "$line."
    }.replace(WHITESPACE, " ").trim()
    if (joined.length <= SPEECH_MAX_CHARS) return joined
    val cut = joined.take(SPEECH_MAX_CHARS)
    val sentenceEnd = cut.lastIndexOfAny(charArrayOf('.', '!', '?'))
    return if (sentenceEnd > SPEECH_MAX_CHARS / 2) cut.take(sentenceEnd + 1) else cut.substringBeforeLast(' ').trimEnd() + "."
}

fun buildVoiceTurnPrompt(
    sessionTitle: String,
    sessionCwd: String?,
    recentSessionMessages: List<Pair<String, String>>,
    callTurns: List<VoiceCallTurn>,
    spokenInput: String,
    availableSessions: List<String>,
): String = buildString {
    appendLine("You are the fast voice layer for Multibot during a live phone voice call.")
    appendLine("Answer in 1-3 short plain spoken sentences. Never use markdown, lists, code blocks, file paths or links.")
    appendLine("Use the active chat below as your context. You cannot run tools.")
    appendLine()
    append("Active chat: \"").append(sessionTitle.trim()).append('"')
    sessionCwd?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" in folder ").append(it) }
    appendLine(".")
    if (recentSessionMessages.isEmpty()) {
        appendLine("Recent messages in the active chat: none.")
    } else {
        appendLine("Recent messages in the active chat:")
        recentSessionMessages.forEach { (role, text) -> appendLine("- ${role.trim()}: ${text.replace(WHITESPACE, " ").trim()}") }
    }
    appendLine()
    if (availableSessions.isEmpty()) {
        appendLine("Other open chats: none.")
    } else {
        appendLine("Other open chats the user can switch to:")
        availableSessions.forEach { appendLine("- ${it.trim()}") }
    }
    appendLine()
    if (callTurns.isEmpty()) {
        appendLine("Call so far: nothing yet.")
    } else {
        appendLine("Call so far:")
        callTurns.forEach { turn ->
            val who = when (turn.role) {
                VoiceCallRole.USER -> "User"
                VoiceCallRole.ASSISTANT -> "You"
                VoiceCallRole.ACTION -> "Action"
                VoiceCallRole.NOTICE -> "Note"
            }
            appendLine("$who: ${turn.text.replace(WHITESPACE, " ").trim()}")
        }
    }
    appendLine()
    appendLine("Only when the user explicitly asks, add one tag after your spoken reply:")
    appendLine("[[SEND: message]] sends that message to the active chat as the user.")
    appendLine("[[SWITCH: chat name]] switches the call to another open chat.")
    appendLine("[[HANGUP]] ends the call after your short goodbye.")
    appendLine("Never add a tag otherwise.")
    appendLine()
    append("User: ").appendLine(spokenInput.trim())
    append("You:")
}

fun matchSession(query: String, titles: List<String>): Int? {
    val wanted = query.trim().lowercase()
    if (wanted.isEmpty()) return null
    val wantedWords = WORD.findAll(wanted).map { it.value }.toSet()
    val scored = titles.mapIndexed { index, title ->
        val name = title.trim().lowercase()
        val words = WORD.findAll(name).map { it.value }.toSet()
        val score = when {
            name == wanted -> 1_000
            name.startsWith(wanted) -> 800
            wanted in name -> 600
            name.isNotEmpty() && name in wanted -> 500
            else -> if (wantedWords.isEmpty()) 0 else 400 * wantedWords.count { word -> words.any { it.startsWith(word) } } / wantedWords.size
        }
        index to score
    }
    return scored.filter { it.second >= 200 }.maxByOrNull { it.second }?.first
}

fun isLikelyEcho(heard: String, speaking: String): Boolean {
    val heardWords = WORD.findAll(heard.lowercase()).map { it.value }.toList()
    if (heardWords.isEmpty()) return true
    val spokenWords = WORD.findAll(speaking.lowercase()).map { it.value }.toSet()
    if (spokenWords.isEmpty()) return false
    return heardWords.count { it in spokenWords } * 10 >= heardWords.size * 7
}

fun shouldBargeIn(heard: String, speaking: String): Boolean =
    WORD.findAll(heard.lowercase()).count() >= 2 && !isLikelyEcho(heard, speaking)
