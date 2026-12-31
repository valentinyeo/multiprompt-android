package dev.multiprompt.companion

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelStore
import dev.multiprompt.companion.data.SessionBucketFilter
import dev.multiprompt.companion.data.SessionReadStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.ssh.PresentedHostKey
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class MultibotWakeTest {
    private val models = ViewModelStore()
    private lateinit var application: MultipromptApplication
    private lateinit var model: MainViewModel
    private val host = HostProfile(
        "host", "VPS", "example.com", username = "user", keySecretId = "key", backend = HostBackend.MULTIBOT,
    )
    private val name = "mb-1"
    private val key = SessionReadStore.key(host.id, name)
    private val now = System.currentTimeMillis() / 1000 + 100

    @Before
    fun createModel() {
        val context = RuntimeEnvironment.getApplication()
        for (store in listOf("hosts", "session_read_state", "session_cache")) {
            context.getSharedPreferences(store, Context.MODE_PRIVATE).edit().clear().commit()
        }
        application = MultipromptApplication()
        ReflectionHelpers.callInstanceMethod<Unit>(
            application, "attach",
            ReflectionHelpers.ClassParameter.from(Context::class.java, context),
        )
        application.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .putLong("last_check_ms", System.currentTimeMillis()).commit()
        model = MainViewModel(application).also { models.put("main", it) }
    }

    @After
    fun closeModel() {
        models.clear()
    }

    private fun multibot(
        activity: Long,
        working: Boolean,
        needsAttention: Boolean,
        waiting: Boolean,
        sessionName: String = name,
    ) = TmuxSession(
        hostId = host.id,
        name = sessionName,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = activity,
        preview = "I finished the change and pushed it.",
        outputActivityEpochSeconds = activity,
        replyAtEpochSeconds = activity,
        replyWaiting = waiting,
        multibotSessionId = sessionName,
        multibotAgent = "claude",
        multibotWorking = working,
        multibotNeedsAttention = needsAttention,
        multibotUpdatedAtMs = activity * 1000L,
    )

    private fun refresh(current: AppUiState, session: TmuxSession, final: Boolean = true): AppUiState {
        val resultClass = Class.forName("dev.multiprompt.companion.MainViewModel\$HostRefresh")
        val result = resultClass.getDeclaredConstructor(
            String::class.java, List::class.java, Map::class.java, String::class.java, PresentedHostKey::class.java,
        ).apply { isAccessible = true }.newInstance(host.id, listOf(session), emptyMap<String, Any>(), null, null)
        val apply = MainViewModel::class.java.getDeclaredMethod(
            "applyRefresh", AppUiState::class.java, List::class.java, Map::class.java, Map::class.java,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        return apply.invoke(
            model, current, listOf(host), mapOf(host.id to listOf(session)),
            mapOf(host.id to result), final,
        ) as AppUiState
    }

    private fun visibleKeys(state: AppUiState, bucket: SessionBucket, unreadOnly: Boolean = false): List<String> =
        SessionBucketFilter.visible(
            state.sessions, bucket, state.archivedSessionKeys, state.unreadSessionKeys, unreadOnly,
        ).map { SessionReadStore.key(it.hostId, it.name) }

    private fun inboxKeys(state: AppUiState): List<String> {
        val mutable = ReflectionHelpers.getField<MutableStateFlow<AppUiState>>(model, "_state")
        mutable.value = state
        val top = MainViewModel::class.java.getDeclaredMethod("inboxTopToBottom", AppUiState::class.java)
            .apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val ordered = top.invoke(model, state) as List<TmuxSession>
        return ordered.map { SessionReadStore.key(it.hostId, it.name) }
    }

    @Test
    fun inboxTopToBottomSkipsHibernatedAndReadChats() {
        val unread = multibot(now, working = false, needsAttention = false, waiting = true)
        val read = multibot(now + 1, working = false, needsAttention = false, waiting = true, sessionName = "read")
        val hibernated = multibot(
            now + 2, working = false, needsAttention = false, waiting = true, sessionName = "hibernated",
        ).copy(multibotArchived = true)
        val state = AppUiState(
            hosts = listOf(host),
            sessions = listOf(unread, read, hibernated),
            unreadSessionKeys = setOf(key),
            unreadOnly = true,
        )
        assertEquals(listOf(key), inboxKeys(state))
        assertEquals(listOf(key, SessionReadStore.key(host.id, "read")), inboxKeys(state.copy(unreadOnly = false)))
        assertEquals(
            listOf(SessionReadStore.key(host.id, "read"), key),
            inboxKeys(state.copy(unreadOnly = false, newestSessionsAtBottom = false)),
        )
        assertEquals(
            listOf(SessionReadStore.key(host.id, "hibernated")),
            inboxKeys(state.copy(sessionBucket = SessionBucket.ARCHIVE, unreadOnly = false)),
        )
    }

    @Test
    fun waitingMultibotSessionWakesBackWithUnreadWhenItNeedsAttention() {
        val done = multibot(now, working = false, needsAttention = false, waiting = true)
        application.sessionReadStore.archive(done)
        val archived = AppUiState(
            hosts = listOf(host),
            sessions = listOf(done),
            archivedSessionKeys = setOf(key),
            sessionBucket = SessionBucket.WAITING,
        )
        assertEquals(listOf(key), visibleKeys(archived, SessionBucket.WAITING))
        val asking = done.copy(
            lastActivityEpochSeconds = now + 5,
            outputActivityEpochSeconds = now + 5,
            replyAtEpochSeconds = now + 5,
            replyWaiting = false,
            multibotNeedsAttention = true,
        )
        val woke = refresh(archived, asking)
        assertFalse(key in woke.archivedSessionKeys)
        assertTrue(key in woke.unreadSessionKeys)
        assertEquals(listOf(key), visibleKeys(woke, SessionBucket.OPEN, unreadOnly = true))
        assertEquals(emptyList<String>(), visibleKeys(woke, SessionBucket.WAITING))
        assertEquals(1, woke.unreadCounts[key])
        assertEquals(null, application.sessionReadStore.archivedAt(asking))
        val refreshed = refresh(woke, asking)
        assertTrue(key in refreshed.unreadSessionKeys)
        assertEquals(1, refreshed.unreadCounts[key])
        application.sessionReadStore.markRead(asking)
        assertFalse(key in refresh(refreshed, asking).unreadSessionKeys)
    }

    @Test
    fun partialRefreshDoesNotLoseTheUnreadWakeOnTheFinalRefresh() {
        val done = multibot(now, working = false, needsAttention = false, waiting = true)
        application.sessionReadStore.archive(done)
        val archived = AppUiState(hosts = listOf(host), sessions = listOf(done), archivedSessionKeys = setOf(key))
        val asking = multibot(now + 5, working = false, needsAttention = true, waiting = false)
        val partial = refresh(archived, asking, final = false)
        assertFalse(key in partial.archivedSessionKeys)
        assertEquals(now, application.sessionReadStore.archivedAt(asking))
        val woke = refresh(partial, asking)
        assertTrue(key in woke.unreadSessionKeys)
        assertEquals(1, woke.unreadCounts[key])
        assertEquals(null, application.sessionReadStore.archivedAt(asking))
    }

    @Test
    fun doneMultibotSessionWakesOnReplyArrivingAfterTheArchive() {
        val done = multibot(now, working = false, needsAttention = false, waiting = true)
        application.sessionReadStore.archive(done)
        val archived = AppUiState(hosts = listOf(host), sessions = listOf(done), archivedSessionKeys = setOf(key))
        assertTrue(key in refresh(archived, done).archivedSessionKeys)
        val reply = done.copy(
            lastActivityEpochSeconds = now + 5,
            outputActivityEpochSeconds = now + 5,
            replyAtEpochSeconds = now + 5,
            multibotNeedsAttention = false,
        )
        val woke = refresh(archived, reply)
        assertFalse(key in woke.archivedSessionKeys)
        assertTrue(key in woke.unreadSessionKeys)
        assertEquals(listOf(key), visibleKeys(woke, SessionBucket.OPEN))
        assertEquals(emptyList<String>(), visibleKeys(woke, SessionBucket.WAITING))
    }

    @Test
    fun workingMultibotSessionStaysDoneUntilItFinishes() {
        val done = multibot(now, working = true, needsAttention = false, waiting = false)
        application.sessionReadStore.archive(done)
        val archived = AppUiState(hosts = listOf(host), sessions = listOf(done), archivedSessionKeys = setOf(key))
        val stayed = refresh(archived, done)
        assertTrue(key in stayed.archivedSessionKeys)
        assertTrue(key !in stayed.unreadSessionKeys)
        assertEquals(listOf(key), visibleKeys(stayed, SessionBucket.WAITING))
    }

    @Test
    fun permissionWakeKeepsDoneReadBoundaryEvenWhileWorkingWithAReminder() {
        val done = multibot(now, working = true, needsAttention = false, waiting = false)
        application.sessionReadStore.archiveUntil(done, Long.MAX_VALUE)
        val boundary = application.sessionReadStore.readAt(done)
        val archived = AppUiState(hosts = listOf(host), sessions = listOf(done), archivedSessionKeys = setOf(key))
        val asking = done.copy(multibotWaitingForPermission = true)
        val woke = refresh(archived, asking)
        assertFalse(key in woke.archivedSessionKeys)
        assertTrue(key in woke.unreadSessionKeys)
        assertEquals(boundary, application.sessionReadStore.readAt(asking))
        application.sessionReadStore.markRead(asking)
        assertTrue(key in refresh(woke, asking).unreadSessionKeys)
    }

    @Test
    fun explicitAlertsWakeDoneWithBlueDotsAcrossOriginsWorkingStateAndPartialRefreshes() {
        val done = multibot(now, working = true, needsAttention = false, waiting = false)
        for (origin in listOf("human", "background", "system", "cross_session")) {
            for (alert in listOf(done.copy(multibotEscalation = "notify"), done.copy(multibotBlockedReason = "Sign in again"))) {
                application.sessionReadStore.archiveUntil(done, Long.MAX_VALUE)
                val boundary = application.sessionReadStore.readAt(done)
                val archived = AppUiState(hosts = listOf(host), sessions = listOf(done), archivedSessionKeys = setOf(key))
                val asking = alert.copy(multibotLastTurnOrigin = origin)
                val partial = refresh(archived, asking, final = false)
                assertFalse(key in partial.archivedSessionKeys)
                assertTrue(key in partial.unreadSessionKeys)
                val woke = refresh(partial, asking)
                assertFalse(key in woke.archivedSessionKeys)
                assertTrue(key in woke.unreadSessionKeys)
                assertEquals(1, woke.unreadCounts[key])
                assertEquals(boundary, application.sessionReadStore.readAt(asking))
                application.sessionReadStore.markRead(asking)
                assertTrue(key in refresh(woke, asking).unreadSessionKeys)
            }
        }
    }

    @Test
    fun silentSuppressesBlueDotsAndDoneWakeUntilPermissionIsWaiting() {
        val done = multibot(now, working = false, needsAttention = false, waiting = true)
        application.sessionReadStore.archive(done)
        val archived = AppUiState(hosts = listOf(host), sessions = listOf(done), archivedSessionKeys = setOf(key))
        val silent = done.copy(
            multibotEscalation = "silent", multibotBlockedReason = "Quota reached", multibotNeedsAttention = true,
            multibotLastAssistantId = "new", replyAtEpochSeconds = now + 10,
        )
        application.sessionReadStore.markUnread(silent, preserveReadBoundary = true)
        val stayed = refresh(archived, silent)
        assertTrue(key in stayed.archivedSessionKeys)
        assertFalse(key in stayed.unreadSessionKeys)
        val asking = silent.copy(multibotWaitingForPermission = true, multibotWorking = true)
        val woke = refresh(stayed, asking)
        assertFalse(key in woke.archivedSessionKeys)
        assertTrue(key in woke.unreadSessionKeys)
    }

    @Test
    fun routineBackgroundTurnsHaveNoBlueDotEvenOutsideDone() {
        val done = multibot(now, working = false, needsAttention = false, waiting = true)
        for (origin in listOf("background", "system", "cross_session")) {
            val routine = done.copy(multibotLastTurnOrigin = origin, multibotLastAssistantId = "new")
            application.sessionReadStore.markUnread(routine, preserveReadBoundary = true)
            val state = refresh(AppUiState(hosts = listOf(host), sessions = listOf(done)), routine)
            assertFalse(key in state.unreadSessionKeys)
            assertTrue(key in refresh(state, routine.copy(multibotNeedsAttention = true)).unreadSessionKeys)
        }
    }

    @Test
    fun replyIdWakeAtTheSameTimestampIsUnreadWithoutMovingDoneBoundary() {
        val done = multibot(now, working = false, needsAttention = false, waiting = true)
            .copy(multibotLastAssistantId = "reply-1")
        application.sessionReadStore.archive(done)
        val archived = AppUiState(hosts = listOf(host), sessions = listOf(done), archivedSessionKeys = setOf(key))
        val reply = done.copy(multibotLastAssistantId = "reply-2")
        val woke = refresh(archived, reply)
        assertFalse(key in woke.archivedSessionKeys)
        assertTrue(key in woke.unreadSessionKeys)
        assertEquals(now, application.sessionReadStore.readAt(reply))
    }

    @Test
    fun routineCrossSessionReplyStaysDoneAcrossRepeatedRefreshes() {
        val done = multibot(now, working = false, needsAttention = false, waiting = true)
        application.sessionReadStore.archive(done)
        var state = AppUiState(hosts = listOf(host), sessions = listOf(done), archivedSessionKeys = setOf(key))
        val routine = done.copy(
            lastActivityEpochSeconds = now + 5, replyAtEpochSeconds = now + 5,
            multibotLastAssistantId = "routine", multibotLastTurnOrigin = "cross_session",
        )
        repeat(5) {
            state = refresh(state, routine)
            assertTrue(key in state.archivedSessionKeys)
            assertFalse(key in state.unreadSessionKeys)
        }
    }

    @Test
    fun unreadOnlyAndMultibotArchiveAgreeBetweenScreensAndInboxOrder() {
        val hibernatedKey = SessionReadStore.key(host.id, "hibernated")
        val hibernated = multibot(
            now, working = false, needsAttention = true, waiting = true, sessionName = "hibernated",
        ).copy(multibotArchived = true)
        val done = multibot(now, working = false, needsAttention = false, waiting = true, sessionName = "done")
        val state = AppUiState(
            hosts = listOf(host),
            sessions = listOf(done, hibernated),
            archivedSessionKeys = setOf(SessionReadStore.key(host.id, done.name)),
            unreadSessionKeys = setOf(hibernatedKey),
        )
        assertEquals(listOf(hibernatedKey), visibleKeys(state, SessionBucket.ARCHIVE, unreadOnly = true))
        assertEquals(listOf(hibernatedKey), visibleKeys(state, SessionBucket.ARCHIVE))
        assertEquals(emptyList<String>(), visibleKeys(state, SessionBucket.OPEN, unreadOnly = true))
        assertEquals(emptyList<String>(), visibleKeys(state, SessionBucket.OPEN))
        assertEquals(emptyList<String>(), visibleKeys(state, SessionBucket.DISSOLVED))
    }

    @Test
    fun aSingleChatUpdateDoesNotUseUpTheHostSeed() {
        val old = multibot(now, working = false, needsAttention = true, waiting = true)
        val state = refresh(AppUiState(hosts = listOf(host)), old)
        assertTrue(key in state.unreadSessionKeys)
        application.sessionReadStore.seedHostHistoryRead(host.id, listOf(old))
        assertFalse(key in refresh(state, old).unreadSessionKeys)
    }

    @Test
    fun returningToTheAppReadsTheOpenChatButKeepsAManualUnreadMark() {
        val read = multibot(now, working = false, needsAttention = false, waiting = true)
        application.sessionReadStore.markRead(read)
        val reply = read.copy(multibotLastAssistantId = "reply", multibotLastAssistantMs = (now + 5) * 1000L)
        val opened = AppUiState(hosts = listOf(host), sessions = listOf(read), readerSession = read)
        val background = refresh(opened, reply)
        assertTrue(key in background.unreadSessionKeys)

        val mutable = ReflectionHelpers.getField<MutableStateFlow<AppUiState>>(model, "_state")
        mutable.value = background.copy(hosts = emptyList())
        model.onResume()
        assertFalse(key in model.state.value.unreadSessionKeys)
        assertFalse(application.sessionReadStore.isUnread(reply))

        model.onPause()
        model.markSessionUnread(reply)
        model.onResume()
        assertTrue(key in model.state.value.unreadSessionKeys)
        model.onPause()
    }
}
