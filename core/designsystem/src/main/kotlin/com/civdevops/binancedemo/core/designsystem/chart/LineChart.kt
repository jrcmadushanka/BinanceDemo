package com.civdevops.binancedemo.core.designsystem.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

const val LINE_CHART_TAG = "line_chart"

/** One point of a line chart: [time] in epoch ms, [value] only for placing pixels (never money). */
data class LinePoint(val time: Long, val value: Double)

/**
 * Pure pixel geometry for [LineChart]: x by time (so irregular points, such as trades, sit where they
 * happened), y auto-scaled with padding, and the nearest point to a touch for scrubbing.
 */
class LineGeometry(private val points: List<LinePoint>) {
    private val firstTime = points.firstOrNull()?.time ?: 0L
    private val timeSpan = ((points.lastOrNull()?.time ?: 0L) - firstTime).coerceAtLeast(1L)
    private val frame: ChartFrame? = points.takeIf { it.isNotEmpty() }?.let { list ->
        val low = list.minOf { it.value }
        val high = list.maxOf { it.value }
        val span = high - low
        val pad = if (span > 0) span * PADDING else maxOf(high * FLAT_PADDING, 1.0)
        ChartFrame(low - pad, high + pad)
    }

    fun x(index: Int, width: Float): Float =
        if (points.size < 2) width else ((points[index].time - firstTime).toDouble() / timeSpan * width).toFloat()

    fun y(index: Int, height: Float): Float = frame?.y(points[index].value, height) ?: (height / 2f)

    /** Index of the point whose x is closest to [touchX], or null with no points. */
    fun nearestIndex(touchX: Float, width: Float): Int? {
        if (points.isEmpty()) return null
        return points.indices.minBy { kotlin.math.abs(x(it, width) - touchX) }
    }

    private companion object {
        const val PADDING = 0.08
        const val FLAT_PADDING = 0.002
    }
}

/**
 * The portfolio value line (spec §6.13), drawn on Canvas like the candlesticks. Drag or tap to scrub:
 * [onScrub] gets the nearest point index, and null when the finger lifts.
 */
@Composable
fun LineChart(
    points: List<LinePoint>,
    color: Color,
    contentDescription: String,
    selected: Int?,
    onScrub: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 180.dp,
) {
    val geometry = remember(points) { LineGeometry(points) }
    val markerColor = MaterialTheme.colorScheme.onSurface
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .testTag(LINE_CHART_TAG)
            .semantics { this.contentDescription = contentDescription }
            .pointerInput(geometry) {
                detectHorizontalDragGestures(
                    onDragStart = { onScrub(geometry.nearestIndex(it.x, size.width.toFloat())) },
                    onDragEnd = { onScrub(null) },
                    onDragCancel = { onScrub(null) },
                ) { change, _ -> onScrub(geometry.nearestIndex(change.position.x, size.width.toFloat())) }
            }
            .pointerInput(geometry) {
                detectTapGestures(
                    onPress = {
                        onScrub(geometry.nearestIndex(it.x, size.width.toFloat()))
                        tryAwaitRelease()
                        onScrub(null)
                    },
                )
            },
    ) {
        if (points.size < 2) return@Canvas
        val path = Path()
        points.indices.forEach { index ->
            val x = geometry.x(index, size.width)
            val y = geometry.y(index, size.height)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = STROKE.toPx()))
        selected?.takeIf { it in points.indices }?.let { index ->
            val x = geometry.x(index, size.width)
            drawLine(markerColor.copy(alpha = 0.4f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
            drawCircle(color, radius = MARKER.toPx(), center = Offset(x, geometry.y(index, size.height)))
        }
    }
}

private val STROKE = 2.dp
private val MARKER = 4.dp
