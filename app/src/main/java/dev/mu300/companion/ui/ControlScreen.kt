package dev.mu300.companion.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R
import dev.mu300.companion.data.Gateway
import dev.mu300.companion.data.int
import dev.mu300.companion.data.long
import dev.mu300.companion.data.str
import dev.mu300.companion.data.strings
import org.json.JSONObject

private data class Confirm(val title: String, val text: String, val action: () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlScreen(vm: MainViewModel, live: LiveState, c: ControlState, pad: PaddingValues) {
    LaunchedEffect(Unit) { vm.loadControls() }
    // the battery temperature comes with power_get only: read again while this screen is open
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            vm.reloadPower()
        }
    }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val s = live.status
    val ctx = LocalContext.current
    val warnCut = stringResource(R.string.confirm_cut_link)

    LazyColumn(
        contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = CardSpacing,
    ) {
        // a slot of fixed height: the cards below must not move while the settings load (a tap would land elsewhere)
        item {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(4.dp)) {
                if (c.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        c.loadError?.let { err ->
            item {
                SectionCard(stringResource(R.string.controls_failed), Icons.Filled.NetworkCheck) {
                    Text(err, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = vm::loadControls) { Text(stringResource(R.string.retry)) }
                }
            }
        }

        // ---------------------------------------------------------- quick toggles
        item {
            SectionCard(stringResource(R.string.card_quick), Icons.Filled.ToggleOn) {
                // the requested state shows at once; the device's own state takes over when it reports it
                fun shown(k: String) = c.optimistic[k] ?: (vm.actual(k, s) == true)
                fun busy(k: String) = s == null || c.pending.contains(k) || c.optimistic.containsKey(k) ||
                    vm.actual(k, s) == null
                @Composable
                fun QuickSwitch(k: String, title: String, sub: String?, cuts: Boolean) {
                    SwitchRow(title, if (c.optimistic.containsKey(k)) stringResource(R.string.msg_applying) else sub, shown(k), enabled = !busy(k)) { on ->
                        if (on || !cuts) vm.toggle(k, on) else confirm = Confirm(title, warnCut) { vm.toggle(k, false) }
                    }
                }
                QuickSwitch("data", stringResource(R.string.mobile_data), stringResource(R.string.mobile_data_hint), cuts = true)
                QuickSwitch("wifi", stringResource(R.string.hotspot), s?.wifi?.ssid, cuts = true)
                QuickSwitch(
                    "roaming", stringResource(R.string.roaming),
                    if (s?.wan?.roamingHeld == true) stringResource(R.string.roaming_held) else null, cuts = false,
                )
                QuickSwitch("radio", stringResource(R.string.radio), stringResource(R.string.radio_hint), cuts = true)
            }
        }

        // ---------------------------------------------------------- SIM
        if (c.sim != null) item { SimCard(vm, c) }

        // ---------------------------------------------------------- cooling
        item { CoolingCard(vm, s, c) }

        // ---------------------------------------------------------- hotspot settings
        c.wifi?.let { w ->
            item {
                var ssid by rememberSaveable(w.ssid) { mutableStateOf(w.ssid) }
                var key by rememberSaveable(w.key) { mutableStateOf("") }
                val title = stringResource(R.string.card_hotspot)
                val text = stringResource(R.string.confirm_wifi_change)
                SectionCard(title, Icons.Filled.Wifi) {
                    OutlinedTextField(
                        ssid, { ssid = it }, label = { Text("SSID") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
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
                        onClick = { confirm = Confirm(title, text) { vm.setWifi(ssid.trim(), key) } },
                        enabled = valid && !c.pending.contains("wifi_cfg") && (ssid != w.ssid || key.isNotEmpty()),
                    ) { Text(stringResource(R.string.apply)) }
                }
            }
        }

        // ---------------------------------------------------------- CPU profile
        c.cpu?.str("profile")?.let { current ->
            item {
                SectionCard(stringResource(R.string.card_cpu), Icons.Filled.DeveloperBoard) {
                    Chips(
                        listOf(
                            "saving" to stringResource(R.string.cpu_saving),
                            "balanced" to stringResource(R.string.cpu_balanced),
                            "performance" to stringResource(R.string.cpu_performance),
                        ),
                        current,
                    ) { p -> vm.setValue("cpu_set", JSONObject().put("profile", p), reload = "cpu_get") }
                    Hint(stringResource(R.string.cpu_hint))
                }
            }
        }

        // ---------------------------------------------------------- power profile
        c.power?.takeIf { it.has("conf") }?.let { pw ->
            item {
                val conf = pw.optJSONObject("conf") ?: JSONObject()
                SectionCard(stringResource(R.string.card_power), Icons.Filled.Bolt) {
                    Text(stringResource(R.string.power_profile), style = MaterialTheme.typography.labelLarge)
                    Chips(
                        listOf(
                            "auto" to stringResource(R.string.power_auto),
                            "plugged" to stringResource(R.string.power_plugged),
                            "battery" to stringResource(R.string.power_battery),
                            "saver" to stringResource(R.string.power_saver),
                        ),
                        conf.str("PROFILE") ?: "auto",
                    ) { p -> vm.setValue("power_set", JSONObject().put("op", "set").put("key", "PROFILE").put("value", p), reload = "power_get") }
                    pw.str("profile")?.let { Hint(stringResource(R.string.power_active, it)) }
                    if (s?.power?.present == true) {
                        NumberField(
                            stringResource(R.string.charge_limit), conf.int("CHARGE_TO") ?: 100, 0..100,
                        ) { v -> vm.setValue("power_set", JSONObject().put("op", "set").put("key", "CHARGE_TO").put("value", v.toString()), reload = "power_get") }
                        Hint(stringResource(R.string.charge_limit_hint))
                    }
                }
            }
        }

        // ---------------------------------------------------------- network tweaks
        if (c.ttl != null || c.tcp != null) {
            item {
                SectionCard(stringResource(R.string.card_network), Icons.Filled.NetworkCheck) {
                    c.ttl?.takeIf { it.optInt("ok", 1) == 1 }?.let { t ->
                        val enabled = t.optBoolean("enabled") || t.optInt("enabled") == 1
                        NumberField(
                            stringResource(R.string.ttl), if (enabled) t.int("value") else null, 1..255,
                            placeholder = stringResource(R.string.off),
                            extra = {
                                OutlinedButton(onClick = { vm.setValue("ttl_set", JSONObject().put("value", "off"), reload = "ttl_get") }, enabled = enabled) {
                                    Text(stringResource(R.string.off))
                                }
                            },
                        ) { v -> vm.setValue("ttl_set", JSONObject().put("value", v.toString()), reload = "ttl_get") }
                        Hint(stringResource(R.string.ttl_hint))
                    }
                    c.tcp?.takeIf { it.optInt("ok", 1) == 1 && it.optInt("supported", 1) != 0 }?.let { t ->
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.tcp_cc), style = MaterialTheme.typography.labelLarge)
                        val offered = listOf("default") + t.optJSONArray("offered").strings().filter { it == "cubic" || it == "bbr" }
                        Chips(
                            offered.distinct().map { it to if (it == "default") stringResource(R.string.tcp_default) else it },
                            t.str("saved") ?: "default",
                        ) { v -> vm.setValue("tcp_set", JSONObject().put("value", v), reload = "tcp_get") }
                        t.str("current")?.let { Hint(stringResource(R.string.tcp_current, it)) }
                    }
                }
            }
        }

        // ---------------------------------------------------------- data usage plan
        c.traffic?.takeIf { it.optInt("ok", 1) == 1 && it.has("cycle") }?.let { t ->
            item {
                val cap = t.optJSONObject("cap") ?: JSONObject()
                SectionCard(stringResource(R.string.card_traffic_plan), Icons.Filled.DataUsage) {
                    NumberField(stringResource(R.string.reset_day), t.int("reset_day"), 1..31) { v ->
                        vm.setValue("traffic_set", JSONObject().put("op", "reset_day").put("value", v.toString()), reload = "traffic_get")
                    }
                    val capGb = cap.long("bytes")?.takeIf { it > 0 }?.let { it.toDouble() / GB }
                    DecimalField(stringResource(R.string.monthly_cap_gb), capGb, 100000.0, placeholder = stringResource(R.string.none)) { v ->
                        vm.setValue("traffic_set", JSONObject().put("op", "cap").put("value", (v * GB).toLong().toString()), reload = "traffic_get")
                    }
                    NumberField(stringResource(R.string.warn_at), cap.int("warn"), 1..100) { v ->
                        vm.setValue("traffic_set", JSONObject().put("op", "warn").put("value", v.toString()), reload = "traffic_get")
                    }
                    val cut = cap.optBoolean("cut") || cap.optInt("cut") == 1
                    SwitchRow(stringResource(R.string.cut_at_cap), stringResource(R.string.cut_at_cap_hint), cut) { on ->
                        vm.setValue("traffic_set", JSONObject().put("op", "cut").put("value", if (on) "on" else "off"), reload = "traffic_get")
                    }
                }
            }
        }

        // ---------------------------------------------------------- LEDs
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

        // ---------------------------------------------------------- device
        item {
            val reboot = stringResource(R.string.reboot)
            val modemReset = stringResource(R.string.modem_reset)
            val poweroff = stringResource(R.string.poweroff)
            SectionCard(stringResource(R.string.card_device), Icons.Filled.PowerSettingsNew) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { confirm = Confirm(modemReset, warnCut) { vm.act("modem-reset", null) } }) { Text(modemReset) }
                    OutlinedButton(onClick = { confirm = Confirm(reboot, warnCut) { vm.act("reboot", null) } }) { Text(reboot) }
                    OutlinedButton(onClick = {
                        confirm = Confirm(poweroff, ctx.getString(R.string.confirm_poweroff)) { vm.act("poweroff", null) }
                    }) { Text(poweroff) }
                }
                Spacer(Modifier.height(8.dp))
                vm.credentials?.let { cr ->
                    FilledTonalButton(onClick = {
                        try {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Gateway.baseUrl(cr) + "/cgi-bin/luci/")))
                        } catch (e: android.content.ActivityNotFoundException) {
                            android.widget.Toast.makeText(ctx, R.string.err_no_browser, android.widget.Toast.LENGTH_LONG).show()
                        }
                    }) {
                        androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.OpenInNew, null)
                        Spacer(Modifier.padding(4.dp))
                        Text(stringResource(R.string.open_web_panel))
                    }
                }
            }
        }
    }

    confirm?.let { cf ->
        ConfirmDialog(cf.title, cf.text, stringResource(R.string.ok), onConfirm = cf.action, onDismiss = { confirm = null })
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Chips(options: List<Pair<String, String>>, selected: String?, enabled: Boolean = true, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (k, label) ->
            FilterChip(selected = k == selected, onClick = { if (k != selected) onSelect(k) }, label = { Text(label) }, enabled = enabled)
        }
    }
}

