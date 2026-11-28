package es.agentesia.cliente

import es.agentesia.core.common.Strings
import es.agentesia.core.common.SettingsRepository
import es.agentesia.core.model.AttachmentRef
import es.agentesia.core.model.MessageContent
import es.agentesia.core.model.SessionCompact
import es.agentesia.core.model.SessionState
import es.agentesia.core.model.ToolCall
import es.agentesia.core.model.ToolsCatalog
import es.agentesia.core.model.UserMessage
import es.agentesia.core.network.AgentConnection
import es.agentesia.core.network.ApiException
import es.agentesia.core.network.Backoff
import es.agentesia.core.network.ConnectionError
import es.agentesia.core.network.ConnectionState
import es.agentesia.core.network.ConnectionStatus
import es.agentesia.core.network.ModelList
import es.agentesia.core.network.ModelSelection
import es.agentesia.core.model.ApprovalRequest
import es.agentesia.core.model.ApprovalResponse
import es.agentesia.core.network.DeviceCredentials
import es.agentesia.feature.chat.AgentApprovals
import es.agentesia.core.network.PairingInvite
import es.agentesia.core.network.ServerConfig
import es.agentesia.core.network.SessionApi
import es.agentesia.core.network.AgentInfo
import es.agentesia.core.network.AgentList
import es.agentesia.core.network.UploadedFile
import es.agentesia.feature.chat.LocalFile
import es.agentesia.feature.chat.SavedConversation
import es.agentesia.core.tools.ToolExecutor
import es.agentesia.feature.chat.ChatBackend
import es.agentesia.feature.chat.ConversationRepository
import es.agentesia.feature.settings.SessionActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

/**
 * Une ajustes, credencial, sesión, conexión y herramientas:
 * - crea la sesión en el gateway si no existe y mantiene la conexión mientras la app está activa;
 * - anuncia el catálogo de herramientas al autenticarse y cuando cambian las políticas;
 * - ejecuta cada `tool.call` y devuelve su `tool.result`.
 */
