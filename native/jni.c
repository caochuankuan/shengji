// JNI bridge between com.shengji.asr.engine.Native and the tinyasr / tinylid C API.
// Strings cross the boundary as UTF-8 byte arrays: JNI's modified UTF-8 cannot carry
// 4-byte characters (rare CJK ideographs, emoji).
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "tinyasr.h"
#include "tinylid.h"

#define FN(name) Java_com_shengji_asr_engine_Native_##name
#define PTR(h) ((void *)(intptr_t)(h))
#define HANDLE(p) ((jlong)(intptr_t)(p))

static jbyteArray to_bytes(JNIEnv *env, const char *s) {
    if (!s) return NULL;
    jsize n = (jsize)strlen(s);
    jbyteArray a = (*env)->NewByteArray(env, n);
    if (a) (*env)->SetByteArrayRegion(env, a, 0, n, (const jbyte *)s);
    return a;
}

static char *from_bytes(JNIEnv *env, jbyteArray a) {
    jsize n = a ? (*env)->GetArrayLength(env, a) : 0;
    char *s = malloc((size_t)n + 1);
    if (!s) abort();
    if (n) (*env)->GetByteArrayRegion(env, a, 0, n, (jbyte *)s);
    s[n] = 0;
    return s;
}

static void fail(JNIEnv *env, const char *msg) {
    jclass c = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (c) (*env)->ThrowNew(env, c, msg && *msg ? msg : "tinyasr error");
}

static double now_s(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (double)t.tv_sec + (double)t.tv_nsec / 1e9;
}

static uint8_t *read_file(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    uint8_t *b = n > 0 ? malloc((size_t)n) : NULL;
    if (b && fread(b, 1, (size_t)n, f) != (size_t)n) { free(b); b = NULL; }
    fclose(f);
    *len = n > 0 ? (size_t)n : 0;
    return b;
}

// Picks the performance cores and pins the calling thread to them.
JNIEXPORT jint JNICALL FN(pinToBigCores)(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    int cap[64], n = 0, max = 0, min = 1 << 30;
    for (; n < 64; n++) {
        char path[80];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
        if (cap[n] > 0 && cap[n] < min) min = cap[n];
    }
    if (n == 0 || max <= 0) return 0;
    if (max == min) return n > 4 ? 4 : n;  // homogeneous CPU: no pinning needed
    int top = 0;
    for (int i = 0; i < n; i++) if (cap[i] * 10 >= max * 9) top++;
    int limit = top >= 2 ? max * 9 / 10 : max * 6 / 10;
    cpu_set_t set;
    CPU_ZERO(&set);
    int big = 0;
    for (int i = 0; i < n; i++) if (cap[i] >= limit && cap[i] > min) { CPU_SET(i, &set); big++; }
    if (big == 0) return 1;
    sched_setaffinity(0, sizeof set, &set);
    return big > 4 ? 4 : big;
}

JNIEXPORT jlong JNICALL FN(load)(JNIEnv *env, jclass cls, jbyteArray asr, jbyteArray vad, jbyteArray para, jint threads) {
    (void)cls;
    char err[512] = "";
    char *a = from_bytes(env, asr), *v = from_bytes(env, vad), *p = from_bytes(env, para);
    tinyasr_models *m = tinyasr_load_file(a, v, err, sizeof err);
    if (m) {
        if (*p) tinyasr_set_para_file(m, p, err, sizeof err);  // paragraphs are optional
        tinyasr_set_threads(m, (uint32_t)threads);
    } else fail(env, err);
    free(a); free(v); free(p);
    return HANDLE(m);
}

JNIEXPORT void JNICALL FN(free)(JNIEnv *env, jclass cls, jlong m) { (void)env; (void)cls; tinyasr_free(PTR(m)); }

JNIEXPORT jbyteArray JNICALL FN(langs)(JNIEnv *env, jclass cls, jlong m) {
    (void)cls;
    char buf[4096] = "";
    size_t used = 0;
    for (uint32_t i = 0, n = tinyasr_lang_count(PTR(m)); i < n; i++) {
        const char *l = tinyasr_lang(PTR(m), i);
        if (!l || used + strlen(l) + 2 >= sizeof buf) break;
        if (used) buf[used++] = ',';
        strcpy(buf + used, l);
        used += strlen(l);
    }
    return to_bytes(env, buf);
}

JNIEXPORT jlong JNICALL FN(sessionNew)(JNIEnv *env, jclass cls, jlong m, jbyteArray lang, jint beam, jboolean lowCpu, jbyteArray ctx) {
    (void)cls;
    char err[512] = "";
    char *l = from_bytes(env, lang), *c = from_bytes(env, ctx);
    tinyasr_session *s = tinyasr_session_new(PTR(m), l, now_s, (uint32_t)beam, lowCpu ? 1 : 0, err, sizeof err);
    if (!s) fail(env, err);
    else if (*c) tinyasr_session_set_hotwords(s, c, 0);
    free(l); free(c);
    return HANDLE(s);
}

