package es.agentesia.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class LinksTest {
    @Test
    fun `finds bare urls without trailing punctuation`() {
        assertEquals(
            listOf(TextPart.Plain("Mira "), TextPart.Link("https://maps.app/x?a=1", "https://maps.app/x?a=1"), TextPart.Plain(".")),
            splitLinks("Mira https://maps.app/x?a=1."),
        )
    }

    @Test
    fun `www gets https and markdown shows its label`() {
        assertEquals(
            listOf(TextPart.Link("www.aemet.es", "https://www.aemet.es"), TextPart.Plain(" y "), TextPart.Link("el mapa", "https://osm.org/a")),
            splitLinks("www.aemet.es y [el mapa](https://osm.org/a)"),
        )
    }

    @Test
    fun `keeps balanced parentheses and ignores other schemes`() {
        assertEquals(
            listOf(TextPart.Link("https://es.wikipedia.org/wiki/Java_(lenguaje)", "https://es.wikipedia.org/wiki/Java_(lenguaje)")),
            splitLinks("https://es.wikipedia.org/wiki/Java_(lenguaje)"),
        )
        assertEquals(listOf(TextPart.Plain("abre intent://x o file:///sdcard")), splitLinks("abre intent://x o file:///sdcard"))
    }

    @Test
    fun `bare domains become https links but files and emails do not`() {
        assertEquals(
            listOf(
                TextPart.Plain("Publicado en "), TextPart.Link("example.org/blog/post-1", "https://example.org/blog/post-1"),
                TextPart.Plain(" y "), TextPart.Link("blog.example.com", "https://blog.example.com"),
                TextPart.Plain("."),
            ),
            splitLinks("Publicado en example.org/blog/post-1 y blog.example.com."),
        )
        assertEquals(
            listOf(TextPart.Plain("Adjunto informe.pdf y datos.csv; escribe a hola@example.org")),
            splitLinks("Adjunto informe.pdf y datos.csv; escribe a hola@example.org"),
        )
    }
}
