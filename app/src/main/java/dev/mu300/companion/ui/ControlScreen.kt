package dev.mu300.companion.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R
import dev.mu300.companion.data.Cooling
import dev.mu300.companion.data.Gateway
import dev.mu300.companion.data.Status
import dev.mu300.companion.data.WifiBand
import dev.mu300.companion.data.WifiChannels
import dev.mu300.companion.data.WifiConfig
import dev.mu300.companion.data.int
import dev.mu300.companion.data.long
import dev.mu300.companion.data.str
import dev.mu300.companion.data.strings
import org.json.JSONObject

internal data class Confirm(val title: String, val text: String, val action: () -> Unit)

/**
 * The quick switches stay on top; everything else is split into four sections (cellular, Wi-Fi, power and heat,
 * device), so each section fits on about one screen.
 */
@Composable
fun ControlScreen(vm: MainViewModel, live: LiveState, c: ControlState, pad: PaddingValues, section: Int, onSection: (Int) -> Unit) {
    LaunchedEffect(Unit) { vm.loadControls() }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val ask: (Confirm) -> Unit = { confirm = it }
    var bands by rememberSaveable { mutableStateOf(false) }
    if (bands) {
        BandsScreen(vm, c, pad, onBack = { bands = false })
        return
    }

    Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
        QuickTiles(vm, live, c, ask)
        // a slot of fixed height: nothing below may move while the settings load (a tap would land elsewhere)
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (c.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        TabRow(selectedTabIndex = section) {
            listOf(R.string.section_cellular, R.string.section_wifi, R.string.section_power, R.string.card_device)
                .forEachIndexed { i, label ->
                    Tab(selected = section == i, onClick = { onSection(i) }, text = { Text(stringResource(label), maxLines = 1) })
                }
        }
        // each section opens at its top, not at the scroll position of the one before
        key(section) { LazyColumn(
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, pad.calculateBottomPadding() + 16.dp),
            verticalArrangement = CardSpacing,
            modifier = Modifier.fillMaxSize(),
        ) {
            c.loadError?.let { err ->
                item {
                    SectionCard(stringResource(R.string.controls_failed), Icons.Filled.NetworkCheck) {
                        Text(err, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(onClick = vm::loadControls) { Text(stringResource(R.string.retry)) }
                    }
                }
            }
            when (section) {
                0 -> cellular(vm, c, ask, onBands = { bands = true })
                1 -> wifi(vm, live.status, c, ask)
                2 -> power(vm, live, c, ask)
                else -> device(vm, c, ask)
            }
        } }
    }

    confirm?.let { cf ->
        ConfirmDialog(cf.title, cf.text, stringResource(R.string.ok), onConfirm = cf.action, onDismiss = { confirm = null })
    }
}

@Composable
private fun QuickTiles(vm: MainViewModel, live: LiveState, c: ControlState, ask: (Confirm) -> Unit) {
    val s = live.status
    val warnCut = stringResource(R.string.confirm_cut_link)
    Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable
            fun Tile(k: String, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, name: String, cuts: Boolean) {
                // the requested state shows at once; the device's own state takes over when it reports it
                val on = c.optimistic[k] ?: (vm.actual(k, s) == true)
                val busy = s == null || c.pending.contains(k) || c.optimistic.containsKey(k) || vm.actual(k, s) == null
                QuickTile(icon, label, on, busy, Modifier.weight(1f)) {
                    if (!on || !cuts) vm.toggle(k, !on) else ask(Confirm(name, warnCut) { vm.toggle(k, false) })
                }
            }
            Tile("data", Icons.Filled.SwapVert, stringResource(R.string.tile_data), stringResource(R.string.mobile_data), cuts = true)
            Tile("wifi", Icons.Filled.Wifi, stringResource(R.string.tile_wifi), stringResource(R.string.hotspot), cuts = true)
            Tile("roaming", Icons.Filled.TravelExplore, stringResource(R.string.tile_roaming), stringResource(R.string.tile_roaming), cuts = false)
            Tile("radio", Icons.Filled.CellTower, stringResource(R.string.tile_radio), stringResource(R.string.tile_radio), cuts = true)
        }
        if (s?.wan?.roamingHeld == true) Hint(stringResource(R.string.roaming_held))
    }
}

