#define _POSIX_C_SOURCE 200809L
#include "../recovery_wire.h"
#include "../recovery_io.h"
#include <assert.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

struct writer_args { int fd; const uint8_t *data; size_t length; };
static void *writer(void *opaque)
{
    struct writer_args *args = opaque;
    assert(urw_send_all(args->fd, args->data, args->length, 2000) == URW_IO_OK);
    return NULL;
}

static void test_socket_io(void)
{
    int sockets[2];
    uint8_t sent[65536], received[65536];
    pthread_t thread;
    struct writer_args args;
    for (size_t i = 0; i < sizeof(sent); i++)
        sent[i] = (uint8_t)(i * 31u);
    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == 0);
    args.fd = sockets[0]; args.data = sent; args.length = sizeof(sent);
    assert(pthread_create(&thread, NULL, writer, &args) == 0);
    assert(urw_recv_all(sockets[1], received, sizeof(received), 2000) == URW_IO_OK);
    assert(memcmp(sent, received, sizeof(sent)) == 0);
    assert(pthread_join(thread, NULL) == 0);
    close(sockets[0]); close(sockets[1]);

    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == 0);
    assert(urw_recv_all(sockets[1], received, 1, 5) == URW_IO_TIMEOUT);
    close(sockets[0]);
    assert(urw_recv_all(sockets[1], received, 1, 100) == URW_IO_EOF);
    close(sockets[1]);

    assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sockets) == 0);
    close(sockets[1]);
    assert(urw_send_all(sockets[0], sent, 1, 100) == URW_IO_ERROR);
    close(sockets[0]);
}

int main(void)
{
    test_socket_io();
    puts("recovery socket I/O tests passed");
    return 0;
}
