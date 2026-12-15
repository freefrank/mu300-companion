package dev.mu300.companion.data

import java.util.Locale
import kotlin.math.abs

/** Live rates from two counter samples, timed on the phone (as the panel times them in the browser). */
class RateMeter {
    private var lastAt = 0L
    private var lastRx = -1L
    private var lastTx = -1L

    /** Returns (download B/s, upload B/s), or null for the first sample or after a counter reset. */
    fun sample(rx: Long, tx: Long, nowMs: Long): Pair<Double, Double>? {
        val prevAt = lastAt
        val prx = lastRx
        val ptx = lastTx
        lastAt = nowMs; lastRx = rx; lastTx = tx
        if (prx < 0 || nowMs <= prevAt) return null
        val drx = rx - prx
        val dtx = tx - ptx
        if (drx < 0 || dtx < 0) return null
        val dt = (nowMs - prevAt) / 1000.0
        if (dt < 0.2) return null
        return drx / dt to dtx / dt
    }

    fun reset() {
        lastAt = 0; lastRx = -1; lastTx = -1
    }
}

/** CPU use from the cumulative jiffies of two snapshots. */
class CpuMeter {
    private var total = -1L
    private var idle = -1L

    fun sample(t: Long, i: Long): Int? {
        val pt = total
        val pi = idle
        total = t; idle = i
        if (pt < 0 || t <= pt) return null
        val dt = t - pt
        val di = (i - pi).coerceIn(0, dt)
        return (((dt - di) * 100) / dt).toInt()
    }
}

object Fmt {
    private val UNITS = arrayOf("B", "KB", "MB", "GB", "TB")

    fun bytes(v: Long?): String {
        if (v == null) return "--"
        var d = abs(v.toDouble())
        var u = 0
        while (d >= 1024 && u < UNITS.size - 1) {
            d /= 1024; u++
        }
        val s = if (u == 0) "%.0f" else if (d >= 100) "%.0f" else if (d >= 10) "%.1f" else "%.2f"
        return String.format(Locale.ROOT, s, d) + " " + UNITS[u]
    }

    fun rate(bps: Double?): String = if (bps == null) "--" else bytes(bps.toLong()) + "/s"

    /** A rate as number and unit, for the widget's big number with a small unit: "766" "B/s", "1.6" "KB/s", "129" "MB/s". */
    fun rateParts(bps: Double?): Pair<String, String> {
        if (bps == null) return "—" to ""
        var d = bps
        var u = 0
        while (d >= 1024 && u < UNITS.size - 1) {
            d /= 1024; u++
        }
        // a value that rounds up to 1024 reads as the next unit
        if (u > 0 && d >= 999.5 && u < UNITS.size - 1) {
            d /= 1024; u++
        }
        val s = if (u == 0 || d >= 99.95) "%.0f" else "%.1f"
        return String.format(Locale.ROOT, s, d) to UNITS[u] + "/s"
    }

    /** The modem's operator names often come in capitals ("CHINA MOBILE"): words read better in title case. */
    fun operator(s: String): String =
        if (s != s.uppercase()) s
        else s.lowercase(Locale.ROOT).split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }

    fun temp(c: Double?): String = if (c == null) "--" else String.format(Locale.ROOT, "%.1f°C", c)

    fun dbm(v: Double?): String = if (v == null) "--" else String.format(Locale.ROOT, "%.0f dBm", v)

    fun db(v: Double?): String = if (v == null) "--" else String.format(Locale.ROOT, "%.1f dB", v)

    fun duration(sec: Long?): String {
        if (sec == null || sec < 0) return "--"
        val d = sec / 86400
        val h = (sec % 86400) / 3600
        val m = (sec % 3600) / 60
        return when {
            d > 0 -> "${d}d ${h}h"
            h > 0 -> "${h}h ${m}m"
            else -> "${m}m ${sec % 60}s"
        }
    }

    /** Signal quality 0..4 from RSRP (dBm), the usual LTE/NR thresholds. */
    fun bars(rsrp: Double?): Int = when {
        rsrp == null -> 0
        rsrp >= -85 -> 4
        rsrp >= -95 -> 3
        rsrp >= -105 -> 2
        rsrp >= -115 -> 1
        else -> 0
    }

    fun ratLabel(c: Cell?): String = when {
        c == null -> "--"
        c.rat == "nr" && c.nsa -> "5G NSA"
        c.rat == "nr" -> "5G SA"
        c.rat == "lte" -> "4G LTE"
        else -> "LTE/NR"
    }

    fun bandLabel(c: Cell?): String {
        val b = c?.band ?: return "--"
        return if (c.rat == "nr") "n$b" else "B$b"
    }
}
