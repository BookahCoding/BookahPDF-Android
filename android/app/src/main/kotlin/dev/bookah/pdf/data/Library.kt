package dev.bookah.pdf.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** One opened PDF. [id] is the SHA-256 of its content, so the same file opened again is the same entry and keeps its page. */
@Serializable
data class Doc(val id: String, val name: String, val size: Long, val openedAt: Long, val page: Int = 0)

class NotAPdfException : IOException("not a PDF")

/** Writes a whole file or nothing: a crash half-way leaves the old one. */
internal fun writeWhole(file: File, text: String) {
    val tmp = File(file.path + ".tmp")
    tmp.writeText(text)
    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/** The private copies of opened PDFs and the recent list. All calls that change something touch the disk: not for the main thread. */
class Library(private val dir: File, private val keepCount: Int = 40, private val keepBytes: Long = 500_000_000, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val index = File(dir, "recent.json")
    private val state = MutableStateFlow(emptyList<Doc>())

    /** Newest first. */
    val docs: StateFlow<List<Doc>> = state

    init {
        dir.mkdirs()
        val known = runCatching { json.decodeFromString<List<Doc>>(index.readText()) }.getOrDefault(emptyList())
        state.value = known.filter { file(it.id).exists() }
    }

    fun file(id: String) = File(dir, "$id.pdf")
    fun find(id: String): Doc? = state.value.firstOrNull { it.id == id }

    /** Copies [input] in and puts it on top of the list. [keep] are ids the clean-up must not remove (waiting uploads). */
    fun add(input: InputStream, rawName: String?, keep: Set<String> = emptySet()): Doc {
        val tmp = File(dir, "new-${UUID.randomUUID()}.part")
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var size = 0L
            val head = ByteArray(1024); var headSize = 0
            tmp.outputStream().use { out ->
                val buf = ByteArray(128 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (headSize < head.size) { val k = minOf(n, head.size - headSize); System.arraycopy(buf, 0, head, headSize, k); headSize += k }
                    sha.update(buf, 0, n); out.write(buf, 0, n); size += n
                }
            }
            // the marker may come after a little junk, as in other readers
            if ("%PDF-" !in String(head, 0, headSize, Charsets.ISO_8859_1)) throw NotAPdfException()
            val id = sha.digest().joinToString("") { "%02x".format(it) }
            synchronized(this) {
                Files.move(tmp.toPath(), file(id).toPath(), StandardCopyOption.REPLACE_EXISTING)
                val doc = Doc(id, Names.safe(rawName), size, now(), find(id)?.page ?: 0)
                store(listOf(doc) + state.value.filter { it.id != id })
                cleanUp(keep + id)
                return doc
            }
        } finally {
            tmp.delete()
        }
    }

    @Synchronized fun touch(id: String) {
        val d = find(id) ?: return
        store(listOf(d.copy(openedAt = now())) + state.value.filter { it.id != id })
    }

    @Synchronized fun setPage(id: String, page: Int) {
        if (find(id)?.page != page) store(state.value.map { if (it.id == id) it.copy(page = page) else it })
    }

    @Synchronized fun remove(id: String) { store(state.value.filter { it.id != id }); file(id).delete() }

    /** Drops the oldest copies past the limits. The newest five always stay: one of them may be on screen. */
    private fun cleanUp(keep: Set<String>) {
        var bytes = 0L
        val stay = state.value.filterIndexed { i, d -> bytes += d.size; i < 5 || d.id in keep || (i < keepCount && bytes <= keepBytes) }
        if (stay.size != state.value.size) store(stay)
        val ids = stay.mapTo(HashSet()) { "${it.id}.pdf" }
        // half-made copies of a killed app too, but not one that is being written right now
        dir.listFiles()?.forEach { f -> if ((f.name.endsWith(".pdf") && f.name !in ids) || (f.name.endsWith(".part") && now() - f.lastModified() > 3_600_000)) f.delete() }
    }

    private fun store(list: List<Doc>) { writeWhole(index, json.encodeToString(list)); state.value = list }
}
