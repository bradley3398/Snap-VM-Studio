/*
 * SnapVM Studio — SnapQGE Crash-Isolated Zero-Copy Native Display & Input Bridge
 * for QEMU 11.2.0 (Android AArch64 child-process architecture).
 *
 * Inspired by QubeVM's QGE DisplayChangeListener pattern (GPL-2.0-or-later / GPL-3.0),
 * redesigned for strict process isolation: QEMU runs in its own child process and streams
 * frames to libsnapvm_core.so over a dedicated local AF_UNIX socket (`SNAPVM_QGE_SOCK`):
 *   - 2D / SeaBIOS / standard VGA / WDDM cpu-shadow frames: double-buffered memfd (SCM_RIGHTS
 *     sent once per resize), ARM64 NEON BGRX->RGBA conversion, optional software cursor blend.
 *   - 3D DXVK Vulkan swapchain frames: zero-copy AHardwareBuffer handle forwarding via
 *     AHardwareBuffer_sendHandleToUnixSocket() (cached per swapchain slot, resent only on
 *     resize or new buffer handle).
 *   - Bidirectional input & refresh control: host sends pointer (abs/rel + buttons), X11
 *     keysyms (with Android shift-key mapping), and live refresh-rate updates directly to
 *     QEMU's main loop via qemu_set_fd_handler() (BQL already held).
 */
#include "qemu/osdep.h"
#include "qemu/main-loop.h"
#include "qemu/thread.h"
#include "qemu/error-report.h"
#include "ui/console.h"
#include "ui/surface.h"
#include "ui/input.h"
#include "standard-headers/linux/input-event-codes.h"

__attribute__((visibility("default")))
void snapqge_submit_ahb(void *ahb_ptr, uint32_t width, uint32_t height);
__attribute__((visibility("default")))
void snapqge_submit_ahb_fence(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd);
__attribute__((visibility("default")))
bool snapqge_submit_ahb_fence_ex(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd);
__attribute__((visibility("default")))
bool snapqge_is_ahb_enabled(void);
__attribute__((visibility("default")))
bool snapqge_is_blackscreen_tripped(void);
__attribute__((visibility("default")))
void snapqge_force_2d_memfd(const char *reason);
__attribute__((visibility("default")))
void snapqge_on_mode_switch(void);
__attribute__((visibility("default")))
void snapqge_on_vm_reset(void);
__attribute__((visibility("default")))
void snapqge_auto_init(void);
__attribute__((visibility("default")))
void *snapqge_get_console(void);

#ifdef __ANDROID__
extern void snapvm_vmvga_on_qge_black(void) __attribute__((weak));
#include "keymaps.h"
#include "vnc_keysym.h"
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/memfd.h>
#include <poll.h>
#include <pthread.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>
#if defined(__ARM_NEON) || defined(__ARM_NEON__)
#include <arm_neon.h>
#endif

#ifndef __NR_memfd_create
#if defined(__aarch64__)
#define __NR_memfd_create 279
#endif
#endif
#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif
#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0x4000
#endif

#define SNAPQGE_MAGIC             0x53514745u /* "SQGE" */
#define SNAPQGE_MSG_SHM_INIT      1u
#define SNAPQGE_MSG_SHM_FRAME     2u
#define SNAPQGE_MSG_AHB_FRAME     3u
#define SNAPQGE_MSG_CURSOR_SHAPE  4u
#define SNAPQGE_MSG_CURSOR_POS    5u
#define SNAPQGE_MSG_INPUT_POINTER 10u
#define SNAPQGE_MSG_INPUT_KEY     11u
#define SNAPQGE_MSG_SET_REFRESH   12u

#define SNAPQGE_AHB_FLAG_HANDLE_ATTACHED 1u
#define SNAPQGE_AHB_FLAG_FENCE_ATTACHED  2u
#define SNAPQGE_AHB_CACHE_SLOTS          8
#define SNAPQGE_MAX_CURSOR_DIM           128

typedef struct SnapQgePacket {
    uint32_t magic;
    uint32_t type;
    uint32_t flags;
    uint32_t seq;
    int32_t  a; /* width  | x        | keysym | refresh_hz */
    int32_t  b; /* height | y        | down   | reserved   */
    int32_t  c; /* stride | fb_w     | 0      | 0          */
    int32_t  d; /* slot   | fb_h     | 0      | 0          */
    int32_t  e; /* dirtyX | btn_mask | 0      | 0          */
    int32_t  f; /* dirtyY | is_rel   | 0      | 0          */
    int32_t  g; /* dirtyW | 0        | 0      | 0          */
    int32_t  h; /* dirtyH | 0        | 0      | 0          */
} SnapQgePacket;
_Static_assert(sizeof(SnapQgePacket) == 48, "SnapQgePacket must be 48 bytes");
_Static_assert(offsetof(SnapQgePacket, magic) == 0,  "SnapQgePacket.magic offset mismatch");
_Static_assert(offsetof(SnapQgePacket, type)  == 4,  "SnapQgePacket.type offset mismatch");
_Static_assert(offsetof(SnapQgePacket, flags) == 8,  "SnapQgePacket.flags offset mismatch");
_Static_assert(offsetof(SnapQgePacket, seq)   == 12, "SnapQgePacket.seq offset mismatch");
_Static_assert(offsetof(SnapQgePacket, a)     == 16, "SnapQgePacket.a offset mismatch");
_Static_assert(offsetof(SnapQgePacket, b)     == 20, "SnapQgePacket.b offset mismatch");
_Static_assert(offsetof(SnapQgePacket, c)     == 24, "SnapQgePacket.c offset mismatch");
_Static_assert(offsetof(SnapQgePacket, d)     == 28, "SnapQgePacket.d offset mismatch");
_Static_assert(offsetof(SnapQgePacket, e)     == 32, "SnapQgePacket.e offset mismatch");
_Static_assert(offsetof(SnapQgePacket, f)     == 36, "SnapQgePacket.f offset mismatch");
_Static_assert(offsetof(SnapQgePacket, g)     == 40, "SnapQgePacket.g offset mismatch");
_Static_assert(offsetof(SnapQgePacket, h)     == 44, "SnapQgePacket.h offset mismatch");

typedef int (*SnapAhbSendHandleFn)(const void *buffer, int socket_fd);

static pthread_mutex_t g_qge_lock = PTHREAD_MUTEX_INITIALIZER;
static bool g_qge_initialized = false;
static bool g_qge_enabled = false;
static bool g_qge_ahb_enabled = true;
static char g_qge_sock_path[256];
static int g_qge_fd = -1;
static int g_qge_deferred_close_fd = -1;
static bool g_qge_cursor_shape_dirty = false;

static inline void snapqge_lock(void)
{
    int rc = pthread_mutex_lock(&g_qge_lock);
    if (rc != 0) {
        static bool lock_err_logged = false;
        if (!lock_err_logged) {
            lock_err_logged = true;
            fprintf(stderr, "[SNAPVM-QGE] pthread_mutex_lock failed rc=%d (%s)\n", rc, strerror(rc));
        }
    }
}

static inline void snapqge_unlock(void)
{
    int rc = pthread_mutex_unlock(&g_qge_lock);
    if (rc != 0) {
        static bool unlock_err_logged = false;
        if (!unlock_err_logged) {
            unlock_err_logged = true;
            fprintf(stderr, "[SNAPVM-QGE] pthread_mutex_unlock failed rc=%d (%s)\n", rc, strerror(rc));
        }
    }
}

static inline bool snapqge_is_active(void)
{
    return __atomic_load_n(&g_qge_initialized, __ATOMIC_ACQUIRE) &&
           __atomic_load_n(&g_qge_enabled, __ATOMIC_ACQUIRE);
}

static DisplayChangeListener g_qge_dcl;
static QemuConsole *g_qge_con = NULL;
static DisplaySurface *g_qge_surface = NULL;
static bool g_qge_dirty = false;
static int g_qge_dirty_x0 = 0;
static int g_qge_dirty_y0 = 0;
static int g_qge_dirty_x1 = 0;
static int g_qge_dirty_y1 = 0;
static uint32_t g_qge_seq = 0;
static int g_qge_requested_refresh_ms = 16;
static int g_qge_active_refresh_ms = 16;

/* Double-buffered memfd for zero-copy 2D / SeaBIOS / VGA / cpu-shadow frames */
static int g_qge_memfd = -1;
static uint8_t *g_qge_shm = NULL;
static size_t g_qge_shm_total = 0;
static size_t g_qge_slot_bytes = 0;
static int g_qge_shm_w = 0;
static int g_qge_shm_h = 0;
static int g_qge_shm_stride = 0;
static int g_qge_slot_idx = 0;

/* Hardware cursor state for 2D surfaces */
static QEMUCursor *g_qge_cursor = NULL;
static int g_qge_cursor_x = 0;
static int g_qge_cursor_y = 0;
static bool g_qge_cursor_on = false;

/* Dynamic AHardwareBuffer_sendHandleToUnixSocket + swapchain slot cache */
static void *g_libandroid_handle = NULL;
static SnapAhbSendHandleFn g_ahb_send_fn = NULL;
static bool g_ahb_probed = false;
static void *g_ahb_cache[SNAPQGE_AHB_CACHE_SLOTS];
static uint32_t g_ahb_cache_w = 0;
static uint32_t g_ahb_cache_h = 0;

/* 2D-memfd <-> 3D-AHB arbitration state (prevents stale 2D refresh from clobbering active 3D AHB) */
static bool g_qge_3d_ahb_active = false;
static uint64_t g_qge_last_ahb_ns = 0;
static int g_qge_active_path = 0; /* 0=none, 1=2D-memfd-ZeroCopy, 2=3D-AHB-ZeroCopy */
static bool g_qge_ahb_unavail_logged = false;
static const void *g_qge_last_surface_data = NULL;
static uint64_t g_qge_last_push_ns = 0;
static uint64_t g_qge_dpy_updates = 0;
static uint64_t g_qge_ahb_frames = 0;
static uint64_t g_qge_shm_frames_sent = 0;
static uint64_t g_qge_shm_send_drops = 0;
static uint32_t g_qge_last_non_zero = 0;
static uint32_t g_qge_last_dst_rgb = 0;
static uint64_t g_qge_wddm_diag_start_ns = 0;
static bool g_qge_wddm_diag_logged = false;
#define SNAPQGE_LIVE_SYNC_HEARTBEAT_NS  (250000000ULL)  /* 250 ms live surface heartbeat for WDDM */
#define SNAPQGE_WDDM_DIAG_DELAY_NS      (2000000000ULL) /* 2 s delayed WDDM sample */
#define SNAPQGE_SWITCH_COOLDOWN_NS      (1000000000ULL) /* 1 s per-(w,h,src) dedup cooldown */
#define SNAPQGE_ACTIVE_AHB_GRACE_NS     (500000000ULL)  /* 500 ms active-AHB grace window in dpy_update */
#define SNAPQGE_BUILD_REV               "qge_rev_2026_12_30_b"

