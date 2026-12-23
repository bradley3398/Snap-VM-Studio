#ifndef SNAPVM_SPSC_IPC_H
#define SNAPVM_SPSC_IPC_H

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <errno.h>
#include <fcntl.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <unistd.h>

#ifndef SNAPVM_ASHMEMIOC
#define SNAPVM_ASHMEMIOC 0x77
#define SNAPVM_ASHMEM_NAME_LEN 256
#define SNAPVM_ASHMEM_SET_NAME _IOW(SNAPVM_ASHMEMIOC, 1, char[SNAPVM_ASHMEM_NAME_LEN])
#define SNAPVM_ASHMEM_SET_SIZE _IOW(SNAPVM_ASHMEMIOC, 3, size_t)
#define SNAPVM_ASHMEM_GET_SIZE _IO(SNAPVM_ASHMEMIOC, 4)
#endif

#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif

#ifndef MSG_CMSG_CLOEXEC
#define MSG_CMSG_CLOEXEC 0x40000000
#endif

namespace snapvm::ipc {

inline size_t runtimePageSize() {
    const long ps = sysconf(_SC_PAGESIZE);
    return (ps > 0) ? static_cast<size_t>(ps) : 4096U;
}

inline size_t alignToRuntimePage(size_t bytes) {
    const size_t ps = runtimePageSize();
    if (bytes > (SIZE_MAX - (ps - 1U))) {
        return 0U; // Overflow guard
    }
    return (bytes + ps - 1U) & ~(ps - 1U);
}

inline bool validateFdMinSize(int fd, size_t requiredBytes) {
    if (fd < 0 || requiredBytes == 0U) return false;
    struct stat st{};
    if (fstat(fd, &st) != 0) return false;
    if (st.st_size > 0) {
        return static_cast<uint64_t>(st.st_size) >= static_cast<uint64_t>(requiredBytes);
    }
    const int ashmemSize = ioctl(fd, SNAPVM_ASHMEM_GET_SIZE, 0);
    if (ashmemSize > 0) {
        return static_cast<uint64_t>(ashmemSize) >= static_cast<uint64_t>(requiredBytes);
    }
    return false;
}

inline int dupFdCloexec(int fd) {
    if (fd < 0) return -1;
    return fcntl(fd, F_DUPFD_CLOEXEC, 0);
}

inline int createMemfd(const char* name, size_t minSizeBytes) {
    const size_t alignedSize = alignToRuntimePage(minSizeBytes > 0 ? minSizeBytes : runtimePageSize());
    if (alignedSize == 0U) return -1;
    int fd = -1;
#ifdef __NR_memfd_create
    fd = static_cast<int>(syscall(__NR_memfd_create, name ? name : "snapvm_ipc", MFD_CLOEXEC));
#endif
    if (fd >= 0) {
        if (ftruncate(fd, static_cast<off_t>(alignedSize)) != 0) {
            close(fd);
            return -1;
        }
        return fd;
    }

    // Fallback for Android 9.0 (API 28) / vendor kernels without memfd_create syscall
    int ashFd = open("/dev/ashmem", O_RDWR | O_CLOEXEC);
    if (ashFd < 0) {
        return -1;
    }
    char ashName[SNAPVM_ASHMEM_NAME_LEN]{};
    const char* safeName = (name && name[0] != '\0') ? name : "snapvm_ipc";
    std::snprintf(ashName, sizeof(ashName), "%s", safeName);
    (void)ioctl(ashFd, SNAPVM_ASHMEM_SET_NAME, ashName);
    if (ioctl(ashFd, SNAPVM_ASHMEM_SET_SIZE, alignedSize) != 0) {
        close(ashFd);
        return -1;
    }
    return ashFd;
}

inline bool sendFdOverUnixSocket(int unixSockFd, int fdToSend, uint32_t tag) {
    if (unixSockFd < 0 || fdToSend < 0) return false;
    struct iovec iov{};
    iov.iov_base = &tag;
    iov.iov_len = sizeof(tag);

    union {
        char buf[CMSG_SPACE(sizeof(int))];
        struct cmsghdr align;
    } ctrl{};

    struct msghdr msg{};
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = ctrl.buf;
    msg.msg_controllen = sizeof(ctrl.buf);

    struct cmsghdr* cmsg = CMSG_FIRSTHDR(&msg);
    if (!cmsg) return false;
    cmsg->cmsg_level = SOL_SOCKET;
    cmsg->cmsg_type = SCM_RIGHTS;
    cmsg->cmsg_len = CMSG_LEN(sizeof(int));
    std::memcpy(CMSG_DATA(cmsg), &fdToSend, sizeof(int));

    const ssize_t sent = sendmsg(unixSockFd, &msg, MSG_NOSIGNAL);
    return sent == static_cast<ssize_t>(sizeof(tag));
}

inline int recvFdOverUnixSocket(int unixSockFd, uint32_t* outTag) {
    if (unixSockFd < 0) return -1;
    uint32_t tag = 0;
    struct iovec iov{};
    iov.iov_base = &tag;
    iov.iov_len = sizeof(tag);

    union {
        char buf[CMSG_SPACE(sizeof(int))];
        struct cmsghdr align;
    } ctrl{};

    struct msghdr msg{};
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = ctrl.buf;
    msg.msg_controllen = sizeof(ctrl.buf);

    const ssize_t n = recvmsg(unixSockFd, &msg, MSG_CMSG_CLOEXEC);
    if (n <= 0) return -1;
    if (outTag) *outTag = tag;

    for (struct cmsghdr* cmsg = CMSG_FIRSTHDR(&msg); cmsg != nullptr; cmsg = CMSG_NXTHDR(&msg, cmsg)) {
        if (cmsg->cmsg_level == SOL_SOCKET &&
            cmsg->cmsg_type == SCM_RIGHTS &&
            cmsg->cmsg_len >= CMSG_LEN(sizeof(int))) {
            int receivedFd = -1;
            std::memcpy(&receivedFd, CMSG_DATA(cmsg), sizeof(int));
            return receivedFd;
        }
    }
    return -1;
}

// Cache-line isolated SPSC ring buffer structures mapped over shared memfd.
static constexpr uint32_t SNAP_RING_MAGIC = 0x534E4150U; // 'SNAP'
static constexpr uint32_t SNAP_EVENT_RING_CAPACITY = 256U; // Power-of-two

struct DamageEvent {
    int32_t x;
    int32_t y;
    int32_t width;
    int32_t height;
    uint32_t frameSeq;
    uint32_t reserved;
};

struct InputEvent {
    int32_t type;
    int32_t code;
    int32_t x;
    int32_t y;
    int32_t value;
    uint32_t reserved;
};

template <typename T, uint32_t Capacity>
struct SpscEventRing {
    static_assert((Capacity & (Capacity - 1U)) == 0U, "Capacity must be a power of 2");
    uint32_t magic;
    uint32_t capacity;
    alignas(64) std::atomic<uint32_t> writeIdx;
    alignas(64) std::atomic<uint32_t> readIdx;
    T slots[Capacity];

