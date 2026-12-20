#include <jni.h>
#include <cstdint>
#include <string>

extern "C" int urw_recovery_bridge_run(const char *rpc_path, const char *handoff_path, uint16_t requested);
extern "C" void urw_recovery_bridge_stop(void);

extern "C" JNIEXPORT jint JNICALL
Java_org_un1box_android_RecoveryBridge_nativeRun(JNIEnv *env, jobject,
                                                  jstring rpc_path,
                                                  jstring handoff_path,
                                                  jint port) {
    if (!rpc_path || !handoff_path || port < 0 || port > 65535) return 2;
    const char *rpc = env->GetStringUTFChars(rpc_path, nullptr);
    const char *handoff = env->GetStringUTFChars(handoff_path, nullptr);
    if (!rpc || !handoff) {
        if (rpc) env->ReleaseStringUTFChars(rpc_path, rpc);
        if (handoff) env->ReleaseStringUTFChars(handoff_path, handoff);
        return 2;
    }
    const int result = urw_recovery_bridge_run(rpc, handoff, static_cast<uint16_t>(port));
    env->ReleaseStringUTFChars(rpc_path, rpc);
    env->ReleaseStringUTFChars(handoff_path, handoff);
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_org_un1box_android_RecoveryBridge_nativeStop(JNIEnv *, jobject) {
    urw_recovery_bridge_stop();
}
