package dev.multiprompt.companion.data

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CollapsedInboxSectionsStoreTest {
    @Test
    fun everySectionStartsExpandedAndCollapsedKeysSurviveANewStore() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(emptySet<String>(), SessionReadStore(app).collapsedInboxSections())

        SessionReadStore(app).setCollapsedInboxSections(setOf("pinned-section", "group:Runners"))
        assertEquals(setOf("pinned-section", "group:Runners"), SessionReadStore(app).collapsedInboxSections())

        SessionReadStore(app).setCollapsedInboxSections(emptySet())
        assertEquals(emptySet<String>(), SessionReadStore(app).collapsedInboxSections())
    }
}
