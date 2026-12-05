#define _POSIX_C_SOURCE 200809L
#include "../recovery_tcpusb.h"
#include "../recovery_io.h"
#include "../recovery_wire.h"
#include <assert.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

struct server_args { int fd; int scenario; };

static struct urw_tcpusb_header receive_header(int fd)
{
    uint8_t bytes[URW_TCPUSB_HEADER_SIZE];
    struct urw_tcpusb_header header;
    assert(urw_recv_all(fd, bytes, sizeof(bytes), 2000) == URW_IO_OK);
    assert(urw_tcpusb_decode(&header, bytes) == 0);
    return header;
}

static void send_reply(int fd, uint8_t address, uint8_t endpoint,
                       int16_t length, const uint8_t *data)
{
    uint8_t bytes[URW_TCPUSB_HEADER_SIZE];
    struct urw_tcpusb_header header = { address, endpoint, 0, length };
    assert(urw_tcpusb_encode(bytes, &header) == 0);
    assert(urw_send_all(fd, bytes, sizeof(bytes), 2000) == URW_IO_OK);
    if (length > 0 && (endpoint & 0x80))
        assert(urw_send_all(fd, data, (size_t)length, 2000) == URW_IO_OK);
}

static void *mock_device(void *opaque)
{
    struct server_args *args = opaque;
    if (args->scenario == 1) {
        struct urw_tcpusb_header h = receive_header(args->fd);
        assert(h.address == 0 && h.endpoint == 0xff && h.flags == 0x08 && h.length == 12);
        uint8_t hello[URW_TCPUSB_HELLO_SIZE] = {0};
        urw_put_le32(hello, URW_TCPUSB_HELLO_MAGIC);
        urw_put_le16(hello + 4, URW_TCPUSB_PROTOCOL_VERSION);
        urw_put_le32(hello + 8, URW_MAX_TCPUSB_TRANSFER);
        send_reply(args->fd, 0, 0xff, sizeof(hello), hello);
    } else if (args->scenario == 2) {
        struct urw_tcpusb_header h = receive_header(args->fd);
        assert(h.endpoint == 0x81 && h.length == 4);
        send_reply(args->fd, 0, h.endpoint, -2, NULL);
        h = receive_header(args->fd);
        assert(h.endpoint == 0x81 && h.length == 4);
        const uint8_t data[] = {1, 2, 3, 4};
        send_reply(args->fd, 1, h.endpoint, sizeof(data), data);
    } else if (args->scenario == 3) {
        struct urw_tcpusb_header h = receive_header(args->fd);
        uint8_t setup[8];
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, sizeof(setup), 2000) == URW_IO_OK);
        assert(setup[0] == 0x80 && setup[1] == 6);
        assert(urw_get_le16(setup + 2) == 0x0100 && urw_get_le16(setup + 6) == 4);
        send_reply(args->fd, 0, 0, 8, NULL);
        h = receive_header(args->fd);
        assert(h.endpoint == 0x80 && h.length == 4);
        const uint8_t descriptor[] = {18, 1, 0, 2};
        send_reply(args->fd, 0, 0x80, sizeof(descriptor), descriptor);
        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.length == 0);
        send_reply(args->fd, 0, 0, 0, NULL);

    } else if (args->scenario == 4) {
        struct urw_tcpusb_header h = receive_header(args->fd);
        assert(h.endpoint == 0xff && h.flags == 0x08 && h.length == 12);
        uint8_t hello[12] = {0};
        urw_put_le32(hello, URW_TCPUSB_HELLO_MAGIC);
        urw_put_le16(hello + 4, URW_TCPUSB_PROTOCOL_VERSION);
        urw_put_le32(hello + 8, URW_MAX_TCPUSB_TRANSFER);
        send_reply(args->fd, 0, 0xff, 12, hello);

        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.flags == 0x02 && h.length == 0);
        send_reply(args->fd, 0, 0, 0, NULL);
        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.flags == 0x04 && h.length == 0);
        send_reply(args->fd, 0, 0, 0, NULL);

        const uint8_t device[] = {18, 1, 0, 2, 0, 0, 0, 64, 0xac, 0x05, 0x27, 0x12, 0, 1, 0, 0, 1, 1};
        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        uint8_t setup[8];
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[0] == 0x80 && setup[1] == 6 && urw_get_le16(setup + 2) == 0x0100);
        send_reply(args->fd, 0, 0, 8, NULL);
        h = receive_header(args->fd);
        assert(h.endpoint == 0x80 && h.length == 18);
        send_reply(args->fd, 0, 0x80, 18, device);
        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.length == 0);
        send_reply(args->fd, 0, 0, 0, NULL);

        /* SET_ADDRESS 1 */
        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[1] == 5 && urw_get_le16(setup + 2) == 1);
        send_reply(args->fd, 0, 0, 8, NULL);
        h = receive_header(args->fd);
        assert(h.endpoint == 0x80 && h.length == 0);
        send_reply(args->fd, 1, 0x80, 0, NULL);

        const uint8_t config[] = {9, 2, 9, 0, 1, 1, 0, 0x80, 50};
        for (int pass = 0; pass < 2; pass++) {
            h = receive_header(args->fd);
            assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
            assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
            assert(setup[1] == 6 && urw_get_le16(setup + 2) == 0x0200);
            send_reply(args->fd, 1, 0, 8, NULL);
            h = receive_header(args->fd);
            assert(h.endpoint == 0x80 && h.length == (pass == 0 ? 9 : 9));
            send_reply(args->fd, 1, 0x80, 9, config);
            h = receive_header(args->fd);
            assert(h.endpoint == 0 && h.length == 0);
            send_reply(args->fd, 1, 0, 0, NULL);
        }

        /* SET_CONFIGURATION 1 */
        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[1] == 9 && urw_get_le16(setup + 2) == 1);
        send_reply(args->fd, 1, 0, 8, NULL);
        h = receive_header(args->fd);
        assert(h.endpoint == 0x80 && h.length == 0);
        send_reply(args->fd, 1, 0x80, 0, NULL);

        /* Serial string descriptor */
        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[1] == 6 && urw_get_le16(setup + 2) == 0x0301);
        assert(urw_get_le16(setup + 4) == 0x0409);
        send_reply(args->fd, 1, 0, 8, NULL);
        h = receive_header(args->fd);
        assert(h.endpoint == 0x80 && h.length == 255);
        const uint8_t serial[] = {4, 3, 'A', 0};
        send_reply(args->fd, 1, 0x80, 4, serial);
        h = receive_header(args->fd);
        assert(h.endpoint == 0 && h.length == 0);
        send_reply(args->fd, 1, 0, 0, NULL);
    }
    return NULL;
}

