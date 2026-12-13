#include <jni.h>

#include <string>
#include <vector>

#include "crash_handler.h"
#include "io_hooks.h"
#include "log.h"

namespace {

std::string ToStd(JNIEnv* env, jstring s) {
    if (!s) return std::string();
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string r(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}

// rules: [from0, to0, from1, to1, ...]
jint NativeInit(JNIEnv* env, jclass, jobjectArray rules) {
    if (!rules) return -1;
    jsize n = env->GetArrayLength(rules);
    for (jsize i = 0; i + 1 < n; i += 2) {
        auto from = static_cast<jstring>(env->GetObjectArrayElement(rules, i));
        auto to = static_cast<jstring>(env->GetObjectArrayElement(rules, i + 1));
        vspace::IoAddRule(ToStd(env, from), ToStd(env, to));
        env->DeleteLocalRef(from);
        env->DeleteLocalRef(to);
    }
    vspace::IoSeal();
    return n / 2;
}

jint NativeEnable(JNIEnv*, jclass) { return vspace::IoEnable(); }

jstring NativeRedirect(JNIEnv* env, jclass, jstring path) {
    std::string p = ToStd(env, path);
    char out[4096];
    if (vspace::IoRedirectForTest(p.c_str(), out, sizeof out)) return env->NewStringUTF(out);
    return nullptr;
}

jlongArray NativeStats(JNIEnv* env, jclass) {
    long long s[3];
    vspace::IoStats(s);
    jlong v[3] = {s[0], s[1], s[2]};
    jlongArray arr = env->NewLongArray(3);
    env->SetLongArrayRegion(arr, 0, 3, v);
    return arr;
}

jboolean NativeInstallCrashHandler(JNIEnv* env, jclass, jstring path, jstring proc) {
    std::string p = ToStd(env, path), n = ToStd(env, proc);
    return vspace::InstallCrashHandler(p.c_str(), n.c_str()) ? JNI_TRUE : JNI_FALSE;
}

void NativeSetProcessName(JNIEnv* env, jclass, jstring name) {
    std::string n = ToStd(env, name);
    vspace::IoSetProcessName(n.c_str());
}

jboolean NativeIsEnabled(JNIEnv*, jclass) { return vspace::IoEnabled() ? JNI_TRUE : JNI_FALSE; }

const JNINativeMethod kMethods[] = {
    {"nativeInit", "([Ljava/lang/String;)I", reinterpret_cast<void*>(NativeInit)},
    {"nativeEnable", "()I", reinterpret_cast<void*>(NativeEnable)},
    {"nativeRedirect", "(Ljava/lang/String;)Ljava/lang/String;", reinterpret_cast<void*>(NativeRedirect)},
    {"nativeStats", "()[J", reinterpret_cast<void*>(NativeStats)},
    {"nativeInstallCrashHandler", "(Ljava/lang/String;Ljava/lang/String;)Z", reinterpret_cast<void*>(NativeInstallCrashHandler)},
    {"nativeSetProcessName", "(Ljava/lang/String;)V", reinterpret_cast<void*>(NativeSetProcessName)},
    {"nativeIsEnabled", "()Z", reinterpret_cast<void*>(NativeIsEnabled)},
};

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass c = env->FindClass("com/clonex/engine/nativeio/NativeEngine");
    if (!c) return JNI_ERR;
    if (env->RegisterNatives(c, kMethods, sizeof(kMethods) / sizeof(kMethods[0])) != JNI_OK) return JNI_ERR;
    return JNI_VERSION_1_6;
}
