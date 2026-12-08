package com.pulenge.plotcanvas.testing

import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.edgePathBetween
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M9RepresentativeGraphFixtureTest {
    @Test
    fun everyScaleKeepsTheFullContentAndRelationshipContract() {
        M9GraphScale.entries.forEach { scale ->
            val fixture = M9RepresentativeGraphFixtureFactory.create(scale)
            val board = fixture.project.board

            assertEquals(scale.nodeCount, board.nodes.size)
            assertEquals(scale.edgeCount, board.edges.size)
            assertEquals(scale.nodeCount, fixture.nodeBoundsWorld.size)
            assertEquals(200.64, board.nodes.sumOf(PlotNode::hanCount).toDouble() / scale.nodeCount, 0.001)
            assertEquals(scale.edgeCount, board.edges.map { it.sourceNodeId to it.targetNodeId }.toSet().size)
            assertTrue(board.edges.any { it.controlPoint != null })
            assertTrue(board.edges.any { it.controlPoint == null })
            assertTrue(board.edges.any { it.relationshipText.isNotEmpty() })
            assertTrue(board.edges.any { it.relationshipText.isEmpty() })
            assertTrue(board.edges.any { it.detailNote.isNotEmpty() && it.noteAnchor != null })
            assertTrue(board.edges.any { it.detailNote.isEmpty() && it.noteAnchor == null })
            assertEquals(
                com.pulenge.plotcanvas.editor.PlotEdgeColor.entries.toSet(),
                board.edges.map(PlotEdge::color).toSet(),
            )

            board.validatedEditorState()
            board.edges.forEach { edge ->
                assertNotNull(
                    edgePathBetween(
                        source = requireNotNull(fixture.nodeBoundsWorld[edge.sourceNodeId]),
                        target = requireNotNull(fixture.nodeBoundsWorld[edge.targetNodeId]),
                        controlPoint = edge.controlPoint,
                    ),
                )
            }
        }
    }

    @Test
    fun supportedProfileSurroundsOriginUsesRealisticWidthsAndKeepsTenPercentLongEdges() {
        val fixture = M9RepresentativeGraphFixtureFactory.create(M9GraphScale.Supported)
        val board = fixture.project.board
        val left = fixture.nodeBoundsWorld.values.minOf { it.left }
        val right = fixture.nodeBoundsWorld.values.maxOf { it.right }
        val top = fixture.nodeBoundsWorld.values.minOf { it.top }
        val bottom = fixture.nodeBoundsWorld.values.maxOf { it.bottom }
        val crossChapterEdges = board.edges.count { edge ->
            chapterIndex(edge.sourceNodeId.sessionValue) != chapterIndex(edge.targetNodeId.sessionValue)
        }

        assertTrue(left < 0.0)
        assertTrue(right > 0.0)
        assertTrue(top < 0.0)
        assertTrue(bottom > 0.0)
        assertEquals(setOf(420.0, 480.0, 540.0, 600.0), board.nodes.map(PlotNode::widthWorld).toSet())
        assertEquals(
            M9GraphScale.Supported.edgeCount / M9RepresentativeGraphFixtureFactory.CrossChapterEdgeDivisor,
            crossChapterEdges,
        )
        assertEquals(M9GraphScale.Supported.edgeCount - crossChapterEdges, board.edges.count { edge ->
            chapterIndex(edge.sourceNodeId.sessionValue) == chapterIndex(edge.targetNodeId.sessionValue)
        })
    }

    @Test
    fun fixedSeedIsRepeatableAndDoesNotReplaceAdversarialFixture() {
        M9GraphScale.entries.forEach { scale ->
            val representativeFirst = fixtureFingerprint(M9RepresentativeGraphFixtureFactory.create(scale))
            val representativeSecond = fixtureFingerprint(M9RepresentativeGraphFixtureFactory.create(scale))
            val adversarial = fixtureFingerprint(M9LargeGraphFixtureFactory.create(scale))

            assertEquals(representativeFirst, representativeSecond)
            assertTrue(representativeFirst != adversarial)
        }
    }
}

private fun chapterIndex(sessionId: Long): Long =
    (sessionId - 1L) / M9RepresentativeGraphFixtureFactory.NodesPerChapter

private fun PlotNode.hanCount(): Int = text.count { character ->
    Character.UnicodeScript.of(character.code) == Character.UnicodeScript.HAN
}

