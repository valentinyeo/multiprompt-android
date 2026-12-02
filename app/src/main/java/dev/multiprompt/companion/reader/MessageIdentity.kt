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
        val joined = buildString {
            var word = false
            body.forEach { char ->
                if (char.isWhitespace()) {
                    if (word) append(' ')
                    word = false
                } else {
                    append(char)
                    word = true
                }
            }
            if (word) append(' ')
        }
        val cap = joined.offsetByCodePoints(0, minOf(QUEUED_KEY_MAX_CODE_POINTS, joined.codePointCount(0, joined.length)))
        var key = joined.substring(0, cap).trimEnd().trimEnd('…')
        while (key.endsWith("...")) key = key.removeSuffix("...")
        return key.trimEnd()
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
        val queued = normalizeQueuedMatchKey(text)
        val delivered = normalizeQueuedMatchKey(message.text)
        if (queued.isEmpty()) return false
        val truncated = text.trimEnd().let { it.endsWith("…") || it.endsWith("...") }
        return queued == delivered || (truncated && delivered.startsWith(queued))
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

    private const val QUEUED_KEY_MAX_CODE_POINTS = 159
    private const val QUEUED_CLOCK_SKEW_MS = 5_000L

    fun replyBoundary(message: ChatHistoryMessage): Boolean = LegacyMessageIdentity.replyBoundary(message)

    fun reply(message: ChatHistoryMessage, block: HostBlock, owner: ChatHistoryMessage?): Boolean =
        LegacyMessageIdentity.reply(message, block, owner)
}

internal val ChatHistoryMessage.identityText: MessageText get() = MessageText(text)

internal val MessageProtocol.Row.identityText: MessageText get() = MessageText(text)

internal val MessageJournal.Entry.identityText: MessageText get() = MessageText(text.orEmpty())

internal val PendingPrompts.Entry.identityText: MessageText get() = MessageText(text)
