package es.agentesia.tool.audio

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRecordTest {

    private fun args(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject(block)

    @Test
    fun `argument validation`() {
        assertNull(AudioRecordArgs.validate(args { put("action", "start") }))
        assertNull(AudioRecordArgs.validate(args { put("action", "start"); put("max_seconds", 60) }))
        assertNull(AudioRecordArgs.validate(args { put("action", "status") }))
        assertNotNull(AudioRecordArgs.validate(args { }))
        assertNotNull(AudioRecordArgs.validate(args { put("action", "pause") }))
        assertNotNull(AudioRecordArgs.validate(args { put("action", "stop"); put("max_seconds", 60) }))
        assertNotNull(AudioRecordArgs.validate(args { put("action", "start"); put("max_seconds", 601) }))
        assertNotNull(AudioRecordArgs.validate(args { put("action", "start"); put("max_seconds", "60") }))
        assertNotNull(AudioRecordArgs.validate(args { put("action", "start"); put("otro", 1) }))
        assertEquals(RecordingService.DEFAULT_MAX_SECONDS, AudioRecordArgs.maxSeconds(args { put("action", "start") }))
    }

    @Test
    fun `hub keeps the finished recording until it is taken once`() {
        var now = 1_000L
        val hub = RecordingHub { now }
        hub.started("content://a", 60)
        assertTrue(hub.isRecording)
        now = 4_000L
        assertEquals(3_000L, hub.elapsedMs(hub.status.value as RecorderStatus.Recording))

        val file = FinishedRecording("content://a", 3_000, 48_000, "audio/mp4")
        hub.finished(file)
        assertEquals(file, hub.takeLast())
        assertNull(hub.takeLast())
    }

    @Test
    fun `failure is reported and cleared before the next attempt`() {
        val hub = RecordingHub()
        hub.failed("micrófono ocupado")
        assertEquals("micrófono ocupado", (hub.status.value as RecorderStatus.Idle).error)
        hub.clearError()
        assertNull((hub.status.value as RecorderStatus.Idle).error)
    }
}
