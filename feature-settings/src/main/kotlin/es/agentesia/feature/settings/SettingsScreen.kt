package es.agentesia.feature.settings

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import es.agentesia.core.common.LocationPrecision
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.network.ConnectionError
import es.agentesia.core.network.ConnectionState
import es.agentesia.core.tools.AuditEntry
import es.agentesia.core.tools.ToolPolicy
import java.text.DateFormat
import java.util.Date

private enum class SettingsTab(val title: Int) {
    CONNECTION(R.string.tab_connection),
    TOOLS(R.string.tab_tools),
    APPS(R.string.tab_apps),
    VOICE(R.string.tab_voice),
    LOG(R.string.tab_log),
}

/**
 * Ajustes repartidos en pestañas. Se configuran una vez (Conexión) y después solo se consultan
 * desde la pestaña «Ajustes» de la barra inferior.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    /** Tarjeta de elección de modelo; la aporta la app (vive en feature-chat). */
    modelSection: @Composable () -> Unit = {},
    /** Avisos con la app cerrada (canal del Gateway); la aporta la app. */
    pushSection: @Composable () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold) }) },
    ) { padding ->
        if (!state.loaded) return@Scaffold
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 4.dp) {
                SettingsTab.entries.forEachIndexed { index, entry ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(entry.title)) })
                }
            }
            val current = SettingsTab.entries[tab]
            // La lista de apps puede ser larga: tiene su propia lista perezosa.
            if (current == SettingsTab.APPS) {
                AppsTab(state, viewModel)
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (current) {
                        SettingsTab.CONNECTION -> ConnectionTab(state, viewModel, modelSection, pushSection)
                        SettingsTab.TOOLS -> ToolsTab(state, viewModel)
                        SettingsTab.VOICE -> VoiceTab(state, viewModel)
                        SettingsTab.LOG -> LogTab(state, viewModel)
                        SettingsTab.APPS -> Unit
                    }
                }
            }
        }
    }
}

// --- Pestaña Conexión ---------------------------------------------------------------------------

@Composable
private fun ConnectionTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    modelSection: @Composable () -> Unit,
    pushSection: @Composable () -> Unit,
) {
    ConnectionCard(state)
    modelSection()
    pushSection()
    ServerForm(state, viewModel, submitLabel = stringResource(R.string.save_and_connect), requireToken = false, onSaved = null)
    HorizontalDivider()
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.current_conversation), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.session_label, state.settings.sessionId ?: stringResource(R.string.session_none)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = viewModel::newConversation) { Text(stringResource(R.string.new_short)) }
        }
    }
}

