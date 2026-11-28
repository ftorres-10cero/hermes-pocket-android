package es.agentesia.tool.apps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolErrorCodes
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.schema
import es.agentesia.core.tools.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Intents de Spotify descritos sin clases de Android, para poder probarlos en la JVM.
 * [SpotifyIntents.toIntent] los convierte en `Intent`.
 */
data class IntentSpec(
    val action: String,
    val uri: String? = null,
    val packageName: String? = null,
    val extras: Map<String, String> = emptyMap(),
)

object SpotifyIntents {
    const val PACKAGE = "com.spotify.music"
    const val MAX_QUERY = 200
    val TYPES = listOf("track", "artist", "album", "playlist")

    private const val ACTION_PLAY_FROM_SEARCH = "android.media.action.MEDIA_PLAY_FROM_SEARCH"
    private const val ACTION_VIEW = "android.intent.action.VIEW"
    private const val EXTRA_FOCUS = "android.intent.extra.focus"
    private const val EXTRA_QUERY = "query"
    private const val EXTRA_TITLE = "android.intent.extra.title"
    private const val EXTRA_ARTIST = "android.intent.extra.artist"
    private const val EXTRA_ALBUM = "android.intent.extra.album"
    private const val EXTRA_PLAYLIST = "android.intent.extra.playlist"

    /** Valores de `MediaStore.EXTRA_MEDIA_FOCUS` según lo que se pide reproducir. */
    private val FOCUS = mapOf(
        "track" to "vnd.android.cursor.item/audio",
        "artist" to "vnd.android.cursor.item/artist",
        "album" to "vnd.android.cursor.item/album",
        "playlist" to "vnd.android.cursor.item/playlist",
    )

    /** «Reproduce X»: búsqueda con reproducción, que Spotify resuelve y empieza a sonar si puede. */
    fun play(query: String, type: String?, artist: String?): IntentSpec {
        val extras = mutableMapOf(EXTRA_QUERY to listOfNotNull(query, artist).joinToString(" "))
        when (type) {
            "track" -> {
                extras[EXTRA_TITLE] = query
                artist?.let { extras[EXTRA_ARTIST] = it }
            }
            "artist" -> extras[EXTRA_ARTIST] = artist ?: query
            "album" -> {
                extras[EXTRA_ALBUM] = query
                artist?.let { extras[EXTRA_ARTIST] = it }
            }
            "playlist" -> extras[EXTRA_PLAYLIST] = query
            else -> artist?.let { extras[EXTRA_ARTIST] = it }
        }
        FOCUS[type]?.let { extras[EXTRA_FOCUS] = it }
        return IntentSpec(ACTION_PLAY_FROM_SEARCH, packageName = PACKAGE, extras = extras)
    }

    /** Búsqueda dentro de la app de Spotify. */
    fun search(query: String): IntentSpec =
        IntentSpec(ACTION_VIEW, uri = "spotify:search:" + encode(query), packageName = PACKAGE)

    /** Búsqueda en la web de Spotify, si la app no está instalada. */
    fun webSearch(query: String): IntentSpec =
        IntentSpec(ACTION_VIEW, uri = "https://open.spotify.com/search/" + encode(query))

    fun validate(arguments: JsonObject, allowed: Set<String>): String? {
        val unknown = arguments.keys - allowed
        if (unknown.isNotEmpty()) return "Argumentos no admitidos: $unknown"
        val query = arguments.string("query")
        if (query.isNullOrBlank()) return "Indica query"
        if (query.length > MAX_QUERY) return "query admite como mucho $MAX_QUERY caracteres"
        if ("type" in arguments && arguments.string("type") !in TYPES) return "type debe ser uno de $TYPES"
        if ("artist" in arguments && arguments.string("artist").isNullOrBlank()) return "artist debe ser un texto"
        return null
    }

