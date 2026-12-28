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

    suspend fun chat(context: Context, userMessage: String, top3: List<ProductCandidate>): String? = withContext(Dispatchers.IO) {
        if (!nativeAvailable || !ModelManager.isModelReady(context)) return@withContext null
        if (!nativeLoadModel(ModelManager.modelFile(context).absolutePath, 2048, 4)) return@withContext null
        val summary = top3.take(3).mapIndexed { i, c -> "#${i + 1} [${c.marketplace.displayName}] ${c.title.take(36)} HK$${c.effectiveCostHkd.toInt()} (${c.trafficLight})" }.joinToString("\n")
        val prompt = "<|im_start|>system\nYou are SmartShop AI, a blunt, helpful offline shopping assistant. Keep replies concise.\nShortlist:\n$summary<|im_end|>\n<|im_start|>user\n$userMessage<|im_end|>\n<|im_start|>assistant\n"
        val reply = runCatching { nativeGenerate(prompt, 200) }.getOrNull()?.trim()
        nativeFree()
        reply?.takeIf { it.isNotEmpty() }
    }
}
