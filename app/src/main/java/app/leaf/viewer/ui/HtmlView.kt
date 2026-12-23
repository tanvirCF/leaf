package app.leaf.viewer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.leaf.viewer.doc.DOC_ORIGIN
import app.leaf.viewer.doc.LoadedDocument
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.math.roundToInt

/**
 * Shows a converted document. JavaScript stays off, and every request is answered from the
 * document itself, so opening a file never contacts the internet.
 */
@Composable
fun HtmlView(
    loaded: LoadedDocument.Html, find: HtmlFind, onLink: (Uri) -> Unit, onFailed: () -> Unit, modifier: Modifier = Modifier,
) {
    val link by rememberUpdatedState(onLink)
    val failed by rememberUpdatedState(onFailed)
    AndroidView(
        factory = { context -> createWebView(context, loaded, { link(it) }, { failed() }).also { view ->
            find.view = view
            view.setFindListener { active, count, done ->
                if (done) { find.active = if (count == 0) 0 else active + 1; find.matches = count }
            }
            view.setOnScrollChangeListener { _, _, y, _, _ -> if (view.ready) loaded.offset = y.toFloat() / view.range.coerceAtLeast(1) }
        } },
        modifier = modifier,
        update = { view ->
            val url = pageUrl(loaded.page)
            if (view.tag != url) {
                if (view.tag != null) loaded.offset = 0f // Another sheet starts at its top.
                view.tag = url
                view.ready = false
                find.clear()
                view.loadUrl(url)
            }
        },
        onRelease = { view ->
            find.view = null
            view.destroy()
        },
    )
}

private class PageView(context: Context) : WebView(context) {
    /** Set once the page is laid out and back at the remembered position. */
    var ready = false
    val range get() = computeVerticalScrollRange()
}

private const val PAGE_PATH = "leaf-page/"
private fun pageUrl(page: Int) = DOC_ORIGIN + PAGE_PATH + page

@SuppressLint("ClickableViewAccessibility")
private fun createWebView(context: Context, loaded: LoadedDocument.Html, onLink: (Uri) -> Unit, onFailed: () -> Unit) =
    PageView(context).apply {
        val document = loaded.document
        setBackgroundColor(android.graphics.Color.TRANSPARENT)
        overScrollMode = WebView.OVER_SCROLL_NEVER
        with(settings) {
            javaScriptEnabled = false
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            if (Build.VERSION.SDK_INT >= 33) isAlgorithmicDarkeningAllowed = document.adaptsToDark
        }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url
                if (!url.toString().startsWith(DOC_ORIGIN)) return notFound()
                val path = url.path.orEmpty().removePrefix("/")
                if (path.startsWith(PAGE_PATH)) {
                    val html = path.removePrefix(PAGE_PATH).toIntOrNull()?.let(document.pages::getOrNull)?.html ?: return notFound()
                    return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(html.toByteArray()))
                }
                val data: InputStream? = try { document.resource(path) } catch (_: Exception) { null }
                return if (data == null) notFound() else WebResourceResponse(imageType(path), null, data)
            }

            override fun onPageFinished(view: WebView, url: String) {
                postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        if (ready || url != tag) return
                        scrollTo(0, (loaded.offset * range).roundToInt())
                        ready = true
                    }
                })
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.toString().startsWith(DOC_ORIGIN)) return false
                if (request.hasGesture()) onLink(request.url)
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onFailed()
                return true
            }
        }
    }

private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

private fun imageType(path: String) = when (path.substringAfterLast('.').lowercase(java.util.Locale.ROOT)) {
    "png" -> "image/png"
    "gif" -> "image/gif"
    "bmp" -> "image/bmp"
    "webp" -> "image/webp"
    "svg" -> "image/svg+xml"
    else -> "image/jpeg"
}
