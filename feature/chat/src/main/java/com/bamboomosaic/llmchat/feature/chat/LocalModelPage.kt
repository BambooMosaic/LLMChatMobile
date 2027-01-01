package com.bamboomosaic.llmchat.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bamboomosaic.llmchat.core.domain.LocalEngineState
import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 62 轮：本地模型管理页（抽屉「本地模型」入口 → 全屏弹窗承载，宿主提供 verticalScroll）。
 * 上：当前状态卡（引擎状态圆点 + 已加载模型 + 加载/卸载）+ 分流开关；
 * 中：导入区（SAF 由 ChatScreen 持有 launcher）+ 导入进度 + 模型列表（选中/加载/编辑/删除）；
 * 下：设备状态卡（64 轮起含 SoC 行与含 KV 的内存预估）+ Agent 说明。
 * 64 轮：62 轮的「上下文长度」全局卡移除——上下文/线程逐模型在「编辑」对话框管理。
 * 注意：宿主已有 verticalScroll，内部一律 Column + forEach（滚动容器内禁用 LazyColumn）。
 */
@Composable
fun LocalModelPage(
    supported: Boolean,
    models: List<LocalModelInfo>,
    enabled: Boolean,
    selectedModelId: String,
    engineState: LocalEngineState?,
    loadedModelId: String?,
    importState: ChatViewModel.LocalImportState?,
    deviceStatus: ChatViewModel.LocalDeviceStatus?,
    onImportModel: () -> Unit,
    onCancelImport: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onSelectModel: (String) -> Unit,
    onEditModel: (id: String, displayName: String, ctxOverride: Int?, threads: Int?) -> Unit,
    onEditAdvancedModel: (id: String, json: String) -> Unit,
    onLoadModel: () -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onClearImportDone: () -> Unit,
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    var deletingModel by remember { mutableStateOf<LocalModelInfo?>(null) }
    var editingModel by remember { mutableStateOf<LocalModelInfo?>(null) }
    // 64 轮补：高级 JSON 参数编辑器（从「编辑」对话框进入；保存独立写注册表）
    var advancedJsonModel by remember { mutableStateOf<LocalModelInfo?>(null) }

    // 导入成功提示：2.5s 后自动复位（VM 状态）
    val importDone = importState as? ChatViewModel.LocalImportState.Done
    androidx.compose.runtime.LaunchedEffect(importDone) {
        if (importDone != null) {
            kotlinx.coroutines.delay(2500)
            onClearImportDone()
        }
    }
    if (importDone != null) {
        Text(
            text = s.localImportDone(importDone.displayName),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(bottom = 6.dp),
        )
    }

    // ===== 引擎状态卡 =====
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            val dotColor = when (engineState) {
                is LocalEngineState.Ready -> MaterialTheme.colorScheme.primary
                is LocalEngineState.Generating -> MaterialTheme.colorScheme.primary
                is LocalEngineState.Loading -> MaterialTheme.colorScheme.tertiary
                is LocalEngineState.Error -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.outline
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier.size(8.dp),
                    shape = CircleShape,
                    color = dotColor,
                ) {}
                Spacer(Modifier.width(8.dp))
                Text(
                    text = engineStateLabel(engineState, s),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                val isGenerating = engineState is LocalEngineState.Generating
                val isLoading = engineState is LocalEngineState.Loading
                TextButton(
                    enabled = loadedModelId != null && !isGenerating && !isLoading,
                    onClick = onUnloadModel,
                ) { Text(s.localModelUnload) }
                Button(
                    enabled = supported && models.isNotEmpty() && !isGenerating && !isLoading,
                    onClick = onLoadModel,
                ) { Text(s.localModelLoad) }
            }
            val loadedName = models.firstOrNull { it.id == loadedModelId }?.displayName
            if (loadedName != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = loadedName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (engineState is LocalEngineState.Error) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = engineState.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = s.localLlmEnableSwitch,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                HapticSwitch(
                    checked = enabled,
                    enabled = supported && selectedModelId.isNotBlank(),
                    onCheckedChange = onSetEnabled,
                )
            }
            Text(
                text = s.localLlmEnableHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    // ===== 导入区 =====
    val importing = importState is ChatViewModel.LocalImportState.Copying
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                text = s.localImportButton,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = s.localImportHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (importing) {
                val copying = importState as ChatViewModel.LocalImportState.Copying
                LinearProgressIndicator(
                    progress = {
                        if (copying.totalBytes > 0) {
                            (copying.copiedBytes.toFloat() / copying.totalBytes).coerceIn(0f, 1f)
                        } else 0.15f
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = s.localImporting + " " +
                            formatBytes(copying.copiedBytes) +
                            if (copying.totalBytes > 0) " / " + formatBytes(copying.totalBytes) else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCancelImport) { Text(s.localCancelImport) }
                }
            } else {
                Button(
                    enabled = supported && !importing,
                    onClick = onImportModel,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.localImportButton) }
            }
        }
    }

    Spacer(Modifier.height(10.dp))

    // ===== 模型列表 =====
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                text = s.localModelListTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            if (models.isEmpty()) {
                Text(
                    text = s.localNoModels,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                models.forEach { model ->
                    val isSelected = model.id == selectedModelId
                    val fileMissing = deviceStatus?.missingFileIds?.contains(model.id) == true
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectModel(model.id) }
                            .padding(vertical = 6.dp),
                    ) {
                        RadioButton(selected = isSelected, onClick = { onSelectModel(model.id) })
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = model.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (isSelected) {
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                    ) {
                                        Text(
                                            text = s.localModelCurrent,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = listOfNotNull(
                                    s.localMetaArch + " " + model.architecture,
                                    s.localMetaQuant + " " + model.quantization,
                                    model.parameterSize.takeIf { it.isNotBlank() },
                                    s.localMetaCtx + " " + (model.contextLength.takeIf { it > 0 }?.toString() ?: "?"),
                                    s.localMetaSize + " " + formatBytes(model.sizeBytes),
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = s.localMetaImportedAt + " " +
                                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                                            .format(Date(model.importedAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = s.localMetaTemplate + " " +
                                        if (model.hasChatTemplate) s.localChatTemplateBuiltin
                                        else s.localChatTemplateNone,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (fileMissing) {
                                    Text(
                                        text = s.localModelFileMissing,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        Column {
                            // 64 轮：编辑入口（改名/上下文/线程合并对话框）
                            TextButton(onClick = { editingModel = model }) {
                                Text(text = s.localModelEdit)
                            }
                            TextButton(onClick = { deletingModel = model }) {
                                Text(
                                    text = s.localModelDelete,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(10.dp))

    // ===== 设备状态（64 轮：SoC 行 + 预估内存含 KV 分项）=====
    if (deviceStatus != null) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    text = s.localDeviceInfoTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = listOf(
                        "CPU " + deviceStatus.cpuAbi.ifBlank { "?" },
                        "SoC " + (deviceStatus.socModel.takeIf { it.isNotBlank() }
                            ?: s.localSocUnknown),
                        "RAM " + formatBytes(deviceStatus.availableRamBytes) + " / " +
                            formatBytes(deviceStatus.totalRamBytes),
                        "SD " + formatBytes(deviceStatus.freeStorageBytes),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (deviceStatus.estimatedRamBytes > 0) {
                    Text(
                        text = s.localEstRam(formatBytes(deviceStatus.estimatedRamBytes)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }

    // ===== Agent 降级说明 =====
    Text(
        text = s.localAgentNote,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )

    // 删除二次确认
    deletingModel?.let { model ->
        GlassAlertDialog(
            onDismissRequest = { deletingModel = null },
            title = { Text(s.localModelDelete) },
            text = { Text(s.localDeleteConfirm(model.displayName)) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteModel(model.id)
                    deletingModel = null
                }) { Text(s.delete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingModel = null }) { Text(s.cancel) }
            },
        )
    }

    // 64 轮：编辑模型（显示名 / 上下文长度 / 线程数）——字段校验通过才允许保存；
    // 已加载的模型改上下文/线程后 Toast 提示重新加载生效
    editingModel?.let { model ->
        var nameText by remember(model.id) { mutableStateOf(model.displayName) }
        var ctxText by remember(model.id) {
            mutableStateOf(model.ctxOverride?.toString() ?: "")
        }
        var threadsText by remember(model.id) {
            mutableStateOf(model.threads?.toString() ?: "")
        }
        val cores = remember { Runtime.getRuntime().availableProcessors().coerceAtLeast(1) }
        val ctxValue = ctxText.trim().toIntOrNull()
        val threadsValue = threadsText.trim().toIntOrNull()
        val ctxValid = ctxText.isBlank() || (ctxValue != null && ctxValue >= 256)
        val threadsValid =
            threadsText.isBlank() || (threadsValue != null && threadsValue in 1..cores)
        GlassAlertDialog(
            onDismissRequest = { editingModel = null },
            title = { Text(s.localModelEditTitle) },
            text = {
                Column {
                    OutlinedTextField(
                        value = nameText,
                        onValueChange = { nameText = it },
                        label = { Text(s.localModelEditName) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = ctxText,
                        onValueChange = { ctxText = it.filterNumeric() },
                        label = { Text(s.localCtxSizeTitle) },
                        supportingText = {
                            if (!ctxValid) Text(s.localModelEditCtxInvalid)
                            else Text(s.localModelEditCtxHint)
                        },
                        isError = !ctxValid,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = threadsText,
                        onValueChange = { threadsText = it.filterNumeric() },
                        label = { Text(s.localModelEditThreads) },
                        supportingText = {
                            if (!threadsValid) Text(s.localModelEditThreadsInvalid(cores))
                            else Text(s.localModelEditThreadsHint)
                        },
                        isError = !threadsValid,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                    // 64 轮补：高级 JSON 参数入口（llama.cpp 加载期/采样覆盖层，独立保存）；
                    // 配置状态读注册表最新值（高级编辑器保存后标签即时刷新，避免捕获的旧快照）
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { advancedJsonModel = model }) {
                            Text(s.localAdvancedJson)
                        }
                        Spacer(Modifier.width(8.dp))
                        val advJson = models.firstOrNull { it.id == model.id }
                            ?.advancedParamsJson ?: model.advancedParamsJson
                        Text(
                            text = if (advJson.isNotBlank()) {
                                s.localAdvancedJsonConfigured
                            } else {
                                s.localAdvancedJsonNotConfigured
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = nameText.isNotBlank() && ctxValid && threadsValid,
                    onClick = {
                        onEditModel(
                            model.id,
                            nameText.trim(),
                            ctxText.trim().takeIf { it.isNotBlank() }?.toIntOrNull(),
                            threadsText.trim().takeIf { it.isNotBlank() }?.toIntOrNull(),
                        )
                        // 仅上下文/线程实际变化且该模型已加载时提示重新加载（纯改名无需）
                        val paramsChanged = ctxText.trim() != (model.ctxOverride?.toString() ?: "") ||
                            threadsText.trim() != (model.threads?.toString() ?: "")
                        if (paramsChanged && model.id == loadedModelId) {
                            android.widget.Toast.makeText(
                                context,
                                s.localModelReloadNeeded,
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                        editingModel = null
                    },
                ) { Text(s.save) }
            },
            dismissButton = {
                TextButton(onClick = { editingModel = null }) { Text(s.cancel) }
            },
        )
    }

    // 64 轮补：高级 JSON 参数编辑器（大高度弹窗 + 等宽字体 + 白名单校验门禁）
    advancedJsonModel?.let { model ->
        AdvancedJsonEditorDialog(
            model = model,
            loadedModelId = loadedModelId,
            onSave = onEditAdvancedModel,
            onDismiss = { advancedJsonModel = null },
        )
    }
}

/**
 * 64 轮补：高级 JSON 参数编辑器（llama.cpp 加载期/采样覆盖层）。
 * 等宽字体多行编辑 + 顶部支持键说明 + 实时白名单校验（失败禁用保存并显示错误行）
 * + 「恢复默认（清空）」。保存独立写注册表（与「编辑」对话框的简单字段互不覆盖）；
 * 实际内容变化且该模型已加载时 Toast「重新加载生效」。
 */
@Composable
private fun AdvancedJsonEditorDialog(
    model: LocalModelInfo,
    loadedModelId: String?,
    onSave: (id: String, json: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    var text by remember(model.id) { mutableStateOf(model.advancedParamsJson) }
    val result = remember(text) { com.bamboomosaic.llmchat.core.localllm.LocalAdvancedParams.validate(text) }
    val errorDetail = (result as? com.bamboomosaic.llmchat.core.localllm.LocalAdvancedParams.ValidationResult.Error)?.detail

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassDialogShell(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.8f),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    text = s.localAdvancedJson,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                // 支持键说明（顶部一行，自动换行）
                Text(
                    text = com.bamboomosaic.llmchat.core.localllm.LocalAdvancedParams.keysHint(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    isError = errorDetail != null,
                    textStyle = androidx.compose.material3.LocalTextStyle.current.copy(
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        fontSize = 13.sp,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                if (errorDetail != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = s.localAdvancedJsonErrorPrefix + errorDetail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { text = "" }) {
                        Text(s.localAdvancedJsonRestore)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text(s.cancel) }
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        enabled = result is com.bamboomosaic.llmchat.core.localllm.LocalAdvancedParams.ValidationResult.Ok,
                        onClick = {
                            onSave(model.id, text.trim())
                            // 内容实际变化且该模型已加载时提示重新加载生效
                            if (text.trim() != model.advancedParamsJson && model.id == loadedModelId) {
                                android.widget.Toast.makeText(
                                    context,
                                    s.localModelReloadNeeded,
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                            onDismiss()
                        },
                    ) { Text(s.save) }
                }
            }
        }
    }
}

/** 编辑框输入过滤：只留数字（空串放行，供「留空 = 默认」语义）。 */
private fun String.filterNumeric(): String = filter { it.isDigit() }.take(9)

/**
 * 63 轮：本地模型管理页弹窗壳——62 轮挂在设置弹窗 LOCAL_MODEL 二级页，本轮迁出到
 * 抽屉「本地模型」入口，用全屏 Dialog 承载（照 SettingsDialog 的 GlassDialogShell 模式）。
 * [LocalModelPage] 页面本体零改动（宿主提供 verticalScroll，与其 KDoc 约定一致）。
 */
@Composable
fun LocalModelPageDialog(
    supported: Boolean,
    models: List<LocalModelInfo>,
    enabled: Boolean,
    selectedModelId: String,
    engineState: LocalEngineState?,
    loadedModelId: String?,
    importState: ChatViewModel.LocalImportState?,
    deviceStatus: ChatViewModel.LocalDeviceStatus?,
    onImportModel: () -> Unit,
    onCancelImport: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onSelectModel: (String) -> Unit,
    onEditModel: (id: String, displayName: String, ctxOverride: Int?, threads: Int?) -> Unit,
    onEditAdvancedModel: (id: String, json: String) -> Unit,
    onLoadModel: () -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (String) -> Unit,
    onClearImportDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassDialogShell(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.75f),
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = s.localModelTitle,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                    )
                    TextButton(onClick = onDismiss) { Text(s.cancel) }
                    Spacer(Modifier.width(8.dp))
                }
                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .verticalScroll(androidx.compose.foundation.rememberScrollState())
                        .padding(16.dp),
                ) {
                    LocalModelPage(
                        supported = supported,
                        models = models,
                        enabled = enabled,
                        selectedModelId = selectedModelId,
                        engineState = engineState,
                        loadedModelId = loadedModelId,
                        importState = importState,
                        deviceStatus = deviceStatus,
                        onImportModel = onImportModel,
                        onCancelImport = onCancelImport,
                        onSetEnabled = onSetEnabled,
                        onSelectModel = onSelectModel,
                        onEditModel = onEditModel,
                        onEditAdvancedModel = onEditAdvancedModel,
                        onLoadModel = onLoadModel,
                        onUnloadModel = onUnloadModel,
                        onDeleteModel = onDeleteModel,
                        onClearImportDone = onClearImportDone,
                    )
                }
            }
        }
    }
}

/** 引擎状态 → 展示文案。 */
private fun engineStateLabel(state: LocalEngineState?, s: com.bamboomosaic.llmchat.feature.chat.i18n.AppStrings): String =
    when (state) {
        is LocalEngineState.Ready -> s.localEngineStateReady
        is LocalEngineState.Generating -> s.localEngineStateGenerating
        is LocalEngineState.Loading -> s.localEngineStateLoading
        is LocalEngineState.Error -> s.localEngineStateError
        else -> s.localEngineStateIdle
    }

/** 字节 → 人类可读（KB/MB/GB，一位小数）。 */
internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.1f KB", kb)
    }
}
