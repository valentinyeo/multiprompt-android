package dev.multiprompt.companion.update

object UpdateApkVerification {
    fun validateSha256(actualHex: String, expectedHex: String) {
        require(actualHex.equals(expectedHex, ignoreCase = false)) {
            "The APK checksum does not match the release manifest"
        }
    }

    fun validateMetadata(
        expectedPackage: String,
        archivePackage: String?,
        manifestVersion: Long,
        installedVersion: Long,
        archiveVersion: Long,
        installedSigners: Set<String>,
        archiveSigners: Set<String>,
    ) {
        require(archivePackage == expectedPackage) { "The APK belongs to a different app" }
        require(archiveVersion == manifestVersion) { "The APK version does not match the manifest" }
        require(archiveVersion > installedVersion) { "The APK is not newer than this app" }
        require(installedSigners.isNotEmpty() && installedSigners == archiveSigners) {
            "The APK signing certificate does not match the installed app"
        }
    }
}
