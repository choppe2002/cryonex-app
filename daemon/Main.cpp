#include "Offsets.h"
#include "Memory.h"
#include "Math.h"
#include "Protocol.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>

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

int main(int argc, char** argv) {
    float screenW = 2400.0f;
    float screenH = 1080.0f;
    if (argc >= 3) {
        screenW = static_cast<float>(atof(argv[1]));
        screenH = static_cast<float>(atof(argv[2]));
    }

    LogMsg("Cryonex sock64 daemon v4.7.0 starting...");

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

    while (true) {
        int client = accept(srv, nullptr, nullptr);
        if (client < 0) continue;
        LogMsg("Overlay client connected");

        Proto::FramePacket pkt{};
        while (true) {
            memset(&pkt, 0, sizeof(pkt));
            pkt.magic = Proto::MAGIC;

            pid_t pid = Memory::FindPidByPackage(Offsets::TARGET_PACKAGE);
            if (pid <= 0) {
                pkt.status = Proto::STATUS_GAME_NOT_FOUND;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(500000);
                continue;
            }

            uintptr_t ue4 = Memory::GetModuleBase(pid, "libUE4.so");
            if (!ue4) {
                pkt.status = Proto::STATUS_UE4_NOT_FOUND;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(500000);
                continue;
            }

            // Resolve UWorld via GEngine -> GameViewport -> World
            uintptr_t gEngine = 0, viewport = 0, uWorld = 0;
            static bool loggedChain = false;
            if (!Memory::Read(pid, ue4 + Offsets::GEngine, gEngine) ||
                !Memory::Read(pid, gEngine + Offsets::GameViewport, viewport) ||
                !Memory::Read(pid, viewport + Offsets::ViewportWorld, uWorld)) {
                if (!loggedChain) {
                    char b[256];
                    snprintf(b, sizeof(b), "CHAIN1 FAIL: ue4=%lx gEngine=%lx viewport=%lx uWorld=%lx",
                             (unsigned long)ue4, (unsigned long)gEngine, (unsigned long)viewport, (unsigned long)uWorld);
                    LogMsg(b);
                    loggedChain = true;
                }
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(100000);
                continue;
            }

            // Iterate ULevel -> Actors (also find APlayerCameraManager directly from Actors — no LocalPlayers/NetDriver needed!)
            uintptr_t level = 0, actors = 0;
            int32_t count = 0;
            if (!Memory::Read(pid, uWorld + Offsets::PersistentLevel, level) ||
                !Memory::Read(pid, level + Offsets::ActorArray, actors) ||
                !Memory::Read(pid, level + Offsets::ActorCount, count) ||
                count <= 0 || count >= 32768) {
                if (!loggedChain) {
                    char b[256];
                    snprintf(b, sizeof(b), "LEVEL FAIL: uWorld=%lx level=%lx actors=%lx count=%d",
                             (unsigned long)uWorld, (unsigned long)level, (unsigned long)actors, count);
                    LogMsg(b);
                    loggedChain = true;
                }
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(100000);
                continue;
            }

            // Pass 1: Find active APlayerCameraManager (valid CameraCache Timestamp @ 0x520 + POV @ 0x530)
            MinimalViewInfo pov{};
            bool hasCam = false;
            static uintptr_t cachedCam = 0;
            auto tryCam = [&](uintptr_t cand) -> bool {
                float ts = 0.0f;
                MinimalViewInfo tmp{};
                if (!Memory::Read(pid, cand + 0x0520, ts)) return false;
                if (!std::isfinite(ts) || ts < 0.1f || ts > 1e7f) return false;
                if (!Memory::Read(pid, cand + Offsets::CameraCachePOV, tmp)) return false;
                if (!IsFiniteVec3(tmp.location) || !IsFiniteVec3(tmp.rotation)) return false;
                if (!std::isfinite(tmp.fov) || tmp.fov < 30.0f || tmp.fov > 130.0f) return false;
                if (tmp.location.x == 0.0f && tmp.location.y == 0.0f && tmp.location.z == 0.0f) return false;
                if (std::fabs(tmp.rotation.x) > 95.0f || std::fabs(tmp.rotation.y) > 365.0f) return false;
                pov = tmp;
                return true;
            };

            if (cachedCam && tryCam(cachedCam)) {
                hasCam = true;
            } else {
                cachedCam = 0;
                for (int32_t i = 0; i < count; ++i) {
                    uintptr_t actor = 0;
                    if (!Memory::Read(pid, actors + static_cast<uintptr_t>(i) * 8, actor)) continue;
                    if (tryCam(actor)) {
                        cachedCam = actor;
                        hasCam = true;
                        break;
                    }
                }
            }

            if (!hasCam) {
                if (!loggedChain) {
                    char b[256];
                    snprintf(b, sizeof(b), "CAM NOT FOUND in %d actors (uWorld=%lx level=%lx)",
                             count, (unsigned long)uWorld, (unsigned long)level);
                    LogMsg(b);
                    loggedChain = true;
                }
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(100000);
                continue;
            }

            // Pass 2: Project living characters
            uint32_t outIdx = 0;
            for (int32_t i = 0; i < count && outIdx < Proto::MAX_PLAYERS; ++i) {
                uintptr_t actor = 0;
                if (!Memory::Read(pid, actors + static_cast<uintptr_t>(i) * 8, actor)) continue;

                float hp = 0.0f, hpMax = 0.0f;
                if (!Memory::Read(pid, actor + Offsets::Health, hp)) continue;
                if (!Memory::Read(pid, actor + Offsets::HealthMax, hpMax)) continue;
                if (!std::isfinite(hp) || !std::isfinite(hpMax)) continue;
                if (hp <= 0.0f || hp > 200.0f || hpMax < 50.0f || hpMax > 250.0f) continue;

                uintptr_t root = 0;
                Vec3 pos{};
                if (!Memory::Read(pid, actor + Offsets::RootComponent, root)) continue;
                if (!Memory::Read(pid, root + Offsets::RelativeLocation, pos)) continue;

                float dist = DistMeters(pov.location, pos);
                if (dist < 5.0f || dist > 500.0f) continue;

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
            if (!SendAll(client, &pkt, sizeof(pkt))) break;
            usleep(16000); // ~60 FPS
        }
        close(client);
    }
    return 0;
}
