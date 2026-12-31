package dev.multiprompt.companion.data

import android.content.Context
import android.content.SharedPreferences
import dev.multiprompt.companion.model.TmuxSession
import dev.multiprompt.companion.reader.storableComposerDraft
import dev.multiprompt.companion.ui.AppTheme
import dev.multiprompt.companion.ssh.TmuxText
import dev.multiprompt.companion.ui.SmartSection
import dev.multiprompt.companion.ui.SmartSectionsConfig
import org.json.JSONObject

data class BotLook(val picture: String?, val face: Int?, val color: Int?)

class SessionReadStore(context: Context) {
    private val preferences = context.getSharedPreferences("session_read_state", Context.MODE_PRIVATE)

    fun isUnread(session: TmuxSession): Boolean {
        if (!session.isMultibot) {
            return preferences.getBoolean("$WAKE_UNREAD_PREFIX${key(session.hostId, session.name)}", false) ||
                session.replyActivityEpochSeconds > preferences.getLong(key(session.hostId, session.name), 0L)
        }
        attentionOverride(session.multibotWaitingForPermission, session.multibotEscalation, session.multibotBlockedReason)?.let { return it }
        val sessionKey = key(session.hostId, session.name)
        val manualUnread = preferences.getBoolean("$MANUAL_UNREAD_PREFIX$sessionKey", false)
        val wakeUnread = preferences.getBoolean("$WAKE_UNREAD_PREFIX$sessionKey", false)
        val storedSeconds = preferences.getLong(sessionKey, 0L)
        val storedMs = maxOf(preferences.getLong("$READ_MS_PREFIX$sessionKey", 0L), storedSeconds * 1000L)
        val storedAssistantId = preferences.getString("$READ_ASSISTANT_ID_PREFIX$sessionKey", null)
        val hasBoundary = preferences.contains(sessionKey) || storedMs > 0L || storedAssistantId != null
        if (session.multibotAgent == "shell") return manualUnread
        if (manualUnread) return true
        val hasNewId = session.multibotLastAssistantId != null && storedAssistantId != null &&
            session.multibotLastAssistantId != storedAssistantId
        val hasNewMs = (session.multibotLastAssistantMs != null && session.multibotLastAssistantMs > storedMs) ||
            (session.multibotLastAssistantId == null && session.multibotLastAssistantMs == null &&
                !session.multibotWorking && maxOf(session.multibotUpdatedAtMs, session.replyActivityEpochSeconds * 1000L) > storedMs)
        val hasNew = if (hasBoundary) {
            hasNewId || hasNewMs
        } else {
            session.multibotLastAssistantMs != null || session.multibotLastAssistantId != null ||
                session.replyActivityEpochSeconds > 0L
        }
        val unreadHumanReply = session.multibotLastHumanInputMs != null &&
            session.multibotLastAssistantMs != null &&
            session.multibotLastAssistantMs >= session.multibotLastHumanInputMs &&
            (!hasBoundary || session.multibotLastHumanInputMs > storedMs) &&
            hasNew
        if (session.multibotLastTurnOrigin in QUIET_TURN_ORIGINS && !session.multibotNeedsAttention && !unreadHumanReply) return false
        return if (!hasBoundary) {
            wakeUnread || session.multibotNeedsAttention || unreadHumanReply
        } else {
            wakeUnread || hasNew
        }
    }

    fun readAt(session: TmuxSession): Long = preferences.getLong(key(session.hostId, session.name), 0L)

    fun seedHostHistoryRead(hostId: String, sessions: List<TmuxSession>) {
        if (sessions.isEmpty()) return
        val seededHosts = preferences.getStringSet(UNREAD_SEEDED_HOSTS, null).orEmpty()
        if (hostId in seededHosts) return
        val editor = preferences.edit().putStringSet(UNREAD_SEEDED_HOSTS, seededHosts + hostId)
        sessions.filter { it.hostId == hostId && it.isMultibot }.forEach { session ->
            val sessionKey = key(hostId, session.name)
            if (session.multibotWorking || session.multibotBlockedReason != null || session.multibotWaitingForPermission) return@forEach
            if (hasReadBoundary(sessionKey) || !isUnread(session)) return@forEach
            val readAtMs = maxOf(session.multibotLastAssistantMs ?: 0L, session.multibotUpdatedAtMs)
            editor.putLong(sessionKey, readAtMs / 1000)
                .putLong("$READ_MS_PREFIX$sessionKey", readAtMs)
                .putBoolean("$SEEDED_ONLY_PREFIX$sessionKey", true)
            session.multibotLastAssistantId?.let { editor.putString("$READ_ASSISTANT_ID_PREFIX$sessionKey", it) }
        }
        editor.apply()
    }

    private fun hasReadBoundary(sessionKey: String): Boolean =
        preferences.contains(sessionKey) || preferences.contains("$READ_MS_PREFIX$sessionKey") ||
            preferences.contains("$READ_ASSISTANT_ID_PREFIX$sessionKey") ||
            preferences.getBoolean("$MANUAL_UNREAD_PREFIX$sessionKey", false)

    fun unreadCountState(session: TmuxSession): UnreadCount.State = runCatching {
        val stored = preferences.getString("$UNREAD_COUNT_PREFIX${key(session.hostId, session.name)}", null)
            ?: return UnreadCount.State()
        val json = JSONObject(stored)
        UnreadCount.State(
            count = json.getInt("count"),
            lastActivity = if (json.has("activity")) json.getLong("activity") else null,
            lastCountedActivity = json.getLong("counted"),
            wasWorking = json.getBoolean("working"),
        )
    }.getOrDefault(UnreadCount.State())

