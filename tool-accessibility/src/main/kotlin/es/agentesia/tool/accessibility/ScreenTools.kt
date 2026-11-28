package es.agentesia.tool.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.pm.PackageManager
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolErrorCodes
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.schema
import es.agentesia.core.tools.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Estado compartido de `screen.read` / `screen.act`: la última lectura (para traducir ids de nodo)
 * y las comprobaciones comunes.
 *
 * Salvaguardas: interruptor maestro apagado de fábrica; la política por app la aplica el ejecutor
 * con [DeviceTool.targetPackage] (la app en primer plano) y aquí se comprueba de nuevo que la app no
 * ha cambiado entre la confirmación y la acción; nunca se lee ni se escribe en campos de contraseña.
 */
class ScreenControl(
    context: Context,
    /** Interruptor «Permitir controlar otras apps». */
    private val controlEnabled: suspend () -> Boolean,
    private val agentName: () -> String,
) {
    private val context = context.applicationContext
    private val ownPackage = this.context.packageName

    @Volatile
    internal var lastSnapshot: Snapshot? = null

    fun foregroundPackage(): String? = AgentAccessibilityService.instance?.foregroundPackage()

    /** Servicio listo, interruptor activado y app objetivo inalterada; si no, el fallo que toca. */
    internal suspend fun ready(expectedPackage: String?): Pair<AgentAccessibilityService, String>? {
        val service = AgentAccessibilityService.instance ?: return null
        if (!controlEnabled()) return null
        val pkg = service.foregroundPackage() ?: return null
        if (pkg == ownPackage) return null
        if (expectedPackage != null && pkg != expectedPackage) return null
        return service to pkg
    }

    internal suspend fun notReady(expectedPackage: String?): ToolOutcome.Failure {
        val service = AgentAccessibilityService.instance
        return when {
            service == null -> ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "El servicio de accesibilidad de la app está desactivado")
            !controlEnabled() -> ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "El usuario no ha activado «Permitir controlar otras apps»")
            service.foregroundPackage() == ownPackage -> ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "En primer plano está la propia app del agente; abre antes otra app")
            expectedPackage != null && service.foregroundPackage() != expectedPackage ->
                ToolOutcome.Failure(ToolErrorCodes.FAILED, "La app en pantalla cambió antes de actuar; vuelve a leer la pantalla")
            else -> ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "No se puede leer la pantalla ahora")
        }
    }

    internal fun label(pkg: String): String = try {
        context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    internal fun acted(pkg: String) = ControlNotifier.actionPerformed(context, agentName(), label(pkg))
}

/** `screen.read`: nodos visibles de la app en primer plano. */
class ScreenReadTool(private val control: ScreenControl) : DeviceTool {
    override val descriptor = ToolDescriptor(
        name = "screen.read",
        version = "1",
        description = "Lee la pantalla de la app en primer plano: textos, botones y campos con un id por nodo " +
            "(máx. ${ScreenReader.MAX_NODES}). Los campos de contraseña se ocultan. Usar tras app.open y antes de screen.act.",
        risk = RiskLevel.HIGH,
        requiresConfirmation = true,
        parameters = schema { },
    )

    override fun targetPackage(arguments: JsonObject) = control.foregroundPackage()

    override fun validate(arguments: JsonObject) = if (arguments.isEmpty()) null else "screen.read no admite argumentos"

    override fun describe(arguments: JsonObject) =
        "Leer la pantalla de ${control.foregroundPackage()?.let(control::label) ?: "la app en primer plano"}"

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val (service, pkg) = control.ready(null) ?: return control.notReady(null)
        val root = service.root() ?: return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "No se puede leer la pantalla ahora")
        val snapshot = ScreenReader.read(pkg, AndroidScreenNode(root))
        control.lastSnapshot = snapshot
        control.acted(pkg)
        return ToolOutcome.Success(buildJsonObject {
            put("package", pkg)
            put("app", control.label(pkg))
            put("truncated", snapshot.truncated)
            put("nodes", buildJsonArray {
                snapshot.nodes.forEach { n ->
                    add(buildJsonObject {
                        put("id", n.id)
                        put("text", n.text)
                        put("role", n.role)
                        put("clickable", n.clickable)
                        put("editable", n.editable)
                        if (n.scrollable) put("scrollable", true)
                    })
                }
            })
        })
    }
}

/** Reglas de los argumentos de `screen.act`, separadas para probarlas en la JVM. */
object ScreenActArgs {
    val ACTIONS = listOf("click", "long_click", "type", "scroll", "back", "home")
    val DIRECTIONS = listOf("up", "down")
    const val MAX_TEXT = 500

    fun validate(arguments: JsonObject): String? {
        val unknown = arguments.keys - setOf("action", "target", "text", "direction")
        if (unknown.isNotEmpty()) return "Argumentos no admitidos: $unknown"
        val action = arguments.string("action") ?: return "Indica action"
        if (action !in ACTIONS) return "action debe ser uno de $ACTIONS"
        val target = arguments.string("target")
        if ("target" in arguments && target.isNullOrBlank()) return "target debe ser un id de nodo o un texto visible"
        if (action in setOf("click", "long_click") && target == null) return "$action necesita target"
        if (action in setOf("back", "home") && target != null) return "$action no usa target"
        if ("text" in arguments && action != "type") return "text solo se usa con type"
        if (action == "type") {
            val text = arguments.string("text") ?: return "type necesita text"
            if (text.length > MAX_TEXT) return "text admite como mucho $MAX_TEXT caracteres"
        }
        if ("direction" in arguments) {
            if (action != "scroll") return "direction solo se usa con scroll"
            if (arguments.string("direction") !in DIRECTIONS) return "direction debe ser up o down"
        }
        return null
    }

