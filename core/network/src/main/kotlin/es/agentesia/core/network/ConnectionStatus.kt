package es.agentesia.core.network

/** Estados del cliente WebSocket (doc 34). */
enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,

    /** Socket abierto, a la espera de `session.state` = `ready`. */
    CONNECTED,

    /** El gateway aceptó la credencial y la sesión está lista. */
    AUTHENTICATED,
}

enum class ConnectionError {
    /** Credencial rechazada o dispositivo revocado: no se reintenta. */
    AUTH,
    UNREACHABLE,
    NOT_CONFIGURED,

    /** Cierre 4404: la sesión no existe o es de otro dispositivo. No se reintenta: hay que crear una nueva. */
    SESSION_NOT_FOUND,

    /** Cierre 4400: el gateway no soporta la versión del protocolo de esta app. No se reintenta. */
    UNSUPPORTED_PROTOCOL,
}

data class ConnectionStatus(
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val attempt: Int = 0,
    val error: ConnectionError? = null,
    val nextRetryAtMillis: Long? = null,
)
