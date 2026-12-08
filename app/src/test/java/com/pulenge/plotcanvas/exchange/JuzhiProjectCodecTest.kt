package com.pulenge.plotcanvas.exchange

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.canvas.CanvasTransform
import com.pulenge.plotcanvas.editor.EdgeControlPoint
import com.pulenge.plotcanvas.editor.EdgeNoteAnchor
import com.pulenge.plotcanvas.editor.PlotEdge
import com.pulenge.plotcanvas.editor.PlotEdgeColor
import com.pulenge.plotcanvas.editor.PlotEdgeId
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.CanvasAppearance
import com.pulenge.plotcanvas.project.CanvasPaperPreset
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import com.pulenge.plotcanvas.testing.M9GraphScale
import com.pulenge.plotcanvas.testing.M9LargeGraphFixtureFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JuzhiProjectCodecTest {
    @Test
    fun roundTripPreservesGraphOrderIdsViewportAndCanvasAppearance() {
        val board = BoardSnapshot(
            boardId = BoardId("source-board"),
            nodes = listOf(
                PlotNode(PlotNodeId(3), CanvasPoint(-20.0, 12.0), "开端", 180.0),
                PlotNode(PlotNodeId(9), CanvasPoint(240.0, 96.0), "结局", 220.0),
            ),
            edges = listOf(
                PlotEdge(
                    id = PlotEdgeId(4), sourceNodeId = PlotNodeId(3), targetNodeId = PlotNodeId(9),
                    controlPoint = EdgeControlPoint(CanvasPoint(100.0, -40.0)), color = PlotEdgeColor.Purple,
                    relationshipText = "推动", detailNote = "重要备注", noteAnchor = EdgeNoteAnchor(0.65),
                ),
            ),
            canvasTransform = CanvasTransform(CanvasPoint(81.0, -44.0), 1.6),
            nextNodeIdValue = 10,
            nextEdgeIdValue = 5,
            canvasAppearance = CanvasAppearance(CanvasPaperPreset.PaleGreen, showGrid = true, showAxes = false),
        )
        val source = ProjectBoardSnapshot(
            ProjectMetadata(ProjectId("source-project"), "项目", 5, 8, ProjectDeletionState.Active, 0, 2),
            board,
        )

        val parsed = JuzhiProjectCodec.decode(JuzhiProjectCodec.encode(source).toByteArray(StandardCharsets.UTF_8))

        assertEquals("source-project", parsed.sourceProjectId)
        assertEquals("source-board", parsed.sourceBoardId)
        assertEquals(board.nodes, parsed.board.nodes)
        assertEquals(board.edges, parsed.board.edges)
        assertEquals(board.canvasTransform, parsed.board.canvasTransform)
        assertEquals(board.nextNodeIdValue, parsed.board.nextNodeIdValue)
        assertEquals(board.nextEdgeIdValue, parsed.board.nextEdgeIdValue)
        assertEquals(board.canvasAppearance, parsed.board.canvasAppearance)
    }

    @Test
    fun rejectsUnknownFieldsAndUnsupportedVersion() {
        val unknown = """{"format":"juzhi-project","formatVersion":1,"project":{"sourceProjectId":"p","name":"n"},"board":{"sourceBoardId":"b","canvasAppearance":{"paperPreset":"white","showGrid":false,"showAxes":false},"viewport":{"offsetX":0,"offsetY":0,"scale":1},"nextNodeId":1,"nextEdgeId":1,"nodes":[],"edges":[]},"extra":true}"""
        val future = unknown.replace("\"formatVersion\":1", "\"formatVersion\":2").replace(",\"extra\":true", "")

        assertFalse(runCatching { JuzhiProjectCodec.decode(unknown.toByteArray()) }.isSuccess)
        assertFalse(runCatching { JuzhiProjectCodec.decode(future.toByteArray()) }.isSuccess)
    }

    @Test
    fun rejectsMalformedUtf8AndInvalidGraphHighWater() {
        val invalidHighWater = """{"format":"juzhi-project","formatVersion":1,"project":{"sourceProjectId":"p","name":"n"},"board":{"sourceBoardId":"b","canvasAppearance":{"paperPreset":"white","showGrid":false,"showAxes":false},"viewport":{"offsetX":0,"offsetY":0,"scale":1},"nextNodeId":1,"nextEdgeId":1,"nodes":[{"id":1,"x":0,"y":0,"width":100,"text":"n"}],"edges":[]}}"""

        assertFalse(runCatching { JuzhiProjectCodec.decode(byteArrayOf(0xC3.toByte(), 0x28)) }.isSuccess)
        assertFalse(runCatching { JuzhiProjectCodec.decode(invalidHighWater.toByteArray()) }.isSuccess)
    }
    @Test
    fun rejectsOversizedInputUnknownPaletteAndInvalidNoteAnchor() {
        val invalidEdge = """{"format":"juzhi-project","formatVersion":1,"project":{"sourceProjectId":"p","name":"n"},"board":{"sourceBoardId":"b","canvasAppearance":{"paperPreset":"white","showGrid":false,"showAxes":false},"viewport":{"offsetX":0,"offsetY":0,"scale":1},"nextNodeId":3,"nextEdgeId":2,"nodes":[{"id":1,"x":0,"y":0,"width":100,"text":"a"},{"id":2,"x":200,"y":0,"width":100,"text":"b"}],"edges":[{"id":1,"sourceNodeId":1,"targetNodeId":2,"color":"NotAColor","relationshipText":"关系","detailNote":"","noteAnchorProgress":0.5}]}}"""

        assertFalse(runCatching { JuzhiProjectCodec.decode(ByteArray(JUZHI_MAX_IMPORT_BYTES + 1)) }.isSuccess)
        assertFalse(runCatching { JuzhiProjectCodec.decode(invalidEdge.toByteArray()) }.isSuccess)
    }

    @Test
    fun streamingGateAcceptsExactLimitsAndRejectsOneByteMore() {
        val source = smallProject()
        val encoded = JuzhiProjectCodec.encode(source).toByteArray(StandardCharsets.UTF_8)

        val exactOutput = ByteArrayOutputStream()
        assertEquals(
            encoded.size.toLong(),
            JuzhiProjectCodec.encodeToStream(source, exactOutput, encoded.size.toLong()),
        )
        assertEquals(encoded.toList(), exactOutput.toByteArray().toList())
        assertThrows(JuzhiFormatException::class.java) {
            JuzhiProjectCodec.encodeToStream(source, ByteArrayOutputStream(), encoded.size - 1L)
        }

        val exactInput = paddedDocument(encoded, JUZHI_MAX_FILE_BYTES)
        assertEquals(source.board.nodes, JuzhiProjectCodec.decodeFromStream(exactInput).board.nodes)
        assertThrows(JuzhiFormatException::class.java) {
            JuzhiProjectCodec.decodeFromStream(paddedDocument(encoded, JUZHI_MAX_FILE_BYTES + 1))
        }
    }

    @Test
    fun streamingDecoderRejectsTruncationAndMalformedUtf8InsideOtherwiseValidJson() {
        val valid = JuzhiProjectCodec.encode(smallProject()).toByteArray(StandardCharsets.UTF_8)
        assertThrows(JuzhiFormatException::class.java) {
            JuzhiProjectCodec.decodeFromStream(ByteArrayInputStream(valid.copyOf(valid.size - 1)))
        }

        val parts = minimalDocumentWithName("NAME_BYTES").split("NAME_BYTES")
        val malformed = ByteArrayOutputStream().apply {
            write(parts[0].toByteArray(StandardCharsets.UTF_8))
            write(byteArrayOf(0xc3.toByte(), 0x28))
            write(parts[1].toByteArray(StandardCharsets.UTF_8))
        }.toByteArray()
        val error = assertThrows(JuzhiFormatException::class.java) {
            JuzhiProjectCodec.decodeFromStream(ByteArrayInputStream(malformed))
        }
        assertTrue(error.message.orEmpty().contains("UTF-8"))
    }

    @Test
    fun supportedFiveThousandNodeFixtureRoundTripsThroughFilesWithoutWholeFileBuffers() {
        val source = M9LargeGraphFixtureFactory.create(M9GraphScale.Supported).project
        val path = Files.createTempFile("juzhi-supported-", ".juzhi")
        try {
            val written = FileOutputStream(path.toFile()).use { output ->
                JuzhiProjectCodec.encodeToStream(source, output)
            }
            assertTrue(written in 1..JUZHI_MAX_FILE_BYTES.toLong())

            val parsed = FileInputStream(path.toFile()).use(JuzhiProjectCodec::decodeFromStream)
            assertEquals(source.project.id.value, parsed.sourceProjectId)
            assertEquals(source.board, parsed.board)
        } finally {
            Files.deleteIfExists(path)
        }
    }

    @Test
    fun publishedVersionOneFixtureRemainsReadable() {
        val input = requireNotNull(javaClass.getResourceAsStream("/juzhi-v1-published-sample.juzhi"))
        val parsed = input.use(JuzhiProjectCodec::decodeFromStream)

        assertEquals("published-v1-project", parsed.sourceProjectId)
        assertEquals("已发布 v1 样本", parsed.name)
        assertEquals("旧文件节点", parsed.board.nodes.single().text)
        assertEquals(CanvasAppearance(CanvasPaperPreset.WarmWhite, showGrid = true, showAxes = false), parsed.board.canvasAppearance)
    }
}

