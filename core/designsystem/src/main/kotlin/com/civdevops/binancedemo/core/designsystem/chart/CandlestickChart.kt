package com.civdevops.binancedemo.core.designsystem.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.civdevops.binancedemo.core.designsystem.theme.LocalTradeColors
import com.civdevops.binancedemo.domain.market.Candle

const val CANDLESTICK_CHART_TAG = "candlestick_chart"

/**
 * Candlesticks on a Compose Canvas (spec §6.5): green/red bodies with wicks, an auto-scaled y-axis
 * with price grid labels, a last-price line and time labels. It only redraws when [candles] changes
 * (a new list arrives about every 2 s from the kline stream), never on each price tick.
 */
@Composable
fun CandlestickChart(
    candles: List<Candle>,
    priceLabel: (Double) -> String,
    timeLabel: (Long) -> String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    maxCandles: Int = DEFAULT_VISIBLE_CANDLES,
    height: Dp = 260.dp,
) {
    val colors = LocalTradeColors.current
    val gridColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val visible = remember(candles, maxCandles) { ChartGeometry.visible(candles, maxCandles) }
    val frame = remember(visible) { ChartGeometry.frame(visible) }
    val style = ChartStyle(colors.buy, colors.sell, gridColor, TextStyle(color = labelColor, fontSize = 10.sp))

    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .testTag(CANDLESTICK_CHART_TAG)
            .semantics { this.contentDescription = contentDescription },
    ) {
        if (frame == null) return@Canvas
        val axisWidth = AXIS_WIDTH.toPx()
        val plot = Size(size.width - axisWidth, size.height - TIME_AXIS_HEIGHT.toPx())
        drawGrid(frame, plot, measurer, style, priceLabel)
        drawCandles(visible, frame, plot, style)
        drawLastPrice(visible.last(), frame, plot, style)
        drawTimeLabels(visible, plot, measurer, style, timeLabel)
    }
}

private data class ChartStyle(val up: Color, val down: Color, val grid: Color, val label: TextStyle)

private fun DrawScope.drawGrid(
    frame: ChartFrame,
    plot: Size,
    measurer: TextMeasurer,
    style: ChartStyle,
    priceLabel: (Double) -> String,
) {
    for (level in ChartGeometry.gridLevels(frame)) {
        val y = frame.y(level, plot.height)
        drawLine(style.grid, Offset(0f, y), Offset(plot.width, y), strokeWidth = 1f)
        val text = measurer.measure(priceLabel(level), style.label)
        drawText(text, topLeft = Offset(plot.width + LABEL_GAP.toPx(), y - text.size.height / 2f))
    }
}

private fun DrawScope.drawCandles(candles: List<Candle>, frame: ChartFrame, plot: Size, style: ChartStyle) {
    val slot = plot.width / candles.size
    val bodyWidth = (slot * BODY_FRACTION).coerceAtLeast(1f)
    candles.forEachIndexed { index, candle ->
        val open = candle.open.value.toDouble()
        val close = candle.close.value.toDouble()
        val color = if (close >= open) style.up else style.down
        val x = slot * index + slot / 2f
        drawLine(
            color,
            Offset(x, frame.y(candle.high.value.toDouble(), plot.height)),
            Offset(x, frame.y(candle.low.value.toDouble(), plot.height)),
            strokeWidth = 1f,
        )
        val top = frame.y(maxOf(open, close), plot.height)
        val bottom = frame.y(minOf(open, close), plot.height)
        drawRect(color, Offset(x - bodyWidth / 2f, top), Size(bodyWidth, (bottom - top).coerceAtLeast(1f)))
    }
}

private fun DrawScope.drawLastPrice(last: Candle, frame: ChartFrame, plot: Size, style: ChartStyle) {
    val close = last.close.value.toDouble()
    val y = frame.y(close, plot.height)
    val color = if (close >= last.open.value.toDouble()) style.up else style.down
    drawLine(
        color,
        Offset(0f, y),
        Offset(plot.width, y),
        strokeWidth = 1f,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH, DASH)),
    )
}

private fun DrawScope.drawTimeLabels(
    candles: List<Candle>,
    plot: Size,
    measurer: TextMeasurer,
    style: ChartStyle,
    timeLabel: (Long) -> String,
) {
    val slot = plot.width / candles.size
    for (index in ChartGeometry.timeLabelIndexes(candles.size)) {
        val text = measurer.measure(timeLabel(candles[index].openTime), style.label)
        val x = (slot * index + slot / 2f - text.size.width / 2f).coerceIn(0f, plot.width - text.size.width)
        drawText(text, topLeft = Offset(x, plot.height + LABEL_GAP.toPx()))
    }
}

/** A small line of closing prices (Home market card, spec §6.4). */
@Composable
fun Sparkline(closes: List<Double>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (closes.size < 2) return@Canvas
        val min = closes.min()
        val span = (closes.max() - min).takeIf { it > 0 } ?: 1.0
        val step = size.width / (closes.size - 1)
        closes.zipWithNext().forEachIndexed { index, (a, b) ->
            drawLine(
                color,
                Offset(step * index, ((1 - (a - min) / span) * size.height).toFloat()),
                Offset(step * (index + 1), ((1 - (b - min) / span) * size.height).toFloat()),
                strokeWidth = SPARK_STROKE.toPx(),
            )
        }
    }
}

private const val DEFAULT_VISIBLE_CANDLES = 120
private const val BODY_FRACTION = 0.7f
private const val DASH = 8f
private val AXIS_WIDTH = 64.dp
private val TIME_AXIS_HEIGHT = 20.dp
private val LABEL_GAP = 4.dp
private val SPARK_STROKE = 1.5.dp
