package es.agentesia.tool.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.schema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Conectividad básica. No expone SSID, IP ni operador. */
class NetworkTool(context: Context) : DeviceTool {
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    override val descriptor = ToolDescriptor(
        name = "device.network",
        version = "1",
        description = "Tipo de conectividad actual (wifi, datos móviles…), si es de pago por uso y si tiene acceso a Internet.",
        risk = RiskLevel.LOW,
        requiresConfirmation = false,
        parameters = schema(),
    )

    override fun validate(arguments: JsonObject) = if (arguments.isEmpty()) null else "No admite argumentos"

    override fun describe(arguments: JsonObject) = "Consultar la conectividad"

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        val transport = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "other"
        }
        return ToolOutcome.Success(
            buildJsonObject {
                put("connected", caps != null)
                put("transport", transport)
                put("vpn", caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true)
                put("metered", caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
                put("internet", caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
            },
        )
    }
}
