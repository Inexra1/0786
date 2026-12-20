#!/usr/bin/env python3
"""Hash and record locally obtained Android 10 donor archives.

This tool does not download, authenticate, extract, or install firmware. A
SHA-256 digest is only an identity/fingerprint; compare it with an independent
trusted checksum and verify package provenance before extraction.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
from datetime import datetime, timezone

EXPECTED = {
    "device": "V10.3.6.0.PEKMIXM",
    "common": "V11.0.17.0.QDIMIXM",
    "camera_watermark": "V11.0.8.0.QDIMIXM",
}
REPO_ROOT = Path(__file__).resolve().parents[1]


def sha256_file(path: Path) -> tuple[str, int]:
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
            size += len(chunk)
    return digest.hexdigest(), size


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    for role in EXPECTED:
        parser.add_argument(f"--{role.replace('_', '-')}", required=True, type=Path)
        parser.add_argument(f"--{role.replace('_', '-')}-release", required=True)
    parser.add_argument("--output", required=True, type=Path,
                        help="Write the local JSON record outside the Git repository.")
    args = parser.parse_args()

    output = args.output.expanduser().resolve()
    if output == REPO_ROOT or REPO_ROOT in output.parents:
        parser.error("--output must be outside the Novamp Git repository")

    records = {}
    seen = set()
    for role, expected_release in EXPECTED.items():
        option = role.replace("-", "_")
        archive = getattr(args, option).expanduser().resolve()
        release = getattr(args, f"{option}_release")
        if release != expected_release:
            parser.error(
                f"{role} release must be recorded as {expected_release}; got {release!r}"
            )
        if not archive.is_file() or archive.stat().st_size == 0:
            parser.error(f"{role} archive is missing or empty: {archive}")
        if archive in seen:
            parser.error("each donor role must point to a distinct archive file")
        seen.add(archive)
        digest, size = sha256_file(archive)
        records[role] = {
            "declared_release": release,
            "filename": archive.name,
            "size_bytes": size,
            "sha256": digest,
        }

    document = {
        "format": 1,
        "created_utc": datetime.now(timezone.utc).isoformat(),
        "target": "Xiaomi Redmi Note 6 Pro (twolip/tulip), Android 10 / LineageOS 17.1",
        "purpose": "local donor archive identity record; not proof of authenticity",
        "archives": records,
        "verification_warning": (
            "Compare each SHA-256 with an independently trusted publisher checksum "
            "and verify package/device provenance. This tool does not authenticate "
            "archives, inspect their contents, or prove compatibility."
        ),
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(document, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote local donor identity record: {output}")
    for role, record in records.items():
        print(f"{role}: {record['size_bytes']} bytes  SHA256 {record['sha256']}")
    print("NOT VERIFIED: authenticity, archive contents, extraction, and ROM compatibility.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
