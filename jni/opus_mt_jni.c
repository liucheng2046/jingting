/* v0.30: minimal JNI bridge for OPUS-MT (Marian encoder-decoder) offline
 * translation, on top of the ONNX Runtime C API.
 *
 * Why not the official onnxruntime-android Java API? Its
 * libonnxruntime4j_jni.so references OrtGetApiBase@VERS_1.28.0 while the
 * libonnxruntime.so bundled with sherpa-onnx (v0.21+, the build that fixed
 * the Snapdragon 8 Elite Gen 5 SME2 SIGILL) only defines VERS_1.28.2, and
 * replacing that core library would risk regressing offline transcription.
 * This bridge links directly against the bundled core library, so the
 * recorded symbol version matches exactly and transcription is untouched.
 *
 * Decoding: greedy with a mild repetition penalty, no KV cache (the
 * decoder re-runs over the short target prefix each step; sentences are
 * short). Encoder hidden states are computed once per sentence.
 * Runs in the ":offline" process; a native fault there cannot flash-exit
 * the main app.
 */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include "onnxruntime_c_api.h"

#define MT_PAD_ID 65000
#define MT_EOS_ID 0
#define MT_UNK_ID 1
#define MT_VOCAB 65001
#define MT_MAX_SRC 256
#define MT_MAX_TGT 160

typedef struct {
    const OrtApi* api;
    OrtEnv* env;
    OrtSession* encoder;
    OrtSession* decoder;
    OrtMemoryInfo* mem;
} MtEngine;

static char g_last_error[512] = "";

static void set_error(const OrtApi* api, OrtStatus* status) {
    if (status == NULL) {
        g_last_error[0] = '\0';
        return;
    }
    const char* msg = api->GetErrorMessage(status);
    snprintf(g_last_error, sizeof(g_last_error), "%s", msg ? msg : "onnxruntime error");
    api->ReleaseStatus(status);
}

#define CHECK(api, expr) do { \
    OrtStatus* _s = (expr); \
    if (_s != NULL) { set_error(api, _s); goto fail; } \
} while (0)

static OrtSession* create_session(const OrtApi* api, OrtEnv* env,
                                  const char* path, int threads) {
    OrtSessionOptions* opts = NULL;
    OrtSession* session = NULL;
    OrtStatus* s = api->CreateSessionOptions(&opts);
    if (s != NULL) { set_error(api, s); return NULL; }
    (void)api->SetIntraOpNumThreads(opts, threads > 0 ? threads : 4);
    (void)api->SetInterOpNumThreads(opts, 1);
    (void)api->SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_ALL);
    s = api->CreateSession(env, path, opts, &session);
    api->ReleaseSessionOptions(opts);
    if (s != NULL) { set_error(api, s); return NULL; }
    return session;
}

JNIEXPORT jstring JNICALL
Java_com_uc_jingting_OpusMtEngine_nativeLastError(JNIEnv* env, jclass clazz) {
    (void)clazz;
    return (*env)->NewStringUTF(env, g_last_error);
}

JNIEXPORT jlong JNICALL
Java_com_uc_jingting_OpusMtEngine_nativeCreate(JNIEnv* env, jclass clazz,
                                               jstring encPath, jstring decPath,
                                               jint threads) {
    (void)clazz;
    const OrtApi* api = OrtGetApiBase()->GetApi(ORT_API_VERSION);
    if (api == NULL) {
        snprintf(g_last_error, sizeof(g_last_error), "ONNX Runtime API v%d unavailable",
                 ORT_API_VERSION);
        return 0;
    }
    MtEngine* e = (MtEngine*)calloc(1, sizeof(MtEngine));
    if (e == NULL) return 0;
    e->api = api;
    const char* enc = (*env)->GetStringUTFChars(env, encPath, NULL);
    const char* dec = (*env)->GetStringUTFChars(env, decPath, NULL);
    OrtStatus* s = api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "jingting-mt", &e->env);
    if (s == NULL) s = api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &e->mem);
    if (s == NULL) {
        e->encoder = create_session(api, e->env, enc, threads);
        if (e->encoder != NULL) e->decoder = create_session(api, e->env, dec, threads);
    } else {
        set_error(api, s);
    }
    (*env)->ReleaseStringUTFChars(env, encPath, enc);
    (*env)->ReleaseStringUTFChars(env, decPath, dec);
    if (e->encoder == NULL || e->decoder == NULL) {
        if (e->encoder) api->ReleaseSession(e->encoder);
        if (e->decoder) api->ReleaseSession(e->decoder);
        if (e->mem) api->ReleaseMemoryInfo(e->mem);
        if (e->env) api->ReleaseEnv(e->env);
        free(e);
        return 0;
    }
    g_last_error[0] = '\0';
    return (jlong)(intptr_t)e;
}

JNIEXPORT void JNICALL
Java_com_uc_jingting_OpusMtEngine_nativeDestroy(JNIEnv* env, jclass clazz, jlong handle) {
    (void)env; (void)clazz;
    MtEngine* e = (MtEngine*)(intptr_t)handle;
    if (e == NULL) return;
    if (e->encoder) e->api->ReleaseSession(e->encoder);
    if (e->decoder) e->api->ReleaseSession(e->decoder);
    if (e->mem) e->api->ReleaseMemoryInfo(e->mem);
    if (e->env) e->api->ReleaseEnv(e->env);
    free(e);
}

