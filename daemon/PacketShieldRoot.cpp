// CryonexApp/daemon/PacketShieldRoot.cpp — Standalone Root-mode Layer-7 Lua Packet Filter (libcx_shield.so)
// Loaded into the target client process via Android wrap.<pkg> LD_PRELOAD (or Zygisk module) in Root mode.
// Reuses Bcore's xdl + Dobby static library to intercept NetUtil.SendPacket / SendPkg / SendPriorityPkg.

#include "../Bcore/src/main/cpp/Dobby/dobby.h"
#include "../Bcore/src/main/cpp/xdl.h"
#include "../Bcore/src/main/cpp/Utils/LuaAutoResolver.h"

#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <mutex>
#include <string>
#include <sys/stat.h>
#include <thread>
#include <unistd.h>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

#define PS_TAG "CryonexShieldRoot"
#define PS_LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, PS_TAG, __VA_ARGS__)

namespace {

constexpr const char *kDefaultConfigPath = "/data/local/tmp/cryonex_shield.cfg";
constexpr const char *kDefaultStatsPath  = "/data/local/tmp/cryonex_shield_stats.txt";

struct lua_State;
typedef int (*lua_CFunction)(lua_State *L);
typedef intptr_t lua_KContext;
typedef int (*lua_KFunction)(lua_State *L, int status, lua_KContext ctx);

using FnLuaLoadBufferX  = int (*)(lua_State *, const char *, size_t, const char *, const char *);
using FnLuaLoadBuffer   = int (*)(lua_State *, const char *, size_t, const char *);
using FnLuaPCallK       = int (*)(lua_State *, int, int, int, lua_KContext, lua_KFunction);
using FnLuaPCall        = int (*)(lua_State *, int, int, int);
using FnLuaPushCClosure = void (*)(lua_State *, lua_CFunction, int);
using FnLuaToLString    = const char *(*)(lua_State *, int, size_t *);
using FnLuaPushBoolean  = void (*)(lua_State *, int);
using FnLuaToBoolean    = int (*)(lua_State *, int);
using FnLuaGetTop       = int (*)(lua_State *);
using FnLuaSetTop       = void (*)(lua_State *, int);

struct LuaApi {
    FnLuaLoadBufferX  loadbufferx      = nullptr;
    FnLuaLoadBuffer   loadbuffer       = nullptr;
    FnLuaPCallK       pcallk           = nullptr;
    FnLuaPCall        pcall            = nullptr;
    FnLuaPushCClosure pushcclosure     = nullptr;
    FnLuaToLString    tolstring        = nullptr;
    FnLuaPushBoolean  pushboolean      = nullptr;
    FnLuaToBoolean    toboolean        = nullptr;
    FnLuaGetTop       gettop           = nullptr;
    FnLuaSetTop       settop           = nullptr;
    FnLuaLoadBufferX  orig_loadbufferx = nullptr;
    FnLuaLoadBuffer   orig_loadbuffer  = nullptr;
    FnLuaPCallK       orig_pcallk      = nullptr;
    FnLuaPCall        orig_pcall       = nullptr;
};

struct RvaOverrides {
    uintptr_t lua_loadbufferx  = 0;
    uintptr_t lua_loadbuffer   = 0;
    uintptr_t lua_pcallk       = 0;
    uintptr_t lua_pcall        = 0;
    uintptr_t lua_pushcclosure = 0;
    uintptr_t lua_tolstring    = 0;
    uintptr_t lua_pushboolean  = 0;
    uintptr_t lua_toboolean    = 0;
    uintptr_t lua_gettop       = 0;
    uintptr_t lua_settop       = 0;
};

struct ShieldGlobals {
    std::mutex configMutex;
    bool configuredEnabled = false;
    bool exactMatch = false;
    std::string configPath = kDefaultConfigPath;
    std::string statsPath  = kDefaultStatsPath;
    std::vector<std::string> blockedPatternsLower;
    RvaOverrides rvaOverrides{};
    int64_t lastConfigMtime = 0;

