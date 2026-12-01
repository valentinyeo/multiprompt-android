package dev.multiprompt.companion.update

object ForegroundUpdateCheck {
    const val COOLDOWN_MS = 5 * 60 * 1000L

    fun shouldCheck(
        lastCheckMillis: Long,
        nowMillis: Long,
        busy: Boolean = false,
        debugBuild: Boolean = false,
        cooldownMillis: Long = COOLDOWN_MS,
    ): Boolean {
        if (debugBuild || busy) return false
        if (lastCheckMillis <= 0L) return true
        if (nowMillis < lastCheckMillis) return true
        return nowMillis - lastCheckMillis >= cooldownMillis
    }

    fun isBusy(state: UpdateState): Boolean = when (state) {
        UpdateState.Checking -> true
        is UpdateState.Installing -> true
        is UpdateState.PermissionRequired -> true
        is UpdateState.Downloading -> true
        else -> false
    }
}
