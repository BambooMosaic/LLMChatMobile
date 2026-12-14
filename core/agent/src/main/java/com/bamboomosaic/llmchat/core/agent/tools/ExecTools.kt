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
import java.util.UUID
import javax.inject.Inject

/**
 * 45 轮：真实命令执行工具集——exec_ssh / exec_termux。
 * exec_ssh：JSch 密码认证，在远程主机执行命令，stdout+stderr 合并回传（上限 8000 字符）。
 * exec_termux：通过 Termux RUN_COMMAND 服务在本机 Termux 环境执行真实 Linux 命令，
 * 输出经 /sdcard 桥文件轮询回收（Termux 无法直接写本应用私有目录）。
 * 两者全部失败路径都返回 success=false + 原因/引导，不抛异常。
 * snapshot.9 轮：exec_ssh 支持 alias 引用应用内「执行环境」预置主机（ToolContext.sshHosts，免传密码）；
 * 连接核心抽成 SshProbe（exec=连接并执行 / probe=只测连通）供工具与设置页「测试连接」共用。
 * 51 轮：SshProbe 连接统一加 TOFU 主机密钥校验（SshKnownHostsStore 首连锚定 / 再连比对），
 * 替代 StrictHostKeyChecking=no 裸信任（同网 MITM 可截获明文密码）。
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
 * 51 轮：连接统一走 [connectAndVerify]——TOFU（Trust On First Use）主机密钥校验，
 * 首连锚定指纹、再连不一致拒绝（替代 StrictHostKeyChecking=no 裸信任，防同网 MITM 截密码）。
 */
object SshProbe {

    const val DEFAULT_TIMEOUT_SEC = 30
    const val MAX_TIMEOUT_SEC = 120
    const val MAX_OUTPUT_CHARS = 8000
    const val POLL_INTERVAL_MS = 200L

    /** 51 轮：TOFU 主机密钥不一致的拒绝文案（exec 与 probe 共用）。 */
    const val HOST_KEY_MISMATCH_MESSAGE =
        "主机密钥与首次连接时不一致，可能存在中间人攻击（或服务器刚更换密钥）。" +
            "如确认是服务器换钥，请在执行环境页删除该主机后重新添加。"

    /**
     * 51 轮：共用「连接 + TOFU 主机密钥校验」流程（exec / probe 同口径）。
     * 连接仍用 StrictHostKeyChecking=no：JSch 严格模式在本应用无 known_hosts 记录时会直接
     * 拒绝首连、拿不到指纹；真正的信任校验在 connect 成功后进行——取 [Session.getHostKey]
     * 的实际主机公钥（JSch 0.1.55 的 getKey() 返回公钥 base64 串，同一密钥编码确定，
     * 等值比较即完成指纹校验）与 [SshKnownHostsStore] 比对：无记录 = 首连锚定（TOFU）后放行；
     * 不一致 = 拒绝并断开（防同网 MITM 截获明文密码）。
     *
     * @return null = 校验通过可继续；非 null = 失败/拒绝原因文本（会话已断开，调用方直接回传失败）。
     */
    private fun connectAndVerify(session: Session, password: String, timeoutMs: Int): String? {
        session.setPassword(password)
        session.setConfig("StrictHostKeyChecking", "no")
        try {
            session.connect(timeoutMs)
        } catch (e: Exception) {
            return "SSH 连接失败：${e.message ?: e.javaClass.simpleName}"
        }
        val fingerprint = session.hostKey?.key?.takeIf { it.isNotBlank() }
            // SSH 握手必然交换主机密钥，null 理论不可达；防御性放行（无从锚定也不误杀极端实现）
            ?: return null
        val recorded = SshKnownHostsStore.fingerprintOf(session.host, session.port)
        if (recorded == null) {
            // 首次连接：信任并记录（Trust On First Use）
            SshKnownHostsStore.remember(session.host, session.port, fingerprint)
            return null
        }
        if (recorded != fingerprint) {
            runCatching { session.disconnect() }
            return HOST_KEY_MISMATCH_MESSAGE
        }
        return null
    }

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
            // 51 轮：连接 + TOFU 主机密钥校验（不通过直接失败返回，命令不会执行）
            connectAndVerify(session, password, timeoutMs)?.let { reason -> return false to reason }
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
            // 51 轮：连接 + TOFU 主机密钥校验（首连锚定 / 不一致拒绝，与 exec 同口径）
            val verifyError = connectAndVerify(session, password, timeoutMs)
            if (verifyError == null) {
                true to "连接成功：${session.host}:${session.port}（${session.userName}）"
            } else {
                false to verifyError
            }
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

/**
 * 调用本机 Termux 执行真实 Linux 命令（RUN_COMMAND 服务 + /sdcard 输出桥文件轮询）。
 * 50 轮 FIX-3：桥文件按调用唯一化（原固定共享文件并发互踩/读错输出）；轮询与结果组装包
 * try/finally——取消（delay 抛 CancellationException）/异常路径也保证桥文件从公共存储清理；
 * 完成判定改为哨兵行（命令末尾追加 `echo __LLMCHAT_DONE_$?`，读到即完成、退出码从哨兵行解析，
 * 作为 success 依据），替代「大小连续两次稳定」启发式，修分批输出（make/pip）被提前截断。
 */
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

