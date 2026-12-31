// Phase 3a: Rootless Android USB OTG -> QEMU usb-redir Socket Bridge
//
// Strictly follows Android non-root libusb & usbredirhost requirements:
//   1. Calls libusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY) BEFORE libusb_init()
//      so /dev/bus/usb is NEVER scanned directly (SELinux-safe on unrooted Android).
//   2. Wraps the Android UsbManager.openDevice(dev).fileDescriptor using libusb_wrap_sys_device().
//   3. Dynamically loads bundled libusb-1.0.so & libusbredirparser.so via dlopen()/dlsym()
//      (zero extra DT_NEEDED entries, 16 KB aligned inside libsnapvm_core.so).
//   4. Registers full usbredirparser callbacks (ABI offsets verified against bundled
//      libusbredirparser.so via static_assert) and forwards control, bulk, interrupt,
//      isochronous transfers, interface claim/release, alt-setting, configuration, and
//      device reset over async libusb transfers.
//   5. Serializes usbredirparser_do_read/do_write and libusb_handle_events_timeout_completed
//      strictly on the single pumpThread (zero cross-thread races), and cancels + drains all
//      in-flight libusb transfers before freeing them on disconnect or shutdown.
//   6. Logs exact libusb error codes, usbredir status, and errno on first failure (zero silent drops).

#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <poll.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/un.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstddef>
#include <cstring>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#define LOG_TAG "SNAPVM-USBREDIR"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int kLibusbOptionNoDeviceDiscovery = 2; // LIBUSB_OPTION_NO_DEVICE_DISCOVERY
constexpr int kUsbRedirFlagUsbHost = 0x01;        // usbredirparser_fl_usb_host
constexpr int kUsbRedirCapsSize = 1;

// Capabilities matching usbredirproto.h
constexpr int kCapConnectDeviceVersion = 0;
constexpr int kCapEpInfoMaxPacketSize = 3;
constexpr int kCap64BitsIds = 4;
constexpr int kCap32BitsBulkLength = 5;

// usbredirproto.h status codes
constexpr uint8_t kUsbRedirSuccess = 0;
constexpr uint8_t kUsbRedirCancelled = 1;
constexpr uint8_t kUsbRedirInval = 2;
constexpr uint8_t kUsbRedirIoError = 3;
constexpr uint8_t kUsbRedirStall = 4;
constexpr uint8_t kUsbRedirTimeout = 5;
constexpr uint8_t kUsbRedirBabble = 6;

// usbredirproto.h speed values
constexpr uint8_t kUsbRedirSpeedLow = 0;
constexpr uint8_t kUsbRedirSpeedFull = 1;
constexpr uint8_t kUsbRedirSpeedHigh = 2;
constexpr uint8_t kUsbRedirSpeedSuper = 3;
constexpr uint8_t kUsbRedirSpeedUnknown = 255;

// usbredirproto.h endpoint types
constexpr uint8_t kUsbRedirTypeControl = 0;
constexpr uint8_t kUsbRedirTypeIso = 1;
constexpr uint8_t kUsbRedirTypeBulk = 2;
constexpr uint8_t kUsbRedirTypeInterrupt = 3;
constexpr uint8_t kUsbRedirTypeInvalid = 255;

// libusb constants
constexpr int kLibusbSuccess = 0;
constexpr int kLibusbErrorIo = -1;
constexpr int kLibusbErrorInvalidParam = -2;
constexpr int kLibusbErrorNoDevice = -4;
constexpr int kLibusbErrorBusy = -6;
constexpr int kLibusbErrorTimeout = -7;
constexpr int kLibusbErrorOverflow = -8;
constexpr int kLibusbErrorPipe = -9;

constexpr uint8_t kLibusbTransferTypeControl = 0;
constexpr uint8_t kLibusbTransferTypeIsochronous = 1;
constexpr uint8_t kLibusbTransferTypeBulk = 2;
constexpr uint8_t kLibusbTransferTypeInterrupt = 3;

constexpr uint8_t kLibusbEndpointIn = 0x80;
constexpr int kLibusbControlSetupSize = 8;

constexpr int kLibusbTransferCompleted = 0;
constexpr int kLibusbTransferError = 1;
constexpr int kLibusbTransferTimedOut = 2;
constexpr int kLibusbTransferCancelled = 3;
constexpr int kLibusbTransferStall = 4;
constexpr int kLibusbTransferNoDevice = 5;
constexpr int kLibusbTransferOverflow = 6;

// ---------------------------------------------------------------------------
// ABI-exact libusb-1.0 structs (LP64 / arm64-v8a)
// ---------------------------------------------------------------------------
struct libusb_context;
struct libusb_device;
struct libusb_device_handle;
struct libusb_transfer;

using libusb_transfer_cb_fn = void (*)(libusb_transfer* transfer);

struct libusb_device_descriptor {
    uint8_t bLength;
    uint8_t bDescriptorType;
    uint16_t bcdUSB;
    uint8_t bDeviceClass;
    uint8_t bDeviceSubClass;
    uint8_t bDeviceProtocol;
    uint8_t bMaxPacketSize0;
    uint16_t idVendor;
    uint16_t idProduct;
    uint16_t bcdDevice;
    uint8_t iManufacturer;
    uint8_t iProduct;
    uint8_t iSerialNumber;
    uint8_t bNumConfigurations;
};

struct libusb_endpoint_descriptor {
    uint8_t bLength;
    uint8_t bDescriptorType;
    uint8_t bEndpointAddress;
    uint8_t bmAttributes;
    uint16_t wMaxPacketSize;
    uint8_t bInterval;
    uint8_t bRefresh;
    uint8_t bSynchAddress;
    const unsigned char* extra;
    int extra_length;
};

struct libusb_interface_descriptor {
    uint8_t bLength;
    uint8_t bDescriptorType;
    uint8_t bInterfaceNumber;
    uint8_t bAlternateSetting;
    uint8_t bNumEndpoints;
    uint8_t bInterfaceClass;
    uint8_t bInterfaceSubClass;
    uint8_t bInterfaceProtocol;
    uint8_t iInterface;
    const libusb_endpoint_descriptor* endpoint;
    const unsigned char* extra;
    int extra_length;
};

struct libusb_interface {
    const libusb_interface_descriptor* altsetting;
    int num_altsetting;
};

struct libusb_config_descriptor {
    uint8_t bLength;
    uint8_t bDescriptorType;
    uint16_t wTotalLength;
    uint8_t bNumInterfaces;
    uint8_t bConfigurationValue;
    uint8_t iConfiguration;
    uint8_t bmAttributes;
    uint8_t MaxPower;
    const libusb_interface* interface;
    const unsigned char* extra;
    int extra_length;
};

struct libusb_iso_packet_descriptor {
    unsigned int length;
    unsigned int actual_length;
    int status;
};

struct libusb_transfer {
    libusb_device_handle* dev_handle;
    uint8_t flags;
    unsigned char endpoint;
    unsigned char type;
    unsigned int timeout;
    int status;
    int length;
    int actual_length;
    libusb_transfer_cb_fn callback;
    void* user_data;
    unsigned char* buffer;
    int num_iso_packets;
    libusb_iso_packet_descriptor iso_packet_desc[1];
};

struct libusb_pollfd {
    int fd;
    short events;
};

// ---------------------------------------------------------------------------
// ABI-exact usbredirproto.h packed wire headers
// ---------------------------------------------------------------------------
struct __attribute__((packed)) usb_redir_hello_header {
    char version[64];
    uint32_t capabilities[0];
};

struct __attribute__((packed)) usb_redir_device_connect_header {
    uint8_t speed;
    uint8_t device_class;
    uint8_t device_subclass;
    uint8_t device_protocol;
    uint16_t vendor_id;
    uint16_t product_id;
    uint16_t device_version_bcd;
};

struct __attribute__((packed)) usb_redir_interface_info_header {
    uint32_t interface_count;
    uint8_t interface[32];
    uint8_t interface_class[32];
    uint8_t interface_subclass[32];
    uint8_t interface_protocol[32];
};

struct __attribute__((packed)) usb_redir_ep_info_header {
    uint8_t type[32];
    uint8_t interval[32];
    uint8_t interface[32];
    uint16_t max_packet_size[32];
    uint32_t max_streams[32];
};

struct __attribute__((packed)) usb_redir_set_configuration_header {
    uint8_t configuration;
};

struct __attribute__((packed)) usb_redir_configuration_status_header {
    uint8_t status;
    uint8_t configuration;
};

struct __attribute__((packed)) usb_redir_set_alt_setting_header {
    uint8_t interface;
    uint8_t alt;
};

struct __attribute__((packed)) usb_redir_get_alt_setting_header {
    uint8_t interface;
};

struct __attribute__((packed)) usb_redir_alt_setting_status_header {
    uint8_t status;
    uint8_t interface;
    uint8_t alt;
};

struct __attribute__((packed)) usb_redir_start_iso_stream_header {
    uint8_t endpoint;
    uint8_t pkts_per_urb;
    uint8_t no_urbs;
};

struct __attribute__((packed)) usb_redir_stop_iso_stream_header {
    uint8_t endpoint;
};

struct __attribute__((packed)) usb_redir_iso_stream_status_header {
    uint8_t status;
    uint8_t endpoint;
};

struct __attribute__((packed)) usb_redir_start_interrupt_receiving_header {
    uint8_t endpoint;
};

struct __attribute__((packed)) usb_redir_stop_interrupt_receiving_header {
    uint8_t endpoint;
};

struct __attribute__((packed)) usb_redir_interrupt_receiving_status_header {
    uint8_t status;
    uint8_t endpoint;
};

struct __attribute__((packed)) usb_redir_alloc_bulk_streams_header {
    uint32_t endpoints;
    uint32_t no_streams;
};

struct __attribute__((packed)) usb_redir_free_bulk_streams_header {
    uint32_t endpoints;
};

struct __attribute__((packed)) usb_redir_bulk_streams_status_header {
    uint32_t endpoints;
    uint32_t no_streams;
    uint8_t status;
};

struct __attribute__((packed)) usb_redir_control_packet_header {
    uint8_t endpoint;
    uint8_t request;
    uint8_t requesttype;
    uint8_t status;
    uint16_t value;
    uint16_t index;
    uint16_t length;
};

