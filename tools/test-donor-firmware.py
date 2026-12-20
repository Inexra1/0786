#!/usr/bin/env python3
"""Exercise donor hash recorder safety and output contract without real firmware."""
import hashlib
import json
import subprocess
import sys
import tempfile
from pathlib import Path

SCRIPT = Path(__file__).with_name("record-donor-firmware.py")
ROLES = {
    "device": "V10.3.6.0.PEKMIXM",
    "common": "V11.0.17.0.QDIMIXM",
    "camera-watermark": "V11.0.8.0.QDIMIXM",
}


def run(args):
    return subprocess.run(
        [sys.executable, str(SCRIPT), *args],
        text=True, capture_output=True, check=False,
    )


def main():
    with tempfile.TemporaryDirectory(prefix="novamp-donor-test-") as tmp:
        root = Path(tmp)
        args = []
        expected = {}
        for index, (role, release) in enumerate(ROLES.items()):
            path = root / f"{role}.zip"
            payload = f"synthetic test archive {index}".encode()
            path.write_bytes(payload)
            expected[role.replace("-", "_")] = hashlib.sha256(payload).hexdigest()
            args.extend([f"--{role}", str(path), f"--{role}-release", release])

        output = root / "record.json"
        result = run([*args, "--output", str(output)])
        assert result.returncode == 0, result.stderr
        document = json.loads(output.read_text(encoding="utf-8"))
        for role, digest in expected.items():
            assert document["archives"][role]["sha256"] == digest
        assert "not proof of authenticity" in document["purpose"]
        assert "does not authenticate" in document["verification_warning"]

        bad = list(args)
        bad[bad.index("V10.3.6.0.PEKMIXM")] = "wrong-release"
        rejected = run([*bad, "--output", str(root / "bad.json")])
        assert rejected.returncode != 0
        assert not (root / "bad.json").exists()

        repo_output = run([*args, "--output", str(SCRIPT.parents[1] / "must-not-be-created.json")])
        assert repo_output.returncode != 0

    print("PASS: donor hash recorder records SHA-256 and rejects wrong releases/repository outputs.")


if __name__ == "__main__":
    main()