    std::mutex stateMutex;
    std::unordered_set<lua_State *> wrappedStates;
    std::string status = "OFF";
    std::string moduleName = "none";
    std::string lastBlocked = "none";
    std::unordered_map<std::string, uint64_t> blockedByName;
};

ShieldGlobals &G() {
    static ShieldGlobals *inst = new ShieldGlobals();
    return *inst;
}

std::atomic<bool> gStarted{false};
std::atomic<uint64_t> gBlockedCount{0};
std::atomic<uint64_t> gAllowedCount{0};
std::atomic<uint64_t> gPcallCounter{0};
std::atomic<lua_State *> gLastWrappedState{nullptr};
std::atomic<int64_t> gLastStatsFlushMs{0};
std::atomic<int64_t> gLastConfigCheckMs{0};

LuaApi gLua;
thread_local bool gInShieldProbe = false;

const char *const kCandidateLuaLibs[] = {
    "libUE4.so",
    "libslua.so",
    "libUnrealLua.so",
    "libtolua.so",
    "liblua.so",
    nullptr
};

static const char kLuaNetUtilProbe[] =
    "local __chk = ... "
    "local function __wrapTbl(tbl, fnName) "
    "  if type(tbl) ~= 'table' then return false end "
    "  local fn = tbl[fnName] "
    "  if type(fn) ~= 'function' then return false end "
    "  local origKey = '__cx_orig_' .. fnName "
    "  local modeKey = '__cx_mode_' .. fnName "
    "  if tbl[modeKey] == 'native' then return true end "
    "  local orig = tbl[origKey] or fn "
    "  tbl[origKey] = orig "
    "  tbl[modeKey] = 'native' "
    "  tbl[fnName] = function(...) "
    "    local a, b, c = ... "
    "    local pname = (type(a) == 'string') and a or ((type(b) == 'string') and b or ((type(c) == 'string') and c or nil)) "
    "    if pname ~= nil and __chk ~= nil and __chk(pname) then "
    "      return true "
    "    end "
    "    return orig(...) "
    "  end "
    "  return true "
    "end "
    "local hooked = false "
    "if type(NetUtil) == 'table' then "
    "  if __wrapTbl(NetUtil, 'SendPacket') then hooked = true end "
    "  if __wrapTbl(NetUtil, 'SendPkg') then hooked = true end "
    "  if __wrapTbl(NetUtil, 'SendPriorityPkg') then hooked = true end "
    "  if hooked then NetUtil.__cx_shield_v1 = true end "
    "end "
    "if type(NetInterface) == 'table' then "
    "  if __wrapTbl(NetInterface, 'SendPacket') then hooked = true end "
    "  if __wrapTbl(NetInterface, 'SendPkg') then hooked = true end "
    "end "
    "if type(Client) == 'table' then "
    "  if __wrapTbl(Client, 'SendPacket') then hooked = true end "
    "end "
    "if type(package) == 'table' and type(package.loaded) == 'table' then "
    "  for _, modKey in ipairs({'NetUtil', 'net_util', 'NetInterface'}) do "
    "    local m = package.loaded[modKey] "
    "    if type(m) == 'table' then "
    "      if __wrapTbl(m, 'SendPacket') then hooked = true end "
    "      if __wrapTbl(m, 'SendPkg') then hooked = true end "
    "      if __wrapTbl(m, 'SendPriorityPkg') then hooked = true end "
    "    end "
    "  end "
    "end "
    "return hooked";

int64_t nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

std::string trimStr(const std::string &s) {
    size_t start = 0;
    while (start < s.size() && std::isspace(static_cast<unsigned char>(s[start]))) ++start;
    size_t end = s.size();
    while (end > start && std::isspace(static_cast<unsigned char>(s[end - 1]))) --end;
    return s.substr(start, end - start);
}

std::string toLowerStr(const std::string &s) {
    std::string out = s;
    for (char &c : out) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return out;
}

bool containsCaseInsensitive(const char *haystack, size_t hlen, const char *needle) {
    if (!haystack || !needle || needle[0] == '\0') return false;
    size_t nlen = std::strlen(needle);
    if (nlen > hlen) return false;
    for (size_t i = 0; i + nlen <= hlen; ++i) {
        bool match = true;
        for (size_t j = 0; j < nlen; ++j) {
            if (std::tolower(static_cast<unsigned char>(haystack[i + j])) !=
                std::tolower(static_cast<unsigned char>(needle[j]))) {
                match = false;
                break;
            }
        }
        if (match) return true;
    }
    return false;
}

uintptr_t parseHexOrDec(const std::string &val) {
    if (val.empty()) return 0;
    char *endPtr = nullptr;
    return static_cast<uintptr_t>(std::strtoull(val.c_str(), &endPtr, 0));
}

void writeStatsFile(bool force) {
    int64_t now = nowMs();
    if (!force) {
        int64_t prev = gLastStatsFlushMs.load(std::memory_order_relaxed);
        if (now - prev < 1500) return;
        if (!gLastStatsFlushMs.compare_exchange_strong(prev, now)) return;
    } else {
        gLastStatsFlushMs.store(now, std::memory_order_relaxed);
    }

    ShieldGlobals &g = G();
    std::string statsPath, status, mod, lastBlk;
    std::vector<std::pair<std::string, uint64_t>> byNameCopy;
    {
        std::lock_guard<std::mutex> lk(g.configMutex);
        statsPath = g.statsPath;
    }
    if (statsPath.empty()) return;
    {
        std::lock_guard<std::mutex> lk(g.stateMutex);
        status = g.status;
        mod = g.moduleName;
        lastBlk = g.lastBlocked;
        byNameCopy.assign(g.blockedByName.begin(), g.blockedByName.end());
    }

    // Under Enforcing SELinux, untrusted_app can write to a pre-created statsPath via O_WRONLY|O_TRUNC
    // (avoiding O_CREAT/dir add_name) when creating sibling .tmp files inside /data/local/tmp is denied.
    std::string tmpPath = statsPath + ".tmp";
    bool usedAtomicTmp = true;
    FILE *fp = std::fopen(tmpPath.c_str(), "wb");
    if (!fp) {
        usedAtomicTmp = false;
        int fd = open(statsPath.c_str(), O_WRONLY | O_TRUNC);
        if (fd >= 0) {
            fp = fdopen(fd, "wb");
            if (!fp) close(fd);
        }
        if (!fp) {
            fp = std::fopen(statsPath.c_str(), "wb");
        }
        if (!fp) {
            PS_LOGD("RootShield: stats open(%s) failed errno=%d", statsPath.c_str(), errno);
            return;
        }
    }
    std::fprintf(fp,
                 "status=%s\n"
                 "module=%s\n"
                 "blocked=%llu\n"
                 "allowed=%llu\n"
                 "last_blocked=%s\n",
                 status.c_str(),
                 mod.c_str(),
                 static_cast<unsigned long long>(gBlockedCount.load(std::memory_order_relaxed)),
                 static_cast<unsigned long long>(gAllowedCount.load(std::memory_order_relaxed)),
                 lastBlk.c_str());
    for (const auto &kv : byNameCopy) {
        std::fprintf(fp, "blocked_item=%s:%llu\n",
                     kv.first.c_str(),
                     static_cast<unsigned long long>(kv.second));
    }
    std::fflush(fp);
    std::fclose(fp);
    if (usedAtomicTmp) {
        chmod(tmpPath.c_str(), 0666);
        std::rename(tmpPath.c_str(), statsPath.c_str());
    }
    chmod(statsPath.c_str(), 0666);
}

void setStatus(const char *status, const char *modName = nullptr, bool forceWrite = false) {
    ShieldGlobals &g = G();
    bool changed = false;
    {
        std::lock_guard<std::mutex> lk(g.stateMutex);
        std::string next = status ? status : "OFF";
        if (g.status != next) {
            g.status = std::move(next);
            changed = true;
        }
        if (modName && g.moduleName != modName) {
            g.moduleName = modName;
            changed = true;
        }
    }
    if (changed || forceWrite) writeStatsFile(true);
}

void loadConfigFromDisk() {
    ShieldGlobals &g = G();
    std::string path;
    {
        std::lock_guard<std::mutex> lk(g.configMutex);
        path = g.configPath;
    }
    if (path.empty()) return;

    FILE *fp = std::fopen(path.c_str(), "r");
    if (!fp) {
        PS_LOGD("RootShield: fopen(%s) failed errno=%d", path.c_str(), errno);
        return;
    }

    bool enabled = false;
    bool exact = false;
    std::vector<std::string> patterns;
    RvaOverrides rvas;
    char lineBuf[512];
    while (std::fgets(lineBuf, sizeof(lineBuf), fp) != nullptr) {
        std::string line = trimStr(lineBuf);
        if (line.empty() || line[0] == '#') continue;
        size_t eq = line.find('=');
        if (eq == std::string::npos) continue;
        std::string key = toLowerStr(trimStr(line.substr(0, eq)));
        std::string val = trimStr(line.substr(eq + 1));
        if (key == "enabled") enabled = (val == "1" || toLowerStr(val) == "true");
        else if (key == "match_mode") exact = (toLowerStr(val) == "exact");
        else if (key == "block" && !val.empty()) patterns.push_back(toLowerStr(val));
        else if (key == "rva_lua_loadbufferx") rvas.lua_loadbufferx = parseHexOrDec(val);
        else if (key == "rva_lua_loadbuffer") rvas.lua_loadbuffer = parseHexOrDec(val);
        else if (key == "rva_lua_pcallk") rvas.lua_pcallk = parseHexOrDec(val);
        else if (key == "rva_lua_pcall") rvas.lua_pcall = parseHexOrDec(val);
        else if (key == "rva_lua_pushcclosure") rvas.lua_pushcclosure = parseHexOrDec(val);
        else if (key == "rva_lua_tolstring") rvas.lua_tolstring = parseHexOrDec(val);
        else if (key == "rva_lua_pushboolean") rvas.lua_pushboolean = parseHexOrDec(val);
        else if (key == "rva_lua_toboolean") rvas.lua_toboolean = parseHexOrDec(val);
        else if (key == "rva_lua_gettop") rvas.lua_gettop = parseHexOrDec(val);
        else if (key == "rva_lua_settop") rvas.lua_settop = parseHexOrDec(val);
    }
    std::fclose(fp);

    int64_t mtime = 0;
    struct stat st{};
    if (stat(path.c_str(), &st) == 0) mtime = static_cast<int64_t>(st.st_mtime);

    size_t ruleCount = 0;
    {
        std::lock_guard<std::mutex> lk(g.configMutex);
        g.configuredEnabled = enabled;
        g.exactMatch = exact;
        g.blockedPatternsLower = std::move(patterns);
        g.rvaOverrides = rvas;
        if (mtime != 0) g.lastConfigMtime = mtime;
        ruleCount = g.blockedPatternsLower.size();
    }
    PS_LOGD("RootShield: loaded cfg enabled=%d rules=%zu exact=%d", enabled ? 1 : 0, ruleCount, exact ? 1 : 0);
}

void maybeReloadConfigFromDisk() {
    int64_t now = nowMs();
    int64_t prev = gLastConfigCheckMs.load(std::memory_order_relaxed);
    if (now - prev < 2000) return;
    if (!gLastConfigCheckMs.compare_exchange_strong(prev, now)) return;

    ShieldGlobals &g = G();
    std::string path;
    int64_t lastMtime = 0;
    {
        std::lock_guard<std::mutex> lk(g.configMutex);
        path = g.configPath;
        lastMtime = g.lastConfigMtime;
    }
    if (path.empty()) return;
    struct stat st{};
    if (stat(path.c_str(), &st) == 0 && static_cast<int64_t>(st.st_mtime) != lastMtime) {
        loadConfigFromDisk();
    }
}

bool shouldBlockPacketName(const char *packetName, size_t len) {
    if (!packetName || len == 0) return false;
    maybeReloadConfigFromDisk();
    std::string lower;
    lower.reserve(len);
    for (size_t i = 0; i < len; ++i) {
        lower.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(packetName[i]))));
    }
    ShieldGlobals &g = G();
    std::lock_guard<std::mutex> lk(g.configMutex);
    if (!g.configuredEnabled || g.blockedPatternsLower.empty()) return false;
    for (const std::string &rule : g.blockedPatternsLower) {
        if (rule.empty()) continue;
        if (g.exactMatch ? (lower == rule) : (lower.find(rule) != std::string::npos)) return true;
    }
    return false;
}

