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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReplyRewindMenuTest {
    @get:Rule
    val compose = createComposeRule()

    private fun render(onRewind: (() -> Unit)?) {
        compose.setContent {
            MaterialTheme {
                val gate = remember { ReplySwipeGate() }
                ReplyableBubble(
                    isUser = true,
                    sunlight = true,
                    text = "Message body",
                    onReply = {},
                    gate = gate,
                    onRewind = onRewind,
                    modifier = Modifier.testTag("bubble"),
                ) { Text("Message body") }
            }
        }
    }

    @Test
    fun longPressShowsRewindAndTapInvokesCallback() {
        var rewound = 0
        render { rewound = rewound + 1 }
        compose.onNodeWithTag("bubble").performTouchInput { longClick() }
        compose.onNodeWithText("Rewind here").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, rewound) }
    }

    @Test
    fun longPressWithoutRewindHidesTheAction() {
        render(null)
        compose.onNodeWithTag("bubble").performTouchInput { longClick() }
        compose.onNodeWithText("Reply").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Rewind here").assertDoesNotExist()
    }
}
