#define _POSIX_C_SOURCE 200809L
#include "recovery_io.h"
#include "recovery_tcpusb.h"
#include "recovery_wire.h"

#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>

#define RPC_QUERY 1u
#define RPC_CONTROL 2u
#define RPC_BULK 3u
#define RPC_RESET 4u
#define RPC_MAX_REQUEST URW_MAX_RPC_PAYLOAD
#define USB_CHUNK 16384u
#define CONNECT_WINDOW_MS 10000
#define RESTORE_PID_FIRST 0x1290u
#define RESTORE_PID_LAST  0x12afu

struct relay_args { int guest_fd; int mux_fd; };

struct bridge {
    int tcp_listener;
    int rpc_listener;
    int guest_fd;
    uint16_t tcp_port;
    bool connected;
    bool handed_off;
    bool rpc_bound;
    char rpc_path[sizeof(((struct sockaddr_un *)0)->sun_path)];
    char handoff_path[sizeof(((struct sockaddr_un *)0)->sun_path)];
    struct urw_tcpusb usb;
    struct urw_usb_device_info info;
    pthread_mutex_t lock;
};

static volatile sig_atomic_t running = 1;
/* The RPC loop serves one client at a time. Keep its descriptor visible so
 * nativeStop() can interrupt a blocked request instead of waiting 30 seconds. */
static pthread_mutex_t active_client_lock = PTHREAD_MUTEX_INITIALIZER;
static int active_client_fd = -1;

static void stop_signal(int signal_number)
{
    (void)signal_number;
    running = 0;
}

static int set_cloexec(int fd)
{
    int flags = fcntl(fd, F_GETFD);
    return flags < 0 ? -1 : fcntl(fd, F_SETFD, flags | FD_CLOEXEC);
}

static int wait_listener(int fd, int timeout_ms)
{
    struct pollfd pfd = { .fd = fd, .events = POLLIN, .revents = 0 };
    for (;;) {
        int rc = poll(&pfd, 1, timeout_ms);
        if (rc > 0) {
            if (pfd.revents & POLLIN)
                return 0;
            errno = EIO;
            return -1;
        }
        if (rc == 0) {
            errno = ETIMEDOUT;
            return -1;
        }
        if (errno != EINTR)
            return -1;
        if (!running) {
            errno = EINTR;
            return -1;
        }
    }
}

static int make_tcp_listener(uint16_t requested_port, uint16_t *actual_port)
{
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0)
        return -1;
    int one = 1;
    setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &one, sizeof(one));
    struct sockaddr_in address;
    memset(&address, 0, sizeof(address));
    address.sin_family = AF_INET;
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    address.sin_port = htons(requested_port);
    if (bind(fd, (struct sockaddr *)&address, sizeof(address)) != 0 ||
        listen(fd, 4) != 0 || set_cloexec(fd) != 0) {
        close(fd);
        return -1;
    }
    socklen_t size = sizeof(address);
    if (getsockname(fd, (struct sockaddr *)&address, &size) != 0) {
        close(fd);
        return -1;
    }
    *actual_port = ntohs(address.sin_port);
    return fd;
}

static int make_rpc_listener(struct bridge *bridge)
{
    struct sockaddr_un address;
    struct stat st;
    if (lstat(bridge->rpc_path, &st) == 0) {
        errno = EEXIST;
        return -1;
    }
    if (errno != ENOENT)
        return -1;
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0)
        return -1;
    memset(&address, 0, sizeof(address));
    address.sun_family = AF_UNIX;
    memcpy(address.sun_path, bridge->rpc_path, strlen(bridge->rpc_path) + 1);
    if (bind(fd, (struct sockaddr *)&address, sizeof(address)) != 0) {
        close(fd);
        return -1;
    }
    bridge->rpc_bound = true;
    if (chmod(bridge->rpc_path, 0600) != 0 || listen(fd, 16) != 0 ||
        set_cloexec(fd) != 0) {
        close(fd);
        unlink(bridge->rpc_path);
        bridge->rpc_bound = false;
        return -1;
    }
    return fd;
}

