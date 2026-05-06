package com.gitemail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun GraphView(
    graph: GraphResult?,
    selectedLogin: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.background(BG)) {
        if (graph == null || graph.nodes.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Run a scan to see the graph",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Box
        }

        var canvasSize by remember { mutableStateOf(Size(800f, 800f)) }
        val layout = remember(graph) {
            ForceLayout(graph.nodes, graph.edges, canvasSize.width, canvasSize.height)
        }
        LaunchedEffect(canvasSize, graph) {
            layout.resize(canvasSize.width, canvasSize.height)
        }

        var positions by remember(graph) {
            mutableStateOf(graph.nodes.associate { it.login to layout.position(it.login) })
        }
        var draggingId by remember(graph) { mutableStateOf<String?>(null) }
        var pan by remember(graph) { mutableStateOf(Offset.Zero) }
        var scale by remember(graph) { mutableStateOf(1f) }
        var hoverId by remember(graph) { mutableStateOf<String?>(null) }
        var isPanning by remember(graph) { mutableStateOf(false) }

        val edgeRenders = remember(graph) { computeEdgeRenders(graph.edges) }
        val nodeIndex = remember(graph) { graph.nodes.associateBy { it.login } }

        // Animate; ForceLayout cools to 0 internally and skips work when settled.
        LaunchedEffect(graph) {
            while (true) {
                if (layout.step()) {
                    positions = graph.nodes.associate { it.login to layout.position(it.login) }
                }
                delay(16)
            }
        }

        val tm = rememberTextMeasurer()
        val labelStyle = TextStyle(color = LABEL, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        val badgeStyle = TextStyle(color = ACCENT, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        val statusStyle = TextStyle(color = LABEL_DIM, fontSize = 11.sp)

        fun screenToWorld(s: Offset): Offset = (s - pan) / scale
        fun worldToScreen(w: Offset): Offset = w * scale + pan

        fun fitView() {
            val world = positions.values
            if (world.isEmpty()) return
            val minX = world.minOf { it.x } - 40f
            val maxX = world.maxOf { it.x } + 40f
            val minY = world.minOf { it.y } - 60f
            val maxY = world.maxOf { it.y } + 60f
            val w = max(1f, maxX - minX)
            val h = max(1f, maxY - minY)
            val s = min(canvasSize.width / w, canvasSize.height / h).coerceIn(0.2f, 5f)
            val cx = (minX + maxX) / 2f
            val cy = (minY + maxY) / 2f
            scale = s
            pan = Offset(canvasSize.width / 2f - cx * s, canvasSize.height / 2f - cy * s)
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onPointerEvent(PointerEventType.Move) { event ->
                    val change = event.changes.firstOrNull() ?: return@onPointerEvent
                    val world = screenToWorld(change.position)
                    hoverId = hitTest(graph.nodes, positions, world)
                }
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    val change = event.changes.firstOrNull() ?: return@onPointerEvent
                    val delta = change.scrollDelta.y
                    if (delta == 0f) return@onPointerEvent
                    val cursor = change.position
                    val factor = if (delta < 0) 1.15f else 1f / 1.15f
                    val newScale = (scale * factor).coerceIn(0.2f, 5f)
                    pan = cursor - (cursor - pan) * (newScale / scale)
                    scale = newScale
                }
                .pointerInput(graph) {
                    detectDragGestures(
                        onDragStart = { o ->
                            val hit = hitTest(graph.nodes, positions, screenToWorld(o))
                            if (hit != null) {
                                draggingId = hit
                                layout.pin(hit)
                                layout.reheat(0.25f)
                                onSelect(hit)
                                isPanning = false
                            } else {
                                isPanning = true
                            }
                        },
                        onDragEnd = {
                            draggingId?.let { layout.unpin(it) }
                            draggingId = null
                            isPanning = false
                        },
                        onDragCancel = {
                            draggingId?.let { layout.unpin(it) }
                            draggingId = null
                            isPanning = false
                        },
                        onDrag = { change, drag ->
                            change.consume()
                            when {
                                draggingId != null -> {
                                    val id = draggingId!!
                                    layout.setPosition(id, layout.position(id) + drag / scale)
                                    positions = graph.nodes.associate {
                                        it.login to layout.position(it.login)
                                    }
                                }
                                isPanning -> pan += drag
                            }
                        },
                    )
                }
                .pointerInput(graph) {
                    detectTapGestures { o ->
                        onSelect(hitTest(graph.nodes, positions, screenToWorld(o)))
                    }
                },
        ) {
            canvasSize = size

            // -- world space: edges + node bodies --
            withTransform({
                translate(pan.x, pan.y)
                scale(scale, scale, pivot = Offset.Zero)
            }) {
                for (er in edgeRenders) {
                    val src = nodeIndex[er.edge.source] ?: continue
                    val tgt = nodeIndex[er.edge.target] ?: continue
                    val p1 = positions[er.edge.source] ?: continue
                    val p2 = positions[er.edge.target] ?: continue
                    val highlight = er.edge.source == selectedLogin || er.edge.target == selectedLogin
                            || er.edge.source == hoverId || er.edge.target == hoverId
                    drawDirectedEdge(
                        p1 = p1,
                        p2 = p2,
                        perpOffset = er.canonicalOffset,
                        baseColor = edgeColor(er.edge.type),
                        strokeWidth = if (highlight) 2.4f / scale.coerceAtLeast(1f) else 1.4f / scale.coerceAtLeast(1f),
                        sourceRadius = nodeRadius(src),
                        targetRadius = nodeRadius(tgt),
                        highlight = highlight,
                    )
                }

                for (n in graph.nodes) {
                    val p = positions[n.login] ?: continue
                    val r = nodeRadius(n)
                    val emailCount = n.emails.size
                    val isSelected = n.login == selectedLogin
                    val isHover = n.login == hoverId
                    drawNodeBody(p, r, n.depth, emailCount > 0, isSelected, isHover)
                }
            }

            // -- screen space: labels (constant size, never zoom-tiny) --
            for (n in graph.nodes) {
                val w = positions[n.login] ?: continue
                val screen = worldToScreen(w)
                val r = nodeRadius(n) * scale
                if (screen.x < -120f || screen.x > size.width + 120f) continue
                if (screen.y < -40f || screen.y > size.height + 40f) continue

                val isSelected = n.login == selectedLogin
                val emailCount = n.emails.size
                val mainStyle = if (isSelected)
                    labelStyle.copy(color = Color.White)
                else labelStyle
                val main = tm.measure(n.login, mainStyle)
                val labelTop = screen.y + r + 5f
                drawTextWithBg(
                    layout = main,
                    topLeft = Offset(screen.x - main.size.width / 2f, labelTop),
                )
                if (emailCount > 0) {
                    val badge = tm.measure("✉ $emailCount", badgeStyle)
                    drawTextWithBg(
                        layout = badge,
                        topLeft = Offset(
                            screen.x - badge.size.width / 2f,
                            labelTop + main.size.height + 2f,
                        ),
                    )
                }
            }

            // -- status overlay (top-right) --
            val status = "${(scale * 100).toInt()}%  ·  " +
                    "${graph.nodes.size}n  ${graph.edges.size}e"
            val statusLayout = tm.measure(status, statusStyle)
            drawTextWithBg(
                layout = statusLayout,
                topLeft = Offset(size.width - statusLayout.size.width - 14f, 12f),
                bgAlpha = 0.55f,
            )
        }

        // -- floating action buttons (compose overlay) --
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledIconButton(
                onClick = { fitView() },
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = SURFACE,
                    contentColor = LABEL,
                ),
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.CenterFocusStrong, contentDescription = "Fit view")
            }
            FilledIconButton(
                onClick = {
                    pan = Offset.Zero
                    scale = 1f
                },
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = SURFACE,
                    contentColor = LABEL,
                ),
                modifier = Modifier.size(40.dp),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = "Reset view")
            }
        }
    }
}

