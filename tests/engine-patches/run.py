#!/usr/bin/env python3
"""Check the workflow pins and, with --engine, apply the stack to the pinned tree.

The supplied engine checkout must contain the pinned commit; its worktree is not changed.
"""
import argparse
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PIN = '1955aea6930119c34b968c0596dc3cd72d67e839'
PATCHES = sorted((ROOT / 'ci/engine-patches').glob('*.patch'))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--engine', type=Path)
    args = parser.parse_args()
    workflows = ROOT / '.github/workflows'
    for name, count in [('android-perf-apk.yml', 3), ('guest-package.yml', 2),
                        ('jailbreak-apk.yml', 1)]:
        text = (workflows / name).read_text()
        assert text.count(PIN) == count, f'{name}: inconsistent engine pin'
        assert not re.search(r"(?:default: perf\b|\|\| 'perf')", text), name
    assert '+serial 49\n' in PATCHES[0].read_text()
    boot_modes = (ROOT / 'ci/engine-patches/0004-engine-ipod-boot-modes.patch').read_text()
    assert 'if (nms->boot_mode != IT_BOOT_NORMAL)' in boot_modes, \
        'Recovery and DFU must both bypass the direct-iBoot shortcut'
    assert 'boot_mode_timer' not in boot_modes and 'ipod_touch_press_button' not in boot_modes, \
        'boot modes must not use synthetic timed button presses'
    storage = (ROOT / 'Portable/src/Storage.cpp').read_text()
    assert 'std::getenv("IT_BOOT_MODE")' in storage, \
        'the Android boot-mode request must be consumed by the boot-argv builder'
    assert 'boot_mode == "normal" && route.strategy == "iboot"' in storage, \
        'Recovery/DFU must clear direct-iBoot before QEMU starts'
    assert 'option("usb-attached", "on")' in storage, \
        'BootROM mode must keep the emulated USB cable attached'
    print('workflow defaults and guest serial agree')
    if args.engine:
        with tempfile.TemporaryDirectory() as temp:
            archive = subprocess.Popen(['git', '-C', str(args.engine), 'archive', PIN],
                                       stdout=subprocess.PIPE)
            unpack = subprocess.run(['tar', '-x', '-C', temp], stdin=archive.stdout)
            archive.stdout.close()
            if archive.wait() or unpack.returncode:
                raise SystemExit('could not archive pinned engine commit')
            subprocess.run(['git', '-C', temp, 'apply', *map(str, PATCHES)], check=True)
            version = (Path(temp) / 'contrib/guest-package/VERSION').read_text()
            assert re.search(r'^serial 49$', version, re.MULTILINE), version
            print(f'{len(PATCHES)} patches apply to pinned engine; guest serial is 49')


if __name__ == '__main__':
    main()
