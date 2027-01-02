#ifndef SNAPVM_STUDIO_COMMON_H
#define SNAPVM_STUDIO_COMMON_H

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0501
#endif
#ifndef _WIN32_IE
#define _WIN32_IE 0x0600
#endif

#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <commctrl.h>
#include <commdlg.h>
#include <shellapi.h>
#include <shlobj.h>
#include <setupapi.h>
#include <cfgmgr32.h>
#include <mmsystem.h>
#include <stdint.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>

/* Resource IDs (match snapvm_studio.rc) */
#define IDI_SNAPVM_APP 101
#define IDB_SNAPVM_OEM 102

/* Branding constants (UTF-16LE embedded in PE) */
#define STUDIO_APP_TITLE        L"SnapVM Guest Studio"
#define STUDIO_BRAND_CREATOR    L"Created by Bradley Callison \x2022 Rural ERides"
#define STUDIO_BRAND_SHORT      L"Bradley Callison \x2022 Rural ERides"
#define STUDIO_BRAND_COMPANY    L"Rural ERides"
#define STUDIO_BRAND_AUTHOR     L"Bradley Callison"
#define STUDIO_VERSION_STR      L"v2.0"

/* Android localhost relay via QEMU SLIRP gateway */
#define STUDIO_RELAY_HOST       "10.0.2.2"
#define STUDIO_RELAY_PORT       18745

/* Navigation tab indices */
enum StudioTabIndex {
    TAB_DASHBOARD = 0,
    TAB_DRIVERS   = 1,
    TAB_STORE     = 2,
    TAB_DISPLAY   = 3,
    TAB_TUNER     = 4,
    TAB_HOSTSHARE = 5,
    TAB_HWBRIDGE  = 6,
    TAB_SNAPSHOTS = 7,
    TAB_ABOUT     = 8,
    TAB_PHONELINK = 9,
    TAB_AI        = 10,
    TAB_DIAG      = 11,
    TAB_COUNT     = 12
};

/* Live themes */
enum StudioThemeId {
    THEME_OBSIDIAN    = 0,
    THEME_RURAL_ERIDES = 1,
    THEME_AERO_GLASS  = 2,
    THEME_XP_CLEAN    = 3,
    THEME_COUNT       = 4
};

/* Custom window messages */
#define WM_STUDIO_TELEMETRY     (WM_APP + 10)
#define WM_STUDIO_TOAST         (WM_APP + 11)
#define WM_STUDIO_TRAY          (WM_APP + 12)
#define WM_STUDIO_SYNC_EVENT    (WM_APP + 13)
#define WM_STUDIO_BENCH_DONE    (WM_APP + 14)
#define WM_STUDIO_STORE_PROG    (WM_APP + 15)
#define WM_STUDIO_SWITCH_TAB    (WM_APP + 16)
#define WM_STUDIO_HWBRIDGE_UPD  (WM_APP + 17)
#define WM_STUDIO_SNAPSHOT_UPD  (WM_APP + 18)

/* Global Hotkeys */
#define HOTKEY_TOGGLE_OSD       1001
#define HOTKEY_SPOTLIGHT        1002
#define HOTKEY_SNAPAI           1003
#define HOTKEY_CLIPVAULT        1004

/* Main shell timers */
#define TIMER_TELEMETRY_POLL    2001
#define TIMER_SPARKLINE_TICK    2002
#define TIMER_TOAST_DISMISS     2003
#define TIMER_OSD_REFRESH       2004

/* Sidebar & topbar button IDs */
#define IDC_SIDEBAR_TAB_BASE    3000
#define IDC_BTN_THEME_CYCLE     3020
#define IDC_BTN_OSD_TOGGLE      3021
#define IDC_BTN_SPOTLIGHT       3022
#define IDC_BTN_SCREENSHOT      3023

/* Tray menu IDs */
#define IDM_TRAY_SHOW           4001
#define IDM_TRAY_OSD            4002
#define IDM_TRAY_AUTOFIT        4003
#define IDM_TRAY_SCREENSHOT     4004
#define IDM_TRAY_SPOTLIGHT      4005
#define IDM_TRAY_EXIT           4006

/* Shared theme palette */
typedef struct StudioTheme {
    const wchar_t *name;
    COLORREF bgWindow;
    COLORREF bgSidebar;
    COLORREF bgCard;
    COLORREF bgCardAlt;
    COLORREF bgInput;
    COLORREF border;
    COLORREF textPrimary;
    COLORREF textSecondary;
    COLORREF accent;
    COLORREF accentHover;
    COLORREF accentText;
    COLORREF success;
    COLORREF warning;
    COLORREF danger;
    bool     isDark;
} StudioTheme;

