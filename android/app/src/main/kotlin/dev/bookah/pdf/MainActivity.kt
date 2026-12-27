package dev.bookah.pdf

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.bookah.pdf.ui.BookahTheme
import dev.bookah.pdf.ui.HomeScreen
import dev.bookah.pdf.ui.SettingsScreen

/** The recent files and Settings. PDFs themselves are shown by [ReaderActivity]. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ReaderActivity.coldStart = false
        enableEdgeToEdge()
        setContent {
            BookahTheme {
                var settings by rememberSaveable { mutableStateOf(false) }
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) startActivity(Intent(this, ReaderActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
                BackHandler(settings) { settings = false }
                if (settings) SettingsScreen(onBack = { settings = false })
                else HomeScreen(
                    // some apps store PDFs without saying they are PDFs
                    onOpen = { pick.launch(arrayOf("application/pdf", "application/octet-stream")) }, onSettings = { settings = true },
                    onDoc = { startActivity(Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.EXTRA_DOC, it.id)) },
                )
            }
        }
    }

    override fun onStart() { super.onStart(); app.tryWaiting() }
}
