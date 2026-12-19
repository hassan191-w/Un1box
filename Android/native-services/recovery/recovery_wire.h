#ifndef UN1BOX_RECOVERY_WIRE_H
#define UN1BOX_RECOVERY_WIRE_H

#include <stddef.h>
#include <stdint.h>

/* Wire-format primitives shared by the Android Recovery bridge and its tests.
 * TCPUSB uses a packed 5-byte header; RPC uses 8-byte LE headers. */
#define URW_TCPUSB_HEADER_SIZE 5u
#define URW_RPC_HEADER_SIZE 8u
#define URW_TRANSFER_HEADER_SIZE 12u
#define URW_TCPUSB_HELLO_SIZE 12u
#define URW_TCPUSB_HELLO_MAGIC 0x42535554u
#define URW_TCPUSB_PROTOCOL_VERSION 1u
#define URW_MAX_TCPUSB_TRANSFER 32767u
#define URW_MAX_RPC_PAYLOAD (1u << 20)

static inline uint16_t urw_get_le16(const uint8_t *p)
{
    return (uint16_t)p[0] | ((uint16_t)p[1] << 8);
}

static inline uint32_t urw_get_le32(const uint8_t *p)
{
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) |
           ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static inline void urw_put_le16(uint8_t *p, uint16_t v)
{
    p[0] = (uint8_t)v;
    p[1] = (uint8_t)(v >> 8);
}

static inline void urw_put_le32(uint8_t *p, uint32_t v)
{
    p[0] = (uint8_t)v;
    p[1] = (uint8_t)(v >> 8);
    p[2] = (uint8_t)(v >> 16);
    p[3] = (uint8_t)(v >> 24);
}

struct urw_tcpusb_header {
    uint8_t address;
    uint8_t endpoint;
    uint8_t flags;
    int16_t length;
};

static inline int urw_tcpusb_encode(uint8_t out[URW_TCPUSB_HEADER_SIZE],
                                    const struct urw_tcpusb_header *h)
{
    if (!out || !h || h->length < -3)
        return -1;
    out[0] = h->address;
    out[1] = h->endpoint;
    out[2] = h->flags;
    urw_put_le16(out + 3, (uint16_t)h->length);
    return 0;
}

static inline int urw_tcpusb_decode(struct urw_tcpusb_header *h,
                                    const uint8_t in[URW_TCPUSB_HEADER_SIZE])
{
    if (!h || !in)
        return -1;
    h->address = in[0];
    h->endpoint = in[1];
    h->flags = in[2];
    {
        uint16_t raw = urw_get_le16(in + 3);
        int32_t signed_length = raw <= 0x7fffu ? (int32_t)raw : (int32_t)raw - 0x10000;
        if (signed_length < -3)
            return -1;
        h->length = (int16_t)signed_length;
    }
    return 0;
}

static inline int urw_tcpusb_hello_decode(const uint8_t *data, size_t length,
                                               uint32_t *max_transaction)
{
    if (!data || !max_transaction || length < URW_TCPUSB_HELLO_SIZE)
        return -1;
    if (urw_get_le32(data) != URW_TCPUSB_HELLO_MAGIC ||
        urw_get_le16(data + 4) != URW_TCPUSB_PROTOCOL_VERSION ||
        urw_get_le16(data + 6) != 0)
        return -1;
    *max_transaction = urw_get_le32(data + 8);
    return *max_transaction > 0 &&
           *max_transaction <= URW_MAX_TCPUSB_TRANSFER ? 0 : -1;
}

static inline int urw_rpc_encode(uint8_t out[URW_RPC_HEADER_SIZE],
                                 uint32_t operation, uint32_t length)
{
    if (!out || length > URW_MAX_RPC_PAYLOAD)
        return -1;
    urw_put_le32(out, operation);
    urw_put_le32(out + 4, length);
    return 0;
}

static inline int urw_rpc_decode(uint32_t *operation, uint32_t *length,
                                 const uint8_t in[URW_RPC_HEADER_SIZE])
{
    if (!operation || !length || !in)
        return -1;
    *operation = urw_get_le32(in);
    *length = urw_get_le32(in + 4);
    return *length <= URW_MAX_RPC_PAYLOAD ? 0 : -1;
}

static inline int urw_rpc_response_encode(uint8_t out[URW_RPC_HEADER_SIZE],
                                          int32_t result, uint32_t length)
{
    if (!out || length > URW_MAX_RPC_PAYLOAD)
        return -1;
    urw_put_le32(out, (uint32_t)result);
    urw_put_le32(out + 4, length);
    return 0;
}

static inline int urw_rpc_response_decode(int32_t *result, uint32_t *length,
                                          const uint8_t in[URW_RPC_HEADER_SIZE])
{
    if (!result || !length || !in)
        return -1;
    *result = (int32_t)urw_get_le32(in);
    *length = urw_get_le32(in + 4);
    return *length <= URW_MAX_RPC_PAYLOAD ? 0 : -1;
}

/* Control payload: bmRequestType, bRequest, wValue, wIndex, wLength,
 * timeout_ms, then OUT bytes (IN requests carry no trailing data). */
static inline int urw_control_header_encode(uint8_t out[URW_TRANSFER_HEADER_SIZE],
                                            uint8_t kind, uint8_t request,
                                            uint16_t value, uint16_t index,
                                            uint16_t length, uint32_t timeout_ms)
{
    if (!out)
        return -1;
    out[0] = kind;
    out[1] = request;
    urw_put_le16(out + 2, value);
    urw_put_le16(out + 4, index);
    urw_put_le16(out + 6, length);
    urw_put_le32(out + 8, timeout_ms);
    return 0;
}

/* Bulk/interrupt payload: endpoint, transfer length, timeout_ms, then OUT bytes. */
static inline int urw_data_header_encode(uint8_t out[URW_TRANSFER_HEADER_SIZE],
                                         uint32_t endpoint, uint32_t length,
                                         uint32_t timeout_ms)
{
    if (!out || length > URW_MAX_RPC_PAYLOAD - URW_TRANSFER_HEADER_SIZE)
        return -1;
    urw_put_le32(out, endpoint);
    urw_put_le32(out + 4, length);
    urw_put_le32(out + 8, timeout_ms);
    return 0;
}

#endif
