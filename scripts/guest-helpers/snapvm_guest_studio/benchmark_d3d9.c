#include "studio_common.h"
#if defined(__i386__) || defined(__x86_64__)
#include <cpuid.h>
#endif

static bool DetectAvxSupport(void) {
#if defined(__i386__) || defined(__x86_64__)
    unsigned int eax = 0, ebx = 0, ecx = 0, edx = 0;
    if (__get_cpuid(1, &eax, &ebx, &ecx, &edx)) {
        bool hasOsxsave = (ecx & (1u << 27)) != 0;
        bool hasAvxBit  = (ecx & (1u << 28)) != 0;
        return hasOsxsave && hasAvxBit;
    }
#endif
    return false;
}

static int MeasureTcgCpuScore(void) {
    LARGE_INTEGER freq, t0, t1;
    QueryPerformanceFrequency(&freq);
    QueryPerformanceCounter(&t0);

    volatile unsigned long acc = 0x13579BDFul;
    volatile double f = 1.00013;
    unsigned long iters = 0;
    for (;;) {
        for (int k = 0; k < 2048; k++) {
            acc = (acc * 1103515245ul + 12345ul) ^ (acc >> 13);
            f = f * 1.000003 + 0.000007;
            if (f > 1000.0) f *= 0.001;
        }
        iters++;
        QueryPerformanceCounter(&t1);
        double ms = ((double)(t1.QuadPart - t0.QuadPart) * 1000.0) / (double)freq.QuadPart;
        if (ms >= 250.0) break;
    }
    (void)acc;
    (void)f;
    return (int)(iters * 4UL);
}

static int Measure2dBlitScore(void) {
    HDC hScr = GetDC(NULL);
    if (!hScr) return 0;
    HDC hMem = CreateCompatibleDC(hScr);
    HDC hSrc = CreateCompatibleDC(hScr);
    HBITMAP bmDst = CreateCompatibleBitmap(hScr, 512, 512);
    HBITMAP bmSrc = CreateCompatibleBitmap(hScr, 256, 256);
    HBITMAP oldDst = (HBITMAP)SelectObject(hMem, bmDst);
    HBITMAP oldSrc = (HBITMAP)SelectObject(hSrc, bmSrc);
    RECT r = { 0, 0, 256, 256 };
    HBRUSH br = CreateSolidBrush(RGB(45, 130, 220));
    FillRect(hSrc, &r, br);
    DeleteObject(br);

    BLENDFUNCTION bf;
    bf.BlendOp = AC_SRC_OVER;
    bf.BlendFlags = 0;
    bf.SourceConstantAlpha = 180;
    bf.AlphaFormat = 0;

    LARGE_INTEGER freq, t0, t1;
    QueryPerformanceFrequency(&freq);
    QueryPerformanceCounter(&t0);
    int ops = 0;
    for (;;) {
        AlphaBlend(hMem, (ops * 7) % 256, (ops * 5) % 256, 256, 256, hSrc, 0, 0, 256, 256, bf);
        BitBlt(hMem, 0, 0, 256, 256, hSrc, 0, 0, SRCCOPY);
        ops += 2;
        if ((ops & 31) == 0) {
            QueryPerformanceCounter(&t1);
            double ms = ((double)(t1.QuadPart - t0.QuadPart) * 1000.0) / (double)freq.QuadPart;
            if (ms >= 220.0) break;
        }
    }
    SelectObject(hSrc, oldSrc);
    SelectObject(hMem, oldDst);
    DeleteObject(bmSrc);
    DeleteObject(bmDst);
    DeleteDC(hSrc);
    DeleteDC(hMem);
    ReleaseDC(NULL, hScr);
    return ops * 2;
}

