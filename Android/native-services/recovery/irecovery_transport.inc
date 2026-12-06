/* Emulator-only transport adapter, derived from libirecovery's upstream QEMU transport.
 * Android port: retries interrupted socket I/O and suppresses SIGPIPE. No physical USB fallback.
 * Upstream libirecovery is LGPL-2.1; see LGPL-2.1.txt.
 */
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/time.h>
#include <pthread.h>
#include <stdatomic.h>
#include <errno.h>
#include <stdio.h>
#include <stdarg.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>


/* Keep the most recent transport diagnostic on the calling thread so JNI can
 * return it to Kotlin without relying on Android stderr/logcat capture. */
static __thread char qemu_last_diag[256];

static void qdiag(const char *format, ...)
{
    char message[256];
    va_list args;
    va_start(args, format);
    vsnprintf(message, sizeof(message), format, args);
    va_end(args);
    fprintf(stderr, "[irecovery-qemu] %s\n", message);

    /* Do not replace a real failure with a later successful probe. */
    if (strstr(message, "failed") || strstr(message, "returned") ||
        strstr(message, "stage=") || strstr(message, "invalid") ||
        strstr(message, "malformed") || strstr(message, "mismatch")) {
        snprintf(qemu_last_diag, sizeof(qemu_last_diag), "%s", message);
    }
}

const char *irecv_qemu_last_error(void)
{
    return qemu_last_diag;
}

void irecv_qemu_clear_error(void)
{
    qemu_last_diag[0] = '\0';
}

static int qio(int fd, void *buffer, size_t count, int writing)
{
    char *p = buffer;
    while (count) {
        ssize_t n = writing ? send(fd, p, count, MSG_NOSIGNAL) : recv(fd, p, count, 0);
        if (n < 0 && errno == EINTR) continue;
        if (n == 0) { errno = ECONNRESET; return -1; }
        if (n < 0) return -1;
        p += n;
        count -= (size_t)n;
    }
    return 0;
}

/* RPC integers are little-endian; this executable is built only for Android arm64. */
static int qrpc(uint32_t op, const void *payload, uint32_t length,
                void *reply, uint32_t capacity)
{
    const char *path = getenv("IRECV_QEMU_SOCKET");
    struct sockaddr_un address = { .sun_family = AF_UNIX };
    uint32_t request[2] = {op, length}, response[2] = {0, 0};
    int fd = -1, result = -1, saved_errno = 0;
    const char *stage = "validate-socket-path";

    if (!path || !path[0]) {
        qdiag("[irecovery-qemu] qrpc op=%u failed: IRECV_QEMU_SOCKET is %s\n",
                op, path ? "empty" : "unset");
        return -1001;
    }
    qdiag("[irecovery-qemu] qrpc op=%u socket=%s\n", op, path);
    if (strlen(path) >= sizeof(address.sun_path)) {
        qdiag("[irecovery-qemu] qrpc op=%u socket path too long (%zu >= %zu)\n",
                op, strlen(path), sizeof(address.sun_path));
        return -1002;
    }
    strcpy(address.sun_path, path);

    stage = "socket";
    fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        saved_errno = errno;
        qdiag("[irecovery-qemu] qrpc op=%u stage=%s errno=%d (%s)\n",
                op, stage, saved_errno, strerror(saved_errno));
        return -1003;
    }

    struct timeval limit = { .tv_sec = 30 };
    (void)setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &limit, sizeof(limit));
    (void)setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &limit, sizeof(limit));

    stage = "connect";
    if (connect(fd, (struct sockaddr *)&address, sizeof(address)) != 0) {
        saved_errno = errno;
        qdiag("[irecovery-qemu] qrpc op=%u stage=%s socket=%s errno=%d (%s)\n",
                op, stage, path, saved_errno, strerror(saved_errno));
        goto done;
    }
    stage = "send-rpc-header";
    if (qio(fd, request, sizeof(request), 1) != 0) {
        saved_errno = errno;
        qdiag("[irecovery-qemu] qrpc op=%u stage=%s errno=%d (%s)\n",
                op, stage, saved_errno, strerror(saved_errno));
        goto done;
    }
    stage = "send-rpc-payload";
    if (length && qio(fd, (void *)payload, length, 1) != 0) {
        saved_errno = errno;
        qdiag("[irecovery-qemu] qrpc op=%u stage=%s errno=%d (%s)\n",
                op, stage, saved_errno, strerror(saved_errno));
        goto done;
    }
    stage = "receive-rpc-header";
    if (qio(fd, response, sizeof(response), 0) != 0) {
        saved_errno = errno;
        qdiag("[irecovery-qemu] qrpc op=%u stage=%s errno=%d (%s)\n",
                op, stage, saved_errno, strerror(saved_errno));
        goto done;
    }
    if (response[1] > capacity || (response[1] && !reply)) {
        qdiag("[irecovery-qemu] qrpc op=%u invalid reply length=%u capacity=%u\n",
                op, response[1], capacity);
        result = -1004;
        goto done;
    }
    stage = "receive-rpc-payload";
    if (response[1] && qio(fd, reply, response[1], 0) != 0) {
        saved_errno = errno;
        qdiag("[irecovery-qemu] qrpc op=%u stage=%s errno=%d (%s)\n",
                op, stage, saved_errno, strerror(saved_errno));
        goto done;
    }
    if ((int32_t)response[0] > (int64_t)(reply ? response[1] : length)) {
        qdiag("[irecovery-qemu] qrpc op=%u malformed result=%d reply_length=%u\n",
                op, (int32_t)response[0], response[1]);
        result = -1005;
        goto done;
    }

    result = (int32_t)response[0];
    if (result < 0) {
        qdiag("[irecovery-qemu] qrpc op=%u bridge returned rpc_result=%d reply_length=%u\n",
                op, result, response[1]);
    } else {
        qdiag("[irecovery-qemu] qrpc op=%u success rpc_result=%d reply_length=%u\n",
                op, result, response[1]);
    }
