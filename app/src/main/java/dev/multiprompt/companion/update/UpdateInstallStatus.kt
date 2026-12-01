package dev.multiprompt.companion.update

import android.content.pm.PackageInstaller

object UpdateInstallStatus {
    data class Report(
        val release: UpdateRelease?,
        val status: Int,
        val message: String?,
    )

    fun apply(manager: UpdateManager?, report: Report) {
        val release = report.release ?: return
        if (report.status == PackageInstaller.STATUS_SUCCESS) return
        if (report.status == PackageInstaller.STATUS_PENDING_USER_ACTION) return
        val target = manager ?: return
        if (report.status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            target.installAborted(release)
        } else {
            target.installFailed(release, report.message ?: "Android could not install the update")
        }
    }

    fun encode(release: UpdateRelease): String = listOf(
        release.versionCode.toString(),
        release.versionName,
        release.apkUrl,
        release.sha256,
        release.sizeBytes.toString(),
        release.notes,
    ).joinToString(SEPARATOR)

    fun decode(raw: String?): UpdateRelease? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(SEPARATOR, limit = 6)
        if (parts.size < 6) return null
        return runCatching {
            UpdateRelease(
                versionCode = parts[0].toLong(),
                versionName = parts[1],
                apkUrl = parts[2],
                sha256 = parts[3],
                sizeBytes = parts[4].toLong(),
                notes = parts[5],
            )
        }.getOrNull()
    }

    private const val SEPARATOR = "\u001f"
}
