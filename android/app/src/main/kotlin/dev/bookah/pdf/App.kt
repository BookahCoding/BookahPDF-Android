package dev.bookah.pdf

import android.app.Application
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.bookah.pdf.data.*
import dev.bookah.pdf.design.Appearance
import dev.bookah.pdf.design.ThemeCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

private val Context.prefs by preferencesDataStore("prefs")

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http by lazy { Http.newClient() }
    val library by lazy { Library(File(filesDir, "docs")) }
    val uploads by lazy { Uploads(File(filesDir, "uploads.json")) }
    val account by lazy { Account(this) }
    val crashFile by lazy { CrashLog.file(filesDir) }

    override fun onCreate() {
        super.onCreate()
        // the PDF viewer draws in a separate process that also runs this: nothing there may touch the app's files
        if (getProcessName() == packageName) CrashLog.install(crashFile)
    }

    private val themeKey = stringPreferencesKey("theme"); private val lookKey = stringPreferencesKey("look"); private val folderKey = stringPreferencesKey("cloudFolder")
    val themeId: Flow<String> by lazy { prefs.data.map { it[themeKey] ?: ThemeCatalog.DEFAULT_ID } }
    val look: Flow<Appearance> by lazy { prefs.data.map { p -> Appearance.entries.firstOrNull { it.name == p[lookKey] } ?: Appearance.System } }
    /** The Nextcloud folder used last, or null. */
    val cloudFolder: Flow<String?> by lazy { prefs.data.map { it[folderKey] } }

    fun setTheme(id: String) { scope.launch { prefs.edit { it[themeKey] = id } } }
    fun setLook(a: Appearance) {
        scope.launch { prefs.edit { it[lookKey] = a.name } }
        // the system remembers it for this app, so the very first frame already has the right colours
        getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (a) { Appearance.Light -> UiModeManager.MODE_NIGHT_NO; Appearance.Dark -> UiModeManager.MODE_NIGHT_YES; Appearance.System -> UiModeManager.MODE_NIGHT_AUTO },
        )
    }
    suspend fun setCloudFolder(path: String?) { prefs.edit { if (path == null) it.remove(folderKey) else it[folderKey] = path } }

    /** Puts [doc] in the queue for [folder]; the worker starts at once when there is a connection. */
    suspend fun saveToCloud(doc: Doc, folder: String): Upload? {
        val s = account.current() ?: return null
        setCloudFolder(folder)
        val u = uploads.add(doc, folder, s)
        UploadWorker.start(this, listOf(u))
        return u
    }

    /** Opened or came back to the app: whatever still waits is tried now, not at the end of a long pause. */
    fun tryWaiting() { scope.launch(Dispatchers.IO) { UploadWorker.start(this@App, uploads.waiting) } }
}

val Context.app: App get() = applicationContext as App

/** The Nextcloud account and the sign-in in the browser. It lives in the app, so leaving for the browser does not end it. */
class Account(private val app: App) {
    enum class Problem { Address, Unreachable, NotNextcloud, Timeout }
    data class SignIn(val busy: Boolean = false, val problem: Problem? = null)

    private val store = VaultSessionStore(KeystoreVault(app))
    private val session = MutableStateFlow<Session?>(null)
    private val loading = app.scope.launch(Dispatchers.IO) { session.value = store.load() }
    private var job: Job? = null
    private val signInState = MutableStateFlow(SignIn())
    val signIn: StateFlow<SignIn> = signInState
    val state: StateFlow<Session?> = session

    suspend fun current(): Session? { loading.join(); return session.value }

    fun start(typed: String) {
        val server = normalizeServerAddress(typed) ?: run { signInState.value = SignIn(problem = Problem.Address); return }
        job?.cancel()
        signInState.value = SignIn(busy = true)
        job = app.scope.launch {
            signInState.value = try {
                val flow = LoginFlow(app.http)
                val started = flow.start(server)
                app.startActivity(Intent(Intent.ACTION_VIEW, started.page.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val s = flow.await(started)
                if (s == null) SignIn(problem = Problem.Timeout)
                else {
                    store.save(s)
                    if (session.value?.let(Uploads::account) != Uploads.account(s)) app.setCloudFolder(null)
                    session.value = s
                    app.uploads.retry { it.code == 401 && it.account == Uploads.account(s) }
                    app.tryWaiting()
                    SignIn()
                }
            } catch (e: CloudException) { SignIn(problem = Problem.NotNextcloud) }
            catch (e: ActivityNotFoundException) { SignIn(problem = Problem.NotNextcloud) }
            catch (e: IOException) { SignIn(problem = Problem.Unreachable) }
        }
    }

    fun cancel() { job?.cancel(); signInState.value = SignIn() }
    fun signOut() { session.value = null; app.scope.launch(Dispatchers.IO) { store.clear(); app.tryWaiting() } }
}
