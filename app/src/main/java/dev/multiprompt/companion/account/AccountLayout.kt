package dev.multiprompt.companion.account

import dev.multiprompt.companion.ui.BOT_COLORS
import dev.multiprompt.companion.ui.botPaletteColor
import org.json.JSONArray
import org.json.JSONObject

const val MAX_GROUPS = 16

data class AccountTab(
    val name: String,
    val session: String,
    val host: Int,
    val workspace: String,
    val manual: Boolean = false,
    val favorite: Boolean? = null,
    val used: Long? = null,
    val visits: List<Long>? = null,
    val input: Long? = null,
    val muted: Boolean? = null,
    val face: Int? = null,
    val color: Int? = null,
    val photo: Long? = null,
    val group: String? = null,
    val starredGroup: String? = null,
) {
    val identity: String get() = "$host:${session.lowercase(java.util.Locale.ROOT)}"
    fun groupIn(favoritesSplit: Boolean): String? = if (favoritesSplit) starredGroup else group
    fun json(): JSONObject = JSONObject().put("kind", "tmux").put("name", name)
        .put("tmux_session", session).put("tmux_host", host).put("workspace", workspace).put("manual", manual)
        .apply { favorite?.let { put("favorite", it) }; muted?.let { put("muted", it) }; used?.let { put("used", it) }; input?.let { put("input", it) }; visits?.let { put("visits", JSONArray(it)) }; face?.let { put("face", it) }; color?.let { put("color", it) }; photo?.let { put("photo", it) }; group?.let { put("group", it) }; starredGroup?.let { put("starred_group", it) } }
}

