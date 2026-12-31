package com.bamboomosaic.llmchat.feature.chat

import kotlinx.coroutines.launch

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.bamboomosaic.llmchat.core.domain.ApiConfig
import com.bamboomosaic.llmchat.core.domain.ChatModes
import com.bamboomosaic.llmchat.core.domain.AppLanguage
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.core.domain.Conversation
import com.bamboomosaic.llmchat.core.domain.Providers
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings

private enum class SettingsPage { HOME, API, PREFERENCES, EXEC_ENV, WORKSPACES, APPEARANCE, LANGUAGE, AGENT, SKILL_MANAGE, MODE_MANAGE, OTHER, TTS, ARCHIVED, TUTORIAL, ABOUT, LOCAL_MODEL }

private fun SettingsPage.parentPage(): SettingsPage = when (this) {
    // 47 轮：工作区管理 / 执行环境改为「智能体设置」子页；48 轮：技能 / 模式管理同级子页
    SettingsPage.EXEC_ENV -> SettingsPage.AGENT
    // 62 轮：本地模型是 HOME 同级页
    SettingsPage.LOCAL_MODEL -> SettingsPage.HOME
    SettingsPage.WORKSPACES -> SettingsPage.AGENT
    SettingsPage.SKILL_MANAGE -> SettingsPage.AGENT
    SettingsPage.MODE_MANAGE -> SettingsPage.AGENT
    SettingsPage.TTS -> SettingsPage.OTHER
    else -> SettingsPage.HOME
}

