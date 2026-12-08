package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.multiprompt.companion.data.CommandPaletteStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
class CommandPaletteSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private fun freshStore(): CommandPaletteStore {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(CommandPaletteStore.PREFERENCES, 0).edit().clear().commit()
        return CommandPaletteStore(context)
    }

    private fun commands(ran: MutableList<String>) = listOf(
        PaletteCommand(
            id = "chat-info",
            label = "Chat info",
            category = PaletteCategory.CHAT,
            contexts = setOf(PaletteContext.CHAT),
            keywords = listOf("context", "tokens"),
            onRun = { ran += "chat-info" },
        ),
        PaletteCommand(
            id = "theme-day",
            label = "Theme: Day (Alabaster Paper)",
            category = PaletteCategory.SETTINGS,
            keywords = listOf("light", "sunlight"),
            onRun = { ran += "theme-day" },
        ),
        PaletteCommand(
            id = "theme-night",
            label = "Theme: Night (Obsidian OLED)",
            category = PaletteCategory.SETTINGS,
            keywords = listOf("dark", "oled"),
            onRun = { ran += "theme-night" },
        ),
    )

    @Test
    fun theSheetFocusesSearchAndShowsThisViewBeforeGlobalSections() {
        val store = freshStore()
        val ran = mutableListOf<String>()
        var dismissed = 0
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                CommandPaletteSheet(
                    commands = commands(ran),
                    context = PaletteContext.CHAT,
                    store = store,
                    onDismiss = { dismissed++ },
                )
            }
        }
        compose.onNodeWithTag("command-palette-search").assertIsDisplayed()
        compose.onNodeWithText("THIS VIEW").assertIsDisplayed()
        compose.onNodeWithText("LOOK & SETTINGS").assertIsDisplayed()
        compose.onNodeWithTag("palette-cmd-chat-info").assertIsDisplayed()
        compose.onNodeWithTag("palette-cmd-theme-day").assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    @Test
    fun typingFiltersDownToTheMatchingCommands() {
        val store = freshStore()
        val ran = mutableListOf<String>()
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                CommandPaletteSheet(
                    commands = commands(ran),
                    context = PaletteContext.CHAT,
                    store = store,
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("command-palette-search").performTextInput("oled")
        compose.onNodeWithTag("palette-cmd-theme-night").assertIsDisplayed()
        compose.onNodeWithTag("palette-cmd-theme-day").assertDoesNotExist()
        compose.onNodeWithTag("palette-cmd-chat-info").assertDoesNotExist()
        compose.onNodeWithText("MATCHES").assertIsDisplayed()
    }

    @Test
    fun tappingARowRecordsUsageDismissesAndRuns() {
        val store = freshStore()
        val ran = mutableListOf<String>()
        var dismissed = 0
        val open = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                if (open.value) {
                    CommandPaletteSheet(
                        commands = commands(ran),
                        context = PaletteContext.CHAT,
                        store = store,
                        onDismiss = {
                            dismissed++
                            open.value = false
                        },
                    )
                }
            }
        }
        compose.onNodeWithTag("palette-cmd-chat-info").performClick()
        compose.runOnIdle {
            assertEquals(listOf("chat-info"), ran)
            assertEquals(1, dismissed)
            assertEquals("chat-info", store.lastUsedId())
            assertEquals(1, store.usage()["chat-info"]?.count)
        }
        compose.onNodeWithTag("command-palette-search").assertDoesNotExist()
    }

    @Test
    fun theInboxThreeDotOpensThePaletteInsteadOfADropdown() {
        val store = freshStore()
        val opened = mutableListOf<String>()
        val actions = PaletteActions(
            newSession = { opened += "new-session" },
            newWorkspace = {},
            openSettings = { opened += "settings" },
            voiceSettings = {},
            setTheme = {},
            selectBucket = {},
            unreadOnly = false,
            toggleUnreadOnly = {},
            refresh = {},
            aiUsage = {},
            releaseNotes = {},
            account = PaletteAccount(true, {}, {}),
            theme = AppTheme.DARK,
        )
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                InboxOverflowMenu(actions)
            }
        }
        compose.onNodeWithContentDescription("Session list actions").performClick()
        compose.onNodeWithTag("command-palette-search").assertIsDisplayed()
        compose.onNodeWithTag("command-palette-list").assertIsDisplayed()
        compose.onNodeWithText("New session").assertIsDisplayed()
        compose.onNodeWithTag("palette-cmd-new-session").performClick()
        compose.runOnIdle {
            assertTrue("New session must run from the palette", "new-session" in opened)
            assertEquals("new-session", store.lastUsedId())
        }
        compose.onNodeWithTag("command-palette-search").assertDoesNotExist()
    }
}
