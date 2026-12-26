package com.smartshop.ranker.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.smartshop.ranker.domain.DeviceSpecItem
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "products")
data class ProductEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val dedupKey: String,
    val keyword: String,
    val marketplaceName: String,
    val title: String,
    val currencySymbol: String,
    val totalPrice: Double,
    val rating: Double?,
    val salesVolume: Int?,
    val reviewCount: Int?,
    val sellerDsr: Double?,
    val shippingHours: Double?,
    val refundProtection: Double?,
    val productUrl: String?,
    val itemId: String?,
    val capturedAtMillis: Long
) {
    fun toDomain(): ProductCandidate = ProductCandidate(
        id = id,
        keyword = keyword,
        marketplace = runCatching { Marketplace.valueOf(marketplaceName) }.getOrDefault(Marketplace.TAOBAO),
        title = title,
        currencySymbol = currencySymbol,
        totalPrice = totalPrice,
        rating = rating,
        salesVolume = salesVolume,
        reviewCount = reviewCount,
        sellerDsr = sellerDsr,
        shippingHours = shippingHours,
        refundProtection = refundProtection,
        productUrl = productUrl,
        itemId = itemId,
        capturedAtMillis = capturedAtMillis
    )

    companion object {
        fun fromDomain(c: ProductCandidate): ProductEntity {
            val normalizedTitle = c.title.lowercase().replace(Regex("\\s+"), "").take(28)
            val key = "${c.marketplace.name}_${c.keyword.lowercase().take(16)}_${normalizedTitle}_${c.totalPrice.toInt()}"
            return ProductEntity(
                id = c.id,
                dedupKey = key,
                keyword = c.keyword,
                marketplaceName = c.marketplace.name,
                title = c.title,
                currencySymbol = c.currencySymbol,
                totalPrice = c.totalPrice,
                rating = c.rating,
                salesVolume = c.salesVolume,
                reviewCount = c.reviewCount,
                sellerDsr = c.sellerDsr,
                shippingHours = c.shippingHours,
                refundProtection = c.refundProtection,
                productUrl = c.productUrl,
                itemId = c.itemId,
                capturedAtMillis = c.capturedAtMillis
            )
        }
    }
}

@Entity(tableName = "device_queue")
data class QueueItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val specs: String,
    val maxPrice: Double?,
    val minSales: Int?,
    val completed: Boolean = false
) {
    fun toDomain(): DeviceSpecItem = DeviceSpecItem(
        id = id,
        name = name,
        specs = specs,
        maxPrice = maxPrice,
        minSales = minSales,
        completed = completed
    )

    companion object {
        fun fromDomain(item: DeviceSpecItem): QueueItemEntity = QueueItemEntity(
            id = item.id,
            name = item.name,
            specs = item.specs,
            maxPrice = item.maxPrice,
            minSales = item.minSales,
            completed = item.completed
        )
    }
}

@Dao
interface ProductDao {
    @Query("SELECT * FROM products ORDER BY capturedAtMillis DESC")
    fun observeAll(): Flow<List<ProductEntity>>

    @Query("SELECT * FROM products WHERE dedupKey = :dedupKey LIMIT 1")
    suspend fun findByDedupKey(dedupKey: String): ProductEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProductEntity): Long

    @Query("DELETE FROM products WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM products")
    suspend fun clearAll()
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM device_queue ORDER BY id ASC")
    fun observeQueue(): Flow<List<QueueItemEntity>>

    @Query("SELECT * FROM device_queue ORDER BY id ASC")
    suspend fun getAllQueue(): List<QueueItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<QueueItemEntity>)

    @Query("UPDATE device_queue SET completed = :done WHERE id = :id")
    suspend fun markCompleted(id: Long, done: Boolean)

    @Query("DELETE FROM device_queue")
    suspend fun clearQueue()
}

@Database(entities = [ProductEntity::class, QueueItemEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun productDao(): ProductDao
    abstract fun queueDao(): QueueDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "smartshop_ranker.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
