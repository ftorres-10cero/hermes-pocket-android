package es.agentesia.core.security

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import es.agentesia.core.tools.PermissionGate

class AndroidPermissionGate(context: Context) : PermissionGate {
    private val context = context.applicationContext

    override fun isGranted(anyOf: List<String>): Boolean =
        anyOf.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
}
