package dev.multiprompt.companion.upload

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DeviceFileTest {
    @Test
    fun aDisplayNameWithoutAnExtensionTakesOneFromTheMimeType() {
        assertEquals("1000000039.jpg", DeviceFile.displayName("1000000039", "", "image/jpeg"))
        assertEquals("1000000039.jpg", DeviceFile.displayName("", "1000000039", "image/jpeg"))
        assertEquals("photo.png", DeviceFile.displayName("photo", "", "image/png"))
        assertEquals("photo.webp", DeviceFile.displayName("photo", "", "image/webp"))
        assertEquals("scan.pdf", DeviceFile.displayName("scan", "", "application/pdf"))
        assertEquals("clip.mp4", DeviceFile.displayName("clip", "", "video/mp4"))
    }

    @Test
    fun aDisplayNameThatAlreadyHasAnExtensionKeepsIt() {
        assertEquals("holiday.jpg", DeviceFile.displayName("holiday.jpg", "", "image/png"))
        assertEquals("archive.tar.gz", DeviceFile.displayName("archive.tar.gz", "", "application/gzip"))
        assertEquals(".hidden.png", DeviceFile.displayName(".hidden", "", "image/png"))
        assertEquals("my file.jpg", DeviceFile.displayName("my file", "", "image/jpeg"))
    }

    @Test
    fun unknownOrMissingMimeTypesLeaveTheNameAlone() {
        assertEquals("1000000039", DeviceFile.displayName("1000000039", "", null))
        assertEquals("1000000039", DeviceFile.displayName("1000000039", "", ""))
        assertEquals("1000000039", DeviceFile.displayName("1000000039", "", "application/octet-stream"))
        assertEquals("1000000039", DeviceFile.displayName("", "1000000039", "APPLICATION/OCTET-STREAM; charset=binary"))
        assertEquals("file", DeviceFile.displayName("", "", "application/octet-stream"))
        assertNull(DeviceFile.extensionFor("application/octet-stream"))
        assertEquals("file", DeviceFile.displayName("", "", null))
    }

    @Test
    fun anUnknownImageMimeTypeFallsBackToAnImageExtension() {
        assertEquals("jpg", DeviceFile.extensionFor("image/x-mbru-unknown"))
        assertEquals("jpg", DeviceFile.extensionFor("image/"))
        assertNull(DeviceFile.extensionFor("application/x-mbru-unknown"))
    }

    @Test
    fun mimeParametersAndCaseDoNotStopTheExtensionLookup() {
        assertEquals("jpg", DeviceFile.extensionFor("IMAGE/JPEG"))
        assertEquals("png", DeviceFile.extensionFor("image/png; charset=binary"))
    }
}
