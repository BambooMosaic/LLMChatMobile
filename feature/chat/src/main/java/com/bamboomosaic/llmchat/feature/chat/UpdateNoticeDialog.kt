package com.bamboomosaic.llmchat.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 27 轮修正：大版本更新公告（窗口式，轻量）——替代旧版「大版本重走首次引导」。
 * 只展示新版亮点，确认后不再出现（记录当前大版本段）；配置与数据完全不动。
 */
@Composable
fun UpdateNoticeDialog(
    versionName: String,
    /** 35 轮修正：公告三语化——原先标题/按钮/正文硬编码简中，繁体与英文界面也显示简中。 */
    language: com.bamboomosaic.llmchat.core.domain.AppLanguage,
    onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        GlassDialogShell(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .wideDialogMax(420.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = when (language) {
                        com.bamboomosaic.llmchat.core.domain.AppLanguage.TRADITIONAL_CHINESE -> "更新公告"
                        com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH -> "What's New"
                        else -> "更新公告"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = versionName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 8.dp),
                ) {
                    MarkdownText(content = updateNoticeBody(language), enableHorizontalScroll = false)
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                        when (language) {
                            com.bamboomosaic.llmchat.core.domain.AppLanguage.TRADITIONAL_CHINESE -> "開始使用"
                            com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH -> "Get Started"
                            else -> "开始使用"
                        },
                    )
                    }
                }
            }
        }
    }
}

/** 37 轮：1.1 试点公告——Agent 功能（正文三语化）。 */
private fun updateNoticeBody(language: com.bamboomosaic.llmchat.core.domain.AppLanguage): String = when (language) {
    com.bamboomosaic.llmchat.core.domain.AppLanguage.TRADITIONAL_CHINESE -> """### 1.1 Agent 功能試點

- **Agent 模式**：設置 → 偏好設定開啟「Agent 功能」後，輸入欄出現 Agent 開關——AI 可循環調用模型並使用工具自動完成任務
- **首批內置工具**：網頁閱讀、計算器、時間日曆、剪貼板讀寫
- **全程可視**：每次工具調用以卡片顯示（參數／結果可折疊），即時顯示輪次與累計 Token，可隨時停止
- **軌跡持久化**：工具調用記錄隨消息保存，重開應用可回看完整執行過程
- **多重防護**：最大迭代輪次可調、Token 預算閘、重複調用檢測；需要模型支援 Function Calling（DeepSeek V3.2+、GLM、GPT 等均支援）
"""
    com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH -> """### 1.1 Agent Pilot

- **Agent mode**: enable "Agent" in Settings → Preferences, then a switch appears in the input bar — the AI can call the model in a loop and use tools to finish tasks automatically
- **First built-in tools**: web reader, calculator, time/calendar, clipboard read/write
- **Fully visible**: every tool call shows as a card (expandable args / result), with live round count and cumulative tokens; stop anytime
- **Persistent traces**: tool calls are saved with the message — reopen the app to review the full execution
- **Multiple safeguards**: adjustable max iterations, token budget gate, duplicate-call detection; requires a model with Function Calling (DeepSeek V3.2+, GLM, GPT, etc.)
"""
    else -> """### 1.1 Agent 功能试点

- **Agent 模式**：设置 → 偏好设置开启「Agent 功能」后，输入栏出现 Agent 开关——AI 可循环调用模型并使用工具自动完成任务
- **首批内置工具**：网页阅读、计算器、时间日历、剪贴板读写
- **全程可视**：每次工具调用以卡片显示（参数 / 结果可折叠），实时显示轮次与累计 Token，可随时停止
- **轨迹持久化**：工具调用记录随消息保存，重开应用可回看完整执行过程
- **多重防护**：最大迭代轮次可调、Token 预算闸、重复调用检测；需要模型支持 Function Calling（DeepSeek V3.2+、GLM、GPT 等均支持）
"""
}
