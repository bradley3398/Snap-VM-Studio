#include "studio_common.h"
#include <math.h>

#define WM_DIAG_SCAN_DONE    (WM_APP + 160)
#define WM_DIAG_SHRINK_DONE  (WM_APP + 161)
#define WM_DIAG_SHRINK_PROG  (WM_APP + 162)

#define IDC_DIAG_BTN_SCAN    6301
#define IDC_DIAG_BTN_AI      6302
#define IDC_DIAG_BTN_AUDIO   6303
#define IDC_DIAG_BTN_SHRINK  6304
#define IDC_DIAG_BTN_CANCEL  6305
#define IDC_DIAG_LIST        6306
#define IDC_DIAG_STATUS      6307
#define IDC_DIAG_PROGRESS    6308

static volatile LONG g_diagCancelShrink = 0;
static volatile LONG g_diagShrinkBusy = 0;
static wchar_t g_diagSummary[1024] = L"Click 'Scan Event Logs' to inspect real System/Application errors and BSOD BugChecks.";

static void DiagSafeCopyW(wchar_t *dst, size_t cap, const wchar_t *src) {
    if (!dst || cap == 0) return;
    dst[0] = 0;
    if (!src) return;
    size_t n = wcslen(src);
    if (n >= cap) n = cap - 1;
    memcpy(dst, src, n * sizeof(wchar_t));
    dst[n] = 0;
}

typedef struct DiagLogEntry {
    wchar_t line[320];
} DiagLogEntry;

static DWORD WINAPI DiagScanWorker(LPVOID lpParam) {
    HWND hwnd = (HWND)lpParam;
    DiagLogEntry *entries = (DiagLogEntry *)calloc(64, sizeof(DiagLogEntry));
    int count = 0;
    if (entries) {
        const wchar_t *logs[2] = { L"System", L"Application" };
        for (int li = 0; li < 2 && count < 64; li++) {
            HANDLE hLog = OpenEventLogW(NULL, logs[li]);
            if (!hLog) continue;
            BYTE buf[32768];
            DWORD readBytes = 0, needed = 0;
            int scanned = 0;
            while (scanned < 120 && count < 64 &&
                   ReadEventLogW(hLog, EVENTLOG_SEQUENTIAL_READ | EVENTLOG_BACKWARDS_READ, 0,
                                 buf, sizeof(buf), &readBytes, &needed)) {
                BYTE *p = buf;
                while (p < buf + readBytes && count < 64 && scanned < 120) {
                    EVENTLOGRECORD *rec = (EVENTLOGRECORD *)p;
                    scanned++;
                    if (rec->EventType == EVENTLOG_ERROR_TYPE || rec->EventType == EVENTLOG_WARNING_TYPE) {
                        const wchar_t *src = (const wchar_t *)(p + sizeof(EVENTLOGRECORD));
                        DWORD evId = rec->EventID & 0xFFFFu;
                        const wchar_t *sev = (rec->EventType == EVENTLOG_ERROR_TYPE) ? L"ERR" : L"WARN";
                        _snwprintf(entries[count].line, 319, L"[%s/%s] ID %lu  Source: %s",
                                   logs[li], sev, (unsigned long)evId, src ? src : L"?");
                        entries[count].line[319] = 0;
                        count++;
                    }
                    if (rec->Length == 0) break;
                    p += rec->Length;
                }
            }
            CloseEventLog(hLog);
        }
        if (IsWindow(hwnd)) {
            PostMessageW(hwnd, WM_DIAG_SCAN_DONE, (WPARAM)count, (LPARAM)entries);
        } else {
            free(entries);
        }
    }
    return 0;
}

