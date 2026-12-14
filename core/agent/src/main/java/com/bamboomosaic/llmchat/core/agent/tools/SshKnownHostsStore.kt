package com.bamboomosaic.llmchat.core.agent.tools

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 51 轮：SSH TOFU（Trust On First Use）主机密钥指纹存储——替代 StrictHostKeyChecking=no 的
 * 裸信任（同网 MITM 可借裸信任在首次/每次连接截获明文密码）。
 * 语义：首连记录服务器主机公钥指纹作为信任锚；之后再连同一 host:port 时指纹不一致即拒绝
 * （提示中间人风险 / 服务器换钥），一致或首连才放行。校验执行方是 [SshProbe]（exec/probe 共用）。
 * 存储：filesDir/[DEFAULT_FILE_NAME]（AgentModule.provideToolRegistry 启动时 [init]），
 * 内存 ConcurrentHashMap + 每次变更全量回写 JSON。
 * 容错：文件缺失 / JSON 损坏 / 脏条目（无端口、null、非字符串指纹）一律跳过并按空表起步——
 * 丢失记录 = 全部重新 TOFU（安全侧保守：不会把旧指纹误配到新密钥）。
 * host 统一 lowercase 作 key（"host:port"），DNS 大小写不敏感；端口取最后一个冒号后的数字
 * （兼容 IPv6 字面量写法）。
 * 注意：执行环境页删除主机时应同步调 [forget]（UI 层接线，51 轮后续项）——否则删除后重新
 * 添加同地址主机会命中旧指纹被拒。
 */
object SshKnownHostsStore {

    /** 指纹持久化文件名（相对应用 filesDir；init 由 AgentModule 传入完整路径）。 */
    const val DEFAULT_FILE_NAME = "ssh_known_hosts.json"

    /** 单例 JSON 实例：宽进（ignoreUnknownKeys）防厂商风格漂移，出参紧凑。 */
    private val json = Json { ignoreUnknownKeys = true }

    /** 已锚定的信任记录：key = "host:port"（host 统一 lowercase），value = 主机公钥指纹串。 */
    private val known = ConcurrentHashMap<String, String>()

    @Volatile
    private var storeFile: File? = null

    /**
     * 应用启动时由 AgentModule.provideToolRegistry 调用。[file] 缺失或损坏时按空表起步（重新 TOFU）。
     * 未调用 [init] 时本存储仍可用（进程内 TOFU 兜底），仅不持久化。
     */
    fun init(file: File) {
        storeFile = file
        known.clear()
        val loaded: JsonObject = runCatching {
            val text = file.takeIf { it.isFile }?.readText() ?: return
            json.decodeFromString(JsonObject.serializer(), text)
        }.getOrNull() ?: return
        for ((rawKey, value) in loaded) {
            // 容错：非字符串 / null / 空指纹 / 键里没有合法端口的条目全部跳过，不让一条脏数据毁掉整表
            val fingerprint = (value as? JsonPrimitive)
                ?.takeIf { it !is JsonNull && it.isString }
                ?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: continue
            val host = rawKey.substringBeforeLast(':').lowercase()
            val port = rawKey.substringAfterLast(':').toIntOrNull() ?: continue
            known[key(host, port)] = fingerprint
        }
    }

    /** 查询 host:port 的已锚定指纹；无记录（= 首次连接，调 TOFU 锚定）返回 null。 */
    fun fingerprintOf(host: String, port: Int): String? = known[key(host, port)]

    /** 首次连接锚定信任（Trust On First Use）。写内存 + 尽力持久化；无文件时仅内存生效。 */
    fun remember(host: String, port: Int, fingerprint: String) {
        known[key(host, port)] = fingerprint
        persist()
    }

    /**
     * 解除 host:port 的信任锚：服务器确认换钥后在执行环境页删除主机时调用（51 轮 UI 接线属
     * 后续项，核心先行暴露）。无记录时静默。
     */
    fun forget(host: String, port: Int) {
        known.remove(key(host, port))
        persist()
    }

    private fun key(host: String, port: Int): String = "${host.lowercase()}:$port"

    /** 全量回写 JSON；尽力而为（磁盘失败只丢锚定记录 = 下次重新 TOFU，不影响连接功能）。 */
    private fun persist() {
        val file = storeFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(JsonObject(known.mapValues { (_, v) -> JsonPrimitive(v) })))
        }
    }
}
