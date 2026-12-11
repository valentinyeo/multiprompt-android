package dev.multiprompt.companion.account

import org.json.JSONArray
import org.json.JSONObject

const val MULTIBOT_SYNC_SCHEMA_VERSION = 1
const val MULTIBOT_SYNC_MAX_SNAPSHOT_BYTES = 4 * 1024 * 1024
const val MULTIBOT_SYNC_MAX_FAVICON_BYTES = 65_536
const val MAX_SAFE_MS = 9_007_199_254_740_991L

class SyncContractException(message: String) : Exception(message)

data class SyncEntity(
    val id: String,
    val updatedAtMs: Long,
    val deletedAtMs: Long? = null,
    val value: Any? = null,
    val extra: JSONObject = JSONObject(),
) {
    val effectiveClock: Long get() = maxOf(updatedAtMs, deletedAtMs ?: 0L)
    val deleted: Boolean get() = deletedAtMs != null

    fun liveValue(): Any? = value?.takeUnless { deleted }

    fun liveObject(): JSONObject? = liveValue() as? JSONObject

    fun withValue(updatedAtMs: Long, value: Any?): SyncEntity =
        copy(updatedAtMs = updatedAtMs, deletedAtMs = null, value = copyAny(value))

    fun asTombstone(clock: Long): SyncEntity = SyncEntity(id, clock, clock, null, extra)

    fun json(): JSONObject {
        val out = JSONObject().put("id", id).put("updated_at_ms", updatedAtMs)
        out.put("deleted_at_ms", deletedAtMs ?: JSONObject.NULL)
        out.put("value", copyAny(value) ?: JSONObject.NULL)
        extra.keys().forEach { key -> out.put(key, copyAny(extra.get(key))) }
        return out
    }

    fun sameContent(other: SyncEntity?): Boolean = other != null && json().toString() == other.json().toString()
}

