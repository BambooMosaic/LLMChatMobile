package com.bamboomosaic.llmchat.feature.chat

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bamboomosaic.llmchat.core.domain.AgentStep
import com.bamboomosaic.llmchat.core.domain.ApiConfig
import com.bamboomosaic.llmchat.core.domain.ChatMessage
import com.bamboomosaic.llmchat.core.domain.MessageRole
import com.bamboomosaic.llmchat.core.domain.Providers
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val MessageSpacing = 12.dp
private val TurnSpacing = 24.dp
private const val BOTTOM_SCROLL_OFFSET = 100_000
private val MaxContentWidth = 720.dp
private val BubbleRadius = 8.dp
/** 44 轮：本进程是否已请求过 Android 13+ 通知权限（仅触发一次，用户拒绝也不影响后台保活）。 */
private var notifPermissionRequestedInProcess = false

/** 48 轮：导出建议文件名清洗——Windows/Android 非法文件名字符替换为下划线。 */
private fun String.sanitizedFileName(): String =
    replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "export" }

/** 55 轮：附件「使用外部打开」的拷贝上限（50MB，超出直接拒绝不拷贝）。 */
private const val EXTERNAL_OPEN_MAX_BYTES = 50L * 1024 * 1024

/** 55 轮：附件代码/文本预览的字符上限（超出截断并附提示行）。 */
private const val CODE_PREVIEW_MAX_CHARS = 100_000

/** 55 轮：图片类附件扩展名（命中走图片查看器，其余走代码/文本查看器）。 */
private val IMAGE_ATTACHMENT_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

/** 55 轮：按扩展名判定附件是否图片类（取 `/` 后最后一段的 `.` 后缀，小写比对）。 */
private fun isImageAttachmentPath(path: String): Boolean =
    path.substringAfterLast('/').substringAfterLast('.', "").lowercase() in IMAGE_ATTACHMENT_EXTENSIONS

/** 58 轮：网页类附件扩展名（命中时长按菜单显示「在浏览器中打开」，LoadHtml 试运行）。 */
private val WEB_ATTACHMENT_EXTENSIONS = setOf("html", "htm", "svg", "xhtml")

/** 58 轮：按扩展名判定附件是否网页类（口径同 [isImageAttachmentPath]）。 */
private fun isWebAttachmentPath(path: String): Boolean =
    path.substringAfterLast('/').substringAfterLast('.', "").lowercase() in WEB_ATTACHMENT_EXTENSIONS

/**
 * 55 轮：智能体附件「使用外部打开」——工作区文件拷贝到 cacheDir/shared/（目录先建，
 * 同名覆盖）后经 FileProvider（authorities = "<packageName>.fileprovider"，见
 * AndroidManifest 的 provider 声明与 res/xml/file_paths.xml 的 cache-path）取只读
 * content:// URI，按扩展名配 MIME（未知回退 application/octet-stream）后 ACTION_VIEW。
 * 文件 >50MB 拒绝拷贝；返回 null = 成功，否则返回错误文案（调用方 Toast 提示）。
 * 55 轮修复：length()/mkdirs()/copyTo() 属磁盘 IO，整体挂到 Dispatchers.IO
 * （调用点在 rememberCoroutineScope().launch 协程内，直接兼容 suspend）。
 */
private suspend fun openFileExternally(
    context: android.content.Context,
    workspaceFile: java.io.File,
    fileName: String,
    s: com.bamboomosaic.llmchat.feature.chat.i18n.AppStrings,
): String? = withContext(Dispatchers.IO) {
    try {
        if (workspaceFile.length() > EXTERNAL_OPEN_MAX_BYTES) return@withContext s.agentAttachmentTooLarge
        val sharedDir = java.io.File(context.cacheDir, "shared").apply { mkdirs() }
        val dst = java.io.File(sharedDir, fileName)
        workspaceFile.copyTo(dst, overwrite = true)
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            dst,
        )
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream"
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK,
            )
        context.startActivity(intent)
        null
    } catch (_: java.io.IOException) {
        s.agentAttachmentOpenFailed
    } catch (_: SecurityException) {
        s.agentAttachmentOpenFailed
    } catch (_: android.content.ActivityNotFoundException) {
        // 系统无应用能处理该类型（IOException/SecurityException 之外的真实失败面），同文案兜底
        s.agentAttachmentOpenFailed
    }
}

/**
 * 55 轮：附件图片采样解码——先 decodeBounds 量尺寸（不占像素内存），按最长边 ≤2048px
 * 以 2 的幂计算 inSampleSize 再正式解码，防大图直接解码 OOM；解码失败（含非图片文件）
 * 返回 null。
 */
