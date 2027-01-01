# SPDX-License-Identifier: GPL-2.0-only
# SnapVM Studio — Opt-in Windows 7 VMware SVGA (vm3dmp) Ultrawide CustomMode Helper
# Compatible with Windows PowerShell 2.0+ (Windows 7 SP1 out-of-the-box).
#
# Registers 5 16-pixel-aligned ultrawide/phone-ratio modes as null-terminated
# ASCII REG_BINARY "Resolution.N" values after backing up the target registry
# key(s) to C:\SnapVM_Display_Backup\ using reg.exe export.

$ErrorActionPreference = "Stop"

$BackupDir = "C:\SnapVM_Display_Backup"
$TargetModes = @(
    "1280x592",
    "1560x720",
    "1280x544",
    "1680x720",
    "2560x1080"
)

function Test-IsAdministrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object Security.Principal.WindowsPrincipal($identity)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Convert-AsciiNullBytes {
    param([string]$Text)
    $ascii = [Text.Encoding]::ASCII.GetBytes($Text)
    $result = New-Object byte[] ($ascii.Length + 1)
    [Array]::Copy($ascii, 0, $result, 0, $ascii.Length)
    $result[$ascii.Length] = 0
    return $result
}

function Decode-ResolutionValue {
    param($RawValue)
    if ($null -eq $RawValue) { return $null }
    if ($RawValue -is [byte[]]) {
        $text = [Text.Encoding]::ASCII.GetString($RawValue)
        return $text.TrimEnd([char]0).Trim()
    }
    return ([string]$RawValue).TrimEnd([char]0).Trim()
}

function Export-KeyBackup {
    param(
        [string]$RegKeyPath,
        [string]$BackupFilePath
    )
    if (Test-Path $BackupFilePath) {
        Remove-Item -Path $BackupFilePath -Force
    }
    $regOut = & reg.exe export "$RegKeyPath" "$BackupFilePath" /y 2>&1
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0 -or -not (Test-Path $BackupFilePath)) {
        throw "Backup failed for '$RegKeyPath' (reg.exe exit=$exitCode): $regOut"
    }
    $item = Get-Item -Path $BackupFilePath
    if ($item.Length -le 0) {
        throw "Backup file '$BackupFilePath' is empty for '$RegKeyPath'."
    }
    Write-Host "[BACKUP] Saved $RegKeyPath -> $BackupFilePath ($($item.Length) bytes)"
}

function Add-CustomModesToKey {
    param(
        [string]$PsKeyPath,
        [string]$RegKeyPath
    )
    $props = Get-ItemProperty -Path $PsKeyPath
    $existingModes = New-Object System.Collections.ArrayList
    $usedIndices = New-Object System.Collections.ArrayList

    foreach ($prop in $props.PSObject.Properties) {
        if ($prop.Name -match '^Resolution\.(\d+)$') {
            $idx = [int]$matches[1]
            [void]$usedIndices.Add($idx)
            $decoded = Decode-ResolutionValue -RawValue $prop.Value
            if ($decoded) {
                [void]$existingModes.Add($decoded.ToLowerInvariant())
            }
        }
    }

    $nextIndex = 0
    $addedCount = 0
    $skippedCount = 0

    foreach ($mode in $TargetModes) {
        if ($existingModes.Contains($mode.ToLowerInvariant())) {
            Write-Host "[SKIP]   $RegKeyPath already contains $mode"
            $skippedCount++
            continue
        }
        while ($usedIndices.Contains($nextIndex)) {
            $nextIndex++
        }
        $valueName = "Resolution.$nextIndex"
        $bytes = Convert-AsciiNullBytes -Text $mode
        New-ItemProperty -Path $PsKeyPath -Name $valueName -PropertyType Binary -Value $bytes -Force | Out-Null
        [void]$usedIndices.Add($nextIndex)
        [void]$existingModes.Add($mode.ToLowerInvariant())
        Write-Host "[ADD]    $RegKeyPath\$valueName = $mode (REG_BINARY, null-terminated ASCII)"
        $nextIndex++
        $addedCount++
    }

    return @{ Added = $addedCount; Skipped = $skippedCount }
}

if (-not (Test-IsAdministrator)) {
    Write-Host "[ERROR] Administrator privileges are required to modify display registry keys."
    Write-Host "        Run ADD_ULTRAWIDE_WIN7.CMD as Administrator."
    exit 1
}

# 1. Discover active VMware SVGA (vm3dmp / vmx_svga) Video\{GUID}\0000 key(s)
$videoRootPs = "HKLM:\SYSTEM\CurrentControlSet\Control\Video"
$targetKeys = New-Object System.Collections.ArrayList

