package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.multiprompt.companion.reader.ChatHistoryMessage
import dev.multiprompt.companion.reader.MultibotMessage
import dev.multiprompt.companion.reader.MultibotMessageBlock
import dev.multiprompt.companion.reader.MultibotPromptOption
import dev.multiprompt.companion.reader.MultibotPromptQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PromptAnswersTest {
    @get:Rule val compose = createComposeRule()

    private fun block(vararg questions: MultibotPromptQuestion) =
        MultibotMessageBlock.QuestionPrompt("prompt-1", "claude", questions.toList())

    private fun question(
        text: String,
        header: String = "",
        multiSelect: Boolean = false,
        vararg options: Pair<String, String>,
    ) = MultibotPromptQuestion(text, header, multiSelect, options.map { MultibotPromptOption(it.first, it.second) })

    private val approvalQuestion = question(
        "Claude wants to run `rm -rf build`",
        header = "Permission",
        options = arrayOf("Allow" to "Run this command once", "Deny" to "Do not run it"),
    )

    private val choiceQuestion = question(
        "Which route?",
        header = "Mode",
        options = arrayOf("Create" to "Keep work separate", "Keep" to "Current setup"),
    )

    private fun render(promptBlock: MultibotMessageBlock.QuestionPrompt, onSelect: PromptOptionSender) {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MultibotMessageBlocks(
                        MultibotMessage(id = "m", role = "assistant", text = "", blocks = listOf(promptBlock)),
                        onSelectPromptOption = onSelect,
                    )
                }
            }
        }
    }

    @Test fun optionAnswerMatchesDesktopNumberColonLabel() {
        val prompt = PromptAnswers.prompt(block(choiceQuestion))!!
        assertEquals("1: Create", PromptAnswers.singleOptionReply(prompt.questions.single().options.first()))
        assertEquals("2: Keep", PromptAnswers.singleOptionReply(prompt.questions.single().options.last()))
    }

    @Test fun multiSelectAnswerJoinsChosenLabelsInOrder() {
        val prompt = PromptAnswers.prompt(block(choiceQuestion))!!
        val question = prompt.questions.single()
        assertEquals("1: Create, 2: Keep", PromptAnswers.answer(question.copy(multiSelect = true), setOf(1, 0)))
        assertEquals("2: Keep", PromptAnswers.answer(question, setOf(1)))
        assertNull(PromptAnswers.answer(question, emptySet()))
        assertNull(PromptAnswers.multiOptionReply(emptyList()))
    }

    @Test fun approvalQuestionsAreDetectedFromTheirOptions() {
        assertEquals(PromptAnswers.Kind.Approval, PromptAnswers.prompt(block(approvalQuestion))!!.kind)
        assertEquals(PromptAnswers.Kind.Choice, PromptAnswers.prompt(block(choiceQuestion))!!.kind)
        assertTrue(PromptAnswers.allowVerdict("Allow"))
        assertTrue(PromptAnswers.allowVerdict("Yes, and do not ask again"))
        assertTrue(PromptAnswers.denyVerdict("Deny"))
        assertTrue(PromptAnswers.denyVerdict("Decline, keep the current plan"))
        assertFalse(PromptAnswers.allowVerdict("Deny"))
        assertFalse(PromptAnswers.allowVerdict("Allowance report"))
    }

    @Test fun allowAndDenyReplyWithTheMatchingOption() {
        val prompt = PromptAnswers.prompt(block(approvalQuestion))!!
        val question = prompt.questions.single()
        assertEquals("1: Allow", PromptAnswers.approvalReply(question, true))
        assertEquals("2: Deny", PromptAnswers.approvalReply(question, false))
        assertNull(PromptAnswers.approvalReply(question.copy(options = emptyList()), true))
    }

    @Test fun malformedPromptIsRejectedInsteadOfRendered() {
        assertNull(PromptAnswers.prompt(MultibotMessageBlock.QuestionPrompt("  ", "claude", listOf(choiceQuestion))))
        assertNull(PromptAnswers.prompt(block(choiceQuestion.copy(options = emptyList()))))
        assertNull(PromptAnswers.prompt(block(choiceQuestion.copy(options = listOf(MultibotPromptOption(" ", ""))))))
    }

    @Test fun secondTapOnTheSameQuestionCannotSendTwice() {
        val guard = PromptTapGuard()
        val questionLock = PromptAnswers.questionKey("prompt-1", 0)
        assertTrue(guard.submit(questionLock))
        assertFalse(guard.submit(questionLock))
        assertFalse(guard.submit(questionLock, accept = false))
        assertTrue(guard.answered(questionLock))
        assertFalse(guard.answered(PromptAnswers.questionKey("prompt-1", 1)))
        guard.unmark(questionLock)
        assertFalse(guard.answered(questionLock))
        assertTrue(guard.submit(questionLock))
    }

    @Test fun aFailedSendLeavesTheQuestionOpenForAnotherTry() {
        val sent = mutableListOf<String>()
        render(block(choiceQuestion)) { reply, onResult -> sent += reply; onResult(sent.size > 1) }
        compose.onNodeWithText("Create").performClick()
        compose.runOnIdle { assertEquals(listOf("1: Create"), sent) }
        compose.onNodeWithText("Create").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("1: Create", "1: Create"), sent) }
        compose.onNodeWithText("Answer sent").assertIsDisplayed()
        compose.onNodeWithText("Keep").assertHasNoClickAction()
    }

    @Test fun secondQuestionStaysOpenWhileTheFirstIsAnswered() {
        val route = question("Which route?", header = "Mode", options = arrayOf("Create" to "Keep work separate", "Keep" to "Current setup"))
        val size = question("Which size?", header = "Size", options = arrayOf("Small" to "One job", "Large" to "Two jobs"))
        val sent = mutableListOf<String>()
        render(block(route, size)) { reply, onResult -> sent += reply; onResult(true) }
        compose.onNodeWithText("Create").performClick()
        compose.runOnIdle { assertEquals(listOf("1: Create"), sent) }
        compose.onNodeWithText("Keep").assertHasNoClickAction()
        compose.onNodeWithText("Small").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("1: Create", "1: Small"), sent) }
        compose.onNodeWithText("Large").assertHasNoClickAction()
    }

    @Test fun everyDistinctApprovalOptionIsAClickableButton() {
        val threeWay = question(
            "Claude wants to run `rm -rf build`",
            header = "Permission",
            options = arrayOf("Allow" to "Run this command once", "Always allow" to "Run without asking again", "Deny" to "Do not run it"),
        )
        val sent = mutableListOf<String>()
        render(block(threeWay)) { reply, onResult -> sent += reply; onResult(true) }
        compose.onNodeWithText("Allow").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Always allow").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Deny").assertIsDisplayed()
        compose.onNodeWithText("Always allow").performClick()
        compose.runOnIdle { assertEquals(listOf("2: Always allow"), sent) }
        compose.onNodeWithText("Allow").assertIsNotEnabled()
        compose.onNodeWithText("Deny").assertIsNotEnabled()
    }

    @Test fun onlyThePromptAfterTheLastUserMessageStaysLive() {
        val prompt = MultibotMessage("m1", "assistant", "", blocks = listOf(block(choiceQuestion)))
        val answer = ChatHistoryMessage("a1", "assistant", "picked", "", 0, 0, multibot = MultibotMessage("m2", "assistant", "picked"))
        val latest = ChatHistoryMessage("a2", "assistant", "", "", 0, 0, multibot = prompt)
        assertEquals(prompt, LatestPrompt.liveMultibotMessage(listOf(latest)))
        assertEquals(prompt, LatestPrompt.liveMultibotMessage(listOf(ChatHistoryMessage("u", "user", "hi", "", 0, 0), latest)))
        assertNull(LatestPrompt.liveMultibotMessage(listOf(latest, ChatHistoryMessage("u", "user", "next", "", 0, 0))))
        assertNull(LatestPrompt.liveMultibotMessage(listOf(latest, answer)))
        assertNull(LatestPrompt.liveMultibotMessage(emptyList()))
    }

    @Test fun approvalKeepsAllowAndDenyAsSeparateButtons() {
        val sent = mutableListOf<String>()
        render(block(approvalQuestion)) { reply, onResult -> sent += reply; onResult(true) }
        compose.onNodeWithText("Allow").assertIsDisplayed().performClick()
        compose.onNodeWithText("Allow").assertIsNotEnabled()
        compose.onNodeWithText("Deny").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(listOf("1: Allow"), sent) }
    }

    @Test fun denySendsTheDenyOptionAndLocksTheCard() {
        val sent = mutableListOf<String>()
        render(block(approvalQuestion)) { reply, onResult -> sent += reply; onResult(true) }
        compose.onNodeWithText("Deny").performClick()
        compose.onNodeWithText("Deny").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(listOf("2: Deny"), sent) }
    }

    @Test fun tappingAChoiceSendsTheAnswerOnceAndLocksTheCard() {
        val sent = mutableListOf<String>()
        render(block(choiceQuestion)) { reply, onResult -> sent += reply; onResult(true) }
        compose.onNodeWithText("Create").assertIsDisplayed().performClick()
        compose.onNodeWithText("Answer sent").assertIsDisplayed()
        compose.onNodeWithText("Keep").assertHasNoClickAction()
        compose.runOnIdle { assertEquals(listOf("1: Create"), sent) }
    }
}
