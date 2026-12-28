package com.smartshop.ranker.memory

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "shared_items")
data class SharedItemEntity(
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
    val capturedAt: Long = System.currentTimeMillis()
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

@Dao
interface SmartShopDao {
    @Query("SELECT * FROM shared_items ORDER BY capturedAt DESC")
    fun observeItems(): Flow<List<SharedItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItem(item: SharedItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveReceipt(receipt: ReceiptVaultEntity)

    @Query("SELECT * FROM receipt_vault ORDER BY boughtAt DESC")
    fun observeReceipts(): Flow<List<ReceiptVaultEntity>>
}

@Database(entities = [SharedItemEntity::class, ReceiptVaultEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): SmartShopDao
    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null
        fun getInstance(context: Context): AppDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "smartshop_playstore_v50.db")
                .fallbackToDestructiveMigration().build().also { INSTANCE = it }
        }
    }
}
