/*
 * SnapVM Studio — Self-contained Android AAudio backend for QEMU 11.2.0 (`-audiodev aaudio,id=snd0`).
 *
 * Uses QEMU 11.2.0's AudioMixengBackend QOM interface and dynamically loads Android's
 * system `libaaudio.so` via `dlopen()` so zero extra DT_NEEDED entries are added and
 * audio gracefully degrades to silent discard if AAudio is unavailable.
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */

#include "qemu/osdep.h"
#include "qemu/module.h"
#include "qemu/audio.h"
#include "qemu/error-report.h"
#include "qapi/error.h"

#define AUDIO_CAP "aaudio"
#include "audio_int.h"

#include <dlfcn.h>
#include <pthread.h>
#include <stdint.h>
#include <string.h>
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
    SNAP_AAUDIO_DIRECTION_OUTPUT = 0,
    SNAP_AAUDIO_FORMAT_PCM_I16 = 1,
    SNAP_AAUDIO_SHARING_MODE_SHARED = 1,
    SNAP_AAUDIO_PERFORMANCE_MODE_LOW_LATENCY = 12,
};

typedef aaudio_result_t (*pfn_AAudio_createStreamBuilder)(AAudioStreamBuilder **builder);
typedef aaudio_result_t (*pfn_AAudioStreamBuilder_delete)(AAudioStreamBuilder *builder);
typedef void (*pfn_AAudioStreamBuilder_setDirection)(AAudioStreamBuilder *builder, aaudio_direction_t direction);
typedef void (*pfn_AAudioStreamBuilder_setSampleRate)(AAudioStreamBuilder *builder, int32_t sampleRate);
typedef void (*pfn_AAudioStreamBuilder_setChannelCount)(AAudioStreamBuilder *builder, int32_t channelCount);
typedef void (*pfn_AAudioStreamBuilder_setFormat)(AAudioStreamBuilder *builder, aaudio_format_t format);
typedef void (*pfn_AAudioStreamBuilder_setSharingMode)(AAudioStreamBuilder *builder, aaudio_sharing_mode_t sharingMode);
typedef void (*pfn_AAudioStreamBuilder_setPerformanceMode)(AAudioStreamBuilder *builder, aaudio_performance_mode_t mode);
typedef aaudio_result_t (*pfn_AAudioStreamBuilder_openStream)(AAudioStreamBuilder *builder, AAudioStream **stream);
typedef aaudio_result_t (*pfn_AAudioStream_requestStart)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_requestStop)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_close)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_write)(AAudioStream *stream, const void *buffer, int32_t numFrames, int64_t timeoutNanoseconds);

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
    pfn_AAudioStreamBuilder_openStream openStream;
    pfn_AAudioStream_requestStart requestStart;
    pfn_AAudioStream_requestStop requestStop;
    pfn_AAudioStream_close closeStream;
    pfn_AAudioStream_write writeStream;
    int loaded;
} SnapAAudioApi;

static SnapAAudioApi g_aaudio_api;
static pthread_once_t g_aaudio_once = PTHREAD_ONCE_INIT;

static void snap_aaudio_load_once(void)
{
    void *h = dlopen("libaaudio.so", RTLD_NOW | RTLD_LOCAL);
    if (!h) {
        h = dlopen("/system/lib64/libaaudio.so", RTLD_NOW | RTLD_LOCAL);
    }
    if (!h) {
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
    g_aaudio_api.openStream = (pfn_AAudioStreamBuilder_openStream)dlsym(h, "AAudioStreamBuilder_openStream");
    g_aaudio_api.requestStart = (pfn_AAudioStream_requestStart)dlsym(h, "AAudioStream_requestStart");
    g_aaudio_api.requestStop = (pfn_AAudioStream_requestStop)dlsym(h, "AAudioStream_requestStop");
    g_aaudio_api.closeStream = (pfn_AAudioStream_close)dlsym(h, "AAudioStream_close");
    g_aaudio_api.writeStream = (pfn_AAudioStream_write)dlsym(h, "AAudioStream_write");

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
    }
}

#define SNAP_AAUDIO_RING_BYTES (65536u) /* power of 2, ~341 ms @ 48 kHz S16 stereo */
#define SNAP_AAUDIO_RING_MASK  (SNAP_AAUDIO_RING_BYTES - 1u)

typedef struct AAudioVoiceOut {
    HWVoiceOut hw;
    AAudioStream *stream;
    pthread_t thread;
    pthread_mutex_t lock;
    int thread_running;
    int stop_requested;
    int enabled;
    int sample_rate;
    int channels;
    uint32_t read_pos;
    uint32_t write_pos;
    uint8_t ring[SNAP_AAUDIO_RING_BYTES];
    uint8_t staging[8192];
} AAudioVoiceOut;

typedef struct AAudioVoiceIn {
    HWVoiceIn hw;
    uint8_t silence[4096];
} AAudioVoiceIn;

static void *snap_aaudio_push_thread(void *arg)
{
    AAudioVoiceOut *vo = (AAudioVoiceOut *)arg;
    uint8_t chunk[2048];
    const int bytes_per_frame = (vo->channels > 0 ? vo->channels : 2) * 2;
    const int64_t write_timeout_ns = 20LL * 1000LL * 1000LL; /* 20 ms */

    while (1) {
        size_t avail = 0;
        pthread_mutex_lock(&vo->lock);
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
            for (size_t i = 0; i < avail; i++) {
                chunk[i] = vo->ring[(r + (uint32_t)i) & SNAP_AAUDIO_RING_MASK];
            }
            vo->read_pos = r + (uint32_t)avail;
        }
        pthread_mutex_unlock(&vo->lock);

        if (avail > 0 && vo->stream && g_aaudio_api.loaded) {
            int32_t frames = (int32_t)(avail / (size_t)bytes_per_frame);
            aaudio_result_t rc = g_aaudio_api.writeStream(vo->stream, chunk, frames, write_timeout_ns);
            if (rc < 0) {
                usleep(10000);
            }
        } else {
            usleep(10000); /* 10 ms idle poll */
        }
    }
    return NULL;
}