// ---- visual constants ----
private val BG = Color(0xFF010409)
private val SURFACE = Color(0xCC161B22)
private val LABEL = Color(0xFFE6EDF3)
private val LABEL_DIM = Color(0xFF8B949E)
private val ACCENT = Color(0xFF58A6FF)

private fun nodeRadius(node: GraphNode): Float =
    14f + min(node.emails.size * 1.2f, 10f)

private fun hitTest(
    nodes: List<GraphNode>,
    positions: Map<String, Offset>,
    point: Offset,
): String? {
    var best: String? = null
    var bestDist = Float.MAX_VALUE
    for (n in nodes) {
        val p = positions[n.login] ?: continue
        val r = nodeRadius(n) + 4f
        val d = (p - point).getDistance()
        if (d <= r && d < bestDist) {
            best = n.login
            bestDist = d
        }
    }
    return best
}

private fun depthColor(depth: Int?, hasEmail: Boolean): Color {
    if (!hasEmail && (depth == null || depth > 1)) return Color(0xFF4E5764)
    return when (depth) {
        0 -> Color(0xFFF85149)
        1 -> Color(0xFF58A6FF)
        2 -> Color(0xFFA371F7)
        else -> Color(0xFF6E7681)
    }
}

private fun edgeColor(type: String): Color = when (type) {
    "commit_author" -> Color(0xFF56D364)
    "commit_committer" -> Color(0xFF7EE787)
    "contributor" -> Color(0xFF79C0FF)
    "collaborator" -> Color(0xFFA371F7)
    "pr_author" -> Color(0xFFF0883E)
    "pr_reviewer" -> Color(0xFFFFA657)
    "follows" -> Color(0xFF8B949E)
    else -> Color(0xFF484F58)
}