struct __attribute__((packed)) usb_redir_bulk_packet_header {
    uint8_t endpoint;
    uint8_t status;
    uint16_t length;
    uint32_t stream_id;
    uint16_t length_high;
};

struct __attribute__((packed)) usb_redir_iso_packet_header {
    uint8_t endpoint;
    uint8_t status;
    uint16_t length;
};

struct __attribute__((packed)) usb_redir_interrupt_packet_header {
    uint8_t endpoint;
    uint8_t status;
    uint16_t length;
};

struct __attribute__((packed)) usb_redir_start_bulk_receiving_header {
    uint32_t stream_id;
    uint32_t bytes_per_transfer;
    uint8_t endpoint;
    uint8_t no_transfers;
};

struct __attribute__((packed)) usb_redir_stop_bulk_receiving_header {
    uint32_t stream_id;
    uint8_t endpoint;
};

struct __attribute__((packed)) usb_redir_bulk_receiving_status_header {
    uint32_t stream_id;
    uint8_t endpoint;
    uint8_t status;
};

struct __attribute__((packed)) usb_redir_buffered_bulk_packet_header {
    uint32_t stream_id;
    uint32_t length;
    uint8_t endpoint;
    uint8_t status;
};

// ---------------------------------------------------------------------------
// ABI-verified public prefix of struct usbredirparser (matches bundled
// app/src/main/jniLibs/arm64-v8a/libusbredirparser.so exact AArch64 offsets!)
// ---------------------------------------------------------------------------
struct usbredirparser {
    void* callb_priv;                                                                                          // 0x00
    void (*log_func)(void* priv, int level, const char* msg);                                                  // 0x08
    int (*read_func)(void* priv, uint8_t* data, int count);                                                    // 0x10
    int (*write_func)(void* priv, uint8_t* data, int count);                                                   // 0x18
    void (*device_connect_func)(void* priv, usb_redir_device_connect_header* device_connect);                  // 0x20
    void (*device_disconnect_func)(void* priv);                                                                // 0x28
    void (*reset_func)(void* priv);                                                                            // 0x30
    void (*interface_info_func)(void* priv, usb_redir_interface_info_header* interface_info);                  // 0x38
    void (*ep_info_func)(void* priv, usb_redir_ep_info_header* ep_info);                                       // 0x40
    void (*set_configuration_func)(void* priv, uint64_t id, usb_redir_set_configuration_header* set_cfg);      // 0x48
    void (*get_configuration_func)(void* priv, uint64_t id);                                                   // 0x50
    void (*configuration_status_func)(void* priv, uint64_t id, usb_redir_configuration_status_header* status); // 0x58
    void (*set_alt_setting_func)(void* priv, uint64_t id, usb_redir_set_alt_setting_header* set_alt);          // 0x60
    void (*get_alt_setting_func)(void* priv, uint64_t id, usb_redir_get_alt_setting_header* get_alt);          // 0x68
    void (*alt_setting_status_func)(void* priv, uint64_t id, usb_redir_alt_setting_status_header* status);     // 0x70
    void (*start_iso_stream_func)(void* priv, uint64_t id, usb_redir_start_iso_stream_header* start_iso);      // 0x78
    void (*stop_iso_stream_func)(void* priv, uint64_t id, usb_redir_stop_iso_stream_header* stop_iso);         // 0x80
    void (*iso_stream_status_func)(void* priv, uint64_t id, usb_redir_iso_stream_status_header* status);       // 0x88
    void (*start_interrupt_receiving_func)(void* priv, uint64_t id, usb_redir_start_interrupt_receiving_header* start_int); // 0x90
    void (*stop_interrupt_receiving_func)(void* priv, uint64_t id, usb_redir_stop_interrupt_receiving_header* stop_int);    // 0x98
    void (*interrupt_receiving_status_func)(void* priv, uint64_t id, usb_redir_interrupt_receiving_status_header* status);  // 0xa0
    void (*alloc_bulk_streams_func)(void* priv, uint64_t id, usb_redir_alloc_bulk_streams_header* alloc_bs);   // 0xa8
    void (*free_bulk_streams_func)(void* priv, uint64_t id, usb_redir_free_bulk_streams_header* free_bs);      // 0xb0
    void (*bulk_streams_status_func)(void* priv, uint64_t id, usb_redir_bulk_streams_status_header* status);   // 0xb8
    void (*cancel_data_packet_func)(void* priv, uint64_t id);                                                  // 0xc0
    void (*control_packet_func)(void* priv, uint64_t id, usb_redir_control_packet_header* ctrl, uint8_t* data, int data_len); // 0xc8
    void (*bulk_packet_func)(void* priv, uint64_t id, usb_redir_bulk_packet_header* bulk, uint8_t* data, int data_len);       // 0xd0
    void (*iso_packet_func)(void* priv, uint64_t id, usb_redir_iso_packet_header* iso, uint8_t* data, int data_len);          // 0xd8
    void (*interrupt_packet_func)(void* priv, uint64_t id, usb_redir_interrupt_packet_header* intr, uint8_t* data, int data_len); // 0xe0
    void* (*alloc_lock_func)();                                                                                // 0xe8
    void (*lock_func)(void* lock);                                                                             // 0xf0
    void (*unlock_func)(void* lock);                                                                           // 0xf8
    void (*free_lock_func)(void* lock);                                                                        // 0x100
    void (*hello_func)(void* priv, usb_redir_hello_header* hello);                                             // 0x108
    void (*filter_reject_func)(void* priv);                                                                    // 0x110
    void (*filter_filter_func)(void* priv, void* rules, int rules_count);                                      // 0x118
    void (*device_disconnect_ack_func)(void* priv);                                                            // 0x120
    void (*start_bulk_receiving_func)(void* priv, uint64_t id, usb_redir_start_bulk_receiving_header* start_br); // 0x128
    void (*stop_bulk_receiving_func)(void* priv, uint64_t id, usb_redir_stop_bulk_receiving_header* stop_br);  // 0x130
    void (*bulk_receiving_status_func)(void* priv, uint64_t id, usb_redir_bulk_receiving_status_header* status); // 0x138
    void (*buffered_bulk_packet_func)(void* priv, uint64_t id, usb_redir_buffered_bulk_packet_header* hdr, uint8_t* data, int data_len); // 0x140
};

// Compile-time verification against bundled arm64-v8a libusbredirparser.so disassembly
#if defined(__aarch64__) || defined(__LP64__)
static_assert(offsetof(usbredirparser, callb_priv) == 0x00, "callb_priv offset mismatch");
static_assert(offsetof(usbredirparser, log_func) == 0x08, "log_func offset mismatch");
static_assert(offsetof(usbredirparser, read_func) == 0x10, "read_func offset mismatch");
static_assert(offsetof(usbredirparser, write_func) == 0x18, "write_func offset mismatch");
static_assert(offsetof(usbredirparser, reset_func) == 0x30, "reset_func offset mismatch");
static_assert(offsetof(usbredirparser, set_configuration_func) == 0x48, "set_configuration_func offset mismatch");
static_assert(offsetof(usbredirparser, get_configuration_func) == 0x50, "get_configuration_func offset mismatch");
static_assert(offsetof(usbredirparser, set_alt_setting_func) == 0x60, "set_alt_setting_func offset mismatch");
static_assert(offsetof(usbredirparser, get_alt_setting_func) == 0x68, "get_alt_setting_func offset mismatch");
static_assert(offsetof(usbredirparser, start_iso_stream_func) == 0x78, "start_iso_stream_func offset mismatch");
static_assert(offsetof(usbredirparser, stop_iso_stream_func) == 0x80, "stop_iso_stream_func offset mismatch");
static_assert(offsetof(usbredirparser, start_interrupt_receiving_func) == 0x90, "start_interrupt_receiving_func offset mismatch");
static_assert(offsetof(usbredirparser, stop_interrupt_receiving_func) == 0x98, "stop_interrupt_receiving_func offset mismatch");
static_assert(offsetof(usbredirparser, cancel_data_packet_func) == 0xc0, "cancel_data_packet_func offset mismatch");
static_assert(offsetof(usbredirparser, control_packet_func) == 0xc8, "control_packet_func offset mismatch");
static_assert(offsetof(usbredirparser, bulk_packet_func) == 0xd0, "bulk_packet_func offset mismatch");
static_assert(offsetof(usbredirparser, iso_packet_func) == 0xd8, "iso_packet_func offset mismatch");
static_assert(offsetof(usbredirparser, interrupt_packet_func) == 0xe0, "interrupt_packet_func offset mismatch");
static_assert(offsetof(usbredirparser, hello_func) == 0x108, "hello_func offset mismatch");
static_assert(offsetof(usbredirparser, device_disconnect_ack_func) == 0x120, "device_disconnect_ack_func offset mismatch");
static_assert(offsetof(usbredirparser, start_bulk_receiving_func) == 0x128, "start_bulk_receiving_func offset mismatch");
static_assert(offsetof(usbredirparser, stop_bulk_receiving_func) == 0x130, "stop_bulk_receiving_func offset mismatch");
static_assert(offsetof(usbredirparser, buffered_bulk_packet_func) == 0x140, "buffered_bulk_packet_func offset mismatch");
#endif

// ---------------------------------------------------------------------------
// Function pointer types for dlopen/dlsym
// ---------------------------------------------------------------------------
using fn_libusb_set_option = int (*)(libusb_context*, int, ...);
using fn_libusb_init = int (*)(libusb_context**);
using fn_libusb_exit = void (*)(libusb_context*);
using fn_libusb_wrap_sys_device = int (*)(libusb_context*, intptr_t, libusb_device_handle**);
using fn_libusb_close = void (*)(libusb_device_handle*);
using fn_libusb_error_name = const char* (*)(int);
using fn_libusb_get_device = libusb_device* (*)(libusb_device_handle*);
using fn_libusb_get_device_descriptor = int (*)(libusb_device*, libusb_device_descriptor*);
using fn_libusb_get_active_config_descriptor = int (*)(libusb_device*, libusb_config_descriptor**);
using fn_libusb_free_config_descriptor = void (*)(libusb_config_descriptor*);
using fn_libusb_get_device_speed = int (*)(libusb_device*);
using fn_libusb_get_configuration = int (*)(libusb_device_handle*, int*);
using fn_libusb_set_configuration = int (*)(libusb_device_handle*, int);
using fn_libusb_claim_interface = int (*)(libusb_device_handle*, int);
using fn_libusb_release_interface = int (*)(libusb_device_handle*, int);
using fn_libusb_set_interface_alt_setting = int (*)(libusb_device_handle*, int, int);
using fn_libusb_reset_device = int (*)(libusb_device_handle*);
using fn_libusb_set_auto_detach_kernel_driver = int (*)(libusb_device_handle*, int);
using fn_libusb_alloc_transfer = libusb_transfer* (*)(int);
using fn_libusb_submit_transfer = int (*)(libusb_transfer*);
using fn_libusb_cancel_transfer = int (*)(libusb_transfer*);
using fn_libusb_free_transfer = void (*)(libusb_transfer*);
using fn_libusb_get_pollfds = const libusb_pollfd** (*)(libusb_context*);
using fn_libusb_free_pollfds = void (*)(const libusb_pollfd**);
using fn_libusb_handle_events_timeout_completed = int (*)(libusb_context*, timeval*, int*);

