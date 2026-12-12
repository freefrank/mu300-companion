package dev.mu300.companion.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mu300.companion.BuildConfigInfo
import dev.mu300.companion.R
import dev.mu300.companion.data.AppPrefs
import dev.mu300.companion.data.ThemeMode
import dev.mu300.companion.widget.WidgetUpdater

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: MainViewModel, pad: PaddingValues, onDynamicChange: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { AppPrefs(ctx) }
    var theme by remember { mutableStateOf(prefs.themeMode) }
    var dynamic by remember { mutableStateOf(prefs.dynamicColor) }
    var lang by remember { mutableStateOf(Appearance.currentLanguage()) }
    var refresh by remember { mutableFloatStateOf(prefs.refreshSec.toFloat()) }
    var widgetMin by remember { mutableFloatStateOf(prefs.widgetMinutes.toFloat()) }
    var confirmLogout by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 16.dp),
        verticalArrangement = CardSpacing,
    ) {
        item {
            SectionCard(stringResource(R.string.appearance), Icons.Filled.Palette) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ThemeMode.SYSTEM to R.string.theme_system,
                        ThemeMode.LIGHT to R.string.theme_light,
                        ThemeMode.DARK to R.string.theme_dark,
                    ).forEach { (m, label) ->
                        FilterChip(selected = theme == m, onClick = {
                            theme = m
                            prefs.themeMode = m
                            Appearance.applyTheme(m)
                        }, label = { Text(stringResource(label)) })
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SwitchRow(stringResource(R.string.dynamic_color), stringResource(R.string.dynamic_color_hint), dynamic) {
                        dynamic = it
                        prefs.dynamicColor = it
                        onDynamicChange(it)
                    }
                }
            }
        }
        item {
            SectionCard(stringResource(R.string.language), Icons.Filled.Language) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Appearance.LANGUAGES.forEach { tag ->
                        FilterChip(selected = lang == tag, onClick = {
                            lang = tag
                            Appearance.setLanguage(ctx, tag)
                        }, label = { Text(languageName(tag)) })
                    }
                }
            }
        }
        item {
            SectionCard(stringResource(R.string.refresh), Icons.Filled.Refresh) {
                Text(stringResource(R.string.refresh_app, refresh.toInt()), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = refresh, onValueChange = { refresh = kotlin.math.round(it) }, valueRange = 2f..30f,
                    onValueChangeFinished = { prefs.refreshSec = refresh.toInt() },
                )
                Text(stringResource(R.string.refresh_widget, widgetMin.toInt()), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = widgetMin, onValueChange = { widgetMin = it }, valueRange = 15f..180f, steps = 10,
                    onValueChangeFinished = {
                        prefs.widgetMinutes = widgetMin.toInt()
                        WidgetUpdater.schedule(ctx)
                    },
                )
                Text(
                    stringResource(R.string.refresh_widget_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            SectionCard(stringResource(R.string.gateway), Icons.Filled.Router) {
                vm.credentials?.let { c ->
                    InfoRow(stringResource(R.string.gateway_address), (if (c.https) "https://" else "http://") + c.host)
                    InfoRow(stringResource(R.string.username), c.username)
                    if (c.https) {
                        InfoRow(stringResource(R.string.cert_pin), prefs.pin(c.host)?.take(23)?.plus("…"))
                    }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (vm.credentials?.https == true) {
                        OutlinedButton(onClick = vm::forgetCertificate) { Text(stringResource(R.string.forget_cert)) }
                    }
                    OutlinedButton(onClick = vm::changeGateway) { Text(stringResource(R.string.change_gateway)) }
                    OutlinedButton(onClick = { confirmLogout = true }) {
                        androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.Logout, null)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.logout))
                    }
                }
            }
        }
        item {
            SectionCard(stringResource(R.string.about), Icons.Filled.Info) {
                InfoRow(stringResource(R.string.version), BuildConfigInfo.versionName(ctx))
                Text(
                    stringResource(R.string.about_text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirmLogout) {
        ConfirmDialog(
            stringResource(R.string.logout), stringResource(R.string.confirm_logout), stringResource(R.string.ok),
            onConfirm = vm::logout, onDismiss = { confirmLogout = false },
        )
    }
}

@Composable
private fun languageName(tag: String) = when (tag) {
    "" -> stringResource(R.string.lang_system)
    "en" -> "English"
    "zh-CN" -> "简体中文"
    "tr" -> "Türkçe"
    else -> tag
}