/* Translate one sentence: srcIds (with trailing EOS) -> target ids
 * (no start pad, no trailing EOS). NULL on error (see nativeLastError). */
JNIEXPORT jintArray JNICALL
Java_com_uc_jingting_OpusMtEngine_nativeTranslate(JNIEnv* env, jclass clazz,
                                                  jlong handle, jintArray srcIds,
                                                  jint maxLen) {
    (void)clazz;
    MtEngine* e = (MtEngine*)(intptr_t)handle;
    if (e == NULL) return NULL;
    const OrtApi* api = e->api;
    jsize srcLen = (*env)->GetArrayLength(env, srcIds);
    if (srcLen <= 0 || srcLen > MT_MAX_SRC) srcLen = srcLen > MT_MAX_SRC ? MT_MAX_SRC : srcLen;
    if (srcLen <= 0) return NULL;
    jint* src = (*env)->GetIntArrayElements(env, srcIds, NULL);
    if (src == NULL) return NULL;

    int64_t* encIds = (int64_t*)malloc(sizeof(int64_t) * srcLen);
    int64_t* encMask = (int64_t*)malloc(sizeof(int64_t) * srcLen);
    for (int i = 0; i < srcLen; i++) { encIds[i] = src[i]; encMask[i] = 1; }
    (*env)->ReleaseIntArrayElements(env, srcIds, src, JNI_ABORT);

    OrtValue* inIds = NULL;
    OrtValue* inMask = NULL;
    OrtValue* hidden = NULL;
    int64_t encShape[2] = {1, srcLen};
    jintArray result = NULL;
    int32_t tgt[MT_MAX_TGT];
    int tgtLen = 0;
    int limit = maxLen > 0 && maxLen < MT_MAX_TGT ? maxLen : MT_MAX_TGT;

    CHECK(api, api->CreateTensorWithDataAsOrtValue(e->mem, encIds,
        sizeof(int64_t) * srcLen, encShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &inIds));
    CHECK(api, api->CreateTensorWithDataAsOrtValue(e->mem, encMask,
        sizeof(int64_t) * srcLen, encShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &inMask));
    {
        const char* inNames[2] = {"input_ids", "attention_mask"};
        const char* outNames[1] = {"last_hidden_state"};
        OrtValue* inputs[2] = {inIds, inMask};
        CHECK(api, api->Run(e->encoder, NULL, inNames, (const OrtValue* const*)inputs, 2,
                            outNames, 1, &hidden));
    }

    /* Greedy decode; decoder input starts with the pad/start token. */
    int64_t decIds[MT_MAX_TGT + 1];
    decIds[0] = MT_PAD_ID;
    int decLen = 1;
    for (int step = 0; step < limit; step++) {
        OrtValue* dIds = NULL;
        OrtValue* logits = NULL;
        int64_t decShape[2] = {1, decLen};
        OrtStatus* s = api->CreateTensorWithDataAsOrtValue(e->mem, decIds,
            sizeof(int64_t) * decLen, decShape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &dIds);
        if (s == NULL) {
            const char* inNames[3] = {"input_ids", "encoder_hidden_states",
                                      "encoder_attention_mask"};
            const char* outNames[1] = {"logits"};
            OrtValue* inputs[3] = {dIds, hidden, inMask};
            s = api->Run(e->decoder, NULL, inNames, (const OrtValue* const*)inputs, 3,
                         outNames, 1, &logits);
        }
        if (dIds) api->ReleaseValue(dIds);
        if (s != NULL) { set_error(api, s); goto fail; }
        float* data = NULL;
        s = api->GetTensorMutableData(logits, (void**)&data);
        if (s != NULL) { api->ReleaseValue(logits); set_error(api, s); goto fail; }
        const float* row = data + (size_t)(decLen - 1) * MT_VOCAB;
        int best = MT_EOS_ID;
        float bestScore = -1e30f;
        for (int v = 0; v < MT_VOCAB; v++) {
            if (v == MT_PAD_ID || v == MT_UNK_ID) continue;
            float score = row[v];
            /* mild repetition penalty for tokens already produced */
            for (int k = 0; k < tgtLen; k++) {
                if (tgt[k] == v) { score = score > 0 ? score / 1.3f : score * 1.3f; break; }
            }
            if (score > bestScore) { bestScore = score; best = v; }
        }
        api->ReleaseValue(logits);
        if (best == MT_EOS_ID) break;
        tgt[tgtLen++] = best;
        decIds[decLen++] = best;
        /* stop runaway repetition of the same token */
        if (tgtLen >= 4 && tgt[tgtLen-1] == tgt[tgtLen-2]
                && tgt[tgtLen-2] == tgt[tgtLen-3] && tgt[tgtLen-3] == tgt[tgtLen-4]) {
            tgtLen -= 3;
            break;
        }
    }

    result = (*env)->NewIntArray(env, tgtLen);
    if (result != NULL && tgtLen > 0)
        (*env)->SetIntArrayRegion(env, result, 0, tgtLen, (const jint*)tgt);
fail:
    if (hidden) api->ReleaseValue(hidden);
    if (inIds) api->ReleaseValue(inIds);
    if (inMask) api->ReleaseValue(inMask);
    free(encIds);
    free(encMask);
    return result;
}
