#ifndef UN1BOX_RECOVERY_IO_H
#define UN1BOX_RECOVERY_IO_H

#include <errno.h>
#include <limits.h>
#include <poll.h>
#include <stddef.h>
#include <stdint.h>
#include <sys/socket.h>
#include <time.h>

enum urw_io_result {
    URW_IO_OK = 0,
    URW_IO_ERROR = -1,
    URW_IO_TIMEOUT = -2,
    URW_IO_EOF = -3
};

static inline int64_t urw_monotonic_ms(void)
{
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0)
        return -1;
    return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static inline int urw_wait_ready(int fd, short events, int64_t deadline_ms)
{
    for (;;) {
        int64_t now = urw_monotonic_ms();
        if (now < 0)
            return URW_IO_ERROR;
        int64_t remaining = deadline_ms - now;
        if (remaining < 0)
            remaining = 0;
        int timeout = remaining > INT_MAX ? INT_MAX : (int)remaining;
        struct pollfd pfd = { .fd = fd, .events = events, .revents = 0 };
        int rc = poll(&pfd, 1, timeout);
        if (rc > 0) {
            if (pfd.revents & events)
                return URW_IO_OK;
            if (pfd.revents & (POLLERR | POLLNVAL)) {
                errno = EIO;
                return URW_IO_ERROR;
            }
            if (pfd.revents & POLLHUP)
                return URW_IO_OK; /* recv reports EOF; send reports EPIPE */
            continue;
        }
        if (rc == 0)
            return URW_IO_TIMEOUT;
        if (errno != EINTR)
            return URW_IO_ERROR;
    }
}

static inline int urw_send_all(int fd, const void *buffer, size_t length,
                               uint32_t timeout_ms)
{
    const uint8_t *p = (const uint8_t *)buffer;
    int64_t start = urw_monotonic_ms();
    if (start < 0 || (!buffer && length))
        return URW_IO_ERROR;
    int64_t deadline = start + timeout_ms;
    while (length) {
        int ready = urw_wait_ready(fd, POLLOUT, deadline);
        if (ready != URW_IO_OK)
            return ready;
#ifdef MSG_NOSIGNAL
        ssize_t n = send(fd, p, length, MSG_NOSIGNAL);
#else
        ssize_t n = send(fd, p, length, 0);
#endif
        if (n > 0) {
            p += (size_t)n;
            length -= (size_t)n;
            continue;
        }
        if (n == 0)
            return URW_IO_ERROR;
        if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK)
            continue;
        return URW_IO_ERROR;
    }
    return URW_IO_OK;
}

static inline int urw_recv_all(int fd, void *buffer, size_t length,
                               uint32_t timeout_ms)
{
    uint8_t *p = (uint8_t *)buffer;
    int64_t start = urw_monotonic_ms();
    if (start < 0 || (!buffer && length))
        return URW_IO_ERROR;
    int64_t deadline = start + timeout_ms;
    while (length) {
        int ready = urw_wait_ready(fd, POLLIN, deadline);
        if (ready != URW_IO_OK)
            return ready;
        ssize_t n = recv(fd, p, length, 0);
        if (n > 0) {
            p += (size_t)n;
            length -= (size_t)n;
            continue;
        }
        if (n == 0)
            return URW_IO_EOF;
        if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK)
            continue;
        return URW_IO_ERROR;
    }
    return URW_IO_OK;
}

#endif
