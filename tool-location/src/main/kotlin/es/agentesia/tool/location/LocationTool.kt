package es.agentesia.tool.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import es.agentesia.core.model.RiskLevel
import es.agentesia.core.model.ToolDescriptor
import es.agentesia.core.model.ToolErrorCodes
import es.agentesia.core.tools.DeviceTool
import es.agentesia.core.tools.ToolOutcome
import es.agentesia.core.tools.schema
import es.agentesia.core.tools.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

/**
 * `device.location` (doc 32). La precisión final es la menor entre la pedida por el agente,
 * la permitida por el usuario en ajustes ([allowPrecise]) y el permiso Android concedido.
 */
class LocationTool(
    context: Context,
    private val allowPrecise: suspend () -> Boolean,
) : DeviceTool {
    private val context = context.applicationContext
    private val client = LocationServices.getFusedLocationProviderClient(this.context)

    override val descriptor = ToolDescriptor(
        name = "device.location",
        version = "1",
        description = "Ubicación actual del dispositivo: latitud, longitud, precisión en metros y momento de la lectura.",
        risk = RiskLevel.MEDIUM,
        requiresConfirmation = true,
        parameters = schema {
            string("accuracy", "Precisión deseada; más precisión consume más batería.", enum = ACCURACIES)
        },
    )

    override val permissionsAnyOf = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    override fun validate(arguments: JsonObject): String? {
        val unknown = arguments.keys - setOf("accuracy")
        if (unknown.isNotEmpty()) return "Argumentos no admitidos: $unknown"
        val accuracy = arguments["accuracy"] ?: return null
        return if (arguments.string("accuracy") in ACCURACIES) null else "accuracy debe ser uno de $ACCURACIES (recibido $accuracy)"
    }

    override fun describe(arguments: JsonObject) = "Compartir tu ubicación"

    @SuppressLint("MissingPermission") // El ejecutor comprueba el permiso; aquí se captura SecurityException.
    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val manager = context.getSystemService(LocationManager::class.java)
        if (!LocationManagerCompat.isLocationEnabled(manager)) {
            return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "La ubicación del dispositivo está desactivada")
        }
        val fineGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val precise = fineGranted && allowPrecise() && arguments.string("accuracy") != "low"
        val priority = when (arguments.string("accuracy")) {
            "high" -> if (precise) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
            "low" -> Priority.PRIORITY_LOW_POWER
            else -> Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }
        val request = CurrentLocationRequest.Builder()
            .setPriority(priority)
            .setGranularity(if (precise) Granularity.GRANULARITY_FINE else Granularity.GRANULARITY_COARSE)
            .setMaxUpdateAgeMillis(MAX_AGE_MILLIS)
            .setDurationMillis(DURATION_MILLIS)
            .build()
        val token = CancellationTokenSource()
        val location = try {
            client.getCurrentLocation(request, token.token).await()
        } catch (e: SecurityException) {
            return ToolOutcome.Failure(ToolErrorCodes.PERMISSION_DENIED, "Permiso de ubicación denegado")
        } catch (e: CancellationException) {
            token.cancel()
            throw e
        } catch (e: Exception) {
            return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "Servicio de ubicación no disponible")
        } ?: return ToolOutcome.Failure(ToolErrorCodes.UNAVAILABLE, "No se pudo obtener la ubicación")
        return ToolOutcome.Success(location.toJson(precise))
    }

    private fun Location.toJson(precise: Boolean) = buildJsonObject {
        put("latitude", latitude)
        put("longitude", longitude)
        put("accuracy_m", accuracy.toDouble())
        put("timestamp", Instant.ofEpochMilli(time).toString())
        put("precision", if (precise) "precise" else "approximate")
    }

    private companion object {
        val ACCURACIES = listOf("high", "balanced", "low")
        const val MAX_AGE_MILLIS = 60_000L
        const val DURATION_MILLIS = 20_000L
    }
}
