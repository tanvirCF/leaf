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
import app.leaf.viewer.doc.PdfEngine
import app.leaf.viewer.doc.Place
import app.leaf.viewer.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ViewerStatus {
    data object Loading : ViewerStatus
    class Ready(val document: LoadedDocument) : ViewerStatus

    /** Waiting for the password. [wrong] is true after a failed try. */
    class Locked(val wrong: Boolean) : ViewerStatus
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
        saved.get<Uri>(KEY_URI)?.let { load(it) }
        viewModelScope.launch { Updater.check(application) }
    }

    fun open(uri: Uri) {
        close()
        saved[KEY_URI] = uri
        load(uri)
    }

    /** Tries a password. It is used once and never stored. */
    fun unlock(password: String) {
        val open = current ?: return
        load(open.uri, open.title, password)
    }

    private fun load(uri: Uri, title: String = "", password: String? = null) {
        current = OpenDocument(uri, title, ViewerStatus.Loading)
        job = viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { loader.info(uri) }
            current = OpenDocument(uri, info.name, ViewerStatus.Loading)
            var loaded: LoadedDocument? = null
            try {
                withContext(Dispatchers.IO) { loaded = loader.load(uri, info.name, password) }
                val document = loaded!!
                (savedPlace() ?: recents.firstOrNull { it.uri == uri }?.place)?.let { document.place = it }
                current = OpenDocument(uri, info.name, ViewerStatus.Ready(document))
                loaded = null // Now owned by `current`.
                recents = withContext(Dispatchers.IO) {
                    store.add(RecentFile(uri, info.name, info.size, document.kind, System.currentTimeMillis()))
                }
            } catch (e: DocException) {
                val locked = e.error == DocError.Password && PdfEngine.readsText
                current = OpenDocument(
                    uri, info.name, if (locked) ViewerStatus.Locked(wrong = password != null) else ViewerStatus.Failed(e.error),
                )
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

    /** Remembers the reading position, for the next time and in case Android ends the process. */
    fun savePlace() {
        val open = current ?: return
        val place = (open.status as? ViewerStatus.Ready)?.document?.place ?: return
        saved[KEY_PAGE] = place.page
        saved[KEY_OFFSET] = place.offset
        recents = store.setPlace(open.uri, place)
    }

    private fun savedPlace(): Place? {
        return Place(saved.get<Int>(KEY_PAGE) ?: return null, saved.get<Float>(KEY_OFFSET) ?: return null)
    }

    fun close() {
        job?.cancel()
        savePlace()
        saved.remove<Uri>(KEY_URI)
        saved.remove<Int>(KEY_PAGE)
        saved.remove<Float>(KEY_OFFSET)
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
        const val KEY_PAGE = "page"
        const val KEY_OFFSET = "offset"
    }
}