    fun saveUnreadCountState(session: TmuxSession, state: UnreadCount.State) {
        preferences.edit().putString(
            "$UNREAD_COUNT_PREFIX${key(session.hostId, session.name)}",
            JSONObject()
                .put("count", state.count)
                .put("activity", state.lastActivity)
                .put("counted", state.lastCountedActivity)
                .put("working", state.wasWorking)
                .toString(),
        ).apply()
    }

    fun unreadMessageKey(session: TmuxSession): String? =
        preferences.getString("$UNREAD_MESSAGE_PREFIX${key(session.hostId, session.name)}", null)

    fun markUnreadFrom(session: TmuxSession, messageKey: String) {
        markUnread(session)
        preferences.edit().putString("$UNREAD_MESSAGE_PREFIX${key(session.hostId, session.name)}", messageKey).apply()
    }

    fun markRead(session: TmuxSession) {
        val sessionKey = key(session.hostId, session.name)
        preferences.edit()
            .remove("$UNREAD_MESSAGE_PREFIX$sessionKey")
            .remove("$MANUAL_UNREAD_PREFIX$sessionKey")
            .remove("$WAKE_UNREAD_PREFIX$sessionKey").apply()
        cancelReminder(session)
        val readAt = maxOf(session.replyActivityEpochSeconds, System.currentTimeMillis() / 1000)
        val readAtMs = maxOf(
            session.multibotLastAssistantMs ?: 0L,
            session.multibotUpdatedAtMs,
            session.replyActivityEpochSeconds * 1000L,
            System.currentTimeMillis(),
        )
        val editor = preferences.edit()
            .putLong(sessionKey, readAt)
            .putLong("$READ_MS_PREFIX$sessionKey", readAtMs)
            .remove("$SEEDED_ONLY_PREFIX$sessionKey")
        if (session.multibotLastAssistantId != null) {
            editor.putString("$READ_ASSISTANT_ID_PREFIX$sessionKey", session.multibotLastAssistantId)
        } else {
            editor.remove("$READ_ASSISTANT_ID_PREFIX$sessionKey")
        }
        editor.apply()
        saveUnreadCountState(session, UnreadCount.read(
            unreadCountState(session), session.replyActivityEpochSeconds, waitingForReply(session),
        ))
    }

    fun markUnread(session: TmuxSession, preserveReadBoundary: Boolean = false) {
        saveUnreadCountState(session, UnreadCount.unread(unreadCountState(session)))
        val editor = preferences.edit()
        if (preserveReadBoundary) editor.putBoolean("$WAKE_UNREAD_PREFIX${key(session.hostId, session.name)}", true)
        else editor.putLong(key(session.hostId, session.name), session.replyActivityEpochSeconds - 1)
            .putBoolean("$MANUAL_UNREAD_PREFIX${key(session.hostId, session.name)}", true)
            .remove("$SEEDED_ONLY_PREFIX${key(session.hostId, session.name)}")
        editor.apply()
    }

    fun lastInteractedAt(session: TmuxSession): Long =
        preferences.getLong(interactionKey(session.hostId, session.name), 0L)

    fun markInteracted(session: TmuxSession, atEpochSeconds: Long = System.currentTimeMillis() / 1000) {
        preferences.edit()
            .putLong(interactionKey(session.hostId, session.name), atEpochSeconds)
            .apply()
    }

    fun archive(session: TmuxSession) {
        archiveUntil(session, null)
    }

    fun archiveUntil(session: TmuxSession, resumeAtEpochSeconds: Long?) {
        markRead(session)
        val archivedAtMs = maxOf(session.replyActivityEpochSeconds * 1000, System.currentTimeMillis())
        val archivedAt = archivedAtMs / 1000
        val sessionKey = key(session.hostId, session.name)
        val editor = preferences.edit()
            .putLong(key(session.hostId, session.name), archivedAt)
            .putLong(archiveKey(session.hostId, session.name), archivedAt)
            .putLong("$ARCHIVE_MS_PREFIX$sessionKey", archivedAtMs)
            .putLong("$ARCHIVE_ACTIVITY_PREFIX$sessionKey", session.lastActivityEpochSeconds)
            .putString("$ARCHIVE_ASSISTANT_ID_PREFIX$sessionKey", session.multibotLastAssistantId)
            .putLong("$ARCHIVE_ASSISTANT_MS_PREFIX$sessionKey", session.multibotLastAssistantMs ?: 0L)
        if (resumeAtEpochSeconds == null) {
            editor.remove(archiveUntilKey(session.hostId, session.name))
            editor.remove(reminderKey(session.hostId, session.name))
        } else {
            editor.putLong(archiveUntilKey(session.hostId, session.name), resumeAtEpochSeconds)
            editor.putLong(reminderKey(session.hostId, session.name), resumeAtEpochSeconds)
        }
        editor.apply()
    }

    fun lifecycleRecord(storeKey: String): String? = preferences.getString("$LIFECYCLE_PREFIX$storeKey", null)

    fun lifecycleRecords(): Map<String, String> = preferences.all.mapNotNull { (prefKey, value) ->
        val record = value as? String ?: return@mapNotNull null
        prefKey.takeIf { it.startsWith(LIFECYCLE_PREFIX) }
            ?.removePrefix(LIFECYCLE_PREFIX)
            ?.let { it to record }
    }.toMap()

    fun saveLifecycle(storeKey: String, record: String) {
        preferences.edit().putString("$LIFECYCLE_PREFIX$storeKey", record).apply()
    }

