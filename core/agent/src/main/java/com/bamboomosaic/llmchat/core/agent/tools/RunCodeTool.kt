package com.bamboomosaic.llmchat.core.agent.tools

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 38 轮：run_code——工作区 JavaScript 沙箱。用一个懒创建、全程不挂视图的无头 WebView
 * 充当 JS 运行时（仅纯计算），console 输出经 WebChromeClient 收集后回传给模型。
 * 沙箱四件套：shouldInterceptRequest 拦一切非 data: 请求（403，无网络）、
 * 禁文件/内容访问、禁 DOM 存储/数据库、LOAD_NO_CACHE；
 * 用户代码外包 try/catch + finally console.log(DONE)（异常可见、结束可等）。
 * WebView 的创建与使用必须全程主线程：execute 由注册表保证在 IO 线程调用，
 * 内部经 Handler(Looper.getMainLooper()) + suspendCancellableCoroutine 切主线程并挂起等待。
 * 50 轮：并发与取消修复——consoleBuffer 与同一 WebView 的 JS 全局上下文均为 @Singleton
 * 共享状态，并发调用会 console 互踩/全局变量互相覆盖，Mutex 串行化执行主体；
 * 取消（用户停止）的 CancellationException 不再被吞成失败结果：复位 WebView 后向上透传，
 * 让引擎/ToolRegistry 的取消链正常生效；超时/异常/取消三条路径统一 reload 复位 WebView。
 */
