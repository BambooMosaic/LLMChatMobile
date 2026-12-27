package com.bamboomosaic.llmchat

import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.compose.rememberNavController
import com.bamboomosaic.llmchat.core.domain.AppLanguage
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.feature.chat.OnboardingScreen
import com.bamboomosaic.llmchat.feature.chat.SplashScreen
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings
import com.bamboomosaic.llmchat.feature.chat.i18n.stringsFor
import com.bamboomosaic.llmchat.feature.chat.theme.LLMChatTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    private val scope = kotlinx.coroutines.MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 31 轮：显式启用 edge-to-edge——targetSdk 35 的强制 edge-to-edge 仅在 Android 15+
        // 设备生效（模拟器 API 35 正常的原因）；Android 15 以下（澎湃 1 的 Android 13 等）
        // 不调用则内容不延伸到状态栏后面，状态栏显示系统黑底、不同步主题色
        enableEdgeToEdge()
        setContent {
            val settings by settingsRepository.observeSettings().collectAsState(
                initial = AppSettings(
                    systemPrompt = AppSettings.defaultSystemPrompt(AppLanguage.SIMPLIFIED_CHINESE),
                    model = AppSettings.DEFAULT_MODEL,
                    baseUrl = AppSettings.DEFAULT_BASE_URL,
                    apiKey = AppSettings.DEFAULT_API_KEY,
                    // 占位值与默认主题一致（深色），避免首帧闪白
                    colorPreset = "dark_default",
                )
            )

            // 22 轮：明暗由配色预设的 light_/dark_ 前缀决定（浅色/深色模式开关已取消）
            // 34 轮：followSystemTheme 真正生效——开启时按系统深浅把当前预设映射到配对组
            // （light 选项 i ↔ dark 选项 i，23 轮定义的配对关系）。原先开关只写 DataStore
            // 无人读取，功能整体无效。仅影响展示，不改写用户选中的预设
            val configuration = androidx.compose.ui.platform.LocalConfiguration.current
            val systemDark = (configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            val effectivePreset = if (settings.followSystemTheme) {
                val lightIds = com.bamboomosaic.llmchat.feature.chat.theme.lightColorPresetOptions.map { it.id }
                val darkIds = com.bamboomosaic.llmchat.feature.chat.theme.darkColorPresetOptions.map { it.id }
                val pos = if (settings.colorPreset.startsWith("light_")) {
                    lightIds.indexOf(settings.colorPreset)
                } else {
                    darkIds.indexOf(settings.colorPreset)
                }
                if (pos >= 0) {
                    (if (systemDark) darkIds else lightIds).getOrElse(pos) { settings.colorPreset }
                } else {
                    settings.colorPreset
                }
            } else {
                settings.colorPreset
            }
            val isDark = effectivePreset.startsWith("dark")

            // 状态栏图标颜色跟随明暗模式
            // 30 轮：targetSdk 35 强制 edge-to-edge 后旧 systemUiVisibility 不再生效，
            // 改用 WindowInsetsController 反色（浅色主题→深色图标，深色主题→浅色图标）；
            // 状态栏背景本身透明（edge-to-edge），自动透出顶栏的主题色
            val decorView = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.DisposableEffect(isDark) {
                val controller = androidx.core.view.WindowCompat.getInsetsController(window, decorView)
                controller.isAppearanceLightStatusBars = !isDark
                onDispose { }
            }

            // 27 轮：平板模式启动窗口标题为 LLMChatPro（仅窗口标题；应用内所有文案仍为 LLMChatMobile，手机模式不变）
            LaunchedEffect(configuration.screenWidthDp) {
                title = if (configuration.screenWidthDp >= 600) "LLMChatPro" else "LLMChatMobile"
            }

            // 60 轮：按钮触感总开关——按设置流同步到进程级 TapHaptic.enabled（含启动动画震动）
            LaunchedEffect(settings.hapticFeedbackEnabled) {
                com.bamboomosaic.llmchat.feature.chat.TapHaptic.enabled = settings.hapticFeedbackEnabled
            }

            // 开屏动画（34 轮：rememberSaveable——旋转不再重播约 1 秒的开屏）
            var showSplash by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }

            // 首次启动标记（DataStore），引导完成后置 false
            val isFirstLaunch by settingsRepository.observeFirstLaunch().collectAsState(initial = true)
            // 27 轮修正：大版本变化 → 轻量更新公告窗口（不再重走首次引导）
            val majorVersionChanged by settingsRepository.observeMajorVersionChanged().collectAsState(initial = false)
            val splashVersionName = remember {
                runCatching {
                    packageManager.getPackageInfo(packageName, 0).versionName
                }.getOrNull() ?: ""
            }

            CompositionLocalProvider(
                LocalAppStrings provides stringsFor(settings.language),
                com.bamboomosaic.llmchat.feature.chat.LocalGlassLevel provides settings.glassLevel,
            ) {
                LLMChatTheme(darkTheme = isDark, colorPreset = effectivePreset) {
                    when {
                        showSplash -> SplashScreen(
                            hapticEnabled = settings.hapticFeedbackEnabled,
                            onFinished = { showSplash = false },
                        )
                        isFirstLaunch -> OnboardingScreen(
                            themeMode = settings.themeMode,
                            language = settings.language,
                            onFinish = { /* 标记已在 ViewModel 内写入，这里等待 Flow 刷新 */ },
                        )
                        else -> {
                            val navController = rememberNavController()
                            AppNavHost(navController = navController)
                            // 27 轮修正：大版本更新公告覆盖在主界面之上
                            if (majorVersionChanged) {
                                com.bamboomosaic.llmchat.feature.chat.UpdateNoticeDialog(
                                    versionName = splashVersionName,
                                    language = settings.language,
                                    onDismiss = {
                                        // 27 轮：关闭公告记录当前大版本段（DataStore 编辑需协程）
                                        scope.launch {
                                            settingsRepository.markMajorVersionNoticeSeen()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