static int MeasureStorageNoBufferingScore(void) {
    wchar_t tempDir[MAX_PATH] = {0}, ioPath[MAX_PATH] = {0};
    GetTempPathW(MAX_PATH, tempDir);
    _snwprintf(ioPath, MAX_PATH - 1, L"%ssnapmark_io.tmp", tempDir);

    HANDLE hf = CreateFileW(ioPath, GENERIC_READ | GENERIC_WRITE, 0, NULL, CREATE_ALWAYS,
                            FILE_FLAG_NO_BUFFERING | FILE_FLAG_WRITE_THROUGH, NULL);
    if (hf == INVALID_HANDLE_VALUE) {
        hf = CreateFileW(ioPath, GENERIC_READ | GENERIC_WRITE, 0, NULL, CREATE_ALWAYS,
                         FILE_ATTRIBUTE_NORMAL, NULL);
    }
    if (hf == INVALID_HANDLE_VALUE) return 0;

    /* 4 KiB-aligned 64 KiB buffer for FILE_FLAG_NO_BUFFERING */
    void *raw = malloc(65536 + 4096);
    if (!raw) {
        CloseHandle(hf);
        DeleteFileW(ioPath);
        return 0;
    }
    uintptr_t alignedAddr = ((uintptr_t)raw + 4095u) & ~(uintptr_t)4095u;
    BYTE *buf = (BYTE *)alignedAddr;
    memset(buf, 0x5A, 65536);

    LARGE_INTEGER freq, t0, t1;
    QueryPerformanceFrequency(&freq);
    QueryPerformanceCounter(&t0);
    DWORD totalKb = 0;
    for (int i = 0; i < 64; i++) {
        DWORD wr = 0;
        if (!WriteFile(hf, buf, 65536, &wr, NULL) || wr == 0) break;
        totalKb += wr / 1024;
    }
    SetFilePointer(hf, 0, NULL, FILE_BEGIN);
    for (int i = 0; i < 64; i++) {
        DWORD rd = 0;
        if (!ReadFile(hf, buf, 65536, &rd, NULL) || rd == 0) break;
        totalKb += rd / 1024;
    }
    QueryPerformanceCounter(&t1);
    free(raw);
    CloseHandle(hf);
    DeleteFileW(ioPath); /* Always deleted */

    double ms = ((double)(t1.QuadPart - t0.QuadPart) * 1000.0) / (double)freq.QuadPart;
    if (ms < 1.0) ms = 1.0;
    double mbPerSec = ((double)totalKb / 1024.0) / (ms / 1000.0);
    return (int)(mbPerSec * 10.0);
}

static int MeasureRamAndBridgeScore(double *outPingMs) {
    if (outPingMs) *outPingMs = 0.0;
    size_t sz = 4 * 1024 * 1024;
    BYTE *a = (BYTE *)malloc(sz);
    BYTE *b = (BYTE *)malloc(sz);
    double gbPerSec = 0.0;
    if (a && b) {
        memset(a, 0x3C, sz);
        LARGE_INTEGER freq, t0, t1;
        QueryPerformanceFrequency(&freq);
        QueryPerformanceCounter(&t0);
        for (int i = 0; i < 16; i++) {
            memcpy(b, a, sz);
            b[i] = (BYTE)i;
        }
        QueryPerformanceCounter(&t1);
        double sec = (double)(t1.QuadPart - t0.QuadPart) / (double)freq.QuadPart;
        if (sec > 0.0001) gbPerSec = ((double)sz * 16.0 / (1024.0 * 1024.0 * 1024.0)) / sec;
    }
    free(a);
    free(b);

    LARGE_INTEGER freq, p0, p1;
    QueryPerformanceFrequency(&freq);
    QueryPerformanceCounter(&p0);
    HostInfo hi;
    memset(&hi, 0, sizeof(hi));
    bool ok = Relay_FetchHostInfo(&hi);
    QueryPerformanceCounter(&p1);
    if (outPingMs && ok) {
        *outPingMs = ((double)(p1.QuadPart - p0.QuadPart) * 1000.0) / (double)freq.QuadPart;
    }
    return (int)(gbPerSec * 100.0);
}

static void GetSnapMarkIniPath(wchar_t *outPath, size_t cap) {
    wchar_t base[MAX_PATH] = {0};
    if (GetEnvironmentVariableW(L"LOCALAPPDATA", base, MAX_PATH) == 0) {
        GetTempPathW(MAX_PATH, base);
    }
    wchar_t dir[MAX_PATH];
    _snwprintf(dir, MAX_PATH - 1, L"%s\\SnapVM", base);
    CreateDirectoryW(dir, NULL);
    _snwprintf(outPath, cap - 1, L"%s\\snapmark_last.ini", dir);
    outPath[cap - 1] = 0;
}

