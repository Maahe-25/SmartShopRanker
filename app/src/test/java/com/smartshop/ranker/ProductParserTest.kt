package com.smartshop.ranker

import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.extraction.ProductParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProductParserTest {

    @Test
    fun parsesTaobaoChineseCardWithoutDummyValues() {
        val lines = listOf(
            "无线蓝牙降噪耳机 超长续航 入耳式运动耳机",
            "¥125.00",
            "已售2万+件",
            "4.5分",
            "4200条评价",
            "店铺评分 4.8",
            "24小时内发货",
            "7天无理由 运费险"
        )
        val parsed = ProductParser.parseSingleCard(lines, Marketplace.TAOBAO, "蓝牙耳机")
        assertNotNull(parsed)
        assertEquals(125.0, parsed!!.totalPrice, 0.01)
        assertEquals(20_000, parsed.salesVolume)
        assertEquals(4.5, parsed.rating!!, 0.01)
        assertEquals(4_200, parsed.reviewCount)
        assertEquals(4.8, parsed.sellerDsr!!, 0.01)
        assertEquals(24.0, parsed.shippingHours!!, 0.01)
        assertEquals(1.0, parsed.refundProtection!!, 0.01)
    }

    @Test
    fun leavesMissingMetricsStrictlyNull() {
        val lines = listOf("Minimalist Cotton T-Shirt Heavyweight", "$19.99", "2K+ bought")
        val parsed = ProductParser.parseSingleCard(lines, Marketplace.AMAZON, "shirt")
        assertNotNull(parsed)
        assertEquals(19.99, parsed!!.totalPrice, 0.01)
        assertEquals(2_000, parsed.salesVolume)
        assertNull(parsed.rating)
        assertNull(parsed.sellerDsr)
        assertNull(parsed.shippingHours)
        assertNull(parsed.refundProtection)
    }

    @Test
    fun detectsTaobaoBaxiaAndCaptchaPrompts() {
        assertNotNull(ProductParser.detectCaptchaOrLogin(listOf("安全验证", "请按住滑块拖动")))
        assertNull(ProductParser.detectCaptchaOrLogin(listOf("无线鼠标", "¥69.00", "已售5000+")))
    }
}
