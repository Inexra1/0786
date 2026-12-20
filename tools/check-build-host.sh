#!/usr/bin/env bash
# Read-only preflight for a prospective LineageOS 17.1 / Novamp build host.
# This reports host suitability; it does not install packages or start a build.
set -uo pipefail

MIN_RAM_KIB=$((16 * 1024 * 1024))
MIN_DISK_KIB=$((200 * 1024 * 1024))
ROOT_PATH="${1:-$PWD}"
failures=0
warnings=0

pass() { printf '[PASS] %s\n' "$1"; }
warn() { printf '[WARN] %s\n' "$1"; warnings=$((warnings + 1)); }
fail() { printf '[FAIL] %s\n' "$1"; failures=$((failures + 1)); }

printf 'Novamp Android 10 build-host preflight\n'
printf 'Target path: %s\n\n' "$ROOT_PATH"

if [[ "$(uname -s 2>/dev/null)" == Linux ]]; then
    pass "Linux host"
else
    fail "Linux host required (this script is intended for Linux)"
fi

arch="$(uname -m 2>/dev/null || printf unknown)"
if [[ "$arch" == x86_64 ]]; then
    pass "x86_64 architecture"
else
    fail "x86_64 architecture required; detected: $arch"
fi

if [[ -r /proc/meminfo ]]; then
    mem_kib="$(awk '/^MemTotal:/ {print $2; exit}' /proc/meminfo)"
    swap_kib="$(awk '/^SwapTotal:/ {print $2; exit}' /proc/meminfo)"
    if [[ "${mem_kib:-0}" =~ ^[0-9]+$ ]]; then
        printf 'RAM: %.1f GiB\n' "$(awk -v k="$mem_kib" 'BEGIN {print k/1048576}')"
        if (( mem_kib >= MIN_RAM_KIB )); then
            pass "RAM meets the 16 GiB planning baseline"
        else
            warn "RAM is below the 16 GiB planning baseline; full builds may fail or be very slow"
        fi
    else
        warn "Could not parse physical RAM from /proc/meminfo"
    fi
    if [[ "${swap_kib:-}" =~ ^[0-9]+$ ]]; then
        printf 'Swap: %.1f GiB\n' "$(awk -v k="$swap_kib" 'BEGIN {print k/1048576}')"
    fi
else
    warn "RAM information unavailable (/proc/meminfo missing)"
fi

if command -v df >/dev/null 2>&1 && [[ -d "$ROOT_PATH" ]]; then
    disk_kib="$(df -Pk "$ROOT_PATH" 2>/dev/null | awk 'NR==2 {print $4}')"
    if [[ "${disk_kib:-}" =~ ^[0-9]+$ ]]; then
        printf 'Free space at target: %.1f GiB\n' "$(awk -v k="$disk_kib" 'BEGIN {print k/1048576}')"
        if (( disk_kib >= MIN_DISK_KIB )); then
            pass "Free disk meets the 200 GiB planning baseline"
        else
            warn "Free disk is below the 200 GiB planning baseline"
        fi
    else
        warn "Could not determine free space for target path"
    fi
else
    warn "Target path is missing or df is unavailable"
fi

if [[ -r /etc/os-release ]]; then
    . /etc/os-release
    printf 'Distribution: %s\n' "${PRETTY_NAME:-unknown}"
    case "${ID:-}" in
        ubuntu)
            pass "Ubuntu distribution detected"
            ;;
        *)
            warn "Ubuntu 20.04 is the documented starting environment; confirm compatibility for this distribution"
            ;;
    esac
else
    warn "Distribution metadata unavailable"
fi

for tool in git python3 curl unzip zip make gcc g++ patchelf repo; do
    if command -v "$tool" >/dev/null 2>&1; then
        pass "$tool found"
    else
        warn "$tool not found on PATH"
    fi
done

if command -v java >/dev/null 2>&1; then
    printf 'System Java: '
    java -version 2>&1 | head -n 1
    warn "System Java is informational only; verify the branch-provided JDK after sourcing build/envsetup.sh"
else
    warn "System Java not found; verify the source tree's bundled JDK after sync"
fi

if command -v clang >/dev/null 2>&1; then
    printf 'Host Clang: '
    clang --version 2>/dev/null | head -n 1
    warn "Host Clang is informational; the Android source manifest supplies its own Clang prebuilts"
else
    warn "Host Clang not found; verify the source tree's bundled Clang after sync"
fi

printf '\nSummary: %d failure(s), %d warning(s).\n' "$failures" "$warnings"
if (( failures > 0 )); then
    printf 'Host does not meet the basic platform requirements. No changes were made.\n'
    exit 2
fi
if (( warnings > 0 )); then
    printf 'Review warnings and resolve branch-specific dependencies before syncing/building. No changes were made.\n'
else
    printf 'Basic host checks passed. This is not a build-readiness or ROM-build result. No changes were made.\n'
fi
