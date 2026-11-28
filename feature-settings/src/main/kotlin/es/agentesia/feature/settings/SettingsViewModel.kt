package es.agentesia.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import es.agentesia.core.common.AppSettings
import es.agentesia.core.common.LocationPrecision
import es.agentesia.core.common.SettingsRepository
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.network.ConnectionStatus
import es.agentesia.core.security.SecretStore
import es.agentesia.core.tools.AppCatalog
import es.agentesia.core.tools.AppDefaults
import es.agentesia.core.tools.AuditEntry
import es.agentesia.core.tools.AuditLog
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.InstalledApp
import es.agentesia.core.tools.ToolPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [permissionsAnyOf]: permisos Android de la herramienta (basta uno); vacío si no necesita. */
data class ToolRow(val descriptor: ToolDescriptor, val policy: ToolPolicy, val permissionsAnyOf: List<String> = emptyList())

/** [customized]: el usuario cambió el valor de fábrica. */
data class AppRow(val app: InstalledApp, val policy: ToolPolicy, val customized: Boolean, val blockedByDefault: Boolean)

data class SettingsUiState(
    val loaded: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val hasToken: Boolean = false,
    /** Emparejado por QR (clave en el Keystore): el token fijo ya no se usa. */
    val paired: Boolean = false,
    val tools: List<ToolRow> = emptyList(),
    val audit: List<AuditEntry> = emptyList(),
    val connection: ConnectionStatus = ConnectionStatus(),
    /** `null` mientras se carga la lista de apps instaladas. */
    val apps: List<AppRow>? = null,
)

/** Estado y acciones que dependen de la sesión activa; los resuelve la capa de aplicación. */
interface SessionActions {
    val status: StateFlow<ConnectionStatus>

    fun newConversation()

    /** Empareja el móvil con el texto del QR de /admin. Devuelve el error para mostrar, o `null`. */
    suspend fun pair(qrText: String): String?

    fun unpair()
}

class SettingsViewModel(
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
    private val tools: List<DeviceTool>,
    private val audit: AuditLog,
    private val sessionActions: SessionActions,
    private val appCatalog: AppCatalog,
) : ViewModel() {

    private val installed = MutableStateFlow<List<InstalledApp>?>(null)

    /** Emparejamiento en curso y su resultado (error o éxito) para mostrarlo en Conexión. */
    data class PairingUi(val busy: Boolean = false, val error: String? = null, val done: Boolean = false)

    private val _pairing = MutableStateFlow(PairingUi())
    val pairing: StateFlow<PairingUi> = _pairing

    val state: StateFlow<SettingsUiState> = combine(
        settings.settings,
        combine(secrets.deviceToken, secrets.pairedDevice) { token, device -> (token != null) to (device != null) },
        audit.entries,
        sessionActions.status,
        installed,
    ) { s, (hasToken, paired), entries, connection, apps ->
        SettingsUiState(
            loaded = true,
            settings = s,
            hasToken = hasToken,
            paired = paired,
            tools = tools.map {
                ToolRow(it.descriptor, s.toolPolicies[it.descriptor.name] ?: ToolPolicy.default(it.descriptor), it.permissionsAnyOf)
            },
            audit = entries,
            connection = connection,
            apps = apps?.map { app ->
                AppRow(
                    app = app,
                    policy = AppDefaults.resolve(s.appPolicies, app.packageName),
                    customized = app.packageName in s.appPolicies,
                    blockedByDefault = AppDefaults.isBlockedByDefault(app.packageName),
                )
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    init {
        refreshApps()
    }

    /** Vuelve a leer las apps instaladas (p. ej. tras instalar una nueva). */
    fun refreshApps() {
        viewModelScope.launch { installed.value = appCatalog.launchableApps() }
    }

    fun setAppPolicy(packageName: String, policy: ToolPolicy) {
        viewModelScope.launch { settings.setAppPolicy(packageName, policy) }
    }

    fun resetAppPolicy(packageName: String) {
        viewModelScope.launch { settings.setAppPolicy(packageName, null) }
    }

    fun setControlOtherApps(enabled: Boolean) {
        viewModelScope.launch { settings.setControlOtherApps(enabled) }
    }

    /** Guarda el servidor. Un token vacío conserva el actual. */
    fun saveServer(url: String, agentName: String, token: String) {
        viewModelScope.launch {
            settings.updateServer(url, agentName)
            if (token.isNotBlank()) secrets.setDeviceToken(token)
        }
    }

    fun clearToken() = secrets.setDeviceToken(null)

    /** Texto leído del QR de /admin (o pegado a mano). */
    fun pair(qrText: String) {
        if (_pairing.value.busy) return
        _pairing.value = PairingUi(busy = true)
        viewModelScope.launch {
            val error = sessionActions.pair(qrText)
            _pairing.value = PairingUi(error = error, done = error == null)
        }
    }

    fun dismissPairing() {
        _pairing.value = PairingUi()
    }

    fun unpair() = sessionActions.unpair()

    fun setPolicy(tool: String, policy: ToolPolicy) {
        viewModelScope.launch { settings.setToolPolicy(tool, policy) }
    }

    fun setLocationPrecision(precision: LocationPrecision) {
        viewModelScope.launch { settings.setLocationPrecision(precision) }
    }

    fun setSpeakReplies(enabled: Boolean) {
        viewModelScope.launch { settings.setSpeakReplies(enabled) }
    }

    fun setReplyChime(enabled: Boolean) {
        viewModelScope.launch { settings.setReplyChime(enabled) }
    }

    fun newConversation() = sessionActions.newConversation()

    fun clearAudit() = audit.clear()

    companion object {
        /** Aviso sobre la URL (id de texto) o `null` si es válida y segura. */
        fun urlWarning(url: String): Int? {
            val u = url.trim()
            return when {
                u.isEmpty() -> null
                !u.startsWith("https://") && !u.startsWith("http://") -> R.string.url_needs_scheme
                u.startsWith("http://") -> R.string.url_no_tls
                else -> null
            }
        }
    }
}
