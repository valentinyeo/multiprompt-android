package dev.multiprompt.companion.reader

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

data class UploadedRemoteFile(
    val rawPath: String,
    val sessionDir: String,
    val fileName: String,
    val isImage: Boolean,
)

data class TextFilePreview(
    val text: String,
    val truncated: Boolean,
    val totalBytes: Long,
)

sealed interface ChatGalleryItem {
    val key: String
    val title: String

    data class Image(
        override val key: String,
        val url: String? = null,
        val localPath: String? = null,
        val remoteFile: UploadedRemoteFile? = null,
        val alt: String = "",
    ) : ChatGalleryItem {
        override val title: String
            get() = alt.ifBlank {
                remoteFile?.fileName ?: localPath?.substringAfterLast('/') ?: url?.substringAfterLast('/') ?: "Image"
            }
    }

    data class UploadedFile(
        override val key: String,
        val file: UploadedRemoteFile,
    ) : ChatGalleryItem {
        override val title: String get() = file.fileName
    }
}

object ChatUploadedFiles {
    const val MAX_DOWNLOAD_BYTES: Int = 25 * 1024 * 1024
    const val MAX_TEXT_PREVIEW_BYTES: Int = 512 * 1024
    const val MAX_TEXT_PREVIEW_LINES: Int = 400
    const val MAX_TEXT_PREVIEW_DISPLAY_BYTES: Int = 48 * 1024

    private const val MAX_DOWNLOAD_FILENAME_LENGTH: Int = 120
    private val FORBIDDEN_FILENAME_CHARS = setOf('/', '\\', '<', '>', ':', '"', '|', '?', '*')
    private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif", "ico")
    private val WRAPPERS = setOf('<', '>', '(', ')', '[', ']', '"', '\'')
    private val TRAILING_SEPARATORS = setOf(',', ';', ':')

    fun isSafeUploadSegment(segment: String): Boolean =
        segment.length in 1..128 && !segment.startsWith(".") && !segment.contains("..") &&
            segment.all {
                it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-'
            }

    fun isSupportedImageExtension(fileName: String): Boolean {
        val dot = fileName.lastIndexOf('.')
        if (dot < 0) return false
        return fileName.substring(dot + 1).lowercase(Locale.US) in IMAGE_EXTENSIONS
    }

    fun parseUploadedRemoteFile(rawPath: String): UploadedRemoteFile? {
        val rest = when {
            rawPath.startsWith("~/.multibot/uploads/") -> rawPath.removePrefix("~/.multibot/uploads/")
            rawPath.startsWith("/root/.multibot/uploads/") -> rawPath.removePrefix("/root/.multibot/uploads/")
            rawPath.startsWith("/home/") || rawPath.startsWith("/Users/") -> {
                val afterPrefix = if (rawPath.startsWith("/home/")) {
                    rawPath.removePrefix("/home/")
                } else {
                    rawPath.removePrefix("/Users/")
                }
                val marker = "/.multibot/uploads/"
                val split = afterPrefix.indexOf(marker)
                if (split < 0) return null
                val user = afterPrefix.substring(0, split)
                if (!isSafeUserSegment(user)) return null
                afterPrefix.substring(split + marker.length)
            }
            else -> return null
        }
        val slash = rest.indexOf('/')
        if (slash < 0) return null
        val sessionDir = rest.substring(0, slash)
        val fileName = rest.substring(slash + 1)
        if (!isSafeUploadSegment(sessionDir) || !isSafeUploadSegment(fileName)) return null
        return UploadedRemoteFile(rawPath, sessionDir, fileName, isSupportedImageExtension(fileName))
    }

    fun canonicalUploadKey(rawPath: String): String? =
        parseUploadedRemoteFile(rawPath)?.let { canonicalUploadKey(it) }

    fun canonicalUploadKey(file: UploadedRemoteFile): String = "${file.sessionDir}/${file.fileName}"

    fun galleryIdentity(item: ChatGalleryItem): String = when (item) {
        is ChatGalleryItem.UploadedFile -> canonicalUploadKey(item.file)
        is ChatGalleryItem.Image -> item.remoteFile?.let { canonicalUploadKey(it) }
            ?: item.localPath?.takeIf { item.url == null }?.let { canonicalUploadKey(it) }
            ?: item.key
    }

