package dev.mu300.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R
import dev.mu300.companion.data.Cooling
import dev.mu300.companion.data.Fmt
import dev.mu300.companion.data.Status
import dev.mu300.companion.data.str
import org.json.JSONObject

/** Power and heat: the temperatures with the cooling preset, the power profile and charge limit, the CPU. */
internal fun LazyListScope.power(vm: MainViewModel, live: LiveState, c: ControlState, ask: (Confirm) -> Unit) {
    item { HeatCard(vm, live.status, c, ask) }
    c.power?.takeIf { it.has("conf") }?.let { pw -> item { PowerCard(vm, live.status, c, pw) } }
    c.cpu?.str("profile")?.let { profile -> item { CpuCard(vm, c, profile) } }
}

@Composable
private fun HeatCard(vm: MainViewModel, s: Status?, c: ControlState, ask: (Confirm) -> Unit) {
    val battery = Cooling.hasBattery(c.power) || s?.power?.present == true
    SectionCard(stringResource(R.string.card_temps), Icons.Filled.AcUnit) {
        Row(Modifier.fillMaxWidth()) {
            TempMetric("SoC", s?.temps?.let { it.soc ?: it.cpu }, Cooling.SOC_WARN, Cooling.SOC_HOT, Modifier.weight(1f))
            TempMetric(stringResource(R.string.modem), s?.temps?.modem, Cooling.SOC_WARN, Cooling.SOC_HOT, Modifier.weight(1f))
            if (battery) {
                TempMetric(
                    stringResource(R.string.card_battery), Cooling.batteryTemp(c.power),
                    Cooling.BATTERY_WARN, Cooling.BATTERY_HOT, Modifier.weight(1f),
                )
            }
        }
        if (battery) chargingLine(s, c.power)?.let { Hint(it) }
        Hint(stringResource(R.string.cool_tip))
        Spacer(Modifier.height(8.dp))
        val plan = vm.coolPlan(s)
        val title = stringResource(R.string.cool_preset)
        val text = stringResource(R.string.confirm_cool_preset, plan.map { stepName(it) }.joinToString("\n") { "• $it" })
        FilledTonalButton(
            onClick = { ask(Confirm(title, text) { vm.coolDown(plan) }) },
            enabled = plan.isNotEmpty() && !c.pending.contains("cool"),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(title) }
        Hint(stringResource(if (plan.isEmpty() && c.cpu != null) R.string.cool_preset_done else R.string.cool_preset_hint))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerCard(vm: MainViewModel, s: Status?, c: ControlState, pw: JSONObject) {
    val conf = pw.optJSONObject("conf") ?: JSONObject()
    fun set(key: String, v: String) =
        vm.setValue("power_set", JSONObject().put("op", "set").put("key", key).put("value", v), reload = "power_get")
    SectionCard(stringResource(R.string.card_power), Icons.Filled.BatteryChargingFull) {
        Label(stringResource(R.string.power_profile))
        Chips(
            listOf(
                "auto" to stringResource(R.string.power_auto),
                "plugged" to stringResource(R.string.power_plugged),
                "battery" to stringResource(R.string.power_battery),
                "saver" to stringResource(R.string.power_saver),
            ),
            conf.str("PROFILE") ?: "auto",
        ) { set("PROFILE", it) }
        pw.str("profile")?.let { Hint(stringResource(R.string.power_active, profileName(it))) }

        if (Cooling.hasBattery(c.power) || s?.power?.present == true) {
            Divider()
            Label(stringResource(R.string.charge_limit))
            val limit = Cooling.chargeLimit(pw)
            val presets = listOf(0, 60, 80, 100)
            var custom by remember { mutableStateOf(false) }
            val customOn = limit != null && limit !in presets
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { v ->
                    FilterChip(
                        selected = limit == v, onClick = { if (limit != v) set("CHARGE_TO", v.toString()) },
                        label = { Text(if (v == 0) stringResource(R.string.charge_never) else "$v %") },
                    )
                }
                // any other limit (also one set in the web panel)
                FilterChip(
                    selected = customOn, onClick = { custom = true },
                    label = { Text(if (customOn) "$limit %" else stringResource(R.string.charge_custom)) },
                )
            }
            if (custom) {
                NumberDialog(
                    stringResource(R.string.charge_limit), limit?.toString() ?: "",
                    check = { it.toIntOrNull() in 0..100 }, onSave = { set("CHARGE_TO", it) }, onClose = { custom = false },
                )
            }
            Hint(stringResource(R.string.cool_charge_hint))
        }
    }
}

@Composable
private fun CpuCard(vm: MainViewModel, c: ControlState, profile: String) {
    SectionCard(stringResource(R.string.card_cpu), Icons.Filled.DeveloperBoard) {
        Chips(
            listOf(
                "saving" to stringResource(R.string.cpu_saving),
                "balanced" to stringResource(R.string.cpu_balanced),
                "performance" to stringResource(R.string.cpu_performance),
            ),
            profile,
        ) { p -> vm.setValue("cpu_set", JSONObject().put("profile", p), reload = "cpu_get") }
        Hint(stringResource(R.string.cpu_hint))
        Cooling.lowLatency(c.cpu)?.takeIf { it.supported }?.let { ll ->
            Divider()
            SwitchRow(
                stringResource(R.string.lowlatency), stringResource(R.string.lowlatency_hint), ll.on,
                enabled = c.pending.none { it.startsWith("cpu_tune") },
            ) { on ->
                vm.setValue("cpu_tune", JSONObject().put("op", "lowlatency").put("state", if (on) "on" else "off"), reload = "cpu_get")
            }
        }
    }
}

/** The network mode and EN-DC, kept in the modem. */
@Composable
internal fun ModeCard(vm: MainViewModel, c: ControlState, ask: (Confirm) -> Unit) {
    SectionCard(stringResource(R.string.network_mode), Icons.Filled.SignalCellularAlt) {
        val l = c.lock
        val target = c.lockTarget
        val busy = target != null || l?.known != true
        val modeLabels = mapOf(
            "auto" to stringResource(R.string.mode_auto),
            "auto152" to stringResource(R.string.mode_auto152),
            "4g" to stringResource(R.string.mode_4g),
            "sa" to "5G SA",
            "nsa" to "5G NSA",
        )
        val modeTitle = stringResource(R.string.network_mode)
        val modeText = stringResource(R.string.confirm_mode)
        Chips(
            Cooling.MODES.map { it to (modeLabels[it] ?: it) },
            if (target?.first == "mode") target.second else l?.mode,
            enabled = !busy,
        ) { m -> ask(Confirm("$modeTitle: ${modeLabels[m] ?: m}", modeText) { vm.setLock("mode", m) }) }

        val endcOn = if (target?.first == "endc") target.second == "on" else l?.endc == true
        val endcTitle = stringResource(R.string.endc)
        val endcText = stringResource(R.string.confirm_endc)
        SwitchRow(endcTitle, stringResource(R.string.endc_hint), endcOn, enabled = !busy && l?.endc != null) { on ->
            ask(Confirm(endcTitle, endcText) { vm.setLock("endc", if (on) "on" else "off") })
        }
        when {
            c.lockNote != null -> Hint(c.lockNote)
            l == null -> Hint(stringResource(R.string.lock_reading))
            !l.known && l.busy -> Hint(stringResource(R.string.lock_reading))
            !l.known -> Row {
                Hint(l.error ?: stringResource(R.string.lock_reading))
                TextButton(onClick = { vm.loadLock(fresh = true) }) { Text(stringResource(R.string.retry)) }
            }
            else -> Hint(stringResource(R.string.lock_hint))
        }
    }
}

@Composable
private fun TempMetric(label: String, value: Double?, warn: Double, hot: Double, modifier: Modifier) {
    val color = when {
        value == null -> MaterialTheme.colorScheme.onSurface
        value >= hot -> MaterialTheme.colorScheme.error
        value >= warn -> WarnColor
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(Fmt.temp(value), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
    }
}

private val WarnColor = Color(0xFFE08A00)

@Composable
private fun chargingLine(s: Status?, power: JSONObject?): String? {
    val paused = when (power?.str("charge_off")) {
        "temp" -> stringResource(R.string.charge_paused_temp)
        "limit" -> stringResource(R.string.charge_paused_limit)
        "manual" -> stringResource(R.string.charge_paused_manual)
        else -> null
    }
    val status = batteryWord(s?.power?.status ?: power?.optJSONObject("battery")?.str("status"))
    val cap = s?.power?.capacity ?: power?.optJSONObject("battery")?.optInt("capacity")
    val base = listOfNotNull(cap?.let { "$it %" }, status).joinToString(", ").ifEmpty { null }
    return listOfNotNull(base, paused).joinToString(" · ").ifEmpty { null }
}

@Composable
private fun batteryWord(s: String?): String? = when (s?.lowercase()) {
    null -> null
    "charging" -> stringResource(R.string.bat_charging)
    "discharging" -> stringResource(R.string.bat_discharging)
    "full" -> stringResource(R.string.bat_full)
    "not charging" -> stringResource(R.string.bat_not_charging)
    else -> s
}

@Composable
private fun stepName(st: CoolStep) = when (st) {
    CoolStep.CPU_SAVING -> stringResource(R.string.cool_step_cpu)
    CoolStep.CHARGE_80 -> stringResource(R.string.cool_step_charge)
    CoolStep.LOWLATENCY_OFF -> stringResource(R.string.cool_step_lowlat)
}
