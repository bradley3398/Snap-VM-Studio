#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <sys/mman.h>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>
#include <algorithm>
#include "snap_spsc_ipc.h"

#define LOG_TAG "SNAPVM-AAUDIO-JNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// Dynamic AAudio C API declarations (API 26+ runtime dlopen, zero hard link on API 24-25)
struct AAudioStreamStruct;
struct AAudioStreamBuilderStruct;
using AAudioStream = AAudioStreamStruct;
using AAudioStreamBuilder = AAudioStreamBuilderStruct;
using aaudio_result_t = int32_t;
using aaudio_direction_t = int32_t;
using aaudio_format_t = int32_t;
using aaudio_sharing_mode_t = int32_t;
using aaudio_performance_mode_t = int32_t;
using aaudio_usage_t = int32_t;

constexpr aaudio_result_t SNAP_AAUDIO_OK = 0;
constexpr aaudio_direction_t SNAP_AAUDIO_DIRECTION_OUTPUT = 0;
constexpr aaudio_direction_t SNAP_AAUDIO_DIRECTION_INPUT = 1;
constexpr aaudio_format_t SNAP_AAUDIO_FORMAT_PCM_I16 = 1;
constexpr aaudio_sharing_mode_t SNAP_AAUDIO_SHARING_MODE_EXCLUSIVE = 0;
constexpr aaudio_sharing_mode_t SNAP_AAUDIO_SHARING_MODE_SHARED = 1;
constexpr aaudio_performance_mode_t SNAP_AAUDIO_PERFORMANCE_MODE_LOW_LATENCY = 12;
constexpr aaudio_usage_t SNAP_AAUDIO_USAGE_GAME = 14;

constexpr aaudio_result_t SNAP_AAUDIO_ERROR_DISCONNECTED = -899;

using AAudioStreamErrorCallbackFn = void (*)(AAudioStream*, void*, aaudio_result_t);

