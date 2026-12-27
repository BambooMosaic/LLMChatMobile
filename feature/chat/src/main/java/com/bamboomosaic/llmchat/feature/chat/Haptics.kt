package com.bamboomosaic.llmchat.feature.chat

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/**
 * 60 轮：触感档位——不同控件给不同的震动质感（X 轴马达机型吃厂商 HAL 调校）：
 * - [HapticKind.TAP] 普通按钮/工具行/chips/附件卡 → 系统预定义「点击」（咔哒）
 * - [HapticKind.HEAVY] 大按钮（创建对话/发送）→ 系统预定义「重击」
 * - [HapticKind.MENU] 导航与菜单入口（模式/Token 统计/工作区/设置行）→ 系统预定义「轻滴答」
 * - [HapticKind.TOGGLE] 开关 Switch → 轻滴答
 * - [HapticKind.SLIDER] 滑块步进 → 轻滴答（60ms 节流防连续拖动嗡鸣）
 * - [HapticKind.LAUNCH] 启动动画 → 轻度持续震 ~1 秒（独立入口 [TapHaptic.launch]）
 */
enum class HapticKind { TAP, HEAVY, MENU, TOGGLE, SLIDER, LAUNCH }

/**
 * 60 轮：按钮触感执行器。触感策略双层：优先「系统预定义效果」（createPredefined）——
 * 效果由厂商 HAL 渲染成本机马达的最佳形态，X 轴线性马达机型（MIUI 对该路径有专门调校）
 * 能吃到最清晰的质感；仅当对应原语支持查询通过（API 30+）才走预定义路径，
 * 否则回退 view.performHapticFeedback（系统内置映射，无权限要求）。
 * Vibrator.vibrate 需要 VIBRATE 权限（app manifest 已声明，normal 级自动授予）。
 * 注意：直接走 Vibrator 不受系统全局「触摸反馈」开关管，应用内开关是唯一控制面。
 * 探测结果进程级缓存（能力不随运行时变化）；点击只在主线程发生，无需加锁。
 */
object TapHaptic {

    /** 总开关（AppSettings.hapticFeedbackEnabled，偏好设置页）。MainActivity 按设置流同步。 */
    @Volatile
    var enabled: Boolean = true

    @Volatile
    private var probed = false

    private var vibrator: Vibrator? = null
    private var clickEffect: VibrationEffect? = null
    private var heavyEffect: VibrationEffect? = null
    private var tickEffect: VibrationEffect? = null

    /** SLIDER 步进节流（纳秒时间戳，主线程读写）。 */
    private var lastTickNanos = 0L

    fun perform(view: View, appContext: Context, kind: HapticKind = HapticKind.TAP) {
        if (!enabled) return
        if (!probed) {
            probed = true
            vibrator = resolveVibrator(appContext)
            clickEffect = probePredefined(VibrationEffect.EFFECT_CLICK)
            heavyEffect = probePredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            tickEffect = probePredefined(VibrationEffect.EFFECT_TICK)
        }
        val vib = vibrator ?: return fallback(view, kind)
        val effect = when (kind) {
            HapticKind.TAP -> clickEffect
            // 重击效果不受支持的大按钮：降级用普通点击（仍有马达质感），再不行走 fallback
            HapticKind.HEAVY -> heavyEffect ?: clickEffect
            HapticKind.MENU, HapticKind.TOGGLE -> tickEffect
            HapticKind.SLIDER -> {
                val now = System.nanoTime()
                if (now - lastTickNanos < SLIDER_TICK_INTERVAL_NANOS) return
                lastTickNanos = now
                tickEffect
            }
            // 启动长震走 [launch]，不经此入口
            HapticKind.LAUNCH -> return
        }
        if (effect != null) {
            // 个别 ROM 对不支持的效果可能抛异常：失败降级走 view 内置触感
            if (!runCatching { vib.vibrate(effect) }.isSuccess) fallback(view, kind)
        } else {
            fallback(view, kind)
        }
    }

    /** 启动动画伴随震动：轻度持续约 1 秒（支持振幅控制的设备用低振幅，否则默认强度）。 */
    fun launch(appContext: Context) {
        if (!enabled) return
        val vib = resolveVibrator(appContext) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val amplitudes = if (runCatching { vib.hasAmplitudeControl() }.getOrDefault(false)) {
                intArrayOf(0, 60) // 0 停顿 + 轻度振幅（满档 255）
            } else {
                intArrayOf(0, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1000), amplitudes, -1))
        } else {
            @Suppress("DEPRECATION")
            vib.vibrate(1000L)
        }
    }

    private fun fallback(view: View, kind: HapticKind) {
        val constant = when (kind) {
            HapticKind.HEAVY -> HapticFeedbackConstants.VIRTUAL_KEY
            HapticKind.MENU, HapticKind.TOGGLE, HapticKind.SLIDER -> HapticFeedbackConstants.KEYBOARD_TAP
            else -> HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(constant)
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

    /**
     * 构造预定义效果（API 30+）。不做事前支持查询——areEffectsSupported 在 API 34 改过返回类型
     * （boolean[] → List<SupportedEffects>，编译期重载歧义实锤），且 HAL 对本机不支持的效果
     * 会自动渲染最近似形态；vibrate 侧已包 runCatching 兜底。
     */
    private fun probePredefined(effectId: Int): VibrationEffect? {
        if (vibrator == null || Build.VERSION.SDK_INT < 30) return null
        return runCatching { VibrationEffect.createPredefined(effectId) }.getOrNull()
    }

    private const val SLIDER_TICK_INTERVAL_NANOS = 60_000_000L
}

/** 取指定档位的触感回调；约定在 onClick 首行调用（开关关闭时空操作）。 */
@Composable
fun rememberTapHaptic(kind: HapticKind = HapticKind.TAP): () -> Unit {
    val view = LocalView.current
    val appContext = LocalContext.current.applicationContext
    return { TapHaptic.perform(view, appContext, kind) }
}

/** 60 轮：带「开关滴答」触感的 Switch——设置各页开关统一换用本组件。 */
@Composable
fun HapticSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val tap = rememberTapHaptic(HapticKind.TOGGLE)
    androidx.compose.material3.Switch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { cb -> { v: Boolean -> tap(); cb(v) } },
        modifier = modifier,
        enabled = enabled,
    )
}
