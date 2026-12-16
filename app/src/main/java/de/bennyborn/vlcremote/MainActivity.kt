package de.bennyborn.vlcremote

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val controller get() = vlc
    private val store by lazy { SettingsStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // The user opened the app on purpose: allow the notification again, even if it was closed before.
                store.dismissedFile = null
                controller.setUiVisible(true)
                try {
                    // As soon as VLC has a file open, start the media notification
                    // (Android always allows that while the app is visible).
                    controller.state.collect { state ->
                        val file = state.status?.fileName
                        if (state.connection == Connection.CONNECTED && file != null &&
                            !MediaService.running.value && file != store.dismissedFile
                        ) {
                            MediaService.start(this@MainActivity)
                        }
                    }
                } finally {
                    controller.setUiVisible(false)
                }
            }
        }
        setContent {
            RemoteTheme { RemoteApp(controller) }
        }
    }

    /** The volume keys control VLC while connected: short press = volume, long press = play/pause. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 1
            KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> 0
        }
        if (direction != 0 && controller.state.value.connection == Connection.CONNECTED) {
            // Same gesture as on the lock screen.
            when (event.action) {
                KeyEvent.ACTION_DOWN -> controller.volumeKeys.press(direction)
                KeyEvent.ACTION_UP -> controller.volumeKeys.release()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