static double LoadPrevSnapScore(void) {
    wchar_t ini[MAX_PATH];
    GetSnapMarkIniPath(ini, MAX_PATH);
    wchar_t buf[32] = {0};
    GetPrivateProfileStringW(L"SnapMarkPro", L"CompositeScore", L"0.0", buf, 31, ini);
    return _wtof(buf);
}

static void SaveSnapScore(const BenchmarkResult *r) {
    wchar_t ini[MAX_PATH];
    GetSnapMarkIniPath(ini, MAX_PATH);
    wchar_t val[64];
    _snwprintf(val, 63, L"%.2f", r->snapScoreComposite);
    WritePrivateProfileStringW(L"SnapMarkPro", L"CompositeScore", val, ini);
    _snwprintf(val, 63, L"%.1f", r->avgFps);
    WritePrivateProfileStringW(L"SnapMarkPro", L"AvgFps3D", val, ini);
    _snwprintf(val, 63, L"%.1f", r->low1PctFps);
    WritePrivateProfileStringW(L"SnapMarkPro", L"Low1PctFps", val, ini);
    _snwprintf(val, 63, L"%d", r->score2d);
    WritePrivateProfileStringW(L"SnapMarkPro", L"Score2D", val, ini);
    _snwprintf(val, 63, L"%d", r->scoreCpu);
    WritePrivateProfileStringW(L"SnapMarkPro", L"ScoreCPU", val, ini);
    _snwprintf(val, 63, L"%d", r->scoreStorage);
    WritePrivateProfileStringW(L"SnapMarkPro", L"ScoreStorage", val, ini);
    _snwprintf(val, 63, L"%d", r->scoreRamBridge);
    WritePrivateProfileStringW(L"SnapMarkPro", L"ScoreRam", val, ini);
}

static int CmpDoubleAsc(const void *a, const void *b) {
    double da = *(const double *)a;
    double db = *(const double *)b;
    return (da < db) ? -1 : ((da > db) ? 1 : 0);
}

/* Minimal COM vtable declarations for d3d9.dll dynamic loading (zero external SDK required) */
typedef struct D3D9_PRESENT_PARAMETERS {
    UINT BackBufferWidth;
    UINT BackBufferHeight;
    UINT BackBufferFormat;
    UINT BackBufferCount;
    UINT MultiSampleType;
    DWORD MultiSampleQuality;
    UINT SwapEffect;
    HWND hDeviceWindow;
    BOOL Windowed;
    BOOL EnableAutoDepthStencil;
    UINT AutoDepthStencilFormat;
    DWORD Flags;
    UINT FullScreen_RefreshRateInHz;
    UINT PresentationInterval;
} D3D9_PRESENT_PARAMETERS;

typedef struct D3D9_ADAPTER_IDENTIFIER {
    char Driver[512];
    char Description[512];
    char DeviceName[32];
    LARGE_INTEGER DriverVersion;
    DWORD VendorId;
    DWORD DeviceId;
    DWORD SubSysId;
    DWORD Revision;
    GUID DeviceIdentifier;
    DWORD WHQLLevel;
} D3D9_ADAPTER_IDENTIFIER;

typedef struct MiniIDirect3DDevice9 MiniIDirect3DDevice9;
typedef struct MiniIDirect3DDevice9Vtbl {
    HRESULT (STDMETHODCALLTYPE *QueryInterface)(MiniIDirect3DDevice9 *, REFIID, void **);
    ULONG   (STDMETHODCALLTYPE *AddRef)(MiniIDirect3DDevice9 *);
    ULONG   (STDMETHODCALLTYPE *Release)(MiniIDirect3DDevice9 *);
    void *pad[14];
    HRESULT (STDMETHODCALLTYPE *Present)(MiniIDirect3DDevice9 *, const RECT *, const RECT *, HWND, const RGNDATA *);
    void *pad2[23];
    HRESULT (STDMETHODCALLTYPE *BeginScene)(MiniIDirect3DDevice9 *);
    HRESULT (STDMETHODCALLTYPE *EndScene)(MiniIDirect3DDevice9 *);
    HRESULT (STDMETHODCALLTYPE *Clear)(MiniIDirect3DDevice9 *, DWORD, const void *, DWORD, DWORD, float, DWORD);
} MiniIDirect3DDevice9Vtbl;
struct MiniIDirect3DDevice9 { MiniIDirect3DDevice9Vtbl *lpVtbl; };

