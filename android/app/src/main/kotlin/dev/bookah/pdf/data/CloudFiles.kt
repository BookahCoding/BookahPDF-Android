package dev.bookah.pdf.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory

/** The server answered, but not with what was asked for. [code] is the HTTP status, or 0 when the answer made no sense. */
class CloudException(val code: Int, message: String) : Exception(message)

/** One folder on Nextcloud. [path] is "/" or "/Documents/Bills". */
data class CloudFolder(val path: String, val writable: Boolean, val folders: List<Child>) {
    data class Child(val name: String, val path: String)
}

/** The few things this app does on Nextcloud: list folders and add a new file. It never changes, replaces or deletes one. */
class CloudFiles(http: OkHttpClient, private val session: Session) {
    // a redirect is never followed: a Wi-Fi sign-in page must not look like Nextcloud
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("Authorization", session.authHeader).header("User-Agent", Http.USER_AGENT)

    /** The user id used in file addresses. It can differ from the name typed at sign-in. */
    suspend fun userId(): String = withContext(Dispatchers.IO) {
        val url = session.server.toHttpUrl().newBuilder().addPathSegments("ocs/v2.php/cloud/user").addQueryParameter("format", "json").build()
        http.newCall(request(url).header("OCS-APIRequest", "true").build()).execute().use { r ->
            if (r.code != 200) throw CloudException(r.code, "user")
            runCatching {
                Json.parseToJsonElement(r.body.string()).jsonObject["ocs"]!!.jsonObject["data"]!!.jsonObject["id"]!!.jsonPrimitive.content
            }.getOrElse { throw CloudException(0, "user") }
        }
    }

    private fun url(userId: String, path: String): HttpUrl {
        val b = session.server.toHttpUrl().newBuilder().addPathSegments("remote.php/dav/files").addPathSegment(userId)
        path.split('/').filter { it.isNotEmpty() }.forEach { require(it != "." && it != ".."); b.addPathSegment(it) }
        return b.build()
    }

    suspend fun folder(userId: String, path: String): CloudFolder = withContext(Dispatchers.IO) {
        val url = url(userId, path)
        val depth = url.pathSegments.count { it.isNotEmpty() }
        var writable = true
        val children = mutableListOf<CloudFolder.Child>()
        for (e in propfind(url, 1)) {
            if (e.all("DAV:", "collection").isEmpty()) continue
            val segments = url.resolve(e.first("DAV:", "href") ?: continue)?.pathSegments?.filter { it.isNotEmpty() } ?: continue
            if (segments.size == depth) writable = e.first(OC, "permissions")?.contains('C') ?: true
            else if (segments.size == depth + 1) children += CloudFolder.Child(segments.last(), path.trimEnd('/') + "/" + segments.last())
        }
        CloudFolder(path, writable, children.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }))
    }

    /**
     * Adds [file] to [folder] and returns the name it got. "If-None-Match: *" makes the server refuse a name that exists; then the next number is
     * tried. A file of that name with the same checksum is this very file (an earlier try whose answer was lost): it counts as saved.
     */
    suspend fun upload(userId: String, folder: String, name: String, file: File, sha256: String): String = withContext(Dispatchers.IO) {
        val checksum = "SHA256:$sha256"
        for (n in 0..200) {
            val tryName = Names.numbered(name, n)
            val url = url(userId, folder.trimEnd('/') + "/" + tryName)
            val req = request(url).header("If-None-Match", "*").header("OC-Checksum", checksum).put(file.asRequestBody(PDF)).build()
            val code = http.newCall(req).execute().use { it.code }
            when (code) {
                201, 204 -> return@withContext tryName
                412 -> if (propfind(url, 0).any { e -> e.all(OC, "checksum").any { checksum in it.textContent.split(' ') } }) return@withContext tryName
                else -> throw CloudException(code, "upload")
            }
        }
        throw CloudException(412, "no free name")
    }

    private fun propfind(url: HttpUrl, depth: Int): List<Element> {
        val req = request(url).header("Depth", "$depth").method("PROPFIND", QUERY.toRequestBody("application/xml; charset=utf-8".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            if (r.code != 207) throw CloudException(r.code, "list")
            val text = r.body.string()
            if ("<!DOCTYPE" in text) throw CloudException(0, "list")          // a DAV answer never has one; it could name outside files
            val doc = try {
                DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(text.byteInputStream())
            } catch (e: org.xml.sax.SAXException) { throw CloudException(0, "list") }
            return doc.documentElement.all("DAV:", "response")
        }
    }

    private fun Element.all(ns: String, name: String): List<Element> = getElementsByTagNameNS(ns, name).let { l -> List(l.length) { l.item(it) as Element } }
    private fun Element.first(ns: String, name: String): String? = all(ns, name).firstOrNull()?.textContent?.trim()

    companion object {
        private val PDF = "application/pdf".toMediaType()
        private const val OC = "http://owncloud.org/ns"
        private const val QUERY = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:" xmlns:oc="$OC"><d:prop><d:resourcetype/><oc:permissions/><oc:checksums/></d:prop></d:propfind>"""
    }
}
