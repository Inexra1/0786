# Android 10 Init and Device-Service Audit

This is a source-level review of the pinned LineageOS 17.1 device trees. It is not a runtime service inventory: service activation can also come from vendor init imports, proprietary vendor files, framework declarations and property triggers. No service is disabled or removed by this audit.

## Reviewed source revisions

- twolip device tree: `a3bd1bdd89f66571f6872aac23f726ca86e747f3`
- SDM660 common tree: `618ca9102fd2ecb0f8078857dbd838736355720e`

Files reviewed:
- `device/xiaomi/twolip/rootdir/etc/init.device.rc`
- `device/xiaomi/sdm660-common/rootdir/etc/init.target.rc`
- `device/xiaomi/sdm660-common/rootdir/etc/init.qcom.rc`
- `device/xiaomi/sdm660-common/rootdir/etc/init.qcom.usb.rc`
- `device/xiaomi/sdm660-common/rootdir/etc/ueventd.qcom.rc`

## Keep for the first bootable baseline

| Area | Evidence in init configuration | Decision |
|---|---|---|
| Filesystem and swap | `init.target.rc` waits for boot device, runs `mount_all` and `swapon_all` using vendor fstab | KEEP; boot-critical |
| Secure hardware | QSEECom daemon and secure device-node permissions | KEEP; keymaster/DRM/security dependencies must be traced |
| Thermal and power | thermal-engine service; battery charging and thermal sysfs permissions in device init | KEEP; safety and charging behaviour |
| Modem and telephony | IMS QMI/data services, modem storage/RFS services, IPA setup and radio device nodes | KEEP until full dependency closure and call/SMS/data tests |
| Wi-Fi and Bluetooth | WLAN module load, Bluetooth sysfs and device-node permissions | KEEP |
| Camera and flash | camera sensor/flash permissions, camera face-unlock property bridge, camera/media device-node permissions | KEEP; do not confuse camera app removal with HAL removal |
| Sensors and DSP | ADSP/CDSP/SLPI boot actions, FastRPC services, sensor persistence permissions | KEEP pending hardware tests |
| USB and ADB | configfs gadget setup, ADB functionfs, USB composition service and property triggers | KEEP; essential recovery/debug path |
| Display/GPU | KGSL/genlock permissions, backlight permissions and sync/debug nodes | KEEP; validate exact runtime nodes |
| Fingerprint and lights | fingerprint calibration ownership, LED and biometric-related nodes | KEEP |

## Candidate review only — not approved for removal

- Optional USB gadget functions and diagnostic compositions: inspect the exact product use cases and vendor dependencies before changing.
- Debugfs mounts and diagnostic permissions: review security exposure and build-type behaviour; do not remove blindly because vendor init scripts may depend on them.
- Disabled services declared in init files: determine whether a property trigger or another init import starts them before considering removal.
- Optional peripheral features such as IR, FM, ANT+, Wi-Fi Display and tether offload: keep the current device-tree configuration for the first boot; review one feature at a time after successful baseline tests.

## Important observations

1. `init.target.rc` contains boot sequencing, fstab mounting, swap setup, DSP setup, WLAN module loading, USB properties and active vendor services. Treat it as hardware-enablement logic, not a cosmetic service list.
2. `init.qcom.rc` imports the USB, target and device init files. It also establishes memory cgroup behaviour and permissions for modem, Bluetooth, sensors and display-related interfaces.
3. `init.qcom.usb.rc` defines charger-mode and normal USB gadget configuration. ADB and MTP behaviour must be preserved in the baseline.
4. `init.device.rc` includes device-specific camera, flash, fingerprint, IR, LED, battery and thermal permissions, plus persistent fingerprint data handling.
5. `ueventd.qcom.rc` grants access to Qualcomm camera, GPU, audio, modem, secure-hardware and WLAN device nodes. These permissions are part of the HAL/vendor compatibility contract.
6. The source files alone do not reveal every proprietary init fragment shipped in a donor vendor image. The complete imported init graph must be inspected after branch-matched vendor inputs are available.

## Next validation gate

After a complete Android 10 source sync and valid branch-matched vendor extraction:

- enumerate all init imports from system, vendor and ODM;
- enumerate every active `service` stanza and property-triggered start;
- resolve each service executable and its package/module owner;
- inspect SELinux domains and service contexts;
- compare against the resolved product package list;
- only then propose optional removals, one at a time, with a rollback path.

**No init service, hardware permission, kernel setting or package was removed or disabled as part of this audit.**
