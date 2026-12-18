package dev.mu300.companion.data

import org.json.JSONObject

/*
 * Bands and cells: what the modem measures now (mu300dash status: sig's serving cells, cell's neighbours), which
 * bands can be locked (lock_get's caps), and which of them are worth locking. Shapes follow
 * openwrt/luci-app-mu300: unisoc-modem/cell (sp_fragment, nr_neighbours) and unisoc-modem/lock (do_get, nr_masks).
 */

enum class Rat(val key: String) {
    NR("nr"), LTE("lte");

    /** A band's usual name: n78, B3. */
    fun band(b: Int) = if (this == NR) "n$b" else "B$b"

    fun bands(l: Collection<Int>) = l.joinToString(" ") { band(it) }
}

/** One cell as the modem measures it. LTE neighbours come without a SINR. */
data class RadioCell(
    val rat: Rat,
    val band: Int,
    val arfcn: Long,
    val pci: Int,
    val rsrp: Double?,
    val rsrq: Double?,
    val sinr: Double?,
    val serving: Boolean,
) {
    /** The cell as lock_set takes it and lock_get lists it. */
    val key: String get() = "${rat.key}:$arfcn,$pci"
}

/** One round of readings: [ts] is the neighbours' time on the device's clock. */
data class Radio(val ts: Long, val cells: List<RadioCell>) {
    val serving: List<RadioCell> get() = cells.filter { it.serving }
    val nsa: Boolean get() = serving.any { it.rat == Rat.NR } && serving.any { it.rat == Rat.LTE }
}

/** A locked cell (lock_get's cells): the band is looked up from the channel number, null when it is not known. */
data class LockedCell(val rat: Rat, val arfcn: Long, val pci: Int) {
    val key: String get() = "${rat.key}:$arfcn,$pci"
    val band: Int? get() = Bands.bandOf(rat, arfcn)
}

/** A band with its best cell, its signal score (0 to 10) and whether it belongs to the recommendation. */
data class BandReading(val rat: Rat, val band: Int, val best: RadioCell, val score: Double, val recommended: Boolean) {
    val serving: Boolean get() = best.serving
}

/**
 * What to do with one RAT's bands. [bands] are the readings, best choice first; [pick] is the recommended lock, empty
 * when nothing measured is good enough to lock to.
 */
data class BandAdvice(val rat: Rat, val bands: List<BandReading>, val pick: List<Int>) {
    /** The modem is on a recommended band by itself. */
    val alreadyOn: Boolean get() = bands.any { it.recommended && it.serving }
}

object Bands {
    // unisoc-modem/lock's fallbacks for a reading without capabilities
    private val NR_FALLBACK = listOf(1, 5, 8, 28, 41, 78)
    private val LTE_FALLBACK = listOf(1, 3, 5, 8, 34, 38, 39, 40, 41)

    /** The bands the NR lock can carry (NR_A, NR_B, NR_S there). n6 is supported and not among them: writing it alone
     *  would clear the lock instead. */
    private val NR_LOCKABLE = setOf(
        1, 2, 3, 5, 7, 8, 12, 20, 25, 28, 66, 70, 71, 74, 34, 38, 39, 40, 41, 50, 51, 77, 78, 79, 75, 76, 80, 81, 82, 83, 84, 86,
    )

    /** How wide a carrier is usually there: 3 = up to 100 MHz, 2 = around 20 MHz and more, 1 = the narrow low bands. */
    fun width(rat: Rat, band: Int): Int = when (rat) {
        Rat.NR -> when (band) {
            41, 77, 78, 79 -> 3
            5, 8, 12, 20, 28, 71 -> 1
            else -> 2
        }
        Rat.LTE -> when (band) {
            5, 8, 12, 13, 14, 17, 18, 19, 20, 26, 28, 34, 71 -> 1
            else -> 2
        }
    }

    /** The score from which a band is worth locking to: about RSRP -105 with an ordinary RSRQ and SINR. */
    const val USABLE = 4.5

    /** lock_get's caps for [rat], sorted, with what the lock cannot carry left out. */
    fun lockable(rat: Rat, caps: String?): List<Int> {
        val l = parse(caps).ifEmpty { if (rat == Rat.NR) NR_FALLBACK else LTE_FALLBACK }
        return (if (rat == Rat.NR) l.filter { it in NR_LOCKABLE } else l).distinct().sorted()
    }