    fun clearLifecycle(storeKey: String) {
        preferences.edit().remove("$LIFECYCLE_PREFIX$storeKey").apply()
    }

    fun dueReminderKeys(nowEpochSeconds: Long = System.currentTimeMillis() / 1000): Set<String> =
        dueReminderKeysFrom(preferences.all, nowEpochSeconds)

    fun cancelReminder(session: TmuxSession) {
        preferences.edit().remove(reminderKey(session.hostId, session.name)).apply()
    }

    fun archivedAt(session: TmuxSession): Long? {
        val archiveKey = archiveKey(session.hostId, session.name)
        return if (preferences.contains(archiveKey)) preferences.getLong(archiveKey, Long.MAX_VALUE) else null
    }

    fun isArchived(session: TmuxSession, needsAttention: Boolean, restoreReleased: Boolean = true): Boolean {
        val archiveKey = archiveKey(session.hostId, session.name)
        if (!preferences.contains(archiveKey)) return false
        val archivedAt = preferences.getLong(archiveKey, Long.MAX_VALUE)
        val resumeAt = preferences.getLong(archiveUntilKey(session.hostId, session.name), 0L)
            .takeIf { it > 0 }
        if (shouldRemainArchived(
                lastActivityEpochSeconds = session.lastActivityEpochSeconds,
                archivedAtEpochSeconds = archivedAt,
                resumeAtEpochSeconds = resumeAt,
                nowEpochSeconds = System.currentTimeMillis() / 1000,
                needsAttention = if (session.isMultibot) session.multibotNeedsAttention else needsAttention,
                waitingForPermission = session.multibotWaitingForPermission,
                escalation = session.multibotEscalation,
                blockedReason = session.multibotBlockedReason,
                working = session.multibotWorking,
                lastTurnOrigin = session.multibotLastTurnOrigin,
                agent = session.multibotAgent,
                lastAssistantId = session.multibotLastAssistantId,
                archivedAssistantId = preferences.getString("$ARCHIVE_ASSISTANT_ID_PREFIX${key(session.hostId, session.name)}", null),
                lastAssistantMs = if (session.isMultibot) session.multibotLastAssistantMs ?: session.replyAtEpochSeconds?.times(1000) else null,
                archivedAssistantMs = preferences.getLong("$ARCHIVE_ASSISTANT_MS_PREFIX${key(session.hostId, session.name)}", 0L),
                archivedAtMs = preferences.getLong("$ARCHIVE_MS_PREFIX${key(session.hostId, session.name)}", archivedAt * 1000),
            )
        ) return true
        if (restoreReleased) restore(session)
        return false
    }

    fun restore(session: TmuxSession) {
        val editor = preferences.edit()
        if (preferences.contains(archiveKey(session.hostId, session.name))) {
            editor.putLong("$WAITING_LEFT_PREFIX${key(session.hostId, session.name)}", System.currentTimeMillis())
        }
        editor
            .remove(archiveKey(session.hostId, session.name))
            .remove(archiveUntilKey(session.hostId, session.name))
            .remove("$ARCHIVE_MS_PREFIX${key(session.hostId, session.name)}")
            .remove("$ARCHIVE_ACTIVITY_PREFIX${key(session.hostId, session.name)}")
            .remove("$ARCHIVE_ASSISTANT_ID_PREFIX${key(session.hostId, session.name)}")
            .remove("$ARCHIVE_ASSISTANT_MS_PREFIX${key(session.hostId, session.name)}")
            .apply()
    }

    fun storedReadState(session: TmuxSession): StoredReadState {
        val sessionKey = key(session.hostId, session.name)
        val archiveKey = archiveKey(session.hostId, session.name)
        val waiting = if (preferences.contains(archiveKey)) {
            val archivedAt = preferences.getLong(archiveKey, 0L)
            StoredWaiting(
                archivedAtMs = preferences.getLong("$ARCHIVE_MS_PREFIX$sessionKey", archivedAt * 1000),
                lastActivitySeconds = preferences.getLong("$ARCHIVE_ACTIVITY_PREFIX$sessionKey", 0L),
                lastAssistantId = preferences.getString("$ARCHIVE_ASSISTANT_ID_PREFIX$sessionKey", null),
                snoozed = preferences.contains(archiveUntilKey(session.hostId, session.name)),
            )
        } else {
            null
        }
        val seconds = preferences.getLong(sessionKey, 0L)
        return StoredReadState(
            readAtSeconds = seconds,
            manualUnread = preferences.getBoolean("$MANUAL_UNREAD_PREFIX$sessionKey", false),
            waiting = waiting,
            waitingLeftAtMs = preferences.getLong("$WAITING_LEFT_PREFIX$sessionKey", -1L).takeIf { it >= 0 },
            readAtMs = maxOf(preferences.getLong("$READ_MS_PREFIX$sessionKey", 0L), seconds * 1000L),
            lastReadAssistantId = preferences.getString("$READ_ASSISTANT_ID_PREFIX$sessionKey", null),
            seededOnly = preferences.getBoolean("$SEEDED_ONLY_PREFIX$sessionKey", false),
        )
    }

