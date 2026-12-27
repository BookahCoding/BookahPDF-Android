package dev.bookah.pdf.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bookah.pdf.BuildConfig
import dev.bookah.pdf.CrashLog
import dev.bookah.pdf.R
import dev.bookah.pdf.app
import dev.bookah.pdf.data.NewVersion
import dev.bookah.pdf.data.Updates
import dev.bookah.pdf.design.Appearance
import dev.bookah.pdf.design.ThemeCatalog
import dev.bookah.pdf.install
import dev.bookah.pdf.isOurUpdate
import dev.bookah.pdf.updateFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@Composable
private fun Group(title: Int) =
    Text(stringResource(title), Modifier.padding(top = 20.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.app
    val session by app.account.state.collectAsStateWithLifecycle()
    val look by app.look.collectAsStateWithLifecycle(Appearance.System)
    val themeId by app.themeId.collectAsStateWithLifecycle(ThemeCatalog.DEFAULT_ID)
    val uploads by app.uploads.all.collectAsStateWithLifecycle()
    var signingIn by rememberSaveable { mutableStateOf(false) }
    if (signingIn) { if (session == null) SignInDialog { signingIn = false } else signingIn = false }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BarButton(R.drawable.ic_back, R.string.back, onClick = onBack)
                Text(stringResource(R.string.settings), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleLarge)
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Nextcloud", Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                val s = session
                if (s != null) {
                    Text(stringResource(R.string.settings_signed_in, s.user)); Small(s.server)
                    if (uploads.any { it.state == dev.bookah.pdf.data.UploadState.Waiting }) Small(stringResource(R.string.sign_out_note))
                    OutlinedButton({ app.account.signOut() }) { Text(stringResource(R.string.sign_out)) }
                } else {
                    Small(stringResource(R.string.settings_signed_out))
                    OutlinedButton({ signingIn = true }) { Text(stringResource(R.string.sign_in_title)) }
                }

                Group(R.string.settings_look)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Appearance.System to R.string.appearance_system, Appearance.Light to R.string.appearance_light, Appearance.Dark to R.string.appearance_dark).forEach { (a, label) ->
                        FilterChip(look == a, { app.setLook(a) }, { Text(stringResource(label)) })
                    }
                }
                val dark = isSystemInDarkTheme()
                ThemeCatalog.all.forEach { f ->
                    val c = if (dark) f.dark else f.light
                    val on = f.id == themeId
                    Row(
                        Modifier.fillMaxWidth().selectable(on) { app.setTheme(f.id) }
                            .border(BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(12.dp))
                            .background(c.bg, RoundedCornerShape(12.dp)).heightIn(min = 48.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(Modifier.size(20.dp).background(c.accent, CircleShape)); Box(Modifier.size(20.dp).background(c.secondary, CircleShape))
                        Text(f.name, Modifier.padding(start = 8.dp), color = c.text)
                    }
                }

                Group(R.string.settings_about)
                Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME))
                if (BuildConfig.RELEASES_REPO.isNotEmpty()) UpdateSection()
                Small("MIT · github.com/BookahCoding/BookahPDF-Android")
                var crash by remember { mutableStateOf("") }
                LaunchedEffect(Unit) { crash = withContext(Dispatchers.IO) { CrashLog.read(app.crashFile) } }
                if (crash.isNotBlank()) {
                    Text(stringResource(R.string.crash_title), Modifier.padding(top = 8.dp)); Small(crash.take(2000))
                    TextButton({ CrashLog.clear(app.crashFile); crash = "" }) { Text(stringResource(R.string.crash_clear)) }
                }
            }
        }
    }
}

private sealed interface Step {
    data object Start : Step; data object Checking : Step; data object Latest : Step; data object Failed : Step; data object Wrong : Step
    data class Found(val v: NewVersion) : Step; data class Loading(val v: NewVersion, val part: Float) : Step; data class Ready(val v: NewVersion) : Step
}

@Composable
private fun UpdateSection() {
    val context = LocalContext.current; val app = context.app
    val updates = remember { Updates(app.http, BuildConfig.RELEASES_REPO) }
    var step by remember { mutableStateOf<Step>(Step.Start) }
    val scope = rememberCoroutineScope()
    fun check() { step = Step.Checking; scope.launch { step = try { updates.newer(BuildConfig.VERSION_NAME)?.let { Step.Found(it) } ?: Step.Latest } catch (e: IOException) { Step.Failed } } }
    fun load(v: NewVersion) {
        step = Step.Loading(v, 0f)
        scope.launch {
            val f = updateFile(context, v.version)
            step = try {
                withContext(Dispatchers.IO) { f.parentFile?.listFiles()?.forEach { it.delete() } }       // an older download
                updates.download(v, f) { p -> scope.launch { if (step is Step.Loading) step = Step.Loading(v, p) } }
                if (withContext(Dispatchers.IO) { isOurUpdate(context, f) }) { install(context, f); Step.Ready(v) } else { f.delete(); Step.Wrong }
            } catch (e: IOException) { Step.Failed }
        }
    }
    Small(stringResource(R.string.updates_note))
    when (val s = step) {
        Step.Checking -> OutlinedButton({}, enabled = false) { Text(stringResource(R.string.updates_checking)) }
        is Step.Found -> Button({ load(s.v) }) { Text(stringResource(R.string.updates_get, s.v.version)) }
        is Step.Loading -> { LinearProgressIndicator({ s.part }, Modifier.fillMaxWidth()); Text(stringResource(R.string.updates_loading, (s.part * 100).toInt())) }
        is Step.Ready -> { Button({ install(context, updateFile(context, s.v.version)) }) { Text(stringResource(R.string.updates_install, s.v.version)) }; Small(stringResource(R.string.updates_allow)) }
        else -> {
            OutlinedButton(::check) { Text(stringResource(R.string.updates_check)) }
            when (s) {
                Step.Latest -> Text(stringResource(R.string.updates_latest))
                Step.Failed -> Text(stringResource(R.string.updates_failed), color = MaterialTheme.colorScheme.error)
                Step.Wrong -> Text(stringResource(R.string.updates_wrong), color = MaterialTheme.colorScheme.error)
                else -> {}
            }
        }
    }
}
