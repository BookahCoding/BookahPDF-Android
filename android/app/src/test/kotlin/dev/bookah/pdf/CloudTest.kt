package dev.bookah.pdf

import dev.bookah.pdf.data.*
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A small Nextcloud in memory: knows folders, refuses an existing name when asked to, and can lose an answer. */
class FakeCloud : Dispatcher() {
    val files = sortedMapOf<String, Pair<String, String?>>()          // decoded path -> content, checksum
    var answer: Int? = null                                          // answer every upload with this instead
    var loseAnswer = false
    var perms = "RGDNVCK"
    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = "/" + request.url.pathSegments.joinToString("/")
        if (request.headers["Authorization"] == null) return MockResponse(code = 401)
        return when (request.method) {
            "GET" -> MockResponse(body = """{"ocs":{"data":{"id":"real id"}}}""")
            "PUT" -> {
                answer?.let { return MockResponse.Builder().code(it).apply { if (it == 302) addHeader("Location", "/login") }.build() }
                if (path in files) return if (request.headers["If-None-Match"] == "*") MockResponse(code = 412) else { files[path] = "OVERWRITTEN" to null; MockResponse(code = 204) }
                files[path] = request.body!!.utf8() to request.headers["OC-Checksum"]
                if (loseAnswer) { loseAnswer = false; MockResponse(code = 503) } else MockResponse(code = 201)
            }
            else -> {
                val f = files[path]
                val self = request.url.encodedPath.replace("&", "&amp;")
                val body = if (f != null) """<d:response><d:href>$self</d:href><d:propstat><d:prop><d:resourcetype/><oc:checksums><oc:checksum>${f.second.orEmpty()}</oc:checksum></oc:checksums></d:prop></d:propstat></d:response>"""
                else folder(self.trimEnd('/') + "/", perms) + folder(self.trimEnd('/') + "/%CE%9B%CE%BF%CE%B3%20a%26b/", "RGDNVCK") + folder(self.trimEnd('/') + "/archive/", "R") +
                    """<d:response><d:href>${self.trimEnd('/')}/x.pdf</d:href><d:propstat><d:prop><d:resourcetype/></d:prop></d:propstat></d:response>"""
                MockResponse(code = 207, body = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns">$body</d:multistatus>""")
            }
        }
    }
    private fun folder(href: String, p: String) = """<d:response><d:href>$href</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><oc:permissions>$p</oc:permissions></d:prop></d:propstat></d:response>"""
}

class CloudTest {
    @get:Rule val tmp = TemporaryFolder()
    private val fake = FakeCloud()
    private val server = MockWebServer().apply { dispatcher = fake; start() }
    private val session = Session(server.url("/cloud").toString(), "login@example.org", "made-up")
    private val cloud = CloudFiles(OkHttpClient(), session)
    private val lib by lazy { Library(File(tmp.root, "docs")) }
    private val uploads by lazy { Uploads(File(tmp.root, "up/uploads.json")) }
    private val dir = "/cloud/remote.php/dav/files/real id"
    @After fun stop() = server.close()

    private fun doc(text: String = "one", name: String = "Λογαριασμός 5.pdf") = lib.add("%PDF-$text".byteInputStream(), name)
    private fun run(u: Upload, s: Session? = session) = runBlocking { uploads.run(u.id, s, lib::file) { CloudFiles(OkHttpClient(), it) } }
    private fun now(u: Upload) = Uploads(File(tmp.root, "up/uploads.json")).all.value.first { it.id == u.id }        // read back from disk

    @Test fun foldersWithGreekNames() = runBlocking {
        val f = cloud.folder(cloud.userId(), "/")
        assertEquals(listOf("archive", "Λογ a&b"), f.folders.map { it.name })
        assertEquals("/Λογ a&b", f.folders[1].path); assertTrue(f.writable)
        assertEquals("/Λογ a&b/archive", cloud.folder("real id", "/Λογ a&b").folders[0].path)
        fake.perms = "RG"; assertFalse(cloud.folder("real id", "/archive").writable)
    }

    @Test fun savedUnderTheRealUserIdWithItsGreekName() {
        val u = uploads.add(doc(), "/Λογ a&b", session)
        assertEquals(UploadState.Waiting, now(u).state)
        assertTrue(run(u))
        assertEquals("%PDF-one", fake.files["$dir/Λογ a&b/Λογαριασμός 5.pdf"]!!.first)
        assertEquals(UploadState.Saved, now(u).state); assertEquals("Λογαριασμός 5.pdf", now(u).savedName)
    }

    @Test fun anExistingFileIsNeverReplaced() {
        fake.files["$dir/a.pdf"] = "theirs" to null; fake.files["$dir/a (1).pdf"] = "theirs too" to "SHA1:abc"
        val u = uploads.add(doc(name = "a.pdf"), "/", session)
        assertTrue(run(u))
        assertEquals("a (2).pdf", now(u).savedName)
        assertEquals("theirs", fake.files["$dir/a.pdf"]!!.first); assertEquals("theirs too", fake.files["$dir/a (1).pdf"]!!.first)
    }

    @Test fun aLostAnswerDoesNotMakeASecondCopy() {
        fake.loseAnswer = true
        val u = uploads.add(doc(name = "a.pdf"), "/", session)
        assertFalse(run(u)); assertEquals(UploadState.Waiting, now(u).state)
        assertTrue(run(u)); assertEquals("a.pdf", now(u).savedName); assertEquals(1, fake.files.size)
    }

    @Test fun onlyARealConfirmationIsSaved() {
        for (code in listOf(200, 302, 423, 429, 500, 503)) {
            fake.answer = code
            val u = uploads.add(doc(), "/", session)
            assertFalse("$code", run(u)); assertEquals("$code", UploadState.Waiting, now(u).state)
        }
        for (code in listOf(401, 403, 404, 409, 413, 507)) {
            fake.answer = code
            val u = uploads.add(doc(), "/", session)
            assertTrue("$code", run(u)); assertEquals(UploadState.Failed to code, now(u).let { it.state to it.code })
        }
    }

    @Test fun offlineWaitsAndIsSentLater() {
        val u = uploads.add(doc(), "/", session)
        val s = server.port; server.close()
        assertFalse(run(u)); assertEquals(UploadState.Waiting, now(u).state)
        val again = MockWebServer().apply { dispatcher = fake; start(s) }
        assertTrue(run(u)); assertEquals(UploadState.Saved, now(u).state); again.close()
    }

    @Test fun signedOutOrSomeoneElseNeverSends() {
        val a = uploads.add(doc(), "/", session)
        assertTrue(run(a, null)); assertEquals(401, now(a).code)
        val b = uploads.add(doc(), "/", session)
        assertTrue(run(b, session.copy(user = "other"))); assertEquals(Uploads.OTHER_ACCOUNT, now(b).code)
        assertTrue(fake.files.isEmpty())
        uploads.retry { it.id == a.id }
        assertTrue(run(a)); assertEquals(UploadState.Saved, now(a).state); assertEquals(UploadState.Failed, now(b).state)
    }

    @Test fun anAnswerThatIsNotNextcloudIsSaid() = runBlocking {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse(code = 207, body = "<html><p>hi") }
        assertEquals(0, (runCatching { cloud.folder("x", "/") }.exceptionOrNull() as CloudException).code)
        assertEquals(207, (runCatching { cloud.userId() }.exceptionOrNull() as CloudException).code)
    }
}