// ------------------------------------------------------------------ cellular

private fun LazyListScope.cellular(vm: MainViewModel, c: ControlState, ask: (Confirm) -> Unit, onBands: () -> Unit) {
    if (!c.lockUnavailable) {
        item { ModeCard(vm, c, ask) }
        item { BandsEntry(c, onBands) }
    }
    // until sim_get has answered the card holds its place, so the card below does not jump
    if (c.sim != null || !c.simRead) item { SimCard(vm, c) }
    if (c.ttl != null || c.tcp != null) item { TweaksCard(vm, c) }
}

@Composable
private fun TweaksCard(vm: MainViewModel, c: ControlState) {
    SectionCard(stringResource(R.string.card_network), Icons.Filled.Tune) {
        c.ttl?.takeIf { it.optInt("ok", 1) == 1 }?.let { t ->
            val enabled = t.optBoolean("enabled") || t.optInt("enabled") == 1
            val value = if (enabled) t.int("value") else null
            val off = stringResource(R.string.off)
            NumberSetting(
                stringResource(R.string.ttl), value?.toString() ?: off, value?.toString() ?: "",
                hint = stringResource(R.string.ttl_hint),
                neutral = if (enabled) off to { vm.setValue("ttl_set", JSONObject().put("value", "off"), reload = "ttl_get") } else null,
                check = { it.toIntOrNull() in 1..255 },
            ) { v -> vm.setValue("ttl_set", JSONObject().put("value", v), reload = "ttl_get") }
        }
        c.tcp?.takeIf { it.optInt("ok", 1) == 1 && it.optInt("supported", 1) != 0 }?.let { t ->
            Label(stringResource(R.string.tcp_cc))
            val offered = listOf("default") + t.optJSONArray("offered").strings().filter { it == "cubic" || it == "bbr" }
            Chips(
                offered.distinct().map { it to if (it == "default") stringResource(R.string.tcp_default) else it },
                t.str("saved") ?: "default",
            ) { v -> vm.setValue("tcp_set", JSONObject().put("value", v), reload = "tcp_get") }
            t.str("current")?.let { Hint(stringResource(R.string.tcp_current, it)) }
        }
    }
}

// ------------------------------------------------------------------ Wi-Fi

private fun LazyListScope.wifi(vm: MainViewModel, s: Status?, c: ControlState, ask: (Confirm) -> Unit) {
    c.wifi?.takeIf { it.radio != null }?.let { w -> item { WifiBandCard(vm, s, c, w, ask) } }
    c.wifi?.let { w -> item { HotspotCard(vm, c, w, ask) } }
    c.power?.takeIf { it.has("conf") }?.let { pw ->
        item {
            SectionCard(stringResource(R.string.card_wifi_power), Icons.Filled.PowerSettingsNew) {
                val profile = Cooling.activeProfile(pw)
                val idle = Cooling.wifiIdle(pw)
                NumberSetting(
                    stringResource(R.string.wifi_idle),
                    when (idle) { null -> "--"; 0 -> stringResource(R.string.never); else -> stringResource(R.string.minutes_n, idle) },
                    idle?.toString() ?: "",
                    hint = stringResource(R.string.wifi_idle_hint, profileName(profile)),
                    check = { it.toIntOrNull() in 0..9999 },
                ) { v ->
                    vm.setValue("power_set", JSONObject().put("op", "set").put("key", "$profile.WIFI_IDLE").put("value", v), reload = "power_get")
                }
            }
        }
    }
}

