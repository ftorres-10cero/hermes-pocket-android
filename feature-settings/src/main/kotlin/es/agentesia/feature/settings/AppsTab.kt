package es.agentesia.feature.settings

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import es.agentesia.core.tools.ToolPolicy

internal enum class AppFilter(val label: Int) {
    ALL(R.string.filter_all), ALLOW(R.string.filter_allowed), ASK(R.string.filter_ask), BLOCKED(R.string.filter_blocked)
}

@Composable
internal fun appPolicyLabel(policy: ToolPolicy) = stringResource(
    when (policy) {
        ToolPolicy.ALLOW -> R.string.policy_allow
        ToolPolicy.ASK -> R.string.policy_ask
        ToolPolicy.DISABLED -> R.string.app_policy_block
    },
)

/** Filtra por texto (nombre o paquete, sin distinguir mayúsculas) y por política. */
internal fun filterApps(rows: List<AppRow>, query: String, filter: AppFilter): List<AppRow> {
    val q = query.trim().lowercase()
    return rows.filter { row ->
        val matchesText = q.isEmpty() || row.app.label.lowercase().contains(q) || row.app.packageName.lowercase().contains(q)
        val matchesPolicy = when (filter) {
            AppFilter.ALL -> true
            AppFilter.ALLOW -> row.policy == ToolPolicy.ALLOW
            AppFilter.ASK -> row.policy == ToolPolicy.ASK
            AppFilter.BLOCKED -> row.policy == ToolPolicy.DISABLED
        }
        matchesText && matchesPolicy
    }
}

/**
 * Pestaña «Aplicaciones»: permisos de Android, interruptor de control de otras apps y, para cada
 * app instalada, si el agente puede actuar sobre ella (permitir, preguntar o bloquear).
 */
@Composable
internal fun AppsTab(state: SettingsUiState, viewModel: SettingsViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AppFilter.ALL) }
    val rows = state.apps
    val visible = remember(rows, query, filter) { rows?.let { filterApps(it, query, filter) }.orEmpty() }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { AndroidPermissionsCard() }
        item { ControlOtherAppsCard(state, viewModel) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.apps_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.apps_desc, state.settings.agentName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                rows?.let { AppSummary(it) }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_app)) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppFilter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(stringResource(f.label)) })
                    }
                }
            }
        }
        when {
            rows == null -> item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            visible.isEmpty() -> item {
                Text(stringResource(R.string.no_app_matches), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> items(visible, key = { it.app.packageName }) { row ->
                AppPolicyRow(
                    row = row,
                    onChange = { viewModel.setAppPolicy(row.app.packageName, it) },
                    onReset = { viewModel.resetAppPolicy(row.app.packageName) },
                )
            }
        }
    }
}

@Composable
private fun AppSummary(rows: List<AppRow>) {
    val allowed = rows.count { it.policy == ToolPolicy.ALLOW }
    val ask = rows.count { it.policy == ToolPolicy.ASK }
    val blocked = rows.count { it.policy == ToolPolicy.DISABLED }
    Text(
        stringResource(R.string.apps_summary, allowed, ask, blocked),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun ControlOtherAppsCard(state: SettingsUiState, viewModel: SettingsViewModel) {
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.control_apps), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.control_apps_desc, state.settings.agentName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = state.settings.controlOtherAppsEnabled, onCheckedChange = viewModel::setControlOtherApps)
        }
    }
}

@Composable
private fun AppPolicyRow(row: AppRow, onChange: (ToolPolicy) -> Unit, onReset: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    SettingsCard(padding = 12) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(granted = row.policy != ToolPolicy.DISABLED)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(row.app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    row.app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.blockedByDefault && !row.customized) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Text(stringResource(R.string.blocked_factory), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
            }
            Box {
                TextButton(onClick = { menu = true }) {
                    Text(appPolicyLabel(row.policy))
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    listOf(ToolPolicy.ALLOW, ToolPolicy.ASK, ToolPolicy.DISABLED).forEach { policy ->
                        DropdownMenuItem(
                            text = { Text(appPolicyLabel(policy)) },
                            onClick = {
                                menu = false
                                onChange(policy)
                            },
                        )
                    }
                    if (row.customized) {
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.restore_default)) },
                            onClick = {
                                menu = false
                                onReset()
                            },
                        )
                    }
                }
            }
        }
    }
}
