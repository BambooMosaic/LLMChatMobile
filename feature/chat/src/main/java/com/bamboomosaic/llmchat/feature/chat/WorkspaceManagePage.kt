package com.bamboomosaic.llmchat.feature.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings

/**
 * 45 轮：工作区管理三级页（嵌入设置弹窗的 verticalScroll Column 内渲染）。
 * 视图 1：工作区列表（导入 / 预览文件 / 克隆 / 导出 / 删除 + 当前工作区徽章）；
 * 视图 2：某工作区全部文件列表；
 * 视图 3：单个文件只读预览（等宽字体 + 横向滚动 + 可选中 / 一键复制）。
 * 注意：宿主已有 verticalScroll，本页内部一律 Column + forEach——滚动容器内再放
 * 无固定高度的 LazyColumn 会拿到无限高度约束直接崩溃，绝不可用。
 */
@Composable
fun WorkspaceManagePage(
    workspaces: List<WorkspaceSummary>,
    currentWorkspaceName: String,
    onImportWorkspace: () -> Unit,
    onCloneWorkspace: (String, String) -> Unit,
    onExportWorkspace: (String) -> Unit,
    onDeleteWorkspace: (String) -> Unit,
    onLoadFiles: suspend (String) -> List<WorkspaceFileEntry>,
    onReadFilePreview: suspend (String, String) -> WorkspaceFilePreview?,
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    // 视图层级：0 = 工作区列表 / 1 = 文件列表 / 2 = 文件预览（AnimatedContent 按层级滑向）
    var view by remember { mutableStateOf(0) }
    var browsingWorkspace by remember { mutableStateOf<String?>(null) }
    var previewingPath by remember { mutableStateOf<String?>(null) }
    var fileEntries by remember { mutableStateOf<List<WorkspaceFileEntry>?>(null) }
    var filePreview by remember { mutableStateOf<WorkspaceFilePreview?>(null) }
    var loading by remember { mutableStateOf(false) }
    var cloneTarget by remember { mutableStateOf<WorkspaceSummary?>(null) }
    var cloneNameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<WorkspaceSummary?>(null) }

    // 进入文件列表视图时异步加载条目（键含 view：重复进入同一工作区也重新加载）
    LaunchedEffect(view, browsingWorkspace) {
        if (view == 1) {
            val ws = browsingWorkspace ?: return@LaunchedEffect
            loading = true
            fileEntries = runCatching { onLoadFiles(ws) }.getOrDefault(emptyList())
            loading = false
        }
    }
    // 进入预览视图时异步读取文件内容
    LaunchedEffect(view, browsingWorkspace, previewingPath) {
        if (view == 2) {
            val ws = browsingWorkspace ?: return@LaunchedEffect
            val path = previewingPath ?: return@LaunchedEffect
            loading = true
            filePreview = runCatching { onReadFilePreview(ws, path) }.getOrNull()
            loading = false
        }
    }

    AnimatedContent(
        targetState = view,
        transitionSpec = {
            val fade = tween<Float>(durationMillis = 120)
            if (targetState > initialState) {
                (slideInHorizontally { it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
            } else {
                (slideInHorizontally { -it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
            }
        },
        label = "workspaceManageView",
    ) { v ->
        when (v) {
            1 -> WorkspaceFilesSection(
                workspaceName = browsingWorkspace.orEmpty(),
                entries = fileEntries,
                loading = loading,
                onBack = {
                    previewingPath = null
                    filePreview = null
                    view = 0
                },
                onOpenFile = { path ->
                    previewingPath = path
                    filePreview = null
                    view = 2
                },
            )

            2 -> WorkspaceFilePreviewSection(
                filePath = previewingPath.orEmpty(),
                preview = filePreview,
                loading = loading,
                onBack = {
                    filePreview = null
                    previewingPath = null
                    view = 1
                },
                onCopy = { content ->
                    clipboard.setText(AnnotatedString(content))
                    android.widget.Toast.makeText(
                        context,
                        s.workspaceFileCopied,
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
            )

            else -> WorkspaceListSection(
                workspaces = workspaces,
                currentWorkspaceName = currentWorkspaceName,
                onImportWorkspace = onImportWorkspace,
                onOpenFiles = { ws ->
                    browsingWorkspace = ws.name
                    fileEntries = null
                    previewingPath = null
                    filePreview = null
                    view = 1
                },
                onClone = { ws ->
                    cloneNameDraft = ws.name + "_副本"
                    cloneTarget = ws
                },
                onExport = onExportWorkspace,
                onDelete = { ws -> deleteTarget = ws },
            )
        }
    }

    // 克隆命名弹窗
    cloneTarget?.let { target ->
        GlassAlertDialog(
            onDismissRequest = { cloneTarget = null },
            title = { Text(s.workspaceCloneDialogTitle) },
            text = {
                OutlinedTextField(
                    value = cloneNameDraft,
                    onValueChange = { cloneNameDraft = it },
                    label = { Text(s.workspaceCloneNameLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = cloneNameDraft.isNotBlank(),
                    onClick = {
                        onCloneWorkspace(target.name, cloneNameDraft.trim())
                        cloneTarget = null
                    },
                ) { Text(s.save) }
            },
            dismissButton = {
                TextButton(onClick = { cloneTarget = null }) { Text(s.cancel) }
            },
        )
    }

    // 删除二次确认弹窗
    deleteTarget?.let { target ->
        GlassAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(s.workspaceDeleteConfirmTitle) },
            text = { Text(s.workspaceDeleteConfirmBody(target.name, target.fileCount)) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteWorkspace(target.name)
                    deleteTarget = null
                }) { Text(s.delete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(s.cancel) }
            },
        )
    }
}

/** 视图 1：工作区列表（导入按钮 + 卡片列表；卡片整卡可点进文件列表）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceListSection(
    workspaces: List<WorkspaceSummary>,
    currentWorkspaceName: String,
    onImportWorkspace: () -> Unit,
    onOpenFiles: (WorkspaceSummary) -> Unit,
    onClone: (WorkspaceSummary) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (WorkspaceSummary) -> Unit,
) {
    val s = LocalAppStrings.current

    Column(modifier = Modifier.fillMaxWidth()) {
        Button(onClick = onImportWorkspace, modifier = Modifier.fillMaxWidth()) {
            Text("+ " + s.workspaceImportButton)
        }

        if (workspaces.isEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = s.workspaceEmptyList,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Spacer(Modifier.height(10.dp))
            workspaces.forEach { ws ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clickable { onOpenFiles(ws) },
                ) {
                    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = ws.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (ws.name.isNotBlank() && ws.name == currentWorkspaceName) {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = s.workspaceCurrentBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = s.workspaceSummaryMeta(ws.fileCount, WorkspaceFileManager.formatByteSize(ws.totalBytes)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // 紧凑操作行：FlowRow 自动换行，窄屏四个按钮也不挤出屏幕
                        FlowRow(modifier = Modifier.fillMaxWidth()) {
                            CompactAction(s.workspacePreviewFiles) { onOpenFiles(ws) }
                            CompactAction(s.workspaceCloneAction) { onClone(ws) }
                            CompactAction(s.workspaceExportAction) { onExport(ws.name) }
                            CompactAction(
                                s.workspaceDeleteAction,
                                color = MaterialTheme.colorScheme.error,
                            ) { onDelete(ws) }
                        }
                    }
                }
            }
        }
    }
}

/** 视图 2：工作区全部文件列表（返回条 + 圆角文件行）。 */
@Composable
private fun WorkspaceFilesSection(
    workspaceName: String,
    entries: List<WorkspaceFileEntry>?,
    loading: Boolean,
    onBack: () -> Unit,
    onOpenFile: (String) -> Unit,
) {
    val s = LocalAppStrings.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            TextButton(
                onClick = onBack,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text("←") }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = workspaceName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                entries?.let { list ->
                    Text(
                        text = s.workspaceSummaryMeta(
                            list.size,
                            WorkspaceFileManager.formatByteSize(list.sumOf { it.sizeBytes }),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        when {
            loading -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            }

            entries == null -> {}

            entries.isEmpty() -> Text(
                text = s.workspaceFilesEmpty,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
            )

            else -> entries.forEach { entry ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .clickable { onOpenFile(entry.relativePath) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.relativePath,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = WorkspaceFileManager.formatByteSize(entry.sizeBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("›", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
}

/** 视图 3：文件内容只读预览（二进制占位 / 等宽文本 + 横向滚动 + 可选中复制）。 */
@Composable
private fun WorkspaceFilePreviewSection(
    filePath: String,
    preview: WorkspaceFilePreview?,
    loading: Boolean,
    onBack: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val s = LocalAppStrings.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            TextButton(
                onClick = onBack,
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text("←") }
            Text(
                text = filePath,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val p = preview
            if (p != null && !p.isBinary && p.content.isNotEmpty()) {
                TextButton(onClick = { onCopy(p.content) }) { Text(s.copy) }
            }
        }
        when {
            loading -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            }

            preview == null -> {}

            preview.isBinary -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            text = s.workspaceFileBinaryHint,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = WorkspaceFileManager.formatByteSize(preview.sizeBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            else -> Column(modifier = Modifier.fillMaxWidth()) {
                if (preview.truncated) {
                    Text(
                        text = s.workspaceFileTruncatedHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                // 代码底框：surfaceVariant 深浅主题自适应；等宽字体 + 横向滚动 +
                // SelectionContainer 长按可选中（配合顶栏「复制」一键全文复制）
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = preview.content,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 紧凑文字按钮：卡片操作行专用（小内边距 + 小字号，FlowRow 内四个按钮不溢出）。 */
@Composable
private fun CompactAction(
    label: String,
    color: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = color,
            maxLines = 1,
        )
    }
}
