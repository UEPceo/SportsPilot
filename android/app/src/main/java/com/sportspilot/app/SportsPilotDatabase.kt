package com.sportspilot.app

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction

@Entity(tableName = "sports")
data class SportRecord(
    @PrimaryKey val sportId: String,
    val name: String,
    val updatedAtMs: Long
)

@Entity(tableName = "fixtures", indices = [Index("sportId"), Index("lastSeenAtMs")])
data class FixtureRecord(
    @PrimaryKey val fixtureId: String,
    val sportId: String,
    val rawJson: String,
    val lastSeenAtMs: Long
)

@Entity(tableName = "markets", indices = [Index("fixtureId")])
data class MarketRecord(
    @PrimaryKey val marketId: String,
    val fixtureId: String,
    val rawJson: String,
    val lastSeenAtMs: Long
)

@Entity(tableName = "current_quotes", indices = [Index("fixtureId"), Index("selectionId"), Index("lastSeenAtMs")])
data class CurrentQuoteRecord(
    @PrimaryKey val quoteKey: String,
    val fixtureId: String,
    val marketId: String,
    val selectionId: String,
    val priceType: String,
    val decimalOdds: Double,
    val isOpen: Boolean,
    val rawJson: String,
    val lastSeenAtMs: Long,
    val providerTimestampMs: Long?
)

@Entity(tableName = "quote_snapshots", indices = [Index("fixtureId"), Index("selectionId"), Index("receivedAtMs")])
data class QuoteSnapshotRecord(
    @PrimaryKey val snapshotId: String,
    val fixtureId: String,
    val marketId: String,
    val selectionId: String,
    val priceType: String,
    val decimalOdds: Double,
    val receivedAtMs: Long,
    val providerTimestampMs: Long?,
    val rawJson: String
)

@Entity(tableName = "provider_sync_state")
data class ProviderSyncState(
    @PrimaryKey val sportId: String,
    val nextUrl: String?,
    val lastSuccessfulSyncAtMs: Long?,
    val lastAttemptAtMs: Long,
    val consecutiveFailures: Int
)

