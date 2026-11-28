package es.agentesia.feature.chat

import es.agentesia.core.model.AgentMessage
import es.agentesia.core.model.MessageContent
import es.agentesia.core.model.ProtocolError
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolCall
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolsCatalog
import es.agentesia.core.model.UserMessage
import es.agentesia.core.network.AgentConnection
import es.agentesia.core.network.ConnectionState
import es.agentesia.core.network.ServerConfig
import es.agentesia.core.network.SessionApi
import es.agentesia.core.tools.AuditLog
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.InteractionBroker
import es.agentesia.core.tools.PermissionGate
import es.agentesia.core.tools.ToolExecutor
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.ToolPolicy
import es.agentesia.core.tools.ToolPolicyProvider
import es.agentesia.core.tools.ToolRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Prueba de humo contra un Gateway DESPLEGADO (TLS, Hermes real). Cuesta tokens de Hermes y crea
 * una sesión que el Gateway no puede borrar, así que solo hace UN turno y una sesión.
 *
 * Se omite salvo que estén `GATEWAY_URL` y `GATEWAY_TOKEN_FILE` (ruta a un fichero con el token de
 * dispositivo; el token nunca se imprime ni se copia). Lanzar a mano:
 *
 *     GATEWAY_URL=https://... GATEWAY_TOKEN_FILE=~/.agentia/device-token \
 *       ./gradlew :feature-chat:cleanTest :feature-chat:testDebugUnitTest --tests '*GatewaySmokeTest*' -i
 */
class GatewaySmokeTest {

    private val url = System.getenv("GATEWAY_URL")
    private val tokenFile = System.getenv("GATEWAY_TOKEN_FILE")

    @Test
    fun `sesion, conexion TLS, un turno con herramienta del dispositivo`() {
        assumeTrue("Sin GATEWAY_URL/GATEWAY_TOKEN_FILE", url != null && tokenFile != null)
        val token = File(tokenFile!!.replaceFirst("~", System.getProperty("user.home"))).readText().trim()
        val http = OkHttpClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val config = ServerConfig(url!!, token)
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000

        try {
            val sessionId = runBlocking { SessionApi(http).createSession(config) }
            println("SMOKE: sesión creada id=$sessionId a los ${ms()} ms")

            val battery = object : DeviceTool {
                var executions = 0
                override val descriptor = ToolDescriptor(
                    "device.battery", "1", "Nivel de batería, si está cargando y tipo de conexión a corriente.",
                    RiskLevel.LOW, false, JsonObject(emptyMap()),
                )
                override suspend fun execute(arguments: JsonObject): ToolOutcome {
                    executions++
                    return ToolOutcome.Success(
                        buildJsonObject {
                            put("level", 73)
                            put("charging", false)
                            put("plugged", "none")
                        },
                    )
                }
            }
            val executor = ToolExecutor(
                ToolRegistry(listOf(battery)),
                object : ToolPolicyProvider {
                    override suspend fun policyFor(descriptor: ToolDescriptor) = ToolPolicy.ALLOW
                },
                object : PermissionGate {
                    override fun isGranted(anyOf: List<String>) = true
                },
                InteractionBroker(),
                AuditLog(),
            )

            val connection = AgentConnection(http, scope)
            val received = CopyOnWriteArrayList<Pair<Long, Any>>()
            scope.launch { connection.incoming.collect { received += ms() to it } }
            scope.launch {
                connection.incoming.collect { message ->
                    if (message is ToolCall) {
                        scope.launch { connection.send(executor.handle(message)) }
                    }
                }
            }
            connection.connect(config, sessionId)
            waitFor("AUTHENTICATED", 15_000) { connection.status.value.state == ConnectionState.AUTHENTICATED }
            println("SMOKE: autenticado (session.state=ready) a los ${ms()} ms")

            connection.send(ToolsCatalog(runBlocking { executor.catalog() }))
            Thread.sleep(500) // el Gateway solo envía tool.call de lo declarado en el catálogo

            val sentAt = ms()
            connection.send(
                UserMessage(
                    "msg_" + UUID.randomUUID(), sessionId,
                    MessageContent(text = "¿Qué batería tiene mi móvil? Usa la herramienta del dispositivo para comprobarlo."),
                ),
            )
            waitFor("respuesta final del agente", 150_000) {
                received.any { (_, m) -> m is AgentMessage && !m.partial || m is ProtocolError }
            }

            val firstPartial = received.firstOrNull { (_, m) -> m is AgentMessage && m.partial }?.first
            val toolCall = received.firstOrNull { (_, m) -> m is ToolCall }?.first
            val final = received.firstOrNull { (_, m) -> m is AgentMessage && !m.partial }
            val error = received.map { it.second }.filterIsInstance<ProtocolError>().firstOrNull()
            println("SMOKE: tool.call recibida=${toolCall != null}" + (toolCall?.let { " (+${it - sentAt} ms)" } ?: "") + ", ejecuciones=${battery.executions}")
            println("SMOKE: primer parcial=" + (firstPartial?.let { "+${it - sentAt} ms" } ?: "no hubo"))
            if (final != null) {
                val text = (final.second as AgentMessage).content.text
                println("SMOKE: respuesta final +${final.first - sentAt} ms, ${text.length} caracteres, menciona 73=${"73" in text}")
                println("SMOKE: respuesta: $text")
            }
            if (error != null) println("SMOKE: ERROR code=${error.code} message=${error.message} diagnostic_id=${error.diagnosticId} ref_id=${error.refId}")

            assertTrue("El Gateway devolvió un error: ${error?.code} (${error?.diagnosticId})", error == null)
            assertTrue("No llegó respuesta final", final != null)
            connection.disconnect()
        } finally {
            scope.cancel()
        }
    }

