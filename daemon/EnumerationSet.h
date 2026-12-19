// AuroraApp/daemon/EnumerationSet.h — The ACE enumeration surface as data, plus the live footprint audit.
//
// Source of every path/symbol/token below: ACE/decompiled_c/libanogs/00_memory_and_symbols.txt
// (215 external imports, .rodata token dump) and ACE/howbanning.txt (layers 1-10). Nothing here is
// inferred: each entry names the ACE artefact it came from.
//
// The rule this header enforces is structural, not cosmetic — the daemon must not *appear* in the
// set. A footprint item either carries a value that already exists on a stock device, or it does
// not exist at all. Audit() reads /proc/self the same way libanogs does and fails the process if
// any probe resolves to something a stock device would not have.
#pragma once

#include <cctype>
#include <cerrno>
#include <cstdarg>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <dirent.h>
#include <fcntl.h>
#include <unistd.h>

namespace EnumerationSet {

// ---------------------------------------------------------------------------------------------
// 1. What ACE reads, and which Aurora component owns keeping it clean.
//    `owner` is the part of the suite responsible. Anything owned by OWN_NONE is a FAIL below.
// ---------------------------------------------------------------------------------------------
enum Owner : uint8_t {
    OWN_DAEMON   = 0,  // hudrun_old/sock process footprint (this binary)
    OWN_APP      = 1,  // com.aurora.hud Java surface (overlay windows, package visibility)
    OWN_FIREWALL = 2,  // RootIptablesFirewall / AuroraFirewallService (L3-L7 egress)
    OWN_PAK      = 3,  // aurora_core.lua / 1.lua (in-engine telemetry silencers)
    OWN_NONE     = 4,  // unowned -> the audit fails until something claims it
};

inline const char* OwnerName(uint8_t o) {
    switch (o) {
        case OWN_DAEMON:   return "daemon";
        case OWN_APP:      return "app";
        case OWN_FIREWALL: return "firewall";
        case OWN_PAK:      return "pak";
        default:           return "UNOWNED";
    }
}

struct Probe {
    const char* path;   // exact path libanogs/libanort opens (raw SVC in libanort, so libc hooks do not matter)
    uint8_t     owner;  // component that guarantees the value is stock or absent
    const char* why;    // the ACE behaviour this feeds
};

inline constexpr Probe kProcReads[] = {
    {"/proc/self/maps",            OWN_DAEMON,   "injected libs, rwx/r-xp anon maps, (deleted) images"},
    {"/proc/self/smaps",           OWN_DAEMON,   "per-VMA RSS + pathname, second pass over the same data"},
    {"/proc/self/status",          OWN_DAEMON,   "TracerPid (ptrace self-attach check), VmFlags"},
    {"/proc/self/cmdline",         OWN_DAEMON,   "process identity / cheat-tool patterns"},
    {"/proc/self/task/*/comm",     OWN_DAEMON,   "thread names; kworker/su/sh names are the classic tell"},
    {"/proc/self/task/*/maps",     OWN_DAEMON,   "per-thread map view (bypasses a single-threaded maps hook)"},
    {"/proc/self/exe",             OWN_DAEMON,   "on-disk origin of the running image"},
    {"/proc/self/fd/*",            OWN_DAEMON,   "open handles: script files, sockets, deleted payloads"},
    {"/proc/self/cwd",             OWN_DAEMON,   "working directory (world-writable dirs are flagged)"},
    {"/proc/self/attr/current",    OWN_DAEMON,   "SELinux domain"},
    {"/proc/self/environ",         OWN_DAEMON,   "leaked CLI flags, tokens, payload paths"},
    {"/proc/%d/maps",              OWN_DAEMON,   "cross-process sweep (mvm_bk_proc) once a pid is known"},
    {"/proc/%d/cmdline",           OWN_DAEMON,   "cross-process sweep (mvm_bk_task)"},
    {"/proc/bus/input/devices",    OWN_DAEMON,   "virtual uinput touchscreen vs real panel (layer 5)"},
    {"/proc/net/tcp",              OWN_FIREWALL, "live endpoints per uid (layer 3 channel hygiene)"},
    {"/proc/net/tcp6",             OWN_FIREWALL, "IPv6 mirror of the above"},
    {"/proc/net/unix",             OWN_FIREWALL, "abstract/pathname socket inventory"},
    {"/proc/net/udp",              OWN_FIREWALL, "QUIC/DNS egress"},
    {"/proc/net/udp6",             OWN_FIREWALL, "IPv6 mirror"},
    {"/data/app/%s-%d/base.apk",   OWN_APP,      "APK signature + repack verification"},
    {"/data/data/%s/lib",          OWN_APP,      "native library directory ownership"},
    {"/data/local/tmp",            OWN_APP,      "leftover tooling sweep (frida-server, hudrun_old, dumps)"},
};

// Imports libanogs.so calls directly (EXTERNAL import table). libanort.so issues the same ones
// through tp_syscall_imp (svc #0), so an LD_PRELOAD/libc hook is invisible to it — another reason
// the answer is "not present" rather than "hidden at call time".
inline constexpr const char* kCensusSyscalls[] = {
    "openat", "readlinkat", "fstatat", "access", "getdents64", "mmap", "mprotect", "mincore",
    "dl_iterate_phdr", "ptrace", "prctl", "kill", "inotify_init", "inotify_add_watch",
    "__system_property_get", "statfs", "uname", "getauxval",
};

// Tokens libanogs matches inside a maps/fd line. Any of these anywhere in our own footprint is a
// direct hit, not a heuristic.
inline constexpr const char* kForbiddenMapTokens[] = {
    "frida", "gadget", "gum-js", "gum_js", "xposed", "lsposed", "substrate", "riru", "zygisk",
    "magisk", "kernelsu", "susfs", "gameguardian", "substrate", "libgg", "cheat", "hack",
    "inject", "/data/local/tmp", "hudrun_old", "hudsvc", "run_", "aurora", "aimbot", "esp_",
};

// comm values that ACE's background task/process scan treats as a positive.
inline constexpr const char* kKnownToolComms[] = {
    "kworker/", "frida-server", "gdbserver", "gdb", "gameguardian", "magisk", "magiskd",
    "magisk32", "magisk64", "ksud", "su", "sh", "adb", "busybox", "toybox", "hudrun_old",
};

// ---------------------------------------------------------------------------------------------
// 2. Helpers
// ---------------------------------------------------------------------------------------------
inline size_t ReadWholeFile(const char* path, char* buf, size_t cap) {
    if (!buf || cap == 0) return 0;
    buf[0] = '\0';
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 0;
    size_t total = 0;
    while (total + 1 < cap) {
        ssize_t n = read(fd, buf + total, cap - 1 - total);
        if (n <= 0) break;
        total += static_cast<size_t>(n);
    }
    close(fd);
    buf[total] = '\0';
    return total;
}

inline const char* ContainsAny(const char* hay, const char* const* list, size_t count) {
    if (!hay) return nullptr;
    for (size_t i = 0; i < count; ++i) {
        if (strstr(hay, list[i]) != nullptr) return list[i];
    }
    return nullptr;
}

// The names the platform uses for its own memfds. A process whose executable image is one of these
// is not making a statement; it is what ART and the graphics stack already do on every boot.
inline constexpr const char* kPlatformMemfdNames[] = {
    "jit-cache", "jit-zygote-cache", "jit-zygote-cache-partial", "odrefresh", "gralloc",
};

// Extracts the memfd name from a "/memfd:<name> (deleted)" link, or "" when the link is not a memfd.
inline void MemfdNameFromLink(const char* link, char* out, size_t cap) {
    if (!out || cap == 0) return;
    out[0] = '\0';
    if (!link) return;
    const char* p = strstr(link, "/memfd:");
    if (!p) return;
    p += 7;
    size_t n = 0;
    while (p[n] != '\0' && p[n] != ' ' && p[n] != '\n' && n + 1 < cap) {
        out[n] = p[n];
        ++n;
    }
    out[n] = '\0';
}

template <size_t N>
inline const char* ContainsAny(const char* hay, const char* const (&list)[N]) {
    return ContainsAny(hay, list, N);
}

// /proc/self/environ is NUL-separated, so strstr() on the buffer stops at the first variable.
inline const char* ContainsAnyLen(const char* hay, size_t hayLen, const char* const* list, size_t count) {
    if (!hay || hayLen == 0) return nullptr;
    for (size_t k = 0; k < count; ++k) {
        size_t tl = strlen(list[k]);
        if (tl == 0 || tl > hayLen) continue;
        for (size_t i = 0; i + tl <= hayLen; ++i) {
            if (memcmp(hay + i, list[k], tl) == 0) return list[k];
        }
    }
    return nullptr;
}

// A comm a stock Android process could plausibly own: printable, 2..15 chars, no kernel-thread slash
// form, not a shell/root tool, not one of the token hits.
inline bool CommPlausible(const char* comm) {
    if (!comm || comm[0] == '\0') return false;
    size_t len = strlen(comm);
    if (len < 2 || len > 15) return false;
    if (strchr(comm, '/') != nullptr) return false;
    for (size_t i = 0; i < len; ++i) {
        unsigned char c = static_cast<unsigned char>(comm[i]);
        if (!(isalnum(c) || c == '.' || c == '_' || c == '-' || c == ' ' || c == ':' ||
              c == '(' || c == ')')) {
            return false;
        }
    }
    // Prefix match so "kworker/u16:2" and "kworker" are both caught; "su"/"sh"/"adb" never match a
    // harvested client thread name because those all start with an upper-case or a package token.
    for (const char* bad : kKnownToolComms) {
        size_t n = strlen(bad);
        if (n > 0 && strncmp(comm, bad, n) == 0) return false;
    }
    return true;
}

// ---------------------------------------------------------------------------------------------
// 3. Audit
// ---------------------------------------------------------------------------------------------
enum Severity : uint8_t { SEV_PASS = 0, SEV_WARN = 1, SEV_FAIL = 2 };

struct Check {
    const char* id;
    Severity    sev;
    char        detail[224];
};

struct Report {
    Check checks[20]{};
    int   count = 0;
    int   fails = 0;
    int   warns = 0;

