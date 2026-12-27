package com.example.fangbianjizhang.util

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException

class UpdateTransportTest {
    @get:Rule val folder = TemporaryFolder()
    private val official = "https://github.com/collgreen/fangbianjizhang/releases/download/v2.3.0/app-release.apk"
    private val release = UpdateSupport.ReleaseInfo("2.3.0", official,
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3)

    private class Response(url: URL, val body: String = "", val status: Int = 200,
        val length: Long = body.length.toLong(), val location: String? = null) : HttpURLConnection(url) {
        override fun getResponseCode() = status
        override fun getHeaderField(name: String): String? = if (name == "Location") location else null
        override fun getContentLengthLong() = length
        override fun getInputStream() = body.byteInputStream()
        override fun disconnect() = Unit
        override fun connect() = Unit
        override fun usingProxy() = false
    }

    @Test fun stableVersionsAndExactRepositoryOnly() {
        assertTrue(UpdateSupport.isNewerVersion("v2.10.0", "2.9.99"))
        for (bad in listOf("2.3.0", "2.2.99", "v2.4.0-beta", "2.04.0", "3", "3.0.0+1")) {
            assertFalse(UpdateSupport.isNewerVersion(bad, "2.3.0"))
        }
        assertTrue(UpdateSupport.isTrustedDownloadUrl(official))
        for (bad in listOf(official.replace("https:", "http:"), official.replace("collgreen", "other"),
            official.replace("v2.3.0", "v2.3.0-rc"), official.replace("app-release", "test"),
            official.replace("github.com", "github.com.example.org"), "$official?x=1", UpdateTransport.PROXY + official)) {
            assertFalse(UpdateSupport.isTrustedDownloadUrl(bad))
        }
    }

    @Test fun firstRouteDigestFailureRestartsAndOnlyVerifiedFileIsPublished() {
        val calls = mutableListOf<String>()
        val transport = UpdateTransport { url ->
            calls += url.toString()
            Response(url, if (calls.size == 1) "bad" else "abc")
        }
        val progress = mutableListOf<Int>()
        val verified = mutableListOf<String>()
        val file = UpdateSupport.download(folder.root, release, transport, { progress += it }) {
            verified += it.readText()
            true
        }
        assertEquals(listOf(official, UpdateTransport.PROXY + official), calls)
        assertEquals(listOf("abc"), verified)
        assertEquals("abc", file.readText())
        assertEquals(100, progress.last())
        assertEquals(1, progress.count { it == 100 })
        assertEquals(file, folder.root.listFiles()!!.single())
    }

    @Test fun archiveMismatchHttpErrorAndCancellationNeverPublishOrLeavePartialFiles() {
        val transport = UpdateTransport { url ->
            if (url.toString() == official) Response(url, "abc") else Response(url, "<html>", 502)
        }
        var checked = 0
        val error = runCatching {
            UpdateSupport.download(folder.root, release, transport, {}) { checked++; false }
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(1, checked)
        assertTrue(folder.root.listFiles()!!.isEmpty())
        val cancelled = runCatching {
            UpdateSupport.download(folder.root, release, transport, { if (it > 0) throw CancellationException() }) { true }
        }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun redirectsCanOnlyReachOfficialAssetStorage() {
        val path = "/github-production-release-asset-2e65be/123/asset?attachment=apk"
        fun get(location: String): String {
            val output = ByteArrayOutputStream()
            UpdateTransport { url ->
                if (url.toString() == official) Response(url, status = 302, location = location)
                else Response(url, "abc")
            }.read(official, output, true, 3)
            return output.toString()
        }
        assertEquals("abc", get("https://release-assets.githubusercontent.com$path"))
        assertEquals("abc", get("https://objects.githubusercontent.com$path"))
        for (url in listOf("http://objects.githubusercontent.com$path", "https://elsewhere.org$path",
            "https://objects.githubusercontent.com:8080$path", "https://objects.githubusercontent.com/other", official)) {
            assertTrue(runCatching { get(url) }.isFailure)
        }
    }

    @Test fun actualAndDeclaredResponseLengthsAreBounded() {
        val endpoint = UpdateTransport.LATEST
        for (response in listOf(Response(URL(endpoint), "", length = -1), Response(URL(endpoint), "abc", length = 4),
            Response(URL(endpoint), "abc", length = 2), Response(URL(endpoint), "x".repeat(524289), length = -1),
            Response(URL(endpoint), "x", length = Long.MAX_VALUE))) {
            assertTrue(runCatching { UpdateTransport { response }.read(endpoint, ByteArrayOutputStream(), false) }.isFailure)
        }
    }

    @Test fun slowDirectDownloadFallsBackWhileProxyHasTimeToFinish() {
        var elapsed = 0L
        val calls = mutableListOf<String>()
        val transport = UpdateTransport(nanoTime = { elapsed }) { url ->
            calls += url.toString()
            elapsed += 31_000_000_000L
            Response(url, "abc")
        }
        val file = UpdateSupport.download(folder.root, release, transport, {}) { true }
        assertEquals(listOf(official, UpdateTransport.PROXY + official), calls)
        assertEquals("abc", file.readText())
    }
}
