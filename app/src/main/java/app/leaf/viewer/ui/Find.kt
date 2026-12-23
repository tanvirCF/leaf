package app.leaf.viewer.ui

import android.webkit.WebView
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.leaf.viewer.doc.PdfDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Text search in the document on screen. */
@Stable
abstract class FindState {
    var query by mutableStateOf("")
        private set
    var matches by mutableIntStateOf(0)
        internal set

    /** The match in focus, counted from 1, or 0 when there is none. */
    var active by mutableIntStateOf(0)
        internal set

    fun search(text: String) {
        query = text
        if (text.isEmpty()) clear() else start(text)
    }

    fun clear() {
        query = ""
        matches = 0
        active = 0
        stop()
    }

    abstract fun next(forward: Boolean)
    protected abstract fun start(text: String)
    protected abstract fun stop()
}

/** Uses the search built into WebView. */
class HtmlFind : FindState() {
    internal var view: WebView? = null

    override fun start(text: String) { view?.findAllAsync(text) }
    override fun stop() { view?.clearMatches() }
    override fun next(forward: Boolean) { if (matches > 0) view?.findNext(forward) }
}

/** Searches a PDF page by page, and goes to the first match at or after the page on screen. */
class PdfFind(private val pdf: PdfDocument, private val view: PdfViewState, private val scope: CoroutineScope) : FindState() {
    private val found = ArrayList<PdfMatch>()
    private var job: Job? = null

    override fun start(text: String) {
        job?.cancel()
        job = scope.launch {
            delay(250) // Wait for a pause in typing.
            reset()
            val from = view.currentPage
            for (page in 0 until view.pageCount) {
                val here = (pdf.find(page, text) ?: return@launch).map { PdfMatch(page, it) }
                if (here.isEmpty()) continue
                view.matches[page] = here
                found += here
                matches = found.size
                if (active == 0 && page >= from) show(found.size - here.size)
            }
            if (active == 0 && found.isNotEmpty()) show(0)
        }
    }

    override fun stop() {
        job?.cancel()
        reset()
    }

    override fun next(forward: Boolean) {
        if (found.isEmpty()) return
        val step = if (forward) active else active - 2 // `active` counts from 1.
        show(step.mod(found.size))
    }

    private fun show(index: Int) {
        active = index + 1
        view.activeMatch = found[index]
        view.reveal(found[index])
    }

    private fun reset() {
        found.clear()
        matches = 0
        active = 0
        view.matches.clear()
        view.activeMatch = null
    }
}
