#ifndef VIRTUALM_IO_H
#define VIRTUALM_IO_H

#include <jni.h>

#include <string>
#include <vector>
#include "BoxCore.h"

class IO {
public:
    static void init(JNIEnv *env);

    struct RelocateInfo {
        std::string targetPath;
        std::string relocatePath;
    };

    static void setIdentity(const char *hostPkg, const char *guestPkg,
                            const char *guestProc, const char *cacheDir);

    static const std::string &getHostPkg();
    static const std::string &getGuestPkg();
    static const std::string &getGuestProc();
    static const std::string &getCacheDir();
    static bool isIdentityReady();

    static void addRule(const char *targetPath, const char *relocatePath);

    static jstring redirectPath(JNIEnv *env, jstring path);

    static jobject redirectPath(JNIEnv *env, jobject path);

    // Redirects guest path -> virtual container path. Returns original string if unchanged.
    static std::string redirectPathStr(const char *path);

    // Reverse-maps container path -> canonical guest path (for /proc/maps, readlink, dl_iterate_phdr).
    static std::string reverseRedirectPath(const char *path);

    // Checks if a caller-supplied path directly probes host container or restricted artifacts.
    static bool isBlockedProbePath(const char *path);
};

#endif
