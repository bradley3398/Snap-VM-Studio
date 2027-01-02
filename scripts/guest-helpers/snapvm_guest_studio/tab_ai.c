#include "studio_common.h"

#define WM_AI_STATUS_DONE   (WM_APP + 155)
#define WM_AI_REPLY_DONE    (WM_APP + 156)

#define IDC_AI_PERSONA      6201
#define IDC_AI_PROMPT       6202
#define IDC_AI_BTN_SEND     6203
#define IDC_AI_BTN_VISION   6204
#define IDC_AI_BTN_SPEAK    6205
#define IDC_AI_OUTPUT       6206
#define IDC_AI_CMD_EDIT     6207
#define IDC_AI_CMD_RISK     6208
#define IDC_AI_BTN_COPY_CMD 6209
#define IDC_AI_BTN_SNAP_CMD 6210
#define IDC_AI_BTN_RUN_CMD  6211
#define IDC_AI_BTN_CLIP_SUM 6212
#define IDC_AI_BTN_CLIP_FIX 6213
#define IDC_AI_BTN_CLIP_TRN 6214
#define IDC_AI_BTN_CLIP_EXP 6215
#define IDC_AI_STATUS_LBL   6216

static const char *kPersonas[5] = { "general", "driver_doctor", "retro_gamer", "coder", "tutor" };
static const wchar_t *kPersonaLabels[5] = {
    L"General Assistant",
    L"Driver & BSOD Doctor",
    L"Retro Gaming Optimizer",
    L"Developer & Script Helper",
    L"Windows Setup Tutor"
};

static AiStatusInfo g_aiStatus;
static AiReplyInfo  g_lastReply;
static wchar_t      g_aiStatusText[256] = L"SnapAI ready (checks built-in Gemini / Local / Offline advisor).";
static volatile LONG g_aiBusy = 0;

static void AiSafeCopyW(wchar_t *dst, size_t cap, const wchar_t *src) {
    if (!dst || cap == 0) return;
    dst[0] = 0;
    if (!src) return;
    size_t n = wcslen(src);
    if (n >= cap) n = cap - 1;
    memcpy(dst, src, n * sizeof(wchar_t));
    dst[n] = 0;
}

