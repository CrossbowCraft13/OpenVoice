package io.github.crossbowcraft13.openvoice.update

import android.app.job.JobParameters
import android.app.job.JobService
import android.net.ConnectivityManager
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Lets Android wake the app to look for updates, and to install one while the phone is not in use. */
class UpdateJobs : JobService() {
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(parameters: JobParameters): Boolean {
        val app = application as OpenVoiceApp
        running[parameters.jobId] = app.scope.launch {
            var again = false
            if (parameters.jobId == INSTALL) {
                if (app.busy) again = true else app.updater.installInBackground()
            } else {
                app.updater.checkInBackground(!getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered)
            }
            jobFinished(parameters, again)
        }
        return true
    }

    /** Called when the network goes away or the phone is picked up. True asks Android to try again. */
    override fun onStopJob(parameters: JobParameters): Boolean {
        running.remove(parameters.jobId)?.cancel()
        return true
    }

    companion object {
        const val CHECK = 1
        const val INSTALL = 2
    }
}
