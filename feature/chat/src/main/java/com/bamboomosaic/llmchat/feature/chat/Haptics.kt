package com.bamboomosaic.llmchat.feature.chat

import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView

/**
 * 60 轮：按钮点击震动反馈——开关经 [LocalTapHapticEnabled] 由 ChatScreen 根部统一下发
 * （AppSettings.hapticFeedbackEnabled，设置 → 偏好设置可关，默认开）；各按钮 onClick 处
 * 调 [rememberTapHaptic] 返回的回调触发一次 VIRTUAL_KEY 触感（标准按键轻震，
 * 跟随系统震动强度设置）。消息气泡长按的 LongPress 震动（34 轮）独立存在，不受本开关管。
 */
val LocalTapHapticEnabled = staticCompositionLocalOf { true }

/** 取「按钮点击震动」回调（开关关闭时空操作）；约定在 onClick 首行调用。 */
@Composable
fun rememberTapHaptic(): () -> Unit {
    val view = LocalView.current
    val enabled = LocalTapHapticEnabled.current
    return {
        if (enabled) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }
}
