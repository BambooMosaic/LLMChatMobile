package com.bamboomosaic.llmchat.core.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 41 轮改用 Releases 列表端点（新到旧）：仓库级 Latest 为全产品共享，未来非 prerelease 的桌面版会把 Latest 指向无安卓包的 release。 */
private const val RELEASES_LIST_API =
    "https://api.github.com/repos/BambooMosaic/LLMChatMobile/releases?per_page=30"

/** 20 轮迁出；41 轮改扫列表：取最新一个非 prerelease 且带安卓 APK 的 release 的下载直链。 */
object LatestReleaseFetcher {

    suspend fun fetch(): String? = withContext(Dispatchers.IO) {
        runCatching {
            // JDK HttpURLConnection：不穿透网络模块边界
            val conn = java.net.URL(RELEASES_LIST_API)
                .openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 5_000
            conn.readTimeout = 5_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.inputStream.use { input ->
                // 41 轮：列表 JSON，新到旧；跳过 prerelease 与无安卓包的条目
                val releases = org.json.JSONArray(input.bufferedReader().readText())
                for (i in 0 until releases.length()) {
                    val release = releases.optJSONObject(i) ?: continue
                    if (release.optBoolean("prerelease", true)) continue
                    val assets = release.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val asset = assets.optJSONObject(j) ?: continue
                        val name = asset.optString("name")
                        if (name.endsWith("_android_release.apk")) {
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
