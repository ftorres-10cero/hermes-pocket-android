package es.agentesia.core.network

import es.agentesia.core.model.ProtocolCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.InputStream

/** Error de la API REST con el formato de doc 11: código estable, mensaje e id de diagnóstico. */
class ApiException(
    val httpCode: Int,
    val code: String,
    override val message: String,
    val diagnosticId: String? = null,
) : IOException(message) {
    val isAuthError: Boolean get() = httpCode == 401 || httpCode == 403
}

@Serializable
private data class ErrorBody(
    val code: String = "",
    val message: String = "",
    @SerialName("diagnostic_id") val diagnosticId: String? = null,
)

/** Error de la API a partir de la respuesta (doc 11). */
internal fun apiError(httpCode: Int, text: String): ApiException {
    val error = runCatching { ProtocolCodec.json.decodeFromString(ErrorBody.serializer(), text) }.getOrNull()
    return ApiException(
        httpCode,
        error?.code?.ifBlank { null } ?: "http_$httpCode",
        error?.message?.ifBlank { null } ?: "Error HTTP $httpCode",
        error?.diagnosticId,
    )
}

/** Modelo que el usuario puede elegir (doc 39 §2, `GET /api/v1/models`). */
@Serializable
data class ModelInfo(
    val id: String,
    val name: String = id,
    val provider: String = "",
    val description: String = "",
    val capabilities: List<String> = emptyList(),
    /** Nombre legible del proveedor; un gateway antiguo no lo envía. */
    @SerialName("provider_name") val providerName: String = "",
    /** Modelo gratuito (no consume saldo). */
    val free: Boolean = false,
    /** `false` si es de pago y su proveedor no tiene saldo: no se puede elegir. Un gateway antiguo no lo envía. */
    val available: Boolean = true,
)

/** Saldo de un proveedor, si el gateway puede consultarlo. [status]: `ok`, `low`, `empty` o `unknown`. */
@Serializable
data class CreditInfo(
    val status: String = UNKNOWN,
    /** Importe con dos decimales y punto (`"4.21"`), en [currency]. */
    val balance: String? = null,
    val currency: String? = null,
) {
    companion object {
        const val OK = "ok"
        const val LOW = "low"
        const val EMPTY = "empty"
        const val UNKNOWN = "unknown"
    }
}

/** Proveedor de modelos. [credit] es `null` si su saldo no se puede consultar. */
@Serializable
data class ProviderInfo(
    val id: String,
    val name: String = id,
    val free: Boolean = false,
    val credit: CreditInfo? = null,
)

@Serializable
data class ModelList(
    val models: List<ModelInfo> = emptyList(),
    val default: String? = null,
    val providers: List<ProviderInfo> = emptyList(),
)

/** Sesión creada; [model] es el modelo activo y [agent] el agente (un gateway antiguo puede no indicarlos). */
data class CreatedSession(val id: String, val model: String?, val agent: String? = null)

/** Agente que se puede elegir (documentacion/39 §2.1, `GET /api/v1/agents`): un profile de Hermes. */
@Serializable
data class AgentInfo(
    val id: String,
    val name: String = id,
    val description: String = "",
    /** Ruta del icono en el gateway (`/api/v1/agents/{id}/icon?v=…`), o `null` si no tiene; `v` cambia con el icono. */
    @SerialName("icon_url") val iconUrl: String? = null,
) {
    /** Versión del icono (el parámetro `v` de [iconUrl]), para guardarlo en caché. */
    val iconVersion: String? get() = iconUrl?.substringAfter("v=", "")?.substringBefore('&')?.takeIf { it.isNotEmpty() }
}

@Serializable
data class AgentList(
    val agents: List<AgentInfo> = emptyList(),
    val default: String = DEFAULT_AGENT,
) {
    companion object {
        const val DEFAULT_AGENT = "default"
    }
}

/** Fichero subido (documentacion/39 §11). */
@Serializable
data class UploadedFile(val id: String, val name: String, val mime: String = "application/octet-stream", val size: Long = 0)

