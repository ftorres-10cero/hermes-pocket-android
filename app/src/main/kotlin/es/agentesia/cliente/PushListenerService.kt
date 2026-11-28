package es.agentesia.cliente

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import es.agentesia.core.network.Backoff
import es.agentesia.core.network.ApiException
import es.agentesia.core.network.GatewayNotification
import es.agentesia.core.network.NotificationListener
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Escucha los avisos con la app cerrada (documentacion/39 §9): WebSocket con el canal de avisos del propio
 * Gateway, dentro de un servicio en primer plano (Android no deja mantener una conexión abierta de otra
 * forma). Se reconecta con espera creciente y en cuanto vuelve la red. Arranca con la app y al
 * encender el móvil ([PushBootReceiver]) si los avisos están activados.
 */
class PushListenerService : Service() {
    private val container get() = (application as AgentApp).container
    private val handler = Handler(Looper.getMainLooper())
    private val backoff = Backoff(baseMillis = 2_000, maxMillis = 5 * 60_000)
    private var attempt = 0
    private var connected = false
    private lateinit var listener: NotificationListener
    private var connecting: Job? = null

    /** Hay una conexión en curso (aún sin abrir ni fallar): no se lanza otra en paralelo. */
    private val inFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private var renewedAfterAuthError = false
    private val reconnect = Runnable { connect() }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handler.post {
                if (!connected) {
                    attempt = 0
                    handler.removeCallbacks(reconnect)
                    connect()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val client = container.http.newBuilder().pingInterval(50, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
        listener = NotificationListener(client)
        startInForeground()
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Arrancar el servicio otra vez (al abrir la app, al activar los avisos) no debe cortar una conexión viva.
        if (!connected) {
            handler.removeCallbacks(reconnect)
            connect()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(reconnect)
        connecting?.cancel()
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
        listener.close()
        container.push.onListening(false)
        super.onDestroy()
    }

    private fun connect() {
        // Arrancar el servicio y recuperar la red a la vez llamaba aquí dos veces y abría dos escuchas.
        if (!inFlight.compareAndSet(false, true)) return
        connecting?.cancel()
        connecting = container.scope.launch {
            val config = container.push.listenConfig() ?: run {
                inFlight.set(false)
                stopSelf()
                return@launch
            }
            // La credencial del móvil emparejado puede requerir firmar un reto (red): fuera del hilo principal.
            val bearer = try {
                config.credentials.bearer()
            } catch (e: ApiException) {
                inFlight.set(false)
                if (e.isAuthError) authRejected(config.credentials.renewable) else retryLater(e.httpCode)
                return@launch
            } catch (e: java.io.IOException) {
                inFlight.set(false)
                retryLater(null)
                return@launch
            }
            listener.connect(config.normalizedBaseUrl, bearer, container.push.lastId, object : NotificationListener.Callbacks {
                override fun onOpen() = handler.post {
                    inFlight.set(false)
                    connected = true
                    renewedAfterAuthError = false
                    container.push.onListening(true)
                }.let { }

                // La espera entre reintentos solo vuelve a empezar cuando la conexión ha demostrado seguir viva.
                override fun onAlive() = handler.post { attempt = 0 }.let { }

                override fun onNotification(notification: GatewayNotification) {
                    container.push.lastId = notification.id
                    container.push.handle(notification, container.replyNotifier, container.foreground.value, container.approvalNotifier)
                }

                override fun onClosed(authRejected: Boolean, httpCode: Int?) = handler.post {
                    inFlight.set(false)
                    connected = false
                    container.push.onListening(false)
                    if (authRejected) {
                        config.credentials.invalidate()
                        authRejected(config.credentials.renewable)
                    } else {
                        retryLater(httpCode)
                    }
                }.let { }
            })
        }
    }

    /** Credencial rechazada: con un móvil emparejado se pide otro token una vez; si vuelve a fallar, se para. */
    private fun authRejected(renewable: Boolean) = handler.post {
        if (renewable && !renewedAfterAuthError) {
            renewedAfterAuthError = true
            handler.removeCallbacks(reconnect)
            connect()
        } else {
            container.push.onAuthError()
            stopSelf()
        }
    }.let { }

    private fun retryLater(httpCode: Int?) = handler.post {
        val delay = backoff.delayFor(++attempt)
        handler.removeCallbacks(reconnect)
        handler.postDelayed(reconnect, if (httpCode == 429) maxOf(delay, 60_000L) else delay)
    }.let { }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.channel_push_listener), NotificationManager.IMPORTANCE_MIN).apply {
                    description = getString(R.string.channel_push_listener_desc)
                    setShowBadge(false)
                },
            )
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(getString(R.string.push_listener_title))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "escucha_avisos"
        private const val NOTIFICATION_ID = 4201

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, PushListenerService::class.java))
            } catch (e: IllegalStateException) {
                // Android 12+ no deja arrancar servicios en primer plano desde segundo plano: se reintenta al abrir la app.
                Log.w("PushListener", "no se pudo arrancar la escucha de avisos: ${e.javaClass.simpleName}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PushListenerService::class.java))
        }
    }
}

/** Vuelve a escuchar los avisos al encender el móvil o al actualizar la app. */
class PushBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as? AgentApp ?: return
        if (app.container.push.wanted) PushListenerService.start(context)
    }
}
