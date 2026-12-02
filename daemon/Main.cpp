#include "Offsets.h"
#include "Memory.h"
#include "Math.h"
#include "Protocol.h"
#include "ItemTable.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/socket.h>
#include <unistd.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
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

// World-space position via ComponentToWorld (works even inside vehicles); falls back to RelativeLocation.
static bool ReadActorWorldPos(pid_t pid, uintptr_t actor, Vec3& outPos) {
    uintptr_t root = 0;
    if (!Memory::Read(pid, actor + Offsets::RootComponent, root) || !Memory::IsValidPtr(root)) return false;

    if (Offsets::ComponentToWorld != 0) {
        FTransform ctw{};
        if (Memory::Read(pid, root + Offsets::ComponentToWorld, ctw)
            && IsFiniteVec3(ctw.translation)
            && (std::fabs(ctw.translation.x) > 1.0f || std::fabs(ctw.translation.y) > 1.0f)
            && std::fabs(ctw.scale3d.x) > 0.01f && std::fabs(ctw.scale3d.x) < 100.0f) {
            outPos = ctw.translation;
            return true;
        }
    }
    if (Memory::Read(pid, root + Offsets::RelativeLocation, outPos)
        && IsFiniteVec3(outPos)
        && (std::fabs(outPos.x) > 1.0f || std::fabs(outPos.y) > 1.0f)) {
        return true;
    }
    return false;
}

enum class ActorKind : uint8_t {
    IGNORE = 0,
    CAMERA,
    PLAYER,
    VEHICLE,
    PICKUP,
    BOX,
    GRENADE,
};

struct ClassMeta {
    ActorKind kind = ActorKind::IGNORE;
    uint8_t category = 0;
    int32_t itemId = 0;
    char label[19]{};
};

struct CachedWorldObj {
    uintptr_t addr = 0;
    uint8_t category = 0;
    int32_t itemId = 0;
    bool isBox = false;
    char label[19]{};
};