// ---- edge rendering ----

private data class EdgeRender(val edge: GraphEdge, val canonicalOffset: Float)

private fun computeEdgeRenders(edges: List<GraphEdge>): List<EdgeRender> {
    val grouped = edges.groupBy {
        listOf(it.source, it.target).sorted().joinToString("|")
    }
    val out = mutableListOf<EdgeRender>()
    val spacing = 16f
    for ((key, group) in grouped) {
        val n = group.size
        val ordered = group.sortedWith(compareBy({ it.source }, { it.target }, { it.type }))
        val canonicalLo = key.split("|")[0]
        for ((i, e) in ordered.withIndex()) {
            val raw = if (n == 1) 0f else (i - (n - 1) / 2f) * spacing
            val signed = if (e.source == canonicalLo) raw else -raw
            out += EdgeRender(e, signed)
        }
    }
    return out
}

private fun DrawScope.drawDirectedEdge(
    p1: Offset,
    p2: Offset,
    perpOffset: Float,
    baseColor: Color,
    strokeWidth: Float,
    sourceRadius: Float,
    targetRadius: Float,
    highlight: Boolean,
) {
    val delta = p2 - p1
    val len = delta.getDistance()
    if (len < 1f) return
    val dir = delta / len
    val perp = Offset(-dir.y, dir.x)

    val pa = p1 + perp * perpOffset
    val pb = p2 + perp * perpOffset

    val arrowLen = 9f
    val arrowWidth = 5f
    val color = if (highlight) baseColor else baseColor.copy(alpha = 0.55f)

    val start = pa + dir * sourceRadius
    val tip = pb - dir * (targetRadius + 2f)
    val lineEnd = pb - dir * (targetRadius + arrowLen * 0.55f)

    if ((tip - start).getDistance() < 4f) return

    drawLine(color = color, start = start, end = lineEnd, strokeWidth = strokeWidth)

    val base = tip - dir * arrowLen
    val left = base + perp * arrowWidth
    val right = base - perp * arrowWidth
    val arrow = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(arrow, color)
}

private fun DrawScope.drawNodeBody(
    p: Offset,
    r: Float,
    depth: Int?,
    hasEmail: Boolean,
    isSelected: Boolean,
    isHover: Boolean,
) {
    val core = depthColor(depth, hasEmail)

    if (isSelected) {
        drawCircle(color = ACCENT.copy(alpha = 0.18f), radius = r + 14f, center = p)
        drawCircle(color = ACCENT.copy(alpha = 0.32f), radius = r + 7f, center = p)
    } else if (isHover) {
        drawCircle(color = Color.White.copy(alpha = 0.10f), radius = r + 6f, center = p)
    }

    drawCircle(
        color = Color.Black.copy(alpha = 0.5f),
        radius = r,
        center = Offset(p.x, p.y + 2f),
    )

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(core, core.copy(alpha = 0.85f), core.copy(alpha = 0.7f)),
            center = Offset(p.x - r * 0.25f, p.y - r * 0.3f),
            radius = r * 1.6f,
        ),
        radius = r,
        center = p,
    )

    drawCircle(
        color = if (isSelected) Color.White else core.copy(alpha = 0.9f),
        radius = r,
        center = p,
        style = Stroke(width = if (isSelected) 2.5f else 1.2f),
    )
}

private fun DrawScope.drawTextWithBg(
    layout: androidx.compose.ui.text.TextLayoutResult,
    topLeft: Offset,
    bgAlpha: Float = 0.7f,
) {
    val pad = 4f
    drawRoundRect(
        color = BG.copy(alpha = bgAlpha),
        topLeft = Offset(topLeft.x - pad, topLeft.y - 1f),
        size = Size(layout.size.width.toFloat() + pad * 2f, layout.size.height.toFloat() + 2f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f),
    )
    drawText(textLayoutResult = layout, topLeft = topLeft)
}

