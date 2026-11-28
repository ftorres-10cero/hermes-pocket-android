package es.agentesia.feature.settings

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import es.agentesia.core.common.AppLanguage

/** Idioma de la interfaz: el del sistema, español, francés o inglés. */
@Composable
internal fun LanguageCard() {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(AppLanguage.current(context)) }
    SettingsCard {
        Text(stringResource(R.string.language), style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup().padding(top = 4.dp)) {
            AppLanguage.entries.forEach { language ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = language == selected,
                            role = Role.RadioButton,
                            onClick = {
                                if (language == selected) return@selectable
                                selected = language
                                AppLanguage.set(context, language)
                                // Android 13+ recrea la pantalla por su cuenta; antes hay que hacerlo aquí.
                                if (Build.VERSION.SDK_INT < 33) (context as? Activity)?.recreate()
                            },
                        )
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = language == selected, onClick = null)
                    Text(
                        when (language) {
                            AppLanguage.SYSTEM -> stringResource(R.string.language_system)
                            // Cada idioma en su propia lengua, para encontrarlo aunque no se entienda el actual.
                            AppLanguage.SPANISH -> "Español"
                            AppLanguage.FRENCH -> "Français"
                            AppLanguage.ENGLISH -> "English"
                        },
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
        }
        Text(
            stringResource(R.string.language_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
