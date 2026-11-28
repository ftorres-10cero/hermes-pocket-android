package es.agentesia.tool.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import es.agentesia.core.tools.AppCatalog
import es.agentesia.core.tools.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator

/** Apps con actividad de lanzador: las mismas que puede abrir `app.open`. */
class PackageAppCatalog(context: Context) : AppCatalog {
    private val pm = context.applicationContext.packageManager

    override suspend fun launchableApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val collator = Collator.getInstance()
        pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
            .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.packageName }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }
}
