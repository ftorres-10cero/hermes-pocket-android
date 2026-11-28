package es.agentesia.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink

/** Un trozo del mensaje: texto normal o enlace con su texto visible y su destino. */
internal sealed interface TextPart {
    data class Plain(val text: String) : TextPart
    data class Link(val label: String, val url: String) : TextPart
}

// Enlace Markdown `[texto](https://…)`, dirección suelta `https://…` / `www.…` o dominio sin esquema con un
// dominio de primer nivel conocido (`example.org/blog`); no se confunde con ficheros (`informe.pdf`) ni correos.
private val LINK = Regex(
    """\[([^\]\n]+)]\((https?://[^\s)]+)\)|(?:https?://|www\.)[^\s<>"]+""" +
        """|(?<![@\w./-])(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+(?:es|com|org|net|io|dev|app|eu|info|ai|me|co|cat|gal|eus|tech|online|site|store|shop)(?:/[^\s<>"]*)?(?![\w@-])""",
    RegexOption.IGNORE_CASE,
)
private const val TRAILING = ".,;:!?)]}»\"'…"

/** Parte [text] en texto y enlaces. Solo `http` y `https`: nada de `intent:`, `file:`, etc. */
internal fun splitLinks(text: String): List<TextPart> {
    val parts = mutableListOf<TextPart>()
    var last = 0
    for (m in LINK.findAll(text)) {
        val markdownLabel = m.groupValues[1]
        val (shown, url, end) = if (markdownLabel.isNotEmpty()) {
            Triple(markdownLabel, m.groupValues[2], m.range.last + 1)
        } else {
            // La puntuación final («…ver https://x.es.») no forma parte de la dirección.
            var raw = m.value
            while (raw.isNotEmpty() && raw.last() in TRAILING && !(raw.last() == ')' && raw.count { it == '(' } >= raw.count { it == ')' })) {
                raw = raw.dropLast(1)
            }
            Triple(raw, if (raw.startsWith("http", ignoreCase = true)) raw else "https://$raw", m.range.first + raw.length)
        }
        if (shown.isEmpty()) continue
        if (m.range.first > last) parts += TextPart.Plain(text.substring(last, m.range.first))
        parts += TextPart.Link(shown, url)
        last = end
    }
    if (last < text.length) parts += TextPart.Plain(text.substring(last))
    return parts
}

/** Texto con los enlaces subrayados y pulsables (se abren en el navegador). */
@Composable
internal fun linkified(text: String, linkColor: Color): AnnotatedString = remember(text, linkColor) {
    val style = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    buildAnnotatedString {
        for (part in splitLinks(text)) {
            when (part) {
                is TextPart.Plain -> append(part.text)
                is TextPart.Link -> withLink(LinkAnnotation.Url(part.url, style)) { append(part.label) }
            }
        }
    }
}
