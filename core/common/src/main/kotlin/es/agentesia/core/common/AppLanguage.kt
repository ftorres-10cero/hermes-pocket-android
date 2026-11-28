package es.agentesia.core.common

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Idioma de la interfaz elegido en Ajustes: el del sistema o español, francés o inglés.
 *
 * En Android 13+ se usa el idioma por aplicación del sistema ([LocaleManager]): Android lo guarda,
 * recrea las pantallas y lo aplica también a servicios y notificaciones. En versiones anteriores se
 * guarda aquí y [wrap] lo aplica al contexto de la app y de la actividad al crearlas.
 */
enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    SPANISH("es"),
    FRENCH("fr"),
    ENGLISH("en"),
    ;

    companion object {
        private const val PREFS = "idioma"
        private const val KEY = "tag"

        fun fromTag(tag: String?): AppLanguage = entries.firstOrNull { it.tag != null && it.tag == tag?.take(2) } ?: SYSTEM

        fun current(context: Context): AppLanguage =
            if (Build.VERSION.SDK_INT >= 33) {
                fromTag(context.getSystemService(LocaleManager::class.java).applicationLocales.get(0)?.language)
            } else {
                fromTag(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
            }

        /** Cambia el idioma. En Android 12 o anterior la actividad debe recrearse para verlo. */
        fun set(context: Context, language: AppLanguage) {
            if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java).applicationLocales =
                    language.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
            } else {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.tag).apply()
            }
        }

        /** Contexto con el idioma elegido (solo hace falta antes de Android 13). */
        fun wrap(base: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return base
            val tag = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return base
            val locale = Locale.forLanguageTag(tag)
            Locale.setDefault(locale)
            val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
            return base.createConfigurationContext(config)
        }

        /** Idioma efectivo de la interfaz (para voz y formatos). */
        fun effectiveLocale(context: Context): Locale =
            context.resources.configuration.locales.get(0) ?: Locale.getDefault()
    }
}
