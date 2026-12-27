package com.bamboomosaic.llmchat.feature.chat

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
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.PaddingValues
import com.bamboomosaic.llmchat.core.domain.AppSettings
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings

/**
 * 47 轮：智能体设置二级页（原「偏好设置」内 Agent 区块整体迁入）。
 * 48 轮：原内联「模式管理」区块迁出为三级页——本页改为「技能管理」「模式管理」两个入口 MenuRow。
 * 区块顺序：开关与迭代轮次 → 工作区存储位置 → 导出当前工作区 →
 * 工作区管理/执行环境/技能管理/模式管理入口。
 */
@Composable
internal fun AgentSettingsPage(
    settings: AppSettings,
    onSetAgentEnabled: (Boolean) -> Unit,
    onSetAgentMaxIterations: (Int) -> Unit,
    /** 58 轮：有头浏览器开关（开启后 browser_read 路由到可见 WebView 实时执行）。 */
    onSetHeadedBrowserEnabled: (Boolean) -> Unit = {},
    /** 61 轮：有头浏览器自动弹出开关（默认关——经「浏览器」chip 手动调出）。 */
    onSetHeadedBrowserAutoShow: (Boolean) -> Unit = {},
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
    /** 48 轮：跳技能管理三级页（SKILL_MANAGE）。 */
    onOpenSkillManage: () -> Unit = {},
    /** 48 轮：跳模式管理三级页（MODE_MANAGE）。 */
    onOpenModeManage: () -> Unit = {},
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
        HapticSwitch(checked = settings.agentEnabled, onCheckedChange = { onSetAgentEnabled(it) })
    }
    Text(
        text = s.agentEnableHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // 58 轮：有头浏览器开关（开启后 agent 的 browser_read 路由到可见 WebView 实时执行）
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = s.headedBrowserEnableLabel,
            style = MaterialTheme.typography.bodyMedium,
        )
        HapticSwitch(checked = settings.headedBrowserEnabled, onCheckedChange = { onSetHeadedBrowserEnabled(it) })
    }
    Text(
        text = s.headedBrowserEnableHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    // 61 轮：自动弹出开关（默认关——agent 调 browser_read 不自动弹浮层，经「浏览器」chip 手动调出；
    // 附件单击预览是用户显式操作，不受此开关影响）
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = s.headedBrowserAutoShowLabel,
            style = MaterialTheme.typography.bodyMedium,
        )
        HapticSwitch(checked = settings.headedBrowserAutoShow, onCheckedChange = { onSetHeadedBrowserAutoShow(it) })
    }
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

    // ===== 48 轮：技能管理 / 模式管理三级页入口（列表与删除导出迁至独立子页渲染）=====
    Spacer(Modifier.height(8.dp))
    MenuRow(
        label = s.skillManageTitle,
        onClick = onOpenSkillManage,
    )
    Text(
        text = s.skillManageEntryHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 10.dp),
    )
    Spacer(Modifier.height(8.dp))
    MenuRow(
        label = s.agentModeManageTitle,
        onClick = onOpenModeManage,
    )
    Text(
        text = s.modeManageEntryHint,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 10.dp),
    )
}