    fun applyReadStatePlan(session: TmuxSession, plan: ReadStatePlan) {
        if (plan.empty) return
        val sessionKey = key(session.hostId, session.name)
        val editor = preferences.edit()
        plan.readAtSeconds?.let { editor.putLong(sessionKey, it) }
        if (plan.readAtSeconds != null || plan.readAtMs > 0L || plan.manualUnread != null) {
            editor.remove("$SEEDED_ONLY_PREFIX$sessionKey")
        }
        if (plan.readAtSeconds != null || plan.readAtMs > 0L) {
            editor.putLong("$READ_MS_PREFIX$sessionKey", maxOf(plan.readAtMs, (plan.readAtSeconds ?: 0L) * 1000L))
            if (plan.lastReadAssistantId != null) {
                editor.putString("$READ_ASSISTANT_ID_PREFIX$sessionKey", plan.lastReadAssistantId)
            } else {
                editor.remove("$READ_ASSISTANT_ID_PREFIX$sessionKey")
            }
        }
        when (plan.manualUnread) {
            true -> editor.putBoolean("$MANUAL_UNREAD_PREFIX$sessionKey", true)
                .putBoolean("$WAKE_UNREAD_PREFIX$sessionKey", true)
            false -> editor.remove("$MANUAL_UNREAD_PREFIX$sessionKey")
                .remove("$WAKE_UNREAD_PREFIX$sessionKey")
                .remove("$UNREAD_MESSAGE_PREFIX$sessionKey")
            null -> Unit
        }
        plan.archive?.let { waiting ->
            editor.putLong(archiveKey(session.hostId, session.name), waiting.archivedAtMs / 1000)
                .putLong("$ARCHIVE_MS_PREFIX$sessionKey", waiting.archivedAtMs)
                .putLong("$ARCHIVE_ACTIVITY_PREFIX$sessionKey", waiting.lastActivitySeconds)
                .putString("$ARCHIVE_ASSISTANT_ID_PREFIX$sessionKey", waiting.lastAssistantId)
                .remove("$ARCHIVE_ASSISTANT_MS_PREFIX$sessionKey")
                .remove(archiveUntilKey(session.hostId, session.name))
                .remove(reminderKey(session.hostId, session.name))
        }
        if (plan.restore) {
            editor.remove(archiveKey(session.hostId, session.name))
                .remove(archiveUntilKey(session.hostId, session.name))
                .remove("$ARCHIVE_MS_PREFIX$sessionKey")
                .remove("$ARCHIVE_ACTIVITY_PREFIX$sessionKey")
                .remove("$ARCHIVE_ASSISTANT_ID_PREFIX$sessionKey")
                .remove("$ARCHIVE_ASSISTANT_MS_PREFIX$sessionKey")
        }
        editor.apply()
    }

    fun fontScale(session: TmuxSession): Float = normalizeFontScale(
        preferences.getFloat(
            manualFontScaleKey(session.hostId, session.name),
            readerDefaultFontScale(),
        ),
    )

    fun setFontScale(session: TmuxSession, scale: Float) {
        preferences.edit()
            .putFloat(manualFontScaleKey(session.hostId, session.name), normalizeFontScale(scale))
            .apply()
    }

    fun readerDefaultFontScale(): Float = normalizeFontScale(
        preferences.getFloat(READER_DEFAULT_FONT_SCALE, DEFAULT_FONT_SCALE),
    )

    fun setReaderDefaultFontScale(scale: Float) {
        preferences.edit()
            .putFloat(READER_DEFAULT_FONT_SCALE, normalizeFontScale(scale))
            .apply()
    }

    fun readerTechnicalMode(): Boolean =
        preferences.getBoolean(READER_TECHNICAL_MODE, false)

    fun setReaderTechnicalMode(enabled: Boolean) {
        preferences.edit().putBoolean(READER_TECHNICAL_MODE, enabled).apply()
    }

    fun foldOldBackgroundUpdates(): Boolean =
        preferences.getBoolean(FOLD_OLD_BACKGROUND_UPDATES, true)

    fun setFoldOldBackgroundUpdates(enabled: Boolean) {
        preferences.edit().putBoolean(FOLD_OLD_BACKGROUND_UPDATES, enabled).apply()
    }

    fun showSidebarGroups(): Boolean = preferences.getBoolean(SHOW_SIDEBAR_GROUPS, true)

    fun setShowSidebarGroups(show: Boolean) {
        preferences.edit().putBoolean(SHOW_SIDEBAR_GROUPS, show).apply()
    }

    fun allSmartSections(): Boolean = preferences.getBoolean(ALL_SMART_SECTIONS, false)

    fun allSmartSectionUnread(): Boolean = preferences.getBoolean(ALL_SMART_SECTION_UNREAD, true)

    fun allSmartSectionProactive(): Boolean = preferences.getBoolean(ALL_SMART_SECTION_PROACTIVE, true)

    fun allSmartSectionIdle(): Boolean = preferences.getBoolean(ALL_SMART_SECTION_IDLE, true)

    fun smartSectionsConfig(): SmartSectionsConfig = SmartSectionsConfig(
        enabled = allSmartSections(),
        unread = allSmartSectionUnread(),
        proactive = allSmartSectionProactive(),
        idle = allSmartSectionIdle(),
    )

    fun setSmartSectionsConfig(config: SmartSectionsConfig) {
        preferences.edit()
            .putBoolean(ALL_SMART_SECTIONS, config.enabled)
            .putBoolean(ALL_SMART_SECTION_UNREAD, config.unread)
            .putBoolean(ALL_SMART_SECTION_PROACTIVE, config.proactive)
            .putBoolean(ALL_SMART_SECTION_IDLE, config.idle)
            .apply()
    }

    fun smartSectionCollapsed(): Map<String, Boolean> = SmartSection.entries
        .filter { preferences.contains("$SMART_SECTION_COLLAPSED_PREFIX${it.id}") }
        .associate { it.id to preferences.getBoolean("$SMART_SECTION_COLLAPSED_PREFIX${it.id}", it.collapsedByDefault) }

