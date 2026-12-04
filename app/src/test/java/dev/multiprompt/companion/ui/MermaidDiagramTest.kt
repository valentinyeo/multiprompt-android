package dev.multiprompt.companion.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class MermaidDiagramTest {
    private fun flow(source: String) = MermaidDiagram.parse(source) as? MermaidDiagram.Flow

    @Test
    fun topDownGraphKeepsNodeShapesAndLabels() {
        val diagram = flow(
            """
            graph TD
              A[Start] --> B(Round)
              B --> C{Choice}
              C -->|yes| D((Circle))
              C -->|no| E([Stadium])
              E --> F["Quoted label"]
            """.trimIndent(),
        )
        assertTrue(diagram != null)
        assertTrue(diagram!!.nodes.size == 6)
        assertTrue(diagram.edges.size == 5)
        assertTrue(diagram.nodes.any { it.id == "A" && it.label == "Start" && it.shape == MermaidShape.RECT })
        assertTrue(diagram.nodes.any { it.id == "B" && it.shape == MermaidShape.ROUND })
        assertTrue(diagram.nodes.any { it.id == "C" && it.shape == MermaidShape.DIAMOND })
        assertTrue(diagram.nodes.any { it.id == "D" && it.shape == MermaidShape.CIRCLE })
        assertTrue(diagram.nodes.any { it.id == "E" && it.shape == MermaidShape.STADIUM })
        assertTrue(diagram.nodes.any { it.id == "F" && it.label == "Quoted label" })
        assertTrue(diagram.edges.any { it.from == "C" && it.to == "D" && it.label == "yes" })
        assertTrue(diagram.edges.any { it.from == "C" && it.to == "E" && it.label == "no" })
    }

    @Test
    fun leftToRightFlowchartAndSpacedEdgeLabelsParse() {
        val diagram = flow(
            """
            flowchart LR
              build --> test
              test -- on green -- deploy
              deploy -->|fail| rollback
            """.trimIndent(),
        )
        assertTrue(diagram != null)
        assertEquals(MermaidDirection.LEFT_RIGHT, diagram!!.direction)
        assertEquals(4, diagram.nodes.size)
        assertEquals(3, diagram.edges.size)
        assertTrue(diagram.edges.any { it.from == "test" && it.to == "deploy" && it.label == "on green" })
        assertTrue(diagram.edges.any { it.from == "deploy" && it.to == "rollback" && it.label == "fail" })
    }

    @Test
    fun dottedAndThickEdgesKeepTheirStroke() {
        val diagram = flow(
            """
            graph TD
              A -.-> B
              A ==> C
              A --- D
              A == thick == E
            """.trimIndent(),
        )
        assertTrue(diagram != null)
        assertEquals(MermaidStroke.DOTTED, diagram!!.edges.first { it.to == "B" }.stroke)
        assertEquals(MermaidStroke.THICK, diagram.edges.first { it.to == "C" }.stroke)
        assertEquals(MermaidStroke.SOLID, diagram.edges.first { it.to == "D" }.stroke)
        assertTrue(diagram.edges.any { it.to == "E" && it.stroke == MermaidStroke.THICK && it.label == "thick" })
    }

    @Test
    fun bottomUpAndReverseDirectionsAreRecognised() {
        assertEquals(MermaidDirection.BOTTOM_UP, flow("graph BT\n A --> B")?.direction)
        assertEquals(MermaidDirection.RIGHT_LEFT, flow("graph RL\n A --> B")?.direction)
        assertEquals(MermaidDirection.TOP_DOWN, flow("graph TB\n A --> B")?.direction)
        assertEquals(MermaidDirection.TOP_DOWN, flow("graph\n A --> B")?.direction)
    }

    @Test
    fun sequenceDiagramListsParticipantsAndMessages() {
        val diagram = MermaidDiagram.parse(
            """
            sequenceDiagram
              participant user as Person
              actor agent as Agent
              user->>agent: please build
              agent-->>user: Built it
            """.trimIndent(),
        ) as? MermaidDiagram.Sequence
        assertTrue(diagram != null)
        assertEquals(2, diagram!!.actors.size)
        assertEquals("Person", diagram.actors.first { it.id == "user" }.label)
        assertEquals(2, diagram.steps.size)
        assertEquals("please build", diagram.steps[0].message)
        assertTrue(diagram.steps[1].dotted)
    }

    @Test
    fun stateDiagramRecognisesStartAndEndStates() {
        val diagram = MermaidDiagram.parse(
            """
            stateDiagram-v2
              state "Waiting for review" as review
              [*] --> idle
              idle --> review : open pr
              review --> [*]
            """.trimIndent(),
        ) as? MermaidDiagram.States
        assertTrue(diagram != null)
        assertEquals(3, diagram!!.edges.size)
        assertTrue(diagram.nodes.any { it.shape == MermaidShape.START })
        assertTrue(diagram.nodes.any { it.shape == MermaidShape.END })
        assertTrue(diagram.nodes.any { it.id == "review" && it.label == "Waiting for review" })
        assertTrue(diagram.edges.any { it.label == "open pr" })
    }

    @Test
    fun unsupportedOrBrokenSourcesFallBackToRawCode() {
        assertNull(MermaidDiagram.parse(""))
        assertNull(MermaidDiagram.parse("   \n  \n"))
        assertNull(MermaidDiagram.parse("graph TD"))
        assertNull(MermaidDiagram.parse("pie\n \"Dogs\": 42"))
        assertNull(MermaidDiagram.parse("gantt\n title A"))
        assertNull(MermaidDiagram.parse("classDiagram\n A <|-- B"))
        assertNull(MermaidDiagram.parse("sequenceDiagram\n participant nobody"))
        assertNull(MermaidDiagram.parse("stateDiagram-v2\n state only"))
        assertNull(MermaidDiagram.parse("graph TD\n A[broken"))
        assertNull(MermaidDiagram.parse("graph XY\n A --> B"))
    }

    @Test
    fun layoutProducesFinitePositiveGeometryForBothDirections() {
        val vertical = flow("graph TD\n A[One] --> B(Two)\n B --> C{Three}")!!
        val verticalLayout = MermaidLayout.flow(vertical) { MermaidTextSize(it.length * 6f, 12f) }
        assertTrue(verticalLayout.width > 0f)
        assertTrue(verticalLayout.height > 0f)
        assertTrue(verticalLayout.width.isFinite() && verticalLayout.height.isFinite())
        assertEquals(3, verticalLayout.nodes.size)
        assertEquals(2, verticalLayout.edges.size)
        assertTrue(verticalLayout.nodes.all { it.left >= 0f && it.top >= 0f })
        val flat = flow("graph LR\n A[One] --> B(Two)")!!
        val flatLayout = MermaidLayout.flow(flat) { MermaidTextSize(it.length * 6f, 12f) }
        assertTrue(flatLayout.width > flatLayout.height)
    }

    @Test
    fun sequenceLayoutStacksStepsBelowActors() {
        val diagram = MermaidDiagram.parse(
            "sequenceDiagram\n participant a as A\n participant b as B\n a->>b: one\n b-->>a: two",
        ) as MermaidDiagram.Sequence
        val layout = MermaidLayout.sequence(diagram) { MermaidTextSize(it.length * 6f, 12f) }
        assertEquals(2, layout.actors.size)
        assertEquals(2, layout.steps.size)
        assertTrue(layout.steps[1].y > layout.steps[0].y)
        assertTrue(layout.steps[0].y > layout.actorHeight)
        assertTrue(layout.width > 0f && layout.height > 0f)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h844dp-mdpi")
class MermaidCardTest {
    private val scheduler = TestCoroutineScheduler()

    @get:Rule
    val compose = createComposeRule(effectContext = UnconfinedTestDispatcher(scheduler))

    private fun show(source: String) {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(340.dp)) {
                    MarkdownText(source, 15.sp, MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.primary)
                }
            }
        }
    }

    private val chart = """
        Here is the flow.

        ```mermaid
        graph TD
          A[Ask] --> B{Approved?}
          B -->|yes| C[Ship]
          B -->|no| D[Fix]
        ```
    """.trimIndent()

    @Test
    fun mermaidFenceStartsOnTheDiagramView() {
        show(chart)
        compose.onNodeWithTag("mermaid-card").assertExists()
        compose.onNodeWithTag("mermaid-diagram").assertExists()
        compose.onNodeWithTag("mermaid-view-diagram").assertExists()
        compose.onNodeWithTag("mermaid-view-code").assertExists()
        compose.onNodeWithText("Diagram").assertExists()
        compose.onNodeWithText("Code").assertExists()
        compose.onNodeWithTag("md-code").assertDoesNotExist()
    }

    @Test
    fun codeToggleShowsTheRawFenceAndDiagramToggleBringsTheCanvasBack() {
        show(chart)
        compose.onNodeWithTag("mermaid-view-code").performClick()
        compose.onNodeWithTag("mermaid-code").assertExists()
        compose.onNodeWithTag("mermaid-diagram").assertDoesNotExist()
        compose.onNodeWithTag("mermaid-view-diagram").performClick()
        compose.onNodeWithTag("mermaid-diagram").assertExists()
        compose.onNodeWithTag("mermaid-code").assertDoesNotExist()
    }

    @Test
    fun brokenMermaidFallsBackToThePlainCodeBlockWithNoToggle() {
        show("Broken:\n\n```mermaid\ngraph XY\n  A --> B\n```")
        compose.onNodeWithTag("mermaid-card").assertDoesNotExist()
        compose.onNodeWithTag("md-code").assertExists()
    }

    @Test
    fun nonMermaidFencesKeepThePlainCodeBlock() {
        show("Plain:\n\n```kotlin\nval x = 1\n```")
        compose.onNodeWithTag("md-code").assertExists()
        compose.onNodeWithTag("mermaid-card").assertDoesNotExist()
    }
}
