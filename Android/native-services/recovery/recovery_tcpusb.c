#define _POSIX_C_SOURCE 200809L
#include "recovery_tcpusb.h"
#include "recovery_io.h"
#include "recovery_wire.h"

#include <errno.h>
#include <string.h>
#include <time.h>

#define URW_TCPUSB_FLAG_SETUP   0x01u
#define URW_TCPUSB_FLAG_RESET   0x02u
#define URW_TCPUSB_FLAG_ENUMDONE 0x04u
#define URW_TCPUSB_FLAG_HELLO   0x08u
#define URW_TCPUSB_EP_CONTROL   0x7fu
#define URW_USB_DIR_IN          0x80u
#define URW_USB_EP0_PACKET      64u
static int urw_tcpusb_map_io(int result)
{
    if (result == URW_IO_TIMEOUT)
        return URW_TCPUSB_TIMEOUT;
    if (result == URW_IO_EOF)
        return URW_TCPUSB_DISCONNECTED;
    return URW_TCPUSB_IO_ERROR;
}

static int urw_tcpusb_remaining(int64_t deadline, uint32_t *remaining)
{
    int64_t now = urw_monotonic_ms();
    if (now < 0)
        return URW_TCPUSB_IO_ERROR;
    if (now > deadline)
        return URW_TCPUSB_TIMEOUT;
    int64_t value = deadline - now;
    *remaining = value > UINT32_MAX ? UINT32_MAX : (uint32_t)value;
    return 0;
}

static void urw_sleep_one_ms(void)
{
    struct timespec delay = { .tv_sec = 0, .tv_nsec = 1000000L };
    while (nanosleep(&delay, &delay) != 0 && errno == EINTR) {
    }
}

int urw_tcpusb_packet(struct urw_tcpusb *usb, uint8_t endpoint, uint8_t flags,
                      uint8_t *data, uint16_t length, uint32_t timeout_ms,
                      size_t *transferred)
{
    uint8_t request[URW_TCPUSB_HEADER_SIZE];
    uint8_t response[URW_TCPUSB_HEADER_SIZE];
    struct urw_tcpusb_header outgoing, incoming;
    int rc;
    if (transferred)
        *transferred = 0;
    int64_t start = urw_monotonic_ms();
    if (start < 0)
        return URW_TCPUSB_IO_ERROR;
    int64_t deadline = start + timeout_ms;
    uint32_t remaining;
    if (!usb || usb->fd < 0 || length > URW_MAX_TCPUSB_TRANSFER ||
        (length && !data) || (usb->max_transaction && length > usb->max_transaction))
        return URW_TCPUSB_IO_ERROR;

    outgoing.address = usb->address;
    outgoing.endpoint = endpoint;
    outgoing.flags = flags;
    outgoing.length = (int16_t)length;
    if (urw_tcpusb_encode(request, &outgoing) != 0)
        return URW_TCPUSB_IO_ERROR;

    rc = urw_tcpusb_remaining(deadline, &remaining);
    if (rc != 0)
        return rc;
    rc = urw_send_all(usb->fd, request, sizeof(request), remaining);
    if (rc != URW_IO_OK)
        return urw_tcpusb_map_io(rc);
    if (!(endpoint & URW_USB_DIR_IN) && length) {
        rc = urw_tcpusb_remaining(deadline, &remaining);
        if (rc != 0)
            return rc;
        rc = urw_send_all(usb->fd, data, length, remaining);
        if (rc != URW_IO_OK)
            return urw_tcpusb_map_io(rc);
    }
    rc = urw_tcpusb_remaining(deadline, &remaining);
    if (rc != 0)
        return rc;
    rc = urw_recv_all(usb->fd, response, sizeof(response), remaining);
    if (rc != URW_IO_OK)
        return urw_tcpusb_map_io(rc);
    if (urw_tcpusb_decode(&incoming, response) != 0 ||
        incoming.endpoint != endpoint)
        return URW_TCPUSB_IO_ERROR;

    usb->address = incoming.address;
    if (incoming.length < 0)
        return incoming.length;
    if ((uint16_t)incoming.length > length)
        return URW_TCPUSB_IO_ERROR;
    if ((endpoint & URW_USB_DIR_IN) && incoming.length) {
        rc = urw_tcpusb_remaining(deadline, &remaining);
        if (rc != 0)
            return rc;
        rc = urw_recv_all(usb->fd, data, (size_t)incoming.length, remaining);
        if (rc != URW_IO_OK)
            return urw_tcpusb_map_io(rc);
    }
    if (transferred)
        *transferred = (size_t)incoming.length;
    return incoming.length;
}