private fun decodeSampledBitmap(file: java.io.File): android.graphics.Bitmap? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    var w = bounds.outWidth
    var h = bounds.outHeight
    while (w > 2048 || h > 2048) {
        w = w shr 1
        h = h shr 1
        sample = sample shl 1
    }
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    return android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel = hiltViewModel()) {
    val s = LocalAppStrings.current
    // 61 轮：顶栏导航类按钮（☰ 抽屉 / 流程图）统一轻滴答触感
    val menuHaptic = rememberTapHaptic(HapticKind.MENU)
    val messages by viewModel.messages.collectAsState()
    val error by viewModel.error.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val currentId by viewModel.currentConversationId.collectAsState()
    val currentTitle by viewModel.currentTitle.collectAsState()
    val sessionTotals by viewModel.sessionTotals.collectAsState()
    val globalTotals by viewModel.globalTotals.collectAsState()
    val dailyTokenStats by viewModel.dailyTokenStats.collectAsState()
    val hourlyTokenStats by viewModel.hourlyTokenStats.collectAsState()
    val tokenStatsDays by viewModel.tokenStatsDays.collectAsState()
    val archivedConversations by viewModel.archivedConversations.collectAsState()
    val apiConfigs by viewModel.apiConfigs.collectAsState()
    val currentConfig by viewModel.currentConfig.collectAsState()
    val isFirstLaunch by viewModel.isFirstLaunch.collectAsState()
    val isGenerating by viewModel.isGenerating.collectAsState()
    // 44 轮：正在后台运行 Agent 的会话 id 集合（侧边栏圆点指示 + Android 13+ 通知权限触发）
    val runningAgentIds by viewModel.runningAgentConversationIds.collectAsState()
    val pendingImages by viewModel.pendingImages.collectAsState()
    // 37 轮：智能体模式——会话绑定的工作区名（输入栏右下显示）+ 工作区选择弹窗
    val agentWorkspace by viewModel.agentWorkspaceName.collectAsState()
    val workspaceSelection by viewModel.workspaceSelection.collectAsState()
    val workspaceSummaries by viewModel.workspaceSummaries.collectAsState()
    var showWorkspacePicker by remember { mutableStateOf(false) }
    // 40 轮：智能体技能多选——超级菜单（模式弹窗内）数据源；技能选择弹窗已移除
    val skillSelection by viewModel.skillSelection.collectAsState()
    // 47 轮：智能体模式（当前会话生效 id）+ 用户自定义模式列表（模式弹窗选择器 / 设置页模式管理）
    val agentMode by viewModel.agentMode.collectAsState()
    val userAgentModes by viewModel.userAgentModes.collectAsState()
    // 56 轮修复：内置模式思考预设覆盖表（模式弹窗思考预设下拉当前值的数据源）
    val modePresetOverrides by viewModel.modeThinkingPresetOverrides.collectAsState()
    // 45 轮：智能体 ask_user 待回答提问（coordinator 挂起时写入；combine 保证仅当前会话显示）
    val pendingAgentQuestion by viewModel.pendingAgentQuestion.collectAsState()
    // 48 轮 BUG-1：发送 / 重新生成 / 编辑重发后的滚底信号（tick 递增触发一次强制滚底）
    val scrollToBottomTick by viewModel.scrollToBottomTick.collectAsState()
    // 53 轮：智能体运行状态栏（运行中 live 快照 → 会话内结束摘要 → 历史消息重建；null = 无可展示内容）
    val agentStatusBar by viewModel.agentStatusBar.collectAsState()
    // 58 轮：有头浏览器控制器状态（浏览器 chip 计数 + 全屏浮层渲染都由它驱动）
    val headedBrowserState by viewModel.headedBrowserState.collectAsState()
    // 54 轮：任务面板展开态——挂 chatBody 层，展开时列表区加「点击任意处关闭」的透明拦截层
    var planPanelExpanded by remember { mutableStateOf(false) }
    // 55 轮：文件变更面板展开态（chip② 点击展开）——与任务面板互斥（两处 clickable 里互相置 false）
    var filesPanelExpanded by remember { mutableStateOf(false) }
    // 55 轮修复：切会话重置面板展开态——两 var 是 remember 记忆态，跨会话残留会让新会话
    // 首帧带着旧会话的展开面板；key = 当前会话 id（ChatViewModel.currentConversationId）
    LaunchedEffect(currentId) {
        planPanelExpanded = false
        filesPanelExpanded = false
    }

    // 34 轮：rememberSaveable——旋转/折叠屏展开重建 Activity 时正在输入的文字不再丢失
    var input by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val currentConversation = conversations.firstOrNull { it.id == currentId }
    val effectiveModeId by viewModel.effectiveModeId.collectAsState()
    val effectiveUserPrompt by viewModel.effectiveUserPrompt.collectAsState()
    val screenContext = LocalContext.current
    val screenStrings = LocalAppStrings.current    // 新建对话模式弹窗：默认模式为「禁用」时先弹窗选择
    var showNewChatModeDialog by remember { mutableStateOf(false) }
    // 会话模式编辑弹窗（工具栏模式按钮）
    var showModeEditor by remember { mutableStateOf(false) }

    // 37 轮：工作区选择弹窗（智能体模式输入栏「工作区」按钮）
    if (showWorkspacePicker) {
        val workspaces = workspaceSelection.workspaces
        GlassAlertDialog(
            onDismissRequest = { showWorkspacePicker = false },
            title = { Text(s.agentWorkspacePickerTitle) },
            text = {
                Column {
                    if (workspaces.isEmpty()) {
                        Text(
                            text = s.agentWorkspaceNone,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    workspaces.forEach { ws ->
                        TextButton(
                            onClick = {
                                viewModel.selectWorkspace(ws)
                                showWorkspacePicker = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                        Text(
                            text = (if (ws == workspaceSelection.selected) "✓ " else "") + ws,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = { viewModel.createAndSelectWorkspace("") },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "+ " + s.agentWorkspaceNew,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showWorkspacePicker = false }) { Text(s.cancel) }
            },
        )
    }

    // 39 轮技能选择弹窗已移除（40 轮：导入/删除/多选全部并入模式弹窗的技能超级菜单）
    // 18 轮新增：灰色模式（锁定态）只读预览弹窗
    var showModePreview by remember { mutableStateOf(false) }
    // 截断轻提示
    LaunchedEffect(Unit) {
        viewModel.truncatedToast.collect {
            android.widget.Toast.makeText(
                screenContext, screenStrings.promptTruncated,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }
    // 长按编辑：VM 发出待编辑草稿 → 回填输入框
    val editDraft by viewModel.editDraft.collectAsState()
    LaunchedEffect(editDraft) {
        editDraft?.let {
            input = it
            viewModel.consumeEditDraft()
        }
    }
    // 28 轮：切会话 / 冷启动恢复该会话输入草稿
    val draftRestore by viewModel.draftRestore.collectAsState()
    LaunchedEffect(draftRestore) {
        draftRestore?.let {
            input = it
            viewModel.consumeDraftRestore()
        }
    }
    // 28 轮：网络重试状态横幅
    val retryState by viewModel.retryState.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    // 63 轮：本地模型管理页（抽屉入口；62 轮曾挂在设置弹窗 LOCAL_MODEL 二级页）
    var showLocalModelPage by remember { mutableStateOf(false) }
    var showTokenStats by remember { mutableStateOf(false) }
    var exportTarget by remember { mutableStateOf<String?>(null) }
    // 智能体「重新生成」防误触：点击后先弹确认，确认才真正执行
    var pendingAgentRegenerate by remember { mutableStateOf(false) }

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    // 55 轮：智能体附件查看器状态（文件卡片 → 应用内 Dialog；File 由 VM 把工作区相对
    // 路径解析而来）+ 三类操作入口（看图/看码/外部打开，解析失败统一 Toast）
    var attachmentImageFile by remember { mutableStateOf<java.io.File?>(null) }
    var attachmentCodeFile by remember { mutableStateOf<java.io.File?>(null) }
    fun showAttachmentImage(path: String) {
        scope.launch {
            val f = viewModel.resolveAgentAttachmentFile(path)
            if (f == null) {
                android.widget.Toast.makeText(screenContext, s.agentAttachmentNotFound, android.widget.Toast.LENGTH_SHORT).show()
            } else {
                attachmentImageFile = f
            }
        }
    }
    fun showAttachmentCode(path: String) {
        scope.launch {
            val f = viewModel.resolveAgentAttachmentFile(path)
            if (f == null) {
                android.widget.Toast.makeText(screenContext, s.agentAttachmentNotFound, android.widget.Toast.LENGTH_SHORT).show()
            } else {
                attachmentCodeFile = f
            }
        }
    }
    fun openAttachmentExternally(path: String) {
        scope.launch {
            val f = viewModel.resolveAgentAttachmentFile(path)
            val err = if (f == null) {
                s.agentAttachmentNotFound
            } else {
                openFileExternally(screenContext, f, path.substringAfterLast('/'), s)
            }
            if (err != null) {
                android.widget.Toast.makeText(screenContext, err, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    // 58 轮：附件「在浏览器中打开」（试运行）——VM 读工作区文件 LoadHtml 到有头浏览器
    // 并自动弹出浮层；失败 Toast（错误文案由 VM 按当前语言拼好返回）
    fun showAttachmentInBrowser(path: String) {
        scope.launch {
            val err = viewModel.openAttachmentInHeadedBrowser(path)
            if (err != null) {
                android.widget.Toast.makeText(screenContext, err, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 流式生成时跟随到底部；用户手动往上翻看历史时不打扰。
    // 切换/打开会话后的第一次渲染先强制滚到最新。
    val lastTextLength = messages.lastOrNull()?.text?.length ?: 0
    val reasoningLength = messages.lastOrNull()?.reasoning?.length ?: 0
    var autoScrolledOnce by remember(currentId) { mutableStateOf(false) }
    // 记录用户上滑脱离底部的状态：一旦离开底部，自动滚动彻底停用，
    // 直到用户重新滑回底部附近才恢复（修复长对话回看被拉回的抖动）。
    var userScrolledUp by remember(currentId) { mutableStateOf(false) }
    // 用户手势滚动监听（桌面端第 5 轮增强）：firstVisibleItemIndex 一旦减小（用户向上滚动
    // 回看，含触摸拖动与鼠标滚轮）立刻标记脱离底部——不再要求离底 2 项以上，"动一下就停"；
    // 流式跟随（程序滚动）只会让 index 增大，不会被误判。滑回底部附近解除锁定恢复跟随。
    LaunchedEffect(listState, messages.size) {
        var lastFirstIndex = listState.firstVisibleItemIndex
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { idx ->
                if (idx < lastFirstIndex) userScrolledUp = true
                if (idx >= messages.size) userScrolledUp = false
                lastFirstIndex = idx
            }
    }
    // 48 轮 BUG-1：发送 / 重新生成 / 编辑重发后强制滚到最新回合——从顶部/中部发送时
    // userScrolledUp 已锁死 nearBottom 跟随，必须显式解除并跳底（单帧直跳，同首次进会话口径）。
    // 智能体会话同样受益（发送后视口贴新回合），流式跟随逻辑不动。
    LaunchedEffect(scrollToBottomTick) {
        if (scrollToBottomTick > 0) {
            userScrolledUp = false
            autoScrolledOnce = true
            listState.scrollToItem(messages.size, BOTTOM_SCROLL_OFFSET)
        }
    }
    LaunchedEffect(messages.size, lastTextLength, reasoningLength) {
        if (messages.isEmpty()) return@LaunchedEffect
        // 用户手势滚动进行中：绝不强制滚动
        if (listState.isScrollInProgress) return@LaunchedEffect
        // 用户已上滑脱离底部：彻底停用自动滚动（流式增量也不跟随）
        if (userScrolledUp) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        // 锚点在 messages.size 位置，接近它即视为在底部
        val nearBottom = visible >= messages.size - 2
        if (!autoScrolledOnce) {
            // 首次进入会话：直接跳到最新（长历史动画过慢）。
            // 单条消息可能极长（思考 + 正文），高度需要时间测量。
            // 等待布局稳定后一次性滚动；期间若用户开始滑动则放弃。
            withFrameNanos { }
            withFrameNanos { }
            if (listState.isScrollInProgress) return@LaunchedEffect
            listState.scrollToItem(messages.size, BOTTOM_SCROLL_OFFSET)
            autoScrolledOnce = true
        } else if (nearBottom) {
            // 20 轮：流式跟随改为平滑动画——高频触发时新动画从当前位置继续滑向底部，观感顺滑
            listState.animateScrollToItem(messages.size, BOTTOM_SCROLL_OFFSET)
        }
    }

    // 27 轮：语音朗读状态 + 失败 toast（tick>0 时弹一次；优先展示具体原因如余额不足）
    val ttsState by viewModel.ttsState.collectAsState()
    val ttsErrorTick by viewModel.ttsErrorTick.collectAsState()
    val ttsErrorMessage by viewModel.ttsErrorMessage.collectAsState()
    LaunchedEffect(ttsErrorTick) {
        if (ttsErrorTick > 0) {
            val msg = ttsErrorMessage?.takeIf { it.isNotBlank() } ?: s.ttsFailed
            android.widget.Toast.makeText(screenContext, msg, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    // 29 轮：一键导出 / 导入——SAF 选文件后交给 ViewModel；备份结果 toast，导入成功弹重启确认
    val backupEvent by viewModel.backupEvent.collectAsState()
    LaunchedEffect(backupEvent) {
        backupEvent?.let {
            android.widget.Toast.makeText(screenContext, it, android.widget.Toast.LENGTH_LONG).show()
            viewModel.consumeBackupEvent()
        }
    }
    val importDone by viewModel.importDone.collectAsState()
    var showImportRestart by remember { mutableStateOf(false) }
    LaunchedEffect(importDone) {
        when (importDone) {
            true -> {
                showImportRestart = true
                viewModel.consumeImportDone()
            }
            false -> viewModel.consumeImportDone()
            null -> {}
        }
    }
    val exportBackupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(viewModel::exportAllData) }
    // 34 轮：会话导出走 SAF。35 轮修正：文件选择器是独立 Activity，选择期间 MainActivity
    // 可能被销毁重建（旋转 /「不保留活动」/低内存），remember 版状态丢失导致回调拿到 uri
    // 却静默不写不报错——改 rememberSaveable（Pair 非 Bundle 类型，存 "id\nformat" 单字符串）
    var pendingExportRaw by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    fun consumePendingExport(): Pair<String, String>? {
        val raw = pendingExportRaw
        pendingExportRaw = ""
        val idx = raw.indexOf('\n')
        return if (idx > 0) raw.substring(0, idx) to raw.substring(idx + 1) else null
    }
    val exportConvTextLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        val p = consumePendingExport()
        if (uri != null && p != null) viewModel.exportConversationTo(uri, p.first, p.second)
    }
    val exportConvJsonLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val p = consumePendingExport()
        if (uri != null && p != null) viewModel.exportConversationTo(uri, p.first, p.second)
    }
    // 32 轮：导出崩溃日志（闪退堆栈，配合发布归档的 mapping.txt 可还原混淆堆栈）
    val exportCrashLogsLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri -> uri?.let(viewModel::exportCrashLogs) }
    // 40 轮：导出当前工作区（整目录 zip，SAF CreateDocument）
    val exportWorkspaceLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> uri?.let(viewModel::exportWorkspace) }
    // 45 轮：按工作区名导出 / 导入工作区 zip（rememberSaveable 防 SAF 选择期间 Activity 重建丢状态）
    var pendingExportWorkspaceName by rememberSaveable { mutableStateOf<String?>(null) }
    val exportNamedWorkspaceLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        val name = pendingExportWorkspaceName
        pendingExportWorkspaceName = null
        if (uri != null && name != null) viewModel.exportNamedWorkspace(name, uri)
    }
    val importWorkspaceLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importWorkspaceZip(uri, null)
    }
    // 48 轮：导出技能 SKILL.md / 自定义模式 JSON（SAF CreateDocument；rememberSaveable 防 SAF
    // 选择期间 Activity 重建丢状态，模式同 pendingExportWorkspaceName）
    var pendingExportSkillId by rememberSaveable { mutableStateOf<String?>(null) }
    val exportSkillLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/markdown"),
    ) { uri ->
        val id = pendingExportSkillId
        pendingExportSkillId = null
        if (uri != null && id != null) viewModel.exportSkillTo(id, uri)
    }
    var pendingExportModeId by rememberSaveable { mutableStateOf<String?>(null) }
    val exportModeLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val id = pendingExportModeId
        pendingExportModeId = null
        if (uri != null && id != null) viewModel.exportModeTo(id, uri)
    }
    val importBackupLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(viewModel::importAllData) }
    // 62 轮：本地 GGUF 模型导入（SAF OpenDocument；扩展名校验/复制/注册在 LocalModelStore）
    val importLocalModelLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(viewModel::importLocalModel) }
    // 44 轮：Android 13+ 后台 Agent 通知权限轻量请求器（本进程仅请求一次，拒绝不影响前台服务保活）
    val notifPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) {}
    LaunchedEffect(runningAgentIds.isNotEmpty()) {
        if (runningAgentIds.isNotEmpty() &&
            !notifPermissionRequestedInProcess &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                screenContext,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionRequestedInProcess = true
                notifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // ===== 40 轮：工作区存储位置设置 =====
    val workspaceLocation by viewModel.workspaceLocation.collectAsState()

    // ===== 62 轮：本地 LLM 状态 =====
    val localModels by viewModel.localModels.collectAsState()
    val localEngineState by viewModel.localEngineState.collectAsState()
    val localLoadedModelId by viewModel.localLoadedModelId.collectAsState()
    val localImportState by viewModel.localImportState.collectAsState()
    // 设备状态快照随注册表/选中模型变化重建（StatFs/ActivityManager/getprop 读数不能每帧跑）
    val localDeviceStatus = remember(localModels, settings.localLlmModelId) {
        viewModel.localDeviceStatusSnapshot(localModels, settings.localLlmModelId)
    }
    // public 档授权状态：从系统授权页返回（ON_RESUME）时刷新，设置弹窗据此显隐「未授权」入口
    var publicStorageGranted by remember { mutableStateOf(viewModel.publicStorageGranted()) }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                publicStorageGranted = viewModel.publicStorageGranted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    /** 拉起系统「所有文件访问」授权页（public 档未授权点按时）；部分 ROM 可能无此页面，失败静默。 */
    fun requestPublicStorageAccess() {
        android.widget.Toast.makeText(screenContext, s.workspacePublicPermNeeded, android.widget.Toast.LENGTH_LONG).show()
        runCatching {
            screenContext.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:" + screenContext.packageName),
                ),
            )
        }
    }

    // ===== 45 轮：执行环境（SSH 主机管理 + Termux 开通测试）=====
    val sshHosts by viewModel.sshHosts.collectAsState()
    val execEnvTestResult by viewModel.execEnvTestResult.collectAsState()
    val termuxInstalled = remember {
        runCatching { screenContext.packageManager.getPackageInfo("com.termux", 0) }.isSuccess
    }

    // 27 轮：会话流程图面板
    var showFlowPanel by remember { mutableStateOf(false) }

    // 21 轮：上下文占用（环形按钮 + 统计面板）
    val contextUsage by viewModel.contextUsage.collectAsState()
    var showContextPanel by remember { mutableStateOf(false) }
    var showCompressConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(messages.size, currentId) { viewModel.refreshContextUsage() }

    // 25 轮：玻璃档位（抽屉 scrim 用）
    val glassLevel = settings.glassLevel

    // 25 轮：已有消息的会话集合（编辑提示词入口显隐）
    val hasMessagesIds by viewModel.conversationsWithMessages.collectAsState()

    // 23 轮：会话内搜索（入口：侧边栏会话长按菜单）——过滤当前会话消息并高亮关键词
    var chatSearchActive by remember { mutableStateOf(false) }
    var chatSearchQuery by remember { mutableStateOf("") }

    // 20 轮：平板/横屏（宽屏）侧边栏常驻展开，与聊天内容并排；手机保持抽屉交互
    val wideScreen = LocalConfiguration.current.screenWidthDp >= 600
    val closeDrawer: () -> Unit = { scope.launch { drawerState.close() } }
    val drawerContent: @Composable (Boolean) -> Unit = { permanent ->
        ConversationDrawer(
            conversations = conversations,
            currentId = currentId,
            permanent = permanent,
            onNewConversation = {
                closeDrawer()
                if (settings.defaultModeId == "off") {
                    // 禁用：弹模式选择弹窗
                    showNewChatModeDialog = true
                } else {
                    viewModel.newConversation()
                }
            },
            onSelect = { id ->
                viewModel.selectConversation(id)
                closeDrawer()
            },
            onRename = { id, title -> viewModel.renameConversation(id, title) },
            onArchive = { id -> viewModel.archiveConversation(id) },
            onEditPrompt = { id ->
                viewModel.selectConversation(id)
                closeDrawer()
                showModeEditor = true
            },
            onExport = { id ->
                exportTarget = id
                closeDrawer()
            },
            onTogglePinned = viewModel::togglePinned,
            hasMessagesIds = hasMessagesIds,
            runningAgentIds = runningAgentIds,
            // 23 轮：会话内搜索——切到目标会话并唤起搜索栏
            onSearch = { id ->
                viewModel.selectConversation(id)
                chatSearchActive = true
                chatSearchQuery = ""
                closeDrawer()
            },
            onOpenTokenStats = {
                closeDrawer()
                showTokenStats = true
            },
            onOpenSettings = {
                closeDrawer()
                showSettings = true
            },
            // 63 轮：本地模型管理页（Dialog 在抽屉上层；返回先关 Dialog 再见抽屉）
            localModelEntryVisible = viewModel.localEngineSupported,
            onOpenLocalModel = { showLocalModelPage = true },
        )
    }
    val chatBody: @Composable (Boolean) -> Unit = { permanentDrawer ->
        // 57 轮：思考强度子菜单回归 ChatInputBar（与模型菜单共用模型按钮锚点，右侧偏移），
        // 不再需要本层的坐标状态与独立 Popup（56 轮两版方案的锚点飞出问题随之消失）
        // 必须自己绘制背景：否则内容区透明会露出窗口背景（浅色主题下是白色）
        // imePadding：Android 15 强制 edge-to-edge 后窗口不再 resize，不加会被键盘挡住输入栏/发送按钮
        // 21 轮：支持自定义背景图（缩放居中 + 可读性遮罩），未设置时用默认纯色
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .imePadding(),
        ) {
            // 31 轮：预设流光背景（渐变代码绘制）优先于自定义图片；两者之上统一叠主题色遮罩保证文字可读
            val presetBrush = PresetBackgrounds.brushOf(settings.backgroundPreset)
            if (presetBrush != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(presetBrush),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f)),
                )
            } else if (settings.backgroundImageUri.isNotBlank()) {
                // 34 轮：按屏幕尺寸降采样 + IO 线程解码——原先组合期主线程 decodeFile 全尺寸
                // 解码（一张 48MP 照片 ≈ 200MB Bitmap）→ OOM 闪退 + 数秒冻结
                val metrics = screenContext.resources.displayMetrics
                val bgBitmap = produceState<android.graphics.Bitmap?>(
                    null,
                    settings.backgroundImageUri,
                ) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching {
                            decodeDownsampledBitmap(
                                settings.backgroundImageUri,
                                metrics.widthPixels,
                                metrics.heightPixels,
                            )
                        }.getOrNull()
                    }
                }.value
                if (bgBitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = bgBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f)),
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxSize(),
            ) {
            TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                navigationIcon = {
                    if (!permanentDrawer) {
                        TextButton(onClick = {
                            menuHaptic()
                            scope.launch { drawerState.open() }
                        }) {
                            Text(
                                "☰",
                                // 34 轮：TalkBack 读"会话列表"而非符号名
                                modifier = Modifier.semantics { contentDescription = s.cdConversationList },
                            )
                        }
                    } else {
                        Spacer(Modifier.width(8.dp))
                    }
                },
                title = {
                    Text(
                        text = currentTitle.ifBlank { s.appName },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    // 27 轮修正：顶部只留流程图入口（环形统计移到输入栏发送键左侧，Token 文本删除——点环形即可看）
                    // 图标 = 对齐的 T 形分叉树（参考用户手绘形式重画，居中对称）
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .padding(6.dp)
                            .clickable {
                                menuHaptic()
                                showFlowPanel = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val fork = MaterialTheme.colorScheme.onSurfaceVariant
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val stroke = 1.5.dp.toPx()
                            val boxW = w * 0.26f
                            val boxH = h * 0.24f
                            val r = CornerRadius(2.5.dp.toPx())
                            val lineStyle = Stroke(width = stroke)

                            // 顶部节点：居中
                            val topX = (w - boxW) / 2f
                            val topY = h * 0.08f
                            drawRoundRect(fork, Offset(topX, topY), Size(boxW, boxH), r, style = lineStyle)
                            val topCX = w / 2f
                            val topBottom = topY + boxH

                            // 两个子节点：左右对称
                            val botY = h * 0.66f
                            val leftCX = w * 0.25f
                            val rightCX = w * 0.75f
                            val midY = (topBottom + botY) / 2f

                            // 连线：顶节点底 → 竖到 midY → 横到两端 → 竖到子节点顶（正交 T 形）
                            drawLine(fork, Offset(topCX, topBottom), Offset(topCX, midY), strokeWidth = stroke)
                            drawLine(fork, Offset(leftCX, midY), Offset(rightCX, midY), strokeWidth = stroke)
                            drawLine(fork, Offset(leftCX, midY), Offset(leftCX, botY), strokeWidth = stroke)
                            drawLine(fork, Offset(rightCX, midY), Offset(rightCX, botY), strokeWidth = stroke)

                            drawRoundRect(fork, Offset(leftCX - boxW / 2, botY), Size(boxW, boxH), r, style = lineStyle)
                            drawRoundRect(fork, Offset(rightCX - boxW / 2, botY), Size(boxW, boxH), r, style = lineStyle)
                        }
                    }
                },
            )
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            // 23 轮：会话内搜索栏（侧边栏长按会话唤起）——实时过滤 + 关键词高亮
            if (chatSearchActive) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    androidx.compose.material3.OutlinedTextField(
                        value = chatSearchQuery,
                        onValueChange = { chatSearchQuery = it },
                        placeholder = { Text(s.searchHint, style = MaterialTheme.typography.bodyMedium) },
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        chatSearchActive = false
                        chatSearchQuery = ""
                    }) {
                        Text(
                            "×",
                            style = MaterialTheme.typography.titleLarge,
                            // 34 轮：TalkBack 读"关闭搜索"而非符号名
                            modifier = Modifier.semantics { contentDescription = s.cdCloseSearch },
                        )
                    }
                }
            }
            // 搜索模式：过滤当前会话消息（不跨会话）；正常模式：全部消息
            val displayMessages = if (chatSearchActive && chatSearchQuery.isNotBlank()) {
                messages.filter { it.text.contains(chatSearchQuery, ignoreCase = true) }
            } else {
                messages
            }

            // 53 轮：消息列表包进 Box——运行状态栏作为悬浮层浮在列表底部（不占布局流，
            // 消息从 chips 底下滚过），避免出现「压缩列表 → 半行字被裁」的观感
            // 56 轮修复：实测本 Box 窗口位置/高度——思考强度子菜单 Popup 锚在本 Box，
            // offset 由思考强度项的窗口坐标换算（减 Box 窗口位置），y 防溢出按 Box 高度钳制
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (chatSearchActive && chatSearchQuery.isNotBlank() && displayMessages.isEmpty()) {
                    item(key = "search-empty") {
                        Text(
                            text = s.searchEmpty,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }
                itemsIndexed(
                    displayMessages,
                    key = { itemIndex, msg ->
                        // 稳定 key：已持久化用 dbId+version；流式中的消息（dbId=0）在列表尾部，用 role+序号区分
                        // 搜索过滤模式下前缀区分，避免与正常模式的同 key 冲突
                        val base = if (msg.dbId > 0) "m-${msg.dbId}-v${msg.version}" else "live-$itemIndex-${msg.role}"
                        if (chatSearchActive && chatSearchQuery.isNotBlank()) "search-$base" else base
                    },
                ) { index, msg ->
                    if (chatSearchActive && chatSearchQuery.isNotBlank()) {
                        // 搜索结果：轻量纯文本渲染 + 关键词高亮（不做 Markdown 解析）
                        Spacer(Modifier.height(MessageSpacing))
                        SearchMessageItem(text = msg.text, query = chatSearchQuery, role = msg.role)
                    } else {
                    val isNewTurn = msg.role == MessageRole.USER && index > 0
                    Spacer(Modifier.height(if (isNewTurn) TurnSpacing else if (index > 0) MessageSpacing else 0.dp))
                    MessageBubble(
                        message = msg,
                        onToggleReasoning = { viewModel.toggleReasoning(index) },
                        // 最后一条助手消息且非流式中：显示「重新生成」
                        showRegenerate = msg.role == MessageRole.ASSISTANT &&
                            !msg.isStreaming &&
                            index == messages.lastIndex &&
                            messages.lastOrNull()?.role == MessageRole.ASSISTANT,
                        // 智能体会话：重新生成需先确认（整个任务会从头重跑）；普通对话保持直接执行
                        onRegenerate = {
                            if (effectiveModeId == com.bamboomosaic.llmchat.core.domain.ModeConfig.AGENT) {
                                pendingAgentRegenerate = true
                            } else {
                                viewModel.regenerateLast()
                            }
                        },
                        onCopy = { viewModel.copyMessage(index) },
                        // 31 轮：引用——完整内容不截断，多行逐行加引用前缀，可叠加
                        onQuote = {
                            val quoteBlock = buildString {
                                append("\n> \n> ")
                                append(s.quote)
                                append(":\n> 【")
                                append(msg.text.replace("\n", "\n> "))
                                append("】\n")
                            }
                            input = if (input.isBlank()) quoteBlock.trimStart('\n') else input + quoteBlock
                        },
                        onEdit = if (msg.role == MessageRole.USER && !msg.isStreaming) {
                            { viewModel.startEditMessage(index) }
                        } else {
                            null
                        },
                        onSwitchVersion = { delta -> viewModel.switchVersion(index, delta) },
                        // 27 轮：朗读按钮（设置开启 + TTS 引擎就绪 + 完成文本的助手消息）
                        // 34 轮：按当前 TTS 供应商判断（DeepSeek/千问/智谱），不再写死 DeepSeek
                        showTts = settings.ttsEnabled &&
                            msg.role == MessageRole.ASSISTANT &&
                            !msg.isStreaming &&
                            msg.text.isNotBlank() &&
                            viewModel.ttsEngineReady(),
                        ttsBusy = when (val ts = ttsState) {
                            is ChatViewModel.TtsState.Loading -> if (ts.messageId == msg.dbId) 1 else 0
                            is ChatViewModel.TtsState.Playing -> if (ts.messageId == msg.dbId) 2 else 0
                            else -> 0
                        },
                        onToggleTts = { viewModel.toggleTts(msg.dbId, msg.text) },
                        // 55 轮：附件卡片操作（工作区相对路径 → 解析 File 后分发；仅智能体消息渲染）
                        onViewAttachmentImage = { showAttachmentImage(it) },
                        onViewAttachmentCode = { showAttachmentCode(it) },
                        onOpenAttachmentExternally = { openAttachmentExternally(it) },
                        // 58 轮：网页类附件在有头浏览器试运行
                        onOpenAttachmentInBrowser = { showAttachmentInBrowser(it) },
                        // 56 轮：图片内联直出的文件解析
                        resolveAttachmentFile = { viewModel.resolveAgentAttachmentFile(it) },
                    )
                    }
                }
                // 底部锚点：scrollToItem 只能把某项"顶部"对齐视口，而单条消息可能很长
                // （思考内容 + 正文），所以额外放一个空项作为真正的末尾参照。
                    item(key = "bottom-anchor") {
                        // 53 轮：状态栏悬浮时给列表底部留出 chips 高度，最新消息不被浮层遮住；
                        // 55 轮：任一面板（任务/文件）展开时同样保留（面板叠在 chips 上方，
                        // chips 可见性条件在面板收起时依旧成立——并集防条件切换抖动）
                        // 58 轮：浏览器 chip 只由会话活跃度驱动（无 agentStatusBar 也能出现），并入并集
                        Spacer(
                            Modifier.height(
                                if (effectiveModeId == com.bamboomosaic.llmchat.core.domain.ModeConfig.AGENT &&
                                    (agentStatusBar?.hasVisibleChip == true || planPanelExpanded || filesPanelExpanded ||
                                        headedBrowserState.sessionActive)
                                ) 52.dp else 1.dp
                            ),
                        )
                    }
            }

            // 54 轮：面板展开时给列表区加透明拦截层——点击任意处关闭展开的面板（55 轮起含
            // 文件面板；拦截层在 LazyColumn 之上、面板之下；面板/chips 自身的点击不被拦截）
            // 56 轮修复：拦截层点击顺手收起思考强度子菜单（任务面板与 effort 面板同开时，
            // 面板外点击一并归位，不留悬空子菜单）
            if ((planPanelExpanded || filesPanelExpanded) && agentStatusBar?.hasVisibleChip == true) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures {
                                planPanelExpanded = false
                                filesPanelExpanded = false
                            }
                        },
                )
            }

            // 53 轮：状态栏悬浮层——底部居中三枚独立悬浮小窗，浮在消息列表上层
            // （文字从 chips 底下滚过；不占布局流、不压缩列表、不产生半行裁切）。
            // 显式全限定顶层函数：Box 内会被外层 ColumnScope 的同名扩展遮蔽导致解析错误
            // 58 轮：新增第④枚浏览器 chip（由有头浏览器会话驱动，与 agentStatusBar 独立计数）——
            // 可见性条件并集放宽，agentStatusBar 为 null/无 chip 时浏览器 chip 独立浮现
            androidx.compose.animation.AnimatedVisibility(
                visible = effectiveModeId == com.bamboomosaic.llmchat.core.domain.ModeConfig.AGENT &&
                    (agentStatusBar?.hasVisibleChip == true || headedBrowserState.sessionActive),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                if (agentStatusBar?.hasVisibleChip == true || headedBrowserState.sessionActive) {
                    AgentStatusBarChips(
                        // 58 轮：仅浏览器会话活跃时给 IDLE 全零兜底 data（chip①②③按各自条件隐藏）
                        data = agentStatusBar ?: AgentStatusBarData(
                            dot = StatusBarDot.IDLE,
                            planDone = 0,
                            planTotal = 0,
                            filesChanged = 0,
                            linesAdded = 0,
                            linesRemoved = 0,
                            waitingAnswer = false,
                        ),
                        planExpanded = planPanelExpanded,
                        filesExpanded = filesPanelExpanded,
                        onPlanExpandedChange = { planPanelExpanded = it },
                        onFilesExpandedChange = { filesPanelExpanded = it },
                        browsersActive = if (headedBrowserState.sessionActive) 1 else 0,
                        onBrowserChipClick = { viewModel.showHeadedBrowser() },
                    )
                }
            }

            // 56 轮修复：思考强度独立右弹子菜单——模型菜单保持不动，点「思考强度」项收起模型菜单
            }

            // 28 轮：网络 / 429 自动重试状态横幅
            retryState?.let { rs ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = s.netRetryBanner(rs.attempt, rs.max),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            if (error != null) {
                val err = error!! // 委托属性不能 smart cast，显式断言（17 轮已知坑）
                val guide = when (err.kind) {
                    com.bamboomosaic.llmchat.core.domain.ApiError.Kind.AUTH -> s.errGuideAuth
                    com.bamboomosaic.llmchat.core.domain.ApiError.Kind.INSUFFICIENT_BALANCE -> s.errGuideBalance
                    com.bamboomosaic.llmchat.core.domain.ApiError.Kind.RATE_LIMIT -> s.errGuideRateLimit
                    com.bamboomosaic.llmchat.core.domain.ApiError.Kind.TIMEOUT -> s.errGuideTimeout
                    com.bamboomosaic.llmchat.core.domain.ApiError.Kind.NETWORK -> s.errGuideNetwork
                    com.bamboomosaic.llmchat.core.domain.ApiError.Kind.UNKNOWN -> s.errGuideUnknown
                }
                // 51 轮：err.raw 已自带「请求失败」前缀时不再重复拼接（忽略大小写；
                // 全/半角冒号变体均以前缀开头，startsWith 已覆盖；raw 可空，orEmpty 兜底）
                val rawBody = err.raw.orEmpty()
                val bannerBody = if (rawBody.startsWith(s.requestFailed, ignoreCase = true)) {
                    rawBody
                } else {
                    "${s.requestFailed}：$rawBody"
                }
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        // 17 轮：错误码 + 对应解决指引（同一气泡内换行追加）
                        text = "$bannerBody\n$guide",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // 45 轮：智能体 ask_user 提问卡片——独立浮层贴在输入栏上方（不动消息列表结构）；
            // 选项即点即答 + 自由输入兜底；回答后卡片保留片刻，等 coordinator 清除 pendingQuestion 后随 AnimatedVisibility 自然消失
            var answeredQuestionId by remember { mutableStateOf(0L) }
            // 50 轮：主输入栏实测高度（px）——Column 中非 weight 子项按顺序测量，提问卡先于输入栏，
            // 不预留输入栏高度时卡片会把输入栏挤没/把自身输入行顶到键盘后（真机复现实锤）
            var askInputBarHeightPx by remember { mutableStateOf(0) }
            AnimatedVisibility(visible = pendingAgentQuestion != null) {
                pendingAgentQuestion?.let { question ->
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        // 卡片高度上限 = 当前剩余高度 − 主输入栏实测高度 − 上下 padding 余量；
                        // 键盘弹起后剩余高度收缩，超出上限的内容改由卡片内部滚动（见 AgentAskCard），
                        // 输入框/提交按钮始终不被键盘遮挡、主输入栏不再被挤没
                        val askCardMaxHeight = (
                            maxHeight -
                                with(LocalDensity.current) { askInputBarHeightPx.toDp() } -
                                8.dp
                            ).coerceAtLeast(72.dp)
                        AgentAskCard(
                            question = question,
                            answered = answeredQuestionId == question.questionId,
                            modifier = Modifier.heightIn(max = askCardMaxHeight),
                            onAnswer = { answer ->
                                answeredQuestionId = question.questionId
                                viewModel.answerAgentQuestion(question.questionId, answer)
                            },
                        )
                    }
                }
            }

            // 53 轮状态栏已迁至消息列表悬浮层（见上方 LazyColumn 外层 Box），不再占布局流

            // 模型切换 + 深度思考已整合进输入栏底栏
            // 50 轮：实测输入栏整体高度（含内边距）供提问卡高度上限扣除
            Box(modifier = Modifier.onSizeChanged { askInputBarHeightPx = it.height }) {
            ChatInputBar(
                input = input,
                onInputChange = {
                    input = it
                    viewModel.updateDraft(it)
                },
                thinkingEnabled = settings.thinkingEnabled,
                thinkingSupported = currentConfig?.supportReasoning ?: false,
                onToggleThinking = viewModel::setThinkingEnabled,
                searchEnabled = settings.searchEnabled,
                // 19 轮：搜索对所有模型开放（非 DeepSeek 模型经 DeepSeek-Flash 代理）
                searchSupported = true,
                onToggleSearch = viewModel::setSearchEnabled,
                // 37 轮：智能体模式独立布局（对话模式无任何智能体控件）
                isAgentMode = effectiveModeId == com.bamboomosaic.llmchat.core.domain.ModeConfig.AGENT,
                workspaceName = agentWorkspace,
                onOpenWorkspacePicker = { showWorkspacePicker = true },
                // 64 轮：本地模型选中时触发按钮直接显示模型名（63 轮曾加「本地 · 」前缀，用户要求去掉）
                currentModel = if (settings.localLlmEnabled && settings.localLlmModelId.isNotBlank()) {
                    localModels.firstOrNull { it.id == settings.localLlmModelId }?.displayName ?: "模型"
                } else {
                    currentConfig?.model?.ifBlank { currentConfig?.name } ?: "—"
                },
                currentConfigId = currentConfig?.id ?: 0,
                modelConfigs = apiConfigs,
                onSelectModel = viewModel::selectConfig,
                // 63 轮：模型菜单本地分区
                localModels = localModels,
                localActiveModelId = if (settings.localLlmEnabled) settings.localLlmModelId else "",
                localLoadedModelId = localLoadedModelId,
                onSelectLocalModel = viewModel::selectLocalModelFromMenu,
                onOpenApiSettings = { showSettings = true },
                // 56 轮：思考强度（API 级设置）——模型菜单子菜单选择并写回当前配置
                thinkingEffort = currentConfig?.thinkingEffort,
                onSelectThinkingEffort = viewModel::setConfigThinkingEffort,
                // 正式会话读库；临时会话读内存草稿
                modeName = com.bamboomosaic.llmchat.core.domain.ChatModes.find(
                    effectiveModeId, settings.language,
                ).localized(settings.language).modeName,
                modeLocked = messages.any { it.role == MessageRole.ASSISTANT && it.dbId > 0 },
                // 18 轮：未锁定打开模式编辑弹窗；锁定（灰色模式）改为只读预览弹窗
                // 41 轮：智能体模式下该入口直接开模式编辑器（智能体标签）——
                // 智能体会话的技能/工作区是运行时可调项，锁定只锁「换成其他模式」
                onOpenModeEditor = {
                    val locked = messages.any { m -> m.role == MessageRole.ASSISTANT && m.dbId > 0 }
                    if (locked && effectiveModeId != com.bamboomosaic.llmchat.core.domain.ModeConfig.AGENT) {
                        showModePreview = true
                    } else {
                        showModeEditor = true
                    }
                },
                contextFraction = contextUsage.fraction,
                // 61 轮：环内命中率小字（当前会话 cacheHit/prompt，无数据不显示）
                hitRatePercent = sessionTotals.promptTokens.takeIf { it > 0 }?.let {
                    ((sessionTotals.cacheHitTokens * 100) / it).toInt().coerceIn(0, 100)
                },
            onOpenContextPanel = {
                viewModel.refreshContextUsage()
                showContextPanel = true
            },
            wideScreen = wideScreen,
            isGenerating = isGenerating,
                visionSupported = Providers.supportsVision(currentConfig?.model ?: ""),
                pendingImages = pendingImages,
                onImagesChange = viewModel::setPendingImages,
                onStop = viewModel::stopGeneration,
                onSend = {
                    // 34 轮：仅在消息被受理时清空——门禁拒绝（终极档限制）不再吞掉已输入文本
                    if (viewModel.sendUserMessage(input)) input = ""
                },
            )
            }
        }
    }
    }

    if (wideScreen) {
        // 20 轮：宽屏侧边栏常驻，聊天内容在右侧
        Row(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.width(300.dp)) { drawerContent(true) }
            Box(modifier = Modifier.weight(1f)) { chatBody(true) }
        }
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = { drawerContent(false) },
            // 25 轮：玻璃模式去掉打开抽屉时的黑色遮罩（视觉"阴影"的来源）
            scrimColor = if (glassLevel >= 1) androidx.compose.ui.graphics.Color.Transparent
            else androidx.compose.material3.DrawerDefaults.scrimColor,
        ) {
            Box(modifier = Modifier.fillMaxSize()) { chatBody(false) }
        }
    }

    if (showSettings) {
        SettingsDialog(
            settings = settings,
            archivedConversations = archivedConversations,
            apiConfigs = apiConfigs,
            onSaveConfig = viewModel::saveConfig,
            onValidateConfig = viewModel::validateConfigRaw,
            onDeleteConfig = viewModel::deleteConfig,
            onSetDefaultConfig = viewModel::setDefaultConfig,
            onSetProvider = viewModel::setProvider,
            onSetBaseUrl = viewModel::setBaseUrl,
            onSetApiKey = viewModel::setApiKey,
            onSetModel = viewModel::setModel,
            onSetDefaultModeId = viewModel::setDefaultModeId,
            onSetContextInjectionEnabled = viewModel::setContextInjectionEnabled,
            onSetTokenSavingLevel = viewModel::setTokenSavingLevel,
            onSetSearchEnabled = viewModel::setSearchEnabled,
            onSetUserNickname = viewModel::setUserNickname,
            // 37 轮：Agent 试点设置
            onSetAgentEnabled = viewModel::setAgentEnabled,
            onSetAgentMaxIterations = viewModel::setAgentMaxIterations,
            // 58 轮：有头浏览器开关（agent 的 browser_read 路由到可见 WebView 实时执行）
            onSetHeadedBrowserEnabled = viewModel::setHeadedBrowserEnabled,
            // 61 轮：有头浏览器自动弹出开关
            onSetHeadedBrowserAutoShow = viewModel::setHeadedBrowserAutoShow,
            // 60 轮：按钮点击震动反馈开关
            onSetHapticFeedbackEnabled = viewModel::setHapticFeedbackEnabled,
            // 40 轮：工作区存储位置
            workspaceLocation = workspaceLocation,
            publicStorageGranted = publicStorageGranted,
            onSetWorkspaceLocationAndMigrate = viewModel::setWorkspaceLocationAndMigrate,
            onExportWorkspace = { exportWorkspaceLauncher.launch("workspace.zip") },
            onRequestPublicStorage = { requestPublicStorageAccess() },
            // 45 轮：工作区管理三级页
            workspaceSummaries = workspaceSummaries,
            currentWorkspaceName = agentWorkspace,
            onRefreshWorkspaces = viewModel::refreshWorkspaceSummaries,
            onLoadWorkspaceFiles = viewModel::listWorkspaceFiles,
            onReadWorkspaceFilePreview = viewModel::readWorkspaceFilePreview,
            onCloneWorkspace = viewModel::cloneWorkspace,
            onDeleteWorkspace = viewModel::deleteWorkspace,
            onExportNamedWorkspace = { wsName ->
                pendingExportWorkspaceName = wsName
                exportNamedWorkspaceLauncher.launch("$wsName.zip")
            },
            onImportWorkspace = {
                importWorkspaceLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            },
            // 47 轮：智能体设置页——用户自定义模式管理
            userAgentModes = userAgentModes,
            onDeleteUserAgentMode = viewModel::deleteUserAgentMode,
            // 48 轮：技能管理 / 模式管理三级页（导出走 SAF launcher，删除直调 VM）
            // 49 轮：管理页只管自建/导入技能（导出/删除）——内置条目不入此列表（deletable=false）
            skillManageEntries = skillSelection.all.filter { it.deletable },
            onExportSkill = { id ->
                pendingExportSkillId = id
                // 48 轮 BUG-5：建议文件名用技能 label（裸 id 带 import_ 前缀无辨识度）；
                // 找不到回退 id 并剥掉 import_ 前缀
                val label = skillSelection.all.firstOrNull { it.id == id }?.label
                    ?: id.removePrefix("import_")
                exportSkillLauncher.launch("${label.sanitizedFileName()}.md")
            },
            onDeleteSkill = viewModel::deleteImportedSkill,
            onExportMode = { id ->
                pendingExportModeId = id
                // 48 轮 BUG-2：建议文件名用模式名（裸 UUID 无辨识度）；找不到回退 id
                val name = userAgentModes.firstOrNull { it.id == id }?.name ?: id
                exportModeLauncher.launch("${name.sanitizedFileName()}.json")
            },
            // 45 轮：执行环境（Termux 开通 + SSH 主机管理）
            termuxInstalled = termuxInstalled,
            sshHosts = sshHosts,
            execEnvTestResult = execEnvTestResult,
            onSaveSshHost = viewModel::saveSshHost,
            onDeleteSshHost = viewModel::deleteSshHost,
            onTestSshHost = viewModel::testSshHost,
            onOpenTermux = viewModel::openTermux,
            onTestTermux = viewModel::testTermux,
            // 63 轮：本地模型管理页参数已移出（LocalModelPageDialog，抽屉入口）
            onDownloadLatest = viewModel::downloadLatestApk,
            onSetColorPreset = viewModel::setColorPreset,
            onSetFollowSystemTheme = viewModel::setFollowSystemTheme,
            onSetCompressSummaryLimit = viewModel::setCompressSummaryLimit,
            onSetBackgroundImage = viewModel::setBackgroundImage,
            onImportBackgroundImage = viewModel::importBackgroundImage,
            onExportCrashLogs = { exportCrashLogsLauncher.launch("llmchat_crash_logs.txt") },
            backgroundPreset = settings.backgroundPreset,
            onSetBackgroundPreset = viewModel::setBackgroundPreset,
            onSetLanguage = viewModel::setLanguage,
            onSetAutoCompressEnabled = viewModel::setAutoCompressEnabled,
            onSetGlassLevel = viewModel::setGlassLevel,
            onSetTtsEnabled = viewModel::setTtsEnabled,
            onSetTtsVoice = viewModel::setTtsVoice,
            onSetTtsAutoRead = viewModel::setTtsAutoRead,
            onSetTtsProvider = viewModel::setTtsProvider,
            onSetTtsVoiceQwen = viewModel::setTtsVoiceQwen,
            onSetTtsVoiceGlm = viewModel::setTtsVoiceGlm,
            onExportBackup = { exportBackupLauncher.launch("llmchat_backup.json") },
            onImportBackup = { importBackupLauncher.launch(arrayOf("application/json")) },
            onRestoreConversation = viewModel::restoreConversation,
            onDeleteConversation = viewModel::deleteConversationPermanently,
            onDismiss = { showSettings = false },
        )
    }

    // 63 轮：本地模型管理页弹窗（抽屉入口；62 轮设置弹窗 LOCAL_MODEL 二级页迁出，页面本体不变）
    if (showLocalModelPage) {
        LocalModelPageDialog(
            supported = viewModel.localEngineSupported,
            models = localModels,
            enabled = settings.localLlmEnabled,
            selectedModelId = settings.localLlmModelId,
            engineState = localEngineState,
            loadedModelId = localLoadedModelId,
            importState = localImportState,
            deviceStatus = localDeviceStatus,
            onImportModel = { importLocalModelLauncher.launch(arrayOf("*/*")) },
            onCancelImport = viewModel::cancelLocalImport,
            onSetEnabled = viewModel::setLocalLlmEnabled,
            onSelectModel = viewModel::selectLocalModel,
            onEditModel = viewModel::updateLocalModel,
            onEditAdvancedModel = viewModel::updateAdvancedParams,
            onLoadModel = viewModel::loadLocalModel,
            onUnloadModel = viewModel::unloadLocalModel,
            onDeleteModel = viewModel::deleteLocalModel,
            onClearImportDone = viewModel::clearLocalImportDone,
            onDismiss = { showLocalModelPage = false },
        )
    }

    // 63 轮：按需装载提示——发送触发 router 自动加载（引擎状态转 Loading）时 Toast 一次；
    // 设置弹窗/管理页内的手动加载不弹（弹窗开着时跳过）
    val localLoadingToastShown = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(localEngineState) {
        if (localEngineState is com.bamboomosaic.llmchat.core.domain.LocalEngineState.Loading &&
            !showSettings && !showLocalModelPage &&
            localLoadingToastShown.value != 1
        ) {
            localLoadingToastShown.value = 1
            android.widget.Toast.makeText(
                screenContext,
                s.localAutoLoadToast,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
        if (localEngineState is com.bamboomosaic.llmchat.core.domain.LocalEngineState.Ready ||
            localEngineState is com.bamboomosaic.llmchat.core.domain.LocalEngineState.Idle
        ) {
            localLoadingToastShown.value = 0
        }
    }

    // 29 轮：导入成功——重启应用使全量替换后的状态生效（VM/数据库连接全部重建）
    if (showImportRestart) {
        // 30 轮：换 GlassAlertDialog——卡片内轻毛玻璃，窗口外完全透明
        GlassAlertDialog(
            onDismissRequest = { showImportRestart = false },
            title = { Text(s.importRestartTitle) },
            text = { Text(s.importRestartBody) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    showImportRestart = false
                    val launch = screenContext.packageManager
                        .getLaunchIntentForPackage(screenContext.packageName)
                    launch?.addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK,
                    )
                    screenContext.startActivity(launch)
                    Runtime.getRuntime().exit(0)
                }) { Text(s.importRestartButton) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showImportRestart = false }) { Text(s.cancel) }
            },
        )
    }

    // 55 轮：智能体附件查看器（文件卡片菜单触发；File 已由 VM 解析工作区相对路径而来）
    attachmentImageFile?.let { file ->
        AgentImageViewerDialog(file = file, onDismiss = { attachmentImageFile = null })
    }
    attachmentCodeFile?.let { file ->
        AgentCodeViewerDialog(file = file, onDismiss = { attachmentCodeFile = null })
    }

    // 58 轮：有头浏览器全屏浮层（visible 时渲染；「收回」= hide 浮层消失但 WebView 会话
    // 保留在控制器里，chip/重开恢复显示；「✕」= close 彻底销毁。返回键走 onDismissRequest
    // = 收回，浏览器会话不因误触返回键而丢失）
    if (headedBrowserState.visible) {
        HeadedBrowserDialog(
            state = headedBrowserState,
            onHide = { viewModel.hideHeadedBrowser() },
            onClose = { viewModel.closeHeadedBrowser() },
            webViewProvider = { viewModel.acquireHeadedBrowserWebView() },
        )
    }

    // 新建对话：模式选择弹窗
    if (showNewChatModeDialog) {
        // 37 轮：打开时扫描工作区列表 + 当前选中（弹窗内实时显示）
        // 40 轮：同步刷新技能多选快照（内置+导入条目 + 当前选中集合）
        LaunchedEffect(showNewChatModeDialog) {
            viewModel.refreshWorkspaceSelection()
            viewModel.refreshSkillSelection()
        }
        // 35 轮：读取模式缓存回填（上次保存的补充提示词 / 自定义采样参数，加载完才渲染弹窗）
        val newChatMemory = produceState<ChatViewModel.ModeMemory?>(null, showNewChatModeDialog) {
            value = viewModel.modeMemoryOnce(com.bamboomosaic.llmchat.core.domain.ModeConfig.CHAT)
        }.value
        if (newChatMemory != null) {
        ModeEditorDialog(
            initialModeId = com.bamboomosaic.llmchat.core.domain.ModeConfig.CHAT,
            initialUserPrompt = newChatMemory.prompt,
            initialTemperature = newChatMemory.temperature,
            initialTopP = newChatMemory.topP,
            createMode = true,
            // 56 轮：工作区选择已移除（超级菜单提供）；智能体模式选择器（绑定当前会话 + 设为全局默认）
            agentMode = agentMode,
            userAgentModes = userAgentModes,
            onSetAgentMode = viewModel::setAgentMode,
            // 56 轮：思考预设（选中即时落库；VM 按 isBuiltIn 路由：内置写覆盖存储、用户模式写字段）
            onSetUserModePreset = viewModel::setUserModePreset,
            // 56 轮修复：内置模式思考预设覆盖表（内置下拉当前值 = 覆盖优先，无覆盖回退内置默认）
            presetOverrides = modePresetOverrides,
            // 40 轮：技能超级菜单（多选 + 导入 + 删除）
            agentSkillsAll = skillSelection.all,
            agentSelectedIds = skillSelection.selectedIds,
            onToggleAgentSkill = viewModel::toggleAgentSkill,
            onImportAgentSkill = viewModel::importSkill,
            onDeleteAgentSkill = viewModel::deleteImportedSkill,
            onScheduleAgentTask = { p, t -> viewModel.scheduleAgentTask(p, t) },
            uiLanguage = settings.language,
            roleplayParenRule = settings.roleplayParenRule,
            tokenSavingLevel = settings.tokenSavingLevel,
            onRoleplayParenRuleChange = viewModel::setRoleplayParenRule,
            onConfirm = { modeId, userPrompt, temp, topp, imported ->
                viewModel.newConversation()
                viewModel.createConversationWithMode(modeId, userPrompt, temp, topp)
                imported?.takeIf { it.isNotEmpty() }?.let { list ->
                    // 19 轮：导入的模式 JSON 携带对话记录，一并还原进新对话
                    viewModel.importConversationMessages(
                        modeId,
                        list.mapNotNull { m ->
                            runCatching { MessageRole.valueOf(m.roleName) }.getOrNull()?.let { role ->
                                ChatMessage(role, m.text, reasoning = m.reasoning)
                            }
                        },
                    )
                }
                showNewChatModeDialog = false
            },
            onDismiss = { showNewChatModeDialog = false },
        )
        }
    }

    // 会话模式编辑弹窗（工具栏模式按钮）
    if (showModeEditor) {
        // 37 轮：打开时刷新工作区快照；40 轮：同步刷新技能多选快照
        LaunchedEffect(showModeEditor) {
            viewModel.refreshWorkspaceSelection()
            viewModel.refreshSkillSelection()
        }
        val cur = currentConversation
        ModeEditorDialog(
            initialModeId = effectiveModeId,
            initialUserPrompt = effectiveUserPrompt,
            // 35 轮修正：传会话已保存的采样参数作初值，原先点确定会静默覆盖回默认
            initialTemperature = currentConversation?.effectiveTemperature,
            initialTopP = currentConversation?.effectiveTopP,
            createMode = false,
            // 37 轮：智能体标签页（会话已是智能体模式时直接落在该标签）
            initialAgentTab = effectiveModeId == com.bamboomosaic.llmchat.core.domain.ModeConfig.AGENT,
            agentPromptEditable = !isGenerating && messages.none { m -> (m.role == MessageRole.ASSISTANT || m.role == MessageRole.USER) && m.dbId > 0 },
            // 56 轮：工作区选择已移除（超级菜单提供）
            // 47 轮：智能体模式选择器（已开始对话由弹窗内锁定）
            agentMode = agentMode,
            userAgentModes = userAgentModes,
            onSetAgentMode = viewModel::setAgentMode,
            // 56 轮：思考预设（选中即时落库；VM 按 isBuiltIn 路由：内置写覆盖存储、用户模式写字段）
            onSetUserModePreset = viewModel::setUserModePreset,
            // 56 轮修复：内置模式思考预设覆盖表（内置下拉当前值 = 覆盖优先，无覆盖回退内置默认）
            presetOverrides = modePresetOverrides,
            // 40 轮：技能超级菜单（多选 + 导入 + 删除）
            agentSkillsAll = skillSelection.all,
            agentSelectedIds = skillSelection.selectedIds,
            onToggleAgentSkill = viewModel::toggleAgentSkill,
            onImportAgentSkill = viewModel::importSkill,
            onDeleteAgentSkill = viewModel::deleteImportedSkill,
            onScheduleAgentTask = { p, t -> viewModel.scheduleAgentTask(p, t) },
            uiLanguage = settings.language,
            roleplayParenRule = settings.roleplayParenRule,
            tokenSavingLevel = settings.tokenSavingLevel,
            onRoleplayParenRuleChange = viewModel::setRoleplayParenRule,
            onConfirm = { modeId, userPrompt, temp, topp, _ ->
                viewModel.updateConversationMode(modeId, userPrompt, temp, topp)
                showModeEditor = false
            },
            onDismiss = { showModeEditor = false },
        )
    }

    // 18 轮新增：灰色模式（锁定态）只读预览弹窗
    if (showModePreview) {
        ModePreviewDialog(
            modeId = effectiveModeId,
            modeName = com.bamboomosaic.llmchat.core.domain.ChatModes.find(
                effectiveModeId, settings.language,
            ).localized(settings.language).modeName,
            userPrompt = effectiveUserPrompt,
            uiLanguage = settings.language,
            messages = messages
                .filter { !it.isStreaming && it.text.isNotBlank() }
                .map { ChatMessage(it.role, it.text, reasoning = it.reasoning.takeIf { r -> r.isNotBlank() }) },
            roleplayParenRule = settings.roleplayParenRule,
            onDismiss = { showModePreview = false },
        )
    }

    // 21 轮：上下文统计面板
    if (showContextPanel) {
        ContextPanelDialog(
            usage = contextUsage,
            sessionTotals = sessionTotals,
            onManualCompress = {
                showContextPanel = false
                showCompressConfirm = true
            },
            onDismiss = { showContextPanel = false },
        )
    }

    // 27 轮：会话流程图面板（窗口式竖版时间线 + 分支切换）
    if (showFlowPanel) {
        val flowTurns by viewModel.flowDiagram.collectAsState()
        androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.loadFlowDiagram() }
        FlowPanelDialog(
            nodes = flowTurns ?: emptyList(),
            onSelectBranch = viewModel::selectBranch,
            onDismiss = {
                viewModel.dismissFlowDiagram()
                showFlowPanel = false
            },
        )
    }

    // 21 轮：手动压缩确认弹窗（摘要替换旧消息，不可逆）
    // 23 轮：升级为预览确认——展示将保留/压缩的条数，待压缩消息过少时禁用确认
    if (showCompressConfirm) {
        val toCompress = (messages.count { !it.isStreaming } - 4).coerceAtLeast(0)
        // 30 轮：换 GlassAlertDialog——卡片内轻毛玻璃，窗口外完全透明
        GlassAlertDialog(
            onDismissRequest = { showCompressConfirm = false },
            title = { Text(s.manualCompressButton) },
            text = {
                Text(text = s.compressPreviewBody(toCompress, settings.compressSummaryLimit))
            },
            confirmButton = {
                TextButton(
                    enabled = toCompress > 0,
                    onClick = {
                        showCompressConfirm = false
                        viewModel.compressContextManually()
                    },
                ) {
                    Text(
                        s.compressConfirmBtn,
                        color = if (toCompress > 0) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showCompressConfirm = false }) {
                    Text(s.cancel)
                }
            },
        )
    }

    if (showTokenStats) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showTokenStats = false }) {
            TokenStatsScreen(
                totals = globalTotals,
                dailyStats = dailyTokenStats,
                hourlyStats = hourlyTokenStats,
                days = tokenStatsDays,
                onSetDays = viewModel::setTokenStatsDays,
                onDismiss = { showTokenStats = false },
                // 23 轮：金额折算（本次 = 当前会话 / 累计 = 全应用，按当前模型单价）
                sessionTotals = sessionTotals,
                currentModel = currentConfig?.model ?: "",
            )
        }
    }

    // 智能体「重新生成」确认弹窗：整个智能体任务会从头重跑，防误触
    if (pendingAgentRegenerate) {
        GlassAlertDialog(
            onDismissRequest = { pendingAgentRegenerate = false },
            title = { Text(s.agentRegenConfirmTitle) },
            text = { Text(s.agentRegenConfirmBody) },
            confirmButton = {
                TextButton(onClick = {
                    pendingAgentRegenerate = false
                    viewModel.regenerateLast()
                }) { Text(s.regenerate) }
            },
            dismissButton = {
                TextButton(onClick = { pendingAgentRegenerate = false }) { Text(s.cancel) }
            },
        )
    }

    // 会话独立提示词编辑弹窗

    // 导出格式选择弹窗
    exportTarget?.let { conversationId ->
        if (conversationId == currentId) {
            ExportFormatDialog(
                onSelect = { format ->
                    exportTarget = null
                    // 34 轮：SAF 导出——先记住 (会话, 格式)，用户在系统选择器里定位置后写入
                    pendingExportRaw = "$conversationId\n$format"
                    val title = currentConversation?.title?.ifBlank { "conversation" } ?: "conversation"
                    val safeTitle = title.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    if (format == "json") {
                        exportConvJsonLauncher.launch("$safeTitle.$format")
                    } else {
                        exportConvTextLauncher.launch("$safeTitle.$format")
                    }
                },
                onDismiss = { exportTarget = null },
            )
        } else {
            // 导出非当前会话：不再切换会话，直接按该 id 走 SAF 导出 md
            exportTarget = null
            pendingExportRaw = "$conversationId\nmd"
            val title = conversations.firstOrNull { it.id == conversationId }?.title
                ?.ifBlank { "conversation" } ?: "conversation"
            exportConvTextLauncher.launch("${title.replace(Regex("[\\\\/:*?\"<>|]"), "_")}.md")
        }
    }

    // 导出结果提示
    val exportMsg by viewModel.exportMessage.collectAsState()
    val exportContext = LocalContext.current
    LaunchedEffect(exportMsg) {
        val msg = exportMsg ?: return@LaunchedEffect
        android.widget.Toast.makeText(
            exportContext,
            msg,
            android.widget.Toast.LENGTH_LONG,
        ).show()
        viewModel.clearExportMessage()
    }
}

