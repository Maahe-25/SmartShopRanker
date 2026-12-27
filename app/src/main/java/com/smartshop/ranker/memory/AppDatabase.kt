package com.smartshop.ranker.memory

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "products")
data class ProductEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val keyword: String,
    val category: String,
    val marketplace: String,
    val title: String,
    val currencySymbol: String,
    val totalPrice: Double,
    val landedCostHkd: Double,
    val rating: Double?,
    val salesVolume: Int?,
    val reviewCount: Int?,
    val productUrl: String?,
    val itemId: String?,
    val capturedAt: Long
)

@Entity(tableName = "preference_profile")
data class PreferenceProfileEntity(
    @PrimaryKey val key: String,
    val value: String,
    val source: String,
    val confidence: Float,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "interaction_events")
data class InteractionEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    val itemId: String?,
    val action: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "price_history")
data class PriceHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemKey: String,
    val marketplace: String,
    val landedHkd: Double,
    val recordedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "watchlist")
data class WatchlistEntity(
    @PrimaryKey val itemKey: String,
    val title: String,
    val marketplace: String,
    val targetHkd: Double,
    val lastHkd: Double,
    val productUrl: String?,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "decision_log")
data class DecisionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    val payloadJsonl: String,
    val helpful: Boolean? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface SmartShopDao {
    @Query("SELECT * FROM products ORDER BY capturedAt DESC")
    fun observeProducts(): Flow<List<ProductEntity>>

    @Query("SELECT COUNT(*) FROM products WHERE keyword = :keyword")
    suspend fun countForKeyword(keyword: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProduct(entity: ProductEntity): Long

    @Query("DELETE FROM products WHERE capturedAt < :cutoffMillis")
    suspend fun pruneOldProducts(cutoffMillis: Long)

    @Query("DELETE FROM products")
    suspend fun clearProducts()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWatch(entity: WatchlistEntity)

    @Query("SELECT * FROM watchlist ORDER BY addedAt DESC")
    fun observeWatchlist(): Flow<List<WatchlistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun logInteraction(event: InteractionEventEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun logDecision(log: DecisionLogEntity)

    @Query("SELECT COUNT(*) FROM price_history WHERE itemKey = :itemKey")
    suspend fun priceHistoryCount(itemKey: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPriceSnapshot(snapshot: PriceHistoryEntity)
}

@Database(
    entities = [
        ProductEntity::class,
        PreferenceProfileEntity::class,
        InteractionEventEntity::class,
        PriceHistoryEntity::class,
        WatchlistEntity::class,
        DecisionLogEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): SmartShopDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getInstance(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "smartshop_ranker_v4.db"
            ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
        }
    }
}
