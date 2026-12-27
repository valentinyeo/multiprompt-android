package dev.multiprompt.companion.voicecall

import android.graphics.BitmapFactory
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.ChatGalleryItem
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.ChatUploadedFiles
import dev.multiprompt.companion.reader.MultibotVoiceTurnImage
import dev.multiprompt.companion.ui.MarkdownParser
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class VoiceImageCandidate(val label: String, val image: ChatGalleryItem.Image)

class VoiceComposerImages {
    private val bySession = ConcurrentHashMap<String, List<String>>()

    fun update(session: TmuxSession, paths: List<String>) {
        val key = SessionReadStore.key(session.hostId, session.multibotSessionId)
        if (paths.isEmpty()) bySession.remove(key) else bySession[key] = paths
    }

    fun pending(session: TmuxSession): List<String> =
        bySession[SessionReadStore.key(session.hostId, session.multibotSessionId)].orEmpty()
}

object VoiceCallImages {
    const val MAX_IMAGES = 2
    const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    const val MAX_TOTAL_BYTES = 3 * 1024 * 1024
    const val MAX_SIDE_PX = 8_000
    const val LOAD_BUDGET_MS = 4_000L
    const val COMPOSER_LABEL = "screenshot pasted in composer"
    const val USER_LABEL = "screenshot from a recent user message"
    const val ASSISTANT_LABEL = "screenshot from a recent assistant message"

    private const val RECENT_MESSAGES = 6
    private val SENDABLE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp")
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followSslRedirects(false)
            .callTimeout(LOAD_BUDGET_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    fun candidates(composerPaths: List<String>, messages: List<ChatHistoryMessage>): List<VoiceImageCandidate> {
        val staged = composerPaths.asReversed()
            .mapNotNull(ChatUploadedFiles::parseUploadedRemoteFile)
            .filter { it.isImage }
            .map { file ->
                VoiceImageCandidate(
                    COMPOSER_LABEL,
                    ChatGalleryItem.Image(key = file.rawPath, remoteFile = file, alt = file.fileName),
                )
            }
        val shown = messages.asReversed().asSequence()
            .mapNotNull { message ->
                val label = when (message.role.trim().lowercase(Locale.US)) {
                    "user" -> USER_LABEL
                    "assistant" -> ASSISTANT_LABEL
                    else -> return@mapNotNull null
                }
                val images = messageImages(message)
                if (message.text.isBlank() && images.isEmpty()) null else images.map { VoiceImageCandidate(label, it) }
            }
            .take(RECENT_MESSAGES)
            .toList()
            .flatten()
        return (staged + shown)
            .filter { isSendable(it.image) }
            .distinctBy { ChatUploadedFiles.galleryIdentity(it.image) }
            .take(MAX_IMAGES)
    }

    suspend fun load(
        candidates: List<VoiceImageCandidate>,
        budgetMs: Long = LOAD_BUDGET_MS,
        longestSidePx: (File) -> Int = ::decodeLongestSide,
        resolve: suspend (ChatGalleryItem.Image) -> File?,
    ): List<MultibotVoiceTurnImage> = coroutineScope {
        val loads = candidates.map { candidate ->
            async {
                withTimeoutOrNull(budgetMs) {
                    try {
                        resolve(candidate.image)?.let { read(it, candidate.label, longestSidePx) }
                    } catch (_: Exception) {
                        currentCoroutineContext().ensureActive()
                        null
                    }
                }
            }
        }
        fit(loads.awaitAll().filterNotNull())
    }

    suspend fun download(url: String, directory: File): File? {
        if (!isAllowedUrl(url)) return null
        return runInterruptible(Dispatchers.IO) {
            val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
                .joinToString("") { "%02x".format(it) }
            val cached = File(directory, name)
            if (cached.isFile) return@runInterruptible cached
            val bytes = client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.isSuccessful) response.peekBody(MAX_IMAGE_BYTES + 1L).bytes() else null
            }
            if (bytes == null || bytes.size > MAX_IMAGE_BYTES || mediaType(bytes) == null) return@runInterruptible null
            directory.mkdirs()
            val temporary = File.createTempFile("image-", ".tmp", directory)
            try {
                temporary.writeBytes(bytes)
                check(temporary.renameTo(cached))
            } finally {
                temporary.delete()
            }
            cached
        }
    }

    fun encode(bytes: ByteArray, label: String?): MultibotVoiceTurnImage? {
        if (bytes.size > MAX_IMAGE_BYTES) return null
        val mediaType = mediaType(bytes) ?: return null
        return MultibotVoiceTurnImage(mediaType, Base64.getEncoder().encodeToString(bytes), label)
    }

    fun mediaType(bytes: ByteArray): String? {
        fun matches(offset: Int, magic: String): Boolean =
            bytes.size >= offset + magic.length &&
                magic.indices.all { (bytes[offset + it].toInt() and 0xFF) == magic[it].code }
        return when {
            matches(0, "\u0089PNG\r\n\u001A\n") -> "image/png"
            matches(0, "\u00FF\u00D8\u00FF") -> "image/jpeg"
            matches(0, "GIF87a") || matches(0, "GIF89a") -> "image/gif"
            matches(0, "RIFF") && matches(8, "WEBP") -> "image/webp"
            else -> null
        }
    }

    fun fit(images: List<MultibotVoiceTurnImage>): List<MultibotVoiceTurnImage> {
        var total = 0
        return images.filter { image ->
            val size = image.dataBase64.length / 4 * 3
            val fits = total + size <= MAX_TOTAL_BYTES
            if (fits) total += size
            fits
        }
    }

    private suspend fun read(file: File, label: String, longestSidePx: (File) -> Int): MultibotVoiceTurnImage? =
        withContext(Dispatchers.IO) {
            if (file.length() > MAX_IMAGE_BYTES || longestSidePx(file) > MAX_SIDE_PX) null
            else encode(file.readBytes(), label)
        }

    private fun decodeLongestSide(file: File): Int {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        return maxOf(bounds.outWidth, bounds.outHeight)
    }

    private fun messageImages(message: ChatHistoryMessage): List<ChatGalleryItem.Image> =
        ChatUploadedFiles.collectChatGalleryItems(listOf(message)) { shown ->
            MarkdownParser.parseInline(shown.text).filterNot { it.code }.mapNotNull { it.url }
        }
            .filterIsInstance<ChatGalleryItem.Image>()
            .sortedBy { it.remoteFile != null }

    private fun isSendable(image: ChatGalleryItem.Image): Boolean {
        val url = image.url
        if (image.remoteFile == null && image.localPath == null && (url == null || !isAllowedUrl(url))) return false
        val name = image.remoteFile?.fileName ?: image.localPath ?: url.orEmpty().substringBefore('?').substringBefore('#')
        return !ChatUploadedFiles.isSupportedImageExtension(name) ||
            name.substringAfterLast('.').lowercase(Locale.US) in SENDABLE_EXTENSIONS
    }

    private fun isAllowedUrl(value: String): Boolean {
        val url = value.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.username.isEmpty() && url.password.isEmpty()
    }
}
