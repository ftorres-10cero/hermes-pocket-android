package es.agentesia.feature.chat

import androidx.compose.ui.res.stringResource
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.tools.PendingInteraction

/**
 * Confirmaciones y permisos que pide el agente. Se muestra en la vista en la que esté el usuario
 * (chat, voz o ajustes) para que pueda atenderlos sin cambiar de pantalla.
 */
@Composable
fun PendingInteractionsPanel(viewModel: ChatViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var requestingPermissionFor by rememberSaveable { mutableStateOf<String?>(null) }
    val toolPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val id = requestingPermissionFor ?: return@rememberLauncherForActivityResult
        requestingPermissionFor = null
        state.pending.firstOrNull { it.id == id }?.let { viewModel.resolve(it, result.values.any { granted -> granted }) }
    }
    if (state.pending.isEmpty()) return
    Column(modifier) {
        state.pending.forEach { interaction ->
            PendingCard(
                interaction = interaction,
                agentName = state.agentName,
                onAccept = {
                    when (interaction) {
                        is PendingInteraction.Confirmation -> viewModel.resolve(interaction, true)
                        is PendingInteraction.Permission -> {
                            requestingPermissionFor = interaction.id
                            toolPermission.launch(interaction.permissionsAnyOf.toTypedArray())
                        }
                    }
                },
                onReject = { viewModel.resolve(interaction, false) },
                onAlways = { viewModel.allowAlways(interaction) },
            )
        }
    }
}

@Composable
private fun PendingCard(
    interaction: PendingInteraction,
    agentName: String,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onAlways: () -> Unit,
) {
    val high = interaction is PendingInteraction.Confirmation && interaction.risk == RiskLevel.HIGH
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (high) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(toolRequestText(agentName, interaction.toolName), style = MaterialTheme.typography.titleSmall)
            }
            Text(
                when (interaction) {
                    is PendingInteraction.Confirmation -> interaction.summary
                    is PendingInteraction.Permission -> permissionText(agentName, interaction.toolName)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (interaction is PendingInteraction.Confirmation && interaction.canAllowAlways) {
                    TextButton(onClick = onAlways) { Text(stringResource(R.string.allow_always)) }
                    Spacer(Modifier.weight(1f))
                }
                OutlinedButton(onClick = onReject) { Text(stringResource(R.string.cancel)) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onAccept) {
                    Text(stringResource(if (interaction is PendingInteraction.Permission) R.string.grant_permission else R.string.allow))
                }
            }
        }
    }
}
