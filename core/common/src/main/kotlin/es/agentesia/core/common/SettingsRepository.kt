package es.agentesia.core.common

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.tools.AppPolicyProvider
import es.agentesia.core.tools.AppDefaults
import es.agentesia.core.tools.PolicyEditor
import es.agentesia.core.tools.ToolPolicy
import es.agentesia.core.tools.ToolPolicyProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class LocationPrecision { PRECISE, APPROXIMATE }

/** Ajustes no secretos. La credencial del dispositivo vive en `core:security`. */
data class AppSettings(
    val serverUrl: String = "",
    val agentName: String = DEFAULT_AGENT_NAME,
    val sessionId: String? = null,
    val speakReplies: Boolean = true,
    /** Ping suave cuando el agente termina una respuesta. */
    val replyChime: Boolean = true,
    val locationPrecision: LocationPrecision = LocationPrecision.APPROXIMATE,
    val toolPolicies: Map<String, ToolPolicy> = emptyMap(),
    /** Solo los cambios del usuario por aplicación; el resto sale de [AppDefaults]. */
    val appPolicies: Map<String, ToolPolicy> = emptyMap(),
    /** Interruptor maestro de las herramientas que operan otras apps (accesibilidad). Apagado de fábrica. */
    val controlOtherAppsEnabled: Boolean = false,
    /** Modelo elegido por el usuario para las sesiones nuevas; `null` = el predeterminado del servidor. */
    val preferredModel: String? = null,
    /** Agente elegido para las conversaciones nuevas (documentacion/39 §2.1); `null` = el principal. */
    val preferredAgent: String? = null,
    /** Agente de la sesión [sessionId]; `null` = el principal. */
    val sessionAgent: String? = null,
) {
    companion object {
        const val DEFAULT_AGENT_NAME = "Hermes"
    }
}

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(context: Context) : ToolPolicyProvider, AppPolicyProvider, PolicyEditor {
    private val store = context.applicationContext.dataStore

    val settings: Flow<AppSettings> = store.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    suspend fun updateServer(serverUrl: String, agentName: String) {
        store.edit {
            val url = serverUrl.trim().trimEnd('/')
            if (it[SERVER_URL] != url) it.remove(SESSION_ID)
            it[SERVER_URL] = url
            it[AGENT_NAME] = agentName.trim().ifEmpty { AppSettings.DEFAULT_AGENT_NAME }
        }
    }

    suspend fun setSessionId(id: String?) {
        store.edit {
            if (id == null) it.remove(SESSION_ID) else it[SESSION_ID] = id
        }
    }

    /** Sesión y su agente a la vez, para no conectar nunca una sesión con el agente de otra. */
    suspend fun setSession(id: String?, agent: String?) {
        store.edit {
            if (id == null) it.remove(SESSION_ID) else it[SESSION_ID] = id
            if (agent == null) it.remove(SESSION_AGENT) else it[SESSION_AGENT] = agent
        }
    }

    suspend fun setPreferredAgent(agent: String?) {
        store.edit { if (agent == null) it.remove(PREFERRED_AGENT) else it[PREFERRED_AGENT] = agent }
    }

    suspend fun setSpeakReplies(enabled: Boolean) {
        store.edit { it[SPEAK_REPLIES] = enabled }
    }

    suspend fun setReplyChime(enabled: Boolean) {
        store.edit { it[REPLY_CHIME] = enabled }
    }

    suspend fun setLocationPrecision(precision: LocationPrecision) {
        store.edit { it[LOCATION_PRECISION] = precision.name }
    }

    suspend fun setToolPolicy(tool: String, policy: ToolPolicy) {
        store.edit { it[policyKey(tool)] = policy.name }
    }

    /** `null` restaura el valor de fábrica de la aplicación. */
    suspend fun setAppPolicy(packageName: String, policy: ToolPolicy?) {
        store.edit {
            if (policy == null) it.remove(appPolicyKey(packageName)) else it[appPolicyKey(packageName)] = policy.name
        }
    }

    override suspend fun allowToolAlways(tool: String) = setToolPolicy(tool, ToolPolicy.ALLOW)

    override suspend fun allowAppAlways(packageName: String) = setAppPolicy(packageName, ToolPolicy.ALLOW)

    suspend fun setPreferredModel(model: String?) {
        store.edit { if (model == null) it.remove(PREFERRED_MODEL) else it[PREFERRED_MODEL] = model }
    }

    suspend fun setControlOtherApps(enabled: Boolean) {
        store.edit { it[CONTROL_OTHER_APPS] = enabled }
    }

    override suspend fun appPolicyFor(packageName: String): ToolPolicy =
        AppDefaults.resolve(current().appPolicies, packageName)

    override suspend fun policyFor(descriptor: ToolDescriptor): ToolPolicy =
        current().toolPolicies[descriptor.name] ?: ToolPolicy.default(descriptor)

    private fun Preferences.toSettings() = AppSettings(
        serverUrl = this[SERVER_URL].orEmpty(),
        agentName = this[AGENT_NAME] ?: AppSettings.DEFAULT_AGENT_NAME,
        sessionId = this[SESSION_ID],
        speakReplies = this[SPEAK_REPLIES] ?: true,
        replyChime = this[REPLY_CHIME] ?: true,
        locationPrecision = enumOrNull<LocationPrecision>(this[LOCATION_PRECISION]) ?: LocationPrecision.APPROXIMATE,
        toolPolicies = asMap().mapNotNull { (key, value) ->
            val tool = key.name.removePrefix(POLICY_PREFIX)
            val policy = enumOrNull<ToolPolicy>(value as? String)
            if (key.name.startsWith(POLICY_PREFIX) && policy != null) tool to policy else null
        }.toMap(),
        appPolicies = asMap().mapNotNull { (key, value) ->
            val pkg = key.name.removePrefix(APP_POLICY_PREFIX)
            val policy = enumOrNull<ToolPolicy>(value as? String)
            if (key.name.startsWith(APP_POLICY_PREFIX) && policy != null) pkg to policy else null
        }.toMap(),
        controlOtherAppsEnabled = this[CONTROL_OTHER_APPS] ?: false,
        preferredModel = this[PREFERRED_MODEL],
        preferredAgent = this[PREFERRED_AGENT],
        sessionAgent = this[SESSION_AGENT],
    )

    private companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val AGENT_NAME = stringPreferencesKey("agent_name")
        val SESSION_ID = stringPreferencesKey("session_id")
        val SPEAK_REPLIES = booleanPreferencesKey("speak_replies")
        val REPLY_CHIME = booleanPreferencesKey("reply_chime")
        val LOCATION_PRECISION = stringPreferencesKey("location_precision")
        val CONTROL_OTHER_APPS = booleanPreferencesKey("control_other_apps")
        val PREFERRED_MODEL = stringPreferencesKey("preferred_model")
        val PREFERRED_AGENT = stringPreferencesKey("preferred_agent")
        val SESSION_AGENT = stringPreferencesKey("session_agent")
        const val POLICY_PREFIX = "policy."
        const val APP_POLICY_PREFIX = "apppolicy."

        fun policyKey(tool: String) = stringPreferencesKey(POLICY_PREFIX + tool)

        fun appPolicyKey(packageName: String) = stringPreferencesKey(APP_POLICY_PREFIX + packageName)

        inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
            name?.let { runCatching { enumValueOf<E>(it) }.getOrNull() }
    }
}
