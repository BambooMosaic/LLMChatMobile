package com.bamboomosaic.llmchat.core.agent

import android.content.Context
import com.bamboomosaic.llmchat.core.agent.tools.BrowserTool
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 58 轮：browser_read 有头路由单测——headed 桥非空时操作转发可见 WebView 控制器
 * （Navigate/LoadHtml op 组装、成功输出带「有头浏览器 · 」标题前缀、失败 error 透传）；
 * headed 为 null 时无头路径回归（url 前缀拒绝、path 文件校验口径未被 58 轮改动破坏）。 */
class BrowserToolTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // JVM 单测无 Android 环境：Kotlin 构造器会插 checkNotNullParameter（调用侧传 null 直接
    // "Parameter specified as non-null is null" NPE），android.jar stub 的 Context 子类构造器
    // 又抛 "Stub!"——用 Unsafe.allocateInstance 造一个跳过构造器的 ContextWrapper 实例
    // （具体类、非 null、满足非空检查）。sun.* 不在 android.jar 编译类路径（运行时才是真 JDK），
    // 故经 Class.forName 反射获取 Unsafe。实例在本测试从不解引用：主线程 Handler 已改 lazy，
    // 有头路由/参数校验均在触碰 WebView 之前返回。
    private val unsafeInstance: Any = run {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val field = unsafeClass.getDeclaredField("theUnsafe")
        field.isAccessible = true
        field.get(null)
    }

    private fun allocateNoCtor(cls: Class<*>): Any {
        val method = unsafeInstance.javaClass.getMethod("allocateInstance", Class::class.java)
        return method.invoke(unsafeInstance, cls)
    }

    private fun newTool(): BrowserTool =
        BrowserTool(allocateNoCtor(android.content.ContextWrapper::class.java) as Context)

    private fun ctx(headed: ((HeadedBrowserOp) -> HeadedBrowserResult)? = null): ToolContext =
        ToolContext(
            workspaceRoot = tempFolder.root.absolutePath,
            sessionId = "s1",
            headedBrowser = headed,
        )

    // ==================== 有头路由（headedBrowser != null，58 轮） ====================

    @Test
    fun headedRouteSuccessReturnsTitledOutputAndNavigateOp() = runBlocking {
        var captured: HeadedBrowserOp? = null
        val context = ctx { op ->
            captured = op
            HeadedBrowserResult(title = "t", text = "body", success = true)
        }
        val result = newTool().execute(
            """{"url":"https://example.com/page","wait_ms":"2000"}""",
            context,
        )
        assertTrue(result.success)
        assertTrue(result.output.contains("有头浏览器 · t"))
        assertTrue(result.output.contains("body"))
        // op 组装：url 模式 → Navigate，waitMs 解析与无头同口径（默认 1500 / clamp 100~8000）
        assertEquals(HeadedBrowserOp.Navigate("https://example.com/page", 2000), captured)
    }

    @Test
    fun headedRouteLoadHtmlPassesWorkspaceFileContent() = runBlocking {
        val html = "<html><body>hi</body></html>"
        tempFolder.newFile("page.html").writeText(html)
        var captured: HeadedBrowserOp? = null
        val context = ctx { op ->
            captured = op
            HeadedBrowserResult(title = "", text = "hi", success = true)
        }
        val result = newTool().execute("""{"path":"page.html"}""", context)
        assertTrue(result.success)
        // 59 轮：LoadHtml 带 base = 文件自身 file:// URL（相对引用 css/js 据此落到工作区真实文件）
        assertEquals(
            HeadedBrowserOp.LoadHtml(html, 1500, localFileUrl(tempFolder.root.resolve("page.html"))),
            captured,
        )
        // path 模式来源标注与无头同格式
        assertTrue(result.output.contains("工作区文件 page.html"))
    }

    @Test
    fun headedRouteLoadHtmlBaseUrlResolvesRelativeRefsToWorkspaceFiles() = runBlocking {
        // 59 轮：多文件页面场景——index.html 引用同目录 css/style.css，
        // base 指向该文件自身 URL，相对引用解析结果必须落回工作区（此前 about:blank 全失效）
        tempFolder.newFolder("site", "css")
        tempFolder.newFile("site/index.html").writeText("<html><link rel=\"stylesheet\" href=\"css/style.css\"></html>")
        tempFolder.newFile("site/css/style.css").writeText("body{color:red}")
        var captured: HeadedBrowserOp? = null
        val context = ctx { op ->
            captured = op
            HeadedBrowserResult(title = "", text = "", success = true)
        }
        val result = newTool().execute("""{"path":"site/index.html"}""", context)
        assertTrue(result.success)
        val op = captured as HeadedBrowserOp.LoadHtml
        assertTrue(op.baseUrl!!.startsWith("file://"))
        assertTrue(op.baseUrl!!.endsWith("/site/index.html"))
    }

    @Test
    fun headedRouteFailurePassesErrorThrough() = runBlocking {
        val context = ctx {
            HeadedBrowserResult(title = "", text = "", success = false, error = "页面渲染失败")
        }
        val result = newTool().execute("""{"url":"https://example.com"}""", context)
        assertFalse(result.success)
        assertEquals("页面渲染失败", result.output)
    }

    // ==================== 无头路径回归（headedBrowser == null，行为不变） ====================

    @Test
    fun headlessRejectsNonHttpUrl() = runBlocking {
        val result = newTool().execute("""{"url":"ftp://example.com"}""", ctx())
        assertFalse(result.success)
        assertTrue(result.output.contains("url 必须以 http:// 或 https:// 开头"))
    }

    @Test
    fun headlessPathModePassesFileValidation() = runBlocking {
        tempFolder.newFile("page.html").writeText("<html><body>ok</body></html>")
        val result = newTool().execute("""{"path":"page.html"}""", ctx())
        // JVM 单测无 Android 渲染环境：文件校验通过后必然落在渲染异常兜底分支（success=false）。
        // 断言失败原因不是文件校验类错误（不存在/越界/过大），证明校验口径未被 58 轮路由插入破坏。
        assertFalse(result.success)
        assertFalse(result.output.contains("工作区文件不存在"))
        assertFalse(result.output.contains("非法路径"))
        assertFalse(result.output.contains("过大"))
        assertFalse(result.output.contains("未绑定工作区"))
    }

    // ==================== localFileUrl（59 轮：file:// base 构造） ====================

    @Test
    fun localFileUrlFormatsAndEncodesPath() {
        // 基本格式：file:/// 前缀（URI 构造器补第三条斜杠）、以文件名收尾
        val plain = tempFolder.newFile("a.html")
        assertTrue(localFileUrl(plain).startsWith("file:///"))
        assertTrue(localFileUrl(plain).endsWith("/a.html"))
        // 空格按 RFC 编码（工作区路径可能含空格；WebView 按编码后 URL 解析相对引用）
        tempFolder.newFile("my page.html")
        assertTrue(localFileUrl(tempFolder.root.resolve("my page.html")).endsWith("/my%20page.html"))
        // 绝对路径不存在/无扩展名也不炸（runCatching 兜底）
        assertTrue(localFileUrl(java.io.File("/no/such/dir/x.svg")).startsWith("file:///"))
    }
}
