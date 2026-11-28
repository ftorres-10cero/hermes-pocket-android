package es.agentesia.cliente

import android.app.Application
import android.content.Context
import es.agentesia.core.common.AppLanguage
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import es.agentesia.tool.accessibility.ControlNotifier
import es.agentesia.tool.audio.RecordingHub
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AgentApp : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguage.wrap(base))
    }

    lateinit var container: AppContainer
        private set

    private var stopJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.push.onAppStart()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                container.foreground.value = true
                stopJob?.cancel()
                container.coordinator.start()
            }

            override fun onStop(owner: LifecycleOwner) {
                container.foreground.value = false
                container.history.flush()
                // Margen para que termine un turno si el usuario sale un momento (p. ej. a Maps).
                // Sin servicio en primer plano no se mantiene la conexión en segundo plano (doc 03),
                // salvo mientras el agente está manejando otras apps, grabando o en charla de voz, o
                // mientras prepara una respuesta (hasta `MAX_BUSY_MILLIS`): al llegar, `ReplyNotifier` avisa.
                stopJob = container.scope.launch {
                    val since = System.currentTimeMillis()
                    do {
                        delay(BACKGROUND_GRACE_MILLIS)
                        val busy = container.conversation.agentBusy.value &&
                            System.currentTimeMillis() - since < MAX_BUSY_MILLIS
                    } while (busy || ControlNotifier.recentlyActive() || RecordingHub.shared.isRecording ||
                        container.voiceChat.state.value.active)
                    container.coordinator.stop()
                }
            }
        })
    }

    private companion object {
        const val BACKGROUND_GRACE_MILLIS = 60_000L
        const val MAX_BUSY_MILLIS = 10 * 60_000L
    }
}