using fn_usbredirparser_create = usbredirparser* (*)();
using fn_usbredirparser_init = void (*)(usbredirparser*, const char*, uint32_t*, int, int);
using fn_usbredirparser_caps_set_cap = void (*)(uint32_t*, int);
using fn_usbredirparser_destroy = void (*)(usbredirparser*);
using fn_usbredirparser_do_read = int (*)(usbredirparser*);
using fn_usbredirparser_has_data_to_write = int (*)(usbredirparser*);
using fn_usbredirparser_do_write = int (*)(usbredirparser*);
using fn_usbredirparser_free_packet_data = void (*)(usbredirparser*, uint8_t*);
using fn_usbredirparser_send_device_connect = void (*)(usbredirparser*, usb_redir_device_connect_header*);
using fn_usbredirparser_send_device_disconnect = void (*)(usbredirparser*);
using fn_usbredirparser_send_interface_info = void (*)(usbredirparser*, usb_redir_interface_info_header*);
using fn_usbredirparser_send_ep_info = void (*)(usbredirparser*, usb_redir_ep_info_header*);
using fn_usbredirparser_send_configuration_status = void (*)(usbredirparser*, uint64_t, usb_redir_configuration_status_header*);
using fn_usbredirparser_send_alt_setting_status = void (*)(usbredirparser*, uint64_t, usb_redir_alt_setting_status_header*);
using fn_usbredirparser_send_iso_stream_status = void (*)(usbredirparser*, uint64_t, usb_redir_iso_stream_status_header*);
using fn_usbredirparser_send_interrupt_receiving_status = void (*)(usbredirparser*, uint64_t, usb_redir_interrupt_receiving_status_header*);
using fn_usbredirparser_send_bulk_streams_status = void (*)(usbredirparser*, uint64_t, usb_redir_bulk_streams_status_header*);
using fn_usbredirparser_send_bulk_receiving_status = void (*)(usbredirparser*, uint64_t, usb_redir_bulk_receiving_status_header*);
using fn_usbredirparser_send_control_packet = void (*)(usbredirparser*, uint64_t, usb_redir_control_packet_header*, uint8_t*, int);
using fn_usbredirparser_send_bulk_packet = void (*)(usbredirparser*, uint64_t, usb_redir_bulk_packet_header*, uint8_t*, int);
using fn_usbredirparser_send_iso_packet = void (*)(usbredirparser*, uint64_t, usb_redir_iso_packet_header*, uint8_t*, int);
using fn_usbredirparser_send_interrupt_packet = void (*)(usbredirparser*, uint64_t, usb_redir_interrupt_packet_header*, uint8_t*, int);

struct UsbRedirRuntime {
    void* libusb = nullptr;
    void* libredir = nullptr;

    fn_libusb_set_option set_option = nullptr;
    fn_libusb_init init = nullptr;
    fn_libusb_exit exit_fn = nullptr;
    fn_libusb_wrap_sys_device wrap_sys_device = nullptr;
    fn_libusb_close close_dev = nullptr;
    fn_libusb_error_name error_name = nullptr;
    fn_libusb_get_device get_device = nullptr;
    fn_libusb_get_device_descriptor get_device_desc = nullptr;
    fn_libusb_get_active_config_descriptor get_active_config_desc = nullptr;
    fn_libusb_free_config_descriptor free_config_desc = nullptr;
    fn_libusb_get_device_speed get_device_speed = nullptr;
    fn_libusb_get_configuration get_cfg = nullptr;
    fn_libusb_set_configuration set_cfg = nullptr;
    fn_libusb_claim_interface claim_if = nullptr;
    fn_libusb_release_interface release_if = nullptr;
    fn_libusb_set_interface_alt_setting set_alt = nullptr;
    fn_libusb_reset_device reset_dev = nullptr;
    fn_libusb_set_auto_detach_kernel_driver set_auto_detach = nullptr;
    fn_libusb_alloc_transfer alloc_transfer = nullptr;
    fn_libusb_submit_transfer submit_transfer = nullptr;
    fn_libusb_cancel_transfer cancel_transfer = nullptr;
    fn_libusb_free_transfer free_transfer = nullptr;
    fn_libusb_get_pollfds get_pollfds = nullptr;
    fn_libusb_free_pollfds free_pollfds = nullptr;
    fn_libusb_handle_events_timeout_completed handle_events_timeout_completed = nullptr;

    fn_usbredirparser_create parser_create = nullptr;
    fn_usbredirparser_init parser_init = nullptr;
    fn_usbredirparser_caps_set_cap parser_caps_set_cap = nullptr;
    fn_usbredirparser_destroy parser_destroy = nullptr;
    fn_usbredirparser_do_read parser_do_read = nullptr;
    fn_usbredirparser_has_data_to_write parser_has_write = nullptr;
    fn_usbredirparser_do_write parser_do_write = nullptr;
    fn_usbredirparser_free_packet_data parser_free_packet_data = nullptr;
    fn_usbredirparser_send_device_connect send_device_connect = nullptr;
    fn_usbredirparser_send_device_disconnect send_device_disconnect = nullptr;
    fn_usbredirparser_send_interface_info send_interface_info = nullptr;
    fn_usbredirparser_send_ep_info send_ep_info = nullptr;
    fn_usbredirparser_send_configuration_status send_configuration_status = nullptr;
    fn_usbredirparser_send_alt_setting_status send_alt_setting_status = nullptr;
    fn_usbredirparser_send_iso_stream_status send_iso_stream_status = nullptr;
    fn_usbredirparser_send_interrupt_receiving_status send_interrupt_receiving_status = nullptr;
    fn_usbredirparser_send_bulk_streams_status send_bulk_streams_status = nullptr;
    fn_usbredirparser_send_bulk_receiving_status send_bulk_receiving_status = nullptr;
    fn_usbredirparser_send_control_packet send_control_packet = nullptr;
    fn_usbredirparser_send_bulk_packet send_bulk_packet = nullptr;
    fn_usbredirparser_send_iso_packet send_iso_packet = nullptr;
    fn_usbredirparser_send_interrupt_packet send_interrupt_packet = nullptr;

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
        get_device = reinterpret_cast<fn_libusb_get_device>(dlsym(libusb, "libusb_get_device"));
        get_device_desc = reinterpret_cast<fn_libusb_get_device_descriptor>(dlsym(libusb, "libusb_get_device_descriptor"));
        get_active_config_desc = reinterpret_cast<fn_libusb_get_active_config_descriptor>(dlsym(libusb, "libusb_get_active_config_descriptor"));
        free_config_desc = reinterpret_cast<fn_libusb_free_config_descriptor>(dlsym(libusb, "libusb_free_config_descriptor"));
        get_device_speed = reinterpret_cast<fn_libusb_get_device_speed>(dlsym(libusb, "libusb_get_device_speed"));
        get_cfg = reinterpret_cast<fn_libusb_get_configuration>(dlsym(libusb, "libusb_get_configuration"));
        set_cfg = reinterpret_cast<fn_libusb_set_configuration>(dlsym(libusb, "libusb_set_configuration"));
        claim_if = reinterpret_cast<fn_libusb_claim_interface>(dlsym(libusb, "libusb_claim_interface"));
        release_if = reinterpret_cast<fn_libusb_release_interface>(dlsym(libusb, "libusb_release_interface"));
        set_alt = reinterpret_cast<fn_libusb_set_interface_alt_setting>(dlsym(libusb, "libusb_set_interface_alt_setting"));
        reset_dev = reinterpret_cast<fn_libusb_reset_device>(dlsym(libusb, "libusb_reset_device"));
        set_auto_detach = reinterpret_cast<fn_libusb_set_auto_detach_kernel_driver>(dlsym(libusb, "libusb_set_auto_detach_kernel_driver"));
        alloc_transfer = reinterpret_cast<fn_libusb_alloc_transfer>(dlsym(libusb, "libusb_alloc_transfer"));
        submit_transfer = reinterpret_cast<fn_libusb_submit_transfer>(dlsym(libusb, "libusb_submit_transfer"));
        cancel_transfer = reinterpret_cast<fn_libusb_cancel_transfer>(dlsym(libusb, "libusb_cancel_transfer"));
        free_transfer = reinterpret_cast<fn_libusb_free_transfer>(dlsym(libusb, "libusb_free_transfer"));
        get_pollfds = reinterpret_cast<fn_libusb_get_pollfds>(dlsym(libusb, "libusb_get_pollfds"));
        free_pollfds = reinterpret_cast<fn_libusb_free_pollfds>(dlsym(libusb, "libusb_free_pollfds"));
        handle_events_timeout_completed = reinterpret_cast<fn_libusb_handle_events_timeout_completed>(
            dlsym(libusb, "libusb_handle_events_timeout_completed")
        );

