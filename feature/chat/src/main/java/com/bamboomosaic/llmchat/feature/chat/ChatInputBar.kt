package com.bamboomosaic.llmchat.feature.chat

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bamboomosaic.llmchat.core.domain.ApiConfig
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings
import com.bamboomosaic.llmchat.feature.chat.LocalGlassLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** DeepSeek 风格底部输入栏：大圆角容器、多行自适应、文件上传、图片输入、深度思考、模型切换、圆形发送。 */
@Composable
fun ChatInputBar(
    input: String,
    onInputChange: (String) -> Unit,
    thinkingEnabled: Boolean,
    thinkingSupported: Boolean = true,
    onToggleThinking: (Boolean) -> Unit,
    searchEnabled: Boolean = false,
    searchSupported: Boolean = false,
    onToggleSearch: (Boolean) -> Unit = {},
    // ===== 37 轮：智能体模式布局 =====
    /** true = 智能体模式会话：底部功能栏切换为 模型/智能体(FilterChip)/工作区/上传（无搜索、思考 chip）。 */
    isAgentMode: Boolean = false,
    /** 当前会话绑定的工作区名（智能体模式显示在右下按钮上）。 */
    workspaceName: String = "",
    /** 点「工作区」按钮打开选择/新建弹窗。 */
    onOpenWorkspacePicker: () -> Unit = {},
    currentModel: String,
    currentConfigId: Long = 0,
    modelConfigs: List<ApiConfig>,
    onSelectModel: (Long) -> Unit,
    onOpenApiSettings: () -> Unit = {},
    // ===== 63 轮：模型菜单「本地」分区（llama.cpp 已导入模型；R4 入口在抽屉）=====
    /** 本地模型注册表（LocalModelStore 导入记录）。 */
    localModels: List<com.bamboomosaic.llmchat.core.domain.LocalModelInfo> = emptyList(),
    /** 本地启用且选中的模型 id（settings.localLlmEnabled ? localLlmModelId : ""）。 */
    localActiveModelId: String = "",
    /** 引擎当前已加载的模型 id（null = 未加载；菜单行显示 未加载/已加载 状态）。 */
    localLoadedModelId: String? = null,
    /** 选中本地模型（写 id + localLlmEnabled=true；实际加载在发送时按需装载）。 */
    onSelectLocalModel: (String) -> Unit = {},
    // ===== 56 轮：思考强度（API 级设置，任何模式可见）=====
    /** 当前选中 ApiConfig 的思考强度（null = 跟随默认；"off"/"low"/"medium"/"high"）。 */
    thinkingEffort: String? = null,
    /** 选择思考强度档位（null = 跟随默认；写回当前 ApiConfig）。 */
    onSelectThinkingEffort: (String?) -> Unit = {},
    // ===== 57 轮：思考强度子菜单回归本栏——与模型菜单共用模型按钮锚点（offset 右移到按钮右缘），
    // 展开态由本栏内部持有，不再上报坐标给宿主（前两版 Popup/窗口坐标方案均因锚点飞出废弃）
    modeName: String? = null,
    modeLocked: Boolean = false,
    onOpenModeEditor: () -> Unit = {},
    isGenerating: Boolean,
    visionSupported: Boolean,
    pendingImages: List<String>,
    onImagesChange: (List<String>) -> Unit,
    onStop: () -> Unit,
    onSend: () -> Unit,
    /** 27 轮修正：上下文占用比例（发送键左侧缩小环形）。 */
    contextFraction: Float = 0f,
    /** 61 轮：缓存命中率百分比（0~100，当前会话；null = 暂无数据不显示，环内小字）。 */
    hitRatePercent: Int? = null,
    /** 27 轮修正：点击环形打开统计面板。 */
    onOpenContextPanel: () -> Unit = {},
    /** 27 轮修正：平板/宽屏时环形改到下层功能栏搜索按钮左侧。 */
    wideScreen: Boolean = false,
) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 60 轮：按钮触感分档——发送重击 / 导航入口与上传菜单轻滴答 / 搜索思考开关滴答（菜单项内部不震）
    val tapHaptic = rememberTapHaptic(HapticKind.TAP)
    val heavyHaptic = rememberTapHaptic(HapticKind.HEAVY)
    val menuHaptic = rememberTapHaptic(HapticKind.MENU)
    val toggleHaptic = rememberTapHaptic(HapticKind.TOGGLE)
    var readError by remember { mutableStateOf<String?>(null) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    // 57 轮：思考强度子菜单展开态（与模型菜单共用模型按钮锚点；展开时模型菜单收起）
    var effortMenuExpanded by remember { mutableStateOf(false) }
    var uploadMenuExpanded by remember { mutableStateOf(false) }
    var visionHint by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    // 34 轮：附件全文最多读入 100KB——数 MB 文本原样拼进输入框会让重组卡死乃至 ANR；
                    // 只读上限+1 字节，超大文件也不会整份进内存
                    context.contentResolver.openInputStream(uri)?.let { stream ->
                        val cap = MAX_ATTACHMENT_BYTES
                        val buf = ByteArray(cap + 1)
                        var n = 0
                        stream.use { s ->
                            while (n < buf.size) {
                                val r = s.read(buf, n, buf.size - n)
                                if (r < 0) break
                                n += r
                            }
                        }
                        if (n > cap) String(buf, 0, cap, Charsets.UTF_8) + "\n\n[…]"
                        else String(buf, 0, n, Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            if (text.isNullOrBlank()) {
                readError = s.requestFailed
            } else {
                readError = null
                onInputChange(if (input.isBlank()) text else "$input\n$text")
            }
        }
    }

    // 29 轮：图片选择——多选（上限 4 张），逐张压缩（最长边 1600 / JPEG 80）后追加
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 4),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val room = MAX_PENDING_IMAGES - pendingImages.size
            if (room <= 0) {
                Toast.makeText(context, s.imageLimitHint, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (uris.size > room) {
                Toast.makeText(context, s.imageLimitHint, Toast.LENGTH_SHORT).show()
            }
            val encoded = withContext(Dispatchers.IO) {
                uris.take(room).mapNotNull { uri -> compressImageToBase64(context, uri) }
            }
            if (encoded.isEmpty()) {
                readError = s.requestFailed
            } else {
                readError = null
                onImagesChange((pendingImages + encoded).distinct().take(MAX_PENDING_IMAGES))
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        // 外层大圆角容器：包裹上层输入框 + 下层功能栏
        Surface(
            shape = RoundedCornerShape(24.dp),
            // 24 轮：实验性毛玻璃——输入栏半透明模拟（同窗口无真模糊）
            color = if (LocalGlassLevel.current >= 1) {
                MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.82f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ===== 上层：输入框区域（中灰，比下层浅），顶部大圆角 =====
                Surface(
                    shape = RoundedCornerShape(
                        topStart = 20.dp, topEnd = 20.dp,
                        bottomStart = 14.dp, bottomEnd = 14.dp,
                    ),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    // 用 Box 让发送按钮浮在输入框内右侧，不挤压文字区宽度
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // 已选图片缩略图（带删除），放在输入框上方
                            if (pendingImages.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    pendingImages.forEachIndexed { index, base64 ->
                                        Box {
                                            DecodedImage(
                                                base64 = base64,
                                                modifier = Modifier
                                                    .size(64.dp)
                                                    .clip(RoundedCornerShape(8.dp)),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .size(20.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.6f))
                                                    .clickable {
                                                        onImagesChange(pendingImages.filterIndexed { i, _ -> i != index })
                                                    },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = "×",
                                                    color = Color.White,
                                                    style = MaterialTheme.typography.labelSmall,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            TextField(
                                value = input,
                                onValueChange = onInputChange,
                                placeholder = {
                                    Text(s.inputPlaceholder, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                },
                                maxLines = 6,
                                // 31 轮：键盘右下角恢复默认换行（与补充提示词等多行输入一致），发送仅通过发送按钮
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                                // 默认三行文本高度，内容增多时向上扩展（有上限）
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 84.dp, max = 165.dp)
                                    .padding(end = 52.dp),
                            )
                        }

                        // 27 轮修正：环形上下文统计（发送键左侧，直径=发送键 50%；>80% 橙、>95% 红）——宽屏时改在下层功能栏
                        if (!wideScreen) {
                        val ringTrack = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        val ringPrimary = when {
                            contextFraction >= 0.95f -> androidx.compose.ui.graphics.Color(0xFFE57373)
                            contextFraction >= 0.80f -> androidx.compose.ui.graphics.Color(0xFFFFB300)
                            else -> MaterialTheme.colorScheme.primary
                        }
                        // 61 轮：触区扩到 40dp（环视觉尺寸不变，padding 补偿保持原位），环内加命中率数字
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 46.dp, bottom = 2.dp)
                                .size(40.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .clickable {
                                    menuHaptic()
                                    onOpenContextPanel()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier.size(20.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                drawArc(
                                    color = ringTrack,
                                    startAngle = -90f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
                                )
                                drawArc(
                                    color = ringPrimary,
                                    startAngle = -90f,
                                    sweepAngle = 360f * contextFraction,
                                    useCenter = false,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
                                )
                            }
                            if (hitRatePercent != null) {
                                Text(
                                    // 61 轮：不带百分号、字号加大（环内更醒目）
                                    text = hitRatePercent.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            }
                        }
                        } // !wideScreen

                        // 发送按钮：锚定在输入区最后一行右侧（BottomEnd），不随文字增加上移
                        // 20 轮：按压缩放反馈
                        val sendInteraction = androidx.compose.foundation.interaction.MutableInteractionSource()
                        FilledIconButton(
                            onClick = {
                                heavyHaptic()
                                if (isGenerating) onStop() else onSend()
                            },
                            shape = CircleShape,
                            interactionSource = sendInteraction,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .pressScale(sendInteraction, 0.92f)
                            .padding(end = 2.dp, bottom = 2.dp)
                            .size(40.dp),
                            colors = if (isGenerating) {
                                androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                )
                            } else {
                                androidx.compose.material3.IconButtonDefaults.filledIconButtonColors()
                            },
                        ) {
                            Text(
                                text = if (isGenerating) "■" else "↑",
                                style = MaterialTheme.typography.headlineSmall,
                                // 34 轮：TalkBack 语义标注（读作"发送/停止"而非符号名）
                                modifier = Modifier.semantics {
                                    contentDescription = if (isGenerating) s.cdStopGenerate else s.cdSend
                                },
                            )
                        }
                    }
                }

                // ===== 下层：功能操作栏——模型最左，功能按钮整体右对齐 =====
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 1. 模型按钮（最左）；57 轮起思考强度子菜单与模型菜单共用本 Box 锚点
                    Box {
                        val density = LocalDensity.current
                        var modelButtonWidthDp by remember { mutableStateOf(0.dp) }
                        TextButton(
                            onClick = {
                                menuHaptic()
                                modelMenuExpanded = true
                            },
                            modifier = Modifier
                                .height(24.dp)
                                .onGloballyPositioned {
                                    modelButtonWidthDp = with(density) { it.size.width.toDp() }
                                },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = currentModel.ifBlank { "—" },
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DropdownMenu(
                            expanded = modelMenuExpanded,
                            onDismissRequest = { modelMenuExpanded = false },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = glassSurfaceColor(),
                            shadowElevation = if (LocalGlassLevel.current >= 1) 0.dp else 8.dp,
                            modifier = Modifier.widthIn(max = LocalConfiguration.current.screenWidthDp.dp / 2), // 半屏宽
                        ) {
                            GlassPopupEffect()
                            // 双行条目：上行=模型名+价格标签，下行=配置名
                            modelConfigs.forEach { config ->
                                val tier = priceTierOf(config.model)
                                DropdownMenuItem(
                                    text = {
                                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = if (config.id == currentConfigId) "✓ " else "",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                )
                                                Text(
                                                    text = config.model,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                                Spacer(Modifier.weight(1f))
                                                if (tier != null) PriceTierLabel(tier, s)
                                            }
                                            Text(
                                                text = config.name,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    onClick = {
                                        onSelectModel(config.id)
                                        modelMenuExpanded = false
                                    },
                                )
                            }
                            // ===== 63 轮：本地模型分区——已导入模型列表（名称+体积+加载状态）=====
                            DropdownMenuItem(
                                enabled = false,
                                text = {
                                    Text(
                                        text = s.localMenuSection,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                onClick = {},
                            )
                            if (localModels.isEmpty()) {
                                // 空分区：提示导入入口（R4 的抽屉「本地模型」页）
                                DropdownMenuItem(
                                    enabled = false,
                                    text = {
                                        Text(
                                            text = s.localMenuEmptyHint,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    onClick = {},
                                )
                            } else {
                                localModels.forEach { local ->
                                    val localSelected = local.id == localActiveModelId
                                    DropdownMenuItem(
                                        text = {
                                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = if (localSelected) "✓ " else "",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                    Text(
                                                        text = local.displayName,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                    )
                                                    Spacer(Modifier.weight(1f))
                                                    Text(
                                                        text = formatBytes(local.sizeBytes),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                                Text(
                                                    text = if (local.id == localLoadedModelId) {
                                                        s.localEngineStateReady
                                                    } else {
                                                        s.localEngineStateIdle
                                                    },
                                                    maxLines = 1,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (local.id == localLoadedModelId) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                )
                                            }
                                        },
                                        onClick = {
                                            onSelectLocalModel(local.id)
                                            modelMenuExpanded = false
                                        },
                                    )
                                }
                            }
                            // ===== 56 轮：思考强度（API 级设置，任何模式可见）=====
                            // 56/57 轮修复：点击收起模型菜单、在模型按钮右侧展开本档位菜单——
                            // 子菜单与模型菜单共用同一锚点（模型按钮 Box），位置由 Material3 保证，
                            // 不再做任何窗口坐标换算（前两版嵌套 Popup/窗口坐标方案均因锚点飞出废弃）
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = s.agentThinkingEffortMenu + " · " +
                                            effortLabelOf(thinkingEffort, s),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                },
                                trailingIcon = {
                                    Text(
                                        text = if (effortMenuExpanded) "▾" else "▸",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                onClick = {
                                    modelMenuExpanded = false
                                    effortMenuExpanded = true
                                },
                            )
                            // 底部固定：跳转设置页 API 配置
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = s.configCustomModel,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                onClick = {
                                    modelMenuExpanded = false
                                    onOpenApiSettings()
                                },
                            )
                        }
                        // 57 轮：思考强度子菜单——与模型菜单共用模型按钮锚点，offset 右移到按钮右缘，
                        // 视觉为模型菜单右侧的二级菜单；展开时模型菜单已收起（见「思考强度」项 onClick）
                        DropdownMenu(
                            expanded = effortMenuExpanded,
                            onDismissRequest = { effortMenuExpanded = false },
                            offset = DpOffset(modelButtonWidthDp + 8.dp, 0.dp),
                            shape = RoundedCornerShape(16.dp),
                            containerColor = glassSurfaceColor(),
                            shadowElevation = if (LocalGlassLevel.current >= 1) 0.dp else 8.dp,
                        ) {
                            GlassPopupEffect()
                            listOf(
                                "off" to s.effortOff,
                                "low" to s.effortLow,
                                "medium" to s.effortMedium,
                                "high" to s.effortHigh,
                            ).forEach { (value, label) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = (if (thinkingEffort == value) "✓ " else "") + label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (thinkingEffort == value) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    },
                                    onClick = {
                                        effortMenuExpanded = false
                                        onSelectThinkingEffort(value)
                                    },
                                )
                            }
                        }
                    }

                    // 2. 智能体模式：「智能体」FilterChip（视觉与对话模式搜索/思考 chip 一致）
                    // 替代对话模式按钮。技能选择已并入模式弹窗超级菜单（40 轮），输入栏不再有技能按钮。
                    if (isAgentMode) {
                        // 40 轮：FilterChip——selected 恒为 true（当前会话必是智能体模式才走到这里）；
                        // 不是开关：点击永远打开模式弹窗（超级菜单里改工作区/技能）
                        FilterChip(
                            selected = true,
                            onClick = onOpenModeEditor,
                            label = { Text(s.agentShort, style = MaterialTheme.typography.labelSmall) },
                        )
                        Spacer(Modifier.width(2.dp))
                    } else {
                    // 2. 模式按钮（显示当前会话模式名；首条消息后置灰，18 轮起点击改为只读预览）
                    Box {
                        TextButton(
                            onClick = {
                                menuHaptic()
                                onOpenModeEditor()
                            },
                            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                                contentColor = if (modeLocked) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.height(24.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = modeName ?: s.modeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    } // !isAgentMode（对话模式按钮）

                    Spacer(Modifier.weight(1f))

                    // 27 轮修正：宽屏（平板）时环形上下文统计放在搜索按钮左侧
                    if (wideScreen) {
                        val ringTrack = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        val ringPrimary = when {
                            contextFraction >= 0.95f -> androidx.compose.ui.graphics.Color(0xFFE57373)
                            contextFraction >= 0.80f -> androidx.compose.ui.graphics.Color(0xFFFFB300)
                            else -> MaterialTheme.colorScheme.primary
                        }
                        // 61 轮：触区扩到 36dp（环视觉 24dp 不变），环内加命中率数字
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .clickable {
                                    menuHaptic()
                                    onOpenContextPanel()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier.size(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    drawArc(
                                        color = ringTrack,
                                        startAngle = -90f,
                                        sweepAngle = 360f,
                                        useCenter = false,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
                                    )
                                    drawArc(
                                        color = ringPrimary,
                                        startAngle = -90f,
                                        sweepAngle = 360f * contextFraction,
                                        useCenter = false,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
                                    )
                                }
                                if (hitRatePercent != null) {
                                    Text(
                                        // 61 轮：不带百分号、字号加大（环内更醒目）
                                        text = hitRatePercent.toString(),
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                    }

                    if (isAgentMode) {
                        // ===== 37 轮：智能体模式右侧——工作区选择（按钮只显示工作区名，不重复前缀）=====
                        TextButton(
                            onClick = {
                                menuHaptic()
                                onOpenWorkspacePicker()
                            },
                            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.height(32.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = workspaceName.ifBlank { s.agentWorkspaceLabel },
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Spacer(Modifier.width(2.dp))
                    } else {
                        // ===== 对话模式功能栏（原样：搜索 / 思考 chip）=====
                        // 3. 联网搜索开关（仅 DeepSeek 支持时可用）
                        FilterChip(
                            selected = searchEnabled,
                            onClick = {
                                toggleHaptic()
                                onToggleSearch(!searchEnabled)
                            },
                            enabled = searchSupported,
                            modifier = Modifier,
                            label = { Text(s.searchShort, style = MaterialTheme.typography.labelSmall) },
                        )

                        Spacer(Modifier.width(2.dp))

                        // 4. 深度思考开关
                        FilterChip(
                            selected = thinkingEnabled,
                            onClick = {
                                toggleHaptic()
                                onToggleThinking(!thinkingEnabled)
                            },
                            enabled = thinkingSupported,
                            modifier = Modifier,
                            label = { Text(s.thinkingShort, style = MaterialTheme.typography.labelSmall) },
                        )

                        Spacer(Modifier.width(2.dp))
                    }

                    // 5. 上传按钮（沿用 📎 emoji，点击弹出菜单选图片/文件）
                    Box {
                        TextButton(
                            onClick = {
                                menuHaptic()
                                uploadMenuExpanded = true
                            },
                            modifier = Modifier.height(24.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            // 29 轮修正：加号图标（跟随配色预设主色），替代 📎 emoji
                            Text(
                                text = "+",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        DropdownMenu(
                            expanded = uploadMenuExpanded,
                            onDismissRequest = { uploadMenuExpanded = false },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = glassSurfaceColor(),
                            shadowElevation = if (LocalGlassLevel.current >= 1) 0.dp else 8.dp,
                        ) {
                            GlassPopupEffect()
                            DropdownMenuItem(
                                text = { Text(s.uploadImage) },
                                enabled = visionSupported,
                                onClick = {
                                    uploadMenuExpanded = false
                                    imagePicker.launch(
                                        androidx.activity.result.PickVisualMediaRequest(
                                            androidx.activity.result.contract.ActivityResultContracts
                                                .PickVisualMedia.ImageOnly,
                                        ),
                                    )
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(s.attachFile) },
                                onClick = {
                                    uploadMenuExpanded = false
                                    filePicker.launch(arrayOf("text/*", "application/json"))
                                },
                            )
                        }
                    }
                }
            }
        }
        readError?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp),
            )
        }
        if (visionHint) {
            LaunchedEffect(Unit) {
                android.widget.Toast.makeText(context, s.visionUnsupported, android.widget.Toast.LENGTH_SHORT).show()
                visionHint = false
            }
        }
    }
}

/** 29 轮：单条消息最多附带图片数。 */
private const val MAX_PENDING_IMAGES = 4

/** 34 轮：文件附件全文读入上限（100KB，超出截断并加省略标记）。 */
private const val MAX_ATTACHMENT_BYTES = 100_000

/**
 * 29 轮：选图压缩——最长边压到 1600px（inSampleSize 粗压 + 精确缩放），JPEG 80 转 base64。
 * 多图时请求体不再失控；配合请求侧统一的 image/jpeg data URI 也更准确。
 */
private fun compressImageToBase64(context: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // 注意：inJustDecodeBounds 的 decodeStream 恒返回 null——必须判流本身，否则永远走到 return null
        // （29 轮修正：「上传图片提示请求失败」的根因）
        val boundsInput = context.contentResolver.openInputStream(uri) ?: return null
        boundsInput.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use { input ->
            android.graphics.BitmapFactory.decodeStream(input, null, opts)
        } ?: return null
        val scaled = if (maxOf(bitmap.width, bitmap.height) > 1600) {
            val scale = 1600f / maxOf(bitmap.width, bitmap.height)
            android.graphics.Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            bitmap
        }
        val out = java.io.ByteArrayOutputStream()
        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
        android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }.getOrNull()

/** 把 base64 图片解码并展示为缩略图。 */
@Composable
private fun DecodedImage(base64: String, modifier: Modifier = Modifier) {
    val bitmap = remember(base64) {
        runCatching {
            val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}


/** 模型价格档位（按模型名精确匹配；未收录的模型不显示标签）。 */
private enum class PriceTier { CHEAP, MEDIUM, HIGH, VERY_HIGH }

private fun priceTierOf(model: String): PriceTier? {
    val m = model.trim().lowercase()
    return when (m) {
        "deepseek-flash", "glm-5.3-flash", "qwen-turbo" -> PriceTier.CHEAP
        "deepseek-v4-pro", "glm-5.3", "qwen-plus", "gpt-6-luna" -> PriceTier.MEDIUM
        "gpt-6.1-sol" -> PriceTier.HIGH
        "gpt-6-astra" -> PriceTier.VERY_HIGH
        else -> null
    }
}

/** 56 轮：思考强度档位值（null = 跟随默认；"off"/"low"/"medium"/"high"）→ 界面文案。 */
private fun effortLabelOf(effort: String?, s: com.bamboomosaic.llmchat.feature.chat.i18n.AppStrings): String =
    when (effort) {
        "off" -> s.effortOff
        "low" -> s.effortLow
        "medium" -> s.effortMedium
        "high" -> s.effortHigh
        else -> s.effortDefault
    }

/** 价格档位标签：带档位底色的小圆角文字（深浅主题用固定深底浅字保证对比度）。 */
@Composable
private fun PriceTierLabel(tier: PriceTier, s: com.bamboomosaic.llmchat.feature.chat.i18n.AppStrings) {
    val (bg, fg) = when (tier) {
        PriceTier.CHEAP -> Color(0xFF2E7D32) to Color.White
        PriceTier.MEDIUM -> Color(0xFFF9A825) to Color(0xFF1C1B1F)
        PriceTier.HIGH -> Color(0xFFEF6C00) to Color.White
        PriceTier.VERY_HIGH -> Color(0xFFC62828) to Color.White
    }
    val label = when (tier) {
        PriceTier.CHEAP -> s.priceCheap
        PriceTier.MEDIUM -> s.priceMedium
        PriceTier.HIGH -> s.priceHigh
        PriceTier.VERY_HIGH -> s.priceVeryHigh
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}
