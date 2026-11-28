package es.agentesia.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** Frase que describe lo que el agente hace con una herramienta. */
@Composable
internal fun toolRequestText(agentName: String, tool: String): String = when (tool) {
    "device.location" -> stringResource(R.string.tool_location, agentName)
    "device.battery" -> stringResource(R.string.tool_battery, agentName)
    "device.network" -> stringResource(R.string.tool_network, agentName)
    "app.open" -> stringResource(R.string.tool_app_open, agentName)
    "maps.open" -> stringResource(R.string.tool_maps_open, agentName)
    "spotify.play" -> stringResource(R.string.tool_spotify_play, agentName)
    "spotify.search" -> stringResource(R.string.tool_spotify_search, agentName)
    "camera.capture" -> stringResource(R.string.tool_camera, agentName)
    "audio.record" -> stringResource(R.string.tool_audio, agentName)
    "screen.read" -> stringResource(R.string.tool_screen_read, agentName)
    "screen.act" -> stringResource(R.string.tool_screen_act, agentName)
    else -> stringResource(R.string.tool_other, agentName, tool)
}

/** Por qué hace falta un permiso de Android para esa herramienta. */
@Composable
internal fun permissionText(agentName: String, tool: String): String = when (tool) {
    "device.location" -> stringResource(R.string.permission_location, agentName)
    "camera.capture" -> stringResource(R.string.permission_camera, agentName)
    "audio.record" -> stringResource(R.string.permission_audio, agentName)
    else -> stringResource(R.string.permission_other, agentName, tool)
}
