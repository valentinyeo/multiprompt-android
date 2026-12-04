package dev.multiprompt.companion.data

import dev.multiprompt.companion.SessionBucket
import dev.multiprompt.companion.account.AccountLayout
import dev.multiprompt.companion.account.AccountTab
import dev.multiprompt.companion.account.LocalHibernation
import dev.multiprompt.companion.account.MultibotLocalState
import dev.multiprompt.companion.account.MultibotSyncApply
import dev.multiprompt.companion.account.MultibotSyncExport
import dev.multiprompt.companion.account.SyncEntity
import dev.multiprompt.companion.account.SyncLocalSession
import dev.multiprompt.companion.account.SyncLocalState
import dev.multiprompt.companion.account.SyncSessionValue
import dev.multiprompt.companion.account.SyncSnapshot
import dev.multiprompt.companion.model.HostProfile
import dev.multiprompt.companion.model.TmuxSession
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MBRU-407. Three lifecycle actions, three destinations:
 * Done -> WAITING, Hibernate -> ARCHIVE, Dissolve -> DISSOLVED. None may overlap.
 */
class SessionLifecycleRegressionTest {
    private val now = 1_000_000L
    private val host = HostProfile("v", "Hetzner", "vps", username = "valentin", keySecretId = "key")
    private val canonical = "hetzner:shell:work"

    private fun chat(name: String = "work", archived: Boolean = false, killProcess: Boolean = false) = TmuxSession(
        hostId = host.id,
        name = name,
        windows = 1,
        attachedClients = 0,
        lastActivityEpochSeconds = 10,
        multibotSessionId = "mb-$name",
        multibotArchived = archived,
        multibotArchiveKillProcess = killProcess,
    )

    private fun key(session: TmuxSession) = SessionReadStore.key(session.hostId, session.name)

    private fun localSession(
        hibernatedIndefinitely: Boolean = false,
        hibernatedRemindAtMs: Long? = null,
        reminderNote: String? = null,
        hibernateWakeOnReply: Boolean = false,
        wokeAtMs: Long? = null,
        dissolvedAtMs: Long? = null,
    ) = SyncLocalSession(
        key = canonical,
        workspaceName = null,
        groupName = null,
        pinned = false,
        muted = false,
        face = null,
        lastUsedMs = 0,
        lastInputMs = null,
        visits = emptyList(),
        hibernatedIndefinitely = hibernatedIndefinitely,
        hibernatedRemindAtMs = hibernatedRemindAtMs,
        reminderNote = reminderNote,
        hibernateWakeOnReply = hibernateWakeOnReply,
        wokeAtMs = wokeAtMs,
        dissolvedAtMs = dissolvedAtMs,
        lifecycleOwned = true,
    )

    private fun dissolved(atMs: Long = now) = SessionLifecycle(dissolvedAtMs = atMs)

    private fun hibernatingIndefinitely() = SessionLifecycle(hibernatedIndefinitely = true)

    private fun hibernatingUntil(atMs: Long) = SessionLifecycle(remindAtMs = atMs)

    // --- Dissolve -----------------------------------------------------------------

    @Test
    fun dissolvingAChatLandsInDissolvedAndNeverInHibernated() {
        val session = chat()
        val lifecycle = dissolved()
        assertEquals(
            SessionBucket.DISSOLVED,
            SessionBucketFilter.bucketOf(session, archivedKeys = emptySet(), lifecycle = lifecycle, nowMs = now),
        )
        assertFalse(SessionBucketFilter.inBucket(session, SessionBucket.ARCHIVE, emptySet(), lifecycle = lifecycle, nowMs = now))
        assertFalse(SessionBucketFilter.inBucket(session, SessionBucket.WAITING, emptySet(), lifecycle = lifecycle, nowMs = now))
        assertFalse(SessionBucketFilter.inBucket(session, SessionBucket.OPEN, emptySet(), lifecycle = lifecycle, nowMs = now))
    }

