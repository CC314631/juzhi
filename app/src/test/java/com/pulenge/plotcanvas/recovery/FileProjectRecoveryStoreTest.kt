package com.pulenge.plotcanvas.recovery

import com.pulenge.plotcanvas.canvas.CanvasPoint
import com.pulenge.plotcanvas.editor.PlotNode
import com.pulenge.plotcanvas.editor.PlotNodeId
import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.exchange.JuzhiProjectCodec
import com.pulenge.plotcanvas.project.BoardId
import com.pulenge.plotcanvas.project.BoardSnapshot
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectDeletionState
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectMetadata
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileProjectRecoveryStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun successfulPublishKeepsOnlyLatestThreeValidCopies() = kotlinx.coroutines.runBlocking {
        var suffix = 0
        val store = FileProjectRecoveryStore(
            rootDirectory = temporaryFolder.newFolder("rotation"),
            uniqueSuffix = { "copy-${suffix++}" },
        )

        (1L..4L).forEach { revision ->
            assertTrue(store.write(snapshot(revision, "版本$revision")) is RecoveryWriteResult.Written)
        }

        val copies = store.list(SourceProjectId)
        assertEquals(listOf(4L, 3L, 2L), copies.map { it.revision })
        assertEquals(3, store.directoryForTest(SourceProjectId).listFiles().orEmpty().count { it.extension == "juzhi" })
    }

    @Test
    fun corruptCopyIsSkippedWithoutHidingValidCopy() = kotlinx.coroutines.runBlocking {
        val store = FileProjectRecoveryStore(temporaryFolder.newFolder("corrupt"))
        assertTrue(store.write(snapshot(1L, "有效")) is RecoveryWriteResult.Written)
        File(store.directoryForTest(SourceProjectId), "2-2-corrupt.juzhi").writeText("not json")

        val copies = store.list(SourceProjectId)

        assertEquals(1, copies.size)
        assertEquals(1L, copies.single().revision)
    }

    @Test
    fun validationFailureLeavesPreviouslyPublishedCopyUntouched() = kotlinx.coroutines.runBlocking {
        val root = temporaryFolder.newFolder("validation")
        val validStore = FileProjectRecoveryStore(root)
        assertTrue(validStore.write(snapshot(1L, "原副本")) is RecoveryWriteResult.Written)
        val failingCodec = object : ProjectRecoveryCodec {
            override fun encode(snapshot: ProjectBoardSnapshot): ByteArray =
                JuzhiProjectCodec.encode(snapshot).toByteArray(StandardCharsets.UTF_8)

            override fun decode(bytes: ByteArray): JuzhiImportProject = error("validation failed")
        }
        val failingStore = FileProjectRecoveryStore(root, failingCodec)

        assertTrue(failingStore.write(snapshot(2L, "不应发布")) is RecoveryWriteResult.Failure)
        assertEquals(listOf(1L), validStore.list(SourceProjectId).map { it.revision })
        assertFalse(root.walkTopDown().any { it.name.endsWith(".tmp") })
    }

    @Test
    fun renameFailureLeavesPreviouslyPublishedCopyUntouchedAndDeletesTemporaryFile() = kotlinx.coroutines.runBlocking {
        val root = temporaryFolder.newFolder("rename")
        val validStore = FileProjectRecoveryStore(root)
        assertTrue(validStore.write(snapshot(1L, "原副本")) is RecoveryWriteResult.Written)
        val failingOperations = object : RecoveryFileOperations {
            override fun writeAndSync(file: File, bytes: ByteArray) {
                FileOutputStream(file).use { output ->
                    output.write(bytes)
                    output.fd.sync()
                }
            }

            override fun read(file: File): ByteArray = file.readBytes()
            override fun atomicPublish(temporary: File, target: File): Boolean = false
            override fun delete(file: File): Boolean = file.delete()
        }
        val failingStore = FileProjectRecoveryStore(
            rootDirectory = root,
            codec = CodecAdapter,
            fileOperations = failingOperations,
        )

        assertTrue(failingStore.write(snapshot(2L, "不应发布")) is RecoveryWriteResult.Failure)
        assertEquals(listOf(1L), validStore.list(SourceProjectId).map { it.revision })
        assertFalse(root.walkTopDown().any { it.name.endsWith(".tmp") })
    }

    @Test
    fun readIoFailureIsReturnedWithoutEscapingTheStoreContract() = kotlinx.coroutines.runBlocking {
        val root = temporaryFolder.newFolder("read-failure")
        val validStore = FileProjectRecoveryStore(root)
        assertTrue(validStore.write(snapshot(1L, "可读取副本")) is RecoveryWriteResult.Written)
        val copy = validStore.list(SourceProjectId).single()
        val failingOperations = object : RecoveryFileOperations {
            override fun writeAndSync(file: File, bytes: ByteArray) = error("not used")
            override fun read(file: File): ByteArray = throw IOException("forced read failure")
            override fun atomicPublish(temporary: File, target: File): Boolean = error("not used")
            override fun delete(file: File): Boolean = file.delete()
        }
        val failingStore = FileProjectRecoveryStore(
            rootDirectory = root,
            codec = CodecAdapter,
            fileOperations = failingOperations,
        )

        assertTrue(failingStore.read(SourceProjectId, copy.id) is RecoveryReadResult.Failure)
    }

    private fun snapshot(revision: Long, text: String) = ProjectBoardSnapshot(
        project = ProjectMetadata(
            id = SourceProjectId,
            name = "恢复测试",
            createdAtEpochMillis = 0L,
            updatedAtEpochMillis = revision,
            deletionState = ProjectDeletionState.Active,
            manualSortPosition = 0L,
            thumbnailRevision = revision,
        ),
        board = BoardSnapshot(
            boardId = BoardId("source-board"),
            nodes = listOf(PlotNode(PlotNodeId(1L), CanvasPoint(10.0, 20.0), text, 180.0)),
            edges = emptyList(),
            canvasTransform = com.pulenge.plotcanvas.canvas.CanvasTransform(),
            nextNodeIdValue = 2L,
            nextEdgeIdValue = 1L,
        ),
    )

    private object CodecAdapter : ProjectRecoveryCodec {
        override fun encode(snapshot: ProjectBoardSnapshot): ByteArray =
            JuzhiProjectCodec.encode(snapshot).toByteArray(StandardCharsets.UTF_8)

        override fun decode(bytes: ByteArray): JuzhiImportProject = JuzhiProjectCodec.decode(bytes)
    }

    private companion object {
        val SourceProjectId = ProjectId("source-project")
    }
}
