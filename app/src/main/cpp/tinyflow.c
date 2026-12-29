// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>
#include <string.h>
#include "tinyasr.h"

#define METHOD(name) JNICALL Java_org_tinyflow_TinyAsr_##name
#define MODEL ((tinyasr_models *)(intptr_t)handle)
#define SESSION ((tinyasr_session *)(intptr_t)handle)

static void fail(JNIEnv *env, const char *reason) {
    if (!(*env)->ExceptionCheck(env)) {
        jclass error = (*env)->FindClass(env, "java/lang/IllegalStateException");
        if (error) (*env)->ThrowNew(env, error, reason);
    }
}

JNIEXPORT jlong METHOD(load)(JNIEnv *env, jobject obj, jstring asr, jstring vad, jstring para) {
    char error[512] = {0};
    const char *a = (*env)->GetStringUTFChars(env, asr, NULL);
    const char *v = a ? (*env)->GetStringUTFChars(env, vad, NULL) : NULL;
    const char *p = v ? (*env)->GetStringUTFChars(env, para, NULL) : NULL;
    tinyasr_models *model = p ? tinyasr_load_file(a, v, error, sizeof error) : NULL;
    if (model && !tinyasr_set_para_file(model, p, error, sizeof error)) {
        tinyasr_free(model);
        model = NULL;
    }
    if (a) (*env)->ReleaseStringUTFChars(env, asr, a);
    if (v) (*env)->ReleaseStringUTFChars(env, vad, v);
    if (p) (*env)->ReleaseStringUTFChars(env, para, p);
    if (!model) fail(env, error);
    else tinyasr_set_threads(model, 2);
    return (jlong)(intptr_t)model;
}

JNIEXPORT jlong METHOD(start)(JNIEnv *env, jobject obj, jlong handle, jstring lang) {
    char error[512] = {0};
    const char *language = (*env)->GetStringUTFChars(env, lang, NULL);
    if (!language) return 0;
    tinyasr_session *s = tinyasr_session_new(MODEL, language, NULL, 4, 0, error, sizeof error);
    (*env)->ReleaseStringUTFChars(env, lang, language);
    if (!s) fail(env, error);
    return (jlong)(intptr_t)s;
}

// Copy the library-owned UTF-8 before another push invalidates it. JNI strings use modified UTF-8.
static jbyteArray events(JNIEnv *env, const char *json) {
    if (!json) {
        fail(env, "No TinyASR result");
        return NULL;
    }
    jsize n = (jsize)strlen(json);
    jbyteArray bytes = (*env)->NewByteArray(env, n);
    if (bytes) (*env)->SetByteArrayRegion(env, bytes, 0, n, (const jbyte *)json);
    return bytes;
}

JNIEXPORT jbyteArray METHOD(push)(JNIEnv *env, jobject obj, jlong handle, jshortArray pcm, jint n) {
    jshort input[1600];
    float samples[1600];
    if (n <= 0 || n > 1600 || n > (*env)->GetArrayLength(env, pcm)) {
        fail(env, "Invalid PCM chunk");
        return NULL;
    }
    (*env)->GetShortArrayRegion(env, pcm, 0, n, input);
    if ((*env)->ExceptionCheck(env)) return NULL;
    for (int i = 0; i < n; i++) samples[i] = input[i] / 32768.0f;
    return events(env, tinyasr_session_push(SESSION, samples, (size_t)n));
}

JNIEXPORT jbyteArray METHOD(finish)(JNIEnv *env, jobject obj, jlong handle) {
    return events(env, tinyasr_session_finish(SESSION));
}

JNIEXPORT void METHOD(end)(JNIEnv *env, jobject obj, jlong handle) {
    tinyasr_session_free(SESSION);
}

JNIEXPORT void METHOD(unload)(JNIEnv *env, jobject obj, jlong handle) {
    tinyasr_free(MODEL);
}
