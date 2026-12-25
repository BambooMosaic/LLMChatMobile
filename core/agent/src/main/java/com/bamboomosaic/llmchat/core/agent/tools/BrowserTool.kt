package com.bamboomosaic.llmchat.core.agent.tools

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.localFileUrl
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * 49 轮：新增工作区本地 HTML 渲染——传 path（工作区内相对路径）时读取文件用
 * loadDataWithBaseURL 装载（不走网络），url 与 path 二选一（都传以 path 优先），
 * 用于 html-dev 等技能「create_file 写 HTML → 渲染自检」闭环。
 * 59 轮：path 模式改用该文件自身 file:// URL 作 base——相对引用 css/js/图片解析到
 * 同工作区真实文件，多文件页面（index.html + css/ + js/）可完整渲染（此前 baseUrl=null
 * 只能渲染单文件内联 HTML，外部样式/脚本全部失效）。两条 WebView 均显式开
 * allowFileAccess（targetSdk 30+ 默认 false，不开则 file:// 子资源全被拦；
 * XHR/fetch 级的本地访问仍保持默认关闭）。
 * 机制参照 RunCodeTool 的主线程模式（Handler + suspendCancellableCoroutine）但**独立实例**
 * 且允许网络（不做任何请求拦截）；懒创建复用，loadUrl/loadDataWithBaseURL → onPageFinished → 额外等待
 * wait_ms → evaluateJavascript 提取 title + body.innerText → 截断回传。
 * 全流程由 withTimeoutOrNull(BROWSER_TIMEOUT_MS) 熔断；execute 保证不抛异常。
 * 50 轮：并发修复——@Singleton 共享 webView/pendingPageLoad/mainFrameError/renderCrashed 字段，
 * 多会话并发调 browser_read 会互相覆盖挂起续体/交错提取；整个渲染流程用 Mutex 串行化
 * （并发时排队等待，互不污染；25s 超时逻辑不变）。
 */