static int aaudio_init_out(HWVoiceOut *hw, struct audsettings *as, void *drv_opaque)
{
    AAudioVoiceOut *vo = container_of(hw, AAudioVoiceOut, hw);
    struct audsettings obt_as;
    (void)drv_opaque;

    pthread_once(&g_aaudio_once, snap_aaudio_load_once);
    pthread_mutex_init(&vo->lock, NULL);

    obt_as.freq = (as->freq >= 8000 && as->freq <= 96000) ? as->freq : 48000;
    obt_as.nchannels = (as->nchannels == 1) ? 1 : 2;
    obt_as.fmt = AUDIO_FORMAT_S16;
    obt_as.big_endian = false;

    audio_pcm_init_info(&hw->info, &obt_as);
    hw->samples = 1024;

    vo->sample_rate = obt_as.freq;
    vo->channels = obt_as.nchannels;
    vo->read_pos = 0;
    vo->write_pos = 0;
    vo->enabled = 0;
    vo->stop_requested = 0;
    vo->thread_running = 0;
    vo->stream = NULL;

    if (g_aaudio_api.loaded) {
        AAudioStreamBuilder *builder = NULL;
        if (g_aaudio_api.createStreamBuilder(&builder) == SNAP_AAUDIO_OK && builder) {
            g_aaudio_api.setDirection(builder, SNAP_AAUDIO_DIRECTION_OUTPUT);
            g_aaudio_api.setSampleRate(builder, vo->sample_rate);
            g_aaudio_api.setChannelCount(builder, vo->channels);
            g_aaudio_api.setFormat(builder, SNAP_AAUDIO_FORMAT_PCM_I16);
            if (g_aaudio_api.setSharingMode) {
                g_aaudio_api.setSharingMode(builder, SNAP_AAUDIO_SHARING_MODE_SHARED);
            }
            if (g_aaudio_api.setPerformanceMode) {
                g_aaudio_api.setPerformanceMode(builder, SNAP_AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
            }
            AAudioStream *stream = NULL;
            if (g_aaudio_api.openStream(builder, &stream) == SNAP_AAUDIO_OK && stream) {
                if (g_aaudio_api.requestStart(stream) == SNAP_AAUDIO_OK) {
                    vo->stream = stream;
                } else {
                    g_aaudio_api.closeStream(stream);
                }
            }
            g_aaudio_api.deleteBuilder(builder);
        }
    }

    if (vo->stream) {
        if (pthread_create(&vo->thread, NULL, snap_aaudio_push_thread, vo) == 0) {
            vo->thread_running = 1;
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
        free_bytes = SNAP_AAUDIO_RING_BYTES - (vo->write_pos - vo->read_pos);
    }
    size_t to_copy = len < free_bytes ? len : free_bytes;
    uint32_t w = vo->write_pos;
    for (size_t i = 0; i < to_copy; i++) {
        vo->ring[(w + (uint32_t)i) & SNAP_AAUDIO_RING_MASK] = src[i];
    }
    vo->write_pos = w + (uint32_t)to_copy;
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
    }
    pthread_mutex_unlock(&vo->lock);
}

static int aaudio_init_in(HWVoiceIn *hw, struct audsettings *as, void *drv_opaque)
{
    struct audsettings obt_as = *as;
    (void)drv_opaque;
    obt_as.fmt = AUDIO_FORMAT_S16;
    obt_as.big_endian = false;
    audio_pcm_init_info(&hw->info, &obt_as);
    hw->samples = 1024;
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

static bool audio_aaudio_realize(AudioBackend *abe, Audiodev *dev, Error **errp)
{
    if (!AUDIO_MIXENG_BACKEND_CLASS(audio_aaudio_parent_class)->realize(abe, dev, errp)) {
        return false;
    }
    return true;
}

static struct audio_pcm_ops aaudio_pcm_ops = {
    .init_out   = aaudio_init_out,
    .fini_out   = aaudio_fini_out,
    .write      = aaudio_write,
    .run_buffer_out = audio_generic_run_buffer_out,
    .enable_out = aaudio_enable_out,
    .init_in    = aaudio_init_in,
    .fini_in    = aaudio_fini_in,
    .read       = aaudio_read,
    .enable_in  = aaudio_enable_in,
};

static void audio_aaudio_class_init(ObjectClass *klass, const void *data)
{
    AudioBackendClass *b = AUDIO_BACKEND_CLASS(klass);
    AudioMixengBackendClass *k = AUDIO_MIXENG_BACKEND_CLASS(klass);
    (void)data;

    b->realize = audio_aaudio_realize;
    k->max_voices_out = INT_MAX;
    k->max_voices_in = INT_MAX;
    k->voice_size_out = sizeof(AAudioVoiceOut);
    k->voice_size_in = sizeof(AAudioVoiceIn);
    k->pcm_ops = &aaudio_pcm_ops;
}

static const TypeInfo audio_aaudio_info = {
    .name = TYPE_AUDIO_AAUDIO,
    .parent = TYPE_AUDIO_MIXENG_BACKEND,
    .instance_size = sizeof(AudioAAudio),
    .class_init = audio_aaudio_class_init,
};

static void register_audio_aaudio(void)
{
    type_register_static(&audio_aaudio_info);
}

type_init(register_audio_aaudio);
