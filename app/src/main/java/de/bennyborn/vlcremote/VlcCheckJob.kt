package de.bennyborn.vlcremote

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Battery-friendly background check: Android runs this job about every 15 minutes, on Wi-Fi only.
 * If VLC has a file open, the media notification is shown. No permanently running service.
 */
class VlcCheckJob : JobService() {

    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                check(applicationContext)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 1
        private const val INTERVAL_MS = 15 * 60_000L
        private const val FLEX_MS = 5 * 60_000L

        /** Schedules or cancels the job, depending on the settings. */
        fun update(context: Context, settings: ConnectionSettings) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!settings.autoShow || !settings.isComplete) {
                scheduler.cancel(JOB_ID)
                return
            }
            if (scheduler.getPendingJob(JOB_ID) != null) return
            try {
                scheduler.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(context, VlcCheckJob::class.java))
                        .setPeriodic(INTERVAL_MS, FLEX_MS)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                        .setPersisted(true)
                        .build()
                )
            } catch (e: RuntimeException) {
                // The background check is an extra – a failure here must never crash the app.
                Log.w("VlcRemote", "Could not schedule the background check", e)
            }
        }

        private suspend fun check(context: Context) {
            if (MediaService.running.value) return
            val state = context.vlc.refreshNow()
            if (!state.settings.autoShow) return
            val store = SettingsStore(context)
            val file = state.status?.fileName
            if (state.connection != Connection.CONNECTED || file == null) {
                // VLC closed or nothing open: show it automatically again next time.
                store.dismissedFile = null
                return
            }
            if (file == store.dismissedFile) return
            MediaService.start(context)
        }
    }
}
