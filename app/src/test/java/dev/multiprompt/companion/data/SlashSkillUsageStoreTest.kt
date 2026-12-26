package dev.multiprompt.companion.data

import android.app.Application
import android.content.Context
import dev.multiprompt.companion.model.SlashSkillUsage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SlashSkillUsageStoreTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test fun usageSurvivesRecreation() {
        val store = SlashSkillUsageStore(context)
        assertEquals(emptyMap<String, SlashSkillUsage>(), store.usage.value)
        store.record(listOf("/Poteto-Mode", "unslop"), 42)
        store.record(listOf("poteto-mode"), 50)
        val expected = mapOf("poteto-mode" to SlashSkillUsage(2, 50), "unslop" to SlashSkillUsage(1, 42))
        assertEquals(expected, store.usage.value)
        assertEquals(expected, SlashSkillUsageStore(context).usage.value)
    }

    @Test fun damagedDataStartsEmptyAndRecordsAgain() {
        context.getSharedPreferences("slash_skill_usage", Context.MODE_PRIVATE).edit()
            .putString("slash_command_usage", "{broken").commit()
        val store = SlashSkillUsageStore(context)
        assertEquals(emptyMap<String, SlashSkillUsage>(), store.usage.value)
        store.record(listOf("review"), 7)
        assertEquals(mapOf("review" to SlashSkillUsage(1, 7)), SlashSkillUsageStore(context).usage.value)
    }
}