    @Test
    fun dissolveWinsOverAHibernateThatIsStillRunning() {
        val session = chat()
        val lifecycle = SessionLifecycle(hibernatedIndefinitely = true, dissolvedAtMs = now)
        assertEquals(
            SessionBucket.DISSOLVED,
            SessionBucketFilter.bucketOf(session, archivedKeys = setOf(key(session)), hibernatedKeys = setOf(key(session)), lifecycle = lifecycle, nowMs = now),
        )
    }

    @Test
    fun aChatTheDesktopKilledOnArchiveIsDissolvedNotHibernated() {
        val session = chat(archived = true, killProcess = true)
        assertEquals(SessionBucket.DISSOLVED, SessionBucketFilter.bucketOf(session, emptySet(), nowMs = now))
    }

    @Test
    fun dissolvingExportsDissolvedAtMsAndNoHibernationFields() {
        val snapshot = MultibotSyncExport.snapshot(
            SyncSnapshot.EMPTY,
            SyncLocalState(hosts = emptyList(), sessions = listOf(localSession(dissolvedAtMs = now))),
            now,
        )
        val exported = snapshot.sessionMeta.getValue(canonical).liveObject()!!
        assertEquals(now, exported.getLong("dissolved_at_ms"))
        assertEquals(false, exported.getBoolean("hibernated_indefinitely"))
        assertFalse(exported.has("remind_at_ms"))
        assertFalse(exported.has("reminder_note"))

        val value = SyncSessionValue.read(snapshot.sessionMeta.getValue(canonical))!!
        assertEquals(now, value.dissolvedAtMs)
        assertTrue(value.lifecycle().dissolved)
        assertFalse(value.isHibernatedAt(now))
    }

    @Test
    fun restoringADissolvedChatClearsDissolvedAtMsOnTheDesktop() {
        val snapshot = MultibotSyncExport.snapshot(
            SyncSnapshot.EMPTY,
            SyncLocalState(hosts = emptyList(), sessions = listOf(localSession(dissolvedAtMs = null))),
            now,
        )
        val exported = snapshot.sessionMeta.getValue(canonical).liveObject()!!
        assertFalse(exported.has("dissolved_at_ms"))
        assertFalse(SyncSessionValue.read(snapshot.sessionMeta.getValue(canonical))!!.lifecycle().dissolved)
    }

    @Test
    fun anExportWithNoLocalRecordLeavesTheDesktopHibernateFieldsAlone() {
        val remote = SyncSnapshot(
            sessionMeta = mapOf(
                "hetzner:shell:work" to SyncEntity(
                    "hetzner:shell:work",
                    now,
                    null,
                    JSONObject()
                        .put("hibernated_indefinitely", true)
                        .put("remind_at_ms", now + 1_000)
                        .put("hibernate_wake_on_reply", true)
                        .put("reminder_note", "from desktop"),
                ),
            ),
        )
        val exported = MultibotSyncExport.snapshot(
            remote,
            SyncLocalState(hosts = emptyList(), sessions = listOf(localSession().copy(lifecycleOwned = false))),
            now + 10,
        )
        val value = exported.sessionMeta.getValue("hetzner:shell:work").liveObject()!!
        assertEquals(true, value.getBoolean("hibernated_indefinitely"))
        assertEquals(now + 1_000, value.getLong("remind_at_ms"))
        assertEquals(true, value.getBoolean("hibernate_wake_on_reply"))
        assertEquals("from desktop", value.getString("reminder_note"))
    }

    // --- Hibernate ----------------------------------------------------------------

    @Test
    fun hibernatingIndefinitelyLandsInHibernatedAndNeverInDone() {
        val session = chat()
        val lifecycle = hibernatingIndefinitely()
        assertEquals(
            SessionBucket.ARCHIVE,
            SessionBucketFilter.bucketOf(session, archivedKeys = setOf(key(session)), lifecycle = lifecycle, nowMs = now),
        )
        assertFalse(SessionBucketFilter.inBucket(session, SessionBucket.WAITING, setOf(key(session)), lifecycle = lifecycle, nowMs = now))
        assertFalse(SessionBucketFilter.inBucket(session, SessionBucket.OPEN, emptySet(), lifecycle = lifecycle, nowMs = now))
        assertFalse(SessionBucketFilter.inBucket(session, SessionBucket.DISSOLVED, emptySet(), lifecycle = lifecycle, nowMs = now))
    }

