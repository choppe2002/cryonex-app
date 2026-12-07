#include "IO.h"
#include "Log.h"

#include <algorithm>
#include <cstring>
#include <mutex>

namespace {
jmethodID gGetAbsolutePathMethodId = nullptr;
std::mutex gRuleMutex;
std::vector<IO::RelocateInfo> gRelocateRules;

std::string gHostPkg;
std::string gGuestPkg;
std::string gGuestProc;
std::string gCacheDir;
bool gIdentityReady = false;

bool startsWith(const std::string &str, const std::string &prefix) {
    return str.size() >= prefix.size() &&
           str.compare(0, prefix.size(), prefix) == 0;
}

bool containsStr(const char *haystack, const char *needle) {
    return haystack != nullptr && needle != nullptr && needle[0] != '\0' &&
           strstr(haystack, needle) != nullptr;
}

const char *const kBlockedPaths[] = {
        "/system/xbin/su",
        "/system/bin/su",
        "/sbin/su",
        "/su/bin/su",
        "/system/app/Superuser.apk",
        "/system/app/SuperSU.apk",
        "/system/etc/init.d/99SuperSUDaemon",
        "/system/xbin/daemonsu",
        "/system/xbin/sugote",
        "/system/bin/sugote-mksh",
        "/system/xbin/sugote-mksh",
        "/data/local/xbin/su",
        "/data/local/bin/su",
        "/data/local/tmp/su",
        "/system/bin/magisk",
        "/system/xbin/magisk",
        "/sbin/magisk",
        "/data/adb/magisk",
        "/data/adb/ksu",
        "/data/adb/ap",
        "/data/adb/modules",
        "/system/xposed.prop",
        "/system/framework/XposedBridge.jar",
        "/data/data/de.robv.android.xposed.installer",
        "/data/data/org.meowcat.edxposed.manager",
        "/data/data/org.lsposed.manager",
        "/data/data/top.niunaijun.blackboxa",
        "/data/data/com.lody.virtual",
        "/data/data/io.va.exposed",
        "/data/data/com.lbe.parallel",
        "/data/data/com.dual.dualspace",
        "/data/local/tmp/re.frida.server",
        "/data/local/tmp/frida-server",
        nullptr
};
} // namespace

void IO::setIdentity(const char *hostPkg, const char *guestPkg,
                     const char *guestProc, const char *cacheDir) {
    std::lock_guard<std::mutex> lock(gRuleMutex);
    gHostPkg = hostPkg ? hostPkg : "";
    gGuestPkg = guestPkg ? guestPkg : "";
    gGuestProc = (guestProc && guestProc[0] != '\0') ? guestProc : gGuestPkg;
    gCacheDir = cacheDir ? cacheDir : "";
    gIdentityReady = !gHostPkg.empty() && !gGuestPkg.empty() && (gHostPkg != gGuestPkg);
    ALOGD("IO::setIdentity host=%s guest=%s proc=%s ready=%d",
          gHostPkg.c_str(), gGuestPkg.c_str(), gGuestProc.c_str(), gIdentityReady ? 1 : 0);
}

const std::string &IO::getHostPkg() { return gHostPkg; }
const std::string &IO::getGuestPkg() { return gGuestPkg; }
const std::string &IO::getGuestProc() { return gGuestProc; }
const std::string &IO::getCacheDir() { return gCacheDir; }
bool IO::isIdentityReady() { return gIdentityReady; }

void IO::addRule(const char *targetPath, const char *relocatePath) {
    if (!targetPath || !relocatePath || targetPath[0] == '\0' || relocatePath[0] == '\0') {
        return;
    }
    std::lock_guard<std::mutex> lock(gRuleMutex);
    for (const auto &r : gRelocateRules) {
        if (r.targetPath == targetPath) {
            return;
        }
    }
    IO::RelocateInfo info;
    info.targetPath = targetPath;
    info.relocatePath = relocatePath;
    gRelocateRules.push_back(std::move(info));
    // Keep longest prefixes first so specific rules (/data/data/pkg/lib) beat shorter ones (/data/data/pkg)
    std::sort(gRelocateRules.begin(), gRelocateRules.end(),
              [](const IO::RelocateInfo &a, const IO::RelocateInfo &b) {
                  return a.targetPath.size() > b.targetPath.size();
              });
}

