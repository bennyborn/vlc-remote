package de.bennyborn.vlcremote

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

enum class Connection { NOT_CONFIGURED, CONNECTING, CONNECTED, UNREACHABLE, WRONG_PASSWORD }

data class UiState(
    val settings: ConnectionSettings,
    val connection: Connection,
    val status: VlcStatus? = null,
    /** Short message at the bottom of the screen; disappears by itself. */
    val message: String? = null,
)

/**
 * Central control of VLC – shared by the UI and the media notification.
 * Polls the status only while the app is visible or the notification is running.
 */
class VlcController(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = SettingsStore(context)
    private val power = context.getSystemService(PowerManager::class.java)
    private var client = VlcClient(store.load())

    private val _state = MutableStateFlow(
        store.load().let { UiState(it, if (it.isComplete) Connection.CONNECTING else Connection.NOT_CONFIGURED) }
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** Volume keys (in the app and on the lock screen): short press = volume, long press = play/pause. */
    val volumeKeys = VolumeKeyGesture(context, this)

    /** Run commands one after another so that e.g. "empty playlist + start episode" never interleave. */
    private val commandLock = Mutex()
    private var messageJob: Job? = null

    // When volume keys are pressed in quick succession, continue from the local target value,
    // not from the (still old) value of the last poll.
    private var volumeTarget: Int? = null
    private var volumeTargetAt = 0L

    private var uiVisible = false
    private var serviceActive = false
    private var pollJob: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
        updatePolling()
        if (visible) pollNow()
    }

    fun setServiceActive(active: Boolean) {
        serviceActive = active
        updatePolling()
    }

    /** Poll immediately, e.g. when the screen turns on. */
    fun pollNow() {
        wake.trySend(Unit)
    }

    /** One-off poll (for the background check). */
    suspend fun refreshNow(): UiState {
        refresh()
        return _state.value
    }

    private fun updatePolling() {
        val needed = uiVisible || serviceActive
        if (needed && pollJob?.isActive != true) {
            pollJob = scope.launch {
                while (true) {
                    refresh()
                    val interval = when {
                        uiVisible -> POLL_UI_MS
                        power.isInteractive -> POLL_SCREEN_ON_MS
                        else -> POLL_SCREEN_OFF_MS
                    }
                    withTimeoutOrNull(interval) { wake.receive() }
                }
            }
        } else if (!needed) {
            pollJob?.cancel()
            pollJob = null
        }
    }

    fun saveSettings(settings: ConnectionSettings) {
        store.save(settings)
        val saved = store.load()
        client = VlcClient(saved)
        _state.update {
            it.copy(
                settings = saved,
                connection = if (saved.isComplete) Connection.CONNECTING else Connection.NOT_CONFIGURED,
                status = null,
            )
        }
        VlcCheckJob.update(context, saved)
        pollNow()
    }

    fun togglePause() {
        if (_state.value.status?.state == PlayState.PLAYING) pause() else play()
    }

    fun play() {
        val current = _state.value.status?.state
        updateStatus { it.copy(state = PlayState.PLAYING) }
        // pl_forceresume/pl_forcepause are explicit (no toggle) – important when the status lags behind.
        send { client.command(if (current == null || current == PlayState.STOPPED) "pl_play" else "pl_forceresume") }
    }

    fun pause() {
        updateStatus { it.copy(state = PlayState.PAUSED) }
        send { client.command("pl_forcepause") }
    }

    fun seekBy(seconds: Int) {
        updateStatus { it.copy(timeSec = (it.timeSec + seconds).coerceIn(0, it.lengthSec.coerceAtLeast(0))) }
        val value = if (seconds >= 0) "+${seconds}s" else "${seconds}s"
        send { client.command("seek", "val" to value) }
    }

    fun seekTo(seconds: Int) {
        updateStatus { it.copy(timeSec = seconds) }
        send { client.command("seek", "val" to seconds.toString()) }
    }

    fun volumeStep(direction: Int) {
        val status = _state.value.status ?: return
        val now = SystemClock.elapsedRealtime()
        val base = volumeTarget?.takeIf { now - volumeTargetAt < VOLUME_HOLD_MS } ?: status.volume
        setVolumeRaw(Volume.step(base, direction))
    }

    fun setVolumePercent(percent: Int) {
        setVolumeRaw(Volume.fromPercent(percent.coerceIn(0, Volume.MAX_PERCENT)))
    }

    private fun setVolumeRaw(target: Int) {
        volumeTarget = target
        volumeTargetAt = SystemClock.elapsedRealtime()
        updateStatus { it.copy(volume = target) }
        send { client.command("volume", "val" to target.toString()) }
    }

    fun nextEpisode() = send { switchEpisode(+1)?.let(::flash) }

    fun previousEpisode() = send { switchEpisode(-1)?.let(::flash) }

    /**
     * Next/previous episode. For local files the order in the folder (natural sort) always
     * counts – so it also works when only a single file was opened by double-click.
     * If the wanted episode is already right next to it in the VLC playlist, the playlist is used
     * (and stays unchanged); otherwise the episode is played instead of the current one.
     *
     * @return message for the user, or null on success.
     */
    @StringRes
    private suspend fun switchEpisode(step: Int): Int? {
        val items = client.playlist()
        val index = items.indexOfFirst { it.isCurrent }
        if (index < 0) return R.string.message_nothing_open
        val current = items[index]
        val playlistCommand = if (step > 0) "pl_next" else "pl_previous"

        if (!current.uri.startsWith("file:")) {
            // Stream or similar: no folder, so only the playlist.
            if (index + step !in items.indices) return noEpisodeMessage(step)
            client.command(playlistCommand)
            return null
        }

        val dirUri = current.uri.substringBeforeLast('/')
        val currentName = Uri.decode(current.uri.substringAfterLast('/'))
        val files = client.browse(dirUri).filter { it.isFile }
        val targetName = Episodes.neighbor(files.map { it.name }, currentName, step)
            ?: return noEpisodeMessage(step)

        val adjacent = items.getOrNull(index + step)
        val adjacentIsTarget = adjacent != null &&
            adjacent.uri.substringBeforeLast('/') == dirUri &&
            Uri.decode(adjacent.uri.substringAfterLast('/')).equals(targetName, ignoreCase = true)

        if (adjacentIsTarget) {
            client.command(playlistCommand)
        } else {
            val target = files.first { it.name == targetName }
            client.command("pl_empty")
            client.command("in_play", "input" to target.uri)
        }
        return null
    }

    private fun noEpisodeMessage(step: Int) =
        if (step > 0) R.string.message_no_next else R.string.message_no_previous

    private suspend fun refresh() {
        val settings = _state.value.settings
        if (!settings.isComplete) {
            _state.update { it.copy(connection = Connection.NOT_CONFIGURED, status = null) }
            return
        }
        val requestClient = client
        try {
            var status = requestClient.status()
            if (requestClient !== client) return // settings changed in the meantime
            val target = volumeTarget
            if (target != null && SystemClock.elapsedRealtime() - volumeTargetAt < VOLUME_HOLD_MS) {
                status = status.copy(volume = target)
            }
            _state.update { it.copy(connection = Connection.CONNECTED, status = status) }
        } catch (e: WrongPasswordException) {
            if (requestClient === client) _state.update { it.copy(connection = Connection.WRONG_PASSWORD, status = null) }
        } catch (e: IOException) {
            if (requestClient === client) _state.update { it.copy(connection = Connection.UNREACHABLE, status = null) }
        }
    }

    private fun send(block: suspend () -> Unit) {
        if (!_state.value.settings.isComplete) return
        scope.launch {
            try {
                commandLock.withLock { block() }
            } catch (e: WrongPasswordException) {
                flash(R.string.error_wrong_password)
            } catch (e: IOException) {
                flash(R.string.message_vlc_not_responding)
            }
            delay(150)
            refresh()
        }
    }

    private fun updateStatus(transform: (VlcStatus) -> VlcStatus) {
        _state.update { s -> s.copy(status = s.status?.let(transform)) }
    }

    private fun flash(@StringRes message: Int) {
        messageJob?.cancel()
        _state.update { it.copy(message = context.getString(message)) }
        messageJob = scope.launch {
            delay(MESSAGE_DURATION_MS)
            _state.update { it.copy(message = null) }
        }
    }

    private companion object {
        const val POLL_UI_MS = 1_000L
        const val POLL_SCREEN_ON_MS = 2_000L
        const val POLL_SCREEN_OFF_MS = 15_000L
        const val VOLUME_HOLD_MS = 2_000L
        const val MESSAGE_DURATION_MS = 2_500L
    }
}
