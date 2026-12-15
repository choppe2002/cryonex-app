// CryonexApp/daemon/OffsetDumper.h — Root One-Tap Live UE4 Offset & Lua C-API Symbol Scanner
#pragma once

#include "Memory.h"
#include "Offsets.h"

#include <elf.h>
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <utility>
#include <vector>

namespace OffsetDumper {

struct RwSegment {
    uintptr_t start = 0;
    uintptr_t end   = 0;
};

struct ModuleMapInfo {
    uintptr_t base = 0;
    uintptr_t end  = 0;
    std::string path;
    std::vector<RwSegment> rwSegments;
    std::vector<RwSegment> roSegments;
    std::vector<RwSegment> rxSegments;
};

inline bool ReadMemBuf(pid_t pid, uintptr_t addr, void* out, size_t len) {
    if (!Memory::IsValidPtr(addr) || len == 0) return false;
    struct iovec local  = { out, len };
    struct iovec remote = { reinterpret_cast<void*>(addr), len };
    return process_vm_readv(pid, &local, 1, &remote, 1, 0) == static_cast<ssize_t>(len);
}

inline bool InspectModuleMaps(pid_t pid, const char* moduleName, ModuleMapInfo& outInfo) {
    char mapsPath[64];
    snprintf(mapsPath, sizeof(mapsPath), "/proc/%d/maps", pid);
    FILE* f = fopen(mapsPath, "r");
    if (!f) return false;

    char line[768];
    bool seenModule = false;
    bool prevWasModule = false;
    uintptr_t lastModuleEnd = 0;

    while (fgets(line, sizeof(line), f)) {
        unsigned long long start = 0, end = 0, offset = 0;
        char perms[8]{};
        char dev[16]{};
        unsigned long long inode = 0;
        char pathname[512]{};
        int fields = sscanf(line, "%llx-%llx %7s %llx %15s %llu %511[^\n]",
                            &start, &end, perms, &offset, dev, &inode, pathname);
        if (fields < 6) continue;

        // Trim leading spaces from pathname
        const char* p = pathname;
        while (*p == ' ' || *p == '\t') ++p;

        bool isMatch = (fields >= 7 && strstr(p, moduleName) != nullptr);
        if (isMatch) {
            if (!seenModule) {
                outInfo.base = static_cast<uintptr_t>(start);
                outInfo.path = p;
                seenModule = true;
            } else if (offset == 0 && outInfo.base != static_cast<uintptr_t>(start)) {
                // Prefer offset-0 mapping as ELF base
                outInfo.base = static_cast<uintptr_t>(start);
            }
            if (static_cast<uintptr_t>(end) > outInfo.end) {
                outInfo.end = static_cast<uintptr_t>(end);
            }
            if (perms[0] == 'r' && perms[1] == 'w') {
                outInfo.rwSegments.push_back({static_cast<uintptr_t>(start), static_cast<uintptr_t>(end)});
            } else if (perms[0] == 'r' && perms[2] == 'x') {
                outInfo.rxSegments.push_back({static_cast<uintptr_t>(start), static_cast<uintptr_t>(end)});
            } else if (perms[0] == 'r') {
                outInfo.roSegments.push_back({static_cast<uintptr_t>(start), static_cast<uintptr_t>(end)});
            }
            lastModuleEnd = static_cast<uintptr_t>(end);
            prevWasModule = true;
        } else if (prevWasModule && perms[0] == 'r' && perms[1] == 'w' &&
                   static_cast<uintptr_t>(start) == lastModuleEnd &&
                   (fields < 7 || p[0] == '\0' || strstr(p, "[anon:.bss]") != nullptr)) {
            // Capture contiguous Bionic anonymous .bss segment immediately following libUE4.so .data
            outInfo.rwSegments.push_back({static_cast<uintptr_t>(start), static_cast<uintptr_t>(end)});
            if (static_cast<uintptr_t>(end) > outInfo.end) {
                outInfo.end = static_cast<uintptr_t>(end);
            }
            lastModuleEnd = static_cast<uintptr_t>(end);
        } else {
            prevWasModule = false;
        }
    }

    fclose(f);
    return seenModule && outInfo.base != 0;
}

struct ElfSymHit {
    std::string name;
    uintptr_t rva = 0;
};

inline void ScanElfSymbols(const std::string& soPath,
                           const std::vector<const char*>& wantedNames,
                           std::vector<ElfSymHit>& outHits) {
    if (soPath.empty()) return;
    FILE* f = fopen(soPath.c_str(), "rb");
    if (!f) return;

    unsigned char ident[EI_NIDENT]{};
    if (fread(ident, 1, EI_NIDENT, f) != EI_NIDENT ||
        ident[0] != ELFMAG0 || ident[1] != ELFMAG1 || ident[2] != ELFMAG2 || ident[3] != ELFMAG3) {
        fclose(f);
        return;
    }

    auto recordIfWanted = [&](const char* symName, uintptr_t symVal) {
        if (!symName || symName[0] == '\0' || symVal == 0) return;
        for (const char* w : wantedNames) {
            if (strcmp(symName, w) == 0) {
                for (const auto& existing : outHits) {
                    if (existing.name == w) return;
                }
                outHits.push_back({w, symVal});
                return;
            }
        }
    };

    fseek(f, 0, SEEK_SET);
    if (ident[EI_CLASS] == ELFCLASS64) {
        Elf64_Ehdr eh{};
        if (fread(&eh, 1, sizeof(eh), f) != sizeof(eh) || eh.e_shoff == 0 || eh.e_shnum == 0 || eh.e_shnum > 4096) {
            fclose(f);
            return;
        }
        std::vector<Elf64_Shdr> shdrs(eh.e_shnum);
        if (fseek(f, static_cast<long>(eh.e_shoff), SEEK_SET) != 0 ||
            fread(shdrs.data(), sizeof(Elf64_Shdr), eh.e_shnum, f) != eh.e_shnum) {
            fclose(f);
            return;
        }
        for (const auto& sh : shdrs) {
            if ((sh.sh_type != SHT_DYNSYM && sh.sh_type != SHT_SYMTAB) ||
                sh.sh_entsize == 0 || sh.sh_link >= eh.e_shnum) continue;
            const auto& strSh = shdrs[sh.sh_link];
            if (strSh.sh_size == 0 || strSh.sh_size > (64u << 20) || sh.sh_size > (64u << 20)) continue;

            std::vector<char> strTab(strSh.sh_size);
            if (fseek(f, static_cast<long>(strSh.sh_offset), SEEK_SET) != 0 ||
                fread(strTab.data(), 1, strTab.size(), f) != strTab.size()) continue;

            size_t count = static_cast<size_t>(sh.sh_size / sizeof(Elf64_Sym));
            std::vector<Elf64_Sym> syms(count);
            if (fseek(f, static_cast<long>(sh.sh_offset), SEEK_SET) != 0 ||
                fread(syms.data(), sizeof(Elf64_Sym), count, f) != count) continue;

            for (const auto& s : syms) {
                if (s.st_name >= strTab.size() || s.st_value == 0) continue;
                recordIfWanted(strTab.data() + s.st_name, static_cast<uintptr_t>(s.st_value));
            }
        }
    } else if (ident[EI_CLASS] == ELFCLASS32) {
        Elf32_Ehdr eh{};
        if (fread(&eh, 1, sizeof(eh), f) != sizeof(eh) || eh.e_shoff == 0 || eh.e_shnum == 0 || eh.e_shnum > 4096) {
            fclose(f);
            return;
        }
        std::vector<Elf32_Shdr> shdrs(eh.e_shnum);
        if (fseek(f, static_cast<long>(eh.e_shoff), SEEK_SET) != 0 ||
            fread(shdrs.data(), sizeof(Elf32_Shdr), eh.e_shnum, f) != eh.e_shnum) {
            fclose(f);
            return;
        }
        for (const auto& sh : shdrs) {
            if ((sh.sh_type != SHT_DYNSYM && sh.sh_type != SHT_SYMTAB) ||
                sh.sh_entsize == 0 || sh.sh_link >= eh.e_shnum) continue;
            const auto& strSh = shdrs[sh.sh_link];
            if (strSh.sh_size == 0 || strSh.sh_size > (64u << 20) || sh.sh_size > (64u << 20)) continue;

            std::vector<char> strTab(strSh.sh_size);
            if (fseek(f, static_cast<long>(strSh.sh_offset), SEEK_SET) != 0 ||
                fread(strTab.data(), 1, strTab.size(), f) != strTab.size()) continue;

            size_t count = static_cast<size_t>(sh.sh_size / sizeof(Elf32_Sym));
            std::vector<Elf32_Sym> syms(count);
            if (fseek(f, static_cast<long>(sh.sh_offset), SEEK_SET) != 0 ||
                fread(syms.data(), sizeof(Elf32_Sym), count, f) != count) continue;

            for (const auto& s : syms) {
                if (s.st_name >= strTab.size() || s.st_value == 0) continue;
                recordIfWanted(strTab.data() + s.st_name, static_cast<uintptr_t>(s.st_value));
            }
        }
    }
    fclose(f);
}

inline bool VerifyGNamesAtAddr(pid_t pid, uintptr_t candidateAddr) {
    uintptr_t mgr = 0, arr = 0, names = 0;
    if (!Memory::Read(pid, candidateAddr, mgr) || !Memory::IsValidPtr(mgr)) return false;
    if (!Memory::Read(pid, mgr + 0x110, arr) || !Memory::IsValidPtr(arr)) return false;
    if (!Memory::Read(pid, arr, names) || !Memory::IsValidPtr(names)) return false;

    uintptr_t chunk0 = 0;
    if (!Memory::Read(pid, names, chunk0) || !Memory::IsValidPtr(chunk0)) return false;

    uintptr_t entry0 = 0, entry1 = 0;
    if (!Memory::Read(pid, chunk0, entry0) || !Memory::IsValidPtr(entry0)) return false;
    if (!Memory::Read(pid, chunk0 + sizeof(uintptr_t), entry1) || !Memory::IsValidPtr(entry1)) return false;

    char s0[16]{}, s1[24]{};
    if (!ReadMemBuf(pid, entry0 + 0x0C, s0, 8)) return false;
    if (strncmp(s0, "None", 4) != 0 || s0[4] != '\0') return false;
    if (!ReadMemBuf(pid, entry1 + 0x0C, s1, 16)) return false;
    return strncmp(s1, "ByteProperty", 12) == 0;
}

inline bool VerifyGObjectsAtAddr(pid_t pid, uintptr_t candidateAddr, int32_t& outCount) {
    uintptr_t objs = 0;
    int32_t maxElems = 0, numElems = 0;
    if (!Memory::Read(pid, candidateAddr + 0x10, objs) || !Memory::IsValidPtr(objs)) return false;
    if (!Memory::Read(pid, candidateAddr + 0x18, maxElems)) return false;
    if (!Memory::Read(pid, candidateAddr + 0x1C, numElems)) return false;
    if (numElems < 25000 || numElems > 700000 || maxElems < numElems || maxElems > 1200000) return false;

    // Validate first 3 non-null FUObjectItem entries (stride 0x18 on 64-bit, 0x10 on 32-bit)
    constexpr uintptr_t kItemStride = (sizeof(uintptr_t) == 8) ? 0x18 : 0x10;
    int validObjects = 0;
    for (int i = 0; i < 16 && validObjects < 3; ++i) {
        uintptr_t uobj = 0;
        if (!Memory::Read(pid, objs + static_cast<uintptr_t>(i) * kItemStride, uobj)) return false;
        if (uobj == 0) continue;
        if (!Memory::IsValidPtr(uobj)) return false;
        uintptr_t ucls = 0;
        int32_t fnameIdx = -1;
        if (!Memory::Read(pid, uobj + Offsets::UObjectClass, ucls) || !Memory::IsValidPtr(ucls)) return false;
        if (!Memory::Read(pid, uobj + Offsets::UObjectName, fnameIdx)) return false;
        if (fnameIdx < 0 || fnameIdx > 1000000) return false;
        ++validObjects;
    }
    if (validObjects < 3) return false;
    outCount = numElems;
    return true;
}

inline bool VerifyGEngineAtAddr(pid_t pid, uintptr_t candidateAddr) {
    uintptr_t eng = 0, vp = 0, world = 0, pLevel = 0;
    if (!Memory::Read(pid, candidateAddr, eng) || !Memory::IsValidPtr(eng)) return false;
    if (!Memory::Read(pid, eng + Offsets::GameViewport, vp) || !Memory::IsValidPtr(vp)) return false;
    if (!Memory::Read(pid, vp + Offsets::ViewportWorld, world) || !Memory::IsValidPtr(world)) return false;
    if (!Memory::Read(pid, world + Offsets::PersistentLevel, pLevel) || !Memory::IsValidPtr(pLevel)) return false;

    // Cross-check UWorld::Levels TArray validity
    uintptr_t lvlData = 0;
    int32_t lvlNum = 0, lvlMax = 0;
    if (!Memory::Read(pid, world + Offsets::UWorldLevels, lvlData) || !Memory::IsValidPtr(lvlData)) return false;
    if (!Memory::Read(pid, world + Offsets::UWorldLevels + sizeof(uintptr_t), lvlNum)) return false;
    if (!Memory::Read(pid, world + Offsets::UWorldLevels + sizeof(uintptr_t) + 4, lvlMax)) return false;
    return lvlNum >= 1 && lvlNum <= 512 && lvlMax >= lvlNum && lvlMax <= 1024;
}

inline int RunDumpOffsets(int requestedGameId, const std::string& requestedPkg, const std::string& outCfgPath = "") {
    printf("=== CRYONEX ROOT LIVE OFFSET & SYMBOL SCANNER ===\n");

    pid_t pid = -1;
    std::string detectedPkg;
    int detectedGameId = -1;

    if (!requestedPkg.empty()) {
        pid = Memory::FindPidByPackage(requestedPkg.c_str());
        detectedPkg = requestedPkg;
        if (requestedGameId >= 0 && requestedGameId < Offsets::GAME_COUNT) {
            detectedGameId = requestedGameId;
        } else {
            for (int i = 0; i < Offsets::GAME_COUNT; ++i) {
                if (strcmp(Offsets::PROFILES[i].packageName, requestedPkg.c_str()) == 0 ||
                    (i == Offsets::GAME_TW && requestedPkg == "com.rekoo.pubg")) {
                    detectedGameId = i;
                    break;
                }
            }
        }
    } else if (requestedGameId >= 0 && requestedGameId < Offsets::GAME_COUNT) {
        pid = Memory::FindPidByPackage(Offsets::PROFILES[requestedGameId].packageName);
        if (pid > 0) {
            detectedPkg = Offsets::PROFILES[requestedGameId].packageName;
            detectedGameId = requestedGameId;
        }
    }

    if (pid <= 0) {
        const char* allPkgs[] = {
            "com.tencent.ig",
            "com.tencent.igfit",
            "com.pubg.krmobile",
            "com.pubg.imobile",
            "com.vng.pubgmobile",
            "com.rekoo.pubgm",
            "com.rekoo.pubg",
            nullptr
        };
        for (int i = 0; allPkgs[i] != nullptr; ++i) {
            pid = Memory::FindPidByPackage(allPkgs[i]);
            if (pid > 0) {
                detectedPkg = allPkgs[i];
                if (i < Offsets::GAME_COUNT) detectedGameId = i;
                break;
            }
        }
    }
    if (pid <= 0) {
        pid = Memory::FindPidByModuleSameUid("libUE4.so");
        if (pid > 0) detectedPkg = "(same-uid container)";
    }

    if (pid <= 0) {
        printf("ERROR: No running target game process found.\n");
        printf("Launch the game first (Lobby or Training Ground), then tap DUMP OFFSETS again.\n");
        return 1;
    }

    ModuleMapInfo ue4{};
    if (!InspectModuleMaps(pid, "libUE4.so", ue4)) {
        printf("ERROR: Process PID=%d (%s) found, but libUE4.so is not mapped yet.\n",
               pid, detectedPkg.c_str());
        return 1;
    }

    bool permDenied = false;
    Memory::ProbeReadPermission(pid, ue4.base, permDenied);
    printf("Package : %s\n", detectedPkg.c_str());
    printf("PID     : %d\n", pid);
    printf("libUE4  : 0x%llX (span %.1f MB, %zu RW/BSS regions)\n",
           static_cast<unsigned long long>(ue4.base),
           static_cast<double>(ue4.end - ue4.base) / (1024.0 * 1024.0),
           ue4.rwSegments.size());
    printf("Path    : %s\n", ue4.path.c_str());
    if (permDenied) {
        printf("ERROR   : process_vm_readv EPERM (root access required)\n");
        return 1;
    }

    // 1. Check built-in profile offsets first
    uintptr_t foundGEngine = 0, foundGObjects = 0, foundGNames = 0;
    int32_t gobjCount = 0;
    if (detectedGameId >= 0 && detectedGameId < Offsets::GAME_COUNT &&
        Offsets::PROFILES[detectedGameId].supported) {
        const auto& p = Offsets::PROFILES[detectedGameId];
        if (p.gEngine && VerifyGEngineAtAddr(pid, ue4.base + p.gEngine)) foundGEngine = p.gEngine;
        if (p.gObjects && VerifyGObjectsAtAddr(pid, ue4.base + p.gObjects, gobjCount)) foundGObjects = p.gObjects;
        if (p.gNames && VerifyGNamesAtAddr(pid, ue4.base + p.gNames)) foundGNames = p.gNames;
    }

    // 2. Live-scan libUE4.so RW/BSS segments for any unverified/unknown globals (KR / BGMI / VN / TW / new patch)
    if (!foundGEngine || !foundGObjects || !foundGNames) {
        constexpr size_t kChunkBytes = 256u * 1024u;
        std::vector<uint8_t> buf(kChunkBytes);
        for (const auto& seg : ue4.rwSegments) {
            if (seg.end <= seg.start) continue;
            // Cap per-segment scan at 48 MB for speed
            uintptr_t segEnd = std::min<uintptr_t>(seg.end, seg.start + (48u << 20));
            for (uintptr_t addr = seg.start; addr < segEnd; addr += kChunkBytes) {
                size_t toRead = std::min<size_t>(kChunkBytes, static_cast<size_t>(segEnd - addr));
                if (!ReadMemBuf(pid, addr, buf.data(), toRead)) continue;

                for (size_t off = 0; off + 32 <= toRead; off += sizeof(uintptr_t)) {
                    uintptr_t curAddr = addr + off;
                    uintptr_t rva = curAddr - ue4.base;

                    if (!foundGObjects && off + 0x20 <= toRead) {
                        uintptr_t objs = 0;
                        int32_t maxE = 0, numE = 0;
                        memcpy(&objs, buf.data() + off + 0x10, sizeof(objs));
                        memcpy(&maxE, buf.data() + off + 0x18, sizeof(maxE));
                        memcpy(&numE, buf.data() + off + 0x1C, sizeof(numE));
                        if (Memory::IsValidPtr(objs) && numE >= 25000 && numE <= 700000 &&
                            maxE >= numE && maxE <= 1200000) {
                            if (VerifyGObjectsAtAddr(pid, curAddr, gobjCount)) {
                                foundGObjects = rva;
                            }
                        }
                    }

                    uintptr_t ptrVal = 0;
                    memcpy(&ptrVal, buf.data() + off, sizeof(ptrVal));
                    if (!Memory::IsValidPtr(ptrVal)) continue;

                    if (!foundGNames) {
                        if (VerifyGNamesAtAddr(pid, curAddr)) {
                            foundGNames = rva;
                        }
                    }
                    if (!foundGEngine) {
                        if (VerifyGEngineAtAddr(pid, curAddr)) {
                            foundGEngine = rva;
                        }
                    }
                    if (foundGEngine && foundGObjects && foundGNames) break;
                }
                if (foundGEngine && foundGObjects && foundGNames) break;
            }
            if (foundGEngine && foundGObjects && foundGNames) break;
        }
    }

    printf("\n--- UE 4.18.1 GLOBAL RVAs ---\n");
    printf("GEngine  = 0x%08llX %s\n", static_cast<unsigned long long>(foundGEngine), foundGEngine ? "(VERIFIED)" : "(NOT FOUND)");
    printf("GObjects = 0x%08llX %s", static_cast<unsigned long long>(foundGObjects), foundGObjects ? "(VERIFIED" : "(NOT FOUND)");
    if (foundGObjects) printf(", %d objects)\n", gobjCount); else printf("\n");
    printf("GNames   = 0x%08llX %s\n", static_cast<unsigned long long>(foundGNames), foundGNames ? "(VERIFIED)" : "(NOT FOUND)");

    if (foundGEngine || foundGObjects || foundGNames) {
        printf("\nOffsets.h line:\n");
        printf("{ GAME_ID, \"NAME\", \"%s\", 0x%08llX, 0x%08llX, 0x%08llX, true },\n",
               detectedPkg.c_str(),
               static_cast<unsigned long long>(foundGEngine),
               static_cast<unsigned long long>(foundGObjects),
               static_cast<unsigned long long>(foundGNames));
        printf("CX_OFFSET_PKG=%s\n", detectedPkg.c_str());
        printf("CX_OFFSET_GENGINE=0x%08llX\n", static_cast<unsigned long long>(foundGEngine));
        printf("CX_OFFSET_GOBJECTS=0x%08llX\n", static_cast<unsigned long long>(foundGObjects));
        printf("CX_OFFSET_GNAMES=0x%08llX\n", static_cast<unsigned long long>(foundGNames));
    }

    // Persist verified triple to app-private --offsets path (or legacy /data/local/tmp fallback) so daemon uses it immediately without rebuild
    if (foundGEngine && foundGObjects && foundGNames && !detectedPkg.empty() && detectedPkg[0] != '(') {
        const char* defaultCfgPath = "/data/local/tmp/cryonex_offsets.cfg";
        const std::string cfgPathStr = !outCfgPath.empty() ? outCfgPath : std::string(defaultCfgPath);
        const char* cfgPath = cfgPathStr.c_str();
        std::vector<std::string> keepLines;
        auto readExisting = [&](const char* p) {
            if (!p) return;
            if (FILE* rf = fopen(p, "r")) {
                char lb[512];
                std::string prefix = "pkg=" + detectedPkg + "|";
                while (fgets(lb, sizeof(lb), rf)) {
                    std::string s(lb);
                    while (!s.empty() && (s.back() == '\n' || s.back() == '\r')) s.pop_back();
                    if (!s.empty() && s.compare(0, prefix.size(), prefix) != 0) {
                        bool dup = false;
                        for (const auto& k : keepLines) {
                            if (k == s) { dup = true; break; }
                        }
                        if (!dup) keepLines.push_back(s);
                    }
                }
                fclose(rf);
            }
        };
        readExisting(cfgPath);
        if (cfgPathStr != defaultCfgPath) {
            readExisting(defaultCfgPath);
        }
        char entry[256];
        snprintf(entry, sizeof(entry), "pkg=%s|gengine=0x%08llX|gobjects=0x%08llX|gnames=0x%08llX",
                 detectedPkg.c_str(),
                 static_cast<unsigned long long>(foundGEngine),
                 static_cast<unsigned long long>(foundGObjects),
                 static_cast<unsigned long long>(foundGNames));
        keepLines.push_back(entry);
        if (FILE* wf = fopen(cfgPath, "w")) {
            for (const auto& l : keepLines) fprintf(wf, "%s\n", l.c_str());
            fclose(wf);
            bool mirroredUid = false;
            size_t slash = cfgPathStr.rfind('/');
            if (slash != std::string::npos && slash > 0 && cfgPathStr != defaultCfgPath) {
                std::string parentDir = cfgPathStr.substr(0, slash);
                struct stat dirSt{};
                if (stat(parentDir.c_str(), &dirSt) == 0 && dirSt.st_uid != 0) {
                    if (chown(cfgPath, dirSt.st_uid, dirSt.st_gid) == 0) {
                        chmod(cfgPath, 0600);
                        mirroredUid = true;
                    }
                }
            }
            if (!mirroredUid) {
                chmod(cfgPath, 0644);
            }
            if (cfgPathStr != defaultCfgPath) {
                unlink(defaultCfgPath);
            }
            printf("LOCAL_OVERRIDE_SAVED=%s\n", cfgPath);
        }
    }

    // 3. Scan ELF dynamic/debug symbol tables for Lua C API symbols (for Packet Shield RVA overrides)
    const std::vector<const char*> luaWanted = {
        "luaL_loadbufferx", "luaL_loadbuffer", "lua_pcallk", "lua_pcall",
        "lua_pushcclosure", "lua_tolstring", "lua_pushboolean", "lua_toboolean",
        "lua_gettop", "lua_settop"
    };
    const char* luaLibs[] = { "libUE4.so", "libslua.so", "libUnrealLua.so", "libtolua.so", "liblua.so", nullptr };

    printf("\n--- LUA C-API SYMBOLS (PACKET SHIELD) ---\n");
    bool anyLuaFound = false;
    for (int i = 0; luaLibs[i] != nullptr; ++i) {
        ModuleMapInfo mod{};
        if (i == 0) {
            mod = ue4;
        } else if (!InspectModuleMaps(pid, luaLibs[i], mod)) {
            continue;
        }
        std::vector<ElfSymHit> hits;
        ScanElfSymbols(mod.path, luaWanted, hits);
        if (!hits.empty()) {
            anyLuaFound = true;
            printf("# Module: %s (%s)\n", luaLibs[i], mod.path.c_str());
            for (const auto& h : hits) {
                std::string key = h.name;
                // Map luaL_loadbufferx -> rva_lua_loadbufferx etc.
                if (key == "luaL_loadbufferx") key = "rva_lua_loadbufferx";
                else if (key == "luaL_loadbuffer") key = "rva_lua_loadbuffer";
                else key = "rva_" + key;
                printf("%s=0x%llX\n", key.c_str(), static_cast<unsigned long long>(h.rva));
            }
        }
    }
    if (!anyLuaFound) {
#if defined(__aarch64__)
        // Stripped libUE4.so fallback: live ARM64 SLua::Loader string xref + lapi.c layout scan
        auto isBlOp = [](uint32_t w) { return (w & 0xFC000000u) == 0x94000000u; };
        auto blTgt = [](uintptr_t pc, uint32_t w) -> uintptr_t {
            int32_t imm = static_cast<int32_t>(w & 0x03FFFFFFu);
            if (imm & (1 << 25)) imm -= (1 << 26);
            return static_cast<uintptr_t>(static_cast<intptr_t>(pc) + (static_cast<intptr_t>(imm) << 2));
        };
        auto isRetOp = [](uint32_t w) { return w == 0xD65F03C0u; };
        auto isAdrpOp = [](uint32_t w) { return (w & 0x9F000000u) == 0x90000000u; };
        auto adrpPg = [](uintptr_t pc, uint32_t w) -> uintptr_t {
            int64_t imm = (static_cast<int64_t>((w >> 5) & 0x7FFFFu) << 2) | static_cast<int64_t>((w >> 29) & 0x3u);
            if (imm & (1LL << 20)) imm -= (1LL << 21);
            return static_cast<uintptr_t>(static_cast<int64_t>(pc & ~uintptr_t(0xFFF)) + (imm << 12));
        };
        auto isAdd12Op = [](uint32_t w) { return (w & 0xFFC00000u) == 0x91000000u; };

        static constexpr char kAnchor[] = "SLua::Loader luaL_loadbuffer";
        constexpr size_t kAnchorLen = sizeof(kAnchor) - 1;
        uintptr_t anchorVa = 0;
        std::vector<uint8_t> chunk(512u * 1024u);
        for (const auto& seg : ue4.roSegments) {
            for (uintptr_t a = seg.start; a < seg.end && !anchorVa; a += (chunk.size() - 64)) {
                size_t toRead = std::min<size_t>(chunk.size(), static_cast<size_t>(seg.end - a));
                if (!ReadMemBuf(pid, a, chunk.data(), toRead)) continue;
                for (size_t i = 0; i + kAnchorLen <= toRead; ++i) {
                    if (chunk[i] == static_cast<uint8_t>(kAnchor[0]) &&
                        memcmp(chunk.data() + i, kAnchor, kAnchorLen) == 0) {
                        anchorVa = a + i;
                        break;
                    }
                }
            }
            if (anchorVa) break;
        }
        uintptr_t xrefVa = 0;
        if (anchorVa) {
            uintptr_t tgtPage = anchorVa & ~uintptr_t(0xFFF);
            uint32_t tgtOff = static_cast<uint32_t>(anchorVa & 0xFFFu);
            for (const auto& seg : ue4.rxSegments) {
                for (uintptr_t a = seg.start; a < seg.end && !xrefVa; a += (chunk.size() - 32)) {
                    size_t toRead = std::min<size_t>(chunk.size(), static_cast<size_t>(seg.end - a));
                    if (toRead < 24 || !ReadMemBuf(pid, a, chunk.data(), toRead)) continue;
                    const uint32_t* insns = reinterpret_cast<const uint32_t*>(chunk.data());
                    size_t n = toRead / 4;
                    for (size_t i = 0; i + 6 < n; ++i) {
                        uint32_t w = insns[i];
                        if (!isAdrpOp(w)) continue;
                        uintptr_t pc = a + i * 4;
                        if (adrpPg(pc, w) != tgtPage) continue;
                        uint32_t rd = w & 0x1Fu;
                        for (size_t j = 1; j <= 5; ++j) {
                            uint32_t w2 = insns[i + j];
                            if (isAdd12Op(w2) && ((w2 >> 5) & 0x1Fu) == rd && ((w2 >> 10) & 0xFFFu) == tgtOff) {
                                xrefVa = pc;
                                break;
                            }
                        }
                        if (xrefVa) break;
                    }
                }
                if (xrefVa) break;
            }
        }
        if (xrefVa) {
            uint32_t win[32]{};
            uintptr_t winBase = xrefVa - 48;
            if (ReadMemBuf(pid, winBase, win, sizeof(win))) {
                uintptr_t loadbufx = 0, tolstr = 0, luaload = 0;
                for (int back = 1; back <= 12; ++back) {
                    int idx = 12 - back;
                    if (isBlOp(win[idx])) { loadbufx = blTgt(winBase + idx * 4, win[idx]); break; }
                }
                int blAfter = 0;
                for (int fwd = 1; fwd <= 18; ++fwd) {
                    int idx = 12 + fwd;
                    if (isBlOp(win[idx])) {
                        if (++blAfter == 2) { tolstr = blTgt(winBase + idx * 4, win[idx]); break; }
                    }
                }
                if (loadbufx) {
                    uint32_t lbuf[40]{};
                    if (ReadMemBuf(pid, loadbufx, lbuf, sizeof(lbuf))) {
                        for (int i = 0; i < 40; ++i) {
                            if (isBlOp(lbuf[i])) { luaload = blTgt(loadbufx + i * 4, lbuf[i]); break; }
                            if (isRetOp(lbuf[i])) break;
                        }
                    }
                }
                if (loadbufx && tolstr && luaload > tolstr && (luaload - tolstr) < 0x10000) {
                    uintptr_t lapiStart = (tolstr > 0x1400) ? (tolstr - 0x1400) : tolstr;
                    uintptr_t lapiEnd = luaload + 0x200;
                    size_t lapiBytes = static_cast<size_t>(lapiEnd - lapiStart);
                    std::vector<uint32_t> lapiBuf(lapiBytes / 4);
                    if (ReadMemBuf(pid, lapiStart, lapiBuf.data(), lapiBuf.size() * 4)) {
                        std::vector<std::pair<uintptr_t, uintptr_t>> fns;
                        size_t curIdx = 0;
                        while (curIdx < lapiBuf.size() && !isRetOp(lapiBuf[curIdx])) ++curIdx;
                        if (curIdx < lapiBuf.size()) ++curIdx;
                        while (curIdx < lapiBuf.size() && (lapiBuf[curIdx] == 0xD503201Fu || lapiBuf[curIdx] == 0)) ++curIdx;
                        size_t fnStartIdx = curIdx;
                        for (size_t i = curIdx; i < lapiBuf.size(); ++i) {
                            if (isRetOp(lapiBuf[i])) {
                                fns.emplace_back(lapiStart + fnStartIdx * 4, lapiStart + (i + 1) * 4);
                                size_t nxt = i + 1;
                                while (nxt < lapiBuf.size() && (lapiBuf[nxt] == 0xD503201Fu || lapiBuf[nxt] == 0)) ++nxt;
                                fnStartIdx = nxt;
                            }
                        }
                        int idxT = -1, idxL = -1;
                        for (int i = 0; i < static_cast<int>(fns.size()); ++i) {
                            if (fns[i].first == tolstr) idxT = i;
                            if (fns[i].first == luaload) idxL = i;
                        }
                        if (idxT >= 1 && idxL > idxT + 1) {
                            uintptr_t tobool = fns[idxT - 1].first;
                            uintptr_t pcallk = fns[idxL - 1].first;
                            uintptr_t pushcc = 0, pushbool = 0, gettop = 0, settop = 0;
                            for (int i = idxT + 1; i < idxL; ++i) {
                                size_t sz = static_cast<size_t>(fns[i].second - fns[i].first);
                                if (sz < 140 || sz > 640) continue;
                                size_t sIdx = (fns[i].first - lapiStart) / 4;
                                size_t eIdx = (fns[i].second - lapiStart) / 4;
                                for (size_t k = sIdx; k < eIdx; ++k) {
                                    if ((lapiBuf[k] & 0xFFFFFFE0u) == 0x528002C0u) {
                                        pushcc = fns[i].first;
                                        if (i + 1 < idxL) pushbool = fns[i + 1].first;
                                        break;
                                    }
                                }
                                if (pushcc) break;
                            }
                            for (int i = 0; i < idxT; ++i) {
                                size_t sz = static_cast<size_t>(fns[i].second - fns[i].first);
                                if (sz < 16 || sz > 112) continue;
                                size_t sIdx = (fns[i].first - lapiStart) / 4;
                                size_t eIdx = (fns[i].second - lapiStart) / 4;
                                bool hasBl = false, hasAdd10 = false, hasAsr4 = false;
                                for (size_t k = sIdx; k < eIdx; ++k) {
                                    if (isBlOp(lapiBuf[k])) hasBl = true;
                                    if ((lapiBuf[k] & 0xFFFFFC00u) == 0x91004000u) hasAdd10 = true;
                                    if ((lapiBuf[k] & 0xFFFFFC00u) == 0x9344FC00u) hasAsr4 = true;
                                }
                                if (!hasBl && hasAdd10 && hasAsr4) {
                                    gettop = fns[i].first;
                                    if (i + 1 < idxT) settop = fns[i + 1].first;
                                    break;
                                }
                            }
                            if (pcallk && pushcc && pushbool && gettop && settop) {
                                anyLuaFound = true;
                                printf("# Auto-resolved stripped Lua 5.3.4 in libUE4.so:\n");
                                printf("rva_lua_loadbufferx=0x%llX\n", static_cast<unsigned long long>(loadbufx - ue4.base));
                                printf("rva_lua_pcallk=0x%llX\n", static_cast<unsigned long long>(pcallk - ue4.base));
                                printf("rva_lua_pushcclosure=0x%llX\n", static_cast<unsigned long long>(pushcc - ue4.base));
                                printf("rva_lua_tolstring=0x%llX\n", static_cast<unsigned long long>(tolstr - ue4.base));
                                printf("rva_lua_pushboolean=0x%llX\n", static_cast<unsigned long long>(pushbool - ue4.base));
                                printf("rva_lua_toboolean=0x%llX\n", static_cast<unsigned long long>(tobool - ue4.base));
                                printf("rva_lua_gettop=0x%llX\n", static_cast<unsigned long long>(gettop - ue4.base));
                                printf("rva_lua_settop=0x%llX\n", static_cast<unsigned long long>(settop - ue4.base));
                            }
                        }
                    }
                }
            }
        }
#endif
    }
    if (!anyLuaFound) {
        printf("Lua symbols are stripped in loaded libraries (supply manual IDA RVAs in PACKET RULES -> Options/RVA).\n");
    }

    return 0;
}

} // namespace OffsetDumper
