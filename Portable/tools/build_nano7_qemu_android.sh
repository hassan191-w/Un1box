#!/usr/bin/env bash
# Build NanoEmu's nano7 QEMU executable for Android arm64-v8a.
# This is a headless executable proof-of-concept, NOT an APK or a RetailOS boot.
set -euo pipefail

: "${ANDROID_NDK_ROOT:?Set ANDROID_NDK_ROOT to an installed Android NDK}"
: "${NANO7_ANDROID_DEPS:?Set NANO7_ANDROID_DEPS to the Android arm64 static dependency prefix}"
: "${NANO7_WORKDIR:=${HOME}/.cache/un1box-nano7-android}"
: "${NANO7_OUTPUT:=${PWD}/build/nano7-android-arm64}"
: "${NANO7_JOBS:=2}"
: "${NANO7_API:=28}"

PIN_NANOEMU=5ba19fa15a9b267476ccaefb6c01eb64f26003c7
NDK_BIN="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"
ANDROID_CC="$NDK_BIN/aarch64-linux-android${NANO7_API}-clang"
ANDROID_CXX="$NDK_BIN/aarch64-linux-android${NANO7_API}-clang++"
PKG_CONFIG_BIN="$(command -v pkg-config)"
NINJA_BIN="$(command -v ninja)"
MESON_BIN="$(command -v meson)"

for f in "$ANDROID_CC" "$ANDROID_CXX" "$NDK_BIN/llvm-readelf" "$NDK_BIN/llvm-strip"; do
    [ -x "$f" ] || { echo "Missing Android NDK tool: $f" >&2; exit 2; }
done
for f in "$NANO7_ANDROID_DEPS/lib/libglib-2.0.a" "$NANO7_ANDROID_DEPS/lib/libpixman-1.a" "$NANO7_ANDROID_DEPS/lib/pkgconfig/glib-2.0.pc" "$NANO7_ANDROID_DEPS/lib/pkgconfig/pixman-1.pc" "$NANO7_ANDROID_DEPS/lib/pkgconfig/zlib.pc"; do
    [ -s "$f" ] || { echo "Missing Android dependency input: $f" >&2; exit 2; }
done
case "$NANO7_JOBS" in ''|*[!0-9]*|0) echo "NANO7_JOBS must be a positive integer" >&2; exit 2 ;; esac

mkdir -p "$NANO7_WORKDIR" "$NANO7_OUTPUT"
SRC="$NANO7_WORKDIR/NanoEmu"
if [ ! -d "$SRC/.git" ]; then
    git clone https://github.com/tenspav/NanoEmu.git "$SRC"
fi
git -C "$SRC" fetch --depth 1 origin "$PIN_NANOEMU"
git -C "$SRC" checkout --detach "$PIN_NANOEMU"
[ "$(git -C "$SRC" rev-parse HEAD)" = "$PIN_NANOEMU" ]

EMULATOR="$SRC/emulator"
BUILD_SH="$EMULATOR/build.sh"
WRAPPER="$EMULATOR/tools/pkg-config"
BACKUP="$WRAPPER.un1box-backup"
[ -f "$WRAPPER" ] || { echo "Missing upstream pkg-config wrapper" >&2; exit 2; }
[ ! -e "$BACKUP" ] || { echo "Stale pkg-config wrapper backup exists" >&2; exit 2; }

# Keep upstream's Linux source-preparation steps, but replace only its host
# configure selection with the NDK ARM64 compiler and a static Android prefix.
python3 - "$BUILD_SH" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
s = p.read_text()
old = "CONF=(--target-list=arm-softmmu"
new = """CONF=(--target-list=arm-softmmu
      --cross-prefix= --host-cc=cc --cpu=aarch64
      --cc="$ANDROID_CC" --cxx="$ANDROID_CXX" --disable-containers
      --disable-virtfs
      --disable-vhost-user --disable-vhost-user-blk-server
      --disable-vhost-kernel --disable-vhost-vdpa
      --disable-vhost-net --disable-vhost-crypto
      --extra-cflags=-fPIC
      --extra-ldflags=-Wl,-z,max-page-size=16384"""
if s.count(old) != 1:
    raise SystemExit("Unexpected upstream configure block; refusing an unreviewed patch")
p.write_text(s.replace(old, new, 1))
PY

