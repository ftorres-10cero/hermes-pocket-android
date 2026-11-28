package es.agentesia.cliente

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import es.agentesia.feature.chat.LocalFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Ficheros de la conversación en el móvil (documentacion/39 §11): lee los que elige el usuario (selector del
 * sistema, sin permisos de almacenamiento) y guarda los que se bajan en «Descargas/AgenteIA».
 */
class FileTransfer(private val context: Context) {
    private val resolver get() = context.contentResolver

    suspend fun describe(uri: String): LocalFile? = withContext(Dispatchers.IO) {
        try {
            val parsed = Uri.parse(uri)
            var name: String? = null
            var size = -1L
            resolver.query(parsed, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                }
            }
            val fileName = name?.takeIf { it.isNotBlank() } ?: parsed.lastPathSegment ?: "fichero"
            LocalFile(uri, fileName, resolver.getType(parsed) ?: mimeFor(fileName), size)
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    fun open(uri: String): InputStream =
        resolver.openInputStream(Uri.parse(uri)) ?: throw IOException("No se puede leer el fichero")

    /** Guarda [input] como [name] en «Descargas/AgenteIA» y devuelve la URI con la que se abre. */
    fun saveToDownloads(name: String, mime: String, input: InputStream): String {
        val type = mime.ifBlank { mimeFor(name) }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, type)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AgenteIA")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("No se pudo crear el fichero en Descargas")
            try {
                resolver.openOutputStream(uri)?.use { input.copyTo(it) } ?: throw IOException("No se pudo escribir en Descargas")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: IOException) {
                resolver.delete(uri, null, null)
                throw e
            }
            uri.toString()
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "AgenteIA").apply { mkdirs() }
            val file = uniqueFile(dir, name)
            file.outputStream().use { input.copyTo(it) }
            FileProvider.getUriForFile(context, "${context.packageName}.ficheros", file).toString()
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var file = File(dir, name)
        var n = 1
        while (file.exists()) file = File(dir, "$base (${++n})$ext")
        return file
    }

    private fun mimeFor(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
}
