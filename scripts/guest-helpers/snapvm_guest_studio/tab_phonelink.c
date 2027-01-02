#include "studio_common.h"

#define WM_PL_SYNC_DONE     (WM_APP + 150)
#define WM_PL_ACTION_DONE   (WM_APP + 151)
#define WM_PL_REPLIES_DONE  (WM_APP + 152)
#define WM_PL_APPS_DONE     (WM_APP + 153)

#define IDC_PL_NUMBER       6101
#define IDC_PL_DIAL_BASE    6110
#define IDC_PL_BTN_CALL     6130
#define IDC_PL_BTN_SPEAKER  6131
#define IDC_PL_BTN_BT       6132
#define IDC_PL_BTN_MUTE     6133
#define IDC_PL_BTN_END      6134
#define IDC_PL_BTN_REFRESH  6135
#define IDC_PL_BTN_PASTE_OTP 6136
#define IDC_PL_NOTIF_LIST   6140
#define IDC_PL_SMS_ADDR     6141
#define IDC_PL_SMS_BODY     6142
#define IDC_PL_BTN_SMS_SEND 6143
#define IDC_PL_BTN_AI_REPLY 6144
#define IDC_PL_BTN_PREV     6150
#define IDC_PL_BTN_PLAY     6151
#define IDC_PL_BTN_NEXT     6152
#define IDC_PL_BTN_VOLUP    6153
#define IDC_PL_BTN_VOLDN    6154
#define IDC_PL_BTN_PRINT    6155
#define IDC_PL_BTN_GALLERY  6156
#define IDC_PL_APP_COMBO    6157
#define IDC_PL_BTN_LAUNCH_APP 6158
#define IDC_PL_STATUS       6160

static const wchar_t *kDialKeys[12] = {
    L"1", L"2 ABC", L"3 DEF",
    L"4 GHI", L"5 JKL", L"6 MNO",
    L"7 PQRS", L"8 TUV", L"9 WXYZ",
    L"*", L"0 +", L"#"
};
static const wchar_t kDialChars[12] = {
    L'1', L'2', L'3', L'4', L'5', L'6', L'7', L'8', L'9', L'*', L'0', L'#'
};

static PhoneCallState g_callState;
static PhoneOtpInfo   g_otpInfo;
static PhoneNotifItem g_notifs[MAX_PHONE_NOTIFS];
static int            g_notifCount = 0;
static PhoneAppItem   g_apps[MAX_PHONE_APPS];
static int            g_appCount = 0;
static int            g_appsHttp = 0;
static int            g_callHttp = 0;
static int            g_notifHttp = 0;
static int            g_otpHttp = 0;
static wchar_t        g_plStatus[256] = L"All SnapLink bridges are OFF by default until enabled in Android Settings -> SnapLink.";
static volatile LONG  g_plSyncBusy = 0;

static void SafeCopyW(wchar_t *dst, size_t cap, const wchar_t *src) {
    if (!dst || cap == 0) return;
    dst[0] = 0;
    if (!src) return;
    size_t n = wcslen(src);
    if (n >= cap) n = cap - 1;
    memcpy(dst, src, n * sizeof(wchar_t));
    dst[n] = 0;
}

typedef struct PlSyncResult {
    PhoneCallState call;
    PhoneOtpInfo   otp;
    PhoneNotifItem notifs[MAX_PHONE_NOTIFS];
    PhoneAppItem   apps[MAX_PHONE_APPS];
    int notifCount;
    int appCount;
    int callHttp;
    int notifHttp;
    int otpHttp;
    int appsHttp;
} PlSyncResult;

static DWORD WINAPI PlSyncWorker(LPVOID lpParam) {
    HWND hwnd = (HWND)lpParam;
    PlSyncResult *res = (PlSyncResult *)calloc(1, sizeof(PlSyncResult));
    if (res) {
        Relay_PhoneCallState(&res->call, &res->callHttp);
        Relay_PhoneGetNotifications(res->notifs, MAX_PHONE_NOTIFS, &res->notifCount, &res->notifHttp);
        Relay_PhoneGetOtp(&res->otp, &res->otpHttp);
        Relay_PhoneListApps("", res->apps, MAX_PHONE_APPS, &res->appCount, &res->appsHttp);
        if (IsWindow(hwnd)) {
            PostMessageW(hwnd, WM_PL_SYNC_DONE, 0, (LPARAM)res);
        } else {
            free(res);
        }
    }
    InterlockedExchange(&g_plSyncBusy, 0);
    return 0;
}

