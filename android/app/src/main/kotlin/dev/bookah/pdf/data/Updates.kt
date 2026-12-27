package dev.bookah.pdf.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A newer version on GitHub. [sha256] is GitHub's own checksum of the file, when it gives one. */
data class NewVersion(val version: String, val apkUrl: String, val size: Long, val sha256: String?)

/** "1.2.3" or "v1.2.3" as one number that grows with the version, or null for anything else. */
fun versionNumber(text: String): Int? {
    val m = Regex("v?(\\d{1,3})\\.(\\d{1,2})\\.(\\d{1,2})").matchEntire(text.trim()) ?: return null
    return m.groupValues.drop(1).fold(0) { n, part -> n * 100 + part.toInt() }
}

/** Asks GitHub for the newest finished release of [repo] and downloads its APK. Sends nothing about the user. Only runs when the user asks. */
class Updates(private val http: OkHttpClient, private val repo: String, private val api: String = "https://api.github.com", private val site: String = "https://github.com") {
    @Serializable private data class Asset(val name: String = "", val browser_download_url: String = "", val size: Long = 0, val digest: String? = null)
    @Serializable private data class Release(val tag_name: String = "", val assets: List<Asset> = emptyList())
    private val json = Json { ignoreUnknownKeys = true }

    /** Null when [current] is the newest. IOException: GitHub was not reached or its answer cannot be used. */
    suspend fun newer(current: String): NewVersion? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("$api/repos/$repo/releases/latest").header("User-Agent", Http.USER_AGENT).header("Accept", "application/vnd.github+json").build()
        val release = http.newCall(req).execute().use { r ->
            if (r.code == 404) return@withContext null              // nothing published yet
            if (!r.isSuccessful) throw IOException("GitHub answered ${r.code}")
            try { json.decodeFromString<Release>(r.body.string()) } catch (e: IllegalArgumentException) { throw IOException("unreadable answer") }
        }
        val found = versionNumber(release.tag_name) ?: throw IOException("unreadable version")
        if (found <= (versionNumber(current) ?: 0)) return@withContext null
        // only a file of this repository's own releases is ever downloaded
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk") && it.browser_download_url.startsWith("$site/$repo/releases/download/") } ?: throw IOException("no APK")
        NewVersion(release.tag_name.removePrefix("v"), apk.browser_download_url, apk.size, apk.digest?.removePrefix("sha256:")?.takeIf { it.length == 64 })
    }

    /** Downloads into [target], which appears only when the size and checksum are right. */
    suspend fun download(v: NewVersion, target: File, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val part = File(target.path + ".part")
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var done = 0L
            http.newCall(Request.Builder().url(v.apkUrl).header("User-Agent", Http.USER_AGENT).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("GitHub answered ${r.code}")
                target.parentFile?.mkdirs()
                part.outputStream().use { out ->
                    val input = r.body.byteStream(); val buf = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); sha.update(buf, 0, n); done += n
                        if (v.size > 0) progress((done.toFloat() / v.size).coerceAtMost(1f))
                    }
                }
            }
            if (done != v.size) throw IOException("incomplete download")
            if (v.sha256 != null && sha.digest().joinToString("") { "%02x".format(it) } != v.sha256) throw IOException("wrong checksum")
            target.delete()
            if (!part.renameTo(target)) throw IOException("could not keep the download")
        } finally { part.delete() }
    }
}
