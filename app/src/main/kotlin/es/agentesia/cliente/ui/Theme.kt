package es.agentesia.cliente.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Paleta de marca (azul marino del logo). No se usa el color dinámico del sistema para que
// la app conserve su identidad; la pantalla de voz usa además su propia paleta oscura fija.
private val Light = lightColorScheme(
    primary = Color(0xFF1E3A5F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E4FF),
    onPrimaryContainer = Color(0xFF10203A),
    secondary = Color(0xFF3F6FB5),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9EFFA),
    onSecondaryContainer = Color(0xFF10203A),
    tertiary = Color(0xFF0F6B4F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE3F3EC),
    onTertiaryContainer = Color(0xFF0B4F3A),
    background = Color(0xFFF4F6FA),
    onBackground = Color(0xFF10203A),
    surface = Color.White,
    onSurface = Color(0xFF10203A),
    surfaceVariant = Color(0xFFE6EBF3),
    onSurfaceVariant = Color(0xFF56637A),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    outline = Color(0xFF8390A5),
    outlineVariant = Color(0xFFDDE3EE),
    error = Color(0xFFB3261E),
    errorContainer = Color(0xFFFCE1DE),
    onErrorContainer = Color(0xFF8C1D18),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA4C9FF),
    onPrimary = Color(0xFF0D2440),
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFD3E4FF),
    secondary = Color(0xFF8FB8FF),
    onSecondary = Color(0xFF0D2440),
    secondaryContainer = Color(0xFF1D3557),
    onSecondaryContainer = Color(0xFFCFE0FF),
    tertiary = Color(0xFF7FD4B0),
    onTertiary = Color(0xFF00382A),
    tertiaryContainer = Color(0xFF0F3D2E),
    onTertiaryContainer = Color(0xFFBFE8D5),
    background = Color(0xFF0D1A2D),
    onBackground = Color(0xFFE4EAF4),
    surface = Color(0xFF13233A),
    onSurface = Color(0xFFE4EAF4),
    surfaceVariant = Color(0xFF22334D),
    onSurfaceVariant = Color(0xFFB7C4D9),
    surfaceContainer = Color(0xFF13233A),
    surfaceContainerHigh = Color(0xFF1A2D47),
    outline = Color(0xFF7C8CA5),
    outlineVariant = Color(0xFF2C3E5A),
    error = Color(0xFFFFB4AB),
    errorContainer = Color(0xFF5C1A16),
    onErrorContainer = Color(0xFFFCE1DE),
)

@Composable
fun AgentTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
