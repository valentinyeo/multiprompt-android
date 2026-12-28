package dev.multiprompt.companion

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.activity.viewModels
import dev.multiprompt.companion.notify.ReplyNotifier
import dev.multiprompt.companion.ui.MultipromptApp
import dev.multiprompt.companion.ui.AppTheme
import dev.multiprompt.companion.ui.MultipromptTheme
import dev.multiprompt.companion.ui.isNewSessionShortcut
import dev.multiprompt.companion.ui.isOpenInCliShortcut

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val darkWindowBackground = window.decorView.background
        setContent {
            val state by viewModel.state.collectAsState()
            val systemDark = isSystemInDarkTheme()
            val sunlight = when (state.appTheme) {
                AppTheme.SYSTEM -> !systemDark
                AppTheme.DARK -> false
                AppTheme.DAY -> true
            }
            MultipromptTheme(sunlight = sunlight, material3 = false) {
                val background = MaterialTheme.colorScheme.background
                val windowBackground = remember(sunlight, background) {
                    if (sunlight) ColorDrawable(background.toArgb()) else darkWindowBackground
                }
                val barStyle = remember(sunlight) { systemBarStyle(sunlight) }
                SideEffect {
                    window.setBackgroundDrawable(windowBackground)
                    enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = sunlight
                        isAppearanceLightNavigationBars = sunlight
                    }
                }
                MultipromptApp(viewModel)
            }
        }
        handleAuthIntent(intent)
        handleReplyIntent(intent)
        handleOpenUpdate(intent)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val composeEvent = androidx.compose.ui.input.key.KeyEvent(event)
        if (isNewSessionShortcut(composeEvent) && viewModel.startNewSessionFromShortcut()) return true
        if (isOpenInCliShortcut(composeEvent) && viewModel.openReaderInCliFromShortcut()) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        viewModel.onUserInteraction()
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
        viewModel.updates.checkOnForeground()
    }

    override fun onPause() {
        viewModel.onPause()
        super.onPause()
    }

    override fun onStop() {
        viewModel.onStop()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
        handleReplyIntent(intent)
        handleOpenUpdate(intent)
    }

    private fun systemBarStyle(sunlight: Boolean): SystemBarStyle = if (sunlight) {
        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
    } else {
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
    }

    private fun handleOpenUpdate(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_UPDATE, false)) return
        intent.removeExtra(EXTRA_OPEN_UPDATE)
        viewModel.openReleaseNotes()
        viewModel.updates.check(force = true)
    }

    private fun handleReplyIntent(intent: Intent) {
        val hostId = intent.getStringExtra(ReplyNotifier.EXTRA_HOST_ID) ?: return
        val sessionName = intent.getStringExtra(ReplyNotifier.EXTRA_SESSION_NAME) ?: return
        intent.removeExtra(ReplyNotifier.EXTRA_HOST_ID)
        intent.removeExtra(ReplyNotifier.EXTRA_SESSION_NAME)
        viewModel.openSessionFromNotification(hostId, sessionName)
    }

    private fun handleAuthIntent(intent: Intent) {
        if (intent.data?.scheme == BuildConfig.APPLICATION_ID) {
            viewModel.onAuthRedirect(Intent(intent))
            intent.data = null
        }
    }

    companion object {
        const val EXTRA_OPEN_UPDATE = "open_update"
    }
}
