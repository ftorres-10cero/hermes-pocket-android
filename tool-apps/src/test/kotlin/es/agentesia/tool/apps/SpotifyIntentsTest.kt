package es.agentesia.tool.apps

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyIntentsTest {

    @Test
    fun `play a track by an artist uses play-from-search with title, artist and focus`() {
        val spec = SpotifyIntents.play("Bohemian Rhapsody", "track", "Queen")
        assertEquals("android.media.action.MEDIA_PLAY_FROM_SEARCH", spec.action)
        assertEquals("com.spotify.music", spec.packageName)
        assertEquals("Bohemian Rhapsody Queen", spec.extras["query"])
        assertEquals("Bohemian Rhapsody", spec.extras["android.intent.extra.title"])
        assertEquals("Queen", spec.extras["android.intent.extra.artist"])
        assertEquals("vnd.android.cursor.item/audio", spec.extras["android.intent.extra.focus"])
    }

    @Test
    fun `play an artist or a playlist, and free text without focus`() {
        assertEquals("Rosalía", SpotifyIntents.play("Rosalía", "artist", null).extras["android.intent.extra.artist"])
        val playlist = SpotifyIntents.play("Éxitos España", "playlist", null)
        assertEquals("Éxitos España", playlist.extras["android.intent.extra.playlist"])
        assertEquals("vnd.android.cursor.item/playlist", playlist.extras["android.intent.extra.focus"])
        assertNull(SpotifyIntents.play("música para estudiar", null, null).extras["android.intent.extra.focus"])
    }

    @Test
    fun `search uris encode spaces and accents`() {
        assertEquals("spotify:search:la%20bamba", SpotifyIntents.search(" la bamba ").uri)
        assertEquals("https://open.spotify.com/search/canci%C3%B3n", SpotifyIntents.webSearch("canción").uri)
        assertNull(SpotifyIntents.webSearch("x").packageName)
    }

    @Test
    fun `validation`() {
        val all = setOf("query", "type", "artist")
        assertNull(SpotifyIntents.validate(buildJsonObject { put("query", "x"); put("type", "album") }, all))
        assertNotNull(SpotifyIntents.validate(buildJsonObject { }, all))
        assertNotNull(SpotifyIntents.validate(buildJsonObject { put("query", " ") }, all))
        assertNotNull(SpotifyIntents.validate(buildJsonObject { put("query", "x"); put("type", "podcast") }, all))
        assertNotNull(SpotifyIntents.validate(buildJsonObject { put("query", "x"); put("extra", JsonPrimitive(1)) }, all))
        assertNotNull(SpotifyIntents.validate(buildJsonObject { put("query", "x".repeat(201)) }, all))
    }
}
