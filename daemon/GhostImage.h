// AuroraApp/daemon/GhostImage.h — load and unload path that never leaves a filesystem origin.
//
// The daemon is copied into app-private storage, executed, then the copy is unlinked. That still
// leaves three readable traces: /proc/<pid>/exe pointing at a "(deleted)" app-private path, the
// same path inside /proc/<pid>/maps, and a comm of "kworker/u16:2" on a userspace process.
// libanogs' mvm_bk_proc / mvm_bk_task sweep both (see ACE/howbanning.txt layer 3 and 6).
//
// This header replaces the on-disk image with an anonymous memfd, drops the inherited handle on
// the second pass, and names the process after a thread that already exists inside the running
// client — so the process resolves to values a stock device can produce.
//
// Load path:   argv[0] (disk)  ->  read into memfd "code_cache"  ->  execveat(fd, "", AT_EMPTY_PATH)
// Unload path: close(memfd) on the second pass; the VMA keeps the inode alive for the exec image,
//              /proc/<pid>/exe resolves to /memfd:code_cache (deleted) for the life of the process,
//              and nothing is written back to disk at any point.
#pragma once

#include <cctype>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <dirent.h>
#include <fcntl.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <sys/stat.h>
#include <unistd.h>

extern char** environ;

namespace GhostImage {

// ART itself backs the JIT code cache with a memfd of exactly this name on Android 10+, so every
// runtime process on a stock phone has "/memfd:jit-cache (deleted)" in its maps. A memfd under a
// name the platform already uses reads as routine; a bespoke name reads as an addition.
inline constexpr const char* kImageName   = "jit-cache";
inline constexpr const char* kEnvMarker   = "IMG_RUN_TAG";
inline constexpr const char* kEnvFd       = "IMG_RUN_FD";
inline constexpr off_t       kMinElfBytes = 4096;

#ifndef AT_EMPTY_PATH
inline constexpr int AT_EMPTY_PATH_VALUE = 0x1000;
#else
inline constexpr int AT_EMPTY_PATH_VALUE = AT_EMPTY_PATH;
#endif

inline bool HasArg(int argc, char** argv, const char* flag) {
    for (int i = 1; i < argc; ++i) {
        if (argv[i] != nullptr && strcmp(argv[i], flag) == 0) return true;
    }
    return false;
}

inline bool AlreadyImage() { return getenv(kEnvMarker) != nullptr; }

// Second pass only: the exec image was handed its own memfd number, close it so the handle never
// shows up in /proc/self/fd. Closing does not disturb the exec mapping.
inline void DropInheritedFd() {
    const char* fdStr = getenv(kEnvFd);
    if (!fdStr) return;
    int fd = atoi(fdStr);
    if (fd > 2) close(fd);
    unsetenv(kEnvFd);
}

// Copy the currently running ELF into an anonymous memfd. Returns the fd or -1.
inline int Materialize() {
#ifdef __NR_memfd_create
    int src = open("/proc/self/exe", O_RDONLY | O_CLOEXEC);
    if (src < 0) return -1;

    // No MFD_CLOEXEC: the descriptor has to survive the execveat that installs the image.
    int fd = static_cast<int>(syscall(__NR_memfd_create, kImageName, 0));
    if (fd < 0) {
        close(src);
        return -1;
    }

    char buf[65536];
    off_t total = 0;
    bool ok = true;
    for (;;) {
        ssize_t n = read(src, buf, sizeof(buf));
        if (n == 0) break;
        if (n < 0) {
            if (errno == EINTR) continue;
            ok = false;
            break;
        }
        ssize_t off = 0;
        while (off < n) {
            ssize_t w = write(fd, buf + off, static_cast<size_t>(n - off));
            if (w <= 0) {
                if (w < 0 && errno == EINTR) continue;
                ok = false;
                break;
            }
            off += w;
        }
        if (!ok) break;
        total += n;
    }
    close(src);

    char magic[4] = {0};
    if (!ok || total < kMinElfBytes || pread(fd, magic, 4, 0) != 4 ||
        memcmp(magic, "\177ELF", 4) != 0) {
        close(fd);
        return -1;
    }
    if (fchmod(fd, 0755) != 0) {
        close(fd);
        return -1;
    }
    return fd;
#else
    return -1;
#endif
}

// Build an environment with our two markers added and any stale copy removed. Returns a
// null-terminated array owned by the caller-supplied storage.
inline char** BuildEnv(char** out, size_t outCap, const char* fdText) {
    constexpr const char* kMarkerKV = "IMG_RUN_TAG=1";
    constexpr const char* kMarkerPfx = "IMG_RUN_TAG=";
    constexpr const char* kFdPfx = "IMG_RUN_FD=";

    size_t w = 0;
    if (environ) {
        for (size_t i = 0; environ[i] != nullptr && w + 3 < outCap; ++i) {
            if (strncmp(environ[i], kMarkerPfx, strlen(kMarkerPfx)) == 0) continue;
            if (strncmp(environ[i], kFdPfx, strlen(kFdPfx)) == 0) continue;
            out[w++] = environ[i];
        }
    }
    out[w++] = const_cast<char*>(kMarkerKV);
    out[w++] = const_cast<char*>(fdText);
    out[w] = nullptr;
    return out;
}

// The launcher hands its own environment to the daemon — `su -c "/data/.../run_xxx ..."` leaves the
// payload path behind in variables like `_` or a PATH entry, and /proc/<pid>/environ is readable by
// the app uid that spawned it. Drop any variable whose value carries a flagged token.
inline bool EnvCarriesFlag(const char* kv) {
    static const char* const kFlags[] = {"/data/local/tmp", "run_", "hudrun_old", "hudsvc", "aurora",
                                         "--offsets", "--game", "SG_GHOST", "IMG_RUN_"};
    for (const char* f : kFlags) {
        if (strstr(kv, f) != nullptr) return true;
    }
    return false;
}

inline int ScrubEnvironment() {
    if (!environ) return 0;
    int removed = 0;
    for (size_t i = 0; environ[i] != nullptr;) {
        char* kv = environ[i];
        if (!EnvCarriesFlag(kv)) {
            ++i;
            continue;
        }
        char name[128];
        const char* eq = strchr(kv, '=');
        size_t n = eq ? static_cast<size_t>(eq - kv) : strlen(kv);
        if (n == 0 || n >= sizeof(name)) {
            ++i;
            continue;
        }
        memcpy(name, kv, n);
        name[n] = '\0';
        // unsetenv() only rewrites the pointer table; /proc/<pid>/environ reads the raw block the
        // kernel copied at exec, so the bytes themselves have to go too.
        memset(kv, 0, strlen(kv));
        unsetenv(name); // shifts environ down; do not advance i
        ++removed;
    }
    return removed;
}

// Returns true when the process is now running from the memfd image (or already was).
// Returns false when the kernel refused (ENOSYS/EPERM) — the caller keeps running from disk and
// the audit reports what is visible.
inline bool Prepare(int argc, char** argv) {
    (void)argc;
    if (AlreadyImage()) {
        DropInheritedFd();
        unsetenv(kEnvMarker); // no reason for the marker to survive into threads, children or audit output
        ScrubEnvironment();
        return true;
    }

    int fd = Materialize();
    if (fd < 0) return false;

#ifdef __NR_execveat
    char fdText[32];
    snprintf(fdText, sizeof(fdText), "%s=%d", kEnvFd, fd);

    char* env[512];
    BuildEnv(env, sizeof(env) / sizeof(env[0]), fdText);

    // AT_EMPTY_PATH: execute the open descriptor, no pathname involved at any point. memfd inodes
    // keep nlink 1 with an unhashed dentry, which is why this form is permitted where O_TMPFILE is not.
    syscall(__NR_execveat, fd, "", argv, env, AT_EMPTY_PATH_VALUE);

    // Pre-5.11 kernels reject AT_EMPTY_PATH for files with a detached dentry; /proc/self/fd resolves
    // to the same memfd inode, so /proc/<pid>/exe still never names a filesystem path.
    char procPath[48];
    snprintf(procPath, sizeof(procPath), "/proc/self/fd/%d", fd);
    execve(procPath, argv, env);

    // Only reached on failure.
    int savedErrno = errno;
    close(fd);
    ScrubEnvironment(); // ghost failed, but the payload path still must not sit in environ
    errno = savedErrno;
    return false;
#else
    close(fd);
    return false;
#endif
}

// ---------------------------------------------------------------------------------------------
// Identity
// ---------------------------------------------------------------------------------------------
// Names harvested from the *running client's own thread list*, so the daemon's comm is a string
// that already exists in the game process. Falls back to real Android thread names when the client
// is not up yet (a cold start, or a lobby restart).
inline const char* const kFallbackComms[] = {
    "RenderThread", "TaskGraphThread", "RHIThread", "UE4Worker", "AudioThread", "Jit thread pool",
};

inline bool CommUsable(const char* c) {
    if (!c || c[0] == '\0') return false;
    size_t len = strlen(c);
    if (len < 4 || len > 15) return false;
    for (size_t i = 0; i < len; ++i) {
        unsigned char ch = static_cast<unsigned char>(c[i]);
        if (!(isalnum(ch) || ch == '_' || ch == '-' || ch == '.' || ch == ':' || ch == ' ')) return false;
    }
    // Never adopt a name that is itself a known tool/kernel-thread form.
    static const char* const kBad[] = {"kworker", "frida", "magisk", "ksud", "gameguardian",
                                       "gdbserver", "hudrun_old", "su", "sh", "adb"};
    for (const char* b : kBad) {
        size_t n = strlen(b);
        if (strncmp(c, b, n) == 0) return false;
    }
    return true;
}

inline uint32_t Mix(uint32_t x) {
    x ^= x >> 16;
    x *= 0x7feb352du;
    x ^= x >> 15;
    x *= 0x846ca68bu;
    x ^= x >> 16;
    return x;
}

// Harvest thread comms from every live process whose cmdline equals the target package.
// Returns the number of names written.
inline int HarvestClientThreads(const char* pkg, char out[][16], int cap) {
    if (!pkg || cap <= 0) return 0;
    DIR* proc = opendir("/proc");
    if (!proc) return 0;

    int found = 0;
    struct dirent* pe;
    while ((pe = readdir(proc)) != nullptr && found < cap) {
        if (pe->d_name[0] < '0' || pe->d_name[0] > '9') continue;

        char p[96], cmdline[256] = {0};
        snprintf(p, sizeof(p), "/proc/%s/cmdline", pe->d_name);
        int fd = open(p, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;
        ssize_t n = read(fd, cmdline, sizeof(cmdline) - 1);
        close(fd);
        if (n <= 0) continue;
        cmdline[n] = '\0';
        if (strcmp(cmdline, pkg) != 0) continue;

        char taskDir[96];
        snprintf(taskDir, sizeof(taskDir), "/proc/%s/task", pe->d_name);
        DIR* td = opendir(taskDir);
        if (!td) continue;
        struct dirent* te;
        while ((te = readdir(td)) != nullptr && found < cap) {
            if (te->d_name[0] < '0' || te->d_name[0] > '9') continue;
            char cp[128], c[32] = {0};
            snprintf(cp, sizeof(cp), "%s/%s/comm", taskDir, te->d_name);
            int cf = open(cp, O_RDONLY | O_CLOEXEC);
            if (cf < 0) continue;
            ssize_t cn = read(cf, c, sizeof(c) - 1);
            close(cf);
            if (cn <= 0) continue;
            c[cn] = '\0';
            c[strcspn(c, "\n")] = '\0';
            if (!CommUsable(c)) continue;
            if (strcmp(c, pkg) == 0) continue; // main thread carries the package name; a second process with it is the tell
            snprintf(out[found], 16, "%s", c);
            ++found;
        }
        closedir(td);
        break; // first matching process is the client
    }
    closedir(proc);
    return found;
}

// Set comm to a name the enumeration set cannot distinguish from the client's own threads.
// Every later thread inherits this value, so one call covers the whole process.
inline const char* MaskIdentity(const char* targetPkg) {
    static char chosen[16] = {0};
    if (chosen[0] != '\0') return chosen;

    char harvested[32][16] = {};
    int n = HarvestClientThreads(targetPkg, harvested, 32);
    uint32_t seed = Mix(static_cast<uint32_t>(getpid()) ^ static_cast<uint32_t>(time(nullptr)));

    const char* pick = nullptr;
    if (n > 0) {
        pick = harvested[seed % static_cast<uint32_t>(n)];
    } else {
        pick = kFallbackComms[seed % (sizeof(kFallbackComms) / sizeof(kFallbackComms[0]))];
    }

    snprintf(chosen, sizeof(chosen), "%s", pick);
    // PR_SET_NAME truncates at 15 bytes; the harvest already keeps names inside that.
    if (prctl(PR_SET_NAME, chosen, 0, 0, 0) != 0) {
        chosen[0] = '\0';
        return nullptr;
    }
    return chosen;
}

} // namespace GhostImage
