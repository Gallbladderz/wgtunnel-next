package com.zaneschepke.wireguardautotunnel.core.worker

import android.content.Context
import androidx.core.os.UserManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.zaneschepke.wireguardautotunnel.core.geoRoutingAvailable
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAsset
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import timber.log.Timber

internal class DatAutoUpdateWorker(
    context: Context,
    params: WorkerParameters,
    private val manager: DatAssetManager,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!geoRoutingAvailable || !UserManagerCompat.isUserUnlocked(applicationContext)) {
            return Result.success()
        }
        val id = inputData.getString(ASSET_ID) ?: return Result.success()
        val revision = inputData.getString(REVISION) ?: return Result.success()
        return try {
            manager.updateAutomatically(id, revision)
            Result.success()
        } catch (failure: DatException) {
            val temporary = failure.code in setOf(DatError.NetworkUnavailable, DatError.Timeout, DatError.Conflict) ||
                failure.httpStatus in listOf(429, 500, 502, 503, 504)
            // Complete this period on permanent errors or after one deferred attempt.
            if (temporary && runAttemptCount == 0) Result.retry() else Result.success()
        }
    }

    companion object {
        internal const val ASSET_ID = "assetId"
        internal const val REVISION = "scheduleRevision"
    }
}

internal class DatAutoUpdateScheduler(private val work: WorkManager) {
    private data class Schedule(
        val id: String,
        val revision: String,
        val hours: Int,
        val unmetered: Boolean,
    )

    suspend fun observe(manager: DatAssetManager) {
        manager.catalogChanges.map { schedules(manager.assets().map { it.asset }) }
            .distinctUntilChanged()
            .map { reconcile(it) }
            .retryWhen { failure, _ ->
                if (failure !is Exception) return@retryWhen false
                Timber.w("DAT scheduling failed")
                delay(30_000)
                true
            }
            .collect {}
    }

    internal suspend fun synchronize(assets: List<DatAsset>) = reconcile(schedules(assets))

    private fun schedules(assets: List<DatAsset>): Map<String, Schedule> = assets.mapNotNull { asset ->
        asset.automaticRevision?.let { revision ->
            val schedule = Schedule(asset.id, revision, asset.policy.intervalHours, asset.policy.unmeteredOnly)
            name(asset.id) to schedule
        }
    }.toMap()

    private suspend fun reconcile(schedules: Map<String, Schedule>) {
        val existing = work.getWorkInfosByTagFlow(TAG).first()
            .filterNot { it.state.isFinished }
            .mapNotNull { info ->
                info.tags.firstOrNull { it.startsWith(NAME_PREFIX) }?.let { it to info }
            }.toMap()
        for (uniqueName in existing.keys - schedules.keys) work.cancelUniqueWork(uniqueName).await()
        for ((uniqueName, schedule) in schedules) {
            val revisionTag = "$REVISION_PREFIX${schedule.revision}"
            if (existing[uniqueName]?.tags?.contains(revisionTag) == true) continue
            val request = PeriodicWorkRequestBuilder<DatAutoUpdateWorker>(schedule.hours.toLong(), TimeUnit.HOURS)
                .setInputData(workDataOf(
                    DatAutoUpdateWorker.ASSET_ID to schedule.id,
                    DatAutoUpdateWorker.REVISION to schedule.revision,
                ))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(
                    if (schedule.unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED,
                ).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .addTag(TAG)
                .addTag(uniqueName)
                .addTag(revisionTag)
                .build()
            work.enqueueUniquePeriodicWork(uniqueName, ExistingPeriodicWorkPolicy.UPDATE, request).await()
        }
    }

    companion object {
        internal const val TAG = "geo-dat-auto-update"
        private const val NAME_PREFIX = "geo-dat-asset:"
        private const val REVISION_PREFIX = "geo-dat-revision:"
        internal fun name(id: String) = "$NAME_PREFIX$id"
    }
}
