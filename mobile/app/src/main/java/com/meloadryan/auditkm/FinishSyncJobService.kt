package com.meloadryan.auditkm

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal object DriverSessionRegistry {
    @Volatile var current: DriverSession? = null
}

class FinishSyncJobService : JobService() {
    private val executor = Executors.newSingleThreadExecutor()
    private var task: Future<*>? = null

    override fun onStartJob(params: JobParameters): Boolean {
        task = executor.submit {
            var retry = false
            try {
                val session = DriverSessionRegistry.current?.takeUnless { it.closed }
                    ?: DriverSessionStore(applicationContext).restore()
                if (session != null && !session.closed && session.role == "DRIVER") {
                    TripFinishQueue.synchronize(applicationContext, session)
                    retry = TripFinishQueue.pendingTrips(applicationContext, session.username).isNotEmpty()
                    for (trip in TripPointQueue.pendingTripIds(applicationContext)) {
                        if (Thread.currentThread().isInterrupted || session.closed) break
                        try {
                            val record = synchronized(session) { session.authenticatedRequest("/api/trips/$trip/") }
                            if (record.optString("driver_username") != session.username) continue
                            session.syncTripPoints(applicationContext, trip, maxBatches = 10)
                            if (trip in TripPointQueue.pendingTripIds(applicationContext)) retry = true
                        } catch (failure: ApiFailure) {
                            if (failure.status != 403 && failure.status != 404) retry = true
                        } catch (_: Exception) {
                            retry = true
                        }
                    }
                }
            } catch (_: Exception) {
                retry = !Thread.currentThread().isInterrupted
            } finally {
                if (!Thread.currentThread().isInterrupted) jobFinished(params, retry)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel(true)
        return true
    }

    override fun onDestroy() {
        task?.cancel(true)
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 84110

        fun schedule(context: Context) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, FinishSyncJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            context.getSystemService(JobScheduler::class.java)?.schedule(job)
        }

        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        }
    }
}
