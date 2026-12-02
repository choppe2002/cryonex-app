#include "Offsets.h"
#include "Memory.h"
#include "Math.h"
#include "Protocol.h"
#include "TouchAim.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/socket.h>
#include <unistd.h>
#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <unordered_set>
#include <vector>

static void LogMsg(const char* msg) {
    FILE* f = fopen("/storage/emulated/0/Cryonex_log.txt", "a");
    if (!f) return;
    time_t now = time(nullptr);
    char ts[32];
    strftime(ts, sizeof(ts), "%Y-%m-%d %H:%M:%S", localtime(&now));
    fprintf(f, "[%s] %s\n", ts, msg);
    fclose(f);
}

static bool SendAll(int fd, const void* buf, size_t len) {
    const uint8_t* p = static_cast<const uint8_t*>(buf);
    while (len > 0) {
        ssize_t n = send(fd, p, len, MSG_NOSIGNAL);
        if (n <= 0) return false;
        p += n;
        len -= static_cast<size_t>(n);
    }
    return true;
}

static bool ReadBytes(pid_t pid, uintptr_t addr, void* out, size_t size) {
    if (!Memory::IsValidPtr(addr) || size == 0) return false;
    struct iovec local  = { out, size };
    struct iovec remote = { reinterpret_cast<void*>(addr), size };
    return process_vm_readv(pid, &local, 1, &remote, 1, 0) == static_cast<ssize_t>(size);
}

static uintptr_t ResolveGNames(pid_t pid, uintptr_t ue4) {
    uintptr_t mgr = 0, arr = 0, names = 0;
    if (!Memory::Read(pid, ue4 + Offsets::GNames, mgr)) return 0;
    if (!Memory::Read(pid, mgr + 272, arr)) return 0;
    if (!Memory::Read(pid, arr, names)) return 0;
    return Memory::IsValidPtr(names) ? names : 0;
}

static std::string GetFName(pid_t pid, uintptr_t gNames, int32_t idx) {
    if (!gNames || idx < 0 || idx > 2000000) return "";
    int32_t chunkIdx = idx / 0x4000;
    int32_t inChunk  = idx % 0x4000;
    uintptr_t chunk = 0, entry = 0;
    if (!Memory::Read(pid, gNames + static_cast<uintptr_t>(chunkIdx) * 8, chunk)) return "";
    if (!Memory::Read(pid, chunk + static_cast<uintptr_t>(inChunk) * 8, entry)) return "";
    char nameBuf[64]{};
    if (!ReadBytes(pid, entry + 0x0C, nameBuf, sizeof(nameBuf) - 1)) return "";
    nameBuf[sizeof(nameBuf) - 1] = '\0';
    return std::string(nameBuf);
}

// Read UE4 UTF-16 FString (TArray<char16_t>) into ASCII/UTF-8 buffer
static void ReadFString(pid_t pid, uintptr_t fstrAddr, char* out, size_t maxLen) {
    out[0] = '\0';
    uintptr_t dataPtr = 0;
    int32_t len = 0;
    if (!Memory::Read(pid, fstrAddr, dataPtr) || !Memory::Read(pid, fstrAddr + 8, len)) return;
    if (!Memory::IsValidPtr(dataPtr) || len <= 0 || len > 64) return;
    char16_t wbuf[64]{};
    int32_t toRead = (len < 63) ? len : 63;
    if (!ReadBytes(pid, dataPtr, wbuf, static_cast<size_t>(toRead) * 2)) return;
    size_t pos = 0;
    for (int32_t i = 0; i < toRead && pos + 1 < maxLen; ++i) {
        char16_t ch = wbuf[i];
        if (ch == 0) break;
        out[pos++] = (ch >= 32 && ch < 127) ? static_cast<char>(ch) : '?';
    }
    out[pos] = '\0';
}

struct CachedWorldObj {
    uintptr_t addr;
    uint8_t category;
    char label[19];
};

