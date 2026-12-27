package dev.bookah.pdf

import dev.bookah.pdf.data.Updates
import dev.bookah.pdf.data.versionNumber
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class UpdatesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer().apply { start() }
    private val base = server.url("/").toString().trimEnd('/')
    private val updates = Updates(OkHttpClient(), "o/r", base, base)
    @After fun stop() = server.close()

    private fun release(tag: String, body: String = "apk!", url: String = "$base/o/r/releases/download/$tag/B.apk", sha: String? = sha(body)) =
        server.enqueue(MockResponse(body = """{"tag_name":"$tag","x":1,"assets":[{"name":"B.apk.sha256","browser_download_url":"$base/no"},{"name":"B.apk","browser_download_url":"$url","size":${body.length},"digest":${sha?.let { "\"sha256:$it\"" }}}]}"""))
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    @Test fun versionsAreComparedAsNumbers() {
        assertTrue(versionNumber("1.10.0")!! > versionNumber("v1.9.9")!!)
        assertNull(versionNumber("1.0")); assertNull(versionNumber("1.0.0-beta"))
    }

    @Test fun aNewerVersionIsDownloadedAndChecked() = runBlocking {
        release("v1.0.1"); server.enqueue(MockResponse(body = "apk!"))
        val v = updates.newer("1.0.0")!!
        val f = File(tmp.root, "u/new.apk")
        updates.download(v, f) {}
        assertEquals("1.0.1", v.version); assertEquals("apk!", f.readText())
    }

    @Test fun theSameOrAnOlderOneIsNotOffered() = runBlocking {
        release("v1.0.0"); assertNull(updates.newer("1.0.0"))
        release("v0.9.0"); assertNull(updates.newer("1.0.0"))
        server.enqueue(MockResponse(code = 404)); assertNull(updates.newer("1.0.0"))
    }

    @Test fun aFileFromElsewhereIsRefused() = runBlocking {
        release("v2.0.0", url = "https://evil.example/B.apk")
        assertTrue(runCatching { updates.newer("1.0.0") }.exceptionOrNull() is IOException)
    }

    @Test fun aWrongOrCutFileIsNotKept() = runBlocking {
        val f = File(tmp.root, "new.apk")
        for (served in listOf("bad!", "ap")) {
            release("v2.0.0"); server.enqueue(MockResponse(body = served))
            assertTrue(runCatching { updates.download(updates.newer("1.0.0")!!, f) {} }.exceptionOrNull() is IOException)
        }
        assertEquals(0, tmp.root.list()!!.size)
    }
}