int urw_tcpusb_transfer(struct urw_tcpusb *usb, uint8_t endpoint,
                        uint8_t *data, uint16_t length, uint8_t flags,
                        uint32_t timeout_ms, size_t *transferred)
{
    if (transferred)
        *transferred = 0;
    int64_t start = urw_monotonic_ms();
    if (start < 0)
        return URW_TCPUSB_IO_ERROR;
    int64_t deadline = start + timeout_ms;
    for (;;) {
        int64_t now = urw_monotonic_ms();
        if (now < 0)
            return URW_TCPUSB_IO_ERROR;
        if (now > deadline)
            return URW_TCPUSB_TIMEOUT;
        uint32_t remaining = (uint32_t)(deadline - now);
        size_t count = 0;
        int rc = urw_tcpusb_packet(usb, endpoint, flags, data, length,
                                   remaining, &count);
        if (rc != URW_TCPUSB_NAK) {
            if (rc >= 0 && transferred)
                *transferred = count;
            return rc;
        }
        urw_sleep_one_ms();
    }
}

int urw_tcpusb_hello(struct urw_tcpusb *usb, uint32_t timeout_ms)
{
    uint8_t reply[URW_TCPUSB_HELLO_SIZE];
    size_t received = 0;
    int rc = urw_tcpusb_transfer(usb, URW_USB_DIR_IN | URW_TCPUSB_EP_CONTROL,
                                 reply, sizeof(reply), URW_TCPUSB_FLAG_HELLO,
                                 timeout_ms, &received);
    if (rc != (int)sizeof(reply) || received != sizeof(reply))
        return URW_TCPUSB_IO_ERROR;
    return urw_tcpusb_hello_decode(reply, received, &usb->max_transaction) == 0
        ? URW_IO_OK : URW_TCPUSB_IO_ERROR;
}

static int urw_tcpusb_zero_stage(struct urw_tcpusb *usb, uint8_t endpoint,
                                 uint32_t timeout_ms)
{
    size_t count = 0;
    int rc = urw_tcpusb_transfer(usb, endpoint, NULL, 0, 0, timeout_ms, &count);
    if (rc != 0)
        return rc;
    return count == 0 ? 0 : URW_TCPUSB_IO_ERROR;
}

int urw_tcpusb_control(struct urw_tcpusb *usb, uint8_t kind, uint8_t request,
                       uint16_t value, uint16_t index, uint8_t *data,
                       uint16_t length, uint32_t timeout_ms,
                       size_t *transferred)
{
    uint8_t setup[8];
    size_t count = 0, done = 0;
    int rc;
    int incoming = (kind & URW_USB_DIR_IN) != 0;

    if (transferred)
        *transferred = 0;
    if (!usb || (length && !data))
        return URW_TCPUSB_IO_ERROR;

    setup[0] = kind;
    setup[1] = request;
    urw_put_le16(setup + 2, value);
    urw_put_le16(setup + 4, index);
    urw_put_le16(setup + 6, length);
    rc = urw_tcpusb_transfer(usb, 0, setup, sizeof(setup),
                             URW_TCPUSB_FLAG_SETUP, timeout_ms, &count);
    if (rc < 0)
        return rc;
    if (rc != (int)sizeof(setup) || count != sizeof(setup))
        return URW_TCPUSB_IO_ERROR;

    if (incoming) {
        while (done < length) {
            uint16_t chunk = (uint16_t)(length - done);
            if (chunk > URW_USB_EP0_PACKET)
                chunk = URW_USB_EP0_PACKET;
            rc = urw_tcpusb_transfer(usb, URW_USB_DIR_IN, data + done,
                                     chunk, 0, timeout_ms, &count);
            if (rc < 0)
                return rc;
            done += count;
            if (count < chunk)
                break;
        }
        rc = urw_tcpusb_zero_stage(usb, 0, timeout_ms);
    } else {
        while (done < length) {
            uint16_t chunk = (uint16_t)(length - done);
            if (chunk > URW_USB_EP0_PACKET)
                chunk = URW_USB_EP0_PACKET;
            rc = urw_tcpusb_transfer(usb, 0, data + done, chunk, 0,
                                     timeout_ms, &count);
            if (rc < 0)
                return rc;
            if (rc != chunk || count != chunk)
                return URW_TCPUSB_IO_ERROR;
            done += count;
        }
        rc = urw_tcpusb_zero_stage(usb, URW_USB_DIR_IN, timeout_ms);
    }
    if (rc != 0)
        return rc;
    if (transferred)
        *transferred = done;
    return 0;
}


