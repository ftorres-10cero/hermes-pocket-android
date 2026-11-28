package es.agentesia.tool.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Graba audio en un servicio en primer plano (tipo `microphone`) con una notificación visible y un
 * botón para parar. Guarda en MediaStore (Grabaciones/AgenteIA) o, antes de Android 10, en la
 * carpeta de la app.
 */
class RecordingService : Service() {

    private val hub = RecordingHub.shared
    private var recorder: MediaRecorder? = null
    private var output: Output? = null
    private var startedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent.getIntExtra(EXTRA_MAX_SECONDS, DEFAULT_MAX_SECONDS))
            ACTION_STOP -> stopRecording()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (recorder != null) stopRecording()
        super.onDestroy()
    }

    private fun start(maxSeconds: Int) {
        if (recorder != null) return
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), foregroundType())
        } catch (e: Exception) {
            // Android 14+ impide iniciarlo desde segundo plano o sin permiso de micrófono.
            hub.failed("Android no permite iniciar la grabación ahora")
            stopSelf()
            return
        }
        val out = try {
            createOutput()
        } catch (e: Exception) {
            fail("No se pudo crear el archivo de audio")
            return
        }
        output = out
        try {
            recorder = newRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128_000)
                setAudioSamplingRate(44_100)
                setMaxDuration(maxSeconds * 1000)
                setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stopRecording()
                }
                out.pfd?.let { setOutputFile(it.fileDescriptor) } ?: setOutputFile(out.file!!.absolutePath)
                prepare()
                start()
            }
            startedAt = SystemClock.elapsedRealtime()
            hub.started(out.uri.toString(), maxSeconds)
        } catch (e: Exception) {
            recorder?.release()
            recorder = null
            out.discard(this)
            output = null
            fail("No se pudo iniciar la grabación (¿micrófono ocupado?)")
        }
    }

    private fun stopRecording() {
        val r = recorder ?: run {
            stopSelf()
            return
        }
        recorder = null
        val out = output!!
        output = null
        val duration = SystemClock.elapsedRealtime() - startedAt
        val ok = try {
            r.stop()
            true
        } catch (e: RuntimeException) {
            false // demasiado corta: MediaRecorder no llegó a escribir nada
        } finally {
            r.release()
        }
        if (ok) {
            val size = out.finish(this)
            hub.finished(FinishedRecording(out.uri.toString(), duration, size, MIME))
        } else {
            out.discard(this)
            hub.failed("La grabación era demasiado corta")
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(message: String) {
        hub.failed(message)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else MediaRecorder()

    private fun foregroundType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.rec_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    description = getString(R.string.rec_channel_desc)
                },
            )
        }
        val stop = PendingIntent.getService(
            this, 0, Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 1, it, PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(getString(R.string.rec_title))
            .setContentText(getString(R.string.rec_text))
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(0, getString(R.string.rec_stop), stop)
            .build()
    }

    /** Destino de la grabación: entrada de MediaStore (Android 10+) o archivo propio. */
    private class Output(val uri: Uri, val pfd: ParcelFileDescriptor?, val file: File?) {
        fun finish(context: Context): Long {
            pfd?.close()
            if (file != null) return file.length()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            }
            return context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) it.getLong(0) else 0L
            } ?: 0L
        }

        fun discard(context: Context) {
            runCatching { pfd?.close() }
            if (file != null) file.delete() else runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }

    private fun createOutput(): Output {
        val name = "grabacion_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()) + ".m4a"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val folder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, MIME)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/AgenteIA")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore no creó la entrada")
            val pfd = contentResolver.openFileDescriptor(uri, "w") ?: error("Sin descriptor")
            return Output(uri, pfd, null)
        }
        val dir = File(getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: filesDir, "AgenteIA").apply { mkdirs() }
        val file = File(dir, name)
        return Output(Uri.fromFile(file), null, file)
    }

    companion object {
        const val MIME = "audio/mp4"
        const val DEFAULT_MAX_SECONDS = 300
        private const val CHANNEL_ID = "grabaciones"
        private const val NOTIFICATION_ID = 4101
        private const val ACTION_START = "es.agentesia.tool.audio.START"
        private const val ACTION_STOP = "es.agentesia.tool.audio.STOP"
        private const val EXTRA_MAX_SECONDS = "max_seconds"

        fun start(context: Context, maxSeconds: Int) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java).setAction(ACTION_START).putExtra(EXTRA_MAX_SECONDS, maxSeconds),
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecordingService::class.java).setAction(ACTION_STOP))
        }
    }
}