typedef struct MiniIDirect3D9 MiniIDirect3D9;
typedef struct MiniIDirect3D9Vtbl {
    HRESULT (STDMETHODCALLTYPE *QueryInterface)(MiniIDirect3D9 *, REFIID, void **);
    ULONG   (STDMETHODCALLTYPE *AddRef)(MiniIDirect3D9 *);
    ULONG   (STDMETHODCALLTYPE *Release)(MiniIDirect3D9 *);
    HRESULT (STDMETHODCALLTYPE *RegisterSoftwareDevice)(MiniIDirect3D9 *, void *);
    UINT    (STDMETHODCALLTYPE *GetAdapterCount)(MiniIDirect3D9 *);
    HRESULT (STDMETHODCALLTYPE *GetAdapterIdentifier)(MiniIDirect3D9 *, UINT, DWORD, D3D9_ADAPTER_IDENTIFIER *);
    void *pad[10];
    HRESULT (STDMETHODCALLTYPE *CreateDevice)(MiniIDirect3D9 *, UINT, UINT, HWND, DWORD, D3D9_PRESENT_PARAMETERS *, MiniIDirect3DDevice9 **);
} MiniIDirect3D9Vtbl;
struct MiniIDirect3D9 { MiniIDirect3D9Vtbl *lpVtbl; };

typedef struct BenchJob {
    HWND notifyHwnd;
    int  durationSec;
} BenchJob;

static LRESULT CALLBACK BenchWndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (msg == WM_ERASEBKGND) return 1;
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

