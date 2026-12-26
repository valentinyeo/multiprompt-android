package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotProtocol
import dev.multiprompt.companion.voicecall.VoiceTranscriptReceipt
import dev.multiprompt.companion.voicecall.VoiceTranscriptReceipts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceTranscriptReceiptLineTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun receiptShowsForItsSessionAndHidesWhenCleared() {
        val receipts = VoiceTranscriptReceipts()
        compose.setContent {
            val bySession by receipts.bySession.collectAsState()
            MultipromptTheme { VoiceTranscriptReceiptLine(bySession["host::s1"]) }
        }
        compose.onAllNodesWithTag("voice-transcript-receipt").assertCountEquals(0)

        receipts.record("host", MultibotProtocol.Event.VoiceTranscriptSaved("s1", "vc-1", 4, 42L))
        compose.waitForIdle()
        compose.onNodeWithTag("voice-transcript-receipt").assertIsDisplayed()
            .assertTextEquals("Main chat received voice call transcript (4 turns)")

        receipts.clear("other-host", "s1")
        compose.waitForIdle()
        compose.onAllNodesWithTag("voice-transcript-receipt").assertCountEquals(1)

        receipts.clear("host", "s1")
        compose.waitForIdle()
        compose.onAllNodesWithTag("voice-transcript-receipt").assertCountEquals(0)
    }

    @Test
    fun onlyNewerUserMessagesConsumeTheReceipt() {
        val receipt = VoiceTranscriptReceipt(1, 42L, "vc-1")
        assertEquals("Main chat received voice call transcript (1 turn)", receipt.label)
        assertFalse(receipt.deliveredIn(listOf(MultibotMessage("m1", "user", "Before", 41L))))
        assertFalse(receipt.deliveredIn(listOf(MultibotMessage("m2", "assistant", "Still working", 50L))))
        assertTrue(receipt.deliveredIn(listOf(MultibotMessage("m3", "user", "Ship it", 43L))))
    }
}
