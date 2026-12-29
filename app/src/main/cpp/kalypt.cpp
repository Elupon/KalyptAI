#include <jni.h>
#include <algorithm>
#include <atomic>
#include <string>
#include <vector>
#include "llama.h"

static llama_model *model = nullptr;
static llama_context *ctx = nullptr;
static std::atomic<bool> stop_flag{false};
static const int N_CTX = 8192, N_BATCH = 256, N_NEW = 4096;

extern "C" JNIEXPORT jboolean JNICALL
Java_com_elupon_kalypt_Llm_load(JNIEnv *env, jobject, jstring path, jint threads) {
    llama_backend_init();
    if (ctx) { llama_free(ctx); ctx = nullptr; }
    if (model) { llama_model_free(model); model = nullptr; }
    const char *p = env->GetStringUTFChars(path, nullptr);
    model = llama_model_load_from_file(p, llama_model_default_params());
    env->ReleaseStringUTFChars(path, p);
    if (!model) return false;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = N_CTX;
    cp.n_batch = N_BATCH;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    ctx = llama_init_from_model(model, cp);
    return ctx != nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_elupon_kalypt_Llm_stop(JNIEnv *, jobject) { stop_flag = true; }

// 0 = ok, 1 = prompt too long, 2 = decode error
extern "C" JNIEXPORT jint JNICALL
Java_com_elupon_kalypt_Llm_generate(JNIEnv *env, jobject, jbyteArray prompt, jfloat temp, jobject callback) {
    stop_flag = false;
    std::string text(env->GetArrayLength(prompt), '\0');
    env->GetByteArrayRegion(prompt, 0, (jsize) text.size(), (jbyte *) &text[0]);
    const llama_vocab *vocab = llama_model_get_vocab(model);
    int n = -llama_tokenize(vocab, text.c_str(), (int) text.size(), nullptr, 0, true, true);
    if (n <= 0 || n > N_CTX - 256) return 1;
    std::vector<llama_token> tokens(n);
    llama_tokenize(vocab, text.c_str(), (int) text.size(), tokens.data(), n, true, true);
    llama_memory_clear(llama_get_memory(ctx), true);
    for (int i = 0; i < n; i += N_BATCH) {
        if (stop_flag) return 0;
        int len = std::min(N_BATCH, n - i);
        if (llama_decode(ctx, llama_batch_get_one(tokens.data() + i, len))) return 2;
    }
    llama_sampler *s = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(s, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, text.find("<|start_header_id|>") == std::string::npos ? 1.1f : 1.0f, 0.0f, 0.0f));
    llama_sampler_chain_add(s, llama_sampler_init_top_k(20));
    llama_sampler_chain_add(s, llama_sampler_init_top_p(0.8f, 1));
    llama_sampler_chain_add(s, llama_sampler_init_temp(temp));
    llama_sampler_chain_add(s, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    jmethodID emit = env->GetMethodID(env->GetObjectClass(callback), "emit", "([B)V");
    int result = 0;
    for (int i = 0; i < N_NEW && n + i < N_CTX && !stop_flag; i++) {
        llama_token t = llama_sampler_sample(s, ctx, -1);
        if (llama_vocab_is_eog(vocab, t)) break;
        char buf[256];
        int len = llama_token_to_piece(vocab, t, buf, sizeof(buf), 0, true);
        if (len > 0) {
            jbyteArray piece = env->NewByteArray(len);
            env->SetByteArrayRegion(piece, 0, len, (jbyte *) buf);
            env->CallVoidMethod(callback, emit, piece);
            env->DeleteLocalRef(piece);
        }
        if (llama_decode(ctx, llama_batch_get_one(&t, 1))) { result = 2; break; }
    }
    llama_sampler_free(s);
    return result;
}
