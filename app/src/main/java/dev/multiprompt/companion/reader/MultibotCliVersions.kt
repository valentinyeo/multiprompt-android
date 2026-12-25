package dev.multiprompt.companion.reader

data class MultibotCliVersionInfo(val installed: String, val latest: String? = null)

typealias HostCliVersions = Map<String, Map<String, MultibotCliVersionInfo>>

object MultibotCliVersions {
    private data class Semver(val major: ULong, val minor: ULong, val patch: ULong) : Comparable<Semver> {
        override fun compareTo(other: Semver): Int = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
        override fun toString(): String = "$major.$minor.$patch"
    }

    private val SEPARATOR = Regex("[^A-Za-z0-9.]")

    private fun semver(raw: String): Semver? = raw.split(SEPARATOR).firstNotNullOfOrNull { word ->
        val token = word.trimEnd('.')
        val bare = if (token.startsWith("v", ignoreCase = true)) token.drop(1) else token
        val parts = bare.split('.').map { it.toULongOrNull() ?: return@firstNotNullOfOrNull null }
        if (parts.size == 3) Semver(parts[0], parts[1], parts[2]) else null
    }

    fun parseCliVersion(raw: String): String? = semver(raw)?.toString()

    fun isNewerSemver(installed: String, candidate: String): Boolean {
        val current = semver(installed) ?: return false
        val offered = semver(candidate) ?: return false
        return offered > current
    }

    fun newestVersionForAgent(agent: String, hostCliVersions: HostCliVersions, currentInfo: MultibotCliVersionInfo?): String? =
        (listOfNotNull(currentInfo?.latest) + hostCliVersions.values.mapNotNull { it[agent] }.flatMap { listOfNotNull(it.installed, it.latest) })
            .filter { semver(it) != null }
            .reduceOrNull { newest, candidate -> if (isNewerSemver(newest, candidate)) candidate else newest }

    fun hasUpdate(agent: String, info: MultibotCliVersionInfo, allHostCliVersions: HostCliVersions = emptyMap()): Boolean =
        newestVersionForAgent(agent, allHostCliVersions, info)?.let { isNewerSemver(info.installed, it) } == true

    fun formatBadge(info: MultibotCliVersionInfo, hasUpdate: Boolean, newest: String? = info.latest): String =
        if (hasUpdate && newest != null) "v${info.installed} · $newest available" else "v${info.installed}"
}
