package es.agentesia.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackoffTest {
    @Test
    fun `grows exponentially and caps at max without jitter`() {
        val b = Backoff(baseMillis = 1_000, maxMillis = 30_000, jitter = 0.0)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), (1..7).map(b::delayFor))
        assertEquals(30_000L, b.delayFor(1_000))
    }

    @Test
    fun `jitter stays within bounds`() {
        val b = Backoff(baseMillis = 1_000, maxMillis = 30_000, jitter = 0.2)
        repeat(200) {
            val d = b.delayFor(3)
            assertTrue(d in 3_200L..4_800L)
        }
    }
}
