#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <mutex>
#include <vector>

#define LOG_TAG "SNAPVM-ADPF-JNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

// Opaque Android NDK ADPF & Thermal handles loaded dynamically at runtime via dlopen("libandroid.so")
struct SnapPerformanceHintManager;
struct SnapPerformanceHintSession;
struct SnapThermalManager;

using FnHintGetManager = SnapPerformanceHintManager* (*)();
using FnHintCreateSession = SnapPerformanceHintSession* (*)(SnapPerformanceHintManager*, const int32_t*, size_t, int64_t);
using FnHintUpdateTarget = int (*)(SnapPerformanceHintSession*, int64_t);
using FnHintReportActual = int (*)(SnapPerformanceHintSession*, int64_t);
using FnHintSetPowerEff = int (*)(SnapPerformanceHintSession*, bool);
using FnHintCloseSession = void (*)(SnapPerformanceHintSession*);

using FnThermalAcquire = SnapThermalManager* (*)();
using FnThermalRelease = void (*)(SnapThermalManager*);
using FnThermalStatus = int (*)(SnapThermalManager*);
using FnThermalHeadroom = float (*)(SnapThermalManager*, int);

struct AdpfAndThermalApi {
    FnHintGetManager getManager = nullptr;
    FnHintCreateSession createSession = nullptr;
    FnHintUpdateTarget updateTarget = nullptr;
    FnHintReportActual reportActual = nullptr;
    FnHintSetPowerEff setPowerEfficiency = nullptr;
    FnHintCloseSession closeSession = nullptr;

    FnThermalAcquire acquireThermal = nullptr;
    FnThermalRelease releaseThermal = nullptr;
    FnThermalStatus getThermalStatus = nullptr;
    FnThermalHeadroom getThermalHeadroom = nullptr;

    SnapThermalManager* thermalManager = nullptr;
    bool adpfReady = false;
    bool thermalHeadroomReady = false;

    void initOnce() {
        static std::once_flag flag;
        std::call_once(flag, [this]() {
            void* handle = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
            if (!handle) return;
            getManager = reinterpret_cast<FnHintGetManager>(dlsym(handle, "APerformanceHint_getManager"));
            createSession = reinterpret_cast<FnHintCreateSession>(dlsym(handle, "APerformanceHint_createSession"));
            updateTarget = reinterpret_cast<FnHintUpdateTarget>(dlsym(handle, "APerformanceHint_updateTargetWorkDuration"));
            reportActual = reinterpret_cast<FnHintReportActual>(dlsym(handle, "APerformanceHint_reportActualWorkDuration"));
            setPowerEfficiency = reinterpret_cast<FnHintSetPowerEff>(dlsym(handle, "APerformanceHint_setPreferPowerEfficiency"));
            closeSession = reinterpret_cast<FnHintCloseSession>(dlsym(handle, "APerformanceHint_closeSession"));
            adpfReady = (getManager && createSession && updateTarget && reportActual && closeSession);

            acquireThermal = reinterpret_cast<FnThermalAcquire>(dlsym(handle, "AThermal_acquireManager"));
            releaseThermal = reinterpret_cast<FnThermalRelease>(dlsym(handle, "AThermal_releaseManager"));
            getThermalStatus = reinterpret_cast<FnThermalStatus>(dlsym(handle, "AThermal_getCurrentThermalStatus"));
            getThermalHeadroom = reinterpret_cast<FnThermalHeadroom>(dlsym(handle, "AThermal_getThermalHeadroom"));
            if (acquireThermal) {
                thermalManager = acquireThermal();
            }
            thermalHeadroomReady = (thermalManager != nullptr && getThermalHeadroom != nullptr);
            LOGI("ADPF init: adpfReady=%d, powerEff=%d, thermalHeadroom=%d",
                 adpfReady ? 1 : 0, setPowerEfficiency ? 1 : 0, thermalHeadroomReady ? 1 : 0);
        });
    }
};