done:
    close(fd);
    return result;
}

static int qcontrol(uint8_t kind, uint8_t req, uint16_t val, uint16_t index,
                    unsigned char *data, uint16_t length, unsigned timeout)
{
    unsigned char *request = calloc(1, 12u + length);
    int result;
    if (!request) return -1;
    request[0] = kind; request[1] = req;
    memcpy(request + 2, &val, 2); memcpy(request + 4, &index, 2);
    memcpy(request + 6, &length, 2); memcpy(request + 8, &timeout, 4);
    if (!(kind & 128) && length) memcpy(request + 12, data, length);
    result = qrpc(2, request, 12 + ((kind & 128) ? 0 : length),
                  (kind & 128) ? data : NULL, (kind & 128) ? length : 0);
    free(request);
    return result;
}

static int qbulk(unsigned char ep, unsigned char *data, int length,
                 int *transferred, unsigned timeout)
{
    uint32_t header[3];
    unsigned char *request;
    int result;
    if (!transferred || length < 0 || length > 1024*1024 - 12) return -1;
    *transferred = 0;
    header[0] = ep; header[1] = (uint32_t)length; header[2] = timeout;
    request = malloc(12u + (size_t)length);
    if (!request) return -1;
    memcpy(request, header, 12);
    if (!(ep & 128) && length) memcpy(request + 12, data, (size_t)length);
    result = qrpc(3, request, 12 + ((ep & 128) ? 0 : (uint32_t)length),
                  (ep & 128) ? data : NULL, (ep & 128) ? (uint32_t)length : 0);
    free(request);
    if (result < 0) return result;
    *transferred = result;
    return 0;
}