int cxLuaShouldBlockCallback(lua_State *L) {
    if (!L || !gLua.tolstring || !gLua.pushboolean) return 0;
    size_t len = 0;
    const char *pkt = gLua.tolstring(L, 1, &len);
    bool blocked = (pkt != nullptr && len > 0) && shouldBlockPacketName(pkt, len);
    if (blocked) {
        uint64_t count = gBlockedCount.fetch_add(1, std::memory_order_relaxed) + 1;
        {
            ShieldGlobals &g = G();
            std::lock_guard<std::mutex> lk(g.stateMutex);
            g.lastBlocked.assign(pkt, std::min<size_t>(len, 64));
            if (g.blockedByName.size() < 64 || g.blockedByName.find(g.lastBlocked) != g.blockedByName.end()) {
                g.blockedByName[g.lastBlocked]++;
            }
        }
        writeStatsFile(count <= 5);
    } else {
        gAllowedCount.fetch_add(1, std::memory_order_relaxed);
        writeStatsFile(false);
    }
    gLua.pushboolean(L, blocked ? 1 : 0);
    return 1;
}

int callOrigLoadBuffer(lua_State *L, const char *buff, size_t sz, const char *name) {
    if (gLua.orig_loadbufferx) return gLua.orig_loadbufferx(L, buff, sz, name, "t");
    if (gLua.loadbufferx)      return gLua.loadbufferx(L, buff, sz, name, "t");
    if (gLua.orig_loadbuffer)  return gLua.orig_loadbuffer(L, buff, sz, name);
    if (gLua.loadbuffer)       return gLua.loadbuffer(L, buff, sz, name);
    return -1;
}