static void run_server_case(struct urw_tcpusb *usb, int sockets[2],
                            pthread_t *thread, struct server_args *args, int scenario)
{
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == 0);
    args->fd = sockets[1];
    args->scenario = scenario;
    usb->fd = sockets[0];
    usb->address = 0;
    usb->max_transaction = 0;
    assert(pthread_create(thread, NULL, mock_device, args) == 0);
}

static void finish_server_case(int sockets[2], pthread_t thread)
{
    assert(pthread_join(thread, NULL) == 0);
    close(sockets[0]);
    close(sockets[1]);
}

int main(void)
{
    struct urw_tcpusb usb = { .fd = -1, .address = 0, .max_transaction = 0 };
    int sockets[2];
    pthread_t thread;
    struct server_args args;

    run_server_case(&usb, sockets, &thread, &args, 1);
    assert(urw_tcpusb_hello(&usb, 2000) == 0);
    assert(usb.max_transaction == URW_MAX_TCPUSB_TRANSFER);
    finish_server_case(sockets, thread);

    run_server_case(&usb, sockets, &thread, &args, 2);
    usb.max_transaction = URW_MAX_TCPUSB_TRANSFER;
    uint8_t bulk[4] = {0};
    size_t count = 0;
    assert(urw_tcpusb_transfer(&usb, 0x81, bulk, sizeof(bulk), 0, 2000, &count) == 4);
    assert(count == 4 && usb.address == 1);
    assert(memcmp(bulk, (uint8_t[]){1, 2, 3, 4}, 4) == 0);
    finish_server_case(sockets, thread);

    run_server_case(&usb, sockets, &thread, &args, 3);
    uint8_t descriptor[4] = {0};
    count = 0;
    assert(urw_tcpusb_control(&usb, 0x80, 6, 0x0100, 0, descriptor,
                              sizeof(descriptor), 2000, &count) == 0);
    assert(count == sizeof(descriptor));
    assert(memcmp(descriptor, (uint8_t[]){18, 1, 0, 2}, 4) == 0);
    finish_server_case(sockets, thread);

    run_server_case(&usb, sockets, &thread, &args, 4);
    struct urw_usb_device_info info;
    assert(urw_tcpusb_start_device(&usb, &info, 2000) == 0);
    assert(info.product_id == 0x1227);
    assert(strcmp(info.serial, "A") == 0);
    finish_server_case(sockets, thread);

    puts("recovery TCPUSB tests passed");
    return 0;
}
