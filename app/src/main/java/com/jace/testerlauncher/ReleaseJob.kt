package com.jace.testerlauncher

import android.app.job.JobParameters
import android.app.job.JobService

/** 하루 한 번 출시 확인 (JobScheduler) */
class ReleaseJob : JobService() {
    @Volatile
    private var worker: Thread? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        worker = Thread {
            try {
                ReleaseChecker.checkAll(applicationContext)
            } catch (_: Exception) {
            }
            jobFinished(params, false)
        }.also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        worker?.interrupt()
        return true
    }
}
