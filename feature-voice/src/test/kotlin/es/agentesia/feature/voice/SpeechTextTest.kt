package es.agentesia.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextTest {
    private val reply = "Hoy hace sol. Mañana lloverá por la tarde. Lleva paraguas."

    @Test
    fun `resumes from the start of the interrupted sentence`() {
        val offset = reply.indexOf("lloverá")
        assertEquals("Mañana lloverá por la tarde. Lleva paraguas.", SpeechText.remainder(reply, offset))
    }

    @Test
    fun `interrupted before starting keeps the whole text`() {
        assertEquals(reply, SpeechText.remainder(reply, 0))
    }

    @Test
    fun `nothing left returns null`() {
        assertNull(SpeechText.remainder("Hecho.  ", 8))
    }

    @Test
    fun `recognizes resume commands with or without accents`() {
        assertTrue(SpeechText.isResumeCommand("Continúa"))
        assertTrue(SpeechText.isResumeCommand("sigue leyendo, por favor"))
        assertTrue(SpeechText.isResumeCommand("Reanuda."))
        assertTrue(SpeechText.isResumeCommand("Reprends, s'il te plaît"))
        assertTrue(SpeechText.isResumeCommand("Keep going"))
        assertFalse(SpeechText.isResumeCommand("continue the story about dragons"))
        assertFalse(SpeechText.isResumeCommand("sigue la ruta hasta Madrid"))
        assertFalse(SpeechText.isResumeCommand("¿qué tiempo hace?"))
    }
}