data class AccountLayout(
    val revision: Long = 0,
    val workspaces: List<String> = emptyList(),
    val tabs: List<AccountTab> = emptyList(),
    val settings: Map<String, Boolean>? = null,
    val hosts: List<AccountHost>? = null,
    val removedHosts: List<Int> = emptyList(),
    val workspaceColors: Map<String, Int> = emptyMap(),
    val groupOrder: List<String>? = null,
) {
    fun validate(): AccountLayout {
        require(workspaceColors.all { (name, color) -> name in workspaces && color in 0 until BOT_COLORS }) { "Invalid workspace color" }
        require(hosts == null || AccountHosts.parse(JSONArray(hosts.map { it.json() })) == hosts) { "Invalid layout hosts" }
        require(removedHosts.size <= 3 && removedHosts.distinct().size == removedHosts.size && removedHosts.all { it in 0..2 }) { "Invalid removed hosts" }
        require(groupOrder == null || groupOrder.size <= MAX_GROUPS && groupOrder.distinct().size == groupOrder.size && groupOrder.all { validText(it, 64) }) { "Invalid group order" }
        require(settings == null || settings.keys.all { it in setOf("frequent", "favorites", "all", "frequent_first", PROACTIVE_SPLIT_SETTING) }) { "Invalid layout settings" }
        require(revision >= 0 && workspaces.size <= 9 && tabs.size <= 256) { "Invalid layout capacity or revision" }
        require(workspaces.distinct().size == workspaces.size && workspaces.all {
            validText(it, 32) && it.toByteArray(Charsets.UTF_8).size <= 31
        }) { "Workspace names must be unique and at most 31 UTF-8 bytes" }
        require(tabs.map { it.identity }.distinct().size == tabs.size && tabs.all {
            validText(it.name, 64) && it.host in 0..2 && Regex("[A-Za-z0-9_-]{1,63}").matches(it.session) && it.workspace in workspaces &&
                (it.used == null || it.used in 0..9_007_199_254_740_991L) &&
                (it.input == null || it.input in 0..9_007_199_254_740_991L) &&
                (it.photo == null || it.photo in 1..9_007_199_254_740_991L) &&
                (it.group == null || it.group.isEmpty() || validText(it.group, 64)) &&
                (it.starredGroup == null || it.starredGroup.isEmpty() || validText(it.starredGroup, 64)) &&
                (it.visits == null || it.visits.size <= MAX_VISITS && it.visits.all { v -> v in 0..9_007_199_254_740_991L } &&
                    it.visits.zipWithNext().all { (a, b) -> a < b })
        }) { "Invalid or duplicate account tab" }
        return this
    }

    fun json(includeWorkspaceColors: Boolean = true): JSONObject = JSONObject().put("schema", 1).put("revision", revision)
        .put("workspaces", JSONArray(workspaces.map { JSONObject().put("name", it).apply { if (includeWorkspaceColors) workspaceColors[it]?.let { color -> put("color", color) } } }))
        .put("tabs", JSONArray(tabs.map { it.json() }))
        .apply {
            settings?.let { put("settings", JSONObject(it)) }
            hosts?.let { put("hosts", JSONArray(it.map { host -> host.json() })) }
            if (removedHosts.isNotEmpty()) put("removed_hosts", JSONArray(removedHosts))
            groupOrder?.let { put("group_order", JSONArray(it)) }
        }

    fun sameContent(other: AccountLayout): Boolean = workspaces == other.workspaces && workspaceColors == other.workspaceColors && tabs == other.tabs && settings == other.settings && hosts.orEmpty() == other.hosts.orEmpty() && removedHosts == other.removedHosts && groupOrder.orEmpty() == other.groupOrder.orEmpty()

    fun workspaceColor(name: String): Int = workspaceColors[name] ?: workspaces.indexOf(name).coerceAtLeast(0) % BOT_COLORS

    fun renameTab(identity: String, name: String): AccountLayout = copy(tabs = tabs.map {
        if (it.identity == identity) it.copy(name = name, manual = true) else it
    }).validate()

    fun addTab(tab: AccountTab): AccountLayout = copy(tabs = tabs.filterNot { it.identity == tab.identity } + tab).validate()
    fun closeTab(identity: String): AccountLayout = copy(tabs = tabs.filterNot { it.identity == identity })
    fun moveTab(identity: String, workspace: String): AccountLayout = copy(tabs = tabs.map {
        if (it.identity == identity) it.copy(workspace = workspace) else it
    }).validate()
    fun setFavorite(identity: String, value: Boolean): AccountLayout = copy(tabs = tabs.map {
        if (it.identity == identity) it.copy(favorite = value) else it
    }).validate()
    fun setMuted(identity: String, value: Boolean): AccountLayout = copy(tabs = tabs.map {
        if (it.identity == identity) it.copy(muted = value) else it
    }).validate()
    fun stampUsed(identity: String, now: Long): AccountLayout = copy(tabs = tabs.map {
        if (it.identity == identity) it.copy(used = maxOf(it.used ?: 0, now)) else it
    }).validate()
    fun setSetting(key: String, value: Boolean): AccountLayout = copy(settings = settings.orEmpty() + (key to value)).validate()
    fun stampInput(identity: String, now: Long): AccountLayout = copy(tabs = tabs.map {
        if (it.identity == identity) it.copy(input = maxOf(it.input ?: 0, now), used = maxOf(it.used ?: 0, now)) else it
    }).validate()
    fun recordVisit(identity: String, startedAt: Long): AccountLayout {
        require(startedAt in 0..9_007_199_254_740_991L)
        return copy(tabs = tabs.map {
            if (it.identity == identity) it.copy(visits = mergeVisits(it.visits, listOf(startedAt))) else it
        }).validate()
    }
    fun setAppearance(identity: String, face: Int?, color: Int?): AccountLayout = copy(tabs = tabs.map {
        if (it.identity == identity) it.copy(face = face, color = color) else it
    }).validate()

    fun setWorkspaceColor(name: String, color: Int?): AccountLayout = copy(
        workspaceColors = if (color == null) workspaceColors - name else workspaceColors + (name to color),
    ).validate()

    fun renameWorkspace(old: String, name: String): AccountLayout = copy(
        workspaces = workspaces.map { if (it == old) name else it },
        workspaceColors = workspaceColors.mapKeys { (key, _) -> if (key == old) name else key },
        tabs = tabs.map { if (it.workspace == old) it.copy(workspace = name) else it },
    ).validate()

    fun renameGroup(old: String, name: String): AccountLayout {
        require(name.isNotBlank() && validText(name, 64)) { "Group name must be 1 to 64 characters" }
        require(name == old || tabs.none { it.group == name || it.starredGroup == name }) { "A group named $name already exists" }
        return copy(
            tabs = tabs.map {
                it.copy(
                    group = if (it.group == old) name else it.group,
                    starredGroup = if (it.starredGroup == old) name else it.starredGroup,
                )
            },
            groupOrder = groupOrder?.map { if (it == old) name else it }?.distinct(),
        ).validate()
    }

    fun groupNames(favoritesSplit: Boolean): List<String> {
        val position = groupOrder.orEmpty().withIndex().associate { (index, name) -> name to index }
        return tabs.mapNotNull { it.groupIn(favoritesSplit)?.takeIf(String::isNotEmpty) }.distinct()
            .sortedBy { position[it] ?: Int.MAX_VALUE }
    }

    fun setGroup(identity: String, name: String?, favoritesSplit: Boolean): AccountLayout {
        val tab = tabs.firstOrNull { it.identity == identity } ?: return this
        val value = name.orEmpty()
        if (name != null) {
            require(name.isNotBlank() && validText(name, 64)) { "Group name must be 1 to 64 characters" }
            val inView = tabs.any { it.groupIn(favoritesSplit) == name }
            val inOtherView = tabs.any { it.groupIn(!favoritesSplit) == name }
            require(inView || !inOtherView) { "A group named $name already exists" }
            require(inView || inOtherView || heldGroups().size < MAX_GROUPS) { "At most $MAX_GROUPS groups" }
        }
        val left = tab.groupIn(favoritesSplit).orEmpty()
        if (left == value) return this
        val moved = copy(tabs = tabs.map {
            when {
                it.identity != identity -> it
                favoritesSplit -> it.copy(starredGroup = value)
                else -> it.copy(group = value)
            }
        })
        return moved.copy(groupOrder = moved.groupOrderAfter(this, joined = name, left = left)).validate()
    }

    fun ungroup(name: String, favoritesSplit: Boolean): AccountLayout {
        if (tabs.none { it.groupIn(favoritesSplit) == name }) return this
        val loosened = copy(tabs = tabs.map {
            when {
                it.groupIn(favoritesSplit) != name -> it
                favoritesSplit -> it.copy(starredGroup = "")
                else -> it.copy(group = "")
            }
        })
        return loosened.copy(groupOrder = loosened.groupOrderAfter(this, joined = null, left = name)).validate()
    }

    private fun heldGroups(): Set<String> = tabs.flatMap { listOfNotNull(it.group, it.starredGroup) }
        .filterTo(LinkedHashSet()) { it.isNotEmpty() }

    private fun groupOrderAfter(previous: AccountLayout, joined: String?, left: String): List<String>? {
        val held = heldGroups()
        var order = groupOrder
        if (left.isNotEmpty() && left !in held) order = order?.filter { it != left }
        if (joined != null && joined !in previous.heldGroups() && order != null) {
            order = order.filter { it in held && it != joined } + joined
        }
        return order?.takeIf { it.isNotEmpty() }
    }

    companion object {
        private fun validText(text: String, limit: Int): Boolean = text.isNotEmpty() && text.length <= limit &&
            text.none { it.code < 32 || it.code == 127 } &&
            Charsets.UTF_8.newEncoder().canEncode(text)

        fun parse(json: JSONObject): AccountLayout {
            val required = setOf("schema", "revision", "workspaces", "tabs")
            val keys = json.keys().asSequence().toSet()
            require(keys.containsAll(required) && (keys - required).all { it in setOf("settings", "hosts", "removed_hosts", "group_order") } && json.get("schema") == 1)
            val settings = if (json.has("settings")) {
                val value = json.get("settings")
                require(value is JSONObject)
                value.keys().asSequence().associateWith { key ->
                    val flag = value.get(key)
                    require(flag is Boolean)
                    flag
                }
            } else null
            val revision = json.get("revision")
            require(revision is Number && revision.toDouble() == revision.toLong().toDouble())
            val ws = json.getJSONArray("workspaces")
            val tabs = json.getJSONArray("tabs")
            return AccountLayout(revision.toLong(), (0 until ws.length()).map {
                val w = ws.getJSONObject(it)
                require(w.keys().asSequence().toSet() in setOf(setOf("name"), setOf("name", "color")) && w.get("name") is String)
                if (w.has("color")) {
                    val color = w.get("color")
                    require(color is Number && color.toDouble() >= 0.0 && color.toDouble() == color.toInt().toDouble())
                }
                w.getString("name")
            }, (0 until tabs.length()).map {
                val t = tabs.getJSONObject(it)
                val required = setOf("kind", "name", "tmux_session", "tmux_host", "workspace")
                val keys = t.keys().asSequence().toSet()
                require(keys.containsAll(required) && (keys - required).all { it in setOf("manual", "favorite", "muted", "used", "visits", "input", "face", "color", "photo", "group", "starred_group") } && t.get("kind") == "tmux")
                require(listOf("name", "tmux_session", "workspace").all { key -> t.get(key) is String })
                val host = t.get("tmux_host")
                require(host is Number && host.toDouble() == host.toInt().toDouble())
                require(!t.has("manual") || t.get("manual") is Boolean)
                require(!t.has("favorite") || t.get("favorite") is Boolean)
                require(!t.has("muted") || t.get("muted") is Boolean)
                val used = if (t.has("used")) t.get("used") else null
                require(!t.has("used") || used is Number && used.toLong() in 0..9_007_199_254_740_991L &&
                    used.toString().toBigDecimalOrNull()?.compareTo(used.toLong().toBigDecimal()) == 0)
                val input = if (t.has("input")) t.get("input") else null
                require(!t.has("input") || input is Number && input.toLong() in 0..9_007_199_254_740_991L &&
                    input.toString().toBigDecimalOrNull()?.compareTo(input.toLong().toBigDecimal()) == 0)
                val visits = if (t.has("visits")) {
                    val values = t.get("visits")
                    require(values is JSONArray && values.length() <= MAX_VISITS)
                    (0 until values.length()).map { index ->
                        val value = values.get(index)
                        require(value is Number && value.toLong() in 0..9_007_199_254_740_991L &&
                            value.toString().toBigDecimalOrNull()?.compareTo(value.toLong().toBigDecimal()) == 0)
                        value.toLong()
                    }
                } else null
                val face = if (t.has("face")) t.getInt("face") else null
                require(face == null || face in 0..19)
                val color = if (t.has("color")) t.getInt("color") else null
                require(color == null || color >= 0)
                val photo = if (t.has("photo")) t.get("photo") else null
                require(!t.has("photo") || photo is Number && photo !is Double && photo !is Float && photo.toLong() in 1..9_007_199_254_740_991L)
                val group = if (t.has("group")) t.get("group") else null
                require(group == null || group is String && (group.isEmpty() || validText(group, 64)))
                val starredGroup = if (t.has("starred_group")) t.get("starred_group") else null
                require(starredGroup == null || starredGroup is String && (starredGroup.isEmpty() || validText(starredGroup, 64)))
                AccountTab(t.getString("name"), t.getString("tmux_session"), host.toInt(), t.getString("workspace"),
                    t.optBoolean("manual", false), if (t.has("favorite")) t.getBoolean("favorite") else null, (used as? Number)?.toLong(), visits, (input as? Number)?.toLong(),
                    if (t.has("muted")) t.getBoolean("muted") else null, face, botPaletteColor(color), (photo as? Number)?.toLong(), group as String?, starredGroup as String?)
            }, settings, if (json.has("hosts")) AccountHosts.parse(json.opt("hosts")) else null,
                if (json.has("removed_hosts")) {
                    val values = json.getJSONArray("removed_hosts")
                    (0 until values.length()).map { index ->
                        val slot = values.get(index)
                        require(slot is Number && slot.toInt() in 0..2)
                        slot.toInt()
                    }
                } else emptyList(),
                (0 until ws.length()).map { ws.getJSONObject(it) }.filter { it.has("color") && botPaletteColor(it.getInt("color")) != null }
                    .associate { it.getString("name") to it.getInt("color") },
                if (json.has("group_order")) {
                    val names = json.get("group_order")
                    require(names is JSONArray && names.length() <= MAX_GROUPS)
                    (0 until names.length()).map { index ->
                        require(names.get(index) is String)
                        names.getString(index)
                    }
                } else null).validate()
        }

        fun response(json: JSONObject): AccountLayout {
            val layout = parse(json.getJSONObject("layout"))
            require(json.getLong("revision") == layout.revision) { "Layout revision mismatch" }
            return layout
        }

        fun rebase(base: AccountLayout, edited: AccountLayout, remote: AccountLayout, renames: Map<String, String> = emptyMap()): AccountLayout {
            val old = base.tabs.associateBy { it.identity }
            val local = edited.tabs.associateBy { it.identity }
            val workspaces = remote.workspaces.filterNot { it in base.workspaces && it !in edited.workspaces }.toMutableList()
            edited.workspaces.filter { it !in base.workspaces && it !in workspaces }.forEach(workspaces::add)
            val tabs = remote.tabs.mapNotNull { r ->
                val b = old[r.identity] ?: return@mapNotNull r.copy(
                    used = listOfNotNull(r.used, local[r.identity]?.used).maxOrNull(),
                    input = listOfNotNull(r.input, local[r.identity]?.input).maxOrNull(),
                    visits = mergeVisits(r.visits, local[r.identity]?.visits),
                )
                val e = local[r.identity] ?: return@mapNotNull null
                r.copy(
                    name = if (e.name != b.name || e.manual != b.manual) e.name else r.name,
                    manual = if (e.name != b.name || e.manual != b.manual) e.manual else r.manual,
                    workspace = if (e.workspace != b.workspace) e.workspace else r.workspace,
                    favorite = if (e.favorite != b.favorite) e.favorite else r.favorite,
                    muted = if (e.muted != b.muted) e.muted else r.muted,
                    face = if (e.face != b.face) e.face else r.face,
                    color = if (e.color != b.color) e.color else r.color,
                    photo = r.photo,
                    group = if (e.group != b.group) e.group else r.group,
                    starredGroup = if (e.starredGroup != b.starredGroup) e.starredGroup else r.starredGroup,
                    used = listOfNotNull(b.used, e.used, r.used).maxOrNull(),
                    input = listOfNotNull(b.input, e.input, r.input).maxOrNull(),
                    visits = mergeVisits(b.visits, e.visits, r.visits),
                )
            }.toMutableList()
            edited.tabs.filter { it.identity !in old && tabs.none { r -> r.identity == it.identity } }.forEach { tabs.add(it.copy(photo = null)) }
            tabs.map { it.workspace }.filterNot { it in workspaces }.distinct().forEach(workspaces::add)
            val orderedTabs = if (base.tabs.map { it.identity } != edited.tabs.map { it.identity }) {
                val byId = tabs.associateBy { it.identity }
                edited.tabs.mapNotNull { byId[it.identity] } + tabs.filterNot { it.identity in local }
            } else tabs
            val orderedWorkspaces = if (base.workspaces != edited.workspaces) {
                edited.workspaces.filter { it in workspaces } + workspaces.filterNot { it in edited.workspaces }
            } else workspaces
            val settings = if (edited.settings == base.settings) remote.settings else {
                val merged = remote.settings.orEmpty().toMutableMap()
                (base.settings.orEmpty().keys + edited.settings.orEmpty().keys).forEach { key ->
                    if (edited.settings?.get(key) != base.settings?.get(key)) {
                        edited.settings?.get(key)?.let { merged[key] = it } ?: merged.remove(key)
                    }
                }
                merged.takeIf { it.isNotEmpty() || edited.settings != null || remote.settings != null }
            }
            val colors = remote.workspaceColors.toMutableMap()
            (base.workspaceColors.keys + edited.workspaceColors.keys).forEach { name ->
                if (edited.workspaceColors[name] != base.workspaceColors[name]) {
                    edited.workspaceColors[name]?.let { colors[name] = it } ?: colors.remove(name)
                }
            }
            renames.forEach { (old, name) ->
                if (old in base.workspaces && old in remote.workspaces && name in edited.workspaces &&
                    edited.workspaceColors[name] == base.workspaceColors[old]) {
                    remote.workspaceColors[old]?.let { colors[name] = it } ?: colors.remove(name)
                }
            }
            return remote.copy(workspaces = orderedWorkspaces, tabs = orderedTabs, settings = settings,
                workspaceColors = colors.filterKeys { it in orderedWorkspaces },
                groupOrder = rebaseGroupOrder(base.groupOrder.orEmpty(), edited.groupOrder.orEmpty(), remote.groupOrder)).validate()
        }

        private fun rebaseGroupOrder(base: List<String>, edited: List<String>, remote: List<String>?): List<String>? {
            if (base == edited) return remote
            val merged = (edited + remote.orEmpty().filter { it !in base }).distinct().take(MAX_GROUPS)
            return merged.takeIf { it.isNotEmpty() }
        }
    }
}

