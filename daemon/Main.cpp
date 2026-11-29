#include "Offsets.h"
#include "Memory.h"
#include "Math.h"
#include "Protocol.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>
#include <cstdio>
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

    LogMsg("Cryonex sock64 daemon starting...");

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

            if (!Offsets::AreCoreOffsetsConfigured()) {
                pkt.status = Proto::STATUS_OFFSETS_UNSET;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(250000);
                continue;
            }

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

            Mat4 vm{};
            uintptr_t vmPtr = 0;
            if (!Memory::Read(pid, ue4 + Offsets::ViewMatrix, vmPtr) || !Memory::Read(pid, vmPtr, vm)) {
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(50000);
                continue;
            }

            uintptr_t uWorld = 0, level = 0, actors = 0;
            int32_t count = 0;
            if (Memory::Read(pid, ue4 + Offsets::GWorld, uWorld) &&
                Memory::Read(pid, uWorld + Offsets::PersistentLevel, level) &&
                Memory::Read(pid, level + Offsets::ActorArray, actors) &&
                Memory::Read(pid, level + Offsets::ActorCount, count)) {

                if (count > 0 && count < 2048) {
                    uint32_t outIdx = 0;
                    for (int32_t i = 0; i < count && outIdx < Proto::MAX_PLAYERS; ++i) {
                        uintptr_t actor = 0;
                        if (!Memory::Read(pid, actors + static_cast<uintptr_t>(i) * 8, actor)) continue;

                        uintptr_t root = 0;
                        Vec3 pos{};
                        if (!Memory::Read(pid, actor + Offsets::RootComponent, root)) continue;
                        if (!Memory::Read(pid, root + Offsets::RelativeLocation, pos)) continue;

                        float hp = 100.0f;
                        if (Offsets::Health != 0) Memory::Read(pid, actor + Offsets::Health, hp);
                        if (!std::isfinite(hp) || hp <= 0.0f || hp > 200.0f) continue;

                        Vec2 headScr{}, footScr{};
                        Vec3 headPos = { pos.x, pos.y, pos.z + 85.0f };
                        Vec3 footPos = { pos.x, pos.y, pos.z - 85.0f };
                        if (!WorldToScreen(headPos, vm, screenW, screenH, headScr)) continue;
                        if (!WorldToScreen(footPos, vm, screenW, screenH, footScr)) continue;

                        float boxH = footScr.y - headScr.y;
                        if (boxH < 4.0f || boxH > screenH) continue;

                        Proto::PlayerData& p = pkt.players[outIdx++];
                        p.x = headScr.x;
                        p.y = headScr.y;
                        p.h = boxH;
                        p.health = hp;
                        p.dist = 0.0f;
                        if (Offsets::TeamID != 0) Memory::Read(pid, actor + Offsets::TeamID, p.team);
                        if (Offsets::bIsAI != 0) Memory::Read(pid, actor + Offsets::bIsAI, p.isBot);
                    }
                    pkt.playerCount = outIdx;
                }
            }

            pkt.status = Proto::STATUS_OK;
            if (!SendAll(client, &pkt, sizeof(pkt))) break;
            usleep(16000); // ~60 FPS
        }
        close(client);
    }
    return 0;
}