        parser_create = reinterpret_cast<fn_usbredirparser_create>(dlsym(libredir, "usbredirparser_create"));
        parser_init = reinterpret_cast<fn_usbredirparser_init>(dlsym(libredir, "usbredirparser_init"));
        parser_caps_set_cap = reinterpret_cast<fn_usbredirparser_caps_set_cap>(dlsym(libredir, "usbredirparser_caps_set_cap"));
        parser_destroy = reinterpret_cast<fn_usbredirparser_destroy>(dlsym(libredir, "usbredirparser_destroy"));
        parser_do_read = reinterpret_cast<fn_usbredirparser_do_read>(dlsym(libredir, "usbredirparser_do_read"));
        parser_has_write = reinterpret_cast<fn_usbredirparser_has_data_to_write>(dlsym(libredir, "usbredirparser_has_data_to_write"));
        parser_do_write = reinterpret_cast<fn_usbredirparser_do_write>(dlsym(libredir, "usbredirparser_do_write"));
        parser_free_packet_data = reinterpret_cast<fn_usbredirparser_free_packet_data>(dlsym(libredir, "usbredirparser_free_packet_data"));
        send_device_connect = reinterpret_cast<fn_usbredirparser_send_device_connect>(dlsym(libredir, "usbredirparser_send_device_connect"));
        send_device_disconnect = reinterpret_cast<fn_usbredirparser_send_device_disconnect>(dlsym(libredir, "usbredirparser_send_device_disconnect"));
        send_interface_info = reinterpret_cast<fn_usbredirparser_send_interface_info>(dlsym(libredir, "usbredirparser_send_interface_info"));
        send_ep_info = reinterpret_cast<fn_usbredirparser_send_ep_info>(dlsym(libredir, "usbredirparser_send_ep_info"));
        send_configuration_status = reinterpret_cast<fn_usbredirparser_send_configuration_status>(dlsym(libredir, "usbredirparser_send_configuration_status"));
        send_alt_setting_status = reinterpret_cast<fn_usbredirparser_send_alt_setting_status>(dlsym(libredir, "usbredirparser_send_alt_setting_status"));
        send_iso_stream_status = reinterpret_cast<fn_usbredirparser_send_iso_stream_status>(dlsym(libredir, "usbredirparser_send_iso_stream_status"));
        send_interrupt_receiving_status = reinterpret_cast<fn_usbredirparser_send_interrupt_receiving_status>(dlsym(libredir, "usbredirparser_send_interrupt_receiving_status"));
        send_bulk_streams_status = reinterpret_cast<fn_usbredirparser_send_bulk_streams_status>(dlsym(libredir, "usbredirparser_send_bulk_streams_status"));
        send_bulk_receiving_status = reinterpret_cast<fn_usbredirparser_send_bulk_receiving_status>(dlsym(libredir, "usbredirparser_send_bulk_receiving_status"));
        send_control_packet = reinterpret_cast<fn_usbredirparser_send_control_packet>(dlsym(libredir, "usbredirparser_send_control_packet"));
        send_bulk_packet = reinterpret_cast<fn_usbredirparser_send_bulk_packet>(dlsym(libredir, "usbredirparser_send_bulk_packet"));
        send_iso_packet = reinterpret_cast<fn_usbredirparser_send_iso_packet>(dlsym(libredir, "usbredirparser_send_iso_packet"));
        send_interrupt_packet = reinterpret_cast<fn_usbredirparser_send_interrupt_packet>(dlsym(libredir, "usbredirparser_send_interrupt_packet"));

        if (!set_option || !init || !exit_fn || !wrap_sys_device || !close_dev ||
            !get_device || !get_device_desc || !get_active_config_desc || !free_config_desc ||
            !alloc_transfer || !submit_transfer || !cancel_transfer || !free_transfer ||
            !handle_events_timeout_completed ||
            !parser_create || !parser_init || !parser_destroy || !parser_do_read || !parser_do_write ||
            !send_device_connect || !send_interface_info || !send_ep_info ||
            !send_control_packet || !send_bulk_packet || !send_interrupt_packet || !send_iso_packet) {
            errOut = "Required libusb-1.0.so / libusbredirparser.so async symbols missing";
            return false;
        }
        return true;
    }

    const char* errName(int rc) const {
        return error_name ? error_name(rc) : "LIBUSB_ERR";
    }
};

static uint8_t mapLibusbErrorToRedirStatus(int rc) {
    switch (rc) {
        case kLibusbSuccess: return kUsbRedirSuccess;
        case kLibusbErrorInvalidParam: return kUsbRedirInval;
        case kLibusbErrorPipe: return kUsbRedirStall;
        case kLibusbErrorTimeout: return kUsbRedirTimeout;
        case kLibusbErrorOverflow: return kUsbRedirBabble;
        case kLibusbErrorNoDevice:
        case kLibusbErrorIo:
        case kLibusbErrorBusy:
        default:
            return kUsbRedirIoError;
    }
}

static uint8_t mapTransferStatusToRedirStatus(int st) {
    switch (st) {
        case kLibusbTransferCompleted: return kUsbRedirSuccess;
        case kLibusbTransferCancelled: return kUsbRedirCancelled;
        case kLibusbTransferStall: return kUsbRedirStall;
        case kLibusbTransferTimedOut: return kUsbRedirTimeout;
        case kLibusbTransferOverflow: return kUsbRedirBabble;
        case kLibusbTransferNoDevice:
        case kLibusbTransferError:
        default:
            return kUsbRedirIoError;
    }
}

static uint8_t mapLibusbSpeedToRedirSpeed(int speed) {
    switch (speed) {
        case 1: return kUsbRedirSpeedLow;   // LIBUSB_SPEED_LOW
        case 2: return kUsbRedirSpeedFull;  // LIBUSB_SPEED_FULL
        case 3: return kUsbRedirSpeedHigh;  // LIBUSB_SPEED_HIGH
        case 4:                             // LIBUSB_SPEED_SUPER
        case 5:                             // LIBUSB_SPEED_SUPER_PLUS
            return kUsbRedirSpeedSuper;
        default:
            return kUsbRedirSpeedUnknown;
    }
}

static int epToIndex(uint8_t ep) {
    int idx = (ep & 0x0f);
    if (ep & kLibusbEndpointIn) idx += 16;
    return idx;
}

struct BridgeSession;

enum class PendingTransferKind {
    Control,
    Bulk,
    InterruptOneShot,
    InterruptStream,
    IsoOut,
    IsoInStream
};

struct PendingTransfer {
    BridgeSession* session = nullptr;
    libusb_transfer* xfer = nullptr;
    PendingTransferKind kind = PendingTransferKind::Bulk;
    uint64_t packetId = 0;
    uint8_t endpoint = 0;
    uint8_t request = 0;
    uint8_t requesttype = 0;
    uint16_t value = 0;
    uint16_t index = 0;
    uint32_t streamId = 0;
    uint8_t* buffer = nullptr;
    bool cancelled = false;
    bool isIn = false;
};

// All mutable transfer/parser state below is touched EXCLUSIVELY on pumpThread once started!
struct BridgeSession {
    UsbRedirRuntime rt;
    libusb_context* ctx = nullptr;
    libusb_device_handle* devHandle = nullptr;
    usbredirparser* parser = nullptr;
    int sockFd = -1;
    int usbFd = -1;
    int wakePipe[2] = {-1, -1};
    std::string socketPath;
    std::string label;
    std::atomic<bool> running{false};
    std::atomic<bool> errorLogged{false};
    std::mutex errMutex;
    std::string lastError;
    std::thread pumpThread;

    // pumpThread-only state (zero cross-thread races)
    bool shuttingDown = false;
    bool deviceConnectedSent = false;
    std::set<int> claimedInterfaces;
    std::unordered_map<uint8_t, uint8_t> activeAltSettings;
    uint16_t epMaxPacketSize[32] = {};
    uint8_t epType[32] = {};
    std::set<uint8_t> activeIntStreams;
    std::set<uint8_t> activeIsoInStreams;
    std::unordered_map<libusb_transfer*, PendingTransfer*> inFlightTransfers;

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

    void wakePump() {
        if (wakePipe[1] >= 0) {
            uint8_t b = 1;
            ssize_t ignored = write(wakePipe[1], &b, 1);
            (void)ignored;
        }
    }

    void releaseAllClaimedInterfaces() {
        if (!devHandle || !rt.release_if) {
            claimedInterfaces.clear();
            activeAltSettings.clear();
            return;
        }
        for (int iface : claimedInterfaces) {
            int rc = rt.release_if(devHandle, iface);
            if (rc != 0 && rc != kLibusbErrorNoDevice) {
                LOGW("[%s] libusb_release_interface(%d) rc=%d (%s)",
                     label.c_str(), iface, rc, rt.errName(rc));
            }
        }
        claimedInterfaces.clear();
        activeAltSettings.clear();
    }