/* Host telemetry from Android 10.0.2.2:18745/api/hostinfo */
typedef struct HostInfo {
    bool     connected;
    wchar_t  deviceModel[128];
    wchar_t  androidVersion[64];
    wchar_t  gpuRenderer[128];
    wchar_t  displayMode[64];
    wchar_t  vmName[128];
    wchar_t  vmId[64];
    int      socTempC;
    int      batteryPct;
    bool     batteryCharging;
    int      viewportW;
    int      viewportH;
    int      targetRefreshHz;
    int      hostRamFreeMb;
    int      hostRamTotalMb;
    bool     qmpAvailable;
    bool     hostShareReady;
    bool     telephonyAvailable;
    double   ambientLux;
    wchar_t  aiTier[64];
    bool     directStorageReady;
    bool     keyCaptureEnabled;
    bool     shizukuReady;
    bool     updateAvailable;
    DWORD    lastOkTick;
} HostInfo;

/* Guest OS & local telemetry */
typedef struct GuestInfo {
    DWORD    osMajor;
    DWORD    osMinor;
    DWORD    osBuild;
    bool     is64BitOs;
    bool     isAdmin;
    wchar_t  osLabel[128];
    wchar_t  cpuBrand[96];
    DWORD    cpuCores;
    DWORD    ramTotalMb;
    DWORD    ramAvailMb;
    int      cpuUsagePct;
    int      ramUsagePct;
    int      screenW;
    int      screenH;
    int      screenHz;
    bool     aeroDwmActive;
    wchar_t  gpuAdapter[128];
    wchar_t  gpuDriverVer[64];
    wchar_t  isoDrive[8];
    wchar_t  aeroIsoDrive[8];
} GuestInfo;

/* Hardware device entry for Drivers & Auto-Healer */
#define MAX_PCI_DEVICES 128
typedef struct PciDeviceEntry {
    wchar_t  description[128];
    wchar_t  hardwareId[160];
    wchar_t  instanceId[200];
    wchar_t  driverKey[128];
    wchar_t  serviceName[64];
    wchar_t  deviceClass[32];
    wchar_t  busType[16];
    DWORD    problemCode;
    bool     hasProblem;
    bool     isVmvga;
    bool     isVirtio;
    bool     isQxl;
    bool     isUhci;
    bool     isDisplay;
    bool     isNetwork;
    bool     isStorage;
    bool     isAudio;
    wchar_t  suggestedInfRel[128];
    char     catalogPkgId[64];
} PciDeviceEntry;

/* Software store catalog entry */
#define MAX_CATALOG_ITEMS 64
typedef struct CatalogItem {
    char     id[64];
    wchar_t  name[128];
    wchar_t  category[48];
    wchar_t  version[48];
    wchar_t  summary[192];
    wchar_t  minOs[32];
    wchar_t  targetOs[24];
    wchar_t  installHint[24];
    wchar_t  fileName[128];
    int64_t  sizeBytes;
    bool     cached;
    bool     checked;
    bool     requiresAdmin;
} CatalogItem;

/* HostShare file entry */
#define MAX_HOSTSHARE_ITEMS 256
typedef struct HostShareItem {
    wchar_t  name[160];
    wchar_t  relPath[260];
    int64_t  sizeBytes;
    int64_t  modifiedMs;
    bool     isDir;
} HostShareItem;

/* QMP VM snapshot entry */
#define MAX_VM_SNAPSHOTS 64
typedef struct VmSnapshotEntry {
    wchar_t  id[32];
    wchar_t  tag[96];
    wchar_t  vmSize[32];
    wchar_t  dateStr[48];
    wchar_t  vmClock[32];
} VmSnapshotEntry;

/* Hardware Bridge SHWB state */
typedef struct HwBridgeState {
    bool     connected;
    wchar_t  portPath[128];
    int      batteryPct;
    bool     batteryCharging;
    uint16_t padButtons;
    uint8_t  padLt;
    uint8_t  padRt;
    int16_t  padLx;
    int16_t  padLy;
    int16_t  padRx;
    int16_t  padRy;
    DWORD    packetsRx;
    DWORD    clipboardEvents;
    DWORD    lastPacketTick;
    bool     clipSyncEnabled;
} HwBridgeState;

