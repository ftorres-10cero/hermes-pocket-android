package es.agentesia.cliente

import java.io.File

/**
 * Iconos de los agentes en disco (documentacion/39 §2.1), uno por agente y versión: el gateway cambia la versión
 * (`?v=` de la URL) cuando cambia el icono, así que lo guardado nunca caduca; al llegar otra versión se sustituye.
 */
class AgentIconCache(private val dir: File) {

    private fun file(id: String, version: String) = File(dir, "${safe(id)}-${safe(version)}.img")

    fun get(id: String, version: String): ByteArray? = file(id, version).takeIf { it.isFile }?.readBytes()

    /** El icono guardado de [id], sea cual sea su versión (p. ej. para un aviso con la app cerrada). */
    fun latest(id: String): ByteArray? =
        dir.listFiles { f -> f.name.startsWith("${safe(id)}-") && f.name.endsWith(".img") }?.maxByOrNull { it.lastModified() }
            ?.readBytes()

    fun put(id: String, version: String, bytes: ByteArray) {
        dir.mkdirs()
        dir.listFiles { f -> f.name.startsWith("${safe(id)}-") }?.forEach { it.delete() }
        val tmp = File(dir, ".${safe(id)}.tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(file(id, version))
    }

    /** Borra los iconos de agentes que ya no están en la lista. */
    fun retain(ids: Set<String>) {
        val keep = ids.map { safe(it) }.toSet()
        dir.listFiles()?.forEach { f -> if (f.name.substringBeforeLast('-') !in keep) f.delete() }
    }

    private fun safe(s: String) = s.replace(Regex("[^a-zA-Z0-9_-]"), "_")
}
