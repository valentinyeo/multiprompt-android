package dev.multiprompt.companion.ui

import android.app.Application
import android.os.Looper
import dev.multiprompt.companion.account.FAVORITES_SPLIT_ID
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.TmuxSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PinnedSmartSectionViewModelTest {
    private lateinit var f: SessionActivityFixture
    private val nowSeconds = System.currentTimeMillis() / 1_000L
    private val news = TmuxSession("v", "news", 1, 0, nowSeconds - 60L)
    private val sleeper = TmuxSession("v", "sleeper", 1, 0, nowSeconds - 3L * 86_400L)
    private val fresh = TmuxSession("v", "fresh", 1, 0, nowSeconds - 60L)

    private fun key(session: TmuxSession) = SessionReadStore.key(session.hostId, session.name)
    private fun pinned() = f.model.state.value.pinnedSmartSection

    @Before fun setUp() {
        f = SessionActivityFixture()
        shadowOf(Looper.getMainLooper()).idle()
        f.state.value = f.state.value.copy(
            accountLayout = null,
            selectedWorkspaceId = null,
            unreadOnly = false,
            sessions = listOf(news, sleeper, fresh),
            unreadSessionKeys = setOf(key(news)),
            smartSectionsConfig = SmartSectionsConfig(enabled = true),
            smartSectionCollapsed = mapOf(SmartSection.IDLE.id to false),
        )
    }

    @After fun cleanup() = f.close()

    @Test fun openingHoldsTheSectionTheChatWasOpenedFrom() {
        f.model.openReader(news)
        assertFalse(key(news) in f.model.state.value.unreadSessionKeys)
        assertEquals(key(news) to SmartSection.UNREAD, pinned())
        f.model.openReader(news)
        assertEquals(key(news) to SmartSection.UNREAD, pinned())

        f.model.openReader(sleeper)
        assertEquals(key(sleeper) to SmartSection.IDLE, pinned())
        f.model.reattachReader(sleeper)
        assertEquals(key(sleeper) to SmartSection.IDLE, pinned())

        f.model.openReader(fresh)
        assertNull(pinned())
    }

    @Test fun leavingTheChatOrChangingTheListLetsGo() {
        val exits = listOf<() -> Unit>(
            { f.model.closeReader() },
            { f.model.selectWorkspace(FAVORITES_SPLIT_ID) },
            { f.model.setUnreadOnly(true) },
            { f.model.setSmartSectionsEnabled(false) },
            { f.model.setSmartSectionShown(SmartSection.PROACTIVE, false) },
            { f.model.openRoom("room") },
        )
        val start = f.state.value.copy(roomEventsLoading = true)
        exits.forEachIndexed { index, leave ->
            f.state.value = start.copy(readerSession = news, pinnedSmartSection = key(news) to SmartSection.UNREAD)
            leave()
            assertNull("exit $index", pinned())
        }
    }

    @Test fun returningToAnOpenChatWithANewReplyHoldsItInUnread() {
        val replied = sleeper.copy(lastActivityEpochSeconds = nowSeconds + 100L, replyWaiting = true)
        f.model.openReader(sleeper)
        f.state.value = f.state.value.copy(readerSession = replied, sessions = listOf(replied))
        ReflectionHelpers.callInstanceMethod<Unit>(f.model, "markOpenSessionReadOnReturn")
        assertEquals(key(sleeper) to SmartSection.UNREAD, pinned())
    }
}
