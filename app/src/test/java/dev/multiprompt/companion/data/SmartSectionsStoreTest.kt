package dev.multiprompt.companion.data

import android.app.Application
import dev.multiprompt.companion.ui.SmartSection
import dev.multiprompt.companion.ui.SmartSectionsConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SmartSectionsStoreTest {
    private fun store() = SessionReadStore(RuntimeEnvironment.getApplication())

    @Test fun eachSwitchSurvivesANewStoreOnItsOwn() {
        assertEquals(SmartSectionsConfig(), store().smartSectionsConfig())
        repeat(4) { on ->
            val config = SmartSectionsConfig(enabled = on == 0, unread = on == 1, proactive = on == 2, idle = on == 3)
            store().setSmartSectionsConfig(config)
            assertEquals(config, store().smartSectionsConfig())
            assertEquals(
                listOf(on == 0, on == 1, on == 2, on == 3),
                store().let { listOf(it.allSmartSections(), it.allSmartSectionUnread(), it.allSmartSectionProactive(), it.allSmartSectionIdle()) },
            )
        }
    }

    @Test fun turningOnOneSectionAndHidingItAgainSurviveANewStore() {
        val alone = store().smartSectionsConfig().withSection(SmartSection.UNREAD, true)
        store().setSmartSectionsConfig(alone)
        assertEquals(SmartSectionsConfig(enabled = true, unread = true, proactive = false, idle = false), store().smartSectionsConfig())
        store().setSmartSectionsConfig(store().smartSectionsConfig().withSection(SmartSection.UNREAD, false))
        assertEquals(SmartSectionsConfig(enabled = false, unread = false, proactive = false, idle = false), store().smartSectionsConfig())
        store().setSmartSectionsConfig(store().smartSectionsConfig().withEnabled(true))
        assertEquals(SmartSectionsConfig(enabled = true), store().smartSectionsConfig())
    }

    @Test fun idleStartsCollapsedAndEveryChoiceSurvivesANewStore() {
        assertEquals(emptyMap<String, Boolean>(), store().smartSectionCollapsed())
        assertTrue(store().isSmartSectionCollapsed(SmartSection.IDLE))
        assertFalse(store().isSmartSectionCollapsed(SmartSection.ACTIVE))

        store().setSmartSectionCollapsed(SmartSection.IDLE, false)
        store().setSmartSectionCollapsed(SmartSection.UNREAD, true)
        assertFalse(store().isSmartSectionCollapsed(SmartSection.IDLE))
        assertTrue(store().isSmartSectionCollapsed(SmartSection.UNREAD))
        assertEquals(mapOf(SmartSection.UNREAD.id to true, SmartSection.IDLE.id to false), store().smartSectionCollapsed())
        assertEquals(emptySet<String>(), store().collapsedInboxSections())
    }
}
