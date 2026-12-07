package com.bamboomosaic.llmchat.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.rememberWindowState
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.feature.chat.ChatScreen
import com.bamboomosaic.llmchat.feature.chat.ChatViewModel
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings
import com.bamboomosaic.llmchat.feature.chat.DesktopToast
import com.bamboomosaic.llmchat.feature.chat.OnboardingScreen
import com.bamboomosaic.llmchat.feature.chat.OnboardingViewModel
import com.bamboomosaic.llmchat.feature.chat.SplashScreen
import com.bamboomosaic.llmchat.feature.chat.UpdateNoticeDialog
import com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor
import com.bamboomosaic.llmchat.feature.chat.theme.LLMChatTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * LLMChatDesktop 桌面端入口（全量移植轮）：
 * 与手机端 MainActivity 同构——Splash → Onboarding（首启）→ ChatScreen；
 * 全量版 UI（ChatScreen/SettingsDialog/模式编辑器/Token 统计/导入导出/TTS）来自
 * feature:chat 的复制改造版（本工程 feature.chat 包），手机端源码零改动。
 */
fun main() = application {
    // 35 轮：F11 全屏切换要引用同一 WindowState，先取出
    val windowState = rememberWindowState(width = 1150.dp, height = 800.dp)
    Window(
        onCloseRequest = ::exitApplication,
        title = "LLMChat Desktop",
        state = windowState,
        // 桌面端第 5/6 轮：无边框透明窗口（自绘标题栏 + 圆角裁切）。
        // 注：CMP 1.12 的 undecorated 依赖 transparent 机制（transparent=false 时系统
        // 标题栏回归）；标题栏拖动用官方 WindowDraggableArea（系统模态循环，零抖动）。
        undecorated = true,
        transparent = true,
        resizable = true,
        // 35 轮：F11 全屏 / 还原（窗口级按键；Esc / Ctrl+R / Ctrl+F 在 ChatScreen 内处理）
        onKeyEvent = { e ->
            if (e.type == KeyEventType.KeyDown && e.key == Key.F11) {
                windowState.placement =
                    if (windowState.placement == WindowPlacement.Fullscreen) {
                        WindowPlacement.Floating
                    } else {
                        WindowPlacement.Fullscreen
                    }
                true
            } else {
                false
            }
        },
    ) {
        // WindowScope 内绑定：WindowDraggableArea 官方拖动（系统模态循环，零抖动）
        val titleBarDrag: @Composable ((@Composable () -> Unit) -> Unit) = { content ->
            WindowDraggableArea { content() }
        }
        DesktopAppRoot(window = window, titleBarDrag = titleBarDrag)
    }
}

@Composable
private fun DesktopAppRoot(
    window: java.awt.Frame,
    titleBarDrag: @Composable ((@Composable () -> Unit) -> Unit),
) {
    val settings by DesktopContainer.settingsRepository.observeSettings()
        .collectAsState(initial = AppSettings(systemPrompt = "", model = "", baseUrl = "", apiKey = ""))
    var showSplash by remember { mutableStateOf(true) }
    val isFirstLaunch by DesktopContainer.settingsRepository.observeFirstLaunch()
        .collectAsState(initial = true)
    val majorVersionChanged by DesktopContainer.settingsRepository.observeMajorVersionChanged()
        .collectAsState(initial = false)

    val chatViewModel = remember {
        ChatViewModel(
            chatRepository = DesktopContainer.chatRepository,
            contextWindowRepository = DesktopContainer.contextWindowRepository,
            settingsRepository = DesktopContainer.settingsRepository,
            contextReminderProvider = DesktopContainer.contextReminderProvider,
            conversationRepository = DesktopContainer.conversationRepository,
            tokenUsageRepository = DesktopContainer.tokenUsageRepository,
            configRepository = DesktopContainer.configRepository,
            dataDir = DesktopContainer.dataDir,
            ttsClient = DesktopContainer.deepSeekTtsClient,
            qwenTtsClient = DesktopContainer.qwenTtsClient,
            glmTtsClient = DesktopContainer.glmTtsClient,
            backupManager = DesktopContainer.backupManager,
        )
    }
    val onboardingViewModel = remember {
        OnboardingViewModel(
            chatRepository = DesktopContainer.chatRepository,
            configRepository = DesktopContainer.configRepository,
            settingsRepository = DesktopContainer.settingsRepository,
        )
    }

    // Windows 11 DWM 系统圆角（一次性设置；拖动/缩放由 DWM 持续生效）
    androidx.compose.runtime.DisposableEffect(window) {
        com.bamboomosaic.llmchat.feature.chat.applyWindowRoundCorners(window)
        onDispose { }
    }

    // 桌面端主题（对齐手机端 34 轮）：明暗由配色预设的 light_/dark_ 前缀决定；
    // 跟随系统开启时按系统深浅把当前预设映射到配对组（light 选项 i ↔ dark 选项 i）。
    // 系统深浅检测：Windows 注册表 reg query（零依赖），跟随系统时低频轮询感知切换
    var systemDark by remember { mutableStateOf(isSystemDarkModeDesktop()) }
    LaunchedEffect(settings.followSystemTheme) {
        if (!settings.followSystemTheme) return@LaunchedEffect
        while (true) {
            systemDark = isSystemDarkModeDesktop()
            delay(3_000)
        }
    }
    val effectivePreset = resolveEffectivePreset(
        preset = settings.colorPreset,
        followSystem = settings.followSystemTheme,
        systemDark = systemDark,
    )
    val isDark = effectivePreset.startsWith("dark_")

    com.bamboomosaic.llmchat.feature.chat.i18n.ProvideAppStrings(
        language = settings.language,
        glassLevel = settings.glassLevel,
    ) {
        LLMChatTheme(darkTheme = isDark, colorPreset = effectivePreset) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(
                        1.5.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    ),
            ) {
                when {
                    showSplash -> SplashScreen(onFinished = { showSplash = false })
                    isFirstLaunch -> OnboardingScreen(
                        themeMode = settings.themeMode,
                        language = settings.language,
                        onFinish = { /* 标记已在 ViewModel 内写入，这里等待 Flow 刷新 */ },
                        viewModel = onboardingViewModel,
                    )
                    else -> ChatScreen(
                        viewModel = chatViewModel,
                        window = window,
                        titleBarDrag = titleBarDrag,
                    )
                }
                DesktopToast.Host()
                if (majorVersionChanged) {
                    UpdateNoticeDialog(
                        versionName = com.bamboomosaic.llmchat.core.data.settings.appVersionName(),
                        language = settings.language,
                        onDismiss = {
                            DesktopContainer.appScope.launch {
                                DesktopContainer.settingsRepository.markMajorVersionNoticeSeen()
                            }
                        },
                    )
                }
            }
        }
    }
    // 开屏播放约 1 秒（与手机端 SplashScreen 内部动画时长一致）
    LaunchedEffect(Unit) { }
}
