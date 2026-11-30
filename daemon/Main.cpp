#include "Offsets.h"
#include "Memory.h"
#include "Math.h"
#include "Protocol.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/socket.h>
#include <unistd.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <string>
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

// Exact GNames lookup from Basic.cpp: ue4 + GNames -> +272 -> *ptr -> Chunks[idx/0x4000][idx%0x4000] + 0x0C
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

int main(int argc, char** argv) {
    float screenW = 2400.0f;
    float screenH = 1080.0f;
    if (argc >= 3) {
        screenW = static_cast<float>(atof(argv[1]));
        screenH = static_cast<float>(atof(argv[2]));
    }

    LogMsg("Cryonex sock64 v4.7.0 (GObjects UClass engine) starting...");

    int srv = socket(AF_INET, SOCK_STREAM, 0);
    if (srv < 0) {
        LogMsg("ERROR: socket() failed");
        return 1;
    }
    int opt = 1;
    setsockopt(srv, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = htons(Proto::PORT);

    if (bind(srv, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0 || listen(srv, 2) < 0) {
        LogMsg("ERROR: bind/listen failed");
        close(srv);
        return 1;
    }
    LogMsg("Listening on 127.0.0.1:27015");

    std::vector<uint8_t> chunkBuf(4096 * 24);
    std::vector<uintptr_t> cachedPlayers;
    cachedPlayers.reserve(128);

    while (true) {
        int client = accept(srv, nullptr, nullptr);
        if (client < 0) continue;
        int nodelay = 1;
        setsockopt(client, IPPROTO_TCP, TCP_NODELAY, &nodelay, sizeof(nodelay));
        LogMsg("Overlay client connected");

        Proto::FramePacket pkt{};
        pid_t pid = -1;
        uintptr_t ue4 = 0;
        uintptr_t gNames = 0;
        std::unordered_set<uintptr_t> camClasses;
        std::unordered_set<uintptr_t> playerClasses;
        uintptr_t activeCam = 0;
        uintptr_t lastWorld = 0;
        int32_t localTeamID = -1;
        time_t lastClassResolve = 0;
        time_t lastObjectScan = 0;
        time_t lastStatLog = 0;
        int frameCounter = 0;

        while (true) {
            memset(&pkt, 0, sizeof(pkt));
            pkt.magic = Proto::MAGIC;
            time_t nowSec = time(nullptr);

            if (pid <= 0 || ue4 == 0 || (frameCounter % 180 == 0)) {
                pid_t newPid = Memory::FindPidByPackage(Offsets::TARGET_PACKAGE);
                if (newPid != pid) {
                    pid = newPid;
                    ue4 = (pid > 0) ? Memory::GetModuleBase(pid, "libUE4.so") : 0;
                    gNames = 0;
                    camClasses.clear();
                    playerClasses.clear();
                    cachedPlayers.clear();
                    activeCam = 0;
                    localTeamID = -1;
                }
            }
            if (pid <= 0) {
                pkt.status = Proto::STATUS_GAME_NOT_FOUND;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(300000);
                continue;
            }
            if (!ue4) {
                pkt.status = Proto::STATUS_UE4_NOT_FOUND;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(300000);
                continue;
            }

            // Track current UWorld & PersistentLevel so Lobby -> Match transitions reset stale camera immediately
            uintptr_t gEngine = 0, viewport = 0, uWorld = 0, pLevel = 0;
            if (Memory::Read(pid, ue4 + Offsets::GEngine, gEngine) &&
                Memory::Read(pid, gEngine + Offsets::GameViewport, viewport) &&
                Memory::Read(pid, viewport + Offsets::ViewportWorld, uWorld)) {
                Memory::Read(pid, uWorld + Offsets::PersistentLevel, pLevel);
                if (uWorld != lastWorld) {
                    lastWorld = uWorld;
                    activeCam = 0;
                    localTeamID = -1;
                    cachedPlayers.clear();
                    lastObjectScan = 0;
                }
            }

            // Step 1: Resolve exact UClass* for PlayerCameraManager (incl. BP_PlayerCameraManager_C) & PlayerPawn from GObjects + GNames
            if ((camClasses.empty() || playerClasses.empty() || !activeCam || cachedPlayers.empty()) && (nowSec - lastClassResolve >= 3)) {
                lastClassResolve = nowSec;
                if (!gNames) gNames = ResolveGNames(pid, ue4);
                uintptr_t gObjPtr = 0;
                int32_t gObjNum = 0;
                if (gNames &&
                    Memory::Read(pid, ue4 + Offsets::GObjects + 0x10, gObjPtr) &&
                    Memory::Read(pid, ue4 + Offsets::GObjects + 0x1C, gObjNum) &&
                    Memory::IsValidPtr(gObjPtr) && gObjNum > 0 && gObjNum < 600000) {

                    for (int32_t base = 0; base < gObjNum; base += 4096) {
                        int32_t n = (gObjNum - base < 4096) ? (gObjNum - base) : 4096;
                        if (!ReadBytes(pid, gObjPtr + static_cast<uintptr_t>(base) * 24, chunkBuf.data(), static_cast<size_t>(n) * 24)) {
                            continue;
                        }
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
                                       nm.find("STExtraPlayerCharacter") != std::string::npos ||
                                       nm.find("AIPlayer") != std::string::npos) {
                                playerClasses.insert(obj);
                            }
                        }
                    }
                    char b[256];
                    snprintf(b, sizeof(b), "CLASSES_FOUND: camClasses=%zu playerClasses=%zu gObjNum=%d",
                             camClasses.size(), playerClasses.size(), gObjNum);
                    LogMsg(b);
                }
            }

            // Step 2: Every 2 seconds, scan GObjects by exact UClass* to refresh active camera (highest TimeStamp) & all live players!
            if (!camClasses.empty() && (nowSec - lastObjectScan >= 2)) {
                lastObjectScan = nowSec;
                uintptr_t gObjPtr = 0;
                int32_t gObjNum = 0;
                if (Memory::Read(pid, ue4 + Offsets::GObjects + 0x10, gObjPtr) &&
                    Memory::Read(pid, ue4 + Offsets::GObjects + 0x1C, gObjNum) &&
                    Memory::IsValidPtr(gObjPtr) && gObjNum > 0 && gObjNum < 600000) {

                    uintptr_t bestCam = 0;
                    float bestTs = -1.0f;
                    std::vector<uintptr_t> freshPlayers;
                    freshPlayers.reserve(128);

                    for (int32_t base = 0; base < gObjNum; base += 4096) {
                        int32_t n = (gObjNum - base < 4096) ? (gObjNum - base) : 4096;
                        if (!ReadBytes(pid, gObjPtr + static_cast<uintptr_t>(base) * 24, chunkBuf.data(), static_cast<size_t>(n) * 24)) {
                            continue;
                        }
                        for (int32_t i = 0; i < n; ++i) {
                            uintptr_t obj = 0;
                            memcpy(&obj, chunkBuf.data() + static_cast<size_t>(i) * 24, sizeof(uintptr_t));
                            if (!Memory::IsValidPtr(obj)) continue;

                            uintptr_t cls = 0;
                            if (!Memory::Read(pid, obj + Offsets::UObjectClass, cls)) continue;

                            if (camClasses.count(cls)) {
                                uintptr_t outer = 0;
                                if (pLevel && (!Memory::Read(pid, obj + Offsets::UObjectOuter, outer) || outer != pLevel)) {
                                    continue; // Skip stale Lobby camera managers
                                }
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

                    if (bestCam) activeCam = bestCam;
                    cachedPlayers = std::move(freshPlayers);
                }
            }

            // Step 3: Fast 60 FPS pass — read POV from activeCam & project all cachedPlayers!
            MinimalViewInfo pov{};
            if (!activeCam ||
                !Memory::Read(pid, activeCam + Offsets::CameraCachePOV, pov) ||
                !IsFiniteVec3(pov.location) || !std::isfinite(pov.fov) ||
                pov.fov < 20.0f || pov.fov > 140.0f) {
                activeCam = 0;
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(40000);
                frameCounter++;
                continue;
            }

            // Identify localTeamID from the closest living player to camera (< 8m)
            for (uintptr_t actor : cachedPlayers) {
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
            for (uintptr_t actor : cachedPlayers) {
                if (outIdx >= Proto::MAX_PLAYERS) break;

                uint8_t dead = 0;
                float hp = 0.0f;
                if (!Memory::Read(pid, actor + Offsets::bDead, dead) || ((dead & 1) != 0)) continue;
                if (!Memory::Read(pid, actor + Offsets::Health, hp) || !std::isfinite(hp) || hp <= 0.0f || hp > 200.0f) continue;

                int32_t team = -1;
                Memory::Read(pid, actor + Offsets::TeamID, team);
                if (localTeamID > 0 && team == localTeamID) continue; // Skip self & all allies!

                uintptr_t root = 0;
                Vec3 pos{};
                if (!Memory::Read(pid, actor + Offsets::RootComponent, root)) continue;
                if (!Memory::Read(pid, root + Offsets::RelativeLocation, pos)) continue;

                float dist = DistMeters(pov.location, pos);
                if (dist < 4.0f || dist > 500.0f) continue;

                Vec2 headScr{}, footScr{};
                Vec3 headPos = { pos.x, pos.y, pos.z + 85.0f };
                Vec3 footPos = { pos.x, pos.y, pos.z - 85.0f };
                if (!WorldToScreenPOV(headPos, pov, screenW, screenH, headScr)) continue;
                if (!WorldToScreenPOV(footPos, pov, screenW, screenH, footScr)) continue;

                float boxH = footScr.y - headScr.y;
                if (boxH < 6.0f || boxH > screenH) continue;

                uint8_t isBot = 0;
                Memory::Read(pid, actor + Offsets::bIsAI, isBot);

                Proto::PlayerData& p = pkt.players[outIdx++];
                p.x = headScr.x;
                p.y = headScr.y;
                p.h = boxH;
                p.health = hp;
                p.dist = dist;
                p.team = team;
                p.isBot = isBot;
            }

            pkt.playerCount = outIdx;
            pkt.status = Proto::STATUS_OK;

            if (nowSec - lastStatLog >= 5) {
                lastStatLog = nowSec;
                char b[256];
                snprintf(b, sizeof(b), "LIVE_STAT: cached=%zu drawn=%u localTeam=%d cam=(%.0f,%.0f,%.0f) fov=%.1f",
                         cachedPlayers.size(), outIdx, localTeamID, pov.location.x, pov.location.y, pov.location.z, pov.fov);
                LogMsg(b);
            }

            if (!SendAll(client, &pkt, sizeof(pkt))) break;
            frameCounter++;
            usleep(12000); // ~60-80 FPS
        }
        close(client);
    }
    return 0;
}
