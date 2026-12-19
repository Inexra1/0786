# Phase 2.5 — Device Baseline Results

Do not commit raw diagnostic logs. Keep them locally and share only the minimum relevant excerpts after reviewing them for identifiers.

## Device and capture context

| Field | Capture A | Capture B |
|---|---|---|
| Date/time | | |
| ROM/build | | |
| Android version / SDK | | |
| Kernel release | | |
| Time since boot | | |
| Wi-Fi state | | |
| Screen state | | |
| Charger connected | | |
| User apps opened since boot | | |
| Ambient / device temperature context | | |

Capture A should be taken after 5–10 minutes of settling after boot. Capture B should be taken after a further 10 minutes idle under the same conditions.

## Memory

| Metric | Capture A | Capture B | Notes |
|---|---:|---:|---|
| MemTotal (kB) | | | Kernel-visible RAM |
| MemAvailable (kB) | | | Primary available-memory indicator |
| MemFree (kB) | | | Not a standalone measure of usable RAM |
| Buffers + Cached (kB) | | | Reclaimability varies |
| SwapTotal / SwapFree (kB) | | | From proc/meminfo |
| ZRAM configured size | | | Not equal to RAM consumed |
| ZRAM current usage | | | Interpret mm_stat fields carefully |
| dumpsys meminfo summary | | | Snapshot only |

## Kernel and platform

| Check | Result | Evidence / notes |
|---|---|---|
| CPU architecture / Features | | |
| Kernel config exposed? | | |
| CONFIG_ANDROID_LOW_MEMORY_KILLER | | |
| CONFIG_MEMCG | | |
| CONFIG_MEMCG_SWAP | | |
| CONFIG_PSI | | |
| ZRAM enabled | | |
| SELinux mode | | |
| Firmware/build fingerprint | | |
| Product / board identifiers | | |

A missing proc/config.gz means the configuration is unknown, not disabled.

## Storage and partitions

Record the reported block-device sizes and partition symlinks. Do not infer permission to resize, erase, or flash anything from these measurements.

| Partition / mount | Reported size | Filesystem / mount | Notes |
|---|---:|---|---|
| boot | | | |
| recovery | | | |
| system | | | |
| vendor | | | |
| userdata / data | | | |
| microSD | | | |

## Interpretation and decision

- [ ] Both captures were taken under comparable idle conditions.
- [ ] Raw logs were reviewed for personal/device identifiers before sharing.
- [ ] MemTotal and MemAvailable were recorded from the same capture.
- [ ] ZRAM configured size was not mistaken for physical RAM.
- [ ] Kernel options were marked unknown when not exposed.
- [ ] No changes were made to the phone during capture.

### Findings

**Measured idle memory range:**

**Kernel memory-management constraints:**

**Storage / partition observations:**

**Missing or permission-denied data:**

**Questions requiring source-code research:**

**Decision:** Do not authorize ROM build or flashing solely from this report. Review the results and recovery/backup plan separately.
