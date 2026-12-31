package io.github.namanwtf.engram.core.graph

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The force-directed layout for the note web (#28): deterministic, bounded, and it fills the box. */
class GraphLayoutTest {

    @Test fun emptyGivesNothingAndASingleNodeSitsInTheCentre() {
        assertTrue(GraphLayout.layout(emptyList(), emptyList()).nodes.isEmpty())
        val one = GraphLayout.layout(listOf("a"), emptyList()).nodes
        assertEquals(1, one.size)
        assertEquals(0.5f, one[0].x); assertEquals(0.5f, one[0].y)
    }

    @Test fun itIsDeterministic() {
        val ids = listOf("a", "b", "c", "d", "e")
        val edges = listOf("a" to "b", "b" to "c", "c" to "a", "d" to "e")
        val first = GraphLayout.layout(ids, edges)
        val again = GraphLayout.layout(ids, edges)
        assertEquals(first, again) // same web, same places — never jitters between opens
    }

    @Test fun everyPlaceIsFiniteAndInsideTheUnitSquare() {
        val ids = (1..40).map { "n$it" }
        val edges = (1..39).map { "n$it" to "n${it + 1}" } + listOf("n1" to "n20", "n5" to "n35", "n10" to "n40")
        val pos = GraphLayout.layout(ids, edges)
        assertEquals(ids.size, pos.nodes.size)
        for (p in pos.nodes) {
            assertTrue(p.x.isFinite() && p.y.isFinite(), "finite for ${p.id}")
            assertTrue(p.x in 0f..1f && p.y in 0f..1f, "in box for ${p.id}: ${p.x},${p.y}")
        }
    }

    @Test fun coincidentStartsDoNotProduceNaN() {
        // ids that could hash close together still get shoved apart deterministically, never to NaN
        val ids = listOf("x", "x1", "x2", "x3", "x4", "x5")
        val pos = GraphLayout.layout(ids, ids.zipWithNext().map { it.first to it.second })
        for (p in pos.nodes) assertTrue(p.x.isFinite() && p.y.isFinite(), "finite for ${p.id}")
    }

    @Test fun theWebFillsTheBox() {
        val ids = listOf("a", "b", "c", "d")
        val pos = GraphLayout.layout(ids, listOf("a" to "b", "c" to "d")).nodes
        val minX = pos.minOf { it.x }; val maxX = pos.maxOf { it.x }
        val minY = pos.minOf { it.y }; val maxY = pos.maxOf { it.y }
        // normalise stretches the spread to the margins on each axis, so the web is never crammed into a corner
        assertTrue(minX < 0.1f && maxX > 0.9f, "x spread $minX..$maxX")
        assertTrue(minY < 0.1f && maxY > 0.9f, "y spread $minY..$maxY")
    }

    @Test fun edgesNamingUnknownNodesOrSelfLoopsAreIgnoredWithoutError() {
        val ids = listOf("a", "b")
        val pos = GraphLayout.layout(ids, listOf("a" to "ghost", "a" to "a", "a" to "b"))
        assertEquals(2, pos.nodes.size)
        for (p in pos.nodes) assertTrue(p.x.isFinite() && p.y.isFinite())
    }
}
