package dev.mu300.companion.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Recommend
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R
import dev.mu300.companion.data.BandAdvice
import dev.mu300.companion.data.BandReading
import dev.mu300.companion.data.Bands
import dev.mu300.companion.data.Fmt
import dev.mu300.companion.data.LockState
import dev.mu300.companion.data.Radio
import dev.mu300.companion.data.RadioCell
import dev.mu300.companion.data.Rat

/** The row on Control > Cellular that opens [BandsScreen], with the locks in force. */
@Composable
internal fun BandsEntry(c: ControlState, onOpen: () -> Unit) {
    val auto = stringResource(R.string.mode_auto)
    val l = c.lock?.takeIf { it.known }
    val summary = if (l == null) stringResource(R.string.bands_entry_hint) else listOfNotNull(
        "5G: " + l.nrLocked.let { if (it.isEmpty()) auto else Rat.NR.bands(it) },
        "LTE: " + l.lteLocked.let { if (it.isEmpty()) auto else Rat.LTE.bands(it) },
        if (l.cells.isEmpty()) null else stringResource(R.string.cells_locked_n, l.cells.size),
    ).joinToString(" · ")
    SectionCard(
        stringResource(R.string.bands_title), Icons.Filled.CellTower,
        modifier = Modifier.clip(CardDefaults.shape).clickable(onClick = onOpen),
        trailing = { Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Band recommendation, band locks and cell locks: a page of its own, as each change restarts the radio. */
@Composable
internal fun BandsScreen(vm: MainViewModel, c: ControlState, pad: PaddingValues, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val ask: (Confirm) -> Unit = { confirm = it }
    val l = c.lock?.takeIf { it.known }
    val blocked = lockBlocked(c)
    val enabled = l != null && blocked == null && c.lockTarget == null
    // on SIM2 the backend takes the 5G locks at most
    val sim2 = c.sim?.active == 2
    val enabledFor: (Rat) -> Boolean = { enabled && (!sim2 || it == Rat.NR) }

    Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.bands_title), style = MaterialTheme.typography.titleLarge)
        }
        // a slot of fixed height: the page does not jump when a change starts
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (c.lockTarget != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        // above the list: in sight wherever the page is scrolled to
        (c.lockNote ?: blocked ?: if (sim2) stringResource(R.string.lock_sim2_nr_only) else null)?.let { Notice(it) }
        LazyColumn(
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, pad.calculateBottomPadding() + 16.dp),
            verticalArrangement = CardSpacing,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (l == null) {
                item {
                    SectionCard(stringResource(R.string.bands_lock), Icons.Filled.SignalCellularAlt) {
                        val reading = c.lock == null || c.lock.busy
                        Hint(if (reading) stringResource(R.string.lock_reading) else c.lock?.error ?: "")
                        if (!reading) TextButton(onClick = { vm.loadLock(fresh = true) }) { Text(stringResource(R.string.retry)) }
                    }
                }
            } else {
                item { AdviceCard(vm, l, c.radio, enabledFor, ask) }
                item { BandsCard(vm, c, l, enabledFor, ask) }
                item { CellsCard(vm, l, c.radio, enabledFor, ask) }
                if (!sim2) item { ResetCard(vm, enabled, ask) }
            }
        }
    }

    confirm?.let { cf ->
        ConfirmDialog(cf.title, cf.text, stringResource(R.string.ok), onConfirm = cf.action, onDismiss = { confirm = null })
    }
}

/** Why the backend would refuse every lock now; null when it takes them. */
@Composable
internal fun lockBlocked(c: ControlState): String? {
    val sim = c.sim ?: return null
    return when {
        sim.active == 2 -> if (c.sim2Nr) null else stringResource(R.string.lock_blocked_sim2)
        sim.liveSwitch && sim.hot && sim.available -> stringResource(R.string.lock_blocked_hot)
        else -> null
    }
}

@Composable
private fun Notice(text: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) { Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp)) }
}

private fun ratName(rat: Rat) = if (rat == Rat.NR) "5G" else "LTE"

private fun signal(c: RadioCell) = listOfNotNull(
    Fmt.dbm(c.rsrp),
    c.sinr?.let { "SINR ${Fmt.db(it)}" } ?: c.rsrq?.let { "RSRQ ${Fmt.db(it)}" },
).joinToString(" · ") { it.replace(' ', '\u00a0') } // a narrow row breaks between the values, not inside one

