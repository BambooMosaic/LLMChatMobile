package com.bamboomosaic.llmchat.feature.chat

import android.widget.Toast
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.PaddingValues
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.core.domain.UserAgentMode
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings

/**
 * 47 轮：智能体设置二级页（原「偏好设置」内 Agent 区块整体迁入）+ 用户自定义模式管理。
 * 区块顺序：开关与迭代轮次 → 工作区存储位置 → 导出当前工作区 → 工作区管理/执行环境入口 → 模式管理。
 */
@Composable
internal fun AgentSettingsPage(
    settings: AppSettings,
    onSetAgentEnabled: (Boolean) -> Unit,
    onSetAgentMaxIterations: (Int) -> Unit,
    // ===== 40 轮：工作区存储位置 =====
    workspaceLocation: String,
    publicStorageGranted: Boolean,
    onSetWorkspaceLocationAndMigrate: (String) -> Unit,
    onExportWorkspace: () -> Unit,
    onRequestPublicStorage: () -> Unit,
    /** 跳工作区管理三级页（WORKSPACES）。 */
    onOpenWorkspaceManage: () -> Unit = {},
    /** 跳执行环境三级页（EXEC_ENV）。 */
    onOpenExecEnv: () -> Unit = {},
    // ===== 47 轮：用户自定义智能体模式管理 =====
    userAgentModes: List<UserAgentMode> = emptyList(),
    onDeleteUserAgentMode: (String) -> Unit = {},
) {
    val s = LocalAppStrings.current

    // ===== 37 轮：Agent 开关（实验区块标题保留「实验」标记）=====
    Text(s.agentSectionTitle, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(s.agentEnableLabel, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = settings.agentEnabled, onCheckedChange = { onSetAgentEnabled(it) })
    }
    Text(
        text = s.agentEnableHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    Text(s.agentMaxIterationsLabel, style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            onClick = { onSetAgentMaxIterations((settings.agentMaxIterations - 1).coerceIn(1, 100)) },
            enabled = settings.agentMaxIterations > 1,
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.width(40.dp),
        ) { Text("−") }
        Text(
            text = "${settings.agentMaxIterations}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(40.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        TextButton(
            onClick = { onSetAgentMaxIterations((settings.agentMaxIterations + 1).coerceIn(1, 100)) },
            enabled = settings.agentMaxIterations < 100,
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.width(40.dp),
        ) { Text("+") }
    }
    Text(
        text = s.agentMaxIterationsHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    // ===== 40 轮：工作区存储位置（private = 应用私有 / public = 根目录 workspace/）=====
    Spacer(Modifier.height(12.dp))
    Text(s.workspaceLocationLabel, style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // 胶囊样式仿模式弹窗 tabRow 的 Surface 双选（选中 primaryContainer 高亮）
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (workspaceLocation == "private") MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.clickable {
                if (workspaceLocation != "private") onSetWorkspaceLocationAndMigrate("private")
            },
        ) {
            Text(
                text = s.workspaceLocPrivate,
                style = MaterialTheme.typography.labelMedium,
                color = if (workspaceLocation == "private") MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
            )
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (workspaceLocation == "public") MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.clickable {
                if (workspaceLocation == "public") return@clickable
                // 未授权时不允许切换：拉起系统授权页并提示，授权回来再点一次生效
                if (publicStorageGranted) onSetWorkspaceLocationAndMigrate("public")
                else onRequestPublicStorage()
            },
        ) {
            Text(
                text = s.workspaceLocPublic,
                style = MaterialTheme.typography.labelMedium,
                color = if (workspaceLocation == "public") MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
            )
        }
    }
    Text(
        text = if (workspaceLocation == "public") s.workspaceLocPublicHint else s.workspaceLocPrivateHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // public 档授权状态行：未授权红色按钮拉起授权页；已授权普通文字
    if (workspaceLocation == "public") {
        Spacer(Modifier.height(4.dp))
        if (publicStorageGranted) {
            Text(
                text = s.workspacePublicPermGranted,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = s.workspacePublicPermMissing,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onRequestPublicStorage() }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
    // 导出当前工作区（SAF zip）
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = onExportWorkspace) {
        Text(s.workspaceExportCurrent, style = MaterialTheme.typography.bodyMedium)
    }
    // 45 轮：工作区管理三级页入口（浏览全部工作区与文件 / 克隆 / 导出 / 导入 / 删除）
    Spacer(Modifier.height(8.dp))
    MenuRow(
        label = s.workspaceManageTitle,
        onClick = onOpenWorkspaceManage,
    )
    Text(
        text = s.workspaceManageEntryHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 10.dp),
    )
    // 45 轮：执行环境三级页入口（Termux 开通状态 + SSH 主机管理）
    Spacer(Modifier.height(8.dp))
    MenuRow(
        label = s.execEnvTitle,
        onClick = onOpenExecEnv,
    )
    Text(
        text = s.execEnvEntryHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 10.dp),
    )

    // ===== 47 轮：模式管理（内置 5 模式固定；用户模式由 save_agent_mode 创建，可删除）=====
    Spacer(Modifier.height(16.dp))
    Text(s.agentModeManageTitle, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(4.dp))
    Text(
        text = s.agentModeManageHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    val context = LocalContext.current
    if (userAgentModes.isEmpty()) {
        Text(
            text = s.noConfig,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    } else {
        userAgentModes.forEach { mode ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = mode.name,
                        style = MaterialTheme.typography.bodyMedium,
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
                TextButton(onClick = {
                    onDeleteUserAgentMode(mode.id)
                    Toast.makeText(context, s.userAgentModeDeleted, Toast.LENGTH_SHORT).show()
                }) {
                    Text(
                        text = s.delete,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}
