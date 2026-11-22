/* JNI bridge to google/liblc3 (Apache-2.0, vendored unmodified in ./liblc3, upstream commit 8e1e722c).
 * Ported from evenapp v1 android/app/src/main/cpp/lc3_jni.c (MIT, same author), with bounds checks added:
 * the frame bytes come from the glasses, so every length is checked before liblc3 sees it.
 *
 * One library serves two Kotlin classes (net.prototux.nothingeven.platform.{android,desktop}.audio.Lc3Jni),
 * so EXPORT_FOR below defines every entry point once per class.
 *
 * G2 microphone: 40-byte LC3 frames, 10 ms, 16 kHz mono (evenapp v1 docs/AUDIO.md, PROTOCOL_V2.md §6). */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "lc3.h"

enum { KIND_DECODER = 1, KIND_ENCODER = 2 };

typedef struct {
    int kind;
    int samples; /* PCM samples per frame */
    void *mem;   /* liblc3 state, owned */
    void *codec; /* lc3_decoder_t or lc3_encoder_t living in mem */
} codec_t;

static jlong codec_new(int kind, jint dt_us, jint sr_hz) {
    int samples = lc3_frame_samples(dt_us, sr_hz);
    if (samples <= 0 || samples > LC3_MAX_FRAME_SAMPLES) return 0;
    unsigned size = kind == KIND_DECODER ? lc3_decoder_size(dt_us, sr_hz) : lc3_encoder_size(dt_us, sr_hz);
    if (!size) return 0;
    codec_t *c = calloc(1, sizeof(codec_t));
    if (!c) return 0;
    c->mem = malloc(size);
    if (c->mem) {
        c->codec = kind == KIND_DECODER ? (void *)lc3_setup_decoder(dt_us, sr_hz, 0, c->mem)
                                        : (void *)lc3_setup_encoder(dt_us, sr_hz, 0, c->mem);
    }
    if (!c->codec) {
        free(c->mem);
        free(c);
        return 0;
    }
    c->kind = kind;
    c->samples = samples;
    return (jlong)(intptr_t)c;
}

static void codec_free(jlong handle) {
    codec_t *c = (codec_t *)(intptr_t)handle;
    if (!c) return;
    free(c->mem);
    free(c);
}

/* Decodes one frame into out[0..samples), or runs packet-loss concealment when frame is NULL.
 * Returns 0 (decoded), 1 (concealed) or -1 (bad arguments or a decoder error). */
static jint codec_decode(JNIEnv *env, jlong handle, jbyteArray frame, jint off, jint len, jshortArray out) {
    codec_t *c = (codec_t *)(intptr_t)handle;
    if (!c || c->kind != KIND_DECODER || !out) return -1;
    if ((*env)->GetArrayLength(env, out) < c->samples) return -1;
    uint8_t in[LC3_MAX_FRAME_BYTES];
    int16_t pcm[LC3_MAX_FRAME_SAMPLES];
    int ret;
    if (frame) {
        jsize n = (*env)->GetArrayLength(env, frame);
        if (off < 0 || len < LC3_MIN_FRAME_BYTES || len > LC3_MAX_FRAME_BYTES || off > n - len) return -1;
        (*env)->GetByteArrayRegion(env, frame, off, len, (jbyte *)in);
        ret = lc3_decode((lc3_decoder_t)c->codec, in, len, LC3_PCM_FORMAT_S16, pcm, 1);
    } else {
        ret = lc3_decode((lc3_decoder_t)c->codec, NULL, 0, LC3_PCM_FORMAT_S16, pcm, 1);
    }
    if (ret < 0) return -1;
    (*env)->SetShortArrayRegion(env, out, 0, c->samples, pcm);
    return ret;
}

/* Encodes one frame of samples into nbytes; NULL on bad arguments or an encoder error. */
static jbyteArray codec_encode(JNIEnv *env, jlong handle, jshortArray pcm, jint nbytes) {
    codec_t *c = (codec_t *)(intptr_t)handle;
    if (!c || c->kind != KIND_ENCODER || !pcm) return NULL;
    if (nbytes < LC3_MIN_FRAME_BYTES || nbytes > LC3_MAX_FRAME_BYTES) return NULL;
    if ((*env)->GetArrayLength(env, pcm) < c->samples) return NULL;
    int16_t in[LC3_MAX_FRAME_SAMPLES];
    uint8_t buf[LC3_MAX_FRAME_BYTES];
    (*env)->GetShortArrayRegion(env, pcm, 0, c->samples, in);
    if (lc3_encode((lc3_encoder_t)c->codec, LC3_PCM_FORMAT_S16, in, 1, nbytes, buf) < 0) return NULL;
    jbyteArray out = (*env)->NewByteArray(env, nbytes);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, nbytes, (jbyte *)buf);
    return out;
}

#define JNI_NAME(platform, method) Java_net_prototux_nothingeven_platform_##platform##_audio_Lc3Jni_##method

#define EXPORT_FOR(platform)                                                                                  \
    JNIEXPORT jlong JNICALL JNI_NAME(platform, newDecoder)(JNIEnv *env, jclass cls, jint dt_us, jint sr_hz) { \
        return codec_new(KIND_DECODER, dt_us, sr_hz);                                                        \
    }                                                                                                         \
    JNIEXPORT jlong JNICALL JNI_NAME(platform, newEncoder)(JNIEnv *env, jclass cls, jint dt_us, jint sr_hz) { \
        return codec_new(KIND_ENCODER, dt_us, sr_hz);                                                        \
    }                                                                                                         \
    JNIEXPORT void JNICALL JNI_NAME(platform, release)(JNIEnv *env, jclass cls, jlong handle) {               \
        codec_free(handle);                                                                                   \
    }                                                                                                         \
    JNIEXPORT jint JNICALL JNI_NAME(platform, decode)(JNIEnv *env, jclass cls, jlong handle, jbyteArray frame, \
                                                      jint off, jint len, jshortArray out) {                  \
        return codec_decode(env, handle, frame, off, len, out);                                               \
    }                                                                                                         \
    JNIEXPORT jbyteArray JNICALL JNI_NAME(platform, encode)(JNIEnv *env, jclass cls, jlong handle,            \
                                                            jshortArray pcm, jint nbytes) {                   \
        return codec_encode(env, handle, pcm, nbytes);                                                        \
    }

EXPORT_FOR(android)
EXPORT_FOR(desktop)
