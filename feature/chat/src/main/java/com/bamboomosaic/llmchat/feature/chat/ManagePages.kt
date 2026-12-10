package com.bamboomosaic.llmchat.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings

/**
 * 48 轮：技能管理 / 模式管理三级页（智能体设置内，嵌入设置弹窗的 verticalScroll Column 渲染）。
 * 风格对齐 WorkspaceManagePage：Surface 圆角卡 + Column + forEach——宿主已有 verticalScroll，
 * 本页内部绝不可再放无固定高度的 LazyColumn（滚动容器内拿到无限高度约束直接崩溃）。
 * 删除走 GlassAlertDialog 二次确认（48 轮 BUG-3 修复：此前行尾「删除」直接回调无确认）。
 */

/** 技能管理三级页：已保存技能（SKILL.md）列表，行尾「导出」「删除」。 */
@Composable
fun SkillManagePage(
    entries: List<ChatViewModel.SkillEntry>,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val s = LocalAppStrings.current
    // BUG-3：删除二次确认——confirmTarget 存待删技能 id，null = 无待确认项
    var confirmTarget by remember { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxWidth()) {
        if (entries.isEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = s.skillManageEmpty,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            entries.forEach { entry ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = entry.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = entry.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = { onExport(entry.id) }) {
                            Text(s.workspaceExportAction, style = MaterialTheme.typography.labelMedium)
                        }
                        TextButton(onClick = { confirmTarget = entry.id }) {
                            Text(
                                text = s.delete,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
    // 删除确认弹窗（同包 GlassAlertDialog，用法对齐 ExecEnvPage SSH 主机删除）
    confirmTarget?.let { target ->
        val label = entries.firstOrNull { it.id == target }?.label ?: target
        GlassAlertDialog(
            onDismissRequest = { confirmTarget = null },
            title = { Text(s.delete) },
            text = { Text(s.deleteEntryConfirm(label)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmTarget = null
                    onDelete(target)
                }) {
                    Text(
                        text = s.delete,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmTarget = null }) { Text(s.cancel) }
            },
        )
    }
}

/** 模式管理三级页：用户自定义智能体模式（save_agent_mode 创建）列表，行尾「导出」「删除」。 */
@Composable
fun ModeManagePage(
    modes: List<com.bamboomosaic.llmchat.core.domain.UserAgentMode>,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val s = LocalAppStrings.current
    // BUG-3：删除二次确认——confirmTarget 存待删模式 id，null = 无待确认项
    var confirmTarget by remember { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxWidth()) {
        if (modes.isEmpty()) {
            Spacer(Modifier.height(20.dp))
            Text(
                text = s.modeManageEmpty,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            modes.forEach { mode ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = mode.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = mode.prompt,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(onClick = { onExport(mode.id) }) {
                            Text(s.workspaceExportAction, style = MaterialTheme.typography.labelMedium)
                        }
                        TextButton(onClick = { confirmTarget = mode.id }) {
                            Text(
                                text = s.delete,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
    // 删除确认弹窗（同包 GlassAlertDialog，用法对齐 ExecEnvPage SSH 主机删除）
    confirmTarget?.let { target ->
        val label = modes.firstOrNull { it.id == target }?.name ?: target
        GlassAlertDialog(
            onDismissRequest = { confirmTarget = null },
            title = { Text(s.delete) },
            text = { Text(s.deleteEntryConfirm(label)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmTarget = null
                    onDelete(target)
                }) {
                    Text(
                        text = s.delete,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmTarget = null }) { Text(s.cancel) }
            },
        )
    }
}
