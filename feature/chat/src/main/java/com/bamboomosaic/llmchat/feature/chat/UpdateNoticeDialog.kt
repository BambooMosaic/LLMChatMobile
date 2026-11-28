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
                    text = "更新公告",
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
                    MarkdownText(content = UPDATE_NOTICE_BODY, enableHorizontalScroll = false)
                }
                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("开始使用")
                    }
                }
            }
        }
    }
}

private const val UPDATE_NOTICE_BODY = """### 1.0.0-prerelease.1 更新亮点

- **长按菜单位置修复**：长按输出内容弹出的操作菜单终于精确跟手（此前长消息偏移严重），靠近屏幕边缘自动翻转避让
- **流式稳定性**：深度思考模型首字前与联网搜索期间的长静默不再被误判为超时中断
- **冷启动恢复**：重开应用自动回到上次会话（此前必然开空新会话）；会话草稿恢复同样修复
- **生成中切换**：生成中途切走会话不再让发送键永久卡在「停止」
- **Token 费用**：历史消息不再重复携带图片重传，多轮带图对话的请求体积大幅下降
- **备份安全**：备份文件不再包含明文 API Key；会话导出改走系统文件选择器（原直写下载目录在各安卓版本上均会失败）
- **主题与体验**：「跟随系统」主题开关真正生效（按系统深浅自动切换配对配色）；横竖屏旋转不再丢失正在输入的文字、不再重播开屏动画
"""
