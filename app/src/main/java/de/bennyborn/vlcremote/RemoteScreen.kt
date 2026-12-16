package de.bennyborn.vlcremote

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

private val Accent = Color(0xFFFF9800)
private val TextPrimary = Color(0xFFE6E6E6)
private val TextSecondary = Color(0xFF8A8A8A)
private val TextDisabled = Color(0xFF4A4A4A)
private val ButtonSurface = Color(0xFF1C1C1C)

@Composable
fun RemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Color.Black,
            background = Color.Black,
            onBackground = TextPrimary,
            surface = Color(0xFF161616),
            onSurface = TextPrimary,
            onSurfaceVariant = TextSecondary,
            surfaceContainerHigh = Color(0xFF1E1E1E),
        ),
        content = content,
    )
}

@Composable
fun RemoteApp(controller: VlcController) {
    val state by controller.state.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(!state.settings.isComplete) }

    RemoteScreen(
        state = state,
        onOpenSettings = { showSettings = true },
        onTogglePause = controller::togglePause,
        onSeekBy = controller::seekBy,
        onSeekTo = controller::seekTo,
        onVolume = controller::volumeStep,
        onPrevious = controller::previousEpisode,
        onNext = controller::nextEpisode,
    )

    if (showSettings) {
        SettingsDialog(
            initial = state.settings,
            onSave = {
                controller.saveSettings(it)
                showSettings = false
            },
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun RemoteScreen(
    state: UiState,
    onOpenSettings: () -> Unit,
    onTogglePause: () -> Unit,
    onSeekBy: (Int) -> Unit,
    onSeekTo: (Int) -> Unit,
    onVolume: (Int) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val status = state.status
    val connected = state.connection == Connection.CONNECTED
    val hasMedia = connected && status?.fileName != null

    Surface(modifier = Modifier.fillMaxSize(), color = Color.Black, contentColor = TextPrimary) {
        Box(Modifier.safeDrawingPadding()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ConnectionBar(state, onOpenSettings)

                Spacer(Modifier.weight(1f))

                Text(
                    text = when {
                        status?.fileName != null -> Episodes.displayTitle(status.fileName)
                        connected -> stringResource(R.string.nothing_open)
                        else -> ""
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                connectionHint(state.connection)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                }

                Spacer(Modifier.height(32.dp))
                ProgressSection(status = status, enabled = hasMedia, onSeekTo = onSeekTo)
                Spacer(Modifier.height(24.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ControlButton(Icons.Rounded.SkipPrevious, stringResource(R.string.action_previous), connected, onPrevious)
                    ControlButton(Icons.Rounded.Replay10, stringResource(R.string.action_rewind_10), hasMedia) { onSeekBy(-10) }
                    FilledIconButton(
                        onClick = onTogglePause,
                        enabled = connected,
                        modifier = Modifier.size(84.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Accent,
                            contentColor = Color.Black,
                            disabledContainerColor = ButtonSurface,
                            disabledContentColor = TextDisabled,
                        ),
                    ) {
                        val playing = status?.state == PlayState.PLAYING
                        Icon(
                            imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(if (playing) R.string.action_pause else R.string.action_play),
                            modifier = Modifier.size(44.dp),
                        )
                    }
                    ControlButton(Icons.Rounded.Forward10, stringResource(R.string.action_forward_10), hasMedia) { onSeekBy(10) }
                    ControlButton(Icons.Rounded.SkipNext, stringResource(R.string.action_next), connected, onNext)
                }

                Spacer(Modifier.weight(1f))

                VolumeRow(volume = status?.volume, enabled = connected, onVolume = onVolume)
                Spacer(Modifier.height(16.dp))
            }

            state.message?.let {
                Text(
                    text = it,
                    color = TextPrimary,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 140.dp)
                        .background(Color(0xFF2C2C2C), RoundedCornerShape(50))
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun ConnectionBar(state: UiState, onOpenSettings: () -> Unit) {
    val host = state.settings.host
    val (color, text) = when (state.connection) {
        Connection.CONNECTED -> Color(0xFF4CAF50) to stringResource(R.string.connection_connected, host)
        Connection.CONNECTING -> Color(0xFFFFC107) to stringResource(R.string.connection_connecting, host)
        Connection.UNREACHABLE -> Color(0xFFE53935) to stringResource(R.string.connection_unreachable, host)
        Connection.WRONG_PASSWORD -> Color(0xFFE53935) to stringResource(R.string.error_wrong_password)
        Connection.NOT_CONFIGURED -> TextSecondary to stringResource(R.string.connection_not_configured)
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp).weight(1f),
        )
        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.action_settings), tint = TextSecondary)
        }
    }
}

@Composable
private fun connectionHint(connection: Connection): String? = when (connection) {
    Connection.UNREACHABLE -> stringResource(R.string.hint_unreachable)
    Connection.WRONG_PASSWORD -> stringResource(R.string.hint_wrong_password)
    Connection.NOT_CONFIGURED -> stringResource(R.string.hint_not_configured)
    else -> null
}

@Composable
private fun ProgressSection(status: VlcStatus?, enabled: Boolean, onSeekTo: (Int) -> Unit) {
    var dragValue by remember { mutableStateOf<Float?>(null) }
    val length = status?.lengthSec ?: 0
    val max = length.coerceAtLeast(1).toFloat()
    val shown = (dragValue ?: (status?.timeSec ?: 0).toFloat()).coerceIn(0f, max)

    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = shown,
            onValueChange = { dragValue = it },
            onValueChangeFinished = {
                dragValue?.let { onSeekTo(it.roundToInt()) }
                dragValue = null
            },
            enabled = enabled && length > 0,
            valueRange = 0f..max,
            colors = SliderDefaults.colors(
                thumbColor = Accent,
                activeTrackColor = Accent,
                inactiveTrackColor = Color(0xFF333333),
                disabledThumbColor = TextDisabled,
                disabledActiveTrackColor = TextDisabled,
                disabledInactiveTrackColor = Color(0xFF222222),
            ),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime(shown.roundToInt()), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.weight(1f))
            Text(
                if (length > 0) formatTime(length) else "",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
    }
}

@Composable
private fun ControlButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(60.dp),
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = TextPrimary,
            disabledContentColor = TextDisabled,
        ),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(34.dp))
    }
}

