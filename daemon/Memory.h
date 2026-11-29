#pragma once
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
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

inline uintptr_t GetModuleBase(pid_t pid, const char* moduleName) {
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/maps", pid);
    FILE* f = fopen(path, "r");
    if (!f) return 0;

    char line[512];
    uintptr_t base = 0;
    while (fgets(line, sizeof(line), f)) {
        if (strstr(line, moduleName)) {
            unsigned long long start = 0;
            if (sscanf(line, "%llx-", &start) == 1) {
                base = static_cast<uintptr_t>(start);
                break;
            }
        }
    }
    fclose(f);
    return base;
}

inline bool IsValidPtr(uintptr_t addr) {
    return addr > 0x10000000ULL && addr < 0x0000FFFFFFFFFFFFULL;
}

template <typename T>
inline bool Read(pid_t pid, uintptr_t addr, T& out) {
    if (!IsValidPtr(addr)) return false;
    struct iovec local  = { &out, sizeof(T) };
    struct iovec remote = { reinterpret_cast<void*>(addr), sizeof(T) };
    ssize_t n = process_vm_readv(pid, &local, 1, &remote, 1, 0);
    return n == static_cast<ssize_t>(sizeof(T));
}

} // namespace Memory
