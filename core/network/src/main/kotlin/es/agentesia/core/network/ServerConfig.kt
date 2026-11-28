package es.agentesia.core.network

/** Cómo se consigue la credencial `Bearer` de cada petición (doc 39 §1). */
interface DeviceCredentials {
    /** Credencial vigente; puede pedir una nueva al servidor (móvil emparejado). */
    suspend fun bearer(): String

    /** La credencial fue rechazada: la próxima [bearer] consigue otra si puede. */
    fun invalidate() {}

    /** `true` si tras [invalidate] puede conseguir otra (no es un token fijo). */
    val renewable: Boolean get() = false
}

/** Token fijo creado en /admin (sistema anterior al emparejamiento por QR). */
data class StaticCredentials(private val token: String) : DeviceCredentials {
    override suspend fun bearer() = token

    override fun toString() = "StaticCredentials(***)"
}

data class ServerConfig(
    /** URL base del gateway, p. ej. `https://agente.example.com`. */
    val baseUrl: String,
    /** Credencial del dispositivo. Nunca se envía al modelo ni se registra. */
    val credentials: DeviceCredentials,
) {
    constructor(baseUrl: String, deviceToken: String) : this(baseUrl, StaticCredentials(deviceToken))

    val normalizedBaseUrl: String get() = baseUrl.trim().trimEnd('/')

    val isSecure: Boolean get() = normalizedBaseUrl.startsWith("https://", ignoreCase = true)

    override fun toString() = "ServerConfig(baseUrl=$normalizedBaseUrl, credentials=***)"
}
