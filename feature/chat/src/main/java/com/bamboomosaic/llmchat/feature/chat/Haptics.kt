package com.bamboomosaic.llmchat.feature.chat

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/**
 * 60 轮：按钮点击震动反馈——开关经 [LocalTapHapticEnabled] 由 ChatScreen 根部统一下发
 * （AppSettings.hapticFeedbackEnabled，设置 → 偏好设置可关，默认开）；各按钮 onClick 处
 * 调 [rememberTapHaptic] 返回的回调触发一次轻震。消息气泡长按的 LongPress 震动（34 轮）
 * 独立存在，不受本开关管。
 */
val LocalTapHapticEnabled = staticCompositionLocalOf { true }

/** 取「按钮点击震动」回调（开关关闭时空操作）；约定在 onClick 首行调用。 */
@Composable
fun rememberTapHaptic(): () -> Unit {
    val view = LocalView.current
    val appContext = LocalContext.current.applicationContext
    val enabled = LocalTapHapticEnabled.current
    return {
        if (enabled) TapHaptic.perform(view, appContext)
    }
}

/**
 * 60 轮：点击触感策略——优先「系统预定义点击效果」（createPredefined(EFFECT_CLICK)）：
 * 效果由厂商 HAL 渲染成本机马达的最佳点击，X 轴线性马达机型（MIUI 对该路径有专门调校）
 * 能吃到最清晰的质感，比自造固定波形更吃马达素质。仅当原语支持查询通过（API 30+ 的
 * arePrimitivesSupported(PRIMITIVE_CLICK)）才走这条路径；不支持或探测异常时回退
 * view.performHapticFeedback(VIRTUAL_KEY)（系统按内置映射触发，无权限要求）。
 * Vibrator.vibrate 需要 VIBRATE 权限（app manifest 已声明，normal 级自动授予）。
 * 注意：直接走 Vibrator 不受系统全局「触摸反馈」开关管，应用内开关是唯一控制面。
 * 探测结果进程级缓存（能力不随运行时变化）；点击只在主线程发生，无需加锁。
 */
private object TapHaptic {

    @Volatile
    private var probed = false

    private var vibrator: Vibrator? = null
    private var clickEffect: VibrationEffect? = null

    fun perform(view: View, appContext: Context) {
        if (!probed) {
            probed = true
            vibrator = resolveVibrator(appContext)
            clickEffect = probeClickEffect(vibrator)
        }
        val effect = clickEffect
        val vib = vibrator
        if (effect != null && vib != null) {
            vib.vibrate(effect)
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    /** API 31+ 走 VibratorManager.defaultVibrator；低版本直接取 Vibrator 服务。 */
    private fun resolveVibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)
                ?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    /** EFFECT_CLICK 原语受支持（API 30+）才返回预定义效果；查询失败一律回退 null。 */
    private fun probeClickEffect(vibrator: Vibrator?): VibrationEffect? {
        if (vibrator == null || Build.VERSION.SDK_INT < 30) return null
        val supported = runCatching {
            vibrator.arePrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK).first()
        }.getOrDefault(false)
        if (!supported) return null
        return runCatching {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        }.getOrNull()
    }
}