/** The hotspot's band: one at a time on this chip. */
@Composable
private fun WifiBandCard(vm: MainViewModel, s: Status?, c: ControlState, w: WifiConfig, ask: (Confirm) -> Unit) {
    // the status follows a change made elsewhere too (the U30 Air's Wi-Fi key)
    val now = WifiBand.of(s?.wifi?.band) ?: w.band
    val title = stringResource(R.string.wifi_band)
    val text = stringResource(R.string.confirm_wifi_band)
    SectionCard(title, Icons.Filled.Wifi) {
        val has5 = WifiChannels.change(WifiBand.GHZ5, w.country) != null
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WifiBand.entries.forEach { b ->
                FilterChip(
                    selected = (c.wifiBandTarget ?: now) == b,
                    onClick = { if (b != now) ask(Confirm("$title: ${b.label}", text) { vm.setWifiBand(b) }) },
                    label = { Text(b.label) },
                    enabled = !w.shared && "wifi_cfg" !in c.pending && (b == WifiBand.GHZ24 || has5),
                )
            }
        }
        val running = s?.wifi?.takeIf { it.up && c.wifiBandTarget == null }
        when {
            c.wifiBandTarget != null -> Hint(stringResource(R.string.wifi_band_changing))
            w.shared -> Hint(stringResource(R.string.wifi_band_shared))
            !has5 -> Hint(stringResource(R.string.wifi_band_no5, w.country ?: WifiChannels.DEFAULT_COUNTRY))
            running?.channel != null -> Hint(
                stringResource(R.string.wifi_band_hint) + "\n" +
                    listOfNotNull(stringResource(R.string.channel) + " " + running.channel, running.width).joinToString(" · "),
            )
            else -> Hint(stringResource(R.string.wifi_band_hint))
        }
    }
}

