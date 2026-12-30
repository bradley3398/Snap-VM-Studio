/*
 * SnapVM Studio — Self-contained Android AAudio backend for QEMU 11.2.0 (`-audiodev aaudio,id=snd0`).
 *
 * Uses QEMU 11.2.0's AudioMixengBackend QOM interface and dynamically loads Android's
 * system `libaaudio.so` via `dlopen()` so zero extra DT_NEEDED entries are added and
 * audio gracefully degrades to silent discard if AAudio is unavailable.
 *
 * Uses condition-variable signaling (no 10 ms polling jitter), generous buffer capacity
 * headroom (8192 frames) to absorb WDDM/DXVK logon CPU bursts, explicit aaudio_result_t
 * + xrun diagnostics (capped with cap_reached=1), and automatic stream reopen on
 * AAUDIO_ERROR_DISCONNECTED (-899).
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */

#include "qemu/osdep.h"
#include "qemu/module.h"
#include "qemu/audio.h"
#include "qom/object.h"

#define AUDIO_CAP "aaudio"
#include "audio_int.h"

#include <dlfcn.h>
#include <errno.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define TYPE_AUDIO_AAUDIO "audio-aaudio"
OBJECT_DECLARE_SIMPLE_TYPE(AudioAAudio, AUDIO_AAUDIO)

struct AudioAAudio {
    AudioMixengBackend parent_obj;
};

/* Minimal Android AAudio ABI definitions (API 26+) so we need zero NDK header coupling */
typedef int32_t aaudio_result_t;
typedef int32_t aaudio_direction_t;
typedef int32_t aaudio_format_t;
typedef int32_t aaudio_sharing_mode_t;
typedef int32_t aaudio_performance_mode_t;

typedef struct AAudioStreamBuilderStruct AAudioStreamBuilder;
typedef struct AAudioStreamStruct AAudioStream;

enum {
    SNAP_AAUDIO_OK = 0,
    SNAP_AAUDIO_ERROR_DISCONNECTED = -899,
    SNAP_AAUDIO_DIRECTION_OUTPUT = 0,
    SNAP_AAUDIO_FORMAT_PCM_I16 = 1,
    SNAP_AAUDIO_SHARING_MODE_SHARED = 1,
    SNAP_AAUDIO_PERFORMANCE_MODE_NONE = 10,
};

typedef aaudio_result_t (*pfn_AAudio_createStreamBuilder)(AAudioStreamBuilder **builder);
typedef aaudio_result_t (*pfn_AAudioStreamBuilder_delete)(AAudioStreamBuilder *builder);
typedef void (*pfn_AAudioStreamBuilder_setDirection)(AAudioStreamBuilder *builder, aaudio_direction_t direction);
typedef void (*pfn_AAudioStreamBuilder_setSampleRate)(AAudioStreamBuilder *builder, int32_t sampleRate);
typedef void (*pfn_AAudioStreamBuilder_setChannelCount)(AAudioStreamBuilder *builder, int32_t channelCount);
typedef void (*pfn_AAudioStreamBuilder_setFormat)(AAudioStreamBuilder *builder, aaudio_format_t format);
typedef void (*pfn_AAudioStreamBuilder_setSharingMode)(AAudioStreamBuilder *builder, aaudio_sharing_mode_t sharingMode);
typedef void (*pfn_AAudioStreamBuilder_setPerformanceMode)(AAudioStreamBuilder *builder, aaudio_performance_mode_t mode);
typedef void (*pfn_AAudioStreamBuilder_setBufferCapacityInFrames)(AAudioStreamBuilder *builder, int32_t numFrames);
typedef aaudio_result_t (*pfn_AAudioStreamBuilder_openStream)(AAudioStreamBuilder *builder, AAudioStream **stream);
typedef aaudio_result_t (*pfn_AAudioStream_requestStart)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_requestStop)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_close)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_write)(AAudioStream *stream, const void *buffer, int32_t numFrames, int64_t timeoutNanoseconds);
typedef int32_t (*pfn_AAudioStream_getFramesPerBurst)(AAudioStream *stream);
typedef int32_t (*pfn_AAudioStream_getBufferCapacityInFrames)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_setBufferSizeInFrames)(AAudioStream *stream, int32_t numFrames);
typedef int32_t (*pfn_AAudioStream_getXRunCount)(AAudioStream *stream);

