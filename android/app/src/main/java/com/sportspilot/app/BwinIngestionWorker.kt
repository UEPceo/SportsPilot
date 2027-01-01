package com.sportspilot.app

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.BackoffPolicy
import java.util.concurrent.TimeUnit

class BwinIngestionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (BwinInPlayMonitoringService.isActive(applicationContext)) return Result.success()
        if (BwinCredentialStore.load(applicationContext) == null ||
            !BwinCredentialStore.isEntainApprovalConfirmed(applicationContext)
        ) return Result.failure()

        val database = SportsPilotDatabase.get(applicationContext)
        val dao = database.dao()
        val client = BwinSportsApiClient(applicationContext)
        val attemptedAt = System.currentTimeMillis()
        return try {
            val sports = client.getSports().items
            if (sports.isEmpty()) return Result.retry()
            for (sport in sports) {
                if (isStopped) return Result.retry()
                if (BwinInPlayMonitoringService.isActive(applicationContext)) return Result.success()
                val sportId = sport.optString("id")
                if (sportId.isBlank()) continue
                val sportName = sport.optString("name").ifBlank { sport.optString("englishName", sportId) }
                var cursor = dao.syncState(sportId)?.nextUrl
                var pages = 0
                var completed = false
                do {
                    if (isStopped) return Result.retry()
                    if (BwinInPlayMonitoringService.isActive(applicationContext)) return Result.success()
                    val page = client.getFixtures(
                        sportId = sportId,
                        onlyMainMarkets = false,
                        nextUrl = cursor
                    )
                    val receivedAt = System.currentTimeMillis()
                    val normalized = BwinPageNormalizer.normalize(sportId, page.items, receivedAt)
                    val nextCursor = page.nextUrl
                    val old = dao.syncState(sportId)
                    ExecutionQuoteMirror.persist(applicationContext, normalized.quotes)
                    dao.persistPage(
                        sport = SportRecord(sportId, sportName, receivedAt),
                        fixtures = normalized.fixtures,
                        markets = normalized.markets,
                        quotes = normalized.quotes,
                        snapshots = normalized.snapshots,
                        state = ProviderSyncState(
                            sportId = sportId,
                            nextUrl = nextCursor,
                            lastSuccessfulSyncAtMs = if (nextCursor == null) receivedAt else old?.lastSuccessfulSyncAtMs,
                            lastAttemptAtMs = receivedAt,
                            consecutiveFailures = 0
                        )
                    )
                    cursor = nextCursor
                    pages += 1
                    completed = nextCursor == null
                } while (!completed && pages < MAX_PAGES_PER_SPORT)

                if (!completed) return Result.retry()
            }
            Result.success()
        } catch (error: BwinApiException) {
            ErrorTraceRepository(dao).record(
                component = "bwin_ingestion",
                operation = "doWork",
                errorCode = if (error.retryable) "bwin_api_retryable" else "bwin_api_permanent",
                severity = if (error.retryable) "warning" else "error",
                retryable = error.retryable,
                safeMessage = "Bwin provider request failed; response details intentionally omitted.",
                nowMs = System.currentTimeMillis(),
                correlationId = "bwin-$attemptedAt"
            )
            if (error.retryable) Result.retry() else Result.failure()
        } catch (error: Exception) {
            ErrorTraceRepository(dao).record(
                component = "bwin_ingestion",
                operation = "doWork",
                errorCode = "bwin_ingestion_unhandled",
                severity = "error",
                retryable = true,
                safeMessage = "Unhandled ingestion failure: " + error.javaClass.simpleName,
                nowMs = System.currentTimeMillis(),
                correlationId = "bwin-$attemptedAt",
                stackDigest = ErrorTraceRepository.stackDigest(error)
            )
            Result.retry()
        }
    }

    companion object {
        private const val MAX_PAGES_PER_SPORT = 50
        const val UNIQUE_PERIODIC_WORK = "sportspilot-bwin-ingestion"
        const val UNIQUE_ONE_SHOT_WORK = "sportspilot-bwin-ingestion-once"

        fun schedulePeriodic(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<BwinIngestionWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun runOnce(context: Context) {
            val request = OneTimeWorkRequestBuilder<BwinIngestionWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_ONE_SHOT_WORK,
                androidx.work.ExistingWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_PERIODIC_WORK)
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_ONE_SHOT_WORK)
        }
    }
}
