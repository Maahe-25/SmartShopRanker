package com.smartshop.ranker.llm

import android.content.Context
import com.smartshop.ranker.domain.ProductCandidate
import com.smartshop.ranker.domain.ShoppingPriority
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

    suspend fun rankTop100ToTop5(
        context: Context,
        query: String,
        priority: ShoppingPriority,
        top100: List<ProductCandidate>
    ): String? = withContext(Dispatchers.IO) {
        if (!nativeAvailable || !ModelManager.isModelReady(context) || top100.isEmpty()) return@withContext null
        if (!nativeLoadModel(ModelManager.modelFile(context).absolutePath, 4096, 4)) return@withContext null

        val listText = top100.take(100).mapIndexed { i, c ->
            "${i + 1}|${c.marketplace.displayName.take(2)}|${c.title.take(20)}|${c.effectiveCostHkd.toInt()}HKD|${c.salesVolume ?: 0}s|${c.finalScore.toInt()}pt"
        }.joinToString("\n")

        val prompt = "<|im_start|>system\nYou are SmartShop AI, a senior shopping manager. User priority: ${priority.label}. From these Top 100 scored items for '$query', pick the 5 best overall buys and explain briefly why each wins on value, sales proof, return safety, and speed.<|im_end|>\n<|im_start|>user\n$listText<|im_end|>\n<|im_start|>assistant\n"
        val reply = runCatching { nativeGenerate(prompt, 320) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }

    suspend fun chat(context: Context, userMessage: String, top5: List<ProductCandidate>): String? = withContext(Dispatchers.IO) {
        if (!nativeAvailable || !ModelManager.isModelReady(context)) return@withContext null
        if (!nativeLoadModel(ModelManager.modelFile(context).absolutePath, 2048, 4)) return@withContext null
        val summary = top5.take(5).mapIndexed { i, c -> "#${i + 1} [${c.marketplace.displayName}] ${c.title.take(36)} HK$${c.effectiveCostHkd.toInt()}" }.joinToString("\n")
        val prompt = "<|im_start|>system\nYou are SmartShop AI, a sharp personal shopping & design assistant. Help plan projects (like drones/electronics) or defend Top 5 rankings concisely.\nTop 5:\n$summary<|im_end|>\n<|im_start|>user\n$userMessage<|im_end|>\n<|im_start|>assistant\n"
        val reply = runCatching { nativeGenerate(prompt, 240) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }
}
