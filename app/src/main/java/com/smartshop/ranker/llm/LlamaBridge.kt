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
        top20: List<IntelligenceReport>
    ): String? = withContext(Dispatchers.IO) {
        if (!nativeAvailable || !ModelManager.isModelReady(context)) return@withContext null
        val path = ModelManager.modelFile(context).absolutePath
        if (!nativeLoadModel(path, 2048, 4)) return@withContext null

        val compact = top20.take(8).mapIndexed { i, r ->
            val c = r.candidate
            "#${i + 1} [${c.marketplace.displayName}] ${c.title.take(36)} | HK$${c.landedCostHkd.toInt()} | ${c.salesVolume ?: "N/A"} sold | ${c.rating ?: "N/A"}★ | Risk:${c.riskTier}"
        }.joinToString("\n")

        val prompt = buildString {
            append("<|im_start|>system\n")
            append("You are SmartShop, a concise, blunt, helpful offline shopping assistant. ")
            append("Never invent prices or sales. Answer clearly in 2-4 sentences using ONLY the shortlist below.\n")
            if (compact.isNotEmpty()) append("Active query: $activeQuery\nShortlist:\n$compact\n")
            append("<|im_end|>\n<|im_start|>user\n$userMessage<|im_end|>\n<|im_start|>assistant\n")
        }

        val reply = runCatching { nativeGenerate(prompt, 180) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }

    suspend fun auditTop3(
        context: Context,
        query: String,
        top20: List<IntelligenceReport>
    ): String? = withContext(Dispatchers.IO) {
        if (top20.isEmpty() || !nativeAvailable || !ModelManager.isModelReady(context)) return@withContext null
        val path = ModelManager.modelFile(context).absolutePath
        if (!nativeLoadModel(path, 2048, 4)) return@withContext null

        val table = top20.take(10).mapIndexed { i, r ->
            val c = r.candidate
            "#${i + 1} [${c.marketplace.displayName}] ${c.title.take(40)} | HK$${c.landedCostHkd.toInt()} | ${c.salesVolume ?: "N/A"} sold | ${c.rating ?: "N/A"}★ | Risk:${c.riskTier}"
        }.joinToString("\n")

        val prompt = "<|im_start|>system\nPick the Top 3 most legitimate items for '$query'. Give a blunt 1-sentence reason for each and name the Final #1 Pick.<|im_end|>\n<|im_start|>user\n$table<|im_end|>\n<|im_start|>assistant\n"
        val reply = runCatching { nativeGenerate(prompt, 240) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }
}