static void close_guest(struct bridge *bridge)
{
    if (bridge->guest_fd >= 0)
        close(bridge->guest_fd);
    bridge->guest_fd = -1;
    bridge->usb.fd = -1;
    bridge->connected = false;
    memset(&bridge->info, 0, sizeof(bridge->info));
}

static int accept_guest(struct bridge *bridge)
{
    int64_t start = urw_monotonic_ms();
    if (start < 0)
        return URW_TCPUSB_IO_ERROR;
    int64_t deadline = start + CONNECT_WINDOW_MS;
    for (;;) {
        int64_t now = urw_monotonic_ms();
        if (now < 0)
            return URW_TCPUSB_IO_ERROR;
        if (now > deadline)
            return URW_TCPUSB_TIMEOUT;
        int remaining = (int)(deadline - now);
        if (wait_listener(bridge->tcp_listener, remaining) != 0) {
            if (errno == EINTR && !running)
                return URW_TCPUSB_IO_ERROR;
            if (errno == ETIMEDOUT)
                return URW_TCPUSB_TIMEOUT;
            continue;
        }
        int fd = accept(bridge->tcp_listener, NULL, NULL);
        if (fd < 0) {
            if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK)
                continue;
            return URW_TCPUSB_IO_ERROR;
        }
        set_cloexec(fd);
        int one = 1;
        setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));
        bridge->guest_fd = fd;
        bridge->usb.fd = fd;
        bridge->usb.address = 0;
        bridge->usb.max_transaction = 0;
        bridge->connected = true;
        return 0;
    }
}

static int relay_send(int fd, const uint8_t *data, size_t length)
{
    size_t offset = 0;
    while (offset < length) {
#ifdef MSG_NOSIGNAL
        ssize_t n = send(fd, data + offset, length - offset, MSG_NOSIGNAL);
#else
        ssize_t n = send(fd, data + offset, length - offset, 0);
#endif
        if (n > 0) {
            offset += (size_t)n;
            continue;
        }
        if (n < 0 && errno == EINTR)
            continue;
        return -1;
    }
    return 0;
}

static void *relay_stream(void *opaque)
{
    struct relay_args *args = opaque;
    struct pollfd fds[2] = {
        { .fd = args->guest_fd, .events = POLLIN },
        { .fd = args->mux_fd, .events = POLLIN }
    };
    uint8_t buffer[65536];
    for (;;) {
        int rc = poll(fds, 2, -1);
        if (rc < 0) {
            if (errno == EINTR)
                continue;
            break;
        }
        bool failed = false;
        for (int i = 0; i < 2; i++) {
            if (fds[i].revents & (POLLERR | POLLNVAL))
                failed = true;
            if (fds[i].revents & (POLLIN | POLLHUP)) {
                ssize_t n = recv(fds[i].fd, buffer, sizeof(buffer), 0);
                if (n <= 0 || relay_send(fds[1 - i].fd, buffer, (size_t)n) != 0)
                    failed = true;
            }
        }
        if (failed)
            break;
    }
    close(args->guest_fd);
    close(args->mux_fd);
    free(args);
    return NULL;
}

static int handoff_to_usbmuxd(struct bridge *bridge)
{
    struct sockaddr_un address;
    if (bridge->handed_off || bridge->guest_fd < 0)
        return URW_TCPUSB_IO_ERROR;
    int mux = socket(AF_UNIX, SOCK_STREAM, 0);
    if (mux < 0)
        return URW_TCPUSB_IO_ERROR;
    memset(&address, 0, sizeof(address));
    address.sun_family = AF_UNIX;
    memcpy(address.sun_path, bridge->handoff_path, strlen(bridge->handoff_path) + 1);
    if (connect(mux, (struct sockaddr *)&address, sizeof(address)) != 0) {
        close(mux);
        return URW_TCPUSB_IO_ERROR;
    }
    set_cloexec(mux);
    struct relay_args *args = calloc(1, sizeof(*args));
    if (!args) {
        close(mux);
        return URW_TCPUSB_IO_ERROR;
    }
    args->guest_fd = bridge->guest_fd;
    args->mux_fd = mux;
    pthread_t thread;
    if (pthread_create(&thread, NULL, relay_stream, args) != 0) {
        close(mux);
        free(args);
        return URW_TCPUSB_IO_ERROR;
    }
    pthread_detach(thread);
    bridge->handed_off = true;
    bridge->guest_fd = -1;
    bridge->usb.fd = -1;
    bridge->connected = false;
    if (bridge->tcp_listener >= 0) {
        close(bridge->tcp_listener);
        bridge->tcp_listener = -1;
    }
    fprintf(stderr, "Recovery USB stream handed to usbmuxd\n");
    return 0;
}