typedef struct SnapAAudioApi {
    void *handle;
    pfn_AAudio_createStreamBuilder createStreamBuilder;
    pfn_AAudioStreamBuilder_delete deleteBuilder;
    pfn_AAudioStreamBuilder_setDirection setDirection;
    pfn_AAudioStreamBuilder_setSampleRate setSampleRate;
    pfn_AAudioStreamBuilder_setChannelCount setChannelCount;
    pfn_AAudioStreamBuilder_setFormat setFormat;
    pfn_AAudioStreamBuilder_setSharingMode setSharingMode;
    pfn_AAudioStreamBuilder_setPerformanceMode setPerformanceMode;
    pfn_AAudioStreamBuilder_setBufferCapacityInFrames setBufferCapacityInFrames;
    pfn_AAudioStreamBuilder_openStream openStream;
    pfn_AAudioStream_requestStart requestStart;
    pfn_AAudioStream_requestStop requestStop;
    pfn_AAudioStream_close closeStream;
    pfn_AAudioStream_write writeStream;
    pfn_AAudioStream_getFramesPerBurst getFramesPerBurst;
    pfn_AAudioStream_getBufferCapacityInFrames getBufferCapacityInFrames;
    pfn_AAudioStream_setBufferSizeInFrames setBufferSizeInFrames;
    pfn_AAudioStream_getXRunCount getXRunCount;
    int loaded;
} SnapAAudioApi;

static SnapAAudioApi g_aaudio_api;
static pthread_once_t g_aaudio_once = PTHREAD_ONCE_INIT;

static void snap_aaudio_load_once(void)
{
    void *h = dlopen("libaaudio.so", RTLD_NOW | RTLD_LOCAL);
    const char *err1 = (h == NULL) ? dlerror() : NULL;
    if (!h) {
        h = dlopen("/system/lib64/libaaudio.so", RTLD_NOW | RTLD_LOCAL);
    }
    if (!h) {
        const char *err2 = dlerror();
        fprintf(stderr,
                "[SNAPVM-AAUDIO] dlopen(libaaudio.so) failed err1=%s err2=%s\n",
                err1 ? err1 : "none", err2 ? err2 : "unknown");
        return;
    }
    g_aaudio_api.handle = h;
    g_aaudio_api.createStreamBuilder = (pfn_AAudio_createStreamBuilder)dlsym(h, "AAudio_createStreamBuilder");
    g_aaudio_api.deleteBuilder = (pfn_AAudioStreamBuilder_delete)dlsym(h, "AAudioStreamBuilder_delete");
    g_aaudio_api.setDirection = (pfn_AAudioStreamBuilder_setDirection)dlsym(h, "AAudioStreamBuilder_setDirection");
    g_aaudio_api.setSampleRate = (pfn_AAudioStreamBuilder_setSampleRate)dlsym(h, "AAudioStreamBuilder_setSampleRate");
    g_aaudio_api.setChannelCount = (pfn_AAudioStreamBuilder_setChannelCount)dlsym(h, "AAudioStreamBuilder_setChannelCount");
    g_aaudio_api.setFormat = (pfn_AAudioStreamBuilder_setFormat)dlsym(h, "AAudioStreamBuilder_setFormat");
    g_aaudio_api.setSharingMode = (pfn_AAudioStreamBuilder_setSharingMode)dlsym(h, "AAudioStreamBuilder_setSharingMode");
    g_aaudio_api.setPerformanceMode = (pfn_AAudioStreamBuilder_setPerformanceMode)dlsym(h, "AAudioStreamBuilder_setPerformanceMode");
    g_aaudio_api.setBufferCapacityInFrames = (pfn_AAudioStreamBuilder_setBufferCapacityInFrames)dlsym(h, "AAudioStreamBuilder_setBufferCapacityInFrames");
    g_aaudio_api.openStream = (pfn_AAudioStreamBuilder_openStream)dlsym(h, "AAudioStreamBuilder_openStream");
    g_aaudio_api.requestStart = (pfn_AAudioStream_requestStart)dlsym(h, "AAudioStream_requestStart");
    g_aaudio_api.requestStop = (pfn_AAudioStream_requestStop)dlsym(h, "AAudioStream_requestStop");
    g_aaudio_api.closeStream = (pfn_AAudioStream_close)dlsym(h, "AAudioStream_close");
    g_aaudio_api.writeStream = (pfn_AAudioStream_write)dlsym(h, "AAudioStream_write");
    g_aaudio_api.getFramesPerBurst = (pfn_AAudioStream_getFramesPerBurst)dlsym(h, "AAudioStream_getFramesPerBurst");
    g_aaudio_api.getBufferCapacityInFrames = (pfn_AAudioStream_getBufferCapacityInFrames)dlsym(h, "AAudioStream_getBufferCapacityInFrames");
    g_aaudio_api.setBufferSizeInFrames = (pfn_AAudioStream_setBufferSizeInFrames)dlsym(h, "AAudioStream_setBufferSizeInFrames");
    g_aaudio_api.getXRunCount = (pfn_AAudioStream_getXRunCount)dlsym(h, "AAudioStream_getXRunCount");

    if (g_aaudio_api.createStreamBuilder &&
        g_aaudio_api.deleteBuilder &&
        g_aaudio_api.setDirection &&
        g_aaudio_api.setSampleRate &&
        g_aaudio_api.setChannelCount &&
        g_aaudio_api.setFormat &&
        g_aaudio_api.openStream &&
        g_aaudio_api.requestStart &&
        g_aaudio_api.requestStop &&
        g_aaudio_api.closeStream &&
        g_aaudio_api.writeStream) {
        g_aaudio_api.loaded = 1;
    } else {
        fprintf(stderr, "[SNAPVM-AAUDIO] libaaudio.so loaded but required AAudio symbols missing\n");
    }
}

