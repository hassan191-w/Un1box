#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
WIRE_OUT=$(mktemp "${TMPDIR:-/tmp}/un1box-recovery-wire.XXXXXX")
IO_OUT=$(mktemp "${TMPDIR:-/tmp}/un1box-recovery-io.XXXXXX")
trap 'rm -f "$WIRE_OUT" "$IO_OUT"' EXIT HUP INT TERM
"${CC:-cc}" -std=c11 -Wall -Wextra -Werror -pedantic \
    "$ROOT/tests/recovery_wire_test.c" -o "$WIRE_OUT"
"${CC:-cc}" -std=c11 -Wall -Wextra -Werror -pedantic -pthread \
    "$ROOT/tests/recovery_io_test.c" -o "$IO_OUT"
"$WIRE_OUT"
"$IO_OUT"