// ---- physics ----

class ForceLayout(
    private val nodes: List<GraphNode>,
    private val edges: List<GraphEdge>,
    width: Float,
    height: Float,
) {
    private var w = width.coerceAtLeast(1f)
    private var h = height.coerceAtLeast(1f)
    private val pos = HashMap<String, Offset>(nodes.size * 2)
    private val pinned = HashSet<String>()
    private var temperature = 1.0f

    init {
        if (nodes.size == 1) {
            pos[nodes[0].login] = Offset(w / 2f, h / 2f)
        } else if (nodes.isNotEmpty()) {
            // Ring-initialised so the simulation has a clean starting point.
            val radius = min(w, h) * 0.32f
            val center = Offset(w / 2f, h / 2f)
            for ((i, n) in nodes.withIndex()) {
                val a = i.toDouble() * 2.0 * Math.PI / nodes.size
                pos[n.login] = Offset(
                    center.x + cos(a).toFloat() * radius,
                    center.y + sin(a).toFloat() * radius,
                )
            }
        }
    }

    fun position(login: String): Offset = pos[login] ?: Offset(w / 2f, h / 2f)
    fun setPosition(login: String, p: Offset) { pos[login] = p }
    fun pin(login: String) { pinned += login }
    fun unpin(login: String) { pinned -= login }

    /** Bump the simulation temperature so the graph reacts to user input. */
    fun reheat(t: Float = 0.3f) {
        if (t > temperature) temperature = t
    }

    fun resize(newW: Float, newH: Float) {
        if (newW <= 0 || newH <= 0) return
        if (newW == w && newH == h) return
        val sx = newW / w
        val sy = newH / h
        for ((k, v) in pos.toMap()) pos[k] = Offset(v.x * sx, v.y * sy)
        w = newW
        h = newH
        // Resize gives us new geometry — let the layout react.
        reheat(0.2f)
    }

    /**
     * Advances the simulation by one frame. Returns true if any node moved (so the
     * caller knows to re-publish positions). When the layout is fully settled and no
     * node is being dragged, this is a no-op and returns false — that's what stops
     * the eternal jitter.
     */
    fun step(): Boolean {
        if (nodes.size < 2) return false
        val effectiveTemp =
            if (pinned.isNotEmpty()) maxOf(temperature, 0.18f) else temperature
        if (effectiveTemp < 0.003f) return false

        val k = sqrt((w * h) / nodes.size.toFloat()) * 0.65f
        val center = Offset(w / 2f, h / 2f)

        val disp = HashMap<String, Offset>(nodes.size * 2)
        for (n in nodes) disp[n.login] = Offset.Zero

        for (i in nodes.indices) {
            val a = nodes[i].login
            val pa = pos[a] ?: continue
            for (j in i + 1 until nodes.size) {
                val b = nodes[j].login
                val pb = pos[b] ?: continue
                val delta = pa - pb
                val d = delta.getDistance().coerceAtLeast(0.5f)
                val rep = (k * k) / d
                val dirN = delta / d
                disp[a] = (disp[a] ?: Offset.Zero) + dirN * rep
                disp[b] = (disp[b] ?: Offset.Zero) - dirN * rep
            }
        }

        for (e in edges) {
            val pa = pos[e.source] ?: continue
            val pb = pos[e.target] ?: continue
            val delta = pa - pb
            val d = delta.getDistance().coerceAtLeast(0.5f)
            val attr = (d * d) / k
            val dirN = delta / d
            disp[e.source] = (disp[e.source] ?: Offset.Zero) - dirN * attr
            disp[e.target] = (disp[e.target] ?: Offset.Zero) + dirN * attr
        }

        for (n in nodes) {
            val p = pos[n.login] ?: continue
            disp[n.login] = (disp[n.login] ?: Offset.Zero) + (center - p) * 0.012f
        }

        // No floor on maxStep — when temperature decays to ~0, motion goes to ~0.
        val maxStep = k * 0.35f * effectiveTemp
        for (n in nodes) {
            if (n.login in pinned) continue
            val d = disp[n.login] ?: continue
            val mag = d.getDistance()
            if (mag < 0.001f) continue
            val capped = (d / mag) * mag.coerceAtMost(maxStep)
            val cur = pos[n.login] ?: continue
            val next = cur + capped
            pos[n.login] = Offset(
                next.x.coerceIn(20f, w - 20f),
                next.y.coerceIn(20f, h - 20f),
            )
        }

        temperature *= 0.97f
        return true
    }
}
