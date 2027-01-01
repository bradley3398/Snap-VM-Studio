#include <jni.h>
#include <android/bitmap.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <android/rect.h>
#include <android/log.h>
#include <dlfcn.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <poll.h>
#include <errno.h>
#include <time.h>
#ifndef M_PURGE
#define M_PURGE (-101)
#endif
#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#include <algorithm>
#include <cmath>
#include "snap_spsc_ipc.h"

#define LOG_TAG "SNAPVM-DISPLAY-JNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

static inline uint64_t snapHostNowNs() {
    struct timespec ts{};
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0u;
    return static_cast<uint64_t>(ts.tv_sec) * 1000000000ULL + static_cast<uint64_t>(ts.tv_nsec);
}

// Dynamic AHardwareBuffer symbols (API 26+ safe while preserving minSdk=24)
struct SnapAHardwareBuffer;
struct SnapAHardwareBufferDesc {
    uint32_t width;
    uint32_t height;
    uint32_t layers;
    uint32_t format;
    uint64_t usage;
    uint32_t stride;
    uint32_t rfu0;
    uint64_t rfu1;
};

constexpr uint32_t SNAP_AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM = 1;
constexpr uint32_t SNAP_AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM = 2;
constexpr int32_t SNAP_ADATASPACE_SRGB = 0x08810000;
constexpr uint64_t SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN = (3ULL << 4);
constexpr uint64_t SNAP_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE = (1ULL << 8);
constexpr uint64_t SNAP_AHARDWAREBUFFER_USAGE_COMPOSITOR_OVERLAY = (1ULL << 11);

using FnAhbAllocate = int (*)(const SnapAHardwareBufferDesc*, SnapAHardwareBuffer**);
using FnAhbAcquire = void (*)(SnapAHardwareBuffer*);
using FnAhbRelease = void (*)(SnapAHardwareBuffer*);
using FnAhbLock = int (*)(SnapAHardwareBuffer*, uint64_t, int32_t, const ARect*, void**);
using FnAhbUnlock = int (*)(SnapAHardwareBuffer*, int32_t*);
using FnAhbDescribe = void (*)(const SnapAHardwareBuffer*, SnapAHardwareBufferDesc*);
using FnAhbSendHandle = int (*)(const SnapAHardwareBuffer*, int);
using FnAhbRecvHandle = int (*)(int, SnapAHardwareBuffer**);

struct AhbApi {
    FnAhbAllocate allocate = nullptr;
    FnAhbAcquire acquire = nullptr;
    FnAhbRelease release = nullptr;
    FnAhbLock lock = nullptr;
    FnAhbUnlock unlock = nullptr;
    FnAhbDescribe describe = nullptr;
    FnAhbSendHandle sendHandleToUnixSocket = nullptr;
    FnAhbRecvHandle recvHandleFromUnixSocket = nullptr;
    bool ready = false;

    void initOnce() {
        static std::once_flag flag;
        std::call_once(flag, [this]() {
            const char* libPaths[2] = {"libandroid.so", "/system/lib64/libandroid.so"};
            void* handle = nullptr;
            const char* loadedPath = nullptr;
            for (const char* path : libPaths) {
                (void)dlerror();
                handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
                if (handle) {
                    loadedPath = path;
                    break;
                }
                const char* err = dlerror();
                LOGE("[SNAPVM-QGE] dlopen(%s) for AHB failed: %s", path, err ? err : "unknown dlerror");
            }
            if (!handle) {
                return;
            }
            allocate = reinterpret_cast<FnAhbAllocate>(dlsym(handle, "AHardwareBuffer_allocate"));
            acquire = reinterpret_cast<FnAhbAcquire>(dlsym(handle, "AHardwareBuffer_acquire"));
            release = reinterpret_cast<FnAhbRelease>(dlsym(handle, "AHardwareBuffer_release"));
            lock = reinterpret_cast<FnAhbLock>(dlsym(handle, "AHardwareBuffer_lock"));
            unlock = reinterpret_cast<FnAhbUnlock>(dlsym(handle, "AHardwareBuffer_unlock"));
            describe = reinterpret_cast<FnAhbDescribe>(dlsym(handle, "AHardwareBuffer_describe"));
            (void)dlerror();
            sendHandleToUnixSocket = reinterpret_cast<FnAhbSendHandle>(dlsym(handle, "AHardwareBuffer_sendHandleToUnixSocket"));
            if (!sendHandleToUnixSocket) {
                const char* err = dlerror();
                LOGE("[SNAPVM-QGE] dlsym(AHardwareBuffer_sendHandleToUnixSocket) from %s failed: %s",
                     loadedPath, err ? err : "symbol not found");
            }
            (void)dlerror();
            recvHandleFromUnixSocket = reinterpret_cast<FnAhbRecvHandle>(dlsym(handle, "AHardwareBuffer_recvHandleFromUnixSocket"));
            if (!recvHandleFromUnixSocket) {
                const char* err = dlerror();
                LOGE("[SNAPVM-QGE] dlsym(AHardwareBuffer_recvHandleFromUnixSocket) from %s failed: %s",
                     loadedPath, err ? err : "symbol not found");
            } else {
                LOGI("[SNAPVM-QGE] Resolved AHardwareBuffer_recvHandleFromUnixSocket from %s", loadedPath);
            }
            ready = (allocate && release && lock && unlock && describe);
            if (!ready) {
                LOGE("[SNAPVM-QGE] AHB symbols incomplete (alloc=%d rel=%d lock=%d unlock=%d desc=%d)",
                     allocate ? 1 : 0, release ? 1 : 0, lock ? 1 : 0, unlock ? 1 : 0, describe ? 1 : 0);
            }
        });
    }
};

AhbApi gAhbApi;

// Dynamic API 29+ ASurfaceControl / ASurfaceTransaction symbols for zero-copy GPU AHardwareBuffer presentation
struct SnapASurfaceControl;
struct SnapASurfaceTransaction;
using FnAscCreateFromWindow = SnapASurfaceControl* (*)(ANativeWindow*, const char*);
using FnAscRelease = void (*)(SnapASurfaceControl*);
using FnAstCreate = SnapASurfaceTransaction* (*)();
using FnAstDelete = void (*)(SnapASurfaceTransaction*);
using FnAstSetBuffer = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, SnapAHardwareBuffer*, int);
using FnAstSetVisibility = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, int8_t);
using FnAstSetGeometry = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, const ARect&, const ARect&, int32_t);
using FnAstApply = void (*)(SnapASurfaceTransaction*);
using FnAstSetDataSpace = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, int32_t);
using FnAstSetBufferTransform = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, int32_t);
using FnAstSetZOrder = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, int32_t);
using FnAstSetCrop = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, const ARect&);
using FnAstSetPosition = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, int32_t, int32_t);
using FnAstSetScale = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, float, float);
using FnAstSetBufferTransparency = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, int8_t);
using FnAstReparent = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, SnapASurfaceControl*);
using FnAstSetFrameRate = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, float, int8_t);
using FnAstSetFrameRateWithChangeStrategy = void (*)(SnapASurfaceTransaction*, SnapASurfaceControl*, float, int8_t, int8_t);

constexpr int8_t SNAP_FRAME_RATE_COMPATIBILITY_DEFAULT = 0;
constexpr int8_t SNAP_CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS = 0;
constexpr int8_t SNAP_CHANGE_FRAME_RATE_ALWAYS = 1;

struct SurfaceControlApi {
    FnAscCreateFromWindow createFromWindow = nullptr;
    FnAscRelease releaseControl = nullptr;
    FnAstCreate createTx = nullptr;
    FnAstDelete deleteTx = nullptr;
    FnAstSetBuffer setBuffer = nullptr;
    FnAstSetVisibility setVisibility = nullptr;
    FnAstSetGeometry setGeometry = nullptr;
    FnAstApply applyTx = nullptr;
    FnAstSetDataSpace setDataSpace = nullptr;
    FnAstSetBufferTransform setBufferTransform = nullptr;
    FnAstSetZOrder setZOrder = nullptr;
    FnAstSetCrop setCrop = nullptr;
    FnAstSetPosition setPosition = nullptr;
    FnAstSetScale setScale = nullptr;
    FnAstSetBufferTransparency setBufferTransparency = nullptr;
    FnAstReparent reparent = nullptr;
    FnAstSetFrameRate setFrameRate = nullptr;
    FnAstSetFrameRateWithChangeStrategy setFrameRateWithChangeStrategy = nullptr;
    bool ready = false;

    void initOnce() {
        static std::once_flag flag;
        std::call_once(flag, [this]() {
            const char* libPaths[2] = {"libandroid.so", "/system/lib64/libandroid.so"};
            void* handle = nullptr;
            for (const char* path : libPaths) {
                (void)dlerror();
                handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
                if (handle) {
                    break;
                }
                const char* err = dlerror();
                LOGE("[SNAPVM-QGE] dlopen(%s) for SurfaceControl failed: %s", path, err ? err : "unknown dlerror");
            }
            if (!handle) {
                return;
            }
            createFromWindow = reinterpret_cast<FnAscCreateFromWindow>(dlsym(handle, "ASurfaceControl_createFromWindow"));
            releaseControl = reinterpret_cast<FnAscRelease>(dlsym(handle, "ASurfaceControl_release"));
            createTx = reinterpret_cast<FnAstCreate>(dlsym(handle, "ASurfaceTransaction_create"));
            deleteTx = reinterpret_cast<FnAstDelete>(dlsym(handle, "ASurfaceTransaction_delete"));
            setBuffer = reinterpret_cast<FnAstSetBuffer>(dlsym(handle, "ASurfaceTransaction_setBuffer"));
            setVisibility = reinterpret_cast<FnAstSetVisibility>(dlsym(handle, "ASurfaceTransaction_setVisibility"));
            setGeometry = reinterpret_cast<FnAstSetGeometry>(dlsym(handle, "ASurfaceTransaction_setGeometry"));
            applyTx = reinterpret_cast<FnAstApply>(dlsym(handle, "ASurfaceTransaction_apply"));
            setDataSpace = reinterpret_cast<FnAstSetDataSpace>(dlsym(handle, "ASurfaceTransaction_setDataSpace"));
            setBufferTransform = reinterpret_cast<FnAstSetBufferTransform>(dlsym(handle, "ASurfaceTransaction_setBufferTransform"));
            setZOrder = reinterpret_cast<FnAstSetZOrder>(dlsym(handle, "ASurfaceTransaction_setZOrder"));
            setCrop = reinterpret_cast<FnAstSetCrop>(dlsym(handle, "ASurfaceTransaction_setCrop"));
            setPosition = reinterpret_cast<FnAstSetPosition>(dlsym(handle, "ASurfaceTransaction_setPosition"));
            setScale = reinterpret_cast<FnAstSetScale>(dlsym(handle, "ASurfaceTransaction_setScale"));
            setBufferTransparency = reinterpret_cast<FnAstSetBufferTransparency>(dlsym(handle, "ASurfaceTransaction_setBufferTransparency"));
            reparent = reinterpret_cast<FnAstReparent>(dlsym(handle, "ASurfaceTransaction_reparent"));
            setFrameRateWithChangeStrategy = reinterpret_cast<FnAstSetFrameRateWithChangeStrategy>(
                dlsym(handle, "ASurfaceTransaction_setFrameRateWithChangeStrategy"));
            setFrameRate = reinterpret_cast<FnAstSetFrameRate>(
                dlsym(handle, "ASurfaceTransaction_setFrameRate"));
            ready = (createFromWindow && releaseControl && createTx && deleteTx &&
                     setBuffer && setVisibility && (setGeometry || (setCrop && setPosition && setScale)) && applyTx);
            if (!ready) {
                LOGI("[SNAPVM-QGE] ASurfaceControl unavailable on this API level (ready=0)");
            }
        });
    }
};

SurfaceControlApi gScApi;

constexpr uint32_t SNAPQGE_MAGIC = 0x53514745u;
constexpr uint32_t SNAPQGE_MSG_SHM_INIT = 1u;
constexpr uint32_t SNAPQGE_MSG_SHM_FRAME = 2u;
constexpr uint32_t SNAPQGE_MSG_AHB_FRAME = 3u;
constexpr uint32_t SNAPQGE_MSG_CURSOR_SHAPE = 4u;
constexpr uint32_t SNAPQGE_MSG_CURSOR_POS = 5u;
constexpr uint32_t SNAPQGE_MSG_INPUT_POINTER = 10u;
constexpr uint32_t SNAPQGE_MSG_INPUT_KEY = 11u;
constexpr uint32_t SNAPQGE_MSG_SET_REFRESH = 12u;
constexpr uint32_t SNAPQGE_AHB_FLAG_HANDLE_ATTACHED = 1u;
constexpr uint32_t SNAPQGE_AHB_FLAG_FENCE_ATTACHED = 2u;
constexpr int SNAPQGE_AHB_SLOTS = 8;
constexpr int SNAPQGE_MAX_CURSOR_DIM = 128;

struct __attribute__((packed)) SnapQgePacket {
    uint32_t magic;
    uint32_t type;
    uint32_t flags;
    uint32_t seq;
    int32_t a;
    int32_t b;
    int32_t c;
    int32_t d;
    int32_t e;
    int32_t f;
    int32_t g;
    int32_t h;
};
static_assert(sizeof(SnapQgePacket) == 48, "SnapQgePacket must be 48 bytes");
static_assert(offsetof(SnapQgePacket, magic) == 0,  "SnapQgePacket.magic offset mismatch");
static_assert(offsetof(SnapQgePacket, type)  == 4,  "SnapQgePacket.type offset mismatch");
static_assert(offsetof(SnapQgePacket, flags) == 8,  "SnapQgePacket.flags offset mismatch");
static_assert(offsetof(SnapQgePacket, seq)   == 12, "SnapQgePacket.seq offset mismatch");
static_assert(offsetof(SnapQgePacket, a)     == 16, "SnapQgePacket.a offset mismatch");
static_assert(offsetof(SnapQgePacket, b)     == 20, "SnapQgePacket.b offset mismatch");
static_assert(offsetof(SnapQgePacket, c)     == 24, "SnapQgePacket.c offset mismatch");
static_assert(offsetof(SnapQgePacket, d)     == 28, "SnapQgePacket.d offset mismatch");
static_assert(offsetof(SnapQgePacket, e)     == 32, "SnapQgePacket.e offset mismatch");
static_assert(offsetof(SnapQgePacket, f)     == 36, "SnapQgePacket.f offset mismatch");
static_assert(offsetof(SnapQgePacket, g)     == 40, "SnapQgePacket.g offset mismatch");
static_assert(offsetof(SnapQgePacket, h)     == 44, "SnapQgePacket.h offset mismatch");

static inline bool isSupportedAhbDisplayFormat(uint32_t fmt) {
    switch (fmt) {
        case 1u:  // AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM
        case 2u:  // AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM
        case 3u:  // AHARDWAREBUFFER_FORMAT_R8G8B8_UNORM
        case 4u:  // AHARDWAREBUFFER_FORMAT_R5G6B5_UNORM
        case 5u:  // HAL_PIXEL_FORMAT_BGRA_8888
        case 22u: // AHARDWAREBUFFER_FORMAT_R16G16B16A16_FLOAT
        case 43u: // AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM
            return true;
        default:
            return false;
    }
}

struct NativeDisplayContext {
    std::mutex lock;
    ANativeWindow* window = nullptr;
    SnapASurfaceControl* surfaceControl = nullptr;
    SnapAHardwareBuffer* stagingAhb = nullptr;
    int width = 1280;
    int height = 720;
    bool needsFullFlush = false;

