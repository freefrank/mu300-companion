package dev.mu300.companion.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mu300.companion.R
import dev.mu300.companion.data.AppPrefs
import dev.mu300.companion.data.Fmt

class MainActivity : AppCompatActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val prefs = AppPrefs(this)
        setContent {
            var dynamic by remember { mutableStateOf(prefs.dynamicColor) }
            Mu300Theme(dynamic = dynamic) {
                val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
                if (!loggedIn) {
                    val login by vm.login.collectAsStateWithLifecycle()
                    LoginScreen(login, vm)
                } else {
                    MainScaffold(vm) { dynamic = it }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScaffold(vm: MainViewModel, onDynamicChange: (Boolean) -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // the Control tab's section: kept here, so coming back from another tab lands where you were
    var section by rememberSaveable { mutableIntStateOf(0) }
    val live by vm.live.collectAsStateWithLifecycle()
    val controls by vm.controls.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LifecycleStartEffect(Unit) {
        vm.startLive()
        onStopOrDispose { vm.stopLive() }
    }
    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                live.status?.hostname ?: live.status?.model ?: stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            live.status?.cell?.takeIf { live.error == null }?.let {
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    if (it.radioOn == false) stringResource(R.string.radio_off) else Fmt.ratLabel(it),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        // live rates on every tab, refreshed every second; offline, when the values are from
                        if (live.error == null) {
                            Text(
                                "↓ ${Fmt.rate(live.down)}   ↑ ${Fmt.rate(live.up)}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        } else {
                            Text(
                                if (live.updatedAt > 0) {
                                    stringResource(
                                        R.string.offline_since,
                                        android.text.format.DateFormat.getTimeFormat(androidx.compose.ui.platform.LocalContext.current)
                                            .format(java.util.Date(live.updatedAt)),
                                    )
                                } else stringResource(R.string.offline),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                            )
                        }
                    }
                },
                actions = {
                    live.status?.cell?.takeIf { live.error == null }?.let { SignalBars(Fmt.bars(it.rsrp)); Spacer(Modifier.width(16.dp)) }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                listOf(
                    Triple(0, Icons.Filled.Dashboard, R.string.tab_status),
                    Triple(1, Icons.Filled.Tune, R.string.tab_control),
                    Triple(2, Icons.Filled.Settings, R.string.tab_settings),
                ).forEach { (i, icon, label) ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(icon, null) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        when (tab) {
            0 -> DashboardScreen(live, pad)
            1 -> ControlScreen(vm, live, controls, pad, section) { section = it }
            else -> SettingsScreen(vm, pad, onDynamicChange)
        }
    }
}
