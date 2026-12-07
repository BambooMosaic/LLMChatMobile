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
import com.bamboomosaic.llmchat.core.domain.AppLanguage

/**
 * 大版本更新公告（窗口式，轻量）——替代旧版「大版本重走首次引导」。
 * 只展示新版亮点，确认后不再出现（记录当前大版本段）；配置与数据完全不动。
 * 公告三语化：标题/按钮/正文按 [language] 切换（对齐手机端 35 轮做法）。
 */
@Composable
fun UpdateNoticeDialog(
    versionName: String,
    language: AppLanguage,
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
                        AppLanguage.TRADITIONAL_CHINESE -> "更新公告"
                        AppLanguage.ENGLISH -> "What's New"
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
                                AppLanguage.TRADITIONAL_CHINESE -> "開始使用"
                                AppLanguage.ENGLISH -> "Get Started"
                                else -> "开始使用"
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 桌面 beta0.1.0 公告正文（对齐移动端 1.0.0 的一轮修复，版本号切换为 beta 线）。 */
private fun updateNoticeBody(language: AppLanguage): String = when (language) {
    AppLanguage.TRADITIONAL_CHINESE -> """### 桌面 beta0.1.0 更新要點

對齊行動版 1.0.0 修復：

- **串流穩定性**：長時間靜默不再誤判逾時
- **傳送鍵**：不再卡在「停止」
- **冷啟動**：恢復上次會話與草稿
- **上下文壓縮**：壓縮後不再空白
- **歷史圖片**：不再整輪重傳
- **省錢檔**：不再偷偷執行搜尋代理
- **跟隨系統主題**：現已生效

本次起版本號切換為 beta 線。
"""
    AppLanguage.ENGLISH -> """### Desktop beta0.1.0 Highlights

Aligned with mobile 1.0.0 fixes:

- **Streaming stability**: long silences no longer trigger false timeouts
- **Send button**: no longer gets stuck on "Stop"
- **Cold start**: restores the last conversation and draft
- **Context compression**: no longer blank after compressing
- **Image history**: images are no longer re-uploaded every turn
- **Economy mode**: no longer silently runs the search agent
- **Follow system theme**: now works

Starting with this release, version numbers move to the beta line.
"""
    else -> """### 桌面 beta0.1.0 更新要点

对齐移动端 1.0.0 修复：

- **流式稳定性**：长静默不再误判超时
- **发送键**：不再卡「停止」
- **冷启动**：恢复上次会话与草稿
- **上下文压缩**：压缩后不再空白
- **历史图片**：不再整轮重传
- **省钱档**：不再偷跑搜索代理
- **跟随系统主题**：现已生效

本次起版本号切换为 beta 线。
"""
}
