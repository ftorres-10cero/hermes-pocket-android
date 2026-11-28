package es.agentesia.cliente

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import es.agentesia.core.common.AppSettings
import es.agentesia.feature.chat.VoiceChatUi
import es.agentesia.feature.chat.VoicePhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Charla de voz fuera de la pantalla de voz. Servicio en primer plano (tipo `microphone`) para que
 * Android deje seguir escuchando con la app en segundo plano, con notificación fija («Parar») y,
 * si el usuario lo ha permitido, una burbuja flotante sobre las demás apps que lleva de vuelta a
 * la charla o la para.
 */
class VoiceChatService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container get() = (application as AgentApp).container
    private var bubble: Bubble? = null
    private var started = false

    @Volatile
    private var agentName = AppSettings.DEFAULT_AGENT_NAME

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_STOP_CHAT -> container.voiceChat.stop()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start() {
        if (started) return
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(container.voiceChat.state.value), foregroundType())
        } catch (e: Exception) {
            // Android 14+ impide iniciarlo desde segundo plano o sin permiso de micrófono: la charla
            // sigue mientras la app esté a la vista, pero sin burbuja ni notificación.
            stopSelf()
            return
        }
        started = true
        scope.launch { container.settings.settings.collect { agentName = it.agentName } }
        scope.launch {
            combine(container.voiceChat.state, container.foreground, ::Pair).collect { (chat, foreground) ->
                if (!chat.active) {
                    stopSelf()
                    return@collect
                }
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(chat))
                // Dentro de la app ya se ve la píldora; la burbuja es para cuando se usa otra app.
                if (!foreground && Settings.canDrawOverlays(this@VoiceChatService)) {
                    (bubble ?: Bubble().also { bubble = it }).update(chat)
                } else {
                    bubble?.remove()
                    bubble = null
                }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        bubble?.remove()
        bubble = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0

    private fun notification(chat: VoiceChatUi): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.channel_voice), NotificationManager.IMPORTANCE_LOW).apply {
                    description = getString(R.string.channel_voice_desc)
                },
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_voice)
            .setContentTitle(getString(R.string.voice_active))
            .setContentText(phaseText(chat))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openVoiceIntent(this))
            .addAction(0, getString(R.string.voice_stop), stopIntent())
            .build()
    }

    private fun phaseText(chat: VoiceChatUi): String {
        val agent = agentName
        return when {
            chat.muted -> getString(R.string.voice_muted)
            chat.phase == VoicePhase.LISTENING -> getString(R.string.voice_listening)
            chat.phase == VoicePhase.THINKING -> getString(R.string.voice_thinking, agent)
            else -> getString(R.string.voice_speaking, agent)
        }
    }

    private fun stopIntent(): PendingIntent = PendingIntent.getService(
        this, 0, Intent(this, VoiceChatService::class.java).setAction(ACTION_STOP_CHAT),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Burbuja flotante arrastrable: micrófono + estado (abre la charla) y botón de parar. */
    private inner class Bubble {
        private val windowManager = getSystemService(WindowManager::class.java)
        private val label = TextView(this@VoiceChatService).apply {
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 1
            setPadding(dp(8), 0, dp(4), 0)
        }
        private val mic = ImageView(this@VoiceChatService).apply {
            setImageResource(R.drawable.ic_bubble_mic)
            background = circle(0xFF8FB8FF.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = getString(R.string.voice_back)
        }
        private val stop = ImageView(this@VoiceChatService).apply {
            setImageResource(R.drawable.ic_bubble_stop)
            background = circle(0xFFE8635B.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = getString(R.string.voice_stop_desc)
            setOnClickListener { container.voiceChat.stop() }
        }
        private val root = LinearLayout(this@VoiceChatService).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(0xF20D1A2D.toInt())
            }
            setPadding(dp(6), dp(6), dp(6), dp(6))
            elevation = dp(6).toFloat()
            addView(mic, LinearLayout.LayoutParams(dp(36), dp(36)))
            addView(label)
            addView(stop, LinearLayout.LayoutParams(dp(32), dp(32)))
        }
        private val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(160)
        }
        private var attached = false

        init {
            enableDragAndTap(root)
            enableDragAndTap(mic)
            enableDragAndTap(label)
        }

        fun update(chat: VoiceChatUi) {
            label.text = phaseText(chat)
            mic.alpha = if (chat.muted) 0.5f else 1f
            if (attached) return
            try {
                windowManager.addView(root, params)
                attached = true
            } catch (e: RuntimeException) {
                // Permiso retirado entre la comprobación y el alta de la ventana.
            }
        }

        fun remove() {
            if (!attached) return
            runCatching { windowManager.removeView(root) }
            attached = false
        }

        /** Arrastrar mueve la burbuja; un toque sin arrastrar abre la charla de voz. */
        @SuppressLint("ClickableViewAccessibility")
        private fun enableDragAndTap(view: View) {
            val slop = ViewConfiguration.get(this@VoiceChatService).scaledTouchSlop
            var downX = 0f
            var downY = 0f
            var startX = 0
            var startY = 0
            var dragging = false
            // Con la burbuja visible (permiso de superposición) Android deja abrir la actividad.
            view.setOnClickListener { runCatching { startActivity(voiceIntent(this@VoiceChatService)) } }
            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        startX = params.x
                        startY = params.y
                        dragging = false
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                            dragging = true
                            v.cancelPendingInputEvents()
                            v.isPressed = false
                        }
                        if (dragging) {
                            params.x = startX + dx.toInt()
                            params.y = startY + dy.toInt()
                            if (attached) windowManager.updateViewLayout(root, params)
                        }
                        dragging
                    }
                    MotionEvent.ACTION_UP -> dragging
                    else -> false
                }
            }
        }

        private fun circle(color: Int) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

        private fun dp(value: Int) = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics,
        ).toInt()
    }

    companion object {
        private const val CHANNEL_ID = "charla_voz"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "es.agentesia.cliente.VOICE_START"
        private const val ACTION_STOP_CHAT = "es.agentesia.cliente.VOICE_STOP"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, VoiceChatService::class.java).setAction(ACTION_START))
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VoiceChatService::class.java))
        }

        /** Abre la app en la pantalla de voz (desde la burbuja o la notificación). */
        fun openVoiceIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 1, voiceIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun voiceIntent(context: Context) = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_VOICE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}
