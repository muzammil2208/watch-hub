package com.watchhub.app.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.watchhub.app.data.HealthRepository
import com.watchhub.app.data.HealthSnapshot
import com.watchhub.app.data.SnapshotStore
import com.watchhub.app.widget.WidgetState
import java.util.concurrent.TimeUnit

/** Reads Health Connect, stores the snapshot and redraws every widget. */
object Refresher {
    suspend fun refresh(context: Context): HealthSnapshot? {
        if (!HealthRepository.isAvailable(context)) return null
        val repo = HealthRepository(context)
        val granted = runCatching { repo.grantedPermissions() }.getOrDefault(emptySet())
        if (granted.none { it in HealthRepository.READ_PERMISSIONS }) return null

        val snapshot = repo.readSnapshot(
            watchOnly = SnapshotStore.watchOnly(context),
            stepsGoal = SnapshotStore.stepsGoal(context),
        )
        SnapshotStore.save(context, snapshot)
        updateWidgets(context)
        return snapshot
    }

    suspend fun updateWidgets(context: Context) {
        WidgetState.pushAll(context, SnapshotStore.load(context))
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        Refresher.refresh(applicationContext)
        Result.success()
    } catch (e: Exception) {
        Log.w("WatchHub", "Background refresh failed", e)
        Result.retry()
    }

    companion object {
        private const val PERIODIC = "watch_hub_periodic"
        private const val NOW = "watch_hub_now"

        /** Every 15 minutes, the shortest interval Android allows for background work. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun runNow(context: Context) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SyncWorker>().build())
        }
    }
}