private fun smallProject() = ProjectBoardSnapshot(
    ProjectMetadata(
        id = ProjectId("stream-source-project"),
        name = "流式项目",
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 2L,
        deletionState = ProjectDeletionState.Active,
        manualSortPosition = 0L,
        thumbnailRevision = 0L,
    ),
    BoardSnapshot(
        boardId = BoardId("stream-source-board"),
        nodes = listOf(PlotNode(PlotNodeId(1), CanvasPoint.Zero, "节点", 180.0)),
        edges = emptyList(),
        canvasTransform = CanvasTransform(CanvasPoint.Zero, 1.0),
        nextNodeIdValue = 2L,
        nextEdgeIdValue = 1L,
        canvasAppearance = CanvasAppearance(CanvasPaperPreset.White, showGrid = false, showAxes = false),
    ),
)

private fun paddedDocument(document: ByteArray, totalBytes: Int): InputStream {
    require(totalBytes >= document.size)
    return SequenceInputStream(
        ByteArrayInputStream(document),
        RepeatingByteInputStream(' '.code, totalBytes.toLong() - document.size),
    )
}

private class RepeatingByteInputStream(
    private val value: Int,
    private var remaining: Long,
) : InputStream() {
    override fun read(): Int {
        if (remaining == 0L) return -1
        remaining--
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining == 0L) return -1
        val count = minOf(length.toLong(), remaining).toInt()
        java.util.Arrays.fill(buffer, offset, offset + count, value.toByte())
        remaining -= count
        return count
    }
}

private fun minimalDocumentWithName(name: String): String =
    """{"format":"juzhi-project","formatVersion":1,"project":{"sourceProjectId":"p","name":"$name"},"board":{"sourceBoardId":"b","canvasAppearance":{"paperPreset":"white","showGrid":false,"showAxes":false},"viewport":{"offsetX":0,"offsetY":0,"scale":1},"nextNodeId":1,"nextEdgeId":1,"nodes":[],"edges":[]}}"""