static bool ClassifyWorldObject(const std::string& nm, uint8_t& outCat, char outLabel[19]) {
    // Vehicles
    if (nm.find("VH_") != std::string::npos || nm.find("Vehicle_") != std::string::npos
        || nm.find("Mirado_") != std::string::npos || nm.find("Rony_") != std::string::npos
        || nm.find("LadaNiva_") != std::string::npos || nm.find("AquaRail_") != std::string::npos
        || nm.find("PickUp_02") != std::string::npos) {
        outCat = 4;
        struct VEntry { const char* key; const char* label; };
        static constexpr VEntry kVehicles[] = {
            {"UAZ", "UAZ"}, {"Dacia", "Dacia"}, {"Buggy", "Buggy"},
            {"Motorcycle", "Bike"}, {"Bike", "Bike"}, {"BRDM", "BRDM"},
            {"Coupe", "Coupe"}, {"Mirado", "Mirado"}, {"Rony", "Rony"},
            {"PickUp", "Pickup"}, {"Tuk", "Tukshai"}, {"Monster", "Monster"},
            {"Snowmobile", "Snowmobile"}, {"Scooter", "Scooter"},
            {"PG117", "Boat"}, {"AquaRail", "Aquarail"}, {"Glider", "Glider"},
        };
        const char* chosen = "Vehicle";
        for (const auto& v : kVehicles) {
            if (nm.find(v.key) != std::string::npos) { chosen = v.label; break; }
        }
        strncpy(outLabel, chosen, 18);
        outLabel[18] = '\0';
        return true;
    }
    // Loot / Pickups (includes _Wrapper_C ground weapons!)
    if (nm.find("PickUp_") != std::string::npos || nm.find("Pickup_") != std::string::npos
        || nm.find("_Wrapper_C") != std::string::npos || nm.find("_Pickup_C") != std::string::npos
        || nm.find("AirDropBox") != std::string::npos || nm.find("PlayerDeadInventoryBox") != std::string::npos) {
        struct LEntry { const char* key; uint8_t cat; const char* label; };
        static constexpr LEntry kLoot[] = {
            {"AWM", 1, "AWM"}, {"M24", 1, "M24"}, {"Kar98", 1, "Kar98k"},
            {"AMR", 1, "AMR"}, {"Mk14", 1, "Mk14"}, {"Groza", 1, "Groza"},
            {"P90", 1, "P90"}, {"AUG", 1, "AUG"}, {"FAMAS", 1, "FAMAS"},
            {"MG3", 1, "MG3"}, {"Flare", 1, "Flare Gun"},
            {"M416", 0, "M416"}, {"AKM", 0, "AKM"}, {"M762", 0, "M762"},
            {"SCAR", 0, "SCAR-L"}, {"ACE32", 0, "ACE32"}, {"HoneyBadger", 0, "HoneyBadger"},
            {"M16A4", 0, "M16A4"}, {"Mk47", 0, "Mk47"}, {"G36C", 0, "G36C"},
            {"QBZ", 0, "QBZ"}, {"UMP", 0, "UMP45"}, {"Vector", 0, "Vector"},
            {"UZI", 0, "UZI"}, {"Thompson", 0, "Thompson"}, {"PP19", 0, "PP-19"},
            {"MP5K", 0, "MP5K"}, {"SKS", 0, "SKS"}, {"Mini14", 0, "Mini14"},
            {"SLR", 0, "SLR"}, {"QBU", 0, "QBU"}, {"VSS", 0, "VSS"},
            {"DP28", 0, "DP-28"}, {"M249", 0, "M249"}, {"DBS", 0, "DBS"}, {"S12K", 0, "S12K"},
            {"FirstAid", 2, "First Aid"}, {"MedKit", 2, "MedKit"}, {"Firstaidbox", 2, "MedKit"},
            {"Painkiller", 2, "Painkiller"}, {"Pills", 2, "Painkiller"},
            {"EnergyDrink", 2, "Energy Drink"}, {"Drink", 2, "Energy Drink"},
            {"Adrenaline", 2, "Adrenaline"}, {"Injection", 2, "Adrenaline"},
            {"Bandage", 2, "Bandage"},
            {"Ghillie", 1, "Ghillie Suit"}, {"Ammo_Flare", 1, "Flare Ammo"},
            {"Helmet_Lv3", 3, "Helmet Lv3"}, {"Helmets_Lv3", 3, "Helmet Lv3"},
            {"Helmet_Lv2", 3, "Helmet Lv2"}, {"Helmet_Lv1", 3, "Helmet Lv1"},
            {"Armor_Lv3", 3, "Vest Lv3"}, {"Armor_Lv2", 3, "Vest Lv2"}, {"Armor_Lv1", 3, "Vest Lv1"},
            {"Bag_Lv3", 3, "Bag Lv3"}, {"Bag_Lv2", 3, "Bag Lv2"}, {"Bag_Lv1", 3, "Bag Lv1"},
            {"8x", 3, "8x Scope"}, {"6x", 3, "6x Scope"}, {"4x", 3, "4x Scope"},
            {"3x", 3, "3x Scope"}, {"2x", 3, "2x Scope"},
            {"RedDot", 3, "Red Dot"}, {"Holo", 3, "Holo"},
            {"Ammo_762mm", 0, "7.62mm"}, {"Ammo_556mm", 0, "5.56mm"},
            {"Ammo_9mm", 0, "9mm"}, {"Ammo_45ACP", 0, ".45 ACP"},
            {"Ammo_300Magnum", 1, ".300 Mag"}, {"Ammo_12Guage", 0, "12 Gauge"},
            {"Large_EQ", 3, "Ext. QD Mag"}, {"Large_E", 3, "Ext. Mag"},
            {"Sniper_EQ", 3, "SR Ext. QD"}, {"Sniper_E", 3, "SR Ext. Mag"},
            {"Suppressor", 3, "Suppressor"}, {"Compensator", 3, "Compensator"},
            {"Vertical", 3, "Vertical Grip"}, {"Angled", 3, "Angled Grip"},
            {"HalfGrip", 3, "Half Grip"}, {"ThumbGrip", 3, "Thumb Grip"},
            {"Stock", 3, "Tact. Stock"}, {"CheekPad", 3, "Cheek Pad"},
        };
        for (const auto& l : kLoot) {
            if (nm.find(l.key) != std::string::npos) {
                outCat = l.cat;
                strncpy(outLabel, l.label, 18);
                outLabel[18] = '\0';
                return true;
            }
        }
    }
    // Grenades / Throwables
    if (nm.find("ProjGrenade") != std::string::npos || nm.find("Grenade_Shoulei") != std::string::npos) {
        outCat = 5; strncpy(outLabel, "FRAG", 18); return true;
    }
    if (nm.find("ProjBurn") != std::string::npos || nm.find("Grenade_Burn") != std::string::npos) {
        outCat = 5; strncpy(outLabel, "MOLOTOV", 18); return true;
    }
    if (nm.find("ProjSmoke") != std::string::npos || nm.find("Grenade_Smoke") != std::string::npos) {
        outCat = 5; strncpy(outLabel, "SMOKE", 18); return true;
    }
    if (nm.find("ProjStun") != std::string::npos || nm.find("Grenade_Stun") != std::string::npos) {
        outCat = 5; strncpy(outLabel, "STUN", 18); return true;
    }
    return false;
}

