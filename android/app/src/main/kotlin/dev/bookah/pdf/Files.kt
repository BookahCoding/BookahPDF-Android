package dev.bookah.pdf

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import dev.bookah.pdf.data.Doc
import dev.bookah.pdf.data.versionNumber
import java.io.File
import java.io.IOException

fun shareUri(app: App, doc: Doc): Uri = FileProvider.getUriForFile(app, "${app.packageName}.files", app.library.file(doc.id), doc.name)

/** Copies [doc] into Downloads and returns the name it got (Android adds a number when the name exists). Not for the main thread. */
fun saveToDownloads(app: App, doc: Doc): String {
    val cr = app.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, doc.name); put(MediaStore.Downloads.MIME_TYPE, "application/pdf"); put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no place in Downloads")
    try {
        writeTo(app, doc, uri)
        cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) { cr.delete(uri, null, null); throw e }
    return cr.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: doc.name
}

fun writeTo(app: App, doc: Doc, uri: Uri) {
    val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("cannot write there")
    out.use { o -> app.library.file(doc.id).inputStream().use { it.copyTo(o, 128 * 1024) } }
}

/** True when [apk] is this same app, newer, and signed with the same key. Android checks that again; this gives a clear message before it asks. */
fun isOurUpdate(context: Context, apk: File): Boolean {
    val pm = context.packageManager
    val flags = PackageManager.GET_SIGNING_CERTIFICATES
    val new = pm.getPackageArchiveInfo(apk.path, flags) ?: return false
    val own = pm.getPackageInfo(context.packageName, flags)
    fun signers(i: android.content.pm.PackageInfo) = i.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
    return new.packageName == context.packageName && new.longVersionCode > own.longVersionCode && signers(new).isNotEmpty() && signers(new) == signers(own)
}

fun updateFile(context: Context, version: String): File { requireNotNull(versionNumber(version)); return File(context.cacheDir, "update/BookahPDF-$version.apk") }

/** Opens Android's own install question. */
fun install(context: Context, apk: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
}
