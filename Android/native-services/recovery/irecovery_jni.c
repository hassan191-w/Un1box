#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include "libirecovery.h"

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
        snprintf(output, sizeof(output), "ERROR: irecv_open_with_ecid=%d", error);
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

JNIEXPORT jint JNICALL
Java_org_un1box_android_RecoveryIbsSUpload_nativeUpload(JNIEnv *env, jclass clazz,
                                                         jstring path)
{
    irecv_client_t client = NULL;
    irecv_error_t error;
    const char *filename;
    int mode = 0;
    (void)clazz;
    if (!path) return IRECV_E_INVALID_INPUT;
    filename = (*env)->GetStringUTFChars(env, path, NULL);
    if (!filename) return IRECV_E_OUT_OF_MEMORY;
    error = irecv_open_with_ecid(&client, 0);
    if (error == IRECV_E_SUCCESS && client) {
        error = irecv_get_mode(client, &mode);
        if (error == IRECV_E_SUCCESS && mode != IRECV_K_DFU_MODE)
            error = IRECV_E_UNSUPPORTED;
        if (error == IRECV_E_SUCCESS)
            error = irecv_send_file(client, filename, IRECV_SEND_OPT_NONE);
        irecv_close(client);
    }
    (*env)->ReleaseStringUTFChars(env, path, filename);
    return (jint)error;
}