/** Elección de modelo de la sesión actual; la implementa la capa de aplicación. */
interface ModelSelection {
    /** Modelo activo de la sesión, según el servidor; `null` si aún no se sabe. */
    val activeModel: kotlinx.coroutines.flow.StateFlow<String?>

    suspend fun availableModels(): ModelList

    /** Cambia el modelo desde el siguiente turno y lo recuerda para las sesiones nuevas. */
    suspend fun selectModel(id: String)
}

class SessionApi(private val client: OkHttpClient) {

    @Serializable
    private data class SessionCreated(val id: String, val model: String? = null, val agent: String? = null)

    @Serializable
    private data class SessionRequest(val model: String? = null, val agent: String? = null, val context: String? = null)

    @Serializable
    private data class ModelBody(val model: String)

    /** `POST /api/v1/sessions` → id de la nueva sesión. */
    suspend fun createSession(config: ServerConfig): String = openSession(config, null).id

    /**
     * `POST /api/v1/sessions`, pidiendo [model] y [agent] si no son `null`. [context]: conversación anterior que
     * se quiere continuar en esta sesión nueva (documentacion/39 §2.2); acompaña al primer mensaje.
     */
    suspend fun openSession(config: ServerConfig, model: String?, agent: String? = null, context: String? = null): CreatedSession {
        val body = ProtocolCodec.json.encodeToString(SessionRequest.serializer(), SessionRequest(model, agent, context))
        val created = decode(SessionCreated.serializer(), call(config, "/api/v1/sessions", "POST", body))
        return CreatedSession(created.id, created.model, created.agent)
    }

    /** `GET /api/v1/agents`; un gateway sin agentes (404) equivale a solo el principal. */
    suspend fun listAgents(config: ServerConfig): AgentList = try {
        decode(AgentList.serializer(), call(config, "/api/v1/agents", "GET", null))
    } catch (e: ApiException) {
        if (e.httpCode != 404) throw e
        AgentList(listOf(AgentInfo(AgentList.DEFAULT_AGENT)))
    }

