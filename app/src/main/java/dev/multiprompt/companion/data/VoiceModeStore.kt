package dev.multiprompt.companion.data

import android.content.Context
import dev.multiprompt.companion.voicecall.VoiceAgentModel
import dev.multiprompt.companion.voicecall.VoiceTurnPace

class VoiceModeStore(context: Context) {
    private val preferences = context.getSharedPreferences("voice_mode", Context.MODE_PRIVATE)

    fun enabled(): Boolean = preferences.getBoolean(ENABLED, false)

    fun setEnabled(value: Boolean) {
        preferences.edit().putBoolean(ENABLED, value).apply()
    }

    fun callSpeedId(): String = preferences.getString(CALL_SPEED, null)
        ?.takeIf { it.isNotBlank() }
        ?: DEFAULT_CALL_SPEED

    fun setCallSpeedId(id: String) {
        preferences.edit().putString(CALL_SPEED, id).apply()
    }

    fun callTurnPaceId(): String = preferences.getString(CALL_TURN_PACE, null)
        ?.takeIf { it.isNotBlank() }
        ?: VoiceTurnPace.BALANCED.id

    fun setCallTurnPaceId(id: String) {
        preferences.edit().putString(CALL_TURN_PACE, id).apply()
    }

    fun callAgentModelId(): String = preferences.getString(CALL_AGENT_MODEL, null)
        ?.takeIf { it.isNotBlank() }
        ?: VoiceAgentModel.DEFAULT.id

    fun setCallAgentModelId(id: String) {
        preferences.edit().putString(CALL_AGENT_MODEL, id).apply()
    }

    private companion object {
        const val ENABLED = "enabled"
        const val CALL_SPEED = "call_speed"
        const val CALL_TURN_PACE = "call_turn_pace"
        const val CALL_AGENT_MODEL = "call_agent_model"
        const val DEFAULT_CALL_SPEED = "s100"
    }
}
