package dev.multiprompt.companion.model

import dev.multiprompt.companion.data.SessionReadStore

object SessionWake {
    fun waitingForReplyNow(session: TmuxSession): Boolean =
        if (session.isMultibot) !session.multibotWorking && SessionReadStore.waitingForReply(session)
        else SessionReadStore.waitingForReply(session)

    fun idleObservation(session: TmuxSession, archivedAtEpochSeconds: Long?): Boolean =
        waitingForReplyNow(session) &&
            (!session.isMultibot || session.replyActivityEpochSeconds > (archivedAtEpochSeconds ?: Long.MAX_VALUE))

    fun needsAttention(session: TmuxSession, archivedAtEpochSeconds: Long?, replyWaitingNow: Boolean): Boolean {
        if (!session.isMultibot) return false
        if (session.multibotWorking) return false
        val archivedAt = archivedAtEpochSeconds ?: return false
        if (session.replyActivityEpochSeconds <= archivedAt) return false
        return session.multibotNeedsAttention || replyWaitingNow
    }
}
