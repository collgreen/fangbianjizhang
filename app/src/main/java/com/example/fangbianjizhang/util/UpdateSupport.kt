package com.example.fangbianjizhang.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 应用自更新的安全支撑，UpdateViewModel 与 UpdateCheckWorker 共用：
 * 1. 更新检查直连 GitHub 优先，第三方代理仅作失败回退
 * 2. 下载链接强制 GitHub 官方域名 + HTTPS 白名单（代理只能作为可信前缀拼接）
 * 3. 版本号语义化比较，防降级与"本地更高误报"
 * 4. 安装前比对 APK 的包名与签名证书，恶意 APK 直接拒装
 */
object UpdateSupport {

    const val GITHUB_RELEASES =
        "https://api.github.com/repos/collgreen/fangbianjizhang/releases"

    val PROXIES = listOf("https://ghfast.top/", "https://gh-proxy.com/")

    private val TRUSTED_DOWNLOAD_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    data class ReleaseInfo(val version: String, val apkUrl: String?)

    /** 获取最新 Release；直连优先、代理兜底；只接受白名单域名下的 .apk 资产 */
    fun fetchLatest(): ReleaseInfo? {
        val urls = listOf(GITHUB_RELEASES) + PROXIES.map { it + GITHUB_RELEASES }
        for (apiUrl in urls) {
            try {
                val conn = URL(apiUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val arr = JSONArray(json)
                if (arr.length() == 0) return null
                val release = arr.getJSONObject(0)
                val tag = release.getString("tag_name").removePrefix("v")
                val assets = release.optJSONArray("assets")
                var apkUrl: String? = null
                if (assets != null) {
                    for (j in 0 until assets.length()) {
                        val asset = assets.getJSONObject(j)
                        val name = asset.optString("name", "")
                        val raw = asset.optString("browser_download_url", "")
                        if (name.endsWith(".apk") && isTrustedDownloadUrl(raw)) {
                            val proxy = PROXIES.firstOrNull { apiUrl.startsWith(it) }
                            apkUrl = if (proxy != null) proxy + raw else raw
                            break
                        }
                    }
                }
                return ReleaseInfo(tag, apkUrl)
            } catch (_: Exception) {
                continue
            }
        }
        return null
    }

    /** 下载链接必须是 HTTPS 且落在 GitHub 官方域名内，代理返回的任意 URL 不予信任 */
    fun isTrustedDownloadUrl(raw: String): Boolean = try {
        val url = URL(raw)
        url.protocol == "https" && url.host.lowercase() in TRUSTED_DOWNLOAD_HOSTS
    } catch (_: Exception) {
        false
    }

    /** 远端版本严格大于当前版本才算有更新 */
    fun isNewerVersion(remote: String, current: String): Boolean {
        val r = parseVersion(remote) ?: return false
        val c = parseVersion(current) ?: return false
        for (i in 0 until maxOf(r.size, c.size)) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    private fun parseVersion(v: String): List<Int>? = v.trim()
        .removePrefix("v")
        .substringBefore('-')
        .split(".")
        .map { it.toIntOrNull() ?: return null }
        .takeIf { it.isNotEmpty() }

    /** 安装前校验：APK 的包名与签名证书必须与当前安装的应用完全一致 */
    fun verifyApkMatchesSelf(context: Context, apk: File): Boolean = try {
        val pm = context.packageManager
        val archive = archiveSignatures(pm, apk)
        val self = installedSignatures(pm, context.packageName)
        archive != null && self != null &&
            archive.first == context.packageName &&
            archive.second.isNotEmpty() &&
            archive.second == self
    } catch (_: Exception) {
        false
    }

    private fun archiveSignatures(pm: PackageManager, apk: File): Pair<String, Set<String>>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageArchiveInfo(
                apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES
            ) ?: return null
            val signers = info.signingInfo?.apkContentsSigners ?: return null
            info.packageName to signers.map { it.toCharsString() }.toSet()
        } else {
            @Suppress("DEPRECATION")
            val info = pm.getPackageArchiveInfo(
                apk.absolutePath, PackageManager.GET_SIGNATURES
            ) ?: return null
            @Suppress("DEPRECATION")
            val signers = info.signatures ?: return null
            info.packageName to signers.map { it.toCharsString() }.toSet()
        }
    }

    private fun installedSignatures(pm: PackageManager, packageName: String): Set<String>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            info.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                .signatures?.map { it.toCharsString() }?.toSet()
        }
    }
}
