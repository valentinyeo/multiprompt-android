package dev.multiprompt.companion.voicecall

import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class VoiceTranscriptReceipt(val turnCount: Int, val savedAtMs: Long, val transcriptId: String) {
    val label: String
        get() = "Main chat received voice call transcript ($turnCount ${if (turnCount == 1) "turn" else "turns"})"

    fun deliveredIn(messages: List<MultibotMessage>): Boolean = messages.any { message ->
        val sentAtMs = message.timestampMs
        message.role == "user" && sentAtMs != null && sentAtMs > savedAtMs
    }
}

class VoiceTranscriptReceipts {
    private val _bySession = MutableStateFlow<Map<String, VoiceTranscriptReceipt>>(emptyMap())
    val bySession: StateFlow<Map<String, VoiceTranscriptReceipt>> = _bySession.asStateFlow()

    fun record(hostId: String, saved: MultibotProtocol.Event.VoiceTranscriptSaved) {
        val receipt = VoiceTranscriptReceipt(saved.turnCount, saved.savedAtMs, saved.transcriptId)
        _bySession.update { it + (SessionReadStore.key(hostId, saved.sessionId) to receipt) }
    }

    fun clear(hostId: String, sessionId: String) {
        _bySession.update { it - SessionReadStore.key(hostId, sessionId) }
    }
}