/* Stereo left/right sine tone sweep through winmm waveOut to verify AAudio/AC97 bridge */
static DWORD WINAPI AudioSweepWorker(LPVOID lpParam) {
    (void)lpParam;
    WAVEFORMATEX wfx;
    memset(&wfx, 0, sizeof(wfx));
    wfx.wFormatTag = WAVE_FORMAT_PCM;
    wfx.nChannels = 2;
    wfx.nSamplesPerSec = 44100;
    wfx.wBitsPerSample = 16;
    wfx.nBlockAlign = 4;
    wfx.nAvgBytesPerSec = 44100 * 4;

    HWAVEOUT hwo = NULL;
    if (waveOutOpen(&hwo, WAVE_MAPPER, &wfx, 0, 0, CALLBACK_NULL) != MMSYSERR_NOERROR) {
        Hud_ShowToast(L"Audio device unavailable (waveOutOpen failed).");
        return 1;
    }
    const int samples = 44100; /* 1.0 sec: 0.5s Left 440Hz, 0.5s Right 660Hz */
    short *pcm = (short *)calloc((size_t)samples * 2, sizeof(short));
    if (pcm) {
        for (int i = 0; i < samples; i++) {
            double t = (double)i / 44100.0;
            if (i < samples / 2) {
                pcm[i * 2]     = (short)(sin(2.0 * 3.14159265 * 440.0 * t) * 14000.0);
                pcm[i * 2 + 1] = 0;
            } else {
                pcm[i * 2]     = 0;
                pcm[i * 2 + 1] = (short)(sin(2.0 * 3.14159265 * 660.0 * t) * 14000.0);
            }
        }
        WAVEHDR hdr;
        memset(&hdr, 0, sizeof(hdr));
        hdr.lpData = (LPSTR)pcm;
        hdr.dwBufferLength = (DWORD)(samples * 2 * sizeof(short));
        if (waveOutPrepareHeader(hwo, &hdr, sizeof(hdr)) == MMSYSERR_NOERROR) {
            waveOutWrite(hwo, &hdr, sizeof(hdr));
            Sleep(1150);
            waveOutUnprepareHeader(hwo, &hdr, sizeof(hdr));
        }
        free(pcm);
    }
    waveOutClose(hwo);
    Hud_ShowToast(L"Stereo sweep complete (Left 440 Hz -> Right 660 Hz).");
    return 0;
}

static DWORD WINAPI ZeroFillShrinkWorker(LPVOID lpParam) {
    HWND hwnd = (HWND)lpParam;
    ULARGE_INTEGER freeAvail, totalBytes, totalFree;
    if (!GetDiskFreeSpaceExW(L"C:\\", &freeAvail, &totalBytes, &totalFree)) {
        PostMessageW(hwnd, WM_DIAG_SHRINK_DONE, 0, 0);
        InterlockedExchange(&g_diagShrinkBusy, 0);
        return 1;
    }
    const ULONGLONG reserve = 256ULL * 1024ULL * 1024ULL;
    const ULONGLONG maxCap  = 512ULL * 1024ULL * 1024ULL; /* Safe bounded pass per click */
    if (freeAvail.QuadPart <= reserve) {
        PostMessageW(hwnd, WM_DIAG_SHRINK_DONE, 2, 0);
        InterlockedExchange(&g_diagShrinkBusy, 0);
        return 0;
    }
    ULONGLONG target = freeAvail.QuadPart - reserve;
    if (target > maxCap) target = maxCap;

    wchar_t tempDir[MAX_PATH] = {0}, zeroPath[MAX_PATH] = {0};
    GetTempPathW(MAX_PATH, tempDir);
    _snwprintf(zeroPath, MAX_PATH - 1, L"%ssnapvm_zerofill.tmp", tempDir);

    HANDLE hf = CreateFileW(zeroPath, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    if (hf == INVALID_HANDLE_VALUE) {
        PostMessageW(hwnd, WM_DIAG_SHRINK_DONE, 0, 0);
        InterlockedExchange(&g_diagShrinkBusy, 0);
        return 1;
    }
    BYTE *zeros = (BYTE *)calloc(1, 1024 * 1024);
    ULONGLONG written = 0;
    bool cancelled = false;
    while (zeros && written < target) {
        if (InterlockedCompareExchange(&g_diagCancelShrink, 0, 0)) {
            cancelled = true;
            break;
        }
        DWORD chunk = (DWORD)((target - written > 1048576ULL) ? 1048576ULL : (target - written));
        DWORD wr = 0;
        if (!WriteFile(hf, zeros, chunk, &wr, NULL) || wr == 0) break;
        written += wr;
        int pct = (int)((written * 100ULL) / target);
        if (IsWindow(hwnd)) PostMessageW(hwnd, WM_DIAG_SHRINK_PROG, (WPARAM)pct, 0);
    }
    free(zeros);
    FlushFileBuffers(hf);
    CloseHandle(hf);
    DeleteFileW(zeroPath); /* Always delete temporary zero-fill file */
    if (IsWindow(hwnd)) {
        PostMessageW(hwnd, WM_DIAG_SHRINK_DONE, cancelled ? 3 : 1, (LPARAM)(written / (1024ULL * 1024ULL)));
    }
    InterlockedExchange(&g_diagShrinkBusy, 0);
    return 0;
}

void TabDiag_OnShow(HWND hwnd) {
    (void)hwnd;
}

static void LayoutDiagTab(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    int innerW = (w - 52 > 300) ? (w - 52) : 300;

    MoveWindow(GetDlgItem(hwnd, IDC_DIAG_BTN_SCAN),   26, 48, 138, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DIAG_BTN_AI),     172, 48, 152, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DIAG_BTN_AUDIO),  332, 48, 150, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DIAG_BTN_SHRINK), 490, 48, 162, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DIAG_BTN_CANCEL), 660, 48, 84, 30, TRUE);

    MoveWindow(GetDlgItem(hwnd, IDC_DIAG_PROGRESS),   26, 86, innerW, 16, TRUE);
    int listH = (h - 170 > 140) ? (h - 170) : 140;
    MoveWindow(GetDlgItem(hwnd, IDC_DIAG_LIST),       26, 110, innerW, listH, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DIAG_STATUS),     26, h - 46, innerW, 28, TRUE);
}