    // SnapQGE crash-isolated Unix socket receiver (2D memfd + 3D AHardwareBuffer)
    std::mutex qgeSendLock;
    std::thread qgeThread;
    std::atomic<bool> qgeRunning{false};
    std::atomic<bool> qgeConnected{false};
    int qgeListenFd = -1;
    int qgeClientFd = -1;
    std::string qgeSockPath;
    int qgeShmFd = -1;
    uint8_t* qgeShmPtr = nullptr;
    size_t qgeShmTotalBytes = 0;
    size_t qgeShmSlotBytes = 0;
    int qgeShmW = 0;
    int qgeShmH = 0;
    int qgeShmStride = 0;
    int qgeLatestSlot = 0;
    enum class WindowConsumerMode : int {
        NONE = 0,
        SC_3D = 1,
        ANW_2D = 2
    };
    WindowConsumerMode windowConsumerMode = WindowConsumerMode::NONE;

    // Dedicated cached 3D AHardwareBuffer holding its own balanced AHardwareBuffer_acquire() ref
    // so resume_reapply on a newly created Surface never aliases a freed/replaced slot or stale fence FD.
    SnapAHardwareBuffer* cachedAhb = nullptr;
    int cachedAhbW = 0;
    int cachedAhbH = 0;
    uint32_t cachedAhbSeq = 0;

    SnapAHardwareBuffer* qgeAhbSlots[SNAPQGE_AHB_SLOTS] = {};
    int qgeLatestAhbSlot = -1;
    int qgeAhbAcquireFenceFd = -1;
    bool qgeLatestIsAhb = false;
    bool qgeAhbEnabled = true;
    bool qgeAhbWatchdogTripped = false;
    std::string qgePendingFallbackReason;
    int qgeFbW = 0;
    int qgeFbH = 0;
    uint32_t qgeFrameSeq = 0;
    uint32_t qgePresentedSeq = 0;
    std::atomic<bool> qgeInputLogged{false};

    // Triple-buffered AHB staging ring for 2D-memfd exact aspect-fit/zoom ASurfaceControl presentation
    static constexpr int SNAPQGE_2D_AHB_RING = 3;
    SnapAHardwareBuffer* qge2dAhb[SNAPQGE_2D_AHB_RING] = {};
    int qge2dAhbW = 0;
    int qge2dAhbH = 0;
    int qge2dAhbNext = 0;
    bool qge2dScDisabled = false;
    bool qgeParentClearedBlack = false;
    int qgeLastDstL = 0;
    int qgeLastDstT = 0;
    int qgeLastDstR = 0;
    int qgeLastDstB = 0;
    int qgeSavedRestoreDstL = 0;
    int qgeSavedRestoreDstT = 0;
    int qgeSavedRestoreDstR = 0;
    int qgeSavedRestoreDstB = 0;
    uint32_t hostErrLogCount = 0;
    uint32_t qgeSendErrLogCount = 0;
    uint32_t qgeShmFramesRecv = 0;
    uint32_t qgeAhbFramesRecv = 0;
    uint32_t qgeHostSampleNz = 0;
    uint32_t qgeHostSampleRgb = 0;
    uint32_t qgeLastSampledSeq = 0;
    int qgePresentMode = 0; /* 0=none, 1=2D_BITMAP_HW, 2=2D_SC_AHB, 3=2D_ANW, 4=3D_SC_AHB */
    int qgeLastHostErr = 0;

    // Shared memfd SPSC rings mapped once (zero per-frame payload copies)
    snapvm::ipc::DamageRing* damageRing = nullptr;
    size_t damageRingBytes = 0;
    snapvm::ipc::InputRing* inputRing = nullptr;
    size_t inputRingBytes = 0;

    // Hardware cursor overlay (prevents drag/resize flicker when composited natively,
    // and provides a dedicated child ASurfaceControl z-order +2 layer above 3D_SC_AHB)
    std::vector<uint32_t> cursorPixels;
    int cursorWidth = 0;
    int cursorHeight = 0;
    int cursorHotX = 0;
    int cursorHotY = 0;
    int cursorX = 0;
    int cursorY = 0;
    bool cursorVisible = false;
    SnapASurfaceControl* cursorSurfaceControl = nullptr;
    SnapAHardwareBuffer* cursorAhb = nullptr;
    int cursorAhbW = 0;
    int cursorAhbH = 0;
    bool cursorShapeDirty = false;
    bool cursorPosDirty = false;
    bool cursorLayerVisible = false;

    // LTPO / SurfaceFlinger child ASurfaceControl frame-rate vote (API 30/31+)
    float qgeDisplayFrameRateHz = 60.0f;
    bool qgeDisplayFrameRateSeamlessOnly = true;
    bool qgeSurfaceFrameRateDirty = true;
    bool qgeCursorFrameRateDirty = true;

    // Rate-limited (~5s) host-side frame-delivery timing diagnostics
    uint64_t qgeLastAhbRecvNs = 0u;
    uint64_t perfWindowStartNs = 0u;
    uint32_t perfRecvFrames = 0u;
    uint32_t perfCommitFrames = 0u;
    uint32_t perfCursorOnlyCommits = 0u;
    uint64_t perfRecvToCommitSumNs = 0u;
    uint64_t perfRecvToCommitMaxNs = 0u;
    uint64_t perfCommitTxSumNs = 0u;
    uint64_t perfCommitTxMaxNs = 0u;

    void applySurfaceControlFrameRateLocked(
        SnapASurfaceTransaction* tx,
        SnapASurfaceControl* sc,
        bool& dirtyFlag
    ) {
        if (!tx || !sc || !dirtyFlag) return;
        const float hz = std::clamp(qgeDisplayFrameRateHz, 30.0f, 144.0f);
        const int8_t strategy = qgeDisplayFrameRateSeamlessOnly
            ? SNAP_CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
            : SNAP_CHANGE_FRAME_RATE_ALWAYS;
        if (gScApi.setFrameRateWithChangeStrategy) {
            gScApi.setFrameRateWithChangeStrategy(tx, sc, hz, SNAP_FRAME_RATE_COMPATIBILITY_DEFAULT, strategy);
        } else if (gScApi.setFrameRate) {
            gScApi.setFrameRate(tx, sc, hz, SNAP_FRAME_RATE_COMPATIBILITY_DEFAULT);
        }
        dirtyFlag = false;
    }

    void maybeEmitHostPerfWindowLocked(uint64_t nowNs) {
        if (nowNs == 0u) return;
        if (perfWindowStartNs == 0u) {
            perfWindowStartNs = nowNs;
            return;
        }
        const uint64_t elapsedNs = (nowNs > perfWindowStartNs) ? (nowNs - perfWindowStartNs) : 0u;
        if (elapsedNs < 5000000000ULL) return;
        if (perfRecvFrames > 0u || perfCommitFrames > 0u || perfCursorOnlyCommits > 0u) {
            const double secs = static_cast<double>(elapsedNs) / 1e9;
            const double recvFps = static_cast<double>(perfRecvFrames) / secs;
            const double commitFps = static_cast<double>(perfCommitFrames) / secs;
            const double avgQueueMs = perfCommitFrames > 0u
                ? (static_cast<double>(perfRecvToCommitSumNs) / static_cast<double>(perfCommitFrames)) / 1e6
                : 0.0;
            const double maxQueueMs = static_cast<double>(perfRecvToCommitMaxNs) / 1e6;
            const double avgTxMs = perfCommitFrames > 0u
                ? (static_cast<double>(perfCommitTxSumNs) / static_cast<double>(perfCommitFrames)) / 1e6
                : 0.0;
            const double maxTxMs = static_cast<double>(perfCommitTxMaxNs) / 1e6;
            LOGI("[SNAPVM-PERF-HOST] win=%.1fs recvFps=%.1f commitFps=%.1f recv_to_commit_ms=%.2f/%.2f commit_tx_ms=%.2f/%.2f cursor_only=%u hintHz=%.0f",
                 secs, recvFps, commitFps, avgQueueMs, maxQueueMs, avgTxMs, maxTxMs,
                 perfCursorOnlyCommits, qgeDisplayFrameRateHz);
        }
        perfWindowStartNs = nowNs;
        perfRecvFrames = 0u;
        perfCommitFrames = 0u;
        perfCursorOnlyCommits = 0u;
        perfRecvToCommitSumNs = 0u;
        perfRecvToCommitMaxNs = 0u;
        perfCommitTxSumNs = 0u;
        perfCommitTxMaxNs = 0u;
    }

    void releaseRingsLocked() {
        if (damageRing && damageRingBytes > 0) {
            munmap(damageRing, damageRingBytes);
            damageRing = nullptr;
            damageRingBytes = 0;
        }
        if (inputRing && inputRingBytes > 0) {
            munmap(inputRing, inputRingBytes);
            inputRing = nullptr;
            inputRingBytes = 0;
        }
    }

    void releaseAhbLocked() {
        if (stagingAhb && gAhbApi.release) {
            gAhbApi.release(stagingAhb);
            stagingAhb = nullptr;
        }
    }

    void setCachedAhbLocked(SnapAHardwareBuffer* nextAhb, int w, int h, uint32_t seq) {
        if (nextAhb && gAhbApi.acquire && gAhbApi.release) {
            gAhbApi.acquire(nextAhb);
            if (cachedAhb) {
                gAhbApi.release(cachedAhb);
            }
            cachedAhb = nextAhb;
            cachedAhbW = w;
            cachedAhbH = h;
            cachedAhbSeq = seq;
        } else {
            releaseCachedAhbLocked();
        }
    }

    void releaseCachedAhbLocked() {
        if (cachedAhb && gAhbApi.release) {
            gAhbApi.release(cachedAhb);
        }
        cachedAhb = nullptr;
        cachedAhbW = 0;
        cachedAhbH = 0;
        cachedAhbSeq = 0;
    }

    void releaseCursorSurfaceControlLocked() {
        if (cursorSurfaceControl) {
            if (gScApi.ready) {
                SnapASurfaceTransaction* tx = gScApi.createTx();
                if (tx) {
                    gScApi.setVisibility(tx, cursorSurfaceControl, 0);
                    gScApi.setBuffer(tx, cursorSurfaceControl, nullptr, -1);
                    if (gScApi.reparent) {
                        gScApi.reparent(tx, cursorSurfaceControl, nullptr);
                    }
                    gScApi.applyTx(tx);
                    gScApi.deleteTx(tx);
                }
            }
            if (gScApi.releaseControl) {
                gScApi.releaseControl(cursorSurfaceControl);
            }
            cursorSurfaceControl = nullptr;
        }
        if (cursorAhb && gAhbApi.release) {
            gAhbApi.release(cursorAhb);
            cursorAhb = nullptr;
        }
        cursorAhbW = 0;
        cursorAhbH = 0;
        cursorLayerVisible = false;
        cursorShapeDirty = !cursorPixels.empty();
        cursorPosDirty = cursorVisible && !cursorPixels.empty();
    }

    void releaseSurfaceControlLocked() {
        releaseCursorSurfaceControlLocked();
        if (surfaceControl) {
            if (gScApi.ready) {
                SnapASurfaceTransaction* tx = gScApi.createTx();
                if (tx) {
                    gScApi.setVisibility(tx, surfaceControl, 0);
                    gScApi.setBuffer(tx, surfaceControl, nullptr, -1);
                    if (gScApi.reparent) {
                        gScApi.reparent(tx, surfaceControl, nullptr);
                    }
                    gScApi.applyTx(tx);
                    gScApi.deleteTx(tx);
                }
            }
            if (gScApi.releaseControl) {
                gScApi.releaseControl(surfaceControl);
            }
            surfaceControl = nullptr;
        }
        if (windowConsumerMode == WindowConsumerMode::SC_3D) {
            windowConsumerMode = WindowConsumerMode::NONE;
        }
    }

    void detachSurfaceLocked() {
        releaseCursorSurfaceControlLocked();
        releaseSurfaceControlLocked();
        if (qgeAhbAcquireFenceFd >= 0) {
            close(qgeAhbAcquireFenceFd);
            qgeAhbAcquireFenceFd = -1;
        }
        if (window) {
            ANativeWindow_release(window);
            window = nullptr;
        }
        windowConsumerMode = WindowConsumerMode::NONE;
        qgeParentClearedBlack = false;
        qgeLastDstL = 0;
        qgeLastDstT = 0;
        qgeLastDstR = 0;
        qgeLastDstB = 0;
    }

    void releaseQgeBuffersLocked() {
        if (qgeShmPtr && qgeShmTotalBytes > 0) {
            munmap(qgeShmPtr, qgeShmTotalBytes);
        }
        if (qgeShmFd >= 0) {
            close(qgeShmFd);
        }
        qgeShmPtr = nullptr;
        qgeShmTotalBytes = 0;
        qgeShmSlotBytes = 0;
        qgeShmFd = -1;
        qgeShmW = 0;
        qgeShmH = 0;
        qgeShmStride = 0;
        qgeLatestSlot = 0;
        releaseCachedAhbLocked();
        for (int i = 0; i < SNAPQGE_AHB_SLOTS; ++i) {
            if (qgeAhbSlots[i] && gAhbApi.release) {
                gAhbApi.release(qgeAhbSlots[i]);
            }
            qgeAhbSlots[i] = nullptr;
        }
        releaseQge2dAhbRingLocked();
        if (qgeAhbAcquireFenceFd >= 0) {
            close(qgeAhbAcquireFenceFd);
            qgeAhbAcquireFenceFd = -1;
        }
        qgeLatestAhbSlot = -1;
        qgeLatestIsAhb = false;
        qgeAhbFallbackLogged = false;
        qgeAhbWatchdogTripped = false;
        qgePendingFallbackReason.clear();
    }

    void releaseQge2dAhbRingLocked() {
        for (int i = 0; i < SNAPQGE_2D_AHB_RING; ++i) {
            if (qge2dAhb[i] && gAhbApi.release) {
                gAhbApi.release(qge2dAhb[i]);
            }
            qge2dAhb[i] = nullptr;
        }
        qge2dAhbW = 0;
        qge2dAhbH = 0;
        qge2dAhbNext = 0;
    }

    bool ensureQge2dAhbRingLocked(int w, int h) {
        gAhbApi.initOnce();
        if (!gAhbApi.ready || w <= 0 || h <= 0) return false;
        if (qge2dAhbW == w && qge2dAhbH == h && qge2dAhb[0] != nullptr) {
            return true;
        }
        releaseQge2dAhbRingLocked();
        const uint64_t usageWithOverlay =
            SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
            SNAP_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE |
            SNAP_AHARDWAREBUFFER_USAGE_COMPOSITOR_OVERLAY;
        const uint64_t usageBasic =
            SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
            SNAP_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
        for (int i = 0; i < SNAPQGE_2D_AHB_RING; ++i) {
            SnapAHardwareBufferDesc req{};
            req.width = static_cast<uint32_t>(w);
            req.height = static_cast<uint32_t>(h);
            req.layers = 1;
            req.format = SNAP_AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM;
            req.usage = usageWithOverlay;
            SnapAHardwareBuffer* allocated = nullptr;
            int rc = gAhbApi.allocate(&req, &allocated);
            if (rc != 0 || !allocated) {
                req.usage = usageBasic;
                rc = gAhbApi.allocate(&req, &allocated);
            }
            if (rc != 0 || !allocated) {
                if (hostErrLogCount < 16u) {
                    hostErrLogCount++;
                    LOGE("[SNAPVM-QGE] 2D AHB ring allocate %dx%d slot=%d failed rc=%d cap_reached=%u",
                         w, h, i, rc, hostErrLogCount >= 16u ? 1u : 0u);
                }
                releaseQge2dAhbRingLocked();
                return false;
            }
            qge2dAhb[i] = allocated;
        }
        qge2dAhbW = w;
        qge2dAhbH = h;
        qge2dAhbNext = 0;
        return true;
    }