class AgentCoordinator(
    private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val credentials: CredentialProvider,
    private val sessionApi: SessionApi,
    private val connection: AgentConnection,
    private val executor: ToolExecutor,
    private val conversation: ConversationRepository,
    private val strings: Strings,
    private val agentApprovals: AgentApprovals,
    private val files: FileTransfer? = null,
    private val backoff: Backoff = Backoff(),
    private val iconCache: AgentIconCache? = null,
) : ChatBackend, SessionActions, ModelSelection {

    override val status: StateFlow<ConnectionStatus> = connection.status

    private val _setupProblem = MutableStateFlow<String?>(null)
    override val setupProblem: StateFlow<String?> = _setupProblem.asStateFlow()

    private val _activeModel = MutableStateFlow<String?>(null)
    override val activeModel: StateFlow<String?> = _activeModel.asStateFlow()

    @Volatile
    private var sessionId: String? = null
    private var runJob: Job? = null
    private var lastSessionRecoveryAt = 0L

    private val _agents = MutableStateFlow<List<AgentInfo>>(emptyList())
    override val agents: StateFlow<List<AgentInfo>> = _agents.asStateFlow()

    private val _agentIcons = MutableStateFlow<Map<String, ByteArray>>(emptyMap())
    override val agentIcons: StateFlow<Map<String, ByteArray>> = _agentIcons.asStateFlow()

    private val _activeAgent = MutableStateFlow(AgentList.DEFAULT_AGENT)
    override val activeAgent: StateFlow<String> = _activeAgent.asStateFlow()

    /**
     * Para la próxima sesión que se cree (documentacion/39 §2.2): el agente y el texto de la conversación que se
     * continúa. Se consumen al crearla.
     */
    @Volatile
    private var nextAgent: String? = null

    @Volatile
    private var nextContext: String? = null

    init {
        scope.launch {
            connection.incoming.filterIsInstance<ToolCall>().collect { call -> scope.launch { handleToolCall(call) } }
        }
        scope.launch {
            connection.status.map { it.state }.distinctUntilChanged()
                .filter { it == ConnectionState.AUTHENTICATED }
                .collect {
                    sendCatalog()
                    loadAgents()
                }
        }
        scope.launch {
            // El agente de la sesión en curso o, mientras no hay sesión, el que tendrá la siguiente.
            settings.settings.map { Triple(it.sessionId, it.sessionAgent, it.preferredAgent) }.distinctUntilChanged()
                .collect { (session, agent, preferred) ->
                    _activeAgent.value = (if (session != null) agent else nextAgent ?: preferred) ?: AgentList.DEFAULT_AGENT
                }
        }
        scope.launch {
            connection.incoming.filterIsInstance<SessionState>()
                .filter { it.state == SessionState.READY && it.model != null }
                .collect { _activeModel.value = it.model }
        }
        scope.launch {
            connection.status.map { it.error }.distinctUntilChanged().collect { error ->
                when (error) {
                    ConnectionError.SESSION_NOT_FOUND -> recoverLostSession()
                    ConnectionError.UNSUPPORTED_PROTOCOL ->
                        _setupProblem.value = strings.get(R.string.setup_incompatible)
                    else -> Unit
                }
            }
        }
        scope.launch {
            settings.settings.map { it.toolPolicies }.distinctUntilChanged().drop(1).collect {
                if (connection.status.value.state == ConnectionState.AUTHENTICATED) sendCatalog()
            }
        }
    }

    /** Empieza a mantener la conexión (app en primer plano). */
    fun start() {
        if (runJob?.isActive == true) return
        runJob = scope.launch {
            combine(
                settings.settings.map { it.serverUrl to it.sessionId }.distinctUntilChanged(),
                credentials.changes,
            ) { (url, session), _ -> url to session }
                .collectLatest { (url, session) -> connect(url, session, credentials.forUrl(url)) }
        }
    }

    fun stop() {
        runJob?.cancel()
        runJob = null
        connection.disconnect()
    }

    override fun reconnect() {
        stop()
        start()
    }

    override fun sendMessage(text: String, attachments: List<String>) {
        val session = sessionId
        if (session == null) {
            conversation.addNotice(strings.get(R.string.notice_no_session))
            return
        }
        val id = "msg_" + UUID.randomUUID()
        val content = MessageContent(text = text, attachments = attachments.map(::AttachmentRef).ifEmpty { null })
        val sent = connection.send(UserMessage(id, session, content))
        if (text.isNotBlank()) conversation.addUserMessage(id, text, sent)
    }

    override fun newConversation() {
        scope.launch {
            connection.clearOutbox()
            conversation.clear()
            nextContext = null
            settings.setSession(null, null)
        }
    }

    /** Al abrir la app (documentacion/39 §2.2): siempre una conversación nueva; la anterior queda en el historial. */
    fun startFresh() {
        scope.launch {
            if (conversation.current.value.items.isEmpty() && settings.current().sessionId == null) return@launch
            connection.clearOutbox()
            conversation.clear()
            nextContext = null
            settings.setSession(null, null)
        }
    }

    // --- Agentes (documentacion/39 §2.1) ---

    private suspend fun loadAgents() {
        try {
            _agents.value = sessionApi.listAgents(serverConfig()).agents
        } catch (e: IOException) {
            // Sin lista no se ofrece el selector; se reintenta al reconectar.
            return
        }
        loadAgentIcons(_agents.value)
    }

    /** Iconos de los agentes: de la caché si ya está esa versión; si no, del gateway. Sin icono, la app pinta la inicial. */
    private suspend fun loadAgentIcons(agents: List<AgentInfo>) {
        val icons = mutableMapOf<String, ByteArray>()
        for (agent in agents) {
            val url = agent.iconUrl ?: continue
            val version = agent.iconVersion ?: continue
            val bytes = iconCache?.get(agent.id, version) ?: try {
                sessionApi.downloadBytes(serverConfig(), url, MAX_ICON_BYTES).also { iconCache?.put(agent.id, version, it) }
            } catch (e: IOException) {
                null // se reintenta en la próxima conexión
            }
            if (bytes != null) icons[agent.id] = bytes
        }
        iconCache?.retain(agents.filter { it.iconUrl != null }.map { it.id }.toSet())
        _agentIcons.value = icons
    }

    override fun selectAgent(id: String) {
        scope.launch {
            settings.setPreferredAgent(id.takeIf { it != AgentList.DEFAULT_AGENT })
            connection.clearOutbox()
            conversation.clear()
            nextContext = null
            nextAgent = null
            _activeAgent.value = id
            settings.setSession(null, null)
            val name = _agents.value.firstOrNull { it.id == id }?.name ?: id
            conversation.addNotice(strings.get(R.string.notice_agent_changed, name), info = true)
        }
    }

    // --- Historial (documentacion/39 §2.2) ---

    override fun resumeConversation(saved: SavedConversation) {
        scope.launch {
            connection.clearOutbox()
            conversation.clear()
            conversation.restore(saved)
            val agent = saved.agent ?: AgentList.DEFAULT_AGENT
            val name = _agents.value.firstOrNull { it.id == agent }?.name
            conversation.addNotice(
                if (name != null && _agents.value.size > 1) strings.get(R.string.notice_resumed_with, name)
                else strings.get(R.string.notice_resumed),
                info = true,
            )
            _activeAgent.value = agent
            if (saved.sessionId != null) {
                // Si el servidor ya no la tiene, el cierre 4404 la sustituye por otra con el texto (recoverLostSession).
                nextContext = null
                settings.setSession(saved.sessionId, saved.agent)
            } else {
                nextAgent = agent
                nextContext = conversation.transcript()
                settings.setSession(null, null)
            }
        }
    }

    // --- Ficheros (documentacion/39 §11) ---

    override suspend fun describeFile(uri: String): LocalFile? = files?.describe(uri)

    override suspend fun uploadFile(file: LocalFile, progress: (Long) -> Unit): UploadedFile {
        val transfer = files ?: throw IOException("Sin acceso a ficheros")
        val session = sessionId ?: throw IllegalStateException("sin sesión")
        return sessionApi.uploadFile(serverConfig(), session, file.name, file.mime, file.size, { transfer.open(file.uri) }, progress)
    }

    override suspend fun downloadFile(fileId: String, name: String, mime: String): String {
        val transfer = files ?: throw IOException("Sin acceso a ficheros")
        return sessionApi.downloadFile(serverConfig(), fileId) { input, _ -> transfer.saveToDownloads(name, mime, input) }
    }

    override val approvals: StateFlow<List<ApprovalRequest>> = agentApprovals.pending

    /** Respuesta desde el chat: por el WebSocket (con buzón si no hay conexión). */
    override fun answerApproval(id: String, choice: String) {
        agentApprovals.remove(id)
        connection.send(ApprovalResponse("apr_" + UUID.randomUUID(), id, choice))
    }

    /** Respuesta desde la notificación (app cerrada o sin WebSocket): por REST. */
    suspend fun answerApprovalRest(id: String, choice: String) {
        agentApprovals.remove(id)
        sessionApi.answerApproval(serverConfig(), id, choice)
    }

    override fun compactConversation() {
        if (sessionId == null) {
            conversation.addNotice(strings.get(R.string.notice_no_session))
            return
        }
        // Con seguimiento en el buzón: si no hay conexión, se envía al reconectar.
        connection.send(SessionCompact("cmp_" + UUID.randomUUID()))
    }

    /**
     * Cierre 4404 (doc 39 §3): el servidor no conoce la sesión. Se descarta y, al quedar sin `sessionId`,
     * `start()` crea una nueva por REST y reconecta. Si una sesión recién creada vuelve a fallar, no se
     * insiste: sería un bucle de sesiones nuevas.
     */
    private suspend fun recoverLostSession() {
        val now = System.currentTimeMillis()
        if (now - lastSessionRecoveryAt < SESSION_RECOVERY_MIN_INTERVAL_MS) {
            _setupProblem.value = strings.get(R.string.setup_session_unknown)
            return
        }
        lastSessionRecoveryAt = now
        connection.clearOutbox()
        val transcript = conversation.transcript()
        if (transcript.isBlank()) {
            conversation.clear()
            conversation.addNotice(strings.get(R.string.notice_session_lost))
        } else {
            // Documentacion/39 §2.2: la conversación sigue en pantalla y su texto pasa a una sesión nueva del mismo agente.
            nextAgent = _activeAgent.value
            nextContext = transcript
            conversation.addNotice(strings.get(R.string.notice_session_continued), info = true)
        }
        settings.setSession(null, null)
    }

    private suspend fun connect(url: String, session: String?, creds: DeviceCredentials?) {
        if (url.isBlank() || creds == null) {
            connection.disconnect()
            sessionId = null
            _setupProblem.value = strings.get(R.string.setup_configure)
            return
        }
        val config = ServerConfig(url, creds)
        if (session != null) {
            _setupProblem.value = null
            sessionId = session
            conversation.bindSession(session, settings.current().sessionAgent)
            connection.connect(config, session)
            return
        }
        connection.disconnect()
        sessionId = null
        var attempt = 0
        while (true) {
            try {
                val created = openSessionWithPreferredModel(config)
                _activeModel.value = created.model
                val agent = created.agent?.takeIf { it != AgentList.DEFAULT_AGENT }
                _activeAgent.value = created.agent ?: AgentList.DEFAULT_AGENT
                nextAgent = null
                nextContext = null
                // Al guardarse, el cambio de ajustes vuelve a llamar a connect() con la sesión.
                settings.setSession(created.id, agent)
                return
            } catch (e: ApiException) {
                _setupProblem.value = if (e.isAuthError) {
                    strings.get(R.string.setup_auth)
                } else {
                    strings.get(R.string.setup_session_failed, e.message) + (e.diagnosticId?.let { " ($it)" } ?: "")
                }
                if (e.isAuthError) return
            } catch (e: IOException) {
                _setupProblem.value = strings.get(R.string.setup_unreachable)
            } catch (e: IllegalArgumentException) {
                _setupProblem.value = strings.get(R.string.setup_bad_url)
                return
            }
            delay(backoff.delayFor(++attempt))
        }
    }

    /** Pide el modelo que eligió el usuario; si el servidor ya no lo ofrece, se olvida y se usa el predeterminado. */
    private suspend fun openSessionWithPreferredModel(config: ServerConfig): es.agentesia.core.network.CreatedSession {
        val current = settings.current()
        val preferred = current.preferredModel
        var agent = nextAgent ?: current.preferredAgent
        val context = nextContext
        return try {
            sessionApi.openSession(config, preferred, agent, context)
        } catch (e: ApiException) {
            when {
                e.code == "unknown_model" && preferred != null -> settings.setPreferredModel(null)
                e.code == "unknown_agent" && agent != null -> {
                    // El agente ya no existe en el servidor: se vuelve al principal. Si era el de una conversación
                    // que se continúa (nextAgent), se avisa y no se toca el preferido del usuario.
                    if (agent == current.preferredAgent) settings.setPreferredAgent(null)
                    if (agent == nextAgent) conversation.addNotice(strings.get(R.string.notice_agent_gone, agent))
                    agent = null
                }
                else -> throw e
            }
            sessionApi.openSession(config, settings.current().preferredModel, agent, context)
        }
    }

    private suspend fun serverConfig(): ServerConfig {
        val url = settings.current().serverUrl
        val creds = credentials.forUrl(url)
        if (url.isBlank() || creds == null) throw IOException("Configura antes el servidor")
        return ServerConfig(url, creds)
    }

    /**
     * Empareja el móvil con el QR de /admin (doc 39 §1). Guarda el servidor del QR y empieza una sesión nueva
     * (la anterior pertenece a la credencial antigua). Devuelve el error para mostrar, o `null` si fue bien.
     */
    override suspend fun pair(qrText: String): String? {
        val invite = PairingInvite.parse(qrText) ?: return strings.get(R.string.pair_invalid_qr)
        return try {
            val url = credentials.pair(invite)
            connection.clearOutbox()
            conversation.clear()
            settings.updateServer(url, settings.current().agentName)
            settings.setSession(null, null)
            null
        } catch (e: ApiException) {
            if (e.code == "invalid_pairing_code") strings.get(R.string.pair_code_expired) else e.message
        } catch (e: IOException) {
            strings.get(R.string.setup_unreachable)
        } catch (e: java.security.GeneralSecurityException) {
            strings.get(R.string.pair_key_failed)
        }
    }

    /** Olvida la clave del móvil: habrá que volver a emparejarlo (o usar un token fijo). */
    override fun unpair() {
        credentials.unpair()
        scope.launch { settings.setSession(null, null) }
    }

    override suspend fun availableModels(): ModelList = sessionApi.listModels(serverConfig())

    override suspend fun selectModel(id: String) {
        val session = sessionId
        if (session == null) {
            // Sin sesión todavía: se aplicará al crearla.
            settings.setPreferredModel(id)
            return
        }
        _activeModel.value = sessionApi.setSessionModel(serverConfig(), session, id)
        settings.setPreferredModel(id)
    }

    private suspend fun handleToolCall(call: ToolCall) {
        conversation.toolStarted(call.id, call.tool)
        val result = executor.handle(call)
        conversation.toolFinished(result)
        connection.send(result)
    }

    private suspend fun sendCatalog() {
        connection.send(ToolsCatalog(executor.catalog()))
    }

    private companion object {
        const val SESSION_RECOVERY_MIN_INTERVAL_MS = 10_000L
        const val MAX_ICON_BYTES = 512L * 1024
    }
}
