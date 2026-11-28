package es.agentesia.tool.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolErrorCodes
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.schema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class BatteryTool(context: Context) : DeviceTool {
    private val context = context.applicationContext

    override val descriptor = ToolDescriptor(
        name = "device.battery",
        version = "1",
        description = "Nivel de batería, si está cargando y tipo de conexión a corriente.",
        risk = RiskLevel.LOW,
        requiresConfirmation = false,
        parameters = schema(),
    )

    override fun validate(arguments: JsonObject) = if (arguments.isEmpty()) null else "No admite argumentos"

    override fun describe(arguments: JsonObject) = "Consultar el estado de la batería"

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Estado de batería no disponible")
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Estado de batería no disponible")
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = when (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            BatteryManager.BATTERY_PLUGGED_AC -> "ac"
            BatteryManager.BATTERY_PLUGGED_USB -> "usb"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
            0 -> "none"
            else -> "other"
        }
        return ToolOutcome.Success(
            buildJsonObject {
                put("level", level * 100 / scale)
                put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
                put("plugged", plugged)
            },
        )
    }
}
