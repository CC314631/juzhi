package com.pulenge.plotcanvas.recovery

import com.pulenge.plotcanvas.exchange.JuzhiImportProject
import com.pulenge.plotcanvas.exchange.JuzhiProjectCodec
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.ProjectId
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DefaultRecoveryCopyLimit = 3
private const val RecoveryFileExtension = ".juzhi"
private const val TemporaryFileSuffix = ".tmp"

internal interface ProjectRecoveryCodec {
    fun encode(snapshot: ProjectBoardSnapshot): ByteArray
    fun decode(bytes: ByteArray): JuzhiImportProject
}

private object JuzhiProjectRecoveryCodec : ProjectRecoveryCodec {
    override fun encode(snapshot: ProjectBoardSnapshot): ByteArray =
        JuzhiProjectCodec.encode(snapshot).toByteArray(StandardCharsets.UTF_8)

    override fun decode(bytes: ByteArray): JuzhiImportProject = JuzhiProjectCodec.decode(bytes)
}

internal interface RecoveryFileOperations {
    fun writeAndSync(file: File, bytes: ByteArray)
    fun read(file: File): ByteArray
    fun atomicPublish(temporary: File, target: File): Boolean
    fun delete(file: File): Boolean
}

private object DefaultRecoveryFileOperations : RecoveryFileOperations {
    override fun writeAndSync(file: File, bytes: ByteArray) {
        FileOutputStream(file).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
    }

    override fun read(file: File): ByteArray = file.readBytes()

    // Both paths are created in the same directory, so the platform rename is an atomic publish.
    override fun atomicPublish(temporary: File, target: File): Boolean = temporary.renameTo(target)

    override fun delete(file: File): Boolean = file.delete()
}