@Composable
private fun HotspotCard(vm: MainViewModel, c: ControlState, w: WifiConfig, ask: (Confirm) -> Unit) {
    var ssid by rememberSaveable(w.ssid) { mutableStateOf(w.ssid) }
    var key by rememberSaveable(w.key) { mutableStateOf("") }
    val title = stringResource(R.string.card_hotspot)
    val text = stringResource(R.string.confirm_wifi_change)
    SectionCard(title, Icons.Filled.Wifi) {
        OutlinedTextField(ssid, { ssid = it }, label = { Text("SSID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        // an open network has no password to change
        val open = w.encryption == null || w.encryption == "none" || w.encryption.startsWith("owe")
        if (!open) {
            OutlinedTextField(
                key, { key = it }, label = { Text(stringResource(R.string.wifi_password_new)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = { Text(stringResource(R.string.wifi_password_hint, w.encryption ?: "--")) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Hint(stringResource(R.string.wifi_open))
        }
        val valid = ssid.isNotBlank() && ssid.toByteArray().size <= 32 && (key.isEmpty() || key.length in 8..63)
        FilledTonalButton(
            onClick = { ask(Confirm(title, text) { vm.setWifi(ssid.trim(), key) }) },
            enabled = valid && !c.pending.contains("wifi_cfg") && (ssid != w.ssid || key.isNotEmpty()),
        ) { Text(stringResource(R.string.apply)) }
    }
}

// ------------------------------------------------------------------ device

private fun LazyListScope.device(vm: MainViewModel, c: ControlState, ask: (Confirm) -> Unit) {
    c.traffic?.takeIf { it.optInt("ok", 1) == 1 && it.has("cycle") }?.let { t -> item { PlanCard(vm, t) } }
    c.led?.takeIf { it.optInt("ok") == 1 }?.let { l ->
        item {
            SectionCard(stringResource(R.string.card_leds), Icons.Filled.Lightbulb) {
                l.optJSONArray("lamps").strings().filter { it in LAMPS }.forEach { lamp ->
                    val on = l.optBoolean(lamp) || l.optInt(lamp) == 1
                    SwitchRow(lampName(lamp), null, on) { v ->
                        vm.setValue("led_set", JSONObject().put("key", lamp).put("value", if (v) "1" else "0"), reload = "led_get")
                    }
                }
            }
        }
    }
    item { DeviceCard(vm, ask) }
}

@Composable
private fun PlanCard(vm: MainViewModel, t: JSONObject) {
    val cap = t.optJSONObject("cap") ?: JSONObject()
    fun set(op: String, v: String) = vm.setValue("traffic_set", JSONObject().put("op", op).put("value", v), reload = "traffic_get")
    SectionCard(stringResource(R.string.card_traffic_plan), Icons.Filled.DataUsage) {
        val day = t.int("reset_day")
        NumberSetting(
            stringResource(R.string.reset_day), day?.toString() ?: "--", day?.toString() ?: "",
            check = { it.toIntOrNull() in 1..31 },
        ) { set("reset_day", it) }
        val capGb = cap.long("bytes")?.takeIf { it > 0 }?.let { it.toDouble() / GB }
        val capText = capGb?.let { java.math.BigDecimal(it).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() }
        NumberSetting(
            stringResource(R.string.monthly_cap_gb), capText?.let { "$it GB" } ?: stringResource(R.string.none), capText ?: "",
            decimal = true,
            check = { it.replace(',', '.').toDoubleOrNull()?.let { v -> v in 0.0..100000.0 } == true },
        ) { v -> set("cap", (v.toDouble() * GB).toLong().toString()) }
        val warn = cap.int("warn")
        NumberSetting(
            stringResource(R.string.warn_at), warn?.let { "$it %" } ?: "--", warn?.toString() ?: "",
            check = { it.toIntOrNull() in 1..100 },
        ) { set("warn", it) }
        val cut = cap.optBoolean("cut") || cap.optInt("cut") == 1
        SwitchRow(stringResource(R.string.cut_at_cap), stringResource(R.string.cut_at_cap_hint), cut) { on ->
            set("cut", if (on) "on" else "off")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceCard(vm: MainViewModel, ask: (Confirm) -> Unit) {
    val ctx = LocalContext.current
    val warnCut = stringResource(R.string.confirm_cut_link)
    val reboot = stringResource(R.string.reboot)
    val modemReset = stringResource(R.string.modem_reset)
    val poweroff = stringResource(R.string.poweroff)
    SectionCard(stringResource(R.string.card_device), Icons.Filled.PowerSettingsNew) {
        vm.credentials?.let { cr ->
            FilledTonalButton(onClick = {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Gateway.baseUrl(cr) + "/cgi-bin/luci/")))
                } catch (e: android.content.ActivityNotFoundException) {
                    android.widget.Toast.makeText(ctx, R.string.err_no_browser, android.widget.Toast.LENGTH_LONG).show()
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.open_web_panel))
            }
        }
        Divider()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { ask(Confirm(modemReset, warnCut) { vm.act("modem-reset", null) }) }) { Text(modemReset) }
            OutlinedButton(onClick = { ask(Confirm(reboot, warnCut) { vm.act("reboot", null) }) }) { Text(reboot) }
            OutlinedButton(onClick = {
                ask(Confirm(poweroff, ctx.getString(R.string.confirm_poweroff)) { vm.act("poweroff", null) })
            }) { Text(poweroff, color = MaterialTheme.colorScheme.error) }
        }
    }
}

private const val GB = 1024L * 1024 * 1024
private val LAMPS = setOf("network", "wifi", "battery")

@Composable
private fun lampName(l: String) = when (l) {
    "network" -> stringResource(R.string.led_network)
    "wifi" -> stringResource(R.string.led_wifi)
    "battery" -> stringResource(R.string.led_battery)
    else -> l
}

@Composable
internal fun profileName(p: String) = when (p) {
    "battery" -> stringResource(R.string.power_battery)
    "saver" -> stringResource(R.string.power_saver)
    else -> stringResource(R.string.power_plugged)
}
