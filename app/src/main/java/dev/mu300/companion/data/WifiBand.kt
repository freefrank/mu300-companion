package dev.mu300.companion.data

/*
 * The hotspot's band, as the platform's own mu300-wifi-band sets it on OpenWrt (the U30 Air's Wi-Fi key runs it; the
 * panel's backend has no call for it). The chip runs one access point at a time. The 5 GHz channels are those of
 * lib/wifi-channels.sh: the driver has no radar detection, so never a DFS channel.
 */

enum class WifiBand(val uci: String, val label: String) {
    GHZ24("2g", "2.4 GHz"), GHZ5("5g", "5 GHz");

    companion object {
        /** uci's band (2g, 5g), or the older hwmode (11g, 11a); null for anything else. */
        fun of(s: String?): WifiBand? = when (s?.lowercase()) {
            "2g", "11g", "11b" -> GHZ24
            "5g", "11a" -> GHZ5
            else -> null
        }
    }
}

/** What to write to the radio's uci section: options to set and options to take out. */
data class RadioChange(val set: Map<String, String>, val delete: List<String>)

object WifiChannels {
    private val ALL = listOf(36, 40, 44, 48, 149, 153, 157, 161, 165)
    private val NONE = "00 AM BH DZ TG YE".split(' ')
    private val LOW = ("AF AI AN AW AZ BL BT BW BY EG ET FO GE GF GI GL GP IM IR JP KE KH KW LK LS MA MF MQ MR MW NA OM PF PM QA " +
        "RE RS SA SM SR SX SY TD TN TR TZ UZ VA VC WF WS YT ZW").split(' ')
    private val HIGH = "BD BO BZ CU EC NG PK".split(' ')
    private val NO_165 = "ID KN KP LC".split(' ')

    /** The platform's default country when the radio names none. */
    const val DEFAULT_COUNTRY = "TR"

    fun channels(country: String): List<Int> = when (country.uppercase()) {
        in NONE -> emptyList()
        in LOW -> ALL.filter { it <= 48 }
        in HIGH -> ALL.filter { it >= 149 }
        in NO_165 -> ALL - 165
        else -> ALL
    }

    /** The widest channel (80, 40 or 20 MHz) around [ch] whose parts [country] all allows. */
    fun width(country: String, ch: Int): Int {
        val ok = channels(country)
        val block = listOf(listOf(36, 40, 44, 48), listOf(149, 153, 157, 161)).firstOrNull { ch in it } ?: return 20
        if (ok.containsAll(block)) return 80
        return if (ok.containsAll(block.chunked(2).first { ch in it })) 40 else 20
    }

    /** The change to [band]; null when [country] has no 5 GHz channel the hotspot can use. */
    fun change(band: WifiBand, country: String?): RadioChange? {
        if (band == WifiBand.GHZ24) {
            return RadioChange(mapOf("band" to "2g", "channel" to "6", "htmode" to "HT20"), listOf("channels", "acs_exclude_dfs"))
        }
        val cc = country ?: DEFAULT_COUNTRY
        val all = channels(cc)
        val ch = listOf(36, 149).firstOrNull { it in all } ?: all.firstOrNull() ?: return null
        return RadioChange(
            mapOf(
                "band" to "5g", "channel" to "$ch", "htmode" to "VHT${width(cc, ch)}",
                "channels" to all.joinToString(" "), "acs_exclude_dfs" to "1",
            ),
            emptyList(),
        )
    }
}
