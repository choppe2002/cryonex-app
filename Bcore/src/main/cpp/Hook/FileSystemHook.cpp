// CryonexApp/Bcore/src/main/cpp/Hook/FileSystemHook.cpp
#include "FileSystemHook.h"
#include "../IO.h"
#include "../Log.h"
#include "../xdl.h"
#include "../Dobby/dobby.h"

#include <algorithm>
#include <cerrno>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <fcntl.h>
#include <string>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <unordered_set>
#include <vector>

#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif

namespace {

thread_local bool gInFsHook = false;

int (*orig_open)(const char *pathname, int flags, ...) = nullptr;
int (*orig_open64)(const char *pathname, int flags, ...) = nullptr;
int (*orig_openat)(int dirfd, const char *pathname, int flags, ...) = nullptr;
int (*orig_openat64)(int dirfd, const char *pathname, int flags, ...) = nullptr;
int (*orig_access)(const char *pathname, int mode) = nullptr;
int (*orig_faccessat)(int dirfd, const char *pathname, int mode, int flags) = nullptr;
int (*orig_stat)(const char *pathname, struct stat *buf) = nullptr;
int (*orig_lstat)(const char *pathname, struct stat *buf) = nullptr;
int (*orig_fstatat)(int dirfd, const char *pathname, struct stat *buf, int flags) = nullptr;
ssize_t (*orig_readlink)(const char *pathname, char *buf, size_t bufsiz) = nullptr;
ssize_t (*orig_readlinkat)(int dirfd, const char *pathname, char *buf, size_t bufsiz) = nullptr;
DIR *(*orig_opendir)(const char *name) = nullptr;

struct FsGuard {
    bool prev;
    FsGuard() : prev(gInFsHook) { gInFsHook = true; }
    ~FsGuard() { gInFsHook = prev; }
};

bool isProcTargetPath(const char *path, const char *suffix) {
    if (!path || !suffix) return false;
    std::string p(path);
    if (p == std::string("/proc/self/") + suffix) return true;
    char pidBuf[64];
    std::snprintf(pidBuf, sizeof(pidBuf), "/proc/%d/%s", static_cast<int>(getpid()), suffix);
    if (p == pidBuf) return true;
    if (std::strcmp(suffix, "mounts") == 0 && p == "/proc/mounts") return true;
    return false;
}

int createAnonReadFd(const std::string &content) {
    int fd = -1;
#ifdef __NR_memfd_create
    fd = static_cast<int>(syscall(__NR_memfd_create, "jit-cache", MFD_CLOEXEC));
#endif
    if (fd < 0 && !IO::getCacheDir().empty()) {
        std::string tmpl = IO::getCacheDir() + "/.cx_proc_XXXXXX";
        std::vector<char> buf(tmpl.begin(), tmpl.end());
        buf.push_back('\0');
        fd = mkstemp(buf.data());
        if (fd >= 0) {
            unlink(buf.data());
        }
    }
    if (fd < 0) return -1;

    size_t off = 0;
    while (off < content.size()) {
        ssize_t w = write(fd, content.data() + off, content.size() - off);
        if (w <= 0) {
            if (w < 0 && errno == EINTR) continue;
            break;
        }
        off += static_cast<size_t>(w);
    }
    lseek(fd, 0, SEEK_SET);
    return fd;
}

bool readFdAll(int fd, std::string &out, size_t maxBytes) {
    out.clear();
    char buf[8192];
    while (out.size() < maxBytes) {
        ssize_t n = read(fd, buf, sizeof(buf));
        if (n == 0) break;
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        out.append(buf, static_cast<size_t>(n));
    }
    return true;
}

bool shouldHideProcLine(const std::string &line) {
    if (line.find("libblackbox") != std::string::npos ||
        line.find("libdobby") != std::string::npos ||
        line.find("frida") != std::string::npos ||
        line.find("xposed") != std::string::npos ||
        line.find("lsposed") != std::string::npos ||
        line.find("zygisk") != std::string::npos ||
        line.find("magisk") != std::string::npos) {
        return true;
    }
    const std::string &hostPkg = IO::getHostPkg();
    if (!hostPkg.empty() && line.find(hostPkg) != std::string::npos) {
        // Keep guest-owned data paths once reverse-mapped, hide host container APK/libs
        if (line.find("/blackbox/") == std::string::npos) {
            return true;
        }
    }
    return false;
}

std::string sanitizeProcMapsOrMounts(const std::string &raw) {
    std::string out;
    out.reserve(raw.size());
    size_t start = 0;
    while (start < raw.size()) {
        size_t nl = raw.find('\n', start);
        size_t end = (nl == std::string::npos) ? raw.size() : (nl + 1);
        std::string line = raw.substr(start, end - start);
        start = end;

        if (shouldHideProcLine(line)) {
            continue;
        }
        size_t bbPos = line.find("/blackbox/");
        if (bbPos != std::string::npos) {
            // Find the start of the path token containing /blackbox/
            size_t pathStart = bbPos;
            while (pathStart > 0 && line[pathStart - 1] != ' ' && line[pathStart - 1] != '\t') {
                --pathStart;
            }
            size_t pathEnd = bbPos;
            while (pathEnd < line.size() && line[pathEnd] != ' ' && line[pathEnd] != '\t' &&
                   line[pathEnd] != '\n' && line[pathEnd] != '\r') {
                ++pathEnd;
            }
            std::string rawPath = line.substr(pathStart, pathEnd - pathStart);
            std::string revPath = IO::reverseRedirectPath(rawPath.c_str());
            line.replace(pathStart, pathEnd - pathStart, revPath);
        }
        out.append(line);
    }
    return out;
}

std::string sanitizeProcStatus(const std::string &raw) {
    std::string out;
    out.reserve(raw.size());
    size_t start = 0;
    while (start < raw.size()) {
        size_t nl = raw.find('\n', start);
        size_t end = (nl == std::string::npos) ? raw.size() : (nl + 1);
        std::string line = raw.substr(start, end - start);
        start = end;

        if (line.compare(0, 10, "TracerPid:") == 0) {
            out.append("TracerPid:\t0\n");
        } else if (line.compare(0, 5, "Name:") == 0 && !IO::getGuestPkg().empty()) {
            std::string g = IO::getGuestPkg();
            if (g.size() > 15) g = g.substr(g.size() - 15);
            out.append("Name:\t").append(g).append("\n");
        } else {
            out.append(line);
        }
    }
    return out;
}

int maybeInterceptProcOpen(int rawFd, const char *path, int flags) {
    if (rawFd < 0 || !path || !IO::isIdentityReady()) return rawFd;
    if ((flags & O_ACCMODE) != O_RDONLY) return rawFd;

    bool isMaps = isProcTargetPath(path, "maps") || isProcTargetPath(path, "smaps") ||
                  isProcTargetPath(path, "mounts") || isProcTargetPath(path, "mountinfo");
    bool isStatus = isProcTargetPath(path, "status");
    if (!isMaps && !isStatus) return rawFd;

    std::string raw;
    bool ok = readFdAll(rawFd, raw, 8u * 1024u * 1024u);
    if (!ok) {
        lseek(rawFd, 0, SEEK_SET);
        return rawFd;
    }
    std::string sanitized = isMaps ? sanitizeProcMapsOrMounts(raw) : sanitizeProcStatus(raw);
    int anonFd = createAnonReadFd(sanitized);
    if (anonFd >= 0) {
        close(rawFd);
        return anonFd;
    }
    lseek(rawFd, 0, SEEK_SET);
    return rawFd;
}

std::string transformPathIfNeeded(const char *path, bool &blocked) {
    blocked = false;
    if (!path || path[0] == '\0' || !IO::isIdentityReady()) {
        return path ? std::string(path) : std::string();
    }
    if (IO::isBlockedProbePath(path)) {
        blocked = true;
        return std::string();
    }
    return IO::redirectPathStr(path);
}

int new_open(const char *pathname, int flags, ...) {
    mode_t mode = 0;
    if (flags & O_CREAT) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    if (!orig_open) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady()) {
        return (flags & O_CREAT) ? orig_open(pathname, flags, mode) : orig_open(pathname, flags);
    }

    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    int fd = (flags & O_CREAT) ? orig_open(target.c_str(), flags, mode)
                               : orig_open(target.c_str(), flags);
    return maybeInterceptProcOpen(fd, pathname, flags);
}