    static bool computeClippedSrcDstRects(
        int fbW, int fbH,
        int dstLeft, int dstTop, int dstRight, int dstBottom,
        ARect& outSrc, ARect& outDst
    ) {
        if (fbW <= 0 || fbH <= 0) return false;
        const int rawW = std::max(1, dstRight - dstLeft);
        const int rawH = std::max(1, dstBottom - dstTop);
        if (dstLeft >= 0 && dstTop >= 0) {
            outSrc = ARect{0, 0, fbW, fbH};
            outDst = ARect{
                dstLeft,
                dstTop,
                std::max(dstLeft + 1, dstRight),
                std::max(dstTop + 1, dstBottom)
            };
            return true;
        }
        const int clipL = std::max(0, dstLeft);
        const int clipT = std::max(0, dstTop);
        const int clipR = std::max(clipL + 1, dstRight);
        const int clipB = std::max(clipT + 1, dstBottom);
        const double sx0 = (static_cast<double>(clipL - dstLeft) / static_cast<double>(rawW)) * static_cast<double>(fbW);
        const double sy0 = (static_cast<double>(clipT - dstTop) / static_cast<double>(rawH)) * static_cast<double>(fbH);
        const int isx0 = std::clamp(static_cast<int>(sx0), 0, std::max(0, fbW - 1));
        const int isy0 = std::clamp(static_cast<int>(sy0), 0, std::max(0, fbH - 1));
        outSrc = ARect{isx0, isy0, fbW, fbH};
        outDst = ARect{clipL, clipT, clipR, clipB};
        return true;
    }

    static void applySurfaceControlGeometryLocked(
        SnapASurfaceTransaction* tx,
        SnapASurfaceControl* sc,
        const ARect& srcR,
        const ARect& dstR,
        int32_t zOrder = 1
    ) {
        if (!tx || !sc) return;
        if (gScApi.setZOrder) {
            gScApi.setZOrder(tx, sc, zOrder);
        }
        if (gScApi.setCrop && gScApi.setPosition && gScApi.setScale) {
            const int srcW = std::max(1, static_cast<int>(srcR.right - srcR.left));
            const int srcH = std::max(1, static_cast<int>(srcR.bottom - srcR.top));
            const float scaleX = static_cast<float>(std::max(1, static_cast<int>(dstR.right - dstR.left))) /
                static_cast<float>(srcW);
            const float scaleY = static_cast<float>(std::max(1, static_cast<int>(dstR.bottom - dstR.top))) /
                static_cast<float>(srcH);
            gScApi.setCrop(tx, sc, srcR);
            gScApi.setPosition(tx, sc, dstR.left, dstR.top);
            gScApi.setScale(tx, sc, scaleX, scaleY);
        } else if (gScApi.setGeometry) {
            gScApi.setGeometry(tx, sc, srcR, dstR, 0);
        }
    }

    void updateAhbCursorOverlayLocked(
        SnapASurfaceTransaction* tx,
        int dstLeft, int dstTop, int dstRight, int dstBottom,
        bool showForAhb
    ) {
        if (!tx || !gScApi.ready || !window) return;
        const bool wantVisible = showForAhb && cursorVisible &&
            cursorWidth > 0 && cursorHeight > 0 &&
            qgeFbW > 0 && qgeFbH > 0 &&
            cursorPixels.size() >= static_cast<size_t>(cursorWidth) * static_cast<size_t>(cursorHeight);
        if (!wantVisible) {
            if (cursorSurfaceControl && cursorLayerVisible) {
                gScApi.setVisibility(tx, cursorSurfaceControl, 0);
                cursorLayerVisible = false;
            }
            cursorPosDirty = false;
            return;
        }
        gAhbApi.initOnce();
        if (!gAhbApi.ready) {
            cursorShapeDirty = false;
            cursorPosDirty = false;
            return;
        }
        if (!cursorSurfaceControl) {
            cursorSurfaceControl = gScApi.createFromWindow(window, "SnapQGE-Cursor");
            if (!cursorSurfaceControl) {
                if (hostErrLogCount < 16u) {
                    hostErrLogCount++;
                    LOGE("[SNAPVM-QGE] cursor ASurfaceControl_createFromWindow(SnapQGE-Cursor) failed stage=createFromWindow(SnapQGE-Cursor) (window=%p) cap_reached=%u",
                         window, hostErrLogCount >= 16u ? 1u : 0u);
                }
                cursorShapeDirty = false;
                cursorPosDirty = false;
                return;
            }
            cursorShapeDirty = true;
            qgeCursorFrameRateDirty = true;
        }
        const bool needRealloc = (!cursorAhb || cursorAhbW != cursorWidth || cursorAhbH != cursorHeight);
        if (needRealloc) {
            if (cursorAhb && gAhbApi.release) {
                gAhbApi.release(cursorAhb);
                cursorAhb = nullptr;
            }
            cursorAhbW = 0;
            cursorAhbH = 0;
            SnapAHardwareBufferDesc desc{};
            desc.width = static_cast<uint32_t>(cursorWidth);
            desc.height = static_cast<uint32_t>(cursorHeight);
            desc.layers = 1u;
            desc.format = SNAP_AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
            desc.usage = SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
                         SNAP_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE |
                         SNAP_AHARDWAREBUFFER_USAGE_COMPOSITOR_OVERLAY;
            int allocRc = gAhbApi.allocate(&desc, &cursorAhb);
            if (allocRc != 0 || !cursorAhb) {
                desc.usage = SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
                             SNAP_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
                cursorAhb = nullptr;
                allocRc = gAhbApi.allocate(&desc, &cursorAhb);
            }
            if (allocRc != 0 || !cursorAhb) {
                if (hostErrLogCount < 16u) {
                    hostErrLogCount++;
                    LOGE("[SNAPVM-QGE] cursor AHardwareBuffer_allocate %dx%d failed rc=%d cap_reached=%u",
                         cursorWidth, cursorHeight, allocRc, hostErrLogCount >= 16u ? 1u : 0u);
                }
                cursorAhb = nullptr;
                cursorShapeDirty = false;
                cursorPosDirty = false;
                return;
            }
            cursorAhbW = cursorWidth;
            cursorAhbH = cursorHeight;
            cursorShapeDirty = true;
        }
        if (cursorShapeDirty && cursorAhb) {
            SnapAHardwareBufferDesc actual{};
            gAhbApi.describe(cursorAhb, &actual);
            void* bits = nullptr;
            const int lockRc = gAhbApi.lock(
                cursorAhb, SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, nullptr, &bits
            );
            if (lockRc == 0 && bits != nullptr) {
                const uint32_t stridePx = actual.stride >= static_cast<uint32_t>(cursorWidth)
                    ? actual.stride : static_cast<uint32_t>(cursorWidth);
                auto* dst = reinterpret_cast<uint32_t*>(bits);
                for (int row = 0; row < cursorHeight; ++row) {
                    std::memcpy(
                        dst + static_cast<size_t>(row) * static_cast<size_t>(stridePx),
                        cursorPixels.data() + static_cast<size_t>(row) * static_cast<size_t>(cursorWidth),
                        static_cast<size_t>(cursorWidth) * sizeof(uint32_t)
                    );
                }
                gAhbApi.unlock(cursorAhb, nullptr);
                gScApi.setBuffer(tx, cursorSurfaceControl, cursorAhb, -1);
                if (gScApi.setDataSpace) {
                    gScApi.setDataSpace(tx, cursorSurfaceControl, SNAP_ADATASPACE_SRGB);
                }
                if (gScApi.setBufferTransform) {
                    gScApi.setBufferTransform(tx, cursorSurfaceControl, 0);
                }
                if (gScApi.setBufferTransparency) {
                    gScApi.setBufferTransparency(tx, cursorSurfaceControl, 0 /* TRANSLUCENT */);
                }
                cursorShapeDirty = false;
            } else if (hostErrLogCount < 16u) {
                hostErrLogCount++;
                LOGE("[SNAPVM-QGE] cursor AHardwareBuffer_lock %dx%d failed rc=%d cap_reached=%u",
                     cursorWidth, cursorHeight, lockRc, hostErrLogCount >= 16u ? 1u : 0u);
            }
        }
        const double scaleX = static_cast<double>(std::max(1, dstRight - dstLeft)) / static_cast<double>(qgeFbW);
        const double scaleY = static_cast<double>(std::max(1, dstBottom - dstTop)) / static_cast<double>(qgeFbH);
        const int curDstL = dstLeft + static_cast<int>(std::lround(static_cast<double>(cursorX - cursorHotX) * scaleX));
        const int curDstT = dstTop + static_cast<int>(std::lround(static_cast<double>(cursorY - cursorHotY) * scaleY));
        const int curDstW = std::max(1, static_cast<int>(std::lround(static_cast<double>(cursorWidth) * scaleX)));
        const int curDstH = std::max(1, static_cast<int>(std::lround(static_cast<double>(cursorHeight) * scaleY)));
        ARect curSrcR{};
        ARect curDstR{};
        computeClippedSrcDstRects(
            cursorWidth, cursorHeight,
            curDstL, curDstT, curDstL + curDstW, curDstT + curDstH,
            curSrcR, curDstR
        );
        gScApi.setVisibility(tx, cursorSurfaceControl, 1);
        applySurfaceControlFrameRateLocked(tx, cursorSurfaceControl, qgeCursorFrameRateDirty);
        applySurfaceControlGeometryLocked(tx, cursorSurfaceControl, curSrcR, curDstR, 2 /* above 3D_SC_AHB */);
        cursorLayerVisible = true;
        cursorPosDirty = false;
    }

    void sampleQgeShmLocked(const uint8_t* slotPtr, int w, int h, int strideBytes) {
        if (!slotPtr || w <= 0 || h <= 0 || strideBytes < w * 4) {
            qgeHostSampleNz = 0;
            qgeHostSampleRgb = 0;
            return;
        }
        uint32_t nz = 0;
        uint32_t firstRgb = 0;
        const int stepY = h > 16 ? h / 16 : 1;
        const int stepX = w > 16 ? w / 16 : 1;
        int sampled = 0;
        for (int sy = 0; sy < h && sampled < 256; sy += stepY) {
            const uint8_t* row = slotPtr + (static_cast<size_t>(sy) * static_cast<size_t>(strideBytes));
            for (int sx = 0; sx < w && sampled < 256; sx += stepX) {
                const uint8_t* px = row + (static_cast<size_t>(sx) * 4u);
                const uint32_t rgb = (static_cast<uint32_t>(px[0]) << 16) |
                                     (static_cast<uint32_t>(px[1]) << 8) |
                                     static_cast<uint32_t>(px[2]);
                sampled++;
                if (rgb != 0u) {
                    if (nz == 0u) {
                        firstRgb = rgb;
                    }
                    nz++;
                }
            }
        }
        qgeHostSampleNz = nz;
        qgeHostSampleRgb = firstRgb;
        qgeLastSampledSeq = qgeFrameSeq;
    }

    bool qgeAhbFallbackLogged = false;

    void tripAhbWatchdogLocked(const char* reason) {
        if (qgeAhbAcquireFenceFd >= 0) {
            close(qgeAhbAcquireFenceFd);
            qgeAhbAcquireFenceFd = -1;
        }
        releaseCachedAhbLocked();
        qgeLatestIsAhb = false;
        qgeAhbWatchdogTripped = true;
        releaseSurfaceControlLocked();
        if (!qgeAhbFallbackLogged) {
            qgeAhbFallbackLogged = true;
            qgePendingFallbackReason = reason ? reason : "unknown";
            LOGI("[SNAPVM-QGE] AHB fallback -> 2D-memfd (reason=%s)", qgePendingFallbackReason.c_str());
        }
    }

    bool sendQgePacket(const SnapQgePacket& pkt) {
        std::lock_guard<std::mutex> guard(qgeSendLock);
        const int fd = qgeClientFd;
        if (fd < 0 || !qgeConnected.load()) return false;
        const auto* ptr = reinterpret_cast<const uint8_t*>(&pkt);
        size_t sent = 0;
        while (sent < sizeof(pkt)) {
            const ssize_t n = send(fd, ptr + sent, sizeof(pkt) - sent, MSG_NOSIGNAL);
            if (n < 0) {
                if (errno == EINTR) continue;
                const int err = errno;
                if (qgeSendErrLogCount < 16u) {
                    qgeSendErrLogCount++;
                    LOGE("[SNAPVM-QGE] sendQgePacket(type=%u) failed errno=%d (%s) cap_reached=%u",
                         pkt.type, err, strerror(err), qgeSendErrLogCount >= 16u ? 1u : 0u);
                }
                return false;
            }
            if (n == 0) return false;
            sent += static_cast<size_t>(n);
        }
        return true;
    }

    static bool recvPacketWithOptionalFd(int fd, SnapQgePacket& outPkt, int& outReceivedFd) {
        outReceivedFd = -1;
        auto* dst = reinterpret_cast<uint8_t*>(&outPkt);
        size_t got = 0;
        while (got < sizeof(SnapQgePacket)) {
            struct msghdr msg{};
            struct iovec iov{};
            union {
                char buf[CMSG_SPACE(sizeof(int))];
                struct cmsghdr align;
            } u{};
            iov.iov_base = dst + got;
            iov.iov_len = sizeof(SnapQgePacket) - got;
            msg.msg_iov = &iov;
            msg.msg_iovlen = 1;
            msg.msg_control = u.buf;
            msg.msg_controllen = sizeof(u.buf);

            const ssize_t n = recvmsg(fd, &msg, MSG_CMSG_CLOEXEC);
            if (n < 0) {
                if (errno == EINTR) continue;
                if (outReceivedFd >= 0) { close(outReceivedFd); outReceivedFd = -1; }
                return false;
            }
            if (n == 0) {
                if (outReceivedFd >= 0) { close(outReceivedFd); outReceivedFd = -1; }
                return false;
            }
            for (struct cmsghdr* cmsg = CMSG_FIRSTHDR(&msg); cmsg != nullptr; cmsg = CMSG_NXTHDR(&msg, cmsg)) {
                if (cmsg->cmsg_level == SOL_SOCKET && cmsg->cmsg_type == SCM_RIGHTS &&
                    cmsg->cmsg_len >= CMSG_LEN(sizeof(int))) {
                    int rfd = -1;
                    std::memcpy(&rfd, CMSG_DATA(cmsg), sizeof(int));
                    if (outReceivedFd >= 0) close(outReceivedFd);
                    outReceivedFd = rfd;
                }
            }
            got += static_cast<size_t>(n);
        }
        return true;
    }

    static bool recvExactBytes(int fd, uint8_t* dst, size_t len) {
        size_t got = 0;
        while (got < len) {
            const ssize_t n = recv(fd, dst + got, len - got, 0);
            if (n < 0) {
                if (errno == EINTR) continue;
                return false;
            }
            if (n == 0) {
                return false;
            }
            got += static_cast<size_t>(n);
        }
        return true;
    }