    /**
     * Every LTE band of a modem whose mask ([raw], lock_get's) reads back as its whole table, which is no lock: most
     * U30 Air firmwares have 8 bands where the backend lists 19, and so reports these 8 as locked (upstream PR 587).
     */
    fun wholeLte(raw: String?): List<Int>? =
        if (raw?.filterNot { it.isWhitespace() } == "0,450,0,149,0") listOf(1, 3, 5, 8, 34, 39, 40, 41) else null

    /** The locked bands; empty is automatic. The modem reads a cleared NR lock back as every band it can carry. */
    fun locked(list: String?, lockable: List<Int>): List<Int> {
        val l = parse(list)
        return if (l.containsAll(lockable)) emptyList() else l.sorted()
    }

    private fun parse(s: String?) = s.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }

    private val CELL = Regex("(nr|lte):(\\d{1,7}),(\\d{1,4})")

    fun lockedCell(s: String): LockedCell? = CELL.matchEntire(s)?.destructured?.let { (r, f, p) ->
        LockedCell(if (r == "nr") Rat.NR else Rat.LTE, f.toLong(), p.toInt())
    }

    // the collector's own tables (unisoc-modem/cell lteband, nrband), for the bands of these modems
    private val LTE_EARFCN = listOf(
        1 to 0L..599L, 2 to 600L..1199L, 3 to 1200L..1949L, 4 to 1950L..2399L, 5 to 2400L..2649L, 7 to 2750L..3449L,
        8 to 3450L..3799L, 12 to 5010L..5179L, 17 to 5730L..5849L, 20 to 6150L..6449L, 28 to 9210L..9659L,
        34 to 36200L..36349L, 38 to 37750L..38249L, 39 to 38250L..38649L, 40 to 38650L..39649L, 41 to 39650L..41589L,
        42 to 41590L..43589L, 43 to 43590L..45589L, 66 to 66436L..67335L,
    )
    private val NR_ARFCN = listOf(
        1 to 422000L..434000L, 3 to 361000L..376000L, 5 to 173800L..178800L, 8 to 185000L..192000L,
        28 to 151600L..160600L, 40 to 460000L..480000L, 41 to 499200L..537999L, 78 to 620000L..653333L,
        79 to 693334L..733333L,
    )

    fun bandOf(rat: Rat, arfcn: Long): Int? =
        (if (rat == Rat.NR) NR_ARFCN else LTE_EARFCN).firstOrNull { arfcn in it.second }?.first

    // ------------------------------------------------------------ readings

    /** The serving cells from the fast tier ([sig], else [full]) and the neighbours from the full one. */
    fun radio(sig: JSONObject?, full: JSONObject?): Radio? {
        val src = sig?.takeIf { it.has("sig_src") } ?: full?.takeIf { it.has("sig_src") } ?: return null
        val serving = listOfNotNull(
            cell(Rat.NR, src.optJSONObject("nr"), "arfcn", serving = true),
            cell(Rat.LTE, src.optJSONObject("lte"), "earfcn", serving = true),
        )
        val keys = serving.map { it.key }
        val near = full?.optJSONArray("neigh").objects().mapNotNull { n ->
            when (n.str("rat")) {
                "nr" -> cell(Rat.NR, n, "arfcn", serving = false)
                "lte" -> cell(Rat.LTE, n, "arfcn", serving = false)
                else -> null
            }
        }.filter { it.key !in keys }.distinctBy { it.key }
        return Radio((full ?: src).long("ts") ?: 0, serving + near)
    }

    private fun cell(rat: Rat, o: JSONObject?, channel: String, serving: Boolean): RadioCell? {
        val arfcn = o?.long(channel)?.takeIf { it > 0 || (rat == Rat.LTE && it == 0L) } ?: return null
        val band = o.int("band")?.takeIf { it > 0 } ?: bandOf(rat, arfcn) ?: return null
        return RadioCell(rat, band, arfcn, o.int("pci") ?: return null, o.dbl("rsrp"), o.dbl("rsrq"), o.dbl("sinr"), serving)
    }

    // ------------------------------------------------------ recommendation

    private val RSRP = listOf(-120.0 to 0.0, -110.0 to 3.5, -100.0 to 6.5, -90.0 to 8.5, -80.0 to 10.0)
    private val RSRQ = listOf(-20.0 to 0.0, -14.0 to 3.5, -11.0 to 6.5, -8.0 to 8.5, -3.0 to 10.0)
    private val SINR = listOf(-5.0 to 0.0, 0.0 to 3.5, 13.0 to 6.5, 20.0 to 8.5, 30.0 to 10.0)

    /** The panel's 0 to 10 score (common.js qScore): RSRP 40 %, RSRQ 25 %, SINR 35 %, a missing value's weight shared. */
    fun score(c: RadioCell): Double? {
        val parts = listOf(Triple(c.rsrp, RSRP, 0.40), Triple(c.rsrq, RSRQ, 0.25), Triple(c.sinr, SINR, 0.35))
            .filter { it.first != null }
        // without an RSRP there is nothing to compare bands by
        if (c.rsrp == null) return null
        return parts.sumOf { (v, pts, w) -> interp(v!!, pts) * w } / parts.sumOf { it.third }
    }

    private fun interp(v: Double, pts: List<Pair<Double, Double>>): Double {
        if (v <= pts.first().first) return pts.first().second
        for (i in 1 until pts.size) {
            val (x1, y1) = pts[i]
            if (v <= x1) {
                val (x0, y0) = pts[i - 1]
                return y0 + (v - x0) * (y1 - y0) / (x1 - x0)
            }
        }
        return pts.last().second
    }

    /**
     * The recommendation for [rat]: of the bands with a usable signal, those with the widest carriers, best first. A
     * strong but narrow n28 so does not win over a usable n78. On NSA the LTE anchor's band always stays in an LTE
     * pick, as locking it out would drop the 5G leg too.
     */
    fun advise(rat: Rat, radio: Radio, lockable: List<Int>): BandAdvice {
        val found = radio.cells.filter { it.rat == rat && it.band in lockable }
            .mapNotNull { c -> score(c)?.let { c to it } }
            .groupBy { it.first.band }
            .map { (band, l) ->
                val top = l.maxBy { it.second }
                // the band in use is judged by the cell in use
                val use = l.firstOrNull { it.first.serving } ?: top
                BandReading(rat, band, use.first, use.second, recommended = false)
            }
        val usable = found.filter { it.score >= USABLE }
        val widest = usable.maxOfOrNull { width(rat, it.band) }
        val pick = usable.filter { width(rat, it.band) == widest }.map { it.band }.toMutableSet()
        if (pick.isNotEmpty() && rat == Rat.LTE && radio.nsa) found.filter { it.serving }.forEach { pick += it.band }
        val sorted = found.map { it.copy(recommended = it.band in pick) }
            .sortedWith(compareByDescending<BandReading> { it.recommended }.thenByDescending { it.score })
        return BandAdvice(rat, sorted, pick.sorted())
    }
}