    fun isCoveredByUploadedFiles(block: MultibotMessageBlock.Image, uploadedFiles: List<UploadedRemoteFile>): Boolean {
        if (webImageUrl(block) != null) return false
        val path = block.localPath?.takeIf { it.isNotBlank() } ?: return false
        val uploadKey = canonicalUploadKey(path)
        return uploadedFiles.any { it.rawPath == path || canonicalUploadKey(it) == uploadKey }
    }

    fun withoutUploadedImages(message: MultibotMessage, uploadedFiles: List<UploadedRemoteFile>): MultibotMessage {
        val blocks = message.blocks.filterNot { it is MultibotMessageBlock.Image && isCoveredByUploadedFiles(it, uploadedFiles) }
        return if (blocks.size == message.blocks.size) message else message.copy(blocks = blocks)
    }

    fun extractUploadedFilePaths(text: String): List<UploadedRemoteFile> =
        text.split(Regex("\\s+"))
            .map { token ->
                token.trim { it in WRAPPERS }.trimEnd { it in TRAILING_SEPARATORS }
            }
            .mapNotNull(::parseUploadedRemoteFile)
            .distinctBy { it.rawPath }

    fun messageUploadedFiles(message: ChatHistoryMessage): List<UploadedRemoteFile> {
        val textBlocks = message.multibot?.takeIf { it.blocks.isNotEmpty() }
            ?.blocks
            ?.filterIsInstance<MultibotMessageBlock.Text>()
            ?.map { it.text }
        val texts = textBlocks ?: listOf(message.text)
        return texts.flatMap(::extractUploadedFilePaths).distinctBy { it.rawPath }
    }

    fun stripRenderedAttachmentTokens(text: String, tokens: Collection<String>): String {
        val ordered = tokens.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
        if (ordered.isEmpty() || text.isEmpty()) return text
        var anyRemoved = false
        val kept = mutableListOf<String>()
        for (rawLine in text.split('\n')) {
            var line = rawLine
            var removedOnLine = false
            for (token in ordered) {
                while (true) {
                    val span = findRemovableTokenSpan(line, token) ?: break
                    line = line.removeRange(span.first, span.second)
                    removedOnLine = true
                    anyRemoved = true
                }
            }
            if (removedOnLine) {
                val collapsed = collapseSpacesOnEditedLine(line)
                if (collapsed.isNotEmpty()) kept += collapsed
            } else {
                kept += line
            }
        }
        if (!anyRemoved) return text
        val first = kept.indexOfFirst { it.trim().isNotEmpty() }
        val last = kept.indexOfLast { it.trim().isNotEmpty() }
        if (first < 0 || last < 0) return ""
        return kept.subList(first, last + 1).joinToString("\n")
    }

