package com.bamboomosaic.llmchat.core.localllm

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.OpenableColumns
import com.bamboomosaic.llmchat.core.domain.LocalModelInfo
import com.bamboomosaic.llmchat.core.domain.LocalLlmErrorKind
import com.bamboomosaic.llmchat.core.domain.LocalLlmException
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import com.bamboomosaic.llmchat.core.localllm.arm.gguf.GgufMetadataReader
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 62 轮：本地模型文件仓库——SAF 导入（复制到应用私有目录）、注册表读写、删除、
 * 设备能力检测（内存/存储/架构）。文件为用户数据：只写在 filesDir/localmodels/，
 * 只删自己创建的文件，绝不触碰其他目录。
 */
@Singleton
class LocalModelStore @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val settingsRepository: SettingsRepository,
) {
    private val ggufReader: GgufMetadataReader = GgufMetadataReader.create()

    /** 模型目录（应用私有；卸载应用即随之清除，属规格允许的明确处理）。 */
    fun modelsDir(): File = File(appContext.filesDir, LocalLlmConstants.MODEL_DIR_NAME)

    /** 存储剩余空间（模型目录所在分区）。 */
    fun freeStorageBytes(): Long = runCatching {
        StatFs(modelsDir().apply { mkdirs() }.absolutePath).availableBytes
    }.getOrDefault(0L)

    /** 可用内存（ActivityManager 口径）。 */
    fun availableRamBytes(): Long = runCatching {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.availMem
    }.getOrDefault(0L)

    /** 总内存。 */
    fun totalRamBytes(): Long = runCatching {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.totalMem
    }.getOrDefault(0L)

    /** CPU 架构（首选项）。 */
    fun cpuAbi(): String = Build.SUPPORTED_ABIS?.firstOrNull().orEmpty()

    /**
     * 64 轮：SoC 型号（设备状态卡展示，无新权限）。
     * 取值优先级：`Build.SOC_MODEL`（API 31+ 官方，如 "SM8250"）→ 系统属性
     * `ro.soc.model`（getprop）→ `ro.board.platform`（老平台代号如 "kona"）→ 空串（UI 显示「未知」）。
     */
    fun socModel(): String = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            val soc = Build.SOC_MODEL
            if (!soc.isNullOrBlank()) return@runCatching soc
        }
        readSystemProperty("ro.soc.model").takeIf { it.isNotBlank() }
            ?: readSystemProperty("ro.board.platform").takeIf { it.isNotBlank() }
            ?: ""
    }.getOrDefault("")

    /** getprop 轻量读取（1s 超时兜底；getprop 输出极小，无缓冲死锁风险）。 */
    private fun readSystemProperty(key: String): String = runCatching {
        val proc = ProcessBuilder("getprop", key).start()
        try {
            if (!proc.waitFor(1, java.util.concurrent.TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return@runCatching ""
            }
            proc.inputStream.bufferedReader().readText().trim()
        } finally {
            proc.destroy()
        }
    }.getOrDefault("")

    /**
     * 内存占用估算（字节）：文件大小 × 1.25（含激活余量）+ KV cache
     * （每 token 字节 × 有效上下文；64 轮补起每 token 字节按高级 JSON 的 cache_type_k/v
     * 量化折减，保守向上取整，无效 JSON 回退注册表 fp16 口径；kvBytesPerToken=0 时跳过 KV 分项）。
     * 仅用于加载前「明显不足」拦截与设备卡展示，非精确值。
     */
    fun estimateRamBytes(model: LocalModelInfo, effectiveContextTokens: Int = 0): Long {
        val base = (model.sizeBytes * LocalLlmConstants.RAM_ESTIMATE_FACTOR).toLong()
        val kvPerToken = LocalAdvancedParams.effectiveKvPerToken(model)
        return base + KvCacheEstimate.totalBytes(kvPerToken, effectiveContextTokens)
    }

    /** 模型文件是否真实存在（注册表状态即时核对，UI 红字提示用）。 */
    fun fileExists(model: LocalModelInfo): Boolean =
        File(modelsDir(), model.fileName).let { it.exists() && it.length() == model.sizeBytes }

    /**
     * SAF 导入：复制 → 校验 GGUF → 读元数据 → 注册。可取消（ensureActive）。
     * @param onProgress (已复制字节, 总字节；总未知时为 -1)
     * @throws LocalLlmException 非扩展名/非 GGUF/空间不足/复制失败
     */
    suspend fun importModel(uri: Uri, onProgress: (Long, Long) -> Unit = { _, _ -> }): LocalModelInfo =
        withContext(Dispatchers.IO) {
            val resolver = appContext.contentResolver

            // 1. 展示名 + 大小探测（SIZE 可能不可用）
            var displayName = "model"
            var declaredSize = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        displayName = cursor.getString(0) ?: displayName
                        if (!cursor.isNull(1)) declaredSize = cursor.getLong(1)
                    }
                }
            displayName = displayName.substringAfterLast('/')
            if (!displayName.endsWith(LocalLlmConstants.GGUF_EXTENSION, ignoreCase = true)) {
                throw LocalLlmException(
                    LocalLlmErrorKind.UNSUPPORTED_ARCH,
                    "Not a .gguf file: $displayName",
                )
            }
            // 64 轮：原始文件名另存（追溯用）；展示名剥离末尾量化档位后缀（Q8_0/Q4_K_M/Q4KM…）
            val sourceFileName = displayName
            val displayBase = displayName.dropLast(LocalLlmConstants.GGUF_EXTENSION.length)

            modelsDir().mkdirs()
            val id = UUID.randomUUID().toString()
            val target = File(modelsDir(), "$id${LocalLlmConstants.GGUF_EXTENSION}")

            // 2. 空间预检（SIZE 可用且 > 剩余空间 ×0.98 时直接拒绝）
            if (declaredSize > 0) {
                val free = freeStorageBytes()
                if (free > 0 && declaredSize > free * 98 / 100) {
                    throw LocalLlmException(
                        LocalLlmErrorKind.OUT_OF_MEMORY,
                        "Insufficient storage: need $declaredSize bytes, free $free bytes",
                    )
                }
            }

            // 3. 流式复制（64KB 缓冲；每 8MB 上报一次进度，避免高频回调卡 UI）
            try {
                resolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        var lastReport = 0L
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (copied - lastReport >= 8L * 1024 * 1024) {
                                lastReport = copied
                                onProgress(copied, declaredSize)
                            }
                        }
                        onProgress(copied, if (declaredSize > 0) declaredSize else copied)
                    }
                } ?: throw LocalLlmException(
                    LocalLlmErrorKind.MODEL_FILE_MISSING,
                    "Cannot open source stream (provider unavailable)",
                )
            } catch (e: LocalLlmException) {
                target.delete()
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                target.delete()
                throw e
            } catch (e: Exception) {
                target.delete()
                throw LocalLlmException(
                    LocalLlmErrorKind.MODEL_FILE_MISSING,
                    "Copy failed: ${e.message ?: e.javaClass.simpleName}",
                )
            }

            // 4. 校验 + 元数据（从本地文件读，随机访问快；失败即删文件回滚）
            val info = runCatching {
                target.inputStream().use { input ->
                    ggufReader.readStructuredMetadata(input)
                }
            }.getOrElse {
                target.delete()
                throw LocalLlmException(
                    LocalLlmErrorKind.UNSUPPORTED_ARCH,
                    "Invalid GGUF (magic/metadata unreadable): ${it.message ?: it.javaClass.simpleName}",
                )
            }
            val sizeBytes = target.length()
            if (sizeBytes == 0L) {
                target.delete()
                throw LocalLlmException(LocalLlmErrorKind.UNSUPPORTED_ARCH, "Copied file is empty")
            }

            // 5. 注册（id/文件名/展示名 + GGUF 元数据映射；64 轮：剥量化展示名 +
            // 原始文件名 + 每 token KV 字节供内存预检）
            val arch = info.architecture
            val dims = info.dimensions
            val attn = info.attention
            val nEmb = dims?.embeddingSize ?: 0
            val headCount = attn?.headCount ?: 0
            val headCountKv = attn?.headCountKv ?: 0
            val keyLength = attn?.keyLength ?: 0
            // GQA 每层 KV 维度：优先 key_length × n_head_kv，退化 n_emb × n_head_kv / n_head，
            // 再退化全 n_emb（无注意力元数据时偏高估，保守方向）
            val nEmbGqa = when {
                keyLength > 0 && headCountKv > 0 -> keyLength * headCountKv
                nEmb > 0 && headCount > 0 && headCountKv > 0 -> nEmb * headCountKv / headCount
                else -> nEmb
            }
            val model = LocalModelInfo(
                id = id,
                displayName = QuantNaming.stripQuantSuffix(displayBase),
                fileName = target.name,
                sizeBytes = sizeBytes,
                architecture = arch?.architecture ?: "unknown",
                quantization = arch?.fileType?.let { quantLabel(it) } ?: "unknown",
                parameterSize = info.basic?.sizeLabel ?: "",
                contextLength = dims?.contextLength ?: 0,
                hasChatTemplate = info.tokenizer?.chatTemplate?.isNotBlank() == true,
                chatTemplatePreview = info.tokenizer?.chatTemplate?.take(96) ?: "",
                importedAt = System.currentTimeMillis(),
                modelDesc = buildString {
                    append(arch?.architecture ?: "unknown")
                    info.basic?.sizeLabel?.takeIf { it.isNotBlank() }?.let { append(' ').append(it) }
                    arch?.fileType?.let { append(' ').append(quantLabel(it)) }
                },
                sourceFileName = sourceFileName,
                kvBytesPerToken = KvCacheEstimate.perTokenBytes(dims?.blockCount ?: 0, nEmbGqa),
            )
            val registry = settingsRepository.observeLocalModels().first()
            settingsRepository.setLocalModels(registry + model)
            // 首个导入的模型自动设为当前（后续导入不抢当前选择）
            if (settingsRepository.observeSettings().first().localLlmModelId.isBlank()) {
                settingsRepository.setLocalLlmModelId(model.id)
            }
            model
        }

    /** 删除模型（文件 + 注册表条目；若删除的是当前选中模型，清空选择）。 */
    suspend fun deleteModel(id: String) = withContext(Dispatchers.IO) {
        val registry = settingsRepository.observeLocalModels().first()
        val target = registry.firstOrNull { it.id == id } ?: return@withContext
        runCatching { File(modelsDir(), target.fileName).delete() }
        settingsRepository.setLocalModels(registry.filter { it.id != id })
        if (settingsRepository.observeSettings().first().localLlmModelId == id) {
            settingsRepository.setLocalLlmModelId("")
            settingsRepository.setLocalLlmEnabled(false)
        }
    }

    /** 重新导入 = 删除旧条目后由上层再次发起导入（提示语引导用户重新选择文件）。 */
    suspend fun removeRegistryEntry(id: String) {
        settingsRepository.setLocalModels(
            settingsRepository.observeLocalModels().first().filter { it.id != id },
        )
    }

    /**
     * 64 轮：编辑模型参数（改名 / 上下文覆盖 / 线程数），整表覆写注册表。
     * 防御性钳制：displayName 空白保持原名；ctx 非空时下限 256（null = 跟随 llama.cpp 默认）；
     * threads 非正视为 null（自动）、上限设备核数。UI 层已有同口径校验，此处兜底。
     * id 不存在时静默返回（并发删除竞态）。
     */
    suspend fun updateModelParams(id: String, displayName: String, ctxOverride: Int?, threads: Int?) {
        val registry = settingsRepository.observeLocalModels().first()
        val index = registry.indexOfFirst { it.id == id }
        if (index < 0) return
        val target = registry[index]
        val newName = displayName.trim().takeIf { it.isNotEmpty() } ?: target.displayName
        val newCtx = ctxOverride?.takeIf { it > 0 }?.coerceAtLeast(LocalLlmConstants.MIN_CONTEXT_SIZE)
        val newThreads = threads?.takeIf { it > 0 }
            ?.coerceAtMost(Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        settingsRepository.setLocalModels(
            registry.toMutableList().also {
                it[index] = target.copy(
                    displayName = newName,
                    ctxOverride = newCtx,
                    threads = newThreads,
                )
            },
        )
    }

    /**
     * 64 轮补：保存高级 JSON 参数（原样存注册表；校验门禁在 UI 层 LocalAdvancedParams.validate，
     * 存储层不二次校验——无效 JSON 在加载/预检路径按宽松解析回退，无副作用）。
     * id 不存在时静默返回（并发删除竞态）。
     */
    suspend fun updateAdvancedParams(id: String, json: String) {
        val registry = settingsRepository.observeLocalModels().first()
        val index = registry.indexOfFirst { it.id == id }
        if (index < 0) return
        val target = registry[index]
        settingsRepository.setLocalModels(
            registry.toMutableList().also {
                it[index] = target.copy(advancedParamsJson = json.trim())
            },
        )
    }

    /** general.file_type 数值 → 量化标签（对齐 llama.cpp constants.py 常用档位）。 */
    private fun quantLabel(fileType: Int): String = when (fileType) {
        0 -> "F32"
        1 -> "F16"
        2 -> "Q4_0"
        3 -> "Q4_1"
        7 -> "Q8_0"
        8 -> "Q5_0"
        9 -> "Q5_1"
        10 -> "Q2_K"
        12 -> "Q3_K_M"
        14 -> "Q4_K_S"
        15 -> "Q4_K_M"
        17 -> "Q5_K_M"
        18 -> "Q6_K"
        30 -> "IQ4_XS"
        32 -> "BF16"
        else -> "type$fileType"
    }
}
