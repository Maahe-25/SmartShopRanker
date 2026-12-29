package com.smartshop.ranker.memory

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "scanned_items")
data class ScannedItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val keyword: String,
    val marketplace: String,
    val title: String,
    val currencySymbol: String,
    val totalPrice: Double,
    val landedCostHkd: Double,
    val rating: Double?,
    val salesVolume: Int?,
    val productUrl: String?,
    val itemId: String?,
    val capturedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "cart_items")
data class CartItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val marketplace: String,
    val title: String,
    val effectiveCostHkd: Double,
    val productUrl: String?,
    val itemId: String?,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "price_history")
data class PriceHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemKey: String,
    val marketplace: String,
    val landedHkd: Double,
    val recordedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "receipt_vault")
data class ReceiptVaultEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val marketplace: String,
    val paidHkd: Double,
    val boughtAt: Long = System.currentTimeMillis(),
    val returnDeadlineDays: Int = 7
)

@Entity(tableName = "price_alerts")
data class PriceAlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    val targetHkd: Double,
    val marketplacesCsv: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface SmartShopDao {
    @Query("SELECT * FROM scanned_items ORDER BY capturedAt DESC")
    fun observeItems(): Flow<List<ScannedItemEntity>>

    @Query("SELECT COUNT(*) FROM scanned_items WHERE keyword = :keyword")
    suspend fun countForKeyword(keyword: String): Int

    @Query("SELECT title FROM scanned_items WHERE keyword = :keyword ORDER BY salesVolume DESC LIMIT :limit")
    suspend fun getTopTitlesForKeyword(keyword: String, limit: Int): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItem(item: ScannedItemEntity)

    @Query("UPDATE scanned_items SET productUrl = :url, itemId = :itemId WHERE title = :title")
    suspend fun updateProductLink(title: String, url: String?, itemId: String?)

    @Query("DELETE FROM scanned_items")
    suspend fun clearItems()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addToCart(item: CartItemEntity)

    @Query("SELECT * FROM cart_items ORDER BY addedAt DESC")
    fun observeCart(): Flow<List<CartItemEntity>>

    @Query("DELETE FROM cart_items WHERE id = :id")
    suspend fun removeFromCart(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPriceSnapshot(snapshot: PriceHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveReceipt(receipt: ReceiptVaultEntity)

    @Query("SELECT * FROM receipt_vault ORDER BY boughtAt DESC")
    fun observeReceipts(): Flow<List<ReceiptVaultEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveAlert(alert: PriceAlertEntity)

    @Query("SELECT * FROM price_alerts ORDER BY createdAt DESC")
    fun observeAlerts(): Flow<List<PriceAlertEntity>>
}

@Database(
    entities = [ScannedItemEntity::class, CartItemEntity::class, PriceHistoryEntity::class, ReceiptVaultEntity::class, PriceAlertEntity::class],
    version = 5,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): SmartShopDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getInstance(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "smartshop_v130.db")
                .fallbackToDestructiveMigration().build().also { INSTANCE = it }
        }
    }
}