static ClassMeta ClassifyClassName(const std::string& nm) {
    ClassMeta meta{};
    if (nm.empty() || nm.rfind("Default__", 0) == 0) return meta;
    std::string low = ToLowerAscii(nm);

    if (low.find("cameramanager") != std::string::npos) {
        meta.kind = ActorKind::CAMERA;
        return meta;
    }
    if (low.find("playerpawn") != std::string::npos ||
        low.find("playercharacter") != std::string::npos ||
        low.find("aiplayer") != std::string::npos) {
        meta.kind = ActorKind::PLAYER;
        return meta;
    }

    // Thrown grenades (must check before PickUp wrappers)
    if ((low.find("projgrenade") != std::string::npos || low.find("grenade_shoulei") != std::string::npos)
        && low.find("wrapper") == std::string::npos) {
        meta.kind = ActorKind::GRENADE; meta.category = 5;
        strncpy(meta.label, "FRAG", 18); return meta;
    }
    if ((low.find("projburn") != std::string::npos || low.find("grenade_burn") != std::string::npos)
        && low.find("wrapper") == std::string::npos) {
        meta.kind = ActorKind::GRENADE; meta.category = 5;
        strncpy(meta.label, "MOLOTOV", 18); return meta;
    }
    if ((low.find("projsmoke") != std::string::npos || low.find("grenade_smoke") != std::string::npos)
        && low.find("wrapper") == std::string::npos) {
        meta.kind = ActorKind::GRENADE; meta.category = 5;
        strncpy(meta.label, "SMOKE", 18); return meta;
    }
    if ((low.find("projstun") != std::string::npos || low.find("grenade_stun") != std::string::npos)
        && low.find("wrapper") == std::string::npos) {
        meta.kind = ActorKind::GRENADE; meta.category = 5;
        strncpy(meta.label, "STUN", 18); return meta;
    }

    // Vehicles
    if (low.find("vh_") != std::string::npos || low.find("vehicle_") != std::string::npos ||
        low.find("mirado_") != std::string::npos || low.find("rony_") != std::string::npos ||
        low.find("ladaniva_") != std::string::npos || low.find("aquarail_") != std::string::npos ||
        low.find("pickup_02") != std::string::npos) {
        meta.kind = ActorKind::VEHICLE;
        meta.category = 4;
        struct VEntry { const char* key; const char* label; };
        static constexpr VEntry kVehicles[] = {
            {"uaz", "UAZ"}, {"dacia", "Dacia"}, {"buggy", "Buggy"},
            {"motorcyclecart", "Sidecar"}, {"motorcycle", "Bike"}, {"bike", "Bike"},
            {"brdm", "BRDM"}, {"coupe", "Coupe"}, {"mirado", "Mirado"},
            {"rony", "Rony"}, {"ladaniva", "Niva"}, {"minibus", "MiniBus"},
            {"pickup_02", "Pickup"}, {"tuk", "Tukshai"}, {"monster", "Monster"},
            {"snowmobile", "Snowmobile"}, {"snowbike", "Snowbike"}, {"scooter", "Scooter"},
            {"pg117", "Boat"}, {"aquarail", "Aquarail"}, {"glider", "Glider"},
        };
        const char* chosen = "Vehicle";
        for (const auto& v : kVehicles) {
            if (low.find(v.key) != std::string::npos) { chosen = v.label; break; }
        }
        strncpy(meta.label, chosen, 18);
        meta.label[18] = '\0';
        return meta;
    }

    // DeathBox / AirDrop / Crate
    if (low.find("airdropbox") != std::string::npos || low.find("airdroplistwrapper") != std::string::npos) {
        meta.kind = ActorKind::BOX; meta.category = 1;
        strncpy(meta.label, "AirDrop", 18); return meta;
    }
    if (low.find("playerdeadinventorybox") != std::string::npos || low.find("pickuplistwrapperactor") != std::string::npos) {
        meta.kind = ActorKind::BOX; meta.category = 1;
        strncpy(meta.label, "Death Box", 18); return meta;
    }

    // Loot / Ground weapons / PickUpWrapperActor
    if (low.find("pickup") != std::string::npos || low.find("_wrapper_c") != std::string::npos) {
        meta.kind = ActorKind::PICKUP;
        LookupItemByClassLower(low, meta.category, meta.label, meta.itemId);
        return meta;
    }

    return meta;
}

