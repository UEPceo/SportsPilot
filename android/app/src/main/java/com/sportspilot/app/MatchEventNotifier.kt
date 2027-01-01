package com.sportspilot.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject

/** Informational alerts derived only from newly persisted Bwin scoreboard states. */
object MatchEventAlertClassifier {
    fun message(previous: InPlayEventStateRecord?, current: InPlayEventStateRecord): String? {
        if (previous == null || previous.eventId != current.eventId) return null
        val scoreChanged = previous.homeScore != null && previous.awayScore != null &&
            current.homeScore != null && current.awayScore != null &&
            (previous.homeScore != current.homeScore || previous.awayScore != current.awayScore)
        if (scoreChanged) {
            return "Marcador actualizado: ${current.homeScore}-${current.awayScore}" +
                (current.minute?.let { " · minuto $it" } ?: "")
        }
        if (previous.phase != current.phase) {
            val phase = when (current.phase) {
                "first_half" -> "Primera parte"
                "half_time" -> "Descanso"
                "second_half" -> "Segunda parte"
                "extra_time" -> "Prórroga"
                "break" -> "Pausa"
                "finished" -> "Partido finalizado"
                "suspended" -> "Partido suspendido"
                else -> "Partido en directo"
            }
            return phase + (current.homeScore?.let { home ->
                current.awayScore?.let { away -> " · $home-$away" }
            } ?: "")
        }
        return null
    }
}

object MatchEventNotifier {
    private const val CHANNEL_ID = "sportspilot_match_events_v1"

    fun publish(
        context: Context,
        previous: InPlayEventStateRecord?,
        current: InPlayEventStateRecord,
        fixtureRawJson: String? = null
    ) {
        val message = MatchEventAlertClassifier.message(previous, current) ?: return
        val fixtureName = fixtureRawJson?.let { raw ->
            runCatching { JSONObject(raw).optString("name").trim() }.getOrNull()
        }?.takeIf { it.isNotBlank() } ?: "Partido en directo"
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Alertas de partidos", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "Cambios de marcador y fase detectados por el monitor en directo." }
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            Notification.Builder(context).setPriority(Notification.PRIORITY_DEFAULT)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("SportsPilot · $fixtureName")
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        val notificationId = current.stateEvidenceId.take(7).toLongOrNull(16)?.toInt()
            ?: current.stateEvidenceId.hashCode()
        manager.notify(notificationId, notification)
    }
}