int callOrigPCall(lua_State *L, int nargs, int nresults, int errfunc) {
    if (gLua.orig_pcallk) return gLua.orig_pcallk(L, nargs, nresults, errfunc, 0, nullptr);
    if (gLua.pcallk)      return gLua.pcallk(L, nargs, nresults, errfunc, 0, nullptr);
    if (gLua.orig_pcall)  return gLua.orig_pcall(L, nargs, nresults, errfunc);
    if (gLua.pcall)       return gLua.pcall(L, nargs, nresults, errfunc);
    return -1;
}

void tryWrapNetUtilInState(lua_State *L) {
    if (!L || gInShieldProbe) return;
    uint64_t tick = gPcallCounter.fetch_add(1, std::memory_order_relaxed);
    bool isCached = (gLastWrappedState.load(std::memory_order_acquire) == L);
    if (isCached) {
        if ((tick & 0x1FFF) != 0) return;
    } else {
        if ((tick & 0x3F) != 0) return;
    }

    if (!gLua.pushcclosure || !gLua.tolstring || !gLua.pushboolean || !gLua.gettop || !gLua.settop) return;
    if (!gLua.orig_loadbufferx && !gLua.loadbufferx && !gLua.orig_loadbuffer && !gLua.loadbuffer) return;

    if (!isCached) {
        ShieldGlobals &g = G();
        std::lock_guard<std::mutex> lk(g.stateMutex);
        if (g.wrappedStates.find(L) != g.wrappedStates.end()) {
            gLastWrappedState.store(L, std::memory_order_release);
            return;
        }
    }

    gInShieldProbe = true;
    int savedTop = gLua.gettop(L);
    if (callOrigLoadBuffer(L, kLuaNetUtilProbe, sizeof(kLuaNetUtilProbe) - 1, "@cx_shield") == 0) {
        gLua.pushcclosure(L, cxLuaShouldBlockCallback, 0);
        if (callOrigPCall(L, 1, 1, 0) == 0) {
            bool wrapped = gLua.toboolean ? (gLua.toboolean(L, -1) != 0) : false;
            if (wrapped) {
                bool firstWrap = false;
                {
                    ShieldGlobals &g = G();
                    std::lock_guard<std::mutex> lk(g.stateMutex);
                    firstWrap = g.wrappedStates.insert(L).second;
                    g.status = "HOOKED_NETUTIL";
                }
                gLastWrappedState.store(L, std::memory_order_release);
                if (firstWrap) {
                    PS_LOGD("RootShield: NetUtil filter active in lua_State=%p", L);
                    writeStatsFile(true);
                }
            }
        }
    }
    gLua.settop(L, savedTop);
    gInShieldProbe = false;
}

