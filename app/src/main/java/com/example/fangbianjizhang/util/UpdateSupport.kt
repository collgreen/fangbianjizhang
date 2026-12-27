package com.example.fangbianjizhang.util

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

object UpdateSupport {
    private val stable = Regex("""(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}""")
    private val sha256 = Regex("[a-fA-F0-9]{64}")
    private val routes = listOf("", UpdateTransport.PROXY)

    /** 始终保存官方地址；查询成功的线路不决定下载线路。 */
    data class ReleaseInfo(val version: String, val apkUrl: String, val sha256: String? = null, val size: Long? = null)

    private fun apkAddress(version: String) = "${UpdateTransport.DOWNLOAD}v$version/app-release.apk"

    fun isTrustedDownloadUrl(raw: String): Boolean {
        val version = raw.removePrefix("${UpdateTransport.DOWNLOAD}v").removeSuffix("/app-release.apk")
        return stable.matches(version) && raw == apkAddress(version)
    }

    fun isNewerVersion(remote: String, current: String): Boolean {
        fun parts(value: String) = value.removePrefix("v").takeIf(stable::matches)?.split('.')?.map(String::toInt)
        val newer = parts(remote) ?: return false
        val local = parts(current) ?: return false
        for (index in newer.indices) if (newer[index] != local[index]) return newer[index] > local[index]
        return false
    }

    fun fetchLatest(): ReleaseInfo? = fetchLatest(UpdateTransport())

    internal fun fetchLatest(transport: UpdateTransport): ReleaseInfo? {
        for (api in listOf(UpdateTransport.LATEST, UpdateTransport.LIST)) {
            for (prefix in routes) {
                try {
                    val data = ByteArrayOutputStream()
                    transport.read(prefix + api, data, apk = false)
                    val reader = JSONTokener(data.toString("UTF-8"))
                    val payload = reader.nextValue()
                    check(reader.nextClean() == '\u0000')
                    if (api == UpdateTransport.LATEST) return parse(payload as JSONObject)
                    val releases = payload as JSONArray
                    var best: ReleaseInfo? = null
                    for (index in 0 until releases.length()) {
                        val option = try { parse(releases.getJSONObject(index)) } catch (_: Exception) { continue }
                        if (best == null || isNewerVersion(option.version, best.version)) best = option
                    }
                    if (best != null) return best
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // HTTP 错误、空响应和不合格的发布信息均需尝试下一条线路。
                }
            }
        }
        return null
    }

    private fun parse(release: JSONObject): ReleaseInfo {
        require(release.get("draft") == false && release.get("prerelease") == false)
        require(!(release.opt("published_at") as? String).isNullOrBlank())
        val tag = release.getString("tag_name")
        val version = tag.removePrefix("v")
        require(tag == "v$version" && stable.matches(version))
        val assets = release.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.single {
            it.getString("name") == "app-release.apk"
        }
        val address = apk.getString("browser_download_url")
        require(address == apkAddress(version) && apk.getString("state") == "uploaded")
        val size = apk.get("size")
        require(size is Long || size is Int)
        val bytes = (size as Number).toLong()
        require(bytes in 1..UpdateTransport.MAX_APK)
        val hash = if (apk.isNull("digest")) null else {
            val digest = apk.getString("digest")
            require(digest.startsWith("sha256:"))
            digest.removePrefix("sha256:").also { require(sha256.matches(it)) }
        }
        return ReleaseInfo(version, address, hash, bytes)
    }

    fun downloadVerified(context: Context, release: ReleaseInfo, onProgress: (Int) -> Unit): File =
        download(File(context.cacheDir, "apk"), release, UpdateTransport(), onProgress) { file ->
            verifyArchive(context, file, release.version)
        }

    @Synchronized
    internal fun download(
        directory: File, release: ReleaseInfo, transport: UpdateTransport,
        onProgress: (Int) -> Unit, verify: (File) -> Boolean
    ): File {
        require(stable.matches(release.version) && release.apkUrl == apkAddress(release.version))
        require(release.sha256 == null || sha256.matches(release.sha256))
        require(release.size == null || release.size in 1..UpdateTransport.MAX_APK)
        check(directory.isDirectory || directory.mkdirs()) { "无法创建下载目录" }
        val partial = File(directory, "downloading.apk")
        val target = File(directory, "update-${release.version}.apk")
        for (prefix in routes) {
            try {
                onProgress(0)
                val hash = MessageDigest.getInstance("SHA-256")
                DigestOutputStream(partial.outputStream(), hash).use {
                    transport.read(prefix + release.apkUrl, it, apk = true, release.size, onProgress)
                }
                if (release.sha256 != null) {
                    val expected = release.sha256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    check(MessageDigest.isEqual(expected, hash.digest()))
                }
                check(verify(partial))
                Files.move(partial.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                onProgress(100)
                return target
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 线路失效、内容被替换、包名、签名或版本不符时，下一条线路从头下载。
            } finally {
                partial.delete()
            }
        }
        throw IOException("安装包下载或校验失败，请检查网络后重试")
    }

    @Suppress("DEPRECATION")
    internal fun verifyArchive(context: Context, apk: File, version: String): Boolean {
        val manager = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val current = manager.getPackageInfo(context.packageName, flags)
        val archive = manager.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
        fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            signingInfo?.apkContentsSigners?.toSet() else signatures?.toSet()
        fun PackageInfo.code() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else versionCode.toLong()
        val installed = current.signers()
        return archive.packageName == context.packageName && archive.versionName == version &&
            isNewerVersion(version, current.versionName ?: return false) && archive.code() > current.code() &&
            !installed.isNullOrEmpty() && archive.signers() == installed
    }
}
