package com.sportspilot.app

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 -> v2: append-only model identity/evidence and prediction provenance.
 * Existing sports/fixture/market/quote rows are preserved unchanged.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS model_registry (
                modelId TEXT NOT NULL,
                modelVersion TEXT NOT NULL,
                sportId TEXT NOT NULL,
                marketId TEXT NOT NULL,
                status TEXT NOT NULL,
                trainedThroughMs INTEGER NOT NULL,
                oosStartMs INTEGER NOT NULL,
                oosEndMs INTEGER NOT NULL,
                oosSampleCount INTEGER NOT NULL,
                brierScore REAL NOT NULL,
                expectedCalibrationError REAL NOT NULL,
                netYieldLower95 REAL NOT NULL,
                validationReportSha256 TEXT NOT NULL,
                validationReportJson TEXT NOT NULL,
                registeredAtMs INTEGER NOT NULL,
                approvedAtMs INTEGER,
                revokedAtMs INTEGER,
                PRIMARY KEY(modelId, modelVersion)
            )"""
        )
        db.execSQL(
            """CREATE INDEX IF NOT EXISTS index_model_registry_sportId_marketId_status
                ON model_registry(sportId, marketId, status)"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS feature_snapshots (
                snapshotSha256 TEXT NOT NULL,
                eventId TEXT NOT NULL,
                sportId TEXT NOT NULL,
                marketId TEXT NOT NULL,
                asOfMs INTEGER NOT NULL,
                capturedAtMs INTEGER NOT NULL,
                sourceIdsJson TEXT NOT NULL,
                featuresJson TEXT NOT NULL,
                PRIMARY KEY(snapshotSha256)
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_feature_snapshots_eventId_sportId_marketId ON feature_snapshots(eventId, sportId, marketId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_feature_snapshots_asOfMs ON feature_snapshots(asOfMs)")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS predictions (
                predictionId TEXT NOT NULL,
                eventId TEXT NOT NULL,
                sportId TEXT NOT NULL,
                marketId TEXT NOT NULL,
                providerMarketId TEXT NOT NULL,
                selectionId TEXT NOT NULL,
                bookmakerId TEXT NOT NULL,
                modelId TEXT NOT NULL,
                modelVersion TEXT NOT NULL,
                probability REAL NOT NULL,
                standardError REAL NOT NULL,
                uncertaintyZ REAL NOT NULL,
                featureSnapshotSha256 TEXT NOT NULL,
                createdAtMs INTEGER NOT NULL,
                quoteKey TEXT NOT NULL,
                PRIMARY KEY(predictionId),
                FOREIGN KEY(modelId, modelVersion)
                    REFERENCES model_registry(modelId, modelVersion)
                    ON UPDATE NO ACTION ON DELETE NO ACTION,
                FOREIGN KEY(featureSnapshotSha256)
                    REFERENCES feature_snapshots(snapshotSha256)
                    ON UPDATE NO ACTION ON DELETE NO ACTION
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_predictions_eventId_marketId ON predictions(eventId, marketId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_predictions_modelId_modelVersion ON predictions(modelId, modelVersion)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_predictions_quoteKey ON predictions(quoteKey)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_predictions_featureSnapshotSha256 ON predictions(featureSnapshotSha256)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_predictions_createdAtMs ON predictions(createdAtMs)")
    }
}
