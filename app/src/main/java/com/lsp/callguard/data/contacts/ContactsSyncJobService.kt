package com.lsp.callguard.data.contacts

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.ContactsContract
import com.lsp.callguard.CallGuardApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Runs when the address book changes, even with the app closed, and refreshes the contacts cache. */
class ContactsSyncJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val synchronizer = (application as CallGuardApplication).contactsSynchronizer

        syncJob = serviceScope.launch {
            val synced = synchronizer.sync().isSuccess

            when {
                !synced -> jobFinished(params, true)
                // Content triggers fire once. Scheduling the same id again, in place of
                // jobFinished(), also delivers the changes made while this job was running.
                synchronizer.enabled.first() -> schedule(applicationContext)
                else -> jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        syncJob?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 8001
        private const val UPDATE_DELAY_MS = 1_000L
        private const val MAX_DELAY_MS = 10_000L

        /** Leaves an existing job alone: replacing a running one would stop it. */
        fun ensureScheduled(context: Context) {
            if (scheduler(context).getPendingJob(JOB_ID) == null) schedule(context)
        }

        fun cancel(context: Context) {
            scheduler(context).cancel(JOB_ID)
        }

        private fun schedule(context: Context) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, ContactsSyncJobService::class.java))
                .addTriggerContentUri(
                    JobInfo.TriggerContentUri(
                        ContactsContract.AUTHORITY_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
                    )
                )
                .setTriggerContentUpdateDelay(UPDATE_DELAY_MS)
                .setTriggerContentMaxDelay(MAX_DELAY_MS)
                .build()

            scheduler(context).schedule(job)
        }

        private fun scheduler(context: Context) = context.getSystemService(JobScheduler::class.java)
    }
}
