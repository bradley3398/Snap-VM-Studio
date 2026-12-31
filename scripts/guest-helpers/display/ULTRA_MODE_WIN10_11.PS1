<#
SnapVM Studio — Opt-In Windows 10/11 Ultrawide Display Mode Helper
License: GPL-2.0-only (zero external dependencies; built-in PowerShell + Win32 user32.dll).

Safety guarantees:
  1. Validates the requested mode using EnumDisplaySettings + ChangeDisplaySettingsEx(CDS_TEST).
  2. Fails loudly with the exact Win32 DISP_CHANGE_* return code if rejected.
  3. Saves the previous mode to %TEMP%\snapvm_prev_display_mode.json BEFORE switching.
  4. Runs a 15-second confirm-or-auto-revert countdown; unconfirmed switches revert automatically.
  5. Complement with ROLLBACK_DISPLAY_WIN.CMD or SnapVM's "Relaunch Safe 2D Boot (-vga std)".
#>
param(
    [Parameter(Mandatory = $false)][int]$Width = 0,
    [Parameter(Mandatory = $false)][int]$Height = 0,
    [Parameter(Mandatory = $false)][int]$RefreshHz = 60,
    [Parameter(Mandatory = $false)][switch]$Rollback,
    [Parameter(Mandatory = $false)][switch]$ListModes
)

$ErrorActionPreference = "Stop"
$StateFile = Join-Path $env:TEMP "snapvm_prev_display_mode.json"

Add-Type -TypeDefinition @"
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;

public static class SnapDisplayNative {
    public const int ENUM_CURRENT_SETTINGS = -1;
    public const int CDS_UPDATEREGISTRY = 0x01;
    public const int CDS_TEST = 0x02;
    public const int DM_PELSWIDTH = 0x00080000;
    public const int DM_PELSHEIGHT = 0x00100000;
    public const int DM_BITSPERPEL = 0x00040000;
    public const int DM_DISPLAYFREQUENCY = 0x00400000;

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    public struct DEVMODE {
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
        public string dmDeviceName;
        public ushort dmSpecVersion;
        public ushort dmDriverVersion;
        public ushort dmSize;
        public ushort dmDriverExtra;
        public uint dmFields;
        public int dmPositionX;
        public int dmPositionY;
        public uint dmDisplayOrientation;
        public uint dmDisplayFixedOutput;
        public short dmColor;
        public short dmDuplex;
        public short dmYResolution;
        public short dmTTOption;
        public short dmCollate;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)]
        public string dmFormName;
        public ushort dmLogPixels;
        public uint dmBitsPerPel;
        public uint dmPelsWidth;
        public uint dmPelsHeight;
        public uint dmDisplayFlags;
        public uint dmDisplayFrequency;
        public uint dmICMMethod;
        public uint dmICMIntent;
        public uint dmMediaType;
        public uint dmDitherType;
        public uint dmReserved1;
        public uint dmReserved2;
        public uint dmPanningWidth;
        public uint dmPanningHeight;
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    public static extern bool EnumDisplaySettings(string lpszDeviceName, int iModeNum, ref DEVMODE lpDevMode);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    public static extern int ChangeDisplaySettingsEx(string lpszDeviceName, ref DEVMODE lpDevMode, IntPtr hwnd, uint dwflags, IntPtr lParam);

    public static DEVMODE NewDevMode() {
        DEVMODE dm = new DEVMODE();
        dm.dmSize = (ushort)Marshal.SizeOf(typeof(DEVMODE));
        return dm;
    }

    public static string[] ListSupportedModes() {
        var seen = new HashSet<string>();
        var result = new List<string>();
        for (int i = 0; ; i++) {
            DEVMODE dm = NewDevMode();
            if (!EnumDisplaySettings(null, i, ref dm)) break;
            if (dm.dmBitsPerPel < 16) continue;
            string key = String.Format("{0}x{1}@{2}Hz ({3}bpp)", dm.dmPelsWidth, dm.dmPelsHeight, dm.dmDisplayFrequency, dm.dmBitsPerPel);
            if (seen.Add(key)) result.Add(key);
        }
        result.Sort();
        return result.ToArray();
    }

    public static string DescribeResult(int code) {
        switch (code) {
            case 0: return "DISP_CHANGE_SUCCESSFUL (0)";
            case 1: return "DISP_CHANGE_RESTART (1)";
            case -1: return "DISP_CHANGE_FAILED (-1)";
            case -2: return "DISP_CHANGE_BADMODE (-2)";
            case -3: return "DISP_CHANGE_NOTUPDATED (-3)";
            case -4: return "DISP_CHANGE_BADFLAGS (-4)";
            case -5: return "DISP_CHANGE_BADPARAM (-5)";
            default: return "DISP_CHANGE_CODE_" + code;
        }
    }
}
"@

function Get-CurrentMode {
    $dm = [SnapDisplayNative]::NewDevMode()
    if (-not [SnapDisplayNative]::EnumDisplaySettings($null, [SnapDisplayNative]::ENUM_CURRENT_SETTINGS, [ref]$dm)) {
        throw "EnumDisplaySettings(ENUM_CURRENT_SETTINGS) failed."
    }
    return $dm
}

