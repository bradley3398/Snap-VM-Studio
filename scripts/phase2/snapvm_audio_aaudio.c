/*
 * SnapVM Studio — Self-contained Android AAudio backend for QEMU 11.2.0 (`-audiodev aaudio,id=snd0`).
 *
 * Uses QEMU 11.2.0's AudioMixengBackend QOM interface and dynamically loads Android's
 * system `libaaudio.so` via `dlopen()` so zero extra DT_NEEDED entries are added and
 * audio gracefully degrades to silent discard if AAudio is unavailable.
 *
 * Key properties:
 * - Real ring back-pressure via custom `aaudio_buffer_get_free()` (clamped to QEMU's
 *   `audio_generic_buffer_get_free`) so mixeng does not blindly overflow the ring.
 * - Lazy `requestStart()` after a burst-aligned pre-fill watermark, plus `requestPause()`
 *   and `requestFlush()` on `enable_out(false)` so idle HDA never accumulates phantom xruns.
 * - Full partial-write retry loop for `AAudioStream_write()`, monotonic condvar waits,
 *   16384-frame AAudio capacity / 256 KB ring headroom, automatic reopen on
 *   `AAUDIO_ERROR_DISCONNECTED (-899)`, and capped real telemetry (`[SNAPVM-AAUDIO]`).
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
typedef int32_t aaudio_stream_state_t;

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
typedef aaudio_result_t (*pfn_AAudioStream_requestPause)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_requestFlush)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_requestStop)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_close)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_write)(AAudioStream *stream, const void *buffer, int32_t numFrames, int64_t timeoutNanoseconds);
typedef int32_t (*pfn_AAudioStream_getFramesPerBurst)(AAudioStream *stream);
typedef int32_t (*pfn_AAudioStream_getBufferCapacityInFrames)(AAudioStream *stream);
typedef aaudio_result_t (*pfn_AAudioStream_setBufferSizeInFrames)(AAudioStream *stream, int32_t numFrames);
typedef int32_t (*pfn_AAudioStream_getXRunCount)(AAudioStream *stream);
typedef aaudio_stream_state_t (*pfn_AAudioStream_getState)(AAudioStream *stream);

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
    pfn_AAudioStream_requestPause requestPause;
    pfn_AAudioStream_requestFlush requestFlush;
    pfn_AAudioStream_requestStop requestStop;
    pfn_AAudioStream_close closeStream;
    pfn_AAudioStream_write writeStream;
    pfn_AAudioStream_getFramesPerBurst getFramesPerBurst;
    pfn_AAudioStream_getBufferCapacityInFrames getBufferCapacityInFrames;
    pfn_AAudioStream_setBufferSizeInFrames setBufferSizeInFrames;
    pfn_AAudioStream_getXRunCount getXRunCount;
    pfn_AAudioStream_getState getState;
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
    g_aaudio_api.requestPause = (pfn_AAudioStream_requestPause)dlsym(h, "AAudioStream_requestPause");
    g_aaudio_api.requestFlush = (pfn_AAudioStream_requestFlush)dlsym(h, "AAudioStream_requestFlush");
    g_aaudio_api.requestStop = (pfn_AAudioStream_requestStop)dlsym(h, "AAudioStream_requestStop");
    g_aaudio_api.closeStream = (pfn_AAudioStream_close)dlsym(h, "AAudioStream_close");
    g_aaudio_api.writeStream = (pfn_AAudioStream_write)dlsym(h, "AAudioStream_write");
    g_aaudio_api.getFramesPerBurst = (pfn_AAudioStream_getFramesPerBurst)dlsym(h, "AAudioStream_getFramesPerBurst");
    g_aaudio_api.getBufferCapacityInFrames = (pfn_AAudioStream_getBufferCapacityInFrames)dlsym(h, "AAudioStream_getBufferCapacityInFrames");
    g_aaudio_api.setBufferSizeInFrames = (pfn_AAudioStream_setBufferSizeInFrames)dlsym(h, "AAudioStream_setBufferSizeInFrames");
    g_aaudio_api.getXRunCount = (pfn_AAudioStream_getXRunCount)dlsym(h, "AAudioStream_getXRunCount");
    g_aaudio_api.getState = (pfn_AAudioStream_getState)dlsym(h, "AAudioStream_getState");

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

#define SNAP_AAUDIO_RING_BYTES          (262144u) /* power of 2, ~1.36 s @ 48 kHz S16 stereo */
#define SNAP_AAUDIO_RING_MASK           (SNAP_AAUDIO_RING_BYTES - 1u)
#define SNAP_AAUDIO_CAPACITY_FRAMES     (16384)   /* ~341 ms @ 48 kHz; fits >= 6 bursts even on large resampled bursts */
#define SNAP_AAUDIO_TARGET_BUF_FRAMES   (8192)    /* ~170 ms @ 48 kHz */
#define SNAP_AAUDIO_PREFILL_MIN_FRAMES  (2048)    /* ~42.7 ms @ 48 kHz minimum pre-fill before stream start */
#define SNAP_AAUDIO_CHUNK_BYTES         (8192u)   /* 2048 stereo S16 frames per AAudioStream_write */
#define SNAP_AAUDIO_ERR_LOG_CAP         (16u)
#define SNAP_AAUDIO_STATE_LOG_CAP       (8u)

