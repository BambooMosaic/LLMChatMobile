package com.bamboomosaic.llmchat.core.agent.tools

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 40 轮：browser_read——无头 WebView 真实渲染网页并提取正文。
 * 与 WebReadTool（OkHttp 静态抓 HTML）互补：本工具跑真实浏览器引擎，
 * 能处理 JavaScript 重度页面（SPA/动态渲染），web_read 打开是乱码/空壳的页面改用本工具。
 * 机制参照 RunCodeTool 的主线程模式（Handler + suspendCancellableCoroutine）但**独立实例**
 * 且允许网络（不做任何请求拦截）；懒创建复用，loadUrl → onPageFinished → 额外等待
 * wait_ms → evaluateJavascript 提取 title + body.innerText → 截断回传。
 * 全流程由 withTimeoutOrNull(BROWSER_TIMEOUT_MS) 熔断；execute 保证不抛异常。
 */
class BrowserTool @Inject constructor(
    @ApplicationContext private val appContext: Context,
) : AgentTool {

    override val name = "browser_read"

    override val description =
        "用内置真实浏览器（无头 WebView）打开网页并提取正文。" +
            "支持 JavaScript 重度页面（SPA/动态渲染），区别于 web_read 的静态抓取；" +
            "当 web_read 打开是乱码或空壳页面时改用本工具。返回页面标题与正文纯文本，过长自动截断。" +
            "限制：需要网络；无登录态（无法读取需要登录的页面）；等待渲染最多约 20 秒。"

    override val parametersJson =
        """{"type":"object","properties":{"url":{"type":"string","description":"要打开的网页地址，http(s):// 开头"},"wait_ms":{"type":"string","description":"可选：页面加载完成后的额外等待毫秒数（SPA 异步渲染场景），100~8000，默认 1500"}},"required":["url"]}"""

    /** 主线程调度器：WebView 的创建 / loadUrl / evaluateJavascript 全部经它落在主线程。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 复用的无头 WebView（只在主线程触碰；懒创建，跨多次调用复用；渲染进程崩溃后重建）。 */
    private var webView: WebView? = null

    /** 等待 onPageFinished / 主框架错误 / 渲染崩溃的挂起点（主线程专属）。 */
    private var pendingPageLoad: CancellableContinuation<Unit>? = null

    /** 主框架加载失败描述（onReceivedError 且 isForMainFrame 时记录，非空 → 本次失败）。 */
    private var mainFrameError: String? = null

    /** 渲染进程崩溃标记（onRenderProcessGone，API 26+ 才会回调）。 */
    private var renderCrashed = false

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        // 参数解析（IO 线程即可，不碰 WebView）
        val url: String
        val waitMs: Long
        try {
            val obj = Json.parseToJsonElement(argsJson) as? JsonObject
                ?: return ToolExecutionResult(false, "参数不是 JSON 对象")
            url = obj["url"]?.jsonPrimitive?.content?.trim()
                ?: return ToolExecutionResult(false, "缺少 url 参数")
            waitMs = obj["wait_ms"]?.jsonPrimitive?.content?.trim()?.toLongOrNull()
                ?.coerceIn(WAIT_MS_MIN, WAIT_MS_MAX) ?: DEFAULT_WAIT_MS
        } catch (e: Exception) {
            return ToolExecutionResult(false, "参数解析失败：${e.message}")
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return ToolExecutionResult(false, "url 必须以 http:// 或 https:// 开头：$url")
        }

        // 整套流程（load + wait + extract）统一熔断；execute 外层 runCatching 双保险不抛异常。
        // 主框架错误/渲染崩溃走标志位提前放行（下方 when 先接住）；parse 失败抛异常被 runCatching 接住，
        // 因此 withTimeoutOrNull 返回 null 只可能是整体超时。
        return runCatching {
            val extracted = withTimeoutOrNull(BROWSER_TIMEOUT_MS) {
                // 1) 主线程：复位状态 → 懒创建 WebView → loadUrl（异步，立即返回）
                mainFrameError = null
                renderCrashed = false
                suspendCancellableCoroutine { cont ->
                    mainHandler.post {
                        try {
                            if (!cont.isActive) return@post
                            pendingPageLoad = cont
                            ensureWebView().loadUrl(url)
                        } catch (t: Throwable) {
                            pendingPageLoad = null
                            cont.resumeWithException(t)
                        }
                    }
                }
                // 2) 挂起等 onPageFinished / 主框架错误 / 渲染崩溃（见 WebViewClient 回调）
                // 3) 渲染完成后的额外等待（SPA 异步渲染场景）
                delay(waitMs)
                if (mainFrameError != null || renderCrashed) return@withTimeoutOrNull "" to ""
                // 4) 主线程 evaluateJavascript 提取标题与正文（异步回调回传结果字符串）
                val callbackValue = suspendCancellableCoroutine { cont ->
                    mainHandler.post {
                        try {
                            if (!cont.isActive) return@post
                            webView?.evaluateJavascript(EXTRACT_JS) { value ->
                                if (cont.isActive) cont.resume(value ?: "null")
                            }
                        } catch (t: Throwable) {
                            cont.resumeWithException(t)
                        }
                    }
                }
                parseExtract(callbackValue)
            }
            // 主框架加载失败 / 渲染崩溃（提前 resume，无需等满超时）
            if (mainFrameError != null) return ToolExecutionResult(false, "页面加载失败：$mainFrameError")
            if (renderCrashed) return ToolExecutionResult(false, "页面渲染进程崩溃，无法提取内容")
            if (extracted == null) {
                // 超时：停掉仍在进行的加载，WebView 保留供下次复用
                mainHandler.post {
                    try {
                        pendingPageLoad = null
                        webView?.stopLoading()
                    } catch (t: Throwable) {
                        // 复位失败不影响本次结果
                    }
                }
                return ToolExecutionResult(false, "页面加载超时（${BROWSER_TIMEOUT_MS / 1000} 秒）")
            }
            buildOutput(extracted.first, extracted.second)
        }.getOrElse { t ->
            ToolExecutionResult(false, "网页渲染读取失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** 主线程调用：懒创建复用的无头 WebView（允许网络；DOM 存储关闭同沙箱约定）。 */
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(appContext)
        wv.layoutParams = android.view.ViewGroup.LayoutParams(1, 1) // 1x1：从不挂视图，仅作渲染载体
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                resumePendingPageLoad()
            }

            // 主框架加载失败（网络错误/DNS 等）→ 记录描述并提前放行（子资源失败不拦截）
            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    mainFrameError = error.description?.toString() ?: "未知错误"
                    resumePendingPageLoad()
                }
            }

            // 渲染进程崩溃（API 26+）：销毁实例（下次调用重建），提前放行走失败分支
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                renderCrashed = true
                try {
                    view.destroy()
                } catch (t: Throwable) {
                    // 销毁失败不影响流程
                }
                webView = null
                resumePendingPageLoad()
                return true
            }
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
        }
        webView = wv
        return wv
    }

    /** 主线程调用：放行等待中的 page-load 挂起点（先清引用防双 resume，resume 前查 isActive）。 */
    private fun resumePendingPageLoad() {
        val cont = pendingPageLoad
        pendingPageLoad = null
        cont?.takeIf { it.isActive }?.resume(Unit)
    }

    /**
     * 解析 evaluateJavascript 回调值。正常路径回调值直接是 JSON 对象字面量字符串
     * （提取脚本是对象字面量表达式，WebView 序列化为对象）；
     * 兜底兼容「JSON-encoded 字符串」（个别 WebView 把表达式值再包一层字符串引号）——
     * 先按字符串原语解码内容再解析一层。
     * 不可解析时抛异常（由 execute 外层 runCatching 统一转失败结果，与超时区分开）。
     */
    private fun parseExtract(callbackValue: String): Pair<String, String> {
        val obj = try {
            Json.parseToJsonElement(callbackValue) as? JsonObject
                ?: (Json.parseToJsonElement(callbackValue) as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.let { Json.parseToJsonElement(it.content) as? JsonObject }
        } catch (e: Exception) {
            null
        } ?: throw IllegalStateException("正文提取结果解析失败：${callbackValue.take(200)}")
        val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: ""
        val text = obj["text"]?.jsonPrimitive?.contentOrNull ?: ""
        return title to text
    }

    /** 组装输出：「标题：title\n\n正文」；正文空给占位说明（success=true）；总长截断 8000。 */
    private fun buildOutput(title: String, text: String): ToolExecutionResult {
        val body = text.trim().takeIf { it.isNotEmpty() }
            ?: "（页面无可提取正文，可能是纯脚本渲染未完成或非内容页）"
        val output = buildString {
            if (title.isNotBlank()) {
                append("标题：")
                append(title.trim())
                append("\n\n")
            }
            append(body)
        }
        return ToolExecutionResult(
            success = true,
            output = if (output.length > MAX_OUTPUT_CHARS) {
                output.take(MAX_OUTPUT_CHARS) + "\n\n[内容过长已截断]"
            } else {
                output
            },
        )
    }

    private companion object {
        /** 整套流程（load + 额外等待 + extract）超时熔断（ms）。 */
        const val BROWSER_TIMEOUT_MS = 25_000L

        /** onPageFinished 后的额外等待默认值 / 允许区间（ms）。 */
        const val DEFAULT_WAIT_MS = 1500L
        const val WAIT_MS_MIN = 100L
        const val WAIT_MS_MAX = 8000L

        /** 输出长度上限：标题 + 正文合计（与 web_read 同口径）。 */
        const val MAX_OUTPUT_CHARS = 8000

        /** 正文提取脚本：对象字面量表达式 → 回调值直接是 JSON 对象字面量字符串。
         *  body 为 null（非 HTML/未渲染）时 text 回退空串，不抛 JS 异常。 */
        const val EXTRACT_JS =
            "({title: document.title, text: (document.body && document.body.innerText) || ''})"
    }
}
