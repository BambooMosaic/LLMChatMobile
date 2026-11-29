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

/** 35 轮：正文三语化，并合并 prerelease.1/.2 两轮亮点（从 beta0.7.9 直接升级的用户一次看全）。 */
private fun updateNoticeBody(language: com.bamboomosaic.llmchat.core.domain.AppLanguage): String = when (language) {
    com.bamboomosaic.llmchat.core.domain.AppLanguage.TRADITIONAL_CHINESE -> """### 1.0.0-prerelease.2 更新亮點

- **長按選單位置修復**：長按輸入／輸出內容的操作選單精確跟手（多輪遺留問題），靠近螢幕邊緣自動翻轉避讓
- **串流穩定性**：深度思考／聯網搜尋的長靜默不再被誤判為逾時；生成中切換會話不再卡「停止」
- **冷啟動恢復**：重開應用自動回到上次會話，輸入草稿同步恢復
- **費用與安全**：歷史圖片不再每輪重複重傳；備份檔不再含明文 API Key；匯出改走系統檔案選擇器
- **設定與模式**：平板／橫向雙欄設定補切頁動畫；編輯模式不再誤覆蓋取樣參數；新建對話自動回填上次的補充提示詞
- **體驗**：「跟隨系統」主題真正生效；旋轉不再丟失輸入與開屏動畫；更多繁體介面細節持續改進
"""
    com.bamboomosaic.llmchat.core.domain.AppLanguage.ENGLISH -> """### 1.0.0-prerelease.2 Highlights

- **Long-press menu fixed**: the message menu now appears exactly where you long-press (a long-standing issue), flipping away from screen edges
- **Streaming stability**: long silences in thinking / web-search no longer misfire as timeouts; switching chats mid-generation no longer sticks the stop button
- **Cold-start restore**: reopening the app returns to your last conversation along with your input draft
- **Cost & safety**: history images are no longer re-sent every turn; backups no longer contain plaintext API keys; export now uses the system file picker
- **Settings & modes**: page-switch animation for the two-pane settings on tablets / landscape; editing a mode no longer overwrites sampling params; the new-chat dialog restores your last prompt
- **Polish**: follow-system theme now actually works; rotation no longer loses input; smoother scrolling in long chats
"""
    else -> """### 1.0.0-prerelease.2 更新亮点

- **长按菜单位置修复**：长按输入 / 输出内容的操作菜单精确跟手（多轮遗留问题），靠近屏幕边缘自动翻转避让
- **流式稳定性**：深度思考 / 联网搜索的长静默不再被误判为超时；生成中切换会话不再卡「停止」
- **冷启动恢复**：重开应用自动回到上次会话，输入草稿同步恢复
- **费用与安全**：历史图片不再每轮重复重传；备份文件不再含明文 API Key；导出改走系统文件选择器
- **设置与模式**：平板 / 横屏双栏设置补切页动画；编辑模式不再误覆盖采样参数；新建对话自动回填上次的补充提示词
- **体验**：「跟随系统」主题真正生效；旋转不再丢失输入与开屏动画；长会话滚动更顺滑
"""
}
