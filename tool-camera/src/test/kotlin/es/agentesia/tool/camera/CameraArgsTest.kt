package es.agentesia.tool.camera

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraArgsTest {

    @Test
    fun `valid photo and video requests`() {
        assertNull(CameraArgs.validate(buildJsonObject { put("mode", "photo") }))
        assertNull(CameraArgs.validate(buildJsonObject { put("mode", "photo"); put("lens", "front"); put("countdown_seconds", 3) }))
        assertNull(CameraArgs.validate(buildJsonObject { put("mode", "video"); put("max_seconds", 20) }))
    }

    @Test
    fun `invalid requests`() {
        assertNotNull(CameraArgs.validate(buildJsonObject { }))
        assertNotNull(CameraArgs.validate(buildJsonObject { put("mode", "panorama") }))
        assertNotNull(CameraArgs.validate(buildJsonObject { put("mode", "photo"); put("lens", "wide") }))
        assertNotNull(CameraArgs.validate(buildJsonObject { put("mode", "photo"); put("countdown_seconds", 6) }))
        assertNotNull(CameraArgs.validate(buildJsonObject { put("mode", "photo"); put("max_seconds", 5) }))
        assertNotNull(CameraArgs.validate(buildJsonObject { put("mode", "video"); put("max_seconds", 21) }))
        assertNotNull(CameraArgs.validate(buildJsonObject { put("mode", "video"); put("max_seconds", "10") }))
        assertNotNull(CameraArgs.validate(buildJsonObject { put("mode", "photo"); put("flash", true) }))
    }

    @Test
    fun `defaults and time budget fit the 30 s execution limit`() {
        val r = CameraArgs.request(7, buildJsonObject { put("mode", "video") })
        assertTrue(r.video)
        assertEquals(CameraArgs.DEFAULT_VIDEO_SECONDS, r.maxSeconds)
        assertEquals(0, r.countdownSeconds)
        // Peor caso: cuenta atrás + vídeo máximo, con margen para abrir la cámara y guardar.
        assertTrue((CameraArgs.MAX_COUNTDOWN + CameraArgs.MAX_VIDEO_SECONDS) * 1000L + 3_000 <= CameraArgs.WAIT_MS)
        assertTrue(CameraArgs.WAIT_MS < 30_000)
    }

    @Test
    fun `only one capture at a time`() {
        val first = CameraSession.begin { CameraArgs.request(it, buildJsonObject { put("mode", "photo") }) }!!
        assertNull(CameraSession.begin { CameraArgs.request(it, buildJsonObject { put("mode", "photo") }) })
        CameraSession.complete(first.first.id, CaptureOutcome.Failed("user_rejected", "x"))
        val second = CameraSession.begin { CameraArgs.request(it, buildJsonObject { put("mode", "photo") }) }
        assertNotNull(second)
        CameraSession.abandon(second!!.first.id)
    }
}
