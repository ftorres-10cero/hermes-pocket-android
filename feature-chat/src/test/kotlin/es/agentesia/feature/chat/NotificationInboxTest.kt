package es.agentesia.feature.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationInboxTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `stores newest first, marks read, deletes and survives a restart`() = runTest {
        val file = tmp.root.resolve("avisos.json")
        val io = StandardTestDispatcher(testScheduler)
        var now = 1_000L
        val inbox = NotificationInbox(file, this, io, clock = { now++ })
        advanceUntilIdle()
        val first = inbox.add(InboxItem.NOTIFY, "Copias", "La copia terminó")
        val second = inbox.add(InboxItem.REPLY, null, "Hay dos ficheros")
        advanceUntilIdle()
        assertEquals(listOf(second, first), inbox.items.value.map { it.id })
        assertTrue(inbox.items.value.none { it.read })

        inbox.markAllRead()
        inbox.delete(second)
        advanceUntilIdle()

        val reopened = NotificationInbox(file, this, io)
        advanceUntilIdle()
        assertEquals(listOf(first), reopened.items.value.map { it.id })
        assertTrue(reopened.items.value.single().read)
        assertEquals("Copias", reopened.get(first)?.title)

        reopened.clear()
        advanceUntilIdle()
        assertFalse(NotificationInbox(file, this, io).also { advanceUntilIdle() }.items.value.isNotEmpty())
    }

    @Test
    fun `keeps only the most recent items`() = runTest {
        val inbox = NotificationInbox(tmp.root.resolve("a.json"), this, StandardTestDispatcher(testScheduler), max = 2)
        advanceUntilIdle()
        repeat(3) { inbox.add(InboxItem.NOTIFY, null, "aviso $it") }
        assertEquals(listOf("aviso 2", "aviso 1"), inbox.items.value.map { it.text })
    }
}
