package dev.mu300.companion.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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

private data class Ask(val title: String, val text: String, val action: () -> Unit)

/**
 * Cooling: the temperatures thermal-guard watches, what helps most, and the levers the panel itself offers
 * (network mode and EN-DC, charge limit, CPU low latency, Wi-Fi idle), plus a preset that leaves the network alone.
 */
@Composable
fun CoolingCard(vm: MainViewModel, s: Status?, c: ControlState) {
    var ask by remember { mutableStateOf<Ask?>(null) }
    val battery = Cooling.hasBattery(c.power) || s?.power?.present == true
    val batteryTemp = Cooling.batteryTemp(c.power)

    SectionCard(stringResource(R.string.card_cooling), Icons.Filled.AcUnit) {
        // ------------------------------------------------ temperatures and charging
        Row(Modifier.fillMaxWidth()) {
            TempMetric("SoC", s?.temps?.let { it.soc ?: it.cpu }, Cooling.SOC_WARN, Cooling.SOC_HOT, Modifier.weight(1f))
            TempMetric(stringResource(R.string.modem), s?.temps?.modem, Cooling.SOC_WARN, Cooling.SOC_HOT, Modifier.weight(1f))
            if (battery) {
                TempMetric(stringResource(R.string.card_battery), batteryTemp, Cooling.BATTERY_WARN, Cooling.BATTERY_HOT, Modifier.weight(1f))
            }
        }
        if (battery) chargingLine(s, c.power)?.let { Hint(it) }
        Hint(stringResource(R.string.cool_alarm_hint))

        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.cool_order_title), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.cool_order), style = MaterialTheme.typography.bodySmall)

        // ------------------------------------------------ network mode and EN-DC
        if (!c.lockUnavailable) {
            Divider()
            Text(stringResource(R.string.network_mode), style = MaterialTheme.typography.labelLarge)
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
            ) { m -> ask = Ask("$modeTitle: ${modeLabels[m] ?: m}", modeText) { vm.setLock("mode", m) } }

            val endcOn = if (target?.first == "endc") target.second == "on" else l?.endc == true
            val endcTitle = stringResource(R.string.endc)
            val endcText = stringResource(R.string.confirm_endc)
            SwitchRow(endcTitle, stringResource(R.string.endc_hint), endcOn, enabled = !busy && l?.endc != null) { on ->
                ask = Ask(endcTitle, endcText) { vm.setLock("endc", if (on) "on" else "off") }
            }
            when {
                c.lockNote != null -> Hint(c.lockNote)
                l == null -> Hint(stringResource(R.string.lock_reading))
                !l.known && l.busy -> Hint(stringResource(R.string.lock_reading))
                !l.known -> Row {
                    Hint(l.error ?: stringResource(R.string.lock_reading))
                    TextButton(onClick = { vm.loadLock(fresh = true) }) { Text(stringResource(R.string.retry)) }
                }
            }
            Hint(stringResource(R.string.lock_hint))
        }

        // ------------------------------------------------ charge limit
        val pw = c.power?.takeIf { it.has("conf") }
        if (battery && pw != null) {
            Divider()
            Text(stringResource(R.string.charge_limit), style = MaterialTheme.typography.labelLarge)
            val limit = Cooling.chargeLimit(pw)
            Chips(
                listOf("0" to stringResource(R.string.charge_never), "60" to "60 %", "80" to "80 %", "100" to "100 %"),
                limit?.toString(),
            ) { v -> vm.setValue("power_set", JSONObject().put("op", "set").put("key", "CHARGE_TO").put("value", v), reload = "power_get") }
            Hint(stringResource(R.string.cool_charge_hint))
        }

        // ------------------------------------------------ CPU low latency
        Cooling.lowLatency(c.cpu)?.takeIf { it.supported }?.let { ll ->
            Divider()
            SwitchRow(
                stringResource(R.string.lowlatency), stringResource(R.string.lowlatency_hint), ll.on,
                enabled = c.pending.none { it.startsWith("cpu_tune") },
            ) { on ->
                vm.setValue("cpu_tune", JSONObject().put("op", "lowlatency").put("state", if (on) "on" else "off"), reload = "cpu_get")
            }
        }

        // ------------------------------------------------ Wi-Fi idle
        if (pw != null) {
            Divider()
            val profile = Cooling.activeProfile(pw)
            NumberField(stringResource(R.string.wifi_idle), Cooling.wifiIdle(pw), 0..9999) { v ->
                vm.setValue("power_set", JSONObject().put("op", "set").put("key", "$profile.WIFI_IDLE").put("value", v.toString()), reload = "power_get")
            }
            Hint(stringResource(R.string.wifi_idle_hint, profileName(profile)))
        }

        // ------------------------------------------------ preset
        Divider()
        val plan = vm.coolPlan(s)
        val presetTitle = stringResource(R.string.cool_preset)
        val stepNames = plan.map { stepName(it) }
        val presetText = stringResource(R.string.confirm_cool_preset, stepNames.joinToString("\n") { "• $it" })
        FilledTonalButton(
            onClick = { ask = Ask(presetTitle, presetText) { vm.coolDown(plan) } },
            enabled = plan.isNotEmpty() && !c.pending.contains("cool"),
        ) { Text(presetTitle) }
        Hint(if (plan.isEmpty() && c.cpu != null) stringResource(R.string.cool_preset_done) else stringResource(R.string.cool_preset_hint))
        Hint(stringResource(R.string.txpower_hint))
    }

    ask?.let { a ->
        ConfirmDialog(a.title, a.text, stringResource(R.string.ok), onConfirm = a.action, onDismiss = { ask = null })
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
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
        Text(Fmt.temp(value), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1)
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
    val status = s?.power?.status ?: power?.optJSONObject("battery")?.str("status")
    val cap = s?.power?.capacity ?: power?.optJSONObject("battery")?.optInt("capacity")
    val base = listOfNotNull(cap?.let { "$it %" }, status).joinToString(", ").ifEmpty { null }
    return listOfNotNull(base, paused).joinToString(" · ").ifEmpty { null }
}

@Composable
private fun profileName(p: String) = when (p) {
    "battery" -> stringResource(R.string.power_battery)
    "saver" -> stringResource(R.string.power_saver)
    else -> stringResource(R.string.power_plugged)
}

@Composable
private fun stepName(st: CoolStep) = when (st) {
    CoolStep.CPU_SAVING -> stringResource(R.string.cool_step_cpu)
    CoolStep.CHARGE_80 -> stringResource(R.string.cool_step_charge)
    CoolStep.LOWLATENCY_OFF -> stringResource(R.string.cool_step_lowlat)
}
