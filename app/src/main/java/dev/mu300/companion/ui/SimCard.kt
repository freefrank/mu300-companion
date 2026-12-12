package dev.mu300.companion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R

private data class SimAsk(val title: String, val text: String, val action: () -> Unit)

/**
 * SIM: the card in use and the one for the next boot, with upstream's Dual SIM controls: live switching on or off,
 * a live switch (U30 Air on OpenWrt), and the next boot's card.
 */
@Composable
fun SimCard(vm: MainViewModel, c: ControlState) {
    val st = c.sim ?: return
    var ask by remember { mutableStateOf<SimAsk?>(null) }
    val working = c.simTarget != null || c.pending.contains("sim") || st.busy

    SectionCard(stringResource(R.string.card_sim), Icons.Filled.SimCard) {
        Row(Modifier.fillMaxWidth()) {
            SimMetric(stringResource(R.string.sim_active), st.active, Modifier.weight(1f))
            SimMetric(stringResource(R.string.sim_default), st.default, Modifier.weight(1f))
        }
        when {
            c.simTarget != null -> Hint(stringResource(R.string.sim_switching, c.simTarget))
            st.busy -> Hint(stringResource(R.string.sim_busy))
        }
        st.fallback?.let { Hint(stringResource(R.string.sim_fallback, fallbackText(it))) }
        st.bootCheckLeft?.let { Hint(stringResource(R.string.sim_boot_check, it)) }

        if (st.liveSwitch) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SwitchRow(
                stringResource(R.string.sim_hot), stringResource(R.string.sim_hot_hint), st.hot, enabled = !working,
            ) { on -> vm.setSim("hot", if (on) 1 else 0) }
            if (st.hot && !st.available && !working) Hint(stringResource(R.string.sim_hot_reboot))
            val title = stringResource(R.string.sim_switch_title)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in 1..2) {
                    val text = stringResource(R.string.confirm_sim_switch, n)
                    FilledTonalButton(
                        onClick = { ask = SimAsk(title, text) { vm.switchSim(n) } },
                        enabled = !working && st.canSwitchTo(n),
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.sim_switch_to, n)) }
                }
            }
            Hint(stringResource(R.string.sim_switch_hint))
        }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in 1..2) {
                OutlinedButton(
                    onClick = { vm.setSim("default", n) },
                    enabled = !working && st.default != n,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.sim_use_at_boot, n)) }
            }
        }
        Hint(stringResource(R.string.sim_default_hint))
    }

    ask?.let { a ->
        ConfirmDialog(a.title, a.text, stringResource(R.string.ok), onConfirm = a.action, onDismiss = { ask = null })
    }
}

@Composable
private fun SimMetric(label: String, n: Int?, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            n?.let { "SIM$it" } ?: stringResource(R.string.unknown),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1,
        )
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
