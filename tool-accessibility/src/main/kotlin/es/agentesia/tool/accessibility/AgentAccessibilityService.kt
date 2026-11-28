package es.agentesia.tool.accessibility

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Servicio de accesibilidad del agente. No hace nada por sí mismo: solo atiende a `screen.read` y
 * `screen.act` cuando el usuario lo ha activado en Ajustes del sistema. Las comprobaciones de
 * permisos (interruptor maestro y política por app) las hacen las herramientas.
 */
class AgentAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /** App en primer plano (la de la ventana activa), o `null` si no se puede saber. */
    fun foregroundPackage(): String? = rootInActiveWindow?.packageName?.toString()

    fun root(): AccessibilityNodeInfo? = rootInActiveWindow

    fun global(action: Int): Boolean = performGlobalAction(action)

    companion object {
        @Volatile
        var instance: AgentAccessibilityService? = null
            private set

        fun click(node: AccessibilityNodeInfo, long: Boolean): Boolean {
            val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            // Si el nodo no acepta el toque (p. ej. un texto dentro de una fila), se prueba con sus ancestros.
            var current: AccessibilityNodeInfo? = node
            var depth = 0
            while (current != null && depth < 6) {
                val able = if (long) current.isLongClickable else current.isClickable
                if (able && current.performAction(action)) return true
                current = current.parent
                depth++
            }
            return false
        }

        fun type(node: AccessibilityNodeInfo, text: String): Boolean {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }

        fun scroll(node: AccessibilityNodeInfo, down: Boolean): Boolean {
            val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            var current: AccessibilityNodeInfo? = node
            var depth = 0
            while (current != null && depth < 8) {
                if (current.isScrollable && current.performAction(action)) return true
                current = current.parent
                depth++
            }
            return false
        }
    }
}

/** Adaptador de [AccessibilityNodeInfo] a [ScreenNode]. */
class AndroidScreenNode(val info: AccessibilityNodeInfo) : ScreenNode {
    override val text: String? get() = info.text?.toString()
    override val contentDescription: String? get() = info.contentDescription?.toString()
    override val hint: String? get() = if (android.os.Build.VERSION.SDK_INT >= 26) info.hintText?.toString() else null
    override val className: String? get() = info.className?.toString()
    override val isClickable: Boolean get() = info.isClickable
    override val isLongClickable: Boolean get() = info.isLongClickable
    override val isEditable: Boolean get() = info.isEditable
    override val isScrollable: Boolean get() = info.isScrollable
    override val isPassword: Boolean get() = info.isPassword
    override val isVisible: Boolean get() = info.isVisibleToUser
    override val childCount: Int get() = info.childCount
    override fun child(index: Int): ScreenNode? = info.getChild(index)?.let { AndroidScreenNode(it) }
}
