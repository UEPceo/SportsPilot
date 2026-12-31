package com.sportspilot.app

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE current_quotes ADD COLUMN sourceId TEXT NOT NULL DEFAULT 'bwin'")
        db.execSQL("ALTER TABLE quote_snapshots ADD COLUMN sourceId TEXT NOT NULL DEFAULT 'bwin'")
        db.execSQL("ALTER TABLE current_quotes ADD COLUMN referenceEligible INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE quote_snapshots ADD COLUMN referenceEligible INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS paper_runtime_account (runtimeId TEXT NOT NULL, initialBankroll REAL NOT NULL, bankrollBalance REAL NOT NULL, totalExposure REAL NOT NULL, updatedAtMs INTEGER NOT NULL, PRIMARY KEY(runtimeId))")
        db.execSQL("CREATE TABLE IF NOT EXISTS paper_circuit_state (runtimeId TEXT NOT NULL, isTripped INTEGER NOT NULL, reason TEXT NOT NULL, updatedAtMs INTEGER NOT NULL, rearmedAtMs INTEGER, PRIMARY KEY(runtimeId))")
        db.execSQL("CREATE TABLE IF NOT EXISTS paper_exposure (scopeType TEXT NOT NULL, scopeId TEXT NOT NULL, amount REAL NOT NULL, updatedAtMs INTEGER NOT NULL, PRIMARY KEY(scopeType, scopeId))")
        db.execSQL("CREATE TABLE IF NOT EXISTS paper_decisions (idempotencyKey TEXT NOT NULL, runtimeId TEXT NOT NULL, predictionId TEXT NOT NULL, quoteKey TEXT NOT NULL, eventId TEXT NOT NULL, sportId TEXT NOT NULL, marketId TEXT NOT NULL, selectionId TEXT NOT NULL, bookmakerId TEXT NOT NULL, riskGroupId TEXT NOT NULL, fairProbability REAL NOT NULL, modelProbability REAL NOT NULL, marketEdge REAL NOT NULL, executableOdds REAL NOT NULL, netEv REAL NOT NULL, stake REAL NOT NULL, quoteAgeMs INTEGER NOT NULL, quoteToPreflightLatencyMs INTEGER NOT NULL, status TEXT NOT NULL, createdAtMs INTEGER NOT NULL, PRIMARY KEY(idempotencyKey))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_decisions_predictionId ON paper_decisions(predictionId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_decisions_createdAtMs ON paper_decisions(createdAtMs)")
        db.execSQL("CREATE TABLE IF NOT EXISTS paper_ledger_entries (entryId TEXT NOT NULL, idempotencyKey TEXT NOT NULL, betId TEXT NOT NULL, kind TEXT NOT NULL, amount REAL NOT NULL, balanceAfter REAL NOT NULL, createdAtMs INTEGER NOT NULL, PRIMARY KEY(entryId))")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_paper_ledger_entries_idempotencyKey ON paper_ledger_entries(idempotencyKey)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_paper_ledger_entries_betId ON paper_ledger_entries(betId)")
    }
}

 
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE paper_decisions ADD COLUMN settledAtMs INTEGER")
        db.execSQL("CREATE TABLE IF NOT EXISTS paper_settlements (idempotencyKey TEXT NOT NULL, decisionKey TEXT NOT NULL, outcome TEXT NOT NULL, grossReturn REAL NOT NULL, settledAtMs INTEGER NOT NULL, PRIMARY KEY(idempotencyKey))")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_paper_settlements_decisionKey ON paper_settlements(decisionKey)")
    }
}


val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS runtime_errors (fingerprint TEXT NOT NULL, component TEXT NOT NULL, operation TEXT NOT NULL, errorCode TEXT NOT NULL, severity TEXT NOT NULL, retryable INTEGER NOT NULL, safeMessage TEXT NOT NULL, firstSeenAtMs INTEGER NOT NULL, lastSeenAtMs INTEGER NOT NULL, occurrences INTEGER NOT NULL, correlationId TEXT NOT NULL, stackDigest TEXT, contextJson TEXT NOT NULL, resolvedAtMs INTEGER, PRIMARY KEY(fingerprint))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_runtime_errors_lastSeenAtMs ON runtime_errors(lastSeenAtMs)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_runtime_errors_resolvedAtMs ON runtime_errors(resolvedAtMs)")
    }
}


val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE paper_settlements ADD COLUMN resultSourceId TEXT")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE model_registry ADD COLUMN modelKind TEXT NOT NULL DEFAULT 'pre_match'")
        db.execSQL("CREATE TABLE IF NOT EXISTS in_play_event_states (stateEvidenceId TEXT NOT NULL, eventId TEXT NOT NULL, sportId TEXT NOT NULL, sourceId TEXT NOT NULL, sourceEventId TEXT NOT NULL, eventSequence INTEGER NOT NULL, observedAtMs INTEGER NOT NULL, receivedAtMs INTEGER NOT NULL, phase TEXT NOT NULL, minute INTEGER NOT NULL, homeScore INTEGER NOT NULL, awayScore INTEGER NOT NULL, homeRedCards INTEGER NOT NULL, awayRedCards INTEGER NOT NULL, evidenceJson TEXT NOT NULL, PRIMARY KEY(stateEvidenceId))")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_in_play_event_states_eventId_eventSequence ON in_play_event_states(eventId, eventSequence)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_in_play_event_states_observedAtMs ON in_play_event_states(observedAtMs)")
        db.execSQL("CREATE TABLE IF NOT EXISTS in_play_predictions (predictionId TEXT NOT NULL, positionId TEXT NOT NULL, eventId TEXT NOT NULL, sportId TEXT NOT NULL, marketId TEXT NOT NULL, selectionId TEXT NOT NULL, modelId TEXT NOT NULL, modelVersion TEXT NOT NULL, eventSequence INTEGER NOT NULL, stateEvidenceId TEXT NOT NULL, probability REAL NOT NULL, standardError REAL NOT NULL, predictedAtMs INTEGER NOT NULL, PRIMARY KEY(predictionId), FOREIGN KEY(modelId, modelVersion) REFERENCES model_registry(modelId, modelVersion) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(stateEvidenceId) REFERENCES in_play_event_states(stateEvidenceId) ON UPDATE NO ACTION ON DELETE NO ACTION)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_in_play_predictions_positionId_eventSequence ON in_play_predictions(positionId, eventSequence)")
        db.execSQL("CREATE TABLE IF NOT EXISTS in_play_decisions (idempotencyKey TEXT NOT NULL, positionId TEXT NOT NULL, eventId TEXT NOT NULL, eventSequence INTEGER NOT NULL, stateEvidenceId TEXT NOT NULL, predictionId TEXT NOT NULL, modelId TEXT NOT NULL, modelVersion TEXT NOT NULL, actionJson TEXT NOT NULL, createdAtMs INTEGER NOT NULL, PRIMARY KEY(idempotencyKey))")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_in_play_decisions_eventId_createdAtMs ON in_play_decisions(eventId, createdAtMs)")
    }
}
