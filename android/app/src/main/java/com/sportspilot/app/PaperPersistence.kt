package com.sportspilot.app

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "paper_runtime_account")
data class PaperRuntimeAccountRecord(
    @PrimaryKey val runtimeId: String = "primary",
    val initialBankroll: Double,
    val bankrollBalance: Double,
    val totalExposure: Double,
    val updatedAtMs: Long
)
@Entity(tableName = "paper_circuit_state")
data class PaperCircuitStateRecord(
    @PrimaryKey val runtimeId: String = "primary",
    val isTripped: Boolean,
    val reason: String,
    val updatedAtMs: Long,
    val rearmedAtMs: Long?
)
@Entity(tableName = "paper_exposure", primaryKeys = ["scopeType", "scopeId"])
data class PaperExposureRecord(val scopeType: String, val scopeId: String, val amount: Double, val updatedAtMs: Long)
@Entity(tableName = "paper_decisions", indices = [Index(value = ["predictionId"]), Index(value = ["createdAtMs"])])
data class PaperDecisionRecord(
    @PrimaryKey val idempotencyKey: String,
    val runtimeId: String = "primary",
    val predictionId: String,
    val quoteKey: String,
    val eventId: String,
    val sportId: String,
    val marketId: String,
    val selectionId: String,
    val bookmakerId: String,
    val riskGroupId: String,
    val fairProbability: Double,
    val modelProbability: Double,
    val marketEdge: Double,
    val executableOdds: Double,
    val netEv: Double,
    val stake: Double,
    val quoteAgeMs: Long,
    val quoteToPreflightLatencyMs: Long,
    val status: String,
    val createdAtMs: Long,
    val settledAtMs: Long? = null
)
@Entity(tableName = "paper_settlements", indices = [Index(value = ["decisionKey"], unique = true)])
data class PaperSettlementRecord(
    @PrimaryKey val idempotencyKey: String,
    val decisionKey: String,
    val outcome: String,
    val grossReturn: Double,
    val settledAtMs: Long,
    val resultSourceId: String?
)

@Entity(tableName = "paper_ledger_entries", indices = [Index(value = ["idempotencyKey"], unique = true), Index(value = ["betId"])])
data class PaperLedgerEntryRecord(
    @PrimaryKey val entryId: String,
    val idempotencyKey: String,
    val betId: String,
    val kind: String,
    val amount: Double,
    val balanceAfter: Double = 0.0,
    val createdAtMs: Long
)
data class PaperReservationLimits(
    val maxTotalExposure: Double, val maxEventExposure: Double, val maxSportExposure: Double,
    val maxMarketExposure: Double, val maxBookmakerExposure: Double, val maxRiskGroupExposure: Double,
    val maxQuoteAgeMs: Long, val maxRequestLatencyMs: Long
)
internal fun Double?.orZero(): Double = this ?: 0.0
