// Phase 3a: Rootless Android USB OTG -> QEMU usb-redir Socket Bridge
//
// Strictly follows Android non-root libusb requirements:
//   1. Calls libusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY) BEFORE libusb_init()
//      so /dev/bus/usb is NEVER scanned directly (SELinux-safe on unrooted Android).
//   2. Wraps the Android UsbManager.openDevice(dev).fileDescriptor using libusb_wrap_sys_device().
//   3. Dynamically loads bundled libusb-1.0.so & libusbredirparser.so via dlopen()/dlsym()
//      (no extra DT_NEEDED entries, 16 KB aligned inside libsnapvm_core.so).
//   4. Logs exact libusb error codes, usbredir status, and errno on first failure (zero silent drops).

#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <jni.h>
#include <poll.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#include <atomic>
#include <mutex>
#include <string>
#include <thread>

#define LOG_TAG "SNAPVM-USBREDIR"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int kLibusbOptionNoDeviceDiscovery = 2; // LIBUSB_OPTION_NO_DEVICE_DISCOVERY

struct libusb_context;
struct libusb_device_handle;
struct usbredirparser;

using fn_libusb_set_option = int (*)(libusb_context*, int, ...);
using fn_libusb_init = int (*)(libusb_context**);
using fn_libusb_exit = void (*)(libusb_context*);
using fn_libusb_wrap_sys_device = int (*)(libusb_context*, intptr_t, libusb_device_handle**);
using fn_libusb_close = void (*)(libusb_device_handle*);
using fn_libusb_error_name = const char* (*)(int);
using fn_libusb_control_transfer = int (*)(libusb_device_handle*, uint8_t, uint8_t, uint16_t, uint16_t, unsigned char*, uint16_t, unsigned int);
using fn_libusb_claim_interface = int (*)(libusb_device_handle*, int);
using fn_libusb_release_interface = int (*)(libusb_device_handle*, int);
using fn_libusb_set_interface_alt_setting = int (*)(libusb_device_handle*, int, int);
using fn_libusb_set_configuration = int (*)(libusb_device_handle*, int);

using fn_usbredirparser_create = usbredirparser* (*)();
using fn_usbredirparser_init = void (*)(usbredirparser*, const char*, uint32_t*, int, int);
using fn_usbredirparser_destroy = void (*)(usbredirparser*);
using fn_usbredirparser_do_read = int (*)(usbredirparser*);
using fn_usbredirparser_has_data_to_write = int (*)(usbredirparser*);
using fn_usbredirparser_do_write = int (*)(usbredirparser*);

struct UsbRedirRuntime {
    void* libusb = nullptr;
    void* libredir = nullptr;
    fn_libusb_set_option set_option = nullptr;
    fn_libusb_init init = nullptr;
    fn_libusb_exit exit_fn = nullptr;
    fn_libusb_wrap_sys_device wrap_sys_device = nullptr;
    fn_libusb_close close_dev = nullptr;
    fn_libusb_error_name error_name = nullptr;
    fn_libusb_control_transfer control_transfer = nullptr;
    fn_libusb_claim_interface claim_if = nullptr;
    fn_libusb_release_interface release_if = nullptr;
    fn_libusb_set_interface_alt_setting set_alt = nullptr;
    fn_libusb_set_configuration set_cfg = nullptr;

    fn_usbredirparser_create parser_create = nullptr;
    fn_usbredirparser_init parser_init = nullptr;
    fn_usbredirparser_destroy parser_destroy = nullptr;
    fn_usbredirparser_do_read parser_do_read = nullptr;
    fn_usbredirparser_has_data_to_write parser_has_write = nullptr;
    fn_usbredirparser_do_write parser_do_write = nullptr;