#define SNAP_AAUDIO_RING_BYTES        (131072u) /* power of 2, ~682 ms @ 48 kHz S16 stereo */
#define SNAP_AAUDIO_RING_MASK         (SNAP_AAUDIO_RING_BYTES - 1u)
#define SNAP_AAUDIO_CAPACITY_FRAMES   (8192)
#define SNAP_AAUDIO_TARGET_BUF_FRAMES (4096)
#define SNAP_AAUDIO_ERR_LOG_CAP       (12u)

typedef struct AAudioVoiceOut {
    HWVoiceOut hw;
    AAudioStream *stream;
    pthread_t thread;
    pthread_mutex_t lock;
    pthread_cond_t cond;
    int thread_running;
    int stop_requested;
    int enabled;
    int sample_rate;
    int channels;
    uint32_t read_pos;
    uint32_t write_pos;
    uint32_t err_log_count;
    uint32_t drop_count;
    int32_t last_xrun_count;
    uint8_t ring[SNAP_AAUDIO_RING_BYTES];
} AAudioVoiceOut;

typedef struct AAudioVoiceIn {
    HWVoiceIn hw;
    uint8_t silence[4096];
} AAudioVoiceIn;

static AAudioStream *snap_aaudio_open_stream(int sample_rate, int channels, const char *reason)
{
    if (!g_aaudio_api.loaded) {
        return NULL;
    }
    AAudioStreamBuilder *builder = NULL;
    aaudio_result_t rc = g_aaudio_api.createStreamBuilder(&builder);
    if (rc != SNAP_AAUDIO_OK || builder == NULL) {
        fprintf(stderr, "[SNAPVM-AAUDIO] createStreamBuilder failed reason=%s rc=%d\n",
                reason ? reason : "init", (int)rc);
        return NULL;
    }

    g_aaudio_api.setDirection(builder, SNAP_AAUDIO_DIRECTION_OUTPUT);
    g_aaudio_api.setSampleRate(builder, sample_rate);
    g_aaudio_api.setChannelCount(builder, channels);
    g_aaudio_api.setFormat(builder, SNAP_AAUDIO_FORMAT_PCM_I16);
    if (g_aaudio_api.setSharingMode) {
        g_aaudio_api.setSharingMode(builder, SNAP_AAUDIO_SHARING_MODE_SHARED);
    }
    if (g_aaudio_api.setPerformanceMode) {
        /* PERFORMANCE_MODE_NONE avoids Android's aggressive low-latency underruns
         * during WDDM/DXVK logon shader-compile bursts. */
        g_aaudio_api.setPerformanceMode(builder, SNAP_AAUDIO_PERFORMANCE_MODE_NONE);
    }
    if (g_aaudio_api.setBufferCapacityInFrames) {
        g_aaudio_api.setBufferCapacityInFrames(builder, SNAP_AAUDIO_CAPACITY_FRAMES);
    }

    AAudioStream *stream = NULL;
    rc = g_aaudio_api.openStream(builder, &stream);
    g_aaudio_api.deleteBuilder(builder);
    if (rc != SNAP_AAUDIO_OK || stream == NULL) {
        fprintf(stderr, "[SNAPVM-AAUDIO] openStream failed reason=%s rate=%d ch=%d rc=%d\n",
                reason ? reason : "init", sample_rate, channels, (int)rc);
        return NULL;
    }

    int32_t burst = g_aaudio_api.getFramesPerBurst ? g_aaudio_api.getFramesPerBurst(stream) : 0;
    int32_t cap = g_aaudio_api.getBufferCapacityInFrames ? g_aaudio_api.getBufferCapacityInFrames(stream) : 0;
    int32_t applied_buf = -1;
    if (g_aaudio_api.setBufferSizeInFrames) {
        int32_t desired = (burst > 0 && burst * 6 > SNAP_AAUDIO_TARGET_BUF_FRAMES)
            ? (burst * 6)
            : SNAP_AAUDIO_TARGET_BUF_FRAMES;
        if (cap > 0 && desired > cap) {
            desired = cap;
        }
        if (desired > 0) {
            applied_buf = (int32_t)g_aaudio_api.setBufferSizeInFrames(stream, desired);
        }
    }

    rc = g_aaudio_api.requestStart(stream);
    if (rc != SNAP_AAUDIO_OK) {
        fprintf(stderr, "[SNAPVM-AAUDIO] requestStart failed reason=%s rc=%d\n",
                reason ? reason : "init", (int)rc);
        g_aaudio_api.closeStream(stream);
        return NULL;
    }

    fprintf(stderr,
            "[SNAPVM-AAUDIO] opened reason=%s rate=%d ch=%d burst=%d cap=%d bufSize=%d\n",
            reason ? reason : "init", sample_rate, channels,
            (int)burst, (int)cap, (int)applied_buf);
    return stream;
}

