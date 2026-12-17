package dev.multiprompt.companion.data

import android.content.Context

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

    private companion object {
        const val ENABLED = "enabled"
        const val CALL_SPEED = "call_speed"
        const val DEFAULT_CALL_SPEED = "s100"
    }
}
