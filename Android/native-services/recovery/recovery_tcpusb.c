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
    if (!usb || usb->fd < 0 || length > URW_MAX_TCPUSB_TRANSFER ||
        (length && !data) || (usb->max_transaction && length > usb->max_transaction))
        return URW_TCPUSB_IO_ERROR;

    outgoing.address = usb->address;
    outgoing.endpoint = endpoint;
    outgoing.flags = flags;
    outgoing.length = (int16_t)length;
    if (urw_tcpusb_encode(request, &outgoing) != 0)
        return URW_TCPUSB_IO_ERROR;

    rc = urw_send_all(usb->fd, request, sizeof(request), timeout_ms);
    if (rc != URW_IO_OK)
        return urw_tcpusb_map_io(rc);
    if (!(endpoint & URW_USB_DIR_IN) && length) {
        rc = urw_send_all(usb->fd, data, length, timeout_ms);
        if (rc != URW_IO_OK)
            return urw_tcpusb_map_io(rc);
    }
    rc = urw_recv_all(usb->fd, response, sizeof(response), timeout_ms);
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
        rc = urw_recv_all(usb->fd, data, (size_t)incoming.length, timeout_ms);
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
    return rc == 0 && count == 0 ? 0 : URW_IO_ERROR;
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
        return URW_IO_ERROR;

    setup[0] = kind;
    setup[1] = request;
    urw_put_le16(setup + 2, value);
    urw_put_le16(setup + 4, index);
    urw_put_le16(setup + 6, length);
    rc = urw_tcpusb_transfer(usb, 0, setup, sizeof(setup),
                             URW_TCPUSB_FLAG_SETUP, timeout_ms, &count);
    if (rc != (int)sizeof(setup) || count != sizeof(setup))
        return URW_IO_ERROR;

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
            if (rc != chunk || count != chunk)
                return URW_IO_ERROR;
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

int urw_tcpusb_reset(struct urw_tcpusb *usb, uint32_t timeout_ms)
{
    size_t count = 0;
    int rc = urw_tcpusb_transfer(usb, 0, NULL, 0, URW_TCPUSB_FLAG_RESET,
                                 timeout_ms, &count);
    if (rc != 0 || count != 0)
        return URW_IO_ERROR;
    usb->address = 0;
    return 0;
}

int urw_tcpusb_enumdone(struct urw_tcpusb *usb, uint32_t timeout_ms)
{
    size_t count = 0;
    int rc = urw_tcpusb_transfer(usb, 0, NULL, 0, URW_TCPUSB_FLAG_ENUMDONE,
                                 timeout_ms, &count);
    return rc == 0 && count == 0 ? 0 : URW_IO_ERROR;
}
