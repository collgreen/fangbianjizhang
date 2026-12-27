package com.example.fangbianjizhang.util

import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.TimeUnit

/** 只从固定入口取数，逐跳检查目标；连接、读取、整条线路和实际写入字节数分别设限。 */
internal class UpdateTransport(
    private val nanoTime: () -> Long = System::nanoTime,
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }
) {
    companion object {
        const val LIST = "https://api.github.com/repos/collgreen/fangbianjizhang/releases"
        const val LATEST = "$LIST/latest"
        const val PROXY = "https://gh-proxy.com/"
        const val DOWNLOAD = "https://github.com/collgreen/fangbianjizhang/releases/download/"
        const val MAX_APK = 128L * 1024 * 1024
        private const val MAX_JSON = 512L * 1024
        private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")
    }

    fun read(
        endpoint: String, output: OutputStream, apk: Boolean, expected: Long? = null,
        onProgress: (Int) -> Unit = {}
    ) {
        val original = endpoint.removePrefix(PROXY)
        require(if (apk) UpdateSupport.isTrustedDownloadUrl(original) else original == LATEST || original == LIST)
        val limit = if (apk) MAX_APK else MAX_JSON
        val timeout = when {
            !apk -> 12_000L
            endpoint.startsWith(PROXY) -> 180_000L
            else -> 30_000L
        }
        val started = nanoTime()
        fun remaining(): Int {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val left = timeout - TimeUnit.NANOSECONDS.toMillis(nanoTime() - started)
            if (left <= 0) throw IOException("更新请求超时")
            return left.toInt()
        }
        var url = URI(endpoint)
        repeat(4) {
            remaining()
            val connection = open(url.toURL())
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = minOf(remaining(), if (apk) 10_000 else 5_000)
                connection.readTimeout = minOf(remaining(), if (timeout == 180_000L) 15_000 else 6_000)
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("User-Agent", "FangbianJizhang-Android")
                when (connection.responseCode) {
                    301, 302, 303, 307, 308 -> {
                        val target = url.resolve(connection.getHeaderField("Location") ?: error("更新地址缺失"))
                        val asset = apk && target.scheme == "https" && target.host in assetHosts &&
                            target.rawAuthority == target.host && target.rawFragment == null &&
                            target.rawPath.startsWith("/github-production-release-asset-")
                        check(target.toString() == original || asset) { "更新地址无效" }
                        url = target
                        return@repeat
                    }
                    200 -> Unit
                    else -> throw IOException("更新服务不可用")
                }
                val declared = connection.contentLengthLong
                check(declared == -1L || declared in 1..limit) { "更新文件大小异常" }
                check(expected == null || declared == -1L || declared == expected) { "安装包大小不符" }
                val total = expected ?: declared
                var count = 0L
                var last = 0
                connection.inputStream.use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        remaining()
                        val size = input.read(buffer)
                        if (size == -1) break
                        count += size
                        check(count <= limit && (total < 0 || count <= total)) { "更新文件超出限制" }
                        output.write(buffer, 0, size)
                        if (total > 0) {
                            val percent = (count * 100 / total).toInt().coerceAtMost(99)
                            if (percent > last) {
                                onProgress(percent)
                                last = percent
                            }
                        }
                    }
                }
                remaining()
                check(count > 0 && (total < 0 || count == total)) { "更新文件不完整" }
                return
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("更新地址跳转过多")
    }
}
