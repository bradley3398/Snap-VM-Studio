#include <atomic>
#include <cassert>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <fcntl.h>
#include <sys/socket.h>
#include <thread>
#include <unistd.h>
#include <vector>

#include "../snap_spsc_ipc.h"

namespace {

int countOpenFds() {
    DIR* dir = opendir("/proc/self/fd");
    if (!dir) return -1;
    int count = 0;
    while (struct dirent* ent = readdir(dir)) {
        if (ent->d_name[0] == '.') continue;
        count++;
    }
    closedir(dir);
    return count;
}

void testDamageRing10MOps() {
    static constexpr uint32_t kOps = 10'000'000U;
    alignas(64) snapvm::ipc::DamageRing ring{};
    ring.init();

    std::atomic<bool> failed{false};

    std::thread producer([&]() {
        for (uint32_t i = 1; i <= kOps; ++i) {
            snapvm::ipc::DamageRectEvent ev{};
            ev.x = static_cast<int32_t>(i & 0xFFFF);
            ev.y = static_cast<int32_t>((i >> 16) & 0xFFFF);
            ev.width = 1280;
            ev.height = 720;
            ev.frameSeq = i;
            ev.flags = 0;
            while (!ring.push(ev)) {
                std::this_thread::yield();
            }
        }
    });

    std::thread consumer([&]() {
        uint32_t expected = 1;
        while (expected <= kOps) {
            snapvm::ipc::DamageRectEvent ev{};
            if (ring.pop(ev)) {
                if (ev.frameSeq != expected ||
                    ev.x != static_cast<int32_t>(expected & 0xFFFF) ||
                    ev.y != static_cast<int32_t>((expected >> 16) & 0xFFFF)) {
                    std::fprintf(stderr, "[FAIL] DamageRing reorder/corrupt: got=%u expected=%u\n",
                                 ev.frameSeq, expected);
                    failed.store(true, std::memory_order_relaxed);
                    return;
                }
                expected++;
            } else {
                std::this_thread::yield();
            }
        }
    });

    producer.join();
    consumer.join();
    if (failed.load()) std::exit(1);
    std::printf("[PASS] DamageRing 10,000,000 lock-free SPSC ops (0 dropped, 0 reordered)\n");
}

void testInputRing2MOps() {
    static constexpr uint32_t kOps = 2'000'000U;
    alignas(64) snapvm::ipc::InputRing ring{};
    ring.init();

    std::atomic<bool> failed{false};

    std::thread producer([&]() {
        for (uint32_t i = 1; i <= kOps; ++i) {
            snapvm::ipc::InputEventPacket ev{};
            ev.type = 1;
            ev.code = static_cast<int32_t>(i & 0xFF);
            ev.x = static_cast<int32_t>(i);
            ev.y = static_cast<int32_t>(i * 2);
            ev.value = 1;
            ev.timestampNs = static_cast<uint64_t>(i);
            while (!ring.push(ev)) {
                std::this_thread::yield();
            }
        }
    });

    std::thread consumer([&]() {
        uint32_t expected = 1;
        while (expected <= kOps) {
            snapvm::ipc::InputEventPacket ev{};
            if (ring.pop(ev)) {
                if (ev.timestampNs != expected || ev.x != static_cast<int32_t>(expected)) {
                    std::fprintf(stderr, "[FAIL] InputRing mismatch: got=%llu expected=%u\n",
                                 static_cast<unsigned long long>(ev.timestampNs), expected);
                    failed.store(true, std::memory_order_relaxed);
                    return;
                }
                expected++;
            } else {
                std::this_thread::yield();
            }
        }
    });

    producer.join();
    consumer.join();
    if (failed.load()) std::exit(1);
    std::printf("[PASS] InputRing 2,000,000 lock-free SPSC ops (0 dropped, 0 reordered)\n");
}

void testPcmByteRingWrapAround() {
    static constexpr uint32_t kCap = 65536U;
    static constexpr uint32_t kTotalBytes = 4U * 1024U * 1024U; // 4 MiB wrap-around stream
    std::vector<uint8_t> backing(sizeof(snapvm::ipc::PcmByteRing) + kCap, 0);
    auto* ring = reinterpret_cast<snapvm::ipc::PcmByteRing*>(backing.data());
    ring->magic = snapvm::ipc::SNAP_RING_MAGIC;
    ring->capacityBytes = kCap;
    ring->writePos.store(0, std::memory_order_relaxed);
    ring->readPos.store(0, std::memory_order_relaxed);

    std::atomic<bool> failed{false};

    std::thread writer([&]() {
        uint8_t chunk[513];
        uint32_t sent = 0;
        while (sent < kTotalBytes) {
            const uint32_t n = std::min<uint32_t>(sizeof(chunk), kTotalBytes - sent);
            for (uint32_t i = 0; i < n; ++i) {
                chunk[i] = static_cast<uint8_t>((sent + i) & 0xFF);
            }
            uint32_t offset = 0;
            while (offset < n) {
                const uint32_t w = ring->write(chunk + offset, n - offset);
                offset += w;
                if (w == 0) std::this_thread::yield();
            }
            sent += n;
        }
    });

    std::thread reader([&]() {
        uint8_t chunk[389];
        uint32_t received = 0;
        while (received < kTotalBytes) {
            const uint32_t r = ring->read(chunk, sizeof(chunk));
            if (r == 0) {
                std::this_thread::yield();
                continue;
            }
            for (uint32_t i = 0; i < r; ++i) {
                const uint8_t expected = static_cast<uint8_t>((received + i) & 0xFF);
                if (chunk[i] != expected) {
                    std::fprintf(stderr, "[FAIL] PcmByteRing mismatch at byte %u\n", received + i);
                    failed.store(true, std::memory_order_relaxed);
                    return;
                }
            }
            received += r;
        }
    });

    writer.join();
    reader.join();
    if (failed.load()) std::exit(1);
    std::printf("[PASS] PcmByteRing 4 MiB wrap-around streaming integrity verified\n");
}

void testScmRightsFdLeakLoop() {
    static constexpr int kIterations = 1200;
    const int baseFds = countOpenFds();
    if (baseFds < 0) {
        std::fprintf(stderr, "[FAIL] Cannot inspect /proc/self/fd\n");
        std::exit(1);
    }

    int sv[2] = {-1, -1};
    if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, sv) != 0) {
        std::perror("socketpair");
        std::exit(1);
    }

    for (int i = 0; i < kIterations; ++i) {
        const size_t minSize = snapvm::ipc::alignToRuntimePage(4096U);
        int memfd = snapvm::ipc::createSealedMemfd("snap_stress_fd", minSize);
        if (memfd < 0) {
            std::fprintf(stderr, "[FAIL] createSealedMemfd failed at iter %d (errno=%d)\n", i, errno);
            std::exit(1);
        }
        if (!snapvm::ipc::validateFdMinSize(memfd, minSize)) {
            std::fprintf(stderr, "[FAIL] validateFdMinSize failed at iter %d\n", i);
            close(memfd);
            std::exit(1);
        }

        const uint32_t tag = static_cast<uint32_t>(0xA5000000U | i);
        if (!snapvm::ipc::sendFdOverUnixSocket(sv[0], memfd, tag)) {
            std::fprintf(stderr, "[FAIL] sendFdOverUnixSocket failed at iter %d\n", i);
            close(memfd);
            std::exit(1);
        }
        close(memfd);

        uint32_t recvTag = 0;
        int recvFd = snapvm::ipc::recvFdOverUnixSocket(sv[1], &recvTag);
        if (recvFd < 0 || recvTag != tag) {
            std::fprintf(stderr, "[FAIL] recvFdOverUnixSocket failed at iter %d\n", i);
            if (recvFd >= 0) close(recvFd);
            std::exit(1);
        }

        // Verify FD_CLOEXEC was applied via MSG_CMSG_CLOEXEC
        const int fdFlags = fcntl(recvFd, F_GETFD);
        if (fdFlags < 0 || (fdFlags & FD_CLOEXEC) == 0) {
            std::fprintf(stderr, "[FAIL] Received FD missing FD_CLOEXEC at iter %d\n", i);
            close(recvFd);
            std::exit(1);
        }
        close(recvFd);
    }

    close(sv[0]);
    close(sv[1]);

    const int finalFds = countOpenFds();
    if (finalFds != baseFds) {
        std::fprintf(stderr, "[FAIL] FD leak detected: before=%d after=%d\n", baseFds, finalFds);
        std::exit(1);
    }
    std::printf("[PASS] SCM_RIGHTS %d-cycle memfd handoff: 0 FD leaks (open_fds=%d -> %d, CLOEXEC verified)\n",
                kIterations, baseFds, finalFds);
}

} // namespace

int main() {
    testDamageRing10MOps();
    testInputRing2MOps();
    testPcmByteRingWrapAround();
    testScmRightsFdLeakLoop();
    std::printf("ALL SNAPVM NATIVE SPSC & SCM_RIGHTS STRESS TESTS PASSED.\n");
    return 0;
}