struct AAudioApi {
    aaudio_result_t (*createStreamBuilder)(AAudioStreamBuilder**) = nullptr;
    void (*builderSetDirection)(AAudioStreamBuilder*, aaudio_direction_t) = nullptr;
    void (*builderSetSampleRate)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*builderSetChannelCount)(AAudioStreamBuilder*, int32_t) = nullptr;
    void (*builderSetFormat)(AAudioStreamBuilder*, aaudio_format_t) = nullptr;
    void (*builderSetSharingMode)(AAudioStreamBuilder*, aaudio_sharing_mode_t) = nullptr;
    void (*builderSetPerformanceMode)(AAudioStreamBuilder*, aaudio_performance_mode_t) = nullptr;
    void (*builderSetUsage)(AAudioStreamBuilder*, aaudio_usage_t) = nullptr;
    void (*builderSetPackageName)(AAudioStreamBuilder*, const char*) = nullptr;
    void (*builderSetAttributionTag)(AAudioStreamBuilder*, const char*) = nullptr;
    void (*builderSetErrorCallback)(AAudioStreamBuilder*, AAudioStreamErrorCallbackFn, void*) = nullptr;
    aaudio_result_t (*builderOpenStream)(AAudioStreamBuilder*, AAudioStream**) = nullptr;
    aaudio_result_t (*builderDelete)(AAudioStreamBuilder*) = nullptr;
    aaudio_result_t (*streamRequestStart)(AAudioStream*) = nullptr;
    aaudio_result_t (*streamRequestStop)(AAudioStream*) = nullptr;
    aaudio_result_t (*streamClose)(AAudioStream*) = nullptr;
    aaudio_result_t (*streamWrite)(AAudioStream*, const void*, int32_t, int64_t) = nullptr;
    aaudio_result_t (*streamRead)(AAudioStream*, void*, int32_t, int64_t) = nullptr;
    int32_t (*streamGetXRunCount)(AAudioStream*) = nullptr;
    int32_t (*streamGetFramesPerBurst)(AAudioStream*) = nullptr;
    int32_t (*streamSetBufferSizeInFrames)(AAudioStream*, int32_t) = nullptr;
    int32_t (*streamGetBufferSizeInFrames)(AAudioStream*) = nullptr;
    int32_t (*streamGetSharingMode)(AAudioStream*) = nullptr;
    int32_t (*streamGetSampleRate)(AAudioStream*) = nullptr;
    bool ready = false;

    void initOnce() {
        static std::once_flag flag;
        std::call_once(flag, [this]() {
            void* handle = dlopen("libaaudio.so", RTLD_NOW | RTLD_LOCAL);
            if (!handle) return;
            createStreamBuilder = reinterpret_cast<decltype(createStreamBuilder)>(dlsym(handle, "AAudio_createStreamBuilder"));
            builderSetDirection = reinterpret_cast<decltype(builderSetDirection)>(dlsym(handle, "AAudioStreamBuilder_setDirection"));
            builderSetSampleRate = reinterpret_cast<decltype(builderSetSampleRate)>(dlsym(handle, "AAudioStreamBuilder_setSampleRate"));
            builderSetChannelCount = reinterpret_cast<decltype(builderSetChannelCount)>(dlsym(handle, "AAudioStreamBuilder_setChannelCount"));
            builderSetFormat = reinterpret_cast<decltype(builderSetFormat)>(dlsym(handle, "AAudioStreamBuilder_setFormat"));
            builderSetSharingMode = reinterpret_cast<decltype(builderSetSharingMode)>(dlsym(handle, "AAudioStreamBuilder_setSharingMode"));
            builderSetPerformanceMode = reinterpret_cast<decltype(builderSetPerformanceMode)>(dlsym(handle, "AAudioStreamBuilder_setPerformanceMode"));
            builderSetUsage = reinterpret_cast<decltype(builderSetUsage)>(dlsym(handle, "AAudioStreamBuilder_setUsage"));
            builderSetPackageName = reinterpret_cast<decltype(builderSetPackageName)>(dlsym(handle, "AAudioStreamBuilder_setPackageName"));
            builderSetAttributionTag = reinterpret_cast<decltype(builderSetAttributionTag)>(dlsym(handle, "AAudioStreamBuilder_setAttributionTag"));
            builderSetErrorCallback = reinterpret_cast<decltype(builderSetErrorCallback)>(dlsym(handle, "AAudioStreamBuilder_setErrorCallback"));
            builderOpenStream = reinterpret_cast<decltype(builderOpenStream)>(dlsym(handle, "AAudioStreamBuilder_openStream"));
            builderDelete = reinterpret_cast<decltype(builderDelete)>(dlsym(handle, "AAudioStreamBuilder_delete"));
            streamRequestStart = reinterpret_cast<decltype(streamRequestStart)>(dlsym(handle, "AAudioStream_requestStart"));
            streamRequestStop = reinterpret_cast<decltype(streamRequestStop)>(dlsym(handle, "AAudioStream_requestStop"));
            streamClose = reinterpret_cast<decltype(streamClose)>(dlsym(handle, "AAudioStream_close"));
            streamWrite = reinterpret_cast<decltype(streamWrite)>(dlsym(handle, "AAudioStream_write"));
            streamRead = reinterpret_cast<decltype(streamRead)>(dlsym(handle, "AAudioStream_read"));
            streamGetXRunCount = reinterpret_cast<decltype(streamGetXRunCount)>(dlsym(handle, "AAudioStream_getXRunCount"));
            streamGetFramesPerBurst = reinterpret_cast<decltype(streamGetFramesPerBurst)>(dlsym(handle, "AAudioStream_getFramesPerBurst"));
            streamSetBufferSizeInFrames = reinterpret_cast<decltype(streamSetBufferSizeInFrames)>(dlsym(handle, "AAudioStream_setBufferSizeInFrames"));
            streamGetBufferSizeInFrames = reinterpret_cast<decltype(streamGetBufferSizeInFrames)>(dlsym(handle, "AAudioStream_getBufferSizeInFrames"));
            streamGetSharingMode = reinterpret_cast<decltype(streamGetSharingMode)>(dlsym(handle, "AAudioStream_getSharingMode"));
            streamGetSampleRate = reinterpret_cast<decltype(streamGetSampleRate)>(dlsym(handle, "AAudioStream_getSampleRate"));
            ready = (createStreamBuilder && builderOpenStream && builderDelete &&
                     streamRequestStart && streamRequestStop && streamClose &&
                     streamWrite && streamRead);
        });
    }
};

