package es.agentesia.feature.chat

import es.agentesia.core.model.AgentMessage
import es.agentesia.core.model.AgentTrace
import es.agentesia.core.model.FileShared
import es.agentesia.core.model.SharedFile
import es.agentesia.core.model.MessageContent
import es.agentesia.core.model.ProtocolError
import es.agentesia.core.model.ProtocolMessage
import es.agentesia.core.model.SessionContext
import es.agentesia.core.model.SessionState
import es.agentesia.core.model.ToolError
import es.agentesia.core.model.ToolResult
import es.agentesia.core.network.ConnectionState
import es.agentesia.core.network.ConnectionStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationRepositoryTest {
    private val incoming = MutableSharedFlow<ProtocolMessage>()
    private val status = MutableStateFlow(ConnectionStatus())

    private fun TestScope.repo() =
        ConversationRepository(backgroundScope, incoming, status)

    private fun agent(id: String, text: String, partial: Boolean) =
        AgentMessage(id, content = MessageContent(text = text), partial = partial)

    @Test
    fun `streams partial agent text and finalizes with full text`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        val replies = mutableListOf<String>()
        backgroundScope.launch { repo.finalReplies.collect { replies += it } }
        incoming.emit(SessionState(SessionState.BUSY))
        assertTrue(repo.agentBusy.value)
        incoming.emit(agent("a1", "Estás ", partial = true))
        incoming.emit(agent("a1", "en Madrid", partial = true))
        assertEquals(ChatItem.Agent("a1", "Estás en Madrid", streaming = true), repo.items.value.single())
        incoming.emit(agent("a1", "Estás en Madrid.", partial = false))
        assertEquals(ChatItem.Agent("a1", "Estás en Madrid.", streaming = false), repo.items.value.single())
        assertFalse(repo.agentBusy.value)
        assertEquals(listOf("Estás en Madrid."), replies)
    }

    @Test
    fun `queued user messages are marked sent once authenticated`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        repo.addUserMessage("m1", "hola", sent = false)
        assertTrue((repo.items.value.single() as ChatItem.User).queued)
        status.value = ConnectionStatus(ConnectionState.AUTHENTICATED)
        assertFalse((repo.items.value.single() as ChatItem.User).queued)
    }

    @Test
    fun `tool activity is tracked by call id and deduplicated`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        repo.toolStarted("t1", "device.location")
        repo.toolStarted("t1", "device.location")
        repo.toolFinished(ToolResult("t1", success = false, error = ToolError("user_rejected", "Cancelado")))
        val item = repo.items.value.single() as ChatItem.ToolActivity
        assertEquals(ChatItem.ToolActivity.Status.Failed("Cancelado"), item.status)
    }

    @Test
    fun `server errors become notices`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        incoming.emit(ProtocolError("agent_unavailable", "Agente no disponible", diagnosticId = "d-1"))
        val notice = repo.items.value.single() as ChatItem.Notice
        assertEquals("Agente no disponible (agent_unavailable, d-1)", notice.text)
    }

    @Test
    fun `agent is busy from the moment a message is sent until the final reply`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        repo.addUserMessage("m1", "hola", sent = true)
        assertTrue(repo.agentBusy.value)
        incoming.emit(agent("a1", "Hola", partial = false))
        assertFalse(repo.agentBusy.value)
    }

    @Test
    fun `queued messages only mark the agent busy once they are sent`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        repo.addUserMessage("m1", "hola", sent = false)
        assertFalse(repo.agentBusy.value)
        status.value = ConnectionStatus(ConnectionState.AUTHENTICATED)
        assertTrue(repo.agentBusy.value)
    }

    @Test
    fun `server error ends the busy state`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        repo.addUserMessage("m1", "hola", sent = true)
        incoming.emit(ProtocolError("agent_unavailable", "Agente no disponible"))
        assertFalse(repo.agentBusy.value)
    }

    @Test
    fun `clear starts a new conversation with its own id`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        repo.addUserMessage("m1", "hola", sent = true)
        val first = repo.current.value
        assertEquals(repo.items.value, first.items)
        repo.clear()
        assertTrue(repo.items.value.isEmpty())
        assertTrue(repo.current.value.items.isEmpty())
        assertTrue(repo.current.value.id != first.id)
    }

    @Test
    fun `trace steps merge by id into one group per reply`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        incoming.emit(AgentTrace("t1", messageId = "a1", kind = AgentTrace.THINKING, text = "Miro "))
        incoming.emit(AgentTrace("t1", messageId = "a1", kind = AgentTrace.THINKING, text = "la carpeta", append = true))
        incoming.emit(AgentTrace("t2", messageId = "a1", kind = AgentTrace.TOOL, title = "terminal", text = "{}", state = "running"))
        incoming.emit(agent("a1", "Hay dos", partial = false))
        incoming.emit(AgentTrace("t2", messageId = "a1", kind = AgentTrace.TOOL, state = "done", result = "a\nb", resultChars = 3))
        val items = repo.items.value
        assertEquals(2, items.size)
        val trace = items[0] as ChatItem.Trace
        assertEquals("trace:a1", trace.id)
        assertEquals(
            listOf(
                TraceStep("t1", AgentTrace.THINKING, text = "Miro la carpeta"),
                TraceStep("t2", AgentTrace.TOOL, "terminal", "{}", TraceStep.DONE, "a\nb", 3),
            ),
            trace.steps,
        )
        assertFalse(trace.running)
        assertTrue(items[1] is ChatItem.Agent)
    }

    @Test
    fun `context is kept and reset on clear`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        incoming.emit(SessionContext(tokens = 18000, threshold = 50000))
        assertEquals(18000, repo.context.value?.tokens)
        repo.clear()
        assertEquals(null, repo.context.value)
    }

    @Test
    fun `shared files appear once and the transcript includes them`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        repo.addUserMessage("u1", "hazme la tabla", sent = true)
        incoming.emit(agent("a1", "Aquí la tienes", partial = false))
        val shared = FileShared("f_1", file = SharedFile("f_1", "tabla.csv", "text/csv", 8), title = "Resultados")
        incoming.emit(shared)
        incoming.emit(shared) // repetido al reconectar: no se duplica
        val file = repo.items.value.filterIsInstance<ChatItem.File>().single()
        assertEquals(ChatItem.File("file:f_1", "tabla.csv", "text/csv", 8, outgoing = false, fileId = "f_1", title = "Resultados"), file)
        repo.updateFile(file.id) { it.copy(state = ChatItem.File.State.Saved("content://x")) }
        assertEquals(ChatItem.File.State.Saved("content://x"), (repo.items.value.last() as ChatItem.File).state)
        assertEquals(
            "Usuario: hazme la tabla\n\nAgente: Aquí la tienes\n\nAgente compartió: tabla.csv",
            repo.transcript(),
        )
        assertEquals(30, repo.transcript(maxChars = 30).length)
    }

    @Test
    fun `binding the session keeps messages and is saved with the conversation`() = runTest(UnconfinedTestDispatcher()) {
        val repo = repo()
        repo.addUserMessage("u1", "hola", sent = true)
        repo.bindSession("s1", "vigia")
        assertEquals("s1", repo.current.value.sessionId)
        assertEquals("vigia", repo.current.value.agent)
        assertEquals(1, repo.current.value.items.size)
    }
}