struct SharedState {
    std::mutex mtx;
    pid_t pid = -1;
    uintptr_t ue4 = 0;
    uintptr_t activeCam = 0;
    uint32_t worldGen = 0;
    std::vector<uintptr_t> players;
    std::vector<CachedWorldObj> vehicles;
    std::vector<CachedWorldObj> items;
    std::vector<CachedWorldObj> grenades;
    uint32_t status = Proto::STATUS_GAME_NOT_FOUND;
};

static SharedState gState;
static std::atomic<bool> gRunning{true};
static TouchAim gTouchAim;
// Set true to enable /dev/input/event* touch aim (uncalibrated sensitivity)
static constexpr bool kEnableTouchAim = false;
static constexpr float kTouchAimFovPx = 140.0f;
static constexpr float kTouchAimSmooth = 6.0f;

static void ScannerThread() {
    std::vector<uint8_t> chunkBuf(4096 * 24);
    std::unordered_set<uintptr_t> camClasses;
    std::unordered_set<uintptr_t> playerClasses;
    std::unordered_map<uintptr_t, CachedWorldObj> worldClassInfo;
    pid_t pid = -1;
    uintptr_t ue4 = 0;
    uintptr_t gNames = 0;
    uintptr_t lastWorld = 0;
    bool classesResolved = false;

    while (gRunning.load()) {
        pid_t newPid = Memory::FindPidByPackage(Offsets::TARGET_PACKAGE);
        if (newPid != pid) {
            pid = newPid;
            ue4 = (pid > 0) ? Memory::GetModuleBase(pid, "libUE4.so") : 0;
            gNames = 0;
            lastWorld = 0;
            classesResolved = false;
            camClasses.clear();
            playerClasses.clear();
            worldClassInfo.clear();
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.pid = pid;
            gState.ue4 = ue4;
            gState.activeCam = 0;
            gState.players.clear();
            gState.vehicles.clear();
            gState.items.clear();
            gState.status = (pid <= 0) ? Proto::STATUS_GAME_NOT_FOUND : Proto::STATUS_UE4_NOT_FOUND;
        }

        if (pid <= 0 || !ue4) {
            usleep(400000);
            continue;
        }

        uintptr_t gEngine = 0, viewport = 0, uWorld = 0, pLevel = 0;
        if (Memory::Read(pid, ue4 + Offsets::GEngine, gEngine) &&
            Memory::Read(pid, gEngine + Offsets::GameViewport, viewport) &&
            Memory::Read(pid, viewport + Offsets::ViewportWorld, uWorld)) {
            Memory::Read(pid, uWorld + Offsets::PersistentLevel, pLevel);
            if (uWorld != lastWorld) {
                lastWorld = uWorld;
                classesResolved = false;
                std::lock_guard<std::mutex> lk(gState.mtx);
                gState.worldGen++;
                gState.activeCam = 0;
                gState.players.clear();
                gState.vehicles.clear();
                gState.items.clear();
            }
        }

        uintptr_t gObjPtr = 0;
        int32_t gObjNum = 0;
        if (!Memory::Read(pid, ue4 + Offsets::GObjects + 0x10, gObjPtr) ||
            !Memory::Read(pid, ue4 + Offsets::GObjects + 0x1C, gObjNum) ||
            !Memory::IsValidPtr(gObjPtr) || gObjNum <= 0 || gObjNum >= 600000) {
            usleep(300000);
            continue;
        }

        if (!classesResolved || camClasses.empty() || playerClasses.empty()) {
            if (!gNames) gNames = ResolveGNames(pid, ue4);
            if (gNames) {
                for (int32_t base = 0; base < gObjNum; base += 4096) {
                    int32_t n = (gObjNum - base < 4096) ? (gObjNum - base) : 4096;
                    if (!ReadBytes(pid, gObjPtr + static_cast<uintptr_t>(base) * 24, chunkBuf.data(), static_cast<size_t>(n) * 24)) continue;
                    for (int32_t i = 0; i < n; ++i) {
                        uintptr_t obj = 0;
                        memcpy(&obj, chunkBuf.data() + static_cast<size_t>(i) * 24, sizeof(uintptr_t));
                        if (!Memory::IsValidPtr(obj)) continue;
                        int32_t nameIdx = 0, nameNum = 0;
                        if (!Memory::Read(pid, obj + Offsets::UObjectName, nameIdx)) continue;
                        if (!Memory::Read(pid, obj + Offsets::UObjectName + 4, nameNum) || nameNum != 0) continue;
                        std::string nm = GetFName(pid, gNames, nameIdx);
                        if (nm.empty() || nm.rfind("Default__", 0) == 0) continue;
                        if (nm.find("CameraManager") != std::string::npos) {
                            camClasses.insert(obj);
                        } else if (nm.find("PlayerPawn") != std::string::npos ||
                                   nm.find("PlayerCharacter") != std::string::npos ||
                                   nm.find("AIPlayer") != std::string::npos) {
                            playerClasses.insert(obj);
                        } else {
                            CachedWorldObj info{};
                            if (ClassifyWorldObject(nm, info.category, info.label)) {
                                worldClassInfo[obj] = info;
                            }
                        }
                    }
                }
                classesResolved = (!camClasses.empty() && !playerClasses.empty());
            }
        }

        uintptr_t bestCam = 0;
        float bestTs = -1.0f;
        std::vector<uintptr_t> freshPlayers;
        std::vector<CachedWorldObj> freshVehicles;
        std::vector<CachedWorldObj> freshItems;
        std::vector<CachedWorldObj> freshGrenades;
        freshPlayers.reserve(128);
        freshVehicles.reserve(32);
        freshItems.reserve(64);

        for (int32_t base = 0; base < gObjNum; base += 4096) {
            int32_t n = (gObjNum - base < 4096) ? (gObjNum - base) : 4096;
            if (!ReadBytes(pid, gObjPtr + static_cast<uintptr_t>(base) * 24, chunkBuf.data(), static_cast<size_t>(n) * 24)) continue;
            for (int32_t i = 0; i < n; ++i) {
                uintptr_t obj = 0;
                memcpy(&obj, chunkBuf.data() + static_cast<size_t>(i) * 24, sizeof(uintptr_t));
                if (!Memory::IsValidPtr(obj)) continue;
                uintptr_t cls = 0;
                if (!Memory::Read(pid, obj + Offsets::UObjectClass, cls)) continue;

                if (camClasses.count(cls)) {
                    uintptr_t outer = 0;
                    if (pLevel && (!Memory::Read(pid, obj + Offsets::UObjectOuter, outer) || outer != pLevel)) continue;
                    float ts = 0.0f;
                    MinimalViewInfo tmp{};
                    if (Memory::Read(pid, obj + Offsets::CameraCacheTimeStamp, ts) &&
                        std::isfinite(ts) && ts > bestTs && ts > 0.1f &&
                        Memory::Read(pid, obj + Offsets::CameraCachePOV, tmp) &&
                        IsFiniteVec3(tmp.location) && std::isfinite(tmp.fov) &&
                        tmp.fov >= 20.0f && tmp.fov <= 140.0f &&
                        (tmp.location.x != 0.0f || tmp.location.y != 0.0f)) {
                        bestTs = ts;
                        bestCam = obj;
                    }
                } else if (playerClasses.count(cls)) {
                    uint8_t dead = 0;
                    if (Memory::Read(pid, obj + Offsets::bDead, dead) && ((dead & 1) == 0)) {
                        freshPlayers.push_back(obj);
                    }
                } else {
                    auto it = worldClassInfo.find(cls);
                    if (it != worldClassInfo.end()) {
                        CachedWorldObj w = it->second;
                        w.addr = obj;
                        if (w.category == 4 && freshVehicles.size() < Proto::MAX_VEHICLES) {
                            freshVehicles.push_back(w);
                        } else if (w.category == 5 && freshGrenades.size() < Proto::MAX_GRENADES) {
                            freshGrenades.push_back(w);
                        } else if (w.category < 4 && freshItems.size() < Proto::MAX_ITEMS) {
                            freshItems.push_back(w);
                        }
                    }
                }
            }
        }

        {
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.pid = pid;
            gState.ue4 = ue4;
            if (bestCam) gState.activeCam = bestCam;
            gState.players = std::move(freshPlayers);
            gState.vehicles = std::move(freshVehicles);
            gState.items = std::move(freshItems);
            gState.grenades = std::move(freshGrenades);
            static bool sWorldLogged = false;
            if (!sWorldLogged && !worldClassInfo.empty()) {
                sWorldLogged = true;
                FILE* cf = fopen("/storage/emulated/0/Cryonex_classes.txt", "w");
                if (cf) {
                    for (const auto& kv : worldClassInfo) {
                        fprintf(cf, "cat=%u label=%s\n", (unsigned)kv.second.category, kv.second.label);
                    }
                    fclose(cf);
                }
                char wBuf[128]{};
                snprintf(wBuf, sizeof(wBuf), "SCAN World: vehicles=%zu items=%zu grenades=%zu",
                         gState.vehicles.size(), gState.items.size(), gState.grenades.size());
                LogMsg(wBuf);
            }
            gState.status = gState.activeCam ? Proto::STATUS_OK : Proto::STATUS_VMATRIX_INVALID;
        }

        usleep(1200000);
    }
}

