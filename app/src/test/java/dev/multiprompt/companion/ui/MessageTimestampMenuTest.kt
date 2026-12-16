package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import java.time.ZonedDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageTimestampMenuTest {
    @get:Rule
    val compose = createComposeRule()

    private fun render(postedAtMs: Long?) {
        compose.setContent {
            MaterialTheme {
                val gate = remember { ReplySwipeGate() }
                ReplyableBubble(
                    isUser = false,
                    sunlight = true,
                    text = "Message body",
                    onReply = {},
                    gate = gate,
                    postedAtMs = postedAtMs,
                    modifier = Modifier.testTag("bubble"),
                ) { Text("Message body") }
            }
        }
    }

    @Test
    fun longPressShowsFormattedPostedTimestamp() {
        val now = ZonedDateTime.now()
        val postedAtMs = now.withHour(9).withMinute(30).withSecond(0).withNano(0).toInstant().toEpochMilli()
        val expected = MessageTimestamp.format(postedAtMs, now)
        render(postedAtMs)
        compose.onNodeWithTag("bubble").performTouchInput { longClick() }
        compose.onNodeWithTag("message-context-timestamp").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(expected!!).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun longPressWithoutPostedTimestampHidesTimestampRow() {
        render(null)
        compose.onNodeWithTag("bubble").performTouchInput { longClick() }
        compose.onNodeWithText("Report").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("message-context-timestamp").assertDoesNotExist()
    }
}