int new_open64(const char *pathname, int flags, ...) {
    mode_t mode = 0;
    if (flags & O_CREAT) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    if (!orig_open64) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady()) {
        return (flags & O_CREAT) ? orig_open64(pathname, flags, mode) : orig_open64(pathname, flags);
    }

    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    int fd = (flags & O_CREAT) ? orig_open64(target.c_str(), flags, mode)
                               : orig_open64(target.c_str(), flags);
    return maybeInterceptProcOpen(fd, pathname, flags);
}

int new_openat(int dirfd, const char *pathname, int flags, ...) {
    mode_t mode = 0;
    if (flags & O_CREAT) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    if (!orig_openat) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady() ||
        (dirfd != AT_FDCWD && pathname[0] != '/')) {
        return (flags & O_CREAT) ? orig_openat(dirfd, pathname, flags, mode)
                                 : orig_openat(dirfd, pathname, flags);
    }

    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    int fd = (flags & O_CREAT) ? orig_openat(dirfd, target.c_str(), flags, mode)
                               : orig_openat(dirfd, target.c_str(), flags);
    return maybeInterceptProcOpen(fd, pathname, flags);
}

int new_openat64(int dirfd, const char *pathname, int flags, ...) {
    mode_t mode = 0;
    if (flags & O_CREAT) {
        va_list args;
        va_start(args, flags);
        mode = static_cast<mode_t>(va_arg(args, int));
        va_end(args);
    }
    if (!orig_openat64) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady() ||
        (dirfd != AT_FDCWD && pathname[0] != '/')) {
        return (flags & O_CREAT) ? orig_openat64(dirfd, pathname, flags, mode)
                                 : orig_openat64(dirfd, pathname, flags);
    }

    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    int fd = (flags & O_CREAT) ? orig_openat64(dirfd, target.c_str(), flags, mode)
                               : orig_openat64(dirfd, target.c_str(), flags);
    return maybeInterceptProcOpen(fd, pathname, flags);
}