    @Test
    fun hibernatingUntilALaterTimeLandsInHibernatedAndNeverInDone() {
        val session = chat()
        val lifecycle = hibernatingUntil(now + 60_000)
        assertEquals(SessionBucket.ARCHIVE, SessionBucketFilter.bucketOf(session, setOf(key(session)), lifecycle = lifecycle, nowMs = now))
        assertFalse(SessionBucketFilter.inBucket(session, SessionBucket.WAITING, setOf(key(session)), lifecycle = lifecycle, nowMs = now))
    }

    @Test
    fun aTimedHibernateWakesOnItsOwnOnceTheTimePasses() {
        val session = chat()
        val lifecycle = hibernatingUntil(now - 1)
        assertFalse(lifecycle.isHibernating(now))
        assertEquals(SessionBucket.WAITING, SessionBucketFilter.bucketOf(session, setOf(key(session)), lifecycle = lifecycle, nowMs = now))
    }

    @Test
    fun hibernateWithWakeOnReplyAndANoteExportsDesktopSchemaFields() {
        val snapshot = MultibotSyncExport.snapshot(
            SyncSnapshot.EMPTY,
            SyncLocalState(
                hosts = emptyList(),
                sessions = listOf(localSession(
                    hibernatedIndefinitely = true,
                    hibernatedRemindAtMs = now + 5_000,
                    reminderNote = "waiting on review",
                    hibernateWakeOnReply = true,
                )),
            ),
            now,
        )
        val value = snapshot.sessionMeta.getValue(canonical).liveObject()!!
        assertEquals(true, value.getBoolean("hibernated_indefinitely"))
        assertEquals(now + 5_000, value.getLong("remind_at_ms"))
        assertEquals(true, value.getBoolean("hibernate_wake_on_reply"))
        assertEquals("waiting on review", value.getString("reminder_note"))
        assertFalse(value.has("dissolved_at_ms"))

        val readBack = SyncSessionValue.read(snapshot.sessionMeta.getValue(canonical))!!
        assertTrue(readBack.lifecycle().hibernatedIndefinitely)
        assertTrue(readBack.lifecycle().hibernateWakeOnReply)
        assertEquals("waiting on review", readBack.lifecycle().reminderNote)
        assertFalse(readBack.lifecycle().dissolved)
    }

    @Test
    fun theLocalLifecycleRecordReachesTheDesktopExport() {
        val layout = AccountLayout(
            1,
            listOf("App"),
            listOf(AccountTab("work", "work", 0, "App")),
        )
        val local = MultibotLocalState.build(
            layout = layout,
            profiles = listOf(host),
            mapping = mapOf(0 to host),
            sessions = listOf(chat()),
            pinnedKeys = emptyList(),
            hibernations = mapOf(
                key(chat()) to LocalHibernation(
                    indefinitely = true,
                    note = "do not wake",
                    wakeOnReply = true,
                    dissolvedAtMs = now,
                ),
            ),
        )
        val snapshot = MultibotSyncExport.snapshot(SyncSnapshot.EMPTY, local, now)
        val value = snapshot.sessionMeta.getValue(canonical).liveObject()!!
        assertEquals(true, value.getBoolean("hibernated_indefinitely"))
        assertEquals(true, value.getBoolean("hibernate_wake_on_reply"))
        assertEquals("do not wake", value.getString("reminder_note"))
        assertEquals(now, value.getLong("dissolved_at_ms"))
    }

    @Test
    fun wakingAHibernatedChatClearsTheHibernationAndReturnsItToOpen() {
        val session = chat()
        val woken = SessionLifecycle(hibernatedIndefinitely = true, remindAtMs = now + 5_000, hibernateWakeOnReply = true, reminderNote = "why")
            .wake(now)
        assertFalse(woken.hibernatedIndefinitely)
        assertNull(woken.remindAtMs)
        assertFalse(woken.hibernateWakeOnReply)
        assertNull(woken.reminderNote)
        assertEquals(now, woken.wokeAtMs)
        assertEquals(SessionBucket.OPEN, SessionBucketFilter.bucketOf(session, emptySet(), lifecycle = woken, nowMs = now))
    }

