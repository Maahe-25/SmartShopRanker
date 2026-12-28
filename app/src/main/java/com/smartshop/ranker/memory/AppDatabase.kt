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
    val capturedAt: Long
)

@Entity(tableName = "owned_gear")
data class OwnedGearEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val marketplace: String,
    val paidHkd: Double,
    val boughtAt: Long = System.currentTimeMillis()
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
    suspend fun markOwned(entity: OwnedGearEntity)

    @Query("SELECT * FROM owned_gear ORDER BY boughtAt DESC")
    fun observeOwned(): Flow<List<OwnedGearEntity>>
}

@Database(entities = [ProductEntity::class, OwnedGearEntity::class], version = 6, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): SmartShopDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getInstance(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "smartshop_v42.db")
                .fallbackToDestructiveMigration().build().also { INSTANCE = it }
        }
    }
}
