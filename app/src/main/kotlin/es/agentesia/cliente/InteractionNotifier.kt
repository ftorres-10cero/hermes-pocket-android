package es.agentesia.cliente

import android.Manifest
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
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.tools.ConfirmAnswer
import es.agentesia.core.tools.InteractionBroker
import es.agentesia.core.tools.PendingInteraction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Con la app en segundo plano (p. ej. mientras el agente maneja Spotify), las confirmaciones no
 * se ven en el chat: se muestran como notificación con «Permitir» y «Cancelar». Las peticiones de
 * permiso de Android necesitan la app, así que su notificación solo la abre.
 */
class InteractionNotifier(
    private val context: Context,
    scope: CoroutineScope,
    broker: InteractionBroker,
    foreground: StateFlow<Boolean>,
    private val agentName: () -> String,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val shown = mutableSetOf<String>()

    init {
        scope.launch {
            combine(broker.pending, foreground) { pending, fg -> if (fg) emptyList() else pending }
                .collect(::render)
        }
    }

    private fun render(pending: List<PendingInteraction>) {
        val ids = pending.map { it.id }.toSet()
        (shown - ids).forEach { manager.cancel(TAG, it.hashCode()) }
        shown.retainAll(ids)
        if (!canNotify()) return
        ensureChannel()
        pending.filter { it.id !in shown }.forEach { interaction ->
            manager.notify(TAG, interaction.id.hashCode(), build(interaction))
            shown += interaction.id
        }
    }

    private fun build(interaction: PendingInteraction): android.app.Notification {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, interaction.id.hashCode(), it, PendingIntent.FLAG_IMMUTABLE)
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setTimeoutAfter(120_000)
            .setContentIntent(open)
        return when (interaction) {
            is PendingInteraction.Confirmation -> builder
                .setContentTitle(context.getString(R.string.notif_confirm_title, agentName()) + if (interaction.risk == RiskLevel.HIGH) context.getString(R.string.notif_high_risk) else "")
                .setContentText(interaction.summary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(interaction.summary))
                .addAction(0, context.getString(R.string.notif_cancel), resolveIntent(interaction.id, false))
                .addAction(0, context.getString(R.string.notif_allow), resolveIntent(interaction.id, true))
                .apply { if (interaction.canAllowAlways) addAction(0, context.getString(R.string.notif_always), resolveIntent(interaction.id, true, always = true)) }
                .build()
            is PendingInteraction.Permission -> builder
                .setContentTitle(context.getString(R.string.notif_permission_title, agentName()))
                .setContentText(context.getString(R.string.notif_permission_text))
                .build()
        }
    }

    private fun resolveIntent(id: String, accept: Boolean, always: Boolean = false): PendingIntent = PendingIntent.getBroadcast(
        context,
        (id + accept + always).hashCode(),
        Intent(context, InteractionReceiver::class.java)
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_ACCEPT, accept).putExtra(EXTRA_ALWAYS, always),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_confirm), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_confirm_desc)
            },
        )
    }

    companion object {
        private const val CHANNEL_ID = "confirmaciones"
        private const val TAG = "interaccion"
        internal const val EXTRA_ID = "id"
        internal const val EXTRA_ACCEPT = "accept"
        internal const val EXTRA_ALWAYS = "always"
    }
}

/** Respuesta desde la notificación: resuelve la confirmación pendiente en el broker. */
class InteractionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(InteractionNotifier.EXTRA_ID) ?: return
        val app = context.applicationContext as? AgentApp ?: return
        val answer = when {
            intent.getBooleanExtra(InteractionNotifier.EXTRA_ALWAYS, false) -> ConfirmAnswer.ALLOW_ALWAYS
            intent.getBooleanExtra(InteractionNotifier.EXTRA_ACCEPT, false) -> ConfirmAnswer.ALLOW_ONCE
            else -> ConfirmAnswer.REJECT
        }
        app.container.broker.answer(id, answer)
    }
}