static void *snap_aaudio_push_thread(void *arg)
{
    AAudioVoiceOut *vo = (AAudioVoiceOut *)arg;
    uint8_t chunk[4096];
    const int bytes_per_frame = (vo->channels > 0 ? vo->channels : 2) * 2;
    const int64_t write_timeout_ns = 50LL * 1000LL * 1000LL; /* 50 ms */

    while (1) {
        size_t avail = 0;
        AAudioStream *active_stream = NULL;

        pthread_mutex_lock(&vo->lock);
        while (!vo->stop_requested) {
            uint32_t pending = vo->write_pos - vo->read_pos;
            if (vo->enabled && pending >= (uint32_t)bytes_per_frame) {
                break;
            }
            struct timespec ts;
            clock_gettime(CLOCK_REALTIME, &ts);
            ts.tv_nsec += 50LL * 1000LL * 1000LL;
            if (ts.tv_nsec >= 1000000000LL) {
                ts.tv_sec += 1;
                ts.tv_nsec -= 1000000000LL;
            }
            (void)pthread_cond_timedwait(&vo->cond, &vo->lock, &ts);
        }
        if (vo->stop_requested) {
            pthread_mutex_unlock(&vo->lock);
            break;
        }
        uint32_t r = vo->read_pos;
        uint32_t w = vo->write_pos;
        uint32_t pending = w - r;
        if (pending >= (uint32_t)bytes_per_frame && vo->enabled) {
            avail = pending;
            if (avail > sizeof(chunk)) {
                avail = sizeof(chunk);
            }
            avail -= (avail % (size_t)bytes_per_frame);
            uint32_t first = SNAP_AAUDIO_RING_BYTES - (r & SNAP_AAUDIO_RING_MASK);
            if (first >= avail) {
                memcpy(chunk, vo->ring + (r & SNAP_AAUDIO_RING_MASK), avail);
            } else {
                memcpy(chunk, vo->ring + (r & SNAP_AAUDIO_RING_MASK), first);
                memcpy(chunk + first, vo->ring, avail - first);
            }
            vo->read_pos = r + (uint32_t)avail;
        }
        active_stream = vo->stream;
        pthread_mutex_unlock(&vo->lock);

        if (avail > 0 && active_stream && g_aaudio_api.loaded) {
            int32_t frames = (int32_t)(avail / (size_t)bytes_per_frame);
            aaudio_result_t rc = g_aaudio_api.writeStream(active_stream, chunk, frames, write_timeout_ns);
            if (rc < 0) {
                if (vo->err_log_count < SNAP_AAUDIO_ERR_LOG_CAP) {
                    vo->err_log_count++;
                    fprintf(stderr,
                            "[SNAPVM-AAUDIO] writeStream failed rc=%d frames=%d cap_reached=%u\n",
                            (int)rc, (int)frames,
                            (unsigned)(vo->err_log_count >= SNAP_AAUDIO_ERR_LOG_CAP ? 1u : 0u));
                }
                if (rc == SNAP_AAUDIO_ERROR_DISCONNECTED) {
                    g_aaudio_api.requestStop(active_stream);
                    g_aaudio_api.closeStream(active_stream);
                    AAudioStream *reopened = snap_aaudio_open_stream(
                        vo->sample_rate, vo->channels, "reconnect");
                    pthread_mutex_lock(&vo->lock);
                    vo->stream = reopened;
                    vo->last_xrun_count = 0;
                    pthread_mutex_unlock(&vo->lock);
                    if (reopened == NULL) {
                        usleep(20000);
                    }
                } else {
                    usleep(5000);
                }
            } else if (g_aaudio_api.getXRunCount) {
                int32_t xruns = g_aaudio_api.getXRunCount(active_stream);
                if (xruns > vo->last_xrun_count) {
                    int32_t delta = xruns - vo->last_xrun_count;
                    vo->last_xrun_count = xruns;
                    if (vo->err_log_count < SNAP_AAUDIO_ERR_LOG_CAP) {
                        vo->err_log_count++;
                        fprintf(stderr,
                                "[SNAPVM-AAUDIO] xrun total=%d delta=%d ringDrops=%u cap_reached=%u\n",
                                (int)xruns, (int)delta, (unsigned)vo->drop_count,
                                (unsigned)(vo->err_log_count >= SNAP_AAUDIO_ERR_LOG_CAP ? 1u : 0u));
                    }
                }
            }
        }
    }
    return NULL;
}