if (Test-Path $videoRootPs) {
    $guidKeys = Get-ChildItem -Path $videoRootPs -ErrorAction SilentlyContinue
    foreach ($guidKey in $guidKeys) {
        $sub0000Ps = Join-Path $guidKey.PSPath "0000"
        if (-not (Test-Path $sub0000Ps)) { continue }

        $props = Get-ItemProperty -Path $sub0000Ps -ErrorAction SilentlyContinue
        if ($null -eq $props) { continue }

        $driverDesc = [string]$props.DriverDesc
        $devDesc = [string]$props.'Device Description'
        $matchId = [string]$props.MatchingDeviceId
        $service = [string]$props.Service
        $combined = ("$driverDesc $devDesc $matchId $service").ToLowerInvariant()

        if ($combined -like "*vmware svga*" -or $combined -like "*ven_15ad*" -or $combined -like "*vm3dmp*" -or $combined -like "*vmx_svga*") {
            $regPath = "HKLM\SYSTEM\CurrentControlSet\Control\Video\$($guidKey.PSChildName)\0000"
            [void]$targetKeys.Add(@{
                Kind = "video_0000"
                PsPath = $sub0000Ps
                RegPath = $regPath
            })
        }
    }
}

if ($targetKeys.Count -eq 0) {
    Write-Host "[ERROR] No active VMware SVGA (vm3dmp / vmx_svga) adapter key found under:"
    Write-Host "        HKLM\SYSTEM\CurrentControlSet\Control\Video\{GUID}\0000"
    Write-Host "        No registry changes were made."
    exit 2
}

# Also include HKLM\SYSTEM\CurrentControlSet\Services\vm3dmp\Device0 if present
$serviceDev0Ps = "HKLM:\SYSTEM\CurrentControlSet\Services\vm3dmp\Device0"
if (Test-Path $serviceDev0Ps) {
    [void]$targetKeys.Add(@{
        Kind = "service_device0"
        PsPath = $serviceDev0Ps
        RegPath = "HKLM\SYSTEM\CurrentControlSet\Services\vm3dmp\Device0"
    })
}

# 2. Mandatory backup BEFORE any registry edit (abort loudly on any failure)
if (-not (Test-Path $BackupDir)) {
    New-Item -ItemType Directory -Path $BackupDir -Force | Out-Null
}

$manifestLines = New-Object System.Collections.ArrayList
[void]$manifestLines.Add("SnapVM Studio Windows 7 Display Backup")
[void]$manifestLines.Add("Created: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')")
[void]$manifestLines.Add("Note: Restore anytime via RESTORE_WIN7_DISPLAY.CMD or use Safe 2D Boot (-vga std).")

$videoBackupIdx = 0
foreach ($entry in $targetKeys) {
    if ($entry.Kind -eq "video_0000") {
        $fileName = if ($videoBackupIdx -eq 0) { "win7_vm3dmp_video_0000.reg" } else { "win7_vm3dmp_video_0000_$videoBackupIdx.reg" }
        $videoBackupIdx++
    } else {
        $fileName = "win7_vm3dmp_service_device0.reg"
    }
    $backupFile = Join-Path $BackupDir $fileName
    try {
        Export-KeyBackup -RegKeyPath $entry.RegPath -BackupFilePath $backupFile
        [void]$manifestLines.Add("$fileName=$($entry.RegPath)")
    } catch {
        Write-Host "[ABORT] $($_.Exception.Message)"
        Write-Host "[ABORT] No registry modifications were performed."
        exit 3
    }
}

$manifestPath = Join-Path $BackupDir "backup_manifest.txt"
Set-Content -Path $manifestPath -Value $manifestLines -Encoding ASCII

# 3. Register idempotent Resolution.N (REG_BINARY null-terminated ASCII) entries
$totalAdded = 0
$totalSkipped = 0
foreach ($entry in $targetKeys) {
    $res = Add-CustomModesToKey -PsKeyPath $entry.PsPath -RegKeyPath $entry.RegPath
    $totalAdded += $res.Added
    $totalSkipped += $res.Skipped
}

Write-Host ""
Write-Host "==========================================================================="
Write-Host " Windows 7 Ultrawide CustomMode update complete."
Write-Host "   Backup folder : $BackupDir"
Write-Host "   Modes added   : $totalAdded"
Write-Host "   Modes present : $totalSkipped"
Write-Host "   Modes set     : $($TargetModes -join ', ')"
Write-Host ""
Write-Host " Next steps:"
Write-Host "   1. Reboot Windows 7 to reload vm3dmp custom modes."
Write-Host "   2. Open Control Panel -> Display -> Screen Resolution."
Write-Host "   3. To roll back: run RESTORE_WIN7_DISPLAY.CMD as Administrator."
Write-Host "   4. If a mode fails to render: use SnapVM Studio's"
Write-Host "      Relaunch Safe 2D Boot (-vga std) for instant recovery."
Write-Host "==========================================================================="
exit 0