class FileProjectRecoveryStore internal constructor(
    private val rootDirectory: File,
    private val codec: ProjectRecoveryCodec = JuzhiProjectRecoveryCodec,
    private val fileOperations: RecoveryFileOperations = DefaultRecoveryFileOperations,
    private val copyLimit: Int = DefaultRecoveryCopyLimit,
    private val uniqueSuffix: () -> String = { UUID.randomUUID().toString() },
) : ProjectRecoveryStore {
    constructor(rootDirectory: File) : this(
        rootDirectory = rootDirectory,
        codec = JuzhiProjectRecoveryCodec,
        fileOperations = DefaultRecoveryFileOperations,
    )

    init {
        require(copyLimit > 0) { "Recovery copy limit must be positive." }
    }

    override suspend fun write(snapshot: ProjectBoardSnapshot): RecoveryWriteResult = withContext(Dispatchers.IO) {
        var temporary: File? = null
        try {
            snapshot.board.validatedEditorState()
            val directory = projectDirectory(snapshot.project.id).also { requireDirectory(it) }
            val copyId = RecoveryCopyId(
                "${snapshot.project.updatedAtEpochMillis}-${snapshot.project.thumbnailRevision}-${uniqueSuffix()}$RecoveryFileExtension",
            )
            val target = File(directory, copyId.value)
            temporary = File(directory, ".${copyId.value}.${uniqueSuffix()}$TemporaryFileSuffix")
            fileOperations.writeAndSync(temporary, codec.encode(snapshot))

            val reparsed = codec.decode(fileOperations.read(temporary))
            requireEquivalent(snapshot, reparsed)
            check(fileOperations.atomicPublish(temporary, target)) { "Unable to atomically publish recovery copy." }
            temporary = null

            val summary = summaryOf(target, reparsed)
            pruneAfterPublish(snapshot.project.id)
            RecoveryWriteResult.Written(summary)
        } catch (error: Throwable) {
            RecoveryWriteResult.Failure(error)
        } finally {
            temporary?.let(fileOperations::delete)
        }
    }

    override suspend fun list(projectId: ProjectId): List<RecoveryCopySummary> = withContext(Dispatchers.IO) {
        validCopies(projectDirectory(projectId), expectedProjectId = projectId)
    }

    override suspend fun listAll(): List<RecoveryCopySummary> = withContext(Dispatchers.IO) {
        rootDirectory.listFiles()
            .orEmpty()
            .asSequence()
            .filter(File::isDirectory)
            .flatMap { validCopies(it, expectedProjectId = null).asSequence() }
            .sortedWith(copySummaryOrder)
            .toList()
    }

    override suspend fun read(projectId: ProjectId, copyId: RecoveryCopyId): RecoveryReadResult = withContext(Dispatchers.IO) {
        try {
            val file = safeCopyFile(projectId, copyId)
                ?: return@withContext RecoveryReadResult.NotFound
            if (!file.isFile) return@withContext RecoveryReadResult.NotFound
            val parsed = codec.decode(fileOperations.read(file))
            if (parsed.sourceProjectId != projectId.value) {
                RecoveryReadResult.Invalid("恢复副本与原项目不匹配。")
            } else {
                parsed.board.validatedEditorState()
                RecoveryReadResult.Loaded(parsed)
            }
        } catch (error: IllegalArgumentException) {
            RecoveryReadResult.Invalid(error.message ?: "恢复副本内容无效。")
        } catch (error: Throwable) {
            RecoveryReadResult.Failure(error)
        }
    }

    override suspend fun export(
        projectId: ProjectId,
        copyId: RecoveryCopyId,
        output: OutputStream,
    ): RecoveryExportResult = withContext(Dispatchers.IO) {
        when (val read = read(projectId, copyId)) {
            is RecoveryReadResult.Loaded -> {
                try {
                    val file = safeCopyFile(projectId, copyId)
                        ?: return@withContext RecoveryExportResult.NotFound
                    file.inputStream().use { input -> input.copyTo(output) }
                    output.flush()
                    RecoveryExportResult.Exported
                } catch (error: Throwable) {
                    RecoveryExportResult.Failure(error)
                }
            }
            RecoveryReadResult.NotFound -> RecoveryExportResult.NotFound
            is RecoveryReadResult.Invalid -> RecoveryExportResult.Failure(IllegalArgumentException(read.message))
            is RecoveryReadResult.Failure -> RecoveryExportResult.Failure(read.cause)
        }
    }

    override suspend fun deleteCopies(projectIds: Set<ProjectId>) = withContext(Dispatchers.IO) {
        projectIds.forEach { projectId ->
            val directory = projectDirectory(projectId)
            directory.listFiles().orEmpty().forEach(fileOperations::delete)
            if (directory.exists()) fileOperations.delete(directory)
        }
    }

    internal fun directoryForTest(projectId: ProjectId): File = projectDirectory(projectId)

    private fun pruneAfterPublish(projectId: ProjectId) {
        val directory = projectDirectory(projectId)
        validCopies(directory, projectId)
            .drop(copyLimit)
            .forEach { copy -> safeCopyFile(projectId, copy.id)?.let(fileOperations::delete) }
    }

    private fun validCopies(
        directory: File,
        expectedProjectId: ProjectId?,
    ): List<RecoveryCopySummary> = directory.listFiles()
        .orEmpty()
        .asSequence()
        .filter { it.isFile && it.name.endsWith(RecoveryFileExtension) }
        .mapNotNull { file ->
            runCatching {
                val parsed = codec.decode(fileOperations.read(file))
                val sourceProjectId = ProjectId(parsed.sourceProjectId)
                if (expectedProjectId != null && sourceProjectId != expectedProjectId) return@runCatching null
                parsed.board.validatedEditorState()
                summaryOf(file, parsed)
            }.getOrNull()
        }
        .sortedWith(copySummaryOrder)
        .toList()

    private fun summaryOf(file: File, parsed: JuzhiImportProject): RecoveryCopySummary {
        val components = file.name.removeSuffix(RecoveryFileExtension).split('-', limit = 3)
        require(components.size == 3) { "Recovery copy filename is invalid." }
        return RecoveryCopySummary(
            id = RecoveryCopyId(file.name),
            sourceProjectId = ProjectId(parsed.sourceProjectId),
            projectName = parsed.name,
            savedAtEpochMillis = components[0].toLong(),
            revision = components[1].toLong(),
        )
    }

    private fun safeCopyFile(projectId: ProjectId, copyId: RecoveryCopyId): File? {
        if (!copyId.value.endsWith(RecoveryFileExtension)) return null
        if (copyId.value.contains('/') || copyId.value.contains('\\') || copyId.value.contains("..")) return null
        val directory = projectDirectory(projectId)
        val file = File(directory, copyId.value)
        return file.takeIf { it.parentFile?.canonicalFile == directory.canonicalFile }
    }

    private fun projectDirectory(projectId: ProjectId): File = File(rootDirectory, sha256(projectId.value))

    private fun requireDirectory(directory: File) {
        check((directory.isDirectory || directory.mkdirs()) && rootDirectory.isDirectory) {
            "Unable to create recovery directory."
        }
    }

    private fun requireEquivalent(snapshot: ProjectBoardSnapshot, parsed: JuzhiImportProject) {
        require(parsed.sourceProjectId == snapshot.project.id.value) { "Recovery source project changed during validation." }
        require(parsed.sourceBoardId == snapshot.board.boardId.value) { "Recovery source board changed during validation." }
        require(parsed.name == snapshot.project.name) { "Recovery project name changed during validation." }
        require(parsed.board == snapshot.board) { "Recovery board changed during validation." }
    }
}

private val copySummaryOrder = compareByDescending<RecoveryCopySummary> { it.revision }
    .thenByDescending { it.savedAtEpochMillis }
    .thenByDescending { it.id.value }

private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(StandardCharsets.UTF_8))
    .joinToString(separator = "") { byte -> "%02x".format(byte) }