static int initialize_guest(struct bridge *bridge)
{
    int rc = accept_guest(bridge);
    if (rc != 0)
        return rc;
    rc = urw_tcpusb_hello(&bridge->usb, 3000);
    if (rc == 0)
        rc = urw_tcpusb_reset_and_enumdone(&bridge->usb, 3000);
    uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE];
    if (rc == 0)
        rc = urw_tcpusb_device_descriptor(&bridge->usb, descriptor, 5000);
    if (rc != 0) {
        close_guest(bridge);
        return rc;
    }
    uint16_t mode = urw_get_le16(descriptor + 10);
    if (mode >= RESTORE_PID_FIRST && mode <= RESTORE_PID_LAST)
        return handoff_to_usbmuxd(bridge);
    rc = urw_tcpusb_configure(&bridge->usb, descriptor, &bridge->info, 10000);
    if (rc != 0) {
        if (rc == URW_TCPUSB_DISCONNECTED)
            close_guest(bridge);
        return rc;
    }
    return 0;
}

static int build_query_reply(struct bridge *bridge, uint8_t **reply,
                             uint32_t *reply_length)
{
    size_t serial_length = strnlen(bridge->info.serial, sizeof(bridge->info.serial));
    if (serial_length + 5 > 2048)
        return URW_TCPUSB_IO_ERROR;
    uint8_t *data = calloc(1, serial_length + 5);
    if (!data)
        return URW_TCPUSB_IO_ERROR;
    urw_put_le32(data, bridge->info.product_id);
    memcpy(data + 4, bridge->info.serial, serial_length);
    data[4 + serial_length] = 0;
    *reply = data;
    *reply_length = (uint32_t)(serial_length + 5);
    return (int)*reply_length;
}

static int query_device(struct bridge *bridge, uint8_t **reply,
                        uint32_t *reply_length)
{
    if (bridge->handed_off)
        return -1;
    if (!bridge->connected) {
        int rc = initialize_guest(bridge);
        if (rc != 0)
            return rc;
        if (bridge->handed_off)
            return -1;
    } else {
        bool reset = bridge->usb.address == 0;
        if (reset) {
            int rc = urw_tcpusb_reset_and_enumdone(&bridge->usb, 3000);
            if (rc != 0) {
                /* A protocol error after an iBoot stage handoff means the old
                 * USB stream may still be open but no longer describes the
                 * current device. Drop it so the next query accepts QEMU's
                 * freshly enumerated Recovery connection. */
                if (rc == URW_TCPUSB_DISCONNECTED || rc == URW_TCPUSB_IO_ERROR)
                    close_guest(bridge);
                return rc;
            }
        }
        uint8_t descriptor[URW_USB_DEVICE_DESCRIPTOR_SIZE];
        int rc = urw_tcpusb_device_descriptor(&bridge->usb, descriptor, 5000);
        if (rc != 0) {
            if (rc == URW_TCPUSB_DISCONNECTED || rc == URW_TCPUSB_IO_ERROR)
                close_guest(bridge);
            return rc;
        }
        uint16_t mode = urw_get_le16(descriptor + 10);
        if (mode >= RESTORE_PID_FIRST && mode <= RESTORE_PID_LAST)
            return handoff_to_usbmuxd(bridge) == 0 ? -1 : URW_TCPUSB_IO_ERROR;
        if (reset || mode != bridge->info.product_id) {
            rc = urw_tcpusb_configure(&bridge->usb, descriptor, &bridge->info, 10000);
        } else {
            memcpy(bridge->info.descriptor, descriptor, sizeof(descriptor));
            rc = urw_tcpusb_get_serial(&bridge->usb, descriptor,
                                       bridge->info.serial, sizeof(bridge->info.serial),
                                       5000);
        }
        if (rc < 0) {
            if (rc == URW_TCPUSB_DISCONNECTED || rc == URW_TCPUSB_IO_ERROR)
                close_guest(bridge);
            return rc;
        }
        bridge->info.product_id = mode;
    }
    return build_query_reply(bridge, reply, reply_length);
}

