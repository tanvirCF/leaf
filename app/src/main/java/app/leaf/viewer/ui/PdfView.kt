package app.leaf.viewer.ui

import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.leaf.viewer.R
import app.leaf.viewer.doc.PdfDocument
import app.leaf.viewer.doc.PdfEdge
import app.leaf.viewer.doc.PdfLayout
import app.leaf.viewer.doc.PdfLink
import app.leaf.viewer.doc.PdfSelection
import app.leaf.viewer.doc.Place
import app.leaf.viewer.doc.safeLink
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val MAX_ZOOM = 8f
private const val DOUBLE_TAP_ZOOM = 2.5f
private val HANDLE_RADIUS = 9.dp
private val HANDLE_REACH = 28.dp
private val MATCH = Color(0xFFFFEE99)
private val ACTIVE_MATCH = Color(0xFFFFB24D)
private val SELECTED = Color(0xFFB9DFCB)

class PdfMatch(val page: Int, val areas: List<RectF>)

/** A selection being made: [anchor] stays put while the other end follows the finger. */
private class Pull(val page: Int, val anchor: PdfEdge, val to: PdfEdge)

/** Scroll position, zoom and what is marked on the pages. Offsets are in screen pixels at the current zoom. */
@Stable
class PdfViewState(private val pdf: PdfDocument) {
    var zoom by mutableFloatStateOf(1f)
        private set
    var x by mutableFloatStateOf(0f)
        private set
    var y by mutableFloatStateOf(0f)
        private set
    var viewport by mutableStateOf(IntSize.Zero)
        private set
    var layout by mutableStateOf<PdfLayout?>(null)
        private set

    val pageCount = pdf.aspects.size

    /** The page to name on screen, counted from 0. */
    val currentPage by derivedStateOf { layout?.currentPage(y / zoom, viewport.height / zoom) ?: start.page }

    /** Search results by page. */
    val matches = mutableStateMapOf<Int, List<PdfMatch>>()
    var activeMatch by mutableStateOf<PdfMatch?>(null)
    var selection by mutableStateOf<PdfSelection?>(null)
        private set
    private var pull by mutableStateOf<Pull?>(null)

    private var start = Place(0, 0f)

    /** The top of the screen as a place in the document. Can be set before the size is known. */
    var place: Place
        get() = layout?.place(y / zoom) ?: start
        set(value) {
            start = value
            y = (layout ?: return).topOf(value) * zoom
            clamp()
        }

    fun resize(size: IntSize, gap: Float) {
        if (size == viewport || size.width == 0 || size.height == 0) return
        val old = layout
        val new = PdfLayout(pdf.aspects, size.width.toFloat(), gap)
        viewport = size
        layout = new
        // Stay at the same place in the document after a rotation.
        if (old != null && old.height > 0) {
            x *= new.width / old.width
            y *= new.height / old.height
        } else {
            y = new.topOf(start) * zoom
        }
        clamp()
    }

    fun transform(centroid: Offset, pan: Offset, factor: Float) {
        val next = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val ratio = next / zoom
        x = (x + centroid.x) * ratio - centroid.x - pan.x
        y = (y + centroid.y) * ratio - centroid.y - pan.y
        zoom = next
        clamp()
    }

    /** Shows a page from its top, or from a height on it in points. */
    fun goTo(page: Int, height: Float = 0f) {
        val l = layout ?: return
        val index = page.coerceIn(0, pageCount - 1)
        y = if (height <= 0) l.topFor(index, viewport.height / zoom) * zoom else l.tops[index] * zoom + height * scale(index)
        clamp()
    }

    /** Scrolls only if the match isn't already in the upper half, which the keyboard never covers. */
    fun reveal(match: PdfMatch) {
        val area = toScreen(match.page, match.areas.first())
        if (area.top < 0 || area.bottom > viewport.height / 2f) y += area.top - viewport.height / 4f
        if (area.left < 0 || area.right > viewport.width) x += area.center.x - viewport.width / 2f
        clamp()
    }

    /** Screen pixels per point on a page. */
    private fun scale(page: Int) = (layout?.width ?: 0f) * zoom / pdf.widths[page]