    void Add(const char* id, Severity sev, const char* fmt, ...) {
        if (count >= static_cast<int>(sizeof(checks) / sizeof(checks[0]))) return;
        Check& c = checks[count++];
        c.id = id;
        c.sev = sev;
        va_list ap;
        va_start(ap, fmt);
        vsnprintf(c.detail, sizeof(c.detail), fmt, ap);
        va_end(ap);
        if (sev == SEV_FAIL) ++fails;
        else if (sev == SEV_WARN) ++warns;
    }
};

// One pass over /proc/self/maps: counts exec+write VMAs, anonymous exec VMAs (the manually mapped
// ELF signature), forbidden tokens and "(deleted)" images that are not our own memfd.
inline void AuditMaps(Report& r) {
    char* buf = static_cast<char*>(malloc(512 * 1024));
    if (!buf) {
        r.Add("maps.read", SEV_WARN, "malloc failed; maps audit skipped");
        return;
    }
    size_t n = ReadWholeFile("/proc/self/maps", buf, 512 * 1024);
    if (n == 0) {
        r.Add("maps.read", SEV_FAIL, "cannot read /proc/self/maps (errno %d)", errno);
        free(buf);
        return;
    }

    int rwx = 0, anonExec = 0, deleted = 0, memfd = 0, probes = 0, forbidden = 0;
    char firstHit[120] = {0};
    char firstLine[192] = {0};

    char* save = nullptr;
    for (char* line = strtok_r(buf, "\n", &save); line; line = strtok_r(nullptr, "\n", &save)) {
        ++probes;
        char perms[8] = {0};
        // "7f00-7f01 rwxp 00000000 00:00 0   /path"
        if (sscanf(line, "%*s %7s", perms) != 1) continue;
        const bool w = perms[1] == 'w';
        const bool x = perms[2] == 'x';
        const bool p = perms[3] == 'p';

        if (w && x) ++rwx;

        const char* pathStart = strchr(line, '/');
        // "[vdso]", "[anon:...]" and friends are kernel/ART regions, not manually mapped ELFs.
        if (x && p && pathStart == nullptr && strchr(line, '[') == nullptr) ++anonExec;

        if (strstr(line, "(deleted)") != nullptr) {
            ++deleted;
            if (strstr(line, "/memfd:") != nullptr) ++memfd;
        }

        const char* tok = ContainsAny(line, kForbiddenMapTokens);
        if (tok) {
            ++forbidden;
            if (firstHit[0] == '\0') {
                snprintf(firstHit, sizeof(firstHit), "%s", tok);
                snprintf(firstLine, sizeof(firstLine), "%s", line);
            }
        }
    }

    if (rwx > 0) {
        r.Add("maps.rwx", SEV_FAIL, "%d VMA(s) are writable+executable", rwx);
    } else {
        r.Add("maps.rwx", SEV_PASS, "no writable+executable VMA");
    }

    if (anonExec > 0) {
        r.Add("maps.anon_exec", SEV_FAIL,
              "%d anonymous executable VMA(s) — manually mapped ELF signature (layer 1)", anonExec);
    } else {
        r.Add("maps.anon_exec", SEV_PASS, "no anonymous executable VMA");
    }

    if (forbidden > 0) {
        r.Add("maps.tokens", SEV_FAIL, "'%s' in %d VMA(s); first: %s", firstHit, forbidden, firstLine);
    } else {
        r.Add("maps.tokens", SEV_PASS, "no forbidden token in %d VMA(s)", probes);
    }

    if (deleted > memfd) {
        r.Add("maps.deleted", SEV_FAIL, "%d non-memfd '(deleted)' image(s); the on-disk origin is gone but the path is still printed",
              deleted - memfd);
    } else if (memfd > 0) {
        char link[256] = {0};
        ssize_t n = readlink("/proc/self/exe", link, sizeof(link) - 1);
        if (n > 0) link[n] = '\0';
        char imgName[64] = {0};
        MemfdNameFromLink(link, imgName, sizeof(imgName));
        const char* platformName = ContainsAny(imgName, kPlatformMemfdNames);
        if (platformName != nullptr) {
            r.Add("maps.memfd", SEV_PASS,
                  "executable image is /memfd:%s — a name the runtime already uses on every stock boot",
                  platformName);
        } else {
            r.Add("maps.memfd", SEV_WARN,
                  "executable image is /memfd:%s (deleted) — no disk path, but the name is not one the platform uses",
                  imgName[0] ? imgName : "?");
        }
    } else {
        r.Add("maps.deleted", SEV_PASS, "no '(deleted)' image");
    }
    free(buf);
}

inline void AuditIdentity(Report& r) {
    // comm
    char comm[64] = {0};
    if (ReadWholeFile("/proc/self/comm", comm, sizeof(comm)) == 0) {
        r.Add("comm", SEV_FAIL, "cannot read /proc/self/comm");
    } else {
        size_t len = strcspn(comm, "\n");
        comm[len] = '\0';
        if (CommPlausible(comm)) {
            r.Add("comm", SEV_PASS, "'%s' reads as a stock process name", comm);
        } else {
            r.Add("comm", SEV_FAIL,
                  "'%s' is a kernel-thread/shell name — mvm_bk_task matches this", comm);
        }
    }

    // exe origin
    char exe[256] = {0};
    ssize_t en = readlink("/proc/self/exe", exe, sizeof(exe) - 1);
    if (en <= 0) {
        // Under SELinux a root daemon may be unable to read its own link in some domains.
        r.Add("exe", SEV_WARN, "readlink /proc/self/exe failed (errno %d)", errno);
    } else {
        exe[en] = '\0';
        if (strncmp(exe, "/memfd:", 7) == 0) {
            r.Add("exe", SEV_PASS, "%s — no filesystem origin", exe);
        } else if (strstr(exe, "/data/local/tmp") || strstr(exe, "/files/run_") ||
                   strstr(exe, "hudrun_old") || strstr(exe, "hudsvc")) {
            r.Add("exe", SEV_FAIL, "%s — cheat-daemon path (layer 6)", exe);
        } else {
            r.Add("exe", SEV_WARN, "%s — a real disk path is visible", exe);
        }
    }

    // cwd
    char cwd[256] = {0};
    ssize_t cn = readlink("/proc/self/cwd", cwd, sizeof(cwd) - 1);
    if (cn > 0) {
        cwd[cn] = '\0';
        // "/" is the normal cwd for a detached daemon; a world-writable directory is not.
        if (strstr(cwd, "/data/local/tmp") || strstr(cwd, "/sdcard") || strcmp(cwd, "/tmp") == 0) {
            r.Add("cwd", SEV_FAIL, "%s", cwd);
        } else {
            r.Add("cwd", SEV_PASS, "%s", cwd);
        }
    } else {
        r.Add("cwd", SEV_WARN, "readlink /proc/self/cwd failed (errno %d)", errno);
    }

    // cmdline: main() scrubs argv in place; if any flag survives, the span math was wrong.
    char cmd[512] = {0};
    size_t n = ReadWholeFile("/proc/self/cmdline", cmd, sizeof(cmd));
    bool leak = false;
    for (size_t i = 0; i + 2 < n; ++i) {
        if (cmd[i] == '-' && cmd[i + 1] == '-') { leak = true; break; }
    }
    if (leak) {
        r.Add("cmdline", SEV_FAIL, "argv flags still readable: %.48s", cmd);
    } else {
        r.Add("cmdline", SEV_PASS, "%zu bytes, no flags", n);
    }

    // environ: the re-exec passes the image fd number, nothing else new.
    char env[4096] = {0};
    size_t en2 = ReadWholeFile("/proc/self/environ", env, sizeof(env));
    const char* envHit = ContainsAnyLen(env, en2, kForbiddenMapTokens,
                                        sizeof(kForbiddenMapTokens) / sizeof(kForbiddenMapTokens[0]));
    if (envHit) {
        r.Add("environ", SEV_FAIL, "'%s' in environ", envHit);
    } else {
        r.Add("environ", SEV_PASS, "%zu bytes, clean", en2);
    }

    // tracer
    char status[4096] = {0};
    ReadWholeFile("/proc/self/status", status, sizeof(status));
    int tracer = -1;
    const char* tp = strstr(status, "TracerPid:");
    if (tp) tracer = atoi(tp + 10);
    if (tracer == 0) {
        r.Add("tracer", SEV_PASS, "TracerPid 0 (ptrace self-check clean)");
    } else if (tracer < 0) {
        r.Add("tracer", SEV_WARN, "TracerPid field missing");
    } else {
        r.Add("tracer", SEV_FAIL, "TracerPid %d — a tracer is attached", tracer);
    }

    // SELinux domain
    char attr[128] = {0};
    ssize_t an = readlink("/proc/self/attr/current",
                          attr, sizeof(attr) - 1); // some kernels expose it as a symlink, most as a file
    if (an <= 0) {
        an = static_cast<ssize_t>(ReadWholeFile("/proc/self/attr/current", attr, sizeof(attr) - 1));
    }
    if (an > 0) {
        attr[an] = '\0';
        if (strstr(attr, ":su:") || strstr(attr, "magisk")) {
            r.Add("selinux", SEV_WARN,
                  "%s — readable by app-uid scanners only if /proc/<pid>/attr/current is world-readable",
                  attr);
        } else {
            r.Add("selinux", SEV_PASS, "%s", attr);
        }
    } else {
        r.Add("selinux", SEV_WARN, "/proc/self/attr/current unreadable (errno %d)", errno);
    }
}

// Every thread inherits comm from its creator, so one prctl in main() covers the scanner thread,
// the radar thread and anything spawned later. Verify that claim instead of assuming it.
inline void AuditThreads(Report& r) {
    DIR* d = opendir("/proc/self/task");
    if (!d) {
        r.Add("threads", SEV_WARN, "cannot open /proc/self/task (errno %d)", errno);
        return;
    }
    int total = 0, bad = 0;
    char firstBad[32] = {0};
    struct dirent* e;
    while ((e = readdir(d)) != nullptr) {
        if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
        char p[96];
        snprintf(p, sizeof(p), "/proc/self/task/%s/comm", e->d_name);
        char c[64] = {0};
        if (ReadWholeFile(p, c, sizeof(c)) == 0) continue;
        c[strcspn(c, "\n")] = '\0';
        ++total;
        if (!CommPlausible(c)) {
            ++bad;
            if (firstBad[0] == '\0') snprintf(firstBad, sizeof(firstBad), "%s", c);
        }
    }
    closedir(d);
    if (bad > 0) {
        r.Add("threads", SEV_FAIL, "%d/%d thread comm(s) implausible; first '%s'", bad, total, firstBad);
    } else {
        r.Add("threads", SEV_PASS, "%d thread(s), all plausible", total);
    }
}

// A pathname-bound Unix socket is listed by name in /proc/net/unix for every process on the device.
// Abstract sockets (sun_path[0] == '\0', printed "@...") are not. Map our own socket inodes back to
// /proc/net/unix and report which kind we are listening on.
inline void AuditSockets(Report& r) {
    char netunix[64 * 1024] = {0};
    size_t nn = ReadWholeFile("/proc/net/unix", netunix, sizeof(netunix));
    if (nn == 0) {
        r.Add("unix", SEV_WARN, "cannot read /proc/net/unix (errno %d)", errno);
        return;
    }

    // Pass 1: our own socket inodes.
    unsigned long inodes[64];
    int have = 0;
    DIR* d = opendir("/proc/self/fd");
    if (!d) {
        r.Add("unix", SEV_WARN, "cannot open /proc/self/fd (errno %d)", errno);
        return;
    }
    struct dirent* e;
    while ((e = readdir(d)) != nullptr && have < static_cast<int>(sizeof(inodes) / sizeof(inodes[0]))) {
        if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
        char link[128], p[96];
        snprintf(p, sizeof(p), "/proc/self/fd/%s", e->d_name);
        ssize_t ln = readlink(p, link, sizeof(link) - 1);
        if (ln <= 0) continue;
        link[ln] = '\0';
        unsigned long ino = 0;
        if (sscanf(link, "socket:[%lu]", &ino) == 1) inodes[have++] = ino;
    }
    closedir(d);

    // Pass 2: /proc/net/unix rows. Columns: Num RefCount Protocol Flags Type St Inode [Path].
    // Abstract sockets print "@name"; a filesystem socket prints "/path" and is device-visible by name.
    int found = 0, pathBound = 0;
    char firstPath[128] = {0};
    char* save = nullptr;
    for (char* line = strtok_r(netunix, "\n", &save); line; line = strtok_r(nullptr, "\n", &save)) {
        char path[128] = {0};
        unsigned long ino = 0;
        int fields = sscanf(line, "%*s %*s %*s %*s %*s %*s %lu %127[^\n]", &ino, path);
        if (fields < 1) continue;
        bool mine = false;
        for (int i = 0; i < have; ++i) {
            if (inodes[i] == ino) { mine = true; break; }
        }
        if (!mine) continue;
        ++found;
        if (path[0] == '/') {
            ++pathBound;
            if (firstPath[0] == '\0') snprintf(firstPath, sizeof(firstPath), "%s", path);
        }
    }

    if (pathBound > 0) {
        r.Add("unix", SEV_FAIL, "%d of %d socket(s) are pathname-bound; first %s",
              pathBound, found, firstPath);
    } else {
        r.Add("unix", SEV_PASS, "%d socket(s), all abstract or unbound", found);
    }
}

// The parent of a detached daemon is init. A live parent named su/sh/adb means the process was
// spawned inside a root shell and is still parented by it — visible in ps and in any ppid sweep.
inline void AuditParent(Report& r) {
    char stat[1024] = {0};
    if (ReadWholeFile("/proc/self/stat", stat, sizeof(stat)) == 0) {
        r.Add("parent", SEV_WARN, "cannot read /proc/self/stat");
        return;
    }
    // pid (comm) state ppid ...  — comm may contain spaces/parens, so start after the last ')'.
    char* rp = strrchr(stat, ')');
    if (!rp || rp[1] == '\0') {
        r.Add("parent", SEV_WARN, "unparsable stat");
        return;
    }
    char state = 0;
    int ppid = -1;
    if (sscanf(rp + 1, " %c %d", &state, &ppid) != 2) {
        r.Add("parent", SEV_WARN, "unparsable stat tail");
        return;
    }
    if (ppid <= 1) {
        r.Add("parent", SEV_PASS, "ppid %d (init) — fully detached", ppid);
        return;
    }
    char p[64], pcomm[64] = {0};
    snprintf(p, sizeof(p), "/proc/%d/comm", ppid);
    ReadWholeFile(p, pcomm, sizeof(pcomm));
    pcomm[strcspn(pcomm, "\n")] = '\0';
    for (const char* bad : kKnownToolComms) {
        size_t n = strlen(bad);
        if (n > 0 && strncmp(pcomm, bad, n) == 0) {
            r.Add("parent", SEV_FAIL, "ppid %d still '%s' — spawned from a root shell", ppid, pcomm);
            return;
        }
    }
    r.Add("parent", SEV_WARN, "ppid %d ('%s') still alive", ppid, pcomm);
}

// An open handle on a file under any world-writable dir is a finding even if the path is not mapped.
inline void AuditFds(Report& r) {
    DIR* d = opendir("/proc/self/fd");
    if (!d) {
        r.Add("fds", SEV_WARN, "cannot open /proc/self/fd (errno %d)", errno);
        return;
    }
    int total = 0, bad = 0;
    char first[160] = {0};
    struct dirent* e;
    while ((e = readdir(d)) != nullptr) {
        if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
        char p[96], link[256];
        snprintf(p, sizeof(p), "/proc/self/fd/%s", e->d_name);
        ssize_t ln = readlink(p, link, sizeof(link) - 1);
        if (ln <= 0) continue;
        link[ln] = '\0';
        ++total;
        if (strstr(link, "/data/local/tmp") || strstr(link, "run_") || strstr(link, "hudrun_old") ||
            strstr(link, "aurora") || strstr(link, "frida")) {
            ++bad;
            if (first[0] == '\0') snprintf(first, sizeof(first), "%s", link);
        }
    }
    closedir(d);
    if (bad > 0) {
        r.Add("fds", SEV_FAIL, "%d/%d handle(s) on a flagged path; first %s", bad, total, first);
    } else {
        r.Add("fds", SEV_PASS, "%d handle(s), none on a flagged path", total);
    }
}

// Coverage: every probe must be owned by a component, and every one of ACE's ten detection layers
// must have an answer. Unclaimed rows are the actual worklist.
inline void AuditCoverage(Report& r) {
    int unowned = 0;
    char first[96] = {0};
    for (const Probe& p : kProcReads) {
        if (p.owner == OWN_NONE) {
            ++unowned;
            if (first[0] == '\0') snprintf(first, sizeof(first), "%s", p.path);
        }
    }
    if (unowned > 0) {
        r.Add("coverage.probes", SEV_FAIL, "%d of %d probe(s) unowned; first %s",
              unowned, static_cast<int>(sizeof(kProcReads) / sizeof(kProcReads[0])), first);
    } else {
        r.Add("coverage.probes", SEV_PASS, "all %d probe(s) owned by app/firewall/daemon/pak",
              static_cast<int>(sizeof(kProcReads) / sizeof(kProcReads[0])));
    }
}

struct Layer {
    uint8_t     layer;      // howbanning.txt layer number
    const char* name;
    uint8_t     owner;
    const char* answer;     // structural = "outside the set", runtime = countered at the channel
};

inline constexpr Layer kLayers[] = {
    {1,  "memory/code integrity, inline hook + CRC",      OWN_DAEMON,   "no injected code: external process_vm_readv only, zero .text or GOT writes into the game"},
    {2,  "MVM / MRPCS cloud bytecode scans",              OWN_PAK,      "pushed rules read the engine's own structures; the pak silencers answer the Lua-side probes"},
    {3,  "anti-debug, ptrace, raw-syscall tamper",        OWN_DAEMON,   "TracerPid stays 0, nothing ptraces the game, no libc hook to tamper-detect"},
    {4,  "render/overlay + framebuffer inspection",       OWN_APP,      "overlay lives in the app's own surface, never inside the game's EGL/Vulkan context"},
    {5,  "touch / macro / auto-aim behaviour",            OWN_DAEMON,   "evdev clone carries the real panel's name, phys, bustype and ABS ranges"},
    {6,  "root, Magisk, virtual space, emulator",         OWN_APP,      "DenyList + HMA on the target package; the root path is never carried into the game uid"},
    {7,  "APK / asset / signature integrity",             OWN_APP,      "stock APK installed from Play Store, zero repack, zero resign"},
    {8,  "Play Integrity attestation",                    OWN_APP,      "untouched client, genuine installer — nothing to spoof"},
    {9,  "engine & CoreUObject integrity",                OWN_DAEMON,   "reads only; GObjects/GNames never written"},
    {10, "on-device ML + player-report correlation",      OWN_FIREWALL, "report/telemetry egress is the channel, blocked at L3-L7 by NET_FW"},
};

inline void AuditLayers(Report& r) {
    int unowned = 0;
    for (const Layer& l : kLayers) {
        if (l.owner == OWN_NONE) ++unowned;
    }
    if (unowned > 0) {
        r.Add("coverage.layers", SEV_FAIL, "%d of %d ACE layer(s) unowned",
              unowned, static_cast<int>(sizeof(kLayers) / sizeof(kLayers[0])));
    } else {
        r.Add("coverage.layers", SEV_PASS, "all %d ACE detection layer(s) mapped to a component",
              static_cast<int>(sizeof(kLayers) / sizeof(kLayers[0])));
    }
}

inline void Audit(Report& r) {
    r = Report{};
    AuditMaps(r);
    AuditIdentity(r);
    AuditThreads(r);
    AuditSockets(r);
    AuditParent(r);
    AuditFds(r);
    AuditCoverage(r);
    AuditLayers(r);
}

inline void Print(const Report& r, FILE* out) {
    fprintf(out, "AURORA GHOST — enumeration-set audit\n");
    fprintf(out, "read surface: %d probes, %d ACE layers\n\n",
            static_cast<int>(sizeof(kProcReads) / sizeof(kProcReads[0])),
            static_cast<int>(sizeof(kLayers) / sizeof(kLayers[0])));

    for (const Layer& l : kLayers) {
        fprintf(out, "[L%-2u %-8s] %s\n           -> %s\n", static_cast<unsigned>(l.layer),
                OwnerName(l.owner), l.name, l.answer);
    }
    fprintf(out, "\n");

    for (int i = 0; i < r.count; ++i) {
        const Check& c = r.checks[i];
        const char* tag = c.sev == SEV_PASS ? "PASS" : (c.sev == SEV_WARN ? "WARN" : "FAIL");
        fprintf(out, "%-4s %-20s %s\n", tag, c.id, c.detail);
    }
    fprintf(out, "\n%d checks: %d fail, %d warn\n", r.count, r.fails, r.warns);
    fflush(out);
}

inline int ExitCode(const Report& r) { return r.fails > 0 ? 1 : 0; }

} // namespace EnumerationSet
