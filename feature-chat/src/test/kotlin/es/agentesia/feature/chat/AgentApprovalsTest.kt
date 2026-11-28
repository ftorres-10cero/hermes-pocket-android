package es.agentesia.feature.chat

import es.agentesia.core.model.ApprovalRequest
import es.agentesia.core.model.ApprovalResolved
import es.agentesia.core.model.ApprovalResponse
import es.agentesia.core.model.ProtocolCodec
import es.agentesia.core.model.ProtocolMessage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentApprovalsTest {
    @Test
    fun `decodes approval messages and encodes the response`() {
        val request = ProtocolCodec.decode(
            """{"type":"approval.request","id":"apr_1","session_id":"s","command":"rm -rf x","description":"borrado",
               "choices":["once","session","always","deny"],"expires_at":100}""",
        ) as ApprovalRequest
        assertEquals(listOf("once", "session", "always", "deny"), request.choices)
        assertEquals("rm -rf x", request.command)
        val resolved = ProtocolCodec.decode("""{"type":"approval.resolved","id":"apr_1","status":"expired"}""") as ApprovalResolved
        assertEquals("expired", resolved.status)
        val out = ProtocolCodec.encode(ApprovalResponse("m1", "apr_1", "once"))
        assertTrue(out.contains("\"type\":\"approval.response\"") && out.contains("\"approval_id\":\"apr_1\""))
    }

    @Test
    fun `adds on request, removes on resolve, answer or expiry`() = runTest {
        val incoming = MutableSharedFlow<ProtocolMessage>()
        val now = { testScheduler.currentTime }
        val approvals = AgentApprovals(backgroundScope, incoming, clock = now)
        runCurrent()
        incoming.emit(ApprovalRequest("a", command = "ls"))
        incoming.emit(ApprovalRequest("b", command = "rm", expiresAt = 10))
        runCurrent()
        assertEquals(listOf("a", "b"), approvals.pending.value.map { it.id })
        incoming.emit(ApprovalResolved("a", status = "approved"))
        runCurrent()
        assertEquals(listOf("b"), approvals.pending.value.map { it.id })
        advanceTimeBy(12_001) // expires_at (10 s) + 2 s de margen
        runCurrent()
        assertTrue(approvals.pending.value.isEmpty())
        incoming.emit(ApprovalRequest("c"))
        runCurrent()
        approvals.remove("c")
        assertTrue(approvals.pending.value.isEmpty())
    }
}
