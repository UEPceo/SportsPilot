package com.sportspilot.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class PaperMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val dao = SportsPilotDatabase.get(applicationContext).dao()
        return try {
            val report = PaperReconciliationRepository(dao, ErrorTraceRepository(dao))
                .reconcile(System.currentTimeMillis())
            if (report == null || report.consistent) Result.success() else Result.failure()
        } catch (error: Exception) {
            ErrorTraceRepository(dao).record(
                component = "paper_maintenance",
                operation = "doWork",
                errorCode = "paper_reconciliation_worker_failed",
                severity = "critical",
                retryable = true,
                safeMessage = "PAPER reconciliation worker failed: " + error.javaClass.simpleName,
                nowMs = System.currentTimeMillis(),
                correlationId = "paper-maintenance-" + id,
                stackDigest = ErrorTraceRepository.stackDigest(error)
            )
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK = "sportspilot-paper-reconciliation"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<PaperMaintenanceWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }

        fun runOnce(context: Context) {
            val request = androidx.work.OneTimeWorkRequestBuilder<PaperMaintenanceWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
