package es.agentesia.core.network

import kotlin.math.min
import kotlin.random.Random

/** Backoff exponencial con jitter para los reintentos de conexión. */
class Backoff(
    private val baseMillis: Long = 1_000,
    private val maxMillis: Long = 30_000,
    private val jitter: Double = 0.2,
    private val random: Random = Random.Default,
) {
    /** Retardo antes del reintento número [attempt] (desde 1). */
    fun delayFor(attempt: Int): Long {
        val exp = baseMillis shl min(attempt - 1, 20).coerceAtLeast(0)
        val capped = min(exp, maxMillis)
        val spread = (capped * jitter).toLong()
        return if (spread == 0L) capped else capped - spread + random.nextLong(2 * spread + 1)
    }
}
