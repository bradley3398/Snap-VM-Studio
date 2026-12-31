<#
SnapVM Studio — Windows 7 (vm_15 / vmvga.vgpu=9) Read-Only Mode Probe & Opt-In Manual Experiment
License: GPL-2.0-only (zero external dependencies; PowerShell 2.0+ / Win32 user32.dll).

IMPORTANT:
  - DEFAULT BEHAVIOR IS STRICTLY READ-ONLY (zero registry edits, zero mode changes, zero boot edits).
  - Recommended Win7 default: 16:9 / 16:10 guest resolution + SnapVM FIT_ASPECT or STRETCH_FILL.
  - BEFORE attempting ANY manual registry CustomMode experiment, CREATE A VM SNAPSHOT / DISK BACKUP!
  - Opt-in manual test mode (-TestWidth W -TestHeight H) runs ChangeDisplaySettingsEx(CDS_TEST) first,
    prints the exact Win32 DISP_CHANGE_* error code on failure, and auto-reverts in 15 seconds if unconfirmed.
#>
param(
    [Parameter(Mandatory = $false)][int]$TestWidth = 0,
    [Parameter(Mandatory = $false)][int]$TestHeight = 0,
    [Parameter(Mandatory = $false)][int]$TestHz = 60,
    [Parameter(Mandatory = $false)][string]$ReportPath = ""
)

$ErrorActionPreference = "Continue"
if ([string]::IsNullOrEmpty($ReportPath)) {
    $ReportPath = Join-Path $env:TEMP "snapvm_win7_display_modes.txt"
}

Add-Type -TypeDefinition @"
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;

public static class SnapWin7DisplayProbe {
    public const int ENUM_CURRENT_SETTINGS = -1;
    public const uint CDS_TEST = 0x02;
    public const uint CDS_UPDATEREGISTRY = 0x01;
    public const uint DM_PELSWIDTH = 0x00080000;
    public const uint DM_PELSHEIGHT = 0x00100000;
    public const uint DM_BITSPERPEL = 0x00040000;
    public const uint DM_DISPLAYFREQUENCY = 0x00400000;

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

    public static string[] EnumerateModes() {
        List<string> outList = new List<string>();
        HashSet<string> seen = new HashSet<string>();
        for (int i = 0; ; i++) {
            DEVMODE dm = NewDevMode();
            if (!EnumDisplaySettings(null, i, ref dm)) break;
            string line = String.Format("{0}x{1} @ {2}Hz ({3}bpp)", dm.dmPelsWidth, dm.dmPelsHeight, dm.dmDisplayFrequency, dm.dmBitsPerPel);
            if (seen.Add(line)) outList.Add(line);
        }
        outList.Sort();
        return outList.ToArray();
    }
}
"@

$lines = New-Object System.Collections.Generic.List[string]
$lines.Add("=== SnapVM Studio Windows 7 Display Mode Probe (READ-ONLY) ===")
$lines.Add("Recommended Win7 default: 16:9 / 16:10 + SnapVM FIT_ASPECT or STRETCH_FILL")
$lines.Add("Backup reminder: Create a VM snapshot/backup BEFORE any manual registry CustomMode experiment.")
$lines.Add("")
$lines.Add("--- Win32_VideoController ---")
try {
    Get-WmiObject -Class Win32_VideoController | ForEach-Object {
        $lines.Add("Name=$($_.Name) | DriverVersion=$($_.DriverVersion) | Current=$($_.CurrentHorizontalResolution)x$($_.CurrentVerticalResolution) | AdapterRAM=$($_.AdapterRAM)")
    }
} catch {
    $lines.Add("Win32_VideoController query error: $($_.Exception.Message)")
}

$cur = [SnapWin7DisplayProbe]::NewDevMode()
$hasCur = [SnapWin7DisplayProbe]::EnumDisplaySettings($null, [SnapWin7DisplayProbe]::ENUM_CURRENT_SETTINGS, [ref]$cur)
$lines.Add("")
if ($hasCur) {
    $lines.Add("Current EnumDisplaySettings Mode: $($cur.dmPelsWidth)x$($cur.dmPelsHeight) @ $($cur.dmDisplayFrequency)Hz ($($cur.dmBitsPerPel)bpp)")
} else {
    $lines.Add("ERROR: EnumDisplaySettings(ENUM_CURRENT_SETTINGS) returned false.")
}
$lines.Add("")
$lines.Add("--- Enumerated Modes ---")
$modes = [SnapWin7DisplayProbe]::EnumerateModes()
foreach ($m in $modes) {
    $lines.Add("  $m")
}
$lines.Add("Total unique modes reported: $($modes.Length)")

$lines | Set-Content -Path $ReportPath -Encoding UTF8
$lines | ForEach-Object { Write-Host $_ }
Write-Host ""
Write-Host "Report saved to: $ReportPath" -ForegroundColor Green

# Opt-in manual-only experiment (NEVER runs automatically)
if ($TestWidth -le 0 -or $TestHeight -le 0) {
    Write-Host "`n[READ-ONLY COMPLETE] No display or registry settings were modified."
    Write-Host "To run a temporary manual test (CDS_TEST + 15s auto-revert):"
    Write-Host "  .\PROBE_MODES_WIN7.PS1 -TestWidth 1560 -TestHeight 720 -TestHz 60"
    exit 0
}

