package es.agentesia.feature.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Ping breve y suave que avisa de que el agente ha terminado una respuesta. Se sintetiza (no hay
 * fichero de sonido), suena con el volumen de sonidos del sistema y se calla si el teléfono está
 * en silencio o vibración.
 */
class ReplyChime(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private val samples = ChimeSound.samples(SAMPLE_RATE)
    private var track: AudioTrack? = null

    /** Llamar desde el hilo principal. */
    fun play() {
        if (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val t = track ?: build()?.also { track = it } ?: return
        runCatching {
            t.stop()
            t.reloadStaticData()
            t.play()
        }
    }

    fun release() {
        track?.release()
        track = null
    }

    private fun build(): AudioTrack? = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
            .also { it.write(samples, 0, samples.size) }
    }.getOrNull()

    private companion object {
        const val SAMPLE_RATE = 44_100
    }
}

/** Forma de onda del ping: seno agudo con un armónico tenue, ataque corto y caída rápida. */
object ChimeSound {
    const val DURATION_MS = 320
    const val FREQUENCY_HZ = 1318.5 // Mi6
    const val PEAK = 0.12 // ~ -18 dBFS: se oye sin molestar

    fun samples(sampleRate: Int): ShortArray {
        val count = sampleRate * DURATION_MS / 1000
        val attack = sampleRate * 6 / 1000
        val release = sampleRate * 30 / 1000
        return ShortArray(count) { i ->
            val t = i.toDouble() / sampleRate
            // Ataque y cierre en rampa: sin ellos el altavoz hace «clic» al empezar y al cortar.
            val envelope = min(1.0, i.toDouble() / attack) * min(1.0, (count - 1 - i).toDouble() / release) * exp(-t / 0.075)
            val wave = sin(2 * PI * FREQUENCY_HZ * t) + 0.25 * sin(2 * PI * FREQUENCY_HZ * 2 * t)
            (wave / 1.25 * envelope * PEAK * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