static char *Base64EncodeAlloc(const unsigned char *data, size_t len) {
    static const char tbl[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    size_t outLen = 4 * ((len + 2) / 3);
    char *out = (char *)malloc(outLen + 1);
    if (!out) return NULL;
    size_t i = 0, j = 0;
    while (i < len) {
        unsigned int a = data[i++];
        unsigned int b = (i < len) ? data[i++] : 0;
        unsigned int c = (i < len) ? data[i++] : 0;
        unsigned int triple = (a << 16) | (b << 8) | c;
        out[j++] = tbl[(triple >> 18) & 0x3F];
        out[j++] = tbl[(triple >> 12) & 0x3F];
        out[j++] = (i > len + 1) ? '=' : tbl[(triple >> 6) & 0x3F];
        out[j++] = (i > len) ? '=' : tbl[triple & 0x3F];
    }
    out[j] = 0;
    return out;
}

static char *CaptureScaledBmpBase64(void) {
    int srcW = GetSystemMetrics(SM_CXSCREEN);
    int srcH = GetSystemMetrics(SM_CYSCREEN);
    if (srcW <= 0 || srcH <= 0) return NULL;
    int dstW = 640;
    int dstH = (srcH * dstW) / srcW;
    if (dstH > 480) { dstH = 480; dstW = (srcW * dstH) / srcH; }
    if (dstW < 64) dstW = 64;
    if (dstH < 64) dstH = 64;

    HDC hScr = GetDC(NULL);
    if (!hScr) return NULL;
    HDC hMem = CreateCompatibleDC(hScr);
    BITMAPINFO bi;
    memset(&bi, 0, sizeof(bi));
    bi.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    bi.bmiHeader.biWidth = dstW;
    bi.bmiHeader.biHeight = dstH;
    bi.bmiHeader.biPlanes = 1;
    bi.bmiHeader.biBitCount = 24;
    bi.bmiHeader.biCompression = BI_RGB;
    void *bits = NULL;
    HBITMAP hBmp = CreateDIBSection(hMem, &bi, DIB_RGB_COLORS, &bits, NULL, 0);
    if (!hBmp || !bits) {
        if (hBmp) DeleteObject(hBmp);
        DeleteDC(hMem);
        ReleaseDC(NULL, hScr);
        return NULL;
    }
    HBITMAP old = (HBITMAP)SelectObject(hMem, hBmp);
    SetStretchBltMode(hMem, HALFTONE);
    StretchBlt(hMem, 0, 0, dstW, dstH, hScr, 0, 0, srcW, srcH, SRCCOPY);
    SelectObject(hMem, old);

    DWORD stride = (DWORD)(((dstW * 3) + 3) & ~3);
    DWORD imgSize = stride * (DWORD)dstH;
    DWORD fileSize = (DWORD)sizeof(BITMAPFILEHEADER) + (DWORD)sizeof(BITMAPINFOHEADER) + imgSize;
    unsigned char *raw = (unsigned char *)malloc(fileSize);
    char *b64 = NULL;
    if (raw) {
        BITMAPFILEHEADER fh;
        memset(&fh, 0, sizeof(fh));
        fh.bfType = 0x4D42;
        fh.bfSize = fileSize;
        fh.bfOffBits = sizeof(BITMAPFILEHEADER) + sizeof(BITMAPINFOHEADER);
        memcpy(raw, &fh, sizeof(fh));
        memcpy(raw + sizeof(fh), &bi.bmiHeader, sizeof(BITMAPINFOHEADER));
        memcpy(raw + sizeof(fh) + sizeof(BITMAPINFOHEADER), bits, imgSize);
        b64 = Base64EncodeAlloc(raw, fileSize);
        free(raw);
    }
    DeleteObject(hBmp);
    DeleteDC(hMem);
    ReleaseDC(NULL, hScr);
    return b64;
}

typedef struct AiJob {
    HWND hwnd;
    int  mode; /* 0=chat, 1=vision, 2=clipboard, 3=status, 4=speak */
    char persona[32];
    char action[32];
    char prompt[4096];
    char context[8192];
} AiJob;

static DWORD WINAPI AiWorkerThread(LPVOID lpParam) {
    AiJob *job = (AiJob *)lpParam;
    if (!job) return 1;
    if (job->mode == 3) {
        AiStatusInfo *st = (AiStatusInfo *)calloc(1, sizeof(AiStatusInfo));
        if (st) {
            Relay_AiStatus(st);
            if (IsWindow(job->hwnd)) PostMessageW(job->hwnd, WM_AI_STATUS_DONE, 0, (LPARAM)st);
            else free(st);
        }
    } else if (job->mode == 4) {
        Relay_AiSpeak(job->prompt);
    } else {
        AiReplyInfo *rep = (AiReplyInfo *)calloc(1, sizeof(AiReplyInfo));
        if (rep) {
            if (job->mode == 0) {
                Relay_AiChat(job->persona, job->prompt, job->context, rep);
            } else if (job->mode == 1) {
                char *b64 = CaptureScaledBmpBase64();
                if (b64) {
                    Relay_AiVision(job->prompt[0] ? job->prompt : "Inspect this Windows VM screen for errors or driver issues.", b64, "image/bmp", rep);
                    free(b64);
                } else {
                    AiSafeCopyW(rep->reply, 4096, L"Screen capture failed.");
                }
            } else if (job->mode == 2) {
                char clip[8192] = {0};
                if (!Studio_GetGuestClipboardUtf8(clip, sizeof(clip)) || !clip[0]) {
                    AiSafeCopyW(rep->reply, 4096, L"Guest clipboard is empty. Copy text first, then click an AI Clipboard button.");
                    AiSafeCopyW(rep->provider, 64, L"local");
                    rep->ok = true;
                } else {
                    Relay_AiClipboard(job->action, clip, "English", rep);
                }
            }
            if (IsWindow(job->hwnd)) PostMessageW(job->hwnd, WM_AI_REPLY_DONE, 0, (LPARAM)rep);
            else free(rep);
        }
        InterlockedExchange(&g_aiBusy, 0);
    }
    free(job);
    return 0;
}

static void LaunchAiJob(HWND hwnd, int mode, const char *persona, const char *action, const char *prompt, const char *ctx) {
    if (mode != 3 && mode != 4 && InterlockedCompareExchange(&g_aiBusy, 1, 0) != 0) {
        Hud_ShowToast(L"SnapAI is already thinking...");
        return;
    }
    AiJob *job = (AiJob *)calloc(1, sizeof(AiJob));
    if (!job) {
        if (mode != 3 && mode != 4) InterlockedExchange(&g_aiBusy, 0);
        return;
    }
    job->hwnd = hwnd;
    job->mode = mode;
    snprintf(job->persona, sizeof(job->persona), "%s", persona ? persona : "general");
    snprintf(job->action, sizeof(job->action), "%s", action ? action : "summarize");
    snprintf(job->prompt, sizeof(job->prompt), "%s", prompt ? prompt : "");
    snprintf(job->context, sizeof(job->context), "%s", ctx ? ctx : "");
    HANDLE h = CreateThread(NULL, 0, AiWorkerThread, job, 0, NULL);
    if (h) CloseHandle(h);
    else {
        free(job);
        if (mode != 3 && mode != 4) InterlockedExchange(&g_aiBusy, 0);
    }
}

void TabAi_SetPromptAndRun(HWND hwnd, const wchar_t *prompt, const wchar_t *context, bool autoRun) {
    if (!hwnd || !IsWindow(hwnd)) return;
    if (prompt) SetDlgItemTextW(hwnd, IDC_AI_PROMPT, prompt);
    if (autoRun) {
        char pUtf8[4096] = {0}, cUtf8[8192] = {0};
        if (prompt) WideToUtf8(prompt, pUtf8, sizeof(pUtf8));
        if (context) WideToUtf8(context, cUtf8, sizeof(cUtf8));
        int idx = (int)SendDlgItemMessageW(hwnd, IDC_AI_PERSONA, CB_GETCURSEL, 0, 0);
        if (idx < 0 || idx >= 5) idx = 0;
        SetDlgItemTextW(hwnd, IDC_AI_STATUS_LBL, L"Asking SnapAI...");
        LaunchAiJob(hwnd, 0, kPersonas[idx], "", pUtf8, cUtf8);
    }
}

void TabAi_OnShow(HWND hwnd) {
    LaunchAiJob(hwnd, 3, "", "", "", "");
}

static void LayoutAiTab(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    int innerW = (w - 52 > 300) ? (w - 52) : 300;

    MoveWindow(GetDlgItem(hwnd, IDC_AI_PERSONA),     26, 46, 200, 180, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_VISION),  234, 46, 150, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_SPEAK),   392, 46, 110, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_STATUS_LBL),  512, 50, (w - 538 > 100) ? (w - 538) : 100, 22, TRUE);

    MoveWindow(GetDlgItem(hwnd, IDC_AI_PROMPT),      26, 82, innerW - 110, 56, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_SEND),    26 + innerW - 102, 82, 102, 56, TRUE);

    int cbW = (innerW - 24) / 4;
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_CLIP_SUM), 26, 146, cbW, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_CLIP_FIX), 26 + (cbW + 8), 146, cbW, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_CLIP_TRN), 26 + (cbW + 8) * 2, 146, cbW, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_CLIP_EXP), 26 + (cbW + 8) * 3, 146, cbW, 28, TRUE);

    int outH = (h - 320 > 120) ? (h - 320) : 120;
    MoveWindow(GetDlgItem(hwnd, IDC_AI_OUTPUT),       26, 182, innerW, outH, TRUE);

    int cmdY = 182 + outH + 22;
    MoveWindow(GetDlgItem(hwnd, IDC_AI_CMD_RISK),     26, cmdY - 18, 220, 18, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_CMD_EDIT),     26, cmdY, innerW - 310, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_COPY_CMD), 26 + innerW - 302, cmdY, 72, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_SNAP_CMD), 26 + innerW - 224, cmdY, 118, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_AI_BTN_RUN_CMD),  26 + innerW - 100, cmdY, 100, 28, TRUE);
}