    fun toScreen(page: Int, area: RectF): Rect {
        val s = scale(page)
        val top = (layout?.tops?.get(page) ?: 0f) * zoom - y
        return Rect(area.left * s - x, area.top * s + top, area.right * s - x, area.bottom * s + top)
    }

    /** The position on a page, in points, under a point on the screen. */
    private fun onPage(page: Int, point: Offset): Offset {
        val s = scale(page)
        return Offset((point.x + x) / s, (point.y + y - (layout?.tops?.get(page) ?: 0f) * zoom) / s)
    }

    private fun edgeAt(page: Int, point: Offset): PdfEdge {
        val p = onPage(page, point)
        val width = pdf.widths[page]
        return PdfEdge(-1, p.x.roundToInt().coerceIn(0, width), p.y.roundToInt().coerceIn(0, (width * pdf.aspects[page]).toInt()))
    }

    private fun pageUnder(point: Offset) = layout?.pageAt((point.y + y) / zoom) ?: 0

    /** The link under a point, allowing for the size of a fingertip. */
    suspend fun linkAt(point: Offset, slop: Float): PdfLink? {
        val page = pageUnder(point)
        val spot = onPage(page, point)
        val near = slop / scale(page)
        fun distance(r: RectF) = maxOf(r.left - spot.x, spot.x - r.right, r.top - spot.y, spot.y - r.bottom, 0f)
        return pdf.links(page)?.minByOrNull { it.areas.minOfOrNull(::distance) ?: Float.MAX_VALUE }
            ?.takeIf { link -> link.areas.any { distance(it) <= near } }
    }

    fun selectWord(point: Offset) {
        val page = pageUnder(point)
        val edge = edgeAt(page, point)
        selection = null
        pull = Pull(page, edge, edge)
    }

    fun clearSelection() {
        pull = null
        selection = null
    }

    /** Where to draw the two handles: the lower corners of the selected text. */
    fun handles(): List<Offset> {
        val s = selection ?: return emptyList()
        return listOf(toScreen(s.page, s.areas.first()).bottomLeft, toScreen(s.page, s.areas.last()).bottomRight)
    }

    /** Moves the start or the end of the selection to a point on the screen. */
    fun extend(from: PdfSelection, moveStart: Boolean, point: Offset) {
        pull = Pull(from.page, if (moveStart) from.stop else from.start, edgeAt(from.page, point))
    }

    /** Looks up the text for each new selection. Slow lookups skip straight to the latest position. */
    suspend fun followSelection() = snapshotFlow { pull }.conflate().collect { p ->
        if (p == null) return@collect
        val found = pdf.select(p.page, p.anchor, p.to)
        // Between lines there may be nothing to select; keep what there was.
        if (found != null && pull != null) selection = found
    }

    private fun clamp() {
        val l = layout ?: return
        x = l.clamp(x, l.width * zoom, viewport.width.toFloat())
        y = l.clamp(y, l.height * zoom, viewport.height.toFloat())
    }

    fun visiblePages(): IntRange =
        layout?.visible(y / zoom, (y + viewport.height) / zoom) ?: IntRange.EMPTY
}

/** A sharp picture of the screen area, drawn over the page images while zoomed in. */
private class Detail(val image: ImageBitmap, val zoom: Float, val x: Float, val y: Float)