JNIEXPORT jbyteArray JNICALL FN(sessionPush)(JNIEnv *env, jclass cls, jlong s, jfloatArray pcm, jint n) {
    (void)cls;
    jfloat *x = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (!x) return NULL;
    const char *r = tinyasr_session_push(PTR(s), x, (size_t)n);
    (*env)->ReleaseFloatArrayElements(env, pcm, x, JNI_ABORT);
    return to_bytes(env, r);
}

JNIEXPORT jbyteArray JNICALL FN(sessionFinish)(JNIEnv *env, jclass cls, jlong s) { (void)cls; return to_bytes(env, tinyasr_session_finish(PTR(s))); }
JNIEXPORT void JNICALL FN(sessionFree)(JNIEnv *env, jclass cls, jlong s) { (void)env; (void)cls; tinyasr_session_free(PTR(s)); }

JNIEXPORT jlong JNICALL FN(fileNew)(JNIEnv *env, jclass cls, jlong m, jbyteArray lang, jint beam, jbyteArray ctx) {
    (void)cls;
    char err[512] = "";
    char *l = from_bytes(env, lang), *c = from_bytes(env, ctx);
    tinyasr_file *f = tinyasr_file_new(PTR(m), l, (uint32_t)beam, err, sizeof err);
    if (!f) fail(env, err);
    else if (*c) tinyasr_file_set_hotwords(f, c, 0);
    free(l); free(c);
    return HANDLE(f);
}

JNIEXPORT void JNICALL FN(filePush)(JNIEnv *env, jclass cls, jlong f, jfloatArray pcm, jint n) {
    (void)cls;
    jfloat *x = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (!x) return;
    tinyasr_file_push(PTR(f), x, (size_t)n);
    (*env)->ReleaseFloatArrayElements(env, pcm, x, JNI_ABORT);
}

JNIEXPORT void JNICALL FN(fileFinish)(JNIEnv *env, jclass cls, jlong f) { (void)env; (void)cls; tinyasr_file_finish(PTR(f)); }
JNIEXPORT jbyteArray JNICALL FN(fileNext)(JNIEnv *env, jclass cls, jlong f) { (void)cls; return to_bytes(env, tinyasr_file_next(PTR(f))); }
JNIEXPORT jfloat JNICALL FN(filePosition)(JNIEnv *env, jclass cls, jlong f) { (void)env; (void)cls; return tinyasr_file_position(PTR(f)); }
JNIEXPORT void JNICALL FN(fileFree)(JNIEnv *env, jclass cls, jlong f) { (void)env; (void)cls; tinyasr_file_free(PTR(f)); }

JNIEXPORT jlong JNICALL FN(lidLoad)(JNIEnv *env, jclass cls, jbyteArray model, jbyteArray vad, jint threads) {
    (void)cls;
    char *a = from_bytes(env, model), *v = from_bytes(env, vad);
    size_t an = 0, vn = 0;
    uint8_t *ab = read_file(a, &an), *vb = read_file(v, &vn);
    TinylidModel *m = ab ? tinylid_load(ab, an) : NULL;
    if (m) {
        if (vb) tinylid_set_vad(m, vb, vn);
        tinylid_set_threads(m, (uint32_t)threads);
    } else fail(env, "cannot load tinylid model");
    free(a); free(v); free(ab); free(vb);
    return HANDLE(m);
}

JNIEXPORT jint JNICALL FN(lidSpeech)(JNIEnv *env, jclass cls, jlong m, jfloatArray pcm, jint n) {
    (void)cls;
    if (n <= 0) return 0;
    jfloat *x = (*env)->GetFloatArrayElements(env, pcm, NULL);
    float *out = malloc(sizeof(float) * (size_t)n);
    int64_t r = (x && out) ? tinylid_speech(PTR(m), x, (size_t)n, out) : -1;
    if (x) (*env)->ReleaseFloatArrayElements(env, pcm, x, JNI_ABORT);
    free(out);
    return (jint)r;
}

// Returns "code\tprobability" or NULL when no speech / no known candidate.
JNIEXPORT jbyteArray JNICALL FN(lidDetect)(JNIEnv *env, jclass cls, jlong m, jfloatArray pcm, jint n, jbyteArray cands) {
    (void)cls;
    if (n <= 0) return NULL;
    char *c = from_bytes(env, cands);
    jfloat *x = (*env)->GetFloatArrayElements(env, pcm, NULL);
    char lang[64] = "", out[128];
    float p = 0;
    int r = x ? tinylid_detect(PTR(m), x, (size_t)n, c, lang, sizeof lang, &p) : -1;
    if (x) (*env)->ReleaseFloatArrayElements(env, pcm, x, JNI_ABORT);
    free(c);
    if (r != 1) return NULL;
    int milli = (int)(p * 1000.0f + 0.5f);
    snprintf(out, sizeof out, "%s\t%d", lang, milli);
    return to_bytes(env, out);
}
