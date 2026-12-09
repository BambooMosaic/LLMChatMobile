package com.bamboomosaic.llmchat.core.domain

/**
 * 45 轮：SSH 预置主机（「执行环境」设置页管理；password 由 SettingsStore 存取时处理加密）。
 * 模型经 exec_ssh 工具按 [alias] 引用主机执行远程命令。
 */
data class SshHostConfig(
    val id: String,          // UUID
    val alias: String,       // 模型调用 exec_ssh 的 alias
    val host: String,
    val port: Int = 22,
    val username: String,
    val password: String,
    val isDefault: Boolean = false,
)
