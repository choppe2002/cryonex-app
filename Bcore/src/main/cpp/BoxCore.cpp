



#include "BoxCore.h"
#include "Log.h"
#include "IO.h"
#include <jni.h>
#include <JniHook/JniHook.h>
#include <Hook/VMClassLoaderHook.h>
#include <Hook/UnixFileSystemHook.h>
#include <Hook/FileSystemHook.h>
#include <Hook/BinderHook.h>
#include <Hook/DexFileHook.h>
#include <Hook/RuntimeHook.h>
#include <Hook/PacketShieldHook.h>
#include "Utils/HexDump.h"
#include "hidden_api.h"

struct {
    JavaVM *vm;
    jclass NativeCoreClass;
    jmethodID getCallingUidId;
    jmethodID redirectPathString;
    jmethodID redirectPathFile;
    jmethodID loadEmptyDex;
    jmethodID loadEmptyDexL;
    int api_level;
} VMEnv;


JNIEnv *getEnv() {
    JNIEnv *env;
    VMEnv.vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
    return env;
}

JNIEnv *ensureEnvCreated() {
    JNIEnv *env = getEnv();
    if (env == NULL) {
        VMEnv.vm->AttachCurrentThread(&env, NULL);
    }
    return env;
}

int BoxCore::getCallingUid(JNIEnv *env, int orig) {
    env = ensureEnvCreated();
    return env->CallStaticIntMethod(VMEnv.NativeCoreClass, VMEnv.getCallingUidId, orig);
}

jstring BoxCore::redirectPathString(JNIEnv *env, jstring path) {
    env = ensureEnvCreated();
    return (jstring) env->CallStaticObjectMethod(VMEnv.NativeCoreClass, VMEnv.redirectPathString, path);
}

jobject BoxCore::redirectPathFile(JNIEnv *env, jobject path) {
    env = ensureEnvCreated();
    return env->CallStaticObjectMethod(VMEnv.NativeCoreClass, VMEnv.redirectPathFile, path);
}

jlongArray BoxCore::loadEmptyDex(JNIEnv *env) {
    env = ensureEnvCreated();
    return (jlongArray) env->CallStaticObjectMethod(VMEnv.NativeCoreClass, VMEnv.loadEmptyDex);
}

int BoxCore::getApiLevel() {
    return VMEnv.api_level;
}

JavaVM *BoxCore::getJavaVM() {
    return VMEnv.vm;
}

void nativeHook(JNIEnv *env) {
    BaseHook::init(env);
    UnixFileSystemHook::init(env);
    FileSystemHook::init();
    VMClassLoaderHook::init(env);

    BinderHook::init(env);
    DexFileHook::init(env);
}

void hideXposed(JNIEnv *env, jclass clazz) {
    ALOGD("set hideXposed");
    VMClassLoaderHook::hideXposed();
}

void init(JNIEnv *env, jobject clazz, jint api_level) {
    ALOGD("NativeCore init.");
    VMEnv.api_level = api_level;
    VMEnv.NativeCoreClass = (jclass) env->NewGlobalRef(env->FindClass(VMCORE_CLASS));
    VMEnv.getCallingUidId = env->GetStaticMethodID(VMEnv.NativeCoreClass, "getCallingUid", "(I)I");
    VMEnv.redirectPathString = env->GetStaticMethodID(VMEnv.NativeCoreClass, "redirectPath",
                                                      "(Ljava/lang/String;)Ljava/lang/String;");
    VMEnv.redirectPathFile = env->GetStaticMethodID(VMEnv.NativeCoreClass, "redirectPath",
                                                    "(Ljava/io/File;)Ljava/io/File;");
    VMEnv.loadEmptyDex = env->GetStaticMethodID(VMEnv.NativeCoreClass, "loadEmptyDex",
                                                "()[J");

    JniHook::InitJniHook(env, api_level);
}

