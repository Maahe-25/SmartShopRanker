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

@Dao
interface SmartShopDao {
    @Query("SELECT * FROM products ORDER BY capturedAt DESC")
    fun observeProducts(): Flow<List<ProductEntity>>

    @Query("SELECT COUNT(*) FROM products WHERE keyword = :keyword")
    suspend fun countForKeyword(keyword: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProduct(entity: ProductEntity): Long

    @Query("DELETE FROM products")
    suspend fun clearProducts()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWatch(entity: WatchlistEntity)
}

@Database(entities = [ProductEntity::class, WatchlistEntity::class], version = 5, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): SmartShopDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getInstance(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "smartshop_v41.db")
                .fallbackToDestructiveMigration().build().also { INSTANCE = it }
        }
    }
}