static int urw_utf16le_to_utf8(const uint8_t *input, size_t input_length,
                               char *output, size_t output_capacity)
{
    size_t in = 0, out = 0;
    if (!input || !output || !output_capacity || (input_length & 1u))
        return URW_TCPUSB_IO_ERROR;
    while (in + 1 < input_length) {
        uint32_t cp = urw_get_le16(input + in);
        in += 2;
        if (cp >= 0xd800 && cp <= 0xdbff) {
            if (in + 1 >= input_length)
                return URW_TCPUSB_IO_ERROR;
            uint32_t low = urw_get_le16(input + in);
            if (low < 0xdc00 || low > 0xdfff)
                return URW_TCPUSB_IO_ERROR;
            in += 2;
            cp = 0x10000 + (((cp - 0xd800) << 10) | (low - 0xdc00));
        } else if (cp >= 0xdc00 && cp <= 0xdfff) {
            return URW_TCPUSB_IO_ERROR;
        }
        uint8_t encoded[4];
        size_t n;
        if (cp < 0x80) {
            encoded[0] = (uint8_t)cp; n = 1;
        } else if (cp < 0x800) {
            encoded[0] = (uint8_t)(0xc0 | (cp >> 6));
            encoded[1] = (uint8_t)(0x80 | (cp & 0x3f)); n = 2;
        } else if (cp < 0x10000) {
            encoded[0] = (uint8_t)(0xe0 | (cp >> 12));
            encoded[1] = (uint8_t)(0x80 | ((cp >> 6) & 0x3f));
            encoded[2] = (uint8_t)(0x80 | (cp & 0x3f)); n = 3;
        } else {
            encoded[0] = (uint8_t)(0xf0 | (cp >> 18));
            encoded[1] = (uint8_t)(0x80 | ((cp >> 12) & 0x3f));
            encoded[2] = (uint8_t)(0x80 | ((cp >> 6) & 0x3f));
            encoded[3] = (uint8_t)(0x80 | (cp & 0x3f)); n = 4;
        }
        if (out + n >= output_capacity)
            return URW_TCPUSB_IO_ERROR;
        memcpy(output + out, encoded, n);
        out += n;
    }
    output[out] = '\\0';
    return (int)out;
}

int urw_tcpusb_device_descriptor(struct urw_tcpusb *usb,
                                 uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE],
                                 uint32_t timeout_ms)
{
    size_t received = 0;
    int rc = urw_tcpusb_control(usb, 0x80, 6, 0x0100, 0, descriptor,
                                URW_USB_DEVICE_DESCRIPTOR_SIZE, timeout_ms, &received);
    if (rc != 0)
        return rc;
    if (received != URW_USB_DEVICE_DESCRIPTOR_SIZE ||
        descriptor[0] != URW_USB_DEVICE_DESCRIPTOR_SIZE || descriptor[1] != 1)
        return URW_TCPUSB_IO_ERROR;
    return 0;
}

int urw_tcpusb_get_serial(struct urw_tcpusb *usb,
                           const uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE],
                           char *serial, size_t serial_capacity, uint32_t timeout_ms)
{
    uint8_t serial_descriptor[255];
    size_t received = 0;
    int rc;
    if (!usb || !descriptor || !serial || serial_capacity == 0)
        return URW_TCPUSB_IO_ERROR;
    serial[0] = '\0';
    if (descriptor[16] == 0)
        return 0;
    rc = urw_tcpusb_control(usb, 0x80, 6,
                            (uint16_t)(0x0300u | descriptor[16]), 0x0409,
                            serial_descriptor, sizeof(serial_descriptor),
                            timeout_ms, &received);
    if (rc != 0)
        return rc;
    if (received < 2 || serial_descriptor[1] != 3 ||
        serial_descriptor[0] > received || serial_descriptor[0] < 2 ||
        (serial_descriptor[0] & 1u))
        return URW_TCPUSB_IO_ERROR;
    return urw_utf16le_to_utf8(serial_descriptor + 2,
                               serial_descriptor[0] - 2,
                               serial, serial_capacity);
}