/* D3D9 / GDI benchmark result */
typedef struct BenchmarkResult {
    bool     running;
    bool     completed;
    bool     usedD3d9;
    wchar_t  rendererName[128];
    double   avgFps;
    double   peakFps;
    int      score;
    double   frameTimeMs;
    DWORD    framesRendered;
    DWORD    durationMs;
    DWORD    vcpuCount;
    bool     hasAvx;
    bool     hasUhci;
    int      tcgCpuScore;
    int      score2d;
    int      scoreCpu;
    int      scoreStorage;
    int      scoreRamBridge;
    double   low1PctFps;
    double   snapScoreComposite;
    double   prevSnapScore;
    double   bridgePingMs;
} BenchmarkResult;

/* SnapLink phone continuity structs */
typedef struct PhoneCallState {
    bool     enabled;
    bool     telephonyAvailable;
    wchar_t  state[32];
    wchar_t  number[64];
    bool     muted;
    wchar_t  audioRoute[32];
    bool     qemuAudioDucked;
    wchar_t  complianceMode[64];
} PhoneCallState;

#define MAX_PHONE_NOTIFS 32
typedef struct PhoneNotifItem {
    wchar_t  id[64];
    wchar_t  appName[64];
    wchar_t  title[128];
    wchar_t  text[256];
    int64_t  timestampMs;
    bool     canReply;
} PhoneNotifItem;

typedef struct PhoneOtpInfo {
    bool     enabled;
    bool     available;
    wchar_t  code[24];
    wchar_t  sourceApp[64];
    int64_t  expiresAtMs;
} PhoneOtpInfo;

#define MAX_PHONE_APPS 60
typedef struct PhoneAppItem {
    wchar_t  label[96];
    char     packageName[160];
} PhoneAppItem;

/* SnapAI structs */
typedef struct AiStatusInfo {
    wchar_t  activeTier[64];
    wchar_t  providerName[64];
    wchar_t  modelName[96];
    bool     builtInGeminiConfigured;
    bool     visionSupported;
    bool     offlineReady;
} AiStatusInfo;

typedef struct AiReplyInfo {
    bool     ok;
    wchar_t  reply[4096];
    wchar_t  provider[64];
    int64_t  latencyMs;
    wchar_t  suggestedCommand[512];
    wchar_t  commandRisk[24];
} AiReplyInfo;

/* Clipboard Vault slot */
#define CLIP_VAULT_SLOTS 10

/* Auto-Sync folder status */
typedef struct FolderSyncState {
    bool     enabled;
    wchar_t  localDir[MAX_PATH];
    DWORD    filesUploaded;
    DWORD    filesDownloaded;
    wchar_t  lastAction[192];
} FolderSyncState;

/* HTTP response buffer */
typedef struct HttpResponse {
    int      statusCode;
    char    *body;
    size_t   bodyLen;
    char     contentType[96];
} HttpResponse;

/* Global application state */
typedef struct StudioApp {
    HINSTANCE      hInst;
    HWND           hwndMain;
    HWND           hwndTabs[TAB_COUNT];
    HWND           hwndOsd;
    HWND           hwndSpotlight;
    int            activeTab;
    int            themeId;
    HFONT          fontTitle;
    HFONT          fontSubtitle;
    HFONT          fontBody;
    HFONT          fontBodyBold;
    HFONT          fontSmall;
    HFONT          fontMono;
    HBRUSH         brWindow;
    HBRUSH         brSidebar;
    HBRUSH         brCard;
    HBRUSH         brInput;
    HICON          hIconBig;
    HICON          hIconSmall;
    HBITMAP        hLogoDib;
    bool           minimizedStart;
    bool           autoFitStart;
    bool           osdVisible;
    bool           trayAdded;
    bool           clipboardSyncEnabled;
    int64_t        lastClipSeq;
    uint64_t       lastGuestClipHash;
    DWORD          clipSyncCount;
    wchar_t        toastText[256];
    DWORD          toastUntilTick;
    HostInfo       host;
    GuestInfo      guest;
    HwBridgeState  hw;
    BenchmarkResult bench;
    FolderSyncState sync;
    int            cpuHistory[60];
    int            ramHistory[60];
    int            tempHistory[60];
    int            histPos;
    wchar_t        clipVault[CLIP_VAULT_SLOTS][512];
    int            clipVaultCount;
    CRITICAL_SECTION lock;
    volatile LONG  shuttingDown;
} StudioApp;

extern StudioApp g_app;