class BrowserTool @Inject constructor(
    @ApplicationContext private val appContext: Context,
) : AgentTool {

    override val name = "browser_read"

    override val description =
        "用内置真实浏览器（无头 WebView）打开网页并提取正文。" +
            "支持 JavaScript 重度页面（SPA/动态渲染），区别于 web_read 的静态抓取；" +
            "当 web_read 打开是乱码或空壳页面时改用本工具。返回页面标题与正文纯文本，过长自动截断。" +
            "也可传工作区 path 参数（与 url 二选一）渲染工作区内的本地 HTML 文件做自检（无需网络），" +
            "页面里相对引用的 css/js/图片按其工作区路径加载（多文件页面可完整渲染）。" +
            "限制：url 模式需要网络；无登录态（无法读取需要登录的页面）；等待渲染最多约 20 秒。"

    override val parametersJson =
        """{"type":"object","properties":{"url":{"type":"string","description":"要打开的网页地址，http(s):// 开头（与 path 二选一）"},"path":{"type":"string","description":"可选：工作区内 HTML 文件相对路径（与 url 二选一，都传以 path 优先），渲染本地 HTML 做自检，如 about.html"},"wait_ms":{"type":"string","description":"可选：页面加载完成后的额外等待毫秒数（SPA 异步渲染场景），100~8000，默认 1500"}}}"""

    /** 主线程调度器：WebView 的创建 / loadUrl / evaluateJavascript 全部经它落在主线程。
     *  58 轮：改为 lazy 初始化（首次无头渲染时才创建 Handler）——构造器不再触碰 android.os.Handler/Looper，
     *  JVM 单测得以直接实例化本工具跑有头路由；Android 运行时行为不变（访问点全部在渲染流程内）。 */
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    /** 复用的无头 WebView（只在主线程触碰；懒创建，跨多次调用复用；渲染进程崩溃后重建）。 */
    private var webView: WebView? = null

    /** 等待 onPageFinished / 主框架错误 / 渲染崩溃的挂起点（主线程专属）。 */
    private var pendingPageLoad: CancellableContinuation<Unit>? = null

    /** 主框架加载失败描述（onReceivedError 且 isForMainFrame 时记录，非空 → 本次失败）。 */
    private var mainFrameError: String? = null

    /** 渲染进程崩溃标记（onRenderProcessGone，API 26+ 才会回调）。 */
    private var renderCrashed = false

    /**
     * 50 轮 FIX-1：串行化互斥锁。本工具是 @Singleton 共享实例，上面的 webView/pendingPageLoad/
     * mainFrameError/renderCrashed 均为跨调用共享字段——两个会话并发调用会互相覆盖挂起续体、
     * 交错提取内容。execute 主体用 Mutex 串行化：并发时排队等待，互不污染（Mutex 不重入，
     * execute 内无自调用；withLock 内挂起等待是允许的，25s 超时逻辑保持不变）。
     */
    private val mutex = Mutex()

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        // 参数解析（IO 线程即可，不碰 WebView）
        var urlArg: String? = null
        var pathArg: String? = null
        val url: String
        val htmlContent: String? // 非 null → path 模式（工作区本地 HTML 渲染，不走网络）
        /** path 模式的 base（文件自身 file:// URL）；url 模式恒 null。 */
        var baseUrl: String? = null
        val waitMs: Long
        try {
            val obj = Json.parseToJsonElement(argsJson) as? JsonObject
                ?: return ToolExecutionResult(false, "参数不是 JSON 对象")
            urlArg = obj["url"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            pathArg = obj["path"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            waitMs = obj["wait_ms"]?.jsonPrimitive?.content?.trim()?.toLongOrNull()
                ?.coerceIn(WAIT_MS_MIN, WAIT_MS_MAX) ?: DEFAULT_WAIT_MS
        } catch (e: Exception) {
            return ToolExecutionResult(false, "参数解析失败：${e.message}")
        }

        // 58 轮：有头模式路由——headedBrowser 桥非空时（feature 层已注入可见 WebView 控制器），
        // browser_read 把操作转发给回调执行（用户在应用内实时看到导航/输入/渲染过程），本工具的
        // 无头实例完全不参与（不创建/不触碰共享 webView）；可见 WebView 控制器自带操作队列，
        // 无需下方 Mutex 串行化。headedBrowser == null 时不进入本块，走下方原有无头路径（行为不变）。
        context.headedBrowser?.let { headed ->
            val op = if (pathArg != null) {
                // path 模式：文件校验/读取与无头分支同口径（resolveInWorkspace + 目录/1MB 上限 + UTF-8 读取）
                val (file, err) = resolveInWorkspace(context, pathArg)
                if (err != null) return ToolExecutionResult(false, err)
                if (!file.exists()) return ToolExecutionResult(false, "工作区文件不存在：$pathArg")
                if (file.isDirectory) return ToolExecutionResult(false, "path 指向的是目录而非 HTML 文件：$pathArg")
                if (file.length() > MAX_HTML_BYTES) {
                    return ToolExecutionResult(false, "HTML 文件过大（超过 1MB 上限），无法渲染：$pathArg")
                }
                val html = try {
                    file.readText(Charsets.UTF_8)
                } catch (e: Exception) {
                    return ToolExecutionResult(false, "读取工作区文件失败：${e.message ?: e.javaClass.simpleName}")
                }
                // 59 轮：带文件自身 file:// URL 作 base——相对引用解析到工作区真实文件
                HeadedBrowserOp.LoadHtml(html, waitMs, localFileUrl(file))
            } else {
                // url 模式：http(s):// 前缀校验与无头分支同口径
                val target = urlArg
                    ?: return ToolExecutionResult(false, "url 与 path 二选一，至少传一个（url 为 http(s):// 网址，path 为工作区内 HTML 相对路径）")
                if (!target.startsWith("http://") && !target.startsWith("https://")) {
                    return ToolExecutionResult(false, "url 必须以 http:// 或 https:// 开头：$target")
                }
                HeadedBrowserOp.Navigate(target, waitMs)
            }
            // 回调是挂起点（操作可能排队等可见 WebView）：取消必须向上传播（同 ToolRegistry 约定，
            // 不得吞成失败结果），其余异常转失败结果——execute 保证不抛异常
            val result = try {
                headed(op)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                return ToolExecutionResult(false, "有头浏览器操作异常：${e.message ?: e.javaClass.simpleName}")
            }
            return if (result.success) {
                // 来源标注区分有头/无头：标题加「有头浏览器 · 」前缀；来源与截断口径同无头（buildOutput 8000 上限）
                buildOutput("有头浏览器 · ${result.title}", result.text, pathArg?.let { "工作区文件 $it" })
            } else {
                ToolExecutionResult(false, result.error ?: "有头浏览器操作失败")
            }
        }

        // 50 轮 FIX-1：参数解析不碰共享状态，留在锁外；从文件校验/读取到 return 的整个主体
        // （共享 WebView 状态 + 渲染 + 提取）全部串行化。withLock 为 inline，块内非局部 return
        // 会经 finally 正确释放锁。
        return mutex.withLock {
            // url 与 path 二选一（都传以 path 优先）；文件校验与读取放在参数解析 catch 之外，错误语义分开
            if (pathArg != null) {
                val (file, err) = resolveInWorkspace(context, pathArg)
                if (err != null) return ToolExecutionResult(false, err)
                if (!file.exists()) return ToolExecutionResult(false, "工作区文件不存在：$pathArg")
                if (file.isDirectory) return ToolExecutionResult(false, "path 指向的是目录而非 HTML 文件：$pathArg")
                if (file.length() > MAX_HTML_BYTES) {
                    return ToolExecutionResult(false, "HTML 文件过大（超过 1MB 上限），无法渲染：$pathArg")
                }
                htmlContent = try {
                    file.readText(Charsets.UTF_8)
                } catch (e: Exception) {
                    return ToolExecutionResult(false, "读取工作区文件失败：${e.message ?: e.javaClass.simpleName}")
                }
                baseUrl = localFileUrl(file)
                url = ""
            } else {
                url = urlArg
                    ?: return ToolExecutionResult(false, "url 与 path 二选一，至少传一个（url 为 http(s):// 网址，path 为工作区内 HTML 相对路径）")
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    return ToolExecutionResult(false, "url 必须以 http:// 或 https:// 开头：$url")
                }
                htmlContent = null
                baseUrl = null
            }

            // 整套流程（load + wait + extract）统一熔断；execute 外层 runCatching 双保险不抛异常。
            // 主框架错误/渲染崩溃走标志位提前放行（下方 when 先接住）；parse 失败抛异常被 runCatching 接住，
            // 因此 withTimeoutOrNull 返回 null 只可能是整体超时。
            runCatching {
                val extracted = withTimeoutOrNull(BROWSER_TIMEOUT_MS) {
                    // 1) 主线程：复位状态 → 懒创建 WebView → loadUrl（异步，立即返回）
                    mainFrameError = null
                    renderCrashed = false
                    suspendCancellableCoroutine { cont ->
                        mainHandler.post {
                            try {
                                if (!cont.isActive) return@post
                                pendingPageLoad = cont
                                val wv = ensureWebView()
                                if (htmlContent != null) {
                                    // path 模式：loadDataWithBaseURL 装载本地 HTML（不走网络）；
                                    // 59 轮起 base = 文件自身 file:// URL，相对引用落到工作区真实文件
                                    wv.loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "utf-8", null)
                                } else {
                                    wv.loadUrl(url)
                                }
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
                buildOutput(extracted.first, extracted.second, pathArg?.let { "工作区文件 $it" })
            }.getOrElse { t ->
                ToolExecutionResult(false, "网页渲染读取失败：${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    /** 主线程调用：懒创建复用的无头 WebView（允许网络；DOM 存储关闭同沙箱约定）。 */
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(appContext)
        wv.layoutParams = android.view.ViewGroup.LayoutParams(1, 1) // 1x1：从不挂视图，仅作渲染载体
        // 54 轮：无头浏览器必须静音——禁自动播放（无用户手势不得出声），
        // 页面加载完成后再兜底静音/暂停全部媒体元素（华为等 ROM 自带浏览器内核
        // 对 autoplay 策略执行不一，实测会外放声音）
        wv.settings.mediaPlaybackRequiresUserGesture = true
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(
                    "javascript:(function(){var m=document.querySelectorAll('video,audio');" +
                        "for(var i=0;i<m.length;i++){try{m[i].muted=true;m[i].pause()}catch(e){}}})()",
                    null,
                )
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
            // 59 轮：path 模式 file:// base 的相对子资源（css/js/图片）需要 file 访问许可
            // （targetSdk 30+ 默认 false）；XHR/fetch 级本地访问保持默认关闭不受影响
            allowFileAccess = true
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

    /** 组装输出：「标题：title\n\n正文」；path 模式附「来源：工作区文件 <path>」；正文空给占位说明（success=true）；总长截断 8000。 */
    private fun buildOutput(title: String, text: String, source: String? = null): ToolExecutionResult {
        val body = text.trim().takeIf { it.isNotEmpty() }
            ?: "（页面无可提取正文，可能是纯脚本渲染未完成或非内容页）"
        val output = buildString {
            if (source != null) {
                append("来源：")
                append(source)
                append("\n\n")
            }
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

        /** path 模式 HTML 文件大小上限（1MB，防超大 HTML 拖垮 WebView 渲染）。 */
        const val MAX_HTML_BYTES = 1_000_000L

        /** 正文提取脚本：对象字面量表达式 → 回调值直接是 JSON 对象字面量字符串。
         *  body 为 null（非 HTML/未渲染）时 text 回退空串，不抛 JS 异常。 */
        const val EXTRACT_JS =
            "({title: document.title, text: (document.body && document.body.innerText) || ''})"
    }
}