static int rpc_control(struct bridge *bridge, const uint8_t *payload,
                       uint32_t payload_length, uint8_t **reply,
                       uint32_t *reply_length)
{
    if (payload_length < URW_TRANSFER_HEADER_SIZE)
        return URW_TCPUSB_IO_ERROR;
    uint8_t kind = payload[0], request = payload[1];
    uint16_t value = urw_get_le16(payload + 2);
    uint16_t index = urw_get_le16(payload + 4);
    uint16_t length = urw_get_le16(payload + 6);
    uint32_t timeout = urw_get_le32(payload + 8);
    bool incoming = (kind & 0x80u) != 0;
    if ((incoming && payload_length != URW_TRANSFER_HEADER_SIZE) ||
        (!incoming && payload_length != URW_TRANSFER_HEADER_SIZE + length))
        return URW_TCPUSB_IO_ERROR;
    if (timeout < 1000)
        timeout = 1000;
    uint8_t *buffer = NULL;
    if (incoming && length) {
        buffer = malloc(length);
        if (!buffer)
            return URW_TCPUSB_IO_ERROR;
    } else if (!incoming && length) {
        buffer = (uint8_t *)(payload + URW_TRANSFER_HEADER_SIZE);
    }
    size_t count = 0;
    int rc = urw_tcpusb_control(&bridge->usb, kind, request, value, index,
                                buffer, length, timeout, &count);
    if (rc == URW_TCPUSB_DISCONNECTED)
        close_guest(bridge);
    if (rc == 0 && incoming && count) {
        *reply = buffer;
        *reply_length = (uint32_t)count;
        return (int)count;
    }
    if (incoming)
        free(buffer);
    if (rc != 0)
        return rc;
    return (int)count;
}

static int rpc_bulk(struct bridge *bridge, const uint8_t *payload,
                    uint32_t payload_length, uint8_t **reply,
                    uint32_t *reply_length)
{
    if (payload_length < URW_TRANSFER_HEADER_SIZE)
        return URW_TCPUSB_IO_ERROR;
    uint32_t endpoint32 = urw_get_le32(payload);
    uint32_t length = urw_get_le32(payload + 4);
    uint32_t timeout = urw_get_le32(payload + 8);
    if (endpoint32 > 0xffu || length > RPC_MAX_REQUEST - URW_TRANSFER_HEADER_SIZE)
        return URW_TCPUSB_IO_ERROR;
    uint8_t endpoint = (uint8_t)endpoint32;
    bool incoming = (endpoint & 0x80u) != 0;
    if ((incoming && payload_length != URW_TRANSFER_HEADER_SIZE) ||
        (!incoming && payload_length != URW_TRANSFER_HEADER_SIZE + length))
        return URW_TCPUSB_IO_ERROR;
    if (timeout < 1000)
        timeout = 1000;

    /* Match libirecovery's stream policy: large OUTs are sent in 16 KiB
     * pieces; large INs return one 16 KiB piece per RPC request. */
    uint32_t transfer_length = length;
    if (incoming && transfer_length > URW_MAX_TCPUSB_TRANSFER)
        transfer_length = USB_CHUNK;
    uint8_t *buffer = NULL;
    if (transfer_length) {
        buffer = incoming ? malloc(transfer_length)
                          : (uint8_t *)(payload + URW_TRANSFER_HEADER_SIZE);
        if (incoming && !buffer)
            return URW_TCPUSB_IO_ERROR;
    }

    uint32_t done = 0;
    if (!incoming && length > URW_MAX_TCPUSB_TRANSFER) {
        while (done < length) {
            uint32_t chunk = length - done;
            if (chunk > USB_CHUNK)
                chunk = USB_CHUNK;
            size_t count = 0;
            int rc = urw_tcpusb_transfer(&bridge->usb, endpoint, buffer + done,
                                         (uint16_t)chunk, 0, timeout, &count);
            if (rc < 0) {
                if (rc == URW_TCPUSB_DISCONNECTED)
                    close_guest(bridge);
                return rc;
            }
            if (count == 0 || count != chunk)
                return URW_TCPUSB_IO_ERROR;
            done += (uint32_t)count;
        }
    } else {
        size_t count = 0;
        int rc = urw_tcpusb_transfer(&bridge->usb, endpoint, buffer,
                                     (uint16_t)transfer_length, 0,
                                     timeout, &count);
        if (rc < 0) {
            if (rc == URW_TCPUSB_DISCONNECTED)
                close_guest(bridge);
            if (incoming)
                free(buffer);
            return rc;
        }
        done = (uint32_t)count;
        if (!incoming && done != length)
            return URW_TCPUSB_IO_ERROR;
    }

    if (incoming && done) {
        *reply = buffer;
        *reply_length = done;
    } else if (incoming) {
        free(buffer);
    }
    return (int)done;
}