struct SharedState {
    std::mutex mtx;
    pid_t pid = -1;
    uintptr_t ue4 = 0;
    uintptr_t localPawn = 0;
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

static void ScannerThread() {
    std::unordered_map<uintptr_t, ClassMeta> classCache;
    std::vector<uintptr_t> actorsBuf;
    pid_t pid = -1;
    uintptr_t ue4 = 0;
    uintptr_t gNames = 0;
    uintptr_t lastWorld = 0;

    while (gRunning.load()) {
        pid_t newPid = Memory::FindPidByPackage(Offsets::TARGET_PACKAGE);
        if (newPid != pid) {
            pid = newPid;
            ue4 = (pid > 0) ? Memory::GetModuleBase(pid, "libUE4.so") : 0;
            gNames = 0;
            lastWorld = 0;
            classCache.clear();
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.pid = pid;
            gState.ue4 = ue4;
            gState.localPawn = 0;
            gState.activeCam = 0;
            gState.players.clear();
            gState.vehicles.clear();
            gState.items.clear();
            gState.grenades.clear();
            gState.status = (pid <= 0) ? Proto::STATUS_GAME_NOT_FOUND : Proto::STATUS_UE4_NOT_FOUND;
        }

        if (pid <= 0 || !ue4) {
            usleep(400000);
            continue;
        }
        if (!gNames) gNames = ResolveGNames(pid, ue4);

        uintptr_t gEngine = 0, viewport = 0, uWorld = 0, pLevel = 0;
        if (!Memory::Read(pid, ue4 + Offsets::GEngine, gEngine) ||
            !Memory::Read(pid, gEngine + Offsets::GameViewport, viewport) ||
            !Memory::Read(pid, viewport + Offsets::ViewportWorld, uWorld) ||
            !Memory::Read(pid, uWorld + Offsets::PersistentLevel, pLevel) ||
            !Memory::IsValidPtr(pLevel)) {
            usleep(250000);
            continue;
        }

        if (uWorld != lastWorld) {
            lastWorld = uWorld;
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.worldGen++;
            gState.localPawn = 0;
            gState.activeCam = 0;
            gState.players.clear();
            gState.vehicles.clear();
            gState.items.clear();
            gState.grenades.clear();
        }

        // Resolve exact localPawn & PlayerCameraManager via GameInstance -> LocalPlayers[0] -> PlayerController
        uintptr_t localPawn = 0, directCam = 0, gameInst = 0, lpArr = 0, lp0 = 0, pc = 0;
        if (Memory::Read(pid, viewport + Offsets::ViewportGameInst, gameInst) && Memory::IsValidPtr(gameInst) &&
            Memory::Read(pid, gameInst + Offsets::LocalPlayers, lpArr) && Memory::Read(pid, lpArr, lp0) &&
            Memory::IsValidPtr(lp0) &&
            Memory::Read(pid, lp0 + Offsets::PlayerController, pc) && Memory::IsValidPtr(pc)) {
            Memory::Read(pid, pc + Offsets::AcknowledgedPawn, localPawn);
            Memory::Read(pid, pc + Offsets::PlayerCameraManager, directCam);
        }

        // Read ULevel::Actors (0xA0) directly — fast (<2ms) and contains ONLY live actors in the current world
        uintptr_t actorsPtr = 0;
        int32_t actorsCount = 0;
        if (!Memory::Read(pid, pLevel + Offsets::ULevelActors, actorsPtr) ||
            !Memory::Read(pid, pLevel + Offsets::ULevelActors + 8, actorsCount) ||
            !Memory::IsValidPtr(actorsPtr) || actorsCount <= 0 || actorsCount > 8192) {
            usleep(200000);
            continue;
        }

        actorsBuf.resize(static_cast<size_t>(actorsCount));
        if (!ReadBytes(pid, actorsPtr, actorsBuf.data(), static_cast<size_t>(actorsCount) * sizeof(uintptr_t))) {
            usleep(150000);
            continue;
        }

        uintptr_t bestCam = Memory::IsValidPtr(directCam) ? directCam : 0;
        float bestTs = -1.0f;
        std::vector<uintptr_t> freshPlayers;
        std::vector<CachedWorldObj> freshVehicles;
        std::vector<CachedWorldObj> freshItems;
        std::vector<CachedWorldObj> freshGrenades;
        freshPlayers.reserve(64);
        freshVehicles.reserve(48);
        freshItems.reserve(256);
        freshGrenades.reserve(16);

        for (int32_t i = 0; i < actorsCount; ++i) {
            uintptr_t obj = actorsBuf[i];
            if (!Memory::IsValidPtr(obj)) continue;
            uintptr_t cls = 0;
            if (!Memory::Read(pid, obj + Offsets::UObjectClass, cls) || !Memory::IsValidPtr(cls)) continue;

            auto it = classCache.find(cls);
            if (it == classCache.end()) {
                ClassMeta meta{};
                int32_t clsNameIdx = 0;
                if (gNames && Memory::Read(pid, cls + Offsets::UObjectName, clsNameIdx)) {
                    meta = ClassifyClassName(GetFName(pid, gNames, clsNameIdx));
                }
                it = classCache.emplace(cls, meta).first;
            }

            const ClassMeta& meta = it->second;
            switch (meta.kind) {
                case ActorKind::CAMERA: {
                    if (!Memory::IsValidPtr(directCam)) {
                        float ts = 0.0f;
                        MinimalViewInfo tmp{};
                        if (Memory::Read(pid, obj + Offsets::CameraCacheTimeStamp, ts) &&
                            std::isfinite(ts) && ts > bestTs && ts > 0.1f &&
                            Memory::Read(pid, obj + Offsets::CameraCachePOV, tmp) &&
                            IsFiniteVec3(tmp.location) && std::isfinite(tmp.fov) &&
                            tmp.fov >= 20.0f && tmp.fov <= 140.0f) {
                            bestTs = ts;
                            bestCam = obj;
                        }
                    }
                    break;
                }
                case ActorKind::PLAYER: {
                    uint8_t dead = 0;
                    if (Memory::Read(pid, obj + Offsets::bDead, dead) && ((dead & 1) == 0)) {
                        freshPlayers.push_back(obj);
                    }
                    break;
                }
                case ActorKind::VEHICLE: {
                    if (freshVehicles.size() < 64) {
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = 4;
                        memcpy(w.label, meta.label, sizeof(w.label));
                        freshVehicles.push_back(w);
                    }
                    break;
                }
                case ActorKind::BOX: {
                    if (freshItems.size() < 512) {
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = meta.category;
                        w.isBox = true;
                        memcpy(w.label, meta.label, sizeof(w.label));
                        freshItems.push_back(w);
                    }
                    break;
                }
                case ActorKind::PICKUP: {
                    if (freshItems.size() < 512) {
                        uint8_t pickedUp = 0;
                        if (Memory::Read(pid, obj + Offsets::bHasBeenPickedUp, pickedUp) && pickedUp != 0) break;
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = meta.category;
                        w.itemId = meta.itemId;
                        memcpy(w.label, meta.label, sizeof(w.label));

                        // Resolve via DefineID.TypeSpecificID (0x05FC) or ItemId (0x0758) when class name is generic
                        if (w.label[0] == '\0' || w.itemId == 0) {
                            int32_t defId = 0;
                            if (!Memory::Read(pid, obj + Offsets::PickUpDefineID + 4, defId) || defId <= 0) {
                                Memory::Read(pid, obj + Offsets::PickUpItemId, defId);
                            }
                            if (defId > 0) {
                                w.itemId = defId;
                                if (w.label[0] == '\0') {
                                    LookupItemById(defId, w.category, w.label);
                                }
                            }
                        }
                        if (w.label[0] != '\0') {
                            freshItems.push_back(w);
                        }
                    }
                    break;
                }
                case ActorKind::GRENADE: {
                    if (freshGrenades.size() < 32) {
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = 5;
                        memcpy(w.label, meta.label, sizeof(w.label));
                        freshGrenades.push_back(w);
                    }
                    break;
                }
                default:
                    break;
            }
        }

        {
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.pid = pid;
            gState.ue4 = ue4;
            gState.localPawn = Memory::IsValidPtr(localPawn) ? localPawn : 0;
            if (Memory::IsValidPtr(bestCam)) gState.activeCam = bestCam;
            gState.players = std::move(freshPlayers);
            gState.vehicles = std::move(freshVehicles);
            gState.items = std::move(freshItems);
            gState.grenades = std::move(freshGrenades);
            gState.status = gState.activeCam ? Proto::STATUS_OK : Proto::STATUS_VMATRIX_INVALID;
        }

        usleep(150000);
    }
}

int main(int argc, char** argv) {
    float screenW = 2400.0f;
    float screenH = 1080.0f;
    if (argc >= 3) {
        screenW = static_cast<float>(atof(argv[1]));
        screenH = static_cast<float>(atof(argv[2]));
    }

    LogMsg("Cryonex sock64 V1.3 (ULevel::Actors + ComponentToWorld + All Items/Icons) starting...");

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
        std::vector<Proto::WorldObject> candVehicles;
        std::vector<Proto::WorldObject> candItems;
        MinimalViewInfo lastValidPov{};
        int povFailStreak = 0;
        int32_t localTeamID = -1;
        uint32_t lastWorldGen = 0;
        uintptr_t cachedUe4 = 0;
        uintptr_t cachedGNames = 0;

        while (true) {
            memset(&pkt, 0, sizeof(pkt));
            pkt.magic = Proto::MAGIC;

            pid_t pid = -1;
            uintptr_t ue4 = 0, localPawn = 0, activeCam = 0;
            uint32_t status = Proto::STATUS_GAME_NOT_FOUND;
            uint32_t worldGen = 0;
            {
                std::lock_guard<std::mutex> lk(gState.mtx);
                pid = gState.pid;
                ue4 = gState.ue4;
                localPawn = gState.localPawn;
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
                povFailStreak = 99;
            }

            if (pid <= 0 || !activeCam) {
                pkt.status = status;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(50000);
                continue;
            }

            MinimalViewInfo pov{};
            bool okPov = Memory::Read(pid, activeCam + Offsets::CameraCachePOV, pov) &&
                         IsFiniteVec3(pov.location) && std::isfinite(pov.fov) &&
                         pov.fov >= 20.0f && pov.fov <= 140.0f &&
                         (std::fabs(pov.location.x) > 1.0f || std::fabs(pov.location.y) > 1.0f);
            if (!okPov) {
                if (povFailStreak < 5 && lastValidPov.fov >= 20.0f) {
                    pov = lastValidPov;
                    povFailStreak++;
                } else {
                    pkt.status = Proto::STATUS_VMATRIX_INVALID;
                    if (!SendAll(client, &pkt, sizeof(pkt))) break;
                    usleep(30000);
                    continue;
                }
            } else {
                lastValidPov = pov;
                povFailStreak = 0;
            }

            // Identify localTeamID directly from localPawn (or nearest pawn fallback)
            if (localPawn) {
                int32_t tid = -1;
                if (Memory::Read(pid, localPawn + Offsets::TeamID, tid) && tid > 0 && tid < 1000) {
                    localTeamID = tid;
                }
            } else if (localTeamID <= 0) {
                float bestSelfD = 6.0f;
                for (uintptr_t actor : localPlayers) {
                    Vec3 pos{};
                    if (!ReadActorWorldPos(pid, actor, pos)) continue;
                    float d = DistMeters(pov.location, pos);
                    if (d < bestSelfD) {
                        int32_t tid = -1;
                        if (Memory::Read(pid, actor + Offsets::TeamID, tid) && tid > 0 && tid < 1000) {
                            bestSelfD = d;
                            localTeamID = tid;
                        }
                    }
                }
            }

            // 1. Live Players
            uint32_t outIdx = 0;
            if (ue4 != cachedUe4 || !cachedGNames) {
                cachedUe4 = ue4;
                cachedGNames = ResolveGNames(pid, ue4);
            }
            uintptr_t gNames = cachedGNames;
            for (uintptr_t actor : localPlayers) {
                if (outIdx >= Proto::MAX_PLAYERS) break;
                if (localPawn && actor == localPawn) continue;

                auto& tr = trackMap[actor];
                uint8_t dead = 0;
                if (Memory::Read(pid, actor + Offsets::bDead, dead) && ((dead & 1) != 0)) {
                    tr.missCount = 10;
                    continue;
                }

                float hp = 0.0f;
                bool okHp = Memory::Read(pid, actor + Offsets::Health, hp) && std::isfinite(hp) && hp >= 0.0f && hp <= 200.0f;
                Vec3 pos{};
                bool okPos = ReadActorWorldPos(pid, actor, pos);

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
                    if (tr.missCount > 3 || !IsFiniteVec3(tr.pos)) continue;
                    pos = tr.pos;
                    hp = tr.hp;
                }

                if (localTeamID > 0 && tr.team == localTeamID) continue;

                float dist = DistMeters(pov.location, pos);
                if (dist < 1.5f || dist > 500.0f) continue;

                Vec2 headScr{}, footScr{};
                Vec3 headPos = { pos.x, pos.y, pos.z + tr.halfH };
                Vec3 footPos = { pos.x, pos.y, pos.z - tr.halfH };
                if (!WorldToScreenPOV(headPos, pov, screenW, screenH, headScr)) continue;
                if (!WorldToScreenPOV(footPos, pov, screenW, screenH, footScr)) continue;

                float boxH = footScr.y - headScr.y;
                if (boxH < 6.0f || boxH > screenH * 1.4f) continue;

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

                uint8_t poseByte = 0;
                if (Offsets::PoseState != 0 && Memory::Read(pid, actor + Offsets::PoseState, poseByte)) {
                    p.pose = poseByte;
                }

                // Held weapon (cleaned display name)
                p.weapon[0] = '\0';
                uintptr_t wpnMgr = 0, curWpn = 0;
                if (gNames && Offsets::WeaponManagerComponent != 0 && Offsets::CurrentWeaponReplicated != 0
                    && Memory::Read(pid, actor + Offsets::WeaponManagerComponent, wpnMgr) && Memory::IsValidPtr(wpnMgr)
                    && Memory::Read(pid, wpnMgr + Offsets::CurrentWeaponReplicated, curWpn) && Memory::IsValidPtr(curWpn)) {
                    int32_t wpnNameIdx = 0;
                    if (Memory::Read(pid, curWpn + Offsets::UObjectName, wpnNameIdx)) {
                        std::string wpnNm = GetFName(pid, gNames, wpnNameIdx);
                        if (!wpnNm.empty()) CleanWeaponName(wpnNm, p.weapon);
                    }
                }

                // Batch-read up to 65 bones in one syscall with per-bone validity mask
                p.hasBones = 0;
                p.boneMask = 0;
                if (Offsets::Mesh != 0 && Offsets::ComponentToWorld != 0 && Offsets::BoneArray != 0) {
                    uintptr_t mesh = 0, boneArr = 0;
                    int32_t boneCount = 0;
                    FTransform ctw{};
                    if (Memory::Read(pid, actor + Offsets::Mesh, mesh) && Memory::IsValidPtr(mesh)
                        && Memory::Read(pid, mesh + Offsets::ComponentToWorld, ctw)
                        && Memory::Read(pid, mesh + Offsets::BoneArray, boneArr) && Memory::IsValidPtr(boneArr)
                        && Memory::Read(pid, mesh + Offsets::BoneArray + 8, boneCount) && boneCount > 58) {
                        FTransform bonesBuf[65]{};
                        int32_t toRead = (boneCount > 65) ? 65 : boneCount;
                        if (ReadBytes(pid, boneArr, bonesBuf, static_cast<size_t>(toRead) * sizeof(FTransform))) {
                            static constexpr int kBoneIds[Proto::BONE_COUNT] = {
                                6, 5, 4, 1, 12, 13, 14, 33, 34, 35, 53, 54, 55, 57, 58
                            };
                            uint16_t mask = 0;
                            for (int b = 0; b < Proto::BONE_COUNT; ++b) {
                                int id = kBoneIds[b];
                                if (id >= toRead) continue;
                                Vec2 bScr{};
                                if (WorldToScreenPOV(BoneTransformToWorld(bonesBuf[id], ctw), pov, screenW, screenH, bScr)) {
                                    p.boneX[b] = bScr.x;
                                    p.boneY[b] = bScr.y;
                                    mask |= static_cast<uint16_t>(1u << b);
                                }
                            }
                            p.boneMask = mask;
                            p.hasBones = (mask != 0) ? 1 : 0;
                        }
                    }
                }
            }
            pkt.playerCount = outIdx;

            // 2. Live Vehicles (closest 24 with HP%, Fuel%, and passenger count)
            candVehicles.clear();
            for (const auto& v : localVehicles) {
                Vec3 pos{};
                if (!ReadActorWorldPos(pid, v.addr, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (dist < 2.0f || dist > 500.0f) continue;
                Vec2 scr{};
                if (!WorldToScreenPOV(pos, pov, screenW, screenH, scr)) continue;

                Proto::WorldObject wo{};
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist; wo.category = 4;
                memcpy(wo.label, v.label, sizeof(wo.label));
                wo.hp = -1.0f;
                wo.fuel = -1.0f;

                uintptr_t vCommon = 0;
                if (Memory::Read(pid, v.addr + Offsets::VehicleCommon, vCommon) && Memory::IsValidPtr(vCommon)) {
                    float hp = 0, hpMax = 0, fuel = 0, fuelMax = 0;
                    if (Memory::Read(pid, vCommon + Offsets::VehicleHP, hp) &&
                        Memory::Read(pid, vCommon + Offsets::VehicleHPMax, hpMax) && hpMax > 1.0f) {
                        wo.hp = std::clamp((hp / hpMax) * 100.0f, 0.0f, 100.0f);
                    }
                    if (Memory::Read(pid, vCommon + Offsets::VehicleFuel, fuel) &&
                        Memory::Read(pid, vCommon + Offsets::VehicleFuelMax, fuelMax) && fuelMax > 1.0f) {
                        wo.fuel = std::clamp((fuel / fuelMax) * 100.0f, 0.0f, 100.0f);
                    }
                }
                uintptr_t vSeats = 0;
                if (Memory::Read(pid, v.addr + Offsets::VehicleSeats, vSeats) && Memory::IsValidPtr(vSeats)) {
                    int32_t occ = 0, seats = 0;
                    if (Memory::Read(pid, vSeats + Offsets::SeatOccupiers + 8, occ) && occ >= 0 && occ <= 12) {
                        wo.passengers = static_cast<uint8_t>(occ);
                    }
                    if (Memory::Read(pid, vSeats + Offsets::SeatList + 8, seats) && seats > 0 && seats <= 12) {
                        wo.maxSeats = static_cast<uint8_t>(seats);
                    }
                }
                candVehicles.push_back(wo);
            }
            if (candVehicles.size() > Proto::MAX_VEHICLES) {
                std::partial_sort(candVehicles.begin(), candVehicles.begin() + Proto::MAX_VEHICLES, candVehicles.end(),
                    [](const Proto::WorldObject& a, const Proto::WorldObject& b) { return a.dist < b.dist; });
            }
            uint32_t vCnt = static_cast<uint32_t>(std::min<size_t>(candVehicles.size(), Proto::MAX_VEHICLES));
            for (uint32_t i = 0; i < vCnt; ++i) pkt.vehicles[i] = candVehicles[i];
            pkt.vehicleCount = vCnt;

            // 3. Live Loot Items (filter picked-up live, sort closest 128)
            candItems.clear();
            for (const auto& it : localItems) {
                if (!it.isBox) {
                    uint8_t pickedUp = 0;
                    if (Memory::Read(pid, it.addr + Offsets::bHasBeenPickedUp, pickedUp) && pickedUp != 0) continue;
                }
                Vec3 pos{};
                if (!ReadActorWorldPos(pid, it.addr, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (dist < 0.8f || dist > 200.0f) continue;
                Vec2 scr{};
                if (!WorldToScreenPOV(pos, pov, screenW, screenH, scr)) continue;

                Proto::WorldObject wo{};
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist;
                wo.category = it.category;
                wo.itemId = it.itemId;
                memcpy(wo.label, it.label, sizeof(wo.label));
                candItems.push_back(wo);
            }
            if (candItems.size() > Proto::MAX_ITEMS) {
                std::partial_sort(candItems.begin(), candItems.begin() + Proto::MAX_ITEMS, candItems.end(),
                    [](const Proto::WorldObject& a, const Proto::WorldObject& b) { return a.dist < b.dist; });
            }
            uint32_t iCnt = static_cast<uint32_t>(std::min<size_t>(candItems.size(), Proto::MAX_ITEMS));
            for (uint32_t i = 0; i < iCnt; ++i) pkt.items[i] = candItems[i];
            pkt.itemCount = iCnt;

            // 4. Live Grenades
            uint32_t gIdx = 0;
            for (const auto& gr : localGrenades) {
                if (gIdx >= Proto::MAX_GRENADES) break;
                Vec3 pos{};
                if (!ReadActorWorldPos(pid, gr.addr, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (dist > 120.0f) continue;
                Vec2 scr{};
                if (!WorldToScreenPOV(pos, pov, screenW, screenH, scr)) continue;
                Proto::WorldObject& wo = pkt.grenades[gIdx++];
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist; wo.category = 5;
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