static int aaudio_init_out(HWVoiceOut *hw, struct audsettings *as)
{
    AAudioVoiceOut *vo = container_of(hw, AAudioVoiceOut, hw);
    struct audsettings obt_as;

    pthread_once(&g_aaudio_once, snap_aaudio_load_once);
    pthread_mutex_init(&vo->lock, NULL);
    pthread_cond_init(&vo->cond, NULL);

    obt_as.freq = (as->freq >= 8000 && as->freq <= 96000) ? as->freq : 48000;
    obt_as.nchannels = (as->nchannels == 1) ? 1 : 2;
    obt_as.fmt = AUDIO_FORMAT_S16;
    obt_as.big_endian = false;

    audio_pcm_init_info(&hw->info, &obt_as);
    hw->samples = 2048;

    vo->sample_rate = obt_as.freq;
    vo->channels = obt_as.nchannels;
    vo->read_pos = 0;
    vo->write_pos = 0;
    vo->enabled = 0;
    vo->stop_requested = 0;
    vo->thread_running = 0;
    vo->err_log_count = 0;
    vo->drop_count = 0;
    vo->last_xrun_count = 0;
    vo->stream = snap_aaudio_open_stream(vo->sample_rate, vo->channels, "init");

    if (vo->stream) {
        int rc = pthread_create(&vo->thread, NULL, snap_aaudio_push_thread, vo);
        if (rc == 0) {
            vo->thread_running = 1;
        } else {
            fprintf(stderr, "[SNAPVM-AAUDIO] pthread_create failed rc=%d\n", rc);
        }
    }

    return 0;
}

static void aaudio_fini_out(HWVoiceOut *hw)
{
    AAudioVoiceOut *vo = container_of(hw, AAudioVoiceOut, hw);

    pthread_mutex_lock(&vo->lock);
    vo->stop_requested = 1;
    vo->enabled = 0;
    pthread_cond_broadcast(&vo->cond);
    pthread_mutex_unlock(&vo->lock);

    if (vo->thread_running) {
        pthread_join(vo->thread, NULL);
        vo->thread_running = 0;
    }
    if (vo->stream && g_aaudio_api.loaded) {
        g_aaudio_api.requestStop(vo->stream);
        g_aaudio_api.closeStream(vo->stream);
        vo->stream = NULL;
    }
    pthread_cond_destroy(&vo->cond);
    pthread_mutex_destroy(&vo->lock);
}