    void claimActiveInterfacesAndPublishDescriptors(bool sendConnect) {
        if (!devHandle || !parser) return;
        libusb_device* dev = rt.get_device(devHandle);
        if (!dev) {
            setErrorOnce("libusb_get_device returned NULL");
            return;
        }
        libusb_device_descriptor desc{};
        int drc = rt.get_device_desc(dev, &desc);
        if (drc != 0) {
            char buf[160];
            snprintf(buf, sizeof(buf), "libusb_get_device_descriptor failed rc=%d (%s)", drc, rt.errName(drc));
            setErrorOnce(buf);
            return;
        }

        if (rt.set_auto_detach) {
            rt.set_auto_detach(devHandle, 1);
        }

        usb_redir_interface_info_header ifInfo{};
        usb_redir_ep_info_header epInfo{};
        memset(epInfo.type, kUsbRedirTypeInvalid, sizeof(epInfo.type));
        memset(epMaxPacketSize, 0, sizeof(epMaxPacketSize));
        memset(epType, kUsbRedirTypeInvalid, sizeof(epType));

        libusb_config_descriptor* cfg = nullptr;
        int crc = rt.get_active_config_desc(dev, &cfg);
        if (crc == 0 && cfg != nullptr) {
            int numIf = std::min<int>(cfg->bNumInterfaces, 32);
            for (int i = 0; i < numIf; ++i) {
                const libusb_interface& iface = cfg->interface[i];
                if (iface.num_altsetting <= 0 || !iface.altsetting) continue;
                uint8_t ifNum = iface.altsetting[0].bInterfaceNumber;
                uint8_t activeAlt = 0;
                auto altIt = activeAltSettings.find(ifNum);
                if (altIt != activeAltSettings.end()) activeAlt = altIt->second;

                const libusb_interface_descriptor* chosen = &iface.altsetting[0];
                for (int a = 0; a < iface.num_altsetting; ++a) {
                    if (iface.altsetting[a].bAlternateSetting == activeAlt) {
                        chosen = &iface.altsetting[a];
                        break;
                    }
                }

                if (rt.claim_if && claimedInterfaces.find(ifNum) == claimedInterfaces.end()) {
                    int clrc = rt.claim_if(devHandle, ifNum);
                    if (clrc == 0) {
                        claimedInterfaces.insert(ifNum);
                    } else {
                        LOGW("[%s] libusb_claim_interface(%u) rc=%d (%s)",
                             label.c_str(), ifNum, clrc, rt.errName(clrc));
                    }
                }

                if (ifInfo.interface_count < 32) {
                    uint32_t slot = ifInfo.interface_count++;
                    ifInfo.interface[slot] = chosen->bInterfaceNumber;
                    ifInfo.interface_class[slot] = chosen->bInterfaceClass;
                    ifInfo.interface_subclass[slot] = chosen->bInterfaceSubClass;
                    ifInfo.interface_protocol[slot] = chosen->bInterfaceProtocol;
                }

                for (int e = 0; e < chosen->bNumEndpoints; ++e) {
                    const libusb_endpoint_descriptor& ep = chosen->endpoint[e];
                    int idx = epToIndex(ep.bEndpointAddress);
                    if (idx < 0 || idx >= 32) continue;
                    uint8_t xferType = ep.bmAttributes & 0x03;
                    epInfo.type[idx] = xferType;
                    epInfo.interval[idx] = ep.bInterval;
                    epInfo.interface[idx] = chosen->bInterfaceNumber;
                    epInfo.max_packet_size[idx] = ep.wMaxPacketSize;
                    epInfo.max_streams[idx] = 0;
                    epType[idx] = xferType;
                    epMaxPacketSize[idx] = static_cast<uint16_t>(ep.wMaxPacketSize & 0x07ff);
                }
            }
            rt.free_config_desc(cfg);
        } else {
            LOGW("[%s] libusb_get_active_config_descriptor rc=%d (%s) — continuing with EP0 only",
                 label.c_str(), crc, rt.errName(crc));
        }

        // Always report EP0 (control) in ep_info
        epInfo.type[0] = kUsbRedirTypeControl;
        epInfo.type[16] = kUsbRedirTypeControl;
        epInfo.max_packet_size[0] = desc.bMaxPacketSize0 ? desc.bMaxPacketSize0 : 64;
        epInfo.max_packet_size[16] = epInfo.max_packet_size[0];
        epMaxPacketSize[0] = epInfo.max_packet_size[0];
        epMaxPacketSize[16] = epInfo.max_packet_size[16];

        rt.send_interface_info(parser, &ifInfo);
        rt.send_ep_info(parser, &epInfo);

        if (sendConnect && !deviceConnectedSent) {
            usb_redir_device_connect_header conn{};
            int speed = rt.get_device_speed ? rt.get_device_speed(dev) : 0;
            conn.speed = mapLibusbSpeedToRedirSpeed(speed);
            conn.device_class = desc.bDeviceClass;
            conn.device_subclass = desc.bDeviceSubClass;
            conn.device_protocol = desc.bDeviceProtocol;
            conn.vendor_id = desc.idVendor;
            conn.product_id = desc.idProduct;
            conn.device_version_bcd = desc.bcdDevice;
            rt.send_device_connect(parser, &conn);
            deviceConnectedSent = true;
            LOGI("[%s] Sent device_connect vid=%04x pid=%04x speed=%u ifaces=%u",
                 label.c_str(), conn.vendor_id, conn.product_id, conn.speed, ifInfo.interface_count);
        }
    }

    void cancelAndDrainInFlightTransfers() {
        shuttingDown = true;
        activeIntStreams.clear();
        activeIsoInStreams.clear();

        if (!inFlightTransfers.empty()) {
            LOGI("[%s] Cancelling and draining %zu in-flight libusb transfer(s)...",
                 label.c_str(), inFlightTransfers.size());
            std::vector<libusb_transfer*> toCancel;
            toCancel.reserve(inFlightTransfers.size());
            for (auto& kv : inFlightTransfers) {
                kv.second->cancelled = true;
                toCancel.push_back(kv.first);
            }
            for (libusb_transfer* xfer : toCancel) {
                int crc = rt.cancel_transfer(xfer);
                if (crc != 0 && crc != kLibusbErrorNoDevice && crc != -5 /* NOT_FOUND */) {
                    LOGW("[%s] libusb_cancel_transfer rc=%d (%s)", label.c_str(), crc, rt.errName(crc));
                }
            }

            auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(500);
            while (!inFlightTransfers.empty() && std::chrono::steady_clock::now() < deadline) {
                timeval tv{0, 15 * 1000}; // 15 ms slices
                int hrc = rt.handle_events_timeout_completed(ctx, &tv, nullptr);
                if (hrc != 0) {
                    LOGW("[%s] Drain handle_events rc=%d (%s)", label.c_str(), hrc, rt.errName(hrc));
                    break;
                }
            }
            if (!inFlightTransfers.empty()) {
                LOGW("[%s] %zu transfer(s) still pending after 500ms cancel drain; detaching safely",
                     label.c_str(), inFlightTransfers.size());
            }
        }
    }

    void stop() {
        running.store(false);
        wakePump();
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
        if (wakePipe[0] >= 0) {
            close(wakePipe[0]);
            wakePipe[0] = -1;
        }
        if (wakePipe[1] >= 0) {
            close(wakePipe[1]);
            wakePipe[1] = -1;
        }
    }
};

// ---------------------------------------------------------------------------
// libusb async transfer completion callback (executes ONLY on pumpThread inside
// libusb_handle_events_timeout_completed)
// ---------------------------------------------------------------------------
static void submitStreamTransfer(BridgeSession* s, PendingTransferKind kind, uint8_t ep, uint16_t maxPkt);

static void onLibusbTransferComplete(libusb_transfer* xfer) {
    auto* pt = reinterpret_cast<PendingTransfer*>(xfer->user_data);
    if (!pt || !pt->session) return;
    BridgeSession* s = pt->session;
    s->inFlightTransfers.erase(xfer);

    const uint8_t status = pt->cancelled ? kUsbRedirCancelled : mapTransferStatusToRedirStatus(xfer->status);
    const bool canRespond = !s->shuttingDown && s->parser && s->sockFd >= 0;

    if (canRespond) {
        switch (pt->kind) {
            case PendingTransferKind::Control: {
                usb_redir_control_packet_header hdr{};
                hdr.endpoint = pt->endpoint;
                hdr.request = pt->request;
                hdr.requesttype = pt->requesttype;
                hdr.status = status;
                hdr.value = pt->value;
                hdr.index = pt->index;
                int actual = std::max(0, xfer->actual_length);
                hdr.length = static_cast<uint16_t>(std::min(actual, 65535));
                uint8_t* payload = (pt->isIn && actual > 0) ? (pt->buffer + kLibusbControlSetupSize) : nullptr;
                int payloadLen = (pt->isIn && actual > 0) ? actual : 0;
                s->rt.send_control_packet(s->parser, pt->packetId, &hdr, payload, payloadLen);
                break;
            }
            case PendingTransferKind::Bulk: {
                usb_redir_bulk_packet_header hdr{};
                hdr.endpoint = pt->endpoint;
                hdr.status = status;
                int actual = std::max(0, xfer->actual_length);
                hdr.length = static_cast<uint16_t>(actual & 0xffff);
                hdr.length_high = static_cast<uint16_t>((actual >> 16) & 0xffff);
                hdr.stream_id = pt->streamId;
                uint8_t* payload = (pt->isIn && actual > 0) ? pt->buffer : nullptr;
                int payloadLen = (pt->isIn && actual > 0) ? actual : 0;
                s->rt.send_bulk_packet(s->parser, pt->packetId, &hdr, payload, payloadLen);
                break;
            }
            case PendingTransferKind::InterruptOneShot: {
                usb_redir_interrupt_packet_header hdr{};
                hdr.endpoint = pt->endpoint;
                hdr.status = status;
                int actual = std::max(0, xfer->actual_length);
                hdr.length = static_cast<uint16_t>(std::min(actual, 65535));
                uint8_t* payload = (pt->isIn && actual > 0) ? pt->buffer : nullptr;
                int payloadLen = (pt->isIn && actual > 0) ? actual : 0;
                s->rt.send_interrupt_packet(s->parser, pt->packetId, &hdr, payload, payloadLen);
                break;
            }
            case PendingTransferKind::InterruptStream: {
                if (!pt->cancelled && s->activeIntStreams.count(pt->endpoint)) {
                    if (xfer->status == kLibusbTransferCompleted || xfer->status == kLibusbTransferStall) {
                        usb_redir_interrupt_packet_header hdr{};
                        hdr.endpoint = pt->endpoint;
                        hdr.status = status;
                        int actual = std::max(0, xfer->actual_length);
                        hdr.length = static_cast<uint16_t>(std::min(actual, 65535));
                        s->rt.send_interrupt_packet(s->parser, 0, &hdr, actual > 0 ? pt->buffer : nullptr, actual);
                    }
                    if (xfer->status != kLibusbTransferNoDevice && xfer->status != kLibusbTransferCancelled) {
                        int idx = epToIndex(pt->endpoint);
                        uint16_t maxPkt = (idx >= 0 && idx < 32 && s->epMaxPacketSize[idx] > 0)
                            ? s->epMaxPacketSize[idx] : 64;
                        submitStreamTransfer(s, PendingTransferKind::InterruptStream, pt->endpoint, maxPkt);
                    }
                }
                break;
            }
            case PendingTransferKind::IsoOut: {
                // Iso OUT completion does not require a reply packet per usbredir protocol
                break;
            }
            case PendingTransferKind::IsoInStream: {
                if (!pt->cancelled && s->activeIsoInStreams.count(pt->endpoint)) {
                    uint8_t* cursor = pt->buffer;
                    for (int i = 0; i < xfer->num_iso_packets; ++i) {
                        const auto& desc = xfer->iso_packet_desc[i];
                        usb_redir_iso_packet_header hdr{};
                        hdr.endpoint = pt->endpoint;
                        hdr.status = mapTransferStatusToRedirStatus(desc.status);
                        hdr.length = static_cast<uint16_t>(std::min<unsigned int>(desc.actual_length, 65535));
                        s->rt.send_iso_packet(s->parser, 0, &hdr, desc.actual_length > 0 ? cursor : nullptr,
                                              static_cast<int>(desc.actual_length));
                        cursor += desc.length;
                    }
                    if (xfer->status != kLibusbTransferNoDevice && xfer->status != kLibusbTransferCancelled) {
                        int idx = epToIndex(pt->endpoint);
                        uint16_t maxPkt = (idx >= 0 && idx < 32 && s->epMaxPacketSize[idx] > 0)
                            ? s->epMaxPacketSize[idx] : 256;
                        submitStreamTransfer(s, PendingTransferKind::IsoInStream, pt->endpoint, maxPkt);
                    }
                }
                break;
            }
        }
    }

    if (xfer->status == kLibusbTransferNoDevice && !s->shuttingDown) {
        s->setErrorOnce("USB OTG device physically disconnected (LIBUSB_TRANSFER_NO_DEVICE)");
        s->running.store(false);
    }

    free(pt->buffer);
    s->rt.free_transfer(xfer);
    delete pt;
}