std::string buildPlaintextNetUtilSuffix() {
    std::vector<std::string> rules;
    bool exact = false;
    {
        ShieldGlobals &g = G();
        std::lock_guard<std::mutex> lk(g.configMutex);
        rules = g.blockedPatternsLower;
        exact = g.exactMatch;
    }
    std::string lua;
    lua.reserve(1024);
    lua += "\n-- Cryonex Layer-7 Packet Shield (Root)\n";
    lua += "if type(NetUtil) == 'table' then\n";
    lua += "  local __cx_rules = {";
    for (size_t i = 0; i < rules.size(); ++i) {
        if (i > 0) lua += ",";
        lua += "'";
        for (char c : rules[i]) {
            if (c == '\'' || c == '\\') lua.push_back('\\');
            lua.push_back(c);
        }
        lua += "'";
    }
    lua += "}\n";
    lua += "  local __cx_exact = ";
    lua += exact ? "true\n" : "false\n";
    lua += "  local function __cx_wrap(fnName)\n";
    lua += "    local fn = NetUtil[fnName]\n";
    lua += "    if type(fn) ~= 'function' then return end\n";
    lua += "    local origKey = '__cx_orig_' .. fnName\n";
    lua += "    local modeKey = '__cx_mode_' .. fnName\n";
    lua += "    if NetUtil[modeKey] ~= nil then return end\n";
    lua += "    NetUtil[origKey] = fn\n";
    lua += "    NetUtil[modeKey] = 'inline'\n";
    lua += "    NetUtil[fnName] = function(...)\n";
    lua += "      local a, b = ...\n";
    lua += "      local pname = (type(a) == 'string') and a or ((type(b) == 'string') and b or nil)\n";
    lua += "      if pname ~= nil then\n";
    lua += "        local low = string.lower(pname)\n";
    lua += "        for _, r in ipairs(__cx_rules) do\n";
    lua += "          if (__cx_exact and low == r) or (not __cx_exact and string.find(low, r, 1, true) ~= nil) then\n";
    lua += "            return true\n";
    lua += "          end\n";
    lua += "        end\n";
    lua += "      end\n";
    lua += "      return fn(...)\n";
    lua += "    end\n";
    lua += "  end\n";
    lua += "  __cx_wrap('SendPacket')\n";
    lua += "  __cx_wrap('SendPkg')\n";
    lua += "  __cx_wrap('SendPriorityPkg')\n";
    lua += "  NetUtil.__cx_shield_v1 = true\n";
    lua += "end\n";
    return lua;
}

