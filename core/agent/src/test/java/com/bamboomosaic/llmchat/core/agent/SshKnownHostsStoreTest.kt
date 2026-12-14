package com.bamboomosaic.llmchat.core.agent

import com.bamboomosaic.llmchat.core.agent.tools.SshKnownHostsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 51 轮：SSH TOFU 信任锚存储单测——init 读取 / remember 持久化 / 重 init 加载 /
 * host 大小写与端口隔离 / 脏数据容错（损坏 JSON、无端口键、null、非字符串）。
 */
class SshKnownHostsStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun storeFile(): File = File(tempFolder.root, SshKnownHostsStore.DEFAULT_FILE_NAME)

    @Test
    fun rememberPersistsAndReinitReloadsFromDisk() {
        SshKnownHostsStore.init(storeFile())
        assertNull(SshKnownHostsStore.fingerprintOf("server.example.com", 22))

        SshKnownHostsStore.remember("server.example.com", 22, "SHA256:abc123")
        assertEquals("SHA256:abc123", SshKnownHostsStore.fingerprintOf("server.example.com", 22))
        assertTrue(storeFile().isFile)

        // 重 init（模拟进程重启）：从持久化文件重新加载
        SshKnownHostsStore.init(storeFile())
        assertEquals("SHA256:abc123", SshKnownHostsStore.fingerprintOf("server.example.com", 22))
    }

    @Test
    fun hostKeyIsCaseInsensitiveAndPortScoped() {
        SshKnownHostsStore.init(storeFile())
        SshKnownHostsStore.remember("MyHost.DB", 2222, "fp1")

        assertEquals("fp1", SshKnownHostsStore.fingerprintOf("myhost.db", 2222))
        assertEquals("fp1", SshKnownHostsStore.fingerprintOf("MYHOST.DB", 2222))
        // 同 host 不同端口互不影响
        assertNull(SshKnownHostsStore.fingerprintOf("myhost.db", 22))
    }

    @Test
    fun forgetRemovesPinAndPersistsRemoval() {
        SshKnownHostsStore.init(storeFile())
        SshKnownHostsStore.remember("h1", 22, "fpA")
        SshKnownHostsStore.forget("h1", 22)

        assertNull(SshKnownHostsStore.fingerprintOf("h1", 22))
        // 删除同步持久化：重 init 后仍无记录（服务器确认换钥后重新 TOFU 的路径）
        SshKnownHostsStore.init(storeFile())
        assertNull(SshKnownHostsStore.fingerprintOf("h1", 22))
    }

    @Test
    fun rememberUpdatesExistingFingerprint() {
        SshKnownHostsStore.init(storeFile())
        SshKnownHostsStore.remember("h2", 22, "fpOld")
        SshKnownHostsStore.remember("h2", 22, "fpNew")
        assertEquals("fpNew", SshKnownHostsStore.fingerprintOf("h2", 22))
    }

    @Test
    fun missingOrCorruptOrNonObjectFileStartsEmptyWithoutThrowing() {
        // 文件不存在：静默空表
        SshKnownHostsStore.init(File(tempFolder.root, "not_exist.json"))
        assertNull(SshKnownHostsStore.fingerprintOf("any", 22))

        // 损坏 JSON：init 不抛异常，按空表处理（全部重新 TOFU）
        val corrupt = File(tempFolder.root, "corrupt.json")
        corrupt.writeText("{not valid json")
        SshKnownHostsStore.init(corrupt)
        assertNull(SshKnownHostsStore.fingerprintOf("any", 22))

        // 非对象 JSON（数组）：同样容错
        val arrayJson = File(tempFolder.root, "array.json")
        arrayJson.writeText("[]")
        SshKnownHostsStore.init(arrayJson)
        assertNull(SshKnownHostsStore.fingerprintOf("any", 22))
    }

    @Test
    fun dirtyEntriesAreSkippedOnLoad() {
        val file = File(tempFolder.root, "dirty.json")
        file.writeText(
            """{"good.host:22":"fpGood","noport.host":"x","null.host:22":null,"num.host:22":123}""",
        )
        SshKnownHostsStore.init(file)

        assertEquals("fpGood", SshKnownHostsStore.fingerprintOf("good.host", 22))
        assertNull(SshKnownHostsStore.fingerprintOf("noport.host", 22))
        assertNull(SshKnownHostsStore.fingerprintOf("null.host", 22))
        assertNull(SshKnownHostsStore.fingerprintOf("num.host", 22))
    }

    @Test
    fun rememberWithoutInitWorksInMemoryOnly() {
        // 未 init（AgentModule 未装配的兜底场景）：不持久化也不抛异常，进程内 TOFU 仍成立
        SshKnownHostsStore.remember("bare.host", 22, "fpBare")
        assertEquals("fpBare", SshKnownHostsStore.fingerprintOf("bare.host", 22))
    }
}