static irecv_error_t qopen(irecv_client_t *out, uint64_t ecid)
{
    char data[2048];
    uint32_t mode;
    int size;
    irecv_client_t client;
    if (!out) return IRECV_E_INVALID_INPUT;
    *out = NULL;

    qdiag("[irecovery-qemu] qopen begin ecid=0x%llx socket=%s\n",
            (unsigned long long)ecid,
            getenv("IRECV_QEMU_SOCKET") ? getenv("IRECV_QEMU_SOCKET") : "(unset)");
    size = qrpc(1, NULL, 0, data, sizeof(data) - 1);
    if (size < 5 || size >= (int)sizeof(data)) {
        qdiag("[irecovery-qemu] qopen query failed rpc_result=%d (%s)\n",
                size, size == -1001 ? "socket path unset" :
                      size == -1002 ? "socket path too long" :
                      size == -1003 ? "socket() failed" :
                      size == -1004 ? "invalid RPC reply length" :
                      size == -1005 ? "malformed RPC reply" :
                      size == -1 ? "bridge/transport returned -1; inspect preceding qrpc log" :
                      "unexpected query response");
        return IRECV_E_NO_DEVICE;
    }
    data[size] = 0;
    memcpy(&mode, data, 4);
    client = calloc(1, sizeof(*client));
    if (!client) {
        qdiag("[irecovery-qemu] qopen allocation failed\n");
        return IRECV_E_OUT_OF_MEMORY;
    }
    client->mode = mode;
    irecv_load_device_info_from_iboot_string(client, data + 4);
    client->device_info.pid = (uint16_t)mode;
    qdiag("[irecovery-qemu] qopen device mode=0x%04x pid=0x%04x cpid=0x%04x ecid=0x%llx\n",
            mode, client->device_info.pid, client->device_info.cpid,
            (unsigned long long)client->device_info.ecid);
    if (ecid && ecid != client->device_info.ecid) {
        qdiag("[irecovery-qemu] qopen ECID mismatch requested=0x%llx actual=0x%llx\n",
                (unsigned long long)ecid,
                (unsigned long long)client->device_info.ecid);
        irecv_close(client);
        return IRECV_E_NO_DEVICE;
    }
    client->handle = (void *)(uintptr_t)1;
    client->usb_config = 1;
    *out = client;
    return IRECV_E_SUCCESS;
}

struct qevents {
    pthread_t thread;
    atomic_int stop;
    irecv_device_event_cb_t callback;
    void *user_data;
};

static void *qevents_poll(void *opaque)
{
    struct qevents *events = opaque;
    irecv_client_t previous = NULL;
    while (!atomic_load(&events->stop)) {
        irecv_client_t current = NULL;
        qopen(&current, 0);
        if (previous && (!current || current->mode != previous->mode ||
                         current->device_info.ecid != previous->device_info.ecid)) {
            irecv_device_event_t event = {IRECV_DEVICE_REMOVE, previous->mode,
                                         &previous->device_info};
            events->callback(&event, events->user_data);
            irecv_close(previous); previous = NULL;
        }
        if (current && !previous) {
            irecv_device_event_t event = {IRECV_DEVICE_ADD, current->mode,
                                         &current->device_info};
            events->callback(&event, events->user_data);
            previous = current; current = NULL;
        }
        irecv_close(current);
        usleep(100000);
    }
    irecv_close(previous);
    return NULL;
}

static irecv_error_t qsubscribe(irecv_device_event_context_t *out,
                                irecv_device_event_cb_t callback, void *data)
{
    struct qevents *events;
    if (!out || !callback) return IRECV_E_INVALID_INPUT;
    events = calloc(1, sizeof(*events));
    if (!events) return IRECV_E_OUT_OF_MEMORY;
    events->callback = callback; events->user_data = data;
    if (pthread_create(&events->thread, NULL, qevents_poll, events)) {
        free(events); return IRECV_E_UNKNOWN_ERROR;
    }
    *out = (irecv_device_event_context_t)events;
    return IRECV_E_SUCCESS;
}

static irecv_error_t qunsubscribe(irecv_device_event_context_t context)
{
    struct qevents *events = (struct qevents *)context;
    if (!events) return IRECV_E_INVALID_INPUT;
    atomic_store(&events->stop, 1);
    pthread_join(events->thread, NULL);
    free(events);
    return IRECV_E_SUCCESS;
}