private fun isForwardSettingsTransition(from: SettingsPage, to: SettingsPage): Boolean =
    (from == SettingsPage.HOME && to != SettingsPage.HOME) ||
        // 47 轮：主页顺序 语言设置 → 智能体设置 → 偏好设置
        (from == SettingsPage.LANGUAGE && to == SettingsPage.AGENT) ||
        (from == SettingsPage.AGENT && to == SettingsPage.PREFERENCES) ||
        (from == SettingsPage.AGENT && to == SettingsPage.WORKSPACES) ||
        (from == SettingsPage.AGENT && to == SettingsPage.EXEC_ENV) ||
        // 48 轮：智能体设置 → 技能管理 / 模式管理
        (from == SettingsPage.AGENT && to == SettingsPage.SKILL_MANAGE) ||
        (from == SettingsPage.AGENT && to == SettingsPage.MODE_MANAGE) ||
        (from == SettingsPage.OTHER && to == SettingsPage.TTS)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDialog(
    settings: AppSettings,
    archivedConversations: List<Conversation>,
    apiConfigs: List<ApiConfig>,
    onSaveConfig: (ApiConfig) -> Unit,
    onValidateConfig: suspend (ApiConfig) -> Result<Unit>,
    onDeleteConfig: (Long) -> Unit,
    onSetDefaultConfig: (Long) -> Unit,
    onSetProvider: (String) -> Unit,
    onSetBaseUrl: (String) -> Unit,
    onSetApiKey: (String) -> Unit,
    onSetModel: (String) -> Unit,
    onSetDefaultModeId: (String) -> Unit,
    onSetContextInjectionEnabled: (Boolean) -> Unit,
    /** 60 轮：按钮点击震动反馈开关。 */
    onSetHapticFeedbackEnabled: (Boolean) -> Unit,
    onSetTokenSavingLevel: (Int) -> Unit,
    onSetSearchEnabled: (Boolean) -> Unit,
    onSetUserNickname: (String) -> Unit,
    /** 37 轮：Agent 试点设置。 */
    onSetAgentEnabled: (Boolean) -> Unit,
    onSetAgentMaxIterations: (Int) -> Unit,
    /** 58 轮：有头浏览器开关（browser_read 路由到可见 WebView 实时执行）。 */
    onSetHeadedBrowserEnabled: (Boolean) -> Unit = {},
    /** 61 轮：有头浏览器自动弹出开关（默认关——经「浏览器」chip 手动调出）。 */
    onSetHeadedBrowserAutoShow: (Boolean) -> Unit = {},
    // ===== 40 轮：工作区存储位置 =====
    /** 当前工作区存储位置（"private" / "public"）。 */
    workspaceLocation: String,
    /** public 档是否已授权（所有文件访问 / 旧版读权限）。 */
    publicStorageGranted: Boolean,
    /** 切换工作区存储位置并迁移旧根下的工作区。 */
    onSetWorkspaceLocationAndMigrate: (String) -> Unit,
    /** 导出当前工作区（SAF zip，ChatScreen 持有 launcher）。 */
    onExportWorkspace: () -> Unit,
    /** 拉起系统「所有文件访问」授权页（ChatScreen 实现）。 */
    onRequestPublicStorage: () -> Unit,
    // ===== 45 轮：工作区管理三级页 =====
    workspaceSummaries: List<WorkspaceSummary> = emptyList(),
    currentWorkspaceName: String = "",
    onRefreshWorkspaces: () -> Unit = {},
    onLoadWorkspaceFiles: suspend (String) -> List<WorkspaceFileEntry> = { emptyList() },
    onReadWorkspaceFilePreview: suspend (String, String) -> WorkspaceFilePreview? = { _, _ -> null },
    onCloneWorkspace: (String, String) -> Unit = { _, _ -> },
    onDeleteWorkspace: (String) -> Unit = {},
    onExportNamedWorkspace: (String) -> Unit = {},
    onImportWorkspace: () -> Unit = {},
    // ===== 47 轮：智能体设置页——用户自定义模式管理 =====
    /** 用户自定义智能体模式（save_agent_mode 创建）。 */
    userAgentModes: List<com.bamboomosaic.llmchat.core.domain.UserAgentMode> = emptyList(),
    /** 删除一个用户自定义模式。 */
    onDeleteUserAgentMode: (String) -> Unit = {},
    // ===== 48 轮：技能管理 / 模式管理三级页 =====
    /** 技能管理页条目（内置 + 导入技能快照）。 */
    skillManageEntries: List<ChatViewModel.SkillEntry> = emptyList(),
    /** 导出一个技能（SAF launcher 在 ChatScreen 持有）。 */
    onExportSkill: (String) -> Unit = {},
    /** 删除一个导入技能。 */
    onDeleteSkill: (String) -> Unit = {},
    /** 导出一个用户自定义模式（SAF launcher 在 ChatScreen 持有）。 */
    onExportMode: (String) -> Unit = {},
    // ===== 45 轮：执行环境（Termux 开通 + SSH 主机管理）=====
    /** 本机是否已安装 Termux（宿主 remember 计算一次传入）。 */
    termuxInstalled: Boolean = false,
    /** SSH 主机列表（读出即明文）。 */
    sshHosts: List<com.bamboomosaic.llmchat.core.domain.SshHostConfig> = emptyList(),
    /** 最近一次 Termux/SSH 连通性测试结果（成功/失败文本；null = 无）。 */
    execEnvTestResult: String? = null,
    onSaveSshHost: (com.bamboomosaic.llmchat.core.domain.SshHostConfig) -> Unit = {},
    onDeleteSshHost: (String) -> Unit = {},
    onTestSshHost: (com.bamboomosaic.llmchat.core.domain.SshHostConfig) -> Unit = {},
    onOpenTermux: () -> Unit = {},
    onTestTermux: () -> Unit = {},
    // ===== 62 轮：本地模型管理页 =====
    /** 设备是否支持本地引擎（ABI 预判；不支持时隐藏菜单行）。 */
    localEngineSupported: Boolean = false,
    /** 本地模型注册表。 */
    localModels: List<com.bamboomosaic.llmchat.core.domain.LocalModelInfo> = emptyList(),
    /** 本地引擎状态（null = 无引擎绑定）。 */
    localEngineState: com.bamboomosaic.llmchat.core.domain.LocalEngineState? = null,
    localLoadedModelId: String? = null,
    localImportState: ChatViewModel.LocalImportState? = null,
    localDeviceStatus: ChatViewModel.LocalDeviceStatus? = null,
    onImportLocalModel: () -> Unit = {},
    onCancelLocalImport: () -> Unit = {},
    onSetLocalLlmEnabled: (Boolean) -> Unit = {},
    onSelectLocalModel: (String) -> Unit = {},
    onSetLocalLlmContextSize: (Int) -> Unit = {},
    onLoadLocalModel: () -> Unit = {},
    onUnloadLocalModel: () -> Unit = {},
    onDeleteLocalModel: (String) -> Unit = {},
    onClearLocalImportDone: () -> Unit = {},
    onSetCompressSummaryLimit: (Int) -> Unit,
    onSetGlassLevel: (Int) -> Unit,
    onSetTtsEnabled: (Boolean) -> Unit,
    onSetTtsVoice: (String) -> Unit,
    onSetTtsAutoRead: (Boolean) -> Unit,
    onSetTtsProvider: (String) -> Unit,
    onSetTtsVoiceQwen: (String) -> Unit,
    onSetTtsVoiceGlm: (String) -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onDownloadLatest: () -> Unit,
    onSetColorPreset: (String) -> Unit,
    onSetFollowSystemTheme: (Boolean) -> Unit,
    onSetBackgroundImage: (String) -> Unit,
    /** 36 轮：选图后经 VM 拷贝入私有目录（生命周期安全 + 三语失败提示）。 */
    onImportBackgroundImage: (android.net.Uri) -> Unit,
    /** 32 轮：导出本地崩溃日志。 */
    onExportCrashLogs: () -> Unit,
    /** 31 轮：当前预设流光背景 ID（空 = 无）。 */
    backgroundPreset: String,
    onSetBackgroundPreset: (String) -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onSetAutoCompressEnabled: (Boolean) -> Unit,
    onRestoreConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    // 20 轮：平板/横屏（宽屏）双栏布局；手机保持单栏
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    var page by remember { mutableStateOf(if (wide) SettingsPage.API else SettingsPage.HOME) }
    // 22 轮：切页动画飞行锁——过渡期间忽略新的切页点击，修复快速连点导致页面"卡没消失"
    var pageAnimating by remember { mutableStateOf(false) }
    fun go(p: SettingsPage) {
        if (pageAnimating || p == page) return
        pageAnimating = true
        page = p
    }
    LaunchedEffect(page) {
        if (pageAnimating) {
            kotlinx.coroutines.delay(240)
            pageAnimating = false
        }
    }

    val title = when (page) {
        SettingsPage.HOME -> s.settings
        SettingsPage.API -> s.apiConfig
        SettingsPage.APPEARANCE -> s.appearance
        SettingsPage.LANGUAGE -> s.languageSetting
        SettingsPage.AGENT -> s.agentSettingsTitle
        SettingsPage.SKILL_MANAGE -> s.skillManageTitle
        SettingsPage.MODE_MANAGE -> s.agentModeManageTitle
        SettingsPage.PREFERENCES -> s.preferencesSetting
        SettingsPage.EXEC_ENV -> s.execEnvTitle
        SettingsPage.LOCAL_MODEL -> s.localModelTitle
        SettingsPage.WORKSPACES -> s.workspaceManageTitle
        SettingsPage.OTHER -> s.otherSettings
        SettingsPage.TTS -> s.ttsSection
        SettingsPage.ARCHIVED -> s.archivedConversations
        SettingsPage.TUTORIAL -> s.tutorialLabel
        SettingsPage.ABOUT -> s.about
    }

    // 20 轮：页面内容统一抽出（按参数渲染，切页动画的双帧需要各自渲染各自的目标页）
    val pageContent: @Composable (SettingsPage) -> Unit = { p ->
        when (p) {
            SettingsPage.HOME -> HomePage(
                s = s,
                selected = if (wide) p else null,
                onApi = { go(SettingsPage.API) },
                onAppearance = { go(SettingsPage.APPEARANCE) },
                onLanguage = { go(SettingsPage.LANGUAGE) },
                localModelEntryVisible = localEngineSupported,
                onLocalModel = { go(SettingsPage.LOCAL_MODEL) },
                onAgent = { go(SettingsPage.AGENT) },
                onPreferences = { go(SettingsPage.PREFERENCES) },
                onOther = { go(SettingsPage.OTHER) },
                onArchived = { go(SettingsPage.ARCHIVED) },
                onTutorial = { go(SettingsPage.TUTORIAL) },
                onAbout = { go(SettingsPage.ABOUT) },
            )

            SettingsPage.API -> ApiConfigListPage(
                configs = apiConfigs,
                onSave = onSaveConfig,
                onValidateConfig = onValidateConfig,
                onDelete = onDeleteConfig,
                onSetDefault = onSetDefaultConfig,
            )

            SettingsPage.AGENT -> AgentSettingsPage(
                settings = settings,
                onSetAgentEnabled = onSetAgentEnabled,
                onSetAgentMaxIterations = onSetAgentMaxIterations,
                onSetHeadedBrowserEnabled = onSetHeadedBrowserEnabled,
                onSetHeadedBrowserAutoShow = onSetHeadedBrowserAutoShow,
                workspaceLocation = workspaceLocation,
                publicStorageGranted = publicStorageGranted,
                onSetWorkspaceLocationAndMigrate = onSetWorkspaceLocationAndMigrate,
                onExportWorkspace = onExportWorkspace,
                onRequestPublicStorage = onRequestPublicStorage,
                onOpenWorkspaceManage = {
                    onRefreshWorkspaces()
                    go(SettingsPage.WORKSPACES)
                },
                onOpenExecEnv = { go(SettingsPage.EXEC_ENV) },
                onOpenSkillManage = { go(SettingsPage.SKILL_MANAGE) },
                onOpenModeManage = { go(SettingsPage.MODE_MANAGE) },
            )

            SettingsPage.SKILL_MANAGE -> SkillManagePage(
                entries = skillManageEntries,
                onExport = onExportSkill,
                onDelete = onDeleteSkill,
            )

            SettingsPage.MODE_MANAGE -> ModeManagePage(
                modes = userAgentModes,
                onExport = onExportMode,
                onDelete = onDeleteUserAgentMode,
            )

            SettingsPage.PREFERENCES -> PreferencesPage(
                settings = settings,
                onSetDefaultModeId = onSetDefaultModeId,
                onSetContextInjectionEnabled = onSetContextInjectionEnabled,
                onSetHapticFeedbackEnabled = onSetHapticFeedbackEnabled,
                onSetUserNickname = onSetUserNickname,
            )

            SettingsPage.WORKSPACES -> {
                LaunchedEffect(Unit) { onRefreshWorkspaces() }
                WorkspaceManagePage(
                    workspaces = workspaceSummaries,
                    currentWorkspaceName = currentWorkspaceName,
                    onImportWorkspace = onImportWorkspace,
                    onCloneWorkspace = onCloneWorkspace,
                    onExportWorkspace = onExportNamedWorkspace,
                    onDeleteWorkspace = onDeleteWorkspace,
                    onLoadFiles = onLoadWorkspaceFiles,
                    onReadFilePreview = onReadWorkspaceFilePreview,
                )
            }

            SettingsPage.EXEC_ENV -> ExecEnvPage(
                termuxInstalled = termuxInstalled,
                testResult = execEnvTestResult,
                sshHosts = sshHosts,
                onOpenTermux = onOpenTermux,
                onTestTermux = onTestTermux,
                onSaveHost = onSaveSshHost,
                onDeleteHost = onDeleteSshHost,
                onTestHost = onTestSshHost,
            )

            // 62 轮：本地模型管理页
            SettingsPage.LOCAL_MODEL -> LocalModelPage(
                supported = localEngineSupported,
                models = localModels,
                enabled = settings.localLlmEnabled,
                selectedModelId = settings.localLlmModelId,
                contextSize = settings.localLlmContextSize,
                engineState = localEngineState,
                loadedModelId = localLoadedModelId,
                importState = localImportState,
                deviceStatus = localDeviceStatus,
                onImportModel = onImportLocalModel,
                onCancelImport = onCancelLocalImport,
                onSetEnabled = onSetLocalLlmEnabled,
                onSelectModel = onSelectLocalModel,
                onSetContextSize = onSetLocalLlmContextSize,
                onLoadModel = onLoadLocalModel,
                onUnloadModel = onUnloadLocalModel,
                onDeleteModel = onDeleteLocalModel,
                onClearImportDone = onClearLocalImportDone,
            )

                        SettingsPage.APPEARANCE -> AppearancePage(
                            colorPreset = settings.colorPreset,
                            followSystemTheme = settings.followSystemTheme,
                            onSetFollowSystemTheme = onSetFollowSystemTheme,
                            glassLevel = settings.glassLevel,
                            onSetGlassLevel = onSetGlassLevel,
                            onSetColorPreset = onSetColorPreset,
                            backgroundImageUri = settings.backgroundImageUri,
                            onSetBackgroundImage = onSetBackgroundImage,
                            onImportBackgroundImage = onImportBackgroundImage,
                            backgroundPreset = settings.backgroundPreset,
                            onSetBackgroundPreset = onSetBackgroundPreset,
                        )

            SettingsPage.LANGUAGE -> LanguagePage(
                language = settings.language,
                onSetLanguage = onSetLanguage,
            )

            SettingsPage.OTHER -> OtherPage(
                settings = settings,
                onSetTokenSavingLevel = onSetTokenSavingLevel,
                onSetSearchEnabled = onSetSearchEnabled,
                onSetAutoCompressEnabled = onSetAutoCompressEnabled,
                onSetCompressSummaryLimit = onSetCompressSummaryLimit,
                onExportBackup = onExportBackup,
                onImportBackup = onImportBackup,
                onOpenTtsPage = { go(SettingsPage.TTS) },
            )

            SettingsPage.TTS -> TtsPage(
                settings = settings,
                onSetTtsEnabled = onSetTtsEnabled,
                onSetTtsVoice = onSetTtsVoice,
                onSetTtsAutoRead = onSetTtsAutoRead,
                onSetTtsProvider = onSetTtsProvider,
                onSetTtsVoiceQwen = onSetTtsVoiceQwen,
                onSetTtsVoiceGlm = onSetTtsVoiceGlm,
            )

            SettingsPage.ARCHIVED -> ArchivedPage(
                conversations = archivedConversations,
                onRestore = onRestoreConversation,
                onDelete = onDeleteConversation,
            )

            SettingsPage.TUTORIAL -> TutorialPage()

            SettingsPage.ABOUT -> AboutPage(
                onDownloadLatest = onDownloadLatest,
                onExportCrashLogs = onExportCrashLogs,
            )
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        // 24 轮：玻璃外壳（快照背景 + 表面染色 + 细边框；关闭时为普通 Surface）
        GlassDialogShell(
            modifier = Modifier
                .fillMaxWidth(if (wide) 0.85f else 0.94f)
                .fillMaxHeight(0.75f),
        ) {
            if (wide) {
                // 宽屏双栏：左侧一级菜单常驻，右侧二级内容
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = s.settings,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp),
                        )
                        TextButton(onClick = onDismiss) { Text(s.cancel) }
                        Spacer(Modifier.width(8.dp))
                    }
                    HorizontalDivider()
                    Row(Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier
                                .width(210.dp)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 8.dp),
                        ) {
                            val sidebarSelected = when (page) {
                                SettingsPage.HOME -> null
                                SettingsPage.EXEC_ENV -> SettingsPage.AGENT
                                SettingsPage.WORKSPACES -> SettingsPage.AGENT
                                SettingsPage.SKILL_MANAGE -> SettingsPage.AGENT
                                SettingsPage.MODE_MANAGE -> SettingsPage.AGENT
                                SettingsPage.TTS -> SettingsPage.OTHER
                                else -> page
                            }
                            HomePage(
                                s = s,
                                selected = sidebarSelected,
                                onApi = { go(SettingsPage.API) },
                                onAppearance = { go(SettingsPage.APPEARANCE) },
                                onLanguage = { go(SettingsPage.LANGUAGE) },
                                // 62 轮：宽屏侧栏同款入口（漏传会静默退化为 no-op 默认参数——
                                // 行可见但点击无响应，首装 e2e 实锤过）
                                localModelEntryVisible = localEngineSupported,
                                onLocalModel = { go(SettingsPage.LOCAL_MODEL) },
                                onAgent = { go(SettingsPage.AGENT) },
                                onPreferences = { go(SettingsPage.PREFERENCES) },
                                onOther = { go(SettingsPage.OTHER) },
                                onArchived = { go(SettingsPage.ARCHIVED) },
                                onTutorial = { go(SettingsPage.TUTORIAL) },
                                onAbout = { go(SettingsPage.ABOUT) },
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                        // 35 轮：双栏右侧内容补切页动画——原先仅手机单栏有（AnimatedContent
                        // 滑入+淡入淡出），平板/横屏双栏与桌面端切换无过渡直接跳变
                        AnimatedContent(
                            modifier = Modifier.weight(1f),
                            targetState = page,
                            transitionSpec = {
                                val forward = isForwardSettingsTransition(initialState, targetState)
                                val fade = androidx.compose.animation.core.tween<Float>(durationMillis = 120)
                                if (forward) {
                                    (slideInHorizontally { it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
                                } else {
                                    (slideInHorizontally { -it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
                                }
                            },
                            label = "settingsPageWide",
                        ) { target ->
                            Column(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                            ) {
                                if (target == SettingsPage.WORKSPACES || target == SettingsPage.TTS ||
                                    target == SettingsPage.EXEC_ENV ||
                                    target == SettingsPage.SKILL_MANAGE || target == SettingsPage.MODE_MANAGE
                                ) {
                                    val parent = target.parentPage()
                                    val parentLabel = when (parent) {
                                        SettingsPage.AGENT -> s.agentSettingsTitle
                                        SettingsPage.OTHER -> s.otherSettings
                                        else -> s.preferencesSetting
                                    }
                                    TextButton(
                                        onClick = { go(parent) },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                                    ) {
                                        Text("← $parentLabel")
                                    }
                                    Spacer(Modifier.height(4.dp))
                                }
                                pageContent(target)
                            }
                        }
                    }
                }
            } else {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        if (page != SettingsPage.HOME) {
                            TextButton(onClick = { go(page.parentPage()) }) { Text("←") }
                        } else {
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        // 二级页面只保留左上角「←」返回，不再显示「取消」，避免出现两个返回入口
                        if (page == SettingsPage.HOME) {
                            TextButton(onClick = onDismiss) { Text(s.cancel) }
                        } else {
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                    HorizontalDivider()

                    // 20 轮：页面切换动画——新页从右滑入，旧页原地快速淡出（避免滑动残影）
                    // 22 轮：进出淡入淡出统一 120ms，避免过渡中段整体透明度过低看起来"消失"
                    AnimatedContent(
                        targetState = page,
                        transitionSpec = {
                            val forward = isForwardSettingsTransition(initialState, targetState)
                            val fade = androidx.compose.animation.core.tween<Float>(durationMillis = 120)
                            if (forward) {
                                (slideInHorizontally { it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
                            } else {
                                (slideInHorizontally { -it / 4 } + fadeIn(fade)) togetherWith fadeOut(fade)
                            }
                        },
                        label = "settingsPage",
                    ) { target ->
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        ) {
                            pageContent(target)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomePage(
    s: com.bamboomosaic.llmchat.feature.chat.i18n.AppStrings,
    /** 62 轮：本地模型菜单行可见性（ABI 不支持时隐藏入口）。 */
    localModelEntryVisible: Boolean = true,
    onLocalModel: () -> Unit = {},
    selected: SettingsPage? = null,
    onApi: () -> Unit,
    onAppearance: () -> Unit,
    onLanguage: () -> Unit,
    /** 47 轮：智能体设置独立页（语言设置与偏好设置之间）。 */
    onAgent: () -> Unit,
    onPreferences: () -> Unit,
    onOther: () -> Unit,
    onArchived: () -> Unit,
    onTutorial: () -> Unit,
    onAbout: () -> Unit,
) {
    MenuRow(s.apiConfig, onApi, selected == SettingsPage.API)
    MenuRow(s.appearance, onAppearance, selected == SettingsPage.APPEARANCE)
    MenuRow(s.languageSetting, onLanguage, selected == SettingsPage.LANGUAGE)
    // 62 轮：本地模型（1.2.0 本地 LLM 入口；ABI 不支持时隐藏）
    if (localModelEntryVisible) {
        MenuRow(s.localModelTitle, onLocalModel, selected == SettingsPage.LOCAL_MODEL)
    }
    // 47 轮：智能体设置——语言设置与偏好设置之间
    MenuRow(s.agentSettingsTitle, onAgent, selected == SettingsPage.AGENT)
    MenuRow(s.preferencesSetting, onPreferences, selected == SettingsPage.PREFERENCES)
    MenuRow(s.otherSettings, onOther, selected == SettingsPage.OTHER)
    MenuRow(s.archivedConversations, onArchived, selected == SettingsPage.ARCHIVED)
    // 26 轮：使用教程——置于【恢复对话】和【关于】之间
    MenuRow(s.tutorialLabel, onTutorial, selected == SettingsPage.TUTORIAL)
    MenuRow(s.about, onAbout, selected == SettingsPage.ABOUT)
}

/** 已归档会话：点右侧「恢复」放回侧边栏，或「删除」永久删除（二次确认）。 */
@Composable
private fun ArchivedPage(
    conversations: List<Conversation>,
    onRestore: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val s = LocalAppStrings.current
    var deleteTarget by remember { mutableStateOf<Conversation?>(null) }

    if (conversations.isEmpty()) {
        Text(
            text = s.noArchivedConversations,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        return
    }
    conversations.forEach { conversation ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = conversation.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { onRestore(conversation.id) }) { Text(s.restore) }
            TextButton(onClick = { deleteTarget = conversation }) {
                Text(s.delete, color = MaterialTheme.colorScheme.error)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }

    deleteTarget?.let { target ->
        // 30 轮：换 GlassAlertDialog——卡片内轻毛玻璃，窗口外完全透明
        GlassAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(s.deleteConfirmTitle) },
            text = { Text(target.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(target.id)
                    deleteTarget = null
                }) { Text(s.delete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(s.cancel) }
            },
        )
    }
}

/** 47 轮：改为 internal——AgentSettingsPage（智能体设置页）复用同一菜单行样式。 */
@Composable
internal fun MenuRow(label: String, onClick: () -> Unit, selected: Boolean = false) {
    val interaction = androidx.compose.foundation.interaction.MutableInteractionSource()
    // 60 轮：设置导航行统一轻滴答触感（本组件被设置主页/智能体设置页复用）
    val menuHaptic = rememberTapHaptic(HapticKind.MENU)
    Row(
        modifier = Modifier
            .pressScale(interaction, 0.985f)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClick = {
                    menuHaptic()
                    onClick()
                },
            )
            .padding(horizontal = 10.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text("›", style = MaterialTheme.typography.titleLarge)
    }
}

/** API 配置列表页：新增 / 编辑 / 删除 / 设为默认。 */
@Composable
private fun ApiConfigListPage(
    configs: List<ApiConfig>,
    onSave: (ApiConfig) -> Unit,
    onValidateConfig: suspend (ApiConfig) -> Result<Unit>,
    onDelete: (Long) -> Unit,
    onSetDefault: (Long) -> Unit,
) {
    val s = LocalAppStrings.current
    var editing by remember { mutableStateOf<ApiConfig?>(null) }
    var adding by remember { mutableStateOf(false) }
    var menuTarget by remember { mutableStateOf<ApiConfig?>(null) }
    var deleteTarget by remember { mutableStateOf<ApiConfig?>(null) }
    // 61 轮：新增配置为大按钮——重击触感
    val heavyHaptic = rememberTapHaptic(HapticKind.HEAVY)

    Button(onClick = {
        heavyHaptic()
        adding = true
    }, modifier = Modifier.fillMaxWidth()) {
        Text(s.addConfig)
    }

    Spacer(Modifier.height(12.dp))

    configs.forEach { config ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = config.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (config.isDefault) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = s.defaultLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = config.model,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // 35 轮修正：菜单锚进每一行自己的 Box——原先挂在整列末尾，配置多时菜单弹在列表
            // 底部/屏幕边缘，远离被点的 ⋯ 按钮
            Box {
                TextButton(onClick = { menuTarget = config }) { Text("⋯") }
                if (menuTarget == config) {
                    DropdownMenu(
                        expanded = true,
                        onDismissRequest = { menuTarget = null },
                    ) {
                        DropdownMenuItem(
                            text = { Text(s.edit) },
                            onClick = { editing = config; menuTarget = null },
                        )
                        if (!config.isDefault) {
                            DropdownMenuItem(
                                text = { Text(s.setDefault) },
                                onClick = { onSetDefault(config.id); menuTarget = null },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(s.delete, color = MaterialTheme.colorScheme.error) },
                            onClick = { deleteTarget = config; menuTarget = null },
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }

    if (configs.isEmpty()) {
        Text(
            text = s.noConfig,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp),
        )
    }

    // 新增 / 编辑弹窗
    if (adding || editing != null) {
        ConfigEditDialog(
            initial = editing,
            onValidateConfig = onValidateConfig,
            onSave = { draft ->
                onSave(draft)
                adding = false
                editing = null
            },
            onDismiss = {
                adding = false
                editing = null
            },
        )
    }

    // 删除确认
    deleteTarget?.let { config ->
        // 30 轮：换 GlassAlertDialog——卡片内轻毛玻璃，窗口外完全透明
        GlassAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(s.deleteConfirmTitle) },
            text = { Text(config.name) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(config.id)
                    deleteTarget = null
                }) { Text(s.delete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(s.cancel) }
            },
        )
    }
}

/** 配置编辑弹窗：保留供应商联动逻辑。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfigEditDialog(
    initial: ApiConfig?,
    onSave: (ApiConfig) -> Unit,
    onValidateConfig: suspend (ApiConfig) -> Result<Unit>,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    // 新建配置默认 DeepSeek + deepseek-flash（新手友好）；编辑已有配置时用原值
    val defaultProvider = "deepseek"
    val defaultPreset = Providers.find(defaultProvider)
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var provider by remember { mutableStateOf(initial?.provider ?: defaultProvider) }
    var baseUrl by remember { mutableStateOf(initial?.baseUrl ?: defaultPreset.baseUrl) }
    var apiKey by remember { mutableStateOf(initial?.apiKey ?: "") }
    var model by remember { mutableStateOf(initial?.model ?: "deepseek-flash") }
    var supportReasoning by remember {
        mutableStateOf(initial?.supportReasoning ?: defaultPreset.supportReasoning)
    }

    var providerExpanded by remember { mutableStateOf(false) }
    var modelExpanded by remember { mutableStateOf(false) }
    var validating by remember { mutableStateOf(false) }
    // 高级选项：留空 = 不限（用全局默认）
    var advExpanded by remember { mutableStateOf(false) }
    var maxContext by remember(initial) {
        mutableStateOf(initial?.maxContextTokens?.toString().orEmpty())
    }
    var maxOutput by remember(initial) {
        mutableStateOf(initial?.maxOutputTokens?.toString().orEmpty())
    }
    val preset = Providers.find(provider)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun buildConfig() = ApiConfig(
        id = initial?.id ?: 0L,
        // 35 轮修正：回退名接入三语（原硬编码简中）
        name = name.ifBlank { model.ifBlank { s.unnamedConfig } },
        provider = provider,
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        supportReasoning = supportReasoning,
        isDefault = initial?.isDefault ?: false,
        // 35 轮修正：限额钳制到合理区间——超长数字 toIntOrNull() 返回 null 会被静默存成
        // 「不限」，重开弹窗显示为空，用户设的限额丢失
        maxContextTokens = maxContext.toIntOrNull()?.coerceIn(1024, 10_000_000),
        maxOutputTokens = maxOutput.toIntOrNull()?.coerceIn(16, 100_000),
    )

    Dialog(onDismissRequest = onDismiss) {
        // 30 轮：换 GlassDialogShell——卡片内轻毛玻璃 + 细边框，窗口外完全透明
        GlassDialogShell(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .wideDialogMax(440.dp)
                .heightIn(max = 560.dp),
        ) {
            Column(modifier = Modifier.padding(top = 16.dp)) {
                Text(s.editConfig, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
                Spacer(Modifier.height(4.dp))
                // 表单区域可滚动
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(s.configName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(12.dp))
                ExposedDropdownMenuBox(
                    expanded = providerExpanded,
                    onExpandedChange = { providerExpanded = it },
                ) {
                    OutlinedTextField(
                        value = if (preset.id == Providers.CUSTOM) s.custom else preset.displayName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(s.provider) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = providerExpanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(),
                    )
                    ExposedDropdownMenu(
                        expanded = providerExpanded,
                        onDismissRequest = { providerExpanded = false },
                    ) {
                        Providers.all.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(if (p.id == Providers.CUSTOM) s.custom else p.displayName) },
                                onClick = {
                                    provider = p.id
                                    if (p.baseUrl.isNotEmpty()) baseUrl = p.baseUrl
                                    if (p.models.isNotEmpty()) model = p.models.first()
                                    supportReasoning = p.supportReasoning
                                    providerExpanded = false
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text(s.baseUrl) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(s.apiKey) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(12.dp))
                if (preset.models.isNotEmpty()) {
                    ExposedDropdownMenuBox(
                        expanded = modelExpanded,
                        onExpandedChange = { modelExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = model,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(s.model) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelExpanded) },
                            modifier = Modifier.fillMaxWidth().menuAnchor(),
                        )
                        ExposedDropdownMenu(
                            expanded = modelExpanded,
                            onDismissRequest = { modelExpanded = false },
                        ) {
                            preset.models.forEach { m ->
                                DropdownMenuItem(
                                    text = { Text(m) },
                                    onClick = { model = m; modelExpanded = false },
                                )
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text(s.modelHint) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // 高级选项：支持思考 + 最大上下文/最大输出（仅对本配置生效）
                TextButton(onClick = { advExpanded = !advExpanded }) {
                    Text((if (advExpanded) "▾ " else "▸ ") + s.advancedOptions)
                }
                if (advExpanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(s.supportReasoning, style = MaterialTheme.typography.bodyLarge)
                        HapticSwitch(checked = supportReasoning, onCheckedChange = { supportReasoning = it })
                    }
                    OutlinedTextField(
                        value = maxContext,
                        onValueChange = { maxContext = it.filter { c -> c.isDigit() } },
                        label = { Text(s.maxContext) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = maxOutput,
                        onValueChange = { maxOutput = it.filter { c -> c.isDigit() } },
                        label = { Text(s.maxOutput) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                }
                Spacer(Modifier.height(8.dp))
                } // 滚动表单区结束

                // 底部固定操作区（阴影悬浮，始终可见）
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 12.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    // 验证配置：发极短测试请求，成功自动保存，失败提示具体错误（与引导页一致）
                    if (validating) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    } else {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    validating = true
                                    val result = onValidateConfig(buildConfig())
                                    validating = false
                                    val msg = result.fold(
                                        onSuccess = { s.configSuccess },
                                        onFailure = { e ->
                                            e.message?.takeIf { it.isNotBlank() } ?: s.configFail
                                        },
                                    )
                                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                                    if (result.isSuccess) {
                                        onSave(buildConfig())
                                        onDismiss()
                                    }
                                }
                            },
                        ) { Text(s.verifyConfig) }
                    }
                    TextButton(onClick = onDismiss) { Text(s.cancel) }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onSave(buildConfig()) }) { Text(s.save) }
                    }
                }
            }
        }
    }
}

/** 其他设置：联网搜索、省 Token 档位、自动压缩上下文。 */
@Composable
private fun OtherPage(
    settings: AppSettings,
    onSetTokenSavingLevel: (Int) -> Unit,
    onSetSearchEnabled: (Boolean) -> Unit,
    onSetAutoCompressEnabled: (Boolean) -> Unit,
    onSetCompressSummaryLimit: (Int) -> Unit,
    onExportBackup: () -> Unit = {},
    onImportBackup: () -> Unit = {},
    /** 33 轮：语音朗读配置迁入二级子页面。 */
    onOpenTtsPage: () -> Unit = {},
) {
    val s = LocalAppStrings.current

    // 23 轮：手动压缩摘要字数上限（100~1024，默认 400）——输入合法即生效
    var limitText by remember { mutableStateOf(settings.compressSummaryLimit.toString()) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(s.compressLimitLabel, style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = limitText,
            onValueChange = { raw ->
                val digits = raw.filter { it.isDigit() }.take(4)
                digits.toIntOrNull()?.let { v ->
                    // 35 轮修正：越界值立即钳制并生效（原先静默不保存，输入框显示值与实际生效值不一致）
                    val clamped = v.coerceIn(100, 1024)
                    limitText = clamped.toString()
                    onSetCompressSummaryLimit(clamped)
                } ?: run { limitText = digits }
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(120.dp),
        )
    }
    Text(
        text = s.compressLimitHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(16.dp))
    // 33 轮：语音朗读配置迁入二级子页面（SettingsPage.TTS），主列表只保留入口
    MenuRow(
        label = s.ttsSection,
        onClick = onOpenTtsPage,
    )

    Spacer(Modifier.height(16.dp))
    // 19 轮：联网搜索开关（DeepSeek 原生；其他模型经 DeepSeek-Flash 代理）
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(s.searchSettingLabel, style = MaterialTheme.typography.bodyLarge)
        HapticSwitch(checked = settings.searchEnabled, onCheckedChange = { onSetSearchEnabled(it) })
    }
    Text(
        text = s.searchProxyHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(16.dp))
    // 21 轮：省 Token 档位改为 5 档可滑动滑块（终极档警示特效）
    Text(s.tokenSavingLabel, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(8.dp))
    val savingLevels = listOf(
        s.tokenSavingOff,
        s.tokenSavingQuality,
        s.tokenSavingMedium,
        s.tokenSavingMax,
        s.tokenSavingUltimate,
    )
    val ultimateActive = settings.tokenSavingLevel == 4
    LevelSlider(
        levels = savingLevels,
        selectedIndex = settings.tokenSavingLevel,
        onSelect = { onSetTokenSavingLevel(it) },
        activeColor = if (ultimateActive) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.primary,
        trackColor = if (ultimateActive) MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
        else MaterialTheme.colorScheme.surfaceVariant,
    )
    Spacer(Modifier.height(4.dp))
    Text(
        text = if (ultimateActive) s.tokenSavingUltimateWarning
        else listOf(s.tokenSavingOffHint, s.tokenSavingQualityHint, s.tokenSavingMediumHint, s.tokenSavingMaxHint)
            .getOrNull(settings.tokenSavingLevel).orEmpty(),
        style = MaterialTheme.typography.labelSmall,
        color = if (ultimateActive) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(16.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(s.autoCompress, style = MaterialTheme.typography.bodyLarge)
        HapticSwitch(
            checked = settings.autoCompressEnabled,
            onCheckedChange = onSetAutoCompressEnabled,
        )
    }

    Spacer(Modifier.height(16.dp))
    // 29 轮：一键导出 / 导入全部数据（设置 + API 配置 + 会话 + 消息 + token 统计）——置于其他设置最下方
    var showImportConfirm by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        androidx.compose.material3.TextButton(onClick = onExportBackup) {
            Text(s.exportAllData, style = MaterialTheme.typography.labelMedium)
        }
        androidx.compose.material3.TextButton(onClick = { showImportConfirm = true }) {
            Text(s.importAllData, style = MaterialTheme.typography.labelMedium)
        }
    }
    Text(
        text = s.backupHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (showImportConfirm) {
        // 30 轮：换 GlassAlertDialog——卡片内轻毛玻璃，窗口外完全透明
        GlassAlertDialog(
            onDismissRequest = { showImportConfirm = false },
            title = { Text(s.importConfirmTitle) },
            text = { Text(s.importConfirmBody) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    showImportConfirm = false
                    onImportBackup()
                }) { Text(s.importConfirmConfirm) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showImportConfirm = false }) { Text(s.cancel) }
            },
        )
    }
}
/** 偏好设置：环境注入开关、用户称呼、新对话默认模式。（47 轮：Agent 条目整体迁入「智能体设置」页） */
@Composable
private fun PreferencesPage(
    settings: AppSettings,
    onSetDefaultModeId: (String) -> Unit,
    onSetContextInjectionEnabled: (Boolean) -> Unit,
    onSetHapticFeedbackEnabled: (Boolean) -> Unit,
    onSetUserNickname: (String) -> Unit,
) {
    val s = LocalAppStrings.current

    // 自动注入环境信息开关（ds_web 强制开启，无视此开关）
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(s.contextInjectionLabel, style = MaterialTheme.typography.bodyLarge)
        HapticSwitch(checked = settings.contextInjectionEnabled, onCheckedChange = { onSetContextInjectionEnabled(it) })
    }
    Text(
        text = s.contextInjectionHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(12.dp))
    // 60 轮：按钮点击震动反馈开关（默认开）
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(s.hapticFeedbackLabel, style = MaterialTheme.typography.bodyLarge)
        HapticSwitch(checked = settings.hapticFeedbackEnabled, onCheckedChange = { onSetHapticFeedbackEnabled(it) })
    }

    Spacer(Modifier.height(12.dp))
    // 19 轮：用户称呼（可选，DS 网页版模式不注入）
    // 26 轮修复：本地草稿承接键入——直接绑定 DataStore 异步回流的 settings 值会滞后回填，光标跳到最前
    var nicknameDraft by remember { mutableStateOf(settings.userNickname) }
    OutlinedTextField(
        value = nicknameDraft,
        onValueChange = {
            nicknameDraft = it
            onSetUserNickname(it)
        },
        label = { Text(s.userNicknameLabel) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(Modifier.height(16.dp))
    // 新对话默认模式：折叠下拉菜单（与新建对话弹窗 UI 一致）
    Spacer(Modifier.height(4.dp))
    Text(s.defaultModeLabel, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(8.dp))
    var modeDropdownOpen by remember { mutableStateOf(false) }
    val currentDefaultMode = ChatModes.all.firstOrNull { it.modeId == settings.defaultModeId }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { modeDropdownOpen = true },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = settings.defaultModeId.takeIf { it != "off" }
                        ?.let { id -> ChatModes.find(id, settings.language).localized(settings.language).modeName }
                        ?: s.defaultModeOff,
                    style = MaterialTheme.typography.bodyMedium,
                )
                currentDefaultMode?.let {
                    Text(
                        text = it.localized(settings.language).description,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = if (modeDropdownOpen) "▾" else "▸",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    androidx.compose.foundation.layout.BoxWithConstraints {
        val menuWidth = maxWidth
        DropdownMenu(
            expanded = modeDropdownOpen,
            onDismissRequest = { modeDropdownOpen = false },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.width(menuWidth),
        ) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(s.defaultModeOff, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = s.defaultModeOffHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                onClick = {
                    onSetDefaultModeId("off")
                    modeDropdownOpen = false
                },
            )
            ChatModes.all.forEach { mode ->
                val loc = mode.localized(settings.language)
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = loc.modeName + if (mode.modeId == com.bamboomosaic.llmchat.core.domain.ModeConfig.LEGACY) {
                                    if (settings.language == com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH) " (not recommended)" else "（不推荐）"
                                } else "",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = loc.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = {
                        onSetDefaultModeId(mode.modeId)
                        modeDropdownOpen = false
                    },
                )
            }
        }
    }
}

@Composable
private fun AppearancePage(
    colorPreset: String,
    followSystemTheme: Boolean,
    onSetFollowSystemTheme: (Boolean) -> Unit,
    glassLevel: Int,
    onSetGlassLevel: (Int) -> Unit,
    onSetColorPreset: (String) -> Unit,
    backgroundImageUri: String,
    onSetBackgroundImage: (String) -> Unit,
    /** 36 轮：选图后经 VM 拷贝入私有目录（生命周期安全 + 三语失败提示）。 */
    onImportBackgroundImage: (android.net.Uri) -> Unit,
    backgroundPreset: String,
    onSetBackgroundPreset: (String) -> Unit,
) {
    val s = LocalAppStrings.current
    // 23 轮：跟随系统开启时按配对位置在两组同时高亮（默认↔默认、黄↔棕…）；关闭时只亮选中组
    val lightIds = com.bamboomosaic.llmchat.feature.chat.theme.lightColorPresetOptions.map { it.id }
    val darkIds = com.bamboomosaic.llmchat.feature.chat.theme.darkColorPresetOptions.map { it.id }
    val selectedLightId: String?
    val selectedDarkId: String?
    if (followSystemTheme) {
        val pos = if (colorPreset.startsWith("light_")) lightIds.indexOf(colorPreset)
        else darkIds.indexOf(colorPreset)
        val p = pos.coerceAtLeast(0)
        selectedLightId = lightIds.getOrNull(p)
        selectedDarkId = darkIds.getOrNull(p)
    } else if (colorPreset.startsWith("light_")) {
        selectedLightId = colorPreset
        selectedDarkId = null
    } else {
        selectedLightId = null
        selectedDarkId = colorPreset
    }
    // 23 轮：跟随系统开关（默认关）——开启时按系统深浅自动切换浅色/深色预设组
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(s.followSystem, style = MaterialTheme.typography.bodyLarge)
        HapticSwitch(checked = followSystemTheme, onCheckedChange = onSetFollowSystemTheme)
    }
    Text(
        text = s.followSystemHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(Modifier.height(16.dp))
    // 25 轮：玻璃材质三档滑块（关 / 半透明 / 毛玻璃）——设备不支持系统模糊时毛玻璃档锁死
    val blurOk = com.bamboomosaic.llmchat.feature.chat.blurSupported()
    val maxGlass = if (blurOk) 2 else 1
    Text(s.glassLabel, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(8.dp))
    LevelSlider(
        levels = listOf(s.glassLevelOff, s.glassLevelTranslucent, s.glassLevelFrosted),
        selectedIndex = glassLevel.coerceIn(0, maxGlass),
        onSelect = { onSetGlassLevel(it.coerceIn(0, maxGlass)) },
    )
    Spacer(Modifier.height(4.dp))
    Text(
        text = s.glassHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(14.dp))
    // 22 轮：浅色预设组 + 深色预设组（选预设即定明暗）
    Text(s.colorPresetLabel, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(8.dp))
    Text(s.presetLightGroup, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))
    PresetSwatchRow(
        options = com.bamboomosaic.llmchat.feature.chat.theme.lightColorPresetOptions,
        nameOf = {
            when (it) {
                "light_default" -> s.presetLightDefault
                "light_blue" -> s.presetLightBlue
                "light_green" -> s.presetLightGreen
                "light_yellow" -> s.presetLightYellow
                "light_gray" -> s.presetLightGray
                else -> s.presetLightPink
            }
        },
        selectedId = selectedLightId,
        onSelect = onSetColorPreset,
    )
    Spacer(Modifier.height(14.dp))
    Text(s.presetDarkGroup, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(6.dp))
    PresetSwatchRow(
        options = com.bamboomosaic.llmchat.feature.chat.theme.darkColorPresetOptions,
        nameOf = {
            when (it) {
                "dark_default" -> s.presetDarkDefault
                "dark_blue" -> s.presetDarkBlue
                "dark_green" -> s.presetDarkGreen
                "dark_brown" -> s.presetDarkBrown
                "dark_black" -> s.presetDarkBlack
                else -> s.presetDarkRed
            }
        },
        selectedId = selectedDarkId,
        onSelect = onSetColorPreset,
    )

    Spacer(Modifier.height(16.dp))
    // 21 轮：聊天背景图（复制到应用私有目录持久化；清除即恢复默认背景）
    Text(s.backgroundLabel, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(8.dp))
    val context = androidx.compose.ui.platform.LocalContext.current
    val pickImage = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        // 36 轮：拷贝移入 VM（生命周期安全）；失败提示由 VM 三语 Toast
        if (uri != null) onImportBackgroundImage(uri)
    }
    // 31 轮：预设流光背景色卡（纯视觉无文字，不新增多语言文案）；点选即换，再次点击选中项取消
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // 「无」块：清除预设，回退自定义图片或默认背景
        val noneSelected = backgroundPreset.isBlank()
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(
                    width = if (noneSelected) 2.dp else 0.7.dp,
                    color = if (noneSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(10.dp),
                )
                .clickable { onSetBackgroundPreset("") },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "×",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PresetBackgrounds.all.forEach { preset ->
            val selected = backgroundPreset == preset.id
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            preset.colors,
                            start = Offset(0f, 0f),
                            end = Offset(1f, 1f),
                        ),
                    )
                    .border(
                        width = if (selected) 2.dp else 0.7.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(10.dp),
                    )
                    .clickable { onSetBackgroundPreset(preset.id) },
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.Button(
            onClick = { pickImage.launch("image/*") },
        ) {
            Text(s.pickImage)
        }
        if (backgroundImageUri.isNotBlank()) {
            androidx.compose.material3.OutlinedButton(onClick = { onSetBackgroundImage("") }) {
                Text(s.clearImage)
            }
        }
    }
}

@Composable
private fun LanguagePage(
    language: AppLanguage,
    onSetLanguage: (AppLanguage) -> Unit,
) {
    val s = LocalAppStrings.current
    val options = listOf(
        AppLanguage.SIMPLIFIED_CHINESE to s.simplifiedChinese,
        AppLanguage.TRADITIONAL_CHINESE to s.traditionalChinese,
        AppLanguage.ENGLISH to s.english,
    )
    options.forEach { (lang, label) ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSetLanguage(lang) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = language == lang, onClick = { onSetLanguage(lang) })
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** 从 PackageInfo 读取 versionName，禁止硬编码；去掉 alpha 后面的序号（如 0.1.0-alpha01 → 0.1.0-alpha）。 */
@Composable
private fun rememberVersionName(): String {
    val context = LocalContext.current
    return remember {
        val raw = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.1.0"
        // 形如 "0.1.0-alpha01" / "0.1.0-beta02" 时去掉 alpha/beta 后的数字
        raw.replace(Regex("(alpha|beta|rc)(\\d+)$", RegexOption.IGNORE_CASE)) { m ->
            m.groupValues[1]
        }
    }
}

/** 22 轮：配色预设色块行——每块显示背景色 + 主色竖条预览，选中描边。 */
@Composable
private fun PresetSwatchRow(
    options: List<com.bamboomosaic.llmchat.feature.chat.theme.PresetOption>,
    nameOf: (String) -> String,
    selectedId: String?,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { option ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(option.id) }
                    .padding(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(option.swatchBg)
                        .border(
                            width = if (selectedId == option.id) 2.dp else 1.dp,
                            color = if (selectedId == option.id) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(8.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    // 主色竖条：直观预览该配色的按钮/强调色
                    Box(
                        modifier = Modifier
                            .width(14.dp)
                            .height(18.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(option.swatchPrimary),
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(nameOf(option.id), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

/** 关于内容（关于页与欢迎弹窗共用）。 */
@Composable
private fun AboutContent(versionName: String) {
    val s = LocalAppStrings.current
    val context = LocalContext.current
    var showCredits by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(8.dp))
        Text(s.appName, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "${s.versionLabel}: $versionName",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = s.testNotice,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "${s.developer}: BambooMosaic",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = s.githubRepo,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable {
                val intent = android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/BambooMosaic/LLMChatMobile"),
                )
                runCatching { context.startActivity(intent) }
            },
        )
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = { showCredits = true }) {
            Text(s.creditsButton)
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showCredits) {
        CreditsDialog(onDismiss = { showCredits = false })
    }
}

/**
 * 26 轮：使用教程二级页面——章节列表；点击章节唤起全屏弹窗渲染 Markdown 正文。
 * 内容内置在 [TutorialContent]，新增功能或 UI 大改时更新。
 */
@Composable
private fun TutorialPage() {
    var openChapter by remember { mutableStateOf<Int?>(null) }
    Column {
        TutorialContent.chapters.forEachIndexed { index, chapter ->
            MenuRow("${index + 1}. ${chapter.title}", onClick = { openChapter = index })
        }
    }
    openChapter?.let { index ->
        val chapter = TutorialContent.chapters[index]
        Dialog(
            onDismissRequest = { openChapter = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            // 全屏弹窗：不透明表面（教程正文以阅读为主，不跟玻璃档位）
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(0.dp),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        TextButton(onClick = { openChapter = null }) { Text("←") }
                        Text(
                            text = chapter.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                        )
                    }
                    HorizontalDivider()
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        MarkdownText(content = chapter.markdown, enableHorizontalScroll = false)
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

/** 关于二级页面。 */
@Composable
private fun AboutPage(
    onDownloadLatest: () -> Unit = {},
    /** 33 轮：导出本地崩溃日志（闪退堆栈排障用，配合发布归档的 mapping.txt 还原）。 */
    onExportCrashLogs: () -> Unit = {},
) {
    val versionName = rememberVersionName()
    val s = LocalAppStrings.current
    Column {
        AboutContent(versionName)
        Spacer(Modifier.height(12.dp))
        // 20 轮：下载最新安装包——后台下载最新发布版 APK，失败回退浏览器下载页
        Button(
            onClick = onDownloadLatest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(s.aboutDownload)
        }
        Spacer(Modifier.height(8.dp))
        // 33 轮：从其他设置迁入——横向按钮，与下载按钮同列宽
        OutlinedButton(
            onClick = onExportCrashLogs,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(s.exportCrashLogs, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** 33 轮：语音朗读二级子页面——原其他设置页的 TTS 配置整体迁入，逻辑与持久化不变。 */
@Composable
private fun TtsPage(
    settings: AppSettings,
    onSetTtsEnabled: (Boolean) -> Unit,
    onSetTtsVoice: (String) -> Unit,
    onSetTtsAutoRead: (Boolean) -> Unit,
    onSetTtsProvider: (String) -> Unit,
    onSetTtsVoiceQwen: (String) -> Unit,
    onSetTtsVoiceGlm: (String) -> Unit,
) {
    val s = LocalAppStrings.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(s.ttsSection, style = MaterialTheme.typography.bodyLarge)
            HapticSwitch(checked = settings.ttsEnabled, onCheckedChange = { onSetTtsEnabled(it) })
        }
        if (settings.ttsEnabled) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(s.ttsAutoRead, style = MaterialTheme.typography.bodyMedium)
                HapticSwitch(checked = settings.ttsAutoRead, onCheckedChange = { onSetTtsAutoRead(it) })
            }
            Text(
                text = when (settings.ttsProvider) {
                    "qwen" -> s.ttsHintQwen
                    "glm" -> s.ttsHintGlm
                    else -> s.ttsCostHint
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = s.ttsEngineLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            listOf(
                "deepseek" to s.ttsEngineDeepseek,
                "qwen" to s.ttsEngineQwen,
                "glm" to s.ttsEngineGlm,
            ).forEach { (id, label) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSetTtsProvider(id) },
                ) {
                    RadioButton(
                        selected = settings.ttsProvider == id,
                        onClick = { onSetTtsProvider(id) },
                    )
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = s.ttsVoiceLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 音色随引擎切换；音色显示名是专有名词，不入 i18n
            val voiceOptions: List<Pair<String, String>> = when (settings.ttsProvider) {
                "qwen" -> listOf(
                    "Cherry" to "Cherry 芊悦",
                    "Serena" to "Serena 苏瑶",
                    "Ethan" to "Ethan 晨煦",
                    "Chelsie" to "Chelsie 千雪",
                    "Momo" to "Momo 茉兔",
                    "Moon" to "Moon 月白",
                    "Maia" to "Maia 四月",
                    "Bella" to "Bella 萌宝",
                    "Neil" to "Neil 阿闻",
                    "Nini" to "Nini 邻家妹妹",
                )
                "glm" -> listOf(
                    "tongtong" to "tongtong 彤彤",
                    "chuichui" to "chuichui 锤锤",
                    "xiaochen" to "xiaochen 小陈",
                    "jam" to "jam",
                    "kazi" to "kazi",
                    "douji" to "douji",
                    "luodo" to "luodo",
                )
                else -> listOf(
                    "stella" to s.ttsVoiceStella,
                    "tide" to s.ttsVoiceTide,
                )
            }
            val onSetVoice = when (settings.ttsProvider) {
                "qwen" -> onSetTtsVoiceQwen
                "glm" -> onSetTtsVoiceGlm
                else -> onSetTtsVoice
            }
            val currentVoice = when (settings.ttsProvider) {
                "qwen" -> settings.ttsVoiceQwen
                "glm" -> settings.ttsVoiceGlm
                else -> settings.ttsVoice
            }
            voiceOptions.forEach { (id, label) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSetVoice(id) },
                ) {
                    RadioButton(
                        selected = currentVoice == id,
                        onClick = { onSetVoice(id) },
                    )
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** 开发者名单弹窗。 */
@Composable
private fun CreditsDialog(onDismiss: () -> Unit) {
    val s = LocalAppStrings.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        // 30 轮：换 GlassDialogShell——卡片内轻毛玻璃 + 细边框，窗口外完全透明
        GlassDialogShell(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(s.creditsTitle, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                val entries = listOf(
                    s.creditsDev to "BambooMosaic",
                    s.creditsPlan to "BambooMosaic",
                    s.creditsMainCode to "DeepSeek-Flash；DeepSeek-V4-pro；GLM-5.3-Flash；Hy4",
                    s.creditsImpl to "DeepSeek-Flash；DeepSeek-V4-pro；GLM-5.3-Flash",
                    s.creditsUiDesign to "BambooMosaic；DeepSeek-Flash",
                    s.creditsMentor to "DeepSeek网页版",
                    s.creditsGithub to "BambooMosaic",
                )
                entries.forEach { (role, names) ->
                    Text(
                        text = role,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = names,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                Spacer(Modifier.height(4.dp))
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text("OK")
                }
            }
        }
    }
}
