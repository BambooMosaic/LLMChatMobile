package com.bamboomosaic.llmchat.core.agent.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bamboomosaic.llmchat.core.agent.AgentTool
import com.bamboomosaic.llmchat.core.agent.ToolContext
import com.bamboomosaic.llmchat.core.agent.ToolExecutionResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import kotlin.coroutines.resume

/**
 * 45 轮：svg_to_png——把工作区 SVG 用真实浏览器内核（WebView）渲染成 PNG 位图。
 * 主线程创建独立 WebView（有 Looper，合法）→ loadDataWithBaseURL 装载透明背景 HTML 包装 →
 * onPageFinished 后切软件层（SVG 滤镜/蒙版必需）→ capturePicture（deprecated 但兼容老 API，
 * 比硬件 draw(Canvas) 稳）→ 按目标尺寸缩放绘制到 ARGB_8888 位图 → PNG 压缩落盘 → destroy。
 * 整体 15s 超时熔断；协程取消时兜底销毁 WebView；execute 保证不抛异常。
 */
class SvgToPngTool @Inject constructor(
    @ApplicationContext private val appContext: Context,
) : AgentTool {

    override val name = "svg_to_png"

    override val description =
        "把工作区内的 SVG 矢量图渲染成 PNG 位图（真实浏览器内核渲染，支持 CSS/滤镜/渐变）。" +
            "可指定输出尺寸；png_path 省略时与 SVG 同名改 .png。注意：照片级图像无法通过本工具生成。"

    override val parametersJson =
        """{"type":"object","properties":{"svg_path":{"type":"string","description":"工作区内 SVG 文件相对路径"},"png_path":{"type":"string","description":"输出 PNG 相对路径（可选，默认与 SVG 同名 .png）"},"width":{"type":"string","description":"可选：输出宽度像素，1~4096，默认 1024"},"height":{"type":"string","description":"可选：输出高度像素，1~4096，默认 1024"}},"required":["svg_path"]}"""

    /** 主线程调度器：WebView 的创建 / destroy 兜底全部经它落主线程。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    override suspend fun execute(argsJson: String, context: ToolContext): ToolExecutionResult {
        val obj = try {
            Json.parseToJsonElement(argsJson) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return ToolExecutionResult(false, "参数解析失败，需要 svg_path（png_path/width/height 可选）")
        fun str(key: String): String = (obj[key] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }?.contentOrNull?.trim().orEmpty()
        val svgPath = str("svg_path")
        if (svgPath.isEmpty()) return ToolExecutionResult(false, "缺少 svg_path：请提供工作区内 SVG 文件的相对路径")
        val pngPath = str("png_path").ifBlank { defaultPngPath(svgPath) }
        // 兼容字符串与数字两种传参（数字 1024.0 这类字面量 toDoubleOrNull 也能吃下）
        val width = str("width").toDoubleOrNull()?.toInt()?.coerceIn(1, MAX_SIZE_PX) ?: DEFAULT_SIZE_PX
        val height = str("height").toDoubleOrNull()?.toInt()?.coerceIn(1, MAX_SIZE_PX) ?: DEFAULT_SIZE_PX

        val (svgFile, svgErr) = resolveInWorkspace(context, svgPath)
        if (svgErr != null) return ToolExecutionResult(false, svgErr)
        if (!svgFile.exists()) return ToolExecutionResult(false, "SVG 文件不存在：$svgPath")
        if (svgFile.isDirectory) return ToolExecutionResult(false, "$svgPath 是目录，不是 SVG 文件。")
        val svg = try {
            svgFile.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return ToolExecutionResult(false, "读取 SVG 失败：${e.message ?: e.javaClass.simpleName}")
        }
        if (svg.length > MAX_SVG_CHARS) {
            return ToolExecutionResult(false, "SVG 文件过大（${svg.length} 字符，上限 $MAX_SVG_CHARS），拒绝渲染。")
        }
        val (pngFile, pngErr) = resolveInWorkspace(context, pngPath)
        if (pngErr != null) return ToolExecutionResult(false, pngErr)

        // HTML 包装：透明背景 + 零边距 + body 铺满视口（无 width 的 SVG 走 100% 自动撑满）
        val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<style>html,body{margin:0;padding:0;background:transparent;overflow:hidden;width:100%;height:100%;}</style>" +
            "</head><body>" + svg + "</body></html>"

        return try {
            withTimeoutOrNull(RENDER_TIMEOUT_MS) { renderPng(html, width, height, pngFile) }
                ?: return ToolExecutionResult(
                    false,
                    "SVG 渲染超时（${RENDER_TIMEOUT_MS / 1000} 秒），请检查 SVG 是否合法或降低分辨率。",
                )
            ToolExecutionResult(true, "已渲染 $pngPath（${width}x$height）")
        } catch (e: Exception) {
            ToolExecutionResult(false, "SVG 渲染失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** 主线程渲染全流程；withTimeoutOrNull 包在外层负责熔断。 */
    private suspend fun renderPng(html: String, width: Int, height: Int, target: File) =
        withContext(Dispatchers.Main) {
            var webView: WebView? = null
            try {
                val wv = WebView(appContext)
                webView = wv
                wv.settings.javaScriptEnabled = false
                wv.setBackgroundColor(Color.TRANSPARENT)
                // 45 轮修复（第四版，三轮 e2e 实测钉死语义）：本机 WebView 的 setInitialScale
                // 是"绝对替换"密度缩放——不传时内容按 DPR（≈2.6x CSS）渲染（视口只装得下 1/DPR
                // 的 CSS 内容，SVG 被裁成角弧）；传 38 反而把内容缩成 38%。传 100 = 1 CSS px : 1
                // 物理 px，SVG 才能恰好铺满目标视口。
                @Suppress("DEPRECATION")
                wv.setInitialScale(100)
                // 离屏渲染：显式 EXACTLY measure/layout 到目标尺寸（不挂视图树）
                wv.layoutParams = ViewGroup.LayoutParams(width, height)
                wv.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                wv.layout(0, 0, width, height)
                suspendCancellableCoroutine { cont ->
                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                    // 协程取消（任务被停止/超时）时兜底销毁 WebView，防泄漏
                    cont.invokeOnCancellation { mainHandler.post { runCatching { wv.destroy() } } }
                    wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                }
                delay(FRAME_SETTLE_MS)
                // onPageFinished ≠ 首帧就绪：立即 capturePicture 会偶发 0x0（三轮 e2e 实测 6 连
                // 0x0）。等一拍让渲染器出帧；仍 0x0 再等一拍重试一次，防误报失败。
                val firstFrame = wv.capturePicture()
                val picture = if (firstFrame.width > 0 && firstFrame.height > 0) {
                    firstFrame
                } else {
                    delay(600)
                    wv.capturePicture()
                }
                if (picture.width <= 0 || picture.height <= 0) {
                    error("渲染画面尺寸为 0（${picture.width}x${picture.height}）")
                }
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.scale(width.toFloat() / picture.width, height.toFloat() / picture.height)
                picture.draw(canvas)
                // 防呆：全透明输出说明渲染进程异常（曾见黑帧/空帧），如实报失败而非虚报成功
                if (isBitmapEffectivelyEmpty(bitmap)) {
                    error("渲染输出为空帧（WebView 渲染异常），请重试或简化 SVG")
                }
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        error("PNG 编码失败")
                    }
                }
                bitmap.recycle()
            } finally {
                webView?.let { wv -> runCatching { wv.destroy() } }
            }
        }

    /** 默认输出路径：同主名换 .png（logo.svg → logo.png；无扩展名直接追加）。 */
    private fun defaultPngPath(svgPath: String): String {
        val trimmed = svgPath.trim()
        val stem = if (trimmed.endsWith(".svg", ignoreCase = true)) trimmed.dropLast(4) else trimmed
        return "$stem.png"
    }

    /** 抽样判空：所有采样像素都是全透明 → 渲染异常空帧（正常白底/内容至少有部分不透明像素）。 */
    private fun isBitmapEffectivelyEmpty(bitmap: Bitmap): Boolean {
        var sampled = 0
        var transparent = 0
        val step = kotlin.math.max(1, bitmap.width * bitmap.height / 1000)
        for (idx in 0 until bitmap.width * bitmap.height step step) {
            val x = idx % bitmap.width
            val y = idx / bitmap.width
            sampled++
            if (bitmap.getPixel(x, y) == 0) transparent++
        }
        return sampled > 0 && transparent == sampled
    }

    private companion object {
        const val DEFAULT_SIZE_PX = 1024
        const val MAX_SIZE_PX = 4096

        /** SVG 文本上限（防超大文件拖垮软件层渲染）。 */
        const val MAX_SVG_CHARS = 500_000

        /** 渲染全流程超时熔断。 */
        const val RENDER_TIMEOUT_MS = 15_000L

        /** onPageFinished 后等首帧落地的间隔（45 轮：过早上屏截帧曾 6 连 0x0）。 */
        const val FRAME_SETTLE_MS = 400L
    }
}
