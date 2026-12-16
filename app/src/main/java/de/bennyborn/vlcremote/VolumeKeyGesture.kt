package de.bennyborn.vlcremote

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * Volume keys: short press = volume ±5 %, long press = play/pause.
 *
 * Reported are: the initial press, repeats while the key is held, and the release.
 * The volume therefore only changes on release – otherwise a long press would
 * change the volume before toggling playback.
 */
class VolumeKeyGesture(context: Context, private val controller: VlcController) {

    private val handler = Handler(Looper.getMainLooper())
    private val vibrator = context.getSystemService(Vibrator::class.java)

    private var pendingDirection = 0
    private var pressedAt = 0L
    private var lastEventAt = 0L
    private var longPressFired = false

    /** In case the release is never reported: treat it as a short press instead of getting stuck. */
    private val releaseFallback = Runnable { release() }

    /** Key pressed (initial press or repeat while held). direction: +1 louder, -1 quieter. */
    fun press(direction: Int) {
        val now = SystemClock.uptimeMillis()
        val isNewPress = pendingDirection == 0 || now - lastEventAt > STALE_MS
        lastEventAt = now
        if (isNewPress) {
            pendingDirection = direction
            pressedAt = now
            longPressFired = false
            handler.removeCallbacks(releaseFallback)
            handler.postDelayed(releaseFallback, RELEASE_FALLBACK_MS)
            return
        }
        if (!longPressFired && now - pressedAt >= LONG_PRESS_MS) {
            longPressFired = true
            handler.removeCallbacks(releaseFallback)
            controller.togglePause()
            vibrator?.vibrate(VibrationEffect.createOneShot(VIBRATION_MS, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    /** Key released. */
    fun release() {
        handler.removeCallbacks(releaseFallback)
        if (pendingDirection != 0 && !longPressFired) controller.volumeStep(pendingDirection)
        pendingDirection = 0
    }

    private companion object {
        const val LONG_PRESS_MS = 400L
        const val RELEASE_FALLBACK_MS = 1_000L
        const val STALE_MS = 1_000L
        const val VIBRATION_MS = 40L
    }
}
