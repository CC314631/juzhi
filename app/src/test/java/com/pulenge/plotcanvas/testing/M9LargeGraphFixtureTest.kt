package com.pulenge.plotcanvas.testing

import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.edgePathBetween
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M9LargeGraphFixtureTest {
    @Test
    fun everyScaleHasContractSizeContentMixAndValidGeometry() {
        M9GraphScale.entries.forEach { scale ->
            val fixture = M9LargeGraphFixtureFactory.create(scale)
            val board = fixture.project.board

            assertEquals(scale.nodeCount, board.nodes.size)
            assertEquals(scale.edgeCount, board.edges.size)
            assertEquals(scale.nodeCount, fixture.nodeBoundsWorld.size)
            assertEquals(scale.nodeCount + 1L, board.nextNodeIdValue)
            assertEquals(scale.edgeCount + 1L, board.nextEdgeIdValue)
            assertEquals(200.64, board.nodes.sumOf { it.hanCharacterCount() }.toDouble() / scale.nodeCount, 0.001)

            val directedPairs = board.edges.map { it.sourceNodeId to it.targetNodeId }.toSet()
            assertEquals(scale.edgeCount, directedPairs.size)
            assertTrue(board.edges.count { it.controlPoint != null } > scale.edgeCount / 4)
            assertTrue(board.edges.count { it.controlPoint == null } > scale.edgeCount / 2)
            assertTrue(board.edges.any { it.relationshipText.isNotEmpty() })
            assertTrue(board.edges.any { it.relationshipText.isEmpty() })
            assertTrue(board.edges.any { it.detailNote.isNotEmpty() && it.noteAnchor != null })
            assertTrue(board.edges.any { it.detailNote.isEmpty() && it.noteAnchor == null })
            assertEquals(
                com.pulenge.plotcanvas.editor.PlotEdgeColor.entries.toSet(),
                board.edges.map(PlotEdge::color).toSet(),
            )
            val bidirectionalMembers = directedPairs.count { (source, target) ->
                target to source in directedPairs
            }
            assertTrue(bidirectionalMembers / 2 >= scale.nodeCount / 4)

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
    fun fixedSeedProducesIdenticalFingerprintAtEveryScale() {
        M9GraphScale.entries.forEach { scale ->
            val first = fixtureFingerprint(M9LargeGraphFixtureFactory.create(scale))
            val second = fixtureFingerprint(M9LargeGraphFixtureFactory.create(scale))
            assertEquals(scale.name, first, second)
        }
    }
}

private fun PlotNode.hanCharacterCount(): Int = text.count { character ->
    Character.UnicodeScript.of(character.code) == Character.UnicodeScript.HAN
}

internal fun fixtureFingerprint(fixture: M9LargeGraphFixture): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val number = ByteBuffer.allocate(java.lang.Long.BYTES)

    fun addLong(value: Long) {
        number.clear()
        number.putLong(value)
        number.flip()
        digest.update(number)
    }

    fun addDouble(value: Double) = addLong(value.toBits())

    fun addText(value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        addLong(bytes.size.toLong())
        digest.update(bytes)
    }

    val project = fixture.project
    val board = project.board
    addText(fixture.scale.name)
    addText(project.project.id.value)
    addText(project.project.name)
    addText(board.boardId.value)
    addLong(board.nextNodeIdValue)
    addLong(board.nextEdgeIdValue)
    addDouble(board.canvasTransform.offset.x)
    addDouble(board.canvasTransform.offset.y)
    addDouble(board.canvasTransform.scale)
    addText(board.canvasAppearance.paperPreset.storageKey)
    addLong(if (board.canvasAppearance.showGrid) 1L else 0L)
    addLong(if (board.canvasAppearance.showAxes) 1L else 0L)
    board.nodes.forEach { node ->
        addLong(node.id.sessionValue)
        addDouble(node.topLeftWorld.x)
        addDouble(node.topLeftWorld.y)
        addDouble(node.widthWorld)
        addText(node.text)
        val bounds = requireNotNull(fixture.nodeBoundsWorld[node.id])
        addDouble(bounds.bottom)
    }
    board.edges.forEach { edge ->
        addLong(edge.id.sessionValue)
        addLong(edge.sourceNodeId.sessionValue)
        addLong(edge.targetNodeId.sessionValue)
        addText(edge.color.name)
        edge.controlPoint?.positionWorld?.let { point ->
            addLong(1L)
            addDouble(point.x)
            addDouble(point.y)
        } ?: addLong(0L)
        addText(edge.relationshipText)
        addText(edge.detailNote)
        edge.noteAnchor?.let { anchor ->
            addLong(1L)
            addDouble(anchor.progress)
        } ?: addLong(0L)
    }
    return digest.digest().joinToString(separator = "") { byte -> "%02x".format(byte) }
}