static LRESULT CALLBACK TabAiProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            HWND hCombo = CreateWindowW(L"COMBOBOX", L"", WS_CHILD | WS_VISIBLE | CBS_DROPDOWNLIST,
                                        0, 0, 180, 180, hwnd, (HMENU)IDC_AI_PERSONA, g_app.hInst, NULL);
            for (int i = 0; i < 5; i++) SendMessageW(hCombo, CB_ADDSTRING, 0, (LPARAM)kPersonaLabels[i]);
            SendMessageW(hCombo, CB_SETCURSEL, 0, 0);

            CreateWindowW(L"BUTTON", L"Look At My Screen", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 140, 28, hwnd, (HMENU)IDC_AI_BTN_VISION, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Speak Aloud", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 100, 28, hwnd, (HMENU)IDC_AI_BTN_SPEAK, g_app.hInst, NULL);
            CreateWindowW(L"STATIC", g_aiStatusText, WS_CHILD | WS_VISIBLE | SS_LEFT | SS_ENDELLIPSIS, 0, 0, 240, 22, hwnd, (HMENU)IDC_AI_STATUS_LBL, g_app.hInst, NULL);

            CreateWindowW(L"EDIT", L"", WS_CHILD | WS_VISIBLE | WS_BORDER | ES_MULTILINE | ES_AUTOVSCROLL | WS_VSCROLL,
                          0, 0, 300, 56, hwnd, (HMENU)IDC_AI_PROMPT, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Ask SnapAI", WS_CHILD | WS_VISIBLE | BS_DEFPUSHBUTTON, 0, 0, 100, 56, hwnd, (HMENU)IDC_AI_BTN_SEND, g_app.hInst, NULL);

            CreateWindowW(L"BUTTON", L"Clip: Summarize", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 120, 28, hwnd, (HMENU)IDC_AI_BTN_CLIP_SUM, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Clip: Fix Grammar", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 120, 28, hwnd, (HMENU)IDC_AI_BTN_CLIP_FIX, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Clip: Translate EN", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 120, 28, hwnd, (HMENU)IDC_AI_BTN_CLIP_TRN, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Clip: Explain Code", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 120, 28, hwnd, (HMENU)IDC_AI_BTN_CLIP_EXP, g_app.hInst, NULL);

            CreateWindowW(L"EDIT", L"SnapAI works out of the box with built-in Gemini (when configured by CI) or the zero-latency Offline Windows/Driver Advisor.\r\nAI-suggested commands NEVER auto-execute.",
                          WS_CHILD | WS_VISIBLE | WS_BORDER | ES_MULTILINE | ES_READONLY | ES_AUTOVSCROLL | WS_VSCROLL,
                          0, 0, 400, 200, hwnd, (HMENU)IDC_AI_OUTPUT, g_app.hInst, NULL);

            CreateWindowW(L"STATIC", L"Suggested Command Risk: NONE", WS_CHILD | WS_VISIBLE | SS_LEFT, 0, 0, 220, 18, hwnd, (HMENU)IDC_AI_CMD_RISK, g_app.hInst, NULL);
            CreateWindowW(L"EDIT", L"", WS_CHILD | WS_VISIBLE | WS_BORDER | ES_AUTOHSCROLL | ES_READONLY, 0, 0, 300, 28, hwnd, (HMENU)IDC_AI_CMD_EDIT, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Copy", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 70, 28, hwnd, (HMENU)IDC_AI_BTN_COPY_CMD, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Snapshot First", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 110, 28, hwnd, (HMENU)IDC_AI_BTN_SNAP_CMD, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Run (Confirm)", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 100, 28, hwnd, (HMENU)IDC_AI_BTN_RUN_CMD, g_app.hInst, NULL);

            for (HWND ch = GetWindow(hwnd, GW_CHILD); ch; ch = GetWindow(ch, GW_HWNDNEXT)) {
                SendMessageW(ch, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }
            SendDlgItemMessageW(hwnd, IDC_AI_CMD_EDIT, WM_SETFONT, (WPARAM)g_app.fontMono, TRUE);
            LayoutAiTab(hwnd);
            return 0;
        }
        case WM_SIZE:
            LayoutAiTab(hwnd);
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
            wchar_t title[128];
            _snwprintf(title, 127, L"SnapAI Companion & Vision Doctor  |  Provider: %s",
                       g_aiStatus.providerName[0] ? g_aiStatus.providerName : L"Checking...");
            Theme_DrawCard(hdc, &card, title);
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_CTLCOLORSTATIC:
        case WM_CTLCOLOREDIT:
            return (LRESULT)Theme_HandleCtlColor((HWND)lParam, (HDC)wParam, msg);
        case WM_AI_STATUS_DONE: {
            AiStatusInfo *st = (AiStatusInfo *)lParam;
            if (st) {
                g_aiStatus = *st;
                free(st);
                _snwprintf(g_aiStatusText, 255, L"%s \x2022 %s",
                           g_aiStatus.activeTier[0] ? g_aiStatus.activeTier : L"offline",
                           g_aiStatus.modelName[0] ? g_aiStatus.modelName : L"local rules");
                SetDlgItemTextW(hwnd, IDC_AI_STATUS_LBL, g_aiStatusText);
                InvalidateRect(hwnd, NULL, FALSE);
            }
            return 0;
        }
        case WM_AI_REPLY_DONE: {
            AiReplyInfo *rep = (AiReplyInfo *)lParam;
            if (rep) {
                g_lastReply = *rep;
                free(rep);
                SetDlgItemTextW(hwnd, IDC_AI_OUTPUT, g_lastReply.reply);
                SetDlgItemTextW(hwnd, IDC_AI_CMD_EDIT, g_lastReply.suggestedCommand);
                wchar_t riskLbl[64];
                _snwprintf(riskLbl, 63, L"Suggested Command Risk: %s",
                           g_lastReply.commandRisk[0] ? g_lastReply.commandRisk : L"NONE");
                SetDlgItemTextW(hwnd, IDC_AI_CMD_RISK, riskLbl);
                _snwprintf(g_aiStatusText, 255, L"Answered via %s (%I64d ms)",
                           g_lastReply.provider[0] ? g_lastReply.provider : L"offline",
                           (long long)g_lastReply.latencyMs);
                SetDlgItemTextW(hwnd, IDC_AI_STATUS_LBL, g_aiStatusText);
            }
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            if (id == IDC_AI_BTN_SEND) {
                wchar_t wp[2048] = {0};
                char pUtf8[4096] = {0};
                GetDlgItemTextW(hwnd, IDC_AI_PROMPT, wp, 2047);
                WideToUtf8(wp, pUtf8, sizeof(pUtf8));
                int idx = (int)SendDlgItemMessageW(hwnd, IDC_AI_PERSONA, CB_GETCURSEL, 0, 0);
                if (idx < 0 || idx >= 5) idx = 0;
                SetDlgItemTextW(hwnd, IDC_AI_STATUS_LBL, L"Asking SnapAI...");
                LaunchAiJob(hwnd, 0, kPersonas[idx], "", pUtf8, "");
            } else if (id == IDC_AI_BTN_VISION) {
                wchar_t wp[512] = {0};
                char pUtf8[1024] = {0};
                GetDlgItemTextW(hwnd, IDC_AI_PROMPT, wp, 511);
                WideToUtf8(wp, pUtf8, sizeof(pUtf8));
                SetDlgItemTextW(hwnd, IDC_AI_STATUS_LBL, L"Capturing screen for Vision Doctor...");
                LaunchAiJob(hwnd, 1, "driver_doctor", "", pUtf8, "");
            } else if (id == IDC_AI_BTN_SPEAK) {
                wchar_t wout[2048] = {0};
                char utf8[4096] = {0};
                GetDlgItemTextW(hwnd, IDC_AI_OUTPUT, wout, 2047);
                WideToUtf8(wout, utf8, sizeof(utf8));
                LaunchAiJob(hwnd, 4, "", "", utf8, "");
                Hud_ShowToast(L"Sent answer to Android Text-to-Speech.");
            } else if (id == IDC_AI_BTN_CLIP_SUM) {
                LaunchAiJob(hwnd, 2, "", "summarize", "", "");
            } else if (id == IDC_AI_BTN_CLIP_FIX) {
                LaunchAiJob(hwnd, 2, "", "grammar", "", "");
            } else if (id == IDC_AI_BTN_CLIP_TRN) {
                LaunchAiJob(hwnd, 2, "", "translate", "", "");
            } else if (id == IDC_AI_BTN_CLIP_EXP) {
                LaunchAiJob(hwnd, 2, "", "explain", "", "");
            } else if (id == IDC_AI_BTN_COPY_CMD) {
                wchar_t cmd[512] = {0};
                GetDlgItemTextW(hwnd, IDC_AI_CMD_EDIT, cmd, 511);
                if (cmd[0]) {
                    char utf8[1024] = {0};
                    WideToUtf8(cmd, utf8, sizeof(utf8));
                    Studio_SetGuestClipboardUtf8(utf8);
                    Hud_ShowToast(L"Copied suggested command to clipboard.");
                }
            } else if (id == IDC_AI_BTN_SNAP_CMD) {
                wchar_t msg[256] = {0};
                Relay_CreateSnapshot("pre_snapai_cmd", msg, 256);
                Hud_ShowToast(msg[0] ? msg : L"Safety snapshot requested.");
            } else if (id == IDC_AI_BTN_RUN_CMD) {
                wchar_t cmd[512] = {0};
                GetDlgItemTextW(hwnd, IDC_AI_CMD_EDIT, cmd, 511);
                if (cmd[0]) {
                    wchar_t warn[768];
                    _snwprintf(warn, 767, L"Risk Level: %s\n\nExecute this command in cmd.exe?\n\n%s",
                               g_lastReply.commandRisk[0] ? g_lastReply.commandRisk : L"ELEVATED", cmd);
                    if (MessageBoxW(hwnd, warn, L"SnapAI Safety Confirmation", MB_YESNO | MB_ICONWARNING | MB_DEFBUTTON2) == IDYES) {
                        wchar_t args[600];
                        _snwprintf(args, 599, L"/k %s", cmd);
                        ShellExecuteW(hwnd, L"open", L"cmd.exe", args, NULL, SW_SHOWNORMAL);
                    }
                }
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabAi_Create(HWND parent) {
    static bool registered = false;
    if (!registered) {
        WNDCLASSEXW wc;
        memset(&wc, 0, sizeof(wc));
        wc.cbSize = sizeof(wc);
        wc.lpfnWndProc = TabAiProc;
        wc.hInstance = g_app.hInst;
        wc.hCursor = LoadCursorW(NULL, IDC_ARROW);
        wc.lpszClassName = L"SnapVMTabAi";
        RegisterClassExW(&wc);
        registered = true;
    }
    return CreateWindowExW(0, L"SnapVMTabAi", L"", WS_CHILD | WS_CLIPCHILDREN,
                           0, 0, 800, 600, parent, NULL, g_app.hInst, NULL);
}