class RunCodeTool @Inject constructor(
    @ApplicationContext private val appContext: Context,
) : AgentTool {

    override val name = "run_code"

    override val description =
        "在工作区 JavaScript 沙箱中执行一段 JavaScript 代码，返回 console 输出。" +
            "用途：写完代码后验证核心算法逻辑（其他语言可先翻译成等价的 JS 运行验证）、" +
            "做数值计算、字符串/数组处理、快速试错。" +
            "限制：无法访问网络和文件系统；无法运行 Python、Kotlin 等其他语言（只支持纯 JavaScript 计算，" +
            "无 DOM、无第三方库）；仅用于纯计算与逻辑验证。"

    override val parametersJson =
        """{"type":"object","properties":{"code":{"type":"string","description":"要执行的 JavaScript 代码，用 console.log 输出结果"}},"required":["code"]}"""

    /** 主线程调度器：WebView 的创建 / evaluateJavascript / reload 全部经它落在主线程。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** console 输出缓冲（StringBuffer 自带同步：主线程 onConsoleMessage 写、IO 线程轮询读）。 */
    private val consoleBuffer = StringBuffer()

    /** 复用的无头 WebView（只在主线程触碰；懒创建，跨多次调用复用）。 */
    private var webView: WebView? = null

    /**
     * 50 轮 FIX-2：串行化互斥锁。consoleBuffer 与 WebView 的 JS 全局上下文均为 @Singleton
     * 共享状态——并发调用会 console 互踩、全局变量互相覆盖。串行化后每次调用独占执行环境
     * （并发时排队等待；Mutex 不重入，execute 内无自调用）。
     */
    private val mutex = Mutex()

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        // 参数解析（IO 线程即可，不碰 WebView）
        val code = try {
            val obj = Json.parseToJsonElement(argsJson) as? JsonObject
                ?: return ToolExecutionResult(false, "参数不是 JSON 对象")
            obj["code"]?.jsonPrimitive?.content
        } catch (e: Exception) {
            return ToolExecutionResult(false, "参数解析失败：${e.message}")
        } ?: return ToolExecutionResult(false, "缺少 code 参数")
        if (code.isBlank()) return ToolExecutionResult(false, "code 参数为空")

        // 50 轮 FIX-2：Mutex 串行化执行主体。try 放在 withLock 内——等待锁期间被取消时
        // CE 从 withLock 直接抛出、不触发 reload，避免误复位其他正在排队执行的调用环境。
        return mutex.withLock {
            try {
                val output = withTimeoutOrNull(EXEC_TIMEOUT_MS) {
                    // 1) 主线程：清缓冲 → 懒创建 WebView → evaluateJavascript（异步，立即返回）
                    suspendCancellableCoroutine { cont ->
                        mainHandler.post {
                            try {
                                if (!cont.isActive) return@post
                                consoleBuffer.setLength(0)
                                ensureWebView().evaluateJavascript(wrapUserCode(code), null)
                                cont.resume(Unit)
                            } catch (t: Throwable) {
                                cont.resumeWithException(t)
                            }
                        }
                    }
                    // 2) IO 线程轮询 console 缓冲，等 ===DONE=== 标记出现（finally 必打）
                    while (!consoleBuffer.toString().contains(DONE_MARKER)) {
                        delay(POLL_INTERVAL_MS)
                    }
                    buildOutput()
                }
                when {
                    output == null -> {
                        // 超时：reload 复位 WebView（杀掉仍在跑的死循环脚本），供下次复用
                        scheduleReload()
                        ToolExecutionResult(false, "执行超时（${EXEC_TIMEOUT_MS} ms）")
                    }
                    // 异常判定用原始缓冲（截断后的 output 可能已丢掉 EXCEPTION 行）
                    else -> ToolExecutionResult(
                        success = !consoleBuffer.toString().contains(EXCEPTION_MARKER),
                        output = output,
                    )
                }
            } catch (ce: CancellationException) {
                // 50 轮 FIX-2：取消（用户停止/上游取消）——复位 WebView 杀掉仍在跑的脚本后
                // 透传 CE，让引擎/ToolRegistry 的取消链正常生效，不得吞成失败结果
                scheduleReload()
                throw ce
            } catch (t: Throwable) {
                // 基础设施异常（WebView 创建失败等）——execute 自身保证不抛；同样复位 WebView
                scheduleReload()
                ToolExecutionResult(false, "代码执行失败：${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    /**
     * 50 轮 FIX-2：主线程 reload 复位 WebView（杀掉仍在跑的脚本 + 清 console 缓冲）。
     * 超时/异常/取消三条路径统一调用（取消路径经 catch CE 分支 post 到主线程执行），
     * 保证下次 run_code 拿到干净环境（原实现仅超时路径 reload）。
     */
    private fun scheduleReload() {
        mainHandler.post {
            try {
                webView?.reload()
                consoleBuffer.setLength(0)
            } catch (t: Throwable) {
                // 复位失败不影响本次结果（下次执行会再清缓冲）
            }
        }
    }

    /** 主线程调用：懒创建复用的无头 WebView 并配置沙箱。 */
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(appContext)
        wv.layoutParams = android.view.ViewGroup.LayoutParams(1, 1) // 1x1：从不挂视图，仅作 JS 运行时
        wv.webViewClient = object : WebViewClient() {
            // 沙箱：拦截一切非 data: 请求（网络/文件/内容全部拒绝），返回空 403 响应
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                if (request.url.scheme == "data") return null
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    403,
                    "Forbidden",
                    mapOf("Cache-Control" to "no-store"),
                    ByteArrayInputStream(ByteArray(0)),
                )
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
                consoleBuffer.append(consoleMessage.message()).append('\n')
                return true
            }
        }
        wv.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            databaseEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        webView = wv
        return wv
    }

    /** 用户代码包一层 try/catch/finally：异常可见（EXCEPTION 行）、结束可等（===DONE=== 标记）。 */
    private fun wrapUserCode(code: String): String =
        "try {\n" + code + "\n} catch (e) { console.error('EXCEPTION: ' + " +
            "((e && e.message !== undefined) ? e.message : String(e))); } " +
            "finally { console.log('===DONE==='); }"

    /** 合并 console 行 → 工具输出（去 ===DONE=== 行；超长截断；无输出给占位说明）。 */
    private fun buildOutput(): String {
        val raw = consoleBuffer.toString()
        val joined = raw.split('\n')
            .filter { it.isNotBlank() && !it.contains(DONE_MARKER) }
            .joinToString("\n")
        return when {
            joined.isBlank() -> "（无 console 输出）"
            joined.length > MAX_OUTPUT_CHARS -> joined.take(MAX_OUTPUT_CHARS) + "\n[过长已截断]"
            else -> joined
        }
    }

    private companion object {
        /** 单次执行超时（ms）：覆盖 WebView 首建与慢脚本；超时即熔断防死循环。 */
        const val EXEC_TIMEOUT_MS = 15_000L

        /** ===DONE=== 轮询间隔（ms）。 */
        const val POLL_INTERVAL_MS = 50L

        /** 输出长度上限：超过截断加 [过长已截断]。 */
        const val MAX_OUTPUT_CHARS = 4000

        /** finally 打的结束标记（模型侧不可见，仅 execute 内部判完成用）。 */
        const val DONE_MARKER = "===DONE==="

        /** JS 异常标记（catch 分支 console.error 的前缀，输出含它 → success=false）。 */
        const val EXCEPTION_MARKER = "EXCEPTION:"
    }
}
