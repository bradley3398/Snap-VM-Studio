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
    res.vcpuCount = si.dwNumberOfProcessors ? si.dwNumberOfProcessors : 1;
    res.hasAvx = DetectAvxSupport();
    res.hasUhci = Pci_HasUhciController();
    res.tcgCpuScore = MeasureTcgCpuScore();

    res.running = false;
    res.completed = true;
    res.framesRendered = frames;
    res.durationMs = (DWORD)totalMs;
    res.avgFps = (frames * 1000.0) / totalMs;
    res.peakFps = (peakFps > res.avgFps) ? peakFps : res.avgFps;
    res.frameTimeMs = (frames > 0) ? (totalMs / (double)frames) : 0.0;
    res.score = (int)(res.avgFps * (res.usedD3d9 ? 18.0 : 8.0));

    EnterCriticalSection(&g_app.lock);
    g_app.bench = res;
    LeaveCriticalSection(&g_app.lock);

    wchar_t toast[192];
    _snwprintf(toast, 191, L"Bench: %.1f FPS (3D %d) | CPU %d | %lu vCPU AVX:%s",
               res.avgFps, res.score, res.tcgCpuScore,
               (unsigned long)res.vcpuCount, res.hasAvx ? L"Yes" : L"No");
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