    @Test
    fun wakingKeepsDoneChatsInDone() {
        val session = chat()
        val woken = SessionLifecycle.NONE.wake(now)
        assertEquals(SessionBucket.WAITING, SessionBucketFilter.bucketOf(session, setOf(key(session)), lifecycle = woken, nowMs = now))
    }

    @Test
    fun wakingADissolvedChatIsNotWakingItIntoHibernated() {
        val session = chat()
        val wokenNow = dissolved().copy(dissolvedAtMs = null).wake(now)
        assertNull(wokenNow.dissolvedAtMs)
        assertEquals(SessionBucket.OPEN, SessionBucketFilter.bucketOf(session, emptySet(), lifecycle = wokenNow, nowMs = now))
    }

    // --- Restore ------------------------------------------------------------------

    @Test
    fun restoringADissolvedChatClearsDissolvedAtAndReturnsItToOpen() {
        val session = chat()
        val restored = dissolved().copy(dissolvedAtMs = null)
        assertFalse(restored.dissolved)
        assertTrue(restored.hasNothingLeft())
        assertEquals(SessionBucket.OPEN, SessionBucketFilter.bucketOf(session, emptySet(), lifecycle = restored, nowMs = now))
    }

    @Test
    fun dissolveRoundTripsThroughJsonSoRestoreCanClearIt() {
        val raw = dissolved().toJson()
        val parsed = SessionLifecycle.parse(raw)!!
        assertEquals(now, parsed.dissolvedAtMs)
        val cleared = parsed.copy(dissolvedAtMs = null)
        assertFalse(SessionLifecycle.parse(cleared.toJson())!!.dissolved)
    }

    @Test
    fun lifecycleJsonCarriesEveryDesktopField() {
        val lifecycle = SessionLifecycle(
            hibernatedIndefinitely = true,
            remindAtMs = 42L,
            hibernateWakeOnReply = true,
            reminderNote = "note",
            wokeAtMs = 43L,
            dissolvedAtMs = 44L,
        )
        val json = JSONObject(lifecycle.toJson())
        assertEquals(true, json.getBoolean("hibernated_indefinitely"))
        assertEquals(42L, json.getLong("remind_at_ms"))
        assertEquals(true, json.getBoolean("hibernate_wake_on_reply"))
        assertEquals("note", json.getString("reminder_note"))
        assertEquals(43L, json.getLong("woke_at_ms"))
        assertEquals(44L, json.getLong("dissolved_at_ms"))
        assertEquals(lifecycle, SessionLifecycle.parse(json.toString())!!)
    }

    @Test
    fun noteIsTrimmedAndCappedAtTwoHundredCharacters() {
        assertEquals("why", SessionLifecycle.cleanNote("  why  "))
        assertNull(SessionLifecycle.cleanNote("   "))
        assertNull(SessionLifecycle.cleanNote(null))
        assertEquals(200, SessionLifecycle.cleanNote("x".repeat(500))!!.length)
    }

    // --- Four-state partition -----------------------------------------------------

    @Test
    fun theFourBucketsPartitionEveryLifecycleCombination() {
        val session = chat()
        val key = key(session)
        val buckets = SessionBucket.entries
        val flags = listOf(false, true)
        var checked = 0
        for (isDissolved in flags) {
            for (isHibernated in flags) {
                for (isWaiting in flags) {
                    for (isArchivedOnDesktop in flags) {
                        for (killsProcess in flags) {
                            val lifecycle = SessionLifecycle(
                                hibernatedIndefinitely = isHibernated,
                                dissolvedAtMs = if (isDissolved) now else null,
                            )
                            val archivedKeys = if (isWaiting) setOf(key) else emptySet()
                            val desktop = session.copy(
                                multibotArchived = isArchivedOnDesktop,
                                multibotArchiveKillProcess = isArchivedOnDesktop && killsProcess,
                            )
                            val matching = buckets.filter { bucket ->
                                SessionBucketFilter.inBucket(desktop, bucket, archivedKeys, lifecycle = lifecycle, nowMs = now)
                            }
                            assertEquals(
                                "dissolved=$isDissolved hibernated=$isHibernated waiting=$isWaiting desktop=$isArchivedOnDesktop kill=$killsProcess",
                                listOf(SessionBucketFilter.bucketOf(desktop, archivedKeys, lifecycle = lifecycle, nowMs = now)),
                                matching,
                            )
                            val expected = when {
                                isDissolved || (isArchivedOnDesktop && killsProcess) -> SessionBucket.DISSOLVED
                                isHibernated || isArchivedOnDesktop -> SessionBucket.ARCHIVE
                                isWaiting -> SessionBucket.WAITING
                                else -> SessionBucket.OPEN
                            }
                            assertEquals(expected, matching.single())
                            checked++
                        }
                    }
                }
            }
        }
        assertEquals(32, checked)
    }