bool isNetUtilPlaintextChunk(const char *buff, size_t sz, const char *name) {
    if (!buff || sz < 16) return false;
    if (static_cast<unsigned char>(buff[0]) == 0x1B) return false;
    if (name && (containsCaseInsensitive(name, std::strlen(name), "net_util") ||
                 containsCaseInsensitive(name, std::strlen(name), "netutil"))) {
        return true;
    }
    size_t scanLen = std::min<size_t>(sz, 65536);
    return containsCaseInsensitive(buff, scanLen, "NetUtil") &&
           (containsCaseInsensitive(buff, scanLen, "SendPacket") ||
            containsCaseInsensitive(buff, scanLen, "SendPkg"));
}

void invalidateStateCache(lua_State *L) {
    if (!L) return;
    {
        ShieldGlobals &g = G();
        std::lock_guard<std::mutex> lk(g.stateMutex);
        g.wrappedStates.erase(L);
    }
    lua_State *expected = L;
    gLastWrappedState.compare_exchange_strong(expected, nullptr, std::memory_order_acq_rel);
}

int hookLuaLoadBufferX(lua_State *L, const char *buff, size_t sz, const char *name, const char *mode) {
    if (!gInShieldProbe && isNetUtilPlaintextChunk(buff, sz, name)) {
        invalidateStateCache(L);
        std::string suffix = buildPlaintextNetUtilSuffix();
        std::string patched;
        patched.reserve(sz + suffix.size());
        patched.append(buff, sz);
        patched.append(suffix);
        setStatus("HOOKED_NETUTIL");
        return gLua.orig_loadbufferx(L, patched.data(), patched.size(), name, mode);
    }
    return gLua.orig_loadbufferx(L, buff, sz, name, mode);
}

int hookLuaLoadBuffer(lua_State *L, const char *buff, size_t sz, const char *name) {
    if (!gInShieldProbe && isNetUtilPlaintextChunk(buff, sz, name)) {
        invalidateStateCache(L);
        std::string suffix = buildPlaintextNetUtilSuffix();
        std::string patched;
        patched.reserve(sz + suffix.size());
        patched.append(buff, sz);
        patched.append(suffix);
        setStatus("HOOKED_NETUTIL");
        return gLua.orig_loadbuffer(L, patched.data(), patched.size(), name);
    }
    return gLua.orig_loadbuffer(L, buff, sz, name);
}

int hookLuaPCallK(lua_State *L, int nargs, int nresults, int errfunc, lua_KContext ctx, lua_KFunction k) {
    int ret = gLua.orig_pcallk(L, nargs, nresults, errfunc, ctx, k);
    if (ret == 0 && !gInShieldProbe) tryWrapNetUtilInState(L);
    return ret;
}

int hookLuaPCall(lua_State *L, int nargs, int nresults, int errfunc) {
    int ret = gLua.orig_pcall(L, nargs, nresults, errfunc);
    if (ret == 0 && !gInShieldProbe) tryWrapNetUtilInState(L);
    return ret;
}

void *resolveSymOrRva(void *xdlHandle, uintptr_t baseAddr, const char *symName, uintptr_t rvaOverride) {
    if (xdlHandle && symName) {
        void *addr = xdl_sym(xdlHandle, symName, nullptr);
        if (addr) return addr;
        addr = xdl_dsym(xdlHandle, symName, nullptr);
        if (addr) return addr;
    }
    if (baseAddr != 0 && rvaOverride != 0) {
        return reinterpret_cast<void *>(baseAddr + rvaOverride);
    }
    return nullptr;
}

