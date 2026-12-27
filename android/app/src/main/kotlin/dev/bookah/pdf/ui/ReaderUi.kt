package dev.bookah.pdf.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bookah.pdf.Problem
import dev.bookah.pdf.R
import dev.bookah.pdf.ReaderModel
import dev.bookah.pdf.app
import dev.bookah.pdf.data.Doc
import dev.bookah.pdf.data.Upload
import dev.bookah.pdf.data.UploadState
import dev.bookah.pdf.data.Uploads
import dev.bookah.pdf.saveToDownloads
import dev.bookah.pdf.writeTo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BarButton(icon: Int, label: Int, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick, enabled = enabled) { Icon(painterResource(icon), stringResource(label)) }

/** The line that says where a save to Nextcloud stands. */
@Composable
fun uploadText(u: Upload): String = when (u.state) {
    UploadState.Waiting -> stringResource(R.string.cloud_waiting)
    UploadState.Saved -> stringResource(R.string.cloud_saved, u.folder.trimEnd('/') + "/" + u.savedName)
    UploadState.Failed -> when (u.code) {
        401 -> stringResource(R.string.cloud_fail_401)
        403 -> stringResource(R.string.cloud_fail_403)
        404, 409 -> stringResource(R.string.cloud_fail_404)
        413 -> stringResource(R.string.cloud_fail_413)
        507 -> stringResource(R.string.cloud_fail_507)
        Uploads.OTHER_ACCOUNT -> stringResource(R.string.cloud_fail_account)
        else -> stringResource(R.string.cloud_fail_other, u.code)
    }
}

@Composable
fun ReaderBar(model: ReaderModel, onBack: () -> Unit, onFind: () -> Unit, onShare: () -> Unit) {
    val app = LocalContext.current.app
    val doc by model.doc.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val note by model.note.collectAsStateWithLifecycle()
    val uploads by app.uploads.all.collectAsStateWithLifecycle()
    var saving by rememberSaveable { mutableStateOf(false) }
    val ready = doc != null && problem == null
    Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BarButton(R.drawable.ic_back, R.string.back, onClick = onBack)
                Text(doc?.name?.removeSuffix(".pdf").orEmpty(), Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BarButton(R.drawable.ic_search, R.string.find, ready, onFind)
                BarButton(R.drawable.ic_share, R.string.share, doc != null, onShare)
                BarButton(R.drawable.ic_save, R.string.save, doc != null) { saving = true }
            }
            val text = when (val n = note) {
                is ReaderModel.Note.Text -> n.text
                is ReaderModel.Note.Sending -> uploads.firstOrNull { it.id == n.uploadId }?.let { uploadText(it) }
                null -> null
            }
            if (text != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                BarButton(R.drawable.ic_close, R.string.close) { model.note.value = null }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
    doc?.let { d -> if (saving) SaveFlow(d, onNote = { model.note.value = it }, onDone = { saving = false }) }
}

@Composable
fun ReaderProblem(model: ReaderModel) {
    val problem by model.problem.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(when (problem) { Problem.NotPdf -> R.string.err_not_pdf; Problem.Damaged -> R.string.err_damaged; else -> R.string.err_open }),
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            )
        }
    }
}

/** The Save button: one sheet with the places, then (for Nextcloud, when needed) sign-in and the folder list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveFlow(doc: Doc, onNote: (ReaderModel.Note) -> Unit, onDone: () -> Unit) {
    val app = LocalContext.current.app
    val session by app.account.state.collectAsStateWithLifecycle()
    val lastFolder by app.cloudFolder.collectAsStateWithLifecycle(null)
    var cloud by rememberSaveable { mutableStateOf(false) }
    val failed = stringResource(R.string.save_failed); val savedPhone = stringResource(R.string.saved_phone)
    val context = LocalContext.current
    // the app's own scope: a rotation or closing the reader must not stop a copy half-way
    fun phone(work: () -> String) = app.scope.launch {
        val text = withContext(Dispatchers.IO) { runCatching(work).getOrDefault(failed) }
        onNote(ReaderModel.Note.Text(text))
    }
    fun send(folder: String) { app.scope.launch(Dispatchers.IO) { app.saveToCloud(doc, folder)?.let { onNote(ReaderModel.Note.Sending(it.id)) } }; onDone() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) phone { writeTo(app, doc, uri); savedPhone }
        onDone()
    }
    if (cloud) {
        if (session == null) SignInDialog(onDismiss = onDone) else FolderDialog(session!!, lastFolder ?: "/", onPick = ::send, onDismiss = onDone)
        return
    }
    var picking by rememberSaveable { mutableStateOf(false) }
    if (!picking) ModalBottomSheet(onDismissRequest = onDone, containerColor = MaterialTheme.colorScheme.surfaceContainerLow, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text(stringResource(R.string.save_title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
            Place(R.drawable.ic_save, stringResource(R.string.save_downloads)) { phone { context.getString(R.string.saved_downloads, saveToDownloads(app, doc)) }; onDone() }
            Place(R.drawable.ic_folder, stringResource(R.string.save_folder)) { picking = true; pick.launch(doc.name) }
            if (session != null && lastFolder != null)
                Place(R.drawable.ic_cloud, stringResource(R.string.save_cloud_last, if (lastFolder == "/") stringResource(R.string.cloud_root) else lastFolder!!.trimStart('/'))) { send(lastFolder!!) }
            Place(R.drawable.ic_cloud, stringResource(if (session == null) R.string.save_cloud_new else R.string.save_cloud)) { cloud = true }
        }
    }
}

@Composable
fun Place(icon: Int, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
        Text(text, Modifier.padding(start = 20.dp), style = MaterialTheme.typography.bodyLarge)
    }
}