static DWORD WINAPI BenchmarkWorker(LPVOID lpParam) {
    BenchJob *job = (BenchJob *)lpParam;
    int durSec = (job && job->durationSec >= 2 && job->durationSec <= 15) ? job->durationSec : 4;
    HWND notify = job ? job->notifyHwnd : g_app.hwndMain;
    free(job);

    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = BenchWndProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMBenchWnd";
    RegisterClassExW(&wc);

    int bw = 640, bh = 360;
    int sx = (GetSystemMetrics(SM_CXSCREEN) - bw) / 2;
    int sy = (GetSystemMetrics(SM_CYSCREEN) - bh) / 2;
    HWND hwnd = CreateWindowExW(WS_EX_TOPMOST | WS_EX_TOOLWINDOW, L"SnapVMBenchWnd",
        L"SnapVM GPU Benchmark - Rural ERides", WS_POPUP | WS_VISIBLE | WS_BORDER,
        sx, sy, bw, bh, NULL, NULL, g_app.hInst, NULL);

    BenchmarkResult res;
    memset(&res, 0, sizeof(res));
    res.running = true;

    LARGE_INTEGER freq, tStart, tNow, tSecStart;
    QueryPerformanceFrequency(&freq);
    QueryPerformanceCounter(&tStart);
    tSecStart = tStart;

    /* Try D3D9 hardware acceleration first via dynamic LoadLibraryW */
    HMODULE hD3d9 = LoadLibraryW(L"d3d9.dll");
    MiniIDirect3D9 *d3d = NULL;
    MiniIDirect3DDevice9 *dev = NULL;

    if (hD3d9 && hwnd) {
        typedef MiniIDirect3D9 *(WINAPI *PFN_Direct3DCreate9)(UINT);
        FARPROC fp = GetProcAddress(hD3d9, "Direct3DCreate9");
        if (fp) {
            PFN_Direct3DCreate9 fnCreate = NULL;
            memcpy(&fnCreate, &fp, sizeof(fnCreate));
            d3d = fnCreate(32); /* D3D_SDK_VERSION = 32 */
            if (d3d) {
                D3D9_ADAPTER_IDENTIFIER ident;
                memset(&ident, 0, sizeof(ident));
                if (SUCCEEDED(d3d->lpVtbl->GetAdapterIdentifier(d3d, 0, 0, &ident))) {
                    Utf8ToWide(ident.Description, res.rendererName, 128);
                }
                D3D9_PRESENT_PARAMETERS pp;
                memset(&pp, 0, sizeof(pp));
                pp.BackBufferWidth = (UINT)bw;
                pp.BackBufferHeight = (UINT)bh;
                pp.BackBufferFormat = 22; /* D3DFMT_X8R8G8B8 */
                pp.BackBufferCount = 1;
                pp.SwapEffect = 1; /* D3DSWAPEFFECT_DISCARD */
                pp.hDeviceWindow = hwnd;
                pp.Windowed = TRUE;
                pp.PresentationInterval = 0x80000000u; /* D3DPRESENT_INTERVAL_IMMEDIATE */

                /* Try HAL + Hardware VP, then HAL + Software VP */
                HRESULT hr = d3d->lpVtbl->CreateDevice(d3d, 0, 1, hwnd, 0x40u, &pp, &dev);
                if (FAILED(hr)) {
                    hr = d3d->lpVtbl->CreateDevice(d3d, 0, 1, hwnd, 0x20u, &pp, &dev);
                }
                if (SUCCEEDED(hr) && dev) {
                    res.usedD3d9 = true;
                }
            }
        }
    }

    if (!res.rendererName[0]) {
        wcsncpy(res.rendererName, res.usedD3d9 ? L"Direct3D 9 HAL (VMVGA)" : L"GDI 32-bit Software Blit", 127);
    }

    DWORD frames = 0;
    DWORD secFrames = 0;
    double peakFps = 0.0;
    DWORD targetMs = (DWORD)(durSec * 1000);
    double *frameTimes = (double *)calloc(4096, sizeof(double));
    int ftCount = 0;
    LARGE_INTEGER tFramePrev = tStart;

    HDC hdcWin = hwnd ? GetDC(hwnd) : NULL;
    HDC hdcMem = hdcWin ? CreateCompatibleDC(hdcWin) : NULL;
    HBITMAP hbm = hdcWin ? CreateCompatibleBitmap(hdcWin, bw, bh) : NULL;
    HBITMAP oldBm = (hdcMem && hbm) ? (HBITMAP)SelectObject(hdcMem, hbm) : NULL;

    for (;;) {
        MSG m;
        while (PeekMessageW(&m, NULL, 0, 0, PM_REMOVE)) {
            TranslateMessage(&m);
            DispatchMessageW(&m);
        }

        QueryPerformanceCounter(&tNow);
        double elapsedMs = ((double)(tNow.QuadPart - tStart.QuadPart) * 1000.0) / (double)freq.QuadPart;
        if (elapsedMs >= (double)targetMs) break;

        if (dev) {
            DWORD r = (DWORD)((frames * 7) & 0xFF);
            DWORD g = (DWORD)(((frames * 3) + 80) & 0xFF);
            DWORD b = (DWORD)(((frames * 5) + 140) & 0xFF);
            DWORD col = 0xFF000000u | (r << 16) | (g << 8) | b;
            dev->lpVtbl->Clear(dev, 0, NULL, 1u /* D3DCLEAR_TARGET */, col, 1.0f, 0);
            if (SUCCEEDED(dev->lpVtbl->BeginScene(dev))) {
                dev->lpVtbl->EndScene(dev);
            }
            dev->lpVtbl->Present(dev, NULL, NULL, NULL, NULL);
        } else if (hdcWin && hdcMem) {
            RECT r = { 0, 0, bw, bh };
            HBRUSH br = CreateSolidBrush(RGB(12, 20 + (frames % 40), 34 + (frames % 60)));
            FillRect(hdcMem, &r, br);
            DeleteObject(br);
            Theme_DrawLogo(hdcMem, (int)((frames * 5) % (bw - 64)), (bh - 64) / 2, 64);
            SetBkMode(hdcMem, TRANSPARENT);
            SetTextColor(hdcMem, RGB(230, 245, 255));
            wchar_t hud[96];
            _snwprintf(hud, 95, L"SnapVM GPU Benchmark | Frame %lu | Rural ERides", (unsigned long)frames);
            TextOutW(hdcMem, 16, 16, hud, (int)wcslen(hud));
            BitBlt(hdcWin, 0, 0, bw, bh, hdcMem, 0, 0, SRCCOPY);
        }

        frames++;
        secFrames++;
        if (frameTimes && ftCount < 4096) {
            double fms = ((double)(tNow.QuadPart - tFramePrev.QuadPart) * 1000.0) / (double)freq.QuadPart;
            if (fms > 0.01) frameTimes[ftCount++] = fms;
        }
        tFramePrev = tNow;
        double secMs = ((double)(tNow.QuadPart - tSecStart.QuadPart) * 1000.0) / (double)freq.QuadPart;
        if (secMs >= 500.0) {
            double instFps = (secFrames * 1000.0) / secMs;
            if (instFps > peakFps) peakFps = instFps;
            secFrames = 0;
            tSecStart = tNow;
        }
    }

    QueryPerformanceCounter(&tNow);
    double totalMs = ((double)(tNow.QuadPart - tStart.QuadPart) * 1000.0) / (double)freq.QuadPart;
    if (totalMs < 1.0) totalMs = 1.0;

    if (hdcMem && oldBm) SelectObject(hdcMem, oldBm);
    if (hbm) DeleteObject(hbm);
    if (hdcMem) DeleteDC(hdcMem);
    if (hdcWin && hwnd) ReleaseDC(hwnd, hdcWin);
    if (dev) dev->lpVtbl->Release(dev);
    if (d3d) d3d->lpVtbl->Release(d3d);
    if (hD3d9) FreeLibrary(hD3d9);
    if (hwnd) DestroyWindow(hwnd);

    SYSTEM_INFO si;
    GetSystemInfo(&si);
    res.prevSnapScore = LoadPrevSnapScore();
    res.vcpuCount = si.dwNumberOfProcessors ? si.dwNumberOfProcessors : 1;
    res.hasAvx = DetectAvxSupport();
    res.hasUhci = Pci_HasUhciController();
    res.scoreCpu = MeasureTcgCpuScore();
    res.tcgCpuScore = res.scoreCpu;
    res.score2d = Measure2dBlitScore();
    res.scoreStorage = MeasureStorageNoBufferingScore();
    res.scoreRamBridge = MeasureRamAndBridgeScore(&res.bridgePingMs);

    res.running = false;
    res.completed = true;
    res.framesRendered = frames;
    res.durationMs = (DWORD)totalMs;
    res.avgFps = (frames * 1000.0) / totalMs;
    res.peakFps = (peakFps > res.avgFps) ? peakFps : res.avgFps;
    res.frameTimeMs = (frames > 0) ? (totalMs / (double)frames) : 0.0;
    if (frameTimes && ftCount > 4) {
        qsort(frameTimes, (size_t)ftCount, sizeof(double), CmpDoubleAsc);
        int p99Idx = (ftCount * 99) / 100;
        if (p99Idx >= ftCount) p99Idx = ftCount - 1;
        res.low1PctFps = (frameTimes[p99Idx] > 0.01) ? (1000.0 / frameTimes[p99Idx]) : res.avgFps;
    } else {
        res.low1PctFps = res.avgFps;
    }
    free(frameTimes);
    res.score = (int)(res.avgFps * (res.usedD3d9 ? 18.0 : 8.0));

    /* Composite WEI-style 1.0 - 9.9 SnapScore */
    {
        double s3d = (res.avgFps / 12.0); if (s3d > 9.9) s3d = 9.9;
        double s2d = ((double)res.score2d / 450.0); if (s2d > 9.9) s2d = 9.9;
        double scp = ((double)res.scoreCpu / 320.0); if (scp > 9.9) scp = 9.9;
        double sio = ((double)res.scoreStorage / 350.0); if (sio > 9.9) sio = 9.9;
        double srm = ((double)res.scoreRamBridge / 250.0); if (srm > 9.9) srm = 9.9;
        double comp = (s3d * 0.30) + (s2d * 0.15) + (scp * 0.25) + (sio * 0.15) + (srm * 0.15);
        if (comp < 1.0) comp = 1.0;
        if (comp > 9.9) comp = 9.9;
        res.snapScoreComposite = comp;
    }
    SaveSnapScore(&res);

    EnterCriticalSection(&g_app.lock);
    g_app.bench = res;
    LeaveCriticalSection(&g_app.lock);

    wchar_t toast[256];
    _snwprintf(toast, 255, L"SnapMark Pro: %.1f/9.9 (Prev %.1f) | 3D %.1f FPS | 1%% Low %.1f",
               res.snapScoreComposite, res.prevSnapScore, res.avgFps, res.low1PctFps);
    Hud_ShowToast(toast);
    if (notify && IsWindow(notify)) {
        PostMessageW(notify, WM_STUDIO_BENCH_DONE, 0, 0);
    }
    return 0;
}

