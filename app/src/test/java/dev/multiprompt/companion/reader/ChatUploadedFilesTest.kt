package dev.multiprompt.companion.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatUploadedFilesTest {
    private val shotPath = "/home/valentin/.multibot/uploads/sess-1/shot.png"
    private val pdfPath = "/home/valentin/.multibot/uploads/sess-1/Invoice-CZY2KIUO-0006.pdf"
    private val tildePath = "~/.multibot/uploads/sess-1/screenshot.png"
    private val macPath = "/Users/alice/.multibot/uploads/sess-2/report.csv"
    private val rootPath = "/root/.multibot/uploads/sess-3/config.json"
    private val txtPath = "~/.multibot/uploads/sess-1/notes.txt"
    private val jpgPath = "/Users/alice/.multibot/uploads/sess-2/photo.JPG"

    private fun message(key: String, text: String, multibot: MultibotMessage? = null) = ChatHistoryMessage(
        key = key,
        role = "user",
        text = text,
        timestamp = "",
        offset = 0,
        end = 0,
        multibot = multibot,
    )

    @Test
    fun safeUploadSegmentsAllowOnlyBoundedAsciiNames() {
        assertTrue(ChatUploadedFiles.isSafeUploadSegment("sess-1"))
        assertTrue(ChatUploadedFiles.isSafeUploadSegment("report_2.csv"))
        assertTrue(ChatUploadedFiles.isSafeUploadSegment("A.B_C-9"))
        assertTrue(ChatUploadedFiles.isSafeUploadSegment("a".repeat(128)))

        assertFalse(ChatUploadedFiles.isSafeUploadSegment(""))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a".repeat(129)))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment(".hidden"))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a..b"))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a/b"))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a b"))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a;b"))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a\$b"))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a'b"))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a\"b"))
        assertFalse(ChatUploadedFiles.isSafeUploadSegment("a\\b"))
    }

    @Test
    fun parseUploadedRemoteFileReadsAllSupportedRootsAndImageExtensions() {
        val pdf = ChatUploadedFiles.parseUploadedRemoteFile(pdfPath)!!
        assertEquals(pdfPath, pdf.rawPath)
        assertEquals("sess-1", pdf.sessionDir)
        assertEquals("Invoice-CZY2KIUO-0006.pdf", pdf.fileName)
        assertFalse(pdf.isImage)

        val tilde = ChatUploadedFiles.parseUploadedRemoteFile(tildePath)!!
        assertEquals("sess-1", tilde.sessionDir)
        assertEquals("screenshot.png", tilde.fileName)
        assertTrue(tilde.isImage)

        val mac = ChatUploadedFiles.parseUploadedRemoteFile(macPath)!!
        assertEquals("sess-2", mac.sessionDir)
        assertEquals("report.csv", mac.fileName)
        assertFalse(mac.isImage)

        val root = ChatUploadedFiles.parseUploadedRemoteFile(rootPath)!!
        assertEquals("sess-3", root.sessionDir)
        assertEquals("config.json", root.fileName)
        assertFalse(root.isImage)

        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.PNG")!!.isImage)
        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.jpeg")!!.isImage)
        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.gif")!!.isImage)
        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.webp")!!.isImage)
        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.bmp")!!.isImage)
        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.HEIC")!!.isImage)
        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.heif")!!.isImage)
        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.avif")!!.isImage)
        assertTrue(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.ico")!!.isImage)
        assertFalse(ChatUploadedFiles.parseUploadedRemoteFile("/Users/a/.multibot/uploads/s/p.svg")!!.isImage)
    }

    @Test
    fun parseUploadedRemoteFileRejectsTraversalNestedPathsAndForeignPaths() {
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/valentin/.multibot/uploads/../.ssh/id_rsa"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/valentin/.multibot/uploads/s1/../../etc/passwd"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/etc/passwd"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/a/b/.multibot/uploads/s1/bad.txt"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/valentin/.multibot/uploads/only-session"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/valentin/.multibot/uploads/s1/nested/file.txt"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/valentin/.multibot/uploads/s1/.hidden.txt"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/valentin/.multibot/uploads/s1/bad name.txt"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/valentin/.multiprompt/uploads/s1/file.txt"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/home/.valentin/.multibot/uploads/s1/file.txt"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("/root/.multibot/uploads/s1/a/b.txt"))
        assertNull(ChatUploadedFiles.parseUploadedRemoteFile("~/.multibot/uploads/no-separator"))
    }

    @Test
    fun extractUploadedFilePathsTrimsWrappersPunctuationAndDeduplicates() {
        val text = "Please check $pdfPath, <$tildePath> ($macPath) \"$rootPath\" '$pdfPath' " +
            "$pdfPath: $tildePath; /etc/passwd /home/valentin/.multibot/uploads/../.ssh/id_rsa"
        val found = ChatUploadedFiles.extractUploadedFilePaths(text)
        assertEquals(listOf(pdfPath, tildePath, macPath, rootPath), found.map { it.rawPath })
        assertEquals(listOf(false, true, false, false), found.map { it.isImage })
        assertEquals(emptyList<UploadedRemoteFile>(), ChatUploadedFiles.extractUploadedFilePaths("no paths here"))
    }

    @Test
    fun stripRenderedAttachmentTokensMatchesLineAndWrapperRules() {
        assertEquals("", ChatUploadedFiles.stripRenderedAttachmentTokens(pdfPath, listOf(pdfPath)))
        assertEquals(
            "Please check for totals",
            ChatUploadedFiles.stripRenderedAttachmentTokens("Please check $pdfPath for totals", listOf(pdfPath)),
        )
        assertEquals(
            "See now",
            ChatUploadedFiles.stripRenderedAttachmentTokens("See <$pdfPath> now", listOf(pdfPath)),
        )
        assertEquals(
            "See now",
            ChatUploadedFiles.stripRenderedAttachmentTokens("See ($pdfPath) now", listOf(pdfPath)),
        )
        assertEquals(
            "See now",
            ChatUploadedFiles.stripRenderedAttachmentTokens("See [$pdfPath] now", listOf(pdfPath)),
        )
        assertEquals(
            "See now",
            ChatUploadedFiles.stripRenderedAttachmentTokens("See \"$pdfPath\" now", listOf(pdfPath)),
        )
        assertEquals(
            "See now",
            ChatUploadedFiles.stripRenderedAttachmentTokens("See '$pdfPath' now", listOf(pdfPath)),
        )
        assertEquals(
            "Look at this",
            ChatUploadedFiles.stripRenderedAttachmentTokens("Look at this\n$shotPath\n$pdfPath", listOf(shotPath, pdfPath)),
        )
        assertEquals(
            "Keep paragraph 1\n\nKeep paragraph 2",
            ChatUploadedFiles.stripRenderedAttachmentTokens("$pdfPath\n\nKeep paragraph 1\n\nKeep paragraph 2", listOf(pdfPath)),
        )
        assertEquals(
            "See [report]($pdfPath) now",
            ChatUploadedFiles.stripRenderedAttachmentTokens("See [report]($pdfPath) now", listOf(pdfPath)),
        )
        assertEquals(
            "See /etc/hosts today",
            ChatUploadedFiles.stripRenderedAttachmentTokens("See /etc/hosts today", listOf(pdfPath)),
        )
        assertEquals(
            "and",
            ChatUploadedFiles.stripRenderedAttachmentTokens("$pdfPath and $shotPath", listOf(shotPath, pdfPath)),
        )
    }

    @Test
    fun extensionBadgeAndSizeLabels() {
        assertEquals("PDF", ChatUploadedFiles.fileExtensionBadge("Invoice-CZY2KIUO-0006.pdf"))
        assertEquals("JSON", ChatUploadedFiles.fileExtensionBadge("data.json"))
        assertEquals("TXT", ChatUploadedFiles.fileExtensionBadge("/tmp/notes.txt"))
        assertEquals("JPEG", ChatUploadedFiles.fileExtensionBadge("photo.jpeg"))
        assertEquals("FILE", ChatUploadedFiles.fileExtensionBadge("README"))
        assertEquals("FILE", ChatUploadedFiles.fileExtensionBadge("file.verylong"))
        assertEquals("FILE", ChatUploadedFiles.fileExtensionBadge("file.t-x"))
        assertEquals("FILE", ChatUploadedFiles.fileExtensionBadge("file."))

        assertEquals("0 B", ChatUploadedFiles.formatFileSize(0))
        assertEquals("512 B", ChatUploadedFiles.formatFileSize(512))
        assertEquals("999 B", ChatUploadedFiles.formatFileSize(999))
        assertEquals("1.0 KB", ChatUploadedFiles.formatFileSize(1_000))
        assertEquals("240.0 KB", ChatUploadedFiles.formatFileSize(240_000))
        assertEquals("1.4 MB", ChatUploadedFiles.formatFileSize(1_400_000))
        assertEquals("25.0 MB", ChatUploadedFiles.formatFileSize(25_000_000))
    }

    @Test
    fun sanitizeDownloadFilenameCleansForbiddenCharactersAndTrimsEdges() {
        assertEquals("report.pdf", ChatUploadedFiles.sanitizeDownloadFilename("  report.pdf  ", "attachment"))
        assertEquals("a_b_c_d_e_f_g_h_i_j", ChatUploadedFiles.sanitizeDownloadFilename("a/b\\c<d>e:f\"g|h?i*j", "attachment"))
        assertEquals("a_b", ChatUploadedFiles.sanitizeDownloadFilename("a\nb", "attachment"))
        assertEquals("notes.txt", ChatUploadedFiles.sanitizeDownloadFilename("...  notes.txt  .", "attachment"))
        assertEquals("attachment", ChatUploadedFiles.sanitizeDownloadFilename("   ", "attachment"))
        assertEquals("attachment", ChatUploadedFiles.sanitizeDownloadFilename("..", "attachment"))
        assertEquals("attachment", ChatUploadedFiles.sanitizeDownloadFilename(" . ", "attachment"))
        val longNamed = ChatUploadedFiles.sanitizeDownloadFilename("a".repeat(130) + ".png", "attachment")
        assertEquals("a".repeat(116) + ".png", longNamed)
        assertEquals(120, longNamed.length)
        assertEquals("b".repeat(120), ChatUploadedFiles.sanitizeDownloadFilename("b".repeat(140), "attachment"))
        assertEquals("a".repeat(120), ChatUploadedFiles.sanitizeDownloadFilename("a".repeat(120) + "." + "e".repeat(17), "attachment"))
    }

    @Test
    fun suggestedDownloadFilenameUsesItemSourcesAndFallbackExtensions() {
        val shot = ChatUploadedFiles.parseUploadedRemoteFile(shotPath)!!
        val pdf = ChatUploadedFiles.parseUploadedRemoteFile(pdfPath)!!
        assertEquals(
            "shot.png",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = shotPath, remoteFile = shot, alt = shot.fileName)),
        )
        assertEquals(
            "Invoice-CZY2KIUO-0006.pdf",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.UploadedFile(key = pdfPath, file = pdf)),
        )
        assertEquals(
            "photo.jpg",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = "k", url = "https://example.com/path/photo.jpg?raw=1#frag")),
        )
        assertEquals(
            "my_photo.jpg",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = "k", url = "https://example.com/my:photo.jpg?raw=1")),
        )
        assertEquals(
            "shot.png",
            ChatUploadedFiles.suggestedDownloadFilename(
                ChatGalleryItem.Image(key = "k", remoteFile = shot, url = "https://example.com/other.jpg", alt = "alt.gif"),
            ),
        )
        assertEquals(
            "holiday.webp",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = "k", alt = "holiday.webp", localPath = "/tmp/cache.png")),
        )
        assertEquals(
            "image.webp",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = "k", localPath = "/tmp/cache.WEBP")),
        )
        assertEquals(
            "image.jpeg",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = "k", localPath = "/tmp/photo.jpeg", alt = "Custom")),
        )
        assertEquals("image.png", ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = "k", alt = "Custom")))
        assertEquals(
            "image.png",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = "k", localPath = "/tmp/archive.verylongext")),
        )
        assertEquals(
            "image.png",
            ChatUploadedFiles.suggestedDownloadFilename(ChatGalleryItem.Image(key = "k", url = "https://example.com/")),
        )
    }

    @Test
    fun textPreviewAcceptsUtf8AndTruncatesLinesAndBytes() {
        val plainBytes = "hello\nworld".toByteArray()
        assertEquals(
            TextFilePreview("hello\nworld", false, plainBytes.size.toLong()),
            ChatUploadedFiles.buildTextPreview("notes.txt", plainBytes),
        )
        assertEquals(
            TextFilePreview("{\"ok\": true}", false, 12),
            ChatUploadedFiles.buildTextPreview("data.json", "{\"ok\": true}".toByteArray()),
        )

        val manyLines = (0 until 450).joinToString("\n") { "line $it" }.toByteArray()
        val linePreview = ChatUploadedFiles.buildTextPreview("long.log", manyLines)!!
        assertTrue(linePreview.truncated)
        assertEquals(400, linePreview.text.split('\n').size)
        assertTrue(linePreview.text.contains("line 0"))
        assertTrue(linePreview.text.contains("line 399"))
        assertFalse(linePreview.text.contains("line 400"))
        assertEquals(manyLines.size.toLong(), linePreview.totalBytes)

        val longLine = "a".repeat(60_000).toByteArray()
        val bytePreview = ChatUploadedFiles.buildTextPreview("big.txt", longLine)!!
        assertTrue(bytePreview.truncated)
        assertEquals(ChatUploadedFiles.MAX_TEXT_PREVIEW_DISPLAY_BYTES, bytePreview.text.length)
        assertEquals(longLine.size.toLong(), bytePreview.totalBytes)
    }

    @Test
    fun textPreviewRejectsImagesOversizeBinaryAndInvalidUtf8() {
        assertNull(ChatUploadedFiles.buildTextPreview("shot.png", "hello".toByteArray()))
        assertNull(ChatUploadedFiles.buildTextPreview("notes.txt", "a".repeat(ChatUploadedFiles.MAX_TEXT_PREVIEW_BYTES + 1).toByteArray()))
        assertNull(ChatUploadedFiles.buildTextPreview("notes.txt", byteArrayOf(97, 0, 98)))
        assertNull(ChatUploadedFiles.buildTextPreview("notes.txt", byteArrayOf(0xC3.toByte(), 0x28)))
        assertNull(ChatUploadedFiles.buildTextPreview("notes.txt", byteArrayOf(1, 1, 1, 97)))
        assertEquals(
            TextFilePreview("tab\tform\u000Cok", false, "tab\tform\u000Cok".toByteArray().size.toLong()),
            ChatUploadedFiles.buildTextPreview("notes.txt", "tab\tform\u000Cok".toByteArray()),
        )
    }

    @Test
    fun galleryItemsCollectUploadedFilesBlocksAndInlineUrlsInOrder() {
        val remoteBlockUrl = "https://screencast2.com/kDMBW.png"
        val localOnly = "/tmp/cache.png"
        val inlineNew = "https://example.com/diagram.jpg?raw=1"
        val inlineWebp = "http://cdn.example.com/pic.webp"
        val nonImageUrl = "https://example.com/article"
        val first = message(
            "m1",
            "Check $shotPath, $pdfPath and $shotPath again",
        )
        val multibot = MultibotMessage(
            id = "mb2",
            role = "assistant",
            text = "Here $remoteBlockUrl and $inlineNew $inlineWebp $nonImageUrl",
            blocks = listOf(
                MultibotMessageBlock.Text("Saved $txtPath, $shotPath and $jpgPath"),
                MultibotMessageBlock.Image(url = remoteBlockUrl, localPath = null, alt = "Remote shot"),
                MultibotMessageBlock.Image(url = "", localPath = localOnly, alt = "Local shot"),
                MultibotMessageBlock.Image(url = null, localPath = null, alt = "Skipped"),
                MultibotMessageBlock.Image(url = "javascript:alert(1)", localPath = null, alt = "Unsafe"),
            ),
        )
        val second = message("m2", multibot.text, multibot)
        val items = ChatUploadedFiles.collectChatGalleryItems(listOf(first, second)) { msg ->
            msg.text.split(Regex("\\s+")).filter { it.startsWith("https://") || it.startsWith("http://") }
        }

        val shotFile = ChatUploadedFiles.parseUploadedRemoteFile(shotPath)!!
        val pdfFile = ChatUploadedFiles.parseUploadedRemoteFile(pdfPath)!!
        val txtFile = ChatUploadedFiles.parseUploadedRemoteFile(txtPath)!!
        val jpgFile = ChatUploadedFiles.parseUploadedRemoteFile(jpgPath)!!
        assertEquals(
            listOf(
                ChatGalleryItem.Image(key = shotPath, remoteFile = shotFile, alt = "shot.png"),
                ChatGalleryItem.UploadedFile(key = pdfPath, file = pdfFile),
                ChatGalleryItem.UploadedFile(key = txtPath, file = txtFile),
                ChatGalleryItem.Image(key = jpgPath, remoteFile = jpgFile, alt = "photo.JPG"),
                ChatGalleryItem.Image(key = remoteBlockUrl, url = remoteBlockUrl, alt = "Remote shot"),
                ChatGalleryItem.Image(key = localOnly, localPath = localOnly, alt = "Local shot"),
                ChatGalleryItem.Image(key = "javascript:alert(1)", alt = "Unsafe"),
                ChatGalleryItem.Image(key = inlineNew, url = inlineNew, alt = ""),
                ChatGalleryItem.Image(key = inlineWebp, url = inlineWebp, alt = ""),
            ),
            items,
        )
        assertEquals("shot.png", items[0].title)
        assertEquals("Invoice-CZY2KIUO-0006.pdf", items[1].title)
        assertEquals("photo.JPG", ChatGalleryItem.Image(key = "k", localPath = "/tmp/photo.JPG").title)
        assertEquals("pic.png", ChatGalleryItem.Image(key = "k", url = "https://example.com/pic.png").title)
        assertEquals("Custom", ChatGalleryItem.Image(key = "k", alt = "Custom").title)
        assertEquals("Image", ChatGalleryItem.Image(key = "k").title)
        assertEquals(emptyList<ChatGalleryItem>(), ChatUploadedFiles.collectChatGalleryItems(listOf(message("m3", "plain text"))))
    }

    @Test
    fun imageBlocksAreCoveredOnlyByTheSameUpload() {
        val uploads = ChatUploadedFiles.extractUploadedFilePaths(tildePath)
        val homePath = "/home/valentin/.multibot/uploads/sess-1/screenshot.png"
        fun covered(url: String?, localPath: String?) =
            ChatUploadedFiles.isCoveredByUploadedFiles(MultibotMessageBlock.Image(url, localPath, "alt"), uploads)

        assertTrue(covered(null, tildePath))
        assertTrue(covered(null, homePath))
        assertTrue(covered("", homePath))
        assertTrue(covered("file:///tmp/screenshot.png", homePath))
        assertFalse(covered("https://example.com/screenshot.png", homePath))
        assertFalse(covered(null, "/home/valentin/.multibot/uploads/sess-2/screenshot.png"))
        assertFalse(covered(null, shotPath))
        assertFalse(covered(null, "/tmp/screenshot.png"))
        assertFalse(covered(null, ""))
        assertFalse(covered(null, null))
    }

    @Test
    fun galleryItemsMergeHomeAndTildeSpellingsOfOneUpload() {
        val names = listOf("51012.jpg", "51014.jpg")
        val tildePaths = names.map { "~/.multibot/uploads/sess-1/$it" }
        val homePaths = names.map { "/home/valentin/.multibot/uploads/sess-1/$it" }
        val web = "https://example.com/51012.jpg"
        val multibot = MultibotMessage(
            id = "mb",
            role = "user",
            text = tildePaths.joinToString("\n"),
            blocks = listOf(MultibotMessageBlock.Text(tildePaths.joinToString("\n"))) +
                homePaths.map { MultibotMessageBlock.Image(url = null, localPath = it, alt = "Attached") },
        )
        val sent = message("m1", multibot.text, multibot)
        assertEquals(tildePaths, ChatUploadedFiles.collectChatGalleryItems(listOf(sent)).map { it.key })

        val withWeb = multibot.copy(
            blocks = multibot.blocks + MultibotMessageBlock.Image(url = web, localPath = homePaths.first(), alt = "Web"),
        )
        assertEquals(
            tildePaths + web,
            ChatUploadedFiles.collectChatGalleryItems(
                listOf(message("m1", withWeb.text, withWeb), message("m2", homePaths.joinToString(" "))),
            ).map { it.key },
        )
    }

    @Test
    fun downloadCommandQuotesOnlySafeSegmentsAndLimits() {
        assertEquals(
            "sh -c 'set -ef; f=\$HOME/.multibot/uploads/sess-1/a.pdf; [ -f \$f ] || exit 2; s=\$(wc -c < \$f); [ \$s -le 1024 ] || exit 3; cat \$f'",
            ChatUploadedFiles.buildDownloadCommand("sess-1", "a.pdf", 1024),
        )
        assertEquals(
            "sh -c 'set -ef; f=\$HOME/.multibot/uploads/sess-1/a.pdf; [ -f \$f ] || exit 2; s=\$(wc -c < \$f); [ \$s -le ${ChatUploadedFiles.MAX_DOWNLOAD_BYTES} ] || exit 3; cat \$f'",
            ChatUploadedFiles.buildDownloadCommand("sess-1", "a.pdf"),
        )
        assertThrows(IllegalArgumentException::class.java) {
            ChatUploadedFiles.buildDownloadCommand("../sess", "a.pdf")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ChatUploadedFiles.buildDownloadCommand("sess", "../a.pdf")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ChatUploadedFiles.buildDownloadCommand("sess;rm", "a.pdf")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ChatUploadedFiles.buildDownloadCommand("sess", "a\$b.pdf")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ChatUploadedFiles.buildDownloadCommand("sess", "a.pdf", 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ChatUploadedFiles.buildDownloadCommand("sess", "a.pdf", ChatUploadedFiles.MAX_DOWNLOAD_BYTES + 1)
        }
    }
}