function Apply-Mode([int]$w, [int]$h, [int]$bpp, [int]$hz, [bool]$persist) {
    $dm = [SnapDisplayNative]::NewDevMode()
    $dm.dmPelsWidth = [uint32]$w
    $dm.dmPelsHeight = [uint32]$h
    $dm.dmBitsPerPel = [uint32]$bpp
    $dm.dmDisplayFrequency = [uint32]$hz
    $dm.dmFields = [SnapDisplayNative]::DM_PELSWIDTH -bor [SnapDisplayNative]::DM_PELSHEIGHT -bor [SnapDisplayNative]::DM_BITSPERPEL -bor [SnapDisplayNative]::DM_DISPLAYFREQUENCY

    $testCode = [SnapDisplayNative]::ChangeDisplaySettingsEx($null, [ref]$dm, [IntPtr]::Zero, [uint32][SnapDisplayNative]::CDS_TEST, [IntPtr]::Zero)
    if ($testCode -ne 0) {
        Write-Host "[ERROR] CDS_TEST rejected ${w}x${h}@${hz}Hz: $([SnapDisplayNative]::DescribeResult($testCode))" -ForegroundColor Red
        return $testCode
    }
    $flags = if ($persist) { [uint32][SnapDisplayNative]::CDS_UPDATEREGISTRY } else { [uint32]0 }
    $applyCode = [SnapDisplayNative]::ChangeDisplaySettingsEx($null, [ref]$dm, [IntPtr]::Zero, $flags, [IntPtr]::Zero)
    Write-Host "[INFO] ChangeDisplaySettingsEx(${w}x${h}@${hz}Hz) => $([SnapDisplayNative]::DescribeResult($applyCode))"
    return $applyCode
}

if ($Rollback) {
    if (-not (Test-Path $StateFile)) {
        Write-Host "[ERROR] No saved display mode found at $StateFile" -ForegroundColor Red
        exit 2
    }
    $prev = Get-Content $StateFile -Raw | ConvertFrom-Json
    $rc = Apply-Mode -w ([int]$prev.width) -h ([int]$prev.height) -bpp ([int]$prev.bpp) -hz ([int]$prev.hz) -persist $true
    exit $(if ($rc -eq 0 -or $rc -eq 1) { 0 } else { 1 })
}

$cur = Get-CurrentMode
Write-Host "Current mode: $($cur.dmPelsWidth)x$($cur.dmPelsHeight)@$($cur.dmDisplayFrequency)Hz ($($cur.dmBitsPerPel)bpp)"

if ($ListModes -or $Width -le 0 -or $Height -le 0) {
    Write-Host "=== Supported Display Modes ==="
    [SnapDisplayNative]::ListSupportedModes() | ForEach-Object { Write-Host "  $_" }
    if ($Width -le 0 -or $Height -le 0) {
        Write-Host "`nUsage: .\ULTRA_MODE_WIN10_11.PS1 -Width 2560 -Height 1080 [-RefreshHz 60]"
        exit 0
    }
}

$saved = @{
    width = [int]$cur.dmPelsWidth
    height = [int]$cur.dmPelsHeight
    bpp = [int]$cur.dmBitsPerPel
    hz = [int]$cur.dmDisplayFrequency
}
$saved | ConvertTo-Json | Set-Content -Path $StateFile -Encoding UTF8

$rc = Apply-Mode -w $Width -h $Height -bpp ([int]$cur.dmBitsPerPel) -hz $RefreshHz -persist $true
if ($rc -ne 0 -and $rc -ne 1) {
    exit 1
}

Write-Host "`nPress 'K' within 15 seconds to KEEP ${Width}x${Height}@${RefreshHz}Hz, or wait to AUTO-REVERT..." -ForegroundColor Yellow
$kept = $false
for ($sec = 15; $sec -ge 1; $sec--) {
    Write-Host "`r  Auto-reverting in ${sec}s... " -NoNewline
    if ([Console]::KeyAvailable) {
        $key = [Console]::ReadKey($true)
        if ($key.Key -eq [ConsoleKey]::K) {
            $kept = $true
            break
        }
    }
    Start-Sleep -Seconds 1
}
Write-Host ""
if ($kept) {
    Write-Host "[OK] Kept ${Width}x${Height}@${RefreshHz}Hz. Previous mode saved at $StateFile (run ROLLBACK_DISPLAY_WIN.CMD to restore)." -ForegroundColor Green
    exit 0
}
Write-Host "[REVERT] No confirmation received — restoring $($saved.width)x$($saved.height)@$($saved.hz)Hz..." -ForegroundColor Cyan
$revRc = Apply-Mode -w $saved.width -h $saved.height -bpp $saved.bpp -hz $saved.hz -persist $true
if ($revRc -ne 0 -and $revRc -ne 1) {
    Write-Host "[WARN] Revert returned $([SnapDisplayNative]::DescribeResult($revRc)). Use SnapVM 'Relaunch Safe 2D Boot (-vga std)' if needed." -ForegroundColor Red
    exit 3
}
exit 0