    fun isSmartSectionCollapsed(section: SmartSection): Boolean =
        preferences.getBoolean("$SMART_SECTION_COLLAPSED_PREFIX${section.id}", section.collapsedByDefault)

    fun setSmartSectionCollapsed(section: SmartSection, collapsed: Boolean) {
        preferences.edit().putBoolean("$SMART_SECTION_COLLAPSED_PREFIX${section.id}", collapsed).apply()
    }

    fun shellFontSize(): Float? = preferences.getFloat(SHELL_FONT_SIZE, 0f)
        .takeIf { it.isFinite() && it > 0f }
        ?.coerceIn(8f, 28f)

    fun setShellFontSize(size: Float) {
        if (size.isFinite()) {
            preferences.edit().putFloat(SHELL_FONT_SIZE, size.coerceIn(8f, 28f)).apply()
        }
    }

    fun appTheme(): AppTheme {
        if (!preferences.contains(APP_THEME)) {
            val sunlight = runCatching { preferences.getBoolean(SUNLIGHT_MODE, false) }
                .getOrDefault(false)
            return if (sunlight) AppTheme.DAY else AppTheme.SYSTEM
        }

        val stored = runCatching { preferences.getString(APP_THEME, null) }.getOrNull()
        if (stored == RETIRED_SUNLIGHT_THEME) return AppTheme.DAY
        return AppTheme.values().firstOrNull { it.name == stored } ?: AppTheme.SYSTEM
    }

    fun setAppTheme(theme: AppTheme) {
        preferences.edit().putString(APP_THEME, theme.name).apply()
    }

    fun clearFontScale(session: TmuxSession) {
        preferences.edit().remove(manualFontScaleKey(session.hostId, session.name)).apply()
    }

    fun newestSessionsAtBottom(): Boolean {
        flipAStoredNewestOnTopOnce()
        return preferences.getBoolean(NEWEST_SESSIONS_AT_BOTTOM, true)
    }

    private fun flipAStoredNewestOnTopOnce() {
        if (preferences.getBoolean(NEWEST_SESSIONS_ORDER_SETTLED, false)) return
        preferences.edit()
            .putBoolean(NEWEST_SESSIONS_AT_BOTTOM, true)
            .putBoolean(NEWEST_SESSIONS_ORDER_SETTLED, true)
            .apply()
    }

    fun setNewestSessionsAtBottom(enabled: Boolean) {
        preferences.edit()
            .putBoolean(NEWEST_SESSIONS_AT_BOTTOM, enabled)
            .putBoolean(NEWEST_SESSIONS_ORDER_SETTLED, true)
            .apply()
    }

    fun allSplitOnRight(): Boolean = preferences.getBoolean(ALL_SPLIT_ON_RIGHT, true)

    fun setAllSplitOnRight(enabled: Boolean) {
        preferences.edit().putBoolean(ALL_SPLIT_ON_RIGHT, enabled).apply()
    }

    fun allowAgentUsageLimits(): Boolean = preferences.getBoolean(ALLOW_AGENT_USAGE_LIMITS, false)

    fun setAllowAgentUsageLimits(enabled: Boolean) {
        preferences.edit().putBoolean(ALLOW_AGENT_USAGE_LIMITS, enabled).apply()
    }

    fun pinnedPage(session: TmuxSession): String? =
        preferences.getString(PINNED_PAGE_PREFIX + key(session.hostId, session.name), null)

    fun setPinnedPage(session: TmuxSession, url: String?) {
        val prefKey = PINNED_PAGE_PREFIX + key(session.hostId, session.name)
        val editor = preferences.edit()
        if (url == null) editor.remove(prefKey) else editor.putString(prefKey, url)
        editor.apply()
    }

    fun botPicture(session: TmuxSession): String? = botPictureByKey(key(session.hostId, session.name))

    private fun botPictureByKey(sessionKey: String): String? =
        preferences.getString(BOT_PICTURE_PREFIX + sessionKey, null)

    fun setBotPicture(session: TmuxSession, path: String?) {
        val prefKey = BOT_PICTURE_PREFIX + key(session.hostId, session.name)
        val editor = preferences.edit()
        if (path == null) editor.remove(prefKey) else editor.putString(prefKey, path)
        editor.apply()
    }

    fun shownBotPicture(session: TmuxSession): String? = shownBotPictureByKey(key(session.hostId, session.name))

    fun syncedFavicon(session: TmuxSession): String? =
        preferences.getString(FAVICON_PREFIX + key(session.hostId, session.name), null)

    fun applySyncedFavicons(paths: Map<String, String?>) {
        val editor = preferences.edit()
        var changed = false
        paths.forEach { (sessionKey, path) ->
            val prefKey = FAVICON_PREFIX + sessionKey
            if (preferences.getString(prefKey, null) != path) {
                changed = true
                if (path == null) editor.remove(prefKey) else editor.putString(prefKey, path)
            }
        }
        if (changed) editor.apply()
    }

    private fun shownBotPictureByKey(sessionKey: String): String? =
        botPictureByKey(sessionKey) ?: preferences.getString(BOT_SYNCED_PHOTO_PREFIX + sessionKey, null)

    fun applySyncedBotPhotos(photos: Map<String, String?>) {
        val editor = preferences.edit()
        var changed = false
        photos.forEach { (sessionKey, path) ->
            val prefKey = BOT_SYNCED_PHOTO_PREFIX + sessionKey
            if (preferences.getString(prefKey, null) != path) {
                changed = true
                if (path == null) editor.remove(prefKey) else editor.putString(prefKey, path)
            }
        }
        if (changed) editor.apply()
    }

    fun botFace(session: TmuxSession): Int? = botFaceByKey(key(session.hostId, session.name))

