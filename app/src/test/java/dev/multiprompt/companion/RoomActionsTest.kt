package dev.multiprompt.companion

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelStore
import dev.multiprompt.companion.model.HostBackend
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.room.RoomAccess
import dev.multiprompt.companion.room.RoomEntry
import dev.multiprompt.companion.room.RoomEvent
import dev.multiprompt.companion.room.RoomMemberEntry
import dev.multiprompt.companion.room.RoomPage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RoomActionsTest {
    private val models = ViewModelStore()
    private lateinit var model: MainViewModel
    private lateinit var state: MutableStateFlow<AppUiState>
    private var failure: Throwable? = null
    private val host = HostProfile("host", "Hetzner", "example.com", username = "user", backend = HostBackend.MULTIBOT)
    private val calls = mutableListOf<String>()

    private val members = listOf(
        RoomMemberEntry("s-1", "poteto", "HT Product Lead", "claude"),
        RoomMemberEntry("s-2", "design", "SF Design Lead", "codex"),
    )

    private val rooms: RoomAccess = object : RoomAccess {
        override fun native(host: HostProfile) = true
        override suspend fun load(host: HostProfile, accountId: String) = listOf(launch())
        override suspend fun page(host: HostProfile, accountId: String, roomId: String, limit: Int): RoomPage {
            calls += "page:$roomId"
            failure?.let { throw it }
            return RoomPage(listOf(RoomEvent(1, "human", "Ship it", null, id = "m-1")), 0L)
        }
        override suspend fun post(host: HostProfile, accountId: String, roomId: String, text: String) {
            calls += "post:$roomId:$text"
            failure?.let { throw it }
        }
        override suspend fun create(host: HostProfile, name: String, memberSessionIds: List<String>): RoomEntry {
            calls += "create:$name:${memberSessionIds.joinToString(",")}"
            failure?.let { throw it }
            return RoomEntry("r-2", name, 9_000, members.take(memberSessionIds.size), hostId = host.id)
        }
        override suspend fun update(host: HostProfile, roomId: String, name: String?, memberSessionIds: List<String>): RoomEntry {
            calls += "update:$roomId:$name:${memberSessionIds.joinToString(",")}"
            failure?.let { throw it }
            return RoomEntry(roomId, name ?: "Launch", 9_000, members.take(memberSessionIds.size), hostId = host.id)
        }
        override suspend fun delete(host: HostProfile, roomId: String) {
            calls += "delete:$roomId"
            failure?.let { throw it }
        }
    }

    private fun launch() = RoomEntry("r-1", "Launch", 5_000, members, hostId = host.id)

    private fun advance(ms: Long) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    @Before fun setup() {
        val app = MultipromptApplication()
        ReflectionHelpers.callInstanceMethod<Unit>(app, "attach",
            ReflectionHelpers.ClassParameter.from(Context::class.java, RuntimeEnvironment.getApplication()))
        app.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
            .putLong("last_check_ms", System.currentTimeMillis()).commit()
        model = MainViewModel(app).also { models.put("main", it) }
        model.roomAccess = rooms
        state = ReflectionHelpers.getField(model, "_state")
        state.value = AppUiState(hosts = listOf(host), rooms = listOf(launch()))
        advance(0)
    }

    @After fun teardown() {
        models.clear()
    }

    @Test fun theOpenRoomLoadsItsNativeHistoryOnce() {
        model.openRoom("r-1")
        advance(50)
        assertTrue(calls.contains("page:r-1"))
        assertEquals(listOf("Ship it"), state.value.roomEvents.map { it.text })
        assertEquals("r-1", state.value.roomId)
        assertEquals("host", state.value.roomHostId)
    }

    @Test fun openingTheSameHistoryTwiceNeverDoublesAMessage() {
        model.openRoom("r-1")
        advance(50)
        model.loadOlderRoomEvents()
        advance(50)
        model.loadOlderRoomEvents()
        advance(50)
        assertEquals(1, calls.count { it == "page:r-1" })
        assertEquals(1, state.value.roomEvents.size)
    }

    @Test fun sendingGoesStraightToTheDaemonAndClearsTheSendingFlag() {
        model.openRoom("r-1")
        advance(50)
        model.sendRoomMessage("/review hello @design")
        advance(50)
        assertTrue(calls.contains("post:r-1:/review hello @design"))
        assertTrue(!state.value.roomSending)
        assertEquals(1, state.value.roomSent)
        assertEquals(1, model.slashSkillUsage.usage.value.getValue("review").count)
    }

    @Test fun aFailedSendClearsTheSendingFlagAndExplainsItself() {
        model.openRoom("r-1")
        advance(50)
        failure = dev.multiprompt.companion.room.RoomFailure("room_request_failed")
        model.sendRoomMessage("/review hello")
        advance(50)
        assertTrue(!state.value.roomSending)
        assertNotNull(state.value.roomEventsError)
        assertTrue(model.slashSkillUsage.usage.value.isEmpty())
    }

    @Test fun closingTheRoomClearsTheThreadButKeepsTheList() {
        model.openRoom("r-1")
        advance(50)
        model.closeRoom()
        assertNull(state.value.roomId)
        assertNull(state.value.roomHostId)
        assertTrue(state.value.roomEvents.isEmpty())
        assertEquals(listOf("r-1"), state.value.rooms.map { it.id })
    }

    @Test fun creatingARoomOpensItAndAddsItToTheList() {
        model.openRoomEditor(null)
        assertEquals("host", state.value.roomEditor?.hostId)
        assertNull(state.value.roomEditor?.roomId)
        model.createRoom("Money", listOf("s-1"))
        advance(50)
        assertTrue(calls.contains("create:Money:s-1"))
        assertNull(state.value.roomEditor)
        assertEquals(listOf("r-2", "r-1"), state.value.rooms.map { it.id })
        assertEquals("r-2", state.value.roomId)
    }

    @Test fun aRoomWithoutANameIsRefusedBeforeAnyCall() {
        model.openRoomEditor(null)
        model.createRoom("   ", listOf("s-1"))
        advance(50)
        assertTrue(calls.isEmpty())
        assertNotNull(state.value.roomEditorError)
        assertNotNull(state.value.roomEditor)
    }

    @Test fun aRoomWithoutChatsIsRefusedBeforeAnyCall() {
        model.openRoomEditor(null)
        model.createRoom("Launch", emptyList())
        advance(50)
        assertTrue(calls.isEmpty())
        assertNotNull(state.value.roomEditorError)
    }

    @Test fun aCreateTheDaemonRefusesKeepsTheEditorOpenWithItsReason() {
        model.openRoomEditor(null)
        failure = dev.multiprompt.companion.room.RoomFailure("room_request_failed")
        model.createRoom("Money", listOf("s-1"))
        advance(50)
        assertNotNull(state.value.roomEditor)
        assertNotNull(state.value.roomEditorError)
        assertTrue(!state.value.roomEditorSaving)
    }

    @Test fun editingAnOpenRoomRenamesItAndSavesItsMembers() {
        model.openRoomEditor("r-1")
        assertEquals(listOf("s-1", "s-2"), state.value.roomEditor?.members)
        assertEquals("Launch", state.value.roomEditor?.name)
        model.updateRoom("Money", listOf("s-1"))
        advance(50)
        assertTrue(calls.contains("update:r-1:Money:s-1"))
        assertEquals("Money", state.value.rooms.first { it.id == "r-1" }.name)
        assertNull(state.value.roomEditor)
    }

    @Test fun deletingTheOpenRoomClosesItAndDropsTheRow() {
        model.openRoom("r-1")
        advance(50)
        model.openRoomEditor("r-1")
        model.deleteRoom()
        advance(50)
        assertTrue(calls.contains("delete:r-1"))
        assertTrue(state.value.rooms.isEmpty())
        assertNull(state.value.roomId)
        assertNull(state.value.roomEditor)
    }

    @Test fun theEditorListsOnlyLiveMultibotChatsOnItsHost() {
        state.value = state.value.copy(
            sessions = listOf(
                TmuxSession("host", "live", 1, 0, 1, title = "HT Product Lead", multibotSessionId = "s-1", multibotAgent = "claude"),
                TmuxSession("host", "codeworker", 1, 0, 1, title = "Shell", multibotSessionId = "s-2", multibotAgent = "shell"),
                TmuxSession("host", "archived", 1, 0, 1, title = "Old", multibotSessionId = "s-3", multibotAgent = "claude", multibotArchived = true),
                TmuxSession("other", "elsewhere", 1, 0, 1, title = "Other", multibotSessionId = "s-4", multibotAgent = "claude"),
            ),
        )
        model.openRoomEditor(null)
        assertEquals(listOf("s-1"), state.value.roomEditor?.candidates?.map { it.sessionId })
        assertEquals(listOf("HT Product Lead"), state.value.roomEditor?.candidates?.map { it.name })
    }

    @Test fun theEditorIsClosedAgainOnDismiss() {
        model.openRoomEditor(null)
        assertNotNull(state.value.roomEditor)
        model.dismissRoomEditor()
        assertNull(state.value.roomEditor)
        assertNull(state.value.roomEditorError)
    }
}