    /** Un id `nN` de la última lectura; cualquier otra cosa se trata como texto visible. */
    fun isNodeId(target: String) = NODE_ID.matches(target)

    private val NODE_ID = Regex("^n\\d{1,4}$")
}

/** `screen.act`: toca, escribe, desplaza o navega en la app en primer plano. */
class ScreenActTool(private val control: ScreenControl) : DeviceTool {
    override val descriptor = ToolDescriptor(
        name = "screen.act",
        version = "1",
        description = "Actúa sobre la app en primer plano: click, long_click, type (texto en un campo), scroll, back o home. " +
            "target es un id de screen.read o un texto visible. No escribe en campos de contraseña.",
        risk = RiskLevel.HIGH,
        requiresConfirmation = true,
        parameters = schema {
            string("action", "Qué hacer", enum = ScreenActArgs.ACTIONS, required = true)
            string("target", "Id de nodo de screen.read (p. ej. n4) o texto visible")
            string("text", "Texto a escribir (solo type)")
            string("direction", "Sentido del desplazamiento (solo scroll)", enum = ScreenActArgs.DIRECTIONS)
        },
    )

    override fun targetPackage(arguments: JsonObject) = control.foregroundPackage()

    override fun validate(arguments: JsonObject) = ScreenActArgs.validate(arguments)

    override fun describe(arguments: JsonObject): String {
        val app = control.foregroundPackage()?.let(control::label) ?: "la app en primer plano"
        val target = arguments.string("target")?.let { t ->
            val label = control.lastSnapshot?.nodes?.firstOrNull { it.id == t }?.text
            "«${label ?: t}»"
        }
        return when (arguments.string("action")) {
            "click" -> "Tocar $target en $app"
            "long_click" -> "Mantener pulsado $target en $app"
            "type" -> "Escribir «${arguments.string("text")}» en $app" + (target?.let { " ($it)" } ?: "")
            "scroll" -> "Desplazar hacia ${if (arguments.string("direction") == "up") "arriba" else "abajo"} en $app"
            "back" -> "Pulsar Atrás en $app"
            else -> "Ir a la pantalla de inicio"
        }
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        // La app confirmada (y cuya política aplicó el ejecutor) debe seguir en pantalla.
        val expected = control.foregroundPackage()
        val (service, pkg) = control.ready(expected) ?: return control.notReady(expected)
        val action = arguments.string("action")!!
        val performed = when (action) {
            "back" -> service.global(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> service.global(AccessibilityService.GLOBAL_ACTION_HOME)
            else -> {
                val root = service.root() ?: return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "No se puede leer la pantalla ahora")
                val rootNode = AndroidScreenNode(root)
                val target = arguments.string("target")
                val node = when {
                    target == null -> null
                    ScreenActArgs.isNodeId(target) -> {
                        val snap = control.lastSnapshot
                        if (snap == null || snap.packageName != pkg) {
                            return ToolOutcome.Failure(ToolErrorCodes.INVALID_ARGUMENTS, "Ese id no es de la pantalla actual; usa screen.read primero")
                        }
                        val path = snap.paths[target] ?: return ToolOutcome.Failure(ToolErrorCodes.INVALID_ARGUMENTS, "No existe el nodo $target")
                        ScreenReader.resolvePath(rootNode, path)
                            ?: return ToolOutcome.Failure(ToolErrorCodes.FAILED, "La pantalla cambió; vuelve a leerla")
                    }
                    else -> ScreenReader.findByText(rootNode, target)
                        ?: return ToolOutcome.Failure(ToolErrorCodes.FAILED, "No hay nada con el texto «$target» en pantalla")
                } as AndroidScreenNode?
                when (action) {
                    "click", "long_click" -> AgentAccessibilityService.click(node!!.info, long = action == "long_click")
                    "type" -> {
                        val field = node?.info ?: root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
                            ?: return ToolOutcome.Failure(ToolErrorCodes.FAILED, "No hay ningún campo de texto seleccionado; indica target")
                        if (field.isPassword) return ToolOutcome.Failure(ToolErrorCodes.PERMISSION_DENIED, "No se escribe en campos de contraseña")
                        if (!field.isEditable) return ToolOutcome.Failure(ToolErrorCodes.FAILED, "Ese elemento no es un campo de texto")
                        AgentAccessibilityService.type(field, arguments.string("text")!!)
                    }
                    else -> {
                        val down = arguments.string("direction") != "up"
                        val start = node?.info ?: findScrollable(root)
                            ?: return ToolOutcome.Failure(ToolErrorCodes.FAILED, "No hay nada que desplazar en pantalla")
                        AgentAccessibilityService.scroll(start, down)
                    }
                }
            }
        }
        control.acted(pkg)
        return if (performed) {
            ToolOutcome.Success(buildJsonObject { put("performed", true) })
        } else {
            ToolOutcome.Failure(ToolErrorCodes.FAILED, "La app no aceptó la acción")
        }
    }

    private fun findScrollable(root: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
        val queue = ArrayDeque(listOf(root))
        var seen = 0
        while (queue.isNotEmpty() && seen < 500) {
            val n = queue.removeFirst()
            seen++
            if (n.isScrollable && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let(queue::addLast)
        }
        return null
    }
}
