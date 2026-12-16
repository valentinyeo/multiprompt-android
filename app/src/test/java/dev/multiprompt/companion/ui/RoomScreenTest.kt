package dev.multiprompt.companion.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import dev.multiprompt.companion.reader.MentionChat
import dev.multiprompt.companion.room.RoomEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RoomScreenTest {
    private val scheduler = TestCoroutineScheduler()
    @get:Rule val compose = createComposeRule(effectContext = UnconfinedTestDispatcher(scheduler))

    private val room = RoomSummary(
        id = "room-1",
        name = "Launch room",
        members = listOf(RoomMember("m1", "ht-product-lead", "HT Product Lead", 1), RoomMember("m2", "sf-design-lead", "SF Design Lead", 4)),
    )

    @Test fun roomShowsNameMembersAndTheWaitingLine() {
        var backs = 0
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, emptyList(), loading = false, exhausted = false, error = null, onLoadOlder = {}, onBack = { backs++ })
                }
            }
        }
        compose.onNodeWithText("Launch room").assertIsDisplayed()
        compose.onNodeWithText("HT Product Lead, SF Design Lead").assertIsDisplayed()
        compose.onNodeWithText("@HT Product Lead").assertIsDisplayed()
        compose.onNodeWithText("@SF Design Lead").assertIsDisplayed()
        compose.onNodeWithText("No messages yet").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertTrue(backs == 1)
    }

    @Test fun eachAnswerSitsBeneathItsOwnQuestionOnce() {
        val events = listOf(
            RoomEvent(1, "human", "First question", null, id = "q1"),
            RoomEvent(2, "human", "Second question", null, id = "q2"),
            RoomEvent(3, "agent_reply", "Second answer", "m2", id = "r2", parentEventId = "q2"),
            RoomEvent(4, "agent_reply", "First answer", "m1", id = "r1", parentEventId = "q1"),
            RoomEvent(4, "agent_reply", "First answer", "m1", id = "r1", parentEventId = "q1"),
            RoomEvent(5, "agent_reply", "Older answer", "m1", id = "r0", parentEventId = "q0"),
        )
        val lines = roomLines(events, room.members)
        assertEquals(listOf("First question", "First answer", "Second question", "Second answer", "Older answer"), lines.map { it.text })
        assertEquals("HT Product Lead", lines[1].author?.name)
        assertEquals("SF Design Lead", lines[3].author?.name)
    }

    @Test fun offlineAgentsSayTheMessageWasNotSent() {
        assertEquals("Agents are offline on this computer. Your message was not sent.", roomSendError("agents_offline"))
        assertEquals("Agents are offline on this computer. Your message was not sent.", roomSendError("unsupported_remote_capability"))
    }

    @Test fun anAgentReplyCarriesItsNameAndMyMessageDoesNot() {
        val events = listOf(
            RoomEvent(1, "human", "Ship it today", null),
            RoomEvent(2, "agent_reply", "On it", "m2"),
        )
        val lines = roomLines(events, room.members)
        assertEquals("SF Design Lead", lines[1].author?.name)
        assertNull(lines[0].author)
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, lines, loading = false, exhausted = false, error = null, onLoadOlder = {}, onBack = {})
                }
            }
        }
        compose.onNodeWithText("Ship it today").assertIsDisplayed()
        compose.onNodeWithText("On it").assertIsDisplayed()
        compose.onNodeWithText("SF Design Lead").assertIsDisplayed()
        compose.onNodeWithText("HT Product Lead").assertDoesNotExist()
        capture("room-conversation.png")
    }

    @Test fun anAgentReplyShowsBoldTextAndAClickableLink() {
        showLines(listOf(RoomLine(1, room.members[1], "**Bold** and [Open docs](https://example.com)")))
        val text = shownText("Bold and Open docs")
        assertNoRawSyntax("**", "](https://", "[Open docs]")
        val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertEquals("Bold", text.substring(bold.start, bold.end))
        assertLink(text, "Open docs", "https://example.com")
    }

    @Test fun myMessageShowsInlineCodeAndAClickableLink() {
        showLines(listOf(RoomLine(1, null, "Run `make test` then see https://example.com/docs")))
        val text = shownText("Run make test then see https://example.com/docs")
        assertNoRawSyntax("`")
        val code = text.spanStyles.single { it.item.fontFamily == FontFamily.Monospace }
        assertEquals("make test", text.substring(code.start, code.end))
        assertLink(text, "https://example.com/docs", "https://example.com/docs")
    }

    @Test fun aNewMentionHidesItsIdAndShowsAMentionChip() {
        showLines(listOf(RoomLine(1, null, "Ask @HT Product Lead{m1} to review")))
        val text = shownText("Ask @HT Product Lead to review")
        assertNoRawSyntax("{m1}")
        assertMentionChip(text, "@HT Product Lead")
    }

    @Test fun aLegacyAliasMentionShowsAMentionChip() {
        showLines(listOf(RoomLine(1, room.members[0], "Over to @sf-design-lead for the mock")))
        val text = shownText("Over to @sf-design-lead for the mock")
        assertMentionChip(text, "@sf-design-lead")
    }

    @Test fun theRoomHeaderOffersEditingAndTheInboxOffersANewRoom() {
        var edits = 0
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, emptyList(), loading = false, exhausted = false, error = null, onLoadOlder = {}, onEdit = { edits++ }, onBack = {})
                }
            }
        }
        compose.onNodeWithContentDescription("Room actions").performClick()
        compose.onNodeWithText("Edit room").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(1, edits)
    }

    @Test fun roomMentionChatsCoverNamesAndDistinctAliases() {
        val members = room.members + RoomMember("m3", "Solo", "Solo", 2) + RoomMember("m4", "", "Blank Alias", 3)
        assertEquals(
            listOf("HT Product Lead" to "m1", "ht-product-lead" to "m1", "SF Design Lead" to "m2", "sf-design-lead" to "m2", "Solo" to "m3", "Blank Alias" to "m4"),
            roomMentionChats(members).map { it.name to it.session },
        )
        assertEquals(4, roomMentionChats(members).single { it.name == "sf-design-lead" }.workspaceColor)
    }

    @Test fun aMemberPillInsertsItsMentionIntoTheDraft() {
        assertEquals("@sf-design-lead ", roomDraftWithMention("", "sf-design-lead"))
        assertEquals("hi @sf-design-lead ", roomDraftWithMention("hi", "sf-design-lead"))
        assertEquals("hi @sf-design-lead ", roomDraftWithMention("hi ", "sf-design-lead"))
        assertEquals("hi @sf-design-lead ", roomDraftWithMention("hi @sf", "sf-design-lead"))
    }

    @Test fun tappingAMemberPillMentionsItAndSendsTheDraft() {
        var sent = ""
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, emptyList(), loading = false, exhausted = false, error = null, onLoadOlder = {}, onSend = { sent = it }, onBack = {})
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("hello")
        compose.onNodeWithText("@SF Design Lead").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("hello @sf-design-lead ").assertIsDisplayed().performTextInput("now")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        assertEquals("hello @sf-design-lead now", sent)
    }

    @Test fun roomMessagesMatchTheRegularChatFontSize() {
        compose.setContent {
            MultipromptTheme(sunlight = false, readerStyle = true) {
                Surface {
                    RoomScreen(
                        room,
                        listOf(RoomLine(1, room.members[0], "Agent room message"), RoomLine(2, null, "My room message")),
                        loading = false,
                        exhausted = false,
                        error = null,
                        onLoadOlder = {},
                        onBack = {},
                        fontScale = 1.5f,
                    )
                }
            }
        }
        listOf("Agent room message", "My room message").forEach { label ->
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val style = layouts.single().layoutInput.style
            assertEquals(24f, style.fontSize.value)
            assertEquals(FontFamily.SansSerif, style.fontFamily)
        }
    }

    @Test fun tappingAnInlineSessionMentionOpensThatSession() {
        var opened: String? = null
        showLines(listOf(RoomLine(1, null, "Ask HT Product Lead before merging")), onSessionLink = { opened = it })
        compose.onNodeWithText("HT Product Lead").performClick()
        compose.waitForIdle()
        assertEquals("m1", opened)
    }

    @Test fun tappingASpeakerNameOpensThatSession() {
        var opened: String? = null
        showLines(listOf(RoomLine(1, room.members[0], "Morning plan is ready")), onSessionLink = { opened = it })
        compose.onNodeWithText("HT Product Lead").performClick()
        compose.waitForIdle()
        assertEquals("m1", opened)
    }

    @Test fun extraMentionChatsLinkNonMemberSessions() {
        var opened: String? = null
        showLines(
            listOf(RoomLine(1, null, "Ask HT Flags Lead to check")),
            extraMentionChats = listOf(MentionChat("HT Flags Lead", "flags-session")),
            onSessionLink = { opened = it },
        )
        compose.onNodeWithText("HT Flags Lead").performClick()
        compose.waitForIdle()
        assertEquals("flags-session", opened)
    }

    private fun assertMentionChip(text: AnnotatedString, label: String) {
        val chip = text.getStringAnnotations(0, text.length).single { it.tag == "androidx.compose.foundation.text.inlineContent" }
        assertEquals(label, text.substring(chip.start, chip.end))
        assertTrue(compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty())
    }

    private fun showLines(
        lines: List<RoomLine>,
        fontScale: Float = 1f,
        extraMentionChats: List<MentionChat> = emptyList(),
        onSessionLink: ((String) -> Unit)? = null,
    ) {
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(
                        room,
                        lines,
                        loading = false,
                        exhausted = false,
                        error = null,
                        onLoadOlder = {},
                        onBack = {},
                        fontScale = fontScale,
                        extraMentionChats = extraMentionChats,
                        onSessionLink = onSessionLink,
                    )
                }
            }
        }
    }

    private fun shownText(label: String): AnnotatedString {
        val node = compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode()
        return node.config[SemanticsProperties.Text].single { it.text == label }
    }

    private fun assertNoRawSyntax(vararg pieces: String) {
        pieces.forEach { piece ->
            assertTrue(piece, compose.onAllNodesWithText(piece, substring = true).fetchSemanticsNodes().isEmpty())
        }
    }

    private fun assertLink(text: AnnotatedString, label: String, url: String) {
        val link = text.getLinkAnnotations(0, text.length).single()
        val target = link.item as LinkAnnotation.Url
        assertEquals(label, text.substring(link.start, link.end))
        assertEquals(url, target.url)
        assertTrue(target.linkInteractionListener != null)
    }

    @Test fun typingAtOpensTheAgentListAndSendsTheDraft() {
        var sent = ""
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, emptyList(), loading = false, exhausted = false, error = null, onLoadOlder = {}, onSend = { sent = it }, onBack = {})
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("hello @")
        compose.onNodeWithText("@sf-design-lead").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        assertTrue(sent == "hello @sf-design-lead")
    }

    @Test fun typingAtFloatsTheAgentListOverTheThreadWithoutMovingIt() {
        var sent = ""
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(
                        room,
                        listOf(RoomLine(1, room.members[0], "Morning plan is ready"), RoomLine(2, null, "Thanks, shipping now")),
                        loading = false,
                        exhausted = false,
                        error = null,
                        onLoadOlder = {},
                        onSend = { sent = it },
                        onBack = {},
                    )
                }
            }
        }
        val thread = compose.onNodeWithTag("room-thread").fetchSemanticsNode().boundsInRoot
        val bubble = compose.onNodeWithText("Thanks, shipping now").fetchSemanticsNode().boundsInRoot
        compose.onNode(hasSetTextAction()).performTextInput("hello @")
        compose.waitForIdle()
        compose.onNodeWithText("@sf-design-lead").assertIsDisplayed()
        val picker = compose.onNodeWithTag("room-mention-picker").fetchSemanticsNode().boundsInRoot
        assertEquals("the agent list must not shrink the thread", thread, compose.onNodeWithTag("room-thread").fetchSemanticsNode().boundsInRoot)
        assertEquals("the agent list must not move a message", bubble, compose.onNodeWithText("Thanks, shipping now").fetchSemanticsNode().boundsInRoot)
        assertTrue("the agent list floats over the thread: picker=$picker thread=$thread", picker.top >= thread.top && picker.bottom <= thread.bottom)
        compose.onNodeWithText("@sf-design-lead").performClick()
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        assertEquals("hello @sf-design-lead", sent)
    }

    @Test fun aFailedSendKeepsTheDraftAndASentOneClearsIt() {
        val sent = androidx.compose.runtime.mutableIntStateOf(0)
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, emptyList(), loading = false, exhausted = false, error = "Agents are offline on this computer. Your message was not sent.", onLoadOlder = {}, onSend = {}, sent = sent.intValue, onBack = {})
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("keep me")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("keep me").assertIsDisplayed()
        compose.onNodeWithText("Agents are offline on this computer. Your message was not sent.").assertIsDisplayed()
        sent.intValue = 1
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("keep me").fetchSemanticsNodes().isEmpty())
    }

    @Test fun aRoomWithNothingLoadedOffersLoadOlder() {
        var older = 0
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(
                        room,
                        listOf(RoomLine(3, room.members.first(), "Hello")),
                        loading = false,
                        exhausted = false,
                        error = null,
                        onLoadOlder = { older++ },
                        onBack = {},
                    )
                }
            }
        }
        compose.onNodeWithText("Load older").performClick()
        compose.waitForIdle()
        assertTrue(older == 1)
    }

    @Test fun manyMembersStayOnOneHorizontalRowWithoutVerticalWrapping() {
        val busy = RoomSummary(
            id = "room-many",
            name = "Busy room",
            members = listOf(
                RoomMember("m1", "ht-product-lead", "HT Product Lead", 1),
                RoomMember("m2", "poteto-ci-advisor", "Poteto CI Advisor", 2),
                RoomMember("m3", "inbox-unblocker", "Inbox Unblocker", 3),
                RoomMember("m4", "ht-flags-lead", "HT Flags Lead", 4),
                RoomMember("m5", "android-owner", "Android Owner", 5),
                RoomMember("m6", "finance-lead", "Finance Lead", 6),
            ),
        )
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(busy, emptyList(), loading = false, exhausted = false, error = null, onLoadOlder = {}, onBack = {})
                }
            }
        }
        compose.waitForIdle()
        val strip = compose.onNodeWithTag("room-member-strip").fetchSemanticsNode().boundsInRoot
        val limit = with(compose.density) { 56.dp.toPx() }
        assertTrue("the member strip must stay one compact row: height=${strip.height}px limit=${limit}px", strip.height <= limit)
        compose.onNodeWithText("@HT Product Lead").assertExists()
        compose.onNodeWithText("@Poteto CI Advisor").assertExists()
        compose.onNodeWithText("@Inbox Unblocker").assertExists()
        compose.onNodeWithText("@HT Flags Lead").assertExists()
        compose.onNodeWithText("@Android Owner").assertExists()
        compose.onNodeWithText("@Finance Lead").assertExists()
    }

    @Test fun exhaustedRoomHidesLoadOlderButton() {
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(
                        room,
                        listOf(RoomLine(1, room.members.first(), "Hello"), RoomLine(2, null, "Hi")),
                        loading = false,
                        exhausted = true,
                        error = null,
                        onLoadOlder = {},
                        onBack = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Load older").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Hi").assertIsDisplayed()
    }

    @Test fun roomOpensScrolledToTheLatestMessage() {
        val lines = (1..25).map { index ->
            RoomLine(index.toLong(), if (index % 2 == 0) room.members.first() else null, "Message $index")
        }
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, lines, loading = false, exhausted = true, error = null, onLoadOlder = {}, onBack = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Message 25").assertIsDisplayed()
    }

    @Test fun removedAgentReplyStillRendersAsAgentNotHuman() {
        val events = listOf(
            RoomEvent(1, "human", "Who is left?", null),
            RoomEvent(2, "agent_reply", "Still here", "gone-session", senderName = "Former Agent"),
        )
        val lines = roomLines(events, room.members)
        assertEquals("Former Agent", lines[1].author?.name)
        assertNull(lines[0].author)
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, lines, loading = false, exhausted = false, error = null, onLoadOlder = {}, onBack = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Former Agent").assertIsDisplayed()
        compose.onNodeWithText("Still here").assertIsDisplayed()
    }

    @Test fun theComposerMatchesTheRegularChatPillWithDictationAndACircularSend() {
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, emptyList(), loading = false, exhausted = false, error = null, onLoadOlder = {}, onBack = {})
                }
            }
        }
        compose.onNodeWithTag("composer-pill").assertIsDisplayed()
        compose.onNodeWithContentDescription("Start dictation").assertIsDisplayed()
        compose.onNodeWithContentDescription("Send").assertIsDisplayed()
        compose.onNodeWithTag("room-send-button").assertIsDisplayed()
    }

    @Test fun theComposerKeepsTheMicButtonWhenDictationIsNotWired() {
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, emptyList(), loading = false, exhausted = false, error = null, onLoadOlder = {}, dictation = null, onBack = {})
                }
            }
        }
        compose.onNodeWithContentDescription("Start dictation").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("composer-pill").assertIsDisplayed()
    }

    @Test fun theComposerSendNeedsADraft() {
        var sent = ""
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface {
                    RoomScreen(room, emptyList(), loading = false, exhausted = false, error = null, onLoadOlder = {}, onSend = { sent = it }, onBack = {})
                }
            }
        }
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        assertEquals("", sent)
        compose.onNode(hasSetTextAction()).performTextInput("ship it")
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitForIdle()
        assertEquals("ship it", sent)
    }

    @Test fun anAgentAnswerReadsAsFullWidthProseWithItsNameAboveIt() {
        showLines(listOf(RoomLine(1, room.members[0], "Morning plan is ready and the mock is wired to the live API")))
        val thread = compose.onNodeWithTag("room-thread").fetchSemanticsNode().boundsInRoot
        val prose = compose.onNodeWithText("Morning plan is ready and the mock is wired to the live API").fetchSemanticsNode().boundsInRoot
        assertTrue("agent prose must fill the thread: prose=$prose thread=$thread", prose.width >= thread.width * 0.6f)
    }

    @Test fun myMessageStaysANarrowRightAlignedBubble() {
        showLines(listOf(RoomLine(1, null, "Thanks, shipping now")))
        val bubble = compose.onNodeWithText("Thanks, shipping now").fetchSemanticsNode().boundsInRoot
        val limit = with(compose.density) { 300.dp.toPx() }
        assertTrue("my bubble must stay narrow: width=${bubble.width}px limit=${limit}px", bubble.width <= limit + 1f)
    }

    @Test fun roomRowShowsTheRoomAndItsMembers() {
        compose.setContent {
            MultipromptTheme(sunlight = false, material3 = false) {
                Surface { RoomRow(room) { } }
            }
        }
        compose.onNodeWithText("Launch room").assertIsDisplayed()
        compose.onNodeWithText("HT Product Lead, SF Design Lead").assertIsDisplayed()
        capture()
    }

    private fun capture(name: String = "room-row.png") {
        val root = compose.onRoot()
        val view = (checkNotNull(root.fetchSemanticsNode().root) as ViewRootForTest).view.rootView
        val attachInfo = ReflectionHelpers.getField<Any>(view, "mAttachInfo")
        val accelerated = view.isHardwareAccelerated
        ReflectionHelpers.setField(attachInfo, "mHardwareAccelerated", false)
        val redraw = CoroutineScope(UnconfinedTestDispatcher(scheduler)).launch {
            while (isActive) {
                delay(16)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
                view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)))
                view.viewTreeObserver.dispatchOnDraw()
                shadowOf(Looper.getMainLooper()).idle()
            }
        }
        val bitmap = try {
            root.captureToImage().asAndroidBitmap()
        } finally {
            redraw.cancel()
            ReflectionHelpers.setField(attachInfo, "mHardwareAccelerated", accelerated)
        }
        val output = File("build/reports/igsh-1317/$name")
        checkNotNull(output.parentFile).mkdirs()
        output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
