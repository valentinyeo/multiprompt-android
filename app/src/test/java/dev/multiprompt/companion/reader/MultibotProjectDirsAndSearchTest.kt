package dev.multiprompt.companion.reader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultibotProjectDirsAndSearchTest {
    private fun event(json: String) = MultibotProtocol.decodeEvent(json)

    @Test fun listProjectDirsSendsTheRustWireShape() {
        val line = MultibotProtocol.encodeRequest(MultibotProtocol.Request.ListProjectDirs)
        assertEquals("{\"op\":\"list_project_dirs\"}", line.trim())
        assertTrue(line.endsWith("\n"))
        val json = JSONObject(line)
        assertEquals("list_project_dirs", json.getString("op"))
        assertEquals(1, json.length())
    }

    @Test fun projectDirsDecodesTheDaemonListing() {
        val dirs = event("""{"event":"project_dirs","directories":["/home/me/projects/api","/home/me/code/app"]}""") as MultibotProtocol.Event.ProjectDirs
        assertEquals(listOf("/home/me/projects/api", "/home/me/code/app"), dirs.directories)
        val empty = event("""{"event":"project_dirs"}""") as MultibotProtocol.Event.ProjectDirs
        assertTrue(empty.directories.isEmpty())
    }

    @Test fun searchHistorySendsEveryRustField() {
        val request = MultibotProtocol.Request.SearchHistory("req-1", "s1", "/p.jsonl", "claude", "needle")
        val json = JSONObject(MultibotProtocol.encodeRequest(request))
        assertEquals("search_history", json.getString("op"))
        assertEquals("req-1", json.getString("request_id"))
        assertEquals("s1", json.getString("session_id"))
        assertEquals("/p.jsonl", json.getString("source_path"))
        assertEquals("claude", json.getString("agent"))
        assertEquals("needle", json.getString("query"))
        assertEquals(6, json.length())
    }

    @Test fun searchResultsDecodeHitsAndTruncation() {
        val results = event("""{"event":"search_results","request_id":"req-1","session_id":"s1","hits":[{"message_id":"m-rich","byte_offset":10,"snippet":"needle found","role":"assistant"},{"message_id":"m-2","byte_offset":0}],"truncated":true}""") as MultibotProtocol.Event.SearchResults
        assertEquals("req-1", results.requestId)
        assertEquals("s1", results.sessionId)
        assertTrue(results.truncated)
        assertEquals(
            listOf(
                MultibotSearchHit("m-rich", 10, "needle found", "assistant"),
                MultibotSearchHit("m-2", 0),
            ),
            results.hits,
        )
        val bare = event("""{"event":"search_results","request_id":"r2","session_id":"s2","hits":[]}""") as MultibotProtocol.Event.SearchResults
        assertFalse(bare.truncated)
        assertTrue(bare.hits.isEmpty())
    }

    @Test fun unknownEventsStaysSeparateFromSearchResults() {
        assertTrue(event("""{"event":"project_directories"}""") is MultibotProtocol.Event.Unknown)
    }
}
