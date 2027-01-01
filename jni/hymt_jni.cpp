// v0.43: JNI bridge to llama.cpp for Hy-MT1.5-1.8B-1.25bit (STQ1_0).
// Built by jni/build_hymt.sh with the Android NDK, statically linking
// libllama/libggml from a llama.cpp tree that includes the STQ1_0
// kernel (ggml-org/llama.cpp PR #22836). Greedy decoding, KV cleared
// per sentence, special tokens parsed in the prompt (Tencent chat
// template markers are single special ids in the GGUF vocab).
#include <jni.h>
#include <string>
#include <vector>
#include <cstring>
#include "llama.h"

struct HyMt {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    llama_sampler * sampler = nullptr;
};

static void quiet_log(enum ggml_log_level, const char *, void *) {}

extern "C" JNIEXPORT jlong JNICALL
Java_com_uc_jingting_HyMtEngine_nativeLoad(JNIEnv * env, jclass,
                                           jstring jpath, jint nThreads) {
    const char * path = env->GetStringUTFChars(jpath, nullptr);
    if (!path) return 0;
    llama_log_set(quiet_log, nullptr);
    ggml_backend_load_all();
    llama_model_params mparams = llama_model_default_params();
    llama_model * model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(jpath, path);
    if (!model) return 0;
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = 1024;
    cparams.n_batch = 512;
    cparams.n_threads = nThreads;
    cparams.n_threads_batch = nThreads;
    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx) { llama_model_free(model); return 0; }
    HyMt * h = new HyMt();
    h->model = model;
    h->ctx = ctx;
    h->vocab = llama_model_get_vocab(model);
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    h->sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(h->sampler, llama_sampler_init_greedy());
    return (jlong) (intptr_t) h;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_uc_jingting_HyMtEngine_nativeTranslate(JNIEnv * env, jclass,
                                                jlong jhandle, jstring jprompt,
                                                jint maxTokens) {
    HyMt * h = (HyMt *) (intptr_t) jhandle;
    if (!h || !h->ctx) return nullptr;
    const char * promptC = env->GetStringUTFChars(jprompt, nullptr);
    if (!promptC) return nullptr;
    std::string prompt(promptC);
    env->ReleaseStringUTFChars(jprompt, promptC);

    // tokenize with special-token parsing (chat markers)
    int nCap = (int) prompt.size() + 16;
    std::vector<llama_token> tokens(nCap);
    int nTok = llama_tokenize(h->vocab, prompt.c_str(), (int) prompt.size(),
                              tokens.data(), nCap, false, true);
    if (nTok < 0) {
        tokens.resize(-nTok);
        nTok = llama_tokenize(h->vocab, prompt.c_str(), (int) prompt.size(),
                              tokens.data(), -nTok, false, true);
        if (nTok < 0) return nullptr;
    }
    tokens.resize(nTok);
    if (nTok == 0 || nTok > 768) return nullptr;

    llama_memory_clear(llama_get_memory(h->ctx), true);
    llama_sampler_reset(h->sampler);

    llama_batch batch = llama_batch_get_one(tokens.data(), nTok);
    if (llama_decode(h->ctx, batch) != 0) return nullptr;

    std::string out;
    char piece[256];
    for (int i = 0; i < maxTokens; i++) {
        llama_token id = llama_sampler_sample(h->sampler, h->ctx, -1);
        if (llama_vocab_is_eog(h->vocab, id)) break;
        int n = llama_token_to_piece(h->vocab, id, piece, sizeof(piece), 0, false);
        if (n < 0) break;
        out.append(piece, n);
        llama_batch next = llama_batch_get_one(&id, 1);
        if (llama_decode(h->ctx, next) != 0) break;
    }
    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_uc_jingting_HyMtEngine_nativeFree(JNIEnv *, jclass, jlong jhandle) {
    HyMt * h = (HyMt *) (intptr_t) jhandle;
    if (!h) return;
    if (h->sampler) llama_sampler_free(h->sampler);
    if (h->ctx) llama_free(h->ctx);
    if (h->model) llama_model_free(h->model);
    delete h;
}
