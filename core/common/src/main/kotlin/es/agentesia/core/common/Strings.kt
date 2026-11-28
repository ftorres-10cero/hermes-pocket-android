package es.agentesia.core.common

import android.content.Context

/**
 * Textos traducidos para quien no es una pantalla (ViewModels, coordinador). Usa el contexto de la
 * app, que sigue el idioma elegido ([AppLanguage]).
 */
class Strings(context: Context) {
    private val context = context.applicationContext ?: context

    fun get(id: Int, vararg args: Any): String = context.getString(id, *args)
}
