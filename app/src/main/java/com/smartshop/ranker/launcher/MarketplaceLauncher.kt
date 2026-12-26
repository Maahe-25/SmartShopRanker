package com.smartshop.ranker.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.smartshop.ranker.domain.Marketplace
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.extraction.ProductParser
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object MarketplaceLauncher {

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    fun openSearch(
        context: Context,
        marketplace: Marketplace,
        rawKeyword: String,
        amazonDomain: String = "www.amazon.com"
    ): Boolean {
        val keyword = rawKeyword.trim().take(200)
        if (keyword.isEmpty()) return false

        val candidateUris: List<Pair<String, String?>> = when (marketplace) {
            Marketplace.TAOBAO -> {
                val h5Search = "https://s.m.taobao.com/h5?q=${encode(keyword)}"
                listOf(
                    "tbopen://m.taobao.com/tbopen/index.html?h5Url=${encode(h5Search)}" to marketplace.packageName,
                    "taobao://s.taobao.com/search?q=${encode(keyword)}" to marketplace.packageName,
                    h5Search to null
                )
            }
            Marketplace.AMAZON -> {
                val webSearch = "https://$amazonDomain/s?k=${encode(keyword)}"
                listOf(
                    webSearch to marketplace.packageName,
                    webSearch to null
                )
            }
            Marketplace.FLIPKART -> {
                val webSearch = "https://www.flipkart.com/search?q=${encode(keyword)}"
                listOf(
                    webSearch to marketplace.packageName,
                    webSearch to null
                )
            }
        }

        for ((uriStr, pkg) in candidateUris) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (pkg != null) setPackage(pkg)
            }
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
            }
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(marketplace.packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            return true
        }
        return false
    }

    fun openProduct(context: Context, candidate: ProductCandidate): Boolean {
        val uris = mutableListOf<Pair<String, String?>>()

        if (candidate.marketplace == Marketplace.TAOBAO && !candidate.itemId.isNullOrBlank()) {
            uris += "taobao://item.taobao.com/item.htm?id=${candidate.itemId}" to Marketplace.TAOBAO.packageName
            uris += "https://item.taobao.com/item.htm?id=${candidate.itemId}" to null
        }
        if (!candidate.productUrl.isNullOrBlank()) {
            uris += candidate.productUrl to candidate.marketplace.packageName
            uris += candidate.productUrl to null
        }

        for ((uriStr, pkg) in uris) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (pkg != null) setPackage(pkg)
            }
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
            }
        }

        val cleanQuery = ProductParser.cleanTitle(candidate.title).take(48).ifBlank { candidate.keyword }
        return openSearch(context, candidate.marketplace, cleanQuery)
    }
}
