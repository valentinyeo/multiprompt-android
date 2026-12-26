package dev.multiprompt.companion.data

import android.app.Application
import dev.multiprompt.companion.voicecall.VoiceAgentModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceModeStoreTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test fun aFreshInstallUsesTheDefaultVoiceBrain() {
        assertEquals(VoiceAgentModel.DEFAULT.id, VoiceModeStore(context).callAgentModelId())
    }

    @Test fun theVoiceBrainSurvivesANewStoreInstance() {
        VoiceModeStore(context).setCallAgentModelId(VoiceAgentModel.SONNET_LOW.id)
        assertEquals(VoiceAgentModel.SONNET_LOW.id, VoiceModeStore(context).callAgentModelId())
    }
}
