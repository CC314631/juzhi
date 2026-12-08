package com.pulenge.plotcanvas.exchange

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.pulenge.plotcanvas.persistence.ProjectExchangeRepository
import com.pulenge.plotcanvas.persistence.ProjectImportResult
import com.pulenge.plotcanvas.persistence.ProjectLoadResult
import com.pulenge.plotcanvas.persistence.ProjectRepository
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectBoardSnapshot
import com.pulenge.plotcanvas.project.normalizedProjectName
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

sealed interface JuzhiFileExchangeResult<out T> {
    data class Success<T>(val value: T) : JuzhiFileExchangeResult<T>
    data class InvalidFile(val message: String) : JuzhiFileExchangeResult<Nothing>
    data class NotFound(val message: String) : JuzhiFileExchangeResult<Nothing>
    data class Failure(val cause: Throwable) : JuzhiFileExchangeResult<Nothing>
}

class AndroidJuzhiFileExchange(
    private val context: Context,
    private val projectRepository: ProjectRepository,
    private val exchangeRepository: ProjectExchangeRepository,
) {
    suspend fun importFrom(uri: Uri): JuzhiFileExchangeResult<ProjectId> = withContext(Dispatchers.IO) {
        var stagingFile: File? = null
        try {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val staged = createStagingFile()
            stagingFile = staged
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext JuzhiFileExchangeResult.InvalidFile("无法打开所选文件。")
            input.use { source ->
                FileOutputStream(staged).use { target ->
                    source.copyJuzhiBoundedTo(target)
                    target.flush()
                    target.fd.sync()
                }
            }
            val parsed = FileInputStream(staged).use(JuzhiProjectCodec::decodeFromStream)
            when (val result = exchangeRepository.importProject(parsed, System.currentTimeMillis())) {
                is ProjectImportResult.Imported -> JuzhiFileExchangeResult.Success(result.projectId)
                is ProjectImportResult.InvalidData -> JuzhiFileExchangeResult.InvalidFile(result.message)
                is ProjectImportResult.Failure -> JuzhiFileExchangeResult.Failure(result.cause)
            }
        } catch (error: JuzhiFormatException) {
            JuzhiFileExchangeResult.InvalidFile(error.message ?: "剧织项目文件无效。")
        } catch (error: Throwable) {
            Log.e("JuzhiFileExchange", "Unable to import $uri", error)
            JuzhiFileExchangeResult.Failure(error)
        } finally {
            stagingFile?.delete()
        }
    }

    suspend fun exportTo(projectId: ProjectId, uri: Uri): JuzhiFileExchangeResult<Unit> = withContext(Dispatchers.IO) {
        try {
            val snapshot = when (val loaded = projectRepository.loadProject(projectId)) {
                is ProjectLoadResult.Loaded -> loaded.value
                ProjectLoadResult.NotFound -> return@withContext JuzhiFileExchangeResult.NotFound("项目不存在或已在回收站。")
                is ProjectLoadResult.InvalidData -> return@withContext JuzhiFileExchangeResult.InvalidFile(loaded.message)
                is ProjectLoadResult.Failure -> return@withContext JuzhiFileExchangeResult.Failure(loaded.cause)
            }
            exportSnapshotTo(snapshot, uri)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            JuzhiFileExchangeResult.Failure(error)
        }
    }

    /** Exports the caller's frozen formal graph without relying on a successful Room read or save. */
    suspend fun exportSnapshotTo(
        snapshot: ProjectBoardSnapshot,
        uri: Uri,
    ): JuzhiFileExchangeResult<Unit> = withContext(Dispatchers.IO) {
        var stagingFile: File? = null
        try {
            val exportContext = currentCoroutineContext()
            exportContext.ensureActive()
            val staged = writeVerifiedStagingFile(snapshot)
            stagingFile = staged
            // Validation, the 20 MiB gate and cancellation must precede opening/truncating the target.
            exportContext.ensureActive()
            val output = context.contentResolver.openOutputStream(uri, "wt")
                ?: return@withContext JuzhiFileExchangeResult.Failure(IllegalStateException("无法写入所选位置。"))
            output.use { target ->
                FileInputStream(staged).use { source ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        exportContext.ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        exportContext.ensureActive()
                        target.write(buffer, 0, count)
                    }
                }
                exportContext.ensureActive()
                target.flush()
                exportContext.ensureActive()
            }
            JuzhiFileExchangeResult.Success(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: JuzhiFormatException) {
            JuzhiFileExchangeResult.InvalidFile(error.message ?: "项目无法导出为有效的剧织文件。")
        } catch (error: Throwable) {
            JuzhiFileExchangeResult.Failure(error)
        } finally {
            stagingFile?.delete()
        }
    }

    suspend fun createShareUri(projectId: ProjectId): JuzhiFileExchangeResult<Uri> = withContext(Dispatchers.IO) {
        var stagingFile: File? = null
        var shareFile: File? = null
        try {
            val snapshot = when (val loaded = projectRepository.loadProject(projectId)) {
                is ProjectLoadResult.Loaded -> loaded.value
                ProjectLoadResult.NotFound -> return@withContext JuzhiFileExchangeResult.NotFound("项目不存在或已在回收站。")
                is ProjectLoadResult.InvalidData -> return@withContext JuzhiFileExchangeResult.InvalidFile(loaded.message)
                is ProjectLoadResult.Failure -> return@withContext JuzhiFileExchangeResult.Failure(loaded.cause)
            }
            val staged = writeVerifiedStagingFile(snapshot)
            stagingFile = staged
            val directory = ensureDirectory(File(context.cacheDir, ShareDirectoryName))
            val file = File(directory, safeFileStem(snapshot.project.name) + "." + JUZHI_FILE_EXTENSION)
            shareFile = file
            FileOutputStream(file).use { target ->
                FileInputStream(staged).use { source -> source.copyTo(target) }
                target.flush()
                target.fd.sync()
            }
            check(file.length() == staged.length()) { "分享副本写入不完整。" }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".juzhi.fileprovider", file)
            shareFile = null
            JuzhiFileExchangeResult.Success(uri)
        } catch (error: JuzhiFormatException) {
            JuzhiFileExchangeResult.InvalidFile(error.message ?: "项目无法生成为有效的剧织文件。")
        } catch (error: Throwable) {
            JuzhiFileExchangeResult.Failure(error)
        } finally {
            stagingFile?.delete()
            shareFile?.delete()
        }
    }

    private fun writeVerifiedStagingFile(snapshot: ProjectBoardSnapshot): File {
        val file = createStagingFile()
        try {
            val byteCount = FileOutputStream(file).use { output ->
                val written = JuzhiProjectCodec.encodeToStream(snapshot, output)
                output.flush()
                output.fd.sync()
                written
            }
            check(byteCount == file.length()) { "剧织项目 staging 文件写入不完整。" }
            val decoded = FileInputStream(file).use(JuzhiProjectCodec::decodeFromStream)
            if (!decoded.matches(snapshot)) throw JuzhiFormatException("导出的剧织项目校验失败。")
            return file
        } catch (error: Throwable) {
            file.delete()
            throw error
        }
    }

    private fun createStagingFile(): File = File.createTempFile(
        "juzhi-",
        ".part",
        ensureDirectory(File(context.cacheDir, StagingDirectoryName)),
    )
}

private fun JuzhiImportProject.matches(snapshot: ProjectBoardSnapshot): Boolean =
    sourceProjectId == snapshot.project.id.value &&
        sourceBoardId == snapshot.board.boardId.value &&
        name == normalizedProjectName(snapshot.project.name) &&
        board == snapshot.board

private fun ensureDirectory(directory: File): File {
    if ((!directory.exists() && !directory.mkdirs()) || !directory.isDirectory) {
        throw IOException("无法创建剧织临时文件目录。")
    }
    return directory
}

private fun safeFileStem(name: String): String = name
    .replace(Regex("[\\\\/:*?\"<>|]"), "_")
    .trim()
    .ifBlank { "juzhi-project" }

private const val StagingDirectoryName = "juzhi-staging"
private const val ShareDirectoryName = "juzhi-share"
