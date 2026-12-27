package dev.multiprompt.companion.voicecall

import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.MultibotVoiceTurnImage
import java.io.File
import java.util.Base64
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceCallImagesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val png = "\u0089PNG\r\n\u001A\n".toByteArray(Charsets.ISO_8859_1)
    private val jpeg = "\u00FF\u00D8\u00FF".toByteArray(Charsets.ISO_8859_1)

    private fun upload(name: String): String = "/home/valentin/.multibot/uploads/sess-a/$name"

    private fun message(
        id: String,
        role: String = "user",
        text: String = "",
        blocks: List<MultibotMessageBlock> = emptyList(),
    ): ChatHistoryMessage = ChatHistoryMessage(
        key = id,
        role = role,
        text = text,
        timestamp = "",
        offset = 0,
        end = 0,
        multibot = MultibotMessage(id, role, text, blocks = blocks),
    )

    private fun keys(composer: List<String>, messages: List<ChatHistoryMessage>): List<String> =
        VoiceCallImages.candidates(composer, messages).map { it.image.key }

    private fun file(name: String, bytes: ByteArray): File = folder.newFile(name).apply { writeBytes(bytes) }

    @Test
    fun mediaTypeComesFromTheBytes() {
        val accepted = listOf(
            "\u0089PNG\r\n\u001A\n" to ("image/png" to "iVBORw0KGgo="),
            "\u00FF\u00D8\u00FF" to ("image/jpeg" to "/9j/"),
            "GIF87a" to ("image/gif" to "R0lGODdh"),
            "GIF89a" to ("image/gif" to "R0lGODlh"),
            "RIFF\u0000\u0000\u0000\u0000WEBP" to ("image/webp" to "UklGRgAAAABXRUJQ"),
        )
        for ((bytes, expected) in accepted) {
            assertEquals(
                MultibotVoiceTurnImage(expected.first, expected.second, "shot"),
                VoiceCallImages.encode(bytes.toByteArray(Charsets.ISO_8859_1), "shot"),
            )
        }
        for (bytes in listOf("", "<html>", "RIFF\u0000\u0000\u0000\u0000WAVE", "RIFF")) {
            assertNull(VoiceCallImages.encode(bytes.toByteArray(Charsets.ISO_8859_1), null))
        }
    }

    @Test
    fun encodingStopsAboveTheSingleImageLimitAndHasNoLineBreaks() {
        val largest = jpeg.copyOf(VoiceCallImages.MAX_IMAGE_BYTES)
        val encoded = VoiceCallImages.encode(largest, null)
        assertNotNull(encoded)
        assertFalse(encoded!!.dataBase64.contains('\n'))
        assertNull(VoiceCallImages.encode(jpeg.copyOf(VoiceCallImages.MAX_IMAGE_BYTES + 1), null))
    }

    @Test
    fun composerImagesComeBeforeTheNewestChatImages() {
        val messages = listOf(
            message("old", text = "First ${upload("old.png")}"),
            message("new", role = "assistant", text = "See https://example.com/new.png"),
        )
        val staged = VoiceCallImages.candidates(listOf(upload("staged.png"), upload("notes.pdf")), messages)
        assertEquals(listOf(upload("staged.png"), "https://example.com/new.png"), staged.map { it.image.key })
        assertEquals(
            listOf("screenshot pasted in composer", "screenshot from a recent assistant message"),
            staged.map { it.label },
        )

        val shown = VoiceCallImages.candidates(emptyList(), messages)
        assertEquals(listOf("https://example.com/new.png", upload("old.png")), shown.map { it.image.key })
        assertEquals("screenshot from a recent user message", shown.last().label)

        assertEquals(
            listOf(upload("c.png"), upload("b.png")),
            keys(listOf(upload("a.png"), upload("b.png"), upload("c.png")), messages),
        )
    }

    @Test
    fun imagesInOneMessageKeepBlockThenLinkThenUploadOrder() {
        val text = "${upload("upload.png")} https://example.com/link.png"
        val block = MultibotMessageBlock.Image(null, "/tmp/block.png", "")
        val mixed = message("m", text = text, blocks = listOf(MultibotMessageBlock.Text(text), block))
        assertEquals(listOf("/tmp/block.png", "https://example.com/link.png"), keys(emptyList(), listOf(mixed)))
        assertEquals(
            listOf("https://example.com/link.png", upload("upload.png")),
            keys(emptyList(), listOf(message("m", text = text))),
        )
    }

    @Test
    fun candidatesSkipDuplicatesUnsupportedFilesUnsafeLinksAndOldMessages() {
        val repeated = message("repeat", text = upload("same.png"))
        assertEquals(listOf(upload("same.png")), keys(listOf(upload("same.png")), listOf(repeated)))
        val tilde = "~/.multibot/uploads/sess-a/same.png"
        assertEquals(listOf(tilde), keys(listOf(tilde), listOf(repeated)))

        val unsupported = listOf(
            message("heic", text = upload("photo.heic")),
            message("http", text = "http://example.com/plain.png"),
            message("login", text = "https://someone@example.com/private.png"),
            message("system", role = "system", text = upload("system.png")),
        )
        assertEquals(emptyList<String>(), keys(emptyList(), unsupported))

        val picture = message("picture", text = upload("early.png"))
        val chatter = List(6) { message("t$it", text = "Message $it") }
        assertEquals(listOf(upload("early.png")), keys(emptyList(), listOf(picture) + chatter.drop(1)))
        assertEquals(emptyList<String>(), keys(emptyList(), listOf(picture) + chatter))
    }

    @Test
    fun totalSizeLimitDropsOnlyTheImagesThatDoNotFit() {
        fun image(bytes: Int, label: String) = VoiceCallImages.encode(jpeg.copyOf(bytes), label)!!
        val mebibyte = 1024 * 1024
        val kept = VoiceCallImages.fit(
            listOf(image(2 * mebibyte, "first"), image(2 * mebibyte, "second"), image(mebibyte / 2, "third"))
        )
        assertEquals(listOf("first", "third"), kept.map { it.label })
    }

    @Test
    fun loadingKeepsOrderAndSkipsUnreadableOversizedAndHugeImages() = runBlocking {
        val files = mapOf(
            "a.png" to file("a.png", png),
            "b.jpg" to file("b.jpg", jpeg),
            "large.png" to file("large.png", png.copyOf(VoiceCallImages.MAX_IMAGE_BYTES + 1)),
            "tall.png" to file("tall.png", png),
            "page.png" to file("page.png", "<html>".toByteArray()),
        )
        suspend fun load(vararg names: String): List<MultibotVoiceTurnImage> {
            val candidates = names.flatMap { VoiceCallImages.candidates(listOf(upload(it)), emptyList()) }
            return VoiceCallImages.load(
                candidates,
                longestSidePx = { if (it.name == "tall.png") VoiceCallImages.MAX_SIDE_PX + 1 else VoiceCallImages.MAX_SIDE_PX },
            ) { image ->
                val name = image.remoteFile!!.fileName
                if (name == "broken.png") error("link lost") else files[name]
            }
        }
        assertEquals(listOf("image/png", "image/jpeg"), load("a.png", "b.jpg").map { it.mediaType })
        assertEquals(
            listOf(MultibotVoiceTurnImage("image/png", Base64.getEncoder().encodeToString(png), "screenshot pasted in composer")),
            load("broken.png", "missing.png", "large.png", "tall.png", "page.png", "a.png"),
        )
    }

    @Test
    fun aSlowImageDoesNotDropTheOneThatLoaded() = runBlocking {
        val ready = file("ready.png", png)
        val candidates = VoiceCallImages.candidates(listOf(upload("ready.png"), upload("slow.png")), emptyList())
        assertEquals(2, candidates.size)
        val loaded = VoiceCallImages.load(candidates, budgetMs = 1_000, longestSidePx = { 1 }) { image ->
            if (image.remoteFile!!.fileName == "slow.png") awaitCancellation() else ready
        }
        assertEquals(listOf("image/png"), loaded.map { it.mediaType })
    }

    @Test
    fun composerImagesAreKeptPerSession() {
        fun session(id: String) = TmuxSession("host-1", id, 1, 0, 1, multibotSessionId = id, multibotAgent = "claude")
        val images = VoiceComposerImages()
        images.update(session("a"), listOf(upload("a.png")))
        assertEquals(listOf(upload("a.png")), images.pending(session("a")))
        assertTrue(images.pending(session("b")).isEmpty())
        images.update(session("a"), emptyList())
        assertTrue(images.pending(session("a")).isEmpty())
    }

    @Test
    fun promptListsAttachedScreenshotsOnlyWhenThereAreSome() {
        val target = VoiceSessionContext(id = "sess-1", title = "Release train", working = false, unread = false)
        val bare = VoiceCallPrompt.buildPrompt(target, emptyList(), emptyList(), "What is on screen?")
        assertTrue(bare.contains("look at them directly"))
        assertFalse(bare.contains("Attached screenshots from the main chat"))

        val withImages = VoiceCallPrompt.buildPrompt(
            target.copy(attachedImages = listOf("pasted.png", "login page")),
            emptyList(),
            emptyList(),
            "What is on screen?",
        )
        assertTrue(
            withImages.contains("Attached screenshots from the main chat (shown in order above): pasted.png; login page.\n\nOther sessions")
        )
    }
}