# Android's Bionic libc does not expose POSIX shm_open/shm_unlink like the
# desktop POSIX hosts supported by this QEMU backend. Nano7 does not use the
# optional memory-backend-shm device. Patch upstream build.sh so this change
# runs immediately after QEMU has been downloaded and extracted.
python3 - "$BUILD_SH" <<'PY'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
s = p.read_text()
marker = "# --- no-root build dependencies"
block = """# Android: omit optional POSIX shm backend (Bionic has no shm_open/shm_unlink).
python3 - "$QEMU_DIR/backends/meson.build" <<'ANDROID_SHM_PATCH'
import pathlib, sys
p = pathlib.Path(sys.argv[1])
s = p.read_text()
old = "  system_ss.add([files('hostmem-shm.c'), rt])"
if old in s:
    s = s.replace(old, "  # hostmem-shm omitted for Android: Bionic lacks shm_open/shm_unlink.")
elif "hostmem-shm omitted for Android" not in s:
    raise SystemExit("Unexpected QEMU hostmem-shm registration; refusing an unreviewed patch")
p.write_text(s)
ANDROID_SHM_PATCH

"""
if s.count(marker) != 1:
    raise SystemExit("Unexpected NanoEmu build.sh layout; refusing an unreviewed patch")
p.write_text(s.replace(marker, block + marker, 1))
PY

# The upstream script normally downloads Ubuntu .debs. A marker prevents that
# host-only path; the wrapper below exposes only the Android-built .pc files.
mkdir -p "$EMULATOR/sysroot/root/usr/bin"
ln -sf "$PKG_CONFIG_BIN" "$EMULATOR/sysroot/root/usr/bin/pkg-config"
cp "$WRAPPER" "$BACKUP"
TMPBIN="$(mktemp -d)"
cleanup() {
    if [ -f "$BACKUP" ]; then mv -f "$BACKUP" "$WRAPPER"; fi
    rm -rf "$TMPBIN"
}
trap cleanup EXIT INT TERM
cat > "$WRAPPER" <<EOF
#!/bin/sh
export PKG_CONFIG_PATH=
export PKG_CONFIG_SYSROOT_DIR=
export PKG_CONFIG_LIBDIR="$NANO7_ANDROID_DEPS/lib/pkgconfig"
exec "$PKG_CONFIG_BIN" --static "\$@"
EOF
chmod +x "$WRAPPER"
cat > "$TMPBIN/nproc" <<EOF
#!/bin/sh
echo "$NANO7_JOBS"
EOF
chmod +x "$TMPBIN/nproc"
export PATH="$TMPBIN:$PATH" ANDROID_CC ANDROID_CXX

echo "[nano7-android] NanoEmu revision: $PIN_NANOEMU"
echo "[nano7-android] NDK API: $NANO7_API; jobs: $NANO7_JOBS"
echo "[nano7-android] Android dependency prefix: $NANO7_ANDROID_DEPS"
(
    cd "$EMULATOR"
    ./build.sh
)

BIN="$EMULATOR/build/qemu-system-arm"
[ -x "$BIN" ] || { echo "QEMU build did not produce qemu-system-arm" >&2; exit 1; }
"$NDK_BIN/llvm-readelf" -h "$BIN" | grep -q 'AArch64' || {
    echo "Output is not an AArch64 ELF" >&2; exit 1;
}
NEEDED="$("$NDK_BIN/llvm-readelf" -d "$BIN" | sed -n 's/.*Shared library: \[\(.*\)\].*/\1/p')"
if printf '%s\n' "$NEEDED" | grep -Eiq 'libglib|libpixman|libpcre|libffi'; then
    echo "Unexpected dynamically-linked third-party dependency; expected static GLib/Pixman closure:" >&2
    printf '%s\n' "$NEEDED" >&2
    exit 1
fi

cp "$BIN" "$NANO7_OUTPUT/qemu-system-arm"
"$NDK_BIN/llvm-strip" "$NANO7_OUTPUT/qemu-system-arm"
cat > "$NANO7_OUTPUT/build-info.txt" <<EOF
NanoEmu revision: $PIN_NANOEMU
QEMU version: 9.1.2
Target ABI: arm64-v8a
Android API: $NANO7_API
Compiler: $ANDROID_CC
Dependency prefix: Android static GLib/Pixman/libffi/PCRE2 plus NDK zlib
Build type: headless qemu-system-arm executable
Machine registration: compiled from NanoEmu nano7 machine sources
Runtime machine-list check: NOT RUN (cross-built binary cannot execute on the Linux CI host)
Android device launch check: NOT RUN
RetailOS boot: NOT RUN; compatible private capture/resume inputs are required
APK: NOT BUILT
EOF
printf '%s\n' "$NEEDED" > "$NANO7_OUTPUT/dt-needed.txt"
echo "[nano7-android] AArch64 ELF built and inspected: $NANO7_OUTPUT/qemu-system-arm"
