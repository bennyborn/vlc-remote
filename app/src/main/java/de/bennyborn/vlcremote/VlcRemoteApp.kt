package de.bennyborn.vlcremote

import android.app.Application
import android.content.Context

class VlcRemoteApp : Application() {

    /** One controller for the whole app: the UI and the media notification share its state. */
    lateinit var controller: VlcController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = VlcController(this)
        VlcCheckJob.update(this, controller.state.value.settings)
    }
}

val Context.vlc: VlcController
    get() = (applicationContext as VlcRemoteApp).controller
