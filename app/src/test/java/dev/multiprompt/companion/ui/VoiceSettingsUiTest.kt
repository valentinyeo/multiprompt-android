package dev.multiprompt.companion.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.multiprompt.companion.dictation.DeepgramDictation
import dev.multiprompt.companion.dictation.VoiceProvider
import dev.multiprompt.companion.security.SecretStorage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceSettingsUiTest {
    private val scheduler = TestCoroutineScheduler()
    @get:Rule val compose = createComposeRule(effectContext = UnconfinedTestDispatcher(scheduler))
    private val secrets = mutableMapOf<String, ByteArray>()
    private lateinit var dictation: DeepgramDictation

    @After fun close() {
        if (::dictation.isInitialized) dictation.close()
    }

    private fun render(onUpload: (String) -> Unit = {}) {
        val application = RuntimeEnvironment.getApplication()
        application.getSharedPreferences("dictation_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        dictation = DeepgramDictation(application, object : SecretStorage {
            override fun get(id: String): ByteArray? = secrets[id]
            override fun put(id: String, value: ByteArray) { secrets[id] = value }
            override fun remove(id: String?) { secrets.remove(id) }
        })
        compose.setContent {
            MultipromptTheme(sunlight = true, material3 = false) {
                VoiceSettingsSheet(dictation = dictation, onDismiss = {}, onUploadAccountKey = onUpload)
            }
        }
    }

    @Test fun theSheetStartsOnDeepgramAndSwitchesToCohere() {
        render()
        compose.onNodeWithText("Voice engine").assertIsDisplayed()
        compose.onNodeWithText("Deepgram").assertIsDisplayed()
        compose.onNodeWithText("Cohere Transcribe 2").assertIsDisplayed()
        compose.onNodeWithText("Deepgram key").assertIsDisplayed()
        compose.onNodeWithText("Not set").assertIsDisplayed()

        compose.onNodeWithText("Cohere Transcribe 2").performClick()
        compose.onNodeWithText("Cohere Transcribe 2 key").assertIsDisplayed()
        compose.onNodeWithText("Deepgram key").assertDoesNotExist()
        compose.runOnIdle { assertEquals(VoiceProvider.COHERE, dictation.state.value.provider) }

        compose.onNodeWithText("Deepgram").performClick()
        compose.onNodeWithText("Deepgram key").assertIsDisplayed()
        compose.runOnIdle { assertEquals(VoiceProvider.DEEPGRAM, dictation.state.value.provider) }
    }

    @Test fun eachEngineShowsItsOwnKeyState() {
        render()
        compose.runOnIdle {
            dictation.saveApiKey("f".repeat(40))
        }
        compose.onNodeWithText("Configured").assertIsDisplayed()
        compose.onNodeWithText("Cohere Transcribe 2").performClick()
        compose.onNodeWithText("Not set").assertIsDisplayed()
        compose.onNodeWithText("Add key").assertIsDisplayed()
        compose.onNodeWithText("Remove key").assertDoesNotExist()
        compose.onNodeWithText("Deepgram").performClick()
        compose.onNodeWithText("Replace key").assertIsDisplayed()
        compose.onNodeWithText("Remove key").assertIsDisplayed()
    }

    @Test fun aCohereKeyIsSavedLocallyAndUploaded() {
        val uploads = mutableListOf<String>()
        render { uploads += it }
        val key = "cohere-test-key-aaaa-bbbb-cccc"
        compose.onNodeWithText("Cohere Transcribe 2").performClick()
        compose.onNodeWithText("Add key").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(key)
        compose.onNodeWithText("Save key").performClick()
        compose.waitUntil(5_000) { dictation.state.value.cohereConfigured }
        assertEquals(key, secrets["cohere_api_key"]?.toString(Charsets.UTF_8))
        assertEquals(listOf(key), uploads)
        compose.onNodeWithText("Configured").assertIsDisplayed()
        compose.runOnIdle { assertTrue(dictation.state.value.deepgramConfigured.not()) }
    }

    @Test fun aRejectedCohereKeyExplainsItself() {
        render()
        compose.onNodeWithText("Cohere Transcribe 2").performClick()
        compose.onNodeWithText("Add key").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Bearer nope")
        compose.onNodeWithText("Save key").performClick()
        compose.onNodeWithText("This is not a Cohere API key. Copy the key without the Bearer prefix.").assertIsDisplayed()
        assertTrue(secrets.isEmpty())
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Not set").assertIsDisplayed()
    }

    @Test fun removingTheActiveKeyNeedsTwoTaps() {
        render()
        compose.runOnIdle { dictation.saveCohereApiKey("cohere-test-key-aaaa-bbbb-cccc") }
        compose.onNodeWithText("Cohere Transcribe 2").performClick()
        compose.onNodeWithText("Remove key").performClick()
        compose.onNodeWithText("Tap again to remove").assertIsDisplayed()
        compose.runOnIdle { assertTrue(dictation.state.value.cohereConfigured) }
        compose.onNodeWithText("Tap again to remove").performClick()
        compose.onNodeWithText("Not set").assertIsDisplayed()
        compose.runOnIdle { assertFalse(dictation.state.value.cohereConfigured) }
    }

    @Test fun theSheetSaysWhereTheKeyLives() {
        render()
        compose.onNodeWithText(VOICE_KEY_SYNC_HINT).assertIsDisplayed()
    }
}