/* ---------------- theme_ui.c ---------------- */
const StudioTheme *Theme_Get(int themeId);
void Theme_InitResources(void);
void Theme_FreeResources(void);
void Theme_Set(int themeId);
void Theme_ApplyDwmBackdrop(HWND hwnd);
void Theme_DrawLogo(HDC hdc, int x, int y, int size);
void Theme_FillRoundRect(HDC hdc, const RECT *rc, int radius, COLORREF fill, COLORREF border);
void Theme_DrawCard(HDC hdc, const RECT *rc, const wchar_t *title);
void Theme_DrawSparkline(HDC hdc, const RECT *rc, const int *vals, int count, int head, int maxVal, COLORREF lineColor);
void Theme_DrawProgressBar(HDC hdc, const RECT *rc, int pct, COLORREF fillColor);
void Theme_DrawStatusPill(HDC hdc, int x, int y, const wchar_t *text, COLORREF bg, COLORREF fg);
HBRUSH Theme_HandleCtlColor(HWND hwndCtl, HDC hdc, UINT msg);

/* ---------------- relay_http.c ---------------- */
bool Relay_InitWinsock(void);
void Relay_CleanupWinsock(void);
void Http_Free(HttpResponse *resp);
bool Relay_Request(const char *method, const char *path, const void *reqBody, size_t reqLen,
                   const char *contentType, HttpResponse *outResp, int timeoutMs);
bool Relay_DownloadToFile(const char *path, const wchar_t *destPath,
                          void (*progressCb)(int64_t got, int64_t total, void *ctx), void *ctx,
                          int64_t *outBytes);
bool Relay_DownloadPackageVerified(const char *pkgId, const wchar_t *destPath,
                                   void (*progressCb)(int64_t got, int64_t total, void *ctx), void *ctx,
                                   int64_t *outBytes, bool *outShaOk, char *outShaHex, size_t outShaCap);
bool Relay_UploadFile(const char *path, const wchar_t *srcPath, const char *contentType,
                      HttpResponse *outResp);
bool Relay_FetchHostInfo(HostInfo *outInfo);
bool Relay_FetchCatalog(CatalogItem *items, int maxItems, int *outCount);
bool Relay_FetchHostShareList(const char *subPath, HostShareItem *items, int maxItems, int *outCount);
bool Relay_UploadScreenshotBmp(const wchar_t *bmpPath, char *outSavedName, size_t outSavedCap);
bool Relay_OpenUrlOnAndroid(const char *url);
bool Relay_FetchSnapshots(VmSnapshotEntry *items, int maxItems, int *outCount);
bool Relay_CreateSnapshot(const char *label, wchar_t *outMsg, size_t outMsgCap);
bool Relay_DeleteSnapshot(const char *label, wchar_t *outMsg, size_t outMsgCap);
bool Relay_GetClipboard(char *outUtf8, size_t outCap, int64_t *outSeq);
bool Relay_SetClipboard(const char *utf8Text, int64_t *outSeq);
bool Relay_PhoneCallState(PhoneCallState *outState, int *outHttpCode);
bool Relay_PhoneCallAction(const char *action, const char *number, bool speaker, wchar_t *outMsg, size_t outMsgCap);
bool Relay_PhoneGetNotifications(PhoneNotifItem *items, int maxItems, int *outCount, int *outHttpCode);
bool Relay_PhoneSmsIntent(const char *address, const char *body, wchar_t *outMsg, size_t outMsgCap);
bool Relay_PhoneGetOtp(PhoneOtpInfo *outOtp, int *outHttpCode);
bool Relay_PhoneConsumeOtp(wchar_t *outCode, size_t outCodeCap);
bool Relay_PhoneMedia(const char *command, wchar_t *outMsg, size_t outMsgCap);
bool Relay_PhoneNotify(const char *title, const char *message);
bool Relay_PhonePrintFile(const wchar_t *srcPath, wchar_t *outMsg, size_t outMsgCap);
bool Relay_PhoneGallerySave(const wchar_t *srcPath, const char *mime, wchar_t *outMsg, size_t outMsgCap);
bool Relay_PhoneListApps(const char *query, PhoneAppItem *items, int maxItems, int *outCount, int *outHttpCode);
bool Relay_PhoneLaunchApp(const char *packageName, wchar_t *outMsg, size_t outMsgCap, int *outHttpCode);
bool Relay_AiStatus(AiStatusInfo *outStatus);
bool Relay_AiChat(const char *persona, const char *prompt, const char *contextUtf8, AiReplyInfo *outReply);
bool Relay_AiVision(const char *prompt, const char *imageBase64, const char *mimeType, AiReplyInfo *outReply);
bool Relay_AiClipboard(const char *action, const char *textUtf8, const char *targetLang, AiReplyInfo *outReply);
bool Relay_AiDiagnose(const char *kind, const char *payloadUtf8, AiReplyInfo *outReply);
bool Relay_AiReplySuggest(const char *sender, const char *message, const char *appName, wchar_t outReplies[3][192], int *outCount);
bool Relay_AiSpeak(const char *textUtf8);
void Json_EscapeAppend(const char *src, char *dst, size_t dstCap);
bool Json_ExtractString(const char *json, const char *key, char *out, size_t outCap);
bool Json_ExtractInt64(const char *json, const char *key, int64_t *outVal);
bool Json_ExtractBool(const char *json, const char *key, bool *outVal);
void Utf8ToWide(const char *src, wchar_t *dst, size_t dstCap);
void WideToUtf8(const wchar_t *src, char *dst, size_t dstCap);
void UrlEncodeComponent(const char *src, char *dst, size_t dstCap);

