package dev.bookah.pdf.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bookah.pdf.R
import dev.bookah.pdf.app
import dev.bookah.pdf.data.Doc
import dev.bookah.pdf.data.UploadState
import dev.bookah.pdf.data.Uploads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
private fun openedText(at: Long): String {
    val now = System.currentTimeMillis()
    return if (now - at < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.just_now) else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

@Composable
fun HomeScreen(onOpen: () -> Unit, onSettings: () -> Unit, onDoc: (Doc) -> Unit) {
    val app = LocalContext.current.app
    val docs by app.library.docs.collectAsStateWithLifecycle()
    val uploads by app.uploads.all.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<Doc?>(null) }
    removing?.let { d ->
        val waits = uploads.any { it.docId == d.id && it.state == UploadState.Waiting }
        AlertDialog(
            onDismissRequest = { removing = null }, title = { Text(stringResource(R.string.remove_title)) },
            text = { Text(stringResource(R.string.remove_text) + if (waits) "\n\n" + stringResource(R.string.remove_waiting) else "") },
            confirmButton = { TextButton({ removing = null; app.scope.launch(Dispatchers.IO) { app.uploads.forgetDoc(d.id); app.library.remove(d.id) } }) { Text(stringResource(R.string.remove)) } },
            dismissButton = { TextButton({ removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                BarButton(R.drawable.ic_settings, R.string.settings, onClick = onSettings)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item { Text(stringResource(R.string.recent), Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                if (docs.isEmpty()) item { Text(stringResource(R.string.recent_none), Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(docs, key = { it.id }) { d ->
                    val u = uploads.firstOrNull { it.docId == d.id }
                    Row(Modifier.fillMaxWidth().clickable { onDoc(d) }.padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name.removeSuffix(".pdf"), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                openedText(d.openedAt) + " · " + Formatter.formatShortFileSize(app, d.size),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (u != null) Text(uploadText(u), style = MaterialTheme.typography.bodySmall, color = if (u.state == UploadState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
                            if (u?.state == UploadState.Failed && u.code != 401 && u.code != Uploads.NO_FILE && u.code != Uploads.OTHER_ACCOUNT)
                                TextButton({ app.scope.launch(Dispatchers.IO) { app.uploads.retry { it.id == u.id }; app.tryWaiting() } }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.retry)) }
                        }
                        IconButton({ removing = d }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.remove_recent, d.name), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            Button(onOpen, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 52.dp)) { Text(stringResource(R.string.open_pdf)) }
        }
    }
}
