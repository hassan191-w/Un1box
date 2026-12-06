#include <jni.h>
#include <stdint.h>
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "libirecovery.h"

extern const char *irecv_qemu_last_error(void);
extern void irecv_qemu_clear_error(void);

static const char *mode_name(int mode)
{
    switch (mode) {
    case IRECV_K_DFU_MODE: return "DFU";
    case IRECV_K_RECOVERY_MODE_2: return "Recovery";
    case IRECV_K_RECOVERY_MODE_1: return "Recovery";
    case IRECV_K_RECOVERY_MODE_3: return "Recovery";
    case IRECV_K_RECOVERY_MODE_4: return "Recovery";
    default: return "Unknown";
    }
}

JNIEXPORT jstring JNICALL
Java_org_un1box_android_RecoveryIbsSUpload_nativeQuery(JNIEnv *env, jclass clazz)
{
    irecv_client_t client = NULL;
    irecv_error_t error;
    int mode = 0;
    const struct irecv_device_info *info;
    irecv_device_t device = NULL;
    char output[512];
    (void)clazz;
    error = irecv_open_with_ecid(&client, 0);
    if (error != IRECV_E_SUCCESS || !client) {
        snprintf(output, sizeof(output), "ERROR: irecv_open_with_ecid=%d (%s)",
                 error, irecv_strerror(error));
        return (*env)->NewStringUTF(env, output);
    }
    info = irecv_get_device_info(client);
    error = irecv_get_mode(client, &mode);
    if (!info || error != IRECV_E_SUCCESS) {
        irecv_close(client);
        return (*env)->NewStringUTF(env, "ERROR: could not read device information");
    }
    (void)irecv_devices_get_device_by_client(client, &device);
    snprintf(output, sizeof(output),
             "CPID: 0x%04x\nPID: 0x%04x\nPRODUCT: %s\nMODE: %s\n",
             info->cpid, info->pid,
             (device && device->product_type) ? device->product_type : "unknown",
             mode_name(mode));
    irecv_close(client);
    return (*env)->NewStringUTF(env, output);
}

/*
 * Upload iBSS in the same process and through the same patched transport as
 * nativeQuery(). Retry opening the transport because USB enumeration can lag
 * behind the QEMU USB-TCP handshake and the first DFU query.
 */
JNIEXPORT jstring JNICALL
Java_org_un1box_android_RecoveryIbsSUpload_nativeSendFile(JNIEnv *env, jclass clazz,
                                                           jstring file_path,
                                                           jstring rpc_socket)
{
    irecv_client_t client = NULL;
    irecv_error_t error = IRECV_E_UNKNOWN_ERROR;
    int mode = 0;
    const struct irecv_device_info *info;
    irecv_device_t device = NULL;
    const char *path = NULL;
    const char *socket_path = NULL;
    char output[512];
    struct timespec pause_time;
    int attempt;
    (void)clazz;

    if (!file_path || !rpc_socket)
        return (*env)->NewStringUTF(env, "ERROR: missing iBSS path or Recovery RPC socket");

    path = (*env)->GetStringUTFChars(env, file_path, NULL);
    socket_path = (*env)->GetStringUTFChars(env, rpc_socket, NULL);
    if (!path || !socket_path) {
        if (path) (*env)->ReleaseStringUTFChars(env, file_path, path);
        if (socket_path) (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
        return (*env)->NewStringUTF(env, "ERROR: could not read native upload arguments");
    }

    irecv_qemu_clear_error();

    if (setenv("IRECV_QEMU_SOCKET", socket_path, 1) != 0) {
        snprintf(output, sizeof(output), "ERROR: setenv IRECV_QEMU_SOCKET failed (%d)", errno);
        goto done;
    }

    pause_time.tv_sec = 0;
    pause_time.tv_nsec = 250000000L;
    for (attempt = 1; attempt <= 120; ++attempt) {
        client = NULL;
        error = irecv_open_with_ecid(&client, 0);
        if (error == IRECV_E_SUCCESS && client)
            break;

        if (client) {
            irecv_close(client);
            client = NULL;
        }
        if (attempt < 120)
            (void)nanosleep(&pause_time, NULL);
    }

    if (error != IRECV_E_SUCCESS || !client) {
        snprintf(output, sizeof(output),
                 "ERROR: DFU transport did not become available after 30 seconds (%d: %s)",
                 error, irecv_strerror(error));
        goto done;
    }

    info = irecv_get_device_info(client);
    error = irecv_get_mode(client, &mode);
    if (error != IRECV_E_SUCCESS || !info) {
        snprintf(output, sizeof(output), "ERROR: reading DFU identity failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_client;
    }
    (void)irecv_devices_get_device_by_client(client, &device);
    if (mode != IRECV_K_DFU_MODE || info->cpid != 0x8720 ||
        info->pid != 0x1227 || !device || !device->product_type ||
        strcmp(device->product_type, "iPod2,1") != 0) {
        snprintf(output, sizeof(output),
                 "ERROR: refusing iBSS upload to unexpected device (CPID 0x%04x, PID 0x%04x, PRODUCT %s, mode %s)",
                 info->cpid, info->pid,
                 (device && device->product_type) ? device->product_type : "unknown",
                 mode_name(mode));
        goto close_client;
    }

    error = irecv_send_file(client, path, IRECV_SEND_OPT_DFU_NOTIFY_FINISH);
    if (error != IRECV_E_SUCCESS) {
        snprintf(output, sizeof(output), "ERROR: irecv_send_file failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_client;
    }
    snprintf(output, sizeof(output),
             "OK: iBSS upload completed with DFU_NOTIFY_FINISH (CPID 0x%04x, PID 0x%04x, PRODUCT iPod2,1).",
             info->cpid, info->pid);

close_client:
    irecv_close(client);
done:
    if (strncmp(output, "ERROR:", 6) == 0) {
        const char *diag = irecv_qemu_last_error();
        if (diag && diag[0]) {
            size_t used = strlen(output);
            if (used < sizeof(output) - 1)
                snprintf(output + used, sizeof(output) - used, "\\nTransport: %.240s", diag);
        }
    }
    (*env)->ReleaseStringUTFChars(env, file_path, path);
    (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
    return (*env)->NewStringUTF(env, output);
}
