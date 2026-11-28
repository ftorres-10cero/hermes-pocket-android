package es.agentesia.feature.chat

import es.agentesia.core.model.AgentMessage
import es.agentesia.core.model.MessageContent
import es.agentesia.core.model.ProtocolMessage
import es.agentesia.core.network.ConnectionStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationHistoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val incoming = MutableSharedFlow<ProtocolMessage>()
    private val status = MutableStateFlow(ConnectionStatus())
    private var now = 1_000L

    private fun TestScope.setup(max: Int = 200, restore: Boolean = false): Pair<ConversationRepository, ConversationHistory> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repo = ConversationRepository(backgroundScope, incoming, status) { now }
        val history = ConversationHistory(
            folder.root, backgroundScope, repo, io = dispatcher, clock = { now }, maxConversations = max,
            restoreCurrent = { restore },
        )
        return repo to history
    }

    /** Deja correr el guardado diferido (las tareas de `backgroundScope` no cuentan para `advanceUntilIdle`). */
    private fun TestScope.settle() {
        advanceTimeBy(5_000)
        runCurrent()
    }

    private suspend fun reply(id: String, text: String) =
        incoming.emit(AgentMessage(id, content = MessageContent(text = text), partial = false))

    @Test
    fun `saves user and agent messages and titles by the first question`() = runTest {
        val (repo, history) = setup()
        settle()
        repo.addUserMessage("m1", "¿Qué tiempo hace en Madrid?", sent = true)
        settle()
        reply("a1", "Soleado")
        repo.addNotice("aviso", info = true)
        settle()

        val summary = history.summaries.value.single()
        assertEquals("¿Qué tiempo hace en Madrid?", summary.title)
        assertEquals(2, summary.messageCount)
        val saved = history.load(summary.id)!!
        assertEquals(
            listOf(SavedMessage(SavedMessage.Role.USER, "¿Qué tiempo hace en Madrid?"), SavedMessage(SavedMessage.Role.AGENT, "Soleado")),
            saved.messages,
        )
    }

    @Test
    fun `conversation without user messages is not saved`() = runTest {
        val (repo, history) = setup()
        repo.addNotice("Modelo cambiado", info = true)
        settle()
        assertTrue(history.summaries.value.isEmpty())
        assertTrue(folder.root.listFiles().orEmpty().none { it.extension == "json" })
    }

    @Test
    fun `starting a new conversation saves the previous one right away`() = runTest {
        val (repo, history) = setup()
        settle()
        repo.addUserMessage("m1", "primera", sent = true)
        repo.clear()
        repo.addUserMessage("m2", "segunda", sent = true)
        now = 2_000L
        settle()
        assertEquals(listOf("segunda", "primera"), history.summaries.value.map { it.title })
    }

    @Test
    fun `history survives a restart`() = runTest {
        val (repo, _) = setup()
        settle()
        repo.addUserMessage("m1", "hola", sent = true)
        settle()
        val (_, reopened) = setup()
        settle()
        assertEquals(listOf("hola"), reopened.summaries.value.map { it.title })
    }

    @Test
    fun `delete and delete all keep the current conversation`() = runTest {
        val (repo, history) = setup()
        settle()
        repo.addUserMessage("m1", "vieja", sent = true)
        repo.clear()
        repo.addUserMessage("m2", "otra", sent = true)
        repo.clear()
        repo.addUserMessage("m3", "actual", sent = true)
        settle()
        val old = history.summaries.value.first { it.title == "vieja" }.id
        history.delete(old)
        assertNull(history.load(old))
        history.deleteAll(keepId = repo.current.value.id)
        assertEquals(listOf("actual"), history.summaries.value.map { it.title })
        assertEquals(1, folder.root.listFiles().orEmpty().size)
    }

    @Test
    fun `keeps only the most recent conversations`() = runTest {
        val (repo, history) = setup(max = 2)
        settle()
        listOf("uno", "dos", "tres").forEach {
            repo.addUserMessage(it, it, sent = true)
            settle()
            // lastModified tiene resolución de segundos en algunos sistemas de ficheros.
            folder.root.listFiles()?.forEach { f -> if (f.nameWithoutExtension == repo.current.value.id) f.setLastModified(now) }
            now += 10_000
            repo.clear()
        }
        settle()
        assertEquals(listOf("tres", "dos"), history.summaries.value.map { it.title })
        assertEquals(2, folder.root.listFiles().orEmpty().count { it.extension == "json" })
    }

    @Test
    fun `reopening the app shows the conversation in progress`() = runTest {
        val (repo, _) = setup()
        settle()
        repo.addUserMessage("m1", "¿Qué tal?", sent = true)
        reply("a1", "Bien")
        settle()
        val (reopened, history) = setup(restore = true)
        settle()
        assertEquals(
            listOf("¿Qué tal?", "Bien"),
            reopened.items.value.map { (it as? ChatItem.User)?.text ?: (it as ChatItem.Agent).text },
        )
        // Sigue siendo la misma conversación: lo nuevo se guarda en ella, no en otra.
        assertEquals(repo.current.value.id, reopened.current.value.id)
        reopened.addUserMessage("m2", "¿Y mañana?", sent = true)
        settle()
        assertEquals(listOf(3), history.summaries.value.map { it.messageCount })
    }

    @Test
    fun `no restore without a session in progress or after starting a new conversation`() = runTest {
        val (repo, _) = setup()
        settle()
        repo.addUserMessage("m1", "vieja", sent = true)
        settle()
        val (conSesion, _) = setup(restore = true)
        settle()
        assertEquals(1, conSesion.items.value.size)
        conSesion.clear() // «Nueva conversación»
        settle()
        val (tras, _) = setup(restore = true)
        settle()
        assertTrue(tras.items.value.isEmpty())

        tras.addUserMessage("m2", "otra", sent = true)
        settle()
        val (sinSesion, _) = setup(restore = false) // sin sesión del servidor: chat vacío
        settle()
        assertTrue(sinSesion.items.value.isEmpty())
    }

    @Test
    fun `saves session, agent and files so the conversation can be resumed`() = runTest {
        val (repo, history) = setup()
        settle()
        repo.addUserMessage("m1", "revisa este pdf", sent = true)
        repo.addFile(ChatItem.File("file:f_1", "a.pdf", "application/pdf", 10, outgoing = true, fileId = "f_1"))
        repo.bindSession("s1", "vigia")
        settle()
        val saved = history.load(history.summaries.value.single().id)!!
        assertEquals("s1", saved.sessionId)
        assertEquals("vigia", saved.agent)
        assertEquals(SavedFile("f_1", "a.pdf", "application/pdf", 10), saved.messages.last().file)
        assertEquals("revisa este pdf", history.summaries.value.single().title)
        assertEquals("vigia", history.summaries.value.single().agent)

        repo.clear()
        repo.restore(saved)
        assertEquals("s1", repo.current.value.sessionId)
        val file = repo.items.value.last() as ChatItem.File
        assertEquals("f_1", file.fileId)
        assertEquals(true, file.outgoing)
    }

    @Test
    fun `saves again when only the agent changes`() = runTest {
        val (repo, history) = setup()
        settle()
        repo.addUserMessage("m1", "hola", sent = true)
        repo.bindSession("s1", null)
        settle()
        repo.bindSession("s1", "tienda")
        settle()
        assertEquals("tienda", history.summaries.value.single().agent)
    }
}
