package dev.mu300.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R
import dev.mu300.companion.data.Cooling
import dev.mu300.companion.data.Fmt
import dev.mu300.companion.data.Status

/** Amber for a reading near thermal-guard's alarm, readable on light and dark surfaces. */
internal val WarnColor = Color(0xFFE08A00)

@Composable
internal fun levelColor(l: Cooling.Level): Color = when (l) {
    Cooling.Level.HOT -> MaterialTheme.colorScheme.error
    Cooling.Level.WARN -> WarnColor
    Cooling.Level.OK -> MaterialTheme.colorScheme.onSurface
}

/** The hottest thermal zone, for the title row of a card with a [TempGrid]. */
@Composable
internal fun HottestBadge(s: Status?) {
    val hottest = s?.temps?.hottest ?: s?.temps?.main ?: return
    val level = Cooling.chipLevel(hottest)
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            stringResource(R.string.hottest) + " ",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            Fmt.temp(hottest),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (level == Cooling.Level.OK) MaterialTheme.colorScheme.primary else levelColor(level),
        )
    }
}

/**
 * Every temperature the device reports, the same on Status and in Control > Power: SoC, CPU, modem, board and, with a
 * battery, the battery's (the hottest zone is the card's [HottestBadge]). Each one is amber from 75 °C (battery 45 °C)
 * and red at thermal-guard's alarm.
 */
@Composable
internal fun ColumnScope.TempGrid(s: Status?, batteryTemp: Double?, battery: Boolean) {
    val t = s?.temps
    val cells = buildList {
        add(Triple("SoC", t?.soc, Cooling.chipLevel(t?.soc)))
        add(Triple("CPU", t?.cpu, Cooling.chipLevel(t?.cpu)))
        add(Triple(stringResource(R.string.modem), t?.modem, Cooling.chipLevel(t?.modem)))
        add(Triple(stringResource(R.string.board), t?.board, Cooling.chipLevel(t?.board)))
        if (battery) add(Triple(stringResource(R.string.card_battery), batteryTemp, Cooling.batteryLevel(batteryTemp)))
    }
    cells.chunked(3).forEachIndexed { i, row ->
        if (i > 0) Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (label, value, level) -> TempCell(label, value, level, Modifier.weight(1f)) }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun TempCell(label: String, value: Double?, level: Cooling.Level, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(
            Fmt.temp(value),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else levelColor(level),
            maxLines = 1,
        )
    }
}
