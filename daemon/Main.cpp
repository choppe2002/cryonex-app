#include "Offsets.h"
#include "Memory.h"
#include "Math.h"
#include "Protocol.h"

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

// Shared state updated asynchronously by the background scanner thread
struct SharedState {
    std::mutex mtx;
    pid_t pid = -1;
    uintptr_t ue4 = 0;
    uintptr_t activeCam = 0;
    uint32_t worldGen = 0;
    std::vector<uintptr_t> players;
    uint32_t status = Proto::STATUS_GAME_NOT_FOUND;
};

static SharedState gState;
static std::atomic<bool> gRunning{true};

static void ScannerThread() {
    std::vector<uint8_t> chunkBuf(4096 * 24);
    std::unordered_set<uintptr_t> camClasses;
    std::unordered_set<uintptr_t> playerClasses;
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
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.pid = pid;
            gState.ue4 = ue4;
            gState.activeCam = 0;
            gState.players.clear();
            gState.status = (pid <= 0) ? Proto::STATUS_GAME_NOT_FOUND : Proto::STATUS_UE4_NOT_FOUND;
        }

        if (pid <= 0 || !ue4) {
            usleep(400000);
            continue;
        }

        // Track current UWorld & PersistentLevel for seamless Lobby <-> Match transitions
        uintptr_t gEngine = 0, viewport = 0, uWorld = 0, pLevel = 0;
        if (Memory::Read(pid, ue4 + Offsets::GEngine, gEngine) &&
            Memory::Read(pid, gEngine + Offsets::GameViewport, viewport) &&
            Memory::Read(pid, viewport + Offsets::ViewportWorld, uWorld)) {
            Memory::Read(pid, uWorld + Offsets::PersistentLevel, pLevel);
            if (uWorld != lastWorld) {
                lastWorld = uWorld;
                classesResolved = false; // Re-scan for any newly loaded match Blueprint classes
                std::lock_guard<std::mutex> lk(gState.mtx);
                gState.worldGen++;
                gState.activeCam = 0;
                gState.players.clear();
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

        // Resolve UClass* sets when needed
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
                        }
                    }
                }
                classesResolved = (!camClasses.empty() && !playerClasses.empty());
            }
        }

        // Scan GObjects for active camera (Outer == pLevel, highest TimeStamp) & living players
        uintptr_t bestCam = 0;
        float bestTs = -1.0f;
        std::vector<uintptr_t> freshPlayers;
        freshPlayers.reserve(128);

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
                    float hp = 0.0f;
                    if (Memory::Read(pid, obj + Offsets::bDead, dead) && ((dead & 1) == 0) &&
                        Memory::Read(pid, obj + Offsets::Health, hp) &&
                        std::isfinite(hp) && hp > 0.0f && hp <= 200.0f) {
                        freshPlayers.push_back(obj);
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
            gState.status = gState.activeCam ? Proto::STATUS_OK : Proto::STATUS_VMATRIX_INVALID;
        }

        usleep(1200000); // Refresh object list every 1.2s in background without blocking 60 FPS!
    }
}

int main(int argc, char** argv) {
    float screenW = 2400.0f;
    float screenH = 1080.0f;
    if (argc >= 3) {
        screenW = static_cast<float>(atof(argv[1]));
        screenH = static_cast<float>(atof(argv[2]));
    }

    LogMsg("Cryonex sock64 v4.7.0 (2-Thread 60 FPS Engine) starting...");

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
            int missCount = 0;
        };
        std::unordered_map<uintptr_t, TrackCache> trackMap;

        Proto::FramePacket pkt{};
        std::vector<uintptr_t> localPlayers;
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
            }
            if (worldGen != lastWorldGen) {
                lastWorldGen = worldGen;
                localTeamID = -1; // Auto-reset team ID on Lobby -> Match transition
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

            // Detect localTeamID from closest living player (< 8m)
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

            uint32_t outIdx = 0;
            for (uintptr_t actor : localPlayers) {
                if (outIdx >= Proto::MAX_PLAYERS) break;

                auto& tr = trackMap[actor];
                uint8_t dead = 0;
                float hp = 0.0f;
                bool okDead = Memory::Read(pid, actor + Offsets::bDead, dead);
                if (okDead && ((dead & 1) != 0)) {
                    tr.missCount = 10;
                    continue;
                }
                bool okHp = Memory::Read(pid, actor + Offsets::Health, hp) && std::isfinite(hp) && hp > 0.0f && hp <= 200.0f;

                uintptr_t root = 0;
                Vec3 pos{};
                bool okPos = Memory::Read(pid, actor + Offsets::RootComponent, root) &&
                             Memory::Read(pid, root + Offsets::RelativeLocation, pos) &&
                             IsFiniteVec3(pos);

                if (okHp && okPos) {
                    tr.pos = pos;
                    tr.hp = hp;
                    tr.missCount = 0;
                    int32_t team = -1;
                    if (Memory::Read(pid, actor + Offsets::TeamID, team)) tr.team = team;
                    uint8_t isBot = 0;
                    if (Memory::Read(pid, actor + Offsets::bIsAI, isBot)) tr.isBot = isBot;
                    uintptr_t capsule = 0;
                    float capH = 0.0f;
                    if (Memory::Read(pid, actor + Offsets::CapsuleComponent, capsule) &&
                        Memory::Read(pid, capsule + Offsets::CapsuleHalfHeight, capH) &&
                        std::isfinite(capH) && capH >= 25.0f && capH <= 110.0f) {
                        tr.halfH = capH;
                    }
                } else {
                    // Grace period: hold last valid position for up to 3 frames to prevent transient read flicker
                    tr.missCount++;
                    if (tr.missCount > 3 || tr.hp <= 0.0f) continue;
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
            }

            pkt.playerCount = outIdx;
            pkt.status = Proto::STATUS_OK;
            if (!SendAll(client, &pkt, sizeof(pkt))) break;
            usleep(14000); // Locked ~60-70 FPS!
        }
        close(client);
    }
    return 0;
}
