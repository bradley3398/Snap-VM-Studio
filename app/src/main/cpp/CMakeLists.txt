cmake_minimum_required(VERSION 3.22.1)
project("snapvm_core" LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

add_library(
    snapvm_core
    SHARED
    snap_display_host.cpp
    snap_audio_aaudio.cpp
    snap_vulkan_probe.cpp
    snap_thermal_adpf.cpp
    snap_memory_hygiene.cpp
)

target_compile_options(
    snapvm_core
    PRIVATE
    -O3
    -fvisibility=hidden
    -Wall
    -Wextra
    -Wno-unused-parameter
)

option(SNAPVM_ENABLE_HWASAN "Enable HWASan + UBSan instrumentation for arm64-v8a debug verification" OFF)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_compile_options(
        snapvm_core
        PRIVATE
        -march=armv8.2-a+lse+fp16+dotprod
        -mtls-dialect=desc
    )
    if(SNAPVM_ENABLE_HWASAN)
        target_compile_options(
            snapvm_core
            PRIVATE
            -fsanitize=hwaddress,undefined
            -fno-omit-frame-pointer
            -g
        )
        target_link_options(
            snapvm_core
            PRIVATE
            -fsanitize=hwaddress,undefined
        )
    endif()
endif()

# Enforce 16 KB ELF LOAD segment alignment for Android 15/16 compliance
target_link_options(
    snapvm_core
    PRIVATE
    "-Wl,--icf=safe"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(
    snapvm_core
    ${android-lib}
    ${log-lib}
    dl
)
