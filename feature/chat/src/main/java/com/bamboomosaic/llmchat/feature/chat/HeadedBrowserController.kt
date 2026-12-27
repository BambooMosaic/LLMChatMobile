package com.bamboomosaic.llmchat.feature.chat

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bamboomosaic.llmchat.core.domain.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.json.JSONObject

/**
 * 58 轮：有头浏览器 UI 状态（[HeadedBrowserController.state] 的值类型）。
 * @property sessionActive 有头浏览器会话是否存在（首次 show/operate 置 true，close 才清 false；
 *                         状态栏浏览器 chip 的 N 由它派生，hide 后会话保留仍计 1）
 * @property visible 全屏浮层是否展示（hide=收回后 false，WebView 实例与会话状态保留，
 *                   chip/重开可恢复显示——WebView 离开视图树后 JS/导航仍可继续执行）
 * @property url 当前地址（Navigate 真实 url；LoadHtml 有 baseUrl 时为源文件 file:// 路径，否则保持原值）
 * @property title 当前页面标题（WebChromeClient.onReceivedTitle / 装载完成提取回填）
 * @property loading 是否正在装载（onPageStarted 置 true / onPageFinished 置 false，驱动底部进度条显隐）
 * @property progress 装载进度 0~100（WebChromeClient.onProgressChanged 驱动）
 * @property error 最近一次装载失败的详情（null = 无错误；UI 用 browserLoadFailed 文案 + 本详情展示）
 */
data class HeadedBrowserUiState(
    val sessionActive: Boolean = false,
    val visible: Boolean = false,
    val url: String = "",
    val title: String = "",
    val loading: Boolean = false,
    val progress: Int = 0,
    val error: String? = null,
)

/**
 * 58 轮：有头浏览器控制器——feature 层应用级单例（@Singleton，同 AgentRunCoordinator 口径），
 * 持有一个**可见** WebView：agent 的 browser_read 操作可路由到它实时执行（用户看得到导航过程），
 * 用户也可经附件长按菜单「在浏览器中打开」把工作区 HTML/SVG 装进来试运行。
 *
 * 生命周期与线程模型：
 * - WebView 懒创建、只在主线程触碰（创建/loadUrl/loadDataWithBaseURL/evaluateJavascript/
 *   destroy 全部经 [mainHandler] 落主线程，与 core BrowserTool 的 Handler 桥同款）；
 *   [acquireWebView] 例外——专供 Compose AndroidView 的 factory 在组合期（主线程）同步调用。
 * - Web 实例跨浮层开合复用：hide（收回）只是 Dialog 消失、WebView 留在控制器里
 *   （离开视图树后 JS/导航仍可执行，agent 后台装载不受影响），重开浮层时 AndroidView
 *   重新 attach 同一实例；close 才 destroy 并清空状态。
 * - [operate] 用 Mutex 串行化（多会话并发 agent 调用排队，防止挂起续体互相覆盖，
 *   同 BrowserTool 50 轮 FIX-1 教训）；整体 25s 超时熔断，保证不抛异常、失败走 success=false。
 * - 状态经 MutableStateFlow 发布（任意线程可写），Compose 侧 collect 驱动 chip 与浮层。
 */