/**
 * The readings of the last [WINDOW_S] seconds, averaged per cell: one round jumps by several dB and lists other
 * neighbours than the next, and a recommendation that changes every few seconds is no use.
 */
class BandSurvey {
    private val seen = LinkedHashMap<String, ArrayDeque<Pair<Long, RadioCell>>>()
    private var last = 0L

    /** Adds a round (one already added is ignored) and returns the averages. */
    fun add(r: Radio): Radio {
        // the device's clock was set back (it starts without a battery-backed one)
        if (r.ts < last) clear()
        if (r.ts != last) {
            last = r.ts
            r.cells.forEach { c ->
                seen.getOrPut(c.key) { ArrayDeque() }.addLast(r.ts to c)
            }
            seen.values.forEach { q -> while (q.isNotEmpty() && q.first().first < r.ts - WINDOW_S) q.removeFirst() }
            seen.entries.removeAll { it.value.isEmpty() }
        }
        val serving = r.serving.map { it.key }
        return Radio(r.ts, seen.map { (k, q) ->
            val cells = q.map { it.second }
            cells.last().copy(
                rsrp = mean(cells) { it.rsrp }, rsrq = mean(cells) { it.rsrq }, sinr = mean(cells) { it.sinr },
                serving = k in serving,
            )
        })
    }

    fun clear() {
        seen.clear()
        last = 0
    }

    private fun mean(l: List<RadioCell>, f: (RadioCell) -> Double?): Double? =
        l.mapNotNull(f).takeIf { it.isNotEmpty() }?.average()

    companion object {
        const val WINDOW_S = 60L
    }
}