static LRESULT CALLBACK TabDiagProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            CreateWindowW(L"BUTTON", L"Scan Event Logs", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 120, 28, hwnd, (HMENU)IDC_DIAG_BTN_SCAN, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Explain Crash With AI", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 150, 28, hwnd, (HMENU)IDC_DIAG_BTN_AI, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"AAudio Stereo Sweep", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 150, 28, hwnd, (HMENU)IDC_DIAG_BTN_AUDIO, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"QCOW2 Zero-Fill Prep", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 150, 28, hwnd, (HMENU)IDC_DIAG_BTN_SHRINK, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Cancel", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 80, 28, hwnd, (HMENU)IDC_DIAG_BTN_CANCEL, g_app.hInst, NULL);
            HWND hProg = CreateWindowW(PROGRESS_CLASSW, L"", WS_CHILD | WS_VISIBLE | PBS_SMOOTH, 0, 0, 300, 16, hwnd, (HMENU)IDC_DIAG_PROGRESS, g_app.hInst, NULL);
            SendMessageW(hProg, PBM_SETRANGE, 0, MAKELPARAM(0, 100));
            CreateWindowW(L"LISTBOX", L"", WS_CHILD | WS_VISIBLE | WS_BORDER | WS_VSCROLL | LBS_NOTIFY,
                          0, 0, 400, 220, hwnd, (HMENU)IDC_DIAG_LIST, g_app.hInst, NULL);
            CreateWindowW(L"STATIC", g_diagSummary, WS_CHILD | WS_VISIBLE | SS_LEFT, 0, 0, 400, 28, hwnd, (HMENU)IDC_DIAG_STATUS, g_app.hInst, NULL);
            for (HWND ch = GetWindow(hwnd, GW_CHILD); ch; ch = GetWindow(ch, GW_HWNDNEXT)) {
                SendMessageW(ch, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }
            LayoutDiagTab(hwnd);
            return 0;
        }
        case WM_SIZE:
            LayoutDiagTab(hwnd);
            return 0;
        case WM_ERASEBKGND:
            return 1;
        case WM_PAINT: {
            PAINTSTRUCT ps;
            HDC hdc = BeginPaint(hwnd, &ps);
            RECT rc;
            GetClientRect(hwnd, &rc);
            const StudioTheme *th = Theme_Get(g_app.themeId);
            HBRUSH br = CreateSolidBrush(th->bgWindow);
            FillRect(hdc, &rc, br);
            DeleteObject(br);
            RECT card = { 14, 14, rc.right - 14, rc.bottom - 14 };
            Theme_DrawCard(hdc, &card, L"SnapCare Diagnostics, BSOD Decoder & Hardware Lab");
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_CTLCOLORSTATIC:
        case WM_CTLCOLORLISTBOX:
            return (LRESULT)Theme_HandleCtlColor((HWND)lParam, (HDC)wParam, msg);
        case WM_DIAG_SCAN_DONE: {
            int count = (int)wParam;
            DiagLogEntry *entries = (DiagLogEntry *)lParam;
            HWND hList = GetDlgItem(hwnd, IDC_DIAG_LIST);
            SendMessageW(hList, LB_RESETCONTENT, 0, 0);
            if (entries) {
                for (int i = 0; i < count; i++) {
                    SendMessageW(hList, LB_ADDSTRING, 0, (LPARAM)entries[i].line);
                }
                free(entries);
            }
            if (count == 0) {
                SendMessageW(hList, LB_ADDSTRING, 0, (LPARAM)L"No recent System/Application errors or warnings found.");
            }
            _snwprintf(g_diagSummary, 1023, L"Event Log scan complete: %d error/warning entries loaded.", count);
            SetDlgItemTextW(hwnd, IDC_DIAG_STATUS, g_diagSummary);
            return 0;
        }
        case WM_DIAG_SHRINK_PROG:
            SendDlgItemMessageW(hwnd, IDC_DIAG_PROGRESS, PBM_SETPOS, wParam, 0);
            return 0;
        case WM_DIAG_SHRINK_DONE: {
            int code = (int)wParam;
            long mb = (long)lParam;
            SendDlgItemMessageW(hwnd, IDC_DIAG_PROGRESS, PBM_SETPOS, (code == 1) ? 100 : 0, 0);
            if (code == 1) _snwprintf(g_diagSummary, 1023, L"Zero-fill prep finished (%ld MB wiped & temp deleted, 256 MB headroom kept).", mb);
            else if (code == 2) DiagSafeCopyW(g_diagSummary, 1024, L"Disk free space <= 256 MB safety headroom; zero-fill skipped.");
            else if (code == 3) DiagSafeCopyW(g_diagSummary, 1024, L"Zero-fill cancelled; temporary file deleted cleanly.");
            else DiagSafeCopyW(g_diagSummary, 1024, L"Zero-fill failed to open temp file.");
            SetDlgItemTextW(hwnd, IDC_DIAG_STATUS, g_diagSummary);
            Hud_ShowToast(g_diagSummary);
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            if (id == IDC_DIAG_BTN_SCAN) {
                SetDlgItemTextW(hwnd, IDC_DIAG_STATUS, L"Scanning Windows Event Logs...");
                HANDLE h = CreateThread(NULL, 0, DiagScanWorker, hwnd, 0, NULL);
                if (h) CloseHandle(h);
            } else if (id == IDC_DIAG_BTN_AI) {
                wchar_t selTxt[384] = {0};
                int sel = (int)SendDlgItemMessageW(hwnd, IDC_DIAG_LIST, LB_GETCURSEL, 0, 0);
                if (sel >= 0) SendDlgItemMessageW(hwnd, IDC_DIAG_LIST, LB_GETTEXT, (WPARAM)sel, (LPARAM)selTxt);
                Studio_AskAiWithPrompt(
                    L"Explain this Windows Event Log / BSOD error and suggest safe fixes:",
                    selTxt[0] ? selTxt : L"No specific line selected; summarize common QEMU/vmvga VM crash checks.");
            } else if (id == IDC_DIAG_BTN_AUDIO) {
                HANDLE h = CreateThread(NULL, 0, AudioSweepWorker, hwnd, 0, NULL);
                if (h) CloseHandle(h);
            } else if (id == IDC_DIAG_BTN_SHRINK) {
                if (InterlockedCompareExchange(&g_diagShrinkBusy, 1, 0) == 0) {
                    InterlockedExchange(&g_diagCancelShrink, 0);
                    SetDlgItemTextW(hwnd, IDC_DIAG_STATUS, L"Zero-filling free space (bounded 512 MB pass, keeping 256 MB headroom)...");
                    HANDLE h = CreateThread(NULL, 0, ZeroFillShrinkWorker, hwnd, 0, NULL);
                    if (h) CloseHandle(h);
                    else InterlockedExchange(&g_diagShrinkBusy, 0);
                }
            } else if (id == IDC_DIAG_BTN_CANCEL) {
                InterlockedExchange(&g_diagCancelShrink, 1);
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabDiag_Create(HWND parent) {
    static bool registered = false;
    if (!registered) {
        WNDCLASSEXW wc;
        memset(&wc, 0, sizeof(wc));
        wc.cbSize = sizeof(wc);
        wc.lpfnWndProc = TabDiagProc;
        wc.hInstance = g_app.hInst;
        wc.hCursor = LoadCursorW(NULL, IDC_ARROW);
        wc.lpszClassName = L"SnapVMTabDiag";
        RegisterClassExW(&wc);
        registered = true;
    }
    return CreateWindowExW(0, L"SnapVMTabDiag", L"", WS_CHILD | WS_CLIPCHILDREN,
                           0, 0, 800, 600, parent, NULL, g_app.hInst, NULL);
}
