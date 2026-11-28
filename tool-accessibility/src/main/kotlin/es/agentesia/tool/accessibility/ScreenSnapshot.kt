package es.agentesia.tool.accessibility

import java.text.Normalizer

/** Vista mínima de un nodo de accesibilidad, para poder probar la lógica sin Android. */
interface ScreenNode {
    val text: String?
    val contentDescription: String?
    val hint: String?
    val className: String?
    val isClickable: Boolean
    val isLongClickable: Boolean
    val isEditable: Boolean
    val isScrollable: Boolean
    val isPassword: Boolean
    val isVisible: Boolean
    val childCount: Int
    fun child(index: Int): ScreenNode?
}

/** Nodo tal como se entrega al agente. */
data class NodeInfo(
    val id: String,
    val text: String,
    val role: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
)

/** Lectura de una pantalla: nodos para el agente y el camino (índices de hijos) de cada uno. */
data class Snapshot(
    val packageName: String,
    val nodes: List<NodeInfo>,
    val paths: Map<String, List<Int>>,
    val truncated: Boolean,
)

object ScreenReader {
    const val MAX_NODES = 150
    const val MAX_TEXT = 200
    const val PASSWORD_MASK = "[contraseña oculta]"

    /**
     * Recorre el árbol en profundidad y se queda con los nodos visibles que tienen texto o se pueden
     * usar. Los campos de contraseña nunca exponen su contenido.
     */
    fun read(packageName: String, root: ScreenNode, maxNodes: Int = MAX_NODES): Snapshot {
        val nodes = mutableListOf<NodeInfo>()
        val paths = mutableMapOf<String, List<Int>>()
        var truncated = false

        fun visit(node: ScreenNode, path: List<Int>, depth: Int) {
            if (truncated || depth > MAX_DEPTH || !node.isVisible) return
            val label = labelOf(node)
            val useful = label.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable
            if (useful) {
                if (nodes.size >= maxNodes) {
                    truncated = true
                    return
                }
                val id = "n${nodes.size + 1}"
                nodes += NodeInfo(id, label, roleOf(node), node.isClickable || node.isLongClickable, node.isEditable, node.isScrollable)
                paths[id] = path
            }
            for (i in 0 until node.childCount) node.child(i)?.let { visit(it, path + i, depth + 1) }
        }
        visit(root, emptyList(), 0)
        return Snapshot(packageName, nodes, paths, truncated)
    }

    fun labelOf(node: ScreenNode): String {
        if (node.isPassword) return PASSWORD_MASK
        val raw = listOf(node.text, node.contentDescription, node.hint).firstOrNull { !it.isNullOrBlank() }.orEmpty()
        return raw.replace(WHITESPACE, " ").trim().take(MAX_TEXT)
    }

    fun roleOf(node: ScreenNode): String {
        val cls = node.className.orEmpty().substringAfterLast('.')
        return when {
            node.isEditable -> "input"
            cls.contains("Switch") || cls.contains("CheckBox") || cls.contains("RadioButton") -> "toggle"
            cls.contains("Button") -> "button"
            cls.contains("Image") -> if (node.isClickable) "button" else "image"
            node.isScrollable -> "list"
            node.isClickable -> "button"
            else -> "text"
        }
    }

    /** Nodo en el camino dado desde la raíz, o `null` si la pantalla cambió. */
    fun resolvePath(root: ScreenNode, path: List<Int>): ScreenNode? =
        path.fold<Int, ScreenNode?>(root) { node, index -> node?.takeIf { index < it.childCount }?.child(index) }

    /**
     * Busca por texto visible: primero coincidencia exacta y después parcial, sin distinguir
     * mayúsculas ni tildes. Nunca devuelve campos de contraseña por su texto.
     */
    fun findByText(root: ScreenNode, wanted: String): ScreenNode? {
        val target = normalize(wanted)
        if (target.isEmpty()) return null
        val candidates = mutableListOf<ScreenNode>()
        fun visit(node: ScreenNode, depth: Int) {
            if (depth > MAX_DEPTH || !node.isVisible) return
            if (!node.isPassword && normalize(labelOf(node)).contains(target)) candidates += node
            for (i in 0 until node.childCount) node.child(i)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        return candidates.firstOrNull { normalize(labelOf(it)) == target } ?: candidates.firstOrNull()
    }

    fun normalize(text: String): String =
        Normalizer.normalize(text.trim().lowercase(), Normalizer.Form.NFD).replace(DIACRITICS, "")

    private const val MAX_DEPTH = 40
    private val WHITESPACE = Regex("\\s+")
    private val DIACRITICS = Regex("\\p{Mn}+")
}