int new_access(const char *pathname, int mode) {
    if (!orig_access) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady()) {
        return orig_access(pathname, mode);
    }
    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    return orig_access(target.c_str(), mode);
}

int new_faccessat(int dirfd, const char *pathname, int mode, int flags) {
    if (!orig_faccessat) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady() ||
        (dirfd != AT_FDCWD && pathname[0] != '/')) {
        return orig_faccessat(dirfd, pathname, mode, flags);
    }
    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    return orig_faccessat(dirfd, target.c_str(), mode, flags);
}

int new_stat(const char *pathname, struct stat *buf) {
    if (!orig_stat) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady()) {
        return orig_stat(pathname, buf);
    }
    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    return orig_stat(target.c_str(), buf);
}

int new_lstat(const char *pathname, struct stat *buf) {
    if (!orig_lstat) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady()) {
        return orig_lstat(pathname, buf);
    }
    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    return orig_lstat(target.c_str(), buf);
}

int new_fstatat(int dirfd, const char *pathname, struct stat *buf, int flags) {
    if (!orig_fstatat) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady() ||
        (dirfd != AT_FDCWD && pathname[0] != '/')) {
        return orig_fstatat(dirfd, pathname, buf, flags);
    }
    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    return orig_fstatat(dirfd, target.c_str(), buf, flags);
}

ssize_t sanitizeReadlinkOut(ssize_t ret, char *buf, size_t bufsiz) {
    if (ret <= 0 || !buf || bufsiz == 0) return ret;
    std::string raw(buf, static_cast<size_t>(ret));
    if (raw.find("/blackbox/") == std::string::npos) return ret;
    std::string rev = IO::reverseRedirectPath(raw.c_str());
    size_t copyLen = std::min(rev.size(), bufsiz);
    std::memcpy(buf, rev.data(), copyLen);
    return static_cast<ssize_t>(copyLen);
}

ssize_t new_readlink(const char *pathname, char *buf, size_t bufsiz) {
    if (!orig_readlink) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady()) {
        return orig_readlink(pathname, buf, bufsiz);
    }
    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    ssize_t r = orig_readlink(target.c_str(), buf, bufsiz);
    return sanitizeReadlinkOut(r, buf, bufsiz);
}

