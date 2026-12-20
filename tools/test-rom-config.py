#!/usr/bin/env python3
"""Static contract checks for Novamp OS Android 10 source/product scaffolding.

These checks validate repository configuration only. They do not invoke the
Android build system, resolve Repo projects, validate proprietary blobs, or
prove that a ROM can be compiled or booted.
"""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "manifests/novamp-twolip-android10.xml"
PRODUCTS = ROOT / "vendor/novamp/AndroidProducts.mk"
PRODUCT = ROOT / "vendor/novamp/novamp_twolip.mk"
README = ROOT / "vendor/novamp/README.md"
DEVICE_AUDIT = ROOT / "docs/DEVICE-TREE-AUDIT.md"
PACKAGE_MATRIX = ROOT / "docs/BASELINE-PACKAGE-DEPENDENCY-MATRIX.md"
INIT_AUDIT = ROOT / "docs/INIT-SERVICE-AUDIT.md"

EXPECTED = {
    "device/xiaomi/twolip": (
        "LineageOS/android_device_xiaomi_twolip",
        "a3bd1bdd89f66571f6872aac23f726ca86e747f3",
    ),
    "device/xiaomi/sdm660-common": (
        "LineageOS/android_device_xiaomi_sdm660-common",
        "618ca9102fd2ecb0f8078857dbd838736355720e",
    ),
    "kernel/xiaomi/sdm660": (
        "LineageOS/android_kernel_xiaomi_sdm660",
        "b36049da719928cadda6f06f7f128c1e93f2df05",
    ),
}


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def main() -> None:
    if not all(path.is_file() for path in (MANIFEST, PRODUCTS, PRODUCT, README, DEVICE_AUDIT, PACKAGE_MATRIX, INIT_AUDIT)):
        fail("one or more required Novamp ROM configuration files are missing")

    try:
        root = ET.parse(MANIFEST).getroot()
    except ET.ParseError as exc:
        fail(f"local manifest is not valid XML: {exc}")

    if root.tag != "manifest":
        fail("local manifest root element must be <manifest>")

    projects = root.findall("project")
    by_path = {}
    for project in projects:
        path = project.get("path")
        if not path:
            fail("every local manifest project must define path")
        if path in by_path:
            fail(f"duplicate local manifest project path: {path}")
        by_path[path] = project

    if set(by_path) != set(EXPECTED):
        fail(
            "local manifest project paths differ from the reviewed set: "
            f"expected {sorted(EXPECTED)}, got {sorted(by_path)}"
        )

    for path, (name, revision) in EXPECTED.items():
        project = by_path[path]
        if project.get("name") != name:
            fail(f"{path}: unexpected project name {project.get('name')!r}")
        if project.get("revision") != revision:
            fail(f"{path}: unexpected pinned revision")
        if not re.fullmatch(r"[0-9a-f]{40}", revision):
            fail(f"{path}: revision is not a full lowercase Git SHA")
        if project.get("remote") != "github":
            fail(f"{path}: expected upstream LineageOS 'github' remote")

    products_text = PRODUCTS.read_text(encoding="utf-8")
    required_products = (
        "$(LOCAL_DIR)/novamp_twolip.mk",
        "novamp_twolip-userdebug",
        "novamp_twolip-user",
    )
    for token in required_products:
        if token not in products_text:
            fail(f"AndroidProducts.mk missing {token!r}")

    product_text = PRODUCT.read_text(encoding="utf-8")
    required_product_tokens = (
        "device/xiaomi/twolip/lineage_twolip.mk",
        "PRODUCT_NAME := novamp_twolip",
        "PRODUCT_DEVICE := twolip",
        "PRODUCT_BRAND := Xiaomi",
        "PRODUCT_MANUFACTURER := Xiaomi",
        "PRODUCT_MODEL := Redmi Note 6 Pro",
    )
    for token in required_product_tokens:
        if token not in product_text:
            fail(f"Novamp product makefile missing {token!r}")

    if "ro.config.low_ram=true" in product_text:
        fail(
            "do not set low-RAM mode before validating Android 10 lmkd/kernel "
            "interfaces and Go-compatible defaults"
        )

    readme_text = README.read_text(encoding="utf-8")
    if "bootstrap product" not in readme_text.lower():
        fail("vendor README must explain this is a bootstrap product")
    if "No full Android source tree has been synced" not in readme_text:
        fail("vendor README must state the current build boundary")

    audit_text = DEVICE_AUDIT.read_text(encoding="utf-8")
    for token in ("VENDOR_SECURITY_PATCH := 2018-11-01", "3,221,225,472 bytes", "2,147,483,648 bytes", "Adreno 512", "not proof"):
        if token not in audit_text:
            fail(f"device-tree audit missing required caveat {token!r}")

    matrix_text = PACKAGE_MATRIX.read_text(encoding="utf-8")
    for token in ("KEEP — baseline", "REVIEW — later only", "camera provider", "SELinux", "No package removals"):
        if token.lower() not in matrix_text.lower():
            fail(f"package dependency matrix missing required guardrail {token!r}")

    init_text = INIT_AUDIT.read_text(encoding="utf-8")
    for token in ("init.target.rc", "init.qcom.usb.rc", "ueventd.qcom.rc", "No init service", "KEEP"):
        if token.lower() not in init_text.lower():
            fail(f"init-service audit missing required guardrail {token!r}")

    print(
        "PASS: Novamp Android 10 source pins, product registration, product identity, "
        "bootstrap status, device-tree caveats, package-reduction guardrails, "
        "and init-service audit are consistent."
    )
    print(
        "NOTE: static repository check only; no Android source sync, "
        "Soong/Make evaluation, ROM compilation, or device boot was performed."
    )


if __name__ == "__main__":
    main()