AAudioApi gAAudio;

struct NativeAudioEngineCtx {
    std::mutex playbackLock;
    std::mutex captureLock;
    AAudioStream* outputStream = nullptr;
    AAudioStream* inputStream = nullptr;
    int32_t sampleRate = 48000;
    int32_t channels = 2;
    int32_t captureChannels = 1;
    std::atomic<int32_t> framesPerBurst{192};
    std::atomic<int32_t> bufferSizeInFrames{384};
    bool exclusiveRequested = true;
    std::atomic<bool> exclusiveActual{false};
    std::atomic<bool> outputDisconnected{false};
    std::atomic<int32_t> lastErrorCode{SNAP_AAUDIO_OK};
    std::atomic<float> gain{1.0f};
    std::atomic<bool> muted{false};
    std::vector<int16_t> scratch;
    std::vector<int16_t> captureScratch;
    std::string packageName;
    std::string attributionTag;

    void setAttribution(const char* pkg, const char* tag) {
        std::lock_guard<std::mutex> outGuard(playbackLock);
        std::lock_guard<std::mutex> inGuard(captureLock);
        packageName = pkg ? std::string(pkg) : std::string();
        attributionTag = tag ? std::string(tag) : std::string();
    }

    void applyAttributionLocked(AAudioStreamBuilder* builder) const {
        if (!builder) return;
        if (gAAudio.builderSetPackageName && !packageName.empty()) {
            gAAudio.builderSetPackageName(builder, packageName.c_str());
        }
        if (gAAudio.builderSetAttributionTag && !attributionTag.empty()) {
            gAAudio.builderSetAttributionTag(builder, attributionTag.c_str());
        }
    }

    // Non-deadlocking AAudio error callback: ONLY sets atomic disconnect flag;
    // never calls AAudioStream_close or acquires playbackLock on the callback thread.
    static void onOutputStreamError(AAudioStream*, void* userData, aaudio_result_t error) {
        auto* self = reinterpret_cast<NativeAudioEngineCtx*>(userData);
        if (!self) return;
        self->lastErrorCode.store(error, std::memory_order_relaxed);
        self->outputDisconnected.store(true, std::memory_order_release);
        LOGI("AAudio output stream error callback (%d) — flagged for safe async reopen", error);
    }

    // Optional zero-copy memfd PCM SPSC ring buffer
    snapvm::ipc::PcmByteRing* pcmRing = nullptr;
    size_t pcmRingMappedBytes = 0;

    void releasePcmRingLocked() {
        if (pcmRing && pcmRingMappedBytes > 0) {
            munmap(pcmRing, pcmRingMappedBytes);
            pcmRing = nullptr;
            pcmRingMappedBytes = 0;
        }
    }