    void qgeServerLoop() {
        /* Elevate SnapQGE frame-receiver loop to THREAD_PRIORITY_URGENT_DISPLAY (-8) for smooth 120 Hz pacing */
        errno = 0;
        if (setpriority(PRIO_PROCESS, 0, -8) == 0) {
            LOGI("[SNAPVM-QGE] receiver thread priority elevated to THREAD_PRIORITY_URGENT_DISPLAY (nice=-8)");
        } else {
            LOGI("[SNAPVM-QGE] receiver thread priority unchanged (errno=%d)", errno);
        }
        gAhbApi.initOnce();
        gScApi.initOnce();
        while (qgeRunning.load()) {
            const int lfd = qgeListenFd;
            if (lfd < 0) break;
            struct pollfd pfd{lfd, POLLIN, 0};
            const int pr = poll(&pfd, 1, 150);
            if (pr <= 0) continue;
            int cfd = accept(lfd, nullptr, nullptr);
            if (cfd < 0) continue;
            {
                std::lock_guard<std::mutex> sg(qgeSendLock);
                qgeClientFd = cfd;
                qgeConnected.store(true);
            }
            LOGI("[SNAPVM-QGE] host accepted QEMU display client fd=%d", cfd);

            while (qgeRunning.load()) {
                SnapQgePacket pkt{};
                int rfd = -1;
                if (!recvPacketWithOptionalFd(cfd, pkt, rfd)) {
                    break;
                }
                if (pkt.magic != SNAPQGE_MAGIC) {
                    if (rfd >= 0) close(rfd);
                    continue;
                }
                if (pkt.type == SNAPQGE_MSG_SHM_INIT && rfd >= 0) {
                    const int w = pkt.a;
                    const int h = pkt.b;
                    const int stride = pkt.c;
                    const size_t slotBytes = static_cast<size_t>(std::max(0, pkt.d));
                    const size_t totalBytes = slotBytes * 2u;
                    if (w > 0 && h > 0 && w <= 8192 && h <= 8192 && stride >= w * 4 &&
                        totalBytes > 0 && totalBytes <= (512ULL * 1024ULL * 1024ULL) &&
                        snapvm::ipc::validateFdMinSize(rfd, totalBytes)) {
                        void* mapped = mmap(nullptr, totalBytes, PROT_READ, MAP_SHARED, rfd, 0);
                        if (mapped != MAP_FAILED) {
                            std::lock_guard<std::mutex> g(lock);
                            if (qgeShmPtr && qgeShmTotalBytes > 0) munmap(qgeShmPtr, qgeShmTotalBytes);
                            if (qgeShmFd >= 0) close(qgeShmFd);
                            qgeShmFd = rfd;
                            qgeShmPtr = reinterpret_cast<uint8_t*>(mapped);
                            qgeShmTotalBytes = totalBytes;
                            qgeShmSlotBytes = slotBytes;
                            qgeShmW = w;
                            qgeShmH = h;
                            qgeShmStride = stride;
                            qgeFbW = w;
                            qgeFbH = h;
                            qgeLatestIsAhb = false;
                            qgeHostSampleNz = 0;
                            qgeHostSampleRgb = 0;
                            qgeLastSampledSeq = 0;
                            if (qgeAhbAcquireFenceFd >= 0) {
                                close(qgeAhbAcquireFenceFd);
                                qgeAhbAcquireFenceFd = -1;
                            }
                            LOGI("[SNAPVM-QGE] host mapped 2x memfd %dx%d stride=%d", w, h, stride);
                            rfd = -1;
                        } else {
                            const int err = errno;
                            LOGE("[SNAPVM-QGE] host mmap(memfd %zu bytes) failed errno=%d (%s)",
                                 totalBytes, err, strerror(err));
                        }
                    }
                    if (rfd >= 0) close(rfd);
                } else if (pkt.type == SNAPQGE_MSG_SHM_FRAME) {
                    if (rfd >= 0) close(rfd);
                    std::lock_guard<std::mutex> g(lock);
                    if (qgeShmPtr && pkt.a == qgeShmW && pkt.b == qgeShmH && (pkt.d == 0 || pkt.d == 1)) {
                        qgeLatestSlot = pkt.d;
                        qgeFbW = pkt.a;
                        qgeFbH = pkt.b;
                        qgeLatestIsAhb = false;
                        if (qgeAhbAcquireFenceFd >= 0) {
                            close(qgeAhbAcquireFenceFd);
                            qgeAhbAcquireFenceFd = -1;
                        }
                        qgeFrameSeq = pkt.seq;
                        qgeShmFramesRecv++;
                        if (qgeHostSampleNz == 0u || (qgeShmFramesRecv % 30u) == 1u) {
                            const uint8_t* slotPtr =
                                qgeShmPtr + (static_cast<size_t>(qgeLatestSlot) * qgeShmSlotBytes);
                            sampleQgeShmLocked(slotPtr, qgeShmW, qgeShmH, qgeShmStride);
                        }
                    }
                } else if (pkt.type == SNAPQGE_MSG_AHB_FRAME) {
                    const int slot = pkt.d;
                    const bool hasHandle = (pkt.flags & SNAPQGE_AHB_FLAG_HANDLE_ATTACHED) != 0u;
                    const bool hasFence = (pkt.flags & SNAPQGE_AHB_FLAG_FENCE_ATTACHED) != 0u;
                    int incomingFenceFd = (hasFence && rfd >= 0) ? rfd : -1;
                    if (!hasFence && rfd >= 0) {
                        close(rfd);
                    }
                    rfd = -1;
                    SnapAHardwareBuffer* incoming = nullptr;
                    if (hasHandle) {
                        if (gAhbApi.recvHandleFromUnixSocket) {
                            const int recvRc = gAhbApi.recvHandleFromUnixSocket(cfd, &incoming);
                            if (recvRc != 0) {
                                const int err = errno;
                                LOGE("[SNAPVM-QGE] AHardwareBuffer_recvHandleFromUnixSocket failed rc=%d errno=%d (%s)",
                                     recvRc, err, strerror(err));
                                incoming = nullptr;
                            }
                        } else {
                            LOGE("[SNAPVM-QGE] AHardwareBuffer_recvHandleFromUnixSocket unavailable (dlsym returned NULL)");
                            incoming = nullptr;
                        }
                    }
                    std::lock_guard<std::mutex> g(lock);
                    if (!qgeAhbEnabled || qgeAhbWatchdogTripped) {
                        if (incoming && gAhbApi.release) {
                            gAhbApi.release(incoming);
                        }
                        if (incomingFenceFd >= 0) {
                            close(incomingFenceFd);
                        }
                    } else if (slot < 0 || slot >= SNAPQGE_AHB_SLOTS) {
                        if (incoming && gAhbApi.release) {
                            gAhbApi.release(incoming);
                        }
                        if (incomingFenceFd >= 0) {
                            close(incomingFenceFd);
                        }
                        tripAhbWatchdogLocked("invalid_ahb_slot");
                    } else {
                        if (hasHandle) {
                            if (incoming == nullptr) {
                                if (incomingFenceFd >= 0) {
                                    close(incomingFenceFd);
                                    incomingFenceFd = -1;
                                }
                                tripAhbWatchdogLocked("ahb_recv_handle_failed");
                                continue;
                            }
                            if (gAhbApi.describe) {
                                SnapAHardwareBufferDesc desc{};
                                gAhbApi.describe(incoming, &desc);
                                if (desc.width == 0 || desc.height == 0 ||
                                    desc.width > 8192 || desc.height > 8192 ||
                                    !isSupportedAhbDisplayFormat(desc.format)) {
                                    if (gAhbApi.release) gAhbApi.release(incoming);
                                    if (incomingFenceFd >= 0) {
                                        close(incomingFenceFd);
                                        incomingFenceFd = -1;
                                    }
                                    tripAhbWatchdogLocked("unsupported_ahb_format");
                                    continue;
                                }
                            }
                            if (qgeAhbSlots[slot] && gAhbApi.release) {
                                gAhbApi.release(qgeAhbSlots[slot]);
                            }
                            qgeAhbSlots[slot] = incoming;
                        }
                        if (qgeAhbSlots[slot] != nullptr && pkt.a > 0 && pkt.b > 0) {
                            setCachedAhbLocked(qgeAhbSlots[slot], pkt.a, pkt.b, pkt.seq);
                            if (window == nullptr) {
                                // App backgrounded: drain incoming AHB & close fence FDs immediately without touching any surface.
                                if (incomingFenceFd >= 0) {
                                    close(incomingFenceFd);
                                    incomingFenceFd = -1;
                                }
                                if (qgeAhbAcquireFenceFd >= 0) {
                                    close(qgeAhbAcquireFenceFd);
                                    qgeAhbAcquireFenceFd = -1;
                                }
                            } else {
                                if (qgeAhbAcquireFenceFd >= 0) {
                                    close(qgeAhbAcquireFenceFd);
                                }
                                qgeAhbAcquireFenceFd = incomingFenceFd;
                                incomingFenceFd = -1;
                            }
                            qgeLatestAhbSlot = slot;
                            qgeFbW = pkt.a;
                            qgeFbH = pkt.b;
                            qgeLatestIsAhb = true;
                            qgeFrameSeq = pkt.seq;
                            qgeAhbFramesRecv++;
                            qgeLastAhbRecvNs = snapHostNowNs();
                            perfRecvFrames++;
                            if (perfWindowStartNs == 0u) {
                                perfWindowStartNs = qgeLastAhbRecvNs;
                            }
                        } else if (incomingFenceFd >= 0) {
                            close(incomingFenceFd);
                        }
                    }
                } else if (pkt.type == SNAPQGE_MSG_CURSOR_SHAPE) {
                    if (rfd >= 0) {
                        close(rfd);
                        rfd = -1;
                    }
                    const int cw = pkt.a;
                    const int ch = pkt.b;
                    const int hotX = pkt.c;
                    const int hotY = pkt.d;
                    const int payloadBytes = pkt.e;
                    if (cw == 0 || ch == 0 || payloadBytes == 0) {
                        std::lock_guard<std::mutex> g(lock);
                        cursorPixels.clear();
                        cursorWidth = 0;
                        cursorHeight = 0;
                        cursorHotX = 0;
                        cursorHotY = 0;
                        cursorShapeDirty = true;
                    } else if (cw > 0 && ch > 0 &&
                               cw <= SNAPQGE_MAX_CURSOR_DIM && ch <= SNAPQGE_MAX_CURSOR_DIM &&
                               payloadBytes == cw * ch * 4) {
                        std::vector<uint32_t> tmp(static_cast<size_t>(cw) * static_cast<size_t>(ch));
                        if (!recvExactBytes(cfd, reinterpret_cast<uint8_t*>(tmp.data()), static_cast<size_t>(payloadBytes))) {
                            break;
                        }
                        std::lock_guard<std::mutex> g(lock);
                        cursorPixels = std::move(tmp);
                        cursorWidth = cw;
                        cursorHeight = ch;
                        cursorHotX = hotX;
                        cursorHotY = hotY;
                        cursorShapeDirty = true;
                    } else if (payloadBytes > 0) {
                        LOGE("[SNAPVM-QGE] invalid cursor shape dims=%dx%d bytes=%d — resetting stream",
                             cw, ch, payloadBytes);
                        break;
                    }
                } else if (pkt.type == SNAPQGE_MSG_CURSOR_POS) {
                    if (rfd >= 0) {
                        close(rfd);
                        rfd = -1;
                    }
                    std::lock_guard<std::mutex> g(lock);
                    cursorX = pkt.a;
                    cursorY = pkt.b;
                    cursorVisible = (pkt.c != 0);
                    cursorPosDirty = true;
                } else if (rfd >= 0) {
                    close(rfd);
                }
            }

            {
                std::lock_guard<std::mutex> sg(qgeSendLock);
                qgeConnected.store(false);
                if (qgeClientFd >= 0) {
                    close(qgeClientFd);
                    qgeClientFd = -1;
                }
            }
            LOGI("[SNAPVM-QGE] QEMU display client disconnected");
        }
    }

    void stopQgeServer() {
        qgeRunning.store(false);
        qgeConnected.store(false);
        {
            std::lock_guard<std::mutex> sg(qgeSendLock);
            if (qgeClientFd >= 0) {
                shutdown(qgeClientFd, SHUT_RDWR);
                close(qgeClientFd);
                qgeClientFd = -1;
            }
        }
        if (qgeListenFd >= 0) {
            shutdown(qgeListenFd, SHUT_RDWR);
            close(qgeListenFd);
            qgeListenFd = -1;
        }
        if (qgeThread.joinable()) {
            qgeThread.join();
        }
        if (!qgeSockPath.empty()) {
            unlink(qgeSockPath.c_str());
            qgeSockPath.clear();
        }
        std::lock_guard<std::mutex> g(lock);
        releaseSurfaceControlLocked();
        releaseQgeBuffersLocked();
        qgeFbW = 0;
        qgeFbH = 0;
        qgeFrameSeq = 0;
        qgePresentedSeq = 0;
        qgeShmFramesRecv = 0;
        qgeAhbFramesRecv = 0;
        qgeHostSampleNz = 0;
        qgeHostSampleRgb = 0;
        qgeLastSampledSeq = 0;
        qgePresentMode = 0;
        qgeLastHostErr = 0;
        qgeSavedRestoreDstL = 0;
        qgeSavedRestoreDstT = 0;
        qgeSavedRestoreDstR = 0;
        qgeSavedRestoreDstB = 0;
    }

    int copyLatestQgeShmToBitmapLocked(JNIEnv* env, jobject bitmap, bool forceCopy, jint outInfo[6]) {
        if (!env || !bitmap || !qgeShmPtr || qgeShmW <= 0 || qgeShmH <= 0 || qgeFrameSeq == 0) {
            return 0;
        }
        if (qgeLatestIsAhb && qgeAhbEnabled && !qgeAhbWatchdogTripped) {
            return 0;
        }
        if (!forceCopy && qgeFrameSeq == qgePresentedSeq) {
            return 0;
        }
        AndroidBitmapInfo info{};
        const int infoRc = AndroidBitmap_getInfo(env, bitmap, &info);
        if (infoRc != ANDROID_BITMAP_RESULT_SUCCESS) {
            qgeLastHostErr = infoRc;
            return 0;
        }
        if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
            static_cast<int>(info.width) < qgeShmW ||
            static_cast<int>(info.height) < qgeShmH) {
            qgeLastHostErr = -EINVAL;
            return 0;
        }
        void* dstPixels = nullptr;
        const int lockRc = AndroidBitmap_lockPixels(env, bitmap, &dstPixels);
        if (lockRc != ANDROID_BITMAP_RESULT_SUCCESS || !dstPixels) {
            qgeLastHostErr = lockRc;
            return 0;
        }
        const uint8_t* slotPtr =
            qgeShmPtr + (static_cast<size_t>(qgeLatestSlot) * qgeShmSlotBytes);
        auto* dstBytes = reinterpret_cast<uint8_t*>(dstPixels);
        const size_t rowCopyBytes = static_cast<size_t>(qgeShmW) * 4u;
        const size_t dstStride = static_cast<size_t>(info.stride);
        const size_t srcStride = static_cast<size_t>(qgeShmStride);
        if (dstStride == srcStride && srcStride == rowCopyBytes) {
            std::memcpy(dstBytes, slotPtr, rowCopyBytes * static_cast<size_t>(qgeShmH));
        } else {
            for (int row = 0; row < qgeShmH; ++row) {
                std::memcpy(
                    dstBytes + (static_cast<size_t>(row) * dstStride),
                    slotPtr + (static_cast<size_t>(row) * srcStride),
                    rowCopyBytes
                );
            }
        }
        compositeCursorLocked(
            reinterpret_cast<uint32_t*>(dstPixels),
            static_cast<int>(info.stride / 4u),
            qgeShmW,
            qgeShmH
        );
        AndroidBitmap_unlockPixels(env, bitmap);