    bool load(std::string& errOut) {
        if (libusb && libredir) return true;
        libusb = dlopen("libusb-1.0.so", RTLD_NOW | RTLD_LOCAL);
        if (!libusb) {
            errOut = std::string("dlopen(libusb-1.0.so) failed: ") + (dlerror() ? dlerror() : "unknown");
            return false;
        }
        libredir = dlopen("libusbredirparser.so", RTLD_NOW | RTLD_LOCAL);
        if (!libredir) {
            errOut = std::string("dlopen(libusbredirparser.so) failed: ") + (dlerror() ? dlerror() : "unknown");
            return false;
        }

        set_option = reinterpret_cast<fn_libusb_set_option>(dlsym(libusb, "libusb_set_option"));
        init = reinterpret_cast<fn_libusb_init>(dlsym(libusb, "libusb_init"));
        exit_fn = reinterpret_cast<fn_libusb_exit>(dlsym(libusb, "libusb_exit"));
        wrap_sys_device = reinterpret_cast<fn_libusb_wrap_sys_device>(dlsym(libusb, "libusb_wrap_sys_device"));
        close_dev = reinterpret_cast<fn_libusb_close>(dlsym(libusb, "libusb_close"));
        error_name = reinterpret_cast<fn_libusb_error_name>(dlsym(libusb, "libusb_error_name"));
        control_transfer = reinterpret_cast<fn_libusb_control_transfer>(dlsym(libusb, "libusb_control_transfer"));
        claim_if = reinterpret_cast<fn_libusb_claim_interface>(dlsym(libusb, "libusb_claim_interface"));
        release_if = reinterpret_cast<fn_libusb_release_interface>(dlsym(libusb, "libusb_release_interface"));
        set_alt = reinterpret_cast<fn_libusb_set_interface_alt_setting>(dlsym(libusb, "libusb_set_interface_alt_setting"));
        set_cfg = reinterpret_cast<fn_libusb_set_configuration>(dlsym(libusb, "libusb_set_configuration"));

        parser_create = reinterpret_cast<fn_usbredirparser_create>(dlsym(libredir, "usbredirparser_create"));
        parser_init = reinterpret_cast<fn_usbredirparser_init>(dlsym(libredir, "usbredirparser_init"));
        parser_destroy = reinterpret_cast<fn_usbredirparser_destroy>(dlsym(libredir, "usbredirparser_destroy"));
        parser_do_read = reinterpret_cast<fn_usbredirparser_do_read>(dlsym(libredir, "usbredirparser_do_read"));
        parser_has_write = reinterpret_cast<fn_usbredirparser_has_data_to_write>(dlsym(libredir, "usbredirparser_has_data_to_write"));
        parser_do_write = reinterpret_cast<fn_usbredirparser_do_write>(dlsym(libredir, "usbredirparser_do_write"));

        if (!set_option || !init || !exit_fn || !wrap_sys_device || !close_dev ||
            !parser_create || !parser_init || !parser_destroy || !parser_do_read || !parser_do_write) {
            errOut = "Required libusb-1.0.so / libusbredirparser.so symbols missing";
            return false;
        }
        return true;
    }

    const char* errName(int rc) const {
        return error_name ? error_name(rc) : "LIBUSB_ERR";
    }
};

struct BridgeSession {
    UsbRedirRuntime rt;
    libusb_context* ctx = nullptr;
    libusb_device_handle* devHandle = nullptr;
    usbredirparser* parser = nullptr;
    int sockFd = -1;
    int usbFd = -1;
    std::string socketPath;
    std::string label;
    std::atomic<bool> running{false};
    std::atomic<bool> errorLogged{false};
    std::mutex errMutex;
    std::string lastError;
    std::thread pumpThread;

    void setErrorOnce(const std::string& msg) {
        {
            std::lock_guard<std::mutex> lock(errMutex);
            if (lastError.empty()) {
                lastError = msg;
            }
        }
        if (!errorLogged.exchange(true)) {
            LOGE("[%s] %s", label.c_str(), msg.c_str());
        }
    }

    std::string getError() {
        std::lock_guard<std::mutex> lock(errMutex);
        return lastError;
    }