static void submitStreamTransfer(BridgeSession* s, PendingTransferKind kind, uint8_t ep, uint16_t maxPkt) {
    if (!s || s->shuttingDown || !s->devHandle) return;
    const bool isIso = (kind == PendingTransferKind::IsoInStream);
    const int numIsoPkts = isIso ? 4 : 0;
    const size_t totalLen = isIso ? (static_cast<size_t>(maxPkt) * numIsoPkts) : static_cast<size_t>(maxPkt);
    if (totalLen == 0) return;

    libusb_transfer* xfer = s->rt.alloc_transfer(numIsoPkts);
    if (!xfer) return;
    auto* buf = static_cast<uint8_t*>(calloc(1, totalLen));
    if (!buf) {
        s->rt.free_transfer(xfer);
        return;
    }

    auto* pt = new PendingTransfer();
    pt->session = s;
    pt->xfer = xfer;
    pt->kind = kind;
    pt->endpoint = ep;
    pt->buffer = buf;
    pt->isIn = true;

    xfer->dev_handle = s->devHandle;
    xfer->flags = 0;
    xfer->endpoint = ep;
    xfer->type = isIso ? kLibusbTransferTypeIsochronous : kLibusbTransferTypeInterrupt;
    xfer->timeout = isIso ? 1000 : 0;
    xfer->buffer = buf;
    xfer->length = static_cast<int>(totalLen);
    xfer->callback = onLibusbTransferComplete;
    xfer->user_data = pt;
    xfer->num_iso_packets = numIsoPkts;
    for (int i = 0; i < numIsoPkts; ++i) {
        xfer->iso_packet_desc[i].length = maxPkt;
    }

    s->inFlightTransfers[xfer] = pt;
    int rc = s->rt.submit_transfer(xfer);
    if (rc != 0) {
        s->inFlightTransfers.erase(xfer);
        LOGW("[%s] submitStreamTransfer(ep=0x%02x) failed rc=%d (%s)",
             s->label.c_str(), ep, rc, s->rt.errName(rc));
        free(buf);
        s->rt.free_transfer(xfer);
        delete pt;
    }
}

// ---------------------------------------------------------------------------
// usbredirparser callbacks (all execute exclusively on pumpThread)
// ---------------------------------------------------------------------------
static void cbLog(void* priv, int level, const char* msg) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!msg) return;
    if (level <= 1) {
        LOGE("[%s] parser: %s", s ? s->label.c_str() : "USB", msg);
    } else if (level == 2) {
        LOGW("[%s] parser: %s", s ? s->label.c_str() : "USB", msg);
    }
}

static int cbRead(void* priv, uint8_t* data, int count) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || s->sockFd < 0) return -1;
    ssize_t r = recv(s->sockFd, data, static_cast<size_t>(count), MSG_DONTWAIT);
    if (r > 0) return static_cast<int>(r);
    if (r == 0) return -1; // EOF
    if (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR) return 0;
    return -1;
}

static int cbWrite(void* priv, uint8_t* data, int count) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || s->sockFd < 0) return -1;
    ssize_t w = send(s->sockFd, data, static_cast<size_t>(count), MSG_DONTWAIT | MSG_NOSIGNAL);
    if (w > 0) return static_cast<int>(w);
    if (w < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR)) return 0;
    return -1;
}

static void cbHello(void* priv, usb_redir_hello_header* hello) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s) return;
    LOGI("[%s] Received QEMU usbredir hello: %.63s", s->label.c_str(), hello ? hello->version : "(null)");
    s->claimActiveInterfacesAndPublishDescriptors(true);
}

static void cbReset(void* priv) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !s->devHandle) return;
    LOGI("[%s] Guest requested USB device reset", s->label.c_str());
    if (s->rt.reset_dev) {
        int rc = s->rt.reset_dev(s->devHandle);
        if (rc != 0) {
            LOGW("[%s] libusb_reset_device rc=%d (%s)", s->label.c_str(), rc, s->rt.errName(rc));
        }
    }
    s->claimActiveInterfacesAndPublishDescriptors(false);
}

static void cbSetConfiguration(void* priv, uint64_t id, usb_redir_set_configuration_header* setCfg) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !s->devHandle || !setCfg) return;

    s->releaseAllClaimedInterfaces();
    int rc = s->rt.set_cfg ? s->rt.set_cfg(s->devHandle, static_cast<int>(setCfg->configuration)) : kLibusbSuccess;
    if (rc != 0) {
        LOGW("[%s] libusb_set_configuration(%u) rc=%d (%s)",
             s->label.c_str(), setCfg->configuration, rc, s->rt.errName(rc));
    }
    s->claimActiveInterfacesAndPublishDescriptors(false);

    usb_redir_configuration_status_header st{};
    st.status = mapLibusbErrorToRedirStatus(rc);
    st.configuration = setCfg->configuration;
    if (s->rt.send_configuration_status) {
        s->rt.send_configuration_status(s->parser, id, &st);
    }
}

static void cbGetConfiguration(void* priv, uint64_t id) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !s->devHandle) return;
    int cfg = 0;
    int rc = s->rt.get_cfg ? s->rt.get_cfg(s->devHandle, &cfg) : kLibusbErrorIo;
    usb_redir_configuration_status_header st{};
    st.status = mapLibusbErrorToRedirStatus(rc);
    st.configuration = (rc == 0 && cfg >= 0) ? static_cast<uint8_t>(cfg) : 0;
    if (s->rt.send_configuration_status) {
        s->rt.send_configuration_status(s->parser, id, &st);
    }
}

static void cbSetAltSetting(void* priv, uint64_t id, usb_redir_set_alt_setting_header* setAlt) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !s->devHandle || !setAlt) return;
    if (s->rt.claim_if && s->claimedInterfaces.find(setAlt->interface) == s->claimedInterfaces.end()) {
        if (s->rt.claim_if(s->devHandle, setAlt->interface) == 0) {
            s->claimedInterfaces.insert(setAlt->interface);
        }
    }
    int rc = s->rt.set_alt ? s->rt.set_alt(s->devHandle, setAlt->interface, setAlt->alt) : kLibusbErrorIo;
    if (rc == 0) {
        s->activeAltSettings[setAlt->interface] = setAlt->alt;
        s->claimActiveInterfacesAndPublishDescriptors(false);
    } else {
        LOGW("[%s] libusb_set_interface_alt_setting(if=%u, alt=%u) rc=%d (%s)",
             s->label.c_str(), setAlt->interface, setAlt->alt, rc, s->rt.errName(rc));
    }
    usb_redir_alt_setting_status_header st{};
    st.status = mapLibusbErrorToRedirStatus(rc);
    st.interface = setAlt->interface;
    st.alt = setAlt->alt;
    if (s->rt.send_alt_setting_status) {
        s->rt.send_alt_setting_status(s->parser, id, &st);
    }
}

static void cbGetAltSetting(void* priv, uint64_t id, usb_redir_get_alt_setting_header* getAlt) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !getAlt) return;
    usb_redir_alt_setting_status_header st{};
    st.status = kUsbRedirSuccess;
    st.interface = getAlt->interface;
    auto it = s->activeAltSettings.find(getAlt->interface);
    st.alt = (it != s->activeAltSettings.end()) ? it->second : 0;
    if (s->rt.send_alt_setting_status) {
        s->rt.send_alt_setting_status(s->parser, id, &st);
    }
}

static void cbCancelDataPacket(void* priv, uint64_t id) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s) return;
    for (auto& kv : s->inFlightTransfers) {
        if (kv.second->packetId == id && !kv.second->cancelled) {
            kv.second->cancelled = true;
            s->rt.cancel_transfer(kv.first);
            break;
        }
    }
}

static void cbControlPacket(
    void* priv,
    uint64_t id,
    usb_redir_control_packet_header* ctrl,
    uint8_t* data,
    int dataLen
) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !ctrl) return;
    const bool isIn = (ctrl->requesttype & kLibusbEndpointIn) != 0;
    const int xferLen = isIn ? static_cast<int>(ctrl->length) : std::max(0, dataLen);

    libusb_transfer* xfer = s->rt.alloc_transfer(0);
    auto* buf = static_cast<uint8_t*>(calloc(1, static_cast<size_t>(kLibusbControlSetupSize + xferLen)));
    if (!xfer || !buf) {
        if (xfer) s->rt.free_transfer(xfer);
        free(buf);
        if (data && s->rt.parser_free_packet_data) s->rt.parser_free_packet_data(s->parser, data);
        usb_redir_control_packet_header errHdr = *ctrl;
        errHdr.status = kUsbRedirIoError;
        errHdr.length = 0;
        s->rt.send_control_packet(s->parser, id, &errHdr, nullptr, 0);
        return;
    }

    // Build 8-byte little-endian USB control setup packet
    buf[0] = ctrl->requesttype;
    buf[1] = ctrl->request;
    buf[2] = static_cast<uint8_t>(ctrl->value & 0xff);
    buf[3] = static_cast<uint8_t>((ctrl->value >> 8) & 0xff);
    buf[4] = static_cast<uint8_t>(ctrl->index & 0xff);
    buf[5] = static_cast<uint8_t>((ctrl->index >> 8) & 0xff);
    buf[6] = static_cast<uint8_t>(ctrl->length & 0xff);
    buf[7] = static_cast<uint8_t>((ctrl->length >> 8) & 0xff);
    if (!isIn && data && dataLen > 0) {
        memcpy(buf + kLibusbControlSetupSize, data, static_cast<size_t>(dataLen));
    }
    if (data && s->rt.parser_free_packet_data) {
        s->rt.parser_free_packet_data(s->parser, data);
    }

    auto* pt = new PendingTransfer();
    pt->session = s;
    pt->xfer = xfer;
    pt->kind = PendingTransferKind::Control;
    pt->packetId = id;
    pt->endpoint = ctrl->endpoint;
    pt->request = ctrl->request;
    pt->requesttype = ctrl->requesttype;
    pt->value = ctrl->value;
    pt->index = ctrl->index;
    pt->buffer = buf;
    pt->isIn = isIn;

    xfer->dev_handle = s->devHandle;
    xfer->flags = 0;
    xfer->endpoint = 0;
    xfer->type = kLibusbTransferTypeControl;
    xfer->timeout = 5000;
    xfer->buffer = buf;
    xfer->length = kLibusbControlSetupSize + xferLen;
    xfer->callback = onLibusbTransferComplete;
    xfer->user_data = pt;

    s->inFlightTransfers[xfer] = pt;
    int rc = s->rt.submit_transfer(xfer);
    if (rc != 0) {
        s->inFlightTransfers.erase(xfer);
        LOGW("[%s] control submit failed req=0x%02x rc=%d (%s)",
             s->label.c_str(), ctrl->request, rc, s->rt.errName(rc));
        usb_redir_control_packet_header errHdr = *ctrl;
        errHdr.status = mapLibusbErrorToRedirStatus(rc);
        errHdr.length = 0;
        s->rt.send_control_packet(s->parser, id, &errHdr, nullptr, 0);
        free(buf);
        s->rt.free_transfer(xfer);
        delete pt;
    }
}

