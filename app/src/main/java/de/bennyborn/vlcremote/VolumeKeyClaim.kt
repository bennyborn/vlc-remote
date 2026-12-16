package de.bennyborn.vlcremote

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Makes sure Android passes the volume keys on to VLC.
 *
 * Background: Android ignores a remote media session for the volume keys if the app that
 * forwards the keys (System UI) was the last one to play audio itself – e.g. the lock screen
 * sound. The log then says "Ignoring session=… and adjusting suggestedStream instead".
 *
 * So after every system sound the app briefly plays silence and becomes "last played" again.
 * This deliberately does not happen after music/videos from other apps – the keys should then
 * control that playback on the phone.
 */
class VolumeKeyClaim(context: Context) {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var systemSoundPlaying = false
    private var started = false

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            val systemSound = configs.any { !isMediaUsage(it.audioAttributes.usage) }
            if (systemSound) {
                systemSoundPlaying = true
            } else if (systemSoundPlaying) {
                // The system sound is over: become "last played" again shortly afterwards.
                systemSoundPlaying = false
                handler.postDelayed(::playSilence, CLAIM_DELAY_MS)
            }
        }
    }

    fun start() {
        started = true
        audioManager.registerAudioPlaybackCallback(playbackCallback, handler)
        playSilence()
    }

    fun stop() {
        started = false
        audioManager.unregisterAudioPlaybackCallback(playbackCallback)
        handler.removeCallbacksAndMessages(null)
    }

    private fun isMediaUsage(usage: Int) =
        usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME

    /** 100 ms of silence – inaudible, requests no audio focus (other apps are not interrupted). */
    private fun playSilence() {
        if (!started) return
        try {
            val samples = SAMPLE_RATE / 10
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples * 2)
                .build()
            track.write(ShortArray(samples), 0, samples)
            track.play()
            handler.postDelayed({ track.release() }, RELEASE_DELAY_MS)
        } catch (e: RuntimeException) {
            Log.w("VlcRemote", "Could not play silence", e)
        }
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
        const val CLAIM_DELAY_MS = 100L
        const val RELEASE_DELAY_MS = 500L
    }
}
