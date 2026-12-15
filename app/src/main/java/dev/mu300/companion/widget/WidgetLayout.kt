package dev.mu300.companion.widget

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * How the widget lays itself out at its real size (dp) and font scale.
 *
 * The rows keep a fixed order: header, rates, numbers, footer. The rates are as big as the width allows. The other rows
 * then grow together by one factor ([scale]) until they fill the height, never past what their own width allows and
 * never to the size of the rates. Only what is left after that widens the gaps, and what is left after the gaps stays
 * outside the block, the same above and below, so it never splits into bands.
 */
internal data class WidgetLayout(
    val kind: Kind,
    /** Padding left and right, top, bottom. */
    val side: Float,
    val top: Float,
    val bottom: Float,
    /** Rates: font size and whether they stand one under the other. */
    val rateSp: Float,
    val stacked: Boolean,
    /** Labels over the numbers (else "label value" on one line), and how many numbers there is room for. */
    val labels: Boolean,
    val stats: Int,
    val footer: Boolean,
    /** Header, numbers and footer at [scale] times their base size. */
    val scale: Float,
    /** Space above and below the rates. */
    val gap: Float,
    /** For the tests: the height the rows take, and the height there is. */
    val contentHeight: Float,
    val innerHeight: Float,
) {
    enum class Kind { TINY, ROW, FULL }

    val headerSp get() = 13f * scale
    val smallSp get() = 11f * scale
    val statSp get() = if (labels) 14f * scale else 13f
    val labelSp get() = 11f * scale
    val headerHeight get() = HEADER * scale

    companion object {
        const val HEADER = 32f
        const val FOOTER_GAP = 6f
        private const val MIN_GAP = 6f
        private const val MAX_GAP = 24f
        private const val MAX_SCALE = 2f

        /** Line height per sp, with the font padding a TextView adds: digits, and a line with Chinese in it. */
        private const val LINE = 1.35f
        private const val CJK_LINE = 1.5f

        /** Width of a rate per sp, and the fixed part: "12.4 MB/s" with its arrow, the widest one there is. */
        private const val RATE_PER_SP = 3.9f
        private const val RATE_FIXED = 11f

        /** Width of the numbers per sp of value size, for three and for four of them. */
        private const val STATS3_PER_SP = 8.7f
        private const val STATS4_PER_SP = 12.6f

        /** Kept free, so a launcher that reports a few dp more than it gives does not clip the last row. */
        private const val SAFETY = 4f
        private const val MIN_RATE = 12f

        fun of(width: Float, height: Float, fontScale: Float = 1f): WidgetLayout {
            val fs = max(fontScale, 0.5f)
            val narrow = width < 170f
            if (height < 100f) return oneLine(width, height, fs)
            // with labels over the numbers if there is the height, else "label value" on one line, else one line in
            // all; the rates side by side, or one under the other in a narrow widget where that makes them much bigger
            fun best(labels: Boolean): WidgetLayout? {
                val side = full(width, height, fs, narrow, labels, stacked = false)
                val stacked = if (width < 200f) full(width, height, fs, narrow, labels, stacked = true) else null
                return when {
                    side == null -> stacked
                    stacked == null -> side
                    stacked.rateSp > side.rateSp * 1.3f -> stacked
                    else -> side
                }
            }
            return best(!narrow) ?: (if (!narrow) best(false) else null) ?: oneLine(width, height, fs)
        }

        private fun oneLine(width: Float, height: Float, fs: Float): WidgetLayout {
            val kind = if (width >= 250f) Kind.ROW else Kind.TINY
            val side = if (width >= 250f) 16f else 12f
            val iw = width - 2 * side
            val ih = height - 12f
            // a row: signal, two rates and the temperature (at 0.6 of the rates); 2x1: the two rates one under the other
            val s = if (kind == Kind.ROW) {
                min(((iw - 28f - 8f) / 2 - RATE_FIXED) / (RATE_PER_SP + 0.6f * 6 * 0.58f / 2), ih / LINE) / fs
            } else {
                min((iw - RATE_FIXED) / RATE_PER_SP, (ih - 2f) / (2 * LINE)) / fs
            }
            val rate = floor(minOf(s, 26f).coerceAtLeast(12f) * 2) / 2
            return WidgetLayout(kind, side, 6f, 6f, rate, kind == Kind.TINY, false, 0, false, 1f, 0f, 0f, ih)
        }

        private fun full(width: Float, height: Float, fs: Float, narrow: Boolean, labels: Boolean, stacked: Boolean): WidgetLayout? {
            val side = if (width >= 200f) 16f else 12f
            val top = 8f
            val bottom = 12f
            val iw = width - 2 * side
            val ih = height - top - bottom - SAFETY
            val stats = when {
                narrow -> 2
                width >= 250f -> 4
                else -> 3
            }
            val lines = if (stacked) 2 else 1

            fun rates(s: Float) = lines * s * LINE * fs
            // the rest at scale k, and its gaps
            fun rest(k: Float, footer: Boolean, gap: Float): Float {
                val numbers = if (labels) (11f * k * CJK_LINE + 14f * k * LINE) * fs else max(11f * CJK_LINE, 13f * LINE) * fs
                val foot = if (footer) FOOTER_GAP * k + 11f * k * CJK_LINE * fs else 0f
                return HEADER * k + numbers + foot + 2 * gap
            }

            if (rates(MIN_RATE) + rest(1f, false, MIN_GAP) > ih) return null

            // the rates: as big as the width allows, and the height once the other rows have theirs
            val rateWidth = if (stacked) iw else (iw - 12f) / 2
            val sW = (rateWidth - RATE_FIXED) / (RATE_PER_SP * fs)
            val sMax = if (stacked) 30f else 44f
            fun sH(footer: Boolean) = (ih - rest(1f, footer, MIN_GAP)) / (lines * LINE * fs)
            // the footer only where it does not cost the rates their size: they are what the widget is for
            val sNo = minOf(sW, sMax, sH(false))
            val sFoot = minOf(sW, sMax, sH(true))
            var footer = sFoot >= min(sNo, 20f) - 0.01f
            var s = max(floor((if (footer) sFoot else sNo) * 2) / 2, MIN_RATE)
            if (footer && rates(s) + rest(1f, true, MIN_GAP) > ih) {
                footer = false
                s = max(floor(sNo * 2) / 2, MIN_RATE)
            }

            // rates this small read better on one line (a 4x1 is about 100 dp high)
            if (s < 14f) return null

            // the other rows grow together: as far as the height, the width of the numbers and the rates allow
            var k = 1f
            if (labels) {
                val perSp = if (stats == 4) STATS4_PER_SP else STATS3_PER_SP
                val kWidth = (iw - (stats - 1) * 8f) / (perSp * 14f * fs)
                val kRates = 0.8f * s / 14f
                val base = rest(1f, footer, MIN_GAP)
                val kHeight = (ih - rates(s)) / base
                k = max(1f, minOf(MAX_SCALE, kWidth, kRates, kHeight))
                k = floor(k * 20) / 20
                if (rates(s) + rest(k, footer, MIN_GAP * k) > ih) k = 1f
            }

            // then the gaps; what is still left stays outside the block, the same above and below
            val slack = ih - rates(s) - rest(k, footer, MIN_GAP * k)
            val gap = MIN_GAP * k + max(0f, min(slack / 2, (MAX_GAP - MIN_GAP) * k))
            return WidgetLayout(
                Kind.FULL, side, top, bottom, s, stacked, labels, stats, footer, k, gap,
                rates(s) + rest(k, footer, gap), ih + SAFETY,
            )
        }
    }
}
