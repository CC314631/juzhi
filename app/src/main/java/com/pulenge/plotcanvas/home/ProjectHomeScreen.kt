package com.pulenge.plotcanvas.home

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pulenge.plotcanvas.project.ProjectCardSummary
import com.pulenge.plotcanvas.project.ProjectId
import com.pulenge.plotcanvas.project.ProjectSortMode
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectHomeScreen(viewModel: ProjectHomeViewModel, inTrash: Boolean, onOpen: (ProjectId) -> Unit, onOpenTrash: () -> Unit, onLeaveTrash: () -> Unit, onImport: () -> Unit, onOpenRecovery: () -> Unit, onExport: (ProjectId) -> Unit, onShare: (ProjectId) -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsState()
    var nameDialog by remember { mutableStateOf<ProjectCardSummary?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.openRequests.collect(onOpen) }
    // Navigation may keep both pages composed during a transition or a cancelled back preview.
    // Keep each page's own last rows visible; cached previews never own management actions.
    val ownsRows = state.listPage == if (inTrash) ProjectListPage.Trash else ProjectListPage.Home
    val pageProjects = state.projectsFor(if (inTrash) ProjectListPage.Trash else ProjectListPage.Home)
    val projects = pageProjects.orEmpty()
    val selection = if (ownsRows) state.managementSelection else emptySet()
    val managing = selection.isNotEmpty()
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(if (inTrash) "回收站" else if (managing) "已选 " + selection.size + " 项" else "项目") },
                navigationIcon = { if (inTrash) TextButton(onLeaveTrash) { Text("返回") } },
                actions = {
                    if (!inTrash && !managing) {
                        TextButton(onImport) { Text("导入") }
                        TextButton(onOpenRecovery) { Text("恢复副本") }
                        TextButton(onOpenTrash) { Text("回收站") }
                        TextButton(onClick = { viewModel.setSortMode(if (state.sortMode == ProjectSortMode.RecentEdited) ProjectSortMode.Manual else ProjectSortMode.RecentEdited) }) { Text(if (state.sortMode == ProjectSortMode.RecentEdited) "最近编辑" else "手动排序") }
                    }
                    if (managing) {
                        TextButton(onClick = viewModel::selectAll) { Text("全选") }
                        if (!inTrash && selection.size == 1) {
                            TextButton(onClick = { nameDialog = state.projects.firstOrNull { it.id in selection } }) { Text("重命名") }
                            selection.firstOrNull()?.let { projectId ->
                                TextButton(onClick = { onExport(projectId) }) { Text("导出") }
                                TextButton(onClick = { onShare(projectId) }) { Text("分享") }
                            }
                        }
                        if (inTrash) TextButton(onClick = viewModel::restoreSelected) { Text("恢复") }
                        TextButton(onClick = { confirmDelete = true }) { Text(if (inTrash) "永久删除" else "删除") }
                        TextButton(onClick = viewModel::clearManagement) { Text("取消") }
                    }
                },
            )
        },
        floatingActionButton = {
            if (!inTrash && !managing) FloatingActionButton(onClick = { showCreate = true }, modifier = Modifier.semantics { contentDescription = "新建项目"; role = Role.Button }) { Text("＋ 新建") }
        },
    ) { padding ->
        if (pageProjects == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { Text("正在加载项目…") }
        } else if (projects.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { Text(if (inTrash) "回收站为空" else "还没有项目，点击“新建”开始。") }
        } else LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 164.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            items(projects, key = { it.id.value }) { project ->
                ProjectCard(project, project.id in selection, ownsRows && !inTrash && state.sortMode == ProjectSortMode.Manual && !managing,
                    enabled = ownsRows,
                    onClick = { if (managing || inTrash) viewModel.toggleSelection(project.id) else onOpen(project.id) },
                    onLongClick = { viewModel.selectOnly(project.id) },
                    onMoveUp = { viewModel.move(project.id, -1) },
                    onMoveDown = { viewModel.move(project.id, 1) })
            }
        }
    }
    state.message?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::clearMessage,
            title = { Text("剧织") },
            text = { Text(message) },
            confirmButton = { TextButton(viewModel::clearMessage) { Text("知道了") } },
        )
    }
    if (showCreate) NameDialog("新建项目", "", { showCreate = false }) { value -> viewModel.create(value); showCreate = false }
    nameDialog?.let { project -> NameDialog("重命名项目", project.name, { nameDialog = null }) { value -> viewModel.rename(project.id, value); nameDialog = null } }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(if (inTrash) "永久删除项目？" else "移入回收站？") },
        text = { Text("将处理 " + selection.size + " 个项目。" + if (inTrash) "此操作不可撤销。" else "可在回收站恢复。") },
        confirmButton = { TextButton(onClick = { if (inTrash) viewModel.permanentlyDeleteSelected() else viewModel.deleteSelected(); confirmDelete = false }) { Text("确认") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
    )
}

@Composable
private fun ProjectCard(project: ProjectCardSummary, selected: Boolean, manualMode: Boolean, enabled: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, onMoveUp: () -> Unit, onMoveDown: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick).semantics { contentDescription = "项目 " + project.name + if (selected) "，已选中" else "" }) {
        Column(Modifier.padding(12.dp)) {
            ProjectThumbnailPreview(project.thumbnailPng, Modifier.fillMaxWidth().height(88.dp))
            Spacer(Modifier.size(8.dp))
            Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(project.updatedAtEpochMillis)), style = MaterialTheme.typography.bodySmall)
            if (selected) Text("已选中", style = MaterialTheme.typography.labelMedium)
            if (manualMode) Row(Modifier.widthIn(max = 180.dp)) { TextButton(onMoveUp) { Text("上移") }; TextButton(onMoveDown) { Text("下移") } }
        }
    }
}

@Composable
internal fun ProjectThumbnailPreview(png: ByteArray?, modifier: Modifier = Modifier) {
    val thumbnail = remember(png?.contentHashCode()) {
        png?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbnail == null) {
            Text("画布预览", style = MaterialTheme.typography.labelMedium)
        } else {
            Image(
                bitmap = thumbnail,
                contentDescription = "项目缩略图",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember(title, initial) { mutableStateOf(initial) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        withFrameNanos { }
        focusRequester.requestFocus()
        withFrameNanos { }
        keyboard?.show()
    }
    fun dismiss() {
        keyboard?.hide()
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text("项目名称") },
                singleLine = true,
                modifier = Modifier.focusRequester(focusRequester).testTag(ProjectNameFieldTestTag),
            )
        },
        confirmButton = {
            Button(
                onClick = { keyboard?.hide(); onConfirm(value) },
                enabled = value.trim().isNotEmpty(),
            ) { Text("完成") }
        },
        dismissButton = { TextButton(::dismiss) { Text("取消") } },
    )
}

internal const val ProjectNameFieldTestTag = "project_name_field"