int main(int argc, char** argv) {
    float screenW = 2400.0f;
    float screenH = 1080.0f;
    if (argc >= 3) {
        screenW = static_cast<float>(atof(argv[1]));
        screenH = static_cast<float>(atof(argv[2]));
    }

    LogMsg("Cryonex sock64 V1.2 (Players + Names + Loot + Vehicles) starting...");

    int srv = socket(AF_INET, SOCK_STREAM, 0);
    if (srv < 0) return 1;
    int opt = 1;
    setsockopt(srv, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = htons(Proto::PORT);

    if (bind(srv, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0 || listen(srv, 2) < 0) {
        close(srv);
        return 1;
    }

    std::thread scanner(ScannerThread);
    scanner.detach();

    while (true) {
        int client = accept(srv, nullptr, nullptr);
        if (client < 0) continue;
        int nodelay = 1;
        setsockopt(client, IPPROTO_TCP, TCP_NODELAY, &nodelay, sizeof(nodelay));

        struct TrackCache {
            Vec3 pos{};
            float hp = 100.0f;
            float halfH = 88.0f;
            int32_t team = -1;
            uint8_t isBot = 0;
            uint8_t isKnocked = 0;
            bool nameLoaded = false;
            char name[22]{};
            int missCount = 0;
        };
        std::unordered_map<uintptr_t, TrackCache> trackMap;

        Proto::FramePacket pkt{};
        std::vector<uintptr_t> localPlayers;
        std::vector<CachedWorldObj> localVehicles;
        std::vector<CachedWorldObj> localItems;
        std::vector<CachedWorldObj> localGrenades;
        int32_t localTeamID = -1;
        uint32_t lastWorldGen = 0;

        while (true) {
            memset(&pkt, 0, sizeof(pkt));
            pkt.magic = Proto::MAGIC;

            pid_t pid = -1;
            uintptr_t activeCam = 0;
            uint32_t status = Proto::STATUS_GAME_NOT_FOUND;
            uint32_t worldGen = 0;
            {
                std::lock_guard<std::mutex> lk(gState.mtx);
                pid = gState.pid;
                activeCam = gState.activeCam;
                status = gState.status;
                worldGen = gState.worldGen;
                localPlayers = gState.players;
                localVehicles = gState.vehicles;
                localItems = gState.items;
                localGrenades = gState.grenades;
            }
            if (worldGen != lastWorldGen) {
                lastWorldGen = worldGen;
                localTeamID = -1;
                trackMap.clear();
            }

            if (pid <= 0 || !activeCam) {
                pkt.status = status;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(50000);
                continue;
            }

            MinimalViewInfo pov{};
            if (!Memory::Read(pid, activeCam + Offsets::CameraCachePOV, pov) ||
                !IsFiniteVec3(pov.location) || !std::isfinite(pov.fov) ||
                pov.fov < 20.0f || pov.fov > 140.0f) {
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(30000);
                continue;
            }

            for (uintptr_t actor : localPlayers) {
                uintptr_t root = 0;
                Vec3 pos{};
                if (!Memory::Read(pid, actor + Offsets::RootComponent, root)) continue;
                if (!Memory::Read(pid, root + Offsets::RelativeLocation, pos)) continue;
                if (DistMeters(pov.location, pos) < 8.0f) {
                    int32_t tid = -1;
                    if (Memory::Read(pid, actor + Offsets::TeamID, tid) && tid > 0 && tid < 1000) {
                        localTeamID = tid;
                    }
                    break;
                }
            }

            // 1. Players
            uint32_t outIdx = 0;
            for (uintptr_t actor : localPlayers) {
                if (outIdx >= Proto::MAX_PLAYERS) break;
                auto& tr = trackMap[actor];

                uint8_t dead = 0;
                if (Memory::Read(pid, actor + Offsets::bDead, dead) && ((dead & 1) != 0)) {
                    tr.missCount = 10;
                    continue;
                }

                float hp = 0.0f;
                bool okHp = Memory::Read(pid, actor + Offsets::Health, hp) && std::isfinite(hp) && hp >= 0.0f && hp <= 200.0f;
                uintptr_t root = 0;
                Vec3 pos{};
                bool okPos = Memory::Read(pid, actor + Offsets::RootComponent, root) &&
                             Memory::Read(pid, root + Offsets::RelativeLocation, pos) &&
                             IsFiniteVec3(pos);

                if (okHp && okPos) {
                    tr.pos = pos;
                    tr.hp = hp;
                    tr.isKnocked = (hp <= 0.1f) ? 1 : 0;
                    tr.missCount = 0;
                    int32_t team = -1;
                    if (Memory::Read(pid, actor + Offsets::TeamID, team)) tr.team = team;
                    uint8_t isBot = 0;
                    if (Memory::Read(pid, actor + Offsets::bIsAI, isBot)) tr.isBot = isBot;
                    if (!tr.nameLoaded) {
                        ReadFString(pid, actor + Offsets::PlayerName, tr.name, sizeof(tr.name));
                        tr.nameLoaded = true;
                    }
                    uintptr_t capsule = 0;
                    float capH = 0.0f;
                    if (Memory::Read(pid, actor + Offsets::CapsuleComponent, capsule) &&
                        Memory::Read(pid, capsule + Offsets::CapsuleHalfHeight, capH) &&
                        std::isfinite(capH) && capH >= 25.0f && capH <= 110.0f) {
                        tr.halfH = capH;
                    }
                } else {
                    tr.missCount++;
                    if (tr.missCount > 3) continue;
                    pos = tr.pos;
                    hp = tr.hp;
                }

                if (localTeamID > 0 && tr.team == localTeamID) continue;

                float dist = DistMeters(pov.location, pos);
                if (dist < 4.0f || dist > 500.0f) continue;

                Vec2 headScr{}, footScr{};
                Vec3 headPos = { pos.x, pos.y, pos.z + tr.halfH };
                Vec3 footPos = { pos.x, pos.y, pos.z - tr.halfH };
                if (!WorldToScreenPOV(headPos, pov, screenW, screenH, headScr)) continue;
                if (!WorldToScreenPOV(footPos, pov, screenW, screenH, footScr)) continue;

                float boxH = footScr.y - headScr.y;
                if (boxH < 6.0f || boxH > screenH) continue;

                Proto::PlayerData& p = pkt.players[outIdx++];
                p.x = headScr.x;
                p.y = headScr.y;
                p.h = boxH;
                p.health = hp;
                p.dist = dist;
                p.team = tr.team;
                p.isBot = tr.isBot;
                p.isKnocked = tr.isKnocked;
                memcpy(p.name, tr.name, sizeof(p.name));

                // Held weapon
                p.weapon[0] = '\0';
                uintptr_t wpnMgr = 0, curWpn = 0;
                if (Offsets::WeaponManagerComponent != 0 && Offsets::CurrentWeaponReplicated != 0
                    && Memory::Read(pid, actor + Offsets::WeaponManagerComponent, wpnMgr) && wpnMgr > 0x10000
                    && Memory::Read(pid, wpnMgr + Offsets::CurrentWeaponReplicated, curWpn) && curWpn > 0x10000) {
                    int32_t wpnNameIdx = 0;
                    if (Memory::Read(pid, curWpn + Offsets::UObjectName, wpnNameIdx)) {
                        std::string wpnNm = GetFName(pid, gState.ue4, wpnNameIdx);
                        if (!wpnNm.empty()) {
                            strncpy(p.weapon, wpnNm.c_str(), sizeof(p.weapon) - 1);
                            p.weapon[sizeof(p.weapon) - 1] = '\0';
                        }
                    }
                }

                // One-time auto-scan for ComponentToWorld & BoneArray when unset
                static bool sMeshScanned = false;
                if (!sMeshScanned && (Offsets::ComponentToWorld == 0 || Offsets::BoneArray == 0) && Offsets::Mesh != 0) {
                    uintptr_t mesh = 0;
                    if (Memory::Read(pid, actor + Offsets::Mesh, mesh) && mesh > 0x10000) {
                        sMeshScanned = true;
                        for (uintptr_t off = 0x100; off <= 0x300; off += 0x10) {
                            FTransform t{};
                            if (Memory::Read(pid, mesh + off, t)
                                && std::fabs(t.scale3d.x - 1.0f) < 0.01f
                                && std::fabs(t.scale3d.y - 1.0f) < 0.01f
                                && std::fabs(t.scale3d.z - 1.0f) < 0.01f
                                && std::fabs(t.translation.x - pos.x) < 500.0f
                                && std::fabs(t.translation.y - pos.y) < 500.0f) {
                                char msgBuf[128]{};
                                snprintf(msgBuf, sizeof(msgBuf), "SCAN ComponentToWorld candidate: 0x%lx", (unsigned long)off);
                                LogMsg(msgBuf);
                            }
                        }
                        for (uintptr_t off = 0x500; off <= 0xB00; off += 0x8) {
                            uintptr_t ptr = 0;
                            int32_t cnt = 0, mx = 0;
                            if (Memory::Read(pid, mesh + off, ptr) && ptr > 0x7000000000ULL
                                && Memory::Read(pid, mesh + off + 8, cnt) && cnt >= 60 && cnt <= 250
                                && Memory::Read(pid, mesh + off + 12, mx) && mx >= cnt && mx <= 300) {
                                char msgBuf[128]{};
                                snprintf(msgBuf, sizeof(msgBuf), "SCAN BoneArray candidate: 0x%lx (count=%d max=%d)", (unsigned long)off, cnt, mx);
                                LogMsg(msgBuf);
                            }
                        }
                    }
                }

                // Skeleton bones (enabled once ComponentToWorld & BoneArray are verified)
                p.hasBones = 0;
                if (Offsets::Mesh != 0 && Offsets::ComponentToWorld != 0 && Offsets::BoneArray != 0) {
                    uintptr_t mesh = 0, boneArr = 0;
                    int32_t boneCount = 0;
                    FTransform ctw{};
                    if (Memory::Read(pid, actor + Offsets::Mesh, mesh) && mesh > 0x10000
                        && Memory::Read(pid, mesh + Offsets::ComponentToWorld, ctw)
                        && Memory::Read(pid, mesh + Offsets::BoneArray, boneArr) && boneArr > 0x10000
                        && Memory::Read(pid, mesh + Offsets::BoneArray + 8, boneCount) && boneCount > 60) {
                        static constexpr int kBoneIds[Proto::BONE_COUNT] = {
                            6, 5, 4, 1, 12, 13, 14, 33, 34, 35, 53, 54, 55, 57, 58
                        };
                        bool allOk = true;
                        for (int b = 0; b < Proto::BONE_COUNT; ++b) {
                            FTransform bt{};
                            Vec2 bScr{};
                            if (!Memory::Read(pid, boneArr + static_cast<uintptr_t>(kBoneIds[b]) * sizeof(FTransform), bt)
                                || !WorldToScreenPOV(BoneTransformToWorld(bt, ctw), pov, screenW, screenH, bScr)) {
                                allOk = false;
                                break;
                            }
                            p.boneX[b] = bScr.x;
                            p.boneY[b] = bScr.y;
                        }
                        if (allOk) p.hasBones = 1;
                    }
                }
            }
            pkt.playerCount = outIdx;

            if (kEnableTouchAim) {
                float cx = screenW * 0.5f, cy = screenH * 0.5f;
                float bestD = kTouchAimFovPx;
                int bestIdx = -1;
                for (uint32_t i = 0; i < outIdx; ++i) {
                    if (pkt.players[i].isKnocked) continue;
                    float tx = pkt.players[i].hasBones ? pkt.players[i].boneX[0] : pkt.players[i].x;
                    float ty = pkt.players[i].hasBones ? pkt.players[i].boneY[0] : (pkt.players[i].y + pkt.players[i].h * 0.12f);
                    float d = std::hypot(tx - cx, ty - cy);
                    if (d < bestD) { bestD = d; bestIdx = static_cast<int>(i); }
                }
                if (bestIdx >= 0) {
                    const auto& tgt = pkt.players[bestIdx];
                    float tx = tgt.hasBones ? tgt.boneX[0] : tgt.x;
                    float ty = tgt.hasBones ? tgt.boneY[0] : (tgt.y + tgt.h * 0.12f);
                    gTouchAim.AimStep(tx, ty, cx, cy, screenW, screenH, kTouchAimSmooth);
                } else {
                    gTouchAim.Release();
                }
            }

            // 2. Live Vehicles
            uint32_t vIdx = 0;
            for (const auto& v : localVehicles) {
                if (vIdx >= Proto::MAX_VEHICLES) break;
                uintptr_t root = 0;
                Vec3 pos{};
                if (!Memory::Read(pid, v.addr + Offsets::RootComponent, root)) continue;
                if (!Memory::Read(pid, root + Offsets::RelativeLocation, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (dist < 3.0f || dist > 500.0f) continue;
                Vec2 scr{};
                if (!WorldToScreenPOV(pos, pov, screenW, screenH, scr)) continue;
                Proto::WorldObject& wo = pkt.vehicles[vIdx++];
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist; wo.category = v.category;
                memcpy(wo.label, v.label, sizeof(wo.label));
            }
            pkt.vehicleCount = vIdx;

            // 3. Live Loot Items
            uint32_t iIdx = 0;
            for (const auto& it : localItems) {
                if (iIdx >= Proto::MAX_ITEMS) break;
                uintptr_t root = 0;
                Vec3 pos{};
                if (!Memory::Read(pid, it.addr + Offsets::RootComponent, root)) continue;
                if (!Memory::Read(pid, root + Offsets::RelativeLocation, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (dist < 1.0f || dist > 200.0f) continue;
                Vec2 scr{};
                if (!WorldToScreenPOV(pos, pov, screenW, screenH, scr)) continue;
                Proto::WorldObject& wo = pkt.items[iIdx++];
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist; wo.category = it.category;
                memcpy(wo.label, it.label, sizeof(wo.label));
            }
            pkt.itemCount = iIdx;

            // 4. Live Grenades
            uint32_t gIdx = 0;
            for (const auto& gr : localGrenades) {
                if (gIdx >= Proto::MAX_GRENADES) break;
                uintptr_t root = 0;
                Vec3 pos{};
                if (!Memory::Read(pid, gr.addr + Offsets::RootComponent, root)) continue;
                if (!Memory::Read(pid, root + Offsets::RelativeLocation, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (dist > 120.0f) continue;
                Vec2 scr{};
                if (!WorldToScreenPOV(pos, pov, screenW, screenH, scr)) continue;
                Proto::WorldObject& wo = pkt.grenades[gIdx++];
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist; wo.category = gr.category;
                memcpy(wo.label, gr.label, sizeof(wo.label));
            }
            pkt.grenadeCount = gIdx;

            pkt.status = Proto::STATUS_OK;
            if (!SendAll(client, &pkt, sizeof(pkt))) break;
            usleep(14000);
        }
        close(client);
    }
    return 0;
}