typedef struct AAudioVoiceOut {
    HWVoiceOut hw;
    AAudioStream *stream;
    pthread_t thread;
    pthread_mutex_t lock;
    pthread_cond_t cond;
    int use_monotonic_clock;
    int thread_running;
    int stop_requested;
    int pause_requested;
    int stream_started;
    int needs_prefill;
    int enabled;
    int sample_rate;
    int channels;
    int32_t burst_frames;
    int32_t cap_frames;
    uint32_t prefill_bytes;
    uint32_t read_pos;
    uint32_t write_pos;
    uint32_t err_log_count;
    uint32_t state_log_count;
    uint32_t drop_count;
    uint32_t partial_write_count;
    int32_t last_xrun_count;
    uint8_t ring[SNAP_AAUDIO_RING_BYTES];
} AAudioVoiceOut;

typedef struct AAudioVoiceIn {
    HWVoiceIn hw;
    uint8_t silence[4096];
} AAudioVoiceIn;

static uint32_t snap_aaudio_compute_prefill_bytes(int channels, int32_t burst, int32_t cap)
{
    const uint32_t bpf = (uint32_t)((channels > 0 ? channels : 2) * 2);
    int32_t frames = SNAP_AAUDIO_PREFILL_MIN_FRAMES;
    if (burst > 0 && burst * 2 > frames) {
        frames = burst * 2;
    }
    if (cap > 0 && frames > cap / 2) {
        frames = cap / 2;
    }
    if (frames < 512) {
        frames = 512;
    }
    uint32_t bytes = (uint32_t)frames * bpf;
    const uint32_t max_bytes = SNAP_AAUDIO_RING_BYTES / 4u;
    if (bytes > max_bytes) {
        bytes = max_bytes - (max_bytes % bpf);
    }
    return bytes;
}

static AAudioStream *snap_aaudio_open_stream(
    int sample_rate,
    int channels,
    const char *reason,
    int32_t *out_burst,
    int32_t *out_cap)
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
         * during WDDM/DXVK logon shader-compile and TCG/balloon CPU bursts. */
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

    if (out_burst) {
        *out_burst = burst;
    }
    if (out_cap) {
        *out_cap = cap;
    }

    const uint32_t prefill_bytes = snap_aaudio_compute_prefill_bytes(channels, burst, cap);
    const uint32_t bpf = (uint32_t)((channels > 0 ? channels : 2) * 2);
    fprintf(stderr,
            "[SNAPVM-AAUDIO] opened reason=%s rate=%d ch=%d burst=%d cap=%d bufSize=%d prefillFrames=%u lazyStart=1\n",
            reason ? reason : "init", sample_rate, channels,
            (int)burst, (int)cap, (int)applied_buf,
            (unsigned)(prefill_bytes / bpf));
    return stream;
}

static void snap_aaudio_pause_and_flush(AAudioStream *stream)
{
    if (!stream || !g_aaudio_api.loaded) {
        return;
    }
    if (g_aaudio_api.requestPause) {
        (void)g_aaudio_api.requestPause(stream);
    } else if (g_aaudio_api.requestStop) {
        (void)g_aaudio_api.requestStop(stream);
    }
    if (g_aaudio_api.requestFlush) {
        (void)g_aaudio_api.requestFlush(stream);
    }
}