    void initIfNeeded() {
        if (magic != SNAP_RING_MAGIC || capacity != Capacity) {
            magic = SNAP_RING_MAGIC;
            capacity = Capacity;
            writeIdx.store(0U, std::memory_order_relaxed);
            readIdx.store(0U, std::memory_order_relaxed);
        }
    }

    bool push(const T& item) {
        const uint32_t w = writeIdx.load(std::memory_order_relaxed);
        const uint32_t r = readIdx.load(std::memory_order_acquire);
        if ((w - r) >= Capacity) {
            return false; // Ring full (unsigned wrap-around safe)
        }
        slots[w & (Capacity - 1U)] = item;
        writeIdx.store(w + 1U, std::memory_order_release);
        return true;
    }

    bool pop(T& out) {
        const uint32_t r = readIdx.load(std::memory_order_relaxed);
        const uint32_t w = writeIdx.load(std::memory_order_acquire);
        if (r == w) {
            return false; // Ring empty
        }
        out = slots[r & (Capacity - 1U)];
        readIdx.store(r + 1U, std::memory_order_release);
        return true;
    }
};

using DamageRing = SpscEventRing<DamageEvent, SNAP_EVENT_RING_CAPACITY>;
using InputRing = SpscEventRing<InputEvent, SNAP_EVENT_RING_CAPACITY>;

// Lock-free byte SPSC ring buffer for zero-copy PCM audio streaming over memfd.
struct PcmByteRing {
    uint32_t magic;
    uint32_t capacityBytes; // Must be power-of-two
    alignas(64) std::atomic<uint32_t> writePos;
    alignas(64) std::atomic<uint32_t> readPos;
    alignas(64) uint8_t data[1]; // Cache-line aligned payload tail

    uint32_t availableToRead() const {
        const uint32_t w = writePos.load(std::memory_order_acquire);
        const uint32_t r = readPos.load(std::memory_order_relaxed);
        return w - r;
    }

    uint32_t availableToWrite() const {
        const uint32_t w = writePos.load(std::memory_order_relaxed);
        const uint32_t r = readPos.load(std::memory_order_acquire);
        return capacityBytes - (w - r);
    }

    uint32_t write(const uint8_t* src, uint32_t len) {
        if (!src || len == 0 || capacityBytes == 0) return 0;
        const uint32_t freeSpace = availableToWrite();
        const uint32_t toWrite = (len < freeSpace) ? len : freeSpace;
        if (toWrite == 0) return 0;
        const uint32_t mask = capacityBytes - 1U;
        const uint32_t w = writePos.load(std::memory_order_relaxed);
        const uint32_t offset = w & mask;
        const uint32_t firstChunk = (toWrite < (capacityBytes - offset)) ? toWrite : (capacityBytes - offset);
        std::memcpy(data + offset, src, firstChunk);
        if (toWrite > firstChunk) {
            std::memcpy(data, src + firstChunk, toWrite - firstChunk);
        }
        writePos.store(w + toWrite, std::memory_order_release);
        return toWrite;
    }

    uint32_t read(uint8_t* dst, uint32_t maxLen) {
        if (!dst || maxLen == 0 || capacityBytes == 0) return 0;
        const uint32_t avail = availableToRead();
        const uint32_t toRead = (maxLen < avail) ? maxLen : avail;
        if (toRead == 0) return 0;
        const uint32_t mask = capacityBytes - 1U;
        const uint32_t r = readPos.load(std::memory_order_relaxed);
        const uint32_t offset = r & mask;
        const uint32_t firstChunk = (toRead < (capacityBytes - offset)) ? toRead : (capacityBytes - offset);
        std::memcpy(dst, data + offset, firstChunk);
        if (toRead > firstChunk) {
            std::memcpy(dst + firstChunk, data, toRead - firstChunk);
        }
        readPos.store(r + toRead, std::memory_order_release);
        return toRead;
    }
};

} // namespace snapvm::ipc

#endif // SNAPVM_SPSC_IPC_H
