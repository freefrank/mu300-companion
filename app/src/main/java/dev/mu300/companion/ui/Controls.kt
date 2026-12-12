package dev.mu300.companion.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R

/** A quick-settings style tile: lit when on, a spinner while the change is on its way. */
@Composable
fun QuickTile(
    icon: ImageVector,
    label: String,
    on: Boolean,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    // a toggleable surface: TalkBack says on or off
    Surface(
        checked = on,
        onCheckedChange = { onClick() },
        enabled = !busy,
        shape = RoundedCornerShape(20.dp),
        color = if (on) cs.primary else cs.surfaceContainerHighest,
        contentColor = if (on) cs.onPrimary else cs.onSurfaceVariant,
        modifier = modifier.height(76.dp),
    ) {
        Column(
            Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            } else {
                Icon(icon, null, Modifier.size(24.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, textAlign = TextAlign.Center)
        }
    }
}

/** A setting's name and its value; a tap opens the editor. */
@Composable
fun ValueRow(title: String, value: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A [ValueRow] that edits a number in a dialog. [check] says whether the typed text can be saved; [neutral] is an extra
 * button (TTL "Off").
 */
@Composable
fun NumberSetting(
    title: String,
    shown: String,
    initial: String,
    hint: String? = null,
    decimal: Boolean = false,
    enabled: Boolean = true,
    neutral: Pair<String, () -> Unit>? = null,
    check: (String) -> Boolean,
    onSave: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    ValueRow(title, shown, enabled) { open = true }
    if (open) NumberDialog(title, initial, hint, decimal, neutral, check, onSave) { open = false }
}

/** The editor: the old value comes selected (typing replaces it), the keyboard's Done saves. */
@Composable
fun NumberDialog(
    title: String,
    initial: String,
    hint: String? = null,
    decimal: Boolean = false,
    neutral: Pair<String, () -> Unit>? = null,
    check: (String) -> Boolean,
    onSave: (String) -> Unit,
    onClose: () -> Unit,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    val text = field.text
    val ok = check(text) && text != initial
    val save = { onClose(); onSave(text.replace(',', '.')) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                field,
                { v -> field = v.copy(text = v.text.filter { it.isDigit() || (decimal && (it == '.' || it == ',')) }.take(10)) },
                singleLine = true,
                isError = text.isNotEmpty() && !check(text),
                supportingText = hint?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (ok) save() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = save, enabled = ok) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            Row {
                neutral?.let { (label, action) -> TextButton(onClick = { onClose(); action() }) { Text(label) } }
                TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** Rarely needed rows, folded away under "More". */
@Composable
fun ColumnScope.MoreDetails(content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    AnimatedVisibility(open) { Column { content() } }
    TextButton(onClick = { open = !open }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
        Text(stringResource(if (open) R.string.show_less else R.string.show_more))
        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
    }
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

/** A small heading inside a card. */
@Composable
internal fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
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

@Composable
internal fun Divider() {
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
}