static uint32_t g_qge_switch_log_count = 0;
static int g_qge_last_switch_w = 0;
static int g_qge_last_switch_h = 0;
static const void *g_qge_last_switch_src = NULL;
static uint64_t g_qge_last_switch_log_ns = 0;
static uint32_t g_qge_switch_suppressed = 0;
static uint32_t g_qge_ptr_drop_log_count = 0;
static uint32_t g_qge_shm_err_log_count = 0;

static void snapqge_set_full_dirty_locked(int w, int h)
{
    if (w > 0 && h > 0) {
        g_qge_dirty = true;
        g_qge_dirty_x0 = 0;
        g_qge_dirty_y0 = 0;
        g_qge_dirty_x1 = w;
        g_qge_dirty_y1 = h;
    } else {
        g_qge_dirty = false;
        g_qge_dirty_x0 = 0;
        g_qge_dirty_y0 = 0;
        g_qge_dirty_x1 = 0;
        g_qge_dirty_y1 = 0;
    }
}

static DisplaySurface *snapqge_live_surface_locked(DisplayChangeListener *dcl)
{
    QemuConsole *con = (dcl != NULL && dcl->con != NULL) ? dcl->con : g_qge_con;
    if (con == NULL) {
        QemuConsole *def_con = qemu_console_lookup_default();
        if (def_con != NULL) {
            static bool con_recovered_logged = false;
            con = def_con;
            g_qge_con = def_con;
            if (!con_recovered_logged) {
                con_recovered_logged = true;
                fprintf(stderr, "[SNAPVM-QGE] recovered NULL console -> default con=%p\n", (void *)def_con);
            }
        }
    }
    if (con != NULL) {
        g_qge_con = con;
        DisplaySurface *live = qemu_console_surface(con);
        if (live != NULL && live->image != NULL) {
            g_qge_surface = live;
            return live;
        }
    }
    return (g_qge_surface != NULL && g_qge_surface->image != NULL) ? g_qge_surface : NULL;
}

static uint64_t snapqge_now_ns(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0;
    }
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}

/* Input keymap & stream reassembly buffer (accessed on QEMU main loop under BQL) */
static kbd_layout_t *g_qge_kbd_layout = NULL;
static bool g_qge_shift_held = false;
static uint8_t g_qge_rx_buf[sizeof(SnapQgePacket)];
static size_t g_qge_rx_len = 0;

/* One-shot telemetry & watchdog guards */
static int g_qge_sample_w = 0;
static int g_qge_sample_h = 0;
static uint32_t g_qge_sample_fmt = 0;
static bool g_qge_input_logged = false;
static bool g_qge_connect_err_logged = false;
static int g_qge_consecutive_black_samples = 0;
static bool g_qge_blackscreen_tripped = false;
static bool g_qge_saw_black_wddm = false;
static bool g_qge_black_recovery_logged = false;
static uint64_t g_qge_last_black_check_ns = 0;

static uint64_t snapqge_blackscreen_delay_ns(void)
{
    static uint64_t cached_ns = 0;
    if (cached_ns == 0) {
        uint64_t ms = 2000ULL;
        const char *env = getenv("SNAPVM_QGE_BLACKSCREEN_MS");
        if (env != NULL && env[0] != '\0') {
            char *endp = NULL;
            unsigned long parsed = strtoul(env, &endp, 10);
            if (endp != env && parsed >= 500UL && parsed <= 60000UL) {
                ms = (uint64_t)parsed;
            }
        }
        cached_ns = ms * 1000000ULL;
    }
    return cached_ns;
}

static void snapqge_reset_ahb_cache_locked(void)
{
    memset(g_ahb_cache, 0, sizeof(g_ahb_cache));
    g_ahb_cache_w = 0;
    g_ahb_cache_h = 0;
    g_qge_3d_ahb_active = false;
    g_qge_last_ahb_ns = 0;
}

static void snapqge_release_shm_locked(void)
{
    if (g_qge_shm != NULL && g_qge_shm_total > 0) {
        munmap(g_qge_shm, g_qge_shm_total);
    }
    if (g_qge_memfd >= 0) {
        close(g_qge_memfd);
    }
    g_qge_shm = NULL;
    g_qge_shm_total = 0;
    g_qge_slot_bytes = 0;
    g_qge_memfd = -1;
    g_qge_shm_w = 0;
    g_qge_shm_h = 0;
    g_qge_shm_stride = 0;
    g_qge_slot_idx = 0;
}

static void snapqge_flush_deferred_disconnect_locked(void)
{
    /* Must ONLY be called on QEMU's main loop thread (BQL held). */
    if (g_qge_deferred_close_fd >= 0) {
        qemu_set_fd_handler(g_qge_deferred_close_fd, NULL, NULL, NULL);
        close(g_qge_deferred_close_fd);
        g_qge_deferred_close_fd = -1;
    }
}

static void snapqge_disconnect_locked(void)
{
    /* Must ONLY be called on QEMU's main loop thread (BQL held). */
    snapqge_flush_deferred_disconnect_locked();
    if (g_qge_fd >= 0) {
        qemu_set_fd_handler(g_qge_fd, NULL, NULL, NULL);
        close(g_qge_fd);
        g_qge_fd = -1;
    }
    g_qge_rx_len = 0;
    snapqge_reset_ahb_cache_locked();
}

static void snapqge_disconnect_deferred_locked(void)
{
    /* Safe to call from non-BQL threads (e.g. Android MediaNDK AImageReader callback):
     * shuts down socket I/O immediately and defers qemu_set_fd_handler(..., NULL) + close()
     * to QEMU's main loop (BQL held) on the next snapqge_dpy_refresh(). */
    if (g_qge_fd >= 0) {
        shutdown(g_qge_fd, SHUT_RDWR);
        if (g_qge_deferred_close_fd < 0) {
            g_qge_deferred_close_fd = g_qge_fd;
        }
        g_qge_fd = -1;
    }
    g_qge_rx_len = 0;
    snapqge_reset_ahb_cache_locked();
}

static bool snapqge_send_all_ex_locked(const void *buf, size_t len, int attach_fd, bool on_main_loop)
{
    if (g_qge_fd < 0 || buf == NULL || len == 0) {
        return false;
    }
    const uint8_t *ptr = (const uint8_t *)buf;
    size_t sent = 0;
    bool fd_pending = (attach_fd >= 0);
    int eagain_retries = 0;

    while (sent < len) {
        struct msghdr msg;
        struct iovec iov;
        union {
            char buf[CMSG_SPACE(sizeof(int))];
            struct cmsghdr align;
        } u;

        memset(&msg, 0, sizeof(msg));
        iov.iov_base = (void *)(ptr + sent);
        iov.iov_len = len - sent;
        msg.msg_iov = &iov;
        msg.msg_iovlen = 1;

        if (fd_pending) {
            memset(&u, 0, sizeof(u));
            msg.msg_control = u.buf;
            msg.msg_controllen = sizeof(u.buf);
            struct cmsghdr *cmsg = CMSG_FIRSTHDR(&msg);
            if (cmsg != NULL) {
                cmsg->cmsg_level = SOL_SOCKET;
                cmsg->cmsg_type = SCM_RIGHTS;
                cmsg->cmsg_len = CMSG_LEN(sizeof(int));
                memcpy(CMSG_DATA(cmsg), &attach_fd, sizeof(int));
            }
        }

        ssize_t n = sendmsg(g_qge_fd, &msg, MSG_NOSIGNAL);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            if (errno == EAGAIN || errno == EWOULDBLOCK) {
                /* Drop non-critical frame instead of stalling QEMU's BQL */
                if (sent == 0 && !fd_pending) {
                    return false;
                }
                eagain_retries++;
                if (sent == 0 && eagain_retries > 25) {
                    return false;
                }
                if (eagain_retries > 250) {
                    fprintf(stderr, "[SNAPVM-QGE] socket send stalled mid-packet, disconnecting\n");
                    if (on_main_loop) {
                        snapqge_disconnect_locked();
                    } else {
                        snapqge_disconnect_deferred_locked();
                    }
                    return false;
                }
                g_usleep(200);
                continue;
            }
            fprintf(stderr, "[SNAPVM-QGE] socket write error errno=%d, disconnecting\n", errno);
            if (on_main_loop) {
                snapqge_disconnect_locked();
            } else {
                snapqge_disconnect_deferred_locked();
            }
            return false;
        }
        if (n == 0) {
            fprintf(stderr, "[SNAPVM-QGE] socket send EOF (peer closed), disconnecting\n");
            if (on_main_loop) {
                snapqge_disconnect_locked();
            } else {
                snapqge_disconnect_deferred_locked();
            }
            return false;
        }
        sent += (size_t)n;
        fd_pending = false;
    }
    return true;
}

static bool snapqge_send_all_locked(const void *buf, size_t len, int attach_fd)
{
    return snapqge_send_all_ex_locked(buf, len, attach_fd, true);
}

static void snapqge_send_cursor_pos_locked(void)
{
    if (g_qge_fd < 0) {
        return;
    }
    SnapQgePacket pkt;
    memset(&pkt, 0, sizeof(pkt));
    pkt.magic = SNAPQGE_MAGIC;
    pkt.type = SNAPQGE_MSG_CURSOR_POS;
    pkt.seq = ++g_qge_seq;
    pkt.a = g_qge_cursor_x;
    pkt.b = g_qge_cursor_y;
    pkt.c = g_qge_cursor_on ? 1 : 0;
    (void)snapqge_send_all_locked(&pkt, sizeof(pkt), -1);
}

