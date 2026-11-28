package es.agentesia.tool.accessibility

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Aviso permanente mientras el agente controla otras apps, con un botón «Parar» que apaga el
 * interruptor maestro. Se retira solo tras [IDLE_MS] sin acciones.
 */
object ControlNotifier {
    /** Lo cablea la app: apaga «Permitir controlar otras apps». */
    @Volatile
    var onStop: (() -> Unit)? = null

    @Volatile
    var lastActionAtMillis = 0L
        private set

    const val IDLE_MS = 120_000L
    private const val CHANNEL_ID = "control_apps"
    private const val NOTIFICATION_ID = 4201
    internal const val ACTION_STOP = "es.agentesia.tool.accessibility.STOP"

    /** `true` si el agente ha actuado sobre otra app hace poco (la app mantiene la conexión viva). */
    fun recentlyActive(now: Long = System.currentTimeMillis()) = now - lastActionAtMillis < IDLE_MS

    fun actionPerformed(context: Context, agentName: String, appLabel: String) {
        lastActionAtMillis = System.currentTimeMillis()
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.ctl_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.ctl_channel_desc)
                },
            )
        }
        val stop = PendingIntent.getBroadcast(
            context, 0, Intent(context, ControlStopReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_control)
            .setContentTitle(context.getString(R.string.ctl_title, agentName))
            .setContentText(context.getString(R.string.ctl_text, appLabel))
            .setOngoing(true)
            .setTimeoutAfter(IDLE_MS)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, context.getString(R.string.ctl_stop), stop)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    internal fun dismiss(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}

class ControlStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ControlNotifier.ACTION_STOP) return
        ControlNotifier.onStop?.invoke()
        ControlNotifier.dismiss(context)
    }
}
