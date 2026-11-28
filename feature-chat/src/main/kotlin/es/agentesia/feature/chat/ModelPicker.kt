package es.agentesia.feature.chat

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import es.agentesia.core.network.CreditInfo
import es.agentesia.core.network.ProviderInfo
import es.agentesia.core.network.ModelInfo
import java.text.NumberFormat
import java.util.Locale

/** Hoja con la lista de modelos del servidor; el activo va marcado. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    models: ModelsUi,
    onOpen: () -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Se recarga al abrir por si el servidor cambió la lista.
    LaunchedEffect(Unit) { onOpen() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.model), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.model_change_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ModelList(models, onSelect, onRetry = onOpen)
        }
    }
}

@Composable
private fun ModelList(models: ModelsUi, onSelect: (String) -> Unit, onRetry: () -> Unit) {
    models.error?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
    // «Solo disponibles» (por defecto) esconde los de pago de un proveedor sin saldo; «Todas» los enseña sin dejar elegirlos.
    var showAll by rememberSaveable { mutableStateOf(false) }
    val list = models.models
    when {
        list == null && models.loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        list.isNullOrEmpty() -> if (models.error == null) {
            Text(stringResource(R.string.no_models), style = MaterialTheme.typography.bodyMedium)
        }
        else -> {
            if (list.any { !it.available }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !showAll, onClick = { showAll = false }, label = { Text(stringResource(R.string.models_only_available)) })
                    FilterChip(selected = showAll, onClick = { showAll = true }, label = { Text(stringResource(R.string.models_all)) })
                }
            }
            list.groupBy { it.provider }.entries
                .sortedBy { (providerId, group) -> providerRank(models.providers.firstOrNull { it.id == providerId }, group) }
                .forEach { (providerId, group) ->
                val provider = models.providers.firstOrNull { it.id == providerId }
                val visible = if (showAll) group else group.filter { it.available }
                val noCredit = provider?.credit?.status == CreditInfo.EMPTY
                if (visible.isEmpty() && !noCredit) return@forEach
                ProviderHeader(
                    name = provider?.name ?: group.first().providerName.ifBlank { providerId },
                    free = provider?.free ?: group.all { it.free },
                    credit = provider?.credit,
                )
                if (visible.isEmpty()) {
                    Text(
                        stringResource(R.string.provider_no_free_models),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                visible.forEach { model ->
                    ModelRow(
                        model = model,
                        selected = model.id == models.active,
                        isDefault = model.id == models.default,
                        changing = models.changing == model.id,
                        enabled = models.changing == null && model.available,
                        onClick = { onSelect(model.id) },
                    )
                }
            }
        }
    }
}

/** Cabecera de grupo: proveedor y su saldo («Gratis», importe, «Saldo bajo», «Sin saldo»…). */
@Composable
private fun ProviderHeader(name: String, free: Boolean, credit: CreditInfo?) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        CreditChip(free, credit)
    }
}

@Composable
internal fun CreditChip(free: Boolean, credit: CreditInfo?) {
    val label = creditLabel(free, credit, rememberCreditTexts()) ?: return
    val (container, content) = when {
        free -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        credit?.status == CreditInfo.EMPTY -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        credit?.status == CreditInfo.LOW -> Color(0xFFFFE0B2) to Color(0xFF6D3A00)
        else -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(10.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

/** Textos traducidos que usa [creditLabel]. */
internal data class CreditTexts(
    val free: String,
    val none: String,
    val low: String,
    val amount: (String) -> String,
    val some: String,
    val unknown: String,
)

@Composable
internal fun rememberCreditTexts(): CreditTexts {
    val amountFormat = stringResource(R.string.credit_amount)
    return CreditTexts(
        free = stringResource(R.string.free),
        none = stringResource(R.string.credit_none),
        low = stringResource(R.string.credit_low),
        amount = { amountFormat.replace("%1\$s", it) },
        some = stringResource(R.string.credit_some),
        unknown = stringResource(R.string.credit_unknown),
    )
}

/** Texto del saldo; `null` si es de pago y no se puede consultar. */
internal fun creditLabel(free: Boolean, credit: CreditInfo?, texts: CreditTexts): String? {
    if (free) return texts.free
    credit ?: return null
    val amount = credit.balance?.toBigDecimalOrNull()?.let { value ->
        NumberFormat.getNumberInstance(Locale.getDefault()).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }.format(value) + (credit.currency?.let { " $it" } ?: "")
    }
    return when (credit.status) {
        CreditInfo.EMPTY -> texts.none
        CreditInfo.LOW -> texts.low + (amount?.let { ": $it" } ?: "")
        CreditInfo.OK -> amount?.let(texts.amount) ?: texts.some
        else -> texts.unknown
    }
}

@Composable
private fun ModelRow(model: ModelInfo, selected: Boolean, isDefault: Boolean, changing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (model.available || selected) 1f else 0.5f)
            .clickable(enabled = enabled && !selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (changing) {
                CircularProgressIndicator(Modifier.size(24.dp).padding(2.dp), strokeWidth = 2.dp)
            } else {
                RadioButton(selected = selected, onClick = null)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(model.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                    if (model.free) {
                        Spacer(Modifier.width(8.dp))
                        Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(10.dp)) {
                            Text(stringResource(R.string.free), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                    }
                    if (isDefault) {
                        Spacer(Modifier.width(8.dp))
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp)) {
                            Text(stringResource(R.string.default_model), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                    }
                }
                if (model.description.isNotBlank()) {
                    Text(model.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    model.id,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Tarjeta de Ajustes › Conexión con el modelo activo y el botón para cambiarlo. */
@Composable
fun ModelSettingsCard(viewModel: ChatViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.model), style = MaterialTheme.typography.titleSmall)
                Text(
                    state.models.activeName ?: stringResource(R.string.model_unknown_yet),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.models.activeProvider?.let { provider ->
                    Spacer(Modifier.height(6.dp))
                    CreditChip(provider.free, provider.credit)
                }
            }
            OutlinedButton(onClick = { open = true }) { Text(stringResource(R.string.change)) }
        }
    }
    if (open) {
        ModelPickerSheet(state.models, viewModel::loadModels, viewModel::selectModel) { open = false }
    }
}

/**
 * Orden de los proveedores en el selector: primero los que tienen saldo (también bajo), después los que lo han
 * agotado, los gratuitos y al final el resto (saldo desconocido o sin consultar). `sortedBy` es estable: dentro
 * de cada grupo se mantiene el orden del servidor.
 */
internal fun providerRank(provider: ProviderInfo?, models: List<ModelInfo>): Int {
    val free = provider?.free ?: models.all { it.free }
    val status = provider?.credit?.status
    return when {
        !free && (status == CreditInfo.OK || status == CreditInfo.LOW) -> 0
        !free && status == CreditInfo.EMPTY -> 1
        free -> 2
        else -> 3
    }
}
