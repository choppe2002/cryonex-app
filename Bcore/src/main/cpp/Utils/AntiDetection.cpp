// CryonexApp/Bcore/src/main/cpp/Utils/AntiDetection.cpp
#include <android/log.h>

#define LOG_TAG "AntiDetection"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

// Native libc path-redirection, root/container probe blocking, and /proc/self/{maps,mounts,status}
// isolation are installed safely inside FileSystemHook::init() after IO::setIdentity() configures
// guest vs host package boundaries.
void install_antidetection_hooks() {
    LOGD("AntiDetection initialized (delegated to FileSystemHook::init)");
}
