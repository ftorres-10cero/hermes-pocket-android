package es.agentesia.core.tools

/** Aplicación instalada con actividad de lanzador. */
data class InstalledApp(val packageName: String, val label: String)

/** Catálogo de aplicaciones sobre las que el usuario puede decidir; lo implementa la capa Android. */
interface AppCatalog {
    suspend fun launchableApps(): List<InstalledApp>
}

/**
 * Política del usuario para cada aplicación sobre la que el agente puede actuar.
 * Reutiliza [ToolPolicy]: `ALLOW` = permitir, `ASK` = preguntar cada vez, `DISABLED` = bloquear.
 */
interface AppPolicyProvider {
    suspend fun appPolicyFor(packageName: String): ToolPolicy
}

/** Sin restricciones por aplicación (pruebas y herramientas que no actúan sobre una app). */
object AllowAllApps : AppPolicyProvider {
    override suspend fun appPolicyFor(packageName: String) = ToolPolicy.ALLOW
}

/**
 * Valores de fábrica: aplicaciones bloqueadas de entrada porque manejan credenciales, pagos o la
 * propia seguridad del dispositivo, y `ASK` para todo lo demás. El usuario puede cambiar cualquiera.
 */
object AppDefaults {
    private const val OWN_PACKAGE_PREFIX = "es.agentesia.cliente"

    private val BLOCKED = setOf(
        // Ajustes, instalación de apps, tienda y barra del sistema.
        "com.android.settings", "com.android.systemui", "com.google.android.packageinstaller",
        "com.android.packageinstaller", "com.android.vending",
        // Gestores de contraseñas y autenticadores.
        "com.x8bit.bitwarden", "com.bitwarden.authenticator", "com.lastpass.lpandroid", "com.agilebits.onepassword",
        "com.onepassword.android", "keepass2android.keepass2android", "com.callpod.android_apps.keeper",
        "proton.android.pass", "com.google.android.apps.authenticator2", "com.azure.authenticator",
        // Carteras y pagos.
        "com.google.android.apps.walletnfcrel", "com.google.android.apps.nbu.paisa.user", "com.samsung.android.spay",
    )

    fun isBlockedByDefault(packageName: String): Boolean =
        packageName in BLOCKED || packageName.startsWith(OWN_PACKAGE_PREFIX)

    fun defaultFor(packageName: String): ToolPolicy =
        if (isBlockedByDefault(packageName)) ToolPolicy.DISABLED else ToolPolicy.ASK

    /** Ajuste del usuario si lo hay; si no, el valor de fábrica. */
    fun resolve(overrides: Map<String, ToolPolicy>, packageName: String): ToolPolicy =
        overrides[packageName] ?: defaultFor(packageName)
}