/** 会话独立提示词编辑弹窗。 */
@Composable
private fun PromptEditDialog(
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    var draft by remember(initial) { mutableStateOf(initial) }
    // 30 轮：换 GlassAlertDialog——卡片内轻毛玻璃，窗口外完全透明
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.editPrompt) },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(s.editPromptHint) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) { Text(s.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
        },
    )
}

/** 导出格式选择弹窗（Markdown / 纯文本 / JSON）。 */
@Composable
private fun ExportFormatDialog(
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    // 30 轮：换 GlassAlertDialog——卡片内轻毛玻璃，窗口外完全透明
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.export) },
        text = {
            Column {
                androidx.compose.material3.TextButton(
                    onClick = { onSelect("md") },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(s.exportMarkdown)
                }
                androidx.compose.material3.TextButton(
                    onClick = { onSelect("txt") },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(s.exportPlainText)
                }
                // 22 轮：会话导出 JSON（与模式导出格式一致，含模式信息与对话记录）
                androidx.compose.material3.TextButton(
                    onClick = { onSelect("json") },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(s.exportJson)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
        },
    )
}

/** 首次启动欢迎弹窗：不可点空白/返回键关闭，只能点「我已知晓」。 */
@Composable
private fun FirstLaunchDialog(onConfirm: () -> Unit) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    val versionName = remember {
        val raw = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.1.0"
        // 去掉 alpha/beta/rc 后面的序号（0.1.0-alpha01 → 0.1.0-alpha）
        raw.replace(Regex("(alpha|beta|rc)(\\d+)$", RegexOption.IGNORE_CASE)) { m ->
            m.groupValues[1]
        }
    }

    // 30 轮：换 GlassAlertDialog——卡片内轻毛玻璃，窗口外完全透明
    GlassAlertDialog(
        onDismissRequest = { /* 空实现：不可通过点空白关闭 */ },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(s.iKnow) }
        },
        title = { Text(s.appName, textAlign = androidx.compose.ui.text.style.TextAlign.Center) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "${s.versionLabel}: $versionName",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = s.testNotice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "${s.developer}: BambooMosaic",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "https://github.com/BambooMosaic/LLMChatMobile",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
    )
}

