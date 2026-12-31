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
    snap_usbredir_bridge.cpp
)

target_compile_options(
    snapvm_core
    PRIVATE
    -O2
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
    -Wno-unused-parameter
)

option(SNAPVM_ENABLE_HWASAN "Enable HWASan + UBSan instrumentation for arm64-v8a debug verification" OFF)

if(ANDROID_ABI STREQUAL "arm64-v8a" AND SNAPVM_ENABLE_HWASAN)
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

# Enforce 16 KB ELF LOAD segment alignment for Android 15/16 compliance
target_link_options(
    snapvm_core
    PRIVATE
    "-Wl,--gc-sections"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

find_library(log-lib log)
find_library(android-lib android)
find_library(jnigraphics-lib jnigraphics)

target_link_libraries(
    snapvm_core
    ${android-lib}
    ${jnigraphics-lib}
    ${log-lib}
    dl
)

# Standalone 16 KB-aligned AdrenoTools Android-WSI Vulkan loader shim for VMVGA/DXVK
# (loaded dynamically via SNAPVM_DXVK_VULKAN_LIB without shadowing libvulkan.so on LD_LIBRARY_PATH)
add_library(
    snap_adrenotools_vk
    SHARED
    snap_adrenotools_vk.cpp
)

target_compile_options(
    snap_adrenotools_vk
    PRIVATE
    -O2
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
    -Wno-unused-parameter
)

target_link_options(
    snap_adrenotools_vk
    PRIVATE
    "-Wl,--gc-sections"
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)

target_link_libraries(
    snap_adrenotools_vk
    ${log-lib}
    dl
)
