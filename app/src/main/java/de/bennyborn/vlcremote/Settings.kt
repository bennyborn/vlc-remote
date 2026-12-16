package de.bennyborn.vlcremote

import android.content.Context

data class ConnectionSettings(
    val host: String = "",
    val port: Int = 8080,
    val password: String = "",
    /** Check in the background whether VLC is running, and show the media notification if so. */
    val autoShow: Boolean = true,
) {
    /** VLC only starts the web interface with a password set, so it is mandatory. */
    val isComplete: Boolean get() = host.isNotBlank() && password.isNotEmpty() && port in 1..65535
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("connection", Context.MODE_PRIVATE)

    fun load() = ConnectionSettings(
        host = prefs.getString(KEY_HOST, "") ?: "",
        port = prefs.getInt(KEY_PORT, 8080),
        password = prefs.getString(KEY_PASSWORD, "") ?: "",
        autoShow = prefs.getBoolean(KEY_AUTO_SHOW, true),
    )

    fun save(settings: ConnectionSettings) {
        prefs.edit()
            .putString(KEY_HOST, settings.host.trim())
            .putInt(KEY_PORT, settings.port)
            .putString(KEY_PASSWORD, settings.password)
            .putBoolean(KEY_AUTO_SHOW, settings.autoShow)
            .apply()
    }

    /**
     * The file for which the user closed the notification.
     * The notification is not shown again automatically for it.
     */
    var dismissedFile: String?
        get() = prefs.getString(KEY_DISMISSED_FILE, null)
        set(value) = prefs.edit().putString(KEY_DISMISSED_FILE, value).apply()

    private companion object {
        const val KEY_HOST = "host"
        const val KEY_PORT = "port"
        const val KEY_PASSWORD = "password"
        const val KEY_AUTO_SHOW = "auto_show"
        const val KEY_DISMISSED_FILE = "dismissed_file"
    }
}
