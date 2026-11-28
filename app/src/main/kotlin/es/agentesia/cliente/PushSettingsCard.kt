package es.agentesia.cliente

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Ajustes › Conexión: avisos con la app cerrada (documentacion/39 §9). Al activarlos pide el permiso
 * de notificaciones; si Android aplica ahorro de batería a la app, ofrece quitarlo (si no, la conexión
 * se corta con el móvil en reposo).
 */
@SuppressLint("BatteryLife") // la app es de uso personal y no se distribuye por Google Play
@Composable
fun PushSettingsCard(push: PushManager) {
    val context = LocalContext.current
    val state by push.state.collectAsStateWithLifecycle()
    val on = state is PushState.On || state is PushState.Connecting
    val power = context.getSystemService(PowerManager::class.java)
    var unrestricted by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    LifecycleResumeEffect(Unit) {
        unrestricted = power.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose {}
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { push.enable() }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.push_title), style = MaterialTheme.typography.titleSmall)
                    val (text, error) = when (val s = state) {
                        PushState.Off -> stringResource(R.string.push_off) to false
                        PushState.Connecting -> stringResource(R.string.push_connecting) to false
                        PushState.On -> stringResource(R.string.push_on) to false
                        is PushState.Failed -> s.message to true
                    }
                    // Altura fija: el cambio de estado no debe mover el resto de la pestaña.
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        minLines = 2,
                        maxLines = 2,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = on,
                    onCheckedChange = { checked ->
                        when {
                            !checked -> push.disable()
                            Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                PackageManager.PERMISSION_GRANTED -> notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else -> push.enable()
                        }
                    },
                )
            }
            if (on && !unrestricted) {
                Text(
                    stringResource(R.string.push_battery),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 10.dp),
                )
                OutlinedButton(
                    onClick = {
                        context.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
                        )
                    },
                    modifier = Modifier.padding(top = 6.dp),
                ) { Text(stringResource(R.string.push_battery_button)) }
            }
        }
    }
}
