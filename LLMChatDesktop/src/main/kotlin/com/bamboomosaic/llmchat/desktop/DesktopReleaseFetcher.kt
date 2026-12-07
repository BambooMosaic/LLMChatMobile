package com.bamboomosaic.llmchat.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 41 轮（桌面）：Releases 列表端点（新到旧，含 prerelease）；桌面安装包资产命名形如 LLMChat_Desktop_beta0.1.0_exe.zip。 */
private const val RELEASES_LIST_API =
    "https://api.github.com/repos/BambooMosaic/LLMChatMobile/releases?per_page=30"

/**
 * 41 轮（桌面）：扫 Releases 列表取最新一个带桌面安装包（*_exe.zip）的 release 的下载直链。
 * 桌面 beta 线的发布全部为 prerelease，因此不按 prerelease 过滤（区别于移动端 LatestReleaseFetcher）；
 * 共享层桌面构造未注入 fetcher（latestReleaseUrlFetcher 默认恒返回 null），由桌面容器接线到本类。
 * 写法参照移动端 core.data.LatestReleaseFetcher：HttpURLConnection + 5s 超时 + org.json，
 * 不穿透网络模块边界；取不到 / 网络异常一律返回 null（调用方回退浏览器打开 Releases 列表页）。
 */
object DesktopReleaseFetcher {

    suspend fun fetch(): String? = withContext(Dispatchers.IO) {
        runCatching {
            // JDK HttpURLConnection：不穿透网络模块边界
            val conn = java.net.URL(RELEASES_LIST_API)
                .openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 5_000
            conn.readTimeout = 5_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.inputStream.use { input ->
                // 列表 JSON，新到旧；找第一个 assets 里带桌面 exe zip 的 release（含 prerelease）
                val releases = org.json.JSONArray(input.bufferedReader().readText())
                for (i in 0 until releases.length()) {
                    val release = releases.optJSONObject(i) ?: continue
                    val assets = release.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val asset = assets.optJSONObject(j) ?: continue
                        val name = asset.optString("name")
                        if (name.contains("Desktop") && name.endsWith("_exe.zip")) {
                            return@runCatching asset.optString("browser_download_url")
                                .takeIf { it.isNotBlank() }
                        }
                    }
                }
                null
            }
        }.getOrNull()
    }
}