    fun toIntent(spec: IntentSpec): Intent = Intent(spec.action).apply {
        spec.uri?.let { data = Uri.parse(it) }
        spec.packageName?.let { setPackage(it) }
        spec.extras.forEach { (k, v) -> putExtra(k, v) }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Codificación de URL con espacios como `%20` (sin depender de `android.net.Uri`). */
    internal fun encode(text: String): String =
        java.net.URLEncoder.encode(text.trim(), "UTF-8").replace("+", "%20")
}

private fun Context.isInstalled(pkg: String) = packageManager.getLaunchIntentForPackage(pkg) != null

private fun Context.tryStart(spec: IntentSpec): Boolean = try {
    startActivity(SpotifyIntents.toIntent(spec))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

/** `spotify.play`: abre Spotify y pide reproducir una canción, artista, álbum o lista. */
class SpotifyPlayTool(context: Context, private val isForeground: () -> Boolean) : DeviceTool {
    private val context = context.applicationContext

    override val descriptor = ToolDescriptor(
        name = "spotify.play",
        version = "1",
        description = "Abre Spotify y pide reproducir una canción, artista, álbum o lista. " +
            "No puede confirmar que empiece a sonar: playback es siempre «requested».",
        risk = RiskLevel.MEDIUM,
        requiresConfirmation = true,
        parameters = schema {
            string("query", "Qué reproducir, p. ej. «Bohemian Rhapsody»", required = true)
            string("type", "Tipo de contenido", enum = SpotifyIntents.TYPES)
            string("artist", "Artista, para afinar canciones y álbumes")
        },
    )

    override fun targetPackage(arguments: JsonObject) = SpotifyIntents.PACKAGE

    override fun validate(arguments: JsonObject) = SpotifyIntents.validate(arguments, setOf("query", "type", "artist"))

    override fun describe(arguments: JsonObject): String {
        val what = arguments.string("query")
        val by = arguments.string("artist")?.let { " de $it" }.orEmpty()
        return "Reproducir «$what»$by en Spotify"
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        if (!isForeground()) return ToolOutcome.Failure(ToolErrorCodes.USER_UNAVAILABLE, "La app no está en primer plano")
        if (!context.isInstalled(SpotifyIntents.PACKAGE)) {
            return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Spotify no está instalado")
        }
        val query = arguments.string("query")!!.trim()
        val play = SpotifyIntents.play(query, arguments.string("type"), arguments.string("artist")?.trim())
        // Si Spotify no acepta la reproducción por búsqueda, al menos se abre la búsqueda.
        val mode = when {
            context.tryStart(play) -> "play_from_search"
            context.tryStart(SpotifyIntents.search(query)) -> "search"
            else -> return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Spotify no se puede abrir")
        }
        return ToolOutcome.Success(buildJsonObject {
            put("opened", true)
            put("playback", "requested")
            put("mode", mode)
        })
    }
}

/** `spotify.search`: abre Spotify (o su web, si no está instalado) en una búsqueda. */
class SpotifySearchTool(context: Context, private val isForeground: () -> Boolean) : DeviceTool {
    private val context = context.applicationContext

    override val descriptor = ToolDescriptor(
        name = "spotify.search",
        version = "1",
        description = "Abre Spotify en una búsqueda para que el usuario elija el resultado.",
        risk = RiskLevel.LOW,
        requiresConfirmation = true,
        parameters = schema { string("query", "Texto a buscar", required = true) },
    )

    override fun targetPackage(arguments: JsonObject) = SpotifyIntents.PACKAGE

    override fun validate(arguments: JsonObject) = SpotifyIntents.validate(arguments, setOf("query"))

    override fun describe(arguments: JsonObject) = "Buscar «${arguments.string("query")}» en Spotify"

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        if (!isForeground()) return ToolOutcome.Failure(ToolErrorCodes.USER_UNAVAILABLE, "La app no está en primer plano")
        val query = arguments.string("query")!!.trim()
        val opened = (context.isInstalled(SpotifyIntents.PACKAGE) && context.tryStart(SpotifyIntents.search(query))) ||
            context.tryStart(SpotifyIntents.webSearch(query))
        return if (opened) {
            ToolOutcome.Success(buildJsonObject { put("opened", true) })
        } else {
            ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "No se puede abrir Spotify")
        }
    }
}
