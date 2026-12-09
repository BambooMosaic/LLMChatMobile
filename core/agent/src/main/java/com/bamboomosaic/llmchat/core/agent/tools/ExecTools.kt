package com.bamboomosaic.llmchat.core.agent.tools

import android.content.Context
import android.content.Intent
import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject

/**
 * 45 轮：真实命令执行工具集——exec_ssh / exec_termux。
 * exec_ssh：JSch 密码认证，在远程主机执行命令，stdout+stderr 合并回传（上限 8000 字符）。
 * exec_termux：通过 Termux RUN_COMMAND 服务在本机 Termux 环境执行真实 Linux 命令，
 * 输出经 /sdcard 桥文件轮询回收（Termux 无法直接写本应用私有目录）。
 * 两者全部失败路径都返回 success=false + 原因/引导，不抛异常。
 * snapshot.9 轮：exec_ssh 支持 alias 引用应用内「执行环境」预置主机（ToolContext.sshHosts，免传密码）；
 * 连接核心抽成 SshProbe（exec=连接并执行 / probe=只测连通）供工具与设置页「测试连接」共用。
 */

/** 解析 JSON 对象参数；非法 JSON / 非对象返回 null。 */
private fun parseArgs(argsJson: String): JsonObject? = try {
    Json.parseToJsonElement(argsJson) as? JsonObject
} catch (e: Exception) {
    null
}

/** 取对象某键的标量文本（字符串/数字/布尔原样；缺失或 null 返回空串）。 */
private fun JsonObject.scalar(key: String): String = (this[key] as? JsonPrimitive)
    ?.takeIf { it !is JsonNull }?.contentOrNull?.trim().orEmpty()

// ==================== exec_ssh ====================

/**
 * SSH 连接核心（连接并执行命令 / 只测连通），供 exec_ssh 工具与设置页「测试连接」共用。
 * 非挂起实现：JSch 本身即阻塞式 API，工具执行运行在 Dispatchers.IO（ToolRegistry），
 * 轮询等待用 Thread.sleep；设置页调用方自行放在协程/IO 线程即可。
 */
object SshProbe {

    const val DEFAULT_TIMEOUT_SEC = 30
    const val MAX_TIMEOUT_SEC = 120
    const val MAX_OUTPUT_CHARS = 8000
    const val POLL_INTERVAL_MS = 200L

    /**
     * 连接并执行命令。返回 (exit==0 且通道正常关闭, "[exit=N] 输出" 文本)；
     * 失败路径返回 (false, 原因文本)，不抛异常。
     */
    fun exec(
        host: String,
        port: Int,
        username: String,
        password: String,
        command: String,
        timeoutSec: Int,
    ): Pair<Boolean, String> {
        val timeoutMs = timeoutSec * 1000
        val session: Session = try {
            JSch().getSession(username, host, port)
        } catch (e: Exception) {
            return false to "SSH 会话创建失败：${e.message ?: e.javaClass.simpleName}"
        }
        var channel: ChannelExec? = null
        try {
            session.setPassword(password)
            // 不校验 host key（移动端无 known_hosts 体系；模型侧提示词已注明风险场景）
            session.setConfig("StrictHostKeyChecking", "no")
            session.connect(timeoutMs)
            channel = session.openChannel("exec") as? ChannelExec
                ?: return false to "无法打开 SSH exec 通道"
            channel.setCommand(command)
            val stdout = ByteArrayOutputStream()
            val stderr = ByteArrayOutputStream()
            channel.setOutputStream(stdout)
            channel.setErrStream(stderr)
            channel.connect(timeoutMs)
            // 等通道关闭或超时（调用方在 IO 线程，阻塞等待即可）
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!channel.isClosed && System.currentTimeMillis() < deadline) {
                Thread.sleep(POLL_INTERVAL_MS)
            }
            val exit = if (channel.isClosed) channel.exitStatus else -1
            val combined = (stdout.toString("UTF-8") + stderr.toString("UTF-8")).trim()
            val output = if (combined.isEmpty()) "（无输出）" else combined.take(MAX_OUTPUT_CHARS)
            val text = "[exit=$exit]\n$output" + if (!channel.isClosed) "\n（等待超时，以上为已捕获的部分输出）" else ""
            return (exit == 0 && channel.isClosed) to text
        } catch (e: Exception) {
            return false to "SSH 执行失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            runCatching { channel?.disconnect() }
            runCatching { session.disconnect() }
        }
    }

    /** 只连接验证：connect 成功即断开。返回 (是否成功, ok 文本/失败原因)，不抛异常。 */
    fun probe(
        host: String,
        port: Int,
        username: String,
        password: String,
        timeoutMs: Int = 8000,
    ): Pair<Boolean, String> {
        val session: Session = try {
            JSch().getSession(username, host, port)
        } catch (e: Exception) {
            return false to "SSH 会话创建失败：${e.message ?: e.javaClass.simpleName}"
        }
        return try {
            session.setPassword(password)
            session.setConfig("StrictHostKeyChecking", "no")
            session.connect(timeoutMs)
            true to "连接成功：${session.host}:${session.port}（${session.userName}）"
        } catch (e: Exception) {
            false to "连接失败：${e.message ?: e.javaClass.simpleName}"
        } finally {
            runCatching { session.disconnect() }
        }
    }
}

