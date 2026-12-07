package com.bamboomosaic.llmchat.desktop

import com.bamboomosaic.llmchat.feature.chat.theme.darkColorPresetOptions
import com.bamboomosaic.llmchat.feature.chat.theme.lightColorPresetOptions
import java.util.concurrent.TimeUnit

/**
 * 桌面侧系统深色检测（跟随系统主题真正生效）：
 * Windows 用 `reg query` 读注册表 AppsUseLightTheme——Runtime.exec + 读 stdout，
 * 零新依赖（不引 JNA）。执行失败 / 非 Windows / 解析失败一律按深色
 * （与桌面默认主题 dark_default 一致）。
 */
private val REG_QUERY_APPS_USE_LIGHT_THEME = arrayOf(
    "reg", "query",
    """HKCU\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize""",
    "/v", "AppsUseLightTheme",
)

/** AppsUseLightTheme 的取值行：形如 "AppsUseLightTheme    REG_DWORD    0x1"（0x1=浅色 0x0=深色）。 */
private val REG_VALUE_LINE = Regex("AppsUseLightTheme\\s+REG_DWORD\\s+0x([0-9a-fA-F]+)")

/** 系统当前是否深色模式：注册表值 0x0（或异常兜底）= 深色，0x1 = 浅色。 */
fun isSystemDarkModeDesktop(): Boolean {
    val lightValue = runCatching {
        val process = ProcessBuilder(*REG_QUERY_APPS_USE_LIGHT_THEME)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val finished = process.waitFor(3, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return@runCatching null
        }
        REG_VALUE_LINE.find(output)?.groupValues?.get(1)?.toIntOrNull(16)
    }.getOrNull()
    return lightValue != 1
}

/**
 * 生效配色预设（对齐手机端 MainActivity 的配对映射）：
 * - 无 light_/dark_ 前缀的旧 id / 未知格式：回退深色默认（桌面默认主题）
 * - 非跟随系统：preset 前缀直接定明暗（用户选浅粉就是浅色）
 * - 跟随系统：preset 属于配对组（light 选项 i ↔ dark 选项 i）时按系统深浅
 *   切到对应组的同位预设；配不上位（未知 id）则原样返回
 * 仅影响展示，不改写用户选中的预设（settings.colorPreset 原值保留）。
 */
fun resolveEffectivePreset(preset: String, followSystem: Boolean, systemDark: Boolean): String {
    if (!preset.startsWith("light_") && !preset.startsWith("dark_")) return "dark_default"
    if (!followSystem) return preset
    val lightIds = lightColorPresetOptions.map { it.id }
    val darkIds = darkColorPresetOptions.map { it.id }
    val pos = if (preset.startsWith("light_")) lightIds.indexOf(preset) else darkIds.indexOf(preset)
    if (pos < 0) return preset
    return (if (systemDark) darkIds else lightIds).getOrElse(pos) { preset }
}