    /**
     * `POST /api/v1/sessions/{id}/files` (documentacion/39 §11): sube [length] bytes de [open] como [name]. [progress]
     * recibe los bytes enviados.
     */
    suspend fun uploadFile(
        config: ServerConfig,
        sessionId: String,
        name: String,
        mime: String,
        length: Long,
        open: () -> InputStream,
        progress: (Long) -> Unit = {},
    ): UploadedFile {
        val body = object : RequestBody() {
            override fun contentType() = mime.toMediaTypeOrNull() ?: OCTET
            override fun contentLength() = length
            override fun writeTo(sink: BufferedSink) {
                open().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        sink.write(buffer, 0, n)
                        sent += n
                        progress(sent)
                    }
                }
            }
        }
        val fileHeaders = mapOf("X-File-Name" to java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20"))
        val text = withRenewal(config) { bearer ->
            execute(config, "/api/v1/sessions/${encode(sessionId)}/files", bearer) { it.post(body).apply { fileHeaders.forEach { (k, v) -> header(k, v) } } }
        }
        return decode(UploadedFile.serializer(), text)
    }

    /** `GET /api/v1/files/{id}`: copia el contenido en [sink] (recibe el flujo y el tamaño, o -1 si no se sabe). */
    suspend fun <T> downloadFile(config: ServerConfig, fileId: String, sink: (InputStream, Long) -> T): T =
        withRenewal(config) { bearer ->
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url("${config.normalizedBaseUrl}/api/v1/files/${encode(fileId)}")
                    .header("Authorization", "Bearer $bearer")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw apiError(response.code, response.body?.string().orEmpty())
                    val body = response.body ?: throw ApiException(response.code, "empty", "Respuesta vacía")
                    sink(body.byteStream(), body.contentLength())
                }
            }
        }

    /** `GET` de una ruta del gateway que devuelve bytes (p. ej. el icono de un agente), hasta [maxBytes]. */
    suspend fun downloadBytes(config: ServerConfig, path: String, maxBytes: Long = 1_048_576): ByteArray =
        withRenewal(config) { bearer ->
            withContext(Dispatchers.IO) {
                val request = Request.Builder()
                    .url("${config.normalizedBaseUrl}$path")
                    .header("Authorization", "Bearer $bearer")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw apiError(response.code, response.body?.string().orEmpty())
                    val body = response.body ?: throw ApiException(response.code, "empty", "Respuesta vacía")
                    if (body.contentLength() > maxBytes) throw ApiException(response.code, "too_large", "Respuesta demasiado grande")
                    // Lectura con tope (sin readNBytes, que en Android solo existe desde la API 33).
                    val out = java.io.ByteArrayOutputStream()
                    body.byteStream().use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > maxBytes) throw ApiException(response.code, "too_large", "Respuesta demasiado grande")
                        }
                    }
                    out.toByteArray()
                }
            }
        }

    /** `GET /api/v1/models`. */
    suspend fun listModels(config: ServerConfig): ModelList =
        decode(ModelList.serializer(), call(config, "/api/v1/models", "GET", null))

    /** `PUT /api/v1/sessions/{id}/model` → modelo que queda activo. */
    suspend fun setSessionModel(config: ServerConfig, sessionId: String, model: String): String {
        val body = ProtocolCodec.json.encodeToString(ModelBody.serializer(), ModelBody(model))
        return decode(ModelBody.serializer(), call(config, "/api/v1/sessions/$sessionId/model", "PUT", body)).model
    }

    /** `POST /api/v1/approvals/{id}` (documentacion/39 §10): responde a una petición de permiso del agente. */
    suspend fun answerApproval(config: ServerConfig, approvalId: String, choice: String) {
        val id = java.net.URLEncoder.encode(approvalId, "UTF-8")
        call(config, "/api/v1/approvals/$id", "POST", """{"choice":${ProtocolCodec.json.encodeToString(kotlinx.serialization.serializer<String>(), choice)}}""")
    }

    /** `PUT /api/v1/push` (documentacion/39 §9): activa los avisos con la app cerrada para este dispositivo. */
    suspend fun registerPush(config: ServerConfig) {
        call(config, "/api/v1/push", "PUT", """{"channel":"gateway"}""")
    }

    /** `DELETE /api/v1/push`: deja de recibir avisos con la app cerrada. */
    suspend fun unregisterPush(config: ServerConfig) {
        call(config, "/api/v1/push", "DELETE", null)
    }

    /** Petición autenticada; con un móvil emparejado, un 401 renueva el token de acceso y se repite una vez. */
    private suspend fun call(config: ServerConfig, path: String, method: String, body: String?): String =
        withRenewal(config) { bearer -> callOnce(config, path, method, body, bearer) }

    private suspend fun <T> withRenewal(config: ServerConfig, block: suspend (String) -> T): T {
        return try {
            block(config.credentials.bearer())
        } catch (e: ApiException) {
            if (e.httpCode != 401 || !config.credentials.renewable) throw e
            config.credentials.invalidate()
            block(config.credentials.bearer())
        }
    }

    private suspend fun execute(config: ServerConfig, path: String, bearer: String, build: (Request.Builder) -> Request.Builder): String =
        withContext(Dispatchers.IO) {
            val request = build(Request.Builder().url("${config.normalizedBaseUrl}$path").header("Authorization", "Bearer $bearer")).build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw apiError(response.code, text)
                text
            }
        }

    private fun encode(value: String) = java.net.URLEncoder.encode(value, "UTF-8")

    private suspend fun callOnce(config: ServerConfig, path: String, method: String, body: String?, bearer: String): String {
        return withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("${config.normalizedBaseUrl}$path")
                .header("Authorization", "Bearer $bearer")
                .method(method, body?.toRequestBody(JSON))
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw apiError(response.code, text)
                text
            }
        }
    }

    private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, text: String): T = try {
        ProtocolCodec.json.decodeFromString(serializer, text)
    } catch (e: IllegalArgumentException) {
        throw ApiException(200, "invalid_response", "Respuesta del servidor no válida")
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        val OCTET = "application/octet-stream".toMediaType()
    }
}
