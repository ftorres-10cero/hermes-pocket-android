package es.agentesia.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.net.URLEncoder

/**
 * Emparejamiento con el gateway (doc 39 §1): se escanea el QR de /admin › Dispositivos (o se escribe su
 * código) y el móvil registra una clave propia del Keystore. Sustituye al token fijo.
 */
@Composable
internal fun PairingSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    formUrl: String,
    onPaired: (() -> Unit)?,
) {
    val pairing by viewModel.pairing.collectAsStateWithLifecycle()
    val scanPrompt = stringResource(R.string.pair_scan_prompt)
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(viewModel::pair)
    }
    var manual by rememberSaveable { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(pairing.done) {
        if (pairing.done) {
            code = ""
            manual = false
            onPaired?.invoke()
        }
    }
    val scan = {
        scanner.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(scanPrompt)
                .setBeepEnabled(false)
                .setOrientationLocked(false),
        )
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (state.paired) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (state.paired) Icons.Filled.VerifiedUser else Icons.Filled.QrCodeScanner, contentDescription = null)
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(if (state.paired) R.string.pair_paired_title else R.string.pair_title),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                stringResource(if (state.paired) R.string.pair_paired_text else R.string.pair_text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (pairing.busy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.pair_busy), style = MaterialTheme.typography.bodySmall)
                }
            }
            pairing.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (pairing.done) {
                Text(stringResource(R.string.pair_done), style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (state.paired) {
                    OutlinedButton(onClick = scan, enabled = !pairing.busy) { Text(stringResource(R.string.pair_again)) }
                    TextButton(onClick = viewModel::unpair, enabled = !pairing.busy) {
                        Text(stringResource(R.string.pair_forget), color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Button(onClick = scan, enabled = !pairing.busy) { Text(stringResource(R.string.pair_scan)) }
                    TextButton(onClick = { manual = !manual }) { Text(stringResource(R.string.pair_manual)) }
                }
            }
            if (manual && !state.paired) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text(stringResource(R.string.pair_code)) },
                    supportingText = { Text(stringResource(R.string.pair_code_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        val url = formUrl.trim().trimEnd('/')
                        viewModel.pair("agentia://pair?url=" + URLEncoder.encode(url, "UTF-8") + "&code=" + URLEncoder.encode(code.trim(), "UTF-8"))
                    },
                    enabled = !pairing.busy && code.isNotBlank() && formUrl.isNotBlank(),
                ) { Text(stringResource(R.string.pair_submit)) }
            }
        }
    }
}
