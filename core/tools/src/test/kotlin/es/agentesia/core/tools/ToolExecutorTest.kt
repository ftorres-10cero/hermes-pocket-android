package es.agentesia.core.tools

import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolCall
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolErrorCodes
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolExecutorTest {

    private class FakeTool(
        name: String = "device.battery",
        confirm: Boolean = false,
        override val permissionsAnyOf: List<String> = emptyList(),
        private val target: String? = null,
        private val body: suspend () -> ToolOutcome = { ToolOutcome.Success(buildJsonObject { put("level", 80) }) },
    ) : DeviceTool {
        var executions = 0
        override val descriptor = ToolDescriptor(name, "1", "test", RiskLevel.LOW, confirm, JsonObject(emptyMap()))
        override fun targetPackage(arguments: JsonObject) = target
        override fun validate(arguments: JsonObject) = if (arguments.containsKey("bad")) "bad" else null
        override suspend fun execute(arguments: JsonObject): ToolOutcome {
            executions++
            return body()
        }
    }

    private class Policies(var policy: ToolPolicy? = null) : ToolPolicyProvider {
        override suspend fun policyFor(descriptor: ToolDescriptor) = policy ?: ToolPolicy.default(descriptor)
    }

    private class Permissions(var granted: Boolean) : PermissionGate {
        override fun isGranted(anyOf: List<String>) = granted
    }

    private val broker = InteractionBroker(timeoutMillis = 1_000)
    private val audit = AuditLog()

    private class Apps(private val policies: Map<String, ToolPolicy> = emptyMap()) : AppPolicyProvider {
        override suspend fun appPolicyFor(packageName: String) = AppDefaults.resolve(policies, packageName)
    }

    private fun executor(
        tool: FakeTool,
        policies: Policies = Policies(),
        permissions: Permissions = Permissions(true),
        apps: AppPolicyProvider = AllowAllApps,
    ) = ToolExecutor(ToolRegistry(listOf(tool)), policies, permissions, broker, audit, apps, clock = { 0L })

    private fun call(id: String = "t1", tool: String = "device.battery", args: JsonObject = JsonObject(emptyMap()), version: String = "1") =
        ToolCall(id, tool, version, args)

    @Test
    fun `executes allowed tool and audits without data`() = runTest {
        val tool = FakeTool()
        val result = executor(tool).handle(call())
        assertTrue(result.success)
        assertEquals(AuditEntry.Decision.AUTO, audit.entries.value.single().decision)
    }

    @Test
    fun `rejects unknown tool, bad version, disabled and invalid arguments`() = runTest {
        val tool = FakeTool()
        val policies = Policies()
        val exec = executor(tool, policies)
        assertEquals(ToolErrorCodes.UNKNOWN_TOOL, exec.handle(call("a", tool = "x")).error!!.code)
        assertEquals(ToolErrorCodes.UNSUPPORTED_VERSION, exec.handle(call("b", version = "2")).error!!.code)
        assertEquals(ToolErrorCodes.INVALID_ARGUMENTS, exec.handle(call("c", args = buildJsonObject { put("bad", 1) })).error!!.code)
        policies.policy = ToolPolicy.DISABLED
        assertEquals(ToolErrorCodes.TOOL_DISABLED, exec.handle(call("d")).error!!.code)
        assertEquals(0, tool.executions)
    }

    @Test
    fun `repeated call id returns cached result without executing again`() = runTest {
        val tool = FakeTool()
        val exec = executor(tool)
        val first = exec.handle(call("same"))
        val second = exec.handle(call("same"))
        assertEquals(first, second)
        assertEquals(1, tool.executions)
    }

    @Test
    fun `confirmation accepted executes, rejected does not`() = runTest {
        val tool = FakeTool(confirm = true)
        val exec = executor(tool)

        val accepted = async { exec.handle(call("ok")) }
        runCurrent()
        broker.resolve(broker.pending.value.single().id, accepted = true)
        assertTrue(accepted.await().success)

        val rejected = async { exec.handle(call("no")) }
        runCurrent()
        broker.resolve(broker.pending.value.single().id, accepted = false)
        assertEquals(ToolErrorCodes.USER_REJECTED, rejected.await().error!!.code)
        assertEquals(1, tool.executions)
        assertTrue(broker.pending.value.isEmpty())
    }

    @Test
    fun `unanswered confirmation times out as user_unavailable`() = runTest {
        val tool = FakeTool(confirm = true)
        val result = executor(tool).handle(call())
        assertEquals(ToolErrorCodes.USER_UNAVAILABLE, result.error!!.code)
        assertEquals(0, tool.executions)
    }

    @Test
    fun `missing permission is requested and denial is reported`() = runTest {
        val tool = FakeTool(permissionsAnyOf = listOf("android.permission.ACCESS_FINE_LOCATION"))
        val permissions = Permissions(granted = false)
        val exec = executor(tool, permissions = permissions)

        val denied = async { exec.handle(call("p1")) }
        runCurrent()
        val pending = broker.pending.value.single()
        assertTrue(pending is PendingInteraction.Permission)
        broker.resolve(pending.id, accepted = false)
        assertEquals(ToolErrorCodes.PERMISSION_DENIED, denied.await().error!!.code)

        val granted = async { exec.handle(call("p2")) }
        runCurrent()
        permissions.granted = true
        broker.resolve(broker.pending.value.single().id, accepted = true)
        assertTrue(granted.await().success)
    }

    @Test
    fun `slow tool times out and exceptions become failed`() = runTest {
        val slow = FakeTool(body = { delay(60_000); error("unreachable") })
        assertEquals(ToolErrorCodes.TIMEOUT, executor(slow).handle(call("s")).error!!.code)

        val broken = FakeTool(body = { throw IllegalStateException("boom") })
        val result = executor(broken).handle(call("b"))
        assertFalse(result.success)
        assertEquals(ToolErrorCodes.FAILED, result.error!!.code)
    }

    @Test
    fun `catalog hides disabled tools`() = runTest {
        val policies = Policies(ToolPolicy.DISABLED)
        assertTrue(executor(FakeTool(), policies).catalog().isEmpty())
        policies.policy = ToolPolicy.ASK
        assertEquals(1, executor(FakeTool(), policies).catalog().size)
    }

    @Test
    fun `blocked app is refused without executing and audited with its package`() = runTest {
        val tool = FakeTool(target = "com.spotify.music")
        val apps = Apps(mapOf("com.spotify.music" to ToolPolicy.DISABLED))
        val result = executor(tool, apps = apps).handle(call())
        assertEquals(ToolErrorCodes.PERMISSION_DENIED, result.error!!.code)
        assertEquals(0, tool.executions)
        val entry = audit.entries.value.single()
        assertEquals(AuditEntry.Decision.BLOCKED, entry.decision)
        assertEquals("com.spotify.music", entry.target)
        assertTrue(broker.pending.value.isEmpty())
    }

    @Test
    fun `app in ask mode confirms even if the tool is allowed, and only once if both ask`() = runTest {
        // Herramienta permitida + app en «Preguntar»: una confirmación.
        val tool = FakeTool(target = "com.example.app")
        val exec = executor(tool, Policies(ToolPolicy.ALLOW), apps = Apps())
        val first = async { exec.handle(call("a1")) }
        runCurrent()
        broker.resolve(broker.pending.value.single().id, accepted = true)
        assertTrue(first.await().success)

        // Herramienta en «Preguntar» + app en «Preguntar»: sigue siendo una sola pregunta.
        val second = async { executor(FakeTool(confirm = true, target = "com.example.app"), apps = Apps()).handle(call("a2")) }
        runCurrent()
        assertEquals(1, broker.pending.value.size)
        broker.resolve(broker.pending.value.single().id, accepted = false)
        assertEquals(ToolErrorCodes.USER_REJECTED, second.await().error!!.code)
    }

    @Test
    fun `allowed app runs without asking`() = runTest {
        val tool = FakeTool(target = "com.example.app")
        val apps = Apps(mapOf("com.example.app" to ToolPolicy.ALLOW))
        val result = executor(tool, Policies(ToolPolicy.ALLOW), apps = apps).handle(call())
        assertTrue(result.success)
        assertEquals(AuditEntry.Decision.AUTO, audit.entries.value.single().decision)
        assertEquals("com.example.app", audit.entries.value.single().target)
    }

    @Test
    fun `app defaults block sensitive apps and ask for the rest, user choice wins`() {
        assertEquals(ToolPolicy.DISABLED, AppDefaults.defaultFor("com.android.settings"))
        assertEquals(ToolPolicy.DISABLED, AppDefaults.defaultFor("es.agentesia.cliente.debug"))
        assertEquals(ToolPolicy.ASK, AppDefaults.defaultFor("com.spotify.music"))
        assertEquals(ToolPolicy.ALLOW, AppDefaults.resolve(mapOf("com.android.settings" to ToolPolicy.ALLOW), "com.android.settings"))
    }

    private class Editor : PolicyEditor {
        val tools = mutableListOf<String>()
        val apps = mutableListOf<String>()
        override suspend fun allowToolAlways(tool: String) { tools += tool }
        override suspend fun allowAppAlways(packageName: String) { apps += packageName }
    }

    @Test
    fun `allow always saves tool and app policies`() = runTest {
        val tool = FakeTool(name = "maps.open", confirm = true, target = "com.google.android.apps.maps")
        val editor = Editor()
        val exec = ToolExecutor(ToolRegistry(listOf(tool)), Policies(), Permissions(true), broker, audit, Apps(), policyEditor = editor, clock = { 0L })
        val result = async { exec.handle(call("m1", tool = "maps.open")) }
        runCurrent()
        val pending = broker.pending.value.single() as PendingInteraction.Confirmation
        assertTrue(pending.canAllowAlways)
        broker.answer(pending.id, ConfirmAnswer.ALLOW_ALWAYS)
        assertTrue(result.await().success)
        assertEquals(listOf("maps.open"), editor.tools)
        assertEquals(listOf("com.google.android.apps.maps"), editor.apps)
    }

    @Test
    fun `allow always is not offered without editor`() = runTest {
        val exec = executor(FakeTool(confirm = true))
        val result = async { exec.handle(call("x1")) }
        runCurrent()
        val pending = broker.pending.value.single() as PendingInteraction.Confirmation
        assertFalse(pending.canAllowAlways)
        broker.resolve(pending.id, accepted = true)
        assertTrue(result.await().success)
    }
}