static void snapqge_send_cursor_shape_locked(void)
{
    if (g_qge_fd < 0) {
        g_qge_cursor_shape_dirty = true;
        return;
    }
    QEMUCursor *c = g_qge_cursor;
    if (c == NULL || c->width <= 0 || c->height <= 0 ||
        c->width > SNAPQGE_MAX_CURSOR_DIM || c->height > SNAPQGE_MAX_CURSOR_DIM ||
        c->data == NULL) {
        SnapQgePacket pkt;
        memset(&pkt, 0, sizeof(pkt));
        pkt.magic = SNAPQGE_MAGIC;
        pkt.type = SNAPQGE_MSG_CURSOR_SHAPE;
        pkt.seq = ++g_qge_seq;
        pkt.a = 0;
        pkt.b = 0;
        pkt.c = 0;
        pkt.d = 0;
        pkt.e = 0;
        if (snapqge_send_all_locked(&pkt, sizeof(pkt), -1)) {
            g_qge_cursor_shape_dirty = false;
        }
        return;
    }
    const uint32_t w = (uint32_t)c->width;
    const uint32_t h = (uint32_t)c->height;
    const size_t px_count = (size_t)w * (size_t)h;
    const size_t payload_bytes = px_count * sizeof(uint32_t);
    const size_t total_bytes = sizeof(SnapQgePacket) + payload_bytes;
    uint8_t *msg = (uint8_t *)malloc(total_bytes);
    if (msg == NULL) {
        return;
    }
    SnapQgePacket pkt;
    memset(&pkt, 0, sizeof(pkt));
    pkt.magic = SNAPQGE_MAGIC;
    pkt.type = SNAPQGE_MSG_CURSOR_SHAPE;
    pkt.seq = ++g_qge_seq;
    pkt.a = (int32_t)w;
    pkt.b = (int32_t)h;
    pkt.c = c->hot_x;
    pkt.d = c->hot_y;
    pkt.e = (int32_t)payload_bytes;
    memcpy(msg, &pkt, sizeof(pkt));
    uint32_t *dst_rgba = (uint32_t *)(msg + sizeof(pkt));
    for (size_t i = 0; i < px_count; i++) {
        uint32_t argb = c->data[i];
        uint32_t a = (argb >> 24) & 0xFFu;
        uint32_t r = (argb >> 16) & 0xFFu;
        uint32_t g = (argb >> 8) & 0xFFu;
        uint32_t b = argb & 0xFFu;
        dst_rgba[i] = (a << 24) | (b << 16) | (g << 8) | r;
    }
    if (snapqge_send_all_locked(msg, total_bytes, -1)) {
        g_qge_cursor_shape_dirty = false;
    }
    free(msg);
}

static bool snapqge_ensure_shm_locked(int w, int h)
{
    if (w <= 0 || h <= 0 || w > 8192 || h > 8192) {
        return false;
    }
    const int stride = w * 4;
    if (g_qge_shm != NULL && g_qge_memfd >= 0 && g_qge_shm_w == w && g_qge_shm_h == h) {
        return true;
    }

    snapqge_release_shm_locked();
    const size_t slot_bytes = (size_t)stride * (size_t)h;
    const long pg = sysconf(_SC_PAGESIZE);
    const size_t page = (pg > 0) ? (size_t)pg : 4096u;
    const size_t aligned_slot = (slot_bytes + page - 1u) & ~(page - 1u);
    const size_t total = aligned_slot * 2u;

    int fd = (int)syscall(__NR_memfd_create, "snapqge_fb", MFD_CLOEXEC);
    if (fd < 0) {
        if (g_qge_shm_err_log_count < 8u) {
            g_qge_shm_err_log_count++;
            fprintf(stderr,
                    "[SNAPVM-QGE] memfd_create failed %dx%d errno=%d cap_reached=%u\n",
                    w, h, errno, (unsigned)(g_qge_shm_err_log_count >= 8u ? 1u : 0u));
        }
        return false;
    }
    if (ftruncate(fd, (off_t)total) != 0) {
        int saved_errno = errno;
        close(fd);
        if (g_qge_shm_err_log_count < 8u) {
            g_qge_shm_err_log_count++;
            fprintf(stderr,
                    "[SNAPVM-QGE] ftruncate failed total=%zu errno=%d cap_reached=%u\n",
                    total, saved_errno, (unsigned)(g_qge_shm_err_log_count >= 8u ? 1u : 0u));
        }
        return false;
    }
    void *mem = mmap(NULL, total, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (mem == MAP_FAILED) {
        int saved_errno = errno;
        close(fd);
        if (g_qge_shm_err_log_count < 8u) {
            g_qge_shm_err_log_count++;
            fprintf(stderr,
                    "[SNAPVM-QGE] mmap failed total=%zu errno=%d cap_reached=%u\n",
                    total, saved_errno, (unsigned)(g_qge_shm_err_log_count >= 8u ? 1u : 0u));
        }
        return false;
    }
    memset(mem, 0, total);
    g_qge_memfd = fd;
    g_qge_shm = (uint8_t *)mem;
    g_qge_shm_total = total;
    g_qge_slot_bytes = aligned_slot;
    g_qge_shm_w = w;
    g_qge_shm_h = h;
    g_qge_shm_stride = stride;
    g_qge_slot_idx = 0;

    SnapQgePacket init_pkt;
    memset(&init_pkt, 0, sizeof(init_pkt));
    init_pkt.magic = SNAPQGE_MAGIC;
    init_pkt.type = SNAPQGE_MSG_SHM_INIT;
    init_pkt.seq = ++g_qge_seq;
    init_pkt.a = w;
    init_pkt.b = h;
    init_pkt.c = stride;
    init_pkt.d = (int32_t)aligned_slot;
    init_pkt.e = 2; /* double-buffered */
    if (!snapqge_send_all_locked(&init_pkt, sizeof(init_pkt), g_qge_memfd)) {
        fprintf(stderr, "[SNAPVM-QGE] shm_init send failed for %dx%d — releasing memfd to retry on next frame\n",
                w, h);
        snapqge_release_shm_locked();
        return false;
    }
    fprintf(stderr, "[SNAPVM-QGE] shm_init %dx%d stride=%d slot_bytes=%zu (2x memfd)\n",
            w, h, stride, aligned_slot);
    return true;
}

static void snapqge_handle_key_bql(uint32_t sym, bool down)
{
    if (g_qge_kbd_layout == NULL) {
        g_qge_kbd_layout = kbd_layout_new(name2keysym, "en-us", NULL);
        if (g_qge_kbd_layout == NULL) {
            return;
        }
    }
    int code = keysym2scancode(g_qge_kbd_layout, (int)(sym & 0xFFFFu), NULL, down);
    int keycode = code & SCANCODE_KEYMASK;
    if (!keycode) {
        return;
    }
    if (sym == 0xFFE1u || sym == 0xFFE2u) {
        g_qge_shift_held = down;
        qemu_input_event_send_key_number(g_qge_con, keycode, down);
        return;
    }
    bool need_shift = (code & SCANCODE_SHIFT) != 0;
    if (down) {
        if (need_shift != g_qge_shift_held) {
            qemu_input_event_send_key_linux(g_qge_con, KEY_LEFTSHIFT, need_shift);
        }
        if (code & SCANCODE_ALTGR) {
            qemu_input_event_send_key_linux(g_qge_con, KEY_RIGHTALT, true);
        }
        if (code & SCANCODE_CTRL) {
            qemu_input_event_send_key_linux(g_qge_con, KEY_LEFTCTRL, true);
        }
    }
    qemu_input_event_send_key_number(g_qge_con, keycode, down);
    if (!down) {
        if (code & SCANCODE_CTRL) {
            qemu_input_event_send_key_linux(g_qge_con, KEY_LEFTCTRL, false);
        }
        if (code & SCANCODE_ALTGR) {
            qemu_input_event_send_key_linux(g_qge_con, KEY_RIGHTALT, false);
        }
        if (need_shift != g_qge_shift_held) {
            qemu_input_event_send_key_linux(g_qge_con, KEY_LEFTSHIFT, g_qge_shift_held);
        }
    }
}

static void snapqge_handle_pointer_bql(int32_t x, int32_t y, int32_t fb_w, int32_t fb_h,
                                       int32_t button_mask, int32_t is_rel)
{
    static const InputButton buttons[] = {
        INPUT_BUTTON_LEFT,
        INPUT_BUTTON_MIDDLE,
        INPUT_BUTTON_RIGHT,
        INPUT_BUTTON_WHEEL_UP,
        INPUT_BUTTON_WHEEL_DOWN,
    };
    if (!g_qge_input_logged) {
        g_qge_input_logged = true;
        fprintf(stderr,
                "[SNAPVM-QGE-INPUT] pointer x=%d y=%d fb=%dx%d shm=%dx%d btn=0x%x rel=%d con=%p\n",
                x, y, fb_w, fb_h, g_qge_shm_w, g_qge_shm_h, button_mask, is_rel, (void *)g_qge_con);
    }
    if (is_rel) {
        if (x != 0) {
            qemu_input_queue_rel(g_qge_con, INPUT_AXIS_X, x);
        }
        if (y != 0) {
            qemu_input_queue_rel(g_qge_con, INPUT_AXIS_Y, y);
        }
    } else {
        int eff_w = (fb_w > 0) ? fb_w : g_qge_shm_w;
        int eff_h = (fb_h > 0) ? fb_h : g_qge_shm_h;
        if (eff_w > 0 && eff_h > 0) {
            int clamped_x = x < 0 ? 0 : (x >= eff_w ? eff_w - 1 : x);
            int clamped_y = y < 0 ? 0 : (y >= eff_h ? eff_h - 1 : y);
            qemu_input_queue_abs(g_qge_con, INPUT_AXIS_X, clamped_x, 0, eff_w - 1);
            qemu_input_queue_abs(g_qge_con, INPUT_AXIS_Y, clamped_y, 0, eff_h - 1);
        } else if (g_qge_ptr_drop_log_count < 8u) {
            g_qge_ptr_drop_log_count++;
            fprintf(stderr,
                    "[SNAPVM-QGE-INPUT] dropped_abs_pointer x=%d y=%d fb=%dx%d shm=%dx%d cap_reached=%u\n",
                    x, y, fb_w, fb_h, g_qge_shm_w, g_qge_shm_h,
                    (unsigned)(g_qge_ptr_drop_log_count >= 8u ? 1u : 0u));
        }
    }
    for (size_t i = 0; i < ARRAY_SIZE(buttons); i++) {
        qemu_input_queue_btn(g_qge_con, buttons[i], (button_mask & (1 << i)) != 0);
    }
    qemu_input_event_sync();
}

static void snapqge_on_host_readable(void *opaque)
{
    (void)opaque;
    if (g_qge_fd < 0) {
        return;
    }
    for (;;) {
        ssize_t n = recv(g_qge_fd, g_qge_rx_buf + g_qge_rx_len,
                         sizeof(SnapQgePacket) - g_qge_rx_len, MSG_DONTWAIT);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            if (errno == EAGAIN || errno == EWOULDBLOCK) {
                break;
            }
            fprintf(stderr, "[SNAPVM-QGE] socket recv error errno=%d, disconnecting\n", errno);
            snapqge_lock();
            snapqge_disconnect_locked();
            snapqge_unlock();
            break;
        }
        if (n == 0) {
            fprintf(stderr, "[SNAPVM-QGE] socket recv EOF (host closed), disconnecting\n");
            snapqge_lock();
            snapqge_disconnect_locked();
            snapqge_unlock();
            break;
        }
        g_qge_rx_len += (size_t)n;
        if (g_qge_rx_len < sizeof(SnapQgePacket)) {
            continue;
        }
        SnapQgePacket pkt;
        memcpy(&pkt, g_qge_rx_buf, sizeof(pkt));
        g_qge_rx_len = 0;
        if (pkt.magic != SNAPQGE_MAGIC) {
            continue;
        }
        switch (pkt.type) {
        case SNAPQGE_MSG_INPUT_POINTER:
            snapqge_handle_pointer_bql(pkt.a, pkt.b, pkt.c, pkt.d, pkt.e, pkt.f);
            break;
        case SNAPQGE_MSG_INPUT_KEY:
            snapqge_handle_key_bql((uint32_t)pkt.a, pkt.b != 0);
            break;
        case SNAPQGE_MSG_SET_REFRESH: {
            int hz = pkt.a;
            if (hz < 15) hz = 15;
            if (hz > 240) hz = 240;
            int ms = 1000 / hz;
            if (ms < 4) ms = 4;
            g_qge_requested_refresh_ms = ms;
            int effective_ms = (g_qge_3d_ahb_active && ms > 4) ? 4 : ms;
            g_qge_active_refresh_ms = effective_ms;
            qemu_console_listener_set_refresh(&g_qge_dcl, (uint64_t)effective_ms);
            fprintf(stderr, "[SNAPVM-QGE] refresh rate -> %dHz (%dms, dcl=%dms)\n", hz, ms, effective_ms);
            break;
        }
        default:
            break;
        }
    }
}

