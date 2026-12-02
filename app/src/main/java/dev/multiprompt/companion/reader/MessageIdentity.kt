package dev.multiprompt.companion.reader

@JvmInline
internal value class MessageText(val value: String)

internal object MessageIdentity {
    fun text(raw: String): MessageText = MessageText(raw)

    fun key(sid: String, inode: Long, role: String, identity: String): String = "$sid:$inode:$role:$identity"

    fun multibot(hostId: String, sessionId: String, messageId: String): String = "@multibot:$hostId:$sessionId:$messageId"

    fun shared(id: String): String = "@shared:$id"

    fun held(id: String): String = "@held:$id"

    fun local(localId: String): String = "@local:$localId"

    fun live(turn: String?, item: String): String = "@live:$turn:$item"

    fun unknown(id: String): String = "@unknown:$id"

    fun unsaved(key: String): Boolean =
        key.startsWith("@local:") || key.startsWith("@shared:") || key.startsWith("@unknown:")

    fun unread(role: String, timestamp: String?, text: String): String = "transcript:$role:$timestamp:${text.hashCode()}"

    fun unread(block: String): String = "block:${block.hashCode()}"

    fun same(left: MessageText, right: MessageText): Boolean = LegacyMessageIdentity.same(left, right)

    fun sameKnown(left: MessageText?, right: MessageText): Boolean = left != null && same(left, right)

    fun sameOrUnrecorded(recorded: String?, observed: MessageText): Boolean =
        recorded == null || same(text(recorded), observed)

    fun seconds(timestamp: String): Double? = LegacyMessageIdentity.seconds(timestamp)

    fun shared(message: ChatHistoryMessage, card: MessageProtocol.Row): Boolean =
        LegacyMessageIdentity.shared(message, card)

    fun delivered(message: ChatHistoryMessage, prompt: QueuedMessages.SentPrompt, sid: String, inode: Long): Boolean =
        LegacyMessageIdentity.delivered(message, prompt, sid, inode)

    fun normalizeQueuedMatchKey(text: String): String {
        var body = stripReplyQuote(text.trim()).trim()
        if (body.startsWith("[message from ", ignoreCase = true)) {
            val end = body.indexOf("]:")
            if (end >= 0) body = body.substring(end + 2).trimStart()
        } else if (body.startsWith("from ", ignoreCase = true)) {
            val end = body.indexOf(':')
            if (end >= 0) body = body.substring(end + 1).trimStart()
        }
        if (body.endsWith(']')) {
            val footer = body.lastIndexOf("[multibot cross-session depth ", ignoreCase = true)
            if (footer >= 0) body = body.substring(0, footer).trimEnd()
        }
        if (body.endsWith(')')) {
            val note = body.lastIndexOf(CROSS_MENTION_NOTE)
            if (note >= 0) body = body.substring(0, note).trimEnd()
        }
        val words = mutableListOf<String>()
        var start = -1
        body.forEachIndexed { index, char ->
            if (char.isWhitespace()) {
                if (start >= 0) words += mentionWord(body.substring(start, index))
                start = -1
            } else if (start < 0) {
                start = index
            }
        }
        if (start >= 0) words += mentionWord(body.substring(start))
        var key = words.joinToString(" ").trimEnd('…')
        while (key.endsWith("...")) key = key.removeSuffix("...")
        return key.trimEnd()
    }

    fun promptTextMatchesDelivered(sentText: String, deliveredText: String): Boolean {
        if (sentText.trim() == deliveredText.trim()) return true
        val sentNorm = normalizeQueuedMatchKey(sentText)
        val deliveredNorm = normalizeQueuedMatchKey(deliveredText)
        if (sentNorm.isEmpty()) return false
        val truncated = sentText.trimEnd().let { it.endsWith("…") || it.endsWith("...") }
        return sentNorm == deliveredNorm || (truncated && deliveredNorm.startsWith(sentNorm))
    }

    private fun mentionWord(word: String): String {
        if (!word.startsWith('@')) return word
        val open = word.indexOf('{')
        if (open < 0) return word
        val close = word.indexOf('}', open + 1)
        if (close < 0) return word
        val name = word.substring(1, open)
        val id = word.substring(open + 1, close)
        if (name.isEmpty() || id.isEmpty() || !id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }) return word
        return "@" + name + word.substring(close + 1)
    }

    fun queuedPromptMatchesMessage(queueId: String, text: String, message: MultibotMessage, trailingUser: Boolean): Boolean {
        if (message.role != "user") return false
        if (message.id == queueId) return true
        val queuedMs = queuedAtMs(queueId)
        val deliveredMs = message.timestampMs
        if (queuedMs != null && deliveredMs != null) {
            val floor = if (queuedMs < Long.MIN_VALUE + QUEUED_CLOCK_SKEW_MS) Long.MIN_VALUE else queuedMs - QUEUED_CLOCK_SKEW_MS
            if (deliveredMs < floor) return false
        } else if (!trailingUser) {
            return false
        }
        return promptTextMatchesDelivered(text, message.text)
    }

    private fun queuedAtMs(queueId: String): Long? {
        if (!queueId.startsWith("q-")) return null
        val id = queueId.substring(2)
        val dash = id.indexOf('-')
        if (dash < 0 || id.substring(dash + 1).toULongOrNull() == null) return null
        return id.substring(0, dash).toLongOrNull()
    }

    private fun stripReplyQuote(text: String): String {
        var rest = text
        var quoted = false
        while (rest.startsWith('>')) {
            quoted = true
            val newline = rest.indexOf('\n')
            rest = if (newline < 0) "" else rest.substring(newline + 1)
        }
        val body = rest.trimStart(' ', '\t', '\r')
        if (!quoted || !body.startsWith('\n')) return text
        val reply = body.substring(1)
        return if (reply.isBlank()) text else reply
    }

    private const val CROSS_MENTION_NOTE = "\n\n(Valentin wrote this to you. It also mentions "
    private const val QUEUED_CLOCK_SKEW_MS = 5_000L

    fun replyBoundary(message: ChatHistoryMessage): Boolean = LegacyMessageIdentity.replyBoundary(message)

    fun reply(message: ChatHistoryMessage, block: HostBlock, owner: ChatHistoryMessage?): Boolean =
        LegacyMessageIdentity.reply(message, block, owner)
}

internal val ChatHistoryMessage.identityText: MessageText get() = MessageText(text)

internal val MessageProtocol.Row.identityText: MessageText get() = MessageText(text)

internal val MessageJournal.Entry.identityText: MessageText get() = MessageText(text.orEmpty())

internal val PendingPrompts.Entry.identityText: MessageText get() = MessageText(text)