data class PendingLayout(
    val base: AccountLayout,
    val edited: AccountLayout = base,
    val workspaceRenames: Map<String, String> = emptyMap(),
) {
    val dirty: Boolean get() = !base.sameContent(edited)

    fun edit(layout: AccountLayout): PendingLayout = copy(
        edited = layout,
        workspaceRenames = workspaceRenames.filterValues { it in layout.workspaces },
    )

    fun renameWorkspace(old: String, name: String): PendingLayout {
        val layout = edited.renameWorkspace(old, name)
        if (old == name) return edit(layout)
        val origin = workspaceRenames.entries.firstOrNull { it.value == old }?.key ?: old
        val renames = workspaceRenames - origin
        return copy(edited = layout, workspaceRenames = renames + (origin to name))
    }

    fun pull(remote: AccountLayout): PendingLayout {
        val renames = workspaceRenames.filter { (old, name) -> old in remote.workspaces && name in edited.workspaces }
        return PendingLayout(remote, AccountLayout.rebase(base, edited, remote, workspaceRenames), renames)
    }

    fun acknowledge(sent: AccountLayout, remote: AccountLayout): PendingLayout =
        PendingLayout(remote, AccountLayout.rebase(sent, edited, remote))

    fun acknowledge(sent: PendingLayout, remote: AccountLayout): PendingLayout {
        val renames = workspaceRenames.mapNotNull { (origin, name) ->
            val sentName = sent.workspaceRenames[origin] ?: origin
            if (sentName in sent.edited.workspaces && sentName != name && name in edited.workspaces) sentName to name else null
        }.toMap()
        return PendingLayout(remote, AccountLayout.rebase(sent.edited, edited, remote, renames),
            renames.filterKeys { it in remote.workspaces })
    }

    fun json(): JSONObject = JSONObject().put("base", base.json()).put("edited", edited.json())
        .apply { if (workspaceRenames.isNotEmpty()) put("workspaceRenames", JSONObject(workspaceRenames)) }

    companion object {
        fun parse(json: JSONObject): PendingLayout {
            val renames = json.optJSONObject("workspaceRenames")
            return PendingLayout(AccountLayout.parse(json.getJSONObject("base")), AccountLayout.parse(json.getJSONObject("edited")),
                renames?.keys()?.asSequence()?.associateWith { renames.getString(it) }.orEmpty())
        }
    }
}
