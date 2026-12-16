// CryonexApp/daemon/Memory.h — Cross-process read-only memory helper with permission diagnostics
#pragma once
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <sys/stat.h>
#include <sys/uio.h>
#include <unistd.h>

namespace Memory {

inline pid_t FindPidByPackage(const char* pkgName) {
    DIR* dir = opendir("/proc");
    if (!dir) return -1;

    struct dirent* entry;
    char path[64];
    char cmdline[256];
    pid_t result = -1;

    while ((entry = readdir(dir)) != nullptr) {
        if (entry->d_name[0] < '0' || entry->d_name[0] > '9') continue;
        pid_t pid = static_cast<pid_t>(atoi(entry->d_name));
        if (pid <= 0) continue;
        snprintf(path, sizeof(path), "/proc/%d/cmdline", pid);
        FILE* f = fopen(path, "r");
        if (!f) continue;
        memset(cmdline, 0, sizeof(cmdline));
        size_t n = fread(cmdline, 1, sizeof(cmdline) - 1, f);
        fclose(f);
        if (n > 0 && strcmp(cmdline, pkgName) == 0) {
            result = pid;
            break;
        }
    }
    closedir(dir);
    return result;
}

// Virtual container fallback: finds a same-UID process that has mapped libUE4.so
// (e.g. com.cryonex.app:p0 stub process hosting the cloned target client in Non-Root mode).
inline pid_t FindPidByModuleSameUid(const char* moduleName) {
    DIR* dir = opendir("/proc");
    if (!dir) return -1;

    uid_t myUid = getuid();
    pid_t myPid = getpid();
    struct dirent* entry;
    char procPath[64];
    char mapsPath[64];
    char line[512];
    pid_t result = -1;

    while ((entry = readdir(dir)) != nullptr) {
        if (entry->d_name[0] < '0' || entry->d_name[0] > '9') continue;
        pid_t pid = static_cast<pid_t>(atoi(entry->d_name));
        if (pid <= 0 || pid == myPid) continue;

        snprintf(procPath, sizeof(procPath), "/proc/%d", pid);
        struct stat st{};
        if (stat(procPath, &st) != 0) continue;
        if (myUid != 0 && st.st_uid != myUid) continue;

        snprintf(mapsPath, sizeof(mapsPath), "/proc/%d/maps", pid);
        FILE* f = fopen(mapsPath, "r");
        if (!f) continue;
        bool found = false;
        while (fgets(line, sizeof(line), f)) {
            if (strstr(line, moduleName)) {
                found = true;
                break;
            }
        }
        fclose(f);
        if (found) {
            result = pid;
            break;
        }
    }
    closedir(dir);
    return result;
}

inline uintptr_t GetModuleBase(pid_t pid, const char* moduleName, bool* outPermDenied = nullptr) {
    if (outPermDenied) *outPermDenied = false;
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/maps", pid);
    FILE* f = fopen(path, "r");
    if (!f) {
        if (outPermDenied && (errno == EACCES || errno == EPERM)) {
            *outPermDenied = true;
        }
        return 0;
    }

    char line[512];
    uintptr_t firstMatch = 0;
    uintptr_t zeroOffMatch = 0;
    while (fgets(line, sizeof(line), f)) {
        if (!strstr(line, moduleName)) continue;
        unsigned long long start = 0, end = 0, offset = 0;
        char perms[8]{};
        if (sscanf(line, "%llx-%llx %7s %llx", &start, &end, perms, &offset) == 4) {
            if (!firstMatch) firstMatch = static_cast<uintptr_t>(start);
            if (offset == 0) {
                zeroOffMatch = static_cast<uintptr_t>(start);
                break;
            }
        }
    }
    fclose(f);
    return zeroOffMatch ? zeroOffMatch : firstMatch;
}

inline bool GetModulePath(pid_t pid, const char* moduleName, char* outPath, size_t outSize) {
    if (!outPath || outSize == 0) return false;
    outPath[0] = '\0';
    if (pid <= 0 || !moduleName) return false;
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/maps", pid);
    FILE* f = fopen(path, "r");
    if (!f) return false;

    char line[768];
    while (fgets(line, sizeof(line), f)) {
        if (!strstr(line, moduleName)) continue;
        unsigned long long start = 0, end = 0, offset = 0;
        char perms[8]{}, dev[16]{};
        unsigned long long inode = 0;
        char mapPath[512]{};
        int fields = sscanf(line, "%llx-%llx %7s %llx %15s %llu %511[^\n]",
                            &start, &end, perms, &offset, dev, &inode, mapPath);
        if (fields >= 7) {
            const char* p = mapPath;
            while (*p == ' ' || *p == '\t') ++p;
            if (*p != '\0') {
                snprintf(outPath, outSize, "%s", p);
                fclose(f);
                return true;
            }
        }
    }
    fclose(f);
    return false;
}

inline bool IsValidPtr(uintptr_t addr) {
#if INTPTR_MAX == INT64_MAX
    return addr > 0x10000000ULL && addr < 0x0000FFFFFFFFFFFFULL;
#else
    return addr > 0x00010000U && addr < 0xFFFF0000U;
#endif
}

template <typename T>
inline bool Read(pid_t pid, uintptr_t addr, T& out) {
    if (!IsValidPtr(addr)) return false;
    struct iovec local  = { &out, sizeof(T) };
    struct iovec remote = { reinterpret_cast<void*>(addr), sizeof(T) };
    ssize_t n = process_vm_readv(pid, &local, 1, &remote, 1, 0);
    return n == static_cast<ssize_t>(sizeof(T));
}

// Probe whether kernel permits process_vm_readv on target PID (detects EPERM in unprivileged sandboxes)
inline bool ProbeReadPermission(pid_t pid, uintptr_t probeAddr, bool& outPermDenied) {
    outPermDenied = false;
    if (pid <= 0 || !IsValidPtr(probeAddr)) return false;
    uint32_t tmp = 0;
    struct iovec local  = { &tmp, sizeof(tmp) };
    struct iovec remote = { reinterpret_cast<void*>(probeAddr), sizeof(tmp) };
    errno = 0;
    ssize_t n = process_vm_readv(pid, &local, 1, &remote, 1, 0);
    if (n == static_cast<ssize_t>(sizeof(tmp))) return true;
    if (errno == EPERM || errno == EACCES) {
        outPermDenied = true;
    }
    return false;
}

} // namespace Memory
