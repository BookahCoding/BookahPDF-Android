package dev.bookah.pdf.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

@Serializable enum class UploadState { Waiting, Saved, Failed }

/** One "save to Nextcloud". [code] says why it failed (HTTP status; [Uploads.NO_FILE], [Uploads.OTHER_ACCOUNT]). [account] is where it was meant to go. */
@Serializable
data class Upload(
    val id: String, val docId: String, val name: String, val folder: String, val account: String,
    val state: UploadState = UploadState.Waiting, val savedName: String? = null, val code: Int = 0,
)

/** The saves to Nextcloud, kept on disk so that a closed app or a lost connection forgets none. */
class Uploads(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(runCatching { json.decodeFromString<List<Upload>>(file.readText()) }.getOrDefault(emptyList()))

    /** Newest first. */
    val all: StateFlow<List<Upload>> = state
    val waiting: List<Upload> get() = state.value.filter { it.state == UploadState.Waiting }
    val waitingDocs: Set<String> get() = waiting.mapTo(HashSet()) { it.docId }

    @Synchronized fun add(doc: Doc, folder: String, session: Session): Upload {
        val u = Upload(UUID.randomUUID().toString(), doc.id, doc.name, folder, account(session))
        store(listOf(u) + state.value.filterIndexed { i, x -> i < 200 || x.state == UploadState.Waiting })
        return u
    }

    @Synchronized fun change(id: String, edit: (Upload) -> Upload) = store(state.value.map { if (it.id == id) edit(it) else it })
    @Synchronized fun forgetDoc(docId: String) = store(state.value.filter { it.docId != docId })

    /** Failed saves that another try can help (after signing in again, or when asked for). */
    @Synchronized fun retry(match: (Upload) -> Boolean) =
        store(state.value.map { if (it.state == UploadState.Failed && it.code != NO_FILE && match(it)) it.copy(state = UploadState.Waiting, code = 0) else it })

    private fun store(list: List<Upload>) { file.parentFile?.mkdirs(); writeWhole(file, json.encodeToString(list)); state.value = list }

    /** Tries one save once. True = finished (saved, or failed for good); false = try again later. */
    suspend fun run(id: String, session: Session?, source: (String) -> File, cloud: (Session) -> CloudFiles): Boolean {
        val u = state.value.firstOrNull { it.id == id && it.state == UploadState.Waiting } ?: return true
        fun fail(code: Int): Boolean { change(id) { it.copy(state = UploadState.Failed, code = code) }; return true }
        if (session == null) return fail(401)
        if (account(session) != u.account) return fail(OTHER_ACCOUNT)
        val f = source(u.docId)
        if (!f.exists()) return fail(NO_FILE)
        return try {
            val c = cloud(session)
            val name = c.upload(c.userId(), u.folder, u.name, f, u.docId)
            change(id) { it.copy(state = UploadState.Saved, savedName = name) }
            true
        } catch (e: CloudException) {
            if (isTemporary(e.code)) false else fail(e.code)
        } catch (e: IOException) {
            false                                    // not reachable now (no connection, Nextcloud asleep, VPN off)
        }
    }

    companion object {
        const val NO_FILE = -1
        const val OTHER_ACCOUNT = -2
        fun account(s: Session) = "${s.user}@${s.server}"

        /** Answers that say "not now": a redirect or a plain 200 is a Wi-Fi sign-in page, 423 a locked file, 5xx a server in trouble (507 = full). */
        fun isTemporary(code: Int) = code == 0 || code in 200..399 || code == 408 || code == 423 || code == 429 || (code >= 500 && code != 507)
    }
}