/* ---------------- pci_scanner.c ---------------- */
int  Pci_ScanAll(PciDeviceEntry *outList, int maxItems, int *outProblemCount);
int  Pci_ScanAllHardware(PciDeviceEntry *outList, int maxItems, int *outProblemCount);
bool Pci_HasUhciController(void);
bool Pci_ResolveCatalogPkgId(const wchar_t *hwid, const GuestInfo *gi, char *outPkgId, size_t outCap);
bool Pci_InstallInfForDevice(const PciDeviceEntry *dev, const wchar_t *isoRoot, wchar_t *logOut, size_t logCap);
int  Pci_AutoHealAllYellowBangs(const wchar_t *isoRoot, wchar_t *logOut, size_t logCap);
bool Pci_AutoFixDeviceFromRelay(const PciDeviceEntry *dev, wchar_t *logOut, size_t logCap);
bool Pci_AutoFixDeviceWithProgress(const PciDeviceEntry *dev,
                                   void (*progressCb)(int64_t got, int64_t total, void *ctx), void *ctx,
                                   wchar_t *logOut, size_t logCap);
int  Pci_FixAllMissingWithSnapshot(wchar_t *logOut, size_t logCap);
int  Pci_OneClickDetectAndInstallAll(bool createSnapshot, bool installRuntimes,
                                     void (*progressCb)(int64_t got, int64_t total, void *ctx), void *ctx,
                                     void (*statusCb)(const wchar_t *msg, void *ctx),
                                     wchar_t *logOut, size_t logCap);
bool Pci_PrepVirtioBootAndZeroUhci(wchar_t *logOut, size_t logCap);
bool Pci_ExportHardwareReport(wchar_t *outPath, size_t outCap, wchar_t *logOut, size_t logCap);

/* ---------------- drv_engine.c ---------------- */
void Drv_DetectGuestInfo(GuestInfo *info);
void Drv_SampleCpuRam(GuestInfo *info);
bool Drv_FindSnapDriversIso(wchar_t *outDrive, size_t cap);
bool Drv_FindAeroToolsIso(wchar_t *outDrive, size_t cap);
bool Drv_InstallOemBranding(wchar_t *logOut, size_t logCap);
bool Drv_CreateDesktopShortcut(const wchar_t *name, const wchar_t *targetExe, const wchar_t *args, const wchar_t *desc);
bool Drv_InstallShortcutsAndSendTo(wchar_t *logOut, size_t logCap);
bool Drv_RunIsoScript(const wchar_t *driveRoot, const wchar_t *relScript, bool elevate, wchar_t *logOut, size_t logCap);
bool Drv_RunPnputilOnDir(const wchar_t *dirPath, wchar_t *logOut, size_t logCap);
bool Drv_InstallAllInfsInTree(const wchar_t *rootDir, int *outInstalled, int *outFailed, wchar_t *logOut, size_t logCap);
bool Drv_ExtractArchiveToDir(const wchar_t *archivePath, const wchar_t *destDir, wchar_t *logOut, size_t logCap);
bool Drv_StagePackageDrivers(const char *pkgId, const wchar_t *archivePath, const wchar_t *osSubHint, wchar_t *outDir, size_t outDirCap, wchar_t *logOut, size_t logCap);
bool Drv_InstallRecommendedRuntimes(void (*progressCb)(int64_t got, int64_t total, void *ctx), void *ctx,
                                    void (*statusCb)(const wchar_t *msg, void *ctx),
                                    wchar_t *logOut, size_t logCap);