    private fun waitFor(what: String, timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("Tiempo agotado esperando: $what")
            Thread.sleep(50)
        }
    }

    /** Selector de modelo: listar, crear sesión, cambiar de modelo, reconectar (ready.model) y un turno. */
    @Test
    fun `modelos - listar, cambiar y un turno con el modelo elegido`() {
        assumeTrue("Sin GATEWAY_URL/GATEWAY_TOKEN_FILE", url != null && tokenFile != null)
        val token = File(tokenFile!!.replaceFirst("~", System.getProperty("user.home"))).readText().trim()
        val http = OkHttpClient()
        val api = SessionApi(http)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val config = ServerConfig(url!!, token)
        try {
            val list = runBlocking { api.listModels(config) }
            println("SMOKE-MODELOS: modelos=${list.models.map { it.id }} predeterminado=${list.default}")
            assertTrue("Se esperaban al menos 2 modelos", list.models.size >= 2)
            val other = list.models.first { it.id != list.default }.id

            val created = runBlocking { api.openSession(config, null) }
            println("SMOKE-MODELOS: sesión id=${created.id} model=${created.model}")
            assertTrue(created.model == list.default)

            val unknown = runCatching { runBlocking { api.setSessionModel(config, created.id, "modelo-inexistente") } }.exceptionOrNull()
            println("SMOKE-MODELOS: PUT desconocido -> ${(unknown as? es.agentesia.core.network.ApiException)?.code}")
            assertTrue((unknown as? es.agentesia.core.network.ApiException)?.code == "unknown_model")

            val changed = runBlocking { api.setSessionModel(config, created.id, other) }
            println("SMOKE-MODELOS: PUT $other -> $changed")
            assertTrue(changed == other)

            val connection = AgentConnection(http, scope)
            val received = CopyOnWriteArrayList<Any>()
            scope.launch { connection.incoming.collect { received += it } }
            connection.connect(config, created.id)
            waitFor("AUTHENTICATED", 15_000) { connection.status.value.state == ConnectionState.AUTHENTICATED }
            val ready = received.filterIsInstance<es.agentesia.core.model.SessionState>().first { it.state == "ready" }
            println("SMOKE-MODELOS: ready.model=${ready.model}")
            assertTrue(ready.model == other)

            val t0 = System.nanoTime()
            connection.send(UserMessage("msg_" + UUID.randomUUID(), created.id, MessageContent(text = "Responde solo con la palabra: listo")))
            waitFor("respuesta final", 150_000) { received.any { it is AgentMessage && !it.partial || it is ProtocolError } }
            val final = received.filterIsInstance<AgentMessage>().firstOrNull { !it.partial }
            val error = received.filterIsInstance<ProtocolError>().firstOrNull()
            println("SMOKE-MODELOS: turno ${(System.nanoTime() - t0) / 1_000_000} ms, respuesta=«${final?.content?.text}»" +
                (error?.let { " ERROR ${it.code} ${it.diagnosticId}" } ?: ""))
            assertTrue(error == null && final != null)
            connection.disconnect()
        } finally {
            scope.cancel()
        }
    }
}