static bool snapqge_try_connect_locked(void)
{
    /* Must ONLY be called on QEMU's main loop thread (BQL held). */
    snapqge_flush_deferred_disconnect_locked();
    if (g_qge_fd >= 0) {
        return true;
    }
    if (!g_qge_enabled || g_qge_sock_path[0] == '\0') {
        return false;
    }
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        return false;
    }
    struct sockaddr_un addr;
    memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    snprintf(addr.sun_path, sizeof(addr.sun_path), "%s", g_qge_sock_path);
    if (connect(fd, (struct sockaddr *)&addr, sizeof(addr)) != 0) {
        int err = errno;
        if (!g_qge_connect_err_logged) {
            g_qge_connect_err_logged = true;
            fprintf(stderr, "[SNAPVM-QGE] connect(%s) failed errno=%d (%s)\n",
                    g_qge_sock_path, err, strerror(err));
        }
        close(fd);
        return false;
    }
    g_qge_connect_err_logged = false;
    int flags = fcntl(fd, F_GETFL, 0);
    if (flags >= 0) {
        fcntl(fd, F_SETFL, flags | O_NONBLOCK);
    }
    int sndbuf = 256 * 1024;
    setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &sndbuf, sizeof(sndbuf));
    g_qge_fd = fd;
    g_qge_rx_len = 0;
    g_qge_input_logged = false;
    g_qge_sample_w = 0;
    g_qge_sample_h = 0;
    g_qge_sample_fmt = 0;
    snapqge_reset_ahb_cache_locked();
    /* Force SHM & cursor re-announcement to the newly connected host */
    g_qge_shm_w = 0;
    g_qge_shm_h = 0;
    g_qge_cursor_shape_dirty = true;
    qemu_set_fd_handler(g_qge_fd, snapqge_on_host_readable, NULL, NULL);
    fprintf(stderr, "[SNAPVM-QGE] connected to host socket %s\n", g_qge_sock_path);
    if (g_qge_cursor != NULL) {
        snapqge_send_cursor_shape_locked();
        snapqge_send_cursor_pos_locked();
    }
    return true;
}