bool Drv_OpenDeviceManager(void);
bool Drv_EnsureServiceBootStart(const wchar_t *svcName, wchar_t *logOut, size_t logCap);
bool Drv_CaptureScreenToBmp(const wchar_t *bmpPath);
bool Drv_ApplyCustomResolution(int width, int height, int hz, wchar_t *logOut, size_t logCap);
bool Drv_AutoFitToAndroidViewport(wchar_t *logOut, size_t logCap);
bool Drv_ToggleAeroDwm(bool *outNowActive, wchar_t *logOut, size_t logCap);

/* ---------------- benchmark_d3d9.c ---------------- */
void Bench_StartAsync(HWND notifyHwnd, int durationSec);
void Bench_GetResult(BenchmarkResult *outRes);
void Bench_OpenUfoTestWindow(HWND parent);

/* ---------------- wallpaper_gen.c ---------------- */
bool Wallpaper_GenerateAndApply(int styleIdx, int width, int height, wchar_t *outPath, size_t outPathCap);

/* ---------------- foldersync.c ---------------- */
void FolderSync_Init(void);
void FolderSync_Start(const wchar_t *localDir);
void FolderSync_Stop(void);
void FolderSync_TriggerNow(void);
void FolderSync_GetState(FolderSyncState *outState);

/* ---------------- hud_osd_tray.c ---------------- */
void Hud_ShowSplash(HINSTANCE hInst);
void Hud_InitTray(HWND hwndMain);
void Hud_RemoveTray(HWND hwndMain);
void Hud_ShowTrayMenu(HWND hwndMain);
void Hud_ToggleOsd(bool visible);
void Hud_RefreshOsd(void);
void Hud_ToggleSpotlight(void);
void Hud_ShowToast(const wchar_t *msg);

/* ---------------- main.c helpers ---------------- */
void Studio_SwitchTab(int tabIdx);
void Studio_CaptureAndSendScreenshot(void);
void Studio_UploadFileCliOrDrop(const wchar_t *filePath);
bool Studio_GetGuestClipboardUtf8(char *outUtf8, size_t outCap);
bool Studio_SetGuestClipboardUtf8(const char *utf8Text);
bool Studio_PushClipboardToAndroid(bool showToast);
bool Studio_PullClipboardFromAndroid(bool showToast);
void Studio_AskAiWithPrompt(const wchar_t *promptText, const wchar_t *contextText);
void Studio_ShowClipboardVault(void);
void Studio_PushClipboardVault(const wchar_t *text);

/* ---------------- 9 Tab modules ---------------- */
HWND TabDashboard_Create(HWND parent);
void TabDashboard_OnShow(HWND hwnd);
void TabDashboard_Refresh(HWND hwnd);

HWND TabDrivers_Create(HWND parent);
void TabDrivers_OnShow(HWND hwnd);

HWND TabStore_Create(HWND parent);
void TabStore_OnShow(HWND hwnd);

HWND TabDisplay_Create(HWND parent);
void TabDisplay_OnShow(HWND hwnd);
void TabDisplay_Refresh(HWND hwnd);

HWND TabTuner_Create(HWND parent);
void TabTuner_OnShow(HWND hwnd);

HWND TabHostShare_Create(HWND parent);
void TabHostShare_OnShow(HWND hwnd);
void TabHostShare_Refresh(HWND hwnd);

HWND TabHwBridge_Create(HWND parent);
void TabHwBridge_OnShow(HWND hwnd);
void TabHwBridge_StartThread(void);
void TabHwBridge_StopThread(void);
void TabHwBridge_Refresh(HWND hwnd);

HWND TabSnapshots_Create(HWND parent);
void TabSnapshots_OnShow(HWND hwnd);
void TabSnapshots_Refresh(HWND hwnd);

HWND TabAbout_Create(HWND parent);
void TabAbout_OnShow(HWND hwnd);

HWND TabPhoneLink_Create(HWND parent);
void TabPhoneLink_OnShow(HWND hwnd);
void TabPhoneLink_Refresh(HWND hwnd);

HWND TabAi_Create(HWND parent);
void TabAi_OnShow(HWND hwnd);
void TabAi_SetPromptAndRun(HWND hwnd, const wchar_t *prompt, const wchar_t *context, bool autoRun);

HWND TabDiag_Create(HWND parent);
void TabDiag_OnShow(HWND hwnd);

#endif /* SNAPVM_STUDIO_COMMON_H */