@Composable
private fun VolumeRow(volume: Int?, enabled: Boolean, onVolume: (Int) -> Unit) {
    val colors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = ButtonSurface,
        contentColor = TextPrimary,
        disabledContainerColor = ButtonSurface,
        disabledContentColor = TextDisabled,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(
            onClick = { onVolume(-1) },
            enabled = enabled,
            modifier = Modifier.size(60.dp),
            colors = colors,
        ) {
            Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = stringResource(R.string.action_volume_down))
        }
        Text(
            text = volume?.let { "${Volume.toPercent(it)} %" } ?: "– %",
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(110.dp),
        )
        FilledTonalIconButton(
            onClick = { onVolume(+1) },
            enabled = enabled,
            modifier = Modifier.size(60.dp),
            colors = colors,
        ) {
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = stringResource(R.string.action_volume_up))
        }
    }
}

@Composable
private fun SettingsDialog(
    initial: ConnectionSettings,
    onSave: (ConnectionSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var host by rememberSaveable { mutableStateOf(initial.host) }
    var port by rememberSaveable { mutableStateOf(initial.port.toString()) }
    var password by rememberSaveable { mutableStateOf(initial.password) }
    var autoShow by rememberSaveable { mutableStateOf(initial.autoShow) }
    val portNumber = port.toIntOrNull()
    val candidate = ConnectionSettings(host.trim(), portNumber ?: 0, password, autoShow)

    val context = LocalContext.current
    fun isBatteryExempt() = context.getSystemService(PowerManager::class.java)
        .isIgnoringBatteryOptimizations(context.packageName)
    var batteryExempt by remember { mutableStateOf(isBatteryExempt()) }
    val batteryRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        batteryExempt = isBatteryExempt()
    }
    fun requestBatteryExemption() {
        batteryRequest.launch(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = { Text(stringResource(R.string.settings_host)) },
                    placeholder = { Text(stringResource(R.string.settings_host_placeholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { value -> port = value.filter { it in '0'..'9' }.take(5) },
                    label = { Text(stringResource(R.string.settings_port)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.settings_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_auto_show), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = stringResource(R.string.settings_auto_show_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    Switch(
                        checked = autoShow,
                        onCheckedChange = { autoShow = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = Color.Black),
                    )
                }
                if (autoShow && !batteryExempt) {
                    TextButton(onClick = ::requestBatteryExemption) {
                        Text(stringResource(R.string.settings_battery_exemption))
                    }
                }
                Text(
                    text = stringResource(R.string.settings_vlc_setup),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(candidate)
                    if (candidate.autoShow && !batteryExempt) requestBatteryExemption()
                },
                enabled = candidate.isComplete,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private fun formatTime(totalSeconds: Int): String {
    val s = totalSeconds.coerceAtLeast(0)
    val hours = s / 3600
    val minutes = (s % 3600) / 60
    val seconds = s % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
