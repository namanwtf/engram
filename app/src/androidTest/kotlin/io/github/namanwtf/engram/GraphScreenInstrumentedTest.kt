package io.github.namanwtf.engram

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.namanwtf.engram.core.store.NoteEdge
import io.github.namanwtf.engram.ui.memory.GraphContent
import io.github.namanwtf.engram.ui.state.GraphNode
import io.github.namanwtf.engram.ui.state.GraphView
import io.github.namanwtf.engram.ui.theme.EngramTheme
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The note web screen (#28): the teaching empty state when nothing is linked, and tapping a dot opens that note. */
@RunWith(AndroidJUnit4::class)
class GraphScreenInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun itTeachesWhenNothingIsLinkedYet() {
        compose.setContent { EngramTheme { GraphContent(GraphView(emptyList(), emptyList()), onBack = {}, onOpenNote = {}) } }
        compose.onNodeWithText("No links yet").assertIsDisplayed()
    }

    @Test fun tappingADotOpensThatNote() {
        val opened = AtomicReference("none")
        val view = GraphView(
            nodes = listOf(GraphNode("a", "First note", 0.2f, 0.2f), GraphNode("b", "Second note", 0.8f, 0.8f)),
            edges = listOf(NoteEdge("a", "b")),
        )
        compose.setContent { EngramTheme { GraphContent(view, onBack = {}, onOpenNote = { opened.set(it) }) } }
        // the whole web carries one content description; a tap at node a's place (fifth across and down) opens note a
        compose.onNodeWithContentDescription("web of 2 linked notes", substring = true)
            .performTouchInput { click(Offset(width * 0.2f, height * 0.2f)) }
        compose.waitForIdle()
        assertEquals("a", opened.get())
    }
}
