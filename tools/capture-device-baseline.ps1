# Novamp OS — read-only ADB baseline capture for Windows PowerShell 5.1+
# All files are written on the HOST. No phone-side writes, reboot, flash, or root are used.

$ErrorActionPreference = "Stop"

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
    Write-Error "adb was not found. Install Android SDK Platform-Tools and add its folder to PATH."
    exit 1
}

$state = (& adb get-state 2>$null | Out-String).Trim()
if ($state -ne "device") {
    Write-Host "No authorized ADB device. Connect the phone, enable USB debugging, and approve this trusted computer."
    & adb devices -l
    exit 1
}

$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$outDir = Join-Path "device-baselines" "tulip-$stamp"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

function Save-AdbCapture {
    param(
        [Parameter(Mandatory=$true)][string]$Name,
        [Parameter(Mandatory=$true)][string]$Command
    )
    $lines = @(
        "# Command: adb shell $Command"
        "# Captured: $(Get-Date -Format o)"
    )
    try {
        $result = & adb shell $Command 2>&1
        $lines += ($result | ForEach-Object { "$_" })
    } catch {
        $lines += "CAPTURE ERROR: $($_.Exception.Message)"
    }
    $lines += ""
    $lines | Set-Content -LiteralPath (Join-Path $outDir "$Name.txt") -Encoding UTF8
}

@(
    "Novamp OS — Windows read-only ADB baseline"
    "Host capture time: $(Get-Date -Format o)"
    "ADB device: authorized device connected (serial intentionally not recorded)"
    ""
    "No device writes are performed by this script."
) | Set-Content -LiteralPath (Join-Path $outDir "README.txt") -Encoding UTF8

Save-AdbCapture "build-properties" 'for p in ro.build.fingerprint ro.build.version.release ro.build.version.sdk ro.build.version.security_patch ro.product.device ro.product.model ro.product.board ro.board.platform ro.boot.hardware ro.hardware ro.build.type ro.build.tags; do echo "== $p =="; getprop "$p"; done'
Save-AdbCapture "kernel-release" "uname -a"
Save-AdbCapture "cpuinfo" 'grep -E "^(processor|BogoMIPS|Features|CPU implementer|CPU architecture|CPU variant|CPU part|CPU revision|Hardware)" /proc/cpuinfo'
Save-AdbCapture "meminfo" "cat /proc/meminfo"
Save-AdbCapture "vmstat" "cat /proc/vmstat"
Save-AdbCapture "swaps" "cat /proc/swaps"
Save-AdbCapture "zoneinfo-summary" "grep -E '^(Node|  zone|    pages free|    min|    low|    high)' /proc/zoneinfo"
Save-AdbCapture "proc-partitions" "cat /proc/partitions"
Save-AdbCapture "mounts" "cat /proc/mounts"
Save-AdbCapture "disk-free" "df -h"
Save-AdbCapture "zram-blocks" "ls -l /sys/block/zram* 2>&1"
Save-AdbCapture "zram-sysfs" 'for d in /sys/block/zram*; do [ -d "$d" ] || continue; echo "== $d =="; for f in disksize comp_algorithm mm_stat mem_limit backing_dev; do [ -r "$d/$f" ] && { echo "-- $f --"; cat "$d/$f"; }; done; done'
Save-AdbCapture "partition-by-name" "ls -l /dev/block/by-name /dev/block/bootdevice/by-name 2>&1"
Save-AdbCapture "kernel-config" 'if [ -r /proc/config.gz ]; then cat /proc/config.gz | gzip -dc; else echo "/proc/config.gz unavailable or unreadable"; fi'
Save-AdbCapture "dumpsys-meminfo" "dumpsys meminfo"
Save-AdbCapture "activity-processes" "dumpsys activity processes"
Save-AdbCapture "battery" "dumpsys battery"
Save-AdbCapture "thermal-service" "dumpsys thermalservice"
Save-AdbCapture "getenforce" "getenforce"
Save-AdbCapture "pressure" "cat /proc/pressure/memory"
Save-AdbCapture "lowmemorykiller-params" 'for f in /sys/module/lowmemorykiller/parameters/*; do [ -r "$f" ] && { echo "== $f =="; cat "$f"; }; done'
Save-AdbCapture "vm-tunables" 'for f in /proc/sys/vm/swappiness /proc/sys/vm/page-cluster /proc/sys/vm/overcommit_memory; do [ -r "$f" ] && { echo "== $f =="; cat "$f"; }; done'
Save-AdbCapture "process-list" "ps -A"
Save-AdbCapture "cpu-governors" 'for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do [ -r "$f" ] && { echo "== $f =="; cat "$f"; }; done'
Save-AdbCapture "thermal-zones" 'for d in /sys/class/thermal/thermal_zone*; do [ -d "$d" ] || continue; echo "== $d =="; for f in type temp mode; do [ -r "$d/$f" ] && { echo "-- $f --"; cat "$d/$f"; }; done; done'
Save-AdbCapture "hardware-hints" 'for f in /sys/class/graphics/fb0/name /sys/class/touchscreen/touchscreen0/name /sys/bus/i2c/devices/*/name; do [ -r "$f" ] && { echo "== $f =="; cat "$f"; }; done'

Write-Host ""
Write-Host "Capture complete: $outDir"
Write-Host "Review all files for identifiers and installed-app details before sharing."
Write-Host "Raw device-baselines output is ignored by Git by default."