bool tryAttachToLibrary(const char *libName) {
    void *handle = xdl_open(libName, XDL_DEFAULT);
    if (!handle) return false;

    xdl_info_t info{};
    uintptr_t baseAddr = 0;
    if (xdl_info(handle, XDL_DI_DLINFO, &info) == 0 && info.dli_fbase != nullptr) {
        baseAddr = reinterpret_cast<uintptr_t>(info.dli_fbase);
    }

    RvaOverrides rvas;
    {
        ShieldGlobals &g = G();
        std::lock_guard<std::mutex> lk(g.configMutex);
        rvas = g.rvaOverrides;
    }

    LuaApi resolved{};
    resolved.loadbufferx  = reinterpret_cast<FnLuaLoadBufferX>(resolveSymOrRva(handle, baseAddr, "luaL_loadbufferx", rvas.lua_loadbufferx));
    resolved.loadbuffer   = reinterpret_cast<FnLuaLoadBuffer>(resolveSymOrRva(handle, baseAddr, "luaL_loadbuffer", rvas.lua_loadbuffer));
    resolved.pcallk       = reinterpret_cast<FnLuaPCallK>(resolveSymOrRva(handle, baseAddr, "lua_pcallk", rvas.lua_pcallk));
    resolved.pcall        = reinterpret_cast<FnLuaPCall>(resolveSymOrRva(handle, baseAddr, "lua_pcall", rvas.lua_pcall));
    resolved.pushcclosure = reinterpret_cast<FnLuaPushCClosure>(resolveSymOrRva(handle, baseAddr, "lua_pushcclosure", rvas.lua_pushcclosure));
    resolved.tolstring    = reinterpret_cast<FnLuaToLString>(resolveSymOrRva(handle, baseAddr, "lua_tolstring", rvas.lua_tolstring));
    resolved.pushboolean  = reinterpret_cast<FnLuaPushBoolean>(resolveSymOrRva(handle, baseAddr, "lua_pushboolean", rvas.lua_pushboolean));
    resolved.toboolean    = reinterpret_cast<FnLuaToBoolean>(resolveSymOrRva(handle, baseAddr, "lua_toboolean", rvas.lua_toboolean));
    resolved.gettop       = reinterpret_cast<FnLuaGetTop>(resolveSymOrRva(handle, baseAddr, "lua_gettop", rvas.lua_gettop));
    resolved.settop       = reinterpret_cast<FnLuaSetTop>(resolveSymOrRva(handle, baseAddr, "lua_settop", rvas.lua_settop));
    xdl_close(handle);

    bool hasEntry = resolved.pcallk || resolved.pcall || resolved.loadbufferx || resolved.loadbuffer;
    bool canProbeResolved = resolved.pushcclosure && resolved.tolstring && resolved.pushboolean &&
                            resolved.gettop && resolved.settop && (resolved.loadbufferx || resolved.loadbuffer);
    if ((!hasEntry || !canProbeResolved) && baseAddr != 0 && std::strcmp(libName, "libUE4.so") == 0) {
        LuaAutoResolver::ResolvedLuaRvas autoRvas{};
        if (LuaAutoResolver::resolveInProcessArm64(libName, baseAddr, autoRvas)) {
            if (!resolved.loadbufferx  && autoRvas.lua_loadbufferx)  resolved.loadbufferx  = reinterpret_cast<FnLuaLoadBufferX>(baseAddr + autoRvas.lua_loadbufferx);
            if (!resolved.pcallk       && autoRvas.lua_pcallk)       resolved.pcallk       = reinterpret_cast<FnLuaPCallK>(baseAddr + autoRvas.lua_pcallk);
            if (!resolved.pushcclosure && autoRvas.lua_pushcclosure) resolved.pushcclosure = reinterpret_cast<FnLuaPushCClosure>(baseAddr + autoRvas.lua_pushcclosure);
            if (!resolved.tolstring    && autoRvas.lua_tolstring)    resolved.tolstring    = reinterpret_cast<FnLuaToLString>(baseAddr + autoRvas.lua_tolstring);
            if (!resolved.pushboolean  && autoRvas.lua_pushboolean)  resolved.pushboolean  = reinterpret_cast<FnLuaPushBoolean>(baseAddr + autoRvas.lua_pushboolean);
            if (!resolved.toboolean    && autoRvas.lua_toboolean)    resolved.toboolean    = reinterpret_cast<FnLuaToBoolean>(baseAddr + autoRvas.lua_toboolean);
            if (!resolved.gettop       && autoRvas.lua_gettop)       resolved.gettop       = reinterpret_cast<FnLuaGetTop>(baseAddr + autoRvas.lua_gettop);
            if (!resolved.settop       && autoRvas.lua_settop)       resolved.settop       = reinterpret_cast<FnLuaSetTop>(baseAddr + autoRvas.lua_settop);
            hasEntry = resolved.pcallk || resolved.pcall || resolved.loadbufferx || resolved.loadbuffer;
            PS_LOGD("RootShield: auto-resolved stripped Lua 5.3.4 in %s (loadbufferx=0x%llx pcallk=0x%llx)",
                    libName,
                    static_cast<unsigned long long>(autoRvas.lua_loadbufferx),
                    static_cast<unsigned long long>(autoRvas.lua_pcallk));
        }
    }

    if (!hasEntry) {
        if (std::strcmp(libName, "libUE4.so") == 0) setStatus("SYMBOLS_STRIPPED", libName);
        return false;
    }

    gLua = resolved;
    bool hookedAny = false;
    if (gLua.loadbufferx &&
        DobbyHook(reinterpret_cast<void *>(gLua.loadbufferx),
                  reinterpret_cast<void *>(hookLuaLoadBufferX),
                  reinterpret_cast<void **>(&gLua.orig_loadbufferx)) == RT_SUCCESS) {
        hookedAny = true;
    }
    if (gLua.loadbuffer && reinterpret_cast<void *>(gLua.loadbuffer) != reinterpret_cast<void *>(gLua.loadbufferx) &&
        DobbyHook(reinterpret_cast<void *>(gLua.loadbuffer),
                  reinterpret_cast<void *>(hookLuaLoadBuffer),
                  reinterpret_cast<void **>(&gLua.orig_loadbuffer)) == RT_SUCCESS) {
        hookedAny = true;
    }

    const bool canProbeVm = gLua.pushcclosure && gLua.tolstring && gLua.pushboolean &&
                            gLua.gettop && gLua.settop && (gLua.loadbufferx || gLua.loadbuffer);
    if (canProbeVm && gLua.pcallk &&
        DobbyHook(reinterpret_cast<void *>(gLua.pcallk),
                  reinterpret_cast<void *>(hookLuaPCallK),
                  reinterpret_cast<void **>(&gLua.orig_pcallk)) == RT_SUCCESS) {
        hookedAny = true;
    }
    if (canProbeVm && gLua.pcall && reinterpret_cast<void *>(gLua.pcall) != reinterpret_cast<void *>(gLua.pcallk) &&
        DobbyHook(reinterpret_cast<void *>(gLua.pcall),
                  reinterpret_cast<void *>(hookLuaPCall),
                  reinterpret_cast<void **>(&gLua.orig_pcall)) == RT_SUCCESS) {
        hookedAny = true;
    }

    if (hookedAny) {
        setStatus("HOOKED_VM", libName);
        return true;
    }
    return false;
}

