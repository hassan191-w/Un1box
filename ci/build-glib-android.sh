#!/usr/bin/env bash
# Build the pinned GLib release as an Android ARM64 static dependency for libslirp.
set -euo pipefail

ROOT="${GITHUB_WORKSPACE:-$(pwd)}"
DEPS="$ROOT/ci/deps"
PREFIX="$DEPS/prefix"
SRC="$DEPS/glib-src"
BUILD="$DEPS/glib-build"
CROSS="$DEPS/glib-android-aarch64.ini"
TOOLS="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"
MESON="${MESON:-$ROOT/meson/bin/meson}"
JOBS="${LT_JOBS:-4}"
GLIB_COMMIT="41eca60845d3fc309af361f5e7f801ba339099aa"

# Inspect an ELF object inside the archive; llvm-readelf -h is not a reliable
# way to validate an ar container directly.
is_android_arm64_archive() {
  local archive="$1" member tmp status
  member="$("$TOOLS/llvm-ar" t "$archive" | head -n 1)"
  [ -n "$member" ] || return 1
  tmp="$(mktemp -d)"
  "$TOOLS/llvm-ar" p "$archive" "$member" > "$tmp/member.o"
  if "$TOOLS/llvm-readelf" -h "$tmp/member.o" | grep -q 'AArch64'; then
    status=0
  else
    status=1
  fi
  rm -rf "$tmp"
  return "$status"
}

mkdir -p "$PREFIX/lib/pkgconfig" "$PREFIX/include"
if [ -s "$PREFIX/lib/libglib-2.0.a" ] && [ -s "$PREFIX/lib/pkgconfig/glib-2.0.pc" ]; then
  if is_android_arm64_archive "$PREFIX/lib/libglib-2.0.a"; then
    echo "Verified cached Android ARM64 GLib"
    exit 0
  fi
  # The shared dependency cache can contain a GLib archive from an older
  # host-side build. Never fail on that stale entry: remove only GLib's
  # installed library metadata and rebuild it with the Android cross file.
  echo "::warning::Discarding cached GLib archive with a non-Android-ARM64 object"
  rm -f "$PREFIX/lib/libglib-2.0.a" "$PREFIX/lib/libglib-2.0.la" \
        "$PREFIX/lib/pkgconfig/glib-2.0.pc"
fi

if [ ! -d "$SRC/.git" ]; then
  rm -rf "$SRC"
  git clone --quiet --depth 1 --branch 2.84.4 https://github.com/GNOME/glib.git "$SRC"
fi
ACTUAL="$(git -C "$SRC" rev-parse HEAD)"
[ "$ACTUAL" = "$GLIB_COMMIT" ] || {
  echo "::error::GLib source mismatch: expected $GLIB_COMMIT, got $ACTUAL"
  exit 1
}

# GLib ships a Meson fallback for libffi, but its dependency declaration does
# not opt into that fallback. Enable the pinned wrap rather than accepting host
# libraries or a non-Android binary.
python3 - "$SRC/meson.build" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
s = p.read_text()
old = "libffi_dep = dependency('libffi', version : '>= 3.0.0')"
new = "libffi_dep = dependency('libffi', version : '>= 3.0.0', allow_fallback: true)"
if s.count(old) == 1:
    p.write_text(s.replace(old, new))
elif s.count(new) != 1:
    raise SystemExit("Could not safely enable GLib's bundled libffi fallback")
PY

# NDK provides zlib as a system library and header, but no target pkg-config
# file. Supply only its metadata; the Android NDK linker resolves -lz.
cat > "$PREFIX/lib/pkgconfig/zlib.pc" <<EOF
prefix=$PREFIX
libdir=\${prefix}/lib
includedir=\${prefix}/include
Name: zlib
Description: Android NDK zlib
Version: 1.3
Libs: -lz
Cflags:
EOF

cat > "$CROSS" <<EOF
[binaries]
c = '$TOOLS/aarch64-linux-android29-clang'
ar = '$TOOLS/llvm-ar'
strip = '$TOOLS/llvm-strip'
pkgconfig = 'pkg-config'

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'

[properties]
needs_exe_wrapper = true
EOF

rm -rf "$BUILD"
export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig:$PREFIX/share/pkgconfig"
unset PKG_CONFIG_PATH || true
"$MESON" setup "$BUILD" "$SRC" \
  --cross-file "$CROSS" \
  --buildtype=release \
  --default-library=static \
  --prefix "$PREFIX" \
  --wrap-mode=default \
  -Dtests=false \
  -Dinstalled_tests=false \
  -Ddocumentation=false \
  -Dman-pages=disabled \
  -Dintrospection=disabled \
  -Dlibmount=disabled \
  -Dselinux=disabled \
  -Dlibelf=disabled \
  -Ddtrace=disabled \
  -Dsystemtap=disabled \
  -Dsysprof=disabled \
  -Dnls=disabled \
  -Dxattr=false

ninja -C "$BUILD" -j"$JOBS" install
test -s "$PREFIX/lib/libglib-2.0.a"
test -s "$PREFIX/lib/pkgconfig/glib-2.0.pc"
is_android_arm64_archive "$PREFIX/lib/libglib-2.0.a"
echo "Installed GLib 2.84.4 for Android ARM64:"
PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig:$PREFIX/share/pkgconfig" pkg-config --modversion glib-2.0
PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig:$PREFIX/share/pkgconfig" pkg-config --cflags --libs glib-2.0