void Bench_StartAsync(HWND notifyHwnd, int durationSec) {
    EnterCriticalSection(&g_app.lock);
    if (g_app.bench.running) {
        LeaveCriticalSection(&g_app.lock);
        return;
    }
    g_app.bench.running = true;
    LeaveCriticalSection(&g_app.lock);

    BenchJob *job = (BenchJob *)calloc(1, sizeof(BenchJob));
    if (!job) return;
    job->notifyHwnd = notifyHwnd;
    job->durationSec = durationSec;
    HANDLE h = CreateThread(NULL, 0, BenchmarkWorker, job, 0, NULL);
    if (h) CloseHandle(h);
    else free(job);
}

void Bench_GetResult(BenchmarkResult *outRes) {
    if (!outRes) return;
    EnterCriticalSection(&g_app.lock);
    *outRes = g_app.bench;
    LeaveCriticalSection(&g_app.lock);
}

/* ---------------- UFO 60 / 120 / 240 Hz Motion Test Window ---------------- */

static LARGE_INTEGER g_ufoFreq;
static LARGE_INTEGER g_ufoLastTick;
static double        g_ufoElapsedSec = 0.0;
static double        g_ufoFrameMsHist[120];
static int           g_ufoHistPos = 0;
static int           g_ufoDropped = 0;

