package dev.mu300.companion.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.mu300.companion.R
import dev.mu300.companion.data.GatewayDiscovery

@Composable
fun LoginScreen(state: LoginState, vm: MainViewModel) {
    var showPw by rememberSaveable { mutableStateOf(false) }
    Scaffold { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Icon(Icons.Filled.Router, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
            Text(stringResource(R.string.login_title), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(R.string.login_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionCard(
                title = stringResource(R.string.detected_gateways),
                icon = Icons.Outlined.Lan,
                trailing = {
                    if (state.discovering) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = vm::discover) { Icon(Icons.Filled.Search, stringResource(R.string.detect)) }
                },
            ) {
                when {
                    state.discovering -> Text(stringResource(R.string.detecting), style = MaterialTheme.typography.bodyMedium)
                    state.found.isEmpty() && state.searched ->
                        Text(stringResource(R.string.detect_none), style = MaterialTheme.typography.bodyMedium)
                    state.found.isEmpty() ->
                        Text(stringResource(R.string.detect_hint), style = MaterialTheme.typography.bodyMedium)
                    else -> state.found.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { vm.editLogin { it.copy(host = f.host, https = f.https) } }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(f.host + if (f.https) " (https)" else "", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    when (f.kind) {
                                        GatewayDiscovery.Kind.MU300_PANEL -> stringResource(R.string.kind_panel)
                                        GatewayDiscovery.Kind.OPENWRT -> stringResource(R.string.kind_openwrt)
                                        GatewayDiscovery.Kind.OTHER -> stringResource(R.string.kind_other)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (f.kind == GatewayDiscovery.Kind.MU300_PANEL) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (state.host == f.host) Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            OutlinedTextField(
                value = state.host,
                onValueChange = { v -> vm.editLogin { it.copy(host = v.trim()) } },
                label = { Text(stringResource(R.string.gateway_address)) },
                placeholder = { Text("192.168.77.1") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(
                title = stringResource(R.string.use_https),
                subtitle = stringResource(R.string.use_https_hint),
                checked = state.https,
                onChange = { v -> vm.editLogin { it.copy(https = v) } },
            )
            OutlinedTextField(
                value = state.username,
                onValueChange = { v -> vm.editLogin { it.copy(username = v.trim()) } },
                label = { Text(stringResource(R.string.username)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.password,
                onValueChange = { v -> vm.editLogin { it.copy(password = v) } },
                label = { Text(stringResource(R.string.password)) },
                singleLine = true,
                visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { vm.connect() }),
                trailingIcon = {
                    IconButton(onClick = { showPw = !showPw }) {
                        Icon(
                            if (showPw) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            stringResource(if (showPw) R.string.hide_password else R.string.show_password),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if (state.certChanged) {
                OutlinedButton(onClick = vm::trustNewCertificate, enabled = !state.busy) {
                    Text(stringResource(R.string.trust_new_cert))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = vm::connect, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                    if (state.busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.login))
                }
                OutlinedButton(onClick = vm::discover, enabled = !state.discovering) {
                    Text(stringResource(R.string.detect))
                }
            }
            Text(
                stringResource(R.string.login_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
