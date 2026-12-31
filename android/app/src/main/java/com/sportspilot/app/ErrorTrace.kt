package com.sportspilot.app

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.security.MessageDigest

@Entity(tableName = "runtime_errors", indices = [Index(value = ["lastSeenAtMs"]), Index(value = ["resolvedAtMs"])])
data class RuntimeErrorRecord(
    @PrimaryKey val fingerprint: String,
    val component: String,
    val operation: String,
    val errorCode: String,
    val severity: String,
    val retryable: Boolean,
    val safeMessage: String,
    val firstSeenAtMs: Long,
    val lastSeenAtMs: Long,
    val occurrences: Int,
    val correlationId: String,
    val stackDigest: String?,
    val contextJson: String,
    val resolvedAtMs: Long?
)

class ErrorTraceRepository(private val dao: SportsPilotDao) {
    suspend fun record(
        component: String, operation: String, errorCode: String, severity: String,
        retryable: Boolean, safeMessage: String, nowMs: Long, correlationId: String,
        stackDigest: String? = null, contextJson: String = "{}"
    ): String? {
        if (component.isBlank() || operation.isBlank() || errorCode.isBlank() ||
            nowMs <= 0L || correlationId.isBlank()
        ) return null
        val safeComponent = component.take(64)
        val safeOperation = operation.take(64)
        val safeCode = errorCode.take(96)
        val safeSeverity = severity.takeIf { it in setOf("debug", "info", "warning", "error", "critical") } ?: "error"
        val safeMessageValue = safeMessage.replace(Regex("[\\r\\n\\t]"), " ").take(240)
        val fingerprint = digest(listOf(safeComponent, safeOperation, safeCode, stackDigest.orEmpty()).joinToString("|"))
        val previous = dao.runtimeError(fingerprint)
        dao.upsertRuntimeError(
            RuntimeErrorRecord(
                fingerprint, safeComponent, safeOperation, safeCode, safeSeverity, retryable,
                safeMessageValue, previous?.firstSeenAtMs ?: nowMs, nowMs,
                (previous?.occurrences ?: 0) + 1, correlationId.take(96), stackDigest,
                contextJson.take(1024), null
            )
        )
        return fingerprint
    }

    suspend fun resolve(fingerprint: String, nowMs: Long): Boolean =
        fingerprint.matches(Regex("^[a-f0-9]{64}$")) && nowMs > 0L &&
            dao.resolveRuntimeError(fingerprint, nowMs) == 1

    companion object {
        fun stackDigest(error: Throwable): String = digest(error.stackTraceToString().take(16_384))
        fun digest(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