    fun fileExtensionBadge(fileName: String): String {
        val base = fileName.substringAfterLast('/')
        val dot = base.lastIndexOf('.')
        if (dot < 0) return "FILE"
        val extension = base.substring(dot + 1)
        if (extension.length !in 1..4) return "FILE"
        if (!extension.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' }) return "FILE"
        return extension.uppercase(Locale.US)
    }

    fun formatFileSize(bytes: Long): String = when {
        bytes >= 1_000_000 -> "%.1f MB".format(Locale.US, bytes / 1_000_000.0)
        bytes >= 1_000 -> "%.1f KB".format(Locale.US, bytes / 1_000.0)
        else -> "$bytes B"
    }

    fun buildTextPreview(fileName: String, bytes: ByteArray): TextFilePreview? {
        if (isSupportedImageExtension(fileName) || bytes.size > MAX_TEXT_PREVIEW_BYTES) return null
        if (bytes.any { it.toInt() == 0 }) return null
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        val controlChars = text.count { ch ->
            ch.isISOControl() && ch != '\t' && ch != '\n' && ch != '\r' && ch != '\u000C'
        }
        if (controlChars * 100 > text.length * 2) return null

        val rawLines = text.split('\n')
        val lines = if (rawLines.size > 1 && rawLines.last().isEmpty() && text.endsWith('\n')) {
            rawLines.dropLast(1)
        } else {
            rawLines
        }
        var truncated = lines.size > MAX_TEXT_PREVIEW_LINES
        val output = StringBuilder()
        var used = 0
        val count = minOf(lines.size, MAX_TEXT_PREVIEW_LINES)
        for (index in 0 until count) {
            val line = lines[index]
            val separatorBytes = if (index > 0) 1 else 0
            val lineBytes = line.toByteArray(Charsets.UTF_8).size
            if (used + separatorBytes + lineBytes > MAX_TEXT_PREVIEW_DISPLAY_BYTES) {
                truncated = true
                val remaining = MAX_TEXT_PREVIEW_DISPLAY_BYTES - used - separatorBytes
                if (index > 0 && remaining > 0) {
                    output.append('\n')
                    used += 1
                }
                if (remaining > 0) {
                    val available = MAX_TEXT_PREVIEW_DISPLAY_BYTES - used
                    output.append(utf8Prefix(line, available))
                }
                break
            }
            if (index > 0) {
                output.append('\n')
                used += 1
            }
            output.append(line)
            used += lineBytes
        }
        return TextFilePreview(output.toString(), truncated, bytes.size.toLong())
    }

    fun collectChatGalleryItems(
        messages: List<ChatHistoryMessage>,
        inlineUrls: (ChatHistoryMessage) -> List<String> = { emptyList() },
    ): List<ChatGalleryItem> {
        val keys = LinkedHashSet<String>()
        val items = mutableListOf<ChatGalleryItem>()
        fun add(item: ChatGalleryItem) {
            if (keys.add(galleryIdentity(item))) items += item
        }
        for (message in messages) {
            for (file in messageUploadedFiles(message)) {
                if (file.isImage) {
                    add(ChatGalleryItem.Image(key = file.rawPath, remoteFile = file, alt = file.fileName))
                } else {
                    add(ChatGalleryItem.UploadedFile(key = file.rawPath, file = file))
                }
            }
            for (block in message.multibot?.blocks.orEmpty()) {
                if (block !is MultibotMessageBlock.Image) continue
                val key = block.url?.takeIf { it.isNotBlank() } ?: block.localPath?.takeIf { it.isNotBlank() } ?: continue
                add(
                    ChatGalleryItem.Image(
                        key = key,
                        url = webImageUrl(block),
                        localPath = block.localPath?.takeIf { it.isNotBlank() },
                        alt = block.alt,
                    ),
                )
            }
            for (url in inlineUrls(message)) {
                if (!url.startsWith("https://") && !url.startsWith("http://")) continue
                val path = url.substringBefore('?').substringBefore('#')
                if (!isSupportedImageExtension(path)) continue
                add(ChatGalleryItem.Image(key = url, url = url))
            }
        }
        return items
    }

    fun sanitizeDownloadFilename(raw: String, fallback: String): String {
        val cleaned = buildString(raw.length) {
            for (ch in raw.trim()) {
                append(if (ch.isISOControl() || ch in FORBIDDEN_FILENAME_CHARS) '_' else ch)
            }
        }.trim { it == '.' || it.isWhitespace() }
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return fallback
        if (cleaned.length <= MAX_DOWNLOAD_FILENAME_LENGTH) return cleaned
        val dot = cleaned.lastIndexOf('.')
        if (dot > 0) {
            val extension = cleaned.substring(dot + 1)
            if (extension.length in 1..16) {
                val maxStem = MAX_DOWNLOAD_FILENAME_LENGTH - extension.length - 1
                if (maxStem > 0) {
                    val stem = cleaned.substring(0, dot).take(maxStem).trim { it == '.' || it.isWhitespace() }
                    if (stem.isNotEmpty()) return "$stem.$extension"
                }
            }
        }
        val truncated = cleaned.take(MAX_DOWNLOAD_FILENAME_LENGTH).trim { it == '.' || it.isWhitespace() }
        return truncated.ifEmpty { fallback }
    }

    fun suggestedDownloadFilename(item: ChatGalleryItem): String = when (item) {
        is ChatGalleryItem.UploadedFile -> sanitizeDownloadFilename(item.file.fileName.substringAfterLast('/'), "attachment")
        is ChatGalleryItem.Image -> {
            val extension = item.localPath?.let { path ->
                val dot = path.lastIndexOf('.')
                if (dot < 0) null else path.substring(dot + 1)
                    .takeIf { it.length in 1..10 && it.all { ch -> ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' } }
                    ?.lowercase(Locale.US)
            } ?: "png"
            val fallback = "image.$extension"
            val candidate = item.remoteFile?.fileName?.trim()?.takeIf { it.isNotEmpty() }
                ?: item.url?.substringBefore('#')?.substringBefore('?')?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
                ?: item.alt.trim()
                    .takeIf { it.isNotEmpty() && isSupportedImageExtension(it) }
                    ?.substringAfterLast('/')
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            candidate?.let { sanitizeDownloadFilename(it, fallback) } ?: fallback
        }
    }

    fun buildDownloadCommand(
        sessionDir: String,
        fileName: String,
        maxBytes: Int = MAX_DOWNLOAD_BYTES,
    ): String {
        require(isSafeUploadSegment(sessionDir)) { "Invalid upload session directory" }
        require(isSafeUploadSegment(fileName)) { "Invalid upload file name" }
        require(maxBytes in 1..MAX_DOWNLOAD_BYTES) { "Invalid download size limit" }
        return "sh -c 'set -ef; f=\$HOME/.multibot/uploads/$sessionDir/$fileName; [ -f \$f ] || exit 2; s=\$(wc -c < \$f); [ \$s -le $maxBytes ] || exit 3; cat \$f'"
    }

    private fun webImageUrl(block: MultibotMessageBlock.Image): String? =
        block.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    private fun isSafeUserSegment(user: String): Boolean =
        user.isNotEmpty() && !user.startsWith('.') && !user.contains("..") &&
            user.none { it == '/' || it == '\\' || it.isWhitespace() || it.isISOControl() }

    private fun matchingClosingWrapper(open: Char): Char? = when (open) {
        '<' -> '>'
        '(' -> ')'
        '[' -> ']'
        '"' -> '"'
        '\'' -> '\''
        else -> null
    }

    private fun isOuterDelimiter(ch: Char): Boolean =
        ch.isWhitespace() || ch in WRAPPERS

    private fun findRemovableTokenSpan(line: String, token: String): Pair<Int, Int>? {
        var searchFrom = 0
        while (searchFrom <= line.length) {
            val pos = line.indexOf(token, searchFrom)
            if (pos < 0) return null
            val end = pos + token.length
            val prev = if (pos > 0) line[pos - 1] else null
            val next = if (end < line.length) line[end] else null

            if (prev != null && next != null && matchingClosingWrapper(prev) == next) {
                val openPos = pos - 1
                val closeEnd = end + 1
                val outerLeftOk = openPos == 0 || line[openPos - 1].isWhitespace()
                val outerRightOk = closeEnd == line.length ||
                    line[closeEnd].let { it.isWhitespace() || it == ',' || it == ';' || it == ':' }
                if (outerLeftOk && outerRightOk) return openPos to closeEnd
            }

            val leftOk = prev == null || isOuterDelimiter(prev)
            val rightOk = next == null || isOuterDelimiter(next) || next == ',' || next == ';' || next == ':'
            val insideMarkdownLink = prev == '(' && pos >= 2 && line.substring(0, pos - 1).endsWith("]")
            if (leftOk && rightOk && !insideMarkdownLink) return pos to end

            searchFrom = pos + 1
        }
        return null
    }

    private fun collapseSpacesOnEditedLine(line: String): String {
        val out = StringBuilder()
        var previousSpace = false
        for (ch in line.trim()) {
            if (ch == ' ') {
                if (!previousSpace) {
                    out.append(ch)
                    previousSpace = true
                }
            } else {
                out.append(ch)
                previousSpace = false
            }
        }
        return out.toString()
    }

    private fun utf8Prefix(text: String, maxBytes: Int): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        var end = maxBytes.coerceAtLeast(0)
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end -= 1
        return String(bytes, 0, end, Charsets.UTF_8)
    }
}
