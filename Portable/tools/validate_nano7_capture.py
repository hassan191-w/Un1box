#!/usr/bin/env python3
"""Validate a private NanoEmu resume capture and emit a local QEMU launch manifest.

No capture bytes are copied, uploaded, or committed. The output JSON contains
local absolute paths and SHA-256 digests only. This validates file presence and
integrity, not semantic compatibility or successful boot.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import stat
import sys

REQUIRED = ("ram-full.bin", "iram.bin", "overlay.bin", "torn-map.bin")
OPTIONAL = ("ipod-disk.dd", "rsrc.img1")
MAX_FILE_BYTES = 1024 * 1024 * 1024
CHUNK = 1024 * 1024


class CaptureError(Exception):
    pass


def inspect_file(path: Path, label: str) -> dict:
    try:
        info = path.lstat()
    except FileNotFoundError:
        raise CaptureError(f"missing {label}: {path}")
    if stat.S_ISLNK(info.st_mode) or not stat.S_ISREG(info.st_mode):
        raise CaptureError(f"{label} must be a regular non-symlink file")
    if info.st_size <= 0:
        raise CaptureError(f"{label} is empty")
    if info.st_size > MAX_FILE_BYTES:
        raise CaptureError(f"{label} exceeds the 1 GiB safety limit")
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(CHUNK), b""):
            digest.update(block)
    return {
        "path": str(path.resolve()),
        "size": info.st_size,
        "sha256": digest.hexdigest(),
    }


def build_manifest(snapshot: Path, disk: Path | None = None,
                   resources: Path | None = None,
                   ctx: Path | None = None,
                   os_poke: Path | None = None) -> dict:
    if not snapshot.is_dir():
        raise CaptureError(f"snapshot directory does not exist: {snapshot}")
    files = {}
    for name in REQUIRED:
        files[name] = inspect_file(snapshot / name, name)
    for name, supplied in (("ipod-disk.dd", disk), ("rsrc.img1", resources)):
        candidate = supplied if supplied is not None else snapshot / name
        if candidate.exists() or candidate.is_symlink():
            files[name] = inspect_file(candidate, name)
    if ctx is None or os_poke is None:
        raise CaptureError("matching CPU context and OS resume poke files are required")
    resume = {
        "ctx": inspect_file(ctx, "ctx"),
        "os_poke_file": inspect_file(os_poke, "os_poke_file"),
    }
    # Exact argv profile documented by NanoEmu for the snap6 resume capture.
    # Keep this as an array: callers must use execve/CreateProcess argument
    # passing, never concatenate paths into a shell command.
    launch_argv = [
        "--ramfull", files["ram-full.bin"]["path"],
        "--iram", files["iram.bin"]["path"],
        "--ctx", resume["ctx"]["path"],
        "--overlay", files["overlay.bin"]["path"],
        "--os-poke-file", resume["os_poke_file"]["path"],
        "--torn-map", files["torn-map.bin"]["path"],
        "--nand-miss", "oracle",
        "--vnc", "5",
        "-M", "nano7,mmu=0x08b28000,torn-ignore-pc=0x093d2a80:0x093d4100",
    ]
    if "ipod-disk.dd" in files:
        launch_argv.extend(["--nand-disk", files["ipod-disk.dd"]["path"]])
    if "rsrc.img1" in files:
        launch_argv.extend(["--nand-rsrc", files["rsrc.img1"]["path"]])
    return {
        "schema": "un1box.nano7.capture.v1",
        "mode": "resume-from-device-capture",
        "device": "iPod nano 7G / S5L8747",
        "required_capture_files": list(REQUIRED),
        "files": files,
        "resume_support_files": resume,
        "launch_argv": launch_argv,
        "capture_is_private_user_data": True,
        "zero_device_coldboot": False,
        "boot_verified": False,
        "notes": [
            "launch_argv is the documented NanoEmu snap6 argument profile, not proof that QEMU was run.",
            "Callers must pass launch_argv as an argument vector, never through a shell.",
            "This manifest validates local file presence, sizes and SHA-256 only.",
            "It does not prove the capture belongs to a compatible device/build.",
            "NanoEmu's documented resume flow also needs matching context and poke files.",
            "Do not upload capture files or this path-bearing manifest to public CI."
        ],
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", required=True, type=Path,
                        help="Folder containing the four required snapshot files")
    parser.add_argument("--disk", type=Path, help="Optional private ipod-disk.dd")
    parser.add_argument("--resources", type=Path, help="Optional private rsrc.img1")
    parser.add_argument("--ctx", type=Path, required=True, help="Matching emulator CPU context file")
    parser.add_argument("--os-poke-file", type=Path, required=True,
                        help="Matching resume poke script for the chosen capture")
    parser.add_argument("--output", type=Path, required=True,
                        help="Local JSON manifest output path")
    args = parser.parse_args()

    manifest = build_manifest(args.snapshot, args.disk, args.resources,
                              args.ctx, args.os_poke_file)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    temp = args.output.with_name(args.output.name + ".tmp")
    temp.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    os.replace(temp, args.output)
    print(json.dumps({
        "status": "capture-files-validated",
        "mode": manifest["mode"],
        "file_count": len(manifest["files"]),
        "resume_support_file_count": len(manifest["resume_support_files"]),
        "manifest": str(args.output.resolve()),
        "boot_verified": False,
    }, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (CaptureError, OSError) as exc:
        print("Nano7 capture validation failed: " + str(exc), file=sys.stderr)
        raise SystemExit(2)