static int process_rpc(struct bridge *bridge, uint32_t operation,
                       const uint8_t *payload, uint32_t payload_length,
                       uint8_t **reply, uint32_t *reply_length)
{
    *reply = NULL;
    *reply_length = 0;
    if (bridge->handed_off)
        return -1;
    switch (operation) {
    case RPC_QUERY:
        if (payload_length != 0)
            return URW_TCPUSB_IO_ERROR;
        return query_device(bridge, reply, reply_length);
    case RPC_CONTROL:
        if (!bridge->connected)
            return -1;
        return rpc_control(bridge, payload, payload_length, reply, reply_length);
    case RPC_BULK:
        if (!bridge->connected)
            return -1;
        return rpc_bulk(bridge, payload, payload_length, reply, reply_length);
    case RPC_RESET:
        if (!bridge->connected || payload_length != 0)
            return -1;
        {
            int rc = urw_tcpusb_reset(&bridge->usb, 3000);
            if (rc == URW_TCPUSB_DISCONNECTED)
                close_guest(bridge);
            return rc;
        }
    default:
        return URW_TCPUSB_IO_ERROR;
    }
}

static void serve_rpc_client(struct bridge *bridge, int client)
{
    uint8_t header[URW_RPC_HEADER_SIZE];
    if (urw_recv_all(client, header, sizeof(header), 30000) != URW_IO_OK)
        return;
    uint32_t operation, payload_length;
    if (urw_rpc_decode(&operation, &payload_length, header) != 0)
        return;
    uint8_t *payload = NULL;
    if (payload_length) {
        payload = malloc(payload_length);
        if (!payload || urw_recv_all(client, payload, payload_length, 30000) != URW_IO_OK) {
            free(payload);
            return;
        }
    }
    uint8_t *reply = NULL;
    uint32_t reply_length = 0;
    pthread_mutex_lock(&bridge->lock);
    int32_t result = process_rpc(bridge, operation, payload, payload_length,
                                 &reply, &reply_length);
    fprintf(stderr,
            "[recovery-bridge] op=%u process result=%d reply_length=%u reply=%s connected=%d handed_off=%d\n",
            operation, result, reply_length, reply ? "yes" : "no",
            bridge->connected ? 1 : 0, bridge->handed_off ? 1 : 0);
    pthread_mutex_unlock(&bridge->lock);
    free(payload);

    uint8_t response[URW_RPC_HEADER_SIZE];
    if (result < 0) {
        free(reply);
        reply = NULL;
        reply_length = 0;
    }
    if (urw_rpc_response_encode(response, result, reply_length) == 0) {
        fprintf(stderr,
                "[recovery-bridge] op=%u send header result=%d reply_length=%u\n",
                operation, result, reply_length);
        (void)urw_send_all(client, response, sizeof(response), 30000);
        if (reply_length)
            (void)urw_send_all(client, reply, reply_length, 30000);
    }
    free(reply);
}

