package dev.multiprompt.companion.reader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotQueueSnapshotTest {
    @Test fun helloAsksForQueueSnapshots() {
        val hello = JSONObject(MultibotProtocol.encodeRequest(MultibotProtocol.Request.Hello("android")))
        assertEquals("hello", hello.getString("op"))
        assertEquals("android", hello.getString("client_version"))
        assertTrue(hello.getBoolean("queue_snapshots"))
    }

    @Test fun queueSnapshotParsesItemsOldestFirst() {
        val snapshot = MultibotProtocol.decodeEvent(
            """{"event":"prompt_queue_snapshot","session_id":"s1","items":[{"message_id":"q-1","preview":"First"},{"message_id":"q-2","preview":"Second"}]}""")
        assertEquals(MultibotProtocol.Event.PromptQueueSnapshot("s1", listOf(
            MultibotQueuedPrompt("q-1", "First"),
            MultibotQueuedPrompt("q-2", "Second"),
        )), snapshot)
    }

    @Test fun queueSnapshotWithNoItemsParsesEmpty() {
        val empty = MultibotProtocol.decodeEvent("""{"event":"prompt_queue_snapshot","session_id":"s1","items":[]}""")
        assertEquals(MultibotProtocol.Event.PromptQueueSnapshot("s1", emptyList()), empty)
        val absent = MultibotProtocol.decodeEvent("""{"event":"prompt_queue_snapshot","session_id":"s1"}""")
        assertEquals(MultibotProtocol.Event.PromptQueueSnapshot("s1", emptyList()), absent)
        val bare = MultibotProtocol.decodeEvent("""{"event":"prompt_queue_snapshot","session_id":"s1","items":[{"message_id":"q-3"}]}""")
        assertEquals(MultibotProtocol.Event.PromptQueueSnapshot("s1", listOf(MultibotQueuedPrompt("q-3", ""))), bare)
    }

    @Test fun queuedPromptStatusCarriesItsPreview() {
        val queued = MultibotProtocol.decodeEvent(
            """{"event":"prompt_status","session_id":"s1","message_id":"q-1","status":"queued","preview":"Write the changelog"}""") as MultibotProtocol.Event.PromptStatus
        assertEquals("q-1", queued.messageId)
        assertEquals("Write the changelog", queued.preview)
        val settled = MultibotProtocol.decodeEvent("""{"event":"prompt_status","session_id":"s1","message_id":"q-1","status":"sent"}""") as MultibotProtocol.Event.PromptStatus
        assertNull(settled.preview)
    }

    @Test fun snapshotReplacesEveryLocalRow() {
        val local = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-1", "Stale row"))
            .queueMultibot(MultibotQueuedPrompt("q-2", "Still queued"))
        val replaced = local.replaceQueuedMultibot(listOf(
            MultibotQueuedPrompt("q-2", "Still queued"),
            MultibotQueuedPrompt("q-3", "Queued on the laptop"),
        ))
        assertEquals(listOf(MultibotQueuedPrompt("q-2", "Still queued"), MultibotQueuedPrompt("q-3", "Queued on the laptop")), replaced.multibotQueued)
        assertSame(local, local.replaceQueuedMultibot(local.multibotQueued))
    }

    @Test fun snapshotKeepsFullLocalTextForTruncatedPreviews() {
        val local = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-1", "Write the release note for MBRU-381"))
            .queueMultibot(MultibotQueuedPrompt("q-2", "Keep my full text here"))
            .queueMultibot(MultibotQueuedPrompt("q-3", "Short one"))
        val replaced = local.replaceQueuedMultibot(listOf(
            MultibotQueuedPrompt("q-1", "Write the release…"),
            MultibotQueuedPrompt("q-2", ""),
            MultibotQueuedPrompt("q-3", "A sharper preview"),
        ))
        assertEquals(listOf(
            MultibotQueuedPrompt("q-1", "Write the release note for MBRU-381"),
            MultibotQueuedPrompt("q-2", "Keep my full text here"),
            MultibotQueuedPrompt("q-3", "A sharper preview"),
        ), replaced.multibotQueued)
    }

    @Test fun emptySnapshotClearsEveryStaleRow() {
        val local = ChatHistory("s", multibotHostId = "h")
            .queueMultibot(MultibotQueuedPrompt("q-1", "Stale row"))
            .queueMultibot(MultibotQueuedPrompt("q-2", "Also gone"))
        assertTrue(local.replaceQueuedMultibot(emptyList()).multibotQueued.isEmpty())
        assertTrue(ChatHistory("s", multibotHostId = "h").replaceQueuedMultibot(emptyList()).multibotQueued.isEmpty())
    }
}
