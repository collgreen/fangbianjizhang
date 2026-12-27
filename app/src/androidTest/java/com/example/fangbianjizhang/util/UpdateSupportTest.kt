package com.example.fangbianjizhang.util

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection

class UpdateSupportTest {
    private val latest = "https://api.github.com/repos/collgreen/fangbianjizhang/releases/latest"
    private val proxy = "https://gh-proxy.com/"
    private val list = latest.removeSuffix("/latest")
    private fun address(version: String) =
        "https://github.com/collgreen/fangbianjizhang/releases/download/v$version/app-release.apk"

    private fun info(version: String = "2.3.0") = JSONObject().apply {
        put("tag_name", "v$version")
        put("draft", false)
        put("prerelease", false)
        put("published_at", "2026-12-27T13:44:29Z")
        put("assets", JSONArray().put(JSONObject().apply {
            put("name", "app-release.apk")
            put("state", "uploaded")
            put("size", 1234)
            put("browser_download_url", address(version))
            put("digest", "sha256:" + "01".repeat(32))
        }))
    }

    private fun fetch(respond: (String) -> String) = UpdateSupport.fetchLatest(UpdateTransport { url ->
        val body = respond(url.toString()).toByteArray()
        object : HttpURLConnection(url) {
            override fun getResponseCode() = 200
            override fun getContentLengthLong() = body.size.toLong()
            override fun getInputStream() = body.inputStream()
            override fun disconnect() = Unit
            override fun connect() = Unit
            override fun usingProxy() = false
        }
    })

    @Test fun lookupPrefersOfficialThenProxyAndAlwaysReturnsCanonicalAsset() {
        val calls = mutableListOf<String>()
        assertEquals("2.3.0", fetch { calls += it; info().toString() }?.version)
        assertEquals(listOf(latest), calls)
        calls.clear()
        val release = checkNotNull(fetch {
            calls += it
            if (it == latest) "<html>unavailable</html>" else info().toString()
        })
        assertEquals(listOf(latest, proxy + latest), calls)
        assertEquals(address("2.3.0"), release.apkUrl)
        assertEquals(1234L, release.size)
        assertEquals("01".repeat(32), release.sha256)
    }

    @Test fun listsAreLastResortAndSkipInvalidDraftAndPrereleaseEntries() {
        val calls = mutableListOf<String>()
        val stable = info("2.10.0")
        stable.getJSONArray("assets").getJSONObject(0).put("digest", JSONObject.NULL)
        val releases = JSONArray().put(info("9.0.0").put("draft", true))
            .put(info("8.0.0").put("prerelease", true)).put(info("3.0.0-beta"))
            .put(info("2.9.0")).put(stable).put(JSONObject())
        val result = checkNotNull(fetch {
            calls += it
            if (it == proxy + list) releases.toString() else ""
        })
        assertEquals(listOf(latest, proxy + latest, list, proxy + list), calls)
        assertEquals("2.10.0", result.version)
        assertNull(result.sha256)
    }

    @Test fun malformedResponsesAndWrongRepositoryAreNotValidUpdates() {
        fun badAsset(key: String, value: Any) = info().apply { getJSONArray("assets").getJSONObject(0).put(key, value) }
        for (bad in listOf(info().put("draft", true), info().put("prerelease", true),
            info().put("published_at", JSONObject.NULL), info().put("assets", JSONArray()),
            info("2.4.0-rc"), info().put("tag_name", "v3.0.0"), badAsset("size", 0),
            badAsset("browser_download_url", address("2.3.0").replace("collgreen", "other")),
            badAsset("state", "new"), badAsset("name", "other.apk"), badAsset("digest", "invalid"))) {
            assertNull(fetch { if (it.endsWith("/latest")) bad.toString() else JSONArray().put(bad).toString() })
        }
        assertNull(fetch { "[]" })
        assertNull(fetch { info().toString() + " x" })
    }

    @Test fun packageManagerRejectsHtmlInsteadOfAnApk() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("error-page", ".apk", context.cacheDir)
        try {
            file.writeText("<html>gateway error</html>")
            assertFalse(UpdateSupport.verifyArchive(context, file, "9.9.9"))
        } finally { file.delete() }
    }
}
