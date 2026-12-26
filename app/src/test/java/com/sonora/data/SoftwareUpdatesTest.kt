package com.sonora.data

import com.sonora.ui.update.notes
import com.sonora.ui.settings.SettingsPage
import com.sonora.ui.settings.searchSettings
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class SoftwareUpdatesTest {
    private val github = "https://github.com/" + UpdateChecker.REPO + "/releases/tag/v1.3"
    private val release = Release("v1.3", github, "", Asset("ARM64.apk", github), null, null)
    private val abis = listOf("arm64-v8a", "armeabi-v7a")
    private fun parse(extra: String) = UpdateChecker.parse("""{"tag_name":"v1.3","html_url":"$github","assets":[],$extra}""", "1.2", abis)

    @Test fun stableVersions() {
        assertTrue(UpdateChecker.isNewer("v1.10", "1.2"))
        assertTrue(UpdateChecker.isNewer("v1.3-stable", "1.2"))
        assertFalse(UpdateChecker.isNewer("v1.2-stable", "1.2.0"))
        for (tag in listOf("v", "1..3", "2.0-rc1", "v02", "2.0.0.1", "v1.2+meta", "99".repeat(40)))
            assertFalse(UpdateChecker.isNewer(tag, "1.2"))
        assertNull(parse("\"draft\":true"))
        assertNull(parse("\"prerelease\":true"))
    }
    @Test fun abiPriorityAndRejection() {
        fun choose(vararg names: String) = UpdateChecker.select(names.map { Asset(it, github) }, abis)?.name
        assertEquals("s-arm64-v8a.apk", choose("universal.apk", "armeabi-v7a.apk", "s-arm64-v8a.apk"))
        assertEquals("SONORA-ARM64.apk", choose("SONORA-ARM64.apk"))
        assertEquals("Universal.apk", choose("x86.apk", "Universal.apk"))
        assertNull(choose("arm64-debug.apk", "qa-universal.apk", "androidTest-arm64.apk", "x86_64.apk", "ARM64.apk.zip", "s.apk"))
        assertNull(UpdateChecker.select(listOf(Asset("x86_64.apk", github)), listOf("x86")))
    }
    @Test fun checksumAndCompanion() {
        val bytes = MessageDigest.getInstance("SHA-256").digest("abc".toByteArray())
        val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertTrue(Checksums.matches(Checksums.digest("sha256:$hash")!!, bytes))
        assertFalse(Checksums.matches("0".repeat(64), bytes))
        assertNull(Checksums.digest("sha256:xyz"))
        assertEquals(hash, Checksums.entry("$hash  other.apk\n$hash *ARM64.apk", "ARM64.apk", false))
        assertEquals(hash, Checksums.entry(hash, "a.apk", true))
        assertNull(Checksums.entry("$hash  other.apk", "ARM64.apk", false))
    }
    @Test fun urlsAndBanner() {
        val banner = "https://raw.githubusercontent.com/a/b/main/banner.png"
        assertEquals(banner, parse(""""body":"![new]($banner)"""" )?.banner)
        for (bad in listOf("http://github.com", "javascript:alert(1)", "file:///tmp", "https://github.com.evil.com", "https://a@github.com", "https://github.com:8443")) {
            assertFalse(UpdateChecker.safeUrl(bad, true))
            assertNull(UpdateChecker.select(listOf(Asset("universal.apk", bad)), abis))
        }
        val cdn = "https://release-assets.githubusercontent.com/a"
        assertFalse(UpdateChecker.safeUrl(cdn))
        assertTrue(UpdateChecker.safeUrl(cdn, true))
    }
    @Test fun boundedMarkdown() {
        val lines = notes("## Notes\n- **bold** and `code`")
        assertTrue(lines.first().heading)
        assertTrue(lines.last().bullet)
        assertTrue(lines.last().spans.first().bold)
        assertTrue(lines.last().spans.last().code)
        assertTrue(notes("**[`\n".repeat(100000)).size <= 50)
    }
    @Test fun sessionTransitions() {
        val s = UpdateSession()
        assertEquals(UpdateState.Idle, s.state)
        s.checking(); assertEquals(UpdateState.Checking, s.state)
        s.checked(null, false, true); assertEquals(UpdateState.UpToDate, s.state)
        s.checking(); s.checked(release, true, false); assertTrue(s.visible)
        s.visible = false
        s.checked(release, true, false); assertFalse(s.visible)
        s.checked(release, false, true); assertTrue(s.visible)
        s.downloading(3); assertEquals(UpdateState.Downloading(3), s.state)
        s.cancelled(); assertEquals(UpdateState.Available, s.state)
        s.downloading(5); s.verifying(); assertEquals(UpdateState.Verifying, s.state)
        s.failed(UpdateFailure(com.sonora.R.string.upd_bad_sum)); assertTrue(s.state is UpdateState.Error)
        s.downloading(5); s.verifying(); s.ready(File("test.apk")); assertTrue(s.state is UpdateState.ReadyToInstall)
    }
    @Test fun throttleSnoozeAndBuildGuard() {
        val p = UpdatePreferences(lastCheck = 100).snooze("v2", 100)
        assertFalse(p.due(DAY)); assertTrue(p.due(DAY + 100)); assertFalse(p.copy(auto = false).due(DAY + 101))
        assertFalse(p.prompt("v2", DAY, false, "com.sonora"))
        assertTrue(p.prompt("v2", DAY + 100, false, "com.sonora"))
        assertTrue(p.prompt("v3", DAY, false, "com.sonora"))
        assertFalse(p.prompt("v3", DAY, true, "com.sonora"))
        assertFalse(p.prompt("v3", DAY, false, "com.sonora.streamingqa"))
    }
    @Test fun conditionalAndRateLimited() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(UpdateChecker.API, request.url.toString())
            assertEquals("application/vnd.github+json", request.header("Accept"))
            assertEquals("SONORA/" + com.sonora.BuildConfig.VERSION_NAME, request.header("User-Agent"))
            assertNull(request.header("Authorization"))
            assertEquals("etag", request.header("If-None-Match"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(304)
                .message("Not Modified").body("".toResponseBody()).build()
        }.build()
        assertEquals("cached" to "etag", UpdateRequest(client).latest("etag", "cached"))
        for (code in listOf(403, 429)) assertEquals(com.sonora.R.string.upd_limited, assertThrows(UpdateFailure::class.java) { checkStatus(code) }.label)
    }
    @Test fun searchable() {
        for (term in listOf("Update", "Version")) assertTrue(SettingsPage.Updates in searchSettings(term))
    }
}