AdpfAndThermalApi gAdpf;

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeIsAdpfSupported(JNIEnv*, jclass) {
    gAdpf.initOnce();
    return gAdpf.adpfReady ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeIsThermalHeadroomSupported(JNIEnv*, jclass) {
    gAdpf.initOnce();
    return gAdpf.thermalHeadroomReady ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeGetCurrentThreadId(JNIEnv*, jclass) {
    return static_cast<jint>(syscall(__NR_gettid));
}

JNIEXPORT jlong JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeCreateHintSession(
    JNIEnv* env, jclass, jintArray tidsArray, jlong targetDurationNanos, jboolean preferPowerEfficiency
) {
    gAdpf.initOnce();
    if (!gAdpf.adpfReady || !tidsArray || targetDurationNanos <= 0) return 0L;
    SnapPerformanceHintManager* mgr = gAdpf.getManager();
    if (!mgr) return 0L;

    const jsize count = env->GetArrayLength(tidsArray);
    if (count <= 0) return 0L;
    std::vector<int32_t> tids(static_cast<size_t>(count));
    env->GetIntArrayRegion(tidsArray, 0, count, reinterpret_cast<jint*>(tids.data()));

    SnapPerformanceHintSession* session = gAdpf.createSession(
        mgr,
        tids.data(),
        tids.size(),
        static_cast<int64_t>(targetDurationNanos)
    );
    if (session && preferPowerEfficiency == JNI_TRUE && gAdpf.setPowerEfficiency) {
        gAdpf.setPowerEfficiency(session, true);
    }
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeReportActualWorkDuration(
    JNIEnv*, jclass, jlong sessionHandle, jlong actualDurationNanos
) {
    gAdpf.initOnce();
    if (!gAdpf.adpfReady || sessionHandle == 0L || actualDurationNanos <= 0) return JNI_FALSE;
    auto* session = reinterpret_cast<SnapPerformanceHintSession*>(sessionHandle);
    return (gAdpf.reportActual(session, static_cast<int64_t>(actualDurationNanos)) == 0) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeUpdateTargetWorkDuration(
    JNIEnv*, jclass, jlong sessionHandle, jlong targetDurationNanos
) {
    gAdpf.initOnce();
    if (!gAdpf.adpfReady || sessionHandle == 0L || targetDurationNanos <= 0) return JNI_FALSE;
    auto* session = reinterpret_cast<SnapPerformanceHintSession*>(sessionHandle);
    return (gAdpf.updateTarget(session, static_cast<int64_t>(targetDurationNanos)) == 0) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeSetPreferPowerEfficiency(
    JNIEnv*, jclass, jlong sessionHandle, jboolean enabled
) {
    gAdpf.initOnce();
    if (!gAdpf.setPowerEfficiency || sessionHandle == 0L) return JNI_FALSE;
    auto* session = reinterpret_cast<SnapPerformanceHintSession*>(sessionHandle);
    return (gAdpf.setPowerEfficiency(session, enabled == JNI_TRUE) == 0) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeCloseHintSession(
    JNIEnv*, jclass, jlong sessionHandle
) {
    gAdpf.initOnce();
    if (!gAdpf.closeSession || sessionHandle == 0L) return;
    auto* session = reinterpret_cast<SnapPerformanceHintSession*>(sessionHandle);
    gAdpf.closeSession(session);
}

JNIEXPORT jint JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeGetThermalStatus(JNIEnv*, jclass) {
    gAdpf.initOnce();
    if (!gAdpf.thermalManager || !gAdpf.getThermalStatus) return 0;
    return static_cast<jint>(gAdpf.getThermalStatus(gAdpf.thermalManager));
}

JNIEXPORT jfloat JNICALL
Java_com_ruralerides_snapvm_core_thermal_SnapThermalJniBridge_nativeGetThermalHeadroom(
    JNIEnv*, jclass, jint forecastSeconds
) {
    gAdpf.initOnce();
    if (!gAdpf.thermalManager || !gAdpf.getThermalHeadroom) return -1.0f;
    const float hr = gAdpf.getThermalHeadroom(gAdpf.thermalManager, static_cast<int>(forecastSeconds));
    if (std::isnan(hr) || hr < 0.0f) return -1.0f;
    return static_cast<jfloat>(hr);
}

} // extern "C"
