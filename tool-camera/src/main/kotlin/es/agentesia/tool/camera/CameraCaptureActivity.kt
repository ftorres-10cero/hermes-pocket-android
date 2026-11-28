package es.agentesia.tool.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import es.agentesia.core.model.ToolErrorCodes
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Pantalla de captura de `camera.capture`: vista previa a pantalla completa, cuenta atrás visible,
 * botón Cancelar (y Parar en vídeo). Guarda en la galería y devuelve metadatos a [CameraSession].
 */
class CameraCaptureActivity : ComponentActivity() {

    private lateinit var request: CaptureRequest
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var countdown: TextView
    private lateinit var action: Button
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var flow: Job? = null
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra(EXTRA_REQUEST_ID, -1)
        request = CameraSession.request(id) ?: run {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildLayout())
        CameraSession.onAbandoned = { runOnUiThread { finishWith(null) } }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancelByUser()
        })
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            finishWith(CaptureOutcome.Failed(ToolErrorCodes.PERMISSION_DENIED, "Falta el permiso de cámara"))
            return
        }
        startCamera()
    }

    override fun onStop() {
        super.onStop()
        // Si el usuario sale de la pantalla a mitad, la captura se da por cancelada.
        if (!done && !isChangingConfigurations) cancelByUser()
    }

    override fun onDestroy() {
        CameraSession.onAbandoned = null
        recording?.close()
        if (!done && ::request.isInitialized) {
            CameraSession.complete(request.id, CaptureOutcome.Failed(ToolErrorCodes.USER_REJECTED, "Se cerró la cámara"))
        }
        super.onDestroy()
    }

    // --- Cámara --------------------------------------------------------------------------------

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = try {
                future.get()
            } catch (e: Exception) {
                finishWith(CaptureOutcome.Failed(ToolErrorCodes.UNAVAILABLE, "La cámara no está disponible"))
                return@addListener
            }
            val selector = if (request.frontLens) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            if (!provider.hasCamera(selector)) {
                val which = if (request.frontLens) "delantera" else "trasera"
                finishWith(CaptureOutcome.Failed(ToolErrorCodes.UNAVAILABLE, "No hay cámara $which"))
                return@addListener
            }
            val previewUseCase = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            val useCase = if (request.video) {
                val recorder = Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                    .build()
                VideoCapture.withOutput(recorder).also { videoCapture = it }
            } else {
                ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build().also { imageCapture = it }
            }
            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, previewUseCase, useCase)
            } catch (e: Exception) {
                finishWith(CaptureOutcome.Failed(ToolErrorCodes.UNAVAILABLE, "No se pudo abrir la cámara"))
                return@addListener
            }
            flow = lifecycleScope.launch { runCountdownAndCapture() }
        }, ContextCompat.getMainExecutor(this))
    }

    private suspend fun runCountdownAndCapture() {
        status.text = if (request.video) getString(R.string.cam_video, request.maxSeconds) else getString(R.string.cam_photo)
        for (n in request.countdownSeconds downTo 1) {
            countdown.text = n.toString()
            delay(1_000)
        }
        countdown.text = ""
        if (request.video) recordVideo() else takePhoto()
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        status.text = getString(R.string.cam_taking)
        val name = fileName("foto", "jpg")
        val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ImageCapture.OutputFileOptions.Builder(
                contentResolver,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                mediaValues(name, "image/jpeg", Environment.DIRECTORY_PICTURES),
            ).build()
        } else {
            ImageCapture.OutputFileOptions.Builder(File(ownDir(Environment.DIRECTORY_PICTURES), name)).build()
        }
        capture.takePicture(options, ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                val uri = output.savedUri ?: run {
                    finishWith(CaptureOutcome.Failed(ToolErrorCodes.FAILED, "La foto no se guardó"))
                    return
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
                finishWith(CaptureOutcome.Saved(buildJsonObject {
                    put("kind", "photo")
                    put("uri", uri.toString())
                    put("mime", "image/jpeg")
                    put("size_bytes", sizeOf(uri))
                    put("width", bounds.outWidth)
                    put("height", bounds.outHeight)
                }))
            }

            override fun onError(exception: ImageCaptureException) {
                finishWith(CaptureOutcome.Failed(ToolErrorCodes.FAILED, "No se pudo hacer la foto"))
            }
        })
    }

    @SuppressLint("MissingPermission") // el audio solo se activa si el permiso está concedido
    private fun recordVideo() {
        val capture = videoCapture ?: return
        val name = fileName("video", "mp4")
        val pending = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            capture.output.prepareRecording(
                this,
                MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                    .setContentValues(mediaValues(name, "video/mp4", Environment.DIRECTORY_MOVIES))
                    .build(),
            )
        } else {
            capture.output.prepareRecording(this, FileOutputOptions.Builder(File(ownDir(Environment.DIRECTORY_MOVIES), name)).build())
        }
        val withAudio = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (withAudio) pending.withAudioEnabled()
        action.text = getString(R.string.cam_stop)
        action.setOnClickListener { recording?.stop() }
        recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Status -> {
                    val seconds = TimeUnit.NANOSECONDS.toSeconds(event.recordingStats.recordedDurationNanos)
                    status.text = getString(R.string.cam_recording, seconds, request.maxSeconds) + if (withAudio) "" else getString(R.string.cam_no_sound)
                }
                is VideoRecordEvent.Finalize -> onVideoFinalized(event)
                else -> Unit
            }
        }
        lifecycleScope.launch {
            delay(request.maxSeconds * 1_000L)
            recording?.stop()
        }
    }

    private fun onVideoFinalized(event: VideoRecordEvent.Finalize) {
        recording = null
        val uri = event.outputResults.outputUri
        if (done) {
            // Cancelada a mitad: no se deja un vídeo que el usuario no quería.
            if (uri != Uri.EMPTY) runCatching { contentResolver.delete(uri, null, null) }
            return
        }
        if (event.hasError() && event.error != VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED || uri == Uri.EMPTY) {
            if (uri != Uri.EMPTY) runCatching { contentResolver.delete(uri, null, null) }
            finishWith(CaptureOutcome.Failed(ToolErrorCodes.FAILED, "No se pudo grabar el vídeo"))
            return
        }
        val (width, height) = videoSize(uri)
        finishWith(CaptureOutcome.Saved(buildJsonObject {
            put("kind", "video")
            put("uri", uri.toString())
            put("mime", "video/mp4")
            put("size_bytes", event.recordingStats.numBytesRecorded)
            put("width", width)
            put("height", height)
            put("duration_ms", TimeUnit.NANOSECONDS.toMillis(event.recordingStats.recordedDurationNanos))
        }))
    }

    // --- Resultado -----------------------------------------------------------------------------

    private fun cancelByUser() {
        if (done) return
        flow?.cancel()
        recording?.close()
        finishWith(CaptureOutcome.Failed(ToolErrorCodes.USER_REJECTED, "El usuario canceló la captura"))
    }

    /** `null`: la herramienta ya dejó de esperar; solo se cierra la pantalla. */
    private fun finishWith(outcome: CaptureOutcome?) {
        if (done) return
        done = true
        outcome?.let { CameraSession.complete(request.id, it) }
        finish()
    }

    // --- Utilidades ----------------------------------------------------------------------------

    private fun fileName(prefix: String, ext: String) =
        prefix + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()) + "." + ext

    private fun mediaValues(name: String, mime: String, folder: String) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/AgenteIA")
    }

    /** Antes de Android 10: carpeta propia de la app (no aparece en la galería). */
    private fun ownDir(type: String) = File(getExternalFilesDir(type) ?: filesDir, "AgenteIA").apply { mkdirs() }

    private fun sizeOf(uri: Uri): Long {
        if (uri.scheme == "file") return File(uri.path!!).length()
        return contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        } ?: 0L
    }

    private fun videoSize(uri: Uri): Pair<Int, Int> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) h to w else w to h
        } catch (e: Exception) {
            0 to 0
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun buildLayout(): FrameLayout {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val pill = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(0x990D1A2D.toInt())
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            background = pill
            setPadding(dp(16), dp(8), dp(16), dp(8))
            text = getString(R.string.cam_opening)
        }
        root.addView(status, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(48) })

        countdown = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 120f
            setShadowLayer(12f, 0f, 0f, Color.BLACK)
        }
        root.addView(countdown, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        action = Button(this).apply {
            text = getString(R.string.cam_cancel)
            textSize = 16f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(0xFFE8635B.toInt())
            }
            minHeight = dp(56)
            setPadding(dp(32), 0, dp(32), 0)
            setOnClickListener { cancelByUser() }
        }
        root.addView(action, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, dp(56), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(56) })
        return root
    }

    companion object {
        const val EXTRA_REQUEST_ID = "request_id"
    }
}
