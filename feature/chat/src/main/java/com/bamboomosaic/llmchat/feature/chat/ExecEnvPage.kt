package com.bamboomosaic.llmchat.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bamboomosaic.llmchat.core.domain.SshHostConfig
import com.bamboomosaic.llmchat.feature.chat.i18n.LocalAppStrings
import java.util.UUID

/**
 * 45 轮：执行环境三级页（嵌入设置弹窗的 verticalScroll Column 内渲染）。
 * 上：Termux 卡片（安装状态 + 开通三步说明 + 打开应用 / 发送测试命令）；
 * 下：SSH 主机卡片（添加 / 测试连接 / 编辑 / 删除 + 默认徽章 + 添加编辑弹窗）。
 * 注意：宿主已有 verticalScroll，本页内部一律 Column + forEach——滚动容器内再放
 * 无固定高度的 LazyColumn 会拿到无限高度约束直接崩溃，绝不可用。
 * SshProbe 连通性测试由 ChatViewModel 执行，本页只回调并回显 [testResult]。
 */

/** 最近一次测试触发的位置（结果回显到对应卡片下方）。 */
private sealed interface ExecTestTarget {
    data object Termux : ExecTestTarget
    data class Ssh(val hostId: String) : ExecTestTarget
}

@Composable
fun ExecEnvPage(
    termuxInstalled: Boolean,
    testResult: String?,
    sshHosts: List<SshHostConfig>,
    onOpenTermux: () -> Unit,
    onTestTermux: () -> Unit,
    onSaveHost: (SshHostConfig) -> Unit,
    onDeleteHost: (String) -> Unit,
    onTestHost: (SshHostConfig) -> Unit,
) {
    val s = LocalAppStrings.current

    var lastTestTarget by remember { mutableStateOf<ExecTestTarget?>(null) }
    var addingHost by remember { mutableStateOf(false) }
    var editingHost by remember { mutableStateOf<SshHostConfig?>(null) }

    Column(modifier = Modifier.fillMaxWidth()) {
        // ===== Termux 卡片 =====
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = s.termuxSectionTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (termuxInstalled) s.termuxStatusInstalled else s.termuxStatusMissing,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (termuxInstalled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = s.termuxSetupSteps,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onOpenTermux) { Text(s.termuxOpenApp) }
                    TextButton(onClick = {
                        lastTestTarget = ExecTestTarget.Termux
                        onTestTermux()
                    }) { Text(s.termuxSendTest) }
                }
                if (lastTestTarget is ExecTestTarget.Termux && testResult != null) {
                    ExecTestResultLine(testResult, ok = testResult == s.sshTestOk)
                }
            }
        }

        // ===== SSH 主机区块 =====
        Spacer(Modifier.height(16.dp))
        Text(
            text = s.sshSectionTitle,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = { addingHost = true }, modifier = Modifier.fillMaxWidth()) {
            Text("+ " + s.sshAddHost)
        }

        if (sshHosts.isEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = s.sshEmptyList,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Spacer(Modifier.height(4.dp))
            sshHosts.forEach { host ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                ) {
                    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = host.alias,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (host.isDefault) {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = s.sshDefaultBadge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${host.host}:${host.port} · ${host.username}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            ExecCompactAction(s.sshTestConnection) {
                                lastTestTarget = ExecTestTarget.Ssh(host.id)
                                onTestHost(host)
                            }
                            ExecCompactAction(s.edit) { editingHost = host }
                            ExecCompactAction(s.delete, color = MaterialTheme.colorScheme.error) {
                                // 免二次确认（主机条目可随时重加）；默认标记处理在 VM 侧
                                onDeleteHost(host.id)
                                if (lastTestTarget is ExecTestTarget.Ssh &&
                                    (lastTestTarget as ExecTestTarget.Ssh).hostId == host.id
                                ) {
                                    lastTestTarget = null
                                }
                            }
                        }
                        if (lastTestTarget is ExecTestTarget.Ssh &&
                            (lastTestTarget as ExecTestTarget.Ssh).hostId == host.id &&
                            testResult != null
                        ) {
                            ExecTestResultLine(testResult, ok = testResult == s.sshTestOk)
                        }
                    }
                }
            }
        }
    }

    // 添加 / 编辑弹窗
    if (addingHost || editingHost != null) {
        SshHostEditDialog(
            initial = editingHost,
            existingHosts = sshHosts,
            onSave = { host ->
                onSaveHost(host)
                addingHost = false
                editingHost = null
            },
            onDismiss = {
                addingHost = false
                editingHost = null
            },
        )
    }
}

/** 测试结果回显行：成功绿色 / 失败红色。 */
@Composable
private fun ExecTestResultLine(result: String, ok: Boolean) {
    Text(
        text = result,
        style = MaterialTheme.typography.labelMedium,
        color = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** 紧凑文字按钮：卡片操作行专用（小内边距 + 小字号，三个按钮不溢出）。 */
@Composable
private fun ExecCompactAction(
    label: String,
    color: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = color,
            maxLines = 1,
        )
    }
}

/** SSH 主机添加/编辑弹窗：alias/host/port/username/password 五项 + 「设为默认」；50 轮起 alias 与其他主机重复时红字提示且不保存（重名会致 exec_ssh 静默路由到错误主机）。 */
@Composable
private fun SshHostEditDialog(
    initial: SshHostConfig?,
    existingHosts: List<SshHostConfig>,
    onSave: (SshHostConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalAppStrings.current
    var alias by remember { mutableStateOf(initial?.alias.orEmpty()) }
    var host by remember { mutableStateOf(initial?.host.orEmpty()) }
    var portText by remember { mutableStateOf(initial?.port?.toString() ?: "22") }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf(initial?.password.orEmpty()) }
    var isDefault by remember { mutableStateOf(initial?.isDefault ?: false) }
    var aliasDuplicate by remember { mutableStateOf(false) }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) s.sshAddHost else s.edit) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = alias,
                    onValueChange = {
                        alias = it
                        aliasDuplicate = false
                    },
                    label = { Text(s.sshAliasLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (aliasDuplicate) {
                    Text(
                        text = s.sshAliasDuplicate,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(s.sshHostLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text(s.sshPortLabel) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(s.sshUserLabel) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(s.sshPasswordLabel) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(checked = isDefault, onCheckedChange = { isDefault = it })
                    Text(s.setDefault, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = alias.isNotBlank() && host.isNotBlank() && username.isNotBlank(),
                onClick = {
                    val trimmedAlias = alias.trim()
                    // 50 轮：与「其他主机」（排除正在编辑的这台）alias 重复 → 红字提示，不回调保存
                    if (existingHosts.any { it.id != initial?.id && it.alias == trimmedAlias }) {
                        aliasDuplicate = true
                    } else {
                        onSave(
                            SshHostConfig(
                                id = initial?.id ?: UUID.randomUUID().toString(),
                                alias = trimmedAlias,
                                host = host.trim(),
                                port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: 22,
                                username = username.trim(),
                                password = password,
                                isDefault = isDefault,
                            ),
                        )
                    }
                },
            ) { Text(s.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
        },
    )
}