    bool openOutputWithModeLocked(int32_t rate, int32_t ch, bool exclusive) {
        AAudioStreamBuilder* builder = nullptr;
        if (gAAudio.createStreamBuilder(&builder) != SNAP_AAUDIO_OK || !builder) return false;
        if (gAAudio.builderSetDirection) gAAudio.builderSetDirection(builder, SNAP_AAUDIO_DIRECTION_OUTPUT);
        if (gAAudio.builderSetSampleRate) gAAudio.builderSetSampleRate(builder, rate);
        if (gAAudio.builderSetChannelCount) gAAudio.builderSetChannelCount(builder, ch);
        if (gAAudio.builderSetFormat) gAAudio.builderSetFormat(builder, SNAP_AAUDIO_FORMAT_PCM_I16);
        if (gAAudio.builderSetSharingMode) {
            gAAudio.builderSetSharingMode(
                builder,
                exclusive ? SNAP_AAUDIO_SHARING_MODE_EXCLUSIVE : SNAP_AAUDIO_SHARING_MODE_SHARED
            );
        }
        if (gAAudio.builderSetPerformanceMode) {
            gAAudio.builderSetPerformanceMode(builder, SNAP_AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
        }
        if (gAAudio.builderSetUsage) {
            gAAudio.builderSetUsage(builder, SNAP_AAUDIO_USAGE_GAME);
        }
        applyAttributionLocked(builder);
        if (gAAudio.builderSetErrorCallback) {
            gAAudio.builderSetErrorCallback(builder, &NativeAudioEngineCtx::onOutputStreamError, this);
        }

        AAudioStream* stream = nullptr;
        const aaudio_result_t openRes = gAAudio.builderOpenStream(builder, &stream);
        gAAudio.builderDelete(builder);
        if (openRes != SNAP_AAUDIO_OK || !stream) {
            return false;
        }
        int32_t burst = framesPerBurst.load(std::memory_order_relaxed);
        if (gAAudio.streamGetFramesPerBurst) {
            burst = std::max(64, gAAudio.streamGetFramesPerBurst(stream));
            framesPerBurst.store(burst, std::memory_order_release);
        }
        // Dynamically lock buffer size to exactly 2 * framesPerBurst post-open to prevent crackling
        // under CPU spikes while preserving low-latency MMAP fast-path pacing.
        const int32_t targetBufferFrames = burst * 2;
        if (gAAudio.streamSetBufferSizeInFrames) {
            gAAudio.streamSetBufferSizeInFrames(stream, targetBufferFrames);
        }
        const int32_t actualBufFrames = gAAudio.streamGetBufferSizeInFrames
            ? gAAudio.streamGetBufferSizeInFrames(stream)
            : targetBufferFrames;
        bufferSizeInFrames.store(actualBufFrames, std::memory_order_release);
        const bool isExclusive = gAAudio.streamGetSharingMode
            ? (gAAudio.streamGetSharingMode(stream) == SNAP_AAUDIO_SHARING_MODE_EXCLUSIVE)
            : exclusive;
        exclusiveActual.store(isExclusive, std::memory_order_release);

        if (gAAudio.streamRequestStart(stream) != SNAP_AAUDIO_OK) {
            gAAudio.streamClose(stream);
            return false;
        }
        outputStream = stream;
        sampleRate = gAAudio.streamGetSampleRate ? gAAudio.streamGetSampleRate(stream) : rate;
        channels = ch;
        outputDisconnected.store(false, std::memory_order_release);
        lastErrorCode.store(SNAP_AAUDIO_OK, std::memory_order_relaxed);
        LOGI("AAudio output started: %d Hz, %d ch, burst=%d, buf=%d, exclusive=%d",
             sampleRate, channels, burst, actualBufFrames, isExclusive ? 1 : 0);
        return true;
    }

    bool openOutput(int32_t rate, int32_t ch, bool exclusive) {
        gAAudio.initOnce();
        if (!gAAudio.ready) return false;
        std::lock_guard<std::mutex> guard(playbackLock);
        exclusiveRequested = exclusive;
        closeOutputLocked();
        if (openOutputWithModeLocked(rate, ch, exclusive)) {
            return true;
        }
        if (exclusive) {
            LOGI("AAudio Exclusive rejected by HAL, falling back to Shared LowLatency");
            return openOutputWithModeLocked(rate, ch, false);
        }
        return false;
    }

    bool restartOutput() {
        return openOutput(sampleRate, channels, exclusiveRequested);
    }

    bool openInput(int32_t rate, int32_t ch) {
        gAAudio.initOnce();
        if (!gAAudio.ready) return false;
        std::lock_guard<std::mutex> guard(captureLock);
        closeInputLocked();

        AAudioStreamBuilder* builder = nullptr;
        if (gAAudio.createStreamBuilder(&builder) != SNAP_AAUDIO_OK || !builder) return false;
        if (gAAudio.builderSetDirection) gAAudio.builderSetDirection(builder, SNAP_AAUDIO_DIRECTION_INPUT);
        if (gAAudio.builderSetSampleRate) gAAudio.builderSetSampleRate(builder, rate);
        if (gAAudio.builderSetChannelCount) gAAudio.builderSetChannelCount(builder, ch);
        if (gAAudio.builderSetFormat) gAAudio.builderSetFormat(builder, SNAP_AAUDIO_FORMAT_PCM_I16);
        if (gAAudio.builderSetPerformanceMode) {
            gAAudio.builderSetPerformanceMode(builder, SNAP_AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
        }
        applyAttributionLocked(builder);

        AAudioStream* stream = nullptr;
        const aaudio_result_t openRes = gAAudio.builderOpenStream(builder, &stream);
        gAAudio.builderDelete(builder);
        if (openRes != SNAP_AAUDIO_OK || !stream) {
            return false;
        }
        if (gAAudio.streamRequestStart(stream) != SNAP_AAUDIO_OK) {
            gAAudio.streamClose(stream);
            return false;
        }
        inputStream = stream;
        captureChannels = std::clamp(ch, 1, 8);
        return true;
    }

    int32_t writeScaledSamplesLocked(int32_t frames) {
        if (!outputStream || frames <= 0) return 0;
        const int32_t frameBytes = std::max(2, channels * 2);
        const int32_t sampleCount = frames * channels;
        const bool isMuted = muted.load(std::memory_order_relaxed);
        const float g = gain.load(std::memory_order_relaxed);
        if (isMuted || g <= 0.0001f) {
            std::memset(scratch.data(), 0, static_cast<size_t>(frames * frameBytes));
        } else if (std::fabs(g - 1.0f) > 0.005f) {
            for (int32_t i = 0; i < sampleCount; ++i) {
                const float scaled = static_cast<float>(scratch[i]) * g;
                scratch[i] = static_cast<int16_t>(std::clamp(scaled, -32768.0f, 32767.0f));
            }
        }
        const aaudio_result_t written = gAAudio.streamWrite(outputStream, scratch.data(), frames, 25000000LL);
        if (written == SNAP_AAUDIO_ERROR_DISCONNECTED) {
            lastErrorCode.store(written, std::memory_order_relaxed);
            outputDisconnected.store(true, std::memory_order_release);
        }
        return written;
    }

    void closeOutputLocked() {
        if (outputStream) {
            gAAudio.streamRequestStop(outputStream);
            gAAudio.streamClose(outputStream);
            outputStream = nullptr;
        }
    }

    void closeInputLocked() {
        if (inputStream) {
            gAAudio.streamRequestStop(inputStream);
            gAAudio.streamClose(inputStream);
            inputStream = nullptr;
        }
    }
};

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeIsAAudioAvailable(JNIEnv*, jclass) {
    gAAudio.initOnce();
    return gAAudio.ready ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeCreateEngine(JNIEnv*, jclass) {
    return reinterpret_cast<jlong>(new NativeAudioEngineCtx());
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeDestroyEngine(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx) return;
    {
        std::lock_guard<std::mutex> outGuard(ctx->playbackLock);
        ctx->releasePcmRingLocked();
        ctx->closeOutputLocked();
    }
    {
        std::lock_guard<std::mutex> inGuard(ctx->captureLock);
        ctx->closeInputLocked();
    }
    delete ctx;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeStartPlayback(
    JNIEnv*, jclass, jlong handle, jint sampleRate, jint channels, jboolean exclusive
) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx) return JNI_FALSE;
    return ctx->openOutput(sampleRate, channels, exclusive == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeStartCapture(
    JNIEnv*, jclass, jlong handle, jint sampleRate, jint channels
) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx) return JNI_FALSE;
    return ctx->openInput(sampleRate, channels) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeWritePcm16(
    JNIEnv* env, jclass, jlong handle, jbyteArray pcmBytes, jint offset, jint lengthBytes
) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx || !pcmBytes || offset < 0 || lengthBytes <= 0) return -1;
    const jsize arrayLen = env->GetArrayLength(pcmBytes);
    if (offset > arrayLen || lengthBytes > (arrayLen - offset)) return -1;
    std::lock_guard<std::mutex> guard(ctx->playbackLock);
    if (!ctx->outputStream) return -1;
    const int32_t frameBytes = std::max(2, ctx->channels * 2);
    const int32_t frames = lengthBytes / frameBytes;
    if (frames <= 0) return 0;
    ctx->scratch.resize(static_cast<size_t>(frames * ctx->channels));
    env->GetByteArrayRegion(pcmBytes, offset, frames * frameBytes, reinterpret_cast<jbyte*>(ctx->scratch.data()));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return -1;
    }
    return ctx->writeScaledSamplesLocked(frames);
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeReadCapturePcm16(
    JNIEnv* env, jclass, jlong handle, jbyteArray outBytes, jint maxBytes
) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx || !outBytes || maxBytes <= 0) return -1;
    const jsize arrayLen = env->GetArrayLength(outBytes);
    const int32_t safeMaxBytes = std::min<int32_t>(maxBytes, static_cast<int32_t>(arrayLen));
    std::lock_guard<std::mutex> guard(ctx->captureLock);
    if (!ctx->inputStream) return -1;
    const int32_t capCh = std::clamp(ctx->captureChannels, 1, 8);
    const int32_t frameBytes = capCh * 2;
    const int32_t frames = safeMaxBytes / frameBytes;
    if (frames <= 0) return 0;
    const size_t neededSamples = static_cast<size_t>(frames) * static_cast<size_t>(capCh);
    if (ctx->captureScratch.size() < neededSamples) {
        ctx->captureScratch.resize(neededSamples);
    }
    const aaudio_result_t readFrames = gAAudio.streamRead(ctx->inputStream, ctx->captureScratch.data(), frames, 20000000LL);
    if (readFrames > 0) {
        const jsize copyBytes = std::min<jsize>(static_cast<jsize>(readFrames * frameBytes), arrayLen);
        env->SetByteArrayRegion(outBytes, 0, copyBytes, reinterpret_cast<const jbyte*>(ctx->captureScratch.data()));
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return -1;
        }
        return static_cast<jint>(copyBytes);
    }
    return readFrames;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeAttachPcmRingFd(
    JNIEnv*, jclass, jlong handle, jint ringFd, jint capacityBytes
) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx || ringFd < 0 || capacityBytes < 4096 || (capacityBytes & (capacityBytes - 1)) != 0) {
        return JNI_FALSE;
    }
    const size_t totalBytes = snapvm::ipc::alignToRuntimePage(sizeof(snapvm::ipc::PcmByteRing) + static_cast<size_t>(capacityBytes));
    if (totalBytes == 0U || !snapvm::ipc::validateFdMinSize(ringFd, totalBytes)) {
        LOGE("nativeAttachPcmRingFd rejected undersized FD (required=%zu)", totalBytes);
        return JNI_FALSE;
    }
    void* mem = mmap(nullptr, totalBytes, PROT_READ | PROT_WRITE, MAP_SHARED, ringFd, 0);
    if (mem == MAP_FAILED) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->playbackLock);
    ctx->releasePcmRingLocked();
    ctx->pcmRing = reinterpret_cast<snapvm::ipc::PcmByteRing*>(mem);
    ctx->pcmRingMappedBytes = totalBytes;
    if (ctx->pcmRing->magic != snapvm::ipc::SNAP_RING_MAGIC ||
        ctx->pcmRing->capacityBytes != static_cast<uint32_t>(capacityBytes)) {
        ctx->pcmRing->magic = snapvm::ipc::SNAP_RING_MAGIC;
        ctx->pcmRing->capacityBytes = static_cast<uint32_t>(capacityBytes);
        ctx->pcmRing->writePos.store(0U, std::memory_order_relaxed);
        ctx->pcmRing->readPos.store(0U, std::memory_order_relaxed);
    }
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeDrainPcmRingToPlayback(
    JNIEnv*, jclass, jlong handle, jint maxFrames
) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx || maxFrames <= 0 || maxFrames > 65536) return -1;
    std::lock_guard<std::mutex> guard(ctx->playbackLock);
    if (!ctx->outputStream || !ctx->pcmRing) return 0;
    const int32_t ch = std::clamp(ctx->channels, 1, 8);
    const int32_t frameBytes = ch * 2;
    const uint32_t maxBytes = static_cast<uint32_t>(maxFrames) * static_cast<uint32_t>(frameBytes);
    ctx->scratch.resize(static_cast<size_t>(maxFrames) * static_cast<size_t>(ch));
    const uint32_t readBytes = ctx->pcmRing->read(reinterpret_cast<uint8_t*>(ctx->scratch.data()), maxBytes);
    const int32_t frames = static_cast<int32_t>(readBytes) / frameBytes;
    if (frames <= 0) return 0;
    return ctx->writeScaledSamplesLocked(frames);
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeSetGainAndMute(
    JNIEnv*, jclass, jlong handle, jfloat gain, jboolean muted
) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx) return;
    ctx->gain.store(std::clamp(static_cast<float>(gain), 0.0f, 1.5f), std::memory_order_relaxed);
    ctx->muted.store(muted == JNI_TRUE, std::memory_order_relaxed);
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeGetXRunCount(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx) return 0;
    std::lock_guard<std::mutex> guard(ctx->playbackLock);
    if (!ctx->outputStream || !gAAudio.streamGetXRunCount) return 0;
    return gAAudio.streamGetXRunCount(ctx->outputStream);
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeGetFramesPerBurst(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    return ctx ? ctx->framesPerBurst.load(std::memory_order_acquire) : 192;
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeGetBufferSizeInFrames(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    return ctx ? ctx->bufferSizeInFrames.load(std::memory_order_acquire) : 384;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeIsExclusiveMode(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    return (ctx && ctx->exclusiveActual.load(std::memory_order_acquire)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeIsOutputDisconnected(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    return (ctx && ctx->outputDisconnected.load(std::memory_order_acquire)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeRestartPlayback(JNIEnv*, jclass, jlong handle) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx) return JNI_FALSE;
    return ctx->restartOutput() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_audio_SnapAudioJniBridge_nativeSetAttribution(
    JNIEnv* env, jclass, jlong handle, jstring jPackageName, jstring jAttributionTag
) {
    auto* ctx = reinterpret_cast<NativeAudioEngineCtx*>(handle);
    if (!ctx) return;
    const char* pkg = jPackageName ? env->GetStringUTFChars(jPackageName, nullptr) : nullptr;
    const char* tag = jAttributionTag ? env->GetStringUTFChars(jAttributionTag, nullptr) : nullptr;
    ctx->setAttribution(pkg, tag);
    if (pkg) env->ReleaseStringUTFChars(jPackageName, pkg);
    if (tag) env->ReleaseStringUTFChars(jAttributionTag, tag);
}

} // extern "C"