void watcherThreadMain() {
    setStatus("WAITING_LIB", "none");
    for (int attempt = 0; attempt < 360; ++attempt) {
        for (int i = 0; kCandidateLuaLibs[i] != nullptr; ++i) {
            if (tryAttachToLibrary(kCandidateLuaLibs[i])) {
                PS_LOGD("RootShield: Lua VM active on %s", kCandidateLuaLibs[i]);
                return;
            }
        }
        usleep(250000);
    }
    PS_LOGD("RootShield: timed out waiting for Lua VM");
}

} // namespace

__attribute__((constructor(65535), used, visibility("default")))
static void cryonexRootShieldEntry() {
    bool expected = false;
    if (!gStarted.compare_exchange_strong(expected, true)) return;

    PS_LOGD("RootShield: init pid=%d uid=%d", static_cast<int>(getpid()), static_cast<int>(getuid()));
    ShieldGlobals &g = G();
    const char *envCfg = std::getenv("CRYONEX_SHIELD_CFG");
    const char *envStats = std::getenv("CRYONEX_SHIELD_STATS");
    {
        std::lock_guard<std::mutex> lk(g.configMutex);
        if (envCfg && envCfg[0] != '\0') g.configPath = envCfg;
        if (envStats && envStats[0] != '\0') g.statsPath = envStats;
    }

    loadConfigFromDisk();
    bool enabled = false;
    {
        std::lock_guard<std::mutex> lk(g.configMutex);
        enabled = g.configuredEnabled && !g.blockedPatternsLower.empty();
    }
    if (!enabled) {
        setStatus("OFF", "none", true);
        return;
    }

    std::thread(watcherThreadMain).detach();
}
