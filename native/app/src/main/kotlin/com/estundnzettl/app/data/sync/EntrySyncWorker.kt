package com.estundnzettl.app.data.sync

import android.content.Context
import androidx.work.*
import com.estundnzettl.app.EStundnzettlApp
import java.util.concurrent.TimeUnit

internal interface EntrySyncSchedule {
    fun request(context: Context, afterEdit: Boolean = false)
    fun schedule(context: Context)
    fun cancel(context: Context)
}

/** No service, exact alarm, wake lock or push subscription. Android may defer all work. */
class EntrySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as EStundnzettlApp).entrySync
        return if (!sync.runOnce() && runAttemptCount < 4) Result.retry() else Result.success()
    }

    companion object : EntrySyncSchedule {
        private const val PREFIX = "zettl-entry-sync-"
        private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        override fun request(context: Context, afterEdit: Boolean) {
            val work = OneTimeWorkRequestBuilder<EntrySyncWorker>().setConstraints(connected)
                .setInitialDelay(if (afterEdit) 12L else 0L, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                PREFIX + if (afterEdit) "edit" else "open",
                if (afterEdit) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, work,
            )
        }

        override fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<EntrySyncWorker>(6, TimeUnit.HOURS, 2, TimeUnit.HOURS)
                .setConstraints(connected).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PREFIX + "pull", ExistingPeriodicWorkPolicy.KEEP, work)
        }

        override fun cancel(context: Context) {
            val wm = WorkManager.getInstance(context)
            listOf("edit", "open", "pull").forEach { wm.cancelUniqueWork(PREFIX + it) }
        }
    }
}
