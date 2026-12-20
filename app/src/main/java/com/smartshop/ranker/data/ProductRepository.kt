package com.smartshop.ranker.data

import com.smartshop.ranker.domain.ProductCandidate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ProductRepository(private val dao: ProductDao) {

    val allProducts: Flow<List<ProductCandidate>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    /**
     * Merges newly observed non-null metrics onto an existing duplicate listing without ever
     * overwriting known values with nulls or fabricating dummy numbers.
     */
    suspend fun saveOrMerge(candidate: ProductCandidate): Boolean {
        val incoming = ProductEntity.fromDomain(candidate)
        val existing = dao.findByDedupKey(incoming.dedupKey)
        if (existing == null) {
            dao.upsert(incoming)
            return true
        }
        val merged = existing.copy(
            rating = incoming.rating ?: existing.rating,
            salesVolume = incoming.salesVolume ?: existing.salesVolume,
            reviewCount = incoming.reviewCount ?: existing.reviewCount,
            sellerDsr = incoming.sellerDsr ?: existing.sellerDsr,
            shippingHours = incoming.shippingHours ?: existing.shippingHours,
            refundProtection = incoming.refundProtection ?: existing.refundProtection,
            productUrl = incoming.productUrl ?: existing.productUrl,
            itemId = incoming.itemId ?: existing.itemId,
            capturedAtMillis = System.currentTimeMillis()
        )
        dao.upsert(merged)
        return false
    }

    suspend fun delete(id: Long) = dao.deleteById(id)

    suspend fun clearAll() = dao.clearAll()
}
