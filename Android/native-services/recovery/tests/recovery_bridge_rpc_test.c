#define _POSIX_C_SOURCE 200809L
#define main un1box_recovery_bridge_entry
#include "../recovery_bridge.c"
#undef main

#include <assert.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

struct mock_args { int fd; int scenario; };

static struct urw_tcpusb_header read_frame(int fd)
{
    uint8_t bytes[URW_TCPUSB_HEADER_SIZE];
    struct urw_tcpusb_header h;
    assert(urw_recv_all(fd, bytes, sizeof(bytes), 2000) == URW_IO_OK);
    assert(urw_tcpusb_decode(&h, bytes) == 0);
    return h;
}

static void write_frame(int fd, uint8_t address, uint8_t endpoint,
                        int16_t length, const uint8_t *data)
{
    uint8_t bytes[URW_TCPUSB_HEADER_SIZE];
    struct urw_tcpusb_header h = {address, endpoint, 0, length};
    assert(urw_tcpusb_encode(bytes, &h) == 0);
    assert(urw_send_all(fd, bytes, sizeof(bytes), 2000) == URW_IO_OK);
    if (length > 0 && (endpoint & 0x80))
        assert(urw_send_all(fd, data, (size_t)length, 2000) == URW_IO_OK);
}

static void *mock_qemu(void *opaque)
{
    struct mock_args *args = opaque;
    if (args->scenario == 1) {
        struct urw_tcpusb_header h = read_frame(args->fd);
        uint8_t setup[8];
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[0] == 0x80 && setup[1] == 6);
        write_frame(args->fd, 0, 0, 8, NULL);
        h = read_frame(args->fd);
        assert(h.endpoint == 0x80 && h.length == 4);
        const uint8_t descriptor[] = {18, 1, 0, 2};
        write_frame(args->fd, 0, 0x80, 4, descriptor);
        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.length == 0);
        write_frame(args->fd, 0, 0, 0, NULL);
    } else if (args->scenario == 2) {
        struct urw_tcpusb_header h = read_frame(args->fd);
        assert(h.endpoint == 0x81 && h.length == 4);
        write_frame(args->fd, 0, 0x81, -2, NULL);
        h = read_frame(args->fd);
        assert(h.endpoint == 0x81 && h.length == 4);
        const uint8_t data[] = {9, 8, 7, 6};
        write_frame(args->fd, 1, 0x81, 4, data);
    } else if (args->scenario == 3) {
        struct urw_tcpusb_header h = read_frame(args->fd);
        assert(h.endpoint == 0x01 && h.length == 0);
        write_frame(args->fd, 1, 0x01, 0, NULL);
    } else if (args->scenario == 7) {
        uint32_t remaining = 40000;
        uint8_t chunk_data[16384];
        while (remaining) {
            struct urw_tcpusb_header h = read_frame(args->fd);
            uint32_t chunk = remaining > sizeof(chunk_data) ? sizeof(chunk_data) : remaining;
            assert(h.endpoint == 0x01 && h.length == (int16_t)chunk);
            assert(urw_recv_all(args->fd, chunk_data, chunk, 2000) == URW_IO_OK);
            for (uint32_t i = 0; i < chunk; i++)
                assert(chunk_data[i] == (uint8_t)((40000 - remaining + i) * 17u));
            write_frame(args->fd, 1, 0x01, (int16_t)chunk, NULL);
            remaining -= chunk;
        }
    } else if (args->scenario == 8) {
        struct urw_tcpusb_header h = read_frame(args->fd);
        assert(h.endpoint == 0x81 && h.length == 16384);
        uint8_t data[16384];
        for (uint32_t i = 0; i < sizeof(data); i++)
            data[i] = (uint8_t)(i * 29u);
        write_frame(args->fd, 1, 0x81, sizeof(data), data);
    } else if (args->scenario == 4) {
        struct urw_tcpusb_header h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.flags == 2 && h.length == 0);
        write_frame(args->fd, 0, 0, 0, NULL);
    } else if (args->scenario == 6) {
        struct urw_tcpusb_header h = read_frame(args->fd);
        uint8_t setup[8];
        assert(h.address == 1 && h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[0] == 0x80 && setup[1] == 6 &&
               urw_get_le16(setup + 2) == 0x0100);
        write_frame(args->fd, 1, 0, 8, NULL);
        h = read_frame(args->fd);
        assert(h.address == 1 && h.endpoint == 0x80 && h.length == 18);
        const uint8_t restore_descriptor[] = {
            18, 1, 0, 2, 0, 0, 0, 64, 0xac, 0x05, 0x90, 0x12,
            0, 1, 0, 0, 1, 1
        };
        write_frame(args->fd, 1, 0x80, 18, restore_descriptor);
        h = read_frame(args->fd);
        assert(h.address == 1 && h.endpoint == 0 && h.length == 0);
        write_frame(args->fd, 1, 0, 0, NULL);
    } else if (args->scenario == 9) {
        struct urw_tcpusb_header h = read_frame(args->fd);
        uint8_t setup[8];
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[0] == 0x80 && setup[1] == 6 &&
               urw_get_le16(setup + 2) == 0x0100);
        write_frame(args->fd, 0, 0, 8, NULL);
        h = read_frame(args->fd);
        assert(h.endpoint == 0x80 && h.length == 18);
        const uint8_t device[] = {
            18, 1, 0, 2, 0, 0, 0, 64, 0xac, 0x05, 0x27, 0x12,
            0, 1, 0, 0, 1, 1
        };
        /* Deliberately mismatch the response endpoint to emulate a stale
         * transfer left behind by the previous iBoot USB session. */
        write_frame(args->fd, 0, 0x81, 18, device);
    } else if (args->scenario == 5) {
        struct urw_tcpusb_header h = read_frame(args->fd);
        assert(h.endpoint == 0xff && h.flags == 8 && h.length == 12);
        uint8_t hello[12] = {0};
        urw_put_le32(hello, URW_TCPUSB_HELLO_MAGIC);
        urw_put_le16(hello + 4, URW_TCPUSB_PROTOCOL_VERSION);
        urw_put_le32(hello + 8, URW_MAX_TCPUSB_TRANSFER);
        write_frame(args->fd, 0, 0xff, 12, hello);

        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.flags == 2 && h.length == 0);
        write_frame(args->fd, 0, 0, 0, NULL);
        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.flags == 4 && h.length == 0);
        write_frame(args->fd, 0, 0, 0, NULL);

        const uint8_t device[] = {18, 1, 0, 2, 0, 0, 0, 64, 0xac, 0x05, 0x27, 0x12, 0, 1, 0, 0, 1, 1};
        uint8_t setup[8];
        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[1] == 6 && urw_get_le16(setup + 2) == 0x0100);
        write_frame(args->fd, 0, 0, 8, NULL);
        h = read_frame(args->fd);
        assert(h.endpoint == 0x80 && h.length == 18);
        write_frame(args->fd, 0, 0x80, 18, device);
        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.length == 0);
        write_frame(args->fd, 0, 0, 0, NULL);

        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[1] == 5 && urw_get_le16(setup + 2) == 1);
        write_frame(args->fd, 0, 0, 8, NULL);
        h = read_frame(args->fd);
        assert(h.endpoint == 0x80 && h.length == 0);
        write_frame(args->fd, 1, 0x80, 0, NULL);

        const uint8_t config[] = {9, 2, 9, 0, 1, 1, 0, 0x80, 50};
        for (int pass = 0; pass < 2; pass++) {
            h = read_frame(args->fd);
            assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
            assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
            assert(setup[1] == 6 && urw_get_le16(setup + 2) == 0x0200);
            write_frame(args->fd, 1, 0, 8, NULL);
            h = read_frame(args->fd);
            assert(h.endpoint == 0x80 && h.length == 9);
            write_frame(args->fd, 1, 0x80, 9, config);
            h = read_frame(args->fd);
            assert(h.endpoint == 0 && h.length == 0);
            write_frame(args->fd, 1, 0, 0, NULL);
        }

        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[1] == 9 && urw_get_le16(setup + 2) == 1);
        write_frame(args->fd, 1, 0, 8, NULL);
        h = read_frame(args->fd);
        assert(h.endpoint == 0x80 && h.length == 0);
        write_frame(args->fd, 1, 0x80, 0, NULL);

        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.flags == 1 && h.length == 8);
        assert(urw_recv_all(args->fd, setup, 8, 2000) == URW_IO_OK);
        assert(setup[1] == 6 && urw_get_le16(setup + 2) == 0x0301);
        assert(urw_get_le16(setup + 4) == 0x0409);
        write_frame(args->fd, 1, 0, 8, NULL);
        h = read_frame(args->fd);
        assert(h.endpoint == 0x80 && h.length == 64);
        const uint8_t serial[] = {4, 3, 'A', 0};
        write_frame(args->fd, 1, 0x80, 4, serial);
        h = read_frame(args->fd);
        assert(h.endpoint == 0 && h.length == 0);
        write_frame(args->fd, 1, 0, 0, NULL);
    }
    return NULL;
}