    private fun botFaceByKey(sessionKey: String): Int? =
        preferences.getInt(BOT_FACE_PREFIX + sessionKey, -1).takeIf { it in 0..19 }

    fun setBotFace(session: TmuxSession, face: Int?) {
        val prefKey = BOT_FACE_PREFIX + key(session.hostId, session.name)
        val editor = preferences.edit()
        if (face == null) editor.remove(prefKey) else editor.putInt(prefKey, face)
        editor.apply()
    }

    fun botColor(session: TmuxSession): Int? = botColorByKey(key(session.hostId, session.name))

    private fun botColorByKey(sessionKey: String): Int? =
        preferences.getInt(BOT_COLOR_PREFIX + sessionKey, -1).takeIf { it in 0..7 }

    fun botLook(hostId: String, sessionName: String): BotLook {
        val sessionKey = key(hostId, sessionName)
        return BotLook(shownBotPictureByKey(sessionKey), botFaceByKey(sessionKey), botColorByKey(sessionKey))
    }

    fun botLook(session: TmuxSession): BotLook = botLook(session.hostId, session.name)

    fun applySharedBotLooks(looks: Map<String, Pair<Int?, Int?>>) {
        val editor = preferences.edit()
        var changed = false
        looks.forEach { (sessionKey, look) ->
            val face = look.first
            val color = look.second
            val faceKey = BOT_FACE_PREFIX + sessionKey
            val colorKey = BOT_COLOR_PREFIX + sessionKey
            if (preferences.getInt(faceKey, -1).takeIf { it in 0..19 } != face) {
                changed = true
                if (face == null) editor.remove(faceKey) else editor.putInt(faceKey, face)
            }
            if (preferences.getInt(colorKey, -1).takeIf { it in 0..7 } != color) {
                changed = true
                if (color == null) editor.remove(colorKey) else editor.putInt(colorKey, color)
            }
        }
        if (changed) editor.apply()
    }

    fun setBotColor(session: TmuxSession, color: Int?) {
        val prefKey = BOT_COLOR_PREFIX + key(session.hostId, session.name)
        val editor = preferences.edit()
        if (color == null) editor.remove(prefKey) else editor.putInt(prefKey, color)
        editor.apply()
    }

    fun composerDraft(session: TmuxSession): String =
        preferences.getString(DRAFT_PREFIX + key(session.hostId, session.name), null).orEmpty()

    fun setComposerDraft(session: TmuxSession, text: String) {
        val prefKey = DRAFT_PREFIX + key(session.hostId, session.name)
        val stored = storableComposerDraft(text)
        if (preferences.getString(prefKey, null) == stored) return
        val editor = preferences.edit()
        if (stored == null) editor.remove(prefKey) else editor.putString(prefKey, stored)
        editor.apply()
    }

    fun draftKeys(): Set<String> = draftKeysFrom(preferences.all)

    fun migrateSession(previous: TmuxSession, updated: TmuxSession) {
        val from = key(previous.hostId, previous.name)
        val to = key(updated.hostId, updated.name)
        if (from == to) return
        val editor = preferences.edit()
        var moved = false
        for ((prefKey, value) in preferences.all) {
            val renamed = renamedSessionKey(prefKey, from, to) ?: continue
            when (value) {
                is String -> editor.putString(renamed, value)
                is Long -> editor.putLong(renamed, value)
                is Int -> editor.putInt(renamed, value)
                is Float -> editor.putFloat(renamed, value)
                is Boolean -> editor.putBoolean(renamed, value)
                is Set<*> -> editor.putStringSet(renamed, value.filterIsInstance<String>().toSet())
                else -> continue
            }
            editor.remove(prefKey)
            moved = true
        }
        if (moved) editor.apply()
    }

    private fun renamedSessionKey(prefKey: String, from: String, to: String): String? {
        if (prefKey == from) return to
        for (prefix in SESSION_KEYED_PREFIXES) {
            if (prefKey.startsWith(prefix) && prefKey.substring(prefix.length) == from) return prefix + to
        }
        return null
    }

