package es.agentesia.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ChimeSoundTest {
    private val samples = ChimeSound.samples(44_100)

    @Test
    fun `is short and quiet`() {
        assertEquals(44_100 * ChimeSound.DURATION_MS / 1000, samples.size)
        val peak = samples.maxOf { abs(it.toInt()) }
        assertTrue("pico $peak", peak <= Short.MAX_VALUE * ChimeSound.PEAK)
        assertTrue("pico $peak", peak > Short.MAX_VALUE * ChimeSound.PEAK * 0.5)
    }

    @Test
    fun `starts and ends silently without clicks`() {
        assertEquals(0, samples.first().toInt())
        val tail = samples.takeLast(200).maxOf { abs(it.toInt()) }
        assertTrue("cola $tail", tail < 50)
    }
}