static void snapqge_push_surface_locked(DisplaySurface *surface, int x0, int y0, int x1, int y1)
{
    if (surface == NULL || surface->image == NULL) {
        return;
    }
    const int w = surface_width(surface);
    const int h = surface_height(surface);
    const int bpp = surface_bytes_per_pixel(surface);
    const int src_stride = surface_stride(surface);
    const pixman_format_code_t fmt = surface_format(surface);
    const int fmt_type = PIXMAN_FORMAT_TYPE(fmt);
    const uint8_t *src = (const uint8_t *)surface_data(surface);
    if (w <= 0 || h <= 0 || (bpp != 4 && bpp != 3 && bpp != 2) || src == NULL || src_stride < w * bpp) {
        return;
    }
    if (!snapqge_try_connect_locked()) {
        return;
    }
    const bool resized = (g_qge_shm_w != w || g_qge_shm_h != h || g_qge_shm == NULL);
    if (!snapqge_ensure_shm_locked(w, h)) {
        return;
    }
    if (resized) {
        x0 = 0;
        y0 = 0;
        x1 = w;
        y1 = h;
    } else {
        if (x0 < 0) x0 = 0;
        if (y0 < 0) y0 = 0;
        if (x1 > w) x1 = w;
        if (y1 > h) y1 = h;
        if (x1 <= x0 || y1 <= y0) {
            return;
        }
    }

    const int next_slot = g_qge_slot_idx ^ 1;
    uint8_t *dst_base = g_qge_shm + (size_t)next_slot * g_qge_slot_bytes;
    const int dst_stride = g_qge_shm_stride;

#if defined(__ARM_NEON) || defined(__ARM_NEON__)
    uint8x16_t alpha_ff = vdupq_n_u8(0xff);
#endif
    /* Copy full frame into next_slot so double-buffer flip is always self-contained & tear-free */
    if (bpp == 2) {
        for (int row = 0; row < h; row++) {
            const uint16_t *src_row = (const uint16_t *)(src + (size_t)row * (size_t)src_stride);
            uint32_t *dst_row = (uint32_t *)(dst_base + (size_t)row * (size_t)dst_stride);
            for (int col = 0; col < w; col++) {
                uint16_t px = src_row[col];
                uint32_t r = (uint32_t)((px >> 11) & 0x1fu);
                uint32_t g = (uint32_t)((px >> 5) & 0x3fu);
                uint32_t b = (uint32_t)(px & 0x1fu);
                uint32_t r8 = (r << 3) | (r >> 2);
                uint32_t g8 = (g << 2) | (g >> 4);
                uint32_t b8 = (b << 3) | (b >> 2);
                dst_row[col] = r8 | (g8 << 8) | (b8 << 16) | 0xFF000000U;
            }
        }
    } else if (bpp == 3) {
        const bool is_rgb = (fmt_type == PIXMAN_TYPE_ABGR || fmt_type == PIXMAN_TYPE_RGBA);
        for (int row = 0; row < h; row++) {
            const uint8_t *src_row = src + (size_t)row * (size_t)src_stride;
            uint32_t *dst_u32 = (uint32_t *)(dst_base + (size_t)row * (size_t)dst_stride);
            for (int col = 0; col < w; col++) {
                uint32_t r = is_rgb ? (uint32_t)src_row[col * 3 + 0] : (uint32_t)src_row[col * 3 + 2];
                uint32_t g = (uint32_t)src_row[col * 3 + 1];
                uint32_t b = is_rgb ? (uint32_t)src_row[col * 3 + 2] : (uint32_t)src_row[col * 3 + 0];
                dst_u32[col] = r | (g << 8) | (b << 16) | 0xFF000000U;
            }
        }
    } else if (fmt_type == PIXMAN_TYPE_ABGR) {
        /* Little-endian memory layout [R, G, B, X/A] -> force opaque alpha 0xFF */
        for (int row = 0; row < h; row++) {
            const uint8_t *src_row = src + (size_t)row * (size_t)src_stride;
            uint8_t *dst_row = dst_base + (size_t)row * (size_t)dst_stride;
            int col = 0;
#if defined(__ARM_NEON) || defined(__ARM_NEON__)
            for (; col + 16 <= w; col += 16) {
                uint8x16x4_t rgbx = vld4q_u8(src_row + col * 4);
                uint8x16x4_t rgba;
                rgba.val[0] = rgbx.val[0];
                rgba.val[1] = rgbx.val[1];
                rgba.val[2] = rgbx.val[2];
                rgba.val[3] = vorrq_u8(rgbx.val[3], alpha_ff);
                vst4q_u8(dst_row + col * 4, rgba);
            }
#endif
            const uint32_t *src_u32 = (const uint32_t *)src_row;
            uint32_t *dst_u32 = (uint32_t *)dst_row;
            for (; col < w; col++) {
                dst_u32[col] = src_u32[col] | 0xFF000000U;
            }
        }
    } else if (fmt_type == PIXMAN_TYPE_BGRA || fmt_type == PIXMAN_TYPE_RGBA) {
        const bool swap_rb = (fmt_type == PIXMAN_TYPE_RGBA);
        for (int row = 0; row < h; row++) {
            const uint8_t *src_row = src + (size_t)row * (size_t)src_stride;
            uint8_t *dst_row = dst_base + (size_t)row * (size_t)dst_stride;
            for (int col = 0; col < w; col++) {
                uint32_t r = swap_rb ? src_row[col * 4 + 3] : src_row[col * 4 + 1];
                uint32_t g = src_row[col * 4 + 2];
                uint32_t b = swap_rb ? src_row[col * 4 + 1] : src_row[col * 4 + 3];
                ((uint32_t *)dst_row)[col] = r | (g << 8) | (b << 16) | 0xFF000000U;
            }
        }
    } else {
        /* PIXMAN_TYPE_ARGB (PIXMAN_x8r8g8b8 / PIXMAN_a8r8g8b8): little-endian [B, G, R, X/A] -> [R, G, B, 0xFF] */
        for (int row = 0; row < h; row++) {
            const uint8_t *src_row = src + (size_t)row * (size_t)src_stride;
            uint8_t *dst_row = dst_base + (size_t)row * (size_t)dst_stride;
            int col = 0;
#if defined(__ARM_NEON) || defined(__ARM_NEON__)
            for (; col + 16 <= w; col += 16) {
                uint8x16x4_t bgrx = vld4q_u8(src_row + col * 4);
                uint8x16x4_t rgba;
                rgba.val[0] = bgrx.val[2];
                rgba.val[1] = bgrx.val[1];
                rgba.val[2] = bgrx.val[0];
                rgba.val[3] = vorrq_u8(bgrx.val[3], alpha_ff);
                vst4q_u8(dst_row + col * 4, rgba);
            }
#endif
            uint32_t *dst_u32 = (uint32_t *)dst_row;
            for (; col < w; col++) {
                uint32_t r = (uint32_t)src_row[col * 4 + 2];
                uint32_t g = (uint32_t)src_row[col * 4 + 1];
                uint32_t b = (uint32_t)src_row[col * 4 + 0];
                dst_u32[col] = r | (g << 8) | (b << 16) | 0xFF000000U;
            }
        }
    }

    const uint64_t now_ns = snapqge_now_ns();
    const uint64_t diag_delay_ns = snapqge_blackscreen_delay_ns();
    const bool mode_sample_due = (g_qge_sample_w != w || g_qge_sample_h != h || g_qge_sample_fmt != (uint32_t)fmt);
    const bool wddm_diag_due = (!g_qge_wddm_diag_logged &&
                                g_qge_wddm_diag_start_ns > 0 &&
                                now_ns > g_qge_wddm_diag_start_ns &&
                                (now_ns - g_qge_wddm_diag_start_ns) >= diag_delay_ns);
    const bool periodic_black_check = (g_qge_wddm_diag_start_ns > 0 &&
                                       now_ns > g_qge_last_black_check_ns &&
                                       (now_ns - g_qge_last_black_check_ns) >= 1000000000ULL);
    if (mode_sample_due || wddm_diag_due || periodic_black_check) {
        int sampled = 0;
        int non_zero = 0;
        int src_non_zero = 0;
        uint32_t first_src_rgb = 0u;
        uint32_t first_dst_rgb = 0u;
        const int step_y = h > 16 ? h / 16 : 1;
        const int step_x = w > 16 ? w / 16 : 1;
        for (int sy = 0; sy < h && sampled < 256; sy += step_y) {
            const uint8_t *drow = dst_base + (size_t)sy * (size_t)dst_stride;
            const uint8_t *raw_row = src + (size_t)sy * (size_t)src_stride;
            for (int sx = 0; sx < w && sampled < 256; sx += step_x) {
                /* dst_base is RGBA_8888 ([R, G, B, A]); decode canonical 0x00RRGGBB */
                const uint8_t *dp = drow + (size_t)sx * 4u;
                uint32_t dst_rgb = ((uint32_t)dp[0] << 16) | ((uint32_t)dp[1] << 8) | (uint32_t)dp[2];
                uint32_t src_rgb = 0u;
                if (bpp == 4) {
                    const uint8_t *p4 = raw_row + (size_t)sx * 4u;
                    if (fmt_type == PIXMAN_TYPE_ABGR) {
                        src_rgb = ((uint32_t)p4[0] << 16) | ((uint32_t)p4[1] << 8) | (uint32_t)p4[2];
                    } else if (fmt_type == PIXMAN_TYPE_BGRA) {
                        src_rgb = ((uint32_t)p4[1] << 16) | ((uint32_t)p4[2] << 8) | (uint32_t)p4[3];
                    } else if (fmt_type == PIXMAN_TYPE_RGBA) {
                        src_rgb = ((uint32_t)p4[3] << 16) | ((uint32_t)p4[2] << 8) | (uint32_t)p4[1];
                    } else {
                        /* PIXMAN_TYPE_ARGB (PIXMAN_x8r8g8b8): little-endian [B, G, R, X] -> 0x00RRGGBB */
                        src_rgb = ((uint32_t)p4[2] << 16) | ((uint32_t)p4[1] << 8) | (uint32_t)p4[0];
                    }
                } else if (bpp == 3) {
                    const uint8_t *p3 = raw_row + (size_t)sx * 3u;
                    const bool is_rgb3 = (fmt_type == PIXMAN_TYPE_ABGR || fmt_type == PIXMAN_TYPE_RGBA);
                    src_rgb = is_rgb3
                        ? (((uint32_t)p3[0] << 16) | ((uint32_t)p3[1] << 8) | (uint32_t)p3[2])
                        : (((uint32_t)p3[2] << 16) | ((uint32_t)p3[1] << 8) | (uint32_t)p3[0]);
                } else if (bpp == 2) {
                    uint16_t raw16 = 0u;
                    memcpy(&raw16, raw_row + (size_t)sx * 2u, sizeof(raw16));
                    uint32_t r = ((uint32_t)(raw16 >> 11) & 0x1fu) << 3;
                    uint32_t g = ((uint32_t)(raw16 >> 5) & 0x3fu) << 2;
                    uint32_t b = ((uint32_t)raw16 & 0x1fu) << 3;
                    src_rgb = (r << 16) | (g << 8) | b;
                }
                sampled++;
                if (src_rgb != 0u) {
                    if (src_non_zero == 0) {
                        first_src_rgb = src_rgb;
                    }
                    src_non_zero++;
                }
                if (dst_rgb != 0u) {
                    if (non_zero == 0) {
                        first_dst_rgb = dst_rgb;
                    }
                    non_zero++;
                }
            }
        }
        g_qge_last_non_zero = (uint32_t)non_zero;
        g_qge_last_dst_rgb = first_dst_rgb;
        g_qge_last_black_check_ns = now_ns;
        if (non_zero > 0) {
            bool was_black = g_qge_blackscreen_tripped || g_qge_saw_black_wddm;
            g_qge_consecutive_black_samples = 0;
            g_qge_blackscreen_tripped = false;
            g_qge_saw_black_wddm = false;
            if (was_black && !g_qge_black_recovery_logged) {
                g_qge_black_recovery_logged = true;
                fprintf(stderr,
                        "[SNAPVM-QGE] blackscreen_recovered w=%d h=%d srcNz=%d/%d dstNz=%d/%d "
                        "firstSrcRgb=0x%06x firstDstRgb=0x%06x shmFrames=%llu ahbFrames=%llu dpyUpdates=%llu "
                        "con=%p ds=%p src=%p\n",
                        w, h, src_non_zero, sampled, non_zero, sampled,
                        first_src_rgb, first_dst_rgb,
                        (unsigned long long)g_qge_shm_frames_sent,
                        (unsigned long long)g_qge_ahb_frames,
                        (unsigned long long)g_qge_dpy_updates,
                        (void *)g_qge_con, (void *)surface, (const void *)src);
            }
        } else if (g_qge_wddm_diag_start_ns > 0 &&
                   now_ns > g_qge_wddm_diag_start_ns &&
                   (now_ns - g_qge_wddm_diag_start_ns) >= diag_delay_ns) {
            g_qge_saw_black_wddm = true;
            g_qge_consecutive_black_samples++;
            if (g_qge_consecutive_black_samples >= 2 && !g_qge_blackscreen_tripped) {
                g_qge_blackscreen_tripped = true;
                g_qge_black_recovery_logged = false;
                fprintf(stderr,
                        "[SNAPVM-QGE-WATCHDOG] sustained_all_black samples=%d w=%d h=%d ahbFrames=%llu dpyUpdates=%llu "
                        "con=%p ds=%p src=%p fmt=0x%x bpp=%d stride=%d srcNz=%d/%d dstNz=%d/%d "
                        "firstSrcRgb=0x%06x firstDstRgb=0x%06x\n",
                        g_qge_consecutive_black_samples, w, h,
                        (unsigned long long)g_qge_ahb_frames,
                        (unsigned long long)g_qge_dpy_updates,
                        (void *)g_qge_con, (void *)surface, (const void *)src,
                        (unsigned)fmt, bpp, src_stride,
                        src_non_zero, sampled, non_zero, sampled,
                        first_src_rgb, first_dst_rgb);
                if (&snapvm_vmvga_on_qge_black != NULL) {
                    snapvm_vmvga_on_qge_black();
                }
            }
        }
        if (mode_sample_due) {
            g_qge_sample_w = w;
            g_qge_sample_h = h;
            g_qge_sample_fmt = (uint32_t)fmt;
            fprintf(stderr,
                    "[SNAPVM-QGE] surface_sample %dx%d format=0x%x bpp=%d stride=%d "
                    "nonZeroPixels=%d/%d srcNz=%d/%d firstSrcRgb=0x%06x firstDstRgb=0x%06x "
                    "con=%p ds=%p src=%p\n",
                    w, h, (unsigned)fmt, bpp, src_stride,
                    non_zero, sampled, src_non_zero, sampled,
                    first_src_rgb, first_dst_rgb,
                    (void *)g_qge_con, (void *)surface, (const void *)src);
        }
        if (wddm_diag_due) {
            g_qge_wddm_diag_logged = true;
            if (non_zero == 0) {
                g_qge_saw_black_wddm = true;
            }
            fprintf(stderr,
                    "[SNAPVM-QGE-DIAG] wddm_sample w=%d h=%d nonZero=%d/%d srcNz=%d/%d "
                    "firstSrcRgb=0x%06x firstDstRgb=0x%06x shmFrames=%llu ahbFrames=%llu dpyUpdates=%llu "
                    "con=%p ds=%p src=%p fmt=0x%x bpp=%d stride=%d\n",
                    w, h, non_zero, sampled, src_non_zero, sampled,
                    first_src_rgb, first_dst_rgb,
                    (unsigned long long)g_qge_shm_frames_sent,
                    (unsigned long long)g_qge_ahb_frames,
                    (unsigned long long)g_qge_dpy_updates,
                    (void *)g_qge_con, (void *)surface, (const void *)src,
                    (unsigned)fmt, bpp, src_stride);
        }
    }

    /* Blend hardware cursor onto RGBA frame when active (QEMUCursor data is 0xAABBGGRR per ui/cursor.c:35 & vmware_vga.c:4481) */
    QEMUCursor *c = g_qge_cursor;
    if (c != NULL && g_qge_cursor_on && c->width > 0 && c->height > 0) {
        int cx0 = g_qge_cursor_x - c->hot_x;
        int cy0 = g_qge_cursor_y - c->hot_y;
        for (int r = 0; r < c->height; r++) {
            int py = cy0 + r;
            if (py < 0 || py >= h) continue;
            uint8_t *out_row = dst_base + (size_t)py * (size_t)dst_stride;
            for (int col = 0; col < c->width; col++) {
                int px = cx0 + col;
                if (px < 0 || px >= w) continue;
                uint32_t pixel = c->data[r * c->width + col];
                uint8_t a = (uint8_t)((pixel >> 24) & 0xffu);
                if (a == 0) continue;
                uint8_t cr = (uint8_t)(pixel & 0xffu);
                uint8_t cg = (uint8_t)((pixel >> 8) & 0xffu);
                uint8_t cb = (uint8_t)((pixel >> 16) & 0xffu);
                uint8_t *p = out_row + px * 4;
                if (a == 255) {
                    p[0] = cr; p[1] = cg; p[2] = cb; p[3] = 0xff;
                } else {
                    uint8_t inv = (uint8_t)(255u - a);
                    p[0] = (uint8_t)((cr * a + p[0] * inv) / 255u);
                    p[1] = (uint8_t)((cg * a + p[1] * inv) / 255u);
                    p[2] = (uint8_t)((cb * a + p[2] * inv) / 255u);
                    p[3] = 0xff;
                }
            }
        }
    }

    if (resized) {
        /* Sync initial converted frame into both double-buffer slots so neither slot stays all-black */
        uint8_t *other_base = g_qge_shm + (size_t)(next_slot ^ 1) * g_qge_slot_bytes;
        const size_t frame_bytes = (size_t)dst_stride * (size_t)h;
        if (other_base != dst_base && frame_bytes <= g_qge_slot_bytes) {
            memcpy(other_base, dst_base, frame_bytes);
        }
    }

    g_qge_slot_idx = next_slot;
    SnapQgePacket frame_pkt;
    memset(&frame_pkt, 0, sizeof(frame_pkt));
    frame_pkt.magic = SNAPQGE_MAGIC;
    frame_pkt.type = SNAPQGE_MSG_SHM_FRAME;
    frame_pkt.seq = ++g_qge_seq;
    frame_pkt.a = w;
    frame_pkt.b = h;
    frame_pkt.c = dst_stride;
    frame_pkt.d = next_slot;
    frame_pkt.e = x0;
    frame_pkt.f = y0;
    frame_pkt.g = x1 - x0;
    frame_pkt.h = y1 - y0;
    if (snapqge_send_all_locked(&frame_pkt, sizeof(frame_pkt), -1)) {
        g_qge_shm_frames_sent++;
        g_qge_last_surface_data = src;
        g_qge_last_push_ns = now_ns;
        if (g_qge_active_path != 1) {
            g_qge_active_path = 1;
            fprintf(stderr, "[SNAPVM-QGE] Active frame path -> 2D-memfd-ZeroCopy (%dx%d)\n", w, h);
        }
    } else {
        g_qge_shm_send_drops++;
    }
}

