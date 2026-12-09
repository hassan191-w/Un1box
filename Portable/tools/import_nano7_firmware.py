#!/usr/bin/env python3
"""Import an iPod nano 7G IPSW without redistributing Apple firmware.

Downloads only the documented Apple-hosted 1.1.2 update IPSW when --download
is explicitly supplied. Verifies pinned size/SHA-256 and performs bounded,
path-safe extraction. Recovery payloads remain a separate input class.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import stat
import tempfile
import urllib.request
import zipfile

APPLE_URL = (
    "https://secure-appldnld.apple.com/ipod/sbml/osx/bundles/"
    "031-59796-20160525-8E6A5D46-21FF-11E6-89D1-C5D3662719FC/"
    "iPod_1.1.2_39A10023.ipsw"
)
EXPECTED_SIZE = 121_168_449
EXPECTED_SHA256 = "960d570aa073f278f21b2c99d1aa3601ef136539353492b71cc71f462870a252"
MAX_ENTRIES = 20_000
MAX_UNCOMPRESSED = 1_500_000_000
CHUNK = 1024 * 1024


class ImportErrorSafe(Exception):
    pass


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(CHUNK), b""):
            digest.update(block)
    return digest.hexdigest()


def download_official(destination: Path) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(prefix=".nano7-download-", dir=destination.parent)
    os.close(fd)
    temp = Path(temp_name)
    try:
        request = urllib.request.Request(
            APPLE_URL, headers={"User-Agent": "Un1box-Nano7-Firmware-Importer/1"}
        )
        with urllib.request.urlopen(request, timeout=45) as response, temp.open("wb") as out:
            host = response.geturl().split("/", 3)[2].lower()
            if host != "secure-appldnld.apple.com":
                raise ImportErrorSafe("download did not remain on Apple's firmware host")
            total = 0
            while True:
                block = response.read(CHUNK)
                if not block:
                    break
                total += len(block)
                if total > EXPECTED_SIZE:
                    raise ImportErrorSafe("download exceeds the pinned IPSW size")
                out.write(block)
        if temp.stat().st_size != EXPECTED_SIZE:
            raise ImportErrorSafe("download size does not match the published IPSW")
        if sha256_file(temp) != EXPECTED_SHA256:
            raise ImportErrorSafe("download SHA-256 does not match the pinned IPSW")
        os.replace(temp, destination)
    finally:
        try:
            temp.unlink()
        except FileNotFoundError:
            pass


def classify_archive(path: Path, kind: str) -> dict:
    if kind == "recovery":
        expected = {689191, 689195}
        size = path.stat().st_size
        if size not in expected:
            raise ImportErrorSafe("Recovery IPSW size is not in the verified Nano 7G catalogue")
        return {
            "kind": "recovery-dfu",
            "retail_os": False,
            "size": size,
            "sha256": sha256_file(path),
            "note": "Recovery/DFU payload only; not a complete operating system.",
        }
    size = path.stat().st_size
    digest = sha256_file(path)
    if size != EXPECTED_SIZE or digest != EXPECTED_SHA256:
        raise ImportErrorSafe("update IPSW does not match the pinned Apple 1.1.2 release")
    return {
        "kind": "apple-update-ipsw",
        "revision": "2015-Rev-A",
        "build": "39A10023",
        "size": size,
        "sha256": digest,
        "retail_os": "archive contains update payload; bootability is not implied",
    }


def safe_member_name(name: str) -> Path:
    if not name or "\x00" in name or "\\" in name:
        raise ImportErrorSafe("unsafe ZIP member name")
    pure = PurePosixPath(name)
    if pure.is_absolute() or any(part in ("", ".", "..") for part in pure.parts):
        raise ImportErrorSafe("ZIP member escapes extraction root")
    if pure.parts and ":" in pure.parts[0]:
        raise ImportErrorSafe("drive-qualified ZIP path is not allowed")
    return Path(*pure.parts)


def extract_archive(archive: Path, destination: Path) -> list[dict]:
    destination.mkdir(parents=True, exist_ok=True)
    root = destination.resolve()
    manifest = []
    with zipfile.ZipFile(archive, "r") as zf:
        infos = zf.infolist()
        if len(infos) > MAX_ENTRIES:
            raise ImportErrorSafe("archive contains too many entries")
        total = sum(info.file_size for info in infos)
        if total > MAX_UNCOMPRESSED:
            raise ImportErrorSafe("archive exceeds the extraction size limit")
        seen = set()
        for info in infos:
            relative = safe_member_name(info.filename)
            key = relative.as_posix()
            if key in seen:
                raise ImportErrorSafe("archive contains duplicate paths")
            seen.add(key)
            mode = info.external_attr >> 16
            if stat.S_ISLNK(mode):
                raise ImportErrorSafe("symbolic links are not accepted in firmware archives")
            target = (root / relative).resolve()
            if target != root and root not in target.parents:
                raise ImportErrorSafe("archive member escapes extraction root")
            if info.is_dir():
                target.mkdir(parents=True, exist_ok=True)
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            temp = target.with_name(target.name + ".un1box-part")
            written = 0
            digest = hashlib.sha256()
            try:
                with zf.open(info, "r") as src, temp.open("xb") as out:
                    while True:
                        block = src.read(CHUNK)
                        if not block:
                            break
                        written += len(block)
                        if written > info.file_size:
                            raise ImportErrorSafe("ZIP member expanded beyond declared size")
                        digest.update(block)
                        out.write(block)
                if written != info.file_size:
                    raise ImportErrorSafe("ZIP member length mismatch")
                os.replace(temp, target)
            finally:
                try:
                    temp.unlink()
                except FileNotFoundError:
                    pass
            manifest.append({
                "path": key, "size": written, "sha256": digest.hexdigest()
            })
    return manifest


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ipsw", type=Path, help="Use an existing local IPSW")
    parser.add_argument("--download", action="store_true",
                        help="Download the pinned Apple 1.1.2 update IPSW")
    parser.add_argument("--kind", choices=("update", "recovery"), default="update")
    parser.add_argument("--output", type=Path, default=Path("nano7-firmware-import"))
    args = parser.parse_args()

    if bool(args.ipsw) == bool(args.download):
        parser.error("choose exactly one of --ipsw or --download")
    archive = args.ipsw
    if args.download:
        if args.kind != "update":
            parser.error("--download is available only for the pinned update IPSW")
        archive = args.output / "source" / "iPod_1.1.2_39A10023.ipsw"
        download_official(archive)
    if archive is None or not archive.is_file():
        raise ImportErrorSafe("input IPSW does not exist as a regular file")
    if archive.is_symlink():
        raise ImportErrorSafe("symbolic-link IPSW inputs are not accepted")

    metadata = classify_archive(archive, args.kind)
    metadata["source_file"] = archive.name
    output = args.output / ("recovery" if args.kind == "recovery" else "update")
    entries = []
    if args.kind == "update":
        entries = extract_archive(archive, output / "payload")
    else:
        output.mkdir(parents=True, exist_ok=True)
        # Keep recovery image intact; do not guess its internal format.
        import shutil
        shutil.copy2(archive, output / archive.name)
    metadata["entries"] = entries
    metadata["entry_count"] = len(entries)
    output.mkdir(parents=True, exist_ok=True)
    report = output / "import-report.json"
    report.write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({
        "status": "verified-and-imported",
        "kind": metadata["kind"],
        "report": str(report),
        "entry_count": len(entries),
        "retail_os_boot_verified": False,
    }, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ImportErrorSafe, OSError, zipfile.BadZipFile, RuntimeError) as exc:
        raise SystemExit("Nano7 import failed: " + str(exc))
