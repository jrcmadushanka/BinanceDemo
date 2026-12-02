package com.civdevops.binancedemo.core.designsystem.chart

import com.civdevops.binancedemo.domain.market.Candle
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pixel math for the candlestick chart. Prices are turned into doubles here only to place pixels,
 * nothing from here is ever used as money.
 */
data class ChartFrame(val minPrice: Double, val maxPrice: Double) {
    val span: Double get() = maxPrice - minPrice

    /** Y position for [price], with 0 at the top of a [height] pixel plot. */
    fun y(price: Double, height: Float): Float = ((maxPrice - price) / span * height).toFloat()
}

object ChartGeometry {

    /** Newest [maxCount] candles, oldest first. */
    fun visible(candles: List<Candle>, maxCount: Int): List<Candle> = candles.takeLast(maxCount)

    /**
     * Y range from the lowest low to the highest high, with [paddingFraction] of the span added on
     * each side. A flat series gets ±0.5% around its price so there's still something to draw.
     */
    fun frame(candles: List<Candle>, paddingFraction: Double = DEFAULT_PADDING): ChartFrame? {
        if (candles.isEmpty()) return null
        val low = candles.minOf { it.low.value.toDouble() }
        val high = candles.maxOf { it.high.value.toDouble() }
        val span = high - low
        val pad = if (span > 0) span * paddingFraction else high * FLAT_PADDING
        return ChartFrame(low - pad, high + pad)
    }

    /** Grid prices on a "nice" step (1, 2 or 5 × 10^n) inside [frame], roughly [target] of them. */
    fun gridLevels(frame: ChartFrame, target: Int = DEFAULT_GRID_LINES): List<Double> {
        val step = niceStep(frame.span / target)
        val first = ceil(frame.minPrice / step) * step
        val last = floor(frame.maxPrice / step) * step
        val count = ((last - first) / step).toInt() + 1
        return List(count.coerceAtLeast(0)) { first + it * step }
    }

    fun niceStep(raw: Double): Double {
        val magnitude = TEN.pow(floor(log10(raw)))
        val normalized = raw / magnitude
        val nice = when {
            normalized <= 1.0 -> 1.0
            normalized <= 2.0 -> 2.0
            normalized <= 5.0 -> 5.0
            else -> TEN
        }
        return nice * magnitude
    }

    /** Indexes of about [target] evenly spaced candles that get a time label. */
    fun timeLabelIndexes(count: Int, target: Int = DEFAULT_TIME_LABELS): List<Int> {
        if (count <= target) return List(count.coerceAtLeast(0)) { it }
        val step = (count - 1).toDouble() / (target - 1)
        return List(target) { (it * step).roundToInt() }
    }

    private const val DEFAULT_PADDING = 0.05
    private const val FLAT_PADDING = 0.005
    private const val DEFAULT_GRID_LINES = 4
    private const val DEFAULT_TIME_LABELS = 4
    private const val TEN = 10.0
}
