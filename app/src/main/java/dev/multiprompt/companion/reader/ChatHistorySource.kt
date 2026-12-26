package dev.multiprompt.companion.reader

import kotlinx.coroutines.flow.StateFlow

interface ChatHistorySource {
    val state: StateFlow<ChatHistoryState>
    val hostClosed: StateFlow<Set<String>>
    val hostError: StateFlow<String?>
    fun nudge(): Boolean
    fun nearTop(value: Boolean)
    fun requestOlder() { nearTop(true) }
    fun awaitingMessages(value: Boolean) {}
    fun deliveryIds(ids: List<String>) {}
    fun actionToken(): Long = 0
    fun answerHost(card: PendingQuestion, choices: Set<Int>, other: String): Boolean = false
    suspend fun recoverReset(id: String, observed: Long = actionToken()): MessageActionResult = MessageActionResult.Rejected(MultibotProtocol.READ_ONLY)
    suspend fun replayUnknown(id: String, observed: Long = actionToken()): MessageActionResult = MessageActionResult.Rejected(MultibotProtocol.READ_ONLY)
    suspend fun removeUnknown(id: String, observed: Long = actionToken()): MessageActionResult = MessageActionResult.Rejected(MultibotProtocol.READ_ONLY)
    suspend fun dismiss(row: MessageProtocol.Row, observed: Long = actionToken()): MessageActionResult = MessageActionResult.Rejected(MultibotProtocol.READ_ONLY)
    suspend fun sendAgain(row: MessageProtocol.Row): PromptAdmission = PromptAdmission.Rejected(MultibotProtocol.READ_ONLY)
}
