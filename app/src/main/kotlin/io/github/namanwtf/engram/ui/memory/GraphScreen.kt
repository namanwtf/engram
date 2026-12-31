package io.github.namanwtf.engram.ui.memory

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.SmallTitlePage
import io.github.namanwtf.engram.ui.state.GraphNode
import io.github.namanwtf.engram.ui.state.GraphView
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The web of notes the person has linked (#28, D453): each linked note a dot, each link a line from one to the other, laid out by
 * [io.github.namanwtf.engram.core.graph.GraphLayout] off the main thread ([io.github.namanwtf.engram.ui.state.GraphModel]). Pinch to
 * zoom, drag to move, tap a dot to open that note. Notes the person never linked are left out — a note nobody linked is not part of a
 * web. Nothing is read here but note titles the person can already see; it never reaches Atom or the network.
 */
@Composable
fun GraphScreen(models: SessionModels, onBack: () -> Unit, onOpenNote: (String) -> Unit) {
    val view by models.graph.state.collectAsStateWithLifecycle()
    GraphContent(view, onBack, onOpenNote)
}

/** The graph screen without its model: [view] null is the first read (or a locked memory), empty nodes is the teaching empty state. */
@Composable
fun GraphContent(view: GraphView?, onBack: () -> Unit, onOpenNote: (String) -> Unit) {
    SmallTitlePage(title = stringResource(R.string.graph_title), onBack = onBack) {
        when {
            view == null -> Unit // the first read (or a locked memory): the plain grey page, nothing jarring
            view.nodes.isEmpty() -> EmptyState(
                icon = Icons.Outlined.Hub,
                title = stringResource(R.string.graph_empty_title),
                body = stringResource(R.string.graph_empty_body),
            )
            else -> Web(view, onOpenNote)
        }
    }
}

@Composable
private fun Web(view: GraphView, onOpenNote: (String) -> Unit) {
    val nodeColor = MiuixTheme.colorScheme.primary
    val edgeColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.45f)
    val labelColor = MiuixTheme.colorScheme.onSurface
    val density = LocalDensity.current
    val nodeRadius = with(density) { 6.dp.toPx() }
    val touchRadius = with(density) { 22.dp.toPx() }
    val stroke = with(density) { 1.5.dp.toPx() }
    val labelGap = with(density) { 9.dp.toPx() }

    val measurer = rememberTextMeasurer()
    val labelStyle = remember(labelColor) { TextStyle(color = labelColor, fontSize = 12.sp) }
    // measure each label once (not on every pan/zoom frame): the shown note title, on one line, trimmed
    val labels = remember(view, labelStyle) { view.nodes.associate { it.id to measurer.measure(oneLine(it.title), labelStyle) } }
    val byId = remember(view) { view.nodes.associateBy { it.id } }

    var scale by remember(view) { mutableFloatStateOf(1f) }
    var offset by remember(view) { mutableStateOf(Offset.Zero) }

    val desc = stringResource(R.string.graph_a11y, view.nodes.size)
    Canvas(
        Modifier.fillMaxSize().padding(Spacing.s)
            .semantics { contentDescription = desc }
            .pointerInput(view) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                    offset = centroid - (centroid - offset) * (next / scale) + pan // keep the point under the fingers fixed, then drag
                    scale = next
                }
            }
            .pointerInput(view) {
                detectTapGestures { tap ->
                    var best: GraphNode? = null
                    var bestD = touchRadius
                    for (n in view.nodes) {
                        val p = screen(n, size.width.toFloat(), size.height.toFloat(), scale, offset)
                        val d = hypot(tap.x - p.x, tap.y - p.y)
                        if (d <= bestD) { bestD = d; best = n }
                    }
                    best?.let { onOpenNote(it.id) }
                }
            },
    ) {
        val w = size.width; val h = size.height
        for (e in view.edges) { // edges first, so the dots sit on top of them
            val a = byId[e.from] ?: continue
            val b = byId[e.to] ?: continue
            val pa = screen(a, w, h, scale, offset); val pb = screen(b, w, h, scale, offset)
            drawLine(edgeColor, pa, pb, strokeWidth = stroke)
            drawArrowHead(pa, pb, nodeRadius, stroke, edgeColor)
        }
        for (n in view.nodes) {
            val p = screen(n, w, h, scale, offset)
            drawCircle(nodeColor, radius = nodeRadius, center = p)
            labels[n.id]?.let {
                // a dot in the right half gets its label on the left, so a long title stays on screen at the opening zoom
                val x = if (n.x > 0.5f) p.x - labelGap - it.size.width else p.x + labelGap
                drawText(it, topLeft = Offset(x, p.y - it.size.height / 2f))
            }
        }
    }
}

/** A node's unit place scaled onto the canvas and panned/zoomed; the dots keep a fixed screen size, so only the web itself scales. */
private fun screen(n: GraphNode, w: Float, h: Float, scale: Float, offset: Offset): Offset =
    Offset(n.x * w, n.y * h) * scale + offset

/** A small chevron near [pb] pointing from [pa] to [pb], stopped short of the dot so it is not hidden under it. */
private fun DrawScope.drawArrowHead(pa: Offset, pb: Offset, nodeRadius: Float, stroke: Float, color: Color) {
    val dx = pb.x - pa.x; val dy = pb.y - pa.y
    val len = hypot(dx, dy)
    if (len < nodeRadius * 2.5f) return // too short to bother; the dots already all but touch
    val ux = dx / len; val uy = dy / len
    val tip = Offset(pb.x - ux * (nodeRadius + stroke), pb.y - uy * (nodeRadius + stroke))
    val back = max(stroke * 4f, nodeRadius * 1.4f)
    // the shaft points forward (ux,uy); the wings go back along (-ux,-uy), rotated by ±SPREAD
    fun wing(sign: Float): Offset {
        val c = cos(sign * SPREAD); val s = sin(sign * SPREAD)
        val bx = -ux * c - -uy * s
        val by = -ux * s + -uy * c
        return Offset(tip.x + bx * back, tip.y + by * back)
    }
    drawLine(color, tip, wing(1f), strokeWidth = stroke)
    drawLine(color, tip, wing(-1f), strokeWidth = stroke)
}

/** The title on one line for a dot's label: newlines to spaces, trimmed, and cut so a long note does not sprawl across the web. */
private fun oneLine(title: String): String {
    val flat = title.replace('\n', ' ').replace('\r', ' ').trim().ifEmpty { "·" }
    return if (flat.length > 28) flat.take(27).trimEnd() + "…" else flat
}

private const val MIN_SCALE = 0.4f
private const val MAX_SCALE = 4f
private const val SPREAD = 0.5f // radians each wing sits off the shaft