int urw_tcpusb_configure(struct urw_tcpusb *usb,
                         const uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE],
                         struct urw_usb_device_info *info, uint32_t timeout_ms)
{
    uint8_t config_header[9];
    uint8_t config[URW_USB_CONFIG_DESCRIPTOR_MAX];
    size_t received = 0;
    int rc;
    if (!usb || !descriptor || !info)
        return URW_TCPUSB_IO_ERROR;
    memset(info, 0, sizeof(*info));
    memcpy(info->descriptor, descriptor, URW_USB_DEVICE_DESCRIPTOR_SIZE);
    info->product_id = urw_get_le16(descriptor + 10);

    rc = urw_tcpusb_control(usb, 0x00, 5, 1, 0, NULL, 0, timeout_ms, &received);
    if (rc != 0)
        return rc;
    rc = urw_tcpusb_control(usb, 0x80, 6, 0x0200, 0, config_header,
                            sizeof(config_header), timeout_ms, &received);
    if (rc != 0 || received != sizeof(config_header) ||
        config_header[0] < sizeof(config_header) || config_header[1] != 2)
        return URW_TCPUSB_IO_ERROR;
    uint16_t total = urw_get_le16(config_header + 2);
    if (total < sizeof(config_header) || total > sizeof(config))
        return URW_TCPUSB_IO_ERROR;
    rc = urw_tcpusb_control(usb, 0x80, 6, 0x0200, 0, config, total,
                            timeout_ms, &received);
    if (rc != 0 || received != total || config[1] != 2 || config[5] == 0)
        return URW_TCPUSB_IO_ERROR;
    rc = urw_tcpusb_control(usb, 0x00, 9, config[5], 0, NULL, 0,
                            timeout_ms, &received);
    if (rc != 0)
        return rc;

    rc = urw_tcpusb_get_serial(usb, descriptor, info->serial,
                                sizeof(info->serial), timeout_ms);
    if (rc < 0)
        return rc;
    return 0;
}

int urw_tcpusb_reset_and_enumdone(struct urw_tcpusb *usb, uint32_t timeout_ms)
{
    int rc = urw_tcpusb_reset(usb, timeout_ms);
    if (rc != 0)
        return rc;
    struct timespec settle = { .tv_sec = 0, .tv_nsec = 50000000L };
    while (nanosleep(&settle, &settle) != 0 && errno == EINTR) {
    }
    rc = urw_tcpusb_enumdone(usb, timeout_ms);
    if (rc != 0)
        return rc;
    settle.tv_sec = 0;
    settle.tv_nsec = 50000000L;
    while (nanosleep(&settle, &settle) != 0 && errno == EINTR) {
    }
    return 0;
}

int urw_tcpusb_start_device(struct urw_tcpusb *usb,
                            struct urw_usb_device_info *info, uint32_t timeout_ms)
{
    uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE];
    if (!usb || !info)
        return URW_TCPUSB_IO_ERROR;
    int rc = urw_tcpusb_hello(usb, timeout_ms);
    if (rc != 0)
        return rc;
    rc = urw_tcpusb_reset_and_enumdone(usb, timeout_ms);
    if (rc != 0)
        return rc;
    rc = urw_tcpusb_device_descriptor(usb, descriptor, timeout_ms);
    if (rc != 0)
        return rc;
    return urw_tcpusb_configure(usb, descriptor, info, timeout_ms);
}

int urw_tcpusb_reset(struct urw_tcpusb *usb, uint32_t timeout_ms)
{
    size_t count = 0;
    int rc = urw_tcpusb_transfer(usb, 0, NULL, 0, URW_TCPUSB_FLAG_RESET,
                                 timeout_ms, &count);
    if (rc != 0)
        return rc;
    if (count != 0)
        return URW_TCPUSB_IO_ERROR;
    usb->address = 0;
    return 0;
}

int urw_tcpusb_enumdone(struct urw_tcpusb *usb, uint32_t timeout_ms)
{
    size_t count = 0;
    int rc = urw_tcpusb_transfer(usb, 0, NULL, 0, URW_TCPUSB_FLAG_ENUMDONE,
                                 timeout_ms, &count);
    if (rc != 0)
        return rc;
    return count == 0 ? 0 : URW_TCPUSB_IO_ERROR;
}
