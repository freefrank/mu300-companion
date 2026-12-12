package dev.mu300.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R

/**
 * The dual-SIM card, as the panel's Dual SIM page has it: the card in use (switched live where the device can: U30 Air
 * on OpenWrt with hot switching on) and the card for the next boot. Until sim_get has answered it holds its place.
 */
@Composable
fun SimCard(vm: MainViewModel, c: ControlState) {
    val st = c.sim
    var ask by remember { mutableStateOf<Confirm?>(null) }
    SectionCard(stringResource(R.string.card_sim), Icons.Filled.SimCard) {
        if (st == null) {
            Hint(stringResource(R.string.loading))
            return@SectionCard
        }
        val working = c.simTarget != null || c.pending.contains("sim") || st.busy
        val title = stringResource(R.string.sim_switch_title)
        val confirms = (1..2).associateWith { stringResource(R.string.confirm_sim_switch, it) }
        // with no live switch (the F50, hot switching off) the card in use only shows
        SimRow(stringResource(R.string.sim_active), c.simTarget ?: st.active, enabled = { !working && st.canSwitchTo(it) }) { n ->
            ask = Confirm(title, confirms.getValue(n)) { vm.switchSim(n) }
        }
        SimRow(stringResource(R.string.sim_default), st.default, enabled = { !working }) { n -> vm.setSim("default", n) }
        when {
            c.simTarget != null -> Hint(stringResource(R.string.sim_switching, c.simTarget))
            st.busy -> Hint(stringResource(R.string.sim_busy))
        }
        st.fallback?.let { Hint(stringResource(R.string.sim_fallback, fallbackText(it))) }
        st.bootCheckLeft?.let { Hint(stringResource(R.string.sim_boot_check, it)) }

        if (st.liveSwitch) {
            Divider()
            SwitchRow(
                stringResource(R.string.sim_hot), stringResource(R.string.sim_hot_hint), st.hot, enabled = !working,
            ) { on -> vm.setSim("hot", if (on) 1 else 0) }
            if (st.hot && !st.available && !working) Hint(stringResource(R.string.sim_hot_reboot))
        }
        Hint(stringResource(R.string.sim_default_hint))
    }

    ask?.let { a ->
        ConfirmDialog(a.title, a.text, stringResource(R.string.ok), onConfirm = a.action, onDismiss = { ask = null })
    }
}

@Composable
private fun SimRow(label: String, selected: Int?, enabled: (Int) -> Boolean, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in 1..2) {
                FilterChip(
                    selected = selected == n,
                    onClick = { if (selected != n) onSelect(n) },
                    // the selected chip stays readable while the others are locked
                    enabled = selected == n || enabled(n),
                    label = { Text("SIM$n") },
                )
            }
        }
    }
}

@Composable
private fun fallbackText(reason: String) = when (reason) {
    "no-sim" -> stringResource(R.string.sim_fb_no_sim)
    "sim-pin" -> stringResource(R.string.sim_fb_pin)
    "no-data" -> stringResource(R.string.sim_fb_no_data)
    "unconfirmed" -> stringResource(R.string.sim_fb_unconfirmed)
    else -> stringResource(R.string.sim_fb_other, reason)
}