static void snapqge_dpy_update(DisplayChangeListener *dcl, int x, int y, int w, int h)
{
    if (w <= 0 || h <= 0) {
        return;
    }
    snapqge_lock();
    g_qge_dpy_updates++;
    const uint64_t now_ns = snapqge_now_ns();
    if (g_qge_wddm_diag_start_ns == 0) {
        g_qge_wddm_diag_start_ns = now_ns;
    }
    if (g_qge_3d_ahb_active) {
        const uint64_t last_ahb_submit_ns = g_qge_last_ahb_ns;
        if (last_ahb_submit_ns > 0 &&
            now_ns >= last_ahb_submit_ns &&
            (now_ns - last_ahb_submit_ns) < SNAPQGE_ACTIVE_AHB_GRACE_NS) {
            /* Active 3D-AHB stream within 500 ms grace window: suppress spurious
             * mid-stream dpy_update latch release so 2D-memfd never flashes over Aero. */
            snapqge_unlock();
            return;
        }
        DisplaySurface *ds = snapqge_live_surface_locked(dcl);
        g_qge_3d_ahb_active = false;
        g_qge_last_ahb_ns = 0;
        if (ds != NULL && ds->image != NULL) {
            snapqge_set_full_dirty_locked(surface_width(ds), surface_height(ds));
        }
        fprintf(stderr,
                "[SNAPVM-QGE] Releasing 3D-AHB latch -> 2D-memfd (reason=dpy_update %dx%d+%d+%d elapsedMs=%llu)\n",
                w, h, x, y,
                (unsigned long long)((last_ahb_submit_ns > 0 && now_ns >= last_ahb_submit_ns)
                    ? ((now_ns - last_ahb_submit_ns) / 1000000ULL)
                    : 0ULL));
    } else {
        (void)snapqge_live_surface_locked(dcl);
    }
    if (!g_qge_dirty) {
        g_qge_dirty = true;
        g_qge_dirty_x0 = x;
        g_qge_dirty_y0 = y;
        g_qge_dirty_x1 = x + w;
        g_qge_dirty_y1 = y + h;
    } else {
        if (x < g_qge_dirty_x0) g_qge_dirty_x0 = x;
        if (y < g_qge_dirty_y0) g_qge_dirty_y0 = y;
        if (x + w > g_qge_dirty_x1) g_qge_dirty_x1 = x + w;
        if (y + h > g_qge_dirty_y1) g_qge_dirty_y1 = y + h;
    }
    snapqge_unlock();
}

static void snapqge_dpy_switch(DisplayChangeListener *dcl, DisplaySurface *new_surface)
{
    snapqge_lock();
    if (dcl != NULL && dcl->con != NULL) {
        g_qge_con = dcl->con;
    }
    DisplaySurface *ds = (new_surface != NULL && new_surface->image != NULL)
        ? new_surface
        : snapqge_live_surface_locked(dcl);
    g_qge_surface = ds;
    if (ds != NULL && ds->image != NULL) {
        int w = surface_width(ds);
        int h = surface_height(ds);
        const void *new_src = surface_data(ds);
        uint64_t now = snapqge_now_ns();
        bool same_switch_sig = (w == g_qge_last_switch_w && h == g_qge_last_switch_h && new_src == g_qge_last_switch_src);
        bool switch_cooldown_ok = !same_switch_sig ||
                                  now == 0 || g_qge_last_switch_log_ns == 0 ||
                                  (now - g_qge_last_switch_log_ns) >= SNAPQGE_SWITCH_COOLDOWN_NS;
        if (new_src != g_qge_last_surface_data && g_qge_switch_log_count < 24u) {
            if (switch_cooldown_ok) {
                g_qge_switch_log_count++;
                fprintf(stderr,
                        "[SNAPVM-QGE] dpy_switch %dx%d fmt=0x%x stride=%d con=%p ds=%p oldSrc=%p newSrc=%p suppressed=%u cap_reached=%u\n",
                        w, h, (unsigned)surface_format(ds), surface_stride(ds),
                        (void *)g_qge_con, (void *)ds, g_qge_last_surface_data, new_src,
                        g_qge_switch_suppressed, (unsigned)(g_qge_switch_log_count >= 24u ? 1u : 0u));
                g_qge_last_switch_w = w;
                g_qge_last_switch_h = h;
                g_qge_last_switch_src = new_src;
                g_qge_last_switch_log_ns = now;
                g_qge_switch_suppressed = 0;
            } else {
                g_qge_switch_suppressed++;
            }
        }
        /* Reset surface_sample guard so same-size 1024x768 pageflip=1 logs fresh src/dst telemetry */
        g_qge_sample_w = 0;
        g_qge_sample_h = 0;
        g_qge_sample_fmt = 0;
        /* Arm one-shot 2-second WDDM diagnostic sample whenever switching to desktop/WDDM resolution */
        if (w >= 800 && h >= 600) {
            g_qge_wddm_diag_start_ns = now;
            g_qge_wddm_diag_logged = false;
        }
        /* Release 3D-AHB latch on a real 2D surface switch / resolution change so the new
         * DisplaySurface (e.g., shutdown sid or mode switch) pushes immediately to 2D-memfd. */
        if (g_qge_3d_ahb_active) {
            g_qge_3d_ahb_active = false;
            g_qge_last_ahb_ns = 0;
            fprintf(stderr,
                    "[SNAPVM-QGE] Releasing 3D-AHB latch -> 2D-memfd (reason=dpy_switch %dx%d)\n",
                    w, h);
        }
        /* Always set full-frame dirty bounds & push immediately even on same-size pageflip=1 */
        snapqge_set_full_dirty_locked(w, h);
        g_qge_dirty = false;
        snapqge_push_surface_locked(ds, 0, 0, w, h);
    }
    snapqge_unlock();
}

static void snapqge_dpy_gl_scanout_disable(DisplayChangeListener *dcl)
{
    snapqge_lock();
    g_qge_3d_ahb_active = false;
    g_qge_last_ahb_ns = 0;
    DisplaySurface *ds = snapqge_live_surface_locked(dcl);
    if (ds != NULL && ds->image != NULL) {
        int w = surface_width(ds);
        int h = surface_height(ds);
        g_qge_dirty = false;
        snapqge_push_surface_locked(ds, 0, 0, w, h);
    }
    snapqge_unlock();
}

static void snapqge_dpy_refresh(DisplayChangeListener *dcl)
{
    if (dcl != NULL && dcl->con != NULL) {
        qemu_console_hw_update(dcl->con);
    }
    snapqge_lock();
    snapqge_flush_deferred_disconnect_locked();
    if (g_qge_fd < 0) {
        (void)snapqge_try_connect_locked();
    } else if (g_qge_cursor_shape_dirty && g_qge_cursor != NULL) {
        snapqge_send_cursor_shape_locked();
        snapqge_send_cursor_pos_locked();
    }
    DisplaySurface *ds = snapqge_live_surface_locked(dcl);
    uint64_t now = snapqge_now_ns();
    if (g_qge_3d_ahb_active) {
        int want_dcl_ms = (g_qge_requested_refresh_ms > 4) ? 4 : g_qge_requested_refresh_ms;
        bool need_dcl_update = (g_qge_active_refresh_ms != want_dcl_ms);
        if (need_dcl_update) {
            g_qge_active_refresh_ms = want_dcl_ms;
        }
        if (!g_qge_wddm_diag_logged &&
            g_qge_wddm_diag_start_ns > 0 &&
            now > g_qge_wddm_diag_start_ns &&
            (now - g_qge_wddm_diag_start_ns) >= SNAPQGE_WDDM_DIAG_DELAY_NS) {
            g_qge_wddm_diag_logged = true;
            fprintf(stderr,
                    "[SNAPVM-QGE-DIAG] wddm_sample w=%u h=%u nonZero=-1/0 ahbFrames=%llu dpyUpdates=%llu\n",
                    g_ahb_cache_w, g_ahb_cache_h,
                    (unsigned long long)g_qge_ahb_frames,
                    (unsigned long long)g_qge_dpy_updates);
        }
        /* Stay latched on 3D-AHB-ZeroCopy across idle periods indefinitely so stale 2D-memfd
         * boot pixels never overwrite a static Aero desktop. Only real 2D transitions
         * (dpy_update, dpy_switch, gl_scanout_disable, force_2d_memfd, or AHB send failure)
         * release this latch; cursor IPC continues above and via mouse_set/cursor_define. */
        g_qge_dirty = false;
        snapqge_unlock();
        if (need_dcl_update) {
            qemu_console_listener_set_refresh(&g_qge_dcl, (uint64_t)want_dcl_ms);
        }
        return;
    }
    if (g_qge_active_refresh_ms != g_qge_requested_refresh_ms) {
        int restore_ms = g_qge_requested_refresh_ms;
        g_qge_active_refresh_ms = restore_ms;
        snapqge_unlock();
        qemu_console_listener_set_refresh(&g_qge_dcl, (uint64_t)restore_ms);
        snapqge_lock();
        ds = snapqge_live_surface_locked(dcl);
    }
    if (ds != NULL && ds->image != NULL) {
        const void *live_data = surface_data(ds);
        const int live_w = surface_width(ds);
        const int live_h = surface_height(ds);
        const bool surface_rebound = (live_data != NULL && live_data != g_qge_last_surface_data) ||
                                     (live_w != g_qge_shm_w) || (live_h != g_qge_shm_h);
        const bool heartbeat_due = (g_qge_fd >= 0 && now > 0 &&
                                    (g_qge_last_push_ns == 0 ||
                                     (now > g_qge_last_push_ns &&
                                      (now - g_qge_last_push_ns) >= SNAPQGE_LIVE_SYNC_HEARTBEAT_NS)));
        if (surface_rebound) {
            /* Force full-frame dirty bounds & fresh surface_sample on same-size pointer rebind */
            g_qge_sample_w = 0;
            g_qge_sample_h = 0;
            g_qge_sample_fmt = 0;
            snapqge_set_full_dirty_locked(live_w, live_h);
            g_qge_dirty = false;
            snapqge_push_surface_locked(ds, 0, 0, live_w, live_h);
        } else if (heartbeat_due) {
            snapqge_set_full_dirty_locked(live_w, live_h);
            g_qge_dirty = false;
            snapqge_push_surface_locked(ds, 0, 0, live_w, live_h);
        } else if (g_qge_dirty) {
            int x0 = g_qge_dirty_x0;
            int y0 = g_qge_dirty_y0;
            int x1 = g_qge_dirty_x1;
            int y1 = g_qge_dirty_y1;
            g_qge_dirty = false;
            snapqge_push_surface_locked(ds, x0, y0, x1, y1);
        } else if (g_qge_fd < 0) {
            /* Retry host connect lazily during early boot */
            if (snapqge_try_connect_locked()) {
                snapqge_push_surface_locked(ds, 0, 0, live_w, live_h);
            }
        }
    }
    snapqge_unlock();
}