void setContainerIdentity(JNIEnv *env, jclass clazz, jstring host_pkg,
                          jstring guest_pkg, jstring guest_proc, jstring cache_dir) {
    const char *hostC = host_pkg ? env->GetStringUTFChars(host_pkg, JNI_FALSE) : nullptr;
    const char *guestC = guest_pkg ? env->GetStringUTFChars(guest_pkg, JNI_FALSE) : nullptr;
    const char *procC = guest_proc ? env->GetStringUTFChars(guest_proc, JNI_FALSE) : nullptr;
    const char *cacheC = cache_dir ? env->GetStringUTFChars(cache_dir, JNI_FALSE) : nullptr;
    IO::setIdentity(hostC, guestC, procC, cacheC);
    if (hostC) env->ReleaseStringUTFChars(host_pkg, hostC);
    if (guestC) env->ReleaseStringUTFChars(guest_pkg, guestC);
    if (procC) env->ReleaseStringUTFChars(guest_proc, procC);
    if (cacheC) env->ReleaseStringUTFChars(cache_dir, cacheC);
}

void addIORule(JNIEnv *env, jclass clazz, jstring target_path,
               jstring relocate_path) {
    const char *targetC = target_path ? env->GetStringUTFChars(target_path, JNI_FALSE) : nullptr;
    const char *relocateC = relocate_path ? env->GetStringUTFChars(relocate_path, JNI_FALSE) : nullptr;
    if (targetC && relocateC) {
        IO::addRule(targetC, relocateC);
    }
    if (targetC) env->ReleaseStringUTFChars(target_path, targetC);
    if (relocateC) env->ReleaseStringUTFChars(relocate_path, relocateC);
}

void configurePacketShield(JNIEnv *env, jclass clazz, jboolean enabled,
                           jstring config_path, jstring stats_path) {
    const char *cfgC = config_path ? env->GetStringUTFChars(config_path, JNI_FALSE) : nullptr;
    const char *statsC = stats_path ? env->GetStringUTFChars(stats_path, JNI_FALSE) : nullptr;
    PacketShieldHook::configure(enabled == JNI_TRUE, cfgC, statsC);
    if (cfgC) env->ReleaseStringUTFChars(config_path, cfgC);
    if (statsC) env->ReleaseStringUTFChars(stats_path, statsC);
}

void enableIO(JNIEnv *env, jclass clazz) {
    ALOGD("set enableIO");
    IO::init(env);
    nativeHook(env);
    PacketShieldHook::init();
}

bool disableHiddenApi(JNIEnv *env, jclass clazz) {
    ALOGD("set disableHiddenApi");
    if(!disable_hidden_api(env)){
        ALOGD("set disableHiddenApi Fail!!!");
        return false;
    }
    return true;
}

bool disableResourceLoading(JNIEnv *env, jclass clazz) {
    ALOGD("set disableResourceLoading");
    if(!disable_resource_loading()){
        ALOGD("set disableResourceLoading Fail!!!");
        return false;
    }
    return true;
}

static JNINativeMethod gMethods[] = {
        {"disableHiddenApi",       "()Z",                                                                      (void *) disableHiddenApi},
        {"disableResourceLoading", "()Z",                                                                      (void *) disableResourceLoading},
        {"hideXposed",             "()V",                                                                      (void *) hideXposed},
        {"setContainerIdentity",   "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V", (void *) setContainerIdentity},
        {"configurePacketShield",  "(ZLjava/lang/String;Ljava/lang/String;)V",                                   (void *) configurePacketShield},
        {"addIORule",              "(Ljava/lang/String;Ljava/lang/String;)V",                                  (void *) addIORule},
        {"enableIO",               "()V",                                                                      (void *) enableIO},
        {"init",                   "(I)V",                                                                     (void *) init},
};

int registerNativeMethods(JNIEnv *env, const char *className,
                          JNINativeMethod *gMethods, int numMethods) {
    jclass clazz;
    clazz = env->FindClass(className);
    if (clazz == nullptr) {
        return JNI_FALSE;
    }
    if (env->RegisterNatives(clazz, gMethods, numMethods) < 0) {
        return JNI_FALSE;
    }
    return JNI_TRUE;
}

int registerNatives(JNIEnv *env) {
    if (!registerNativeMethods(env, VMCORE_CLASS, gMethods,
                               sizeof(gMethods) / sizeof(gMethods[0])))
        return JNI_FALSE;
    return JNI_TRUE;
}

void registerMethod(JNIEnv *jenv) {
    registerNatives(jenv);
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    JNIEnv *env;
    VMEnv.vm = vm;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_EVERSION;
    }
    registerMethod(env);
    return JNI_VERSION_1_6;
}