    fun observeDrafts(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == null || changed.startsWith(DRAFT_PREFIX)) onChange()
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        return { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun collapsedInboxSections(): Set<String> =
        preferences.getStringSet(COLLAPSED_INBOX_SECTIONS, null)?.toSet().orEmpty()

    fun setCollapsedInboxSections(keys: Set<String>) {
        preferences.edit().putStringSet(COLLAPSED_INBOX_SECTIONS, keys.toSet()).apply()
    }

    fun sessionBucket(): String? = preferences.getString(SESSION_BUCKET, null)

    fun setSessionBucket(bucket: String) {
        preferences.edit().putString(SESSION_BUCKET, bucket).apply()
    }

    fun unreadOnly(): Boolean = preferences.getBoolean(UNREAD_ONLY, false)

    fun setUnreadOnly(enabled: Boolean) {
        preferences.edit().putBoolean(UNREAD_ONLY, enabled).apply()
    }

    fun displayName(session: TmuxSession): String? =
        preferences.getString(displayNameKey(session.hostId, session.name), null)
            ?.takeIf(String::isNotBlank)

    fun setDisplayName(session: TmuxSession, name: String) {
        preferences.edit()
            .putString(displayNameKey(session.hostId, session.name), name)
            .apply()
    }

    fun removeHost(hostId: String) {
        val prefix = "$hostId::"
        val editor = preferences.edit()
        preferences.all.keys
            .filter {
                it.startsWith(prefix) ||
                    it.startsWith("$WAKE_UNREAD_PREFIX$prefix") ||
                    it.startsWith("$READ_MS_PREFIX$prefix") ||
                    it.startsWith("$SEEDED_ONLY_PREFIX$prefix") ||
                    it.startsWith("$READ_ASSISTANT_ID_PREFIX$prefix") ||
                    it.startsWith("$ARCHIVE_MS_PREFIX$prefix") ||
                    it.startsWith("$ARCHIVE_ACTIVITY_PREFIX$prefix") ||
                    it.startsWith("$ARCHIVE_ASSISTANT_ID_PREFIX$prefix") ||
                    it.startsWith("$ARCHIVE_ASSISTANT_MS_PREFIX$prefix") ||
                    it.startsWith("$UNREAD_COUNT_PREFIX$prefix") ||
                    it.startsWith("$UNREAD_MESSAGE_PREFIX$prefix") ||
                    it.startsWith("$MANUAL_UNREAD_PREFIX$prefix") ||
                    it.startsWith("$WAITING_LEFT_PREFIX$prefix") ||
                    it.startsWith("$ARCHIVE_PREFIX$prefix") ||
                    it.startsWith("$ARCHIVE_UNTIL_PREFIX$prefix") ||
                    it.startsWith("$REMINDER_PREFIX$prefix") ||
                    it.startsWith("$FONT_SCALE_PREFIX$prefix") ||
                    it.startsWith("$MANUAL_FONT_SCALE_PREFIX$prefix") ||
                    it.startsWith("$FAVICON_PREFIX$prefix") ||
                    it.startsWith("$DISPLAY_NAME_PREFIX$prefix")
                    || it.startsWith("$INTERACTION_PREFIX$prefix")
            }
            .forEach(editor::remove)
        editor.putStringSet(UNREAD_SEEDED_HOSTS, preferences.getStringSet(UNREAD_SEEDED_HOSTS, null).orEmpty() - hostId)
        editor.apply()
    }

    companion object {
        private const val UNREAD_MESSAGE_PREFIX = "unread_message::"
        private const val MANUAL_UNREAD_PREFIX = "manual_unread::"
        private const val WAITING_LEFT_PREFIX = "waiting_left::"
        private const val UNREAD_COUNT_PREFIX = "unread_count::"
        private const val WAKE_UNREAD_PREFIX = "wake_unread::"
        private const val READ_MS_PREFIX = "read_ms::"
        private const val SEEDED_ONLY_PREFIX = "seeded_only::"
        private const val UNREAD_SEEDED_HOSTS = "unread_seeded_hosts"
        private const val READ_ASSISTANT_ID_PREFIX = "read_assistant_id::"
        private const val ARCHIVE_MS_PREFIX = "archive_ms::"
        private const val ARCHIVE_ACTIVITY_PREFIX = "archive_activity::"
        private const val ARCHIVE_ASSISTANT_ID_PREFIX = "archive_assistant_id::"
        private const val ARCHIVE_ASSISTANT_MS_PREFIX = "archive_assistant_ms::"
        private const val ARCHIVE_PREFIX = "archive::"
        private const val ARCHIVE_UNTIL_PREFIX = "archive_until::"
        private const val REMINDER_PREFIX = "reminder::"
        private const val LIFECYCLE_PREFIX = "lifecycle::"
        private const val FONT_SCALE_PREFIX = "font_scale::"
        private const val MANUAL_FONT_SCALE_PREFIX = "manual_font_scale::"
        private const val READER_DEFAULT_FONT_SCALE = "reader_default_font_scale"
        private const val READER_TECHNICAL_MODE = "reader_technical_mode"
        private const val FOLD_OLD_BACKGROUND_UPDATES = "fold_old_background_updates"
        private const val SHOW_SIDEBAR_GROUPS = "show_sidebar_groups"
        private const val ALL_SMART_SECTIONS = "all_smart_sections"
        private const val ALL_SMART_SECTION_UNREAD = "all_smart_section_unread"
        private const val ALL_SMART_SECTION_PROACTIVE = "all_smart_section_proactive"
        private const val ALL_SMART_SECTION_IDLE = "all_smart_section_idle"
        private const val SMART_SECTION_COLLAPSED_PREFIX = "smart_section_collapsed_"
        private const val SHELL_FONT_SIZE = "shell_font_size"
        private const val APP_THEME = "app_theme"
        private const val SUNLIGHT_MODE = "sunlight_mode"
        private const val RETIRED_SUNLIGHT_THEME = "SUNLIGHT"
        private const val NEWEST_SESSIONS_AT_BOTTOM = "newest_sessions_at_bottom"
        private const val NEWEST_SESSIONS_ORDER_SETTLED = "newest_sessions_order_settled"
        private const val ALL_SPLIT_ON_RIGHT = "all_split_on_right"
        private const val ALLOW_AGENT_USAGE_LIMITS = "allow_agent_usage_limits"
        private const val SESSION_BUCKET = "session_bucket"
        private const val COLLAPSED_INBOX_SECTIONS = "collapsed_inbox_sections"
        private const val UNREAD_ONLY = "unread_only"
        private const val DRAFT_PREFIX = "composer_draft::"
        private const val BOT_FACE_PREFIX = "bot_face::"
        private const val BOT_COLOR_PREFIX = "bot_color::"
        private const val BOT_PICTURE_PREFIX = "bot_picture::"
        private const val FAVICON_PREFIX = "favicon::"
        private const val BOT_SYNCED_PHOTO_PREFIX = "bot_synced_photo::"
        private const val PINNED_PAGE_PREFIX = "pinned_page::"
        private const val DISPLAY_NAME_PREFIX = "display_name::"
        private const val INTERACTION_PREFIX = "interaction::"
        private const val DEFAULT_FONT_SCALE = 1f
        private const val MIN_FONT_SCALE = 0.75f
        private const val MAX_FONT_SCALE = 5f

        fun key(hostId: String, sessionName: String): String = "$hostId::$sessionName"

        fun draftKeysFrom(stored: Map<String, *>): Set<String> =
            stored.mapNotNull { (prefKey, value) ->
                if (prefKey.startsWith(DRAFT_PREFIX) && value is String && value.isNotBlank()) {
                    prefKey.removePrefix(DRAFT_PREFIX)
                } else {
                    null
                }
            }.toSet()

        private val SESSION_KEYED_PREFIXES = listOf(
            UNREAD_MESSAGE_PREFIX, MANUAL_UNREAD_PREFIX, WAITING_LEFT_PREFIX, UNREAD_COUNT_PREFIX, ARCHIVE_PREFIX, ARCHIVE_UNTIL_PREFIX, REMINDER_PREFIX,
            LIFECYCLE_PREFIX,
            WAKE_UNREAD_PREFIX, READ_MS_PREFIX, SEEDED_ONLY_PREFIX, READ_ASSISTANT_ID_PREFIX, ARCHIVE_MS_PREFIX, ARCHIVE_ACTIVITY_PREFIX, ARCHIVE_ASSISTANT_ID_PREFIX, ARCHIVE_ASSISTANT_MS_PREFIX,
            MANUAL_FONT_SCALE_PREFIX, DRAFT_PREFIX, BOT_FACE_PREFIX, BOT_COLOR_PREFIX,
            BOT_PICTURE_PREFIX, BOT_SYNCED_PHOTO_PREFIX, FAVICON_PREFIX, PINNED_PAGE_PREFIX, DISPLAY_NAME_PREFIX,
            INTERACTION_PREFIX,
        )

        private fun archiveKey(hostId: String, sessionName: String): String =
            "$ARCHIVE_PREFIX${key(hostId, sessionName)}"

        private fun archiveUntilKey(hostId: String, sessionName: String): String =
            "$ARCHIVE_UNTIL_PREFIX${key(hostId, sessionName)}"

        private fun reminderKey(hostId: String, sessionName: String): String =
            "$REMINDER_PREFIX${key(hostId, sessionName)}"

        private fun manualFontScaleKey(hostId: String, sessionName: String): String =
            "$MANUAL_FONT_SCALE_PREFIX${key(hostId, sessionName)}"

        private fun displayNameKey(hostId: String, sessionName: String): String =
            "$DISPLAY_NAME_PREFIX${key(hostId, sessionName)}"

        private fun interactionKey(hostId: String, sessionName: String): String =
            "$INTERACTION_PREFIX${key(hostId, sessionName)}"

        fun dueReminderKeysFrom(stored: Map<String, *>, nowEpochSeconds: Long): Set<String> =
            stored.mapNotNull { (prefKey, value) ->
                val dueAt = value as? Long ?: return@mapNotNull null
                prefKey.takeIf { it.startsWith(REMINDER_PREFIX) && dueAt <= nowEpochSeconds }
                    ?.removePrefix(REMINDER_PREFIX)
            }.toSet()

        private val QUIET_TURN_ORIGINS = setOf("background", "system", "cross_session")

        private fun attentionOverride(waitingForPermission: Boolean, escalation: String?, blockedReason: String?): Boolean? = when {
            waitingForPermission -> true
            escalation == "silent" -> false
            !blockedReason.isNullOrBlank() || escalation == "notify" -> true
            else -> null
        }

        fun waitingForReply(session: TmuxSession): Boolean {
            if (session.isMultibot) {
                attentionOverride(session.multibotWaitingForPermission, session.multibotEscalation, session.multibotBlockedReason)?.let { return it }
                if (session.multibotLastTurnOrigin in QUIET_TURN_ORIGINS && !session.multibotNeedsAttention) return false
            }
            val waiting = session.replyWaiting ?: TmuxText.isWaitingForInput(session.preview, session.agent)
            return if (session.isMultibot) !session.multibotWorking && (session.multibotNeedsAttention || waiting) else waiting
        }

        internal fun normalizeFontScale(scale: Float): Float =
            if (scale.isFinite()) scale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE) else DEFAULT_FONT_SCALE

        internal fun shouldRemainArchived(
            lastActivityEpochSeconds: Long,
            archivedAtEpochSeconds: Long,
            resumeAtEpochSeconds: Long?,
            nowEpochSeconds: Long,
            needsAttention: Boolean,
            waitingForPermission: Boolean = false,
            working: Boolean = false,
            lastTurnOrigin: String = "human",
            agent: String = "",
            lastAssistantId: String? = null,
            archivedAssistantId: String? = null,
            lastAssistantMs: Long? = null,
            archivedAssistantMs: Long? = null,
            archivedAtMs: Long = archivedAtEpochSeconds * 1000,
            escalation: String? = null,
            blockedReason: String? = null,
        ): Boolean {
            attentionOverride(waitingForPermission, escalation, blockedReason)?.let { return !it }
            if (resumeAtEpochSeconds != null) return nowEpochSeconds < resumeAtEpochSeconds
            if (agent == "shell" || working) return true
            if (needsAttention) return false
            if (lastTurnOrigin in QUIET_TURN_ORIGINS) return true
            val newReply = (lastAssistantId != null && lastAssistantId != archivedAssistantId) ||
                (lastAssistantMs != null && lastAssistantMs > maxOf(archivedAtMs, archivedAssistantMs ?: 0L))
            return !newReply
        }
    }
}