/** SSH 远程执行（JSch，密码认证）。支持 alias 引用应用内「执行环境」预置主机（免传密码）。 */
class ExecSshTool : AgentTool {

    override val name = "exec_ssh"

    override val description =
        "通过 SSH 连接远程电脑/服务器并执行 shell 命令，返回合并后的 stdout/stderr 与退出码。" +
            "当前仅支持密码认证；连接参数可用 alias 引用应用内「执行环境」保存的 SSH 主机（免传密码），" +
            "或显式传 host/username/password，二者二选一；适合操作用户的其他机器（构建、部署、查日志、远程运维等）。"

    override val parametersJson =
        """{"type":"object","properties":{"alias":{"type":"string","description":"使用应用内「执行环境」保存的 SSH 主机（免传 host/username/password）；提供时忽略显式连接参数"},"host":{"type":"string","description":"SSH 主机地址（IP 或域名）；alias 与显式参数二选一"},"port":{"type":"string","description":"可选：端口，默认 22（仅显式连接时生效，alias 主机使用保存的端口）"},"username":{"type":"string","description":"SSH 用户名；alias 与显式参数二选一"},"password":{"type":"string","description":"SSH 密码（当前仅支持密码认证）；alias 与显式参数二选一"},"command":{"type":"string","description":"要在远程主机上执行的命令行"},"timeout_sec":{"type":"string","description":"可选：连接与执行超时秒数，1~120，默认 30"}},"required":["command"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 command（连接参数用 alias 或显式 host/username/password 二选一）")
        val command = obj.scalar("command")
        if (command.isEmpty()) {
            return ToolExecutionResult(false, "缺少 command：请提供要在远程主机上执行的命令行")
        }
        val alias = obj.scalar("alias")
        val timeoutSec = obj.scalar("timeout_sec").toIntOrNull()?.coerceIn(1, SshProbe.MAX_TIMEOUT_SEC) ?: SshProbe.DEFAULT_TIMEOUT_SEC

        val host: String
        val port: Int
        val username: String
        val password: String
        if (alias.isNotEmpty()) {
            val credential = context.sshHosts[alias]
                ?: return ToolExecutionResult(
                    false,
                    "未找到 SSH 主机「$alias」（可用：${context.sshHosts.keys.joinToString("、").ifEmpty { "无，请在设置 → 偏好设置 → 执行环境 添加" }}）",
                )
            // alias 命中：host/port/username/password 全部取自预置凭据，忽略显式连接参数
            host = credential.host
            port = credential.port
            username = credential.username
            password = credential.password
        } else {
            host = obj.scalar("host")
            username = obj.scalar("username")
            password = obj.scalar("password")
            if (host.isEmpty() || username.isEmpty() || password.isEmpty()) {
                return ToolExecutionResult(
                    false,
                    "参数缺失：连接参数请二选一——alias（应用内「执行环境」已保存的主机）或显式 host + username + password",
                )
            }
            port = obj.scalar("port").toIntOrNull()?.takeIf { it in 1..65535 } ?: 22
        }
        val (ok, text) = SshProbe.exec(host, port, username, password, command, timeoutSec)
        return ToolExecutionResult(ok, text)
    }
}

// ==================== exec_termux ====================

/** 调用本机 Termux 执行真实 Linux 命令（RUN_COMMAND 服务 + /sdcard 输出桥文件轮询）。 */
class ExecTermuxTool @Inject constructor(
    @ApplicationContext private val appContext: Context,
) : AgentTool {

    override val name = "exec_termux"

    override val description =
        "调用设备上已安装的 Termux 执行真实 Linux 命令（python/gcc/git/curl 等），返回命令输出。" +
            "需用户已安装 Termux、已授存储权限并开启「允许外部应用 RUN_COMMAND」；未安装时返回安装引导。"

    override val parametersJson =
        """{"type":"object","properties":{"command":{"type":"string","description":"要执行的 shell 命令行（在 Termux 环境中执行，可含管道与重定向）"},"timeout_sec":{"type":"string","description":"可选：等待超时秒数，1~120，默认 30"}},"required":["command"]}"""

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = parseArgs(argsJson)
            ?: return ToolExecutionResult(false, "参数解析失败，需要 command（timeout_sec 可选）")
        val command = obj.scalar("command")
        if (command.isEmpty()) return ToolExecutionResult(false, "缺少 command：请提供要在 Termux 中执行的命令行")
        val timeoutSec = obj.scalar("timeout_sec").toIntOrNull()?.coerceIn(1, MAX_TIMEOUT_SEC) ?: DEFAULT_TIMEOUT_SEC

        // 1) 安装检测（NotFoundException 等一律视为未安装，走引导）
        val installed = try {
            appContext.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
            true
        } catch (e: Exception) {
            false
        }
        if (!installed) return ToolExecutionResult(false, TERMUX_NOT_INSTALLED_GUIDE)

        // 2) 清理旧桥文件 → 发 RUN_COMMAND Intent（输出重定向到 /sdcard 桥文件）
        val bridge = File(BRIDGE_PATH)
        runCatching { if (bridge.exists()) bridge.delete() }
        val fullCmd = "($command) > $BRIDGE_PATH 2>&1"
        val intent = Intent().apply {
            setClassName(TERMUX_PACKAGE, "com.termux.app.RunCommandService")
            action = "com.termux.app.RUN_COMMAND_ACTION"
            putExtra("com.termux.app.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/sh")
            putExtra("com.termux.app.RUN_COMMAND_ARGUMENTS", arrayOf("-c", fullCmd))
            putExtra("com.termux.app.RUN_COMMAND_WORKDIR", "/")
            putExtra("com.termux.app.RUN_COMMAND_BACKGROUND", false)
        }
        // SecurityException（未开「允许外部应用」）等发送失败统一捕获
        val sent = runCatching { appContext.startService(intent) }
        if (sent.isFailure) {
            val cause = sent.exceptionOrNull()
            val reason = "${cause?.javaClass?.simpleName ?: "未知异常"}: ${cause?.message ?: "未知原因"}"
            return ToolExecutionResult(
                false,
                "无法调用 Termux 执行服务（$reason）。" +
                    "请在 Termux 中执行 termux-setup-storage 授予存储权限，并开启 Termux 设置里的「允许外部应用 RUN_COMMAND」后再试。",
            )
        }

        // 3) 轮询桥文件：出现且大小连续两次稳定（500ms 间隔）即认为命令写完，或超时
        val deadline = System.currentTimeMillis() + timeoutSec * 1000L
        var lastSize = -1L
        var stableRounds = 0
        var timedOut = true
        while (System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val size = runCatching { bridge.takeIf { it.exists() }?.length() ?: -1L }.getOrDefault(-1L)
            if (size >= 0 && size == lastSize) {
                stableRounds++
                if (stableRounds >= STABLE_ROUNDS) {
                    timedOut = false
                    break
                }
            } else {
                stableRounds = 0
                lastSize = size
            }
        }

        val output = runCatching { bridge.takeIf { it.exists() }?.readText(Charsets.UTF_8) }
            .getOrNull()?.take(MAX_OUTPUT_CHARS).orEmpty()
        runCatching { bridge.delete() }

        if (output.isBlank()) {
            return ToolExecutionResult(
                false,
                if (timedOut) {
                    "Termux 命令在 $timeoutSec 秒内未产生任何输出。请确认：已在 Termux 执行 termux-setup-storage、" +
                        "已开启「允许外部应用 RUN_COMMAND」、命令本身能正常执行。"
                } else {
                    "Termux 命令执行完成，但没有产生输出（stdout/stderr 均为空）。"
                },
            )
        }
        return ToolExecutionResult(
            true,
            if (timedOut) "$output\n（等待超时，以上为已捕获的部分输出）" else output,
        )
    }

    private companion object {
        const val TERMUX_PACKAGE = "com.termux"

        /** 输出桥文件：Termux 无法写本应用私有目录，改写公共存储根下的约定文件，读取后删除。 */
        const val BRIDGE_PATH = "/sdcard/llmchat_termux_out.txt"

        const val DEFAULT_TIMEOUT_SEC = 30
        const val MAX_TIMEOUT_SEC = 120
        const val MAX_OUTPUT_CHARS = 8000
        const val POLL_INTERVAL_MS = 500L
        const val STABLE_ROUNDS = 2

        const val TERMUX_NOT_INSTALLED_GUIDE =
            "未安装 Termux：请先安装 Termux（F-Droid/GitHub 版），并在 Termux 中执行 `termux-setup-storage` " +
                "授予存储权限、开启设置里的『允许外部应用 RUN_COMMAND』后再试。"
    }
}