        if (qgeHostSampleNz == 0u || (qgeLastSampledSeq != qgeFrameSeq && (qgeFrameSeq & 31u) == 0u)) {
            sampleQgeShmLocked(slotPtr, qgeShmW, qgeShmH, qgeShmStride);
        }
        if (surfaceControl) {
            releaseSurfaceControlLocked();
        }
        qgePresentedSeq = qgeFrameSeq;
        qgePresentMode = 1; /* 2D_BITMAP_HW via SurfaceView lockHardwareCanvas */
        qgeLastHostErr = 0;
        if (outInfo) {
            outInfo[0] = qgeShmW;
            outInfo[1] = qgeShmH;
            outInfo[2] = static_cast<jint>(qgePresentedSeq);
            outInfo[3] = static_cast<jint>(qgeHostSampleNz);
            outInfo[4] = static_cast<jint>(qgeHostSampleRgb);
            outInfo[5] = qgePresentMode;
        }
        return static_cast<int>(qgePresentedSeq);
    }

    int presentPendingQgeLocked(int dstLeft, int dstTop, int dstRight, int dstBottom, bool forceReapply = false) {
        const bool geomChanged =
            dstLeft != qgeLastDstL || dstTop != qgeLastDstT ||
            dstRight != qgeLastDstR || dstBottom != qgeLastDstB;
        const bool ahbActive = (qgeLatestIsAhb && qgeAhbEnabled && !qgeAhbWatchdogTripped);
        const bool cursorOnlyUpdate = (ahbActive && (cursorShapeDirty || cursorPosDirty));
        if (!window || qgeFrameSeq == 0 ||
            (!forceReapply && qgeFrameSeq == qgePresentedSeq && !geomChanged && !cursorOnlyUpdate)) {
            return 0;
        }
        if (!forceReapply && qgeFrameSeq == qgePresentedSeq && !geomChanged && cursorOnlyUpdate) {
            gScApi.initOnce();
            if (gScApi.ready && surfaceControl) {
                SnapASurfaceTransaction* tx = gScApi.createTx();
                if (tx) {
                    applySurfaceControlFrameRateLocked(tx, surfaceControl, qgeSurfaceFrameRateDirty);
                    updateAhbCursorOverlayLocked(tx, dstLeft, dstTop, dstRight, dstBottom, true);
                    gScApi.applyTx(tx);
                    gScApi.deleteTx(tx);
                    perfCursorOnlyCommits++;
                    maybeEmitHostPerfWindowLocked(snapHostNowNs());
                }
            } else {
                cursorShapeDirty = false;
                cursorPosDirty = false;
            }
            return 0;
        }
        if (qgeLatestIsAhb && qgeAhbEnabled && !qgeAhbWatchdogTripped) {
            SnapAHardwareBuffer* slotAhb =
                (qgeLatestAhbSlot >= 0 && qgeLatestAhbSlot < SNAPQGE_AHB_SLOTS)
                    ? qgeAhbSlots[qgeLatestAhbSlot]
                    : nullptr;
            SnapAHardwareBuffer* ahb = forceReapply
                ? (cachedAhb ? cachedAhb : slotAhb)
                : (slotAhb ? slotAhb : cachedAhb);
            if (ahb != nullptr) {
                int acquireFenceFd = -1;
                if (forceReapply) {
                    // Cached AHB replay MUST ALWAYS pass fenceFd = -1 (never re-pass a consumed/closed or stale background FD).
                    if (qgeAhbAcquireFenceFd >= 0) {
                        close(qgeAhbAcquireFenceFd);
                        qgeAhbAcquireFenceFd = -1;
                    }
                    acquireFenceFd = -1;
                } else {
                    acquireFenceFd = qgeAhbAcquireFenceFd;
                    qgeAhbAcquireFenceFd = -1;
                }

                bool ahbHealthy = true;
                if (gAhbApi.describe) {
                    SnapAHardwareBufferDesc desc{};
                    gAhbApi.describe(ahb, &desc);
                    if (desc.width == 0 || desc.height == 0 || !isSupportedAhbDisplayFormat(desc.format)) {
                        ahbHealthy = false;
                        LOGE("[SNAPVM-QGE] 3D_SC_AHB stage=describe_ahb failed (%ux%u fmt=%u)",
                             desc.width, desc.height, desc.format);
                        if (acquireFenceFd >= 0) { close(acquireFenceFd); acquireFenceFd = -1; }
                        tripAhbWatchdogLocked("unsupported_ahb_format");
                    }
                }
                if (ahbHealthy && acquireFenceFd >= 0) {
                    struct pollfd fp{acquireFenceFd, POLLIN, 0};
                    int pr = -1;
                    do {
                        pr = poll(&fp, 1, 0);
                    } while (pr < 0 && errno == EINTR);
                    if (pr < 0 || (fp.revents & (POLLERR | POLLNVAL)) != 0) {
                        ahbHealthy = false;
                        LOGE("[SNAPVM-QGE] 3D_SC_AHB stage=poll_acquire_fence failed pr=%d revents=0x%x",
                             pr, fp.revents);
                        close(acquireFenceFd);
                        acquireFenceFd = -1;
                        tripAhbWatchdogLocked("invalid_acquire_fence");
                    }
                }
                if (ahbHealthy && (qgeFbW <= 0 || qgeFbH <= 0)) {
                    ahbHealthy = false;
                    LOGE("[SNAPVM-QGE] 3D_SC_AHB stage=validate_fb_dims failed (%dx%d)", qgeFbW, qgeFbH);
                    if (acquireFenceFd >= 0) { close(acquireFenceFd); acquireFenceFd = -1; }
                    tripAhbWatchdogLocked("invalid_ahb_fb_dims");
                }
                if (ahbHealthy && windowConsumerMode == WindowConsumerMode::ANW_2D) {
                    ahbHealthy = false;
                    LOGE("[SNAPVM-QGE] 3D_SC_AHB stage=consumer_conflict (ANW_2D active on same ANativeWindow) — falling back to 2D-memfd");
                    if (acquireFenceFd >= 0) { close(acquireFenceFd); acquireFenceFd = -1; }
                    tripAhbWatchdogLocked("surface_consumer_conflict");
                }
                if (ahbHealthy) {
                    gScApi.initOnce();
                    if (gScApi.ready) {
                        if (forceReapply && surfaceControl) {
                            // Cleanly tear down any stale/hidden ASurfaceControl on resume_reapply so
                            // SurfaceFlinger always latches the cached AHB onto a fresh child layer.
                            releaseCursorSurfaceControlLocked();
                            releaseSurfaceControlLocked();
                        }
                        if (!surfaceControl) {
                            surfaceControl = gScApi.createFromWindow(window, "SnapQGE");
                            if (!surfaceControl) {
                                LOGE("[SNAPVM-QGE] 3D_SC_AHB stage=createFromWindow(SnapQGE) failed (window=%p)", window);
                                if (acquireFenceFd >= 0) { close(acquireFenceFd); acquireFenceFd = -1; }
                                tripAhbWatchdogLocked("surface_control_create_failed");
                                ahbHealthy = false;
                            } else {
                                windowConsumerMode = WindowConsumerMode::SC_3D;
                                qgeSurfaceFrameRateDirty = true;
                                // Brand-new parent SurfaceControl: recreate cursor child & commit full shape/pos in same tx
                                releaseCursorSurfaceControlLocked();
                                cursorShapeDirty = !cursorPixels.empty();
                                cursorPosDirty = cursorVisible && !cursorPixels.empty();
                            }
                        }
                        if (ahbHealthy && surfaceControl) {
                            bool acquiredTempRef = false;
                            if (gAhbApi.acquire && gAhbApi.release) {
                                gAhbApi.acquire(ahb);
                                acquiredTempRef = true;
                            }
                            if (forceReapply) {
                                cursorShapeDirty = !cursorPixels.empty();
                                cursorPosDirty = cursorVisible && !cursorPixels.empty();
                                qgeSurfaceFrameRateDirty = true;
                                qgeCursorFrameRateDirty = true;
                            }
                            const uint64_t txStartNs = snapHostNowNs();
                            SnapASurfaceTransaction* tx = gScApi.createTx();
                            if (tx) {
                                ARect srcR{};
                                ARect dstR{};
                                computeClippedSrcDstRects(
                                    qgeFbW, qgeFbH, dstLeft, dstTop, dstRight, dstBottom,
                                    srcR, dstR
                                );
                                gScApi.setVisibility(tx, surfaceControl, 1);
                                if (gScApi.setBufferTransparency) {
                                    gScApi.setBufferTransparency(tx, surfaceControl, 2 /* OPAQUE */);
                                }
                                applySurfaceControlFrameRateLocked(tx, surfaceControl, qgeSurfaceFrameRateDirty);
                                /* ASurfaceTransaction_setBuffer takes ownership of acquireFenceFd (-1 on cached resume replay) */
                                if (forceReapply) {
                                    acquireFenceFd = -1;
                                }
                                gScApi.setBuffer(tx, surfaceControl, ahb, acquireFenceFd);
                                acquireFenceFd = -1;
                                if (gScApi.setDataSpace) {
                                    gScApi.setDataSpace(tx, surfaceControl, SNAP_ADATASPACE_SRGB);
                                }
                                if (gScApi.setBufferTransform) {
                                    gScApi.setBufferTransform(tx, surfaceControl, 0);
                                }
                                applySurfaceControlGeometryLocked(tx, surfaceControl, srcR, dstR, 1);
                                updateAhbCursorOverlayLocked(tx, dstLeft, dstTop, dstRight, dstBottom, true);
                                gScApi.applyTx(tx);
                                gScApi.deleteTx(tx);
                                const uint64_t txEndNs = snapHostNowNs();
                                if (!forceReapply && txEndNs > 0u) {
                                    const uint64_t txDurNs = (txEndNs > txStartNs && txStartNs > 0u) ? (txEndNs - txStartNs) : 0u;
                                    const uint64_t qDurNs = (qgeLastAhbRecvNs > 0u && txEndNs > qgeLastAhbRecvNs)
                                        ? (txEndNs - qgeLastAhbRecvNs) : 0u;
                                    perfCommitFrames++;
                                    perfCommitTxSumNs += txDurNs;
                                    if (txDurNs > perfCommitTxMaxNs) perfCommitTxMaxNs = txDurNs;
                                    perfRecvToCommitSumNs += qDurNs;
                                    if (qDurNs > perfRecvToCommitMaxNs) perfRecvToCommitMaxNs = qDurNs;
                                    maybeEmitHostPerfWindowLocked(txEndNs);
                                }
                                if (acquiredTempRef) {
                                    gAhbApi.release(ahb);
                                }
                                qgePresentedSeq = qgeFrameSeq;
                                qgePresentMode = 4; /* 3D_SC_AHB */
                                qgeLastHostErr = 0;
                                qgeLastDstL = dstLeft;
                                qgeLastDstT = dstTop;
                                qgeLastDstR = dstRight;
                                qgeLastDstB = dstBottom;
                                qgeSavedRestoreDstL = dstLeft;
                                qgeSavedRestoreDstT = dstTop;
                                qgeSavedRestoreDstR = dstRight;
                                qgeSavedRestoreDstB = dstBottom;
                                return static_cast<int>(qgePresentedSeq);
                            } else {
                                if (acquiredTempRef) {
                                    gAhbApi.release(ahb);
                                }
                                LOGE("[SNAPVM-QGE] 3D_SC_AHB ASurfaceTransaction_create failed stage=createTx (surfaceControl=%p)", surfaceControl);
                                if (acquireFenceFd >= 0) { close(acquireFenceFd); acquireFenceFd = -1; }
                                tripAhbWatchdogLocked("surface_tx_create_failed");
                                ahbHealthy = false;
                            }
                        }
                    }
                }
                // Fallback for API < 29: wait on GPU acquire fence, lock AHardwareBuffer, and blit
                if (ahbHealthy && gAhbApi.ready) {
                    if (acquireFenceFd >= 0) {
                        struct pollfd fp{acquireFenceFd, POLLIN, 0};
                        (void)poll(&fp, 1, 50);
                        close(acquireFenceFd);
                        acquireFenceFd = -1;
                    }
                    SnapAHardwareBufferDesc desc{};
                    gAhbApi.describe(ahb, &desc);
                    void* bits = nullptr;
                    const int lockRc = gAhbApi.lock(ahb, (3ULL << 0), -1, nullptr, &bits);
                    if (lockRc == 0 && bits != nullptr) {
                        presentRgbaLocked(
                            reinterpret_cast<const uint8_t*>(bits),
                            static_cast<int>(desc.width),
                            static_cast<int>(desc.height),
                            static_cast<int>(desc.stride) * 4
                        );
                        gAhbApi.unlock(ahb, nullptr);
                        qgePresentedSeq = qgeFrameSeq;
                        qgeLastDstL = dstLeft;
                        qgeLastDstT = dstTop;
                        qgeLastDstR = dstRight;
                        qgeLastDstB = dstBottom;
                        return static_cast<int>(qgePresentedSeq);
                    } else {
                        LOGE("[SNAPVM-QGE] AHardwareBuffer_lock fallback failed rc=%d", lockRc);
                    }
                }
                if (acquireFenceFd >= 0) {
                    close(acquireFenceFd);
                    acquireFenceFd = -1;
                }
                if (!qgeAhbWatchdogTripped) {
                    tripAhbWatchdogLocked("surface_transaction_unavailable");
                }
                /* Fall through directly to 2D memfd so the user never sees a black frame */
            }
        }
        // 2D / SeaBIOS / VGA / WDDM cpu-shadow memfd zero-copy path
        if (qgeShmPtr != nullptr && qgeShmW > 0 && qgeShmH > 0) {
            const uint8_t* slotPtr = qgeShmPtr + (static_cast<size_t>(qgeLatestSlot) * qgeShmSlotBytes);
            // Present 2D-memfd at exact aspect-fitted / zoomed dstRect via ASurfaceControl + triple-buffered AHB
            // so visual bounds match TouchInputCalibration 1:1 (no 4:3-stretched-to-20:9 Direct Touch drift).
            gScApi.initOnce();
            gAhbApi.initOnce();
            if (!qge2dScDisabled && windowConsumerMode != WindowConsumerMode::ANW_2D &&
                gScApi.ready && gAhbApi.ready && ensureQge2dAhbRingLocked(qgeShmW, qgeShmH)) {
                SnapAHardwareBuffer* dstAhb = qge2dAhb[qge2dAhbNext];
                qge2dAhbNext = (qge2dAhbNext + 1) % SNAPQGE_2D_AHB_RING;
                SnapAHardwareBufferDesc desc{};
                gAhbApi.describe(dstAhb, &desc);
                void* bits = nullptr;
                const int lockRc = gAhbApi.lock(dstAhb, SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, nullptr, &bits);
                if (lockRc == 0 && bits != nullptr) {
                    auto* dstBytes = reinterpret_cast<uint8_t*>(bits);
                    const int dstStrideBytes = static_cast<int>(desc.stride) * 4;
                    const int copyRows = std::min(qgeShmH, static_cast<int>(desc.height));
                    const int copyColsBytes = std::min(qgeShmW, static_cast<int>(desc.width)) * 4;
                    for (int row = 0; row < copyRows; ++row) {
                        std::memcpy(
                            dstBytes + (static_cast<size_t>(row) * static_cast<size_t>(dstStrideBytes)),
                            slotPtr + (static_cast<size_t>(row) * static_cast<size_t>(qgeShmStride)),
                            static_cast<size_t>(copyColsBytes)
                        );
                    }
                    compositeCursorLocked(
                        reinterpret_cast<uint32_t*>(bits),
                        static_cast<int>(desc.stride),
                        static_cast<int>(desc.width),
                        static_cast<int>(desc.height)
                    );
                    int unlockFence = -1;
                    gAhbApi.unlock(dstAhb, &unlockFence);
                    if (!surfaceControl) {
                        surfaceControl = gScApi.createFromWindow(window, "SnapQGE");
                        if (surfaceControl) {
                            windowConsumerMode = WindowConsumerMode::SC_3D;
                        }
                    }
                    if (surfaceControl) {
                        SnapASurfaceTransaction* tx = gScApi.createTx();
                        if (tx) {
                            ARect srcR{};
                            ARect dstR{};
                            computeClippedSrcDstRects(
                                qgeShmW, qgeShmH, dstLeft, dstTop, dstRight, dstBottom,
                                srcR, dstR
                            );
                            gScApi.setVisibility(tx, surfaceControl, 1);
                            if (gScApi.setBufferTransparency) {
                                gScApi.setBufferTransparency(tx, surfaceControl, 2 /* OPAQUE */);
                            }
                            gScApi.setBuffer(tx, surfaceControl, dstAhb, unlockFence);
                            unlockFence = -1;
                            if (gScApi.setDataSpace) {
                                gScApi.setDataSpace(tx, surfaceControl, SNAP_ADATASPACE_SRGB);
                            }
                            if (gScApi.setBufferTransform) {
                                gScApi.setBufferTransform(tx, surfaceControl, 0);
                            }
                            applySurfaceControlGeometryLocked(tx, surfaceControl, srcR, dstR, 1);
                            updateAhbCursorOverlayLocked(tx, dstLeft, dstTop, dstRight, dstBottom, false);
                            gScApi.applyTx(tx);
                            gScApi.deleteTx(tx);
                            qgePresentedSeq = qgeFrameSeq;
                            qgePresentMode = 2; /* 2D_SC_AHB */
                            qgeLastHostErr = 0;
                            qgeLastDstL = dstLeft;
                            qgeLastDstT = dstTop;
                            qgeLastDstR = dstRight;
                            qgeLastDstB = dstBottom;
                            qgeSavedRestoreDstL = dstLeft;
                            qgeSavedRestoreDstT = dstTop;
                            qgeSavedRestoreDstR = dstRight;
                            qgeSavedRestoreDstB = dstBottom;
                            return static_cast<int>(qgePresentedSeq);
                        } else {
                            if (unlockFence >= 0) close(unlockFence);
                            qge2dScDisabled = true;
                            qgeLastHostErr = -ENOMEM;
                            LOGE("[SNAPVM-QGE] 2D-memfd stage=createTx failed — falling back to ANativeWindow");
                        }
                    } else {
                        if (unlockFence >= 0) close(unlockFence);
                        qge2dScDisabled = true;
                        qgeLastHostErr = -ENODEV;
                        LOGE("[SNAPVM-QGE] 2D-memfd stage=createFromWindow failed — falling back to ANativeWindow");
                    }
                } else {
                    qgeLastHostErr = lockRc;
                    if (hostErrLogCount < 16u) {
                        hostErrLogCount++;
                        LOGE("[SNAPVM-QGE] 2D-memfd AHardwareBuffer_lock failed rc=%d cap_reached=%u",
                             lockRc, hostErrLogCount >= 16u ? 1u : 0u);
                    }
                }
            }
            if (surfaceControl) {
                releaseSurfaceControlLocked();
            }
            if (presentRgbaLocked(slotPtr, qgeShmW, qgeShmH, qgeShmStride)) {
                qgePresentedSeq = qgeFrameSeq;
                qgePresentMode = 3; /* 2D_ANW */
                qgeLastHostErr = 0;
                qgeLastDstL = dstLeft;
                qgeLastDstT = dstTop;
                qgeLastDstR = dstRight;
                qgeLastDstB = dstBottom;
                qgeSavedRestoreDstL = dstLeft;
                qgeSavedRestoreDstT = dstTop;
                qgeSavedRestoreDstR = dstRight;
                qgeSavedRestoreDstB = dstBottom;
                return static_cast<int>(qgePresentedSeq);
            }
            qgeLastHostErr = -EIO;
        }
        return 0;
    }

    bool restoreLastFrameOnSurfaceAttachLocked() {
        if (!window || qgeFrameSeq == 0) return false;
        const bool hasAhb =
            qgeLatestIsAhb && qgeAhbEnabled && !qgeAhbWatchdogTripped &&
            (cachedAhb != nullptr ||
             (qgeLatestAhbSlot >= 0 && qgeLatestAhbSlot < SNAPQGE_AHB_SLOTS &&
              qgeAhbSlots[qgeLatestAhbSlot] != nullptr));
        const bool hasShm = (qgeShmPtr != nullptr && qgeShmW > 0 && qgeShmH > 0);
        if (!hasAhb && !hasShm) return false;
        const bool hasSavedViewport =
            qgeSavedRestoreDstR > qgeSavedRestoreDstL &&
            qgeSavedRestoreDstB > qgeSavedRestoreDstT;
        const int restoreL = hasSavedViewport ? qgeSavedRestoreDstL : 0;
        const int restoreT = hasSavedViewport ? qgeSavedRestoreDstT : 0;
        const int restoreR = hasSavedViewport ? qgeSavedRestoreDstR : std::max(1, width);
        const int restoreB = hasSavedViewport ? qgeSavedRestoreDstB : std::max(1, height);
        const int restoredSeq = presentPendingQgeLocked(restoreL, restoreT, restoreR, restoreB, true);
        if (restoredSeq > 0) {
            if (hasAhb && qgePresentMode == 4) {
                LOGI("[SNAPVM-QGE] Restored 3D_SC_AHB frame seq=%d cursor=%d on surface re-entry dst=(%d,%d,%d,%d)",
                     restoredSeq,
                     (cursorVisible && !cursorPixels.empty()) ? 1 : 0,
                     restoreL, restoreT, restoreR, restoreB);
            } else {
                LOGI("[SNAPVM-QGE] Restored 2D-memfd frame seq=%d mode=%d on surface re-entry dst=(%d,%d,%d,%d)",
                     restoredSeq,
                     qgePresentMode,
                     restoreL, restoreT, restoreR, restoreB);
            }
            return true;
        }
        return false;
    }

    void ensureAhbLocked(int w, int h) {
        gAhbApi.initOnce();
        if (!gAhbApi.ready || w <= 0 || h <= 0) return;
        if (stagingAhb) {
            SnapAHardwareBufferDesc desc{};
            gAhbApi.describe(stagingAhb, &desc);
            if (static_cast<int>(desc.width) == w && static_cast<int>(desc.height) == h) {
                return;
            }
            releaseAhbLocked();
        }
        SnapAHardwareBufferDesc req{};
        req.width = static_cast<uint32_t>(w);
        req.height = static_cast<uint32_t>(h);
        req.layers = 1;
        req.format = SNAP_AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM;
        req.usage = SNAP_AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | SNAP_AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
        SnapAHardwareBuffer* allocated = nullptr;
        if (gAhbApi.allocate(&req, &allocated) == 0 && allocated != nullptr) {
            stagingAhb = allocated;
        }
    }

    void compositeCursorLocked(uint32_t* dstRgba, int dstStridePixels, int dstW, int dstH) {
        if (!cursorVisible || cursorWidth <= 0 || cursorHeight <= 0 || cursorPixels.empty()) return;
        const int drawX = cursorX - cursorHotX;
        const int drawY = cursorY - cursorHotY;
        for (int cy = 0; cy < cursorHeight; ++cy) {
            const int ty = drawY + cy;
            if (ty < 0 || ty >= dstH) continue;
            uint32_t* dstRow = dstRgba + (ty * dstStridePixels);
            const uint32_t* srcRow = cursorPixels.data() + (cy * cursorWidth);
            for (int cx = 0; cx < cursorWidth; ++cx) {
                const int tx = drawX + cx;
                if (tx < 0 || tx >= dstW) continue;
                const uint32_t src = srcRow[cx];
                const uint32_t sa = (src >> 24) & 0xFFu;
                if (sa == 0) continue;
                if (sa == 255) {
                    dstRow[tx] = src;
                } else {
                    const uint32_t dst = dstRow[tx];
                    const uint32_t invA = 255u - sa;
                    const uint32_t r = (((src & 0xFFu) * sa) + ((dst & 0xFFu) * invA)) / 255u;
                    const uint32_t g = ((((src >> 8) & 0xFFu) * sa) + (((dst >> 8) & 0xFFu) * invA)) / 255u;
                    const uint32_t b = ((((src >> 16) & 0xFFu) * sa) + (((dst >> 16) & 0xFFu) * invA)) / 255u;
                    dstRow[tx] = 0xFF000000u | (b << 16) | (g << 8) | r;
                }
            }
        }
    }

    bool ensureGeometryLocked(int srcW, int srcH) {
        if (!window || srcW <= 0 || srcH <= 0) return false;
        if (surfaceControl || windowConsumerMode == WindowConsumerMode::SC_3D) {
            releaseSurfaceControlLocked();
        }
        if (windowConsumerMode != WindowConsumerMode::ANW_2D || width != srcW || height != srcH) {
            const int oldW = width;
            const int oldH = height;
            width = srcW;
            height = srcH;
            windowConsumerMode = WindowConsumerMode::ANW_2D;
            ANativeWindow_setBuffersGeometry(window, width, height, WINDOW_FORMAT_RGBX_8888);
            ensureAhbLocked(width, height);
            shadowRgba.assign(static_cast<size_t>(width) * static_cast<size_t>(height), 0xFF000000u);
            needsFullFlush = true;
            LOGI("Display geometry resize %dx%d -> %dx%d format=RGBX_8888", oldW, oldH, width, height);
        }
        return true;
    }

    static bool clampDirtyRect(int rx, int ry, int rw, int rh, int maxW, int maxH, ARect& out) {
        if (maxW <= 0 || maxH <= 0 || rw <= 0 || rh <= 0) return false;
        const int64_t x0 = std::max<int64_t>(0, rx);
        const int64_t y0 = std::max<int64_t>(0, ry);
        const int64_t x1 = std::min<int64_t>(maxW, static_cast<int64_t>(rx) + rw);
        const int64_t y1 = std::min<int64_t>(maxH, static_cast<int64_t>(ry) + rh);
        if (x1 <= x0 || y1 <= y0) return false;
        out.left = static_cast<int32_t>(x0);
        out.top = static_cast<int32_t>(y0);
        out.right = static_cast<int32_t>(x1);
        out.bottom = static_cast<int32_t>(y1);
        return true;
    }

    static inline uint32_t swizzleBgraToRgba(uint32_t bgra) {
        // Little-endian memory layout: BGRA (B=byte0, G=byte1, R=byte2, A=byte3) -> RGBA (R=byte0, G=byte1, B=byte2, A=byte3)
        return (bgra & 0xFF00FF00u) | ((bgra & 0x00FF0000u) >> 16) | ((bgra & 0x000000FFu) << 16) | 0xFF000000u;
    }

    static inline uint32_t expandRgb565ToRgba(uint16_t px) {
        const uint32_t r = (static_cast<uint32_t>(px >> 11) & 0x1Fu);
        const uint32_t g = (static_cast<uint32_t>(px >> 5) & 0x3Fu);
        const uint32_t b = (static_cast<uint32_t>(px) & 0x1Fu);
        const uint32_t r8 = (r << 3) | (r >> 2);
        const uint32_t g8 = (g << 2) | (g >> 4);
        const uint32_t b8 = (b << 3) | (b >> 2);
        return 0xFF000000u | (b8 << 16) | (g8 << 8) | r8;
    }

    // Shadow framebuffer used for partial dirty-rect / CopyRect incremental updates without full-frame re-uploads
    std::vector<uint32_t> shadowRgba;

    void ensureShadowLocked(int w, int h) {
        const size_t needed = static_cast<size_t>(std::max(1, w)) * static_cast<size_t>(std::max(1, h));
        if (shadowRgba.size() != needed) {
            shadowRgba.assign(needed, 0xFF000000u);
        }
    }

    bool flushShadowRectLocked(const ARect* dirtyRect) {
        if (!window || shadowRgba.empty()) return false;
        ARect rect{};
        if (dirtyRect != nullptr &&
            clampDirtyRect(dirtyRect->left, dirtyRect->top,
                           dirtyRect->right - dirtyRect->left,
                           dirtyRect->bottom - dirtyRect->top,
                           width, height, rect)) {
            // Keep dirty rect valid for partial lock
        } else {
            rect = ARect{0, 0, width, height};
        }

        ANativeWindow_Buffer outBuf{};
        ARect lockBounds = rect;
        if (ANativeWindow_lock(window, &outBuf, &lockBounds) != 0) {
            return false;
        }
        auto* dstBase = reinterpret_cast<uint32_t*>(outBuf.bits);
        const int copyTop = std::max(0, std::min<int>(lockBounds.top, outBuf.height));
        const int copyBottom = std::max(copyTop, std::min<int>(lockBounds.bottom, std::min(height, outBuf.height)));
        const int copyLeft = std::max(0, std::min<int>(lockBounds.left, outBuf.width));
        const int copyRight = std::max(copyLeft, std::min<int>(lockBounds.right, std::min(width, outBuf.width)));
        const size_t rowBytes = static_cast<size_t>(copyRight - copyLeft) * 4u;

        if (rowBytes > 0) {
            for (int row = copyTop; row < copyBottom; ++row) {
                std::memcpy(
                    dstBase + (static_cast<size_t>(row) * static_cast<size_t>(outBuf.stride)) + copyLeft,
                    shadowRgba.data() + (static_cast<size_t>(row) * static_cast<size_t>(width)) + copyLeft,
                    rowBytes
                );
            }
        }
        compositeCursorLocked(dstBase, outBuf.stride, outBuf.width, outBuf.height);
        ANativeWindow_unlockAndPost(window);
        return true;
    }

    bool presentRgbaLocked(const uint8_t* srcRgba, int srcW, int srcH, int srcStrideBytes) {
        return presentRgbaRegionLocked(srcRgba, srcW, srcH, srcStrideBytes, 0, 0, srcW, srcH);
    }

    bool presentRgbaRegionLocked(
        const uint8_t* srcRgba,
        int srcW,
        int srcH,
        int srcStrideBytes,
        int dirtyX,
        int dirtyY,
        int dirtyW,
        int dirtyH
    ) {
        if (!ensureGeometryLocked(srcW, srcH) || !srcRgba || srcStrideBytes < srcW * 4) return false;
        ARect rect{};
        if (!clampDirtyRect(dirtyX, dirtyY, dirtyW, dirtyH, srcW, srcH, rect)) {
            rect = ARect{0, 0, srcW, srcH};
        }
        const bool isPartial = !(rect.left == 0 && rect.top == 0 && rect.right == srcW && rect.bottom == srcH);
        if (isPartial) {
            ensureShadowLocked(srcW, srcH);
            const size_t rowBytes = static_cast<size_t>(rect.right - rect.left) * 4u;
            for (int row = rect.top; row < rect.bottom; ++row) {
                std::memcpy(
                    reinterpret_cast<uint8_t*>(shadowRgba.data() + (static_cast<size_t>(row) * static_cast<size_t>(srcW)) + rect.left),
                    srcRgba + (static_cast<size_t>(row) * static_cast<size_t>(srcStrideBytes)) + (static_cast<size_t>(rect.left) * 4u),
                    rowBytes
                );
            }
            if (needsFullFlush) {
                needsFullFlush = false;
                return flushShadowRectLocked(nullptr);
            }
            return flushShadowRectLocked(&rect);
        }
        needsFullFlush = false;

        ANativeWindow_Buffer outBuf{};
        if (ANativeWindow_lock(window, &outBuf, nullptr) != 0) {
            return false;
        }
        auto* dstBase = reinterpret_cast<uint8_t*>(outBuf.bits);
        const int dstStrideBytes = outBuf.stride * 4;
        const int copyRows = std::min(srcH, outBuf.height);
        const int copyColsBytes = std::min(srcW, outBuf.width) * 4;

        for (int row = 0; row < copyRows; ++row) {
            std::memcpy(
                dstBase + (static_cast<size_t>(row) * static_cast<size_t>(dstStrideBytes)),
                srcRgba + (static_cast<size_t>(row) * static_cast<size_t>(srcStrideBytes)),
                static_cast<size_t>(copyColsBytes)
            );
        }
        compositeCursorLocked(reinterpret_cast<uint32_t*>(outBuf.bits), outBuf.stride, outBuf.width, outBuf.height);
        ANativeWindow_unlockAndPost(window);
        return true;
    }

    bool presentBgraRegionLocked(
        const uint8_t* srcBgra,
        int srcW,
        int srcH,
        int srcStrideBytes,
        int dstX,
        int dstY,
        int regionW,
        int regionH
    ) {
        if (!window || !srcBgra || srcW <= 0 || srcH <= 0 || regionW <= 0 || regionH <= 0 || srcStrideBytes < regionW * 4) {
            return false;
        }
        ensureGeometryLocked(srcW, srcH);
        ensureShadowLocked(srcW, srcH);
        ARect rect{};
        if (!clampDirtyRect(dstX, dstY, regionW, regionH, srcW, srcH, rect)) return false;

        const int copyW = rect.right - rect.left;
        const int copyH = rect.bottom - rect.top;
        for (int r = 0; r < copyH; ++r) {
            const auto* srcRow = reinterpret_cast<const uint32_t*>(
                srcBgra + (static_cast<size_t>(r) * static_cast<size_t>(srcStrideBytes))
            );
            uint32_t* dstRow = shadowRgba.data() + (static_cast<size_t>(rect.top + r) * static_cast<size_t>(width)) + rect.left;
            for (int c = 0; c < copyW; ++c) {
                dstRow[c] = swizzleBgraToRgba(srcRow[c]);
            }
        }
        if (needsFullFlush) {
            needsFullFlush = false;
            return flushShadowRectLocked(nullptr);
        }
        return flushShadowRectLocked(&rect);
    }

    bool presentRgb565RegionLocked(
        const uint8_t* src565,
        int srcW,
        int srcH,
        int srcStrideBytes,
        int dstX,
        int dstY,
        int regionW,
        int regionH
    ) {
        if (!window || !src565 || srcW <= 0 || srcH <= 0 || regionW <= 0 || regionH <= 0 || srcStrideBytes < regionW * 2) {
            return false;
        }
        ensureGeometryLocked(srcW, srcH);
        ensureShadowLocked(srcW, srcH);
        ARect rect{};
        if (!clampDirtyRect(dstX, dstY, regionW, regionH, srcW, srcH, rect)) return false;

        const int copyW = rect.right - rect.left;
        const int copyH = rect.bottom - rect.top;
        for (int r = 0; r < copyH; ++r) {
            const auto* srcRow = reinterpret_cast<const uint16_t*>(
                src565 + (static_cast<size_t>(r) * static_cast<size_t>(srcStrideBytes))
            );
            uint32_t* dstRow = shadowRgba.data() + (static_cast<size_t>(rect.top + r) * static_cast<size_t>(width)) + rect.left;
            for (int c = 0; c < copyW; ++c) {
                dstRow[c] = expandRgb565ToRgba(srcRow[c]);
            }
        }
        if (needsFullFlush) {
            needsFullFlush = false;
            return flushShadowRectLocked(nullptr);
        }
        return flushShadowRectLocked(&rect);
    }

    bool copyRectLocked(int srcX, int srcY, int dstX, int dstY, int copyW, int copyH) {
        if (!window || shadowRgba.empty() || copyW <= 0 || copyH <= 0) return false;
        // Clamp both source and destination bounds safely
        const int sx0 = std::max(0, srcX);
        const int sy0 = std::max(0, srcY);
        const int dx0 = std::max(0, dstX);
        const int dy0 = std::max(0, dstY);
        const int actualW = std::min(copyW, std::min(width - sx0, width - dx0));
        const int actualH = std::min(copyH, std::min(height - sy0, height - dy0));
        if (actualW <= 0 || actualH <= 0) return false;

        const size_t rowBytes = static_cast<size_t>(actualW) * 4u;
        if (dy0 > sy0) {
            for (int r = actualH - 1; r >= 0; --r) {
                std::memmove(
                    shadowRgba.data() + (static_cast<size_t>(dy0 + r) * static_cast<size_t>(width)) + dx0,
                    shadowRgba.data() + (static_cast<size_t>(sy0 + r) * static_cast<size_t>(width)) + sx0,
                    rowBytes
                );
            }
        } else {
            for (int r = 0; r < actualH; ++r) {
                std::memmove(
                    shadowRgba.data() + (static_cast<size_t>(dy0 + r) * static_cast<size_t>(width)) + dx0,
                    shadowRgba.data() + (static_cast<size_t>(sy0 + r) * static_cast<size_t>(width)) + sx0,
                    rowBytes
                );
            }
        }
        ARect dirty{dx0, dy0, dx0 + actualW, dy0 + actualH};
        return flushShadowRectLocked(&dirty);
    }
};

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeCreateHost(
    JNIEnv*, jclass, jint width, jint height
) {
    auto* ctx = new NativeDisplayContext();
    ctx->width = std::max(1, static_cast<int>(width));
    ctx->height = std::max(1, static_cast<int>(height));
    gAhbApi.initOnce();
    LOGI("Created native display host %dx%d (AHB=%d, pageSize=%zu)",
         ctx->width, ctx->height, gAhbApi.ready ? 1 : 0, snapvm::ipc::runtimePageSize());
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeDestroyHost(
    JNIEnv*, jclass, jlong handle
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return;
    ctx->stopQgeServer();
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        ctx->releaseRingsLocked();
        ctx->releaseAhbLocked();
        ctx->releaseCachedAhbLocked();
        ctx->detachSurfaceLocked();
    }
    delete ctx;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeBindSurface(
    JNIEnv* env, jclass, jlong handle, jobject surface, jint width, jint height
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    ctx->detachSurfaceLocked();
    if (!surface) return JNI_TRUE;
    ctx->window = ANativeWindow_fromSurface(env, surface);
    if (!ctx->window) {
        LOGE("[SNAPVM-QGE] nativeBindSurface stage=ANativeWindow_fromSurface returned null");
        return JNI_FALSE;
    }
    ctx->width = std::max(1, static_cast<int>(width));
    ctx->height = std::max(1, static_cast<int>(height));
    ctx->needsFullFlush = true;
    ctx->qgePresentedSeq = 0; // force immediate re-present on newly bound Surface
    ctx->qgeParentClearedBlack = false;
    ctx->qge2dScDisabled = false;
    ctx->windowConsumerMode = NativeDisplayContext::WindowConsumerMode::NONE;
    ctx->qgeLastDstL = 0;
    ctx->qgeLastDstT = 0;
    ctx->qgeLastDstR = 0;
    ctx->qgeLastDstB = 0;
    // Do NOT call ANativeWindow_setBuffersGeometry / ANativeWindow_lock eagerly here so a fresh
    // Surface bound for 3D ASurfaceControl never mixes 2D CPU BufferQueue producer state with 3D-AHB.
    const bool restored = ctx->restoreLastFrameOnSurfaceAttachLocked();
    LOGI("Bound surface %dx%d restored=%d mode=%d",
         ctx->width, ctx->height, restored ? 1 : 0, static_cast<int>(ctx->windowConsumerMode));
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentRgbaDirect(
    JNIEnv* env, jclass, jlong handle, jobject directByteBuffer, jint width, jint height, jint strideBytes
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !directByteBuffer || width <= 0 || height <= 0 || strideBytes < width * 4) return JNI_FALSE;
    auto* src = reinterpret_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directByteBuffer);
    const uint64_t requiredBytes = static_cast<uint64_t>(strideBytes) * static_cast<uint64_t>(height);
    if (!src || capacity <= 0 || static_cast<uint64_t>(capacity) < requiredBytes) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->presentRgbaLocked(src, width, height, strideBytes) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentShmFd(
    JNIEnv*, jclass, jlong handle, jint shmFd, jint offsetBytes, jint width, jint height, jint strideBytes
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || shmFd < 0 || offsetBytes < 0 || width <= 0 || height <= 0 || strideBytes < width * 4) {
        return JNI_FALSE;
    }
    const uint64_t frameBytes = static_cast<uint64_t>(strideBytes) * static_cast<uint64_t>(height);
    const uint64_t totalSize64 = static_cast<uint64_t>(offsetBytes) + frameBytes;
    if (totalSize64 == 0ULL || totalSize64 > (512ULL * 1024ULL * 1024ULL)) {
        return JNI_FALSE;
    }
    const size_t totalSize = static_cast<size_t>(totalSize64);
    if (!snapvm::ipc::validateFdMinSize(shmFd, totalSize)) {
        LOGE("nativePresentShmFd rejected undersized FD (required=%zu)", totalSize);
        return JNI_FALSE;
    }
    void* mapped = mmap(nullptr, totalSize, PROT_READ, MAP_SHARED, shmFd, 0);
    if (mapped == MAP_FAILED) {
        return JNI_FALSE;
    }
    bool ok = false;
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        ok = ctx->presentRgbaLocked(
            reinterpret_cast<const uint8_t*>(mapped) + offsetBytes,
            width,
            height,
            strideBytes
        );
    }
    munmap(mapped, totalSize);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeUpdateCursor(
    JNIEnv* env, jclass, jlong handle, jintArray rgbaPixels, jint w, jint h, jint hotX, jint hotY, jint x, jint y, jboolean visible
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return;
    std::lock_guard<std::mutex> guard(ctx->lock);
    ctx->cursorX = x;
    ctx->cursorY = y;
    ctx->cursorHotX = hotX;
    ctx->cursorHotY = hotY;
    ctx->cursorVisible = (visible == JNI_TRUE);
    if (rgbaPixels != nullptr && w > 0 && h > 0 && w <= 512 && h <= 512) {
        const jsize len = env->GetArrayLength(rgbaPixels);
        const int64_t pixelCount = static_cast<int64_t>(w) * static_cast<int64_t>(h);
        if (static_cast<int64_t>(len) >= pixelCount) {
            ctx->cursorWidth = w;
            ctx->cursorHeight = h;
            ctx->cursorPixels.resize(static_cast<size_t>(pixelCount));
            env->GetIntArrayRegion(rgbaPixels, 0, static_cast<jsize>(pixelCount), reinterpret_cast<jint*>(ctx->cursorPixels.data()));
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                ctx->cursorWidth = 0;
                ctx->cursorHeight = 0;
                ctx->cursorPixels.clear();
            }
        }
    }
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeSupportsHardwareBuffer(
    JNIEnv*, jclass
) {
    gAhbApi.initOnce();
    return gAhbApi.ready ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeGetHostPageSize(
    JNIEnv*, jclass
) {
    return static_cast<jint>(snapvm::ipc::runtimePageSize());
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeCreateSharedRingFd(
    JNIEnv* env, jclass, jstring name, jint minBytes
) {
    const char* cname = name ? env->GetStringUTFChars(name, nullptr) : "snapvm_ring";
    const int fd = snapvm::ipc::createMemfd(cname, static_cast<size_t>(std::max(4096, static_cast<int>(minBytes))));
    if (name && cname) env->ReleaseStringUTFChars(name, cname);
    return static_cast<jint>(fd);
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeSendFdOverUnixSocket(
    JNIEnv*, jclass, jint sockFd, jint fdToSend, jint tag
) {
    return snapvm::ipc::sendFdOverUnixSocket(sockFd, fdToSend, static_cast<uint32_t>(tag)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeRecvFdOverUnixSocket(
    JNIEnv*, jclass, jint sockFd
) {
    uint32_t tag = 0;
    return static_cast<jint>(snapvm::ipc::recvFdOverUnixSocket(sockFd, &tag));
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeDupFdCloexec(
    JNIEnv*, jclass, jint fd
) {
    return static_cast<jint>(snapvm::ipc::dupFdCloexec(fd));
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeAttachDamageRingFd(
    JNIEnv*, jclass, jlong handle, jint ringFd
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || ringFd < 0) return JNI_FALSE;
    const size_t bytes = snapvm::ipc::alignToRuntimePage(sizeof(snapvm::ipc::DamageRing));
    if (bytes == 0U || !snapvm::ipc::validateFdMinSize(ringFd, bytes)) {
        LOGE("nativeAttachDamageRingFd rejected undersized FD (required=%zu)", bytes);
        return JNI_FALSE;
    }
    void* mem = mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_SHARED, ringFd, 0);
    if (mem == MAP_FAILED) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (ctx->damageRing && ctx->damageRingBytes > 0) {
        munmap(ctx->damageRing, ctx->damageRingBytes);
    }
    ctx->damageRing = reinterpret_cast<snapvm::ipc::DamageRing*>(mem);
    ctx->damageRingBytes = bytes;
    ctx->damageRing->initIfNeeded();
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePushDamageEvent(
    JNIEnv*, jclass, jlong handle, jint x, jint y, jint w, jint h, jint frameSeq
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (!ctx->damageRing) return JNI_FALSE;
    snapvm::ipc::DamageEvent ev{x, y, w, h, static_cast<uint32_t>(frameSeq), 0U};
    return ctx->damageRing->push(ev) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePopDamageEvent(
    JNIEnv* env, jclass, jlong handle, jintArray outFiveInts
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !outFiveInts || env->GetArrayLength(outFiveInts) < 5) return JNI_FALSE;
    snapvm::ipc::DamageEvent ev{};
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        if (!ctx->damageRing || !ctx->damageRing->pop(ev)) return JNI_FALSE;
    }
    jint vals[5] = {ev.x, ev.y, ev.width, ev.height, static_cast<jint>(ev.frameSeq)};
    env->SetIntArrayRegion(outFiveInts, 0, 5, vals);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeAttachInputRingFd(
    JNIEnv*, jclass, jlong handle, jint ringFd
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || ringFd < 0) return JNI_FALSE;
    const size_t bytes = snapvm::ipc::alignToRuntimePage(sizeof(snapvm::ipc::InputRing));
    if (bytes == 0U || !snapvm::ipc::validateFdMinSize(ringFd, bytes)) {
        LOGE("nativeAttachInputRingFd rejected undersized FD (required=%zu)", bytes);
        return JNI_FALSE;
    }
    void* mem = mmap(nullptr, bytes, PROT_READ | PROT_WRITE, MAP_SHARED, ringFd, 0);
    if (mem == MAP_FAILED) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (ctx->inputRing && ctx->inputRingBytes > 0) {
        munmap(ctx->inputRing, ctx->inputRingBytes);
    }
    ctx->inputRing = reinterpret_cast<snapvm::ipc::InputRing*>(mem);
    ctx->inputRingBytes = bytes;
    ctx->inputRing->initIfNeeded();
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePushInputEvent(
    JNIEnv*, jclass, jlong handle, jint type, jint code, jint x, jint y, jint value
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    if (!ctx->inputRing) return JNI_FALSE;
    snapvm::ipc::InputEvent ev{type, code, x, y, value, 0U};
    return ctx->inputRing->push(ev) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePopInputEvent(
    JNIEnv* env, jclass, jlong handle, jintArray outFiveInts
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !outFiveInts || env->GetArrayLength(outFiveInts) < 5) return JNI_FALSE;
    snapvm::ipc::InputEvent ev{};
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        if (!ctx->inputRing || !ctx->inputRing->pop(ev)) return JNI_FALSE;
    }
    jint vals[5] = {ev.type, ev.code, ev.x, ev.y, ev.value};
    env->SetIntArrayRegion(outFiveInts, 0, 5, vals);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentRgbaRegionDirect(
    JNIEnv* env, jclass, jlong handle, jobject directByteBuffer,
    jint width, jint height, jint strideBytes,
    jint dirtyX, jint dirtyY, jint dirtyW, jint dirtyH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !directByteBuffer || width <= 0 || height <= 0 || strideBytes < width * 4) return JNI_FALSE;
    auto* src = reinterpret_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directByteBuffer);
    const uint64_t requiredBytes = static_cast<uint64_t>(strideBytes) * static_cast<uint64_t>(height);
    if (!src || capacity <= 0 || static_cast<uint64_t>(capacity) < requiredBytes) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->presentRgbaRegionLocked(src, width, height, strideBytes, dirtyX, dirtyY, dirtyW, dirtyH) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentBgraRegionDirect(
    JNIEnv* env, jclass, jlong handle, jobject directByteBuffer,
    jint fbWidth, jint fbHeight, jint srcStrideBytes,
    jint dstX, jint dstY, jint regionW, jint regionH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !directByteBuffer || fbWidth <= 0 || fbHeight <= 0 || regionW <= 0 || regionH <= 0 || srcStrideBytes < regionW * 4) {
        return JNI_FALSE;
    }
    auto* src = reinterpret_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directByteBuffer);
    const uint64_t requiredBytes = static_cast<uint64_t>(srcStrideBytes) * static_cast<uint64_t>(regionH);
    if (!src || capacity <= 0 || static_cast<uint64_t>(capacity) < requiredBytes) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->presentBgraRegionLocked(src, fbWidth, fbHeight, srcStrideBytes, dstX, dstY, regionW, regionH) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentRgb565RegionDirect(
    JNIEnv* env, jclass, jlong handle, jobject directByteBuffer,
    jint fbWidth, jint fbHeight, jint srcStrideBytes,
    jint dstX, jint dstY, jint regionW, jint regionH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !directByteBuffer || fbWidth <= 0 || fbHeight <= 0 || regionW <= 0 || regionH <= 0 || srcStrideBytes < regionW * 2) {
        return JNI_FALSE;
    }
    auto* src = reinterpret_cast<const uint8_t*>(env->GetDirectBufferAddress(directByteBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directByteBuffer);
    const uint64_t requiredBytes = static_cast<uint64_t>(srcStrideBytes) * static_cast<uint64_t>(regionH);
    if (!src || capacity <= 0 || static_cast<uint64_t>(capacity) < requiredBytes) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->presentRgb565RegionLocked(src, fbWidth, fbHeight, srcStrideBytes, dstX, dstY, regionW, regionH) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePresentArgbIntsRegion(
    JNIEnv* env, jclass, jlong handle, jintArray argbPixels,
    jint fbWidth, jint fbHeight,
    jint dirtyX, jint dirtyY, jint dirtyW, jint dirtyH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !argbPixels || fbWidth <= 0 || fbHeight <= 0) return JNI_FALSE;
    const jsize len = env->GetArrayLength(argbPixels);
    const uint64_t expectedPixels = static_cast<uint64_t>(fbWidth) * static_cast<uint64_t>(fbHeight);
    if (len <= 0 || static_cast<uint64_t>(len) < expectedPixels) return JNI_FALSE;

    jint* raw = env->GetIntArrayElements(argbPixels, nullptr);
    if (!raw) return JNI_FALSE;
    bool ok = false;
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        ARect clamped{};
        if (NativeDisplayContext::clampDirtyRect(dirtyX, dirtyY, dirtyW, dirtyH, fbWidth, fbHeight, clamped)) {
            const int copyW = clamped.right - clamped.left;
            const int copyH = clamped.bottom - clamped.top;
            const auto* regionStart = reinterpret_cast<const uint8_t*>(
                raw + (static_cast<size_t>(clamped.top) * static_cast<size_t>(fbWidth)) + static_cast<size_t>(clamped.left)
            );
            ok = ctx->presentBgraRegionLocked(
                regionStart,
                fbWidth,
                fbHeight,
                fbWidth * 4,
                clamped.left,
                clamped.top,
                copyW,
                copyH
            );
        }
    }
    env->ReleaseIntArrayElements(argbPixels, raw, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeCopyRect(
    JNIEnv*, jclass, jlong handle, jint srcX, jint srcY, jint dstX, jint dstY, jint copyW, jint copyH
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return ctx->copyRectLocked(srcX, srcY, dstX, dstY, copyW, copyH) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeIsAhbZeroCopyReady(
    JNIEnv*, jclass, jlong handle
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return (ctx->stagingAhb != nullptr && ctx->window != nullptr) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeStartServer(
    JNIEnv* env, jclass, jlong handle, jstring socketPath
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !socketPath) return JNI_FALSE;
    const char* cpath = env->GetStringUTFChars(socketPath, nullptr);
    if (!cpath || cpath[0] == '\0') {
        if (cpath) env->ReleaseStringUTFChars(socketPath, cpath);
        return JNI_FALSE;
    }
    std::string pathStr(cpath);
    env->ReleaseStringUTFChars(socketPath, cpath);

    ctx->stopQgeServer();
    unlink(pathStr.c_str());

    int lfd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (lfd < 0) {
        const int err = errno;
        LOGE("[SNAPVM-QGE] socket(AF_UNIX) failed errno=%d (%s)", err, strerror(err));
        return JNI_FALSE;
    }
    struct sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    if (pathStr.size() >= sizeof(addr.sun_path)) {
        LOGE("[SNAPVM-QGE] socket path too long (%zu >= %zu): %s",
             pathStr.size(), sizeof(addr.sun_path), pathStr.c_str());
        close(lfd);
        return JNI_FALSE;
    }
    std::strncpy(addr.sun_path, pathStr.c_str(), sizeof(addr.sun_path) - 1);
    if (bind(lfd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) != 0 ||
        listen(lfd, 2) != 0) {
        const int err = errno;
        LOGE("[SNAPVM-QGE] bind/listen failed on %s errno=%d (%s)", pathStr.c_str(), err, strerror(err));
        close(lfd);
        return JNI_FALSE;
    }
    ctx->qgeListenFd = lfd;
    ctx->qgeSockPath = pathStr;
    ctx->qgeInputLogged.store(false);
    ctx->qgeRunning.store(true);
    ctx->qgeThread = std::thread([ctx]() { ctx->qgeServerLoop(); });
    LOGI("[SNAPVM-QGE] listening on %s", pathStr.c_str());
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeStopServer(
    JNIEnv*, jclass, jlong handle
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return;
    ctx->stopQgeServer();
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgePresentPending(
    JNIEnv*, jclass, jlong handle, jint dstLeft, jint dstTop, jint dstRight, jint dstBottom
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return 0;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return static_cast<jint>(ctx->presentPendingQgeLocked(dstLeft, dstTop, dstRight, dstBottom, false));
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeReapplyLastFrame(
    JNIEnv*, jclass, jlong handle, jint dstLeft, jint dstTop, jint dstRight, jint dstBottom
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return 0;
    std::lock_guard<std::mutex> guard(ctx->lock);
    return static_cast<jint>(ctx->presentPendingQgeLocked(dstLeft, dstTop, dstRight, dstBottom, true));
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgePollState(
    JNIEnv* env, jclass, jlong handle, jintArray outFiveInts
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !outFiveInts || env->GetArrayLength(outFiveInts) < 5) return JNI_FALSE;
    jint vals[5];
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        vals[0] = ctx->qgeConnected.load() ? 1 : 0;
        vals[1] = ctx->qgeFbW;
        vals[2] = ctx->qgeFbH;
        vals[3] = static_cast<jint>(ctx->qgeFrameSeq);
        vals[4] = ctx->qgeLatestIsAhb ? 1 : 0;
    }
    env->SetIntArrayRegion(outFiveInts, 0, 5, vals);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeSendPointer(
    JNIEnv*, jclass, jlong handle, jint x, jint y, jint fbW, jint fbH, jint buttonMask, jboolean isRelative
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    SnapQgePacket pkt{};
    pkt.magic = SNAPQGE_MAGIC;
    pkt.type = SNAPQGE_MSG_INPUT_POINTER;
    pkt.a = x;
    pkt.b = y;
    pkt.c = fbW;
    pkt.d = fbH;
    pkt.e = buttonMask;
    pkt.f = (isRelative == JNI_TRUE) ? 1 : 0;
    const bool sent = ctx->sendQgePacket(pkt);
    if (sent && !ctx->qgeInputLogged.exchange(true)) {
        LOGI("[SNAPVM-QGE-INPUT] jni pointer x=%d y=%d fb=%dx%d btn=0x%x rel=%d",
             x, y, fbW, fbH, buttonMask, pkt.f);
    }
    return sent ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeSendKey(
    JNIEnv*, jclass, jlong handle, jint keysym, jboolean down
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    SnapQgePacket pkt{};
    pkt.magic = SNAPQGE_MAGIC;
    pkt.type = SNAPQGE_MSG_INPUT_KEY;
    pkt.a = keysym;
    pkt.b = (down == JNI_TRUE) ? 1 : 0;
    return ctx->sendQgePacket(pkt) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeSetRefreshRate(
    JNIEnv*, jclass, jlong handle, jint hz
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return JNI_FALSE;
    const int clamped = std::clamp<int>(hz, 15, 144);
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        const float nextHz = static_cast<float>(std::clamp<int>(clamped, 30, 144));
        if (ctx->qgeDisplayFrameRateHz != nextHz) {
            ctx->qgeDisplayFrameRateHz = nextHz;
            ctx->qgeSurfaceFrameRateDirty = true;
            ctx->qgeCursorFrameRateDirty = true;
        }
    }
    SnapQgePacket pkt{};
    pkt.magic = SNAPQGE_MAGIC;
    pkt.type = SNAPQGE_MSG_SET_REFRESH;
    pkt.a = clamped;
    return ctx->sendQgePacket(pkt) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeSetDisplayFrameRateHint(
    JNIEnv*, jclass, jlong handle, jint hz, jboolean seamlessOnly
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return;
    std::lock_guard<std::mutex> guard(ctx->lock);
    const float nextHz = static_cast<float>(std::clamp<int>(hz, 30, 144));
    const bool nextSeamless = (seamlessOnly == JNI_TRUE);
    if (ctx->qgeDisplayFrameRateHz == nextHz &&
        ctx->qgeDisplayFrameRateSeamlessOnly == nextSeamless) {
        return;
    }
    ctx->qgeDisplayFrameRateHz = nextHz;
    ctx->qgeDisplayFrameRateSeamlessOnly = nextSeamless;
    ctx->qgeSurfaceFrameRateDirty = true;
    ctx->qgeCursorFrameRateDirty = true;
    if (gScApi.ready && (ctx->surfaceControl || ctx->cursorSurfaceControl)) {
        SnapASurfaceTransaction* tx = gScApi.createTx();
        if (tx) {
            if (ctx->surfaceControl) {
                ctx->applySurfaceControlFrameRateLocked(tx, ctx->surfaceControl, ctx->qgeSurfaceFrameRateDirty);
            }
            if (ctx->cursorSurfaceControl) {
                ctx->applySurfaceControlFrameRateLocked(tx, ctx->cursorSurfaceControl, ctx->qgeCursorFrameRateDirty);
            }
            gScApi.applyTx(tx);
            gScApi.deleteTx(tx);
        }
    }
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeSetAhbEnabled(
    JNIEnv*, jclass, jlong handle, jboolean enabled
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return;
    std::lock_guard<std::mutex> guard(ctx->lock);
    ctx->qgeAhbEnabled = (enabled == JNI_TRUE);
    ctx->qgePresentedSeq = 0; // force immediate re-present on live path toggle
    ctx->qgePresentMode = 0; // clear stale mode until first post-toggle frame presents
    if (!ctx->qgeAhbEnabled) {
        ctx->qgeLatestIsAhb = false;
        ctx->releaseCachedAhbLocked();
        if (ctx->qgeAhbAcquireFenceFd >= 0) {
            close(ctx->qgeAhbAcquireFenceFd);
            ctx->qgeAhbAcquireFenceFd = -1;
        }
        ctx->releaseSurfaceControlLocked();
    } else {
        ctx->qgeAhbWatchdogTripped = false;
        ctx->qgeAhbFallbackLogged = false;
        ctx->qgePendingFallbackReason.clear();
    }
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeCopyLatestShmToBitmap(
    JNIEnv* env, jclass, jlong handle, jobject bitmap, jboolean forceCopy, jintArray outSixInts
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !bitmap) return 0;
    jint info[6] = {0, 0, 0, 0, 0, 0};
    int seq = 0;
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        seq = ctx->copyLatestQgeShmToBitmapLocked(env, bitmap, forceCopy == JNI_TRUE, info);
    }
    if (seq > 0 && outSixInts && env->GetArrayLength(outSixInts) >= 6) {
        env->SetIntArrayRegion(outSixInts, 0, 6, info);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
    }
    return static_cast<jint>(seq);
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeGetDiag(
    JNIEnv* env, jclass, jlong handle, jintArray outSevenInts
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx || !outSevenInts || env->GetArrayLength(outSevenInts) < 7) return JNI_FALSE;
    jint vals[7];
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        vals[0] = static_cast<jint>(ctx->qgePresentedSeq);
        vals[1] = static_cast<jint>(ctx->qgeShmFramesRecv);
        vals[2] = static_cast<jint>(ctx->qgeAhbFramesRecv);
        vals[3] = static_cast<jint>(ctx->qgeHostSampleNz);
        vals[4] = static_cast<jint>(ctx->qgeHostSampleRgb);
        vals[5] = static_cast<jint>(ctx->qgePresentMode);
        vals[6] = static_cast<jint>(ctx->qgeLastHostErr);
    }
    env->SetIntArrayRegion(outSevenInts, 0, 7, vals);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeConsumeFallbackReason(
    JNIEnv* env, jclass, jlong handle
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return nullptr;
    std::string reason;
    {
        std::lock_guard<std::mutex> guard(ctx->lock);
        if (!ctx->qgePendingFallbackReason.empty()) {
            reason.swap(ctx->qgePendingFallbackReason);
        }
    }
    if (reason.empty()) return nullptr;
    return env->NewStringUTF(reason.c_str());
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativeQgeFlushForVmReset(
    JNIEnv*, jclass, jlong handle
) {
    auto* ctx = reinterpret_cast<NativeDisplayContext*>(handle);
    if (!ctx) return;
    std::lock_guard<std::mutex> guard(ctx->lock);
    ctx->qgeLatestIsAhb = false;
    ctx->qgeLatestAhbSlot = -1;
    ctx->releaseCachedAhbLocked();
    if (ctx->qgeAhbAcquireFenceFd >= 0) {
        close(ctx->qgeAhbAcquireFenceFd);
        ctx->qgeAhbAcquireFenceFd = -1;
    }
    ctx->releaseSurfaceControlLocked();
    for (int i = 0; i < SNAPQGE_AHB_SLOTS; ++i) {
        if (ctx->qgeAhbSlots[i] && gAhbApi.release) {
            gAhbApi.release(ctx->qgeAhbSlots[i]);
        }
        ctx->qgeAhbSlots[i] = nullptr;
    }
    ctx->qgeSavedRestoreDstL = 0;
    ctx->qgeSavedRestoreDstT = 0;
    ctx->qgeSavedRestoreDstR = 0;
    ctx->qgeSavedRestoreDstB = 0;
    LOGI("[SNAPVM-QGE] host flushed AHB slots & SurfaceControl prior to QMP system_reset");
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_display_NativeDisplayJniBridge_nativePurgeUiHeapPages(
    JNIEnv*, jclass
) {
#if defined(__BIONIC__)
    using FnMallopt = int (*)(int, int);
    static std::once_flag flag;
    static FnMallopt malloptFn = nullptr;
    std::call_once(flag, []() {
        malloptFn = reinterpret_cast<FnMallopt>(dlsym(RTLD_DEFAULT, "mallopt"));
    });
    if (!malloptFn) return JNI_FALSE;
    const int rc = malloptFn(M_PURGE, 0);
    return (rc == 1) ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

} // extern "C"
