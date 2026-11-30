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

int main(int argc, char** argv) {
    float screenW = 2400.0f;
    float screenH = 1080.0f;
    if (argc >= 3) {
        screenW = static_cast<float>(atof(argv[1]));
        screenH = static_cast<float>(atof(argv[2]));
    }

    LogMsg("Cryonex sock64 daemon v4.7.0 (60 FPS cached) starting...");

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

    std::vector<uintptr_t> actorPtrs;
    std::vector<uintptr_t> cachedPlayers;
    actorPtrs.reserve(4096);
    cachedPlayers.reserve(1024);

    while (true) {
        int client = accept(srv, nullptr, nullptr);
        if (client < 0) continue;
        int nodelay = 1;
        setsockopt(client, IPPROTO_TCP, TCP_NODELAY, &nodelay, sizeof(nodelay));
        LogMsg("Overlay client connected");

        Proto::FramePacket pkt{};
        uintptr_t cachedCam = 0;
        uintptr_t playerClass = 0;
        int32_t localTeamID = -1;
        uintptr_t lastWorld = 0;
        time_t lastGObjPlayerScan = 0;
        int frameCounter = 0;

        while (true) {
            memset(&pkt, 0, sizeof(pkt));
            pkt.magic = Proto::MAGIC;

            static pid_t pid = -1;
            static uintptr_t ue4 = 0;
            if (pid <= 0 || ue4 == 0 || (frameCounter % 120 == 0)) {
                pid = Memory::FindPidByPackage(Offsets::TARGET_PACKAGE);
                ue4 = (pid > 0) ? Memory::GetModuleBase(pid, "libUE4.so") : 0;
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

            uintptr_t gEngine = 0, viewport = 0, uWorld = 0;
            if (!Memory::Read(pid, ue4 + Offsets::GEngine, gEngine) ||
                !Memory::Read(pid, gEngine + Offsets::GameViewport, viewport) ||
                !Memory::Read(pid, viewport + Offsets::ViewportWorld, uWorld)) {
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(50000);
                continue;
            }

            if (uWorld != lastWorld) {
                lastWorld = uWorld;
                cachedCam = 0;
                localTeamID = -1;
                cachedPlayers.clear();
                frameCounter = 0;
            }

            auto tryCam = [&](uintptr_t cand, MinimalViewInfo& outPov) -> bool {
                float ts = 0.0f;
                MinimalViewInfo tmp{};
                if (!Memory::Read(pid, cand + 0x0520, ts)) return false;
                if (!std::isfinite(ts) || ts < 0.1f || ts > 1e7f) return false;
                if (!Memory::Read(pid, cand + Offsets::CameraCachePOV, tmp)) return false;
                if (!IsFiniteVec3(tmp.location) || !IsFiniteVec3(tmp.rotation)) return false;
                if (!std::isfinite(tmp.fov) || tmp.fov < 30.0f || tmp.fov > 130.0f) return false;
                if (tmp.location.x == 0.0f && tmp.location.y == 0.0f && tmp.location.z == 0.0f) return false;
                if (std::fabs(tmp.rotation.x) > 365.0f || std::fabs(tmp.rotation.y) > 365.0f) return false;
                outPov = tmp;
                return true;
            };

            // Refresh actor & player cache every 20 frames (~330ms) or when camera is lost
            bool needRefresh = (frameCounter % 20 == 0) || (cachedCam == 0);
            if (needRefresh) {
                uintptr_t levelList[128];
                int levelCount = 0;
                uintptr_t pLevel = 0;
                if (Memory::Read(pid, uWorld + Offsets::PersistentLevel, pLevel) && Memory::IsValidPtr(pLevel)) {
                    levelList[levelCount++] = pLevel;
                }
                uintptr_t levelsData = 0;
                int32_t levelsNum = 0;
                if (Memory::Read(pid, uWorld + Offsets::Levels, levelsData) &&
                    Memory::Read(pid, uWorld + Offsets::LevelsCount, levelsNum) &&
                    levelsNum > 0 && levelsNum < 256) {
                    for (int32_t li = 0; li < levelsNum && levelCount < 128; ++li) {
                        uintptr_t lv = 0;
                        if (Memory::Read(pid, levelsData + static_cast<uintptr_t>(li) * 8, lv) && Memory::IsValidPtr(lv)) {
                            if (lv != pLevel) levelList[levelCount++] = lv;
                        }
                    }
                }

                std::vector<uintptr_t> levelPlayers;
                levelPlayers.reserve(128);
                MinimalViewInfo dummy{};
                int totalActorsScanned = 0;
                for (int li = 0; li < levelCount; ++li) {
                    uintptr_t actors = 0;
                    int32_t count = 0;
                    if (!Memory::Read(pid, levelList[li] + Offsets::ActorArray, actors) ||
                        !Memory::Read(pid, levelList[li] + Offsets::ActorCount, count) ||
                        !Memory::IsValidPtr(actors) || count <= 0 || count >= 32768) {
                        continue;
                    }
                    totalActorsScanned += count;
                    actorPtrs.resize(static_cast<size_t>(count));
                    if (!ReadBytes(pid, actors, actorPtrs.data(), static_cast<size_t>(count) * sizeof(uintptr_t))) {
                        continue;
                    }
                    for (int32_t i = 0; i < count; ++i) {
                        uintptr_t actor = actorPtrs[i];
                        if (!Memory::IsValidPtr(actor)) continue;
                        if (!cachedCam && tryCam(actor, dummy)) {
                            cachedCam = actor;
                        }
                        if (levelPlayers.size() < 512) {
                            float hp = 0.0f, hpMax = 0.0f;
                            if (Memory::Read(pid, actor + Offsets::Health, hp) &&
                                Memory::Read(pid, actor + Offsets::HealthMax, hpMax) &&
                                std::isfinite(hp) && std::isfinite(hpMax) &&
                                hp > 0.0f && hp <= 200.0f && hpMax >= 50.0f && hpMax <= 250.0f) {
                                levelPlayers.push_back(actor);
                            }
                        }
                    }
                }

                if (levelPlayers.size() > 2) {
                    cachedPlayers = levelPlayers;
                } else if (playerClass) {
                    // PersistentLevel+0xA0 is zeroed on ground: refresh via GObjects every 2s WITHOUT wiping cachedPlayers in between!
                    time_t nowSec = time(nullptr);
                    if (nowSec - lastGObjPlayerScan >= 2) {
                        lastGObjPlayerScan = nowSec;
                        uintptr_t gObjPtr = 0;
                        int32_t gObjNum = 0;
                        if (Memory::Read(pid, ue4 + Offsets::GObjects + 0x10, gObjPtr) &&
                            Memory::Read(pid, ue4 + Offsets::GObjects + 0x1C, gObjNum) &&
                            Memory::IsValidPtr(gObjPtr) && gObjNum > 0 && gObjNum < 600000) {

                            std::vector<uintptr_t> gPlayers;
                            gPlayers.reserve(128);
                            static std::vector<uint8_t> chunkBuf(4096 * 24);
                            for (int32_t base = 0; base < gObjNum && gPlayers.size() < 256; base += 4096) {
                                int32_t n = (gObjNum - base < 4096) ? (gObjNum - base) : 4096;
                                if (!ReadBytes(pid, gObjPtr + static_cast<uintptr_t>(base) * 24, chunkBuf.data(), static_cast<size_t>(n) * 24)) {
                                    continue;
                                }
                                for (int32_t i = 0; i < n && gPlayers.size() < 256; ++i) {
                                    uintptr_t obj = 0;
                                    memcpy(&obj, chunkBuf.data() + static_cast<size_t>(i) * 24, sizeof(uintptr_t));
                                    if (!Memory::IsValidPtr(obj)) continue;
                                    uintptr_t cls = 0;
                                    if (Memory::Read(pid, obj + 0x10, cls) && cls == playerClass) {
                                        gPlayers.push_back(obj);
                                    }
                                }
                            }
                            if (!gPlayers.empty()) {
                                cachedPlayers = gPlayers;
                            }
                        }
                    }
                }
                if (!cachedCam) {
                    char b[256];
                    snprintf(b, sizeof(b), "CAM_LOST: uWorld=%lx levels=%d totalActors=%d players=%zu",
                             (unsigned long)uWorld, levelCount, totalActorsScanned, cachedPlayers.size());
                    LogMsg(b);
                }
            }

            MinimalViewInfo pov{};
            if (!cachedCam || !tryCam(cachedCam, pov)) {
                cachedCam = 0;
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(30000);
                frameCounter++;
                continue;
            }

            // Fast 60 FPS pass: only read position + health of cached players!
            uint32_t outIdx = 0;
            for (uintptr_t actor : cachedPlayers) {
                if (outIdx >= Proto::MAX_PLAYERS) break;
                float hp = 0.0f;
                if (!Memory::Read(pid, actor + Offsets::Health, hp) || !std::isfinite(hp) || hp <= 0.0f || hp > 200.0f) continue;

                uintptr_t root = 0;
                Vec3 pos{};
                if (!Memory::Read(pid, actor + Offsets::RootComponent, root)) continue;
                if (!Memory::Read(pid, root + Offsets::RelativeLocation, pos)) continue;

                float dist = DistMeters(pov.location, pos);
                // Learn playerClass & localTeamID directly from our own character (closest living actor to camera!)
                if (dist < 10.0f) {
                    uintptr_t cls = 0;
                    if (Memory::Read(pid, actor + 0x10, cls) && Memory::IsValidPtr(cls)) {
                        playerClass = cls;
                    }
                    int32_t tid = -1;
                    if (Memory::Read(pid, actor + Offsets::TeamID, tid) && tid > 0 && tid < 1000) {
                        localTeamID = tid;
                    }
                    continue; // Never draw self
                }
                if (dist > 500.0f) continue;

                int32_t team = -1;
                if (Memory::Read(pid, actor + Offsets::TeamID, team) && localTeamID > 0 && team == localTeamID) {
                    continue; // Skip allies / teammates
                }

                Vec2 headScr{}, footScr{};
                Vec3 headPos = { pos.x, pos.y, pos.z + 85.0f };
                Vec3 footPos = { pos.x, pos.y, pos.z - 85.0f };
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
            }
            pkt.playerCount = outIdx;
            pkt.status = Proto::STATUS_OK;

            static time_t lastStatLog = 0;
            time_t nowStat = time(nullptr);
            if (nowStat - lastStatLog >= 5) {
                lastStatLog = nowStat;
                char b[256];
                snprintf(b, sizeof(b), "LIVE_STAT: cached=%zu drawn=%u cam=(%.0f,%.0f,%.0f) fov=%.1f",
                         cachedPlayers.size(), outIdx, pov.location.x, pov.location.y, pov.location.z, pov.fov);
                LogMsg(b);
            }

            if (!SendAll(client, &pkt, sizeof(pkt))) break;
            frameCounter++;
            usleep(12000); // ~60-80 FPS smooth update
        }
        close(client);
    }
    return 0;
}