// ------------------------------------------------------------ recommendation

@Composable
private fun AdviceCard(vm: MainViewModel, l: LockState, radio: Radio?, enabled: (Rat) -> Boolean, ask: (Confirm) -> Unit) {
    SectionCard(stringResource(R.string.bands_advice), Icons.Filled.Recommend) {
        val advice = radio?.let { r -> Rat.entries.map { Bands.advise(it, r, l.bands(it)) }.filter { it.bands.isNotEmpty() } }
        if (advice.isNullOrEmpty()) {
            Hint(stringResource(R.string.bands_no_reading))
            return@SectionCard
        }
        advice.forEachIndexed { i, a ->
            if (i > 0) Divider()
            AdviceRows(vm, l, a, enabled(a.rat), ask)
        }
        Spacer(Modifier.height(4.dp))
        val limited = l.nrLocked.isNotEmpty() || l.lteLocked.isNotEmpty() || l.cells.isNotEmpty()
        Hint(stringResource(if (limited) R.string.bands_advice_limited else R.string.bands_advice_hint))
    }
}

@Composable
private fun ColumnScope.AdviceRows(vm: MainViewModel, l: LockState, a: BandAdvice, enabled: Boolean, ask: (Confirm) -> Unit) {
    a.bands.take(MAX_BANDS).forEach { BandRow(it) }
    val title = stringResource(R.string.lock_bands_to, ratName(a.rat), a.rat.bands(a.pick))
    val text = bandConfirm(l, a.rat, a.pick)
    when {
        a.pick.isEmpty() -> Hint(stringResource(R.string.bands_weak))
        a.pick == l.locked(a.rat) -> Hint(stringResource(R.string.bands_locked_to_advice))
        else -> {
            if (a.alreadyOn) Hint(stringResource(R.string.bands_already_on))
            FilledTonalButton(
                onClick = { ask(Confirm(title, text) { vm.setLock(a.rat.key, a.pick.joinToString(",")) }) },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(title) }
        }
    }
}