static void snapqge_dpy_mouse_set(DisplayChangeListener *dcl, int x, int y, bool on)
{
    snapqge_lock();
    g_qge_cursor_x = x;
    g_qge_cursor_y = y;
    g_qge_cursor_on = on;
    snapqge_send_cursor_pos_locked();
    if (!g_qge_3d_ahb_active) {
        DisplaySurface *ds = snapqge_live_surface_locked(dcl);
        if (ds != NULL && ds->image != NULL) {
            g_qge_dirty = true;
            g_qge_dirty_x0 = 0;
            g_qge_dirty_y0 = 0;
            g_qge_dirty_x1 = surface_width(ds);
            g_qge_dirty_y1 = surface_height(ds);
        }
    }
    snapqge_unlock();
}

static void snapqge_dpy_cursor_define(DisplayChangeListener *dcl, QEMUCursor *cursor)
{
    snapqge_lock();
    if (g_qge_cursor != NULL) {
        cursor_unref(g_qge_cursor);
        g_qge_cursor = NULL;
    }
    if (cursor != NULL) {
        cursor_ref(cursor);
        g_qge_cursor = cursor;
    }
    snapqge_send_cursor_shape_locked();
    if (!g_qge_3d_ahb_active) {
        DisplaySurface *ds = snapqge_live_surface_locked(dcl);
        if (ds != NULL && ds->image != NULL) {
            snapqge_set_full_dirty_locked(surface_width(ds), surface_height(ds));
        }
    }
    snapqge_unlock();
}

static const DisplayChangeListenerOps g_qge_ops = {
    .dpy_name               = "snapqge",
    .dpy_gfx_update         = snapqge_dpy_update,
    .dpy_gfx_switch         = snapqge_dpy_switch,
    .dpy_refresh            = snapqge_dpy_refresh,
    .dpy_mouse_set          = snapqge_dpy_mouse_set,
    .dpy_cursor_define      = snapqge_dpy_cursor_define,
    .dpy_gl_scanout_disable = snapqge_dpy_gl_scanout_disable,
};

/*
 * Called synchronously from vmsvga_reset() BEFORE vmsvga3d_reset() / vmsvga_screen_reset()
 * frees s->screen_base so SnapQGE never dereferences unmapped DisplaySurface memory
 * during QMP system_reset (fixes instant SIGSEGV si_code=1 on VM reboot).
 */
__attribute__((visibility("default"), used))
bool snapqge_is_blackscreen_tripped(void)
{
    bool tripped;
    if (!snapqge_is_active()) {
        return false;
    }
    snapqge_lock();
    tripped = g_qge_blackscreen_tripped;
    snapqge_unlock();
    return tripped;
}

__attribute__((visibility("default"), used))
void snapqge_force_2d_memfd(const char *reason)
{
    if (!snapqge_is_active()) {
        return;
    }
    snapqge_lock();
    snapqge_reset_ahb_cache_locked();
    g_qge_active_path = 1;
    DisplaySurface *ds = snapqge_live_surface_locked(&g_qge_dcl);
    int fw = (ds != NULL && ds->image != NULL) ? surface_width(ds) : g_qge_shm_w;
    int fh = (ds != NULL && ds->image != NULL) ? surface_height(ds) : g_qge_shm_h;
    snapqge_set_full_dirty_locked(fw, fh);
    g_qge_sample_w = 0;
    g_qge_sample_h = 0;
    g_qge_sample_fmt = 0;
    fprintf(stderr,
            "[SNAPVM-QGE-WATCHDOG] forcing 2D-memfd-ZeroCopy fallback (reason=%s bounds=%dx%d con=%p ds=%p)\n",
            reason != NULL ? reason : "unspecified", fw, fh, (void *)g_qge_con, (void *)ds);
    snapqge_unlock();
}

__attribute__((visibility("default"), used))
void snapqge_on_mode_switch(void)
{
    if (!snapqge_is_active()) {
        return;
    }
    snapqge_lock();
    snapqge_reset_ahb_cache_locked();
    DisplaySurface *ds = snapqge_live_surface_locked(&g_qge_dcl);
    int fw = (ds != NULL && ds->image != NULL) ? surface_width(ds) : g_qge_shm_w;
    int fh = (ds != NULL && ds->image != NULL) ? surface_height(ds) : g_qge_shm_h;
    snapqge_set_full_dirty_locked(fw, fh);
    g_qge_sample_w = 0;
    g_qge_sample_h = 0;
    g_qge_sample_fmt = 0;
    g_qge_consecutive_black_samples = 0;
    g_qge_blackscreen_tripped = false;
    g_qge_saw_black_wddm = false;
    g_qge_black_recovery_logged = false;
    snapqge_unlock();
}

__attribute__((visibility("default"), used))
void snapqge_on_vm_reset(void)
{
    if (!snapqge_is_active()) {
        return;
    }
    snapqge_lock();
    g_qge_surface = NULL;
    g_qge_last_surface_data = NULL;
    g_qge_sample_w = 0;
    g_qge_sample_h = 0;
    g_qge_sample_fmt = 0;
    g_qge_switch_log_count = 0;
    g_qge_last_switch_w = 0;
    g_qge_last_switch_h = 0;
    g_qge_last_switch_src = NULL;
    g_qge_last_switch_log_ns = 0;
    g_qge_switch_suppressed = 0;
    snapqge_reset_ahb_cache_locked();
    snapqge_set_full_dirty_locked(0, 0);
    g_qge_wddm_diag_start_ns = 0;
    g_qge_wddm_diag_logged = false;
    g_qge_consecutive_black_samples = 0;
    g_qge_blackscreen_tripped = false;
    g_qge_saw_black_wddm = false;
    g_qge_black_recovery_logged = false;
    g_qge_last_black_check_ns = 0;
    g_qge_last_non_zero = 0;
    g_qge_last_dst_rgb = 0;
    fprintf(stderr, "[SNAPVM-QGE] vm_reset: detached DisplaySurface & cleared 3D AHB cache safely\n");
    snapqge_unlock();
}

__attribute__((visibility("default"), used))
void *snapqge_get_console(void)
{
    void *con;
    if (!snapqge_is_active()) {
        return NULL;
    }
    snapqge_lock();
    con = (void *)g_qge_con;
    snapqge_unlock();
    return con;
}

__attribute__((visibility("default"), used))
const char *snapqge_get_build_rev(void)
{
    return SNAPQGE_BUILD_REV;
}

__attribute__((visibility("default"), used))
void snapqge_get_diag(uint64_t *shm_frames, uint64_t *ahb_frames,
                      uint64_t *dpy_updates, uint32_t *last_nz,
                      uint32_t *last_dst_rgb)
{
    if (!snapqge_is_active()) {
        if (shm_frames != NULL) *shm_frames = 0;
        if (ahb_frames != NULL) *ahb_frames = 0;
        if (dpy_updates != NULL) *dpy_updates = 0;
        if (last_nz != NULL) *last_nz = 0;
        if (last_dst_rgb != NULL) *last_dst_rgb = 0;
        return;
    }
    snapqge_lock();
    if (shm_frames != NULL) *shm_frames = g_qge_shm_frames_sent;
    if (ahb_frames != NULL) *ahb_frames = g_qge_ahb_frames;
    if (dpy_updates != NULL) *dpy_updates = g_qge_dpy_updates;
    if (last_nz != NULL) *last_nz = g_qge_last_non_zero;
    if (last_dst_rgb != NULL) *last_dst_rgb = g_qge_last_dst_rgb;
    snapqge_unlock();
}

static void snapqge_probe_libandroid_ahb_locked(void)
{
    if (g_ahb_probed) {
        return;
    }
    g_ahb_probed = true;

    /* Probe RTLD_DEFAULT and libnativewindow.so FIRST so we avoid pulling in
     * libandroid.so -> libhwui.so -> libdng_sdk.so against bundled Termux libjxl.so.
     * Buffer intermediate probe errors so expected RTLD_DEFAULT misses stay quiet when
     * libnativewindow.so succeeds; still emit exact dlerror() lines if all probes fail. */
    char probe_errs[1024];
    size_t probe_err_len = 0;
    probe_errs[0] = '\0';

    (void)dlerror();
    void *sym = dlsym(RTLD_DEFAULT, "AHardwareBuffer_sendHandleToUnixSocket");
    if (sym != NULL) {
        g_ahb_send_fn = (SnapAhbSendHandleFn)sym;
        fprintf(stderr,
                "[SNAPVM-QGE] resolved AHardwareBuffer_sendHandleToUnixSocket via RTLD_DEFAULT\n");
        return;
    }
    const char *def_err = dlerror();
    int written = snprintf(
        probe_errs + probe_err_len,
        sizeof(probe_errs) - probe_err_len,
        "[SNAPVM-QGE] dlsym(AHardwareBuffer_sendHandleToUnixSocket) from %s failed: %s\n",
        "RTLD_DEFAULT",
        def_err != NULL ? def_err : "symbol not found");
    if (written > 0 && (size_t)written < sizeof(probe_errs) - probe_err_len) {
        probe_err_len += (size_t)written;
    }

    const char *lib_paths[4] = {
        "libnativewindow.so",
        "/system/lib64/libnativewindow.so",
        "libandroid.so", "/system/lib64/libandroid.so"
    };
    for (int i = 0; i < 4; i++) {
        (void)dlerror();
        void *handle = dlopen(lib_paths[i], RTLD_NOW | RTLD_LOCAL);
        if (handle == NULL) {
            const char *err = dlerror();
            written = snprintf(
                probe_errs + probe_err_len,
                sizeof(probe_errs) - probe_err_len,
                "[SNAPVM-QGE] dlopen(%s) for AHardwareBuffer_sendHandleToUnixSocket failed: %s\n",
                lib_paths[i], err != NULL ? err : "unknown dlerror");
            if (written > 0 && (size_t)written < sizeof(probe_errs) - probe_err_len) {
                probe_err_len += (size_t)written;
            }
            continue;
        }
        g_libandroid_handle = handle;
        (void)dlerror();
        sym = dlsym(g_libandroid_handle, "AHardwareBuffer_sendHandleToUnixSocket");
        if (sym != NULL) {
            g_ahb_send_fn = (SnapAhbSendHandleFn)sym;
            fprintf(stderr,
                    "[SNAPVM-QGE] resolved AHardwareBuffer_sendHandleToUnixSocket via %s\n",
                    lib_paths[i]);
            return;
        }
        const char *sym_err = dlerror();
        written = snprintf(
            probe_errs + probe_err_len,
            sizeof(probe_errs) - probe_err_len,
            "[SNAPVM-QGE] dlsym(AHardwareBuffer_sendHandleToUnixSocket) from %s failed: %s\n",
            lib_paths[i], sym_err != NULL ? sym_err : "symbol not found");
        if (written > 0 && (size_t)written < sizeof(probe_errs) - probe_err_len) {
            probe_err_len += (size_t)written;
        }
        dlclose(g_libandroid_handle);
        g_libandroid_handle = NULL;
    }

    if (probe_err_len > 0) {
        fprintf(stderr, "%s", probe_errs);
    }
    /* All probes failed permanently — immediately latch AHB disabled so callers fall back. */
    g_qge_ahb_enabled = false;
}