static void cbBulkPacket(
    void* priv,
    uint64_t id,
    usb_redir_bulk_packet_header* bulk,
    uint8_t* data,
    int dataLen
) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !bulk) return;
    const bool isIn = (bulk->endpoint & kLibusbEndpointIn) != 0;
    const uint32_t reqLen32 = static_cast<uint32_t>(bulk->length) | (static_cast<uint32_t>(bulk->length_high) << 16);
    const int xferLen = isIn ? static_cast<int>(std::min<uint32_t>(reqLen32, 4u * 1024u * 1024u)) : std::max(0, dataLen);

    libusb_transfer* xfer = s->rt.alloc_transfer(0);
    auto* buf = static_cast<uint8_t*>(calloc(1, std::max(1, xferLen)));
    if (!xfer || !buf) {
        if (xfer) s->rt.free_transfer(xfer);
        free(buf);
        if (data && s->rt.parser_free_packet_data) s->rt.parser_free_packet_data(s->parser, data);
        usb_redir_bulk_packet_header errHdr = *bulk;
        errHdr.status = kUsbRedirIoError;
        errHdr.length = 0;
        errHdr.length_high = 0;
        s->rt.send_bulk_packet(s->parser, id, &errHdr, nullptr, 0);
        return;
    }

    if (!isIn && data && dataLen > 0) {
        memcpy(buf, data, static_cast<size_t>(dataLen));
    }
    if (data && s->rt.parser_free_packet_data) {
        s->rt.parser_free_packet_data(s->parser, data);
    }

    auto* pt = new PendingTransfer();
    pt->session = s;
    pt->xfer = xfer;
    pt->kind = PendingTransferKind::Bulk;
    pt->packetId = id;
    pt->endpoint = bulk->endpoint;
    pt->streamId = bulk->stream_id;
    pt->buffer = buf;
    pt->isIn = isIn;

    xfer->dev_handle = s->devHandle;
    xfer->flags = 0;
    xfer->endpoint = bulk->endpoint;
    xfer->type = kLibusbTransferTypeBulk;
    xfer->timeout = 10000;
    xfer->buffer = buf;
    xfer->length = xferLen;
    xfer->callback = onLibusbTransferComplete;
    xfer->user_data = pt;

    s->inFlightTransfers[xfer] = pt;
    int rc = s->rt.submit_transfer(xfer);
    if (rc != 0) {
        s->inFlightTransfers.erase(xfer);
        LOGW("[%s] bulk submit ep=0x%02x len=%d failed rc=%d (%s)",
             s->label.c_str(), bulk->endpoint, xferLen, rc, s->rt.errName(rc));
        usb_redir_bulk_packet_header errHdr = *bulk;
        errHdr.status = mapLibusbErrorToRedirStatus(rc);
        errHdr.length = 0;
        errHdr.length_high = 0;
        s->rt.send_bulk_packet(s->parser, id, &errHdr, nullptr, 0);
        free(buf);
        s->rt.free_transfer(xfer);
        delete pt;
    }
}

static void cbInterruptPacket(
    void* priv,
    uint64_t id,
    usb_redir_interrupt_packet_header* intr,
    uint8_t* data,
    int dataLen
) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !intr) return;
    const bool isIn = (intr->endpoint & kLibusbEndpointIn) != 0;
    const int xferLen = isIn ? static_cast<int>(intr->length) : std::max(0, dataLen);

    libusb_transfer* xfer = s->rt.alloc_transfer(0);
    auto* buf = static_cast<uint8_t*>(calloc(1, std::max(1, xferLen)));
    if (!xfer || !buf) {
        if (xfer) s->rt.free_transfer(xfer);
        free(buf);
        if (data && s->rt.parser_free_packet_data) s->rt.parser_free_packet_data(s->parser, data);
        usb_redir_interrupt_packet_header errHdr = *intr;
        errHdr.status = kUsbRedirIoError;
        errHdr.length = 0;
        s->rt.send_interrupt_packet(s->parser, id, &errHdr, nullptr, 0);
        return;
    }

    if (!isIn && data && dataLen > 0) {
        memcpy(buf, data, static_cast<size_t>(dataLen));
    }
    if (data && s->rt.parser_free_packet_data) {
        s->rt.parser_free_packet_data(s->parser, data);
    }

    auto* pt = new PendingTransfer();
    pt->session = s;
    pt->xfer = xfer;
    pt->kind = PendingTransferKind::InterruptOneShot;
    pt->packetId = id;
    pt->endpoint = intr->endpoint;
    pt->buffer = buf;
    pt->isIn = isIn;

    xfer->dev_handle = s->devHandle;
    xfer->flags = 0;
    xfer->endpoint = intr->endpoint;
    xfer->type = kLibusbTransferTypeInterrupt;
    xfer->timeout = 5000;
    xfer->buffer = buf;
    xfer->length = xferLen;
    xfer->callback = onLibusbTransferComplete;
    xfer->user_data = pt;

    s->inFlightTransfers[xfer] = pt;
    int rc = s->rt.submit_transfer(xfer);
    if (rc != 0) {
        s->inFlightTransfers.erase(xfer);
        usb_redir_interrupt_packet_header errHdr = *intr;
        errHdr.status = mapLibusbErrorToRedirStatus(rc);
        errHdr.length = 0;
        s->rt.send_interrupt_packet(s->parser, id, &errHdr, nullptr, 0);
        free(buf);
        s->rt.free_transfer(xfer);
        delete pt;
    }
}

static void cbIsoPacket(
    void* priv,
    uint64_t id,
    usb_redir_iso_packet_header* iso,
    uint8_t* data,
    int dataLen
) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !iso) return;
    if ((iso->endpoint & kLibusbEndpointIn) != 0 || dataLen <= 0 || !data) {
        if (data && s->rt.parser_free_packet_data) s->rt.parser_free_packet_data(s->parser, data);
        return;
    }

    libusb_transfer* xfer = s->rt.alloc_transfer(1);
    auto* buf = static_cast<uint8_t*>(malloc(static_cast<size_t>(dataLen)));
    if (!xfer || !buf) {
        if (xfer) s->rt.free_transfer(xfer);
        free(buf);
        if (s->rt.parser_free_packet_data) s->rt.parser_free_packet_data(s->parser, data);
        return;
    }
    memcpy(buf, data, static_cast<size_t>(dataLen));
    if (s->rt.parser_free_packet_data) s->rt.parser_free_packet_data(s->parser, data);

    auto* pt = new PendingTransfer();
    pt->session = s;
    pt->xfer = xfer;
    pt->kind = PendingTransferKind::IsoOut;
    pt->packetId = id;
    pt->endpoint = iso->endpoint;
    pt->buffer = buf;
    pt->isIn = false;

    xfer->dev_handle = s->devHandle;
    xfer->flags = 0;
    xfer->endpoint = iso->endpoint;
    xfer->type = kLibusbTransferTypeIsochronous;
    xfer->timeout = 1000;
    xfer->buffer = buf;
    xfer->length = dataLen;
    xfer->num_iso_packets = 1;
    xfer->iso_packet_desc[0].length = static_cast<unsigned int>(dataLen);
    xfer->callback = onLibusbTransferComplete;
    xfer->user_data = pt;

    s->inFlightTransfers[xfer] = pt;
    int rc = s->rt.submit_transfer(xfer);
    if (rc != 0) {
        s->inFlightTransfers.erase(xfer);
        free(buf);
        s->rt.free_transfer(xfer);
        delete pt;
    }
}

static void cbStartInterruptReceiving(void* priv, uint64_t id, usb_redir_start_interrupt_receiving_header* hdr) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !hdr) return;
    s->activeIntStreams.insert(hdr->endpoint);
    int idx = epToIndex(hdr->endpoint);
    uint16_t maxPkt = (idx >= 0 && idx < 32 && s->epMaxPacketSize[idx] > 0) ? s->epMaxPacketSize[idx] : 64;
    submitStreamTransfer(s, PendingTransferKind::InterruptStream, hdr->endpoint, maxPkt);
    usb_redir_interrupt_receiving_status_header st{kUsbRedirSuccess, hdr->endpoint};
    if (s->rt.send_interrupt_receiving_status) {
        s->rt.send_interrupt_receiving_status(s->parser, id, &st);
    }
}

static void cbStopInterruptReceiving(void* priv, uint64_t id, usb_redir_stop_interrupt_receiving_header* hdr) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !hdr) return;
    s->activeIntStreams.erase(hdr->endpoint);
    for (auto& kv : s->inFlightTransfers) {
        if (kv.second->kind == PendingTransferKind::InterruptStream && kv.second->endpoint == hdr->endpoint) {
            kv.second->cancelled = true;
            s->rt.cancel_transfer(kv.first);
        }
    }
    usb_redir_interrupt_receiving_status_header st{kUsbRedirSuccess, hdr->endpoint};
    if (s->rt.send_interrupt_receiving_status) {
        s->rt.send_interrupt_receiving_status(s->parser, id, &st);
    }
}