        // 2) 构造本次调用唯一的桥文件（50 轮 FIX-3：原固定共享文件并发互踩/读错输出），
        //    构造即先删目标路径（防理论上的随机碰撞）→ 发 RUN_COMMAND Intent（输出重定向到桥文件，
        //    命令末尾追加完成哨兵 echo）
        val bridge = File(BRIDGE_PREFIX + UUID.randomUUID().toString() + BRIDGE_SUFFIX)
        runCatching { bridge.delete() }
        // 哨兵：sh 展开 $? 为原命令退出码；轮询读到 __LLMCHAT_DONE_ 行即完成（替代大小稳定启发式），
        // 退出码从哨兵行解析作为 success 依据；哨兵行本身从回传输出中剥掉
        val fullCmd = "($command; echo $SENTINEL_PREFIX\$?) > $bridge 2>&1"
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

        // 3) 轮询桥文件：读到完成哨兵行即结束（退出码从哨兵行解析），或超时兜底。
        //    50 轮 FIX-3：轮询与结果组装包 try/finally——轮询挂起中用户停止会从 delay 抛出
        //    CancellationException，finally 保证取消/异常路径也清理桥文件（公共存储不残留泄漏输出）。
        return try {
            val deadline = System.currentTimeMillis() + timeoutSec * 1000L
            var timedOut = true
            var exitCode: Int? = null
            while (System.currentTimeMillis() < deadline) {
                delay(POLL_INTERVAL_MS)
                val text = runCatching { bridge.takeIf { it.exists() }?.readText(Charsets.UTF_8) }.getOrNull()
                if (text != null && text.contains(SENTINEL_PREFIX)) {
                    timedOut = false
                    exitCode = SENTINEL_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    break
                }
            }

            // 4) 读取输出：剥掉哨兵行后回传（截断上限不变）
            val output = runCatching { bridge.takeIf { it.exists() }?.readText(Charsets.UTF_8) }
                .getOrNull().orEmpty()
                .lineSequence()
                .filter { !it.contains(SENTINEL_PREFIX) }
                .joinToString("\n")
                .trim()
                .take(MAX_OUTPUT_CHARS)

            when {
                timedOut -> ToolExecutionResult(
                    false,
                    if (output.isBlank()) {
                        "Termux 命令在 $timeoutSec 秒内未完成且未产生输出（未读到完成哨兵）。" +
                            "请确认：已在 Termux 执行 termux-setup-storage、已开启「允许外部应用 RUN_COMMAND」、" +
                            "命令本身能正常执行；长耗时命令可调大 timeout_sec。"
                    } else {
                        "$output\n（等待超时：$timeoutSec 秒内未读到完成哨兵，以上为已捕获的部分输出，命令可能仍在运行）"
                    },
                )
                // 退出码 0 = 成功；无输出也算成功（哨兵证明命令确实执行完成）
                exitCode == 0 && output.isEmpty() ->
                    ToolExecutionResult(true, "Termux 命令执行完成（退出码 0），无 stdout/stderr 输出。")
                exitCode == 0 -> ToolExecutionResult(true, output)
                else -> ToolExecutionResult(
                    false,
                    if (output.isBlank()) {
                        "Termux 命令执行失败（退出码 ${exitCode ?: "未知"}），无输出。"
                    } else {
                        "$output\n（退出码 ${exitCode ?: "未知"}：非 0 表示命令执行出错）"
                    },
                )
            }
        } finally {
            runCatching { bridge.delete() }
        }
    }

    private companion object {
        const val TERMUX_PACKAGE = "com.termux"

        /** 输出桥文件路径前缀/后缀：Termux 无法写本应用私有目录，改写公共存储根下的
         *  唯一约定文件（50 轮 FIX-3：文件名加 UUID 后缀，每次调用唯一），读取后 finally 删除。 */
        const val BRIDGE_PREFIX = "/sdcard/llmchat_termux_out_"
        const val BRIDGE_SUFFIX = ".txt"

        /** 完成哨兵前缀（50 轮 FIX-3）：实际执行命令为 `<原命令>; echo __LLMCHAT_DONE_$?`，
         *  轮询读到含此前缀的行即认为命令执行完成（替代「大小连续两次稳定」启发式，
         *  修分批输出被提前截断）。 */
        const val SENTINEL_PREFIX = "__LLMCHAT_DONE_"

        /** 从哨兵行提取退出码（`__LLMCHAT_DONE_<exit>` → exit）。 */
        val SENTINEL_REGEX = Regex("__LLMCHAT_DONE_(\\d+)")

        const val DEFAULT_TIMEOUT_SEC = 30
        const val MAX_TIMEOUT_SEC = 120
        const val MAX_OUTPUT_CHARS = 8000
        const val POLL_INTERVAL_MS = 500L

        const val TERMUX_NOT_INSTALLED_GUIDE =
            "未安装 Termux：请先安装 Termux（F-Droid/GitHub 版），并在 Termux 中执行 `termux-setup-storage` " +
                "授予存储权限、开启设置里的『允许外部应用 RUN_COMMAND』后再试。"
    }
}