    @Test
    fun visibleKeepsEachChatInExactlyOneBucket() {
        val open = chat("open")
        val done = chat("done")
        val hibernated = chat("hibernated")
        val dissolvedChat = chat("dissolved")
        val all = listOf(open, done, hibernated, dissolvedChat)
        val archivedKeys = setOf(key(done))
        val lifecycles = mapOf(
            key(hibernated) to hibernatingIndefinitely(),
            key(dissolvedChat) to dissolved(),
        )
        fun visible(bucket: SessionBucket) = SessionBucketFilter.visible(
            sessions = all,
            bucket = bucket,
            archivedKeys = archivedKeys,
            unreadKeys = emptySet(),
            unreadOnly = false,
            dissolvedKeys = lifecycles.filterValues { it.dissolved }.keys,
            nowMs = now,
            lifecycle = { lifecycles[key(it)] },
        )
        assertEquals(listOf(open), visible(SessionBucket.OPEN))
        assertEquals(listOf(done), visible(SessionBucket.WAITING))
        assertEquals(listOf(hibernated), visible(SessionBucket.ARCHIVE))
        assertEquals(listOf(dissolvedChat), visible(SessionBucket.DISSOLVED))
        assertEquals(all.size, SessionBucket.entries.sumOf { visible(it).size })
    }

    // --- Desktop sync -------------------------------------------------------------

    @Test
    fun desktopLifecycleReachesAndroidThroughApply() {
        val remote = chat()
        val snapshot = SyncSnapshot(
            sessionMeta = mapOf(
                "v:claude:work" to SyncEntity(
                    "v:claude:work",
                    now,
                    null,
                    JSONObject()
                        .put("hibernated_indefinitely", true)
                        .put("hibernate_wake_on_reply", true)
                        .put("reminder_note", "waiting"),
                ),
            ),
        )
        val applied = MultibotSyncApply.apply(
            merged = snapshot,
            profiles = listOf(host),
            layout = null,
            mapping = mapOf(0 to host),
            sessions = listOf(remote),
            nowMs = now,
        )
        assertEquals(setOf(key(remote)), applied.hibernatedSessionKeys)
        assertTrue(applied.sessionLifecycle.getValue(key(remote)).hibernateWakeOnReply)
        assertEquals("waiting", applied.sessionLifecycle.getValue(key(remote)).reminderNote)
    }

    @Test
    fun aDissolvedChatOnTheDesktopIsNotReportedAsHibernated() {
        val remote = chat()
        val snapshot = SyncSnapshot(
            sessionMeta = mapOf(
                "v:claude:work" to SyncEntity(
                    "v:claude:work",
                    now,
                    null,
                    JSONObject().put("hibernated_indefinitely", true).put("dissolved_at_ms", now),
                ),
            ),
        )
        val applied = MultibotSyncApply.apply(
            merged = snapshot,
            profiles = listOf(host),
            layout = null,
            mapping = mapOf(0 to host),
            sessions = listOf(remote),
            nowMs = now,
        )
        assertTrue(applied.hibernatedSessionKeys.isEmpty())
        assertTrue(applied.sessionLifecycle.getValue(key(remote)).dissolved)
        assertEquals(SessionBucket.DISSOLVED, SessionBucketFilter.bucketOf(remote, emptySet(), lifecycle = applied.sessionLifecycle.getValue(key(remote)), nowMs = now))
    }
}
