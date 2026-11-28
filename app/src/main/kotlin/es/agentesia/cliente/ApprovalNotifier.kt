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
import es.agentesia.core.model.ApprovalRequest
import es.agentesia.core.network.ApiException
import es.agentesia.core.network.GatewayNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Peticiones de permiso del agente (documentacion/39 §10) fuera del chat: notificación con un botón por
 * opción. Llegan por el WebSocket con la app en segundo plano ([pending]) o como aviso push con la app
 * cerrada ([showFromPush]). Los botones responden por REST ([ApprovalReceiver]).
 */
class ApprovalNotifier(
    private val context: Context,
    scope: CoroutineScope,
    pending: StateFlow<List<ApprovalRequest>>,
    foreground: StateFlow<Boolean>,
    private val agentName: () -> String,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val shown = mutableSetOf<String>()

    /**
     * Las que llegaron por push (p. ej. permisos de una puerta del servidor, que no están en [pending] porque no
     * vienen de la conversación): no se quitan porque cambie [pending], solo al volver la app al frente (el
     * Gateway las manda entonces al chat), al responderlas o al caducar la notificación.
     */
    private val fromPush = mutableSetOf<String>()

    init {
        scope.launch {
            combine(pending, foreground) { list, fg -> list to fg }.collect { (all, fg) ->
                synchronized(shown) {
                    val list = if (fg) emptyList() else all
                    val ids = list.map { it.id }.toSet()
                    // Resueltas o caducadas (o la app vuelve al frente, donde ya se ven en el chat): fuera.
                    val keep = if (fg) ids else ids + fromPush
                    (shown - keep).forEach { manager.cancel(TAG, it.hashCode()) }
                    shown.retainAll(keep)
                    if (fg) fromPush.clear()
                    list.filter { it.id !in shown }.forEach { show(it.id, it.description, it.command, it.choices) }
                }
            }
        }
    }

    fun showFromPush(notification: GatewayNotification) {
        val id = notification.approvalId ?: return
        synchronized(shown) {
            fromPush += id
            show(id, notification.text, "", notification.choices.ifEmpty { listOf("once", "deny") }, notification.agentName)
        }
    }

    fun cancel(id: String) {
        manager.cancel(TAG, id.hashCode())
        synchronized(shown) {
            shown.remove(id)
            fromPush.remove(id)
        }
    }

    fun showResult(id: String, text: String) {
        if (!canNotify()) return
        ensureChannel()
        manager.notify(
            TAG, id.hashCode(),
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(context.getString(R.string.approval_notif_title, agentName()))
                .setContentText(text)
                .setAutoCancel(true)
                .setTimeoutAfter(15_000)
                .build(),
        )
    }

    private fun show(id: String, description: String, command: String, choices: List<String>, fromName: String? = null) {
        if (!canNotify()) return
        ensureChannel()
        val body = listOf(description, command).filter { it.isNotBlank() }.joinToString("\n")
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, id.hashCode(), it, PendingIntent.FLAG_IMMUTABLE)
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.approval_notif_title, fromName ?: agentName()))
            .setContentText(body.lineSequence().firstOrNull().orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setTimeoutAfter(300_000)
            .setContentIntent(open)
        // Android muestra como mucho tres botones: denegar, una vez y el más amplio que se ofrezca.
        val buttons = listOfNotNull(
            "deny".takeIf { it in choices },
            "once".takeIf { it in choices },
            listOf("session", "always").firstOrNull { it in choices },
        )
        buttons.forEach { choice -> builder.addAction(0, context.getString(labelOf(choice)), answerIntent(id, choice)) }
        manager.notify(TAG, id.hashCode(), builder.build())
        shown += id
    }

    private fun labelOf(choice: String) = when (choice) {
        "once" -> R.string.approval_notif_once
        "session" -> R.string.approval_notif_session
        "always" -> R.string.approval_notif_always
        else -> R.string.approval_notif_deny
    }

    private fun answerIntent(id: String, choice: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        (id + choice).hashCode(),
        Intent(context, ApprovalReceiver::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_CHOICE, choice),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.channel_approval), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_approval_desc)
            },
        )
    }

    companion object {
        private const val CHANNEL_ID = "permisos_agente"
        private const val TAG = "permiso"
        internal const val EXTRA_ID = "approval_id"
        internal const val EXTRA_CHOICE = "choice"
    }
}

/** Botón de la notificación: responde por REST (funciona con la app cerrada). */
class ApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(ApprovalNotifier.EXTRA_ID) ?: return
        val choice = intent.getStringExtra(ApprovalNotifier.EXTRA_CHOICE) ?: return
        val container = (context.applicationContext as? AgentApp)?.container ?: return
        val notifier = container.approvalNotifier
        notifier.cancel(id)
        val result = goAsync()
        container.scope.launch {
            val text = try {
                container.coordinator.answerApprovalRest(id, choice)
                context.getString(if (choice == "deny") R.string.approval_notif_denied else R.string.approval_notif_allowed)
            } catch (e: ApiException) {
                if (e.httpCode == 404 || e.httpCode == 409) context.getString(R.string.approval_notif_expired) else e.message
            } catch (e: IOException) {
                context.getString(R.string.approval_notif_failed)
            }
            notifier.showResult(id, text.orEmpty())
            result.finish()
        }
    }
}
