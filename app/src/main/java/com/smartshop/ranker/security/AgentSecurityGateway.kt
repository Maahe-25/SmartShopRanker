package com.smartshop.ranker.security

import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.ShadowCheckoutPlan
import java.security.SecureRandom
import java.util.Base64

data class SchemaValidationResult(
    val safe: Boolean,
    val sanitizedPayload: String,
    val blockedPatterns: List<String>
)

object AgentSecurityGateway {
    private val dangerousPatterns = listOf(
        Regex("(?i)<script[^>]*>.*?</script>"),
        Regex("(?i)javascript:"),
        Regex("(?i)ignore\\s+previous\\s+instructions"),
        Regex("(?i)system\\s*:\\s*override"),
        Regex("(?i)exec\\s*\\(|eval\\s*\\(|runtime\\.getruntime"),
        Regex("(?i)transfer\\s+all|send\\s+password|export\\s+cookies")
    )
    private val rng = SecureRandom()

    fun validateIncomingPayload(raw: String): SchemaValidationResult {
        val hits = mutableListOf<String>()
        var sanitized = raw.trim()
        for (p in dangerousPatterns) {
            if (p.containsMatchIn(sanitized)) {
                hits += p.pattern.take(28)
                sanitized = p.replace(sanitized, "[STRIPPED]")
            }
        }
        return SchemaValidationResult(hits.isEmpty(), sanitized.take(2000), hits)
    }

    fun generateSingleUseCardToken(): String {
        val bytes = ByteArray(12)
        rng.nextBytes(bytes)
        return "VTOK-" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).take(12).uppercase()
    }

    fun generateHitlConfirmationCode(): String = (100000 + rng.nextInt(900000)).toString()

    fun buildShadowCheckout(items: List<ProductCandidate>, hitlBudgetThresholdHkd: Double = 300.0): ShadowCheckoutPlan {
        val subtotal = items.sumOf { it.effectiveCostHkd }
        val couponDiscount = if (items.size >= 2) subtotal * 0.05 else 0.0
        val total = (subtotal - couponDiscount).coerceAtLeast(0.0)
        val requiresHitl = total > hitlBudgetThresholdHkd || items.any { it.redFlagReasons.isNotEmpty() }
        val reason = when {
            items.any { it.redFlagReasons.isNotEmpty() } -> "One or more items have risk flags"
            total > hitlBudgetThresholdHkd -> "Total HK$${total.toInt()} exceeds HITL limit HK$${hitlBudgetThresholdHkd.toInt()}"
            else -> "Within auto-approval policy"
        }
        val stores = items.joinToString(", ") { it.marketplace.displayName }
        return ShadowCheckoutPlan(
            itemCount = items.size, subtotalHkd = subtotal, estimatedDiscountHkd = couponDiscount,
            totalHkd = total, virtualCardToken = generateSingleUseCardToken(),
            requiresHitlApproval = requiresHitl, approvalReason = reason,
            confirmationCode = generateHitlConfirmationCode(),
            payloadSummary = "Stores: [$stores] | Items: ${items.size} | Mode: SHADOW_SIMULATION"
        )
    }
}