data class SyncSnapshot(
    val hosts: Map<String, SyncEntity> = emptyMap(),
    val workspaces: Map<String, SyncEntity> = emptyMap(),
    val groups: Map<String, SyncEntity> = emptyMap(),
    val sessionMeta: Map<String, SyncEntity> = emptyMap(),
    val favorites: Map<String, SyncEntity> = emptyMap(),
    val inboxSplits: SyncEntity? = null,
    val sectionCollapse: SyncEntity? = null,
    val unreadBoundaries: Map<String, SyncEntity> = emptyMap(),
    val waitingSessions: Map<String, SyncEntity> = emptyMap(),
    val inboxExcluded: Map<String, SyncEntity> = emptyMap(),
    val faviconHashes: Map<String, String> = emptyMap(),
    val extra: JSONObject = JSONObject(),
) {
    fun json(): JSONObject {
        val out = JSONObject().put("schema_version", MULTIBOT_SYNC_SCHEMA_VERSION)
        out.put("hosts", entityMap(hosts))
        out.put("workspaces", entityMap(workspaces))
        out.put("groups", entityMap(groups))
        out.put("session_meta", entityMap(sessionMeta))
        out.put("favorites", entityMap(favorites))
        out.put("inbox_splits", inboxSplits?.json() ?: JSONObject.NULL)
        out.put("section_collapse", sectionCollapse?.json() ?: JSONObject.NULL)
        out.put("unread_boundaries", entityMap(unreadBoundaries))
        out.put("waiting_sessions", entityMap(waitingSessions))
        out.put("inbox_excluded", entityMap(inboxExcluded))
        val hashes = JSONObject()
        faviconHashes.toSortedMap().forEach { (name, hash) -> hashes.put(name, hash) }
        out.put("favicon_hashes", hashes)
        extra.keys().forEach { key -> out.put(key, copyAny(extra.get(key))) }
        return out
    }

    fun encoded(): ByteArray = json().toString().toByteArray(Charsets.UTF_8)

    fun sameContent(other: SyncSnapshot): Boolean = json().toString() == other.json().toString()

    fun moments(): Long =
        (listOf(hosts, workspaces, groups, sessionMeta, favorites, unreadBoundaries, waitingSessions, inboxExcluded)
            .flatMap { it.values } + listOfNotNull(inboxSplits, sectionCollapse))
            .maxOfOrNull { it.effectiveClock } ?: 0L

    companion object {
        val EMPTY = SyncSnapshot()

        private val FIELDS = listOf(
            "hosts", "workspaces", "groups", "session_meta", "favorites", "inbox_splits",
            "section_collapse", "unread_boundaries", "waiting_sessions", "inbox_excluded", "favicon_hashes",
        )
        private val KNOWN = setOf("schema_version") + FIELDS

        fun parse(bytes: ByteArray): SyncSnapshot {
            if (bytes.size > MULTIBOT_SYNC_MAX_SNAPSHOT_BYTES) throw SyncContractException("Snapshot is larger than 4 MiB")
            val json = runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }
                .getOrElse { throw SyncContractException("Snapshot is not valid JSON") }
            return parse(json)
        }

        fun parse(json: JSONObject): SyncSnapshot {
            val version = json.opt("schema_version")
            if (version !is Number || version.toInt() != MULTIBOT_SYNC_SCHEMA_VERSION ||
                version.toString().toBigDecimalOrNull()?.compareTo(MULTIBOT_SYNC_SCHEMA_VERSION.toBigDecimal()) != 0
            ) {
                throw SyncContractException("Unsupported sync schema version")
            }
            val extra = JSONObject()
            json.keys().asSequence().filterNot { it in KNOWN }.forEach { key -> extra.put(key, copyAny(json.get(key))) }
            return SyncSnapshot(
                hosts = parseEntities(json, "hosts"),
                workspaces = parseEntities(json, "workspaces"),
                groups = parseEntities(json, "groups"),
                sessionMeta = parseEntities(json, "session_meta"),
                favorites = parseEntities(json, "favorites"),
                inboxSplits = parseOptionalEntity(json, "inbox_splits"),
                sectionCollapse = parseOptionalEntity(json, "section_collapse"),
                unreadBoundaries = parseOptionalEntities(json, "unread_boundaries"),
                waitingSessions = parseOptionalEntities(json, "waiting_sessions"),
                inboxExcluded = parseOptionalEntities(json, "inbox_excluded"),
                faviconHashes = parseHashes(json, "favicon_hashes"),
                extra = extra,
            )
        }

        private fun parseEntities(json: JSONObject, field: String): Map<String, SyncEntity> {
            val raw = json.opt(field)
            if (raw !is JSONObject) throw SyncContractException("$field must be an object")
            val out = LinkedHashMap<String, SyncEntity>()
            raw.keys().forEach { key ->
                val entity = parseEntity(raw.opt(key), "$field.$key")
                if (out.put(entity.id, entity) != null) throw SyncContractException("$field has duplicate id")
            }
            return out
        }

        private fun parseOptionalEntities(json: JSONObject, field: String): Map<String, SyncEntity> {
            val raw = json.opt(field)
            if (raw == null || raw == JSONObject.NULL) return emptyMap()
            return parseEntities(json, field)
        }

        private fun parseOptionalEntity(json: JSONObject, field: String): SyncEntity? {
            val raw = json.opt(field)
            if (raw == null || raw == JSONObject.NULL) return null
            return parseEntity(raw, field)
        }

        private fun parseEntity(raw: Any?, field: String): SyncEntity {
            if (raw !is JSONObject) throw SyncContractException("$field must be an entity object")
            val id = raw.opt("id") as? String
            if (id.isNullOrEmpty() || id.length > 1024) throw SyncContractException("$field has an invalid id")
            val updated = safeClock(raw.opt("updated_at_ms"))
                ?: throw SyncContractException("$field has an invalid updated_at_ms")
            val deletedRaw = raw.opt("deleted_at_ms")
            val deleted = if (deletedRaw == null || deletedRaw == JSONObject.NULL) null else safeClock(deletedRaw)
            if (deletedRaw != null && deletedRaw != JSONObject.NULL && deleted == null) {
                throw SyncContractException("$field has an invalid deleted_at_ms")
            }
            val valueRaw = raw.opt("value")
            val value = when (valueRaw) {
                null, JSONObject.NULL -> null
                is JSONObject -> copyJson(valueRaw)
                is Boolean -> valueRaw
                else -> throw SyncContractException("$field has an unsupported value")
            }
            val extra = JSONObject()
            raw.keys().asSequence().filterNot { it in ENTITY_FIELDS }.forEach { key ->
                extra.put(key, copyAny(raw.get(key)))
            }
            return SyncEntity(id, updated, deleted, value, extra)
        }

        private fun parseHashes(json: JSONObject, field: String): Map<String, String> {
            val raw = json.opt(field) ?: JSONObject.NULL
            if (raw !is JSONObject) throw SyncContractException("$field must be an object")
            val out = LinkedHashMap<String, String>()
            raw.keys().forEach { name ->
                if (!isSafeBasename(name)) throw SyncContractException("$field has an unsafe icon name")
                val hash = raw.opt(name) as? String
                if (hash == null || !isFaviconHash(hash)) throw SyncContractException("$field has an invalid hash")
                out[name] = hash
            }
            return out
        }
    }
}

internal val ENTITY_FIELDS = setOf("id", "updated_at_ms", "deleted_at_ms", "value")

internal fun entityMap(entities: Map<String, SyncEntity>): JSONObject {
    val out = JSONObject()
    entities.values.sortedBy { it.id }.forEach { entity -> out.put(entity.id, entity.json()) }
    return out
}

internal fun copyJson(json: JSONObject): JSONObject = JSONObject(json.toString())

internal fun copyAny(value: Any?): Any? = when (value) {
    is JSONObject -> copyJson(value)
    is org.json.JSONArray -> org.json.JSONArray(value.toString())
    else -> value
}

internal fun safeClock(value: Any?): Long? {
    val number = value as? Number ?: return null
    val long = number.toLong()
    return long.takeIf {
        it in 0..MAX_SAFE_MS && number.toString().toBigDecimalOrNull()?.compareTo(it.toBigDecimal()) == 0
    }
}

internal fun frequentVisitsMs(value: JSONObject): List<Long> =
    (value.opt("frequent_visits_ms") as? JSONArray)
        ?.let { visits -> (0 until visits.length()).mapNotNull { safeClock(visits.opt(it)) } }.orEmpty()

internal fun isSafeBasename(name: String): Boolean =
    name.isNotEmpty() && name.length <= 255 && !name.contains("..") &&
        name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' }

internal fun isFaviconHash(hash: String): Boolean = Regex("[0-9a-f]{64}").matches(hash)
