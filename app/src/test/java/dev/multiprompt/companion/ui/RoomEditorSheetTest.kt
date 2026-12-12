package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.multiprompt.companion.room.RoomCandidate
import dev.multiprompt.companion.room.RoomEditorTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class RoomEditorSheetTest {
    @get:Rule val compose = createComposeRule()

    private val candidates = listOf(
        RoomCandidate("s-1", "HT Product Lead", "claude", 0),
        RoomCandidate("s-2", "SF Design Lead", "codex", 1),
        RoomCandidate("s-3", "Money Lead", "antigravity", 2),
    )

    private fun target(roomId: String? = null, name: String = "", members: List<String> = emptyList()) =
        RoomEditorTarget("host-a", "Hetzner", roomId, name, members, candidates)

    @Test fun aNewRoomNeedsANameAndOneChatBeforeCreate() {
        var created: Pair<String, List<String>>? = null
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomEditorSheet(
                        target = target(),
                        onDismiss = {},
                        onCreate = { name, members -> created = name to members },
                        onSave = { _, _ -> },
                    )
                }
            }
        }
        compose.onNodeWithText("New Room").assertIsDisplayed()
        compose.onNodeWithText("Hetzner").assertIsDisplayed()
        compose.onNodeWithText("HT Product Lead").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("Launch room")
        compose.onNodeWithText("HT Product Lead").performClick()
        compose.onNodeWithText("SF Design Lead").performClick()
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        assertEquals("Launch room" to listOf("s-1", "s-2"), created)
    }

    @Test fun pickingNoChatBlocksCreateAndSaysWhy() {
        var created: Pair<String, List<String>>? = null
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomEditorSheet(target = target(), onDismiss = {}, onCreate = { n, m -> created = n to m }, onSave = { _, _ -> })
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("Launch room")
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        assertNull(created)
        compose.onNodeWithText("Pick at least one chat").assertIsDisplayed()
    }

    @Test fun editingRenamesAndSavesMembersWithTheExistingSelectionTicked() {
        var saved: Pair<String, List<String>>? = null
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomEditorSheet(
                        target = target(roomId = "r-1", name = "Launch room", members = listOf("s-1")),
                        onDismiss = {},
                        onCreate = { _, _ -> },
                        onSave = { name, members -> saved = name to members },
                    )
                }
            }
        }
        compose.onNodeWithText("Edit Room").assertIsDisplayed()
        compose.onNodeWithText("SF Design Lead").performClick()
        compose.onNodeWithText("HT Product Lead").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals("Launch room" to listOf("s-2"), saved)
    }

    @Test fun deletingARoomAsksOnceBeforeItHappens() {
        var deleted = 0
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomEditorSheet(
                        target = target(roomId = "r-1", name = "Launch", members = listOf("s-1")),
                        onDismiss = {},
                        onCreate = { _, _ -> },
                        onSave = { _, _ -> },
                        onDelete = { deleted++ },
                    )
                }
            }
        }
        compose.onNodeWithText("Delete Room").performClick()
        compose.waitForIdle()
        assertEquals(0, deleted)
        compose.onNodeWithText("Tap again to delete").performClick()
        compose.waitForIdle()
        assertEquals(1, deleted)
    }

    @Test fun aNewRoomOffersNoDelete() {
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomEditorSheet(target = target(), onDismiss = {}, onCreate = { _, _ -> }, onSave = { _, _ -> })
                }
            }
        }
        assertNull(compose.onAllNodesWithText("Delete Room").fetchSemanticsNodes().firstOrNull())
    }

    @Test fun editorKeepsActionButtonsVisibleWithManyCandidates() {
        val many = (1..20).map { RoomCandidate("s-$it", "Chat $it", "claude") }
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomEditorSheet(
                        target = RoomEditorTarget("host-a", "Hetzner", null, "Big room", emptyList(), many),
                        onDismiss = {},
                        onCreate = { _, _ -> },
                        onSave = { _, _ -> },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("room-editor-members").assertIsDisplayed()
        compose.onNodeWithText("Create").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test fun candidatesKeepSessionsFirstAndAddOfflineMembersOnce() {
        val rows = roomEditorCandidates(
            listOf(RoomCandidate("s-1", "HT Product Lead", "claude"), RoomCandidate("s-2", "SF Design Lead", "codex")),
            listOf(RoomCandidate("s-2", "SF Design Lead", "codex"), RoomCandidate("s-9", "Gone Lead", "claude")),
        )
        assertEquals(listOf("s-1", "s-2", "s-9"), rows.map { it.sessionId })
    }

    @Test fun candidateColorsCycleThroughTheBotPalette() {
        val colored = roomCandidateColors((0..9).map { RoomCandidate("s-$it", "Chat $it", "claude") })
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7, 0, 1), colored.map { it.color })
    }

    @Test fun aChatFromAnotherServerNamesItsServerInTheRow() {
        var created: Pair<String, List<String>>? = null
        val acrossServers = listOf(
            RoomCandidate("s-1", "HT Product Lead", "claude", 0, "Hetzner"),
            RoomCandidate("Contabo:s-9", "SF Design Lead", "codex", 1, "Contabo"),
        )
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomEditorSheet(
                        target = RoomEditorTarget("host-a", "Hetzner", null, "", emptyList(), acrossServers),
                        onDismiss = {},
                        onCreate = { name, members -> created = name to members },
                        onSave = { _, _ -> },
                    )
                }
            }
        }
        compose.onNodeWithText("Bots across your servers").assertIsDisplayed()
        compose.onNodeWithText("claude").assertIsDisplayed()
        compose.onNodeWithText("Contabo \u00b7 codex").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("Launch room")
        compose.onNodeWithText("HT Product Lead").performClick()
        compose.onNodeWithText("SF Design Lead").performClick()
        compose.onNodeWithText("Create").performClick()
        compose.waitForIdle()
        assertEquals("Launch room" to listOf("s-1", "Contabo:s-9"), created)
    }
}
