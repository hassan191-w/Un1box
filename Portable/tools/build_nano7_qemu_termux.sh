#!/data/data/com.termux/files/usr/bin/bash
# Build the upstream NanoEmu nano7 QEMU machine locally on Termux.
# This downloads upstream source into the user's private cache; it does not
# vendor NanoEmu or firmware/capture files into Un1box.
set -euo pipefail

if [ -z "${PREFIX:-}" ] || [ ! -x "$PREFIX/bin/pkg" ]; then
    echo "This helper is for Termux on Android." >&2
    exit 2
fi

ROOT="${NANO7_WORKDIR:-$HOME/.cache/un1box-nano7}"
SRC="$ROOT/NanoEmu"
PIN="5ba19fa15a9b267476ccaefb6c01eb64f26003c7"
EMULATOR="$SRC/emulator"
JOBS="${NANO7_BUILD_JOBS:-2}"

case "$JOBS" in
    ''|*[!0-9]*|0) echo "NANO7_BUILD_JOBS must be a positive integer." >&2; exit 2 ;;
esac

# QEMU's configure/build needs several GB for source, objects and the binary.
FREE_KB=$(df -Pk "$HOME" | awk 'NR==2 {print $4}')
if [ -z "$FREE_KB" ] || [ "$FREE_KB" -lt 5242880 ]; then
    echo "At least 5 GiB of free storage is required; current free space is insufficient." >&2
    exit 2
fi

echo "[nano7] Installing Termux build dependencies..."
pkg install -y bash clang git make ninja pkg-config glib pixman zlib libffi \
    python meson patch curl tar sed grep gawk coreutils

mkdir -p "$ROOT"
if [ ! -d "$SRC/.git" ]; then
    echo "[nano7] Cloning upstream NanoEmu..."
    git clone https://github.com/tenspav/NanoEmu.git "$SRC"
fi

echo "[nano7] Checking out reviewed upstream revision $PIN..."
git -C "$SRC" fetch --depth 1 origin "$PIN"
git -C "$SRC" checkout --detach "$PIN"

mkdir -p "$EMULATOR/sysroot/root/usr/bin"
ln -sf "$PREFIX/bin/pkg-config" "$EMULATOR/sysroot/root/usr/bin/pkg-config"

# The upstream Linux build wrapper is for Ubuntu's extracted .deb sysroot.
# Temporarily replace only its pkg-config shim with Termux's native one.
WRAPPER="$EMULATOR/tools/pkg-config"
BACKUP="$WRAPPER.un1box-backup"
if [ ! -f "$WRAPPER" ]; then
    echo "Expected upstream pkg-config wrapper is missing: $WRAPPER" >&2
    exit 2
fi
if [ -e "$BACKUP" ]; then
    echo "Stale wrapper backup exists: $BACKUP" >&2
    exit 2
fi
cp "$WRAPPER" "$BACKUP"

TMPBIN=$(mktemp -d)
cleanup() {
    if [ -f "$BACKUP" ]; then
        mv -f "$BACKUP" "$WRAPPER"
    fi
    rm -rf "$TMPBIN"
}
trap cleanup EXIT INT TERM

cat > "$WRAPPER" <<EOF
#!/data/data/com.termux/files/usr/bin/sh
exec "$PREFIX/bin/pkg-config" "\$@"
EOF
chmod +x "$WRAPPER"

# Limit parallelism on phones with modest RAM; upstream build.sh uses nproc.
cat > "$TMPBIN/nproc" <<EOF
#!/data/data/com.termux/files/usr/bin/sh
echo "$JOBS"
EOF
chmod +x "$TMPBIN/nproc"
export PATH="$TMPBIN:$PREFIX/bin:$PATH"

echo "[nano7] Building QEMU 9.1.2 + nano7 machine (jobs=$JOBS)..."
(
    cd "$EMULATOR"
    ./build.sh
)

QEMU="$EMULATOR/build/qemu-system-arm"
if [ ! -x "$QEMU" ]; then
    echo "Build script finished but qemu-system-arm is missing." >&2
    exit 1
fi

echo "[nano7] Checking that QEMU registered the nano7 machine..."
if ! "$QEMU" -machine help 2>&1 | grep -q 'nano7'; then
    echo "QEMU built, but the nano7 machine was not listed." >&2
    exit 1
fi

cat > "$ROOT/build-info.txt" <<EOF
NanoEmu revision: $PIN
QEMU version: 9.1.2
Host: Termux / Android
Jobs: $JOBS
Binary: $QEMU
Machine check: passed (-machine help lists nano7)
Boot check: NOT RUN (requires a compatible private capture or a complete cold-boot input set)
EOF

echo
echo "[nano7] SUCCESS: nano7 QEMU machine built and registered."
echo "[nano7] Binary: $QEMU"
echo "[nano7] Build record: $ROOT/build-info.txt"
echo "[nano7] No firmware or device capture was downloaded."