static void *snap_aaudio_push_thread(void *arg)
{
    AAudioVoiceOut *vo = (AAudioVoiceOut *)arg;
    uint8_t chunk[SNAP_AAUDIO_CHUNK_BYTES];
    const int bytes_per_frame = (vo->channels > 0 ? vo->channels : 2) * 2;
    const int64_t write_timeout_ns = 50LL * 1000LL * 1000LL; /* 50 ms */

    while (1) {
        size_t avail = 0;
        int do_pause = 0;
        int need_start = 0;
        uint32_t ring_fill_pct = 0;
        AAudioStream *active_stream = NULL;

        pthread_mutex_lock(&vo->lock);
        while (!vo->stop_requested) {
            if (vo->pause_requested && vo->stream_started) {
                do_pause = 1;
                vo->pause_requested = 0;
                break;
            }
            vo->pause_requested = 0;
            uint32_t pending = vo->write_pos - vo->read_pos;
            uint32_t threshold = vo->needs_prefill ? vo->prefill_bytes : (uint32_t)bytes_per_frame;
            if (vo->enabled && pending >= threshold) {
                break;
            }
            struct timespec ts;
            clock_gettime(vo->use_monotonic_clock ? CLOCK_MONOTONIC : CLOCK_REALTIME, &ts);
            ts.tv_nsec += 50LL * 1000LL * 1000LL;
            if (ts.tv_nsec >= 1000000000LL) {
                ts.tv_sec += 1;
                ts.tv_nsec -= 1000000000LL;
            }
            int wait_rc = pthread_cond_timedwait(&vo->cond, &vo->lock, &ts);
            if (wait_rc == ETIMEDOUT && vo->enabled && vo->needs_prefill) {
                /* Flush short UI sounds (< prefill watermark) after 50 ms idle so clicks are not stuck */
                uint32_t timed_pending = vo->write_pos - vo->read_pos;
                if (timed_pending >= (uint32_t)bytes_per_frame) {
                    break;
                }
            }
        }
        if (vo->stop_requested) {
            pthread_mutex_unlock(&vo->lock);
            break;
        }
        active_stream = vo->stream;
        if (do_pause) {
            vo->stream_started = 0;
            vo->needs_prefill = 1;
            pthread_mutex_unlock(&vo->lock);
            snap_aaudio_pause_and_flush(active_stream);
            continue;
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
            vo->needs_prefill = 0;
            need_start = !vo->stream_started;
            ring_fill_pct = (uint32_t)(((uint64_t)(pending - (uint32_t)avail) * 100ULL) / SNAP_AAUDIO_RING_BYTES);
        }
        pthread_mutex_unlock(&vo->lock);

        if (avail == 0 || !active_stream || !g_aaudio_api.loaded) {
            continue;
        }

        if (need_start) {
            aaudio_result_t start_rc = g_aaudio_api.requestStart(active_stream);
            if (start_rc != SNAP_AAUDIO_OK) {
                if (vo->err_log_count < SNAP_AAUDIO_ERR_LOG_CAP) {
                    vo->err_log_count++;
                    fprintf(stderr,
                            "[SNAPVM-AAUDIO] requestStart failed rc=%d cap_reached=%u\n",
                            (int)start_rc,
                            (unsigned)(vo->err_log_count >= SNAP_AAUDIO_ERR_LOG_CAP ? 1u : 0u));
                }
                if (start_rc == SNAP_AAUDIO_ERROR_DISCONNECTED) {
                    g_aaudio_api.closeStream(active_stream);
                    int32_t nb = 0, nc = 0;
                    AAudioStream *reopened = snap_aaudio_open_stream(
                        vo->sample_rate, vo->channels, "reconnect_start", &nb, &nc);
                    pthread_mutex_lock(&vo->lock);
                    vo->stream = reopened;
                    vo->burst_frames = nb;
                    vo->cap_frames = nc;
                    vo->prefill_bytes = snap_aaudio_compute_prefill_bytes(vo->channels, nb, nc);
                    vo->stream_started = 0;
                    vo->needs_prefill = 1;
                    vo->last_xrun_count = 0;
                    pthread_mutex_unlock(&vo->lock);
                } else {
                    usleep(10000);
                }
                continue;
            }
            pthread_mutex_lock(&vo->lock);
            vo->stream_started = 1;
            int log_start = (vo->state_log_count < SNAP_AAUDIO_STATE_LOG_CAP);
            if (log_start) {
                vo->state_log_count++;
            }
            uint32_t st_count = vo->state_log_count;
            int32_t b_frames = vo->burst_frames;
            int32_t c_frames = vo->cap_frames;
            pthread_mutex_unlock(&vo->lock);
            if (log_start) {
                fprintf(stderr,
                        "[SNAPVM-AAUDIO] stream_started ringFillPct=%u burst=%d cap=%d cap_reached=%u\n",
                        (unsigned)ring_fill_pct, (int)b_frames, (int)c_frames,
                        (unsigned)(st_count >= SNAP_AAUDIO_STATE_LOG_CAP ? 1u : 0u));
            }
        }

        int32_t total_frames = (int32_t)(avail / (size_t)bytes_per_frame);
        int32_t offset_frames = 0;
        int zero_retries = 0;
        int disconnected = 0;

        while (offset_frames < total_frames) {
            int32_t remain = total_frames - offset_frames;
            const uint8_t *ptr = chunk + (size_t)offset_frames * (size_t)bytes_per_frame;
            aaudio_result_t rc = g_aaudio_api.writeStream(active_stream, ptr, remain, write_timeout_ns);
            if (rc > 0) {
                offset_frames += (int32_t)rc;
                if (offset_frames < total_frames) {
                    pthread_mutex_lock(&vo->lock);
                    vo->partial_write_count++;
                    int abort_loop = (vo->stop_requested || vo->pause_requested || !vo->enabled);
                    pthread_mutex_unlock(&vo->lock);
                    if (abort_loop) {
                        break;
                    }
                }
                continue;
            }
            if (rc == 0) {
                zero_retries++;
                pthread_mutex_lock(&vo->lock);
                vo->partial_write_count++;
                int abort_loop = (vo->stop_requested || vo->pause_requested || !vo->enabled);
                pthread_mutex_unlock(&vo->lock);
                if (abort_loop || zero_retries >= 3) {
                    break;
                }
                continue;
            }

            int32_t st_val = g_aaudio_api.getState ? (int32_t)g_aaudio_api.getState(active_stream) : -1;
            if (vo->err_log_count < SNAP_AAUDIO_ERR_LOG_CAP) {
                vo->err_log_count++;
                fprintf(stderr,
                        "[SNAPVM-AAUDIO] writeStream failed rc=%d frames=%d state=%d cap_reached=%u\n",
                        (int)rc, (int)remain, (int)st_val,
                        (unsigned)(vo->err_log_count >= SNAP_AAUDIO_ERR_LOG_CAP ? 1u : 0u));
            }
            if (rc == SNAP_AAUDIO_ERROR_DISCONNECTED) {
                disconnected = 1;
                g_aaudio_api.requestStop(active_stream);
                g_aaudio_api.closeStream(active_stream);
                int32_t nb = 0, nc = 0;
                AAudioStream *reopened = snap_aaudio_open_stream(
                    vo->sample_rate, vo->channels, "reconnect", &nb, &nc);
                pthread_mutex_lock(&vo->lock);
                vo->stream = reopened;
                vo->burst_frames = nb;
                vo->cap_frames = nc;
                vo->prefill_bytes = snap_aaudio_compute_prefill_bytes(vo->channels, nb, nc);
                vo->stream_started = 0;
                vo->needs_prefill = 1;
                vo->last_xrun_count = 0;
                pthread_mutex_unlock(&vo->lock);
                if (reopened == NULL) {
                    usleep(20000);
                }
            } else {
                usleep(5000);
            }
            break;
        }

        if (!disconnected && g_aaudio_api.getXRunCount) {
            int32_t xruns = g_aaudio_api.getXRunCount(active_stream);
            if (xruns > vo->last_xrun_count) {
                int32_t delta = xruns - vo->last_xrun_count;
                vo->last_xrun_count = xruns;
                if (vo->err_log_count < SNAP_AAUDIO_ERR_LOG_CAP) {
                    int32_t st_val = g_aaudio_api.getState ? (int32_t)g_aaudio_api.getState(active_stream) : -1;
                    pthread_mutex_lock(&vo->lock);
                    uint32_t drops = vo->drop_count;
                    uint32_t partials = vo->partial_write_count;
                    uint32_t cur_used = vo->write_pos - vo->read_pos;
                    pthread_mutex_unlock(&vo->lock);
                    uint32_t cur_fill_pct = (uint32_t)(((uint64_t)cur_used * 100ULL) / SNAP_AAUDIO_RING_BYTES);
                    vo->err_log_count++;
                    fprintf(stderr,
                            "[SNAPVM-AAUDIO] xrun total=%d delta=%d ringDrops=%u partialWrites=%u ringFillPct=%u state=%d cap_reached=%u\n",
                            (int)xruns, (int)delta, (unsigned)drops, (unsigned)partials,
                            (unsigned)cur_fill_pct, (int)st_val,
                            (unsigned)(vo->err_log_count >= SNAP_AAUDIO_ERR_LOG_CAP ? 1u : 0u));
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

    pthread_condattr_t cond_attr;
    vo->use_monotonic_clock = 0;
    if (pthread_condattr_init(&cond_attr) == 0) {
        if (pthread_condattr_setclock(&cond_attr, CLOCK_MONOTONIC) == 0) {
            vo->use_monotonic_clock = 1;
        }
        pthread_cond_init(&vo->cond, &cond_attr);
        pthread_condattr_destroy(&cond_attr);
    } else {
        pthread_cond_init(&vo->cond, NULL);
    }

    obt_as.freq = (as->freq >= 8000 && as->freq <= 96000) ? as->freq : 48000;
    obt_as.nchannels = (as->nchannels == 1) ? 1 : 2;
    obt_as.fmt = AUDIO_FORMAT_S16;
    obt_as.big_endian = false;

    audio_pcm_init_info(&hw->info, &obt_as);
    hw->samples = 4096;

    vo->sample_rate = obt_as.freq;
    vo->channels = obt_as.nchannels;
    vo->burst_frames = 0;
    vo->cap_frames = 0;
    vo->read_pos = 0;
    vo->write_pos = 0;
    vo->enabled = 0;
    vo->stop_requested = 0;
    vo->pause_requested = 0;
    vo->stream_started = 0;
    vo->needs_prefill = 1;
    vo->thread_running = 0;
    vo->err_log_count = 0;
    vo->state_log_count = 0;
    vo->drop_count = 0;
    vo->partial_write_count = 0;
    vo->last_xrun_count = 0;

    vo->stream = snap_aaudio_open_stream(
        vo->sample_rate, vo->channels, "init", &vo->burst_frames, &vo->cap_frames);
    vo->prefill_bytes = snap_aaudio_compute_prefill_bytes(
        vo->channels, vo->burst_frames, vo->cap_frames);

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

static size_t aaudio_buffer_get_free(HWVoiceOut *hw)
{
    AAudioVoiceOut *vo = container_of(hw, AAudioVoiceOut, hw);
    size_t emul_free = audio_generic_buffer_get_free(hw);

    pthread_mutex_lock(&vo->lock);
    if (!vo->stream || !vo->enabled) {
        pthread_mutex_unlock(&vo->lock);
        return emul_free;
    }
    uint32_t used = vo->write_pos - vo->read_pos;
    size_t ring_free = (used < SNAP_AAUDIO_RING_BYTES)
        ? (size_t)(SNAP_AAUDIO_RING_BYTES - used)
        : 0u;
    pthread_mutex_unlock(&vo->lock);

    return emul_free < ring_free ? emul_free : ring_free;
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
        /* Last-resort safety valve: drop oldest frames rather than stalling QEMU's main loop */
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
    if (enable) {
        vo->enabled = 1;
        vo->pause_requested = 0;
        if (!vo->stream_started) {
            vo->needs_prefill = 1;
        }
        pthread_cond_signal(&vo->cond);
    } else {
        vo->enabled = 0;
        vo->read_pos = vo->write_pos;
        vo->needs_prefill = 1;
        if (vo->stream_started) {
            vo->pause_requested = 1;
            pthread_cond_signal(&vo->cond);
        }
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
    k->buffer_get_free = aaudio_buffer_get_free;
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
