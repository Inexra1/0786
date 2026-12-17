#!/usr/bin/env bash
set -u

# Novamp Phase 2.5: read-only ADB baseline capture.
# All output is written on the HOST computer. No phone-side writes are issued.

if ! command -v adb >/dev/null 2>&1; then
  echo "ERROR: adb not found. Install Android Platform Tools first." >&2
  exit 1
fi

STATE="$(adb get-state 2>/dev/null || true)"
if [ "$STATE" != "device" ]; then
  echo "ERROR: No authorized ADB device. Connect the phone and accept its USB debugging prompt." >&2
  adb devices -l
  exit 1
fi

STAMP="$(date +%Y%m%d-%H%M%S)"
OUT="device-baselines/tulip-$STAMP"
mkdir -p "$OUT"

capture() {
  local name="$1"
  shift
  {
    echo "# Command: adb shell $*"
    echo "# Captured: $(date -Is 2>/dev/null || date)"
    adb shell "$@" </dev/null 2>&1
    echo
  } > "$OUT/$name.txt"
}

# adb shell joins remote arguments into a command string. Quote the complete
# script explicitly so sh -c receives it as exactly one argument.
capture_script() {
  local name="$1"
  local script="$2"
  local quoted
  quoted="$(printf "'%s'" "$(printf "%s" "$script" | sed "s/'/'\\\\''/g")")"
  {
    echo "# Command: adb shell sh -c <quoted script>"
    echo "# Captured: $(date -Is 2>/dev/null || date)"
    adb shell "sh -c $quoted" </dev/null 2>&1
    echo
  } > "$OUT/$name.txt"
}

{
  echo "Novamp OS — Phase 2.5 read-only baseline"
  echo "Host capture time: $(date -Is 2>/dev/null || date)"
  echo "ADB device: authorized device connected (serial intentionally not recorded)"
  echo
  echo "No device writes are performed by this script."
} > "$OUT/README.txt"

capture_script "build-properties" 'for p in ro.build.fingerprint ro.build.version.release ro.build.version.sdk ro.build.version.security_patch ro.product.device ro.product.model ro.product.board ro.board.platform ro.boot.hardware ro.hardware ro.build.type ro.build.tags; do echo "== $p =="; getprop "$p"; done'
capture "kernel-release" uname -a
capture_script "cpuinfo" 'grep -E "^(processor|BogoMIPS|Features|CPU implementer|CPU architecture|CPU variant|CPU part|CPU revision|Hardware)" /proc/cpuinfo'
capture "meminfo" cat /proc/meminfo
capture "vmstat" cat /proc/vmstat
capture "swaps" cat /proc/swaps
capture_script "zoneinfo-summary" "grep -E '^(Node|  zone|    pages free|    min|    low|    high)' /proc/zoneinfo"
capture "proc-partitions" cat /proc/partitions
capture "mounts" cat /proc/mounts
capture "disk-free" df -h
capture_script "zram-blocks" 'ls -l /sys/block/zram* 2>&1'
capture_script "zram-sysfs" 'for d in /sys/block/zram*; do [ -d "$d" ] || continue; echo "== $d =="; for f in disksize comp_algorithm mm_stat mem_limit backing_dev; do [ -r "$d/$f" ] && { echo "-- $f --"; cat "$d/$f"; }; done; done'
capture_script "partition-by-name" 'ls -l /dev/block/by-name /dev/block/bootdevice/by-name 2>&1'
capture_script "kernel-config" "if [ -r /proc/config.gz ]; then cat /proc/config.gz | gzip -dc; else echo \"/proc/config.gz unavailable or unreadable\"; fi"
capture "dumpsys-meminfo" dumpsys meminfo
capture "activity-processes" dumpsys activity processes
capture "battery" dumpsys battery
capture "thermal-service" dumpsys thermalservice
capture "getenforce" getenforce
capture "pressure" cat /proc/pressure/memory
capture_script "lowmemorykiller-params" 'for f in /sys/module/lowmemorykiller/parameters/*; do [ -r "$f" ] && { echo "== $f =="; cat "$f"; }; done'
capture_script "vm-tunables" 'for f in /proc/sys/vm/swappiness /proc/sys/vm/page-cluster /proc/sys/vm/overcommit_memory; do [ -r "$f" ] && { echo "== $f =="; cat "$f"; }; done'
capture "process-list" ps -A
capture_script "cpu-governors" 'for f in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do [ -r "$f" ] && { echo "== $f =="; cat "$f"; }; done'
capture_script "thermal-zones" 'for d in /sys/class/thermal/thermal_zone*; do [ -d "$d" ] || continue; echo "== $d =="; for f in type temp mode; do [ -r "$d/$f" ] && { echo "-- $f --"; cat "$d/$f"; }; done; done'
capture_script "hardware-hints" 'for f in /sys/class/graphics/fb0/name /sys/class/touchscreen/touchscreen0/name /sys/bus/i2c/devices/*/name; do [ -r "$f" ] && { echo "== $f =="; cat "$f"; }; done'

echo "Capture complete: $OUT"
echo "Review all files before sharing. They may contain device identifiers and installed package details."