@Singleton
class HeadedBrowserController @Inject constructor(
    @ApplicationContext private val appContext: Context,
    /** 61 轮：自动弹出开关（AppSettings.headedBrowserAutoShow，operate 每次读现值——设置页改动即时生效）。 */
    private val settingsRepository: SettingsRepository,
) {

    private val _state = MutableStateFlow(HeadedBrowserUiState())
    val state: StateFlow<HeadedBrowserUiState> = _state.asStateFlow()

    /** 主线程调度器：WebView 的创建 / 装载 / 提取 / 销毁全部经它落在主线程。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 复用的有头 WebView（只在主线程触碰；懒创建；hide 后保留，close 后销毁重建）。 */
    private var webView: WebView? = null

    /** 等待 onPageFinished / 主框架错误 / 渲染崩溃的挂起点（主线程专属读写）。 */
    private var pendingPageLoad: CancellableContinuation<Unit>? = null

    /** 主框架加载失败描述（onReceivedError 且 isForMainFrame 时记录，非空 → 本次失败）。 */
    private var mainFrameError: String? = null

    /** 渲染进程崩溃标记（onRenderProcessGone，API 26+ 才会回调）。 */
    private var renderCrashed = false

    /** 58 轮：串行化互斥锁——operate 主体（共享 WebView 状态 + 装载 + 提取）全程持锁。 */
    private val mutex = Mutex()

    /** 状态栏浏览器 chip 的活跃浏览器数：v1 只计有头会话（0/1），无头执行不计数。 */
    val browsersActive: Int
        get() = if (_state.value.sessionActive) 1 else 0

    /**
     * 58 轮：agent 调用入口（经 AgentRunParams.headedBrowserBridge → core 引擎填充
     * ToolContext.headedBrowser）。装载完成后挂起等待页面完成 + 额外等待 waitMs，
     * 再提取标题与正文纯文本回传；全程自动展示浮层（用户实时看得到导航过程）。
     * 返回 success=false 时 error 非空；本函数保证不抛异常。
     */
    suspend fun operate(op: com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp): com.bamboomosaic.llmchat.core.agent.HeadedBrowserResult =
        mutex.withLock {
            val waitMs = when (op) {
                is com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp.Navigate -> op.waitMs
                is com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp.LoadHtml -> op.waitMs
            }.coerceIn(WAIT_MS_MIN, WAIT_MS_MAX)
            // 61 轮：自动弹出开关（默认关——浮层不自动弹出，WebView 后台装载，经「浏览器」chip 调出；
            // 浮层已在显示中则保持）；读现值保证设置页改动即时生效。
            // CancellationException 必须上抛（runCatching 会吞取消，P2-a 静态审查实锤）
            val autoShow = try {
                settingsRepository.observeSettings().first().headedBrowserAutoShow
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                false
            }
            // LoadHtml 有 baseUrl 时地址栏显示源文件路径
            _state.update {
                it.copy(
                    sessionActive = true,
                    visible = it.visible || autoShow,
                    loading = true,
                    progress = 0,
                    error = null,
                    url = when (op) {
                        is com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp.Navigate -> op.url
                        is com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp.LoadHtml -> op.baseUrl ?: it.url
                    },
                )
            }
            runCatching {
                val extracted = withTimeoutOrNull(LOAD_TIMEOUT_MS) {
                    // 1) 主线程：复位状态 → 懒创建 WebView → 装载（异步，立即返回）
                    mainFrameError = null
                    renderCrashed = false
                    suspendCancellableCoroutine { cont ->
                        mainHandler.post {
                            try {
                                if (!cont.isActive) return@post
                                pendingPageLoad = cont
                                val wv = ensureWebView()
                                when (op) {
                                    is com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp.Navigate -> wv.loadUrl(op.url)
                                    is com.bamboomosaic.llmchat.core.agent.HeadedBrowserOp.LoadHtml ->
                                        // 59 轮：base = 源文件 file:// URL（相对引用 css/js/图片落到工作区真实文件）；null 保持 about:blank 单文件语义
                                        wv.loadDataWithBaseURL(op.baseUrl, op.html, "text/html", "utf-8", null)
                                }
                            } catch (t: Throwable) {
                                pendingPageLoad = null
                                cont.resumeWithException(t)
                            }
                        }
                    }
                    // 2) 挂起等 onPageFinished / 主框架错误 / 渲染崩溃（见 WebViewClient 回调）
                    // 3) 页面完成后的额外等待（SPA 异步渲染场景，与 BrowserTool 同口径）
                    delay(waitMs)
                    if (mainFrameError != null || renderCrashed) return@withTimeoutOrNull null
                    // 4) 主线程 evaluateJavascript 提取标题与正文（异步回调回传结果字符串）
                    val raw = suspendCancellableCoroutine { cont ->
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
                    parseExtract(raw)
                }
                // 主框架加载失败 / 渲染崩溃（提前放行）→ 失败结果
                if (mainFrameError != null) {
                    return com.bamboomosaic.llmchat.core.agent.HeadedBrowserResult(
                        title = "", text = "", success = false,
                        error = mainFrameError ?: "页面加载失败",
                    )
                }
                if (renderCrashed) {
                    return com.bamboomosaic.llmchat.core.agent.HeadedBrowserResult(
                        title = "", text = "", success = false,
                        error = "页面渲染进程崩溃，无法提取内容",
                    )
                }
                if (extracted == null) {
                    // 超时：停掉仍在进行的装载，WebView 保留（浮层还开着，用户可看到半成品）
                    mainHandler.post {
                        try {
                            pendingPageLoad = null
                            webView?.stopLoading()
                        } catch (_: Throwable) {
                            // 复位失败不影响本次结果
                        }
                        _state.update { it.copy(loading = false, error = "页面加载超时（${LOAD_TIMEOUT_MS / 1000} 秒）") }
                    }
                    return com.bamboomosaic.llmchat.core.agent.HeadedBrowserResult(
                        title = "", text = "", success = false,
                        error = "页面加载超时（${LOAD_TIMEOUT_MS / 1000} 秒）",
                    )
                }
                val (title, text) = extracted
                _state.update { it.copy(loading = false, progress = 100, title = title.ifBlank { it.title }) }
                com.bamboomosaic.llmchat.core.agent.HeadedBrowserResult(
                    title = title,
                    text = text,
                    success = true,
                )
            }.getOrElse { t ->
                if (t is CancellationException) throw t
                _state.update { it.copy(loading = false, error = t.message ?: t.javaClass.simpleName) }
                com.bamboomosaic.llmchat.core.agent.HeadedBrowserResult(
                    title = "", text = "", success = false,
                    error = t.message ?: t.javaClass.simpleName,
                )
            }
        }

    /**
     * 58 轮：展示浮层（状态栏浏览器 chip 点击 / 附件试运行装载后调用）。
     * 无 url 参数时保留当前页（会话不存在则仅置位，等待首次装载）；传 url 时立即
     * 后台导航（fire-and-forget，装载进度经 WebViewClient 回调写入状态，不挂起）。
     */
    fun show(url: String? = null) {
        _state.update {
            it.copy(sessionActive = true, visible = true, error = null)
        }
        if (url != null) {
            _state.update { it.copy(url = url, loading = true, progress = 0) }
            mainHandler.post {
                try {
                    mainFrameError = null
                    renderCrashed = false
                    ensureWebView().loadUrl(url)
                } catch (t: Throwable) {
                    _state.update { it.copy(loading = false, error = t.message ?: t.javaClass.simpleName) }
                }
            }
        }
    }

    /** 58 轮：收回浮层（Dialog 消失，WebView 实例与会话保留，chip 仍计 1，重开恢复显示）。 */
    fun hide() {
        _state.update { it.copy(visible = false) }
    }

    /**
     * 58 轮：彻底关闭——销毁 WebView（主线程）、清空全部状态；等待中的 operate
     * 以「浏览器已关闭」失败放行（不留悬挂挂起点）。
     */
    fun close() {
        mainHandler.post {
            mainFrameError = "浏览器已关闭"
            resumePendingPageLoad()
            try {
                webView?.stopLoading()
            } catch (_: Throwable) {
                // 停载失败不影响销毁
            }
            try {
                webView?.destroy()
            } catch (_: Throwable) {
                // 销毁失败不再复用（引用已清，下次重建）
            }
            webView = null
        }
        _state.value = HeadedBrowserUiState()
    }

    /**
     * 58 轮：取有头浏览器 WebView 实例——**仅供 Compose AndroidView 的 factory 在
     * 组合期（主线程）同步调用**，浮层重开时重新 attach 同一实例（hide 期间 WebView
     * 留在控制器里，页面状态自然恢复）。其余路径一律走 mainHandler，禁止直接调用。
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun acquireWebView(): WebView = ensureWebView()

    /** 主线程调用：懒创建复用的有头 WebView（配置照 core BrowserTool；允许网络）。 */
    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val wv = WebView(appContext)
        // 54 轮修复沿用：有头浏览器同样静音——禁自动播放（无用户手势不得出声），
        // 页面加载完成后再兜底静音/暂停全部媒体元素（华为等 ROM 对 autoplay 策略执行不一）
        wv.settings.mediaPlaybackRequiresUserGesture = true
        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                _state.update { it.copy(url = url, loading = true, progress = 0, error = null) }
            }

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(
                    "javascript:(function(){var m=document.querySelectorAll('video,audio');" +
                        "for(var i=0;i<m.length;i++){try{m[i].muted=true;m[i].pause()}catch(e){}}})()",
                    null,
                )
                _state.update { it.copy(loading = false, progress = 100) }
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
                    _state.update { it.copy(loading = false, error = mainFrameError) }
                    resumePendingPageLoad()
                }
            }

            // 渲染进程崩溃（API 26+）：销毁实例（下次调用重建），提前放行走失败分支
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                renderCrashed = true
                try {
                    view.destroy()
                } catch (_: Throwable) {
                    // 销毁失败不影响流程
                }
                webView = null
                _state.update { it.copy(loading = false, error = "页面渲染进程崩溃，请重试") }
                resumePendingPageLoad()
                return true
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                _state.update { it.copy(progress = newProgress.coerceIn(0, 100)) }
            }

            override fun onReceivedTitle(view: WebView, title: String) {
                _state.update { it.copy(title = title) }
            }
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            // 59 轮：LoadHtml file:// base 的相对子资源（css/js/图片）需要 file 访问许可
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
     * 解析 evaluateJavascript 回调值（org.json 实现，feature 层不引 kotlinx-serialization）。
     * 正常路径回调值直接是 JSON 对象字面量字符串；兜底兼容「JSON-encoded 字符串」
     * （个别 WebView 把表达式值再包一层字符串引号）——按字符串原语解码内容再解析一层。
     * 不可解析时抛异常（由 operate 外层 runCatching 统一转失败结果，与超时区分开）。
     */
    private fun parseExtract(callbackValue: String): Pair<String, String> {
        val obj = runCatching { JSONObject(callbackValue) }.getOrElse {
            // 双重编码兜底：回调值是 JSON 字符串原语，内容才是对象字面量——先解原语再解析一层
            val inner = runCatching { org.json.JSONTokener(callbackValue).nextValue()?.toString() }
                .getOrNull()
                ?: throw IllegalStateException("正文提取结果解析失败：${callbackValue.take(200)}")
            runCatching { JSONObject(inner) }.getOrElse {
                throw IllegalStateException("正文提取结果解析失败：${callbackValue.take(200)}")
            }
        }
        return Pair(obj.optString("title"), obj.optString("text"))
    }

    private companion object {
        /** 整套流程（装载 + 额外等待 + 提取）超时熔断（ms），与 BrowserTool 同口径。 */
        const val LOAD_TIMEOUT_MS = 25_000L

        /** 页面完成后的额外等待允许区间（ms）。 */
        const val WAIT_MS_MIN = 100L
        const val WAIT_MS_MAX = 8000L

        /** 正文提取脚本：对象字面量表达式 → 回调值直接是 JSON 对象字面量字符串。 */
        const val EXTRACT_JS =
            "({title: document.title, text: (document.body && document.body.innerText) || ''})"
    }
}
