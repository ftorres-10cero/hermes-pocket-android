package es.agentesia.core.model

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProtocolCodecTest {

    @Test
    fun `encodes user message with type discriminator and snake_case`() {
        val text = ProtocolCodec.encode(
            UserMessage("msg_001", "session_001", MessageContent(text = "¿Dónde estoy?")),
        )
        val obj = ProtocolCodec.json.parseToJsonElement(text).jsonObject
        assertEquals("message.user", obj["type"]!!.jsonPrimitive.content)
        assertEquals("session_001", obj["session_id"]!!.jsonPrimitive.content)
        assertEquals("text", obj["content"]!!.jsonObject["format"]!!.jsonPrimitive.content)
    }

    @Test
    fun `decodes tool call from documented example`() {
        val msg = ProtocolCodec.decode(
            """{"type":"tool.call","id":"tool_001","tool":"device.location","version":"1","arguments":{"accuracy":"balanced"}}""",
        )
        val call = msg as ToolCall
        assertEquals("device.location", call.tool)
        assertEquals(JsonPrimitive("balanced"), call.arguments["accuracy"])
    }

    @Test
    fun `decodes agent message and ignores unknown fields`() {
        val msg = ProtocolCodec.decode(
            """{"type":"message.agent","id":"a1","content":{"format":"text","text":"Ho"},"partial":true,"extra":1}""",
        ) as AgentMessage
        assertEquals(true, msg.partial)
        assertEquals("Ho", msg.content.text)
    }

    @Test
    fun `unknown type and malformed json decode to null`() {
        assertNull(ProtocolCodec.decode("""{"type":"future.event","id":"x"}"""))
        assertNull(ProtocolCodec.decode("not json"))
    }

    @Test
    fun `tool result omits null fields`() {
        val text = ProtocolCodec.encode(
            ToolResult("tool_001", success = true, result = buildJsonObject { put("level", 80) }),
        )
        val obj = ProtocolCodec.json.parseToJsonElement(text).jsonObject
        assertEquals(false, obj.containsKey("error"))
        assertEquals(80, obj["result"]!!.jsonObject["level"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `decodes trace and context from documented examples (39 §8)`() {
        val trace = ProtocolCodec.decode(
            """{"type":"agent.trace","id":"tr_a1b2c3d4_2","session_id":"session_001","message_id":"a_001",""" +
                """"kind":"tool","title":"terminal","text":"{\"command\": \"ls\"}","state":"running","append":false}""",
        ) as AgentTrace
        assertEquals("a_001", trace.messageId)
        assertEquals(AgentTrace.TOOL, trace.kind)
        assertEquals("{\"command\": \"ls\"}", trace.text)
        val context = ProtocolCodec.decode(
            """{"type":"session.context","session_id":"session_001","tokens":18500,"threshold":50000,""" +
                """"compacted":false,"turn":{"api_calls":3,"output_tokens":420,"cost_usd":0.004,"duration_s":12.3,"tool_calls":2}}""",
        ) as SessionContext
        assertEquals(18500, context.tokens)
        assertEquals(3, context.turn?.apiCalls)
        val nulls = ProtocolCodec.decode("""{"type":"session.context","tokens":null,"threshold":50000,"compacted":true}""") as SessionContext
        assertNull(nulls.tokens)
    }

    @Test
    fun `encodes session compact`() {
        val obj = ProtocolCodec.json.parseToJsonElement(ProtocolCodec.encode(SessionCompact("cmp_1"))).jsonObject
        assertEquals("session.compact", obj["type"]!!.jsonPrimitive.content)
        assertEquals("cmp_1", obj["id"]!!.jsonPrimitive.content)
    }
}