@Composable
internal fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** A size in GB with decimals ("2.5"); [current] in GB. */
@Composable
private fun DecimalField(label: String, current: Double?, max: Double, placeholder: String? = null, onSave: (Double) -> Unit) {
    val shownNow = current?.let { java.math.BigDecimal(it).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() } ?: ""
    var text by rememberSaveable(current) { mutableStateOf(shownNow) }
    val v = text.replace(',', '.').toDoubleOrNull()
    val valid = v != null && v >= 0 && v <= max
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        OutlinedTextField(
            text, { t -> text = t.filter { it.isDigit() || it == '.' || it == ',' }.take(10) },
            label = { Text(label) },
            placeholder = placeholder?.let { { Text(it) } },
            singleLine = true,
            isError = text.isNotEmpty() && !valid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.padding(4.dp))
        FilledTonalButton(onClick = { v?.let(onSave) }, enabled = valid && text != shownNow) { Text(stringResource(R.string.save)) }
    }
}

@Composable
internal fun NumberField(
    label: String,
    current: Int?,
    range: IntRange,
    placeholder: String? = null,
    extra: (@Composable () -> Unit)? = null,
    onSave: (Int) -> Unit,
) {
    var text by rememberSaveable(current) { mutableStateOf(current?.toString() ?: "") }
    val v = text.toIntOrNull()
    val valid = v != null && v in range
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it.filter(Char::isDigit).take(6) },
            label = { Text(label) },
            placeholder = placeholder?.let { { Text(it) } },
            singleLine = true,
            isError = text.isNotEmpty() && !valid,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.padding(4.dp))
        FilledTonalButton(onClick = { v?.let(onSave) }, enabled = valid && v != current) { Text(stringResource(R.string.save)) }
        extra?.let { Spacer(Modifier.padding(2.dp)); it() }
    }
}