typedef struct PlActionJob {
    HWND    hwnd;
    char    kind[24];
    char    arg1[128];
    char    arg2[512];
    wchar_t filePath[MAX_PATH];
    bool    flag;
} PlActionJob;

static DWORD WINAPI PlActionWorker(LPVOID lpParam) {
    PlActionJob *job = (PlActionJob *)lpParam;
    if (!job) return 1;
    wchar_t *msg = (wchar_t *)calloc(256, sizeof(wchar_t));
    if (msg) {
        if (strcmp(job->kind, "call") == 0) {
            Relay_PhoneCallAction(job->arg1, job->arg2, job->flag, msg, 256);
        } else if (strcmp(job->kind, "sms") == 0) {
            Relay_PhoneSmsIntent(job->arg1, job->arg2, msg, 256);
        } else if (strcmp(job->kind, "media") == 0) {
            Relay_PhoneMedia(job->arg1, msg, 256);
        } else if (strcmp(job->kind, "otp") == 0) {
            wchar_t code[32] = {0};
            if (Relay_PhoneConsumeOtp(code, 32) && code[0]) {
                char utf8[64] = {0};
                WideToUtf8(code, utf8, sizeof(utf8));
                Studio_SetGuestClipboardUtf8(utf8);
                _snwprintf(msg, 255, L"2FA code %s copied to Windows clipboard!", code);
            } else {
                SafeCopyW(msg, 256, L"No active 2FA OTP available (90s TTL expired or bridge disabled).");
            }
        } else if (strcmp(job->kind, "print") == 0) {
            if (!Relay_PhonePrintFile(job->filePath, msg, 256) && !msg[0]) {
                SafeCopyW(msg, 256, L"Print bridge rejected or disabled.");
            }
        } else if (strcmp(job->kind, "gallery") == 0) {
            if (!Relay_PhoneGallerySave(job->filePath, "image/bmp", msg, 256) && !msg[0]) {
                SafeCopyW(msg, 256, L"Gallery save rejected or disabled.");
            }
        } else if (strcmp(job->kind, "launch_app") == 0) {
            int code = 0;
            Relay_PhoneLaunchApp(job->arg1, msg, 256, &code);
            if (code == 403) {
                SafeCopyW(msg, 256, L"Enable Android App Launcher in SnapVM Settings");
            }
        }
        if (IsWindow(job->hwnd)) {
            PostMessageW(job->hwnd, WM_PL_ACTION_DONE, 0, (LPARAM)msg);
        } else {
            free(msg);
        }
    }
    free(job);
    return 0;
}

typedef struct PlReplyJob {
    HWND hwnd;
    char sender[128];
    char text[512];
    char app[64];
} PlReplyJob;

static DWORD WINAPI PlReplySuggestWorker(LPVOID lpParam) {
    PlReplyJob *job = (PlReplyJob *)lpParam;
    if (!job) return 1;
    wchar_t replies[3][192];
    memset(replies, 0, sizeof(replies));
    int count = 0;
    Relay_AiReplySuggest(job->sender, job->text, job->app, replies, &count);
    wchar_t *out = (wchar_t *)calloc(256, sizeof(wchar_t));
    if (out) {
        if (count > 0 && replies[0][0]) SafeCopyW(out, 256, replies[0]);
        else SafeCopyW(out, 256, L"Got it, checking now!");
        if (IsWindow(job->hwnd)) {
            PostMessageW(job->hwnd, WM_PL_REPLIES_DONE, 0, (LPARAM)out);
        } else {
            free(out);
        }
    }
    free(job);
    return 0;
}

