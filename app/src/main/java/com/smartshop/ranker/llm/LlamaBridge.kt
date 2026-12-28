package com.smartshop.ranker.llm

import android.content.Context
import com.smartshop.ranker.domain.IntelligenceReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object LlamaBridge {
    private var nativeAvailable = false

    init {
        nativeAvailable = runCatching {
            System.loadLibrary("smartshop_llama")
            true
        }.getOrDefault(false)
    }

    private external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeFree()

    fun isAvailable(): Boolean = nativeAvailable

    suspend fun chat(
        context: Context,
        userMessage: String,
        activeQuery: String,
        top3: List<IntelligenceReport>,
        pinnedProductTitle: String? = null
    ): String? = withContext(Dispatchers.IO) {
        if (!nativeAvailable || !ModelManager.isModelReady(context)) return@withContext null
        val path = ModelManager.modelFile(context).absolutePath
        if (!nativeLoadModel(path, 2048, 4)) return@withContext null

        val compact = top3.take(3).mapIndexed { i, r ->
            val c = r.candidate
            "#${i + 1} [${c.marketplace.displayName}] ${c.title.take(40)} | HK$${c.landedCostHkd.toInt()} | ${c.salesVolume ?: "N/A"} sold | Score ${c.finalScore.toInt()}/100"
        }.joinToString("\n")

        val prompt = buildString {
            append("<|im_start|>system\n")
            append("You are SmartShop Manager, a concise, helpful offline shopping assistant. ")
            append("If the user writes in Telugu or Tenglish, understand it and reply concisely. ")
            if (pinnedProductTitle != null) append("Focused product: $pinnedProductTitle.\n")
            if (compact.isNotEmpty()) append("Query: $activeQuery\nTop 3:\n$compact\n")
            append("<|im_end|>\n<|im_start|>user\n$userMessage<|im_end|>\n<|im_start|>assistant\n")
        }

        val reply = runCatching { nativeGenerate(prompt, 200) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }

    suspend fun deepDiveElectronics(
        context: Context,
        productTitle: String
    ): String? = withContext(Dispatchers.IO) {
        if (!nativeAvailable || !ModelManager.isModelReady(context)) return@withContext null
        val path = ModelManager.modelFile(context).absolutePath
        if (!nativeLoadModel(path, 2048, 4)) return@withContext null

        val prompt = "<|im_start|>system\nList the Top 5 real-world applications and 2 key specs to double-check before buying for this electronic item. Keep it crisp and practical.<|im_end|>\n<|im_start|>user\n$productTitle<|im_end|>\n<|im_start|>assistant\n"
        val reply = runCatching { nativeGenerate(prompt, 220) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }
}
