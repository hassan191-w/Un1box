#!/usr/bin/env python3
"""Patch the pinned LGPL libirecovery source with Un1box's private TCPUSB RPC transport."""
from pathlib import Path
import re
import sys

if len(sys.argv) != 4:
    raise SystemExit("usage: patch-libirecovery.py LIBIRECOVERY_C TRANSPORT_INC IRECOVERY_TOOL_C")
source = Path(sys.argv[1])
transport = Path(sys.argv[2])
tool = Path(sys.argv[3])
s = source.read_text()
marker = "/* UN1BOX_QEMU_TRANSPORT_V1 */"
if marker in s:
    raise SystemExit("source is already patched")
anchor = "static int check_context("
if s.count(anchor) != 1:
    raise SystemExit("pinned libirecovery anchor count mismatch")
s = s.replace(anchor, marker + "\n" + transport.read_text() + "\n" + anchor, 1)
branches = {
    "irecv_open_with_ecid": "return qopen(pclient, ecid);",
    "irecv_usb_control_transfer": "return qcontrol(bm_request_type, b_request, w_value, w_index, data, w_length, timeout);",
    "irecv_usb_bulk_transfer": "return qbulk(endpoint, data, length, transferred, timeout);",
    "irecv_usb_interrupt_transfer": "return qbulk(endpoint, data, length, transferred, timeout);",
    "irecv_usb_set_configuration": "return qcontrol(0, 9, configuration, 0, NULL, 0, 1000) < 0 ? IRECV_E_USB_CONFIGURATION : IRECV_E_SUCCESS;",
    "irecv_usb_set_interface": "client->usb_interface = usb_interface; client->usb_alt_interface = usb_alt_interface; return usb_interface ? (qcontrol(1, 11, usb_alt_interface, usb_interface, NULL, 0, 1000) < 0 ? IRECV_E_USB_INTERFACE : IRECV_E_SUCCESS) : IRECV_E_SUCCESS;",
    "irecv_reset": "return qrpc(4, NULL, 0, NULL, 0) < 0 ? IRECV_E_UNKNOWN_ERROR : IRECV_E_SUCCESS;",
    "irecv_device_event_subscribe": "return qsubscribe(context, callback, user_data);",
    "irecv_device_event_unsubscribe": "return qunsubscribe(context);",
    "irecv_cleanup": "if (client) client->handle = NULL;",
}
for name, body in branches.items():
    pattern = r"\n(?:static )?(?:IRECV_API )?(?:irecv_error_t|int) " + re.escape(name) + r"\([^;]*?\)\n\{"
    matches = list(re.finditer(pattern, s))
    if len(matches) != 1:
        raise SystemExit("expected exactly one pinned function " + name + ", found " + str(len(matches)))
    pos = matches[0].end()
    s = s[:pos] + '\n    if (getenv("IRECV_QEMU_SOCKET")) { ' + body + ' }\n' + s[pos:]
source.write_text(s)

# Expose the raw USB PID in query output so the Android worker can distinguish
# the DFU and Recovery enumerations.
tool_source = tool.read_text()
needle = 'printf("CPID: 0x%04x\\n", devinfo->cpid);'
if tool_source.count(needle) != 1:
    raise SystemExit("pinned irecovery CPID output anchor count mismatch")
tool_source = tool_source.replace(
    needle,
    needle + '\n\t\tprintf("PID: 0x%04x\\n", devinfo->pid);',
    1,
)
tool.write_text(tool_source)
