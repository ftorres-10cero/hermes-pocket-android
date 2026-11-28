package es.agentesia.feature.settings

import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Permisos de Android que usan las herramientas, tal como se muestran en Ajustes. */
enum class DevicePermission(val label: Int, val usedFor: Int?, val runtime: List<String>) {
    CAMERA(R.string.perm_camera, R.string.perm_camera_use, listOf(Manifest.permission.CAMERA)),
    MICROPHONE(R.string.perm_mic, R.string.perm_mic_use, listOf(Manifest.permission.RECORD_AUDIO)),
    LOCATION(
        R.string.perm_location,
        null,
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
    ),
    NOTIFICATIONS(
        R.string.perm_notifications,
        R.string.perm_notifications_use,
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList(),
    ),
    ACCESSIBILITY(R.string.perm_accessibility, R.string.perm_accessibility_use, emptyList()),
}

/** Estado actual de un permiso; se consulta de nuevo cada vez que la pantalla vuelve al frente. */
fun DevicePermission.isGranted(context: Context): Boolean = when (this) {
    DevicePermission.NOTIFICATIONS -> NotificationManagerCompat.from(context).areNotificationsEnabled()
    DevicePermission.ACCESSIBILITY -> isAccessibilityServiceEnabled(context)
    else -> runtime.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
}

/** `true` si algún permiso de la lista (basta uno, como en `DeviceTool.permissionsAnyOf`) está concedido. */
fun anyGranted(context: Context, permissions: List<String>): Boolean =
    permissions.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

/** El servicio de accesibilidad de esta app está activado en Ajustes del sistema. */
fun isAccessibilityServiceEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        ?: return false
    return enabled.split(':').any { it.substringBefore('/') == context.packageName }
}

/** Contador que cambia cada vez que la pantalla vuelve a primer plano, para releer permisos. */
@Composable
internal fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    return tick
}

/** Tarjeta «Permisos de Android»: qué está concedido y un botón para cada cosa que falta. */
@Composable
internal fun AndroidPermissionsCard() {
    val context = LocalContext.current
    val tick = rememberResumeTick()
    var afterRequest by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        afterRequest++
        // Denegado sin diálogo (ya se había denegado dos veces): solo queda la ficha de la app.
        if (result.isNotEmpty() && result.values.none { it }) openAppDetails(context)
    }
    SettingsCard {
        Text(stringResource(R.string.android_permissions), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(R.string.android_permissions_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        DevicePermission.entries.forEachIndexed { index, permission ->
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
            // Se relee al volver de Ajustes del sistema o del diálogo de permisos.
            val granted = remember(tick, afterRequest) { permission.isGranted(context) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(granted)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(permission.label), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(if (granted) R.string.granted else R.string.not_granted) + " · " +
                            (permission.usedFor?.let { stringResource(it) } ?: "device.location"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!granted) {
                    TextButton(onClick = {
                        when {
                            permission == DevicePermission.ACCESSIBILITY ->
                                openSettings(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            permission.runtime.isEmpty() -> openAppNotificationSettings(context)
                            else -> launcher.launch(permission.runtime.toTypedArray())
                        }
                    }) { Text(stringResource(if (permission.runtime.isEmpty()) R.string.open_settings else R.string.grant)) }
                }
            }
        }
        if (!DevicePermission.ACCESSIBILITY.isGranted(context) && Build.VERSION.SDK_INT >= 33) {
            Text(
                stringResource(R.string.restricted_settings),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
internal fun StatusDot(granted: Boolean) {
    Box(
        Modifier
            .size(10.dp)
            .background(if (granted) Color(0xFF1F9D6E) else MaterialTheme.colorScheme.error, CircleShape),
    )
}

internal fun openAppDetails(context: Context) = openSettings(
    context,
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
)

private fun openAppNotificationSettings(context: Context) = openSettings(
    context,
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
)

private fun openSettings(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