/** 消息气泡：支持长按菜单（复制全文/编辑）、多版本切换标识。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: UiMessage,
    onToggleReasoning: () -> Unit,
    showRegenerate: Boolean = false,
    onRegenerate: () -> Unit = {},
    onCopy: () -> Unit = {},
    /** 31 轮：引用消息（null = 不显示入口）。 */
    onQuote: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onSwitchVersion: (Int) -> Unit = {},
    /** 27 轮：朗读按钮可见性（外部判断 DeepSeek / 开关 / 角色 / 非流式）。 */
    showTts: Boolean = false,
    /** 0=空闲 1=合成中 2=播放中（仅本条消息的态）。 */
    ttsBusy: Int = 0,
    onToggleTts: () -> Unit = {},
    /** 55 轮：附件操作（入参 = 工作区相对路径）——查看图片；null = 不渲染附件卡片。 */
    onViewAttachmentImage: ((String) -> Unit)? = null,
    /** 55 轮：附件操作（入参 = 工作区相对路径）——查看代码/文本。 */
    onViewAttachmentCode: ((String) -> Unit)? = null,
    /** 55 轮：附件操作（入参 = 工作区相对路径）——拷贝后交系统外部打开。 */
    onOpenAttachmentExternally: ((String) -> Unit)? = null,
    /** 58 轮：附件操作（入参 = 工作区相对路径）——网页类文件在有头浏览器试运行。 */
    onOpenAttachmentInBrowser: ((String) -> Unit)? = null,
    /** 56 轮：工作区相对路径 → File 解析（图片内联直出用）；null = 不渲染附件卡片。 */
    resolveAttachmentFile: (suspend (String) -> java.io.File?)? = null,
) {
    val s = LocalAppStrings.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var showMenu by remember { mutableStateOf(false) }
    // 33 轮：长按位置（气泡内局部坐标）——锚点 Box 放在长按点处，DropdownMenu 作为其
    // 子级弹出：跟随长按点，菜单 provider 自动做屏幕边缘避让（含上下翻转与左右钳制）
    var menuPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val isUser = message.role == MessageRole.USER
    val containerColor = if (isUser) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = if (isUser) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = MaxContentWidth),
        ) {
            Surface(
                shape = RoundedCornerShape(BubbleRadius),
                color = containerColor,
                contentColor = contentColor,
                modifier = Modifier.pointerInput(Unit) {
                    // 33 轮：菜单跟随长按点击位置弹出（锚点 Box 放在长按点，菜单 provider 自动避让屏幕边缘）
                    detectTapGestures(
                        onTap = { onToggleReasoning() },
                        onLongPress = { pos ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            menuPos = pos
                            showMenu = true
                        },
                    )
                },
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    // 34 轮修正：菜单锚点改挂 Column 首位——首个子节点自然位置就是 Column 原点，
                    // 原先挂在正文末尾，会被排版堆到全部正文之下（长按坐标只是增量，消息越长
                    // 菜单偏得越多）；减去内边距把锚点换算回 Surface 局部坐标即长按点
                    if (showMenu) {
                        Box(
                            modifier = Modifier.offset {
                                IntOffset(
                                    (menuPos.x - 12.dp.toPx()).roundToInt(),
                                    (menuPos.y - 8.dp.toPx()).roundToInt(),
                                )
                            },
                        ) {
                            DropdownMenu(
                                expanded = true,
                                onDismissRequest = { showMenu = false },
                                containerColor = glassSurfaceColor(),
                                shadowElevation = if (LocalGlassLevel.current >= 1) 0.dp else 8.dp,
                            ) {
                                GlassPopupEffect()
                                // 31 轮：引用——放复制上方，完整内容以引用块插入输入框
                                // 32 轮：请求失败的空气泡不显示引用
                                if (onQuote != null && message.text.isNotBlank()) {
                                    DropdownMenuItem(
                                        text = { Text(s.quote) },
                                        onClick = {
                                            showMenu = false
                                            onQuote?.invoke()
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(s.copy) },
                                    onClick = {
                                        clipboard.setText(AnnotatedString(message.text))
                                        android.widget.Toast.makeText(context, s.copied, android.widget.Toast.LENGTH_SHORT).show()
                                        showMenu = false
                                    },
                                )
                                // 27 轮修正：朗读入口在长按菜单
                                if (showTts) {
                                    DropdownMenuItem(
                                        text = { Text(if (ttsBusy == 2) s.ttsMenuStop else s.ttsMenuSpeak) },
                                        onClick = {
                                            onToggleTts()
                                            showMenu = false
                                        },
                                    )
                                }
                                if (onEdit != null) {
                                    DropdownMenuItem(
                                        text = { Text(s.edit) },
                                        onClick = {
                                            showMenu = false
                                            onEdit()
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 联网搜索状态（思考区域上方）：搜索中 → 已搜索 N 个网页
                    val pages = message.searchPages
                    if (message.isStreaming && pages != null) {
                        Text(
                            text = if (pages > 0) s.searchedPages(pages) else s.searching,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(8.dp))
                    }

                    // 思考内容：小一号半透明字，放在正文前面，可点击折叠
                    // 41 轮：带步骤时间线的智能体消息，思考已按轮并入时间线，不再重复显示整体思考区
                    if (message.reasoning.isNotBlank() && message.steps.isEmpty()) {
                        ReasoningSection(
                            text = message.reasoning,
                            collapsed = message.reasoningCollapsed,
                            onToggle = onToggleReasoning,
                        )
                        Spacer(Modifier.height(8.dp))
                    }

                    // 41 轮：智能体步骤时间线（思考→工具→汇报 按轮交错，可整体折叠）；
                    // 正文（最终汇报）照常渲染在时间线之后。旧消息（steps 空）走原平铺渲染，完全不动
                    if (message.steps.isNotEmpty()) {
                        AgentStepsTimeline(message = message)
                        message.agentNote?.let { note ->
                            Text(
                                text = note,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                    } else if (message.toolCalls.isNotEmpty()) {
                        // 37 轮：Agent 工具调用卡片（每张可折叠：工具名/状态；展开看参数与结果）
                        // + 流式中的轮次指示；结束后轨迹随消息持久化回显
                        if (message.isStreaming && message.agentRound > 0) {
                            Text(
                                text = s.agentRoundLabel(message.agentRound),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        message.toolCalls.forEach { call ->
                            AgentToolCallCard(call = call, running = message.isStreaming && call.success == null)
                            Spacer(Modifier.height(6.dp))
                        }
                        message.agentNote?.let { note ->
                            Text(
                                text = note,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                    }

                    if (message.isStreaming && message.text.isEmpty() && message.toolCalls.isEmpty() && message.steps.isEmpty()) {
                        SkeletonBubble()
                    } else if (isUser) {
                        // 29 轮：多图水平一行（上限 4 张）均分气泡宽度，点击放大不变
                        if (message.images.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                message.images.forEach { base64 ->
                                    ImageMessageContent(
                                        base64 = base64,
                                        modifier = Modifier.weight(1f).aspectRatio(1f),
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        if (message.text.isNotBlank()) {
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    } else if (message.isStreaming) {
                        // 流式期间用纯文本：Markdown 每帧重新解析全文是长文闪烁的主因
                        Text(
                            text = message.text + " ▍",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        // 生成结束后再按 Markdown 渲染（代码块自带语言标签 + 复制按钮）
                        MarkdownText(content = message.text)
                    }

                    // 55 轮：智能体最终输出附件——本次产出文件卡片列表（正文之后；
                    // 渲染期从 toolCalls 派生不落库，历史消息自然回显；任一附件回调为 null
                    // = 调用方不支持的渲染路径，直接不展示。remember key 必须含 isStreaming：
                    // 流式期间门禁为 false 缓存了空列表，结束后 toolCalls 实例可能不变，
                    // 只按 toolCalls 记键会吐出过期空列表导致附件永不出现）
                    val attachmentPaths = remember(message.isStreaming, message.toolCalls) {
                        if (!message.isStreaming &&
                            message.toolCalls.any { it.success == true && it.name in AgentFileToolNames }
                        ) {
                            deriveAttachmentPaths(message.toolCalls)
                        } else {
                            emptyList()
                        }
                    }
                    if (attachmentPaths.isNotEmpty() &&
                        onViewAttachmentImage != null &&
                        onViewAttachmentCode != null &&
                        onOpenAttachmentExternally != null &&
                        resolveAttachmentFile != null
                    ) {
                        Spacer(Modifier.height(8.dp))
                        AgentAttachmentCards(
                            paths = attachmentPaths,
                            resolveFile = resolveAttachmentFile,
                            onViewImage = onViewAttachmentImage,
                            onViewCode = onViewAttachmentCode,
                            onOpenExternally = onOpenAttachmentExternally,
                            // 58 轮：网页类附件「在浏览器中打开」（null = 调用方不支持，菜单不显示该项）
                            onOpenInBrowser = onOpenAttachmentInBrowser,
                        )
                    }

                    // 联网搜索完成标记：缩小字号、降低透明度，固定在消息末尾
                    if (!message.isStreaming && message.searchPages != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = s.searchDone,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    }

                }
            }
            // 多版本切换标识（右上角：‹ 2/3 ›），仅多版本助手消息显示
            if (message.latestVersion > 1 && !message.isStreaming) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    TextButton(
                        onClick = { onSwitchVersion(-1) },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier.height(24.dp),
                    ) { Text("‹") }
                    Text(
                        text = "${message.version}/${message.latestVersion}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { onSwitchVersion(1) },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier.height(24.dp),
                    ) { Text("›") }
                }
            }
            val p = message.promptTokens
            val c = message.completionTokens
            if (p != null && c != null) {
                Text(
                    text = s.thisRound(p, c, p + c),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
                )
            }
            // 重新生成入口（仅最后一条已完成助手消息显示）
            if (showRegenerate) {
                TextButton(
                    onClick = onRegenerate,
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(s.regenerate, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** 深度思考内容：标题行可点击折叠，正文小一号、半透明。 */
@Composable
private fun ReasoningSection(
    text: String,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    val s = LocalAppStrings.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 2.dp),
        ) {
            Text(
                text = if (collapsed) "▸" else "▾",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = s.thinking,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }
        if (!collapsed) {
            Spacer(Modifier.height(4.dp))
            // 左侧竖线 + 半透明小字，视觉上从正文里区分开
            Row(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .heightIn(min = 16.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(1.dp)),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * 37 轮：Agent 工具调用卡片——折叠态一行（▸ 工具名 + 状态），展开显示参数与结果。
 * [running] = 流式中且该调用尚未回填结果（「正在调用…」态）。
 */
@Composable
private fun AgentToolCallCard(call: com.bamboomosaic.llmchat.core.domain.ToolCallInfo, running: Boolean) {
    val s = LocalAppStrings.current
    var expanded by remember(call.id) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (expanded) "▾" else "▸",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = call.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                )
                Spacer(Modifier.width(8.dp))
                when {
                    running -> Text(
                        text = s.agentToolRunning,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    call.success == true -> Text(
                        text = s.agentToolSuccess,
                        style = MaterialTheme.typography.labelSmall,
                        color = androidx.compose.ui.graphics.Color(0xFF2E7D32),
                    )
                    call.success == false -> Text(
                        text = s.agentToolFailed,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (expanded) {
                // 52 轮：参数区块仅在 argumentsJson 非空白时渲染（pending 占位卡片参数尚未生成，不显示空区块）
                if (call.argumentsJson.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = s.agentToolArgs,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = runCatching {
                            org.json.JSONObject(call.argumentsJson).toString(2)
                        }.getOrDefault(call.argumentsJson),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    text = s.agentToolResult,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val resultText = call.result ?: s.agentToolNoResult
                Box(
                    modifier = Modifier
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = resultText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * 53 轮：智能体运行状态栏 chips（ZCode 风格运行摘要，1~3 枚独立悬浮小窗、底部居中；
 * 每枚带投影与细描边，悬浮在消息列表上层）。
 * chip① 状态圆点 + 计划进度（绿=运行中 / 红=失败或手动停止 / 灰=历史摘要）；
 * chip② 文件变更数与增删行数（+绿 −红）；chip③ ask_user 挂起等待回答（黄点提示）。
 * 数据由 [ChatViewModel.agentStatusBar] 提供；IDLE 且无计划/无文件变更时不渲染任何 chip
 * （[AgentStatusBarData.hasVisibleChip] 已在外层 AnimatedVisibility 把关）。
 * （[AgentStatusBarData.hasVisibleChip] 已在外层 AnimatedVisibility 把关）。
 * 54 轮：chip 行可点击（有任务计划时）——展开/收起 [AgentPlanPanel] 大悬浮窗（仍在消息
 * 列表上层的浮层，非居中弹窗），逐项查看任务与完成状态；点击屏幕其他位置收起
 * （收起拦截层由调用方挂载在列表区，展开态提升至 chatBody 层经参数传入）。
 * 55 轮：chip② 同样可点击（filesChanged>0 时）展开/收起 [AgentFilePanel] 逐文件面板；
 * 两面板互斥——chip①/chip② 两处 clickable 里互相置 false。
 * 58 轮：新增 chip④「🌐 浏览器 · N」（N = 活跃有头浏览器数，v1 恒 0/1）——由
 * [browsersActive] 驱动、与 [data] 独立计数（浏览器会话非消息态，agentStatusBar 为 null
 * 时也独立浮现，调用方已放宽外层可见性条件）；点击拉起有头浏览器浮层（不影响
 * plan/files 两面板的展开态）。无头 browser_read 执行不计数（毫秒~秒级瞬态，v1 取舍）。
 */
@Composable
private fun AgentStatusBarChips(
    data: AgentStatusBarData,
    planExpanded: Boolean,
    filesExpanded: Boolean,
    onPlanExpandedChange: (Boolean) -> Unit,
    onFilesExpandedChange: (Boolean) -> Unit,
    browsersActive: Int = 0,
    onBrowserChipClick: () -> Unit = {},
) {
    val s = LocalAppStrings.current
    val tapHaptic = rememberTapHaptic()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        // 57 轮：面板展开/折叠动画（expandVertically+fadeIn / shrinkVertically+fadeOut）
        androidx.compose.animation.AnimatedVisibility(
            visible = planExpanded && data.planTasks.isNotEmpty(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AgentPlanPanel(data)
                Spacer(Modifier.height(6.dp))
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = filesExpanded && data.fileChanges.isNotEmpty(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AgentFilePanel(data)
                Spacer(Modifier.height(6.dp))
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // chip ①：状态圆点 + 计划进度（planTotal==0 时 IDLE 不渲染，其余状态永远渲染）
            if (data.dot != StatusBarDot.IDLE || data.planTotal > 0) {
                Row(
                    // 54 轮：点击展开任务面板——clickable 放在 clip 之后，涟漪限制在胶囊内；
                    // 玻璃档（半透明/毛玻璃）背景半透明 + 无投影。
                    // 55 轮：展开任务面板的同时强制收起文件面板（两面板互斥）
                    modifier = Modifier
                        .shadow(
                            elevation = if (LocalGlassLevel.current >= 1) 0.dp else 3.dp,
                            shape = RoundedCornerShape(50),
                            clip = false,
                        )
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (LocalGlassLevel.current >= 1) {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        )
                        .border(width = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(50))
                        .clickable(enabled = data.planTotal > 0) {
                            tapHaptic()
                            onFilesExpandedChange(false)
                            onPlanExpandedChange(!planExpanded)
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val dotColor = when (data.dot) {
                        StatusBarDot.RUNNING -> androidx.compose.ui.graphics.Color(0xFF43A047)
                        StatusBarDot.ERROR -> MaterialTheme.colorScheme.error
                        StatusBarDot.IDLE -> MaterialTheme.colorScheme.outline
                    }
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(dotColor, RoundedCornerShape(50)),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when (data.dot) {
                            StatusBarDot.RUNNING ->
                                if (data.planTotal > 0) {
                                    s.statusBarProcessing(data.planDone, data.planTotal)
                                } else {
                                    s.statusBarRunning
                                }
                            StatusBarDot.ERROR ->
                                if (data.planTotal > 0) {
                                    s.statusBarInterrupted(data.planDone, data.planTotal)
                                } else {
                                    s.statusBarInterruptedPlain
                                }
                            StatusBarDot.IDLE -> s.statusBarDone(data.planDone, data.planTotal)
                        },
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            // chip ②：文件变更摘要（filesChanged>0 才渲染；+/数字绿、−/数字红，取自完整文案内的
            // token 定位）。55 轮：可点击展开逐文件面板（AgentFilePanel），写法同 chip①——
            // clickable 放在 clip 之后，涟漪限制在胶囊内；展开时强制收起任务面板（互斥）
            if (data.filesChanged > 0) {
                Spacer(Modifier.width(6.dp))
                val filesText = s.statusBarFilesChanged(data.filesChanged, data.linesAdded, data.linesRemoved)
                val plusToken = "+${data.linesAdded}"
                val minusToken = "−${data.linesRemoved}"
                val filesAnnotated = androidx.compose.ui.text.buildAnnotatedString {
                    append(filesText)
                    filesText.indexOf(plusToken).takeIf { it >= 0 }?.let { idx ->
                        addStyle(
                            androidx.compose.ui.text.SpanStyle(
                                color = androidx.compose.ui.graphics.Color(0xFF43A047),
                            ),
                            idx,
                            idx + plusToken.length,
                        )
                    }
                    filesText.indexOf(minusToken, filesText.indexOf(plusToken).coerceAtLeast(0)).takeIf { it >= 0 }
                        ?.let { idx ->
                            addStyle(
                                androidx.compose.ui.text.SpanStyle(color = MaterialTheme.colorScheme.error),
                                idx,
                                idx + minusToken.length,
                            )
                        }
                }
                Row(
                    modifier = Modifier
                        .shadow(
                            elevation = if (LocalGlassLevel.current >= 1) 0.dp else 3.dp,
                            shape = RoundedCornerShape(50),
                            clip = false,
                        )
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (LocalGlassLevel.current >= 1) {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        )
                        .border(width = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(50))
                        .clickable(enabled = data.filesChanged > 0) {
                            tapHaptic()
                            onPlanExpandedChange(false)
                            onFilesExpandedChange(!filesExpanded)
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = filesAnnotated, style = MaterialTheme.typography.labelSmall)
                }
            }
            // chip ③：ask_user 挂起等待回答（黄色小点提示 + 文案）
            if (data.waitingAnswer) {
                Spacer(Modifier.width(6.dp))
            Row(
                modifier = Modifier
                    .shadow(
                        elevation = if (LocalGlassLevel.current >= 1) 0.dp else 3.dp,
                        shape = RoundedCornerShape(50),
                        clip = false,
                    )
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (LocalGlassLevel.current >= 1) {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    )
                    .border(width = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(androidx.compose.ui.graphics.Color(0xFFFFB300), RoundedCornerShape(50)),
                )
                Spacer(Modifier.width(6.dp))
                Text(text = s.statusBarWaitingAnswer, style = MaterialTheme.typography.labelSmall)
            }
            }
            // chip ④：有头浏览器（🌐 前缀 + 数量；N>0 才渲染；点击拉起浮层，会话不存在则等首次装载）
            if (browsersActive > 0) {
                Spacer(Modifier.width(6.dp))
                Row(
                    modifier = Modifier
                        .shadow(
                            elevation = if (LocalGlassLevel.current >= 1) 0.dp else 3.dp,
                            shape = RoundedCornerShape(50),
                            clip = false,
                        )
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (LocalGlassLevel.current >= 1) {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        )
                        .border(width = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(50))
                        .clickable {
                            tapHaptic()
                            onBrowserChipClick()
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "🌐 " + s.browserChipActive(browsersActive),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

/**
 * 54 轮：任务面板大悬浮窗——状态栏点击展开的浮层（非居中弹窗），浮在消息列表上层。
 * 逐项展示任务标题/可选描述 + 状态圆点（DONE 绿 / IN_PROGRESS 主题色 / FAILED 红 /
 * PENDING·CANCELLED 灰描边），完成项标题划线置灰；头部带「任务计划 + 已完成 x/y」。
 * 高度上限 300dp，超长列表内部滚动。
 */
@Composable
private fun AgentPlanPanel(data: AgentStatusBarData) {
    val s = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth(0.94f)
            .shadow(
                elevation = if (LocalGlassLevel.current >= 1) 0.dp else 6.dp,
                shape = RoundedCornerShape(16.dp),
                clip = false,
            )
            .clip(RoundedCornerShape(16.dp))
            // 54 轮：面板面积大、文字密——透明度比小 chips（0.82）更高（0.92），防底下消息透字干扰阅读
            .background(
                if (LocalGlassLevel.current >= 1) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            )
            .border(width = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .heightIn(max = 300.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = s.statusBarPlanTitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = s.statusBarDone(data.planDone, data.planTotal),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        data.planTasks.forEach { task ->
            Row(verticalAlignment = Alignment.Top) {
                val dotColor = when (task.status) {
                    com.bamboomosaic.llmchat.core.domain.PlanTaskStatus.DONE -> androidx.compose.ui.graphics.Color(0xFF43A047)
                    com.bamboomosaic.llmchat.core.domain.PlanTaskStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary
                    com.bamboomosaic.llmchat.core.domain.PlanTaskStatus.FAILED -> MaterialTheme.colorScheme.error
                    com.bamboomosaic.llmchat.core.domain.PlanTaskStatus.PENDING,
                    com.bamboomosaic.llmchat.core.domain.PlanTaskStatus.CANCELLED,
                    -> MaterialTheme.colorScheme.outline
                }
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .size(8.dp)
                        .background(dotColor, RoundedCornerShape(50)),
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.status == com.bamboomosaic.llmchat.core.domain.PlanTaskStatus.DONE) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        textDecoration = if (task.status == com.bamboomosaic.llmchat.core.domain.PlanTaskStatus.DONE) {
                            androidx.compose.ui.text.style.TextDecoration.LineThrough
                        } else {
                            null
                        },
                    )
                    task.description?.takeIf { it.isNotBlank() }?.let { desc ->
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/**
 * 55 轮：文件变更面板大悬浮窗——chip② 点击展开的浮层（与 [AgentPlanPanel] 同款风格，
 * 非居中弹窗），浮在消息列表上层。逐文件列出：8dp 圆点（模块无 material-icons 扩展
 * 依赖，grep 全模块无 Icons. 用法，圆点为 outline 色占位）+ 文件名 + 相对路径次级文本
 * （与文件名相同——即工作区根级文件——时只显示文件名）+ 该文件 +新增 −移除
 * （+绿 0xFF43A047 / −红 error，染色与 chips 同口径）。头部「文件变更 · N 个文件变更
 * +A −B」。高度上限 300dp，超长列表内部滚动；点击面板外任意处收起（拦截层沿用
 * planPanelExpanded 机制，见调用方）。
 */
@Composable
private fun AgentFilePanel(data: AgentStatusBarData) {
    val s = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth(0.94f)
            .shadow(
                elevation = if (LocalGlassLevel.current >= 1) 0.dp else 6.dp,
                shape = RoundedCornerShape(16.dp),
                clip = false,
            )
            .clip(RoundedCornerShape(16.dp))
            // 玻璃档适配与任务面板同款：面板面积大、文字密——透明度比小 chips（0.82）更高
            // （0.92），防底下消息透字干扰阅读
            .background(
                if (LocalGlassLevel.current >= 1) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            )
            .border(width = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .heightIn(max = 300.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = s.statusBarFilesTitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = s.statusBarFilesChanged(data.filesChanged, data.linesAdded, data.linesRemoved),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        data.fileChanges.forEach { stat ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(50)),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    val name = stat.path.substringAfterLast('/')
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (stat.path != name) {
                        Text(
                            text = stat.path,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // +A −B：+绿 −红拆 Text（与 chips 同色口径；−用 U+2212 与完整文案一致）
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "+${stat.added}",
                    style = MaterialTheme.typography.labelSmall,
                    color = androidx.compose.ui.graphics.Color(0xFF43A047),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "−${stat.removed}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/**
 * 55 轮：智能体附件卡片列表——本次产出的工作区文件竖排卡片（渲染期从 toolCalls 派生，
 * 不落库），与消息同宽，高度上限 220dp 超长内部滚动（同 AgentPlanPanel 的
 * heightIn + verticalScroll 写法）；外层 clip 圆角防溢出。每行 Surface（圆角 12dp +
 * surfaceVariant 底，玻璃档适配照抄 AgentPlanPanel 的 LocalGlassLevel 分支，透明度 0.82）
 * 内含文件名（bodySmall）+ 相对路径次级文本（与文件名相同即根级文件时省略）+ 类型标签
 * （labelSmall onSurfaceVariant：图片/代码）；行点击弹 DropdownMenu（锚定该行）——
 * 图片类给「查看图片/使用外部打开」，其他给「查看代码/使用外部打开」。
 * 58 轮：网页类附件（html/htm/svg/xhtml，[isWebAttachmentPath]）菜单加「在浏览器中打开」
 * ——工作区文件内容 LoadHtml 到有头浏览器试运行（[onOpenInBrowser] 为 null 时不显示该项）。
 */
@Composable
private fun AgentAttachmentCards(
    paths: List<String>,
    resolveFile: suspend (String) -> java.io.File?,
    onViewImage: (String) -> Unit,
    onViewCode: (String) -> Unit,
    onOpenExternally: (String) -> Unit,
    onOpenInBrowser: ((String) -> Unit)? = null,
) {
    val s = LocalAppStrings.current
    val tapHaptic = rememberTapHaptic()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp)),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        paths.forEach { path ->
            val isImage = isImageAttachmentPath(path)
            val isWeb = isWebAttachmentPath(path)
            val name = path.substringAfterLast('/')
            val ext = name.substringAfterLast('.', "").uppercase()
            var menuExpanded by remember(path) { mutableStateOf(false) }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (LocalGlassLevel.current >= 1) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.82f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                // 56 轮：长按卡片弹打开菜单（删掉了原「打开 ⌄」按钮）
                // 58 轮：网页类附件（html/htm/svg/xhtml）单击卡片直接在内置浏览器预览
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(path, isWeb) {
                        detectTapGestures(
                            // 58 轮：网页类附件单击直接内置预览；60 轮起点击带震动反馈
                            onTap = { if (isWeb) { tapHaptic(); onOpenInBrowser?.invoke(path) } },
                            onLongPress = { menuExpanded = true },
                        )
                    },
            ) {
                Column {
                    // 56 轮：图片类附件直接内联展示（点击进大图查看器）
                    if (isImage) {
                        var resolved by remember(path) { mutableStateOf<java.io.File?>(null) }
                        var resolveFailed by remember(path) { mutableStateOf(false) }
                        LaunchedEffect(path) {
                            resolved = resolveFile(path)
                            if (resolved == null) resolveFailed = true
                        }
                        when {
                            resolved != null -> {
                                val file = resolved!! // 委托属性不能 smart cast，显式断言（17 轮已知坑同款）
                                val bmp by produceState<android.graphics.Bitmap?>(null, file.path) {
                                    value = withContext(Dispatchers.IO) {
                                        runCatching { decodeSampledBitmap(file) }.getOrNull()
                                    }
                                }
                                // 56 轮：对话内固定预览框（裁切填满，不随原图比例撑高）+ 细圆角边框
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(190.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(width = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(8.dp))
                                        .clickable { onViewImage(path) },
                                ) {
                                    bmp?.let {
                                        androidx.compose.foundation.Image(
                                            bitmap = it.asImageBitmap(),
                                            contentDescription = name,
                                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } ?: Box(Modifier.fillMaxSize())
                                }
                            }
                            resolveFailed -> Text(
                                text = s.agentAttachmentLoadFailed,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        // 56 轮：扩展名徽标（参考 ZCode 文件卡样式）
                        Text(
                            text = ext.ifBlank { if (isImage) "IMG" else "FILE" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${if (isImage) s.agentAttachmentTypeImage else s.agentAttachmentTypeCode} · $ext",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = glassSurfaceColor(),
                            shadowElevation = if (LocalGlassLevel.current >= 1) 0.dp else 8.dp,
                        ) {
                            GlassPopupEffect()
                            DropdownMenuItem(
                                text = { Text(if (isImage) s.agentAttachmentViewImage else s.agentAttachmentViewCode) },
                                onClick = {
                                    menuExpanded = false
                                    if (isImage) onViewImage(path) else onViewCode(path)
                                },
                            )
                            // 58 轮：网页类附件专享——LoadHtml 到有头浏览器试运行
                            if (isWeb && onOpenInBrowser != null) {
                                DropdownMenuItem(
                                    text = { Text(s.attachmentOpenInBrowser) },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenInBrowser?.invoke(path)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(s.agentAttachmentOpenExternal) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenExternally(path)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 55 轮：附件图片查看弹窗——黑底（Color.Black）Dialog，[decodeSampledBitmap] 在 IO 线程
 * 采样解码（最长边 ≤2048px）后 ContentScale.Fit 铺满展示；顶部右上角关闭按钮（模块无
 * material-icons 扩展依赖，沿用文本「✕」惯例）；解码失败/非图片文件居中显示错误文案。
 * 文件由调用方经 ChatViewModel.resolveAgentAttachmentFile 解析为 File 后传入。
 */
@Composable
private fun AgentImageViewerDialog(file: java.io.File, onDismiss: () -> Unit) {
    val s = LocalAppStrings.current
    var decodeFailed by remember(file.path) { mutableStateOf(false) }
    val bitmap by produceState<android.graphics.Bitmap?>(null, file.path) {
        val bmp = withContext(Dispatchers.IO) { runCatching { decodeSampledBitmap(file) }.getOrNull() }
        if (bmp == null) decodeFailed = true
        value = bmp
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color.Black),
        ) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = file.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (decodeFailed) {
                // 解码中（decodeFailed=false 且 bitmap=null）显示纯黑不闪错误文案
                Text(
                    text = s.agentAttachmentLoadFailed,
                    style = MaterialTheme.typography.bodyMedium,
                    color = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            // 关闭：右上角悬浮（黑底上白字）
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.titleMedium,
                    color = androidx.compose.ui.graphics.Color.White,
                )
            }
        }
    }
}

/**
 * 55 轮：附件代码/文本查看弹窗——surfaceVariant 圆角 16 卡片（padding 后高度上限 480dp，
 * 短内容随内容收缩），标题行 = 文件名 + 关闭「✕」，分隔线后等宽字体（bodySmall）正文
 * 内部滚动；内容 IO 线程读取，超 100_000 字符截断并在尾部附提示行；读取失败显示错误文案。
 * 文件由调用方解析为 File 传入。
 * 55 轮修复：不再 readText() 全量载入（大文件 OOM 风险），改 8k 缓冲有界读取——
 * 累计到 100_000 字符即停，此后内容永不进内存；截断提示改为单参数文案。
 */
@Composable
private fun AgentCodeViewerDialog(file: java.io.File, onDismiss: () -> Unit) {
    val s = LocalAppStrings.current
    // 读取结果二元组（正文 / 是否截断）；null = 读取中
    var result by remember(file.path) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var readFailed by remember(file.path) { mutableStateOf(false) }
    LaunchedEffect(file.path) {
        readFailed = false
        val r = withContext(Dispatchers.IO) {
            runCatching {
                val buffer = StringBuilder()
                var capped = false
                java.io.InputStreamReader(java.io.FileInputStream(file).buffered()).use { r ->
                    val buf = CharArray(8192)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        if (buffer.length + n > CODE_PREVIEW_MAX_CHARS) {
                            buffer.append(buf, 0, CODE_PREVIEW_MAX_CHARS - buffer.length)
                            capped = true
                            break
                        }
                        buffer.append(buf, 0, n)
                    }
                }
                Pair(buffer.toString(), capped)
            }.getOrNull()
        }
        if (r == null) readFailed = true else result = r
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                .padding(16.dp)
                .heightIn(max = 480.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("✕", style = MaterialTheme.typography.titleMedium)
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            val r = result
            if (r == null) {
                if (readFailed) {
                    Text(
                        text = s.agentAttachmentLoadFailed,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                val (content, truncated) = r
                Text(
                    text = if (truncated) {
                        // 55 轮修复：有界读取拿不到完整字符数，截断提示只带上限单参数
                        content + "\n\n" + s.agentAttachmentTruncated(CODE_PREVIEW_MAX_CHARS)
                    } else {
                        content
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}

/**
 * 58 轮：有头浏览器全屏浮层——agent browser_read（有头路由）与附件「在浏览器中打开」
 * 共用的可见 WebView 载体（项目首个 Compose AndroidView 用例）。照 AgentImageViewerDialog
 * 的 usePlatformDefaultWidth=false 全屏模板：顶部条（标题 + url + 「收回」+「✕」）+
 * AndroidView{ WebView }（[webViewProvider] 在 factory 里取控制器持有的实例——hide 收回后
 * 浮层重开会重新 attach 同一 WebView，页面状态自然恢复）+ 底部装载进度条
 * （loading/progress 由控制器 WebViewClient 回调驱动）。装载失败在顶栏下显示错误横幅
 * （browserLoadFailed 主文案 + 控制器返回的详情小字）。「收回」只隐藏浮层（会话保留，
 * WebView 离开视图树后 JS/导航仍继续执行）；「✕」彻底销毁；系统返回键 = 收回（防误触销毁）。
 */
@Composable
private fun HeadedBrowserDialog(
    state: HeadedBrowserUiState,
    webViewProvider: () -> android.webkit.WebView,
    onHide: () -> Unit,
    onClose: () -> Unit,
) {
    val s = LocalAppStrings.current
    val tapHaptic = rememberTapHaptic()
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onHide,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            // 顶部条：标题/地址 + 收回 + 关闭
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.title.ifBlank { s.browserToolbarTitle },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.url.isNotBlank()) {
                        Text(
                            text = state.url,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextButton(onClick = { tapHaptic(); onHide() }) { Text(s.browserHide) }
                TextButton(
                    onClick = { tapHaptic(); onClose() },
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    Text("✕", style = MaterialTheme.typography.titleMedium)
                }
            }
            // 装载失败横幅：主文案 + 控制器详情（非 null 才显示）
            state.error?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text(
                            text = s.browserLoadFailed,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = err,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                        )
                    }
                }
            }
            // 可见 WebView（浮层重开时 factory 重新 attach 控制器里保留的同一实例）
            AndroidView(
                factory = { _ -> webViewProvider() },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            // 底部装载进度条（loading 时显示，onProgressChanged 驱动数值）
            if (state.loading) {
                LinearProgressIndicator(
                    progress = { (state.progress.coerceIn(0, 100)) / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * 41 轮：智能体步骤时间线——折叠头「已执行 N 步」+ ▸/▾，整条任务默认折叠
 * （流式中自动展开，完成后折叠；用户手动切换按消息 dbId 记忆）。展开后按序渲染每步：
 * Thinking（「思考」单步收起可展开）/ Tool（按 callId 回查 toolCalls 渲染卡片，查不到跳过）/
 * Report（「汇报」单步收起可展开）；流式中最后一步自动展开实时显示内容。
 */
@Composable
private fun AgentStepsTimeline(message: UiMessage) {
    val s = LocalAppStrings.current
    // 45 轮折叠语义（显式化）：流式中强制展开（实时进度）；isStreaming true→false 的完成沿
    // 自动折叠并清除用户覆盖（确保「运行完自动收起」必然生效）；用户手动展开后保持，按 dbId 记忆
    var userOverride by rememberSaveable(message.dbId) { mutableStateOf<Boolean?>(null) }
    var prevStreaming by remember(message.dbId) { mutableStateOf(message.isStreaming) }
    LaunchedEffect(message.isStreaming) {
        if (prevStreaming && !message.isStreaming) userOverride = null
        prevStreaming = message.isStreaming
    }
    val expanded = userOverride ?: message.isStreaming
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .clickable { userOverride = !expanded }
                .padding(vertical = 2.dp),
        ) {
            Text(
                text = if (expanded) "▾" else "▸",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                // 53 轮：Plan 步不计数（运行级计划快照不在时间线渲染，避免完成后计数比运行中多 1）
                text = s.agentStepsHeader(message.steps.count { it !is AgentStep.Plan }),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            // 52 轮：流式期间折叠头同一行追加「已工作 N 秒」运行计时。计时锚点为协调器的运行
            // 起始时刻（runStartedAtElapsed），UI 只按锚点换算——切会话/切后台导致本 Composable
            // 离开组合再回来时，秒数从真实已过时长继续，不会清零重计。仅流式消息显示
            if (message.isStreaming) {
                val anchor = message.runStartedAtElapsed
                if (anchor != null) {
                    var elapsedSeconds by remember(anchor) {
                        mutableIntStateOf(((SystemClock.elapsedRealtime() - anchor) / 1000).toInt().coerceAtLeast(0))
                    }
                    LaunchedEffect(anchor) {
                        while (true) {
                            delay(1000)
                            elapsedSeconds = ((SystemClock.elapsedRealtime() - anchor) / 1000).toInt().coerceAtLeast(0)
                        }
                    }
                    Text(
                        text = " · " + s.agentStepsElapsed(elapsedSeconds),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            message.steps.forEach { step ->
                // 45 轮：思考步骤一律默认折叠（用户要求——运行中也不展开看思考），可点开回看；
                // Tool 步走卡片、Report 步保持平铺，实时进度不受影响
                when (step) {
                    is AgentStep.Thinking -> AgentStepTextBlock(
                        label = s.agentStepThinking,
                        text = step.text,
                        defaultExpanded = false,
                    )
                    is AgentStep.Tool -> {
                        // 详情回查消息的 toolCalls（持久化解码时已丢过一次查不到的步，此处再兜底跳过）
                        message.toolCalls.firstOrNull { it.id == step.callId }?.let { call ->
                            AgentToolCallCard(call = call, running = message.isStreaming && call.success == null)
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                    is AgentStep.Report -> {
                        // 41 轮：末轮 Report 与正文相同 → 跳过（正文就在时间线之后，不重复显示）；
                        // 中间汇报 = 小灰字标题 + Markdown 渲染的正文（不折叠、不半透明）
                        if (step.text != message.text) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = s.agentStepReport,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                                MarkdownText(
                                    content = step.text,
                                    enableHorizontalScroll = false,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                            }
                        }
                    }
                    is AgentStep.Plan -> Unit
                    // 53 轮：运行级计划快照不在时间线渲染（状态栏 chips 是它的显示面），
                    // 此分支仅为 sealed when 穷举兜底
                }
            }
        }
    }
}

/**
 * 45 轮：智能体 ask_user 提问卡片——标题 + 问题正文 + 选项胶囊（点击即提交该选项文本）
 * + 自由输入兜底行（非空校验）。回答后整个交互区替换为「已回答」提示行，
 * 卡片保留片刻，等 coordinator 清除 pendingQuestion 后随 AnimatedVisibility 自然消失。
 * 50 轮：调用处已按「剩余高度 − 主输入栏高度」给本卡 heightIn 上限；键盘弹起空间不足时
 * 内容改走内部 verticalScroll，输入框/提交按钮始终可达——选项胶囊可见时优先展示问题+选项，
 * 输入行获焦（键盘弹出）后延时滚到卡片底部让输入行完整可见。
 */
@Composable
private fun AgentAskCard(
    question: PendingUserQuestion,
    answered: Boolean,
    modifier: Modifier = Modifier,
    onAnswer: (String) -> Unit,
) {
    val s = LocalAppStrings.current
    val tapHaptic = rememberTapHaptic()
    var askInput by remember(question.questionId) { mutableStateOf("") }
    // 选项点击高亮（surfaceVariant → primaryContainer）；提交本身无异步态， answered 由外部判断
    var selectedOption by remember(question.questionId) { mutableStateOf<String?>(null) }
    // 50 轮：内部滚动状态 + 输入行获焦计数（键盘弹起后自动滚到卡片底部）
    val askScrollState = rememberScrollState()
    var inputFocusTick by remember(question.questionId) { mutableStateOf(0) }
    LaunchedEffect(question.questionId) {
        if (question.options.isEmpty()) {
            // 无选项胶囊：自由输入是唯一回答入口，等首帧布局完成后滚到底让输入框初始可见
            delay(150)
            askScrollState.animateScrollTo(askScrollState.maxValue)
        }
    }
    LaunchedEffect(inputFocusTick) {
        if (inputFocusTick > 0) {
            // 键盘弹出动画收尾（卡片高度上限稳定）后再滚到底，输入框/提交按钮完整入视野
            delay(380)
            askScrollState.animateScrollTo(askScrollState.maxValue)
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(askScrollState)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = s.agentAskCardTitle,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = question.prompt,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (answered) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = s.agentAskAnswered,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                if (question.options.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    question.options.forEach { option ->
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = if (selectedOption == option) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = androidx.compose.foundation.BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .clickable {
                                    tapHaptic()
                                    selectedOption = option
                                    onAnswer(option)
                                },
                        ) {
                            Text(
                                text = option,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.OutlinedTextField(
                        value = askInput,
                        onValueChange = { askInput = it },
                        placeholder = { Text(s.agentAskInputHint, style = MaterialTheme.typography.bodyMedium) },
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { if (it.isFocused) inputFocusTick++ },
                    )
                    Spacer(Modifier.width(4.dp))
                    TextButton(
                        enabled = askInput.isNotBlank(),
                        onClick = {
                            tapHaptic()
                            onAnswer(askInput)
                        },
                    ) {
                        Text(s.agentAskSubmit, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

/** 41 轮：时间线单步文本（思考/汇报）——标签行可点击展开；正文半透明小字 + 左侧竖线（样式仿 ReasoningSection）。 */
@Composable
private fun AgentStepTextBlock(label: String, text: String, defaultExpanded: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(defaultExpanded) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
        ) {
            Text(
                text = if (expanded) "▾" else "▸",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            // 左侧竖线 + 半透明小字（与 ReasoningSection 同款视觉）
            Row(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .heightIn(min = 16.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(1.dp)),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 简单骨架占位：两条浅色圆角条，保持加载态布局高度稳定。 */
@Composable
private fun SkeletonBubble() {
    val infiniteTransition = rememberInfiniteTransition(label = "skeleton")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeletonAlpha",
    )
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .height(12.dp)
                .alpha(alpha)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f), RoundedCornerShape(4.dp)),
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth(0.6f)
                .height(12.dp)
                .alpha(alpha)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f), RoundedCornerShape(4.dp)),
        )
    }
}

/** 聊天历史中的图片：展示缩略图，点击放大查看。 */
@Composable
private fun ImageMessageContent(base64: String, modifier: Modifier = Modifier) {
    var showFull by remember { mutableStateOf(false) }
    val bitmap = remember(base64) {
        runCatching {
            val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            // 34 轮：降采样到 ~720px 解码（上传侧上限 1600px，实际按 2 的幂取档，约省 4 倍内存
            // 与解码耗时）——长会话多图滚动时的重组卡顿与内存尖峰主因；保持同步解码不变，
            // 避免占位尺寸逻辑回归
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 720 && bounds.outHeight / (sample * 2) >= 720) {
                sample *= 2
            }
            android.graphics.BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
            )
        }.getOrNull()
    }
    // 解码期间显示同尺寸占位，避免 item 高度从 0 跳变造成列表二次测量抖动
    if (bitmap == null) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)),
        )
        return
    }

    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { showFull = true },
    )

    if (showFull) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showFull = false },
            confirmButton = {},
            text = {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        )
    }
}

/** 联网搜索仅 DeepSeek 支持服务端工具 deepseek_web_search，据此启用搜索开关。 */
/** 按最长边封顶降采样解码（inSampleSize 取 2 的幂），避免全尺寸解码大照片 OOM。
 *  35 轮修正：原先要求宽高同时 ≥ 目标，相机照片宽高比与屏幕不一致时循环一次都不执行
 *  （横拍照片在竖屏上 12MP 全尺寸解码 ≈ 48MB）。 */
internal fun decodeDownsampledBitmap(path: String, targetW: Int, targetH: Int): android.graphics.Bitmap? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val targetMax = maxOf(targetW, targetH, 1280)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= targetMax) {
        sample *= 2
    }
    return android.graphics.BitmapFactory.decodeFile(
        path,
        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
    )
}

internal fun isDeepSeekConfig(config: com.bamboomosaic.llmchat.core.domain.ApiConfig?): Boolean =
    config != null && (
        config.provider.equals("deepseek", ignoreCase = true) ||
            config.baseUrl.contains("deepseek", ignoreCase = true)
        )

/** 29 轮：通义千问配置识别（provider=qwen 或 DashScope 域名）——Qwen 朗读取其 key。 */
internal fun isQwenConfig(config: com.bamboomosaic.llmchat.core.domain.ApiConfig?): Boolean =
    config != null && (
        config.provider.equals("qwen", ignoreCase = true) ||
            config.baseUrl.contains("dashscope", ignoreCase = true)
        )

/** 29 轮：智谱 GLM 配置识别（provider=glm 或 bigmodel 域名）——GLM 朗读取其 key。 */
internal fun isGlmConfig(config: com.bamboomosaic.llmchat.core.domain.ApiConfig?): Boolean =
    config != null && (
        config.provider.equals("glm", ignoreCase = true) ||
            config.baseUrl.contains("bigmodel", ignoreCase = true)
        )

/**
 * 23 轮：会话内搜索结果条目——轻量纯文本（不做 Markdown 解析），关键词高亮。
 */
@Composable
private fun SearchMessageItem(text: String, query: String, role: MessageRole) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                text = when (role) {
                    MessageRole.USER -> "👤"
                    MessageRole.ASSISTANT -> "🤖"
                    else -> "⚙"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildHighlightedText(text, query),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** 23 轮：命中关键词加高亮背景的 AnnotatedString（大小写不敏感）。 */
private fun buildHighlightedText(text: String, query: String): androidx.compose.ui.text.AnnotatedString {
    if (query.isBlank()) return androidx.compose.ui.text.AnnotatedString(text)
    val highlight = androidx.compose.ui.text.SpanStyle(
        background = androidx.compose.ui.graphics.Color(0x66FFD54F),
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
    )
    return androidx.compose.ui.text.buildAnnotatedString {
        var cursor = 0
        val lowerText = text.lowercase()
        val lowerQuery = query.lowercase()
        while (cursor < text.length) {
            val hit = lowerText.indexOf(lowerQuery, cursor)
            if (hit < 0) {
                append(text.substring(cursor))
                break
            }
            append(text.substring(cursor, hit))
            pushStyle(highlight)
            append(text.substring(hit, hit + query.length))
            pop()
            cursor = hit + query.length
        }
    }
}
