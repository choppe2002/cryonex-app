// CryonexApp/Bcore/src/main/cpp/Utils/LuaAutoResolver.h
// C++17 / header-only / Android ARM64 / stripped libUE4.so Lua 5.3.4 C-API resolver
#pragma once

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <utility>
#include <vector>

namespace LuaAutoResolver {

struct ResolvedLuaRvas {
    uintptr_t lua_loadbufferx  = 0;
    uintptr_t lua_load         = 0;
    uintptr_t lua_pcallk       = 0;
    uintptr_t lua_pushcclosure = 0;
    uintptr_t lua_tolstring    = 0;
    uintptr_t lua_pushboolean  = 0;
    uintptr_t lua_toboolean    = 0;
    uintptr_t lua_gettop       = 0;
    uintptr_t lua_settop       = 0;

    bool hasCore() const {
        return lua_loadbufferx != 0 && lua_pcallk != 0 &&
               lua_pushcclosure != 0 && lua_tolstring != 0 &&
               lua_pushboolean != 0 && lua_gettop != 0 && lua_settop != 0;
    }
};

struct SegSpan {
    uintptr_t start = 0;
    uintptr_t end   = 0;
    bool executable = false;
    bool readable   = false;
};

inline bool isBl(uint32_t w) {
    return (w & 0xFC000000u) == 0x94000000u;
}

inline uintptr_t blTarget(uintptr_t pc, uint32_t w) {
    int32_t imm = static_cast<int32_t>(w & 0x03FFFFFFu);
    if (imm & (1 << 25)) imm -= (1 << 26);
    return static_cast<uintptr_t>(static_cast<intptr_t>(pc) + (static_cast<intptr_t>(imm) << 2));
}

inline bool isRet(uint32_t w) {
    return w == 0xD65F03C0u;
}

inline bool isAdrp(uint32_t w) {
    return (w & 0x9F000000u) == 0x90000000u;
}

inline uintptr_t adrpPage(uintptr_t pc, uint32_t w) {
    int64_t immlo = static_cast<int64_t>((w >> 29) & 0x3u);
    int64_t immhi = static_cast<int64_t>((w >> 5) & 0x7FFFFu);
    int64_t imm = (immhi << 2) | immlo;
    if (imm & (1LL << 20)) imm -= (1LL << 21);
    return static_cast<uintptr_t>(static_cast<int64_t>(pc & ~uintptr_t(0xFFF)) + (imm << 12));
}

inline bool isAddImm12(uint32_t w) {
    return (w & 0xFFC00000u) == 0x91000000u;
}

inline bool isAddrReadable(const std::vector<SegSpan> &spans, uintptr_t addr, size_t len) {
    for (const auto &s : spans) {
        if (s.readable && addr >= s.start && (addr + len) <= s.end && (addr + len) >= addr) {
            return true;
        }
    }
    return false;
}

inline bool isAddrExec(const std::vector<SegSpan> &spans, uintptr_t addr, size_t len) {
    for (const auto &s : spans) {
        if (s.executable && addr >= s.start && (addr + len) <= s.end && (addr + len) >= addr) {
            return true;
        }
    }
    return false;
}

inline uintptr_t findBytesInMemory(uintptr_t start, uintptr_t end, const char *needle, size_t needleLen) {
    if (!needle || needleLen == 0 || end <= start || (end - start) < needleLen) return 0;
    const uint8_t *base = reinterpret_cast<const uint8_t *>(start);
    size_t total = static_cast<size_t>(end - start);
    uint8_t first = static_cast<uint8_t>(needle[0]);
    size_t pos = 0;
    while (pos + needleLen <= total) {
        const void *hit = std::memchr(base + pos, first, total - pos - needleLen + 1);
        if (!hit) return 0;
        size_t off = static_cast<size_t>(reinterpret_cast<const uint8_t *>(hit) - base);
        if (std::memcmp(base + off, needle, needleLen) == 0) {
            return start + off;
        }
        pos = off + 1;
    }
    return 0;
}

inline void collectModuleSpansFromSelfMaps(const char *libName, uintptr_t &outBase, std::vector<SegSpan> &outSpans) {
    outBase = 0;
    outSpans.clear();
    if (!libName || libName[0] == '\0') return;
    FILE *fp = std::fopen("/proc/self/maps", "r");
    if (!fp) return;

    char line[768];
    while (std::fgets(line, sizeof(line), fp) != nullptr) {
        unsigned long long s = 0, e = 0, off = 0, inode = 0;
        char perms[8]{}, dev[16]{}, path[512]{};
        int n = std::sscanf(line, "%llx-%llx %7s %llx %15s %llu %511[^\n]",
                            &s, &e, perms, &off, dev, &inode, path);
        if (n < 7) continue;
        if (std::strstr(path, libName) == nullptr) continue;
        if (off == 0) {
            outBase = static_cast<uintptr_t>(s);
        } else if (outBase == 0) {
            outBase = static_cast<uintptr_t>(s);
        }
        SegSpan sp;
        sp.start = static_cast<uintptr_t>(s);
        sp.end = static_cast<uintptr_t>(e);
        sp.readable = (perms[0] == 'r');
        sp.executable = (perms[0] == 'r' && perms[2] == 'x');
        outSpans.push_back(sp);
    }
    std::fclose(fp);
}

// Dynamic AArch64 Lua 5.3.4 lapi.c / SLua::Loader derivation over an in-process mapped library.
// Anchor string: "SLua::Loader luaL_loadbuffer" -> ADRP+ADD xref -> preceding BL = luaL_loadbufferx,
// first BL inside luaL_loadbufferx = lua_load, 2nd BL after xref = lua_tolstring.
// Then derives lua_gettop, lua_settop, lua_toboolean, lua_pushcclosure, lua_pushboolean, lua_pcallk
// from verified Lua 5.3.4 lapi.c layout + instruction signatures.
inline bool resolveInProcessArm64(const char *libName, uintptr_t knownBase, ResolvedLuaRvas &out) {
#if !defined(__aarch64__)
    (void)libName;
    (void)knownBase;
    (void)out;
    return false;
#else
    out = ResolvedLuaRvas{};
    uintptr_t mapBase = 0;
    std::vector<SegSpan> spans;
    collectModuleSpansFromSelfMaps(libName, mapBase, spans);
    uintptr_t base = (knownBase != 0) ? knownBase : mapBase;
    if (base == 0 || spans.empty()) return false;

    static constexpr char kAnchorStr[] = "SLua::Loader luaL_loadbuffer";
    constexpr size_t kAnchorLen = sizeof(kAnchorStr) - 1;

    uintptr_t anchorVa = 0;
    for (const auto &sp : spans) {
        if (!sp.readable || sp.executable) continue;
        anchorVa = findBytesInMemory(sp.start, sp.end, kAnchorStr, kAnchorLen);
        if (anchorVa != 0) break;
    }
    if (anchorVa == 0) {
        for (const auto &sp : spans) {
            if (!sp.readable) continue;
            anchorVa = findBytesInMemory(sp.start, sp.end, kAnchorStr, kAnchorLen);
            if (anchorVa != 0) break;
        }
    }
    if (anchorVa == 0) return false;

    const uintptr_t targetPage = anchorVa & ~uintptr_t(0xFFF);
    const uint32_t targetOff = static_cast<uint32_t>(anchorVa & 0xFFFu);

    uintptr_t xrefVa = 0;
    for (const auto &sp : spans) {
        if (!sp.executable || sp.end <= sp.start + 32) continue;
        const uint32_t *insns = reinterpret_cast<const uint32_t *>(sp.start);
        const size_t count = static_cast<size_t>((sp.end - sp.start) / 4);
        for (size_t i = 0; i + 6 < count; ++i) {
            uint32_t w = insns[i];
            if (!isAdrp(w)) continue;
            uintptr_t pc = sp.start + i * 4;
            if (adrpPage(pc, w) != targetPage) continue;
            uint32_t rd = w & 0x1Fu;
            for (size_t j = 1; j <= 5; ++j) {
                uint32_t w2 = insns[i + j];
                if (isAddImm12(w2) && ((w2 >> 5) & 0x1Fu) == rd && ((w2 >> 10) & 0xFFFu) == targetOff) {
                    xrefVa = pc;
                    break;
                }
            }
            if (xrefVa != 0) break;
        }
        if (xrefVa != 0) break;
    }
    if (xrefVa == 0) return false;

    uintptr_t loadbufferxVa = 0;
    for (int back = 1; back <= 12; ++back) {
        uintptr_t pc = xrefVa - static_cast<uintptr_t>(back) * 4;
        if (!isAddrExec(spans, pc, 4)) break;
        uint32_t w = *reinterpret_cast<const uint32_t *>(pc);
        if (isBl(w)) {
            uintptr_t tgt = blTarget(pc, w);
            if (isAddrExec(spans, tgt, 32)) {
                loadbufferxVa = tgt;
                break;
            }
        }
    }
    if (loadbufferxVa == 0) return false;

    uintptr_t luaLoadVa = 0;
    for (uintptr_t off = 0; off < 160; off += 4) {
        uintptr_t pc = loadbufferxVa + off;
        if (!isAddrExec(spans, pc, 4)) break;
        uint32_t w = *reinterpret_cast<const uint32_t *>(pc);
        if (isBl(w)) {
            uintptr_t tgt = blTarget(pc, w);
            if (isAddrExec(spans, tgt, 32)) {
                luaLoadVa = tgt;
                break;
            }
        }
        if (isRet(w)) break;
    }
    if (luaLoadVa == 0) return false;

    uintptr_t luaTolstringVa = 0;
    int blCount = 0;
    for (int fwd = 1; fwd <= 18; ++fwd) {
        uintptr_t pc = xrefVa + static_cast<uintptr_t>(fwd) * 4;
        if (!isAddrExec(spans, pc, 4)) break;
        uint32_t w = *reinterpret_cast<const uint32_t *>(pc);
        if (isBl(w)) {
            ++blCount;
            if (blCount == 2) {
                uintptr_t tgt = blTarget(pc, w);
                if (isAddrExec(spans, tgt, 32)) {
                    luaTolstringVa = tgt;
                }
                break;
            }
        }
    }
    if (luaTolstringVa == 0 || luaLoadVa <= luaTolstringVa || (luaLoadVa - luaTolstringVa) > 0x10000) {
        return false;
    }

    uintptr_t winStart = (luaTolstringVa > 0x1400) ? (luaTolstringVa - 0x1400) : luaTolstringVa;
    uintptr_t winEnd = luaLoadVa + 0x200;
    if (!isAddrExec(spans, winStart, static_cast<size_t>(winEnd - winStart))) {
        return false;
    }

    std::vector<std::pair<uintptr_t, uintptr_t>> fns;
    fns.reserve(160);
    uintptr_t cur = winStart;
    for (uintptr_t va = winStart; va < winEnd; va += 4) {
        if (isRet(*reinterpret_cast<const uint32_t *>(va))) {
            cur = va + 4;
            while (cur < winEnd) {
                uint32_t nw = *reinterpret_cast<const uint32_t *>(cur);
                if (nw == 0xD503201Fu || nw == 0) cur += 4;
                else break;
            }
            break;
        }
    }
    uintptr_t fnStart = cur;
    for (uintptr_t va = cur; va < winEnd; va += 4) {
        if (isRet(*reinterpret_cast<const uint32_t *>(va))) {
            fns.emplace_back(fnStart, va + 4);
            uintptr_t nxt = va + 4;
            while (nxt < winEnd) {
                uint32_t nw = *reinterpret_cast<const uint32_t *>(nxt);
                if (nw == 0xD503201Fu || nw == 0) nxt += 4;
                else break;
            }
            fnStart = nxt;
        }
    }

    int idxTolstr = -1;
    int idxLoad = -1;
    for (int i = 0; i < static_cast<int>(fns.size()); ++i) {
        if (fns[i].first == luaTolstringVa) idxTolstr = i;
        if (fns[i].first == luaLoadVa) idxLoad = i;
    }
    if (idxTolstr < 1 || idxLoad < idxTolstr + 2) return false;

    uintptr_t luaTobooleanVa = fns[idxTolstr - 1].first;
    uintptr_t luaPcallkVa = fns[idxLoad - 1].first;

    uintptr_t luaPushCClosureVa = 0;
    uintptr_t luaPushBooleanVa = 0;
    for (int i = idxTolstr + 1; i < idxLoad; ++i) {
        uintptr_t s = fns[i].first;
        uintptr_t e = fns[i].second;
        size_t sz = static_cast<size_t>(e - s);
        if (sz < 140 || sz > 640) continue;
        bool hasTlcf = false;
        for (uintptr_t pc = s; pc < e; pc += 4) {
            uint32_t w = *reinterpret_cast<const uint32_t *>(pc);
            if ((w & 0xFFFFFFE0u) == 0x528002C0u) { // MOV Wd, #0x16 (LUA_TLCF)
                hasTlcf = true;
                break;
            }
        }
        if (hasTlcf) {
            luaPushCClosureVa = s;
            if (i + 1 < idxLoad) {
                luaPushBooleanVa = fns[i + 1].first;
            }
            break;
        }
    }

    uintptr_t luaGettopVa = 0;
    uintptr_t luaSettopVa = 0;
    for (int i = 0; i < idxTolstr; ++i) {
        uintptr_t s = fns[i].first;
        uintptr_t e = fns[i].second;
        size_t sz = static_cast<size_t>(e - s);
        if (sz < 16 || sz > 112) continue;
        bool hasBl = false, hasAdd10 = false, hasAsr4 = false;
        for (uintptr_t pc = s; pc < e; pc += 4) {
            uint32_t w = *reinterpret_cast<const uint32_t *>(pc);
            if (isBl(w)) hasBl = true;
            if ((w & 0xFFFFFC00u) == 0x91004000u) hasAdd10 = true; // ADD Xd, Xn, #0x10
            if ((w & 0xFFFFFC00u) == 0x9344FC00u) hasAsr4 = true;  // ASR Xd, Xn, #4
        }
        if (!hasBl && hasAdd10 && hasAsr4) {
            luaGettopVa = s;
            if (i + 1 < idxTolstr) {
                luaSettopVa = fns[i + 1].first;
            }
            break;
        }
    }

    if (loadbufferxVa < base || luaLoadVa < base || luaPcallkVa < base ||
        luaTolstringVa < base || luaTobooleanVa < base ||
        luaPushCClosureVa < base || luaPushBooleanVa < base ||
        luaGettopVa < base || luaSettopVa < base) {
        return false;
    }

    out.lua_loadbufferx  = loadbufferxVa - base;
    out.lua_load         = luaLoadVa - base;
    out.lua_pcallk       = luaPcallkVa - base;
    out.lua_pushcclosure = luaPushCClosureVa - base;
    out.lua_tolstring    = luaTolstringVa - base;
    out.lua_pushboolean  = luaPushBooleanVa - base;
    out.lua_toboolean    = luaTobooleanVa - base;
    out.lua_gettop       = luaGettopVa - base;
    out.lua_settop       = luaSettopVa - base;
    return out.hasCore();
#endif
}

} // namespace LuaAutoResolver
