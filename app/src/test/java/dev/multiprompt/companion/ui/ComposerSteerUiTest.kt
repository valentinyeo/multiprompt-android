package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerSteerUiTest {
    @get:Rule val compose = createComposeRule()

    private val hint = "Steer sends now and interrupts the running turn."

    @Test fun steerShowsOnlyWhenAWorkingAgentHasATypedDraft() {
        compose.setContent { MultipromptTheme(sunlight = false) { ComposerSteer(true, "Steer", hint, true, {}) } }
        compose.onNodeWithText("Steer").assertIsDisplayed()
        compose.onNodeWithTag(STEER_TAG).assertIsDisplayed()
        compose.onNodeWithText(hint).assertIsDisplayed()
    }

    @Test fun steerIsHiddenWhenItShouldNotBeOffered() {
        compose.setContent { MultipromptTheme(sunlight = false) { ComposerSteer(false, "Steer", hint, true, {}) } }
        compose.onNodeWithTag(STEER_TAG).assertDoesNotExist()
        compose.onNodeWithText(hint).assertDoesNotExist()
        compose.onNodeWithText("Steer").assertDoesNotExist()
    }

    @Test fun busyComposerKeepsSteerVisibleButDisabled() {
        compose.setContent { MultipromptTheme(sunlight = false) { ComposerSteer(true, "Steer", hint, false, {}) } }
        compose.onNodeWithTag(STEER_TAG).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test fun steerDispatchesOncePerTap() {
        var taps = 0
        compose.setContent { MultipromptTheme(sunlight = false) { ComposerSteer(true, "Steer", hint, true, { taps++ }) } }
        compose.onNodeWithTag(STEER_TAG).performClick()
        compose.runOnIdle { assertEquals(1, taps) }
    }

    @Test fun steerIsOfferedOnlyForANonShellWorkingMultibotChatWithDraft() {
        val offered = listOf(true to "claude", true to "codex", true to "pi", true to "antigravity")
        offered.forEach { (working, agent) ->
            assertEquals("$agent must offer steer while working", true, steerOffered(true, agent, working, "tighten the copy"))
        }
        assertEquals(false, steerOffered(true, "claude", false, "tighten the copy"))
        assertEquals(false, steerOffered(true, "claude", true, ""))
        assertEquals(false, steerOffered(true, "claude", true, "   "))
        assertEquals(false, steerOffered(true, "shell", true, "tighten the copy"))
        assertEquals(false, steerOffered(false, "", true, "tighten the copy"))
        assertEquals(false, steerOffered(true, "", true, "tighten the copy"))
    }

    @Test fun shellChatIsNeverOfferedASteerButton() {
        compose.setContent { MultipromptTheme(sunlight = false) { ComposerSteer(steerOffered(true, "shell", true, "run it"), "Steer", hint, true, {}) } }
        compose.onNodeWithTag(STEER_TAG).assertDoesNotExist()
    }

    @Test fun idleChatWithADraftStillHasNoSteerButton() {
        compose.setContent { MultipromptTheme(sunlight = false) { ComposerSteer(steerOffered(true, "claude", false, "run it"), "Steer", hint, true, {}) } }
        compose.onNodeWithTag(STEER_TAG).assertDoesNotExist()
    }
}
