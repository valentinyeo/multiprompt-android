package dev.multiprompt.companion.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.multiprompt.companion.reader.DetectedSecret
import dev.multiprompt.companion.reader.DetectedSecretKind
import dev.multiprompt.companion.reader.StagedSecretRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerSecretsTest {
    private val secret = DetectedSecret("API_KEY", "s3cretvalue", DetectedSecretKind.EnvAssignment)

    private fun field(text: String, start: Int = text.length, end: Int = start) = TextFieldValue(text, TextRange(start, end))

    @Test fun pasteIsReadAtTheCursorAndOverTheSelection() {
        assertEquals(InsertedTextDelta(3, "abab"), detectInsertedPaste(field("ab ab", 3), field("ab ababab", 7)))
        assertEquals(InsertedTextDelta(4, "new"), detectInsertedPaste(field("say old now", 4, 7), field("say new now", 7)))
        assertEquals(InsertedTextDelta(0, "word"), detectInsertedPaste(field("tail", 4), field("wordtail", 4)))
    }

    @Test fun typingAndDeletingAreNotPastes() {
        assertNull(detectInsertedPaste(field("ab"), field("abc")))
        assertNull(detectInsertedPaste(field("abc"), field("ab")))
        assertNull(detectInsertedPaste(field("abc"), field("abc", 1)))
    }

    @Test fun onlyThePastedSpanIsCleaned() {
        val held = requireNotNull(holdPastedSecrets(field("use  now", 4), field("use API_KEY=s3cretvalue now", 23)))
        assertEquals("use  now", held.field.text)
        assertEquals(TextRange(4), held.field.selection)
        assertEquals(listOf(secret), held.secrets)
        assertNull(holdPastedSecrets(field(""), field("PORT=3000")))
        assertNull(holdPastedSecrets(field("/secret "), field("/secret API_KEY=s3cretvalue")))
        assertNull(holdPastedSecrets(field(""), field("/secret API_KEY=s3cretvalue")))
    }

    @Test fun rawTextGoesBackAtTheCursor() {
        val next = insertAtSelection(field("a  b", 2), secret.rawText())
        assertEquals("a API_KEY=s3cretvalue b", next.text)
        assertEquals(TextRange(21), next.selection)
    }

    @Test fun storedLinesFollowTheMessage() {
        val references = listOf(StagedSecretRef("A", "/a", 1), StagedSecretRef("B", "/b", 1))
        val lines = appendStagedSecrets("", references)
        assertEquals(2, lines.lines().size)
        assertEquals("hello\n\n$lines", appendStagedSecrets("hello", references))
    }

    @Test fun failureKeepsChipsAndSuccessRemovesOnlyTheStoredOnes() {
        val secrets = ComposerSecrets()
        val first = secrets.hold(secret)
        val second = secrets.hold(secret.copy(name = "OTHER"))
        val failed = requireNotNull(secrets.begin(setOf(first), null))
        assertEquals(setOf(first), secrets.securingIds)
        assertNull(secrets.begin(setOf(second), null))
        assertTrue(secrets.finish(failed, stored = false))
        assertEquals(2, secrets.pending.size)
        assertTrue(secrets.finish(requireNotNull(secrets.begin(setOf(first), null)), stored = true))
        assertEquals(listOf(second), secrets.pending.map { it.id })
        assertFalse(secrets.securing)
    }

    @Test fun removingAChipOrLeavingTheChatDropsTheLateAnswer() {
        val secrets = ComposerSecrets()
        val removed = secrets.hold(secret)
        val stage = requireNotNull(secrets.begin(setOf(removed), null))
        assertEquals(secret, secrets.take(removed))
        assertFalse(secrets.finish(stage, stored = true))
        val left = requireNotNull(secrets.begin(setOf(secrets.hold(secret)), null))
        assertTrue(secrets.clear())
        assertFalse(secrets.finish(left, stored = true))
        assertTrue(secrets.pending.isEmpty())
        assertFalse(secrets.clear())
    }

    @Test fun sendPressedWhileSecuringIsRemembered() {
        val secrets = ComposerSecrets()
        val id = secrets.hold(secret)
        val stage = requireNotNull(secrets.begin(setOf(id), null))
        assertNull(secrets.begin(setOf(id), SentDraft("hello", emptyList(), null)))
        assertNotNull(stage.send)
        assertFalse("s3cretvalue" in secrets.pending.toString())
    }
}
