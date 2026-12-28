package com.smartshop.ranker.llm

import android.content.Context
import com.smartshop.ranker.domain.ProductCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object LlamaBridge {
    private var nativeAvailable = false

    init {
        nativeAvailable = runCatching { System.loadLibrary("smartshop_llama"); true }.getOrDefault(false)
    }

    private external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int): Boolean
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeFree()

    suspend fun rankTop20ToTop3(context: Context, query: String, top20: List<ProductCandidate>): String? = withContext(Dispatchers.IO) {
        if (!nativeAvailable || !ModelManager.isModelReady(context) || top20.isEmpty()) return@withContext null
        if (!nativeLoadModel(ModelManager.modelFile(context).absolutePath, 2048, 4)) return@withContext null

        val listText = top20.take(20).mapIndexed { i, c ->
            "#${i + 1} [${c.marketplace.displayName}] ${c.title.take(34)} | HK$${c.effectiveCostHkd.toInt()} | ${c.salesVolume ?: 0} sold | Score ${c.finalScore.toInt()}"
        }.joinToString("\n")

        val prompt = "<|im_start|>system\nYou are an elite personal shopping manager. From these Top 20 filtered items for '$query', pick the 3 best overall buys and explain in 3 short bullet points why each wins on value, sales proof, and safety.<|im_end|>\n<|im_start|>user\n$listText<|im_end|>\n<|im_start|>assistant\n"
        val reply = runCatching { nativeGenerate(prompt, 240) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }

    suspend fun chat(context: Context, userMessage: String, top3: List<ProductCandidate>): String? = withContext(Dispatchers.IO) {
        if (!nativeAvailable || !ModelManager.isModelReady(context)) return@withContext null
        if (!nativeLoadModel(ModelManager.modelFile(context).absolutePath, 2048, 4)) return@withContext null
        val summary = top3.take(3).mapIndexed { i, c -> "#${i + 1} [${c.marketplace.displayName}] ${c.title.take(36)} HK$${c.effectiveCostHkd.toInt()}" }.joinToString("\n")
        val prompt = "<|im_start|>system\nYou are SmartShop AI, a sharp personal shopping manager. Keep answers concise.\nTop 3:\n$summary<|im_end|>\n<|im_start|>user\n$userMessage<|im_end|>\n<|im_start|>assistant\n"
        val reply = runCatching { nativeGenerate(prompt, 200) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }
}