@Composable
fun PdfView(pdf: PdfDocument, state: PdfViewState, onLink: (Uri) -> Unit, modifier: Modifier = Modifier) {
    val follow by rememberUpdatedState(onLink)
    val haptics = LocalHapticFeedback.current
    val accent = MaterialTheme.colorScheme.primary
    val gap = with(LocalDensity.current) { 10.dp.toPx() }
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    val pages = remember(pdf) { mutableStateMapOf<Int, ImageBitmap>() }
    var detail by remember(pdf) { mutableStateOf<Detail?>(null) }

    // Page images at screen width, for the visible pages and one on either side.
    LaunchedEffect(pdf, state) {
        snapshotFlow { state.visiblePages() to state.viewport.width }.distinctUntilChanged().collectLatest { (visible, width) ->
            if (width == 0 || visible.isEmpty()) return@collectLatest
            val near = (visible.first - 1).coerceAtLeast(0)..(visible.last + 1).coerceAtMost(state.pageCount - 1)
            pages.keys.filter { it !in near }.forEach(pages::remove)
            for (i in visible + (near - visible)) {
                if (pages[i]?.width == width) continue
                val bitmap: Bitmap = pdf.page(i, width) ?: return@collectLatest
                pages[i] = bitmap.asImageBitmap()
            }
        }
    }

    LaunchedEffect(pdf, state) {
        snapshotFlow { listOf(state.zoom, state.x, state.y) to state.viewport }.collectLatest { (position, size) ->
            val (zoom, x, y) = position
            val layout = state.layout
            if (zoom < 1.05f || layout == null) { detail = null; return@collectLatest }
            delay(120) // Wait until the fingers settle.
            val targets = state.visiblePages().map { i ->
                val top = layout.tops[i] * zoom - y
                i to RectF(-x, top, layout.width * zoom - x, top + layout.heights[i] * zoom)
            }
            val bitmap = pdf.region(size.width, size.height, targets) ?: return@collectLatest
            detail = Detail(bitmap.asImageBitmap(), zoom, x, y)
        }
    }

    if (pdf.readsText) LaunchedEffect(state) { state.followSelection() }

    val description = stringResource(R.string.page_of, state.currentPage + 1, state.pageCount)
    Canvas(
        modifier.fillMaxSize().clipToBounds()
            .onSizeChanged { state.resize(it, gap) }
            .semantics {
                contentDescription = description
                verticalScrollAxisRange = ScrollAxisRange(
                    { state.y }, { maxOf(0f, (state.layout?.height ?: 0f) * state.zoom - state.viewport.height) },
                )
                scrollBy { dx, dy -> state.transform(Offset.Zero, Offset(-dx, -dy), 1f); true }
            }
            .pointerInput(state) { coroutineScope {
                var motion: Job? = null
                // This block starts on the first touch, so listen right away or that touch is missed.
                var selecting = false
                val reach = HANDLE_REACH.toPx()
                val radius = HANDLE_RADIUS.toPx()
                fun handleAt(point: Offset) = state.handles().withIndex()
                    .map { (i, corner) -> IndexedValue(i, corner) to (handleCentre(i, corner, radius) - point).getDistance() }
                    .minByOrNull { it.second }?.takeIf { it.second < reach }?.first
                launch(start = CoroutineStart.UNDISPATCHED) {
                    detectTapGestures(
                        onDoubleTap = { point ->
                            motion?.cancel()
                            motion = scope.launch {
                                val target = if (state.zoom > 1.05f) 1f else DOUBLE_TAP_ZOOM
                                animate(state.zoom, target) { value, _ -> state.transform(point, Offset.Zero, value / state.zoom) }
                            }
                        },
                        onLongPress = if (!pdf.readsText) null else { point ->
                            if (handleAt(point) == null) {
                                selecting = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                state.selectWord(point)
                            }
                        },
                        onTap = if (!pdf.readsText) null else { point ->
                            if (state.selection != null) {
                                if (handleAt(point) == null) state.clearSelection()
                            } else {
                                scope.launch {
                                    val link = state.linkAt(point, 8.dp.toPx()) ?: return@launch
                                    if (link.url == null) state.goTo(link.page, link.y) else safeLink(link.url)?.let { follow(it.toUri()) }
                                }
                            }
                        },
                    )
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    motion?.cancel()
                    selecting = false
                    // The start or end of the selection, if the finger is on its handle.
                    val grip = handleAt(down.position)
                    val held = state.selection
                    if (grip != null && held != null) {
                        val line = state.toScreen(held.page, if (grip.index == 0) held.areas.first() else held.areas.last())
                        val shift = Offset(grip.value.x, line.center.y) - down.position
                        drag(down.id) { change ->
                            change.consume()
                            state.extend(held, grip.index == 0, change.position + shift)
                        }
                        return@awaitEachGesture
                    }
                    var word: PdfSelection? = null
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, Offset.Zero) // Tracks distance moved, not screen position.
                    var dragging = false
                    var moved = Offset.Zero
                    var stretched = 1f
                    var fingers = 1
                    var travelled = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter(PointerInputChange::pressed)
                        if (pressed.isEmpty()) break
                        if (selecting) {
                            // Still holding after a long press: the selection follows the finger.
                            word = word ?: state.selection
                            val point = pressed.first()
                            val from = word
                            if (from != null && (point.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                state.extend(from, false, point.position)
                            }
                            event.changes.forEach(PointerInputChange::consume)
                            continue
                        }
                        // Speed only makes sense while the same number of fingers is down.
                        if (pressed.size != fingers) { fingers = pressed.size; tracker.resetTracking(); travelled = Offset.Zero }
                        val pan = event.calculatePan()
                        val stretch = event.calculateZoom()
                        travelled += pan
                        tracker.addPosition(event.changes.first().uptimeMillis, travelled)
                        if (!dragging) {
                            moved += pan
                            stretched *= stretch
                            val spread = abs(1 - stretched) * event.calculateCentroid(useCurrent = false).let { if (it == Offset.Unspecified) 0f else size.width / 2f }
                            dragging = hypot(moved.x, moved.y) > viewConfiguration.touchSlop || spread > viewConfiguration.touchSlop
                        }
                        if (dragging) {
                            val centroid = event.calculateCentroid(useCurrent = false)
                            if (centroid != Offset.Unspecified) state.transform(centroid, pan, stretch)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                    if (dragging && fingers == 1) {
                        val velocity = tracker.calculateVelocity()
                        motion = scope.launch {
                            launch { fling(velocity.x, decay) { state.transform(Offset.Zero, Offset(it, 0f), 1f) } }
                            launch { fling(velocity.y, decay) { state.transform(Offset.Zero, Offset(0f, it), 1f) } }
                        }
                    }
                }
            } },
    ) {
        val layout = state.layout ?: return@Canvas
        val zoom = state.zoom
        for (i in state.visiblePages()) {
            val topLeft = Offset(-state.x, layout.tops[i] * zoom - state.y)
            val pageSize = Size(layout.width * zoom, layout.heights[i] * zoom)
            drawRect(Color.White, topLeft, pageSize)
            pages[i]?.let { image ->
                drawImage(
                    image, dstOffset = IntOffset(topLeft.x.toInt(), topLeft.y.toInt()),
                    dstSize = IntSize(pageSize.width.toInt(), pageSize.height.toInt()), filterQuality = FilterQuality.Medium,
                )
            }
        }
        detail?.let { d ->
            val ratio = zoom / d.zoom
            drawImage(
                d.image, dstOffset = IntOffset((d.x * ratio - state.x).toInt(), (d.y * ratio - state.y).toInt()),
                dstSize = IntSize((d.image.width * ratio).toInt(), (d.image.height * ratio).toInt()),
            )
        }
        // Multiply keeps the text under a mark readable, since pages are always white.
        fun mark(page: Int, areas: List<RectF>, color: Color) = areas.forEach {
            val area = state.toScreen(page, it)
            drawRect(color, area.topLeft, area.size, blendMode = BlendMode.Multiply)
        }
        for (i in state.visiblePages()) state.matches[i]?.forEach { match ->
            mark(i, match.areas, if (match === state.activeMatch) ACTIVE_MATCH else MATCH)
        }
        state.selection?.let { mark(it.page, it.areas, SELECTED) }
        val radius = HANDLE_RADIUS.toPx()
        state.handles().forEachIndexed { i, corner ->
            val centre = handleCentre(i, corner, radius)
            drawCircle(accent, radius, centre)
            // The square corner points at the text.
            drawRect(accent, Offset(minOf(centre.x, corner.x), corner.y), Size(radius, radius))
        }
    }
}

/** Handles hang below the text, the first to the left of its corner and the second to the right. */
private fun handleCentre(index: Int, corner: Offset, radius: Float) =
    corner + Offset(if (index == 0) -radius else radius, radius)

private suspend fun fling(velocity: Float, decay: androidx.compose.animation.core.DecayAnimationSpec<Float>, move: (Float) -> Unit) {
    if (abs(velocity) < 50f) return
    var last = 0f
    AnimationState(initialValue = 0f, initialVelocity = velocity).animateDecay(decay) {
        move(value - last)
        last = value
    }
}