if (-not $hasCur) {
    Write-Host "[ERROR] Cannot safely test-apply without reading current mode first." -ForegroundColor Red
    exit 2
}

Write-Host "`n=== OPT-IN MANUAL EXPERIMENT: ${TestWidth}x${TestHeight}@${TestHz}Hz ===" -ForegroundColor Yellow
Write-Host "Safety note: Create a VM snapshot/backup before any manual registry CustomMode edits."
$testDm = [SnapWin7DisplayProbe]::NewDevMode()
$testDm.dmPelsWidth = [uint32]$TestWidth
$testDm.dmPelsHeight = [uint32]$TestHeight
$testDm.dmBitsPerPel = $cur.dmBitsPerPel
$testDm.dmDisplayFrequency = [uint32]$TestHz
$testDm.dmFields = [SnapWin7DisplayProbe]::DM_PELSWIDTH -bor [SnapWin7DisplayProbe]::DM_PELSHEIGHT -bor [SnapWin7DisplayProbe]::DM_BITSPERPEL -bor [SnapWin7DisplayProbe]::DM_DISPLAYFREQUENCY

$testRc = [SnapWin7DisplayProbe]::ChangeDisplaySettingsEx($null, [ref]$testDm, [IntPtr]::Zero, [SnapWin7DisplayProbe]::CDS_TEST, [IntPtr]::Zero)
Write-Host "[CDS_TEST] ${TestWidth}x${TestHeight}@${TestHz}Hz => $([SnapWin7DisplayProbe]::DescribeResult($testRc))"
if ($testRc -ne 0) {
    Write-Host "[STOP] Driver rejected mode during CDS_TEST. Zero changes applied." -ForegroundColor Red
    exit 1
}

# Save current mode for recovery
$prevFile = Join-Path $env:TEMP "snapvm_prev_display_mode.json"
"{`"width`":$($cur.dmPelsWidth),`"height`":$($cur.dmPelsHeight),`"bpp`":$($cur.dmBitsPerPel),`"hz`":$($cur.dmDisplayFrequency)}" | Set-Content -Path $prevFile -Encoding UTF8

# Temporary session apply (flags = 0 -> does NOT persist across reboot!)
$applyRc = [SnapWin7DisplayProbe]::ChangeDisplaySettingsEx($null, [ref]$testDm, [IntPtr]::Zero, 0, [IntPtr]::Zero)
Write-Host "[APPLY-TEMP] ${TestWidth}x${TestHeight}@${TestHz}Hz => $([SnapWin7DisplayProbe]::DescribeResult($applyRc))"
if ($applyRc -ne 0 -and $applyRc -ne 1) {
    exit 1
}

Write-Host "Press 'K' within 15 seconds to confirm it renders cleanly (still temporary until reboot), or wait to AUTO-REVERT..." -ForegroundColor Yellow
$confirmed = $false
for ($sec = 15; $sec -ge 1; $sec--) {
    Write-Host "`r  Auto-reverting in ${sec}s... " -NoNewline
    if ([Console]::KeyAvailable) {
        $k = [Console]::ReadKey($true)
        if ($k.Key -eq [ConsoleKey]::K) {
            $confirmed = $true
            break
        }
    }
    Start-Sleep -Seconds 1
}
Write-Host ""
if ($confirmed) {
    Write-Host "[OK] Manual test confirmed (non-persistent; rebooting returns to driver default)." -ForegroundColor Green
    exit 0
}

Write-Host "[REVERT] Auto-reverting to $($cur.dmPelsWidth)x$($cur.dmPelsHeight)@$($cur.dmDisplayFrequency)Hz..." -ForegroundColor Cyan
$revDm = [SnapWin7DisplayProbe]::NewDevMode()
$revDm.dmPelsWidth = $cur.dmPelsWidth
$revDm.dmPelsHeight = $cur.dmPelsHeight
$revDm.dmBitsPerPel = $cur.dmBitsPerPel
$revDm.dmDisplayFrequency = $cur.dmDisplayFrequency
$revDm.dmFields = [SnapWin7DisplayProbe]::DM_PELSWIDTH -bor [SnapWin7DisplayProbe]::DM_PELSHEIGHT -bor [SnapWin7DisplayProbe]::DM_BITSPERPEL -bor [SnapWin7DisplayProbe]::DM_DISPLAYFREQUENCY
$revRc = [SnapWin7DisplayProbe]::ChangeDisplaySettingsEx($null, [ref]$revDm, [IntPtr]::Zero, 0, [IntPtr]::Zero)
Write-Host "[REVERT] => $([SnapWin7DisplayProbe]::DescribeResult($revRc))"
if ($revRc -ne 0 -and $revRc -ne 1) {
    Write-Host "[WARN] Use SnapVM 'Relaunch Safe 2D Boot (-vga std)' to recover." -ForegroundColor Red
    exit 3
}
exit 0
