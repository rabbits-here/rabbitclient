#include <jni.h>
#include <string>

#include "rabbit_replay.hpp"

namespace {
std::string fromJString(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

jstring toJString(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}
} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_nativeInitialize(JNIEnv* env, jclass, jstring version, jboolean force) {
    return toJString(env, rabbit::ReplayCore::instance().initialize(fromJString(env, version), force == JNI_TRUE));
}

JNIEXPORT jstring JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_status(JNIEnv* env, jclass) {
    return toJString(env, rabbit::ReplayCore::instance().statusText());
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_startRecording(JNIEnv* env, jclass, jstring path, jstring headerJson) {
    return rabbit::ReplayCore::instance().startRecording(fromJString(env, path), fromJString(env, headerJson))
        ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_cancelArmedRecording(JNIEnv* env, jclass) {
    return rabbit::ReplayCore::instance().cancelArmedRecording() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_stopAndFinalizeRecording(JNIEnv* env, jclass) {
    return rabbit::ReplayCore::instance().stopAndFinalizeRecording() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_preparePlayback(JNIEnv* env, jclass, jstring path) {
    return rabbit::ReplayCore::instance().preparePlayback(fromJString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_setPaused(JNIEnv* env, jclass, jboolean paused) {
    return rabbit::ReplayCore::instance().setPaused(paused == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_seekToMs(JNIEnv* env, jclass, jlong positionMs) {
    return rabbit::ReplayCore::instance().seekToMs(static_cast<int64_t>(positionMs)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_setSpeed(JNIEnv* env, jclass, jfloat speed) {
    return rabbit::ReplayCore::instance().setSpeed(static_cast<float>(speed)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_stopPlayback(JNIEnv* env, jclass) {
    return rabbit::ReplayCore::instance().stopPlayback() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_nativeWriteDiagnostics(JNIEnv* env, jclass, jstring path) {
    return rabbit::ReplayCore::instance().writeDiagnostics(fromJString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_levimc_launcher_core_replay_NativeReplayCore_nativeInstallCrashHandler(JNIEnv* env, jclass, jstring path) {
    return rabbit::ReplayCore::instance().installCrashHandler(fromJString(env, path)) ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
