package es.agentesia.tool.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenReaderTest {

    private class Node(
        override val text: String? = null,
        override val className: String? = "android.widget.TextView",
        override val isClickable: Boolean = false,
        override val isEditable: Boolean = false,
        override val isScrollable: Boolean = false,
        override val isPassword: Boolean = false,
        override val isVisible: Boolean = true,
        override val contentDescription: String? = null,
        override val hint: String? = null,
        val children: List<Node> = emptyList(),
    ) : ScreenNode {
        override val isLongClickable = false
        override val childCount get() = children.size
        override fun child(index: Int) = children.getOrNull(index)
    }

    private val screen = Node(
        className = "android.widget.FrameLayout",
        children = listOf(
            Node("Iniciar sesión"),
            Node(className = "android.widget.EditText", isEditable = true, hint = "Usuario", text = "fran"),
            Node(className = "android.widget.EditText", isEditable = true, isPassword = true, text = "secreto123"),
            Node("Entrar", className = "android.widget.Button", isClickable = true),
            Node("oculto", isVisible = false, children = listOf(Node("hijo oculto"))),
            Node(className = "android.widget.LinearLayout"), // sin texto ni acción: se omite
            Node(className = "androidx.recyclerview.widget.RecyclerView", isScrollable = true, children = listOf(Node("Canción"))),
        ),
    )

    @Test
    fun `reads useful visible nodes with stable ids and paths`() {
        val snap = ScreenReader.read("com.example", screen)
        assertEquals(listOf("Iniciar sesión", "fran", ScreenReader.PASSWORD_MASK, "Entrar", "", "Canción"), snap.nodes.map { it.text })
        assertEquals(listOf("text", "input", "input", "button", "list", "text"), snap.nodes.map { it.role })
        assertEquals("n4", snap.nodes[3].id)
        assertEquals(listOf(3), snap.paths["n4"])
        assertEquals(listOf(6, 0), snap.paths["n6"])
        assertFalse(snap.truncated)
    }

    @Test
    fun `password content never leaves the device`() {
        val snap = ScreenReader.read("com.example", screen)
        assertTrue(snap.nodes.none { it.text.contains("secreto") })
        assertNull(ScreenReader.findByText(screen, "secreto123"))
    }

    @Test
    fun `truncates at the node limit`() {
        val big = Node(className = "x", children = List(10) { Node("fila $it") })
        val snap = ScreenReader.read("p", big, maxNodes = 4)
        assertEquals(4, snap.nodes.size)
        assertTrue(snap.truncated)
    }

    @Test
    fun `finds by text ignoring case and accents, exact match first, and resolves paths`() {
        val entrar = ScreenReader.findByText(screen, "ENTRAR")
        assertEquals("Entrar", entrar?.text)
        assertEquals("Canción", ScreenReader.findByText(screen, "cancion")?.text)
        assertNull(ScreenReader.findByText(screen, "hijo oculto"))
        assertSame(screen.children[3], ScreenReader.resolvePath(screen, listOf(3)))
        assertNull(ScreenReader.resolvePath(screen, listOf(9)))
    }
}

class ScreenActArgsTest {
    private fun a(vararg pairs: Pair<String, String>) =
        kotlinx.serialization.json.JsonObject(pairs.associate { it.first to kotlinx.serialization.json.JsonPrimitive(it.second) })

    @Test
    fun `valid actions`() {
        assertNull(ScreenActArgs.validate(a("action" to "click", "target" to "n3")))
        assertNull(ScreenActArgs.validate(a("action" to "click", "target" to "Entrar")))
        assertNull(ScreenActArgs.validate(a("action" to "type", "text" to "hola")))
        assertNull(ScreenActArgs.validate(a("action" to "scroll", "direction" to "up")))
        assertNull(ScreenActArgs.validate(a("action" to "back")))
    }

    @Test
    fun `invalid actions`() {
        listOf(
            a(),
            a("action" to "swipe"),
            a("action" to "click"),
            a("action" to "home", "target" to "n1"),
            a("action" to "click", "target" to "n1", "text" to "x"),
            a("action" to "type"),
            a("action" to "type", "text" to "x".repeat(501)),
            a("action" to "click", "target" to "n1", "direction" to "up"),
            a("action" to "scroll", "direction" to "left"),
            a("action" to "click", "target" to " "),
        ).forEach { assertTrue("debería fallar: $it", ScreenActArgs.validate(it) != null) }
    }

    @Test
    fun `node ids`() {
        assertTrue(ScreenActArgs.isNodeId("n12"))
        assertFalse(ScreenActArgs.isNodeId("Nuevo"))
        assertFalse(ScreenActArgs.isNodeId("n"))
    }
}