@Composable
private fun ConnectionCard(state: SettingsUiState) {
    val status = state.connection
    val host = state.settings.serverUrl.substringAfter("://").substringBefore('/').ifBlank { null }
    val (container, content, dot, title) = when {
        status.state == ConnectionState.AUTHENTICATED ->
            StatusStyle(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, Color(0xFF1F9D6E), stringResource(R.string.st_connected))
        status.error == ConnectionError.AUTH ->
            StatusStyle(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, MaterialTheme.colorScheme.error, stringResource(R.string.st_rejected))
        status.error == ConnectionError.UNSUPPORTED_PROTOCOL ->
            StatusStyle(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, MaterialTheme.colorScheme.error, stringResource(R.string.st_incompatible))
        status.state == ConnectionState.DISCONNECTED && !state.hasToken && !state.paired ->
            StatusStyle(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.outline, stringResource(R.string.st_unconfigured))
        status.state == ConnectionState.DISCONNECTED ->
            StatusStyle(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, MaterialTheme.colorScheme.error, stringResource(R.string.st_offline))
        else ->
            StatusStyle(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Color(0xFFF9A825), stringResource(R.string.st_connecting))
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(10.dp)
                    .background(dot, CircleShape),
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                host?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

private data class StatusStyle(val container: Color, val content: Color, val dot: Color, val title: String)

/** Formulario del servidor; lo comparten la pestaña Conexión y la primera configuración. */
@Composable
internal fun ServerForm(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    submitLabel: String,
    requireToken: Boolean,
    onSaved: (() -> Unit)?,
) {
    var url by rememberSaveable { mutableStateOf(state.settings.serverUrl) }
    var name by rememberSaveable { mutableStateOf(state.settings.agentName) }
    var token by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(url, name, token) { saved = false }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PairingSection(state, viewModel, formUrl = url, onPaired = onSaved)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text(stringResource(R.string.gateway_url)) },
            placeholder = { Text(stringResource(R.string.gateway_url_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            supportingText = SettingsViewModel.urlWarning(url)?.let { { Text(stringResource(it)) } },
            modifier = Modifier.fillMaxWidth(),
        )
        if (!state.paired) OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text(stringResource(R.string.device_credential)) },
            placeholder = { Text(stringResource(if (state.hasToken) R.string.credential_saved_hint else R.string.credential_hint)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = { Text(stringResource(R.string.credential_encrypted)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(R.string.agent_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val urlOk = url.isNotBlank() && SettingsViewModel.urlWarning(url) != R.string.url_needs_scheme
        val tokenOk = !requireToken || token.isNotBlank() || state.hasToken || state.paired
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    viewModel.saveServer(url, name, token)
                    token = ""
                    saved = true
                    onSaved?.invoke()
                },
                enabled = urlOk && tokenOk,
            ) { Text(submitLabel) }
            if (state.hasToken && !state.paired && onSaved == null) {
                TextButton(onClick = viewModel::clearToken) {
                    Text(stringResource(R.string.delete_credential), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (saved && onSaved == null) Text(stringResource(R.string.saved), style = MaterialTheme.typography.bodySmall)
    }
}

// --- Pestaña Herramientas -----------------------------------------------------------------------

@Composable
private fun ToolsTab(state: SettingsUiState, viewModel: SettingsViewModel) {
    Text(
        stringResource(R.string.tools_intro, state.settings.agentName),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val context = LocalContext.current
    val tick = rememberResumeTick()
    state.tools.forEach { row ->
        val granted = remember(tick, row.permissionsAnyOf) {
            row.permissionsAnyOf.takeIf { it.isNotEmpty() }?.let { anyGranted(context, it) }
        }
        ToolPolicyRow(row, granted) { viewModel.setPolicy(row.descriptor.name, it) }
    }
}

@Composable
private fun ToolPolicyRow(row: ToolRow, permissionGranted: Boolean?, onChange: (ToolPolicy) -> Unit) {
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.descriptor.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            RiskBadge(row.descriptor.risk)
        }
        Text(
            row.descriptor.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = if (permissionGranted == null) 12.dp else 6.dp),
        )
        if (permissionGranted != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                StatusDot(permissionGranted)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(if (permissionGranted) R.string.android_permission_ok else R.string.android_permission_missing),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (permissionGranted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        }
        val policyLabels = mapOf(
            ToolPolicy.ALLOW to stringResource(R.string.policy_allow),
            ToolPolicy.ASK to stringResource(R.string.policy_ask),
            ToolPolicy.DISABLED to stringResource(R.string.policy_disabled),
        )
        Choice(
            options = ToolPolicy.entries,
            selected = row.policy,
            label = { policyLabels.getValue(it) },
            onSelect = onChange,
        )
    }
}

@Composable
private fun RiskBadge(risk: RiskLevel) {
    val (container, content, text) = when (risk) {
        RiskLevel.LOW -> Triple(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, stringResource(R.string.risk_low))
        RiskLevel.MEDIUM -> Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, stringResource(R.string.risk_medium))
        RiskLevel.HIGH -> Triple(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, stringResource(R.string.risk_high))
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(12.dp)) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

// --- Pestaña Voz y ubicación --------------------------------------------------------------------

@Composable
private fun VoiceTab(state: SettingsUiState, viewModel: SettingsViewModel) {
    LanguageCard()
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.speak_replies), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.speak_replies_desc, state.settings.agentName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = state.settings.speakReplies, onCheckedChange = viewModel::setSpeakReplies)
        }
    }
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.reply_chime), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.reply_chime_desc, state.settings.agentName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = state.settings.replyChime, onCheckedChange = viewModel::setReplyChime)
        }
    }
    SettingsCard {
        Text(stringResource(R.string.location_precision), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 10.dp))
        val precise = stringResource(R.string.precise)
        val approximate = stringResource(R.string.approximate)
        Choice(
            options = LocationPrecision.entries,
            selected = state.settings.locationPrecision,
            label = { if (it == LocationPrecision.PRECISE) precise else approximate },
            onSelect = viewModel::setLocationPrecision,
        )
        Text(
            stringResource(R.string.approximate_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

// --- Pestaña Registro ---------------------------------------------------------------------------

@Composable
private fun LogTab(state: SettingsUiState, viewModel: SettingsViewModel) {
    Text(
        stringResource(R.string.log_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (state.audit.isEmpty()) {
        Text(stringResource(R.string.log_empty), style = MaterialTheme.typography.bodySmall)
        return
    }
    val format = DateFormat.getTimeInstance(DateFormat.MEDIUM)
    SettingsCard {
        state.audit.take(30).forEachIndexed { index, e ->
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val decision = when (e.decision) {
                AuditEntry.Decision.AUTO -> stringResource(R.string.decision_auto)
                AuditEntry.Decision.CONFIRMED -> stringResource(R.string.decision_confirmed)
                AuditEntry.Decision.REJECTED -> stringResource(R.string.decision_rejected)
                AuditEntry.Decision.BLOCKED -> stringResource(R.string.decision_blocked)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.tool, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${format.format(Date(e.timestampMillis))} · $decision" + (e.target?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (e.success) {
                    Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.ok), tint = MaterialTheme.colorScheme.tertiary)
                } else {
                    Text(e.outcomeCode.orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    TextButton(onClick = viewModel::clearAudit) { Text(stringResource(R.string.clear_log), color = MaterialTheme.colorScheme.error) }
}

// --- Piezas comunes -----------------------------------------------------------------------------

@Composable
internal fun SettingsCard(padding: Int = 16, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(padding.dp)) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(label(option)) }
        }
    }
}
