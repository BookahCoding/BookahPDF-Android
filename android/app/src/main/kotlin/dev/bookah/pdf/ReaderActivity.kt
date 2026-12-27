package dev.bookah.pdf

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.commitNow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.pdf.SandboxedPdfLoader
import dev.bookah.pdf.data.Doc
import dev.bookah.pdf.data.NotAPdfException
import dev.bookah.pdf.ui.BookahTheme
import dev.bookah.pdf.ui.ReaderBar
import dev.bookah.pdf.ui.ReaderProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

enum class Problem { NotPdf, Damaged, Unreadable }

class ReaderModel(private val application: android.app.Application, private val saved: SavedStateHandle) : AndroidViewModel(application) {
    val doc = MutableStateFlow<Doc?>(null)
    val problem = MutableStateFlow<Problem?>(null)
    /** What the last save did, shown under the bar: a finished text, or the id of an upload to follow. */
    val note = MutableStateFlow<Note?>(null)
    sealed interface Note { data class Text(val text: String) : Note; data class Sending(val uploadId: String) : Note }

    private var started = false

    fun open(uri: Uri?, id: String?) {
        if (started) return
        started = true
        viewModelScope.launch {
            val app = application.app
            try {
                doc.value = withContext(Dispatchers.IO) {
                    val known = (saved.get<String>("doc") ?: id)?.let(app.library::find)
                    if (known != null) { app.library.touch(known.id); known }
                    else app.library.add(read(uri ?: throw FileNotFoundException()), nameOf(uri), app.uploads.waitingDocs)
                }
                saved["doc"] = doc.value!!.id
            } catch (e: NotAPdfException) { problem.value = Problem.NotPdf }
            // whatever the other app's provider throws (no access, gone, its own bugs) means the same here
            catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; problem.value = Problem.Unreadable }
        }
    }

    private fun read(uri: Uri) = when {
        // another app must not make this one open its own private files
        uri.scheme == ContentResolver.SCHEME_FILE && File(uri.path.orEmpty()).canonicalPath.startsWith(File(application.applicationInfo.dataDir).canonicalPath) -> throw FileNotFoundException()
        else -> application.contentResolver.openInputStream(uri) ?: throw FileNotFoundException()
    }

    private fun nameOf(uri: Uri): String? = runCatching {
        application.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
}

/** Shows one PDF. Opened by other apps (VIEW, SEND) and by the recent list ([EXTRA_DOC]). */
class ReaderActivity : FragmentActivity(), ReaderFragment.Host {
    private val model: ReaderModel by viewModels()
    private var sandbox: AutoCloseable? = null
    private var since = 0L
    private lateinit var bar: ComposeView
    private lateinit var pages: FragmentContainerView
    private lateinit var trouble: ComposeView

    override val startPage: Int get() = model.doc.value?.page ?: 0
    private val fragment get() = supportFragmentManager.findFragmentById(PAGES) as? ReaderFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        // counted from the start of the process when this is what started it: that is the wait a person feels
        since = if (coldStart) Process.getStartElapsedRealtime() else SystemClock.elapsedRealtime()
        coldStart = false
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sandbox = runCatching { SandboxedPdfLoader.startInitialization(applicationContext) }.getOrNull()     // the drawing process starts while the file is copied
        val fresh = savedInstanceState == null
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        val uri = if (intent.action == Intent.ACTION_SEND) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) else intent.data
        model.open(uri, intent.getStringExtra(EXTRA_DOC))

        bar = ComposeView(this); trouble = ComposeView(this).apply { isVisible = false }
        pages = FragmentContainerView(this).apply { id = PAGES }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(pages, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(trouble, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            ViewCompat.setOnApplyWindowInsetsListener(this) { v, all ->
                val i = all.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                WindowInsetsCompat.CONSUMED
            }
        })
        bar.setContent { BookahTheme { ReaderBar(model, onBack = { finish() }, onFind = { fragment?.isTextSearchActive = true }, onShare = ::share) } }
        trouble.setContent { BookahTheme { ReaderProblem(model) } }

        lifecycleScope.launch { model.doc.collect { if (it != null && fragment == null) show(it) } }
        lifecycleScope.launch { model.problem.collect { if (it != null) { onImmersive(false); pages.isVisible = false; trouble.isVisible = true } } }
        if (fresh && !fromRecents) app.tryWaiting()
    }

    private fun show(doc: Doc) {
        if (supportFragmentManager.isStateSaved) return            // comes back through onStart
        val f = ReaderFragment()
        supportFragmentManager.commitNow { replace(PAGES, f) }
        f.documentUri = Uri.fromFile(app.library.file(doc.id))
    }

    override fun onStart() { super.onStart(); model.doc.value?.let { if (fragment == null) show(it) } }

    override fun onPause() {
        super.onPause()
        val id = model.doc.value?.id; val page = fragment?.page
        if (id != null && page != null) app.scope.launch(Dispatchers.IO) { app.library.setPage(id, page) }
    }

    override fun onDestroy() { sandbox?.close(); super.onDestroy() }

    override fun onImmersive(on: Boolean) {
        bar.isVisible = !on
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onCannotShow(error: Throwable) { CrashLog.record(app.crashFile, error); model.problem.value = Problem.Damaged }
    override fun onFirstPage() { Log.i("BookahPDF", "first page after ${SystemClock.elapsedRealtime() - since} ms") }

    private fun share() {
        val doc = model.doc.value ?: return
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, shareUri(app, doc)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
    }

    companion object {
        const val EXTRA_DOC = "doc"
        private val PAGES = View.generateViewId()
        private var coldStart = true
    }
}
