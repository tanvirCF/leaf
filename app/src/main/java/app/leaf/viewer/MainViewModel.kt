package app.leaf.viewer

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.leaf.viewer.doc.DocError
import app.leaf.viewer.doc.DocException
import app.leaf.viewer.doc.DocumentLoader
import app.leaf.viewer.doc.LoadedDocument
import app.leaf.viewer.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ViewerStatus {
    data object Loading : ViewerStatus
    class Ready(val document: LoadedDocument) : ViewerStatus
    class Failed(val error: DocError) : ViewerStatus
}

/** The document on screen. */
class OpenDocument(val uri: Uri, val title: String, val status: ViewerStatus)

class MainViewModel(application: Application, private val saved: SavedStateHandle) : AndroidViewModel(application) {
    private val loader = DocumentLoader(application)
    private val store = RecentFiles(application)
    private var job: Job? = null

    var recents by mutableStateOf(store.load())
        private set

    var current by mutableStateOf<OpenDocument?>(null)
        private set

    init {
        // Android may have ended the process while a document was open.
        saved.get<Uri>(KEY_URI)?.let(::open)
        viewModelScope.launch { Updater.check(application) }
    }

    fun open(uri: Uri) {
        close()
        saved[KEY_URI] = uri
        current = OpenDocument(uri, "", ViewerStatus.Loading)
        job = viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { loader.info(uri) }
            current = OpenDocument(uri, info.name, ViewerStatus.Loading)
            var loaded: LoadedDocument? = null
            try {
                withContext(Dispatchers.IO) { loaded = loader.load(uri, info.name) }
                val document = loaded!!
                current = OpenDocument(uri, info.name, ViewerStatus.Ready(document))
                loaded = null // Now owned by `current`.
                recents = withContext(Dispatchers.IO) {
                    store.add(RecentFile(uri, info.name, info.size, document.kind, System.currentTimeMillis()))
                }
            } catch (e: DocException) {
                current = OpenDocument(uri, info.name, ViewerStatus.Failed(e.error))
            } finally {
                // Left the screen while the file was still being read.
                loaded?.close()
            }
        }
    }

    /** The page renderer ran out of memory or crashed. */
    fun renderingFailed() {
        val open = current ?: return
        release(open)
        current = OpenDocument(open.uri, open.title, ViewerStatus.Failed(DocError.TooLarge))
    }

    fun close() {
        job?.cancel()
        saved.remove<Uri>(KEY_URI)
        val open = current ?: return
        current = null
        release(open)
    }

    fun installUpdate() {
        viewModelScope.launch { Updater.install(getApplication()) }
    }

    fun forget(file: RecentFile) {
        recents = store.remove(file.uri)
    }

    override fun onCleared() {
        current?.let(::release)
    }

    private fun release(open: OpenDocument) {
        val document = (open.status as? ViewerStatus.Ready)?.document ?: return
        // Off the main thread: closing waits for a page that is still being drawn.
        Thread { document.close() }.start()
    }

    private companion object {
        const val KEY_URI = "uri"
    }
}