static size_t aaudio_write(HWVoiceOut *hw, void *buf, size_t len)
{
    AAudioVoiceOut *vo = container_of(hw, AAudioVoiceOut, hw);
    const uint8_t *src = (const uint8_t *)buf;

    if (!vo->stream || !vo->enabled || len == 0) {
        return len;
    }

    pthread_mutex_lock(&vo->lock);
    uint32_t used = vo->write_pos - vo->read_pos;
    uint32_t free_bytes = SNAP_AAUDIO_RING_BYTES - used;
    if (len > free_bytes) {
        /* Drop oldest frames cleanly instead of stalling the QEMU main loop */
        uint32_t drop = (uint32_t)len - free_bytes;
        if (drop > used) {
            drop = used;
        }
        vo->read_pos += drop;
        vo->drop_count++;
        free_bytes = SNAP_AAUDIO_RING_BYTES - (vo->write_pos - vo->read_pos);
    }
    size_t to_copy = len < free_bytes ? len : free_bytes;
    uint32_t w = vo->write_pos;
    uint32_t first = SNAP_AAUDIO_RING_BYTES - (w & SNAP_AAUDIO_RING_MASK);
    if (first >= to_copy) {
        memcpy(vo->ring + (w & SNAP_AAUDIO_RING_MASK), src, to_copy);
    } else {
        memcpy(vo->ring + (w & SNAP_AAUDIO_RING_MASK), src, first);
        memcpy(vo->ring, src + first, to_copy - first);
    }
    vo->write_pos = w + (uint32_t)to_copy;
    pthread_cond_signal(&vo->cond);
    pthread_mutex_unlock(&vo->lock);

    return len;
}

static void aaudio_enable_out(HWVoiceOut *hw, bool enable)
{
    AAudioVoiceOut *vo = container_of(hw, AAudioVoiceOut, hw);
    pthread_mutex_lock(&vo->lock);
    vo->enabled = enable ? 1 : 0;
    if (!enable) {
        vo->read_pos = vo->write_pos;
    } else {
        pthread_cond_signal(&vo->cond);
    }
    pthread_mutex_unlock(&vo->lock);
}

static int aaudio_init_in(HWVoiceIn *hw, struct audsettings *as)
{
    struct audsettings obt_as = *as;
    obt_as.fmt = AUDIO_FORMAT_S16;
    obt_as.big_endian = false;
    audio_pcm_init_info(&hw->info, &obt_as);
    hw->samples = 2048;
    return 0;
}

static void aaudio_fini_in(HWVoiceIn *hw)
{
    (void)hw;
}

static size_t aaudio_read(HWVoiceIn *hw, void *buf, size_t size)
{
    (void)hw;
    if (buf && size > 0) {
        memset(buf, 0, size);
    }
    return size;
}

static void aaudio_enable_in(HWVoiceIn *hw, bool enable)
{
    (void)hw;
    (void)enable;
}

static void audio_aaudio_class_init(ObjectClass *klass, const void *data)
{
    AudioMixengBackendClass *k = AUDIO_MIXENG_BACKEND_CLASS(klass);
    (void)data;

    k->max_voices_out = INT_MAX;
    k->max_voices_in = INT_MAX;
    k->voice_size_out = sizeof(AAudioVoiceOut);
    k->voice_size_in = sizeof(AAudioVoiceIn);

    k->init_out = aaudio_init_out;
    k->fini_out = aaudio_fini_out;
    k->write = aaudio_write;
    k->buffer_get_free = audio_generic_buffer_get_free;
    k->run_buffer_out = audio_generic_run_buffer_out;
    k->enable_out = aaudio_enable_out;

    k->init_in = aaudio_init_in;
    k->fini_in = aaudio_fini_in;
    k->read = aaudio_read;
    k->run_buffer_in = audio_generic_run_buffer_in;
    k->enable_in = aaudio_enable_in;
}

static const TypeInfo audio_types[] = {
    {
        .name = TYPE_AUDIO_AAUDIO,
        .parent = TYPE_AUDIO_MIXENG_BACKEND,
        .instance_size = sizeof(AudioAAudio),
        .class_init = audio_aaudio_class_init,
    },
};

DEFINE_TYPES(audio_types)
module_obj(TYPE_AUDIO_AAUDIO);