static void run_rpc_case(struct bridge *bridge, int sockets[2],
                         pthread_t *thread, struct mock_args *args, int scenario)
{
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == 0);
    bridge->guest_fd = sockets[0];
    bridge->usb.fd = sockets[0];
    bridge->usb.address = 0;
    bridge->usb.max_transaction = URW_MAX_TCPUSB_TRANSFER;
    bridge->connected = true;
    args->fd = sockets[1];
    args->scenario = scenario;
    assert(pthread_create(thread, NULL, mock_qemu, args) == 0);
}

static void finish_rpc_case(struct bridge *bridge, int sockets[2], pthread_t thread)
{
    assert(pthread_join(thread, NULL) == 0);
    close(sockets[0]);
    close(sockets[1]);
    bridge->guest_fd = -1;
    bridge->usb.fd = -1;
    bridge->connected = false;
}

int main(void)
{
    struct bridge bridge;
    memset(&bridge, 0, sizeof(bridge));
    bridge.guest_fd = -1;
    bridge.usb.fd = -1;
    assert(pthread_mutex_init(&bridge.lock, NULL) == 0);
    int sockets[2];
    pthread_t thread;
    struct mock_args args;
    uint8_t *reply = NULL;
    uint32_t reply_length = 0;

    run_rpc_case(&bridge, sockets, &thread, &args, 1);
    uint8_t control[URW_TRANSFER_HEADER_SIZE] = {0x80, 6, 0, 1, 0, 0, 4, 0, 0xd0, 7, 0, 0};
    int result = process_rpc(&bridge, RPC_CONTROL, control, sizeof(control),
                             &reply, &reply_length);
    assert(result == 4 && reply_length == 4);
    assert(memcmp(reply, (uint8_t[]){18, 1, 0, 2}, 4) == 0);
    free(reply); reply = NULL; reply_length = 0;
    finish_rpc_case(&bridge, sockets, thread);

    run_rpc_case(&bridge, sockets, &thread, &args, 2);
    uint8_t bulk_in[URW_TRANSFER_HEADER_SIZE] = {0};
    urw_put_le32(bulk_in, 0x81);
    urw_put_le32(bulk_in + 4, 4);
    urw_put_le32(bulk_in + 8, 2000);
    result = process_rpc(&bridge, RPC_BULK, bulk_in, sizeof(bulk_in),
                         &reply, &reply_length);
    assert(result == 4 && reply_length == 4);
    assert(memcmp(reply, (uint8_t[]){9, 8, 7, 6}, 4) == 0);
    free(reply); reply = NULL; reply_length = 0;
    finish_rpc_case(&bridge, sockets, thread);

    run_rpc_case(&bridge, sockets, &thread, &args, 3);
    uint8_t bulk_zero[URW_TRANSFER_HEADER_SIZE] = {0};
    urw_put_le32(bulk_zero, 0x01);
    urw_put_le32(bulk_zero + 8, 2000);
    result = process_rpc(&bridge, RPC_BULK, bulk_zero, sizeof(bulk_zero),
                         &reply, &reply_length);
    assert(result == 0 && reply_length == 0 && reply == NULL);
    finish_rpc_case(&bridge, sockets, thread);

    run_rpc_case(&bridge, sockets, &thread, &args, 4);
    result = process_rpc(&bridge, RPC_RESET, NULL, 0, &reply, &reply_length);
    assert(result == 0 && bridge.usb.address == 0);
    finish_rpc_case(&bridge, sockets, thread);

    run_rpc_case(&bridge, sockets, &thread, &args, 7);
    uint32_t large_out_length = 40000;
    uint8_t *large_out = calloc(1, URW_TRANSFER_HEADER_SIZE + large_out_length);
    assert(large_out != NULL);
    urw_put_le32(large_out, 0x01);
    urw_put_le32(large_out + 4, large_out_length);
    urw_put_le32(large_out + 8, 2000);
    for (uint32_t i = 0; i < large_out_length; i++)
        large_out[URW_TRANSFER_HEADER_SIZE + i] = (uint8_t)(i * 17u);
    result = process_rpc(&bridge, RPC_BULK, large_out,
                         URW_TRANSFER_HEADER_SIZE + large_out_length,
                         &reply, &reply_length);
    assert(result == (int)large_out_length && reply == NULL && reply_length == 0);
    free(large_out);
    finish_rpc_case(&bridge, sockets, thread);

    run_rpc_case(&bridge, sockets, &thread, &args, 8);
    uint8_t large_in[URW_TRANSFER_HEADER_SIZE] = {0};
    urw_put_le32(large_in, 0x81);
    urw_put_le32(large_in + 4, 40000);
    urw_put_le32(large_in + 8, 2000);
    result = process_rpc(&bridge, RPC_BULK, large_in, sizeof(large_in),
                         &reply, &reply_length);
    assert(result == 16384 && reply_length == 16384);
    for (uint32_t i = 0; i < reply_length; i++)
        assert(reply[i] == (uint8_t)(i * 29u));
    free(reply); reply = NULL; reply_length = 0;
    finish_rpc_case(&bridge, sockets, thread);

    /* Exercise op=1 through the actual TCP listener and USB enumeration path. */
    int tcp_listener = socket(AF_INET, SOCK_STREAM, 0);
    assert(tcp_listener >= 0);
    struct sockaddr_in tcp_address;
    memset(&tcp_address, 0, sizeof(tcp_address));
    tcp_address.sin_family = AF_INET;
    tcp_address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    tcp_address.sin_port = 0;
    assert(bind(tcp_listener, (struct sockaddr *)&tcp_address, sizeof(tcp_address)) == 0);
    assert(listen(tcp_listener, 1) == 0);
    socklen_t tcp_address_size = sizeof(tcp_address);
    assert(getsockname(tcp_listener, (struct sockaddr *)&tcp_address,
                       &tcp_address_size) == 0);
    bridge.tcp_listener = tcp_listener;
    bridge.guest_fd = -1;
    bridge.usb.fd = -1;
    bridge.connected = false;
    bridge.handed_off = false;

    int qemu_client = socket(AF_INET, SOCK_STREAM, 0);
    assert(qemu_client >= 0);
    assert(connect(qemu_client, (struct sockaddr *)&tcp_address,
                   sizeof(tcp_address)) == 0);
    args.fd = qemu_client;
    args.scenario = 5;
    assert(pthread_create(&thread, NULL, mock_qemu, &args) == 0);
    result = query_device(&bridge, &reply, &reply_length);
    assert(result == 6 && reply_length == 6);
    assert(urw_get_le32(reply) == 0x1227);
    assert(reply[4] == 'A' && reply[5] == 0);
    free(reply); reply = NULL; reply_length = 0;
    assert(pthread_join(thread, NULL) == 0);
    close(qemu_client);
    close_guest(&bridge);
    close(tcp_listener);
    bridge.tcp_listener = -1;

    /* Regression: a malformed response on the old iBEC stream must not pin
     * connected=true; a fresh TCPUSB session must be enumerated on the next query.
     * A stale USB stream that returns a malformed descriptor response must
     * be discarded; the following query must accept the newly enumerated guest. */
    bridge.tcp_listener = socket(AF_INET, SOCK_STREAM, 0);
    assert(bridge.tcp_listener >= 0);
    memset(&tcp_address, 0, sizeof(tcp_address));
    tcp_address.sin_family = AF_INET;
    tcp_address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    tcp_address.sin_port = 0;
    assert(bind(bridge.tcp_listener, (struct sockaddr *)&tcp_address, sizeof(tcp_address)) == 0);
    assert(listen(bridge.tcp_listener, 2) == 0);
    tcp_address_size = sizeof(tcp_address);
    assert(getsockname(bridge.tcp_listener, (struct sockaddr *)&tcp_address,
                       &tcp_address_size) == 0);

    qemu_client = socket(AF_INET, SOCK_STREAM, 0);
    assert(qemu_client >= 0);
    assert(connect(qemu_client, (struct sockaddr *)&tcp_address, sizeof(tcp_address)) == 0);
    args.fd = qemu_client;
    args.scenario = 5;
    assert(pthread_create(&thread, NULL, mock_qemu, &args) == 0);
    result = query_device(&bridge, &reply, &reply_length);
    assert(result == 6 && bridge.connected);
    free(reply); reply = NULL; reply_length = 0;
    assert(pthread_join(thread, NULL) == 0);

    args.fd = qemu_client;
    args.scenario = 9;
    assert(pthread_create(&thread, NULL, mock_qemu, &args) == 0);
    result = query_device(&bridge, &reply, &reply_length);
    assert(result == URW_TCPUSB_IO_ERROR);
    assert(!bridge.connected && bridge.guest_fd == -1);
    assert(pthread_join(thread, NULL) == 0);
    close(qemu_client);

    qemu_client = socket(AF_INET, SOCK_STREAM, 0);
    assert(qemu_client >= 0);
    assert(connect(qemu_client, (struct sockaddr *)&tcp_address, sizeof(tcp_address)) == 0);
    args.fd = qemu_client;
    args.scenario = 5;
    assert(pthread_create(&thread, NULL, mock_qemu, &args) == 0);
    result = query_device(&bridge, &reply, &reply_length);
    assert(result == 6 && bridge.connected);
    assert(urw_get_le32(reply) == 0x1227);
    free(reply); reply = NULL; reply_length = 0;
    assert(pthread_join(thread, NULL) == 0);
    close(qemu_client);
    close_guest(&bridge);
    close(bridge.tcp_listener);
    bridge.tcp_listener = -1;

    /* A real restore-kernel PID transition must trigger the same live handoff. */
    bridge.tcp_listener = -1;
    bridge.handed_off = false;
    bridge.connected = true;
    bridge.usb.address = 1;
    bridge.usb.max_transaction = URW_MAX_TCPUSB_TRANSFER;
    bridge.info.product_id = 0x1227;
    snprintf(bridge.handoff_path, sizeof(bridge.handoff_path),
             "/tmp/un1box-recovery-transition-%ld.sock", (long)getpid());
    unlink(bridge.handoff_path);
    int transition_listener = socket(AF_UNIX, SOCK_STREAM, 0);
    assert(transition_listener >= 0);
    struct sockaddr_un transition_address;
    memset(&transition_address, 0, sizeof(transition_address));
    transition_address.sun_family = AF_UNIX;
    memcpy(transition_address.sun_path, bridge.handoff_path,
           strlen(bridge.handoff_path) + 1);
    assert(bind(transition_listener, (struct sockaddr *)&transition_address,
                sizeof(transition_address)) == 0);
    assert(listen(transition_listener, 1) == 0);
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == 0);
    bridge.guest_fd = sockets[0];
    bridge.usb.fd = sockets[0];
    args.fd = sockets[1];
    args.scenario = 6;
    assert(pthread_create(&thread, NULL, mock_qemu, &args) == 0);
    result = query_device(&bridge, &reply, &reply_length);
    assert(result == -1 && bridge.handed_off && bridge.guest_fd == -1);
    assert(pthread_join(thread, NULL) == 0);
    int transition_mux = accept(transition_listener, NULL, NULL);
    assert(transition_mux >= 0);
    const uint8_t transition_bytes[] = "restore-pid-triggered";
    uint8_t transition_read[40] = {0};
    assert(urw_send_all(sockets[1], transition_bytes, sizeof(transition_bytes), 2000) == URW_IO_OK);
    assert(urw_recv_all(transition_mux, transition_read, sizeof(transition_bytes), 2000) == URW_IO_OK);
    assert(memcmp(transition_read, transition_bytes, sizeof(transition_bytes)) == 0);
    close(sockets[1]);
    close(transition_mux);
    close(transition_listener);
    unlink(bridge.handoff_path);

    /* The Restore handoff must relay the same live byte stream in both directions. */
    bridge.handed_off = false;
    bridge.tcp_listener = -1;
    snprintf(bridge.handoff_path, sizeof(bridge.handoff_path),
             "/tmp/un1box-recovery-handoff-%ld.sock", (long)getpid());
    unlink(bridge.handoff_path);
    int listener = socket(AF_UNIX, SOCK_STREAM, 0);
    assert(listener >= 0);
    struct sockaddr_un unix_address;
    memset(&unix_address, 0, sizeof(unix_address));
    unix_address.sun_family = AF_UNIX;
    memcpy(unix_address.sun_path, bridge.handoff_path,
           strlen(bridge.handoff_path) + 1);
    assert(bind(listener, (struct sockaddr *)&unix_address, sizeof(unix_address)) == 0);
    assert(listen(listener, 1) == 0);
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == 0);
    bridge.guest_fd = sockets[0];
    bridge.usb.fd = sockets[0];
    bridge.connected = true;
    assert(handoff_to_usbmuxd(&bridge) == 0);
    assert(bridge.handed_off && bridge.guest_fd == -1 && bridge.usb.fd == -1);
    int mux_fd = accept(listener, NULL, NULL);
    assert(mux_fd >= 0);
    const uint8_t from_qemu[] = "qemu-stream";
    uint8_t received[32] = {0};
    assert(urw_send_all(sockets[1], from_qemu, sizeof(from_qemu), 2000) == URW_IO_OK);
    assert(urw_recv_all(mux_fd, received, sizeof(from_qemu), 2000) == URW_IO_OK);
    assert(memcmp(received, from_qemu, sizeof(from_qemu)) == 0);
    const uint8_t from_mux[] = "usbmuxd-stream";
    memset(received, 0, sizeof(received));
    assert(urw_send_all(mux_fd, from_mux, sizeof(from_mux), 2000) == URW_IO_OK);
    assert(urw_recv_all(sockets[1], received, sizeof(from_mux), 2000) == URW_IO_OK);
    assert(memcmp(received, from_mux, sizeof(from_mux)) == 0);
    close(sockets[1]);
    close(mux_fd);
    close(listener);
    unlink(bridge.handoff_path);

    pthread_mutex_destroy(&bridge.lock);
    puts("recovery RPC bridge tests passed");
    return 0;
}
