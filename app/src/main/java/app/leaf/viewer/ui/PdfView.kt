package app.leaf.viewer.ui

import android.graphics.Bitmap
import android.graphics.RectF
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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.leaf.viewer.R
import app.leaf.viewer.doc.PdfDocument
import app.leaf.viewer.doc.PdfLayout
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

private const val MAX_ZOOM = 8f
private const val DOUBLE_TAP_ZOOM = 2.5f

/** Scroll position and zoom. Offsets are in screen pixels at the current zoom. */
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

    /** The page in the middle of the screen, counted from 0. */
    val currentPage by derivedStateOf { layout?.pageAt((y + viewport.height / 2f) / zoom) ?: 0 }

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
fun PdfView(pdf: PdfDocument, state: PdfViewState, modifier: Modifier = Modifier) {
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
                launch(start = CoroutineStart.UNDISPATCHED) {
                    detectTapGestures(onDoubleTap = { point ->
                        motion?.cancel()
                        motion = scope.launch {
                            val target = if (state.zoom > 1.05f) 1f else DOUBLE_TAP_ZOOM
                            animate(state.zoom, target) { value, _ -> state.transform(point, Offset.Zero, value / state.zoom) }
                        }
                    })
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    motion?.cancel()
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
    }
}

private suspend fun fling(velocity: Float, decay: androidx.compose.animation.core.DecayAnimationSpec<Float>, move: (Float) -> Unit) {
    if (abs(velocity) < 50f) return
    var last = 0f
    AnimationState(initialValue = 0f, initialVelocity = velocity).animateDecay(decay) {
        move(value - last)
        last = value
    }
}
