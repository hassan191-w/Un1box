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
             "CPID: 0x%04x\nPID: 0x%04x\nPRODUCT: %s\nECID: 0x%016llx\nMODE: %s\n",
             info->cpid, info->pid,
             (device && device->product_type) ? device->product_type : "unknown",
             (unsigned long long)info->ecid, mode_name(mode));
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
                snprintf(output + used, sizeof(output) - used, "\nTransport: %.240s", diag);
        }
    }
    (*env)->ReleaseStringUTFChars(env, file_path, path);
    (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
    return (*env)->NewStringUTF(env, output);
}

/*
 * The next signed boot stage is sent only after iBSS has re-enumerated as
 * Recovery (PID 0x1281). Unlike the preceding DFU upload, this must not use
 * DFU_NOTIFY_FINISH: iBSS is already executing and accepts a normal IMG3 send.
 */
JNIEXPORT jstring JNICALL
Java_org_un1box_android_RecoveryIbsSUpload_nativeSendIbecAndGo(JNIEnv *env, jclass clazz,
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
        return (*env)->NewStringUTF(env, "ERROR: missing iBEC path or Recovery RPC socket");

    path = (*env)->GetStringUTFChars(env, file_path, NULL);
    socket_path = (*env)->GetStringUTFChars(env, rpc_socket, NULL);
    if (!path || !socket_path) {
        if (path) (*env)->ReleaseStringUTFChars(env, file_path, path);
        if (socket_path) (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
        return (*env)->NewStringUTF(env, "ERROR: could not read native iBEC upload arguments");
    }

    irecv_qemu_clear_error();
    if (setenv("IRECV_QEMU_SOCKET", socket_path, 1) != 0) {
        snprintf(output, sizeof(output), "ERROR: setenv IRECV_QEMU_SOCKET failed (%d)", errno);
        goto done_ibec;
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
                 "ERROR: Recovery transport did not become available after 30 seconds (%d: %s)",
                 error, irecv_strerror(error));
        goto done_ibec;
    }

    info = irecv_get_device_info(client);
    error = irecv_get_mode(client, &mode);
    if (error != IRECV_E_SUCCESS || !info) {
        snprintf(output, sizeof(output), "ERROR: reading Recovery identity failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_ibec;
    }
    (void)irecv_devices_get_device_by_client(client, &device);
    if (strcmp(mode_name(mode), "Recovery") != 0 || info->cpid != 0x8720 ||
        info->pid != 0x1281 || !device || !device->product_type ||
        strcmp(device->product_type, "iPod2,1") != 0) {
        snprintf(output, sizeof(output),
                 "ERROR: refusing iBEC upload to unexpected device (CPID 0x%04x, PID 0x%04x, PRODUCT %s, mode %s)",
                 info->cpid, info->pid,
                 (device && device->product_type) ? device->product_type : "unknown",
                 mode_name(mode));
        goto close_ibec;
    }

    error = irecv_send_file(client, path, IRECV_SEND_OPT_NONE);
    if (error != IRECV_E_SUCCESS) {
        snprintf(output, sizeof(output), "ERROR: Recovery iBEC irecv_send_file failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_ibec;
    }

    error = irecv_send_command(client, "go");
    if (error != IRECV_E_SUCCESS) {
        snprintf(output, sizeof(output), "ERROR: iBEC uploaded but iBoot 'go' command failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_ibec;
    }
    snprintf(output, sizeof(output),
             "OK: iBEC IMG3 sent without DFU_NOTIFY_FINISH and 'go' accepted (CPID 0x%04x, PID 0x%04x, PRODUCT iPod2,1).",
             info->cpid, info->pid, device->product_type);

close_ibec:
    irecv_close(client);
done_ibec:
    if (strncmp(output, "ERROR:", 6) == 0) {
        const char *diag = irecv_qemu_last_error();
        if (diag && diag[0]) {
            size_t used = strlen(output);
            if (used < sizeof(output) - 1)
                snprintf(output + used, sizeof(output) - used, "\\nTransport: %.240s", diag);
        }
    }
    if (path) (*env)->ReleaseStringUTFChars(env, file_path, path);
    if (socket_path) (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
    return (*env)->NewStringUTF(env, output);
}



/*
 * Upload the board-matched Recovery cable/iTunes picture to the running iBEC
 * prompt, then request display. This is deliberately Recovery-only (PID 0x1281).
 */
JNIEXPORT jstring JNICALL
Java_org_un1box_android_RecoveryIbsSUpload_nativeSendRecoveryPicture(JNIEnv *env, jclass clazz,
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
        return (*env)->NewStringUTF(env, "ERROR: missing Recovery picture path or RPC socket");

    path = (*env)->GetStringUTFChars(env, file_path, NULL);
    socket_path = (*env)->GetStringUTFChars(env, rpc_socket, NULL);
    if (!path || !socket_path) {
        if (path) (*env)->ReleaseStringUTFChars(env, file_path, path);
        if (socket_path) (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
        return (*env)->NewStringUTF(env, "ERROR: could not read Recovery picture arguments");
    }

    irecv_qemu_clear_error();
    if (setenv("IRECV_QEMU_SOCKET", socket_path, 1) != 0) {
        snprintf(output, sizeof(output), "ERROR: setenv IRECV_QEMU_SOCKET failed (%d)", errno);
        goto done_picture;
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
                 "ERROR: iBEC Recovery transport unavailable after 30 seconds (%d: %s)",
                 error, irecv_strerror(error));
        goto done_picture;
    }

    info = irecv_get_device_info(client);
    error = irecv_get_mode(client, &mode);
    if (error != IRECV_E_SUCCESS || !info) {
        snprintf(output, sizeof(output), "ERROR: reading iBEC Recovery identity failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_picture;
    }
    (void)irecv_devices_get_device_by_client(client, &device);
    if (strcmp(mode_name(mode), "Recovery") != 0 || info->cpid != 0x8720 ||
        info->pid != 0x1281 || !device || !device->product_type ||
        strcmp(device->product_type, "iPod2,1") != 0) {
        snprintf(output, sizeof(output),
                 "ERROR: refusing Recovery picture upload to unexpected device (CPID 0x%04x, PID 0x%04x, PRODUCT %s, mode %s)",
                 info->cpid, info->pid,
                 (device && device->product_type) ? device->product_type : "unknown",
                 mode_name(mode));
        goto close_picture;
    }

    error = irecv_send_file(client, path, IRECV_SEND_OPT_NONE);
    if (error != IRECV_E_SUCCESS) {
        snprintf(output, sizeof(output), "ERROR: Recovery picture IMG3 upload failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_picture;
    }

    error = irecv_send_command(client, "setpicture 0");
    if (error != IRECV_E_SUCCESS) {
        snprintf(output, sizeof(output), "ERROR: plaintext Recovery picture uploaded but iBoot 'setpicture 0' failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_picture;
    }

    error = irecv_send_command(client, "bgcolor 0 0 0");
    if (error != IRECV_E_SUCCESS) {
        snprintf(output, sizeof(output), "ERROR: iBoot accepted 'setpicture 0' but 'bgcolor 0 0 0' failed: %d (%s)",
                 error, irecv_strerror(error));
        goto close_picture;
    }
    snprintf(output, sizeof(output),
             "OK: unencrypted Recovery picture IMG3 uploaded; 'setpicture 0' and 'bgcolor 0 0 0' accepted (CPID 0x%04x, PID 0x%04x, PRODUCT iPod2,1).",
             info->cpid, info->pid);

close_picture:
    irecv_close(client);
done_picture:
    if (strncmp(output, "ERROR:", 6) == 0) {
        const char *diag = irecv_qemu_last_error();
        if (diag && diag[0]) {
            size_t used = strlen(output);
            if (used < sizeof(output) - 1)
                snprintf(output + used, sizeof(output) - used, "\\nTransport: %.220s", diag);
        }
    }
    if (path) (*env)->ReleaseStringUTFChars(env, file_path, path);
    if (socket_path) (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
    return (*env)->NewStringUTF(env, output);
}


/* Open the app's private Recovery RPC transport for the small in-app tool panel. */
static int open_tool_client(const char *socket_path, irecv_client_t *client,
                            const struct irecv_device_info **info, irecv_device_t *device,
                            int *mode, char *output, size_t output_size)
{
    irecv_error_t error = IRECV_E_UNKNOWN_ERROR;
    struct timespec pause_time;
    int attempt;

    *client = NULL;
    *info = NULL;
    *device = NULL;
    *mode = 0;
    irecv_qemu_clear_error();
    if (setenv("IRECV_QEMU_SOCKET", socket_path, 1) != 0) {
        snprintf(output, output_size, "ERROR: setenv IRECV_QEMU_SOCKET failed (%d)", errno);
        return -1;
    }
    pause_time.tv_sec = 0;
    pause_time.tv_nsec = 250000000L;
    for (attempt = 1; attempt <= 40; ++attempt) {
        error = irecv_open_with_ecid(client, 0);
        if (error == IRECV_E_SUCCESS && *client)
            break;
        if (*client) {
            irecv_close(*client);
            *client = NULL;
        }
        if (attempt < 40)
            (void)nanosleep(&pause_time, NULL);
    }
    if (error != IRECV_E_SUCCESS || !*client) {
        snprintf(output, output_size, "ERROR: libirecovery connection failed (%d: %s)",
                 error, irecv_strerror(error));
        return -1;
    }
    *info = irecv_get_device_info(*client);
    error = irecv_get_mode(*client, mode);
    (void)irecv_devices_get_device_by_client(*client, device);
    if (error != IRECV_E_SUCCESS || !*info) {
        snprintf(output, output_size, "ERROR: reading USB device identity failed (%d: %s)",
                 error, irecv_strerror(error));
        irecv_close(*client);
        *client = NULL;
        return -1;
    }
    return 0;
}

static int require_n72_recovery(const struct irecv_device_info *info, irecv_device_t device,
                                int mode, char *output, size_t output_size)
{
    if (strcmp(mode_name(mode), "Recovery") != 0 || info->cpid != 0x8720 ||
        info->pid != 0x1281 || !device || !device->product_type ||
        strcmp(device->product_type, "iPod2,1") != 0) {
        snprintf(output, output_size,
                 "ERROR: Recovery tools require iPod2,1 Recovery (CPID 0x8720/PID 0x1281); got CPID 0x%04x PID 0x%04x PRODUCT %s MODE %s",
                 info->cpid, info->pid,
                 (device && device->product_type) ? device->product_type : "unknown",
                 mode_name(mode));
        return -1;
    }
    return 0;
}

JNIEXPORT jstring JNICALL
Java_org_un1box_android_RecoveryIbsSUpload_nativeQueryWithSocket(JNIEnv *env, jclass clazz, jstring rpc_socket)
{
    irecv_client_t client = NULL;
    const struct irecv_device_info *info = NULL;
    irecv_device_t device = NULL;
    int mode = 0;
    const char *socket_path = NULL;
    char output[512];
    (void)clazz;

    if (!rpc_socket)
        return (*env)->NewStringUTF(env, "ERROR: missing Recovery RPC socket");
    socket_path = (*env)->GetStringUTFChars(env, rpc_socket, NULL);
    if (!socket_path)
        return (*env)->NewStringUTF(env, "ERROR: could not read Recovery RPC socket");
    if (open_tool_client(socket_path, &client, &info, &device, &mode, output, sizeof(output)) == 0) {
        snprintf(output, sizeof(output), "CPID: 0x%04x\nPID: 0x%04x\nPRODUCT: %s\nECID: 0x%016llx\nMODE: %s\n",
                 info->cpid, info->pid,
                 (device && device->product_type) ? device->product_type : "unknown",
                 (unsigned long long)info->ecid, mode_name(mode));
        irecv_close(client);
    } else {
        const char *diag = irecv_qemu_last_error();
        if (diag && diag[0]) {
            size_t used = strlen(output);
            if (used < sizeof(output) - 1)
                snprintf(output + used, sizeof(output) - used, "\\nTransport: %.180s", diag);
    }
    }
    (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
    return (*env)->NewStringUTF(env, output);
}

JNIEXPORT jstring JNICALL
Java_org_un1box_android_RecoveryIbsSUpload_nativeSendRecoveryCommand(JNIEnv *env, jclass clazz,
                                                                     jstring command_text, jstring rpc_socket)
{
    irecv_client_t client = NULL;
    const struct irecv_device_info *info = NULL;
    irecv_device_t device = NULL;
    int mode = 0;
    irecv_error_t error;
    const char *command = NULL;
    const char *socket_path = NULL;
    char output[512];
    (void)clazz;

    if (!command_text || !rpc_socket)
        return (*env)->NewStringUTF(env, "ERROR: missing iBoot command or RPC socket");
    command = (*env)->GetStringUTFChars(env, command_text, NULL);
    socket_path = (*env)->GetStringUTFChars(env, rpc_socket, NULL);
    if (!command || !socket_path) {
        if (command) (*env)->ReleaseStringUTFChars(env, command_text, command);
        if (socket_path) (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
        return (*env)->NewStringUTF(env, "ERROR: could not read iBoot command arguments");
    }
    if (open_tool_client(socket_path, &client, &info, &device, &mode, output, sizeof(output)) != 0)
        goto done_command;
    if (require_n72_recovery(info, device, mode, output, sizeof(output)) != 0)
        goto close_command;
    error = irecv_send_command(client, command);
    if (error != IRECV_E_SUCCESS)
        snprintf(output, sizeof(output), "ERROR: iBoot command failed (%d: %s)", error, irecv_strerror(error));
    else
        snprintf(output, sizeof(output), "OK: iBoot accepted command: %s", command);
close_command:
    irecv_close(client);
done_command:
    if (strncmp(output, "ERROR:", 6) == 0) {
        const char *diag = irecv_qemu_last_error();
        if (diag && diag[0]) {
            size_t used = strlen(output);
            if (used < sizeof(output) - 1)
                snprintf(output + used, sizeof(output) - used, "\\nTransport: %.160s", diag);
        }
    }
    (*env)->ReleaseStringUTFChars(env, command_text, command);
    (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
    return (*env)->NewStringUTF(env, output);
}

JNIEXPORT jstring JNICALL
Java_org_un1box_android_RecoveryIbsSUpload_nativeSendCustomFile(JNIEnv *env, jclass clazz,
                                                                 jstring file_path, jstring rpc_socket)
{
    irecv_client_t client = NULL;
    const struct irecv_device_info *info = NULL;
    irecv_device_t device = NULL;
    int mode = 0;
    irecv_error_t error;
    const char *path = NULL;
    const char *socket_path = NULL;
    char output[512];
    (void)clazz;

    if (!file_path || !rpc_socket)
        return (*env)->NewStringUTF(env, "ERROR: missing custom file path or RPC socket");
    path = (*env)->GetStringUTFChars(env, file_path, NULL);
    socket_path = (*env)->GetStringUTFChars(env, rpc_socket, NULL);
    if (!path || !socket_path) {
        if (path) (*env)->ReleaseStringUTFChars(env, file_path, path);
        if (socket_path) (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
        return (*env)->NewStringUTF(env, "ERROR: could not read custom file arguments");
    }
    if (open_tool_client(socket_path, &client, &info, &device, &mode, output, sizeof(output)) != 0)
        goto done_file;
    if (require_n72_recovery(info, device, mode, output, sizeof(output)) != 0)
        goto close_file;
    error = irecv_send_file(client, path, IRECV_SEND_OPT_NONE);
    if (error != IRECV_E_SUCCESS)
        snprintf(output, sizeof(output), "ERROR: custom Recovery file upload failed (%d: %s)", error, irecv_strerror(error));
    else
        snprintf(output, sizeof(output), "OK: custom Recovery file uploaded (%s)", path);
close_file:
    irecv_close(client);
done_file:
    if (strncmp(output, "ERROR:", 6) == 0) {
        const char *diag = irecv_qemu_last_error();
        if (diag && diag[0]) {
            size_t used = strlen(output);
            if (used < sizeof(output) - 1)
                snprintf(output + used, sizeof(output) - used, "\\nTransport: %.160s", diag);
        }
    }
    (*env)->ReleaseStringUTFChars(env, file_path, path);
    (*env)->ReleaseStringUTFChars(env, rpc_socket, socket_path);
    return (*env)->NewStringUTF(env, output);
}
