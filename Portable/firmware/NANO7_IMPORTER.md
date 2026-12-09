# Nano 7G firmware importer

This importer keeps Apple firmware out of the Git repository and CI artifacts.
It can fetch the documented Apple-hosted iPod nano 7G 1.1.2 update IPSW, pin
its published byte length and SHA-256, and unpack it into a user-selected local
folder. The original IPSW remains in the local output's `source/` directory.

## Requirements

- Python 3.9 or newer
- Network access only when using `--download`
- Enough free storage for the 121 MB IPSW plus extracted contents

## Download and import the official update IPSW

From the repository root:

```sh
python3 Portable/tools/import_nano7_firmware.py \
  --download \
  --output "$HOME/Un1box-Nano7-Firmware"
```

The downloader contacts the fixed Apple CDN URL in the script and refuses a
redirect to another host, a size mismatch, or a SHA-256 mismatch. It writes to
a temporary file and only publishes the IPSW after both checks pass.

## Import a local copy

```sh
python3 Portable/tools/import_nano7_firmware.py \
  --ipsw /path/to/iPod_1.1.2_39A10023.ipsw \
  --output "$HOME/Un1box-Nano7-Firmware"
```

## Recovery/DFU payloads

Recovery payloads are a different file class from the update IPSW. Supply a
locally obtained recovery IPSW with a catalogued size:

```sh
python3 Portable/tools/import_nano7_firmware.py \
  --kind recovery \
  --ipsw /path/to/recovery.ipsw \
  --output "$HOME/Un1box-Nano7-Firmware"
```

The current public catalogue has two Recovery payload sizes (689,191 and
689,195 bytes). Their SHA-256 values are not pinned in the importer yet, so
the report records the digest but does not claim it is an authenticated Apple
signature. Recovery is never classified as RetailOS.

## Safety and current limits

- ZIP extraction rejects traversal, absolute paths, backslashes, duplicate
  names, symbolic links, excessive entry counts, and excessive expanded size.
- Each extracted file gets a SHA-256 in `import-report.json`.
- Apple firmware is not committed, uploaded to Actions, or redistributed.
- The importer does not decrypt firmware, patch signatures, flash a physical
  device, or claim the contents are bootable.
- A successful import is not a successful Nano 7G emulation. The QEMU
  `nano7` machine integration, complete boot inputs, and zero-device boot
  still need to be implemented and tested separately.

The CI tests use synthetic ZIP fixtures only; they never download or bundle
Apple firmware.
