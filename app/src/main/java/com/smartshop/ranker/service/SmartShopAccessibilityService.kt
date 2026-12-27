package com.smartshop.ranker.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.smartshop.ranker.data.AppDatabase
import com.smartshop.ranker.data.ProductEntity
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.extraction.ProductParser
import com.smartshop.ranker.extraction.TextBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SmartShopAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        @Volatile var isBound: Boolean = false
        @Volatile var currentKeyword: String = "jacket"
        @Volatile var isAutoCaptureEnabled: Boolean = true
        @Volatile var isOverlayHiddenInSelf: Boolean = true
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isBound = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !isAutoCaptureEnabled) return
        val pkg = event.packageName?.toString() ?: return

        // Hide overlay / skip scraping inside SmartShop Ranker itself
        if (pkg == packageName) {
            isOverlayHiddenInSelf = true
            return
        }
        isOverlayHiddenInSelf = false

        val marketplace = when {
            pkg.contains("taobao") || pkg.contains("tmall") -> Marketplace.TAOBAO
            pkg.contains("amazon") -> Marketplace.AMAZON
            pkg.contains("flipkart") -> Marketplace.FLIPKART
            else -> return
        }

        val root = rootInActiveWindow ?: return
        val blocks = mutableListOf<TextBlock>()
        collectNodes(root, blocks)
        if (blocks.isEmpty()) return

        val captcha = ProductParser.detectCaptchaOrLogin(blocks.map { it.text })
        if (captcha != null) return

        val candidates = ProductParser.parseScreenBlocks(blocks, marketplace, currentKeyword)
        if (candidates.isEmpty()) return

        val dao = AppDatabase.getInstance(applicationContext).dao()
        scope.launch {
            for (c in candidates) {
                dao.insertProduct(
                    ProductEntity(
                        keyword = c.keyword,
                        marketplace = c.marketplace.name,
                        title = c.title,
                        currencySymbol = c.currencySymbol,
                        totalPrice = c.totalPrice,
                        landedCostHkd = c.landedCostHkd,
                        rating = c.rating,
                        salesVolume = c.salesVolume,
                        reviewCount = c.reviewCount,
                        sellerDsr = c.sellerDsr,
                        shippingHours = c.shippingHours,
                        refundProtection = c.refundProtection,
                        productUrl = c.productUrl,
                        itemId = c.itemId,
                        capturedAt = c.capturedAt
                    )
                )
            }
        }
    }

    private fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<TextBlock>) {
        if (node == null) return
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            val rect = android.graphics.Rect()
            node.getBoundsInScreen(rect)
            out += TextBlock(text, rect.left, rect.top, rect.right, rect.bottom)
        }
        for (i in 0 until node.childCount) {
            collectNodes(node.getChild(i), out)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        isBound = false
        super.onDestroy()
    }
}
