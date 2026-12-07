#include <android/log.h>

#define LOG_TAG "VirtualSpoof"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

// Disabled: unconditional DobbyHook on libc __system_property_get with unchecked strcpy
// and fake Pixel 6 / Adreno / Android 12 spoofing caused -fstack-protector abort inside
// UE4/GPU driver initialization on real ARM64 devices.
void install_property_get_hook() {
    LOGD("VirtualSpoof disabled (using real hardware & GPU properties)");
}