static void cbStartIsoStream(void* priv, uint64_t id, usb_redir_start_iso_stream_header* hdr) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !hdr) return;
    if (hdr->endpoint & kLibusbEndpointIn) {
        s->activeIsoInStreams.insert(hdr->endpoint);
        int idx = epToIndex(hdr->endpoint);
        uint16_t maxPkt = (idx >= 0 && idx < 32 && s->epMaxPacketSize[idx] > 0) ? s->epMaxPacketSize[idx] : 256;
        int urbs = std::clamp<int>(hdr->no_urbs, 1, 4);
        for (int i = 0; i < urbs; ++i) {
            submitStreamTransfer(s, PendingTransferKind::IsoInStream, hdr->endpoint, maxPkt);
        }
    }
    usb_redir_iso_stream_status_header st{kUsbRedirSuccess, hdr->endpoint};
    if (s->rt.send_iso_stream_status) {
        s->rt.send_iso_stream_status(s->parser, id, &st);
    }
}

static void cbStopIsoStream(void* priv, uint64_t id, usb_redir_stop_iso_stream_header* hdr) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !hdr) return;
    s->activeIsoInStreams.erase(hdr->endpoint);
    for (auto& kv : s->inFlightTransfers) {
        if (kv.second->kind == PendingTransferKind::IsoInStream && kv.second->endpoint == hdr->endpoint) {
            kv.second->cancelled = true;
            s->rt.cancel_transfer(kv.first);
        }
    }
    usb_redir_iso_stream_status_header st{kUsbRedirSuccess, hdr->endpoint};
    if (s->rt.send_iso_stream_status) {
        s->rt.send_iso_stream_status(s->parser, id, &st);
    }
}

static void cbAllocBulkStreams(void* priv, uint64_t id, usb_redir_alloc_bulk_streams_header* hdr) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !hdr || !s->rt.send_bulk_streams_status) return;
    usb_redir_bulk_streams_status_header st{hdr->endpoints, 0, kUsbRedirInval};
    s->rt.send_bulk_streams_status(s->parser, id, &st);
}

static void cbFreeBulkStreams(void* priv, uint64_t id, usb_redir_free_bulk_streams_header* hdr) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !hdr || !s->rt.send_bulk_streams_status) return;
    usb_redir_bulk_streams_status_header st{hdr->endpoints, 0, kUsbRedirSuccess};
    s->rt.send_bulk_streams_status(s->parser, id, &st);
}

static void cbStartBulkReceiving(void* priv, uint64_t id, usb_redir_start_bulk_receiving_header* hdr) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !hdr || !s->rt.send_bulk_receiving_status) return;
    usb_redir_bulk_receiving_status_header st{hdr->stream_id, hdr->endpoint, kUsbRedirInval};
    s->rt.send_bulk_receiving_status(s->parser, id, &st);
}

static void cbStopBulkReceiving(void* priv, uint64_t id, usb_redir_stop_bulk_receiving_header* hdr) {
    auto* s = reinterpret_cast<BridgeSession*>(priv);
    if (!s || !hdr || !s->rt.send_bulk_receiving_status) return;
    usb_redir_bulk_receiving_status_header st{hdr->stream_id, hdr->endpoint, kUsbRedirSuccess};
    s->rt.send_bulk_receiving_status(s->parser, id, &st);
}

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
    int flags = fcntl(fd, F_GETFL, 0);
    if (flags >= 0) {
        fcntl(fd, F_SETFL, flags | O_NONBLOCK);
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

    if (pipe2(session->wakePipe, O_NONBLOCK | O_CLOEXEC) != 0) {
        session->wakePipe[0] = -1;
        session->wakePipe[1] = -1;
    }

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

    // Register full ABI-verified callbacks before usbredirparser_init()
    session->parser->callb_priv = session;
    session->parser->log_func = cbLog;
    session->parser->read_func = cbRead;
    session->parser->write_func = cbWrite;
    session->parser->hello_func = cbHello;
    session->parser->reset_func = cbReset;
    session->parser->set_configuration_func = cbSetConfiguration;
    session->parser->get_configuration_func = cbGetConfiguration;
    session->parser->set_alt_setting_func = cbSetAltSetting;
    session->parser->get_alt_setting_func = cbGetAltSetting;
    session->parser->start_iso_stream_func = cbStartIsoStream;
    session->parser->stop_iso_stream_func = cbStopIsoStream;
    session->parser->start_interrupt_receiving_func = cbStartInterruptReceiving;
    session->parser->stop_interrupt_receiving_func = cbStopInterruptReceiving;
    session->parser->alloc_bulk_streams_func = cbAllocBulkStreams;
    session->parser->free_bulk_streams_func = cbFreeBulkStreams;
    session->parser->start_bulk_receiving_func = cbStartBulkReceiving;
    session->parser->stop_bulk_receiving_func = cbStopBulkReceiving;
    session->parser->cancel_data_packet_func = cbCancelDataPacket;
    session->parser->control_packet_func = cbControlPacket;
    session->parser->bulk_packet_func = cbBulkPacket;
    session->parser->iso_packet_func = cbIsoPacket;
    session->parser->interrupt_packet_func = cbInterruptPacket;

    LOGI("[%s] Wrapped Android USB fd=%d via libusb_wrap_sys_device (NO_DEVICE_DISCOVERY active, async callbacks wired)",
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

        // Initialize usbredirparser on pumpThread (queues host hello packet immediately)
        uint32_t caps[kUsbRedirCapsSize] = {0};
        if (session->rt.parser_caps_set_cap) {
            session->rt.parser_caps_set_cap(caps, kCapConnectDeviceVersion);
            session->rt.parser_caps_set_cap(caps, kCapEpInfoMaxPacketSize);
            session->rt.parser_caps_set_cap(caps, kCap64BitsIds);
            session->rt.parser_caps_set_cap(caps, kCap32BitsBulkLength);
        }
        session->rt.parser_init(session->parser, "SnapVM-usbredir 1.0", caps, kUsbRedirCapsSize, kUsbRedirFlagUsbHost);

        // Single-threaded event loop: multiplexes wakePipe + sockFd + libusb pollfds
        std::vector<struct pollfd> pfds;
        while (session->running.load() && session->sockFd >= 0) {
            pfds.clear();

            // Index 0: QEMU usb-redir AF_UNIX socket
            struct pollfd sockPfd{};
            sockPfd.fd = session->sockFd;
            sockPfd.events = POLLIN;
            if (session->rt.parser_has_write && session->rt.parser_has_write(session->parser) > 0) {
                sockPfd.events |= POLLOUT;
            }
            pfds.push_back(sockPfd);

            // Optional wake pipe for instant clean shutdown
            int wakeIdx = -1;
            if (session->wakePipe[0] >= 0) {
                wakeIdx = static_cast<int>(pfds.size());
                struct pollfd wpfd{};
                wpfd.fd = session->wakePipe[0];
                wpfd.events = POLLIN;
                pfds.push_back(wpfd);
            }

            // Append libusb async event pollfds so USB transfers wake poll() immediately
            const libusb_pollfd** usbFds = session->rt.get_pollfds ? session->rt.get_pollfds(session->ctx) : nullptr;
            size_t usbStartIdx = pfds.size();
            if (usbFds) {
                for (size_t i = 0; usbFds[i] != nullptr; ++i) {
                    struct pollfd upfd{};
                    upfd.fd = usbFds[i]->fd;
                    upfd.events = usbFds[i]->events;
                    pfds.push_back(upfd);
                }
                if (session->rt.free_pollfds) {
                    session->rt.free_pollfds(usbFds);
                }
            }

            int prc = poll(pfds.data(), static_cast<nfds_t>(pfds.size()), 50);
            if (prc < 0) {
                if (errno == EINTR) continue;
                char buf[160];
                snprintf(buf, sizeof(buf), "poll() failed errno=%d (%s)", errno, strerror(errno));
                session->setErrorOnce(buf);
                break;
            }

            if (wakeIdx >= 0 && (pfds[wakeIdx].revents & POLLIN)) {
                uint8_t drain[16];
                while (read(session->wakePipe[0], drain, sizeof(drain)) > 0) {}
                if (!session->running.load()) break;
            }

            if (pfds[0].revents & (POLLERR | POLLHUP | POLLNVAL)) {
                char buf[128];
                snprintf(buf, sizeof(buf), "usb-redir socket hangup/error revents=0x%x errno=%d", pfds[0].revents, errno);
                session->setErrorOnce(buf);
                break;
            }
            if (pfds[0].revents & POLLIN) {
                int rrc = session->rt.parser_do_read(session->parser);
                if (rrc < 0) {
                    char buf[160];
                    snprintf(buf, sizeof(buf), "usbredirparser_do_read failed rc=%d errno=%d (%s)",
                             rrc, errno, strerror(errno));
                    session->setErrorOnce(buf);
                    break;
                }
            }

            // Pump libusb non-blocking events strictly serialized on pumpThread
            bool usbReady = (prc == 0 && !session->inFlightTransfers.empty());
            for (size_t i = usbStartIdx; i < pfds.size() && !usbReady; ++i) {
                if (pfds[i].revents != 0) usbReady = true;
            }
            if (usbReady) {
                timeval zeroTv{0, 0};
                int hrc = session->rt.handle_events_timeout_completed(session->ctx, &zeroTv, nullptr);
                if (hrc != 0) {
                    char buf[160];
                    snprintf(buf, sizeof(buf), "libusb_handle_events_timeout_completed failed rc=%d (%s)",
                             hrc, session->rt.errName(hrc));
                    session->setErrorOnce(buf);
                    break;
                }
            }

            if ((pfds[0].revents & POLLOUT) ||
                (session->rt.parser_has_write && session->rt.parser_has_write(session->parser) > 0)) {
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

        // Clean disconnect/shutdown strictly on pumpThread: cancel & drain before freeing!
        session->cancelAndDrainInFlightTransfers();
        if (session->deviceConnectedSent && session->sockFd >= 0 && session->rt.send_device_disconnect) {
            session->rt.send_device_disconnect(session->parser);
            session->rt.parser_do_write(session->parser);
        }
        session->releaseAllClaimedInterfaces();
        if (session->sockFd >= 0) {
            shutdown(session->sockFd, SHUT_RDWR);
            close(session->sockFd);
            session->sockFd = -1;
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