__attribute__((visibility("default"), used))
bool snapqge_is_ahb_enabled(void)
{
    bool enabled;
    if (!snapqge_is_active()) {
        return false;
    }
    snapqge_lock();
    enabled = g_qge_ahb_enabled;
    snapqge_unlock();
    return enabled;
}

/*
 * Zero-copy GPU AHardwareBuffer submission hook (with GPU acquire sync fence fd) called
 * from vmware_vga_dxvk_wsi.c whenever DXVK presents a live Vulkan swapchain frame.
 * Always takes ownership of acquire_fence_fd and closes it before returning.
 * Returns true ONLY when the packet and any required AHB handle were actually sent.
 */
__attribute__((visibility("default")))
bool snapqge_submit_ahb_fence_ex(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd)
{
    if (!snapqge_is_active() || !g_qge_ahb_enabled ||
        ahb_ptr == NULL || width == 0 || height == 0) {
        if (acquire_fence_fd >= 0) {
            close(acquire_fence_fd);
        }
        return false;
    }
    snapqge_lock();
    snapqge_probe_libandroid_ahb_locked();
    if (g_ahb_send_fn == NULL) {
        g_qge_ahb_enabled = false;
        if (!g_qge_ahb_unavail_logged) {
            g_qge_ahb_unavail_logged = true;
            fprintf(stderr, "[SNAPVM-QGE] AHardwareBuffer_sendHandleToUnixSocket unavailable — staying on 2D-memfd-ZeroCopy\n");
        }
        if (acquire_fence_fd >= 0) {
            close(acquire_fence_fd);
        }
        snapqge_unlock();
        return false;
    }
    /* BQL SAFETY: snapqge_submit_ahb_fence_ex() runs on Android's MediaNDK AImageReader callback thread
     * (BQL NOT held). NEVER call snapqge_try_connect_locked() or qemu_set_fd_handler() here; let
     * QEMU's main-loop snapqge_dpy_refresh() handle reconnects and deferred fd-handler teardown. */
    if (g_qge_fd < 0) {
        if (acquire_fence_fd >= 0) {
            close(acquire_fence_fd);
        }
        snapqge_unlock();
        return false;
    }
    if (g_ahb_cache_w != width || g_ahb_cache_h != height) {
        snapqge_reset_ahb_cache_locked();
        g_ahb_cache_w = width;
        g_ahb_cache_h = height;
    }
    int slot = -1;
    bool need_send_handle = false;
    for (int i = 0; i < SNAPQGE_AHB_CACHE_SLOTS; i++) {
        if (g_ahb_cache[i] == ahb_ptr) {
            slot = i;
            break;
        }
    }
    if (slot < 0) {
        for (int i = 0; i < SNAPQGE_AHB_CACHE_SLOTS; i++) {
            if (g_ahb_cache[i] == NULL) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            slot = 0;
        }
        g_ahb_cache[slot] = ahb_ptr;
        need_send_handle = true;
    }

    SnapQgePacket pkt;
    memset(&pkt, 0, sizeof(pkt));
    pkt.magic = SNAPQGE_MAGIC;
    pkt.type = SNAPQGE_MSG_AHB_FRAME;
    pkt.flags = (need_send_handle ? SNAPQGE_AHB_FLAG_HANDLE_ATTACHED : 0u) |
                (acquire_fence_fd >= 0 ? SNAPQGE_AHB_FLAG_FENCE_ATTACHED : 0u);
    pkt.seq = ++g_qge_seq;
    pkt.a = (int32_t)width;
    pkt.b = (int32_t)height;
    pkt.d = slot;
    bool ok = snapqge_send_all_ex_locked(&pkt, sizeof(pkt), acquire_fence_fd, false);
    if (acquire_fence_fd >= 0) {
        close(acquire_fence_fd);
        acquire_fence_fd = -1;
    }
    if (!ok && need_send_handle) {
        g_ahb_cache[slot] = NULL;
    }
    if (ok && need_send_handle) {
        int send_rc = g_ahb_send_fn(ahb_ptr, g_qge_fd);
        if (send_rc != 0) {
            int err = errno;
            fprintf(stderr,
                    "[SNAPVM-QGE] AHardwareBuffer_sendHandleToUnixSocket failed rc=%d errno=%d (%s) (falling back to 2D-memfd-ZeroCopy)\n",
                    send_rc, err, strerror(err));
            g_ahb_cache[slot] = NULL;
            snapqge_disconnect_deferred_locked();
            ok = false;
        }
    }
    if (ok) {
        g_qge_3d_ahb_active = true;
        g_qge_ahb_frames++;
        g_qge_last_ahb_ns = snapqge_now_ns();
        if (g_qge_wddm_diag_start_ns == 0) {
            g_qge_wddm_diag_start_ns = g_qge_last_ahb_ns;
        }
        if (g_qge_active_path != 2) {
            g_qge_active_path = 2;
            fprintf(stderr, "[SNAPVM-QGE] Active frame path -> 3D-AHB-ZeroCopy (%ux%u)\n", width, height);
        }
    } else {
        g_qge_3d_ahb_active = false;
        g_qge_last_ahb_ns = 0;
    }
    snapqge_unlock();
    return ok;
}

__attribute__((visibility("default")))
void snapqge_submit_ahb_fence(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd)
{
    if (!snapqge_is_active()) {
        if (acquire_fence_fd >= 0) {
            close(acquire_fence_fd);
        }
        return;
    }
    (void)snapqge_submit_ahb_fence_ex(ahb_ptr, width, height, acquire_fence_fd);
}

__attribute__((visibility("default")))
void snapqge_submit_ahb(void *ahb_ptr, uint32_t width, uint32_t height)
{
    (void)snapqge_submit_ahb_fence_ex(ahb_ptr, width, height, -1);
}

__attribute__((visibility("default")))
void snapqge_auto_init(void)
{
    snapqge_lock();
    if (g_qge_initialized) {
        snapqge_unlock();
        return;
    }
    const char *sock = getenv("SNAPVM_QGE_SOCK");
    if (sock == NULL || sock[0] == '\0') {
        snapqge_unlock();
        return;
    }
    const char *ahb_env = getenv("SNAPVM_QGE_AHB");
    g_qge_ahb_enabled = (ahb_env == NULL || ahb_env[0] != '0');
    snprintf(g_qge_sock_path, sizeof(g_qge_sock_path), "%s", sock);
    __atomic_store_n(&g_qge_enabled, true, __ATOMIC_RELEASE);
    __atomic_store_n(&g_qge_initialized, true, __ATOMIC_RELEASE);
    snapqge_unlock();

    int hz = 60;
    const char *hz_env = getenv("SNAPVM_QGE_REFRESH_HZ");
    if (hz_env != NULL && hz_env[0] != '\0') {
        int parsed = atoi(hz_env);
        if (parsed >= 15 && parsed <= 240) {
            hz = parsed;
        }
    }
    int ms = 1000 / hz;
    if (ms < 4) ms = 4;
    g_qge_requested_refresh_ms = ms;
    g_qge_active_refresh_ms = ms;

    g_qge_con = qemu_console_lookup_default();
    if (g_qge_con == NULL) {
        fprintf(stderr, "[SNAPVM-QGE] WARNING: qemu_console_lookup_default() returned NULL at auto_init\n");
    } else {
        memset(&g_qge_dcl, 0, sizeof(g_qge_dcl));
        qemu_console_register_listener(g_qge_con, &g_qge_dcl, &g_qge_ops);
        qemu_console_listener_set_refresh(&g_qge_dcl, (uint64_t)ms);
    }
    fprintf(stderr, "[SNAPVM-QGE] initialized zero-copy display bridge qgeRev=%s sock=%s refresh=%dHz (%dms) ahb=%s con=%p\n",
            SNAPQGE_BUILD_REV, g_qge_sock_path, hz, ms, g_qge_ahb_enabled ? "on" : "off(2D-memfd-Safe)", (void *)g_qge_con);
}
#else
__attribute__((visibility("default")))
void snapqge_submit_ahb(void *ahb_ptr, uint32_t width, uint32_t height)
{
    (void)ahb_ptr; (void)width; (void)height;
}
__attribute__((visibility("default")))
void snapqge_submit_ahb_fence(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd)
{
    (void)ahb_ptr; (void)width; (void)height; (void)acquire_fence_fd;
}
__attribute__((visibility("default")))
bool snapqge_submit_ahb_fence_ex(void *ahb_ptr, uint32_t width, uint32_t height, int acquire_fence_fd)
{
    (void)ahb_ptr; (void)width; (void)height; (void)acquire_fence_fd;
    return false;
}
__attribute__((visibility("default")))
bool snapqge_is_ahb_enabled(void)
{
    return false;
}
__attribute__((visibility("default")))
bool snapqge_is_blackscreen_tripped(void)
{
    return false;
}
__attribute__((visibility("default")))
void snapqge_force_2d_memfd(const char *reason)
{
    (void)reason;
}
__attribute__((visibility("default")))
void snapqge_on_mode_switch(void) {}
__attribute__((visibility("default")))
void snapqge_on_vm_reset(void) {}
__attribute__((visibility("default")))
void snapqge_auto_init(void) {}
__attribute__((visibility("default")))
void *snapqge_get_console(void)
{
    return NULL;
}
__attribute__((visibility("default")))
const char *snapqge_get_build_rev(void)
{
    return "qge_rev_stub";
}
__attribute__((visibility("default")))
void snapqge_get_diag(uint64_t *shm_frames, uint64_t *ahb_frames,
                      uint64_t *dpy_updates, uint32_t *last_nz,
                      uint32_t *last_dst_rgb)
{
    if (shm_frames != NULL) *shm_frames = 0;
    if (ahb_frames != NULL) *ahb_frames = 0;
    if (dpy_updates != NULL) *dpy_updates = 0;
    if (last_nz != NULL) *last_nz = 0;
    if (last_dst_rgb != NULL) *last_dst_rgb = 0;
}
#endif