static void LaunchAction(HWND hwnd, const char *kind, const char *a1, const char *a2, bool flag, const wchar_t *filePath) {
    PlActionJob *job = (PlActionJob *)calloc(1, sizeof(PlActionJob));
    if (!job) return;
    job->hwnd = hwnd;
    snprintf(job->kind, sizeof(job->kind), "%s", kind ? kind : "");
    snprintf(job->arg1, sizeof(job->arg1), "%s", a1 ? a1 : "");
    snprintf(job->arg2, sizeof(job->arg2), "%s", a2 ? a2 : "");
    job->flag = flag;
    if (filePath) SafeCopyW(job->filePath, MAX_PATH, filePath);
    HANDLE h = CreateThread(NULL, 0, PlActionWorker, job, 0, NULL);
    if (h) CloseHandle(h);
    else free(job);
}

static bool PickFileForRelay(HWND hwnd, const wchar_t *filter, wchar_t *outPath, size_t outCap) {
    OPENFILENAMEW ofn;
    memset(&ofn, 0, sizeof(ofn));
    outPath[0] = 0;
    ofn.lStructSize = sizeof(ofn);
    ofn.hwndOwner = hwnd;
    ofn.lpstrFilter = filter;
    ofn.lpstrFile = outPath;
    ofn.nMaxFile = (DWORD)outCap;
    ofn.Flags = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST;
    return GetOpenFileNameW(&ofn) != FALSE;
}

static void PopulateNotifList(HWND hwnd) {
    HWND hList = GetDlgItem(hwnd, IDC_PL_NOTIF_LIST);
    if (!hList) return;
    SendMessageW(hList, LB_RESETCONTENT, 0, 0);
    for (int i = 0; i < g_notifCount; i++) {
        wchar_t line[512];
        _snwprintf(line, 511, L"[%s] %s: %s", g_notifs[i].appName, g_notifs[i].title, g_notifs[i].text);
        line[511] = 0;
        SendMessageW(hList, LB_ADDSTRING, 0, (LPARAM)line);
    }
    if (g_notifCount == 0) {
        if (g_notifHttp == 403) {
            SendMessageW(hList, LB_ADDSTRING, 0, (LPARAM)L"Notifications bridge is OFF on Android (HTTP 403).");
        } else {
            SendMessageW(hList, LB_ADDSTRING, 0, (LPARAM)L"No active notifications (Creator-compliant in-app continuity mode).");
        }
    }
}

void TabPhoneLink_Refresh(HWND hwnd) {
    if (!hwnd || !IsWindow(hwnd)) return;
    if (InterlockedCompareExchange(&g_plSyncBusy, 1, 0) != 0) return;
    HANDLE h = CreateThread(NULL, 0, PlSyncWorker, hwnd, 0, NULL);
    if (h) CloseHandle(h);
    else InterlockedExchange(&g_plSyncBusy, 0);
}

void TabPhoneLink_OnShow(HWND hwnd) {
    TabPhoneLink_Refresh(hwnd);
}

static void LayoutPhoneLink(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    int leftW = 290;
    int rightX = leftW + 28;
    int rightW = (w - rightX - 18 > 220) ? (w - rightX - 18) : 220;

    MoveWindow(GetDlgItem(hwnd, IDC_PL_NUMBER), 26, 48, leftW - 20, 30, TRUE);
    for (int i = 0; i < 12; i++) {
        int col = i % 3;
        int row = i / 3;
        int bw = (leftW - 36) / 3;
        MoveWindow(GetDlgItem(hwnd, IDC_PL_DIAL_BASE + i), 26 + col * (bw + 8), 86 + row * 40, bw, 34, TRUE);
    }
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_CALL),    26, 250, 84, 32, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_SPEAKER), 116, 250, 84, 32, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_BT),      206, 250, 90, 32, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_MUTE),    26, 288, 130, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_END),     164, 288, 132, 30, TRUE);

    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_PREV),    26, 368, 50, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_PLAY),    82, 368, 76, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_NEXT),    164, 368, 50, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_VOLDN),   220, 368, 36, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_VOLUP),   260, 368, 36, 30, TRUE);

    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_PRINT),   26, 412, 130, 32, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_GALLERY), 164, 412, 132, 32, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_APP_COMBO),   26, 456, 178, 220, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_LAUNCH_APP), 210, 456, 86, 28, TRUE);

    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_REFRESH), rightX, 46, 110, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_PASTE_OTP), rightX + 118, 46, 190, 28, TRUE);
    int listH = (h - 260 > 120) ? (h - 260) : 120;
    MoveWindow(GetDlgItem(hwnd, IDC_PL_NOTIF_LIST), rightX, 82, rightW, listH, TRUE);

    int smsY = 82 + listH + 14;
    MoveWindow(GetDlgItem(hwnd, IDC_PL_SMS_ADDR), rightX, smsY, 170, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_SMS_BODY), rightX + 178, smsY, (rightW - 178 > 100) ? (rightW - 178) : 100, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_SMS_SEND), rightX, smsY + 34, 170, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_BTN_AI_REPLY), rightX + 178, smsY + 34, 160, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_PL_STATUS), rightX, h - 42, rightW, 30, TRUE);
}