bool IO::isBlockedProbePath(const char *path) {
    if (!path || path[0] == '\0') return false;
    // Never block internal container-redirected paths or network/socket pseudo-files
    if (strstr(path, "/blackbox/") != nullptr) return false;
    if (strstr(path, "/proc/net/") != nullptr || strstr(path, "/dev/socket/") != nullptr) {
        return false;
    }
    for (int i = 0; kBlockedPaths[i] != nullptr; ++i) {
        if (strstr(path, kBlockedPaths[i]) != nullptr) {
            return true;
        }
    }
    if (gIdentityReady && !gHostPkg.empty()) {
        // Block direct probes against host container package directories (when not carrying /blackbox/)
        if (containsStr(path, gHostPkg.c_str())) {
            // Allow host APK/lib reads only if Android framework opens base.apk or native libs?
            // Guest app should not directly probe host /data/data/<hostPkg> or /data/user/0/<hostPkg>
            if (strstr(path, "/data/data/") != nullptr ||
                strstr(path, "/data/user/") != nullptr ||
                strstr(path, "/Android/data/") != nullptr) {
                return true;
            }
        }
    }
    return false;
}

std::string IO::redirectPathStr(const char *path) {
    if (!path || path[0] == '\0') return std::string();

    // Block problematic overlay / systemui resource-cache paths
    if (strstr(path, "resource-cache") ||
        strstr(path, "@idmap") ||
        strstr(path, ".frro") ||
        strstr(path, "data@resource-cache@") ||
        strstr(path, "systemui")) {
        return "/dev/null";
    }

    // Passthrough host OBB assets directly without duplicating multi-GB files
    if (strstr(path, "/Android/obb/") != nullptr) {
        return std::string(path);
    }

    // Already inside container root
    if (strstr(path, "/blackbox/") != nullptr) {
        return std::string(path);
    }

    std::string input(path);
    std::vector<IO::RelocateInfo> rulesCopy;
    {
        std::lock_guard<std::mutex> lock(gRuleMutex);
        rulesCopy = gRelocateRules;
    }

    for (const auto &info : rulesCopy) {
        if (startsWith(input, info.targetPath)) {
            // Ensure boundary match (exact match or followed by '/')
            if (input.size() == info.targetPath.size() || input[info.targetPath.size()] == '/') {
                std::string out = info.relocatePath;
                if (!out.empty() && out.back() == '/' &&
                    input.size() > info.targetPath.size() && input[info.targetPath.size()] == '/') {
                    out.pop_back();
                }
                out.append(input, info.targetPath.size(), std::string::npos);
                return out;
            }
        }
    }
    return input;
}

std::string IO::reverseRedirectPath(const char *path) {
    if (!path || path[0] == '\0') return std::string();
    std::string input(path);
    if (input.find("/blackbox/") == std::string::npos) {
        return input;
    }

    std::vector<IO::RelocateInfo> rulesCopy;
    {
        std::lock_guard<std::mutex> lock(gRuleMutex);
        rulesCopy = gRelocateRules;
    }

    // Prefer longest relocatePath first for unambiguous reverse mapping
    std::sort(rulesCopy.begin(), rulesCopy.end(),
              [](const IO::RelocateInfo &a, const IO::RelocateInfo &b) {
                  return a.relocatePath.size() > b.relocatePath.size();
              });

    for (const auto &info : rulesCopy) {
        // Skip /proc/self/cmdline reverse-mapping and /sdcard alias in favor of /storage/emulated/0
        if (info.targetPath == "/sdcard") continue;
        std::string rel = info.relocatePath;
        while (rel.size() > 1 && rel.back() == '/') rel.pop_back();
        if (startsWith(input, rel)) {
            if (input.size() == rel.size() || input[rel.size()] == '/') {
                std::string out = info.targetPath;
                while (out.size() > 1 && out.back() == '/') out.pop_back();
                out.append(input, rel.size(), std::string::npos);
                return out;
            }
        }
    }

    // Fallback generic stripping of ".../blackbox/" container prefix
    size_t pos = input.find("/blackbox/data/");
    if (pos != std::string::npos) {
        return input.substr(pos + strlen("/blackbox"));
    }
    pos = input.find("/blackbox/storage/");
    if (pos != std::string::npos) {
        return input.substr(pos + strlen("/blackbox"));
    }
    return input;
}

jstring IO::redirectPath(JNIEnv *env, jstring path) {
    return BoxCore::redirectPathString(env, path);
}

jobject IO::redirectPath(JNIEnv *env, jobject path) {
    return BoxCore::redirectPathFile(env, path);
}

void IO::init(JNIEnv *env) {
    jclass tmpFile = env->FindClass("java/io/File");
    if (tmpFile) {
        gGetAbsolutePathMethodId = env->GetMethodID(tmpFile, "getAbsolutePath", "()Ljava/lang/String;");
    }
}