@Dao
interface SportsPilotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSport(record: SportRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFixture(record: FixtureRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMarket(record: MarketRecord)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCurrentQuote(record: CurrentQuoteRecord)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSnapshotIfNew(record: QuoteSnapshotRecord): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncState(record: ProviderSyncState)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertModel(record: ModelRegistryRecord)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPrediction(record: PredictionRecord)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFeatureSnapshot(record: FeatureSnapshotRecord): Long

    @Query("SELECT * FROM feature_snapshots WHERE snapshotSha256 = :snapshotSha256 LIMIT 1")
    suspend fun featureSnapshot(snapshotSha256: String): FeatureSnapshotRecord?

    @Query("SELECT * FROM model_registry WHERE modelId = :modelId AND modelVersion = :modelVersion LIMIT 1")
    suspend fun model(modelId: String, modelVersion: String): ModelRegistryRecord?

    @Query("SELECT * FROM current_quotes WHERE quoteKey = :quoteKey LIMIT 1")
    suspend fun quote(quoteKey: String): CurrentQuoteRecord?

    @Query(
        """SELECT p.* FROM predictions p
           INNER JOIN model_registry m
             ON m.modelId = p.modelId AND m.modelVersion = p.modelVersion
           INNER JOIN feature_snapshots fs
             ON fs.snapshotSha256 = p.featureSnapshotSha256
           WHERE p.predictionId = :predictionId
             AND fs.eventId = p.eventId
             AND fs.sportId = p.sportId
             AND fs.marketId = p.marketId
             AND fs.asOfMs <= p.createdAtMs
             AND m.status = 'approved'
             AND m.approvedAtMs IS NOT NULL
             AND m.approvedAtMs <= p.createdAtMs"""
    )
    suspend fun eligiblePrediction(predictionId: String): PredictionRecord?

    @Query(
        """UPDATE model_registry SET status = 'approved', approvedAtMs = :approvedAtMs
           WHERE modelId = :modelId AND modelVersion = :modelVersion
             AND status = 'candidate' AND approvedAtMs IS NULL"""
    )
    suspend fun approveCandidate(modelId: String, modelVersion: String, approvedAtMs: Long): Int

    @Query(
        """UPDATE model_registry SET status = 'revoked', revokedAtMs = :revokedAtMs
           WHERE modelId = :modelId AND modelVersion = :modelVersion
             AND status = 'approved'"""
    )
    suspend fun revokeApproved(modelId: String, modelVersion: String, revokedAtMs: Long): Int

    @Transaction
    suspend fun insertPredictionIfApproved(record: PredictionRecord): Boolean {
        val model = model(record.modelId, record.modelVersion) ?: return false
        if (model.status != ModelRegistryRepository.STATUS_APPROVED ||
            model.approvedAtMs == null || model.approvedAtMs > record.createdAtMs ||
            model.sportId != record.sportId || model.marketId != record.marketId ||
            model.trainedThroughMs >= record.createdAtMs
        ) return false
        val quote = quote(record.quoteKey) ?: return false
        if (quote.fixtureId != record.eventId || quote.marketId != record.providerMarketId ||
            quote.selectionId != record.selectionId || !quote.isOpen
        ) return false
        val snapshot = featureSnapshot(record.featureSnapshotSha256) ?: return false
        if (snapshot.eventId != record.eventId || snapshot.sportId != record.sportId ||
            snapshot.marketId != record.marketId || snapshot.asOfMs > record.createdAtMs
        ) return false
        insertPrediction(record)
        return true
    }

    @Query("SELECT * FROM provider_sync_state WHERE sportId = :sportId LIMIT 1")
    suspend fun syncState(sportId: String): ProviderSyncState?

    @Query("SELECT * FROM current_quotes WHERE lastSeenAtMs >= :freshAfterMs ORDER BY lastSeenAtMs DESC")
    suspend fun freshQuotes(freshAfterMs: Long): List<CurrentQuoteRecord>

    @Query("SELECT COUNT(*) FROM fixtures")
    suspend fun fixtureCount(): Int

    @Query("SELECT COUNT(*) FROM current_quotes")
    suspend fun quoteCount(): Int

    @Query("SELECT COUNT(*) FROM quote_snapshots")
    suspend fun snapshotCount(): Int

    @Query("SELECT COUNT(*) FROM provider_sync_state WHERE lastSuccessfulSyncAtMs IS NOT NULL")
    suspend fun syncedSportCount(): Int

    @Transaction
    suspend fun persistPage(
        sport: SportRecord,
        fixtures: List<FixtureRecord>,
        markets: List<MarketRecord>,
        quotes: List<CurrentQuoteRecord>,
        snapshots: List<QuoteSnapshotRecord>,
        state: ProviderSyncState
    ) {
        upsertSport(sport)
        fixtures.forEach { upsertFixture(it) }
        markets.forEach { upsertMarket(it) }
        quotes.forEach { upsertCurrentQuote(it) }
        snapshots.forEach { insertSnapshotIfNew(it) }
        upsertSyncState(state)
    }
}

@Database(
    entities = [
        SportRecord::class,
        FixtureRecord::class,
        MarketRecord::class,
        CurrentQuoteRecord::class,
        QuoteSnapshotRecord::class,
        ProviderSyncState::class,
        ModelRegistryRecord::class,
        FeatureSnapshotRecord::class,
        PredictionRecord::class
    ],
    version = 2,
    exportSchema = true
)
abstract class SportsPilotDatabase : RoomDatabase() {
    abstract fun dao(): SportsPilotDao

    companion object {
        @Volatile private var instance: SportsPilotDatabase? = null

        fun get(context: android.content.Context): SportsPilotDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SportsPilotDatabase::class.java,
                    "sportspilot.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
    }
}