ssize_t new_readlinkat(int dirfd, const char *pathname, char *buf, size_t bufsiz) {
    if (!orig_readlinkat) return -1;
    if (gInFsHook || !pathname || !IO::isIdentityReady() ||
        (dirfd != AT_FDCWD && pathname[0] != '/')) {
        return orig_readlinkat(dirfd, pathname, buf, bufsiz);
    }
    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(pathname, blocked);
    if (blocked) {
        errno = ENOENT;
        return -1;
    }
    ssize_t r = orig_readlinkat(dirfd, target.c_str(), buf, bufsiz);
    return sanitizeReadlinkOut(r, buf, bufsiz);
}

DIR *new_opendir(const char *name) {
    if (!orig_opendir) return nullptr;
    if (gInFsHook || !name || !IO::isIdentityReady()) {
        return orig_opendir(name);
    }
    FsGuard guard;
    bool blocked = false;
    std::string target = transformPathIfNeeded(name, blocked);
    if (blocked) {
        errno = ENOENT;
        return nullptr;
    }
    return orig_opendir(target.c_str());
}

void hookLibcSym(void *libc, std::unordered_set<void *> &hookedSet,
                 const char *sym, void *replacement, void **origOut) {
    void *addr = xdl_sym(libc, sym, nullptr);
    if (!addr) addr = xdl_dsym(libc, sym, nullptr);
    if (!addr || hookedSet.find(addr) != hookedSet.end()) return;
    if (DobbyHook(addr, replacement, origOut) == RT_SUCCESS) {
        hookedSet.insert(addr);
    }
}

} // namespace

void FileSystemHook::init() {
    static bool sInitialized = false;
    if (sInitialized) return;
    sInitialized = true;

    void *handle = xdl_open("libc.so", XDL_DEFAULT);
    if (!handle) {
        ALOGE("FileSystemHook: Failed to open libc.so");
        return;
    }

    std::unordered_set<void *> hookedSet;
    hookLibcSym(handle, hookedSet, "openat",     reinterpret_cast<void *>(new_openat),     reinterpret_cast<void **>(&orig_openat));
    hookLibcSym(handle, hookedSet, "openat64",   reinterpret_cast<void *>(new_openat64),   reinterpret_cast<void **>(&orig_openat64));
    hookLibcSym(handle, hookedSet, "open",       reinterpret_cast<void *>(new_open),       reinterpret_cast<void **>(&orig_open));
    hookLibcSym(handle, hookedSet, "open64",     reinterpret_cast<void *>(new_open64),     reinterpret_cast<void **>(&orig_open64));
    hookLibcSym(handle, hookedSet, "faccessat",  reinterpret_cast<void *>(new_faccessat),  reinterpret_cast<void **>(&orig_faccessat));
    hookLibcSym(handle, hookedSet, "access",     reinterpret_cast<void *>(new_access),     reinterpret_cast<void **>(&orig_access));
    hookLibcSym(handle, hookedSet, "fstatat",    reinterpret_cast<void *>(new_fstatat),    reinterpret_cast<void **>(&orig_fstatat));
    hookLibcSym(handle, hookedSet, "stat",       reinterpret_cast<void *>(new_stat),       reinterpret_cast<void **>(&orig_stat));
    hookLibcSym(handle, hookedSet, "lstat",      reinterpret_cast<void *>(new_lstat),      reinterpret_cast<void **>(&orig_lstat));
    hookLibcSym(handle, hookedSet, "readlinkat", reinterpret_cast<void *>(new_readlinkat), reinterpret_cast<void **>(&orig_readlinkat));
    hookLibcSym(handle, hookedSet, "readlink",   reinterpret_cast<void *>(new_readlink),   reinterpret_cast<void **>(&orig_readlink));
    hookLibcSym(handle, hookedSet, "opendir",    reinterpret_cast<void *>(new_opendir),    reinterpret_cast<void **>(&orig_opendir));

    xdl_close(handle);
    ALOGD("FileSystemHook: installed %zu native libc isolation hooks", hookedSet.size());
}
