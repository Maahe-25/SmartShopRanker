package com.smartshop.ranker.llm

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

object ModelManager {
    const val MODEL_FILENAME = "qwen2.5-0.5b-instruct-q4_0.gguf"
    const val MODEL_URL = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_0.gguf"
    const val MIN_FREE_BYTES = 700L * 1024L * 1024L

    private val _state = MutableStateFlow("Rules-only (Download Brain in Settings)")
    val state: StateFlow<String> = _state

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress

    fun modelFile(context: Context): File = File(context.filesDir, MODEL_FILENAME)
    fun isModelReady(context: Context): Boolean = modelFile(context).let { it.exists() && it.length() > 100_000_000L }

    suspend fun downloadResumable(context: Context) = withContext(Dispatchers.IO) {
        val free = StatFs(context.filesDir.absolutePath).availableBytes
        if (free < MIN_FREE_BYTES) {
            _state.value = "Need 700 MB free"
            return@withContext
        }
        val partFile = File(context.filesDir, "$MODEL_FILENAME.part")
        val target = modelFile(context)
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        runCatching {
            val conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                if (existingBytes > 0) setRequestProperty("Range", "bytes=$existingBytes-")
                connectTimeout = 15_000; readTimeout = 30_000
            }
            val total = conn.contentLengthLong + existingBytes
            _state.value = "Downloading Q4_0 brain..."
            conn.inputStream.use { input ->
                RandomAccessFile(partFile, "rw").use { raf ->
                    raf.seek(existingBytes)
                    val buf = ByteArray(16 * 1024)
                    var dl = existingBytes
                    while (true) {
                        val n = input.read(buf); if (n == -1) break
                        raf.write(buf, 0, n); dl += n
                        if (total > 0) _progress.value = (dl.toFloat() / total).coerceIn(0f, 1f)
                    }
                }
            }
            partFile.renameTo(target)
            _progress.value = 1f
            _state.value = "Brain Ready"
        }.onFailure { _state.value = "Paused — tap to resume" }
    }
}