static LRESULT CALLBACK UfoWndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE:
            QueryPerformanceFrequency(&g_ufoFreq);
            QueryPerformanceCounter(&g_ufoLastTick);
            g_ufoElapsedSec = 0.0;
            g_ufoHistPos = 0;
            g_ufoDropped = 0;
            memset(g_ufoFrameMsHist, 0, sizeof(g_ufoFrameMsHist));
            SetTimer(hwnd, 991, 4, NULL); /* Drive fast repaints (up to ~240 Hz) */
            return 0;
        case WM_TIMER: {
            LARGE_INTEGER now;
            QueryPerformanceCounter(&now);
            double dtMs = ((double)(now.QuadPart - g_ufoLastTick.QuadPart) * 1000.0) / (double)g_ufoFreq.QuadPart;
            g_ufoLastTick = now;
            if (dtMs > 0.1 && dtMs < 500.0) {
                g_ufoElapsedSec += dtMs / 1000.0;
                g_ufoFrameMsHist[g_ufoHistPos] = dtMs;
                g_ufoHistPos = (g_ufoHistPos + 1) % 120;
                if (dtMs > 20.0) g_ufoDropped++;
            }
            InvalidateRect(hwnd, NULL, FALSE);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_PAINT: {
            PAINTSTRUCT ps;
            HDC hdc = BeginPaint(hwnd, &ps);
            RECT rc;
            GetClientRect(hwnd, &rc);
            int w = rc.right - rc.left;
            int h = rc.bottom - rc.top;
            HDC mem = CreateCompatibleDC(hdc);
            HBITMAP bmp = CreateCompatibleBitmap(hdc, w, h);
            HBITMAP old = (HBITMAP)SelectObject(mem, bmp);

            HBRUSH bg = CreateSolidBrush(RGB(10, 14, 22));
            FillRect(mem, &rc, bg);
            DeleteObject(bg);

            int rates[3] = { 60, 120, 240 };
            COLORREF colors[3] = { RGB(255, 190, 60), RGB(60, 210, 255), RGB(80, 255, 140) };
            SetBkMode(mem, TRANSPARENT);
            for (int lane = 0; lane < 3; lane++) {
                int y = 40 + lane * 86;
                int hz = rates[lane];
                double quantized = (double)((long long)(g_ufoElapsedSec * (double)hz)) / (double)hz;
                int x = 110 + (int)(((long long)(quantized * 420.0)) % (long long)((w - 180 > 120) ? (w - 180) : 120));

                RECT lr = { 16, y, w - 16, y + 66 };
                HBRUSH lbr = CreateSolidBrush(RGB(20, 28, 42));
                FillRect(mem, &lr, lbr);
                DeleteObject(lbr);

                wchar_t lbl[32];
                _snwprintf(lbl, 31, L"%d Hz", hz);
                SetTextColor(mem, colors[lane]);
                TextOutW(mem, 28, y + 24, lbl, (int)wcslen(lbl));

                HBRUSH ufoBr = CreateSolidBrush(colors[lane]);
                SelectObject(mem, ufoBr);
                Ellipse(mem, x, y + 16, x + 56, y + 48);
                DeleteObject(ufoBr);
            }

            /* Frame-time histogram bar strip */
            int baseBottom = h - 18;
            for (int i = 0; i < 120; i++) {
                int idx = (g_ufoHistPos + i) % 120;
                double ms = g_ufoFrameMsHist[idx];
                int bh = (int)(ms * 1.8);
                if (bh > 60) bh = 60;
                int bx = 20 + i * 5;
                if (bx + 4 > w - 16) break;
                COLORREF col = (ms <= 8.5) ? RGB(80, 255, 140) : ((ms <= 17.0) ? RGB(255, 200, 60) : RGB(255, 80, 80));
                RECT brRect = { bx, baseBottom - bh, bx + 4, baseBottom };
                HBRUSH bb = CreateSolidBrush(col);
                FillRect(mem, &brRect, bb);
                DeleteObject(bb);
            }

            wchar_t hdr[160];
            double curMs = g_ufoFrameMsHist[(g_ufoHistPos + 119) % 120];
            double estHz = (curMs > 0.1) ? (1000.0 / curMs) : 0.0;
            _snwprintf(hdr, 159, L"SnapVM UFO 60 / 120 / 240 Hz Motion Test   |   Est: %.1f Hz (%.1f ms)   |   Drops >20ms: %d   |   ESC to close",
                       estHz, curMs, g_ufoDropped);
            SetTextColor(mem, RGB(230, 240, 255));
            TextOutW(mem, 16, 12, hdr, (int)wcslen(hdr));

            BitBlt(hdc, 0, 0, w, h, mem, 0, 0, SRCCOPY);
            SelectObject(mem, old);
            DeleteObject(bmp);
            DeleteDC(mem);
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_KEYDOWN:
            if (wParam == VK_ESCAPE) DestroyWindow(hwnd);
            return 0;
        case WM_DESTROY:
            KillTimer(hwnd, 991);
            return 0;
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

void Bench_OpenUfoTestWindow(HWND parent) {
    static bool registered = false;
    if (!registered) {
        WNDCLASSEXW wc;
        memset(&wc, 0, sizeof(wc));
        wc.cbSize = sizeof(wc);
        wc.lpfnWndProc = UfoWndProc;
        wc.hInstance = g_app.hInst;
        wc.hCursor = LoadCursorW(NULL, IDC_ARROW);
        wc.lpszClassName = L"SnapVMUfoTestWnd";
        RegisterClassExW(&wc);
        registered = true;
    }
    int w = 780, h = 400;
    int x = (GetSystemMetrics(SM_CXSCREEN) - w) / 2;
    int y = (GetSystemMetrics(SM_CYSCREEN) - h) / 2;
    CreateWindowExW(WS_EX_TOPMOST, L"SnapVMUfoTestWnd", L"SnapVM UFO 60/120/240 Hz Test",
                    WS_OVERLAPPEDWINDOW | WS_VISIBLE, x, y, w, h, parent, NULL, g_app.hInst, NULL);
}
