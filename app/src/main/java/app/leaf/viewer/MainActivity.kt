package app.leaf.viewer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import app.leaf.viewer.ui.HomeScreen
import app.leaf.viewer.ui.LeafTheme
import app.leaf.viewer.ui.ViewerScreen
import app.leaf.viewer.update.Updater

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Opened from another app: Back should return there, not to the home screen.
        val fromOtherApp = intent.action == Intent.ACTION_VIEW && intent.data != null
        if (fromOtherApp && savedInstanceState == null) intent.data?.let(model::open)

        setContent {
            LeafTheme {
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) model.open(uri)
                }
                val pick = {
                    try {
                        picker.launch(OPENABLE_TYPES)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
                    }
                }
                val open = model.current
                if (open == null) {
                    HomeScreen(
                        model.recents, Updater.state, onOpen = pick, onSelect = { model.open(it.uri) },
                        onRemove = model::forget, onUpdate = model::installUpdate,
                    )
                } else {
                    val leave = { if (fromOtherApp) finish() else model.close() }
                    BackHandler(onBack = leave)
                    ViewerScreen(
                        open, onBack = leave, onUnlock = model::unlock, onShare = { share(open.uri) }, onChooseAnother = pick,
                        onLink = ::openLink, onRenderingFailed = model::renderingFailed,
                    )
                }
            }
        }
    }

    override fun onPause() {
        model.savePlace()
        super.onPause()
    }

    private fun share(uri: Uri) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(contentResolver.getType(uri) ?: "application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(send, null))
    }

    private fun openLink(uri: Uri) = start(Intent(Intent.ACTION_VIEW, uri))

    private fun start(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.error_missing, Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        // Generic binary is included because many file managers don't know .md or .csv.
        val OPENABLE_TYPES = arrayOf(
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            // Old formats can't be shown, but picking one explains what to do. Some apps also label .csv as Excel.
            "application/msword", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
            "text/*", "application/json", "application/xml", "application/octet-stream",
        )
    }
}
