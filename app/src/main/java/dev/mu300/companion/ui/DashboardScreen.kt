package dev.mu300.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R
import dev.mu300.companion.data.Fmt
import dev.mu300.companion.data.Status

@Composable
fun DashboardScreen(live: LiveState, pad: PaddingValues) {
    val s = live.status
    LazyColumn(
        contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = CardSpacing,
    ) {
        live.error?.let { err -> item { ErrorBanner(err, stale = s != null) } }
        if (s == null) {
            item {
                Row(Modifier.fillMaxWidth().padding(48.dp), horizontalArrangement = Arrangement.Center) {
                    if (live.error == null) CircularProgressIndicator()
                }
            }
            return@LazyColumn
        }
        item { SpeedCard(live) }
        item { CellCard(s) }
        item { TrafficCard(s) }
        item { ClientsCard(s) }
        item { TempCard(s) }
        s.power?.takeIf { it.present }?.let { item { BatteryCard(s) } }
        item { SystemCard(s, live.cpuPct) }
    }
}

@Composable
private fun ErrorBanner(msg: String, stale: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.WarningAmber, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(msg, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                if (stale) {
                    Text(
                        stringResource(R.string.showing_last),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedCard(live: LiveState) {
    SectionCard(stringResource(R.string.card_speed), Icons.Filled.Speed) {
        Row(Modifier.fillMaxWidth()) {
            Metric("↓ " + stringResource(R.string.download), Fmt.rate(live.down), Modifier.weight(1f), emphasis = true)
            Metric("↑ " + stringResource(R.string.upload), Fmt.rate(live.up), Modifier.weight(1f), emphasis = true)
        }
        Spacer(Modifier.height(8.dp))
        Sparkline(live.downHist, live.upHist)
        live.status?.let { s ->
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.speed_hint, s.dataDevice ?: "--", s.conns?.toString() ?: "--"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CellCard(s: Status) {
    val c = s.cell
    SectionCard(
        stringResource(R.string.card_cellular),
        Icons.Filled.SignalCellularAlt,
        trailing = { SignalBars(Fmt.bars(c?.rsrp)) },
    ) {
        Row(Modifier.fillMaxWidth()) {
            Metric(
                stringResource(R.string.network),
                if (c?.radioOn == false) stringResource(R.string.radio_off) else Fmt.ratLabel(c),
                Modifier.weight(1f),
            )
            Metric(stringResource(R.string.band), Fmt.bandLabel(c), Modifier.weight(1f))
            Metric("RSRP", Fmt.dbm(c?.rsrp), Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        InfoRow(stringResource(R.string.operator), listOfNotNull(c?.operator, c?.plmn).joinToString(" · ").ifEmpty { null })
        InfoRow(stringResource(R.string.mobile_data), if (s.wan.up) stringResource(R.string.connected) else stringResource(R.string.disconnected))
        MoreDetails {
            InfoRow("RSRQ / SINR", "${Fmt.db(c?.rsrq)} / ${Fmt.db(c?.sinr)}")
            InfoRow("PCI / ARFCN", "${c?.pci ?: "--"} / ${c?.arfcn ?: "--"}")
            InfoRow("IPv4", s.wan.ip4)
            s.wan.ip6?.let { InfoRow("IPv6", it) }
            InfoRow("APN", s.wan.apn)
            InfoRow(stringResource(R.string.wan_uptime), Fmt.duration(s.wan.uptime))
        }
        if (s.cellAge > 15) {
            Text(
                stringResource(R.string.radio_age, s.cellAge),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TrafficCard(s: Status) {
    val t = s.traffic
    SectionCard(stringResource(R.string.card_traffic), Icons.Filled.DataUsage) {
        if (t == null) {
            Text(stringResource(R.string.traffic_unavailable), style = MaterialTheme.typography.bodyMedium)
            return@SectionCard
        }
        Row(Modifier.fillMaxWidth()) {
            Metric(stringResource(R.string.today), Fmt.bytes(t.today), Modifier.weight(1f))
            Metric(stringResource(R.string.this_cycle), Fmt.bytes(t.used), Modifier.weight(1f))
        }
        val cap = t.cap?.takeIf { it > 0 }
        if (cap != null && t.used != null) {
            Spacer(Modifier.height(10.dp))
            val frac = (t.used.toFloat() / cap).coerceIn(0f, 1f)
            LinearProgressIndicator(
                progress = { frac },
                modifier = Modifier.fillMaxWidth(),
                color = if (t.warn != null && frac * 100 >= t.warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.cap_of, Fmt.bytes(t.used), Fmt.bytes(cap), (frac * 100).toInt()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ClientsCard(s: Status) {
    val w = s.wifi
    SectionCard(
        stringResource(R.string.card_clients),
        Icons.Filled.Devices,
        trailing = {
            Text(
                w.clientCount.toString(),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        },
    ) {
        InfoRow(stringResource(R.string.hotspot), if (w.up) (w.ssid ?: "--") else stringResource(R.string.off))
        InfoRow(
            stringResource(R.string.channel),
            listOfNotNull(w.channel, w.band, w.width).joinToString(" · ").ifEmpty { null },
        )
        InfoRow(stringResource(R.string.dhcp_leases), s.lanLeases?.toString())
        if (w.clients.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            HorizontalDivider()
        }
        w.clients.forEach { c ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(c.host ?: c.ip ?: c.mac, style = MaterialTheme.typography.bodyLarge)
                Text(
                    listOfNotNull(
                        // the title is the name, else the address, else the MAC: not repeated below
                        c.ip.takeIf { c.host != null }, c.mac.takeIf { c.host != null || c.ip != null },
                        c.signal?.let { "$it dBm" }, c.rx?.let { "↓$it" }, c.tx?.let { "↑$it" }, c.connected,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TempCard(s: Status) {
    val t = s.temps
    SectionCard(stringResource(R.string.card_temps), Icons.Filled.Thermostat) {
        Row(Modifier.fillMaxWidth()) {
            Metric("SoC", Fmt.temp(t.soc), Modifier.weight(1f))
            Metric("CPU", Fmt.temp(t.cpu), Modifier.weight(1f))
            Metric(stringResource(R.string.modem), Fmt.temp(t.modem), Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            Metric(stringResource(R.string.board), Fmt.temp(t.board), Modifier.weight(1f))
            Metric(stringResource(R.string.hottest), Fmt.temp(t.hottest), Modifier.weight(2f))
        }
    }
}

@Composable
private fun BatteryCard(s: Status) {
    val p = s.power ?: return
    SectionCard(stringResource(R.string.card_battery), Icons.Filled.BatteryChargingFull) {
        Row(Modifier.fillMaxWidth()) {
            Metric(stringResource(R.string.level), p.capacity?.let { "$it%" } ?: "--", Modifier.weight(1f))
            Metric(stringResource(R.string.state), batteryState(p.status), Modifier.weight(1f))
            Metric(
                stringResource(R.string.power),
                p.watts?.let { String.format(java.util.Locale.ROOT, "%.2f W", it) } ?: "--",
                Modifier.weight(1f),
            )
        }
        p.capacity?.let {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress = { it / 100f }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** The kernel's power_supply status words, in the app's language. */
@Composable
private fun batteryState(s: String?): String = when (s?.lowercase()) {
    null -> "--"
    "charging" -> stringResource(R.string.bat_charging)
    "discharging" -> stringResource(R.string.bat_discharging)
    "full" -> stringResource(R.string.bat_full)
    "not charging" -> stringResource(R.string.bat_not_charging)
    else -> s
}

@Composable
private fun SystemCard(s: Status, cpuPct: Int?) {
    SectionCard(stringResource(R.string.card_system), Icons.Filled.Memory) {
        Row(Modifier.fillMaxWidth()) {
            Metric("CPU", cpuPct?.let { "$it%" } ?: "--", Modifier.weight(1f))
            Metric(stringResource(R.string.memory), s.memUsedPct?.let { "$it%" } ?: "--", Modifier.weight(1f))
            Metric(stringResource(R.string.uptime), Fmt.duration(s.uptime), Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        InfoRow(stringResource(R.string.model), s.model)
        InfoRow(stringResource(R.string.firmware), s.firmware)
        MoreDetails {
            InfoRow(stringResource(R.string.hostname), s.hostname)
            InfoRow(stringResource(R.string.kernel), s.kernel)
            InfoRow("LAN", s.lanIp)
            InfoRow("SIM", s.simState)
        }
        s.update?.let {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Public, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.update_available, it), color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
