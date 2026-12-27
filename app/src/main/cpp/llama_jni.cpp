#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <android/log.h>

#define TAG "SmartShopLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#ifdef HAVE_LLAMA_CPP
#include "llama.h"

static std::mutex g_mutex;
static llama_model* g_model = nullptr;
static llama_context* g_ctx = nullptr;
static std::string g_loaded_path;

static void free_internal() {
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_loaded_path.clear();
}
#endif

extern "C" JNIEXPORT jboolean JNICALL
Java_com_smartshop_ranker_llm_LlamaBridge_nativeLoadModel(
    JNIEnv* env, jobject /* thiz */, jstring modelPath, jint nCtx, jint nThreads
) {
#ifdef HAVE_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    std::string pathStr(path);
    env->ReleaseStringUTFChars(modelPath, path);

    if (g_model != nullptr && g_loaded_path == pathStr) {
        return JNI_TRUE;
    }
    free_internal();

    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    mparams.use_mmap = true;
    mparams.use_mlock = false;
    mparams.n_gpu_layers = 0;

    g_model = llama_model_load_from_file(pathStr.c_str(), mparams);
    if (!g_model) {
        LOGE("Failed to load model: %s", pathStr.c_str());
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = nCtx;
    cparams.n_batch = 256;
    cparams.n_threads = nThreads;
    cparams.n_threads_batch = nThreads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Failed to create llama context");
        free_internal();
        return JNI_FALSE;
    }
    g_loaded_path = pathStr;
    LOGI("Loaded llama.cpp model: %s (ctx=%d, threads=%d)", pathStr.c_str(), nCtx, nThreads);
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_smartshop_ranker_llm_LlamaBridge_nativeGenerate(
    JNIEnv* env, jobject /* thiz */, jstring promptJ, jint maxTokens
) {
#ifdef HAVE_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("");
    }

    const char* promptC = env->GetStringUTFChars(promptJ, nullptr);
    std::string prompt(promptC);
    env->ReleaseStringUTFChars(promptJ, promptC);

    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    std::vector<llama_token> tokens(prompt.size() + 32);
    int n_tokens = llama_tokenize(vocab, prompt.c_str(), (int)prompt.size(), tokens.data(), (int)tokens.size(), true, true);
    if (n_tokens < 0) {
        tokens.resize(-n_tokens);
        n_tokens = llama_tokenize(vocab, prompt.c_str(), (int)prompt.size(), tokens.data(), (int)tokens.size(), true, true);
    }
    if (n_tokens <= 0) {
        return env->NewStringUTF("");
    }
    tokens.resize(n_tokens);

    llama_kv_cache_clear(g_ctx);
    llama_batch batch = llama_batch_get_one(tokens.data(), (int)tokens.size());
    if (llama_decode(g_ctx, batch) != 0) {
        return env->NewStringUTF("");
    }

    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.35f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(42));

    std::string output;
    char buf[256];
    for (int i = 0; i < maxTokens; ++i) {
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
        if (n > 0) output.append(buf, n);
        if (output.find("<|im_end|>") != std::string::npos) break;

        llama_batch next = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, next) != 0) break;
    }
    llama_sampler_free(smpl);
    return env->NewStringUTF(output.c_str());
#else
    return env->NewStringUTF("");
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_smartshop_ranker_llm_LlamaBridge_nativeFree(JNIEnv* /* env */, jobject /* thiz */) {
#ifdef HAVE_LLAMA_CPP
    std::lock_guard<std::mutex> lock(g_mutex);
    free_internal();
    llama_backend_free();
#endif
}