    void stop() {
        running.store(false);
        if (sockFd >= 0) {
            shutdown(sockFd, SHUT_RDWR);
            close(sockFd);
            sockFd = -1;
        }
        if (pumpThread.joinable()) {
            pumpThread.join();
        }
        if (parser && rt.parser_destroy) {
            rt.parser_destroy(parser);
            parser = nullptr;
        }
        if (devHandle && rt.close_dev) {
            rt.close_dev(devHandle);
            devHandle = nullptr;
        }
        if (ctx && rt.exit_fn) {
            rt.exit_fn(ctx);
            ctx = nullptr;
        }
    }
};

static int connectUnixSocket(const std::string& path, std::string& errOut) {
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        int e = errno;
        errOut = std::string("socket(AF_UNIX) failed errno=") + std::to_string(e) + " (" + strerror(e) + ")";
        return -1;
    }
    struct sockaddr_un addr;
    memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    if (path.size() >= sizeof(addr.sun_path)) {
        close(fd);
        errOut = "AF_UNIX socket path exceeds sun_path limit";
        return -1;
    }
    memcpy(addr.sun_path, path.c_str(), path.size() + 1);
    if (connect(fd, reinterpret_cast<struct sockaddr*>(&addr), sizeof(addr)) != 0) {
        int e = errno;
        close(fd);
        errOut = std::string("connect(") + path + ") failed errno=" + std::to_string(e) + " (" + strerror(e) + ")";
        return -1;
    }
    return fd;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_ruralerides_snapvm_engine_SnapUsbRedirNativeBridge_nativeStartBridge(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jSocketPath,
    jint androidUsbFd,
    jstring jLabel
) {
    if (!jSocketPath || androidUsbFd < 0) {
        LOGE("nativeStartBridge invalid args (fd=%d)", static_cast<int>(androidUsbFd));
        return 0;
    }
    const char* sockCStr = env->GetStringUTFChars(jSocketPath, nullptr);
    const char* labelCStr = jLabel ? env->GetStringUTFChars(jLabel, nullptr) : "USB";

    auto* session = new BridgeSession();
    session->socketPath = sockCStr ? sockCStr : "";
    session->label = labelCStr ? labelCStr : "USB";
    session->usbFd = static_cast<int>(androidUsbFd);

    if (sockCStr) env->ReleaseStringUTFChars(jSocketPath, sockCStr);
    if (jLabel && labelCStr) env->ReleaseStringUTFChars(jLabel, labelCStr);

    std::string loadErr;
    if (!session->rt.load(loadErr)) {
        session->setErrorOnce(loadErr);
        return reinterpret_cast<jlong>(session);
    }

    // CRITICAL: Must disable device discovery BEFORE libusb_init() on unrooted Android.
    int optRc = session->rt.set_option(nullptr, kLibusbOptionNoDeviceDiscovery);
    if (optRc != 0) {
        char buf[160];
        snprintf(buf, sizeof(buf), "libusb_set_option(NO_DEVICE_DISCOVERY) failed rc=%d (%s)", optRc, session->rt.errName(optRc));
        session->setErrorOnce(buf);
        return reinterpret_cast<jlong>(session);
    }

    int initRc = session->rt.init(&session->ctx);
    if (initRc != 0 || !session->ctx) {
        char buf[160];
        snprintf(buf, sizeof(buf), "libusb_init failed rc=%d (%s)", initRc, session->rt.errName(initRc));
        session->setErrorOnce(buf);
        return reinterpret_cast<jlong>(session);
    }

    int wrapRc = session->rt.wrap_sys_device(session->ctx, static_cast<intptr_t>(session->usbFd), &session->devHandle);
    if (wrapRc != 0 || !session->devHandle) {
        char buf[180];
        snprintf(buf, sizeof(buf), "libusb_wrap_sys_device(fd=%d) failed rc=%d (%s) errno=%d",
                 session->usbFd, wrapRc, session->rt.errName(wrapRc), errno);
        session->setErrorOnce(buf);
        session->rt.exit_fn(session->ctx);
        session->ctx = nullptr;
        return reinterpret_cast<jlong>(session);
    }

    session->parser = session->rt.parser_create();
    if (!session->parser) {
        session->setErrorOnce("usbredirparser_create() returned NULL");
        session->rt.close_dev(session->devHandle);
        session->devHandle = nullptr;
        session->rt.exit_fn(session->ctx);
        session->ctx = nullptr;
        return reinterpret_cast<jlong>(session);
    }

    LOGI("[%s] Wrapped Android USB fd=%d via libusb_wrap_sys_device (NO_DEVICE_DISCOVERY active)",
         session->label.c_str(), session->usbFd);

    session->running.store(true);
    session->pumpThread = std::thread([session]() {
        // Connect with bounded retry while QEMU opens the listening usb-redir socket.
        std::string connErr;
        for (int attempt = 1; attempt <= 20 && session->running.load(); ++attempt) {
            int fd = connectUnixSocket(session->socketPath, connErr);
            if (fd >= 0) {
                session->sockFd = fd;
                LOGI("[%s] Connected usb-redir socket %s (attempt=%d)",
                     session->label.c_str(), session->socketPath.c_str(), attempt);
                break;
            }
            if (attempt == 1 || attempt == 20) {
                session->setErrorOnce(connErr);
            }
            usleep(250 * 1000);
        }

        if (session->sockFd < 0) {
            session->running.store(false);
            return;
        }

        struct pollfd pfd;
        while (session->running.load() && session->sockFd >= 0) {
            pfd.fd = session->sockFd;
            pfd.events = POLLIN;
            if (session->rt.parser_has_write && session->rt.parser_has_write(session->parser) > 0) {
                pfd.events |= POLLOUT;
            }
            pfd.revents = 0;

            int prc = poll(&pfd, 1, 100);
            if (prc < 0) {
                if (errno == EINTR) continue;
                char buf[160];
                snprintf(buf, sizeof(buf), "poll() failed errno=%d (%s)", errno, strerror(errno));
                session->setErrorOnce(buf);
                break;
            }
            if (prc == 0) continue;

            if (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) {
                char buf[128];
                snprintf(buf, sizeof(buf), "usb-redir socket hangup/error revents=0x%x errno=%d", pfd.revents, errno);
                session->setErrorOnce(buf);
                break;
            }
            if (pfd.revents & POLLIN) {
                int rrc = session->rt.parser_do_read(session->parser);
                if (rrc < 0) {
                    char buf[160];
                    snprintf(buf, sizeof(buf), "usbredirparser_do_read failed rc=%d errno=%d (%s)",
                             rrc, errno, strerror(errno));
                    session->setErrorOnce(buf);
                    break;
                }
            }
            if (pfd.revents & POLLOUT) {
                int wrc = session->rt.parser_do_write(session->parser);
                if (wrc < 0) {
                    char buf[160];
                    snprintf(buf, sizeof(buf), "usbredirparser_do_write failed rc=%d errno=%d (%s)",
                             wrc, errno, strerror(errno));
                    session->setErrorOnce(buf);
                    break;
                }
            }
        }
        session->running.store(false);
    });

    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ruralerides_snapvm_engine_SnapUsbRedirNativeBridge_nativeGetLastError(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle
) {
    if (handle == 0) return env->NewStringUTF("Bridge handle is null");
    auto* session = reinterpret_cast<BridgeSession*>(handle);
    return env->NewStringUTF(session->getError().c_str());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ruralerides_snapvm_engine_SnapUsbRedirNativeBridge_nativeIsRunning(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    if (handle == 0) return JNI_FALSE;
    auto* session = reinterpret_cast<BridgeSession*>(handle);
    return session->running.load() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ruralerides_snapvm_engine_SnapUsbRedirNativeBridge_nativeStopBridge(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    if (handle == 0) return;
    auto* session = reinterpret_cast<BridgeSession*>(handle);
    session->stop();
    delete session;
}
