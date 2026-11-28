package es.agentesia.cliente

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import es.agentesia.feature.chat.InboxItem
import es.agentesia.feature.chat.NotificationInbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * Si llega la respuesta del agente con la app en segundo plano (el usuario preguntó y se fue a otra
 * app), lo avisa con una notificación que muestra la respuesta y abre el chat. Se retira al volver a
 * la app. En la charla de voz no se avisa: la respuesta ya se lee en voz alta.
 *
 * También pinta los avisos push con la app cerrada ([PushManager], documentacion/39 §9): respuestas
 * ([showReply]) y avisos que manda el agente ([showAlert], canal propio de importancia alta).
 *
 * Todo lo que notifica queda en la bandeja de la app ([NotificationInbox]). Tocar la notificación abre
 * la bandeja; «Hablar de esto» abre una conversación nueva con el aviso ya escrito.
 */
class ReplyNotifier(
    private val context: Context,
    scope: CoroutineScope,
    replies: Flow<String>,
    private val foreground: StateFlow<Boolean>,
    private val voiceChatActive: () -> Boolean,
    private val inbox: NotificationInbox,
    /** Icono de un agente (bytes de la imagen), si se conoce. */
    private val agentIcon: (String) -> ByteArray? = { null },
    private val agentName: () -> String,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        scope.launch {
            replies.collect { reply -> if (!foreground.value && !voiceChatActive()) showReply(reply) }
        }
        scope.launch {
            foreground.filter { it }.collect { manager.cancel(TAG, ID) }
        }
    }

    /** [fromName]/[agent]: agente que responde (aviso push); sin ellos, el de ajustes. */
    fun showReply(reply: String, fromName: String? = null, agent: String? = null) {
        if (!canNotify() || reply.isBlank()) return
        ensureChannel(CHANNEL_ID, R.string.channel_replies, R.string.channel_replies_desc, NotificationManager.IMPORTANCE_DEFAULT)
        val inboxId = inbox.add(InboxItem.REPLY, fromName, reply)
        val text = reply.take(MAX_CHARS)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.notif_reply_title, fromName ?: agentName()))
            .setLargeIcon(largeIcon(agent))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(open(MainActivity.OPEN_INBOX, null, ID))
            .addAction(0, context.getString(R.string.notif_action_discuss), open(MainActivity.OPEN_DISCUSS, inboxId, ID + 1))
            .build()
        // Una sola notificación: la respuesta más reciente sustituye a la anterior.
        manager.notify(TAG, ID, notification)
    }

    /** Aviso que manda el agente (herramienta `notify`, tareas programadas): uno por aviso. */
    fun showAlert(title: String?, message: String, agent: String? = null) {
        if (!canNotify() || message.isBlank()) return
        ensureChannel(ALERT_CHANNEL_ID, R.string.channel_alerts, R.string.channel_alerts_desc, NotificationManager.IMPORTANCE_HIGH)
        val inboxId = inbox.add(InboxItem.NOTIFY, title, message)
        val text = message.take(MAX_CHARS)
        val id = (System.currentTimeMillis() and 0x3fffffff).toInt() * 2
        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title ?: context.getString(R.string.notif_alert_title, agentName()))
            .setLargeIcon(largeIcon(agent))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open(MainActivity.OPEN_INBOX, null, id))
            .addAction(0, context.getString(R.string.notif_action_discuss), open(MainActivity.OPEN_DISCUSS, inboxId, id + 1))
            .build()
        manager.notify(ALERT_TAG, id, notification)
    }

    /** Icono del agente que avisa, para que se vea quién lo manda; `null` si no se conoce. */
    private fun largeIcon(agent: String?): android.graphics.Bitmap? =
        agent?.let(agentIcon)?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }

    /** Abre la app en la bandeja o en «hablar de este aviso» ([inboxId]). */
    private fun open(what: String, inboxId: String?, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_OPEN, what)
                .putExtra(MainActivity.EXTRA_INBOX_ID, inboxId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel(id: String, name: Int, desc: Int, importance: Int) {
        if (manager.getNotificationChannel(id) != null) return
        manager.createNotificationChannel(
            NotificationChannel(id, context.getString(name), importance).apply { description = context.getString(desc) },
        )
    }

    private companion object {
        const val CHANNEL_ID = "respuestas"
        const val TAG = "respuesta"
        const val ALERT_CHANNEL_ID = "avisos"
        const val ALERT_TAG = "aviso"
        const val ID = 1
        const val MAX_CHARS = 1_000
    }
}