static int parse_port(const char *value, uint16_t *port)
{
    char *end = NULL;
    long parsed = strtol(value, &end, 10);
    if (!value[0] || !end || *end || parsed < 0 || parsed > 65535)
        return -1;
    *port = (uint16_t)parsed;
    return 0;
}

int urw_recovery_bridge_run(const char *rpc_path, const char *handoff_path, uint16_t requested)
{
    struct bridge bridge;
    memset(&bridge, 0, sizeof(bridge));
    bridge.tcp_listener = -1;
    bridge.rpc_listener = -1;
    bridge.guest_fd = -1;
    bridge.usb.fd = -1;
    uint16_t requested_port = requested;
    if (!rpc_path || !handoff_path || strlen(rpc_path) >= sizeof(bridge.rpc_path) || strlen(handoff_path) >= sizeof(bridge.handoff_path)) return 2;
    strcpy(bridge.rpc_path, rpc_path);
    strcpy(bridge.handoff_path, handoff_path);
    running = 1;

#ifndef UN1BOX_RECOVERY_IN_PROCESS
    const char *parent_signal = getenv("LT_PARENT_DEATH_SIGNAL");
    if (parent_signal && !strcmp(parent_signal, "1")) {
        pid_t parent = getppid();
        (void)prctl(PR_SET_PDEATHSIG, SIGTERM);
        if (getppid() != parent)
            raise(SIGTERM);
    }
    signal(SIGPIPE, SIG_IGN);
    signal(SIGTERM, stop_signal);
    signal(SIGINT, stop_signal);
#endif
    pthread_mutex_init(&bridge.lock, NULL);

    bridge.tcp_listener = make_tcp_listener(requested_port, &bridge.tcp_port);
    if (bridge.tcp_listener < 0) {
        perror("Recovery TCPUSB listener");
        return 1;
    }
    bridge.rpc_listener = make_rpc_listener(&bridge);
    if (bridge.rpc_listener < 0) {
        perror("Recovery RPC socket");
        close(bridge.tcp_listener);
        return 1;
    }
    printf("READY rpc=%s tcp=127.0.0.1:%u\n", bridge.rpc_path, bridge.tcp_port);
    fflush(stdout);

    while (running) {
        if (wait_listener(bridge.rpc_listener, 500) != 0) {
            if (errno == EINTR && !running)
                break;
            continue;
        }
        int client = accept(bridge.rpc_listener, NULL, NULL);
        if (client < 0) {
            if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK)
                continue;
            break;
        }
        set_cloexec(client);
        pthread_mutex_lock(&active_client_lock);
        active_client_fd = client;
        pthread_mutex_unlock(&active_client_lock);
        serve_rpc_client(&bridge, client);
        pthread_mutex_lock(&active_client_lock);
        if (active_client_fd == client)
            active_client_fd = -1;
        pthread_mutex_unlock(&active_client_lock);
        close(client);
    }

    close_guest(&bridge);
    if (bridge.tcp_listener >= 0)
        close(bridge.tcp_listener);
    if (bridge.rpc_listener >= 0)
        close(bridge.rpc_listener);
    if (bridge.rpc_bound)
        unlink(bridge.rpc_path);
    pthread_mutex_destroy(&bridge.lock);
    return 0;
}

void urw_recovery_bridge_stop(void)
{
    running = 0;
    pthread_mutex_lock(&active_client_lock);
    if (active_client_fd >= 0)
        (void)shutdown(active_client_fd, SHUT_RDWR);
    pthread_mutex_unlock(&active_client_lock);
}

int main(int argc, char **argv)
{
    const char *rpc_path = NULL, *handoff_path = NULL;
    uint16_t port = 0;
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--socket") && i + 1 < argc) rpc_path = argv[++i];
        else if (!strcmp(argv[i], "--usbmuxd") && i + 1 < argc) handoff_path = argv[++i];
        else if (!strcmp(argv[i], "--port") && i + 1 < argc) { if (parse_port(argv[++i], &port)) return 2; }
        else return 2;
    }
    if (!rpc_path || !handoff_path) return 2;
    return urw_recovery_bridge_run(rpc_path, handoff_path, port);
}
