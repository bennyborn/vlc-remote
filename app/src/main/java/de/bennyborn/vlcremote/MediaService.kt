package de.bennyborn.vlcremote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Media notification like Chromecast: control from the lock screen and the notification shade,
 * and the volume keys control VLC (remote volume).
 *
 * Stays active as long as VLC on the PC is reachable; stops when VLC/the PC has been gone for
 * 2 minutes or the user closes the notification.
 */
class MediaService : Service() {

    private lateinit var controller: VlcController
    private lateinit var session: MediaSession
    private lateinit var volumeProvider: VolumeProvider
    private lateinit var notificationManager: NotificationManager
    private lateinit var art: Bitmap
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var volumeKeyClaim: VolumeKeyClaim

    private var lastFile: String? = null
    private var lastReachableAt = 0L
    private var lastNotificationKey: Any? = null
    private var lastMetadataKey: Any? = null
    private var stopping = false

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = controller.pollNow()
    }

    private val sessionCallback = object : MediaSession.Callback() {
        // Android always considers the session "playing" (see playbackState), so onPause may also
        // arrive while VLC is paused – decide based on the real VLC status.
        override fun onPlay() = controller.play()
        override fun onPause() = controller.togglePause()
        override fun onSkipToNext() = controller.nextEpisode()
        override fun onSkipToPrevious() = controller.previousEpisode()
        override fun onSeekTo(pos: Long) = controller.seekTo((pos / 1000).toInt())
        override fun onStop() = close(dismissFile = true)
        override fun onCustomAction(action: String, extras: Bundle?) {
            when (action) {
                CUSTOM_REWIND -> controller.seekBy(-10)
                CUSTOM_FORWARD -> controller.seekBy(10)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        controller = vlc
        notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_playback), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.channel_playback_description)
                setShowBadge(false)
            }
        )
        art = renderArt()

        volumeProvider = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, Volume.STEPS, 0) {
            // Android reports: press (+1/-1), repeats while held, 0 on release.
            override fun onAdjustVolume(direction: Int) {
                Log.d("VlcRemote", "Volume key: $direction")
                when {
                    direction > 0 -> controller.volumeKeys.press(1)
                    direction < 0 -> controller.volumeKeys.press(-1)
                    else -> controller.volumeKeys.release()
                }
            }

            override fun onSetVolumeTo(volume: Int) = controller.setVolumePercent(volume * Volume.STEP_PERCENT)
        }
        session = MediaSession(this, "VLC Remote").apply {
            setCallback(sessionCallback)
            setSessionActivity(openAppIntent())
            setPlaybackToRemote(volumeProvider)
            isActive = true
        }
        // So that Android routes the volume keys to VLC instead of the phone (see VolumeKeyClaim.kt).
        volumeKeyClaim = VolumeKeyClaim(this).also { it.start() }

        val now = SystemClock.elapsedRealtime()
        lastReachableAt = now
        startInForeground(buildNotification(controller.state.value))
        _running.value = true
        controller.setServiceActive(true)
        ContextCompat.registerReceiver(
            this, screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch { controller.state.collect { render(it) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!stopping) startInForeground(buildNotification(controller.state.value))
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> controller.togglePause()
            ACTION_NEXT -> controller.nextEpisode()
            ACTION_PREVIOUS -> controller.previousEpisode()
            ACTION_CLOSE -> close(dismissFile = true)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopping = true
        scope.cancel()
        unregisterReceiver(screenOnReceiver)
        volumeKeyClaim.stop()
        session.isActive = false
        session.release()
        controller.setServiceActive(false)
        _running.value = false
        super.onDestroy()
    }

    private fun render(state: UiState) {
        if (stopping) return
        val now = SystemClock.elapsedRealtime()
        val status = state.status
        if (state.connection == Connection.CONNECTED) lastReachableAt = now
        status?.fileName?.let { lastFile = it }

        when {
            state.connection == Connection.NOT_CONFIGURED -> return close(dismissFile = false)
            now - lastReachableAt > UNREACHABLE_TIMEOUT_MS -> return close(dismissFile = false)
        }
        // Don't show brief dropouts (a single lost poll) as an error.
        if (status == null && now - lastReachableAt < ERROR_GRACE_MS) return

        session.setPlaybackState(playbackState(state))
        updateMetadata(status)
        if (status != null) {
            volumeProvider.currentVolume = (Volume.toPercent(status.volume) / Volume.STEP_PERCENT).coerceIn(0, Volume.STEPS)
        }
        val key = Triple(lastFile, status?.state, state.connection)
        if (key != lastNotificationKey) {
            lastNotificationKey = key
            notificationManager.notify(NOTIFICATION_ID, buildNotification(state))
        }
    }

    private fun playbackState(state: UiState): PlaybackState {
        val status = state.status
        val now = SystemClock.elapsedRealtime()
        val position = (status?.timeSec ?: 0) * 1000L
        val builder = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(CUSTOM_REWIND, getString(R.string.action_rewind_10), R.drawable.ic_action_rewind).build()
            )
            .addCustomAction(
                PlaybackState.CustomAction.Builder(CUSTOM_FORWARD, getString(R.string.action_forward_10), R.drawable.ic_action_forward).build()
            )
        when {
            status == null -> builder
                .setState(PlaybackState.STATE_ERROR, position, 0f, now)
                .setErrorMessage(
                    getString(
                        if (state.connection == Connection.WRONG_PASSWORD) R.string.error_wrong_password else R.string.error_pc_unreachable
                    )
                )
            // While playing, Android advances the position by itself (speed 1).
            status.state == PlayState.PLAYING -> builder.setState(PlaybackState.STATE_PLAYING, position, 1f, now)
            // Trick: even when paused (or after an episode has ended) the session is "playing" as far
            // as Android is concerned, just at speed 0. Android only routes the volume keys to playing
            // sessions – this way volume and long press (= resume) also work while paused.
            // Downside: the lock screen then shows the pause icon; the subtitle says "Paused".
            else -> builder.setState(PlaybackState.STATE_PLAYING, position, 0f, now)
        }
        return builder.build()
    }

    private fun updateMetadata(status: VlcStatus?) {
        val title = currentTitle()
        val duration = (status?.lengthSec ?: 0) * 1000L
        val subtitle = subtitle(status)
        val key = Triple(title, duration, subtitle)
        if (key == lastMetadataKey) return
        lastMetadataKey = key
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, art)
                .build()
        )
    }

    private fun buildNotification(state: UiState): Notification {
        val playing = state.status?.state == PlayState.PLAYING
        val playPause = if (playing) {
            action(R.drawable.ic_action_pause, getString(R.string.action_pause), ACTION_PLAY_PAUSE)
        } else {
            action(R.drawable.ic_action_play, getString(R.string.action_play), ACTION_PLAY_PAUSE)
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_cone)
            .setLargeIcon(art)
            .setContentTitle(currentTitle())
            .setContentText(if (state.connection == Connection.CONNECTED) subtitle(state.status) else getString(R.string.error_pc_unreachable))
            .setContentIntent(openAppIntent())
            .setDeleteIntent(serviceIntent(ACTION_CLOSE))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(action(R.drawable.ic_action_previous, getString(R.string.action_previous), ACTION_PREVIOUS))
            .addAction(playPause)
            .addAction(action(R.drawable.ic_action_next, getString(R.string.action_next), ACTION_NEXT))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun currentTitle() = lastFile?.let(Episodes::displayTitle) ?: "VLC"

    /** Shows the real state, because the lock screen button always shows "playing" (see playbackState). */
    private fun subtitle(status: VlcStatus?) = getString(
        when (status?.state) {
            PlayState.PAUSED -> R.string.status_paused
            PlayState.STOPPED -> R.string.status_ended
            else -> R.string.status_playing
        }
    )

    private fun action(icon: Int, title: String, intentAction: String) =
        Notification.Action.Builder(Icon.createWithResource(this, icon), title, serviceIntent(intentAction)).build()

    private fun serviceIntent(action: String): PendingIntent = PendingIntent.getService(
        this, action.hashCode(), Intent(this, MediaService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun close(dismissFile: Boolean) {
        if (stopping) return
        stopping = true
        if (dismissFile) SettingsStore(this).dismissedFile = lastFile
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** App icon as cover art – the lock screen and media player take their colours from it. */
    private fun renderArt(): Bitmap {
        val size = 512
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(getColor(R.color.ic_launcher_background))
        getDrawable(R.drawable.ic_launcher_foreground)?.apply {
            setBounds(0, 0, size, size)
            draw(canvas)
        }
        return bitmap
    }

    companion object {
        private const val CHANNEL_ID = "playback"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_PLAY_PAUSE = "de.bennyborn.vlcremote.PLAY_PAUSE"
        private const val ACTION_NEXT = "de.bennyborn.vlcremote.NEXT"
        private const val ACTION_PREVIOUS = "de.bennyborn.vlcremote.PREVIOUS"
        private const val ACTION_CLOSE = "de.bennyborn.vlcremote.CLOSE"
        private const val CUSTOM_REWIND = "rewind10"
        private const val CUSTOM_FORWARD = "forward10"
        private const val UNREACHABLE_TIMEOUT_MS = 2 * 60_000L
        private const val ERROR_GRACE_MS = 10_000L

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        /**
         * Starts the notification. From the background, Android 12+ only allows this if the app
         * is exempt from battery optimization – returns false otherwise.
         */
        fun start(context: Context): Boolean {
            _running.value = true
            return try {
                ContextCompat.startForegroundService(context, Intent(context, MediaService::class.java))
                true
            } catch (e: IllegalStateException) {
                _running.value = false
                false
            }
        }
    }
}
