#include "../recovery_wire.h"
#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

static void test_tcpusb_header(void)
{
    uint8_t bytes[URW_TCPUSB_HEADER_SIZE];
    struct urw_tcpusb_header in = { .address = 0x7f, .endpoint = 0x81,
        .flags = 0x04, .length = 16384 }, out;
    const uint8_t expected[] = { 0x7f, 0x81, 0x04, 0x00, 0x40 };
    assert(urw_tcpusb_encode(bytes, &in) == 0);
    assert(memcmp(bytes, expected, sizeof(expected)) == 0);
    assert(urw_tcpusb_decode(&out, bytes) == 0);
    assert(out.address == in.address && out.endpoint == in.endpoint &&
           out.flags == in.flags && out.length == in.length);
    bytes[3] = 0xfe; bytes[4] = 0xff; /* -2: NAK/retry */
    assert(urw_tcpusb_decode(&out, bytes) == 0 && out.length == -2);
    bytes[3] = 0xfd; bytes[4] = 0xff; /* -3: STALL */
    assert(urw_tcpusb_decode(&out, bytes) == 0 && out.length == -3);
    bytes[3] = 0xff; bytes[4] = 0x7f; /* largest positive frame */
    assert(urw_tcpusb_decode(&out, bytes) == 0 && out.length == 32767);
    in.length = -4;
    assert(urw_tcpusb_encode(bytes, &in) != 0);
    bytes[3] = 0xfc; bytes[4] = 0xff; /* -4 is not a defined status */
    assert(urw_tcpusb_decode(&out, bytes) != 0);
}

static void test_tcpusb_hello(void)
{
    uint8_t hello[URW_TCPUSB_HELLO_SIZE] = {0};
    uint32_t maximum = 0;
    urw_put_le32(hello, URW_TCPUSB_HELLO_MAGIC);
    urw_put_le16(hello + 4, URW_TCPUSB_PROTOCOL_VERSION);
    urw_put_le16(hello + 6, 0);
    urw_put_le32(hello + 8, URW_MAX_TCPUSB_TRANSFER);
    assert(urw_tcpusb_hello_decode(hello, sizeof(hello), &maximum) == 0);
    assert(maximum == URW_MAX_TCPUSB_TRANSFER);
    assert(urw_tcpusb_hello_decode(hello, sizeof(hello) - 1, &maximum) != 0);
    urw_put_le32(hello, 0);
    assert(urw_tcpusb_hello_decode(hello, sizeof(hello), &maximum) != 0);
    urw_put_le32(hello, URW_TCPUSB_HELLO_MAGIC);
    urw_put_le16(hello + 4, 2);
    assert(urw_tcpusb_hello_decode(hello, sizeof(hello), &maximum) != 0);
    urw_put_le16(hello + 4, URW_TCPUSB_PROTOCOL_VERSION);
    urw_put_le32(hello + 8, URW_MAX_TCPUSB_TRANSFER + 1u);
    assert(urw_tcpusb_hello_decode(hello, sizeof(hello), &maximum) != 0);
}

static void test_rpc_headers(void)
{
    uint8_t bytes[URW_RPC_HEADER_SIZE];
    uint32_t op, length;
    int32_t result;
    assert(urw_rpc_encode(bytes, 3, 32780) == 0);
    assert(urw_rpc_decode(&op, &length, bytes) == 0);
    assert(op == 3 && length == 32780);
    assert(urw_rpc_encode(bytes, 3, URW_MAX_RPC_PAYLOAD + 1u) != 0);
    assert(urw_rpc_response_encode(bytes, -2, 0) == 0);
    assert(urw_rpc_response_decode(&result, &length, bytes) == 0);
    assert(result == -2 && length == 0);
    urw_put_le32(bytes + 4, URW_MAX_RPC_PAYLOAD + 1u);
    assert(urw_rpc_response_decode(&result, &length, bytes) != 0);
}

static void test_transfer_headers(void)
{
    uint8_t bytes[URW_TRANSFER_HEADER_SIZE];
    assert(urw_control_header_encode(bytes, 0x80, 6, 0x0100, 0, 18, 1000) == 0);
    assert(bytes[0] == 0x80 && bytes[1] == 6);
    assert(urw_get_le16(bytes + 2) == 0x0100);
    assert(urw_get_le16(bytes + 6) == 18);
    assert(urw_get_le32(bytes + 8) == 1000);
    assert(urw_data_header_encode(bytes, 0x81, 16384, 5000) == 0);
    assert(urw_get_le32(bytes) == 0x81);
    assert(urw_get_le32(bytes + 4) == 16384);
    assert(urw_get_le32(bytes + 8) == 5000);
    assert(urw_data_header_encode(bytes, 0x01, URW_MAX_RPC_PAYLOAD, 1) != 0);
}

int main(void)
{
    test_tcpusb_header();
    test_tcpusb_hello();
    test_rpc_headers();
    test_transfer_headers();
    puts("recovery wire-format tests passed");
    return 0;
}