@Composable
private fun BandRow(b: BandReading) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            b.rat.band(b.band), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.widthIn(min = 48.dp),
        )
        SignalBars(Fmt.bars(b.best.rsrp))
        Spacer(Modifier.width(10.dp))
        Text(
            signal(b.best), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (b.serving) Tag(stringResource(R.string.in_use), MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
            if (b.recommended) Tag(stringResource(R.string.recommended), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun Tag(text: String, color: Color, content: Color) {
    Surface(shape = RoundedCornerShape(8.dp), color = color, contentColor = content) {
        Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

// --------------------------------------------------------------- band locks

/** The question before a band lock, with a warning when a locked cell is not on the bands that stay. */
@Composable
private fun bandConfirm(l: LockState, rat: Rat, bands: Collection<Int>): String {
    val base = stringResource(if (bands.isEmpty()) R.string.confirm_unlock else R.string.confirm_lock)
    val lost = l.cellsOutside(rat, bands).mapNotNull { it.band }.distinct()
    return if (lost.isEmpty()) base else stringResource(R.string.confirm_lock_conflict, rat.bands(lost)) + "\n\n" + base
}

@Composable
private fun BandsCard(vm: MainViewModel, c: ControlState, l: LockState, enabled: (Rat) -> Boolean, ask: (Confirm) -> Unit) {
    SectionCard(stringResource(R.string.bands_lock), Icons.Filled.SignalCellularAlt) {
        Rat.entries.forEachIndexed { i, rat ->
            if (i > 0) Divider()
            // a change under way shows on the chips, as on the network mode's
            val target = c.lockTarget?.takeIf { it.first == rat.key }?.second
            BandChips(vm, l, rat, target?.split(',')?.mapNotNull { it.toIntOrNull() }, enabled(rat), ask)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BandChips(vm: MainViewModel, l: LockState, rat: Rat, target: List<Int>?, enabled: Boolean, ask: (Confirm) -> Unit) {
    val now = l.locked(rat)
    var picked by remember(now) { mutableStateOf(now.toSet()) }
    val shown = target?.toSet() ?: picked
    Label(ratName(rat))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = shown.isEmpty(), onClick = { picked = emptySet() }, enabled = enabled,
            label = { Text(stringResource(R.string.mode_auto)) },
        )
        l.bands(rat).forEach { b ->
            FilterChip(
                selected = b in shown, onClick = { picked = if (b in picked) picked - b else picked + b }, enabled = enabled,
                label = { Text(rat.band(b)) },
            )
        }
    }
    // every band is no lock at all
    val want = if (picked.size == l.bands(rat).size) emptyList() else picked.sorted()
    if (target == null && want != now) {
        val title = if (want.isEmpty()) stringResource(R.string.bands_to_auto, ratName(rat))
        else stringResource(R.string.lock_bands_to, ratName(rat), rat.bands(want))
        val text = bandConfirm(l, rat, want)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(
                onClick = { ask(Confirm(title, text) { vm.setLock(rat.key, want.joinToString(",")) }) }, enabled = enabled,
                modifier = Modifier.weight(1f),
            ) { Text(title) }
            TextButton(onClick = { picked = now.toSet() }) { Text(stringResource(R.string.cancel)) }
        }
    }
}

// --------------------------------------------------------------- cell locks

@Composable
private fun CellsCard(vm: MainViewModel, l: LockState, radio: Radio?, enabled: (Rat) -> Boolean, ask: (Confirm) -> Unit) {
    SectionCard(stringResource(R.string.cells_title), Icons.Filled.CellTower) {
        val unlockText = stringResource(R.string.confirm_unlock)
        l.cells.groupBy { it.rat }.forEach { (rat, cells) ->
            val title = stringResource(R.string.unlock_cells, ratName(rat))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    cells.forEach {
                        Text(
                            stringResource(R.string.cell_locked_to, it.band?.let(rat::band) ?: ratName(rat), it.pci),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
                OutlinedButton(
                    onClick = { ask(Confirm(title, unlockText) { vm.setLock("cell", "off-${rat.key}") }) }, enabled = enabled(rat),
                ) { Text(title) }
            }
        }
        if (l.cells.isNotEmpty()) Divider()

        val cells = radio?.cells.orEmpty().sortedWith(
            compareByDescending<RadioCell> { it.serving }.thenBy { it.rat }.thenByDescending { it.rsrp ?: -999.0 },
        )
        if (cells.isEmpty()) Hint(stringResource(R.string.bands_no_reading))
        cells.take(MAX_CELLS).forEach { CellRow(vm, l, it, enabled(it.rat), ask) }
        if (cells.size > MAX_CELLS) MoreDetails { cells.drop(MAX_CELLS).forEach { CellRow(vm, l, it, enabled(it.rat), ask) } }
        Hint(stringResource(R.string.cells_hint))
    }
}

@Composable
private fun CellRow(vm: MainViewModel, l: LockState, cell: RadioCell, enabled: Boolean, ask: (Confirm) -> Unit) {
    val name = "${cell.rat.band(cell.band)} · PCI ${cell.pci}"
    val title = stringResource(R.string.lock_cell_title, name)
    val bands = l.locked(cell.rat)
    val base = stringResource(R.string.confirm_lock_cell)
    val text = if (bands.isEmpty() || cell.band in bands) base
    else stringResource(R.string.confirm_lock_conflict, cell.rat.band(cell.band)) + "\n\n" + base
    val locked = l.cells.any { it.key == cell.key }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                if (cell.serving) {
                    Spacer(Modifier.width(8.dp))
                    Tag(stringResource(R.string.in_use), MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "${cell.arfcn} · ${signal(cell)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = { ask(Confirm(title, text) { vm.setLock("cell", cell.key) }) }, enabled = enabled && !locked,
            // every row has the same short label; a screen reader says which cell
            modifier = if (locked) Modifier else Modifier.semantics { contentDescription = title },
        ) { Text(stringResource(if (locked) R.string.locked else R.string.lock)) }
    }
}

@Composable
private fun ResetCard(vm: MainViewModel, enabled: Boolean, ask: (Confirm) -> Unit) {
    val title = stringResource(R.string.locks_reset)
    val text = stringResource(R.string.confirm_locks_reset)
    SectionCard(title, Icons.Filled.SettingsBackupRestore) {
        Text(
            stringResource(R.string.locks_reset_hint), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { ask(Confirm(title, text) { vm.resetLocks() }) }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        ) { Text(title) }
    }
}

private const val MAX_BANDS = 4
private const val MAX_CELLS = 5