static LRESULT CALLBACK TabPhoneLinkProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            CreateWindowW(L"EDIT", L"", WS_CHILD | WS_VISIBLE | WS_BORDER | ES_AUTOHSCROLL,
                          0, 0, 100, 28, hwnd, (HMENU)IDC_PL_NUMBER, g_app.hInst, NULL);
            for (int i = 0; i < 12; i++) {
                CreateWindowW(L"BUTTON", kDialKeys[i], WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                              0, 0, 70, 32, hwnd, (HMENU)(INT_PTR)(IDC_PL_DIAL_BASE + i), g_app.hInst, NULL);
            }
            CreateWindowW(L"BUTTON", L"Dial Intent", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 80, 30, hwnd, (HMENU)IDC_PL_BTN_CALL, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Speaker", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 80, 30, hwnd, (HMENU)IDC_PL_BTN_SPEAKER, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Bluetooth", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 80, 30, hwnd, (HMENU)IDC_PL_BTN_BT, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Mute / Unmute", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 80, 30, hwnd, (HMENU)IDC_PL_BTN_MUTE, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"End Call", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 80, 30, hwnd, (HMENU)IDC_PL_BTN_END, g_app.hInst, NULL);

            CreateWindowW(L"BUTTON", L"<<", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 40, 28, hwnd, (HMENU)IDC_PL_BTN_PREV, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Play/Pause", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 70, 28, hwnd, (HMENU)IDC_PL_BTN_PLAY, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L">>", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 40, 28, hwnd, (HMENU)IDC_PL_BTN_NEXT, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"-", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 32, 28, hwnd, (HMENU)IDC_PL_BTN_VOLDN, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"+", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 32, 28, hwnd, (HMENU)IDC_PL_BTN_VOLUP, g_app.hInst, NULL);

            CreateWindowW(L"BUTTON", L"Print File...", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 120, 30, hwnd, (HMENU)IDC_PL_BTN_PRINT, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Save to Gallery...", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 120, 30, hwnd, (HMENU)IDC_PL_BTN_GALLERY, g_app.hInst, NULL);
            CreateWindowW(L"COMBOBOX", L"", WS_CHILD | WS_VISIBLE | CBS_DROPDOWNLIST | WS_VSCROLL, 0, 0, 170, 220, hwnd, (HMENU)IDC_PL_APP_COMBO, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Launch App", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 86, 28, hwnd, (HMENU)IDC_PL_BTN_LAUNCH_APP, g_app.hInst, NULL);

            CreateWindowW(L"BUTTON", L"Refresh Phone", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 100, 28, hwnd, (HMENU)IDC_PL_BTN_REFRESH, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Paste 2FA OTP", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 180, 28, hwnd, (HMENU)IDC_PL_BTN_PASTE_OTP, g_app.hInst, NULL);
            CreateWindowW(L"LISTBOX", L"", WS_CHILD | WS_VISIBLE | WS_BORDER | WS_VSCROLL | LBS_NOTIFY,
                          0, 0, 200, 150, hwnd, (HMENU)IDC_PL_NOTIF_LIST, g_app.hInst, NULL);

            CreateWindowW(L"EDIT", L"", WS_CHILD | WS_VISIBLE | WS_BORDER | ES_AUTOHSCROLL, 0, 0, 120, 28, hwnd, (HMENU)IDC_PL_SMS_ADDR, g_app.hInst, NULL);
            CreateWindowW(L"EDIT", L"", WS_CHILD | WS_VISIBLE | WS_BORDER | ES_AUTOHSCROLL, 0, 0, 200, 28, hwnd, (HMENU)IDC_PL_SMS_BODY, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Open SMS Composer", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 150, 28, hwnd, (HMENU)IDC_PL_BTN_SMS_SEND, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"AI Draft Reply", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 150, 28, hwnd, (HMENU)IDC_PL_BTN_AI_REPLY, g_app.hInst, NULL);
            CreateWindowW(L"STATIC", g_plStatus, WS_CHILD | WS_VISIBLE | SS_LEFT, 0, 0, 200, 28, hwnd, (HMENU)IDC_PL_STATUS, g_app.hInst, NULL);

            for (HWND ch = GetWindow(hwnd, GW_CHILD); ch; ch = GetWindow(ch, GW_HWNDNEXT)) {
                SendMessageW(ch, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }
            LayoutPhoneLink(hwnd);
            return 0;
        }
        case WM_SIZE:
            LayoutPhoneLink(hwnd);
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

            RECT cardLeft = { 14, 14, 314, 332 };
            RECT cardMedia = { 14, 340, 314, 496 };
            RECT cardRight = { 326, 14, rc.right - 14, rc.bottom - 14 };
            wchar_t dialTitle[96];
            if (g_callHttp == 403) {
                SafeCopyW(dialTitle, 96, L"SnapLink Softphone (OFF on Android)");
            } else if (!g_callState.telephonyAvailable) {
                SafeCopyW(dialTitle, 96, L"Continuity Mode (No Cellular Radio)");
            } else {
                _snwprintf(dialTitle, 95, L"SnapLink Softphone \x2022 %s", g_callState.state[0] ? g_callState.state : L"idle");
            }
            Theme_DrawCard(hdc, &cardLeft, dialTitle);
            Theme_DrawCard(hdc, &cardMedia, L"Phone Media Remote & Bridges");
            wchar_t rightTitle[128];
            if (g_otpInfo.available && g_otpInfo.code[0]) {
                _snwprintf(rightTitle, 127, L"Continuity Feed  |  2FA Ready: %s (%s)", g_otpInfo.code, g_otpInfo.sourceApp);
            } else {
                SafeCopyW(rightTitle, 128, L"Continuity Feed, 2FA OTP & SMS Composer");
            }
            Theme_DrawCard(hdc, &cardRight, rightTitle);
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_CTLCOLORSTATIC:
        case WM_CTLCOLOREDIT:
        case WM_CTLCOLORLISTBOX:
            return (LRESULT)Theme_HandleCtlColor((HWND)lParam, (HDC)wParam, msg);
        case WM_PL_SYNC_DONE: {
            PlSyncResult *res = (PlSyncResult *)lParam;
            if (res) {
                g_callState = res->call;
                g_otpInfo = res->otp;
                g_notifCount = res->notifCount;
                for (int i = 0; i < res->notifCount; i++) g_notifs[i] = res->notifs[i];
                g_appCount = res->appCount;
                for (int i = 0; i < res->appCount; i++) g_apps[i] = res->apps[i];
                g_appsHttp = res->appsHttp;
                g_callHttp = res->callHttp;
                g_notifHttp = res->notifHttp;
                g_otpHttp = res->otpHttp;
                free(res);
                PopulateNotifList(hwnd);
                {
                    HWND hCombo = GetDlgItem(hwnd, IDC_PL_APP_COMBO);
                    if (hCombo) {
                        SendMessageW(hCombo, CB_RESETCONTENT, 0, 0);
                        if (g_appsHttp == 403) {
                            SendMessageW(hCombo, CB_ADDSTRING, 0, (LPARAM)L"Enable Android App Launcher in SnapVM Settings");
                        } else if (g_appCount == 0) {
                            SendMessageW(hCombo, CB_ADDSTRING, 0, (LPARAM)L"No launchable apps reported");
                        } else {
                            for (int i = 0; i < g_appCount; i++) {
                                SendMessageW(hCombo, CB_ADDSTRING, 0, (LPARAM)g_apps[i].label);
                            }
                        }
                        SendMessageW(hCombo, CB_SETCURSEL, 0, 0);
                    }
                }
                if (g_callHttp == 403 && g_notifHttp == 403) {
                    SafeCopyW(g_plStatus, 256, L"Privacy Gate Active: Enable desired SnapLink toggles in Android Settings (HTTP 403).");
                } else if (!g_callState.telephonyAvailable && g_callHttp == 200) {
                    SafeCopyW(g_plStatus, 256, L"Wi-Fi / Tablet Continuity Mode: cellular dialer disabled cleanly.");
                } else if (g_otpInfo.available && g_otpInfo.code[0]) {
                    _snwprintf(g_plStatus, 255, L"2FA OTP detected (%s): click 'Paste 2FA OTP' within 90s.", g_otpInfo.sourceApp);
                } else {
                    SafeCopyW(g_plStatus, 256, L"SnapLink synced with Android relay.");
                }
                SetDlgItemTextW(hwnd, IDC_PL_STATUS, g_plStatus);
                InvalidateRect(hwnd, NULL, FALSE);
            }
            return 0;
        }
        case WM_PL_ACTION_DONE: {
            wchar_t *msgTxt = (wchar_t *)lParam;
            if (msgTxt) {
                SafeCopyW(g_plStatus, 256, msgTxt);
                SetDlgItemTextW(hwnd, IDC_PL_STATUS, g_plStatus);
                Hud_ShowToast(msgTxt);
                free(msgTxt);
            }
            TabPhoneLink_Refresh(hwnd);
            return 0;
        }
        case WM_PL_REPLIES_DONE: {
            wchar_t *draft = (wchar_t *)lParam;
            if (draft) {
                SetDlgItemTextW(hwnd, IDC_PL_SMS_BODY, draft);
                SafeCopyW(g_plStatus, 256, L"AI draft inserted (review before opening SMS composer).");
                SetDlgItemTextW(hwnd, IDC_PL_STATUS, g_plStatus);
                free(draft);
            }
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            if (id >= IDC_PL_DIAL_BASE && id < IDC_PL_DIAL_BASE + 12) {
                wchar_t cur[64] = {0};
                GetDlgItemTextW(hwnd, IDC_PL_NUMBER, cur, 63);
                size_t len = wcslen(cur);
                if (len < 62) {
                    cur[len] = kDialChars[id - IDC_PL_DIAL_BASE];
                    cur[len + 1] = 0;
                    SetDlgItemTextW(hwnd, IDC_PL_NUMBER, cur);
                }
                return 0;
            }
            if (id == IDC_PL_BTN_CALL) {
                wchar_t wnum[64] = {0};
                char num[96] = {0};
                GetDlgItemTextW(hwnd, IDC_PL_NUMBER, wnum, 63);
                WideToUtf8(wnum, num, sizeof(num));
                LaunchAction(hwnd, "call", "dial", num, false, NULL);
            } else if (id == IDC_PL_BTN_SPEAKER) {
                LaunchAction(hwnd, "call", "speaker", "", true, NULL);
            } else if (id == IDC_PL_BTN_BT) {
                LaunchAction(hwnd, "call", "route_bt", "", false, NULL);
            } else if (id == IDC_PL_BTN_MUTE) {
                LaunchAction(hwnd, "call", "mute_toggle", "", false, NULL);
            } else if (id == IDC_PL_BTN_END) {
                LaunchAction(hwnd, "call", "end", "", false, NULL);
            } else if (id == IDC_PL_BTN_REFRESH) {
                TabPhoneLink_Refresh(hwnd);
            } else if (id == IDC_PL_BTN_PASTE_OTP) {
                LaunchAction(hwnd, "otp", "", "", false, NULL);
            } else if (id == IDC_PL_BTN_PREV) {
                LaunchAction(hwnd, "media", "prev", "", false, NULL);
            } else if (id == IDC_PL_BTN_PLAY) {
                LaunchAction(hwnd, "media", "play_pause", "", false, NULL);
            } else if (id == IDC_PL_BTN_NEXT) {
                LaunchAction(hwnd, "media", "next", "", false, NULL);
            } else if (id == IDC_PL_BTN_VOLDN) {
                LaunchAction(hwnd, "media", "vol_down", "", false, NULL);
            } else if (id == IDC_PL_BTN_VOLUP) {
                LaunchAction(hwnd, "media", "vol_up", "", false, NULL);
            } else if (id == IDC_PL_BTN_SMS_SEND) {
                wchar_t wa[64] = {0}, wb[384] = {0};
                char a[96] = {0}, b[512] = {0};
                GetDlgItemTextW(hwnd, IDC_PL_SMS_ADDR, wa, 63);
                GetDlgItemTextW(hwnd, IDC_PL_SMS_BODY, wb, 383);
                WideToUtf8(wa, a, sizeof(a));
                WideToUtf8(wb, b, sizeof(b));
                LaunchAction(hwnd, "sms", a, b, false, NULL);
            } else if (id == IDC_PL_BTN_AI_REPLY) {
                PlReplyJob *job = (PlReplyJob *)calloc(1, sizeof(PlReplyJob));
                if (job) {
                    job->hwnd = hwnd;
                    int sel = (int)SendDlgItemMessageW(hwnd, IDC_PL_NOTIF_LIST, LB_GETCURSEL, 0, 0);
                    if (sel >= 0 && sel < g_notifCount) {
                        WideToUtf8(g_notifs[sel].title, job->sender, sizeof(job->sender));
                        WideToUtf8(g_notifs[sel].text, job->text, sizeof(job->text));
                        WideToUtf8(g_notifs[sel].appName, job->app, sizeof(job->app));
                    } else {
                        snprintf(job->sender, sizeof(job->sender), "Contact");
                        wchar_t wb[256] = {0};
                        GetDlgItemTextW(hwnd, IDC_PL_SMS_BODY, wb, 255);
                        WideToUtf8(wb[0] ? wb : L"Running late, quick reply", job->text, sizeof(job->text));
                    }
                    HANDLE h = CreateThread(NULL, 0, PlReplySuggestWorker, job, 0, NULL);
                    if (h) CloseHandle(h);
                    else free(job);
                }
            } else if (id == IDC_PL_BTN_PRINT) {
                wchar_t path[MAX_PATH] = {0};
                if (PickFileForRelay(hwnd, L"Printable Files (*.pdf;*.png;*.bmp;*.txt)\0*.pdf;*.png;*.bmp;*.txt\0All Files\0*.*\0", path, MAX_PATH)) {
                    LaunchAction(hwnd, "print", "", "", false, path);
                }
            } else if (id == IDC_PL_BTN_GALLERY) {
                wchar_t path[MAX_PATH] = {0};
                if (PickFileForRelay(hwnd, L"Images (*.bmp;*.png;*.jpg)\0*.bmp;*.png;*.jpg\0All Files\0*.*\0", path, MAX_PATH)) {
                    LaunchAction(hwnd, "gallery", "", "", false, path);
                }
            } else if (id == IDC_PL_BTN_LAUNCH_APP) {
                if (g_appsHttp == 403) {
                    SafeCopyW(g_plStatus, 256, L"Enable Android App Launcher in SnapVM Settings");
                    SetDlgItemTextW(hwnd, IDC_PL_STATUS, g_plStatus);
                } else {
                    int sel = (int)SendDlgItemMessageW(hwnd, IDC_PL_APP_COMBO, CB_GETCURSEL, 0, 0);
                    if (sel >= 0 && sel < g_appCount) {
                        LaunchAction(hwnd, "launch_app", g_apps[sel].packageName, "", false, NULL);
                    }
                }
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabPhoneLink_Create(HWND parent) {
    static bool registered = false;
    if (!registered) {
        WNDCLASSEXW wc;
        memset(&wc, 0, sizeof(wc));
        wc.cbSize = sizeof(wc);
        wc.lpfnWndProc = TabPhoneLinkProc;
        wc.hInstance = g_app.hInst;
        wc.hCursor = LoadCursorW(NULL, IDC_ARROW);
        wc.lpszClassName = L"SnapVMTabPhoneLink";
        RegisterClassExW(&wc);
        registered = true;
    }
    return CreateWindowExW(0, L"SnapVMTabPhoneLink", L"", WS_CHILD | WS_CLIPCHILDREN,
                           0, 0, 800, 600, parent, NULL, g_app.hInst, NULL);
}
