@echo off
setlocal EnableExtensions
title Novamp device baseline capture

rem Read-only ADB collection. All files are written on this Windows PC.
rem This script does not use root, reboot, flash, wipe, or write to the phone.

where adb >nul 2>&1
if errorlevel 1 (
  echo [ERROR] adb.exe was not found on PATH.
  echo Add Android platform-tools to PATH, then open a new CMD window.
  echo Example:
  echo   set "PATH=%%PATH%%;C:\Android\platform-tools"
  exit /b 1
)

for /f "delims=" %%S in ('adb get-state 2^>nul') do set "ADB_STATE=%%S"
if not "%ADB_STATE%"=="device" (
  echo [ERROR] No authorized ADB device is available.
  echo Check USB debugging, the phone's authorization prompt, cable, and:
  adb devices -l
  exit /b 2
)

set "ROOT=%~dp0.."
for %%I in ("%ROOT%") do set "ROOT=%%~fI"
set "OUT=%ROOT%\device-baselines"
if not exist "%OUT%" mkdir "%OUT%"
if errorlevel 1 (
  echo [ERROR] Could not create "%OUT%".
  exit /b 3
)

set "STAMP=%DATE%_%TIME%"
set "STAMP=%STAMP:/=-%"
set "STAMP=%STAMP:\=-%"
set "STAMP=%STAMP::=-%"
set "STAMP=%STAMP:.=-%"
set "STAMP=%STAMP:,=-%"
set "STAMP=%STAMP: =_%"
set "DEST=%OUT%\tulip-%STAMP%"
if exist "%DEST%" set "DEST=%DEST%-%RANDOM%"
mkdir "%DEST%"
if errorlevel 1 (
  echo [ERROR] Could not create output folder.
  exit /b 4
)

echo.
echo Novamp read-only device baseline
echo Output: "%DEST%"
echo.

call :capture "device-state.txt" "adb get-state"
call :capture "build-properties.txt" "adb shell getprop"
call :capture "kernel.txt" "adb shell uname -a"
call :capture "cpuinfo.txt" "adb shell cat /proc/cpuinfo"
call :capture "meminfo.txt" "adb shell cat /proc/meminfo"
call :capture "vmstat.txt" "adb shell cat /proc/vmstat"
call :capture "swaps.txt" "adb shell cat /proc/swaps"
call :capture "partitions.txt" "adb shell cat /proc/partitions"
call :capture "mounts.txt" "adb shell cat /proc/mounts"
call :capture "disk-usage.txt" "adb shell df -h"
call :capture "processes.txt" "adb shell ps -A"
call :capture "memory-dumpsys.txt" "adb shell dumpsys meminfo"
call :capture "activity-processes.txt" "adb shell dumpsys activity processes"
call :capture "battery.txt" "adb shell dumpsys battery"
call :capture "thermal-service.txt" "adb shell dumpsys thermalservice"
call :capture "selinux.txt" "adb shell getenforce"
call :capture "block-devices.txt" "adb shell ls -l /sys/block"
call :capture "partition-by-name.txt" "adb shell ls -l /dev/block/by-name"
call :capture "memory-pressure.txt" "adb shell cat /proc/pressure/memory"
call :capture "kernel-cmdline.txt" "adb shell cat /proc/cmdline"
call :capture "zram.txt" "adb shell cat /proc/swaps"

echo.
echo [DONE] Capture finished. Review files before sharing them.
echo Note: build-properties.txt and other logs may contain device identifiers.
echo Raw captures are intended to stay local and are ignored by Git.
echo.
exit /b 0

:capture
echo [CAPTURE] %~1
%~2 > "%DEST%\%~1" 2>&1
if errorlevel 1 echo [WARN] Command returned an error; see "%DEST%\%~1".
exit /b 0
