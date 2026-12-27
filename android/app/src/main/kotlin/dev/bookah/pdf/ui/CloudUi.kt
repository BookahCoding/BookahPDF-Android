package dev.bookah.pdf.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bookah.pdf.Account
import dev.bookah.pdf.R
import dev.bookah.pdf.app
import dev.bookah.pdf.data.CloudException
import dev.bookah.pdf.data.CloudFiles
import dev.bookah.pdf.data.CloudFolder
import dev.bookah.pdf.data.Session
import java.io.IOException

@Composable
private fun FullScreen(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // a dialog has its own window: without this the clock is white on white
        val view = LocalView.current; val dark = isSystemInDarkTheme()
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BarButton(R.drawable.ic_close, R.string.close, onClick = onDismiss)
                    Text(title, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleLarge)
                }
                content()
            }
        }
    }
}

@Composable
fun SignInDialog(onDismiss: () -> Unit) {
    val account = LocalContext.current.app.account
    val state by account.signIn.collectAsStateWithLifecycle()
    var server by rememberSaveable { mutableStateOf("") }
    val close = { account.cancel(); onDismiss() }
    FullScreen(stringResource(R.string.sign_in_title), close) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.sign_in_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                server, { server = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = !state.busy, label = { Text(stringResource(R.string.field_server)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { account.start(server) }),
            )
            state.problem?.let {
                Text(
                    stringResource(when (it) {
                        Account.Problem.Address -> R.string.sign_in_bad_address
                        Account.Problem.Unreachable -> R.string.sign_in_unreachable
                        Account.Problem.NotNextcloud -> R.string.sign_in_not_cloud
                        Account.Problem.Timeout -> R.string.sign_in_timeout
                    }), color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.busy) {
                Text(stringResource(R.string.sign_in_waiting))
                OutlinedButton({ account.cancel() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
            } else Button({ account.start(server) }, Modifier.fillMaxWidth(), enabled = server.isNotBlank()) { Text(stringResource(R.string.sign_in_browser)) }
        }
    }
}

@Composable
fun FolderDialog(session: Session, start: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val cloud = remember(session) { CloudFiles(app.http, session) }
    var path by rememberSaveable { mutableStateOf(start) }
    var turn by remember { mutableIntStateOf(0) }
    var userId by remember { mutableStateOf<String?>(null) }
    var folder by remember { mutableStateOf<CloudFolder?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }          // HTTP code; -1 = not reachable
    LaunchedEffect(path, turn) {
        folder = null; error = null
        try {
            val id = userId ?: cloud.userId().also { userId = it }
            folder = cloud.folder(id, path)
        } catch (e: CloudException) {
            if (e.code == 404 && path != "/") path = "/" else error = e.code       // the folder used last time is gone
        } catch (e: IOException) { error = -1 }
    }
    val up = { path = path.substringBeforeLast('/').ifEmpty { "/" } }
    FullScreen(stringResource(R.string.folder_title), onDismiss) {
        BackHandler(enabled = path != "/") { up() }
        Text(if (path == "/") stringResource(R.string.cloud_root) else path.trimStart('/'), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.StartEllipsis)
        val f = folder
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (path != "/") item { Place(R.drawable.ic_back, stringResource(R.string.folder_up), up) }
            if (f != null) {
                items(f.folders, key = { it.path }) { c -> Place(R.drawable.ic_folder, c.name) { path = c.path } }
                if (f.folders.isEmpty()) item { Text(stringResource(R.string.folder_empty), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else if (error == null) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            else item {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        when (error) { -1 -> stringResource(R.string.folder_unreachable); 401 -> stringResource(R.string.cloud_fail_401); else -> stringResource(R.string.folder_error, error ?: 0) },
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton({ turn++ }) { Text(stringResource(R.string.retry)) }
                }
            }
        }
        if (f?.writable == false) Text(stringResource(R.string.folder_readonly), Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button({ onPick(path) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), enabled = f?.writable == true) { Text(stringResource(R.string.folder_here)) }
    }
}
