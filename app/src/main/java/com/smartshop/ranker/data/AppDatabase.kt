package com.smartshop.ranker.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "products")
data class ProductEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val keyword: String,
    val marketplace: String,
    val title: String,
    val currencySymbol: String,
    val totalPrice: Double,
    val landedCostHkd: Double,
    val rating: Double?,
    val salesVolume: Int?,
    val reviewCount: Int?,
    val sellerDsr: Double?,
    val shippingHours: Double?,
    val refundProtection: Double?,
    val productUrl: String?,
    val itemId: String?,
    val capturedAt: Long
)

@Entity(tableName = "device_queue")
data class DeviceQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceName: String,
    val requiredSpecs: String,
    val maxPrice: Double?,
    val minSales: Int?,
    val status: String
)

@Entity(tableName = "blocked_sellers")
data class BlockedSellerEntity(
    @PrimaryKey val sellerName: String,
    val reason: String,
    val blockedAt: Long = System.currentTimeMillis()
)

@Dao
interface SmartShopDao {
    @Query("SELECT * FROM products ORDER BY capturedAt DESC")
    fun observeProducts(): Flow<List<ProductEntity>>

    @Query("SELECT COUNT(*) FROM products WHERE keyword = :keyword")
    suspend fun countForKeyword(keyword: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProduct(entity: ProductEntity): Long

    @Query("DELETE FROM products WHERE id = :id")
    suspend fun deleteProduct(id: Long)

    @Query("DELETE FROM products")
    suspend fun clearProducts()

    @Query("SELECT * FROM device_queue ORDER BY id ASC")
    fun observeQueue(): Flow<List<DeviceQueueEntity>>

    @Query("SELECT * FROM device_queue ORDER BY id ASC")
    suspend fun getQueueSnapshot(): List<DeviceQueueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQueueItems(items: List<DeviceQueueEntity>)

    @Query("UPDATE device_queue SET status = :status WHERE id = :id")
    suspend fun updateQueueStatus(id: Long, status: String)

    @Query("DELETE FROM device_queue")
    suspend fun clearQueue()
}

@Database(
    entities = [ProductEntity::class, DeviceQueueEntity::class, BlockedSellerEntity::class],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): SmartShopDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "smartshop_ranker_v3.db"
                ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
            }
        }
    }
}
