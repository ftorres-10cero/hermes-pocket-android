package es.agentesia.feature.voice

import java.text.Normalizer

/** Utilidades de texto para leer respuestas en voz alta. */
object SpeechText {

    /**
     * Lo que queda por leer de [text] si la lectura se cortó en el carácter [offset]. Se retrocede al
     * principio de esa frase para que al reanudar se entienda; `null` si no queda nada.
     */
    fun remainder(text: String, offset: Int): String? {
        val cut = offset.coerceIn(0, text.length)
        val sentenceStart = text.lastIndexOfAny(SENTENCE_ENDS, startIndex = cut - 1).let { if (cut == 0) 0 else it + 1 }
        return text.substring(sentenceStart).trim().ifEmpty { null }
    }

    /** `true` si [said] es una orden para seguir leyendo («continúa», «continue», «keep going»…), en español, francés o inglés. */
    fun isResumeCommand(said: String): Boolean {
        val normalized = Normalizer.normalize(said.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^a-z ]"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
        return RESUME_COMMANDS.any { it.matches(normalized) }
    }

    private val SENTENCE_ENDS = charArrayOf('.', '!', '?', '\n', ';', ':')

    private val RESUME_COMMANDS = listOf(
        Regex(
            "(por favor )?(continua|continuar|sigue|seguir|reanuda|reanudar|prosigue)" +
                "( (leyendo|hablando|por favor|donde lo dejaste|donde estabas|con eso))?( por favor)?",
        ),
        Regex("(s il te plait |s il vous plait )?(continue|continuez|reprends|reprenez|poursuis|vas y|allez y)( (la lecture|a lire|s il te plait|s il vous plait))?"),
        Regex("(please )?(continue|go on|resume|keep going|keep reading|carry on)( (reading|please))?( please)?"),
    )
}
