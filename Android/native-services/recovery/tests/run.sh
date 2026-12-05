#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
WIRE_OUT=$(mktemp "${TMPDIR:-/tmp}/un1box-recovery-wire.XXXXXX")
IO_OUT=$(mktemp "${TMPDIR:-/tmp}/un1box-recovery-io.XXXXXX")
USB_OUT=$(mktemp "${TMPDIR:-/tmp}/un1box-recovery-tcpusb.XXXXXX")
trap 'rm -f "$WIRE_OUT" "$IO_OUT" "$USB_OUT"' EXIT HUP INT TERM
"${CC:-cc}" -std=c11 -Wall -Wextra -Werror -pedantic \
    "$ROOT/tests/recovery_wire_test.c" -o "$WIRE_OUT"
"${CC:-cc}" -std=c11 -Wall -Wextra -Werror -pedantic -pthread \
    "$ROOT/tests/recovery_io_test.c" -o "$IO_OUT"
"${CC:-cc}" -std=c11 -Wall -Wextra -Werror -pedantic -pthread \
    "$ROOT/recovery_tcpusb.c" "$ROOT/tests/recovery_tcpusb_test.c" -o "$USB_OUT"
"$WIRE_OUT"
"$IO_OUT"
"$USB_OUT"
