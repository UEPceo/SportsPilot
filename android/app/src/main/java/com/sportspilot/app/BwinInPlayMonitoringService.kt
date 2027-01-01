package com.sportspilot.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * User-started foreground capture loop. It obeys Bwin's 2s per-sport/endpoint
 * minimum cadence and the client's global request limiter. It captures data only:
 * an approved in-play model is still required before recommendations are produced.
 */
class BwinInPlayMonitoringService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (monitorJob?.isActive != true) monitorJob = serviceScope.launch { monitorLoop() }
        return START_NOT_STICKY
    }

    private suspend fun monitorLoop() {
        val credentials = BwinCredentialStore.load(this)
        if (credentials == null || !BwinCredentialStore.isEntainApprovalConfirmed(this)) {
            stopSelf()
            return
        }
        val dao = SportsPilotDatabase.get(this).dao()
        val client = BwinSportsApiClient(this)
        val stateRepository = InPlayEventStateRepository(dao)
        val fixtureCursors = mutableMapOf<String, String>()
        val scoreboardCursors = mutableMapOf<String, String>()
        val blockedSports = mutableSetOf<String>()
        val startedAt = System.currentTimeMillis()
        try {
            val sports = client.getSports().items.mapNotNull { item ->
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = item.optString("name").ifBlank { item.optString("englishName", id) }
                id to name
            }
            if (sports.isEmpty()) {
                recordError(dao, "bwin_live_sports_empty", startedAt)
                stopSelf()
                return
            }
            while (serviceScope.isActive) {
                for ((sportId, sportName) in sports) {
                    if (!serviceScope.isActive || sportId in blockedSports) continue
                    val correlation = "bwin-inplay-$sportId-" + System.currentTimeMillis()
                    try {
                        val fixtures = client.getFixtures(
                            sportId = sportId,
                            inPlay = true,
                            onlyMainMarkets = false,
                            nextUrl = fixtureCursors[sportId]
                        )
                        val fixtureNext = fixtures.nextUrl
                        if (fixtureNext.isNullOrBlank()) {
                            blockedSports += sportId
                            recordError(dao, "bwin_inplay_fixture_cursor_missing", System.currentTimeMillis(), correlation)
                            continue
                        }
                        fixtureCursors[sportId] = fixtureNext
                        val receivedAt = System.currentTimeMillis()
                        val normalized = BwinPageNormalizer.normalize(sportId, fixtures.items, receivedAt)
                        ExecutionQuoteMirror.persist(this@BwinInPlayMonitoringService, normalized.quotes)
                        dao.persistPage(
                            sport = SportRecord(sportId, sportName, receivedAt),
                            fixtures = normalized.fixtures,
                            markets = normalized.markets,
                            quotes = normalized.quotes,
                            snapshots = normalized.snapshots,
                            state = ProviderSyncState(
                                sportId = "inplay:$sportId",
                                nextUrl = fixtureNext,
                                lastSuccessfulSyncAtMs = receivedAt,
                                lastAttemptAtMs = receivedAt,
                                consecutiveFailures = 0
                            )
                        )
                        val scoreboards = client.getScoreboards(
                            sportId = sportId,
                            nextUrl = scoreboardCursors[sportId]
                        )
                        val scoreboardNext = scoreboards.nextUrl
                        if (scoreboardNext.isNullOrBlank()) {
                            blockedSports += sportId
                            recordError(dao, "bwin_scoreboard_cursor_missing", System.currentTimeMillis(), correlation)
                            continue
                        }
                        scoreboardCursors[sportId] = scoreboardNext
                        val captureAt = System.currentTimeMillis()
                        BwinScoreboardNormalizer.normalize(sportId, scoreboards.items, captureAt).forEach { input ->
                            val previous = dao.latestInPlayEventState(input.eventId)
                            when (val result = stateRepository.ingest(input)) {
                                is InPlayIngestResult.Stored -> {
                                    val current = dao.inPlayEventStateByEvidenceId(result.stateEvidenceId)
                                    if (current != null) {
                                        val fixtureJson = dao.fixtureById(current.eventId)?.rawJson
                                        MatchEventNotifier.publish(
                                            this@BwinInPlayMonitoringService,
                                            previous,
                                            current,
                                            fixtureJson
                                        )
                                    }
                                }
                                is InPlayIngestResult.Rejected -> recordError(
                                    dao, "inplay_state_" + result.reason, captureAt, correlation
                                )
                                InPlayIngestResult.Duplicate -> Unit
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: BwinApiException) {
                        ErrorTraceRepository(dao).record(
                            component = "bwin_inplay_monitor",
                            operation = "poll_sport",
                            errorCode = if (error.retryable) "bwin_inplay_api_retryable" else "bwin_inplay_api_permanent",
                            severity = if (error.retryable) "warning" else "critical",
                            retryable = error.retryable,
                            safeMessage = "Bwin in-play API request failed; response details intentionally omitted.",
                            nowMs = System.currentTimeMillis(),
                            correlationId = correlation
                        )
                        if (!error.retryable) {
                            stopSelf()
                            return
                        }
                    } catch (error: Exception) {
                        ErrorTraceRepository(dao).record(
                            component = "bwin_inplay_monitor",
                            operation = "poll_sport",
                            errorCode = "bwin_inplay_poll_failed",
                            severity = "warning",
                            retryable = true,
                            safeMessage = "In-play polling failed for one sport; no action was executed.",
                            nowMs = System.currentTimeMillis(),
                            correlationId = correlation,
                            stackDigest = ErrorTraceRepository.stackDigest(error)
                        )
                    }
                }
                if (blockedSports.size == sports.size) {
                    recordError(dao, "bwin_inplay_all_sports_blocked", System.currentTimeMillis())
                    stopSelf()
                    return
                }
                delay(250L)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ErrorTraceRepository(dao).record(
                component = "bwin_inplay_monitor",
                operation = "monitor_loop",
                errorCode = "bwin_inplay_monitor_failed",
                severity = "critical",
                retryable = true,
                safeMessage = "The live monitor stopped after a provider or runtime failure.",
                nowMs = System.currentTimeMillis(),
                correlationId = "bwin-inplay-" + startedAt,
                stackDigest = ErrorTraceRepository.stackDigest(error)
            )
            stopSelf()
        }
    }

    private suspend fun recordError(
        dao: SportsPilotDao,
        code: String,
        nowMs: Long,
        correlation: String = "bwin-inplay-" + nowMs
    ) {
        ErrorTraceRepository(dao).record(
            component = "bwin_inplay_monitor",
            operation = "poll",
            errorCode = code,
            severity = "warning",
            retryable = true,
            safeMessage = "The live provider snapshot could not be advanced safely.",
            nowMs = nowMs,
            correlationId = correlation
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "SportsPilot In-Play", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, BwinInPlayMonitoringService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this, 7302, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openPending = PendingIntent.getActivity(
            this, 7303, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("SportsPilot In-Play")
                .setContentText("Capturando cuotas y estado de eventos en directo")
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setOngoing(true)
                .setContentIntent(openPending)
                .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "Detener", stopPending).build())
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("SportsPilot In-Play")
                .setContentText("Capturando eventos en directo")
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setOngoing(true)
                .setContentIntent(openPending)
                .build()
        }
    }

    override fun onDestroy() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, false).apply()
        monitorJob?.cancel()
        serviceScope.cancel()
        if (BwinCredentialStore.load(this) != null &&
            BwinCredentialStore.isEntainApprovalConfirmed(this)
        ) {
            BwinIngestionWorker.schedulePeriodic(this)
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "sportspilot-inplay"
        private const val NOTIFICATION_ID = 7301
        private const val PREFS = "sportspilot_inplay_monitor"
        private const val KEY_ACTIVE = "active"
        private const val ACTION_START = "com.sportspilot.app.action.START_INPLAY"
        private const val ACTION_STOP = "com.sportspilot.app.action.STOP_INPLAY"

        fun isActive(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ACTIVE, false)

        fun start(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, true).apply()
            BwinIngestionWorker.cancel(context)
            val intent = Intent(context, BwinInPlayMonitoringService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ACTIVE, false).apply()
            context.stopService(Intent(context, BwinInPlayMonitoringService::class.java))
        }
    }
}
