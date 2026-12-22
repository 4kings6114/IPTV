package io.github.fourkings6114.iptv.catchup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import io.github.fourkings6114.iptv.data.CatchupQueueEntry
import io.github.fourkings6114.iptv.data.CatchupQueuePolicy
import java.util.concurrent.TimeUnit

/** Schedules a network-constrained availability check shortly after the programme ends. */
object CatchupQueueScheduler {
    const val EXTRA_OPEN_QUEUE = "open_catchup_queue"
    private const val WORK_PREFIX = "catchup_availability_"
    private const val INPUT_ENTRY_ID = "catchup_entry_id"

    fun schedule(context: Context, entry: CatchupQueueEntry, nowMs: Long = System.currentTimeMillis()) {
        val request = OneTimeWorkRequestBuilder<CatchupAvailabilityWorker>()
            .setInputData(workDataOf(INPUT_ENTRY_ID to entry.id))
            .setInitialDelay(CatchupQueuePolicy.initialDelayMs(entry.stopMs, nowMs), TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            workName(entry.id),
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancel(context: Context, entryId: String) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(workName(entryId))
    }

    fun workName(entryId: String): String = WORK_PREFIX + entryId

    internal fun inputEntryIdKey(): String = INPUT_ENTRY_ID
}
