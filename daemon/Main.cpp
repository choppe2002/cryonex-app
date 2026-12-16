// CryonexApp/daemon/Main.cpp — Cryonex V1.6 External Daemon (Zero-Flicker, Grounded Bot Guard, 2D Radar, Ballistic Lead, Calibrated Touch Aim)
#include "Offsets.h"
#include "Memory.h"
#include "Math.h"
#include "Protocol.h"
#include "ItemTable.h"
#include "TouchAim.h"
#include "OffsetDumper.h"
#include "EnumerationSet.h"
#include "GhostImage.h"
#include "../jni/auth_crypto.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sched.h>
#include <signal.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <cerrno>
#include <cmath>
#include <cstddef>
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

static bool gEnableDebugLog = false;
static std::atomic<bool> gRunning{true};
static std::atomic<bool> gClientConnected{false};
static int gRequestedGameId = -1; // -1 = auto-detect supported game, 0=Global, 1=FLASH, 2=KR, 3=BGMI
static std::atomic<int> gActiveGameId{Offsets::GAME_GLOBAL};

static Offsets::GameProfile gRuntimeProfiles[Offsets::GAME_COUNT] = {
    Offsets::PROFILES[0], Offsets::PROFILES[1], Offsets::PROFILES[2],
    Offsets::PROFILES[3], Offsets::PROFILES[4], Offsets::PROFILES[5],
};

static bool LoadDynamicOffsetsFromFile(const char* path) {
    if (!path || path[0] == '\0') return false;
    FILE* f = fopen(path, "r");
    if (!f) return false;
    bool loadedAny = false;
    char line[512];
    while (fgets(line, sizeof(line), f)) {
        // Format: pkg=<pkg>|gengine=0x...|gobjects=0x...|gnames=0x...
        char pkg[128]{};
        unsigned long long ge = 0, go = 0, gn = 0;
        if (sscanf(line, "pkg=%127[^|]|gengine=%llx|gobjects=%llx|gnames=%llx", pkg, &ge, &go, &gn) == 4) {
            if (ge == 0 || go == 0 || gn == 0) continue;
            for (int i = 0; i < Offsets::GAME_COUNT; ++i) {
                if (strcmp(gRuntimeProfiles[i].packageName, pkg) == 0 ||
                    (i == Offsets::GAME_TW && strcmp(pkg, "com.rekoo.pubg") == 0)) {
                    gRuntimeProfiles[i].gEngine = static_cast<uintptr_t>(ge);
                    gRuntimeProfiles[i].gObjects = static_cast<uintptr_t>(go);
                    gRuntimeProfiles[i].gNames = static_cast<uintptr_t>(gn);
                    gRuntimeProfiles[i].supported = true;
                    loadedAny = true;
                    break;
                }
            }
        }
    }
    fclose(f);
    return loadedAny;
}

static const Offsets::GameProfile& GetActiveProfile() {
    int id = gActiveGameId.load();
    if (id < 0 || id >= Offsets::GAME_COUNT) id = Offsets::GAME_GLOBAL;
    return gRuntimeProfiles[id];
}

static void HandleSignal(int) {
    gRunning.store(false);
}

static void SleepJitteredUs(uint32_t baseUs, uint32_t jitterPct) {
    static std::atomic<uint32_t> sRng{0x5A17C3B1u};
    struct timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    uint32_t x = sRng.load(std::memory_order_relaxed) ^ static_cast<uint32_t>(ts.tv_nsec);
    x = x * 1664525u + 1013904223u;
    sRng.store(x, std::memory_order_relaxed);
    uint32_t span = (baseUs * std::min<uint32_t>(jitterPct, 40u)) / 100u;
    if (span == 0) {
        usleep(baseUs);
        return;
    }
    int32_t offset = static_cast<int32_t>(x % (span * 2u + 1u)) - static_cast<int32_t>(span);
    int64_t sleepUs = static_cast<int64_t>(baseUs) + offset;
    if (sleepUs < 1000LL) sleepUs = 1000LL;
    usleep(static_cast<useconds_t>(sleepUs));
}

static void LogMsg(const char* msg) {
#ifdef CRYONEX_DEBUG_LOG
    if (!gEnableDebugLog) return;
    FILE* f = fopen("/storage/emulated/0/Cryonex_log.txt", "a");
    if (!f) return;
    time_t now = time(nullptr);
    char ts[32];
    strftime(ts, sizeof(ts), "%Y-%m-%d %H:%M:%S", localtime(&now));
    fprintf(f, "[%s] %s\n", ts, msg);
    fclose(f);
#else
    (void)msg;
#endif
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

static bool RecvAllBlocking(int fd, void* buf, size_t len) {
    uint8_t* p = static_cast<uint8_t*>(buf);
    while (len > 0) {
        ssize_t n = recv(fd, p, len, 0);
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

static bool TryReadValidActorsTArray(pid_t pid, uintptr_t tarrayAddr, uintptr_t& outData, int32_t& outCount) {
    if (!Memory::IsValidPtr(tarrayAddr)) return false;
    uintptr_t data = 0;
    int32_t num = 0, maxCap = 0;
    if (!Memory::Read(pid, tarrayAddr, data) ||
        !Memory::Read(pid, tarrayAddr + sizeof(uintptr_t), num) ||
        !Memory::Read(pid, tarrayAddr + sizeof(uintptr_t) + 4, maxCap)) {
        return false;
    }
    if (!Memory::IsValidPtr(data) || num <= 0 || num > 131072 || maxCap < num || maxCap > 262144) {
        return false;
    }
    outData = data;
    outCount = num;
    return true;
}

// Verified against libUE4_dumped.so v4.7.0 (0x0ADE5AB8..0x085CCE10):
// Decrypts ULevel::Actors across all 5 polymorphic encryption modes (Reloc 0x448 + Enc_1..Enc_4).
static bool DecryptActorsArray(pid_t pid, uintptr_t uLevel, uintptr_t& outData, int32_t& outCount) {
    if (!Memory::IsValidPtr(uLevel)) return false;

    int32_t encFlag = 0;
    Memory::Read(pid, uLevel + Offsets::ULevelActorsEncFlag, encFlag);

    if (encFlag == 0 && TryReadValidActorsTArray(pid, uLevel + Offsets::ULevelActors, outData, outCount)) {
        return true;
    }

#if INTPTR_MAX == INT64_MAX
    // Case 1 (Enc_1 @ +0x458): 0xA0-byte scatter table (uint8_t tbl[0x80] + uint32_t idx[8] @ +0x80)
    {
        uintptr_t tblPtr = 0;
        if (Memory::Read(pid, uLevel + Offsets::ULevelEnc_1, tblPtr) && Memory::IsValidPtr(tblPtr)) {
            uint8_t block[0xA0]{};
            if (ReadBytes(pid, tblPtr, block, sizeof(block))) {
                uint32_t idx[8]{};
                memcpy(idx, block + 0x80, sizeof(idx));
                bool okIdx = true;
                uint64_t decPtr = 0;
                for (int k = 0; k < 8; ++k) {
                    if (idx[k] >= 0x80u) { okIdx = false; break; }
                    decPtr |= static_cast<uint64_t>(block[idx[k]]) << (k * 8);
                }
                if (okIdx && TryReadValidActorsTArray(pid, static_cast<uintptr_t>(decPtr), outData, outCount)) {
                    return true;
                }
            }
        }
    }

    // Case 2 (Enc_2 @ +0x460): boxed uint64_t, per-byte +0xFC mod 256
    {
        uintptr_t box = 0;
        uint64_t raw = 0;
        if (Memory::Read(pid, uLevel + Offsets::ULevelEnc_2, box) && Memory::IsValidPtr(box) &&
            Memory::Read(pid, box, raw)) {
            uint64_t decPtr = 0;
            for (int k = 0; k < 8; ++k) {
                uint64_t b = ((raw >> (k * 8)) + 0xFCULL) & 0xFFULL;
                decPtr |= (b << (k * 8));
            }
            if (TryReadValidActorsTArray(pid, static_cast<uintptr_t>(decPtr), outData, outCount)) {
                return true;
            }
        }
    }

    // Case 3 (Enc_3 @ +0x468): boxed uint64_t, 64-bit ROR 56 == (raw >> 56) | (raw << 8)
    {
        uintptr_t box = 0;
        uint64_t raw = 0;
        if (Memory::Read(pid, uLevel + Offsets::ULevelEnc_3, box) && Memory::IsValidPtr(box) &&
            Memory::Read(pid, box, raw)) {
            uint64_t decPtr = (raw >> 56) | (raw << 8);
            if (TryReadValidActorsTArray(pid, static_cast<uintptr_t>(decPtr), outData, outCount)) {
                return true;
            }
        }
    }

    // Case 4 (Enc_4 @ +0x470): boxed uint64_t, XOR 0x00CDCD00ULL
    {
        uintptr_t box = 0;
        uint64_t raw = 0;
        if (Memory::Read(pid, uLevel + Offsets::ULevelEnc_4, box) && Memory::IsValidPtr(box) &&
            Memory::Read(pid, box, raw)) {
            uint64_t decPtr = raw ^ 0x00CDCD00ULL;
            if (TryReadValidActorsTArray(pid, static_cast<uintptr_t>(decPtr), outData, outCount)) {
                return true;
            }
        }
    }
#endif

    if (TryReadValidActorsTArray(pid, uLevel + Offsets::ULevelActorsReloc, outData, outCount)) {
        return true;
    }
    if (TryReadValidActorsTArray(pid, uLevel + Offsets::ULevelActors, outData, outCount)) {
        return true;
    }
    return TryReadValidActorsTArray(pid, uLevel + Offsets::ULevelActorsForGC, outData, outCount);
}

static uintptr_t ResolveGNames(pid_t pid, uintptr_t ue4, uintptr_t gNamesRva) {
    if (!gNamesRva) return 0;
    uintptr_t mgr = 0, arr = 0, names = 0;
    if (!Memory::Read(pid, ue4 + gNamesRva, mgr)) return 0;
    if (!Memory::Read(pid, mgr + 272, arr)) return 0;
    if (!Memory::Read(pid, arr, names)) return 0;
    return Memory::IsValidPtr(names) ? names : 0;
}

static std::string GetFName(pid_t pid, uintptr_t gNames, int32_t idx) {
    if (!gNames || idx < 0 || idx > 2000000) return "";
    int32_t chunkIdx = idx / 0x4000;
    int32_t inChunk  = idx % 0x4000;
    uintptr_t chunk = 0, entry = 0;
    if (!Memory::Read(pid, gNames + static_cast<uintptr_t>(chunkIdx) * sizeof(uintptr_t), chunk)) return "";
    if (!Memory::Read(pid, chunk + static_cast<uintptr_t>(inChunk) * sizeof(uintptr_t), entry)) return "";
    char nameBuf[64]{};
    if (!ReadBytes(pid, entry + 0x0C, nameBuf, sizeof(nameBuf) - 1)) return "";
    nameBuf[sizeof(nameBuf) - 1] = '\0';
    return std::string(nameBuf);
}

static void ReadFString(pid_t pid, uintptr_t fstrAddr, char* out, size_t maxLen) {
    out[0] = '\0';
    uintptr_t dataPtr = 0;
    int32_t len = 0;
    if (!Memory::Read(pid, fstrAddr, dataPtr) || !Memory::Read(pid, fstrAddr + sizeof(uintptr_t), len)) return;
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

static bool IsValidWorldPos(const Vec3& v) {
    if (!IsFiniteVec3(v)) return false;
    if (std::fabs(v.x) > 2000000.0f || std::fabs(v.y) > 2000000.0f || std::fabs(v.z) > 2000000.0f) return false;
    return (std::fabs(v.x) > 1.0f || std::fabs(v.y) > 1.0f);
}

static bool IsValidTransform(const FTransform& t) {
    if (!IsValidWorldPos(t.translation)) return false;
    if (!std::isfinite(t.rotation.x) || !std::isfinite(t.rotation.y) ||
        !std::isfinite(t.rotation.z) || !std::isfinite(t.rotation.w)) return false;
    float qLenSq = t.rotation.x * t.rotation.x + t.rotation.y * t.rotation.y
                 + t.rotation.z * t.rotation.z + t.rotation.w * t.rotation.w;
    if (qLenSq < 0.70f || qLenSq > 1.35f) return false;
    if (!IsFiniteVec3(t.scale3d)) return false;
    if (t.scale3d.x < 0.01f || t.scale3d.x > 100.0f ||
        t.scale3d.y < 0.01f || t.scale3d.y > 100.0f ||
        t.scale3d.z < 0.01f || t.scale3d.z > 100.0f) return false;
    return true;
}

static bool ReadCompWorldPos(pid_t pid, uintptr_t comp, Vec3& outPos) {
    if (!Memory::IsValidPtr(comp)) return false;

    uintptr_t parent = 0;
    bool hasParent = Memory::Read(pid, comp + Offsets::AttachParent, parent) && Memory::IsValidPtr(parent);

    if (!hasParent) {
        Vec3 rel{};
        if (Memory::Read(pid, comp + Offsets::RelativeLocation, rel) && IsValidWorldPos(rel)) {
            outPos = rel;
            return true;
        }
    }

    if (Offsets::ComponentToWorld != 0) {
        FTransform ctw{};
        if (Memory::Read(pid, comp + Offsets::ComponentToWorld, ctw) && IsValidTransform(ctw)) {
            outPos = ctw.translation;
            return true;
        }
    }

    uintptr_t cur = parent;
    for (int hop = 0; hop < 4 && Memory::IsValidPtr(cur); ++hop) {
        uintptr_t nextP = 0;
        bool hasNext = Memory::Read(pid, cur + Offsets::AttachParent, nextP) && Memory::IsValidPtr(nextP);
        if (!hasNext) {
            Vec3 rel{};
            if (Memory::Read(pid, cur + Offsets::RelativeLocation, rel) && IsValidWorldPos(rel)) {
                outPos = rel;
                return true;
            }
        }
        FTransform ctw{};
        if (Offsets::ComponentToWorld != 0 &&
            Memory::Read(pid, cur + Offsets::ComponentToWorld, ctw) && IsValidTransform(ctw)) {
            outPos = ctw.translation;
            return true;
        }
        if (nextP == cur) break;
        cur = nextP;
    }

    Vec3 rel{};
    if (Memory::Read(pid, comp + Offsets::RelativeLocation, rel) && IsValidWorldPos(rel)) {
        outPos = rel;
        return true;
    }
    return false;
}

static bool ReadActorWorldPos(pid_t pid, uintptr_t actor, Vec3& outPos) {
    uintptr_t root = 0;
    if (Memory::Read(pid, actor + Offsets::RootComponent, root) && ReadCompWorldPos(pid, root, outPos)) {
        return true;
    }
    return false;
}

static bool ReadVehicleWorldPos(pid_t pid, uintptr_t veh, Vec3& outPos) {
    if (ReadActorWorldPos(pid, veh, outPos)) return true;
    uintptr_t vMesh = 0;
    if (Offsets::VehicleMesh != 0 && Memory::Read(pid, veh + Offsets::VehicleMesh, vMesh) &&
        ReadCompWorldPos(pid, vMesh, outPos)) {
        return true;
    }
    return false;
}

struct PlayerPosSample {
    Vec3 pos{};           // Authoritative visual position (Mesh-aligned when synced, else Root)
    Vec3 rootPos{};       // RootComponent world capsule center
    Vec3 meshPos{};       // SkeletalMeshComponent world center (feet + halfH)
    Vec3 vel{};           // World velocity (cm/s)
    uintptr_t meshPtr = 0;
    FTransform meshCtw{};
    float lookYaw = 0.0f;
    float lookPitch = 0.0f;
    bool hasLookDir = false;
    bool hasRootPos = false;
    bool hasMeshPos = false;
    bool hasMeshCtw = false;
    bool inVehicle = false;
    bool isVisible = false;
    bool hasRenderTimes = false;
    float lastSubmitTime = 0.0f;
    float lastRenderOnScreen = 0.0f;
};

static bool ReadVehicleVelocity(pid_t pid, uintptr_t curVeh, Vec3& outVel) {
    outVel = {0.0f, 0.0f, 0.0f};
    if (!Memory::IsValidPtr(curVeh)) return false;

    auto acceptVel = [&](const Vec3& v) -> bool {
        if (!IsFiniteVec3(v)) return false;
        float sq = v.x * v.x + v.y * v.y + v.z * v.z;
        if (sq > 100.0f && sq < 49000000.0f) { // 10 cm/s .. 7000 cm/s (~252 km/h)
            outVel = v;
            return true;
        }
        return false;
    };

    // 1. Live PhysX wheeled vehicle movement velocity (authoritative even when ComponentVelocity == 0)
    uintptr_t vehMove = 0;
    if (Offsets::VehicleMovement != 0 &&
        Memory::Read(pid, curVeh + Offsets::VehicleMovement, vehMove) && Memory::IsValidPtr(vehMove)) {
        Vec3 mv{};
        if (Memory::Read(pid, vehMove + Offsets::MovementVelocity, mv) && acceptVel(mv)) return true;
    }

    // 2. Floating/boat vehicle movement velocity
    uintptr_t fltMove = 0;
    if (Offsets::FloatingVehicleMovement != 0 &&
        Memory::Read(pid, curVeh + Offsets::FloatingVehicleMovement, fltMove) && Memory::IsValidPtr(fltMove)) {
        Vec3 fv{};
        if (Memory::Read(pid, fltMove + Offsets::MovementVelocity, fv) && acceptVel(fv)) return true;
    }

    // 3. RootComponent::ComponentVelocity
    uintptr_t vRoot = 0;
    if (Memory::Read(pid, curVeh + Offsets::RootComponent, vRoot) && Memory::IsValidPtr(vRoot)) {
        Vec3 vv{};
        if (Memory::Read(pid, vRoot + Offsets::ComponentVelocity, vv) && acceptVel(vv)) return true;
    }

    // 4. AActor::ReplicatedMovement.LinearVelocity (+0x00)
    if (Offsets::ReplicatedMovement != 0) {
        Vec3 repVel{};
        if (Memory::Read(pid, curVeh + Offsets::ReplicatedMovement, repVel) && acceptVel(repVel)) return true;
    }

    // 5. VehicleMesh::ComponentVelocity
    if (Offsets::VehicleMesh != 0) {
        uintptr_t vMesh = 0;
        Vec3 mv{};
        if (Memory::Read(pid, curVeh + Offsets::VehicleMesh, vMesh) && Memory::IsValidPtr(vMesh) &&
            Memory::Read(pid, vMesh + Offsets::ComponentVelocity, mv) && acceptVel(mv)) {
            return true;
        }
    }
    return false;
}

static bool ReadOnFootVelocity(pid_t pid, uintptr_t actor, uintptr_t root, Vec3& outVel) {
    outVel = {0.0f, 0.0f, 0.0f};
    auto acceptFootVel = [&](const Vec3& v) -> bool {
        if (!IsFiniteVec3(v)) return false;
        float horizSq = v.x * v.x + v.y * v.y;
        float absZ = std::fabs(v.z);
        // Physical PUBG on-foot envelope: <= 1050 cm/s horiz (sprint/boost/vault), <= 1800 cm/s vertical (jump/fall)
        if (horizSq <= 1102500.0f && absZ <= 1800.0f && (horizSq + v.z * v.z) > 64.0f) {
            outVel = v;
            return true;
        }
        return false;
    };

    // 1. Authoritative UCharacterMovementComponent::Velocity (live-verified 0x0518 -> 0x018C, works on simulated proxies!)
    uintptr_t charMove = 0;
    if (Offsets::CharacterMovement != 0 &&
        Memory::Read(pid, actor + Offsets::CharacterMovement, charMove) && Memory::IsValidPtr(charMove)) {
        Vec3 mv{};
        if (Memory::Read(pid, charMove + Offsets::MovementVelocity, mv) && acceptFootVel(mv)) {
            return true;
        }
    }

    // 2. RootComponent::ComponentVelocity (0x02C0)
    if (Memory::IsValidPtr(root)) {
        Vec3 cv{};
        if (Memory::Read(pid, root + Offsets::ComponentVelocity, cv) && acceptFootVel(cv)) {
            return true;
        }
    }

    // 3. AActor::ReplicatedMovement.LinearVelocity (0x0110)
    if (Offsets::ReplicatedMovement != 0) {
        Vec3 rv{};
        if (Memory::Read(pid, actor + Offsets::ReplicatedMovement, rv) && acceptFootVel(rv)) {
            return true;
        }
    }
    return false;
}

// Normalize PUBG Mobile ShadowTrackerExtra::ESTEPoseState (binary-verified from libUE4 v4.7.0 @ 0x0E0DB688):
//   0=Stand, 1=Crouch, 2=Prone, 3=Sprint, 4=CrouchSprint, 5=Crawl, 6=Swim, 7=SwimSprint, 8..10=Dying*
// Protocol pose enum: 0=Stand, 1=Crouch, 2=Prone, 3=InVehicle, 4=Walk, 5=Run, 6=Sprint.
// PoseState stays 0 for standing AND walking/running in v4.7.0, so on-foot movement is classified from horizontal speed.
static uint8_t NormalizePoseState(uint8_t rawPose, bool inVehicle, float horizSpeedCm = 0.0f) {
    if (inVehicle) return 3;
    if (rawPose == 1 || rawPose == 4) return 1; // Crouch / CrouchSprint
    if (rawPose == 2 || rawPose == 5) return 2; // Prone / Crawl
    if (rawPose == 3 || rawPose == 7) return 6; // Sprint / SwimSprint
    if (rawPose == 0 || rawPose == 6) {
        if (horizSpeedCm >= 470.0f) return 6; // Sprint
        if (horizSpeedCm >= 250.0f) return 5; // Run
        if (horizSpeedCm >= 55.0f) return 4;  // Walk
        return 0;                             // Idle stand
    }
    return 0;
}

// Unified single-pass player transform sampler using ONLY live-verified v4.7.0 offsets.
// Eliminates double ComponentToWorld reads (box/skeleton tearing) without fragile unverified bitfield filters.
static bool ReadPlayerWorldPosEx(pid_t pid, uintptr_t actor, float halfH, PlayerPosSample& out) {
    out = PlayerPosSample{};

    uintptr_t mesh = 0;
    if (Offsets::Mesh != 0 && Memory::Read(pid, actor + Offsets::Mesh, mesh) && Memory::IsValidPtr(mesh)) {
        out.meshPtr = mesh;
        FTransform meshCtw{};
        if (Memory::Read(pid, mesh + Offsets::ComponentToWorld, meshCtw) && IsValidTransform(meshCtw)) {
            out.meshCtw = meshCtw;
            out.hasMeshCtw = true;
            out.meshPos = { meshCtw.translation.x, meshCtw.translation.y, meshCtw.translation.z + halfH };
            out.hasMeshPos = true;
        }
        uint8_t recent = 0, visByte = 0, actorHidden = 0;
        bool flagsRead = Memory::Read(pid, mesh + Offsets::MeshRecentlyRendered, recent) &&
                         Memory::Read(pid, mesh + Offsets::SceneCompVisByte, visByte) &&
                         Memory::Read(pid, actor + Offsets::ActorHidden, actorHidden);
        // Rendered-this-frame flags: recently-rendered bit set, component visible and not
        // hidden in game, actor not hidden. A stale or occluded mesh fails this gate.
        bool compVisible = flagsRead && (recent != 0) && ((visByte & 1) != 0) &&
                           ((visByte & 2) == 0) && ((actorHidden & 1) == 0);
        float lastSubmit = 0.0f, lastRender = 0.0f;
        if (Memory::Read(pid, mesh + Offsets::PrimLastSubmitTime, lastSubmit) &&
            Memory::Read(pid, mesh + Offsets::PrimLastRenderOnScreen, lastRender) &&
            std::isfinite(lastSubmit) && std::isfinite(lastRender) &&
            lastSubmit > 0.1f && lastRender > 0.1f) {
            out.hasRenderTimes = true;
            out.lastSubmitTime = lastSubmit;
            out.lastRenderOnScreen = lastRender;
            // Stale/cached at the reader: freshness is verified per-frame against the previous
            // poll in updateTrackedActor so an occluded mesh never keeps a frozen render time.
            out.isVisible = compVisible && (lastRender >= lastSubmit - 0.02f);
        }
    }

    uintptr_t curVeh = 0;
    if (Offsets::CurrentVehicle != 0 &&
        Memory::Read(pid, actor + Offsets::CurrentVehicle, curVeh) &&
        Memory::IsValidPtr(curVeh)) {
        Vec3 vehPos{};
        bool hasVehPos = ReadVehicleWorldPos(pid, curVeh, vehPos);
        bool meshNearVeh = out.hasMeshPos && hasVehPos && (DistMeters(out.meshPos, vehPos) < 12.0f);
        if (hasVehPos && (!out.hasMeshPos || meshNearVeh)) {
            out.inVehicle = true;
            ReadVehicleVelocity(pid, curVeh, out.vel);
            if (meshNearVeh) {
                out.pos = out.meshPos;
                out.rootPos = out.meshPos;
                out.hasRootPos = true;
                return true;
            }
            out.pos = { vehPos.x, vehPos.y, vehPos.z + 95.0f };
            out.rootPos = out.pos;
            out.hasRootPos = true;
            out.hasMeshCtw = false;
            return true;
        }
    }

    // On-foot RootComponent read: prefer RelativeLocation (0x01E4) when unattached (live-verified),
    // falling back to ComponentToWorld (0x0210).
    uintptr_t root = 0;
    if (Memory::Read(pid, actor + Offsets::RootComponent, root) && Memory::IsValidPtr(root)) {
        ReadOnFootVelocity(pid, actor, root, out.vel);
        Vec3 relRot{};
        if (Memory::Read(pid, root + Offsets::RelativeRotation, relRot) && IsFiniteVec3(relRot)) {
            out.lookYaw = NormalizeDeg180(relRot.y);
            uint8_t rvp = 0;
            if (Memory::Read(pid, actor + Offsets::RemoteViewPitch, rvp) && rvp != 0) {
                out.lookPitch = NormalizeDeg180(static_cast<float>(rvp) * (360.0f / 256.0f));
            } else {
                out.lookPitch = NormalizeDeg180(relRot.x);
            }
            out.hasLookDir = (std::fabs(out.lookPitch) <= 92.0f);
        }
        uintptr_t parent = 0;
        bool attached = Memory::Read(pid, root + Offsets::AttachParent, parent) && Memory::IsValidPtr(parent);
        if (!attached) {
            Vec3 rel{};
            if (Memory::Read(pid, root + Offsets::RelativeLocation, rel) && IsValidWorldPos(rel)) {
                out.rootPos = rel;
                out.hasRootPos = true;
            }
        }
        if (!out.hasRootPos && Offsets::ComponentToWorld != 0) {
            FTransform rctw{};
            if (Memory::Read(pid, root + Offsets::ComponentToWorld, rctw) && IsValidTransform(rctw)) {
                out.rootPos = rctw.translation;
                out.hasRootPos = true;
            }
        }
    }

    // Prefer rendered Mesh world center whenever Mesh is aligned with RootComponent (<= 2.8m)
    // so boxes stay grounded tightly to the visible character model; drop stale sky meshCtw when diverged!
    if (out.hasRootPos && out.hasMeshPos) {
        if (DistMeters(out.rootPos, out.meshPos) <= 2.8f) {
            out.pos = out.meshPos;
            return true;
        }
        out.hasMeshCtw = false;
    }
    if (out.hasRootPos) {
        out.pos = out.rootPos;
        return true;
    }
    if (out.hasMeshPos) {
        out.pos = out.meshPos;
        out.rootPos = out.meshPos;
        out.hasRootPos = true;
        return true;
    }
    if (ReadActorWorldPos(pid, actor, out.pos)) {
        out.rootPos = out.pos;
        out.hasRootPos = true;
        return true;
    }
    return false;
}

static bool ReadPlayerWorldPos(pid_t pid, uintptr_t actor, float halfH, Vec3& outPos, bool& outInVehicle) {
    PlayerPosSample s{};
    if (!ReadPlayerWorldPosEx(pid, actor, halfH, s)) return false;
    outPos = s.pos;
    outInVehicle = s.inVehicle;
    return true;
}

static bool IsItemPickedUp(pid_t pid, uintptr_t actor) {
    uint8_t canPick = 1, pickedUp = 0;
    if (Memory::Read(pid, actor + Offsets::bCanBePickUp, canPick) &&
        Memory::Read(pid, actor + Offsets::bHasBeenPickedUp, pickedUp)) {
        return (canPick == 0 && pickedUp == 1);
    }
    return false;
}

enum class ActorKind : uint8_t {
    IGNORE = 0,
    CAMERA,
    PLAYER,
    VEHICLE,
    PICKUP,
    BATCH_PICKUP,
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
    bool hasFixedPos = false;
    Vec3 fixedPos{};
    float scanDist = 0.0f;
    char label[19]{};
};

static bool IsTrainingTargetClass(const std::string& low) {
    bool match = low.find("modeltarget") != std::string::npos ||
                 low.find("trainingtarget") != std::string::npos ||
                 low.find("trainingdummy") != std::string::npos ||
                 low.find("targetdummy") != std::string::npos ||
                 low.find("shootingtarget") != std::string::npos ||
                 low.find("trainingbot") != std::string::npos ||
                 low.find("trainingai") != std::string::npos ||
                 (low.find("target") != std::string::npos && low.find("model") != std::string::npos);
    if (!match) return false;
    return low.find("plate") == std::string::npos &&
           low.find("board") == std::string::npos &&
           low.find("panel") == std::string::npos &&
           low.find("widget") == std::string::npos &&
           low.find("manager") == std::string::npos &&
           low.find("spawner") == std::string::npos &&
           low.find("trigger") == std::string::npos &&
           low.find("zone") == std::string::npos &&
           low.find("volume") == std::string::npos &&
           low.find("controller") == std::string::npos &&
           low.find("sound") == std::string::npos &&
           low.find("bullet") == std::string::npos;
}

// Accurate multi-signal Real Player vs Bot / Super-Bot (ML-AI) classifier using live-verified v4.7.0 offsets.
static bool HasNonEmptyFString(pid_t pid, uintptr_t fstrAddr) {
    if (!fstrAddr) return false;
    uintptr_t dataPtr = 0;
    int32_t count = 0;
    if (!Memory::Read(pid, fstrAddr, dataPtr) || !Memory::IsValidPtr(dataPtr)) return false;
    if (!Memory::Read(pid, fstrAddr + sizeof(uintptr_t), count) || count <= 1 || count > 256) return false;
    uint16_t firstChar = 0;
    if (!Memory::Read(pid, dataPtr, firstChar)) return false;
    // Reject empty or literal "0" placeholder strings
    if (firstChar == 0) return false;
    if (count == 2 && firstChar == '0') return false;
    return true;
}

static bool HasValidUidFString(pid_t pid, uintptr_t fstrAddr) {
    if (!fstrAddr) return false;
    uintptr_t dataPtr = 0;
    int32_t count = 0;
    if (!Memory::Read(pid, fstrAddr, dataPtr) || !Memory::IsValidPtr(dataPtr)) return false;
    if (!Memory::Read(pid, fstrAddr + sizeof(uintptr_t), count) || count < 5 || count > 256) return false;
    uint16_t firstChar = 0;
    if (!Memory::Read(pid, dataPtr, firstChar) || firstChar == 0) return false;
    return true;
}

static uintptr_t ResolveBotPlayerState(pid_t pid, uintptr_t actor) {
    uintptr_t ps = 0;
    if (!Memory::Read(pid, actor + Offsets::STExtraPlayerState, ps) || !Memory::IsValidPtr(ps)) {
        ps = 0;
        Memory::Read(pid, actor + Offsets::PawnPlayerState, ps);
    }
    return Memory::IsValidPtr(ps) ? ps : 0;
}

static bool IsBotActorVerified(pid_t pid, uintptr_t actor, uintptr_t gNames, bool nameLoaded,
                               bool humanPsSeen) {
    // 1. Direct AUAECharacter AI bools: bIsAI (0x0A50), bIsMLAI (0x0A51), bIsAIWithPet (0x0A52)
    uint8_t aiFlags[3]{};
    if (ReadBytes(pid, actor + Offsets::bIsAI, aiFlags, sizeof(aiFlags))) {
        if (aiFlags[0] == 1 || aiFlags[1] == 1 || aiFlags[2] == 1) return true;
    }

    // 2. Actor instance name + class & superclass chain check (AIPlayer / Training Grounds ModelTarget dummies)
    if (gNames) {
        int32_t objNameIdx = 0;
        if (Memory::Read(pid, actor + Offsets::UObjectName, objNameIdx)) {
            std::string objLow = ToLowerAscii(GetFName(pid, gNames, objNameIdx));
            if (objLow.find("aiplayer") != std::string::npos ||
                objLow.find("pawn_ai") != std::string::npos ||
                IsTrainingTargetClass(objLow)) {
                return true;
            }
        }
        uintptr_t curCls = 0;
        Memory::Read(pid, actor + Offsets::UObjectClass, curCls);
        for (int hop = 0; hop < 4 && Memory::IsValidPtr(curCls); ++hop) {
            int32_t clsNameIdx = 0;
            if (Memory::Read(pid, curCls + Offsets::UObjectName, clsNameIdx)) {
                std::string clsLow = ToLowerAscii(GetFName(pid, gNames, clsNameIdx));
                if (clsLow.find("aiplayer") != std::string::npos ||
                    clsLow.find("pawn_ai") != std::string::npos ||
                    IsTrainingTargetClass(clsLow)) {
                    return true;
                }
            }
            uintptr_t superCls = 0;
            if (!Memory::Read(pid, curCls + Offsets::UStructSuperStruct, superCls) || superCls == curCls) break;
            curCls = superCls;
        }
    }

    // 3. PlayerState / UAEPlayerState ground-truth bot & Super-Bot (ML-AI) signals.
    // Classic AI bots (BP_PlayerPawn_C with generated names and a valid CharPlayerUID) carry NO
    // PlayerState pointer at all — real humans always do, so a missing one is the bot tell.
    uintptr_t ps = ResolveBotPlayerState(pid, actor);
    if (ps) {
        // APlayerState::bIsABot (bit 2 = 0x04 at 0x04DC)
        uint8_t psBits = 0;
        if (Memory::Read(pid, ps + Offsets::PS_bIsABot, psBits) && ((psBits & 0x04u) != 0)) {
            return true;
        }
        // UAEPlayerState ML-AI / Super-Bot markers (non-zero ONLY on ML-AI bots!)
        uint64_t mlaiUid = 0;
        if (Memory::Read(pid, ps + Offsets::PS_MLAIDisplayUID, mlaiUid) && mlaiUid != 0) {
            return true;
        }
        if (HasNonEmptyFString(pid, ps + Offsets::PS_MLAIStringUID)) {
            return true;
        }
    }

    // 4. Direct character PlayerUID (0x0998) + PlayerState UID/OpenID check (runs even when ps == nullptr!)
    // Once PlayerName has replicated, real human players carry a valid >=4-char UID while bots have empty UID.
    if (nameLoaded) {
        if (!ps && !humanPsSeen) {
            return true; // no PlayerState ever seen on a named actor -> classic AI bot
        }
        bool hasHumanUid = HasValidUidFString(pid, actor + Offsets::CharPlayerUID);
        if (!hasHumanUid && Memory::IsValidPtr(ps)) {
            uint64_t realUid = 0;
            if ((Memory::Read(pid, ps + Offsets::PS_UID, realUid) && realUid >= 100000ULL) ||
                HasValidUidFString(pid, ps + Offsets::PS_PlayerUID) ||
                HasValidUidFString(pid, ps + Offsets::PS_OpenID)) {
                hasHumanUid = true;
            }
        }
        if (!hasHumanUid) {
            return true;
        }
    }
    return false;
}

static bool IsNonCombatCharacter(const std::string& low) {
    if (IsTrainingTargetClass(low)) return false;
    return low.find("pet") != std::string::npos ||
           low.find("ghost") != std::string::npos ||
           low.find("uav") != std::string::npos ||
           low.find("airplane") != std::string::npos ||
           low.find("lobby") != std::string::npos ||
           low.find("simplecharacter") != std::string::npos ||
           low.find("minitv") != std::string::npos ||
           low.find("emote") != std::string::npos ||
           low.find("clone") != std::string::npos ||
           low.find("dummy") != std::string::npos ||
           low.find("spectator") != std::string::npos ||
           low.find("exhibit") != std::string::npos ||
           low.find("gmcheat") != std::string::npos ||
           low.find("bearer") != std::string::npos ||
           low.find("companion") != std::string::npos ||
           low.find("datamgr") != std::string::npos ||
           low.find("manager") != std::string::npos;
}

static void FormatVehicleLabel(const std::string& low, const std::string& raw, char outLabel[19]) {
    struct VEntry { const char* key; const char* label; };
    static constexpr VEntry kVehicles[] = {
        {"uaz", "UAZ"}, {"dacia", "Dacia"}, {"buggy", "Buggy"},
        {"motorcyclecart", "Sidecar"}, {"motocyclecart", "Sidecar"},
        {"motorcycle", "Bike"}, {"motocycle", "Bike"}, {"bike", "Bike"},
        {"brdm", "BRDM"}, {"coupe", "Coupe"}, {"mirado", "Mirado"},
        {"rony", "Rony"}, {"ladaniva", "Niva"}, {"minibus", "MiniBus"},
        {"pickup_0", "Pickup"}, {"pickup", "Pickup"}, {"tuk", "Tukshai"},
        {"monster", "Monster"}, {"bigfoot", "Monster"}, {"snowmobile", "Snowmobile"},
        {"snowbike", "Snowbike"}, {"scooter", "Scooter"}, {"pg117", "Boat"},
        {"boat", "Boat"}, {"aquarail", "Aquarail"}, {"glider", "Glider"},
        {"bicycle", "Bicycle"}, {"atv", "ATV"}, {"utv", "UTV"},
        {"porter", "Porter"}, {"blanc", "Blanc"}, {"pillar", "Pillar"},
        {"penguincart", "PenguinCart"}, {"reindeer", "Reindeer"},
        {"horse", "Horse"}, {"mammoth", "Mammoth"}, {"mecha", "Mecha"},
        {"helicopter", "Heli"}, {"tank", "Tank"},
    };
    for (const auto& v : kVehicles) {
        if (low.find(v.key) != std::string::npos) {
            strncpy(outLabel, v.label, 18);
            outLabel[18] = '\0';
            return;
        }
    }
    std::string s = raw;
    if (s.rfind("BP_", 0) == 0) s = s.substr(3);
    if (s.rfind("VH_", 0) == 0) s = s.substr(3);
    if (s.rfind("Vehicle_", 0) == 0) s = s.substr(8);
    size_t cut = s.rfind("_C");
    if (cut != std::string::npos && cut > 0) s = s.substr(0, cut);
    if (s.empty()) s = "Vehicle";
    strncpy(outLabel, s.c_str(), 18);
    outLabel[18] = '\0';
}

static uint8_t CategoryFromItemId(int32_t id) {
    if (id >= 100000 && id < 200000) return 0;
    if (id >= 200000 && id < 300000) return 3;
    if (id >= 300000 && id < 400000) return 0;
    if (id >= 400000 && id < 500000) return 1;
    if (id >= 500000 && id < 600000) return 3;
    if (id >= 600000 && id < 700000) return 2;
    return 0;
}

static ClassMeta ClassifyClassName(const std::string& nm) {
    ClassMeta meta{};
    if (nm.empty() || nm.rfind("Default__", 0) == 0) return meta;
    std::string low = ToLowerAscii(nm);

    if (low.find("cameramanager") != std::string::npos) {
        meta.kind = ActorKind::CAMERA;
        return meta;
    }

    if ((low.find("playerpawn") != std::string::npos ||
         low.find("stextraplayercharacter") != std::string::npos ||
         low.find("playercharacter") != std::string::npos ||
         low.find("aiplayer") != std::string::npos ||
         IsTrainingTargetClass(low)) &&
        !IsNonCombatCharacter(low)) {
        meta.kind = ActorKind::PLAYER;
        return meta;
    }

    if (low.find("batchpickupwrapper") != std::string::npos) {
        meta.kind = ActorKind::BATCH_PICKUP;
        return meta;
    }

    if ((low.find("projmortar") != std::string::npos || low.find("mortarshell") != std::string::npos)
        && low.find("wrapper") == std::string::npos) {
        meta.kind = ActorKind::GRENADE; meta.category = 5;
        strncpy(meta.label, "MORTAR", 18); return meta;
    }
    if (low.find("mortar_he") != std::string::npos || low.find("mortarammo") != std::string::npos) {
        meta.kind = ActorKind::PICKUP; meta.category = 1; meta.itemId = 602901;
        strncpy(meta.label, "Mortar HE", 18); return meta;
    }
    if (low.find("other_mortar_wrapper") != std::string::npos ||
        (low.find("mortar") != std::string::npos && low.find("wrapper") != std::string::npos)) {
        meta.kind = ActorKind::PICKUP; meta.category = 1; meta.itemId = 109001;
        strncpy(meta.label, "Mortar", 18); return meta;
    }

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

    if (low.find("stextravehicle") != std::string::npos || low.find("wheeledvehicle") != std::string::npos ||
        low.find("biovehicle") != std::string::npos || low.find("penguincart") != std::string::npos ||
        low.find("reindeer") != std::string::npos || low.find("horsevehicle") != std::string::npos ||
        low.find("amphibious") != std::string::npos || low.find("trackedvehicle") != std::string::npos ||
        low.find("vh_") != std::string::npos || low.find("vehicle_") != std::string::npos ||
        low.find("mirado") != std::string::npos || low.find("rony_") != std::string::npos ||
        low.find("ladaniva") != std::string::npos || low.find("aquarail") != std::string::npos ||
        low.find("pickup_0") != std::string::npos || low.find("buggy") != std::string::npos ||
        low.find("dacia") != std::string::npos || low.find("uaz") != std::string::npos ||
        low.find("couperb") != std::string::npos || low.find("brdm") != std::string::npos ||
        low.find("scooter") != std::string::npos || low.find("motocycle") != std::string::npos ||
        low.find("motorcycle") != std::string::npos || low.find("minibus") != std::string::npos ||
        low.find("pg117") != std::string::npos || low.find("snowbike") != std::string::npos ||
        low.find("snowmobile") != std::string::npos || low.find("tuk_") != std::string::npos ||
        low.find("glider") != std::string::npos || low.find("bigfoot") != std::string::npos ||
        low.find("monstertruck") != std::string::npos || low.find("porter_") != std::string::npos) {
        if (low.find("anim") == std::string::npos && low.find("component") == std::string::npos &&
            low.find("controller") == std::string::npos && low.find("strategy") == std::string::npos &&
            low.find("wheel") == std::string::npos && low.find("manager") == std::string::npos &&
            low.find("spawner") == std::string::npos && low.find("handle") == std::string::npos &&
            low.find("audio") == std::string::npos && low.find("ability") == std::string::npos &&
            low.find("effect") == std::string::npos && low.find("dust") == std::string::npos &&
            low.find("proxy") == std::string::npos && low.find("ui") == std::string::npos &&
            low.find("skill_") == std::string::npos) {
            meta.kind = ActorKind::VEHICLE;
            meta.category = 4;
            FormatVehicleLabel(low, nm, meta.label);
            return meta;
        }
    }

    if (low.find("airdropbox") != std::string::npos || low.find("airdroplistwrapper") != std::string::npos) {
        meta.kind = ActorKind::BOX; meta.category = 1;
        strncpy(meta.label, "AirDrop", 18); return meta;
    }
    if (low.find("playerdeadinventorybox") != std::string::npos || low.find("pickuplistwrapperactor") != std::string::npos) {
        meta.kind = ActorKind::BOX; meta.category = 1;
        strncpy(meta.label, "Death Box", 18); return meta;
    }

    if (low.find("pickupwrapperactor") != std::string::npos || low.find("pickup") != std::string::npos ||
        low.find("_wrapper_c") != std::string::npos || low.find("bp_ammo_") != std::string::npos ||
        low.find("bp_mzj_") != std::string::npos || low.find("bp_qk_") != std::string::npos ||
        low.find("bp_qt_") != std::string::npos || low.find("bp_dj_") != std::string::npos ||
        low.find("bp_wb_") != std::string::npos) {
        if (low.find("component") == std::string::npos && low.find("proxy") == std::string::npos &&
            low.find("manager") == std::string::npos && low.find("area") == std::string::npos) {
            meta.kind = ActorKind::PICKUP;
            LookupItemByClassLower(low, meta.category, meta.label, meta.itemId);
            return meta;
        }
    }

    return meta;
}

static ClassMeta ClassifyClassWithSuper(pid_t pid, uintptr_t gNames, uintptr_t cls) {
    ClassMeta meta{};
    if (!gNames || !Memory::IsValidPtr(cls)) return meta;

    int32_t clsNameIdx = 0;
    std::string leafName;
    if (Memory::Read(pid, cls + Offsets::UObjectName, clsNameIdx)) {
        leafName = GetFName(pid, gNames, clsNameIdx);
        meta = ClassifyClassName(leafName);
        if (meta.kind != ActorKind::IGNORE) return meta;
    }

    std::string leafLow = ToLowerAscii(leafName);
    if (IsNonCombatCharacter(leafLow)) return meta;

    uintptr_t cur = cls;
    for (int depth = 0; depth < 10; ++depth) {
        uintptr_t superCls = 0;
        std::string sName;
        for (uintptr_t superOff : { Offsets::UStructSuperStruct, static_cast<uintptr_t>(0x0040) }) {
            uintptr_t cand = 0;
            int32_t sIdx = 0;
            if (Memory::Read(pid, cur + superOff, cand) && Memory::IsValidPtr(cand) && cand != cur &&
                Memory::Read(pid, cand + Offsets::UObjectName, sIdx) && sIdx > 0 && sIdx < 2000000) {
                std::string nm = GetFName(pid, gNames, sIdx);
                if (!nm.empty() && std::isalpha(static_cast<unsigned char>(nm[0]))) {
                    superCls = cand;
                    sName = std::move(nm);
                    break;
                }
            }
        }
        if (!superCls || sName.empty()) break;
        cur = superCls;
        if (sName == "Actor" || sName == "Object" || sName == "Pawn") break;

        if (sName == "STExtraVehicleBase" || sName == "STExtraWheeledVehicle" ||
            sName == "STExtraMotorVehicle" || sName == "WheeledVehicle" ||
            sName == "BioVehicleBase" || sName == "STExtraFloatingVehicle" ||
            sName == "STExtraAmphibiousVehicle" || sName == "TrackedVehicle") {
            meta.kind = ActorKind::VEHICLE;
            meta.category = 4;
            FormatVehicleLabel(leafLow, leafName, meta.label);
            return meta;
        }
        if (sName == "BatchPickupWrapperActor") {
            meta.kind = ActorKind::BATCH_PICKUP;
            return meta;
        }
        if (sName == "AirDropBoxActor" || sName == "AirDropListWrapperActor") {
            meta.kind = ActorKind::BOX;
            meta.category = 1;
            strncpy(meta.label, "AirDrop", 18);
            return meta;
        }
        if (sName == "PickUpListWrapperActor") {
            meta.kind = ActorKind::BOX;
            meta.category = 1;
            strncpy(meta.label, "Death Box", 18);
            return meta;
        }
        if (sName == "PickUpWrapperActor" || sName == "MultiPickUpWrapperActor") {
            meta.kind = ActorKind::PICKUP;
            LookupItemByClassLower(leafLow, meta.category, meta.label, meta.itemId);
            return meta;
        }
        if (sName == "STExtraPlayerCharacter" ||
            (sName == "STExtraBaseCharacter" && IsTrainingTargetClass(leafLow))) {
            meta.kind = ActorKind::PLAYER;
            return meta;
        }
        if (sName == "PlayerCameraManager" || sName == "STExtraPlayerCameraManager") {
            meta.kind = ActorKind::CAMERA;
            return meta;
        }
        if (sName == "EliteProjectile" || sName == "STExtraProjectileBase") {
            meta.kind = ActorKind::GRENADE;
            meta.category = 5;
            strncpy(meta.label, "GRENADE", 18);
            return meta;
        }
    }
    return meta;
}

struct BatchScratch {
    std::vector<uint8_t> idBuf;
    std::vector<FTransform> tfBuf;
    std::vector<uint8_t> hidBuf;
};

static void ExpandBatchPickup(pid_t pid, uintptr_t batchObj, const Vec3& refCamPos, bool hasRefPos,
                              BatchScratch& scratch, std::vector<CachedWorldObj>& outItems) {
    uintptr_t idsPtr = 0, tfPtr = 0, hidPtr = 0;
    int32_t idsCnt = 0, tfCnt = 0, hidCnt = 0;
    if (!Memory::Read(pid, batchObj + Offsets::BatchDefineIDs, idsPtr) ||
        !Memory::Read(pid, batchObj + Offsets::BatchDefineIDs + sizeof(uintptr_t), idsCnt) ||
        !Memory::Read(pid, batchObj + Offsets::BatchTransforms, tfPtr) ||
        !Memory::Read(pid, batchObj + Offsets::BatchTransforms + sizeof(uintptr_t), tfCnt)) {
        return;
    }
    if (!Memory::IsValidPtr(idsPtr) || !Memory::IsValidPtr(tfPtr)) return;
    int32_t n = std::min(idsCnt, tfCnt);
    if (n <= 0 || n > 512) return;

    Memory::Read(pid, batchObj + Offsets::BatchHiddenFlags, hidPtr);
    Memory::Read(pid, batchObj + Offsets::BatchHiddenFlags + sizeof(uintptr_t), hidCnt);

    scratch.idBuf.resize(static_cast<size_t>(n) * 24);
    scratch.tfBuf.resize(static_cast<size_t>(n));
    if (!ReadBytes(pid, idsPtr, scratch.idBuf.data(), scratch.idBuf.size()) ||
        !ReadBytes(pid, tfPtr, scratch.tfBuf.data(), static_cast<size_t>(n) * sizeof(FTransform))) {
        return;
    }

    scratch.hidBuf.clear();
    if (Memory::IsValidPtr(hidPtr) && hidCnt >= n && hidCnt <= 512) {
        scratch.hidBuf.resize(static_cast<size_t>(n));
        if (!ReadBytes(pid, hidPtr, scratch.hidBuf.data(), scratch.hidBuf.size())) scratch.hidBuf.clear();
    }

    Vec3 actorPos{};
    bool hasActorPos = ReadActorWorldPos(pid, batchObj, actorPos);

    for (int32_t i = 0; i < n && outItems.size() < 600; ++i) {
        if (!scratch.hidBuf.empty() && scratch.hidBuf[i] != 0) continue;

        int32_t typeSpecId = 0;
        memcpy(&typeSpecId, scratch.idBuf.data() + static_cast<size_t>(i) * 24 + 4, sizeof(int32_t));
        if (typeSpecId <= 0) continue;

        Vec3 pos = scratch.tfBuf[i].translation;
        if (!IsFiniteVec3(pos)) continue;
        if (hasActorPos && std::fabs(pos.x) < 15000.0f && std::fabs(pos.y) < 15000.0f &&
            (std::fabs(actorPos.x) > 15000.0f || std::fabs(actorPos.y) > 15000.0f)) {
            pos.x += actorPos.x;
            pos.y += actorPos.y;
            pos.z += actorPos.z;
        }
        if (!IsValidWorldPos(pos)) continue;
        float distM = hasRefPos ? DistMeters(refCamPos, pos) : 0.0f;
        if (hasRefPos && distM > 320.0f) continue;

        CachedWorldObj w{};
        w.addr = batchObj;
        w.itemId = typeSpecId;
        w.hasFixedPos = true;
        w.fixedPos = pos;
        w.scanDist = distM;
        if (!LookupItemById(typeSpecId, w.category, w.label)) {
            if (typeSpecId < 100000 || typeSpecId >= 700000) continue;
            w.category = CategoryFromItemId(typeSpecId);
            snprintf(w.label, sizeof(w.label), "Item %d", typeSpecId);
        }
        outItems.push_back(w);
    }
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
static std::atomic<float> gCamX{0.0f}, gCamY{0.0f}, gCamZ{0.0f};
static std::atomic<bool> gHasCamPos{false};
static std::atomic<bool> gScanItems{true};
static std::atomic<bool> gScanVehicles{true};
static std::atomic<bool> gWebRadarEnabled{false};
static std::mutex gWebRadarMtx;
static std::string gWebRadarJson = "{\"active\":false,\"players\":[],\"vehicles\":[],\"grenades\":[]}";

static bool RayIntersectsSphere(const Vec3& a, const Vec3& b, const Vec3& center, float radiusCm) {
    float abx = b.x - a.x, aby = b.y - a.y, abz = b.z - a.z;
    float abLenSq = abx * abx + aby * aby + abz * abz;
    if (abLenSq < 1.0f) return false;
    float acx = center.x - a.x, acy = center.y - a.y, acz = center.z - a.z;
    float t = std::clamp((acx * abx + acy * aby + acz * abz) / abLenSq, 0.0f, 1.0f);
    float px = a.x + abx * t - center.x;
    float py = a.y + aby * t - center.y;
    float pz = a.z + abz * t - center.z;
    return (px * px + py * py + pz * pz) <= (radiusCm * radiusCm);
}

// Smart angular recoil predictor (deg/tick at 50Hz) incorporating:
//  1) Equipped weapon profile + live ShootInterval bolt-action detection
//  2) Live attachment multiplier (AccessoriesVRecoilFactor: compensator / foregrip / stock)
//  3) Local stance (Stand / Crouch / Prone / In-Vehicle)
//  4) Active scope bracket (Hipfire / Red Dot / 2x / 3x / 4x / 6x / 8x)
//  5) Enemy distance (gentler CQB, tighter vertical anchor on mid/long-range targets)
//  6) User slider trim (0 = pure Smart Auto, +1..+30 = additive boost)
static float ComputeSmartRecoilDegPerTick(const char* wpnName, float shootIntervalSec,
                                          float accVRecoilFactor, uint8_t localPose,
                                          bool inVehicle, float povFov, bool isAds,
                                          float enemyDistM, const Proto::TouchAimConfig& cfg) {
    bool smartEnabled = (cfg.aimFlags & Proto::AIM_OPT_PER_WEAPON_RECOIL) != 0;
    float userSlider = std::clamp(cfg.recoilComp, 0.0f, 30.0f);

    if (!smartEnabled) {
        if (userSlider <= 0.01f) return 0.0f;
        return std::clamp(userSlider * 0.014f, 0.0f, 0.65f);
    }

    // Bolt-action / pump-action detection via live ShootInterval (>= 0.45s/shot)
    if (shootIntervalSec >= 0.45f && shootIntervalSec <= 5.0f) {
        return 0.0f;
    }

    // 1. Per-weapon base vertical climb in degrees per 20ms tick (empirically calibrated to live PUBG v4.7.0)
    float baseDeg = 0.365f; // Default 5.56 AR baseline (M416 standing ~18 deg/s)
    if (wpnName && wpnName[0] != '\0') {
        std::string w = ToLowerAscii(wpnName);
        // Zero continuous spray pull for bolt-action snipers, shotguns & crossbow
        if (w.find("awm") != std::string::npos || w.find("kar98") != std::string::npos ||
            (w.find("m24") != std::string::npos && w.find("m249") == std::string::npos) ||
            w.find("mosin") != std::string::npos || w.find("amr") != std::string::npos ||
            w.find("win94") != std::string::npos || w.find("s1897") != std::string::npos ||
            w.find("s686") != std::string::npos || w.find("dbs") != std::string::npos ||
            w.find("crossbow") != std::string::npos) {
            return 0.0f;
        }
        if (w.find("mk14") != std::string::npos) baseDeg = 0.560f;
        else if (w.find("m762") != std::string::npos || w.find("beryl") != std::string::npos) baseDeg = 0.520f;
        else if (w.find("groza") != std::string::npos) baseDeg = 0.485f;
        else if (w.find("akm") != std::string::npos) baseDeg = 0.470f;
        else if (w.find("mg3") != std::string::npos) baseDeg = 0.460f;
        else if (w.find("ace32") != std::string::npos || w.find("honey") != std::string::npos) baseDeg = 0.430f;
        else if (w.find("slr") != std::string::npos || w.find("sks") != std::string::npos) baseDeg = 0.415f;
        else if (w.find("mk47") != std::string::npos || w.find("mutant") != std::string::npos) baseDeg = 0.400f;
        else if (w.find("famas") != std::string::npos) baseDeg = 0.390f;
        else if (w.find("m249") != std::string::npos || w.find("dp28") != std::string::npos || w.find("dp-28") != std::string::npos) baseDeg = 0.380f;
        else if (w.find("m416") != std::string::npos) baseDeg = 0.365f;
        else if (w.find("scar") != std::string::npos || w.find("aug") != std::string::npos ||
                 w.find("qbz") != std::string::npos || w.find("g36") != std::string::npos ||
                 w.find("m16") != std::string::npos) baseDeg = 0.345f;
        else if (w.find("tommy") != std::string::npos || w.find("thompson") != std::string::npos ||
                 w.find("p90") != std::string::npos) baseDeg = 0.285f;
        else if (w.find("vector") != std::string::npos || w.find("uzi") != std::string::npos ||
                 w.find("mini14") != std::string::npos || w.find("qbu") != std::string::npos ||
                 w.find("mk12") != std::string::npos) baseDeg = 0.245f;
        else if (w.find("ump") != std::string::npos || w.find("bizon") != std::string::npos ||
                 w.find("pp-19") != std::string::npos || w.find("mp5") != std::string::npos ||
                 w.find("vss") != std::string::npos) baseDeg = 0.205f;
    }

    // 2. Live attachment factor (compensator + vertical/half grip + stock), bounded so heavy kits stay crisp
    float attMult = (accVRecoilFactor >= 0.45f && accVRecoilFactor <= 1.25f)
        ? std::clamp(accVRecoilFactor, 0.65f, 1.15f)
        : 1.0f;

    // 3. Stance / vehicle factor
    float stanceMult = 1.0f;
    if (inVehicle) {
        stanceMult = 1.18f;
    } else if (localPose == 2) { // Prone
        stanceMult = 0.55f;
    } else if (localPose == 1) { // Crouch
        stanceMult = 0.76f;
    }

    // 4. Scope bracket factor (hipfire needs gentler pull; 3x/4x/6x need stronger vertical pin)
    int scopeIdx = TouchAim::ClassifyScopeBracket(povFov, isAds);
    static constexpr float kScopeMult[7] = {
        0.60f, // 0: Hipfire
        0.95f, // 1: Red Dot / Holo / Iron
        1.02f, // 2: 2x
        1.08f, // 3: 3x
        1.15f, // 4: 4x
        1.26f, // 5: 6x
        1.20f  // 6: 8x / 15x
    };
    float scopeMult = kScopeMult[std::clamp(scopeIdx, 0, 6)];

    // 5. Enemy distance factor: gentler in CQB (<25m) so shots don't pull into feet; tighter at long range (>80m)
    float distMult = 1.0f;
    if (enemyDistM > 0.5f) {
        if (enemyDistM < 25.0f) {
            distMult = 0.78f + (enemyDistM / 25.0f) * 0.22f; // 0.78 .. 1.00
        } else if (enemyDistM > 80.0f) {
            distMult = 1.0f + std::clamp((enemyDistM - 80.0f) / 170.0f, 0.0f, 1.0f) * 0.24f; // 1.00 .. 1.24
        }
    }

    // 6. User trim slider: 0 ("Auto") = 1.00x, +1..+30 = +4.0% per step
    float trimMult = 1.0f + userSlider * 0.040f;

    return std::clamp(baseDeg * attMult * stanceMult * scopeMult * distMult * trimMult, 0.0f, 1.15f);
}

static bool IsBoxEmpty(pid_t pid, uintptr_t boxAddr) {
    if (!Memory::IsValidPtr(boxAddr)) return false;
    int32_t cnt = -1;
    if (!Memory::Read(pid, boxAddr + Offsets::PickUpDataList + sizeof(uintptr_t), cnt)) return false;
    return cnt == 0;
}

static bool IsLowLevelLoot(int32_t id, uint8_t /*cat*/, const char* label) {
    switch (id) {
        case 501001: case 501002: case 501004: case 501005: // Bag Lv1/Lv2
        case 502001: case 502002: case 502005:              // Helmet Lv1/Lv2
        case 503001: case 503002:                           // Vest Lv1/Lv2
        case 601004: case 602005:                           // Bandage / Apple
        case 301001: case 304001: case 305001: case 307001: // 9mm / 12G / .45 / Bolt
        case 106001: case 106002: case 106003: case 106004:
        case 106005: case 106006: case 106008: case 106010: // Pistols
        case 107001: case 108001: case 108003: case 108004: // Melee
        case 104001: case 104002: case 104003:              // Basic shotguns
        case 201001: case 201012: case 204014: case 205004: // Choke/Duckbill/Loops/Quiver
            return true;
        default:
            break;
    }
    if (label && label[0] != '\0') {
        if (strstr(label, "Lv1") != nullptr || strstr(label, "Lv2") != nullptr ||
            strcmp(label, "Bandage") == 0 || strcmp(label, "Crowbar") == 0 ||
            strcmp(label, "Machete") == 0 || strcmp(label, "Sickle") == 0 ||
            strcmp(label, "Pan") == 0 || strcmp(label, "9mm") == 0 ||
            strcmp(label, ".45 ACP") == 0 || strcmp(label, "12 Gauge") == 0) {
            return true;
        }
    }
    return false;
}

static void WebRadarThread() {
    static constexpr const char kRadarHtml[] =
        "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
        "<title>Cryonex Tactical Radar</title><style>body{margin:0;background:#0a0f18;color:#e5eefc;font-family:sans-serif;display:flex;flex-direction:column;align-items:center;}"
        "#bar{padding:8px 14px;font-size:13px;color:#7df9ff;letter-spacing:1px}canvas{background:#0f1726;border:1px solid #1e2d44;border-radius:10px;max-width:96vw;max-height:84vh}</style></head>"
        "<body><div id=bar>CRYONEX 2D TACTICAL RADAR &bull; LAN :27016</div><canvas id=c width=640 height=640></canvas><script>"
        "const c=document.getElementById('c'),x=c.getContext('2d'),b=document.getElementById('bar');"
        "async function tick(){try{const r=await fetch('/api/radar');const d=await r.json();"
        "x.clearRect(0,0,640,640);x.strokeStyle='#1c2a3e';x.lineWidth=1;"
        "for(let rad of [80,160,240,300]){x.beginPath();x.arc(320,320,rad,0,7);x.stroke();}"
        "x.beginPath();x.moveTo(320,20);x.lineTo(320,620);x.moveTo(20,320);x.lineTo(620,320);x.stroke();"
        "x.fillStyle='#4ade80';x.beginPath();x.arc(320,320,5,0,7);x.fill();"
        "if(d.active){const sc=300/200;b.textContent='CRYONEX RADAR | Players: '+d.players.length+' | Veh: '+d.vehicles.length+' | Danger: '+d.grenades.length;"
        "for(const v of d.vehicles){const px=320+v.rx*300,py=320-v.ry*300;x.fillStyle='#38bdf8';x.fillRect(px-3,py-3,6,6);x.fillText(v.l,px+6,py+3);}"
        "for(const g of d.grenades){const px=320+g.rx*300,py=320-g.ry*300;x.fillStyle='#facc15';x.beginPath();x.arc(px,py,5,0,7);x.fill();x.fillText(g.l,px+7,py+3);}"
        "for(const p of d.players){const px=320+p.rx*300,py=320-p.ry*300;x.fillStyle=p.vis?'#ef4444':(p.bot?'#94a3b8':'#fb923c');x.beginPath();x.arc(px,py,5,0,7);x.fill();"
        "x.fillStyle='#e2e8f0';x.fillText(Math.round(p.d)+'m',px+7,py+3);}"
        "}else{b.textContent='CRYONEX RADAR | Waiting for match...';}}catch(e){}setTimeout(tick,120);}tick();</script></body></html>";

    int listenFd = -1;
    auto closeSrv = [&]() {
        if (listenFd >= 0) { close(listenFd); listenFd = -1; }
    };
    while (gRunning.load()) {
        if (!gWebRadarEnabled.load()) {
            closeSrv();
            usleep(200000);
            continue;
        }
        if (listenFd < 0) {
            listenFd = socket(AF_INET, SOCK_STREAM, 0);
            if (listenFd >= 0) {
                int opt = 1;
                setsockopt(listenFd, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));
                struct timeval tv{0, 250000};
                setsockopt(listenFd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
                sockaddr_in sin{};
                sin.sin_family = AF_INET;
                sin.sin_addr.s_addr = INADDR_ANY;
                sin.sin_port = htons(27016);
                if (bind(listenFd, reinterpret_cast<sockaddr*>(&sin), sizeof(sin)) != 0 ||
                    listen(listenFd, 8) != 0) {
                    closeSrv();
                    usleep(500000);
                    continue;
                }
            }
        }
        int cli = accept(listenFd, nullptr, nullptr);
        if (cli < 0) continue;
        char req[512]{};
        ssize_t n = recv(cli, req, sizeof(req) - 1, 0);
        if (n > 0) {
            std::string resp;
            if (strstr(req, "GET /api/radar") != nullptr) {
                std::string body;
                { std::lock_guard<std::mutex> lk(gWebRadarMtx); body = gWebRadarJson; }
                resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\nContent-Length: " +
                       std::to_string(body.size()) + "\r\n\r\n" + body;
            } else {
                size_t hLen = sizeof(kRadarHtml) - 1;
                resp = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nConnection: close\r\nContent-Length: " +
                       std::to_string(hLen) + "\r\n\r\n";
                resp.append(kRadarHtml, hLen);
            }
            size_t sent = 0;
            while (sent < resp.size()) {
                ssize_t w = send(cli, resp.data() + sent, resp.size() - sent, MSG_NOSIGNAL);
                if (w <= 0) break;
                sent += static_cast<size_t>(w);
            }
        }
        close(cli);
    }
    closeSrv();
}

static void DumpClassesSnapshot(const std::unordered_map<std::string, std::pair<int, const char*>>& clsCounts,
                                uintptr_t uWorld, int totalLevels, int dynLevels,
                                size_t nPly, size_t nVeh, size_t nItems, int nBatch) {
#ifdef CRYONEX_DEBUG_LOG
    if (!gEnableDebugLog) return;
    FILE* f = fopen("/storage/emulated/0/Cryonex_classes.txt", "w");
    if (!f) return;
    fprintf(f, "=== Cryonex V1.6 Live Class Dump (uWorld=0x%lx lvls=%d dynLvls=%d ply=%zu veh=%zu item=%zu batch=%d) ===\n",
            static_cast<unsigned long>(uWorld), totalLevels, dynLevels, nPly, nVeh, nItems, nBatch);
    std::vector<std::pair<std::string, std::pair<int, const char*>>> sorted(clsCounts.begin(), clsCounts.end());
    std::sort(sorted.begin(), sorted.end(), [](const auto& a, const auto& b) {
        if (a.second.first != b.second.first) return a.second.first > b.second.first;
        return a.first < b.first;
    });
    size_t lim = std::min<size_t>(sorted.size(), 120);
    for (size_t i = 0; i < lim; ++i) {
        fprintf(f, "[%s] %4d  %s\n", sorted[i].second.second, sorted[i].second.first, sorted[i].first.c_str());
    }
    fclose(f);
#else
    (void)clsCounts; (void)uWorld; (void)totalLevels; (void)dynLevels;
    (void)nPly; (void)nVeh; (void)nItems; (void)nBatch;
#endif
}

static const char* KindTag(ActorKind k) {
    switch (k) {
        case ActorKind::CAMERA: return "CAM  ";
        case ActorKind::PLAYER: return "PLY  ";
        case ActorKind::VEHICLE: return "VEH  ";
        case ActorKind::PICKUP: return "ITEM ";
        case ActorKind::BATCH_PICKUP: return "BATCH";
        case ActorKind::BOX: return "BOX  ";
        case ActorKind::GRENADE: return "NADE ";
        default: return "IGN  ";
    }
}

static pid_t FindPidForGameId(int gameId) {
    if (gameId < 0 || gameId >= Offsets::GAME_COUNT) return -1;
    pid_t p = Memory::FindPidByPackage(gRuntimeProfiles[gameId].packageName);
    if (p <= 0 && gameId == Offsets::GAME_TW) {
        p = Memory::FindPidByPackage("com.rekoo.pubg");
    }
    return p;
}

static bool IsProfileOffsetsReady(const Offsets::GameProfile& prof) {
    return prof.supported && prof.gEngine != 0 && prof.gObjects != 0 && prof.gNames != 0;
}

static int FindAnyRunningGameId(int skipGameId, pid_t& outPid) {
    outPid = -1;
    for (int gi = 0; gi < Offsets::GAME_COUNT; ++gi) {
        if (gi == skipGameId || !IsProfileOffsetsReady(gRuntimeProfiles[gi])) continue;
        pid_t found = FindPidForGameId(gi);
        if (found > 0) {
            outPid = found;
            return gi;
        }
    }
    for (int gi = 0; gi < Offsets::GAME_COUNT; ++gi) {
        if (gi == skipGameId || IsProfileOffsetsReady(gRuntimeProfiles[gi])) continue;
        pid_t found = FindPidForGameId(gi);
        if (found > 0) {
            outPid = found;
            return gi;
        }
    }
    return -1;
}

static int IdentifyGameIdByModulePath(pid_t pid) {
    char libPath[512]{};
    if (!Memory::GetModulePath(pid, "libUE4.so", libPath, sizeof(libPath))) return -1;
    for (int gi = 0; gi < Offsets::GAME_COUNT; ++gi) {
        if (strstr(libPath, gRuntimeProfiles[gi].packageName) != nullptr ||
            (gi == Offsets::GAME_TW && strstr(libPath, "com.rekoo.pubg") != nullptr)) {
            return gi;
        }
    }
    return -1;
}

static void ScannerThread() {
    nice(12);
    // Keep heavy background ULevel/GObjects scanner pinned to LITTLE efficiency cores (0..3)
    // so BIG/Prime cores stay free for PUBG UEGameThread/RHIThread while main 60Hz loop stays unstarved.
    long nCpus = sysconf(_SC_NPROCESSORS_CONF);
    if (nCpus >= 8) {
        cpu_set_t mask;
        CPU_ZERO(&mask);
        for (int c = 0; c < 4; ++c) CPU_SET(c, &mask);
        sched_setaffinity(0, sizeof(mask), &mask);
    }
    std::unordered_map<uintptr_t, ClassMeta> classCache;
    std::unordered_map<uintptr_t, std::string> classNameCache;
    std::unordered_set<uintptr_t> ignoredActors;
    std::vector<uintptr_t> prevGObj;
    struct TrackedGObj {
        ClassMeta meta{};
        uintptr_t cls = 0;
        size_t gobjSlot = 0;
        uint8_t readMissCount = 0;
    };
    std::unordered_map<uintptr_t, TrackedGObj> gobjTracked;
    std::vector<uint8_t> gobjChunkBuf(2048 * 24);
    std::vector<uintptr_t> levelList;
    std::vector<uintptr_t> tmpLvls;
    std::vector<uintptr_t> actorsBuf;
    std::unordered_set<uintptr_t> seenActors;
    BatchScratch batchScratch;

    pid_t pid = -1;
    uintptr_t ue4 = 0;
    uintptr_t gNames = 0;
    uintptr_t lastWorld = 0;
    uintptr_t lockedCam = 0;
    float lockedCamTs = -1.0f;
    int camStallCount = 0;
    uint32_t scanTick = 0;
    Vec3 lastDumpPos{};
    bool hasDumpedWorld = false;
    bool readVerified = false;
    int attachedGameId = (gRequestedGameId >= 0 && gRequestedGameId < Offsets::GAME_COUNT)
            ? gRequestedGameId : Offsets::GAME_GLOBAL;
    bool matchedByContainerFallback = false;
    int chainFailTicks = 0;
    uint32_t probeSwitchTick = 0;

    while (gRunning.load()) {
        if (!gClientConnected.load()) {
            SleepJitteredUs(120000, 15);
            continue;
        }
        // Resolve target profile & PID (requested --game first, then any running PUBG client)
        pid_t newPid = -1;
        int matchedGameId = attachedGameId;
        bool nextContainerFallback = matchedByContainerFallback;

        if (pid > 0 && kill(pid, 0) == 0) {
            newPid = pid;
            if ((matchedByContainerFallback || (gRequestedGameId >= 0 && attachedGameId != gRequestedGameId)) &&
                (++probeSwitchTick % 5u) == 0u && gRequestedGameId >= 0 && gRequestedGameId < Offsets::GAME_COUNT) {
                pid_t preferredPid = FindPidForGameId(gRequestedGameId);
                if (preferredPid > 0 && preferredPid != pid) {
                    newPid = preferredPid;
                    matchedGameId = gRequestedGameId;
                    nextContainerFallback = false;
                }
            }
        } else {
            nextContainerFallback = false;
            if (gRequestedGameId >= 0 && gRequestedGameId < Offsets::GAME_COUNT) {
                pid_t reqPid = FindPidForGameId(gRequestedGameId);
                if (reqPid > 0) {
                    newPid = reqPid;
                    matchedGameId = gRequestedGameId;
                }
            }
            if (newPid <= 0) {
                pid_t anyPid = -1;
                int anyId = FindAnyRunningGameId(gRequestedGameId, anyPid);
                if (anyId >= 0 && anyPid > 0) {
                    newPid = anyPid;
                    matchedGameId = anyId;
                }
            }
            if (newPid <= 0) {
                pid_t containerPid = Memory::FindPidByModuleSameUid("libUE4.so");
                if (containerPid > 0) {
                    newPid = containerPid;
                    int pathGameId = IdentifyGameIdByModulePath(containerPid);
                    if (pathGameId >= 0) {
                        matchedGameId = pathGameId;
                    } else {
                        nextContainerFallback = true;
                        if (gRequestedGameId >= 0 && gRequestedGameId < Offsets::GAME_COUNT &&
                            IsProfileOffsetsReady(gRuntimeProfiles[gRequestedGameId])) {
                            matchedGameId = gRequestedGameId;
                        } else {
                            for (int gi = 0; gi < Offsets::GAME_COUNT; ++gi) {
                                if (IsProfileOffsetsReady(gRuntimeProfiles[gi])) {
                                    matchedGameId = gi;
                                    break;
                                }
                            }
                        }
                    }
                } else if (gRequestedGameId >= 0 && gRequestedGameId < Offsets::GAME_COUNT) {
                    matchedGameId = gRequestedGameId;
                }
            }
        }

        attachedGameId = matchedGameId;
        matchedByContainerFallback = nextContainerFallback;
        gActiveGameId.store(matchedGameId);
        const auto& activeProf = gRuntimeProfiles[matchedGameId];

        if (!IsProfileOffsetsReady(activeProf)) {
            pid = -1;
            ue4 = 0;
            chainFailTicks = 0;
            {
                std::lock_guard<std::mutex> lk(gState.mtx);
                gState.pid = -1;
                gState.ue4 = 0;
                gState.activeCam = 0;
                gState.status = Proto::STATUS_OFFSETS_UNSET;
            }
            SleepJitteredUs(450000, 15);
            continue;
        }

        if (newPid != pid) {
            pid = newPid;
            chainFailTicks = 0;
            readVerified = false;
            bool permDenied = false;
            ue4 = (pid > 0) ? Memory::GetModuleBase(pid, "libUE4.so", &permDenied) : 0;
            if (pid > 0 && ue4 != 0 && !permDenied) {
                readVerified = Memory::ProbeReadPermission(pid, ue4, permDenied);
            }
            gNames = 0;
            lastWorld = 0;
            lockedCam = 0;
            lockedCamTs = -1.0f;
            camStallCount = 0;
            scanTick = 0;
            hasDumpedWorld = false;
            classCache.clear();
            classNameCache.clear();
            ignoredActors.clear();
            prevGObj.clear();
            gobjTracked.clear();
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.pid = pid;
            gState.ue4 = ue4;
            gState.localPawn = 0;
            gState.activeCam = 0;
            gState.players.clear();
            gState.vehicles.clear();
            gState.items.clear();
            gState.grenades.clear();
            if (pid <= 0) gState.status = Proto::STATUS_GAME_NOT_FOUND;
            else if (permDenied) gState.status = Proto::STATUS_NO_PERMISSION;
            else gState.status = Proto::STATUS_UE4_NOT_FOUND;
        } else if (pid > 0 && !ue4) {
            readVerified = false;
            bool permDenied = false;
            ue4 = Memory::GetModuleBase(pid, "libUE4.so", &permDenied);
            if (ue4 != 0) {
                readVerified = Memory::ProbeReadPermission(pid, ue4, permDenied);
            }
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.ue4 = ue4;
            if (permDenied) gState.status = Proto::STATUS_NO_PERMISSION;
            else if (!ue4) gState.status = Proto::STATUS_UE4_NOT_FOUND;
        }

        if (pid <= 0 || !ue4) {
            SleepJitteredUs(450000, 15);
            continue;
        }

        // Verify read permission once per (pid, ue4) or after a read failure
        if (!readVerified) {
            bool readDenied = false;
            if (!Memory::ProbeReadPermission(pid, ue4, readDenied)) {
                if (readDenied) {
                    std::lock_guard<std::mutex> lk(gState.mtx);
                    gState.status = Proto::STATUS_NO_PERMISSION;
                }
                SleepJitteredUs(450000, 15);
                continue;
            }
            readVerified = true;
        }

        if (!gNames) gNames = ResolveGNames(pid, ue4, activeProf.gNames);

        uintptr_t gEngine = 0, viewport = 0, uWorld = 0, pLevel = 0;
        if (!Memory::Read(pid, ue4 + activeProf.gEngine, gEngine) ||
            !Memory::Read(pid, gEngine + Offsets::GameViewport, viewport) ||
            !Memory::Read(pid, viewport + Offsets::ViewportWorld, uWorld) ||
            !Memory::Read(pid, uWorld + Offsets::PersistentLevel, pLevel) ||
            !Memory::IsValidPtr(pLevel)) {
            chainFailTicks++;
            readVerified = false;
            if ((chainFailTicks % 4) == 2) {
                bool switchedProfile = false;
                for (int gi = 0; gi < Offsets::GAME_COUNT; ++gi) {
                    if (gi == matchedGameId || !IsProfileOffsetsReady(gRuntimeProfiles[gi])) continue;
                    if (OffsetDumper::VerifyGEngineAtAddr(pid, ue4 + gRuntimeProfiles[gi].gEngine)) {
                        attachedGameId = gi;
                        gActiveGameId.store(gi);
                        matchedByContainerFallback = false;
                        chainFailTicks = 0;
                        gNames = 0;
                        lastWorld = 0;
                        lockedCam = 0;
                        lockedCamTs = -1.0f;
                        camStallCount = 0;
                        scanTick = 0;
                        hasDumpedWorld = false;
                        classCache.clear();
                        classNameCache.clear();
                        ignoredActors.clear();
                        prevGObj.clear();
                        gobjTracked.clear();
                        switchedProfile = true;
                        break;
                    }
                }
                if (switchedProfile) continue;
            }
            if (chainFailTicks >= 12) {
                std::lock_guard<std::mutex> lk(gState.mtx);
                if (gState.status != Proto::STATUS_NO_PERMISSION &&
                    gState.status != Proto::STATUS_GAME_NOT_FOUND) {
                    gState.status = Proto::STATUS_UE4_NOT_FOUND;
                }
            }
            SleepJitteredUs(280000, 15);
            continue;
        }
        chainFailTicks = 0;

        if (uWorld != lastWorld) {
            lastWorld = uWorld;
            lockedCam = 0;
            lockedCamTs = -1.0f;
            camStallCount = 0;
            scanTick = 0;
            hasDumpedWorld = false;
            ignoredActors.clear();
            prevGObj.clear();
            gobjTracked.clear();
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.worldGen++;
            gState.localPawn = 0;
            gState.activeCam = 0;
            gState.players.clear();
            gState.vehicles.clear();
            gState.items.clear();
            gState.grenades.clear();
        }

        uintptr_t localPawn = 0, directCam = 0, gameInst = 0, lpArr = 0, lp0 = 0, pc = 0;
        if (Memory::Read(pid, viewport + Offsets::ViewportGameInst, gameInst) && Memory::IsValidPtr(gameInst) &&
            Memory::Read(pid, gameInst + Offsets::LocalPlayers, lpArr) && Memory::Read(pid, lpArr, lp0) &&
            Memory::IsValidPtr(lp0) &&
            Memory::Read(pid, lp0 + Offsets::PlayerController, pc) && Memory::IsValidPtr(pc)) {
            Memory::Read(pid, pc + Offsets::PC_STExtraBaseCharacter, localPawn);
            if (!Memory::IsValidPtr(localPawn)) Memory::Read(pid, pc + Offsets::AcknowledgedPawn, localPawn);
            Memory::Read(pid, pc + Offsets::PlayerCameraManager, directCam);
        }

        Vec3 refCamPos = { gCamX.load(), gCamY.load(), gCamZ.load() };
        bool hasRefPos = gHasCamPos.load() && IsValidWorldPos(refCamPos);
        bool movedFarFromDump = gEnableDebugLog && hasRefPos && (!hasDumpedWorld || DistMeters(refCamPos, lastDumpPos) > 450.0f);
        bool scanAllSubLevels = true;
        bool doClassDump = (gEnableDebugLog && scanTick >= 4 && movedFarFromDump);
        scanTick++;

        // Periodically expire ignoredActors (~30s) so UE4 recycled heap addresses never hide newly spawned actors
        // without stalling Erangel sub-level scans every few seconds
        if ((scanTick % 120) == 0 || ignoredActors.size() > 60000) {
            ignoredActors.clear();
        }

        levelList.clear();
        levelList.push_back(pLevel);
        uintptr_t curLevel = 0;
        if (Memory::Read(pid, uWorld + Offsets::UWorldCurrentLevel, curLevel) &&
            Memory::IsValidPtr(curLevel) && curLevel != pLevel) {
            levelList.push_back(curLevel);
        }

        int totalWorldLevels = 1;
        int scannedLevelsCount = static_cast<int>(levelList.size());
        if (scanAllSubLevels) {
            uintptr_t lvlsPtr = 0;
            int32_t lvlsCount = 0;
            if (Memory::Read(pid, uWorld + Offsets::UWorldLevels, lvlsPtr) &&
                Memory::Read(pid, uWorld + Offsets::UWorldLevels + sizeof(uintptr_t), lvlsCount) &&
                Memory::IsValidPtr(lvlsPtr) && lvlsCount > 0 && lvlsCount <= 512) {
                totalWorldLevels = lvlsCount;
                tmpLvls.resize(static_cast<size_t>(lvlsCount));
                if (ReadBytes(pid, lvlsPtr, tmpLvls.data(), static_cast<size_t>(lvlsCount) * sizeof(uintptr_t))) {
                    for (uintptr_t lv : tmpLvls) {
                        if (Memory::IsValidPtr(lv) && lv != pLevel && lv != curLevel) {
                            levelList.push_back(lv);
                        }
                    }
                }
            }
            scannedLevelsCount = static_cast<int>(levelList.size());
        }

        if (Memory::IsValidPtr(directCam)) {
            lockedCam = directCam;
            camStallCount = 0;
        } else if (Memory::IsValidPtr(lockedCam)) {
            float curTs = 0.0f;
            MinimalViewInfo checkPov{};
            bool okCam = Memory::Read(pid, lockedCam + Offsets::CameraCacheTimeStamp, curTs) &&
                         std::isfinite(curTs) && curTs > 0.1f &&
                         Memory::Read(pid, lockedCam + Offsets::CameraCachePOV, checkPov) &&
                         IsValidWorldPos(checkPov.location) && std::isfinite(checkPov.fov) &&
                         checkPov.fov >= 3.0f && checkPov.fov <= 165.0f;
            if (!okCam) {
                lockedCam = 0;
                lockedCamTs = -1.0f;
                camStallCount = 0;
            } else if (std::fabs(curTs - lockedCamTs) < 0.0001f) {
                camStallCount++;
                if (camStallCount >= 3) {
                    lockedCam = 0;
                    lockedCamTs = -1.0f;
                    camStallCount = 0;
                }
            } else {
                lockedCamTs = curTs;
                camStallCount = 0;
            }
        }

        uintptr_t bestCam = lockedCam;
        float bestTs = -1.0f;

        std::vector<uintptr_t> freshPlayers;
        std::vector<CachedWorldObj> freshVehicles;
        std::vector<CachedWorldObj> freshItems;
        std::vector<CachedWorldObj> freshGrenades;
        freshPlayers.reserve(64);
        freshVehicles.reserve(48);
        freshItems.reserve(128);
        freshGrenades.reserve(16);
        seenActors.clear();

        const bool wantItems = gScanItems.load();
        const bool wantVehicles = gScanVehicles.load();

        std::unordered_map<std::string, std::pair<int, const char*>> dumpCounts;
        int batchSeenCount = 0;

        auto processActor = [&](uintptr_t obj, const ClassMeta& meta, uintptr_t cls) {
            if (doClassDump) {
                auto nit = classNameCache.find(cls);
                if (nit != classNameCache.end() && !nit->second.empty()) {
                    auto& entry = dumpCounts[nit->second];
                    entry.first++;
                    entry.second = KindTag(meta.kind);
                }
            }
            switch (meta.kind) {
                case ActorKind::CAMERA: {
                    if (!Memory::IsValidPtr(lockedCam)) {
                        float ts = 0.0f;
                        MinimalViewInfo tmp{};
                        if (Memory::Read(pid, obj + Offsets::CameraCacheTimeStamp, ts) &&
                            std::isfinite(ts) && ts > bestTs && ts > 0.1f &&
                            Memory::Read(pid, obj + Offsets::CameraCachePOV, tmp) &&
                            IsValidWorldPos(tmp.location) && std::isfinite(tmp.fov) &&
                            tmp.fov >= 3.0f && tmp.fov <= 165.0f) {
                            bestTs = ts;
                            bestCam = obj;
                        }
                    }
                    break;
                }
                case ActorKind::PLAYER: {
                    uint8_t dead = 0;
                    float maxHp = 0.0f;
                    if (Memory::Read(pid, obj + Offsets::bDead, dead) && ((dead & 1) == 0) &&
                        Memory::Read(pid, obj + Offsets::HealthMax, maxHp) &&
                        std::isfinite(maxHp) && maxHp >= 50.0f && maxHp <= 100000.0f) {
                        freshPlayers.push_back(obj);
                    }
                    break;
                }
                case ActorKind::VEHICLE: {
                    if (wantVehicles && freshVehicles.size() < 48) {
                        Vec3 vpos{};
                        if (!ReadVehicleWorldPos(pid, obj, vpos)) break;
                        if (hasRefPos && DistMeters(refCamPos, vpos) > 550.0f) break;
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = 4;
                        memcpy(w.label, meta.label, sizeof(w.label));
                        freshVehicles.push_back(w);
                    }
                    break;
                }
                case ActorKind::BATCH_PICKUP: {
                    batchSeenCount++;
                    if (wantItems && freshItems.size() < 600) {
                        ExpandBatchPickup(pid, obj, refCamPos, hasRefPos, batchScratch, freshItems);
                    }
                    break;
                }
                case ActorKind::BOX: {
                    if (wantItems && freshItems.size() < 600) {
                        Vec3 ipos{};
                        if (!ReadActorWorldPos(pid, obj, ipos)) break;
                        float boxDist = hasRefPos ? DistMeters(refCamPos, ipos) : 0.0f;
                        if (hasRefPos && boxDist > 450.0f) break;
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = meta.category;
                        w.isBox = true;
                        w.scanDist = boxDist;
                        memcpy(w.label, meta.label, sizeof(w.label));
                        freshItems.push_back(w);
                    }
                    break;
                }
                case ActorKind::PICKUP: {
                    if (wantItems && freshItems.size() < 600) {
                        if (IsItemPickedUp(pid, obj)) break;
                        Vec3 ipos{};
                        if (!ReadActorWorldPos(pid, obj, ipos)) break;
                        float pickDist = hasRefPos ? DistMeters(refCamPos, ipos) : 0.0f;
                        if (hasRefPos && pickDist > 320.0f) break;
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = meta.category;
                        w.itemId = meta.itemId;
                        w.scanDist = pickDist;
                        memcpy(w.label, meta.label, sizeof(w.label));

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
                        if (w.label[0] == '\0' && gNames) {
                            int32_t objNameIdx = 0;
                            if (Memory::Read(pid, obj + Offsets::UObjectName, objNameIdx)) {
                                std::string objNm = GetFName(pid, gNames, objNameIdx);
                                if (!objNm.empty()) {
                                    int32_t tmpId = 0;
                                    LookupItemByClassLower(ToLowerAscii(objNm), w.category, w.label, tmpId);
                                    if (w.itemId == 0 && tmpId > 0) w.itemId = tmpId;
                                    if (w.label[0] == '\0' && defId > 0) {
                                        w.category = CategoryFromItemId(defId);
                                        char tmpWpn[20]{};
                                        CleanWeaponName(objNm, tmpWpn);
                                        strncpy(w.label, tmpWpn, 18);
                                        w.label[18] = '\0';
                                    }
                                }
                            }
                        }
                        if (w.label[0] == '\0' && defId > 0) {
                            w.category = CategoryFromItemId(defId);
                            snprintf(w.label, sizeof(w.label), "Item %d", defId);
                        }
                        if (w.label[0] != '\0') {
                            freshItems.push_back(w);
                        }
                    }
                    break;
                }
                case ActorKind::GRENADE: {
                    if (freshGrenades.size() < 16) {
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = 5;
                        memcpy(w.label, meta.label, sizeof(w.label));
                        freshGrenades.push_back(w);
                    }
                    break;
                }
                default:
                    ignoredActors.insert(obj);
                    break;
            }
        };

        // 1. Chunked ULevel::Actors scan with DecryptActorsArray
        for (size_t li = 0; li < levelList.size(); ++li) {
            uintptr_t lvl = levelList[li];
            uintptr_t actorsPtr = 0;
            int32_t actorsCount = 0;
            if (!DecryptActorsArray(pid, lvl, actorsPtr, actorsCount)) continue;

            for (int32_t base = 0; base < actorsCount; base += 512) {
                int32_t chunkN = std::min<int32_t>(512, actorsCount - base);
                actorsBuf.resize(static_cast<size_t>(chunkN));
                if (!ReadBytes(pid, actorsPtr + static_cast<uintptr_t>(base) * sizeof(uintptr_t),
                               actorsBuf.data(), static_cast<size_t>(chunkN) * sizeof(uintptr_t))) {
                    continue;
                }
                for (int32_t i = 0; i < chunkN; ++i) {
                    uintptr_t obj = actorsBuf[i];
                    if (!Memory::IsValidPtr(obj) || !seenActors.insert(obj).second) continue;
                    if (!doClassDump && ignoredActors.count(obj)) continue;
                    uintptr_t cls = 0;
                    if (!Memory::Read(pid, obj + Offsets::UObjectClass, cls) || !Memory::IsValidPtr(cls)) continue;

                    auto it = classCache.find(cls);
                    if (it == classCache.end()) {
                        if (!gNames) continue; // Never poison classCache with IGNORE before GNames resolves
                        ClassMeta meta = ClassifyClassWithSuper(pid, gNames, cls);
                        it = classCache.emplace(cls, meta).first;
                        int32_t cIdx = 0;
                        if (Memory::Read(pid, cls + Offsets::UObjectName, cIdx)) {
                            classNameCache.emplace(cls, GetFName(pid, gNames, cIdx));
                        }
                    }
                    processActor(obj, it->second, cls);
                }
            }
        }

        // 2. Incremental Differential GObjects Scanner (heavy 270k table diff throttled to every 8th cycle ~1.8s,
        // while already-tracked GObjects actors are emitted on EVERY cycle so battleground enemies NEVER blink!)
        bool doGObjScan = (scanTick <= 2) || ((scanTick % 8) == 0);
        if (gNames && doGObjScan) {
            uintptr_t gObjPtr = 0;
            int32_t gObjNum = 0;
            if (Memory::Read(pid, ue4 + activeProf.gObjects + 0x10, gObjPtr) &&
                Memory::Read(pid, ue4 + activeProf.gObjects + 0x1C, gObjNum) &&
                Memory::IsValidPtr(gObjPtr) && gObjNum > 0 && gObjNum < 600000) {
                if (static_cast<size_t>(gObjNum) > prevGObj.size()) {
                    prevGObj.resize(static_cast<size_t>(gObjNum), 0);
                } else if (static_cast<size_t>(gObjNum) < prevGObj.size()) {
                    for (size_t k = static_cast<size_t>(gObjNum); k < prevGObj.size(); ++k) {
                        if (prevGObj[k]) {
                            gobjTracked.erase(prevGObj[k]);
                            ignoredActors.erase(prevGObj[k]);
                        }
                    }
                    prevGObj.resize(static_cast<size_t>(gObjNum));
                }

                for (int32_t base = 0; base < gObjNum; base += 2048) {
                    int32_t n = std::min<int32_t>(2048, gObjNum - base);
                    if (!ReadBytes(pid, gObjPtr + static_cast<uintptr_t>(base) * 24,
                                   gobjChunkBuf.data(), static_cast<size_t>(n) * 24)) {
                        continue;
                    }
                    for (int32_t i = 0; i < n; ++i) {
                        size_t slot = static_cast<size_t>(base + i);
                        uintptr_t obj = 0;
                        memcpy(&obj, gobjChunkBuf.data() + static_cast<size_t>(i) * 24, sizeof(uintptr_t));
                        uintptr_t prev = prevGObj[slot];
                        if (obj == prev) continue;

                        if (prev != 0) {
                            gobjTracked.erase(prev);
                            ignoredActors.erase(prev);
                        }
                        if (obj != 0) ignoredActors.erase(obj);
                        prevGObj[slot] = obj;
                        if (!Memory::IsValidPtr(obj)) continue;

                        uintptr_t cls = 0;
                        if (!Memory::Read(pid, obj + Offsets::UObjectClass, cls) || !Memory::IsValidPtr(cls)) continue;
                        auto it = classCache.find(cls);
                        if (it == classCache.end()) {
                            ClassMeta meta = ClassifyClassWithSuper(pid, gNames, cls);
                            it = classCache.emplace(cls, meta).first;
                            int32_t cIdx = 0;
                            if (Memory::Read(pid, cls + Offsets::UObjectName, cIdx)) {
                                classNameCache.emplace(cls, GetFName(pid, gNames, cIdx));
                            }
                        }
                        if (it->second.kind != ActorKind::IGNORE) {
                            int32_t objNameIdx = 0;
                            if (Memory::Read(pid, obj + Offsets::UObjectName, objNameIdx)) {
                                std::string oNm = GetFName(pid, gNames, objNameIdx);
                                if (oNm.rfind("Default__", 0) == 0) continue;
                            }
                            gobjTracked[obj] = { it->second, cls, slot, 0 };
                        }
                    }
                }
            }
        }

        // Emit cached GObjects actors on EVERY scanner cycle (outside doGObjScan throttle) so post-parachute
        // streamed enemies, vehicles, grenades, and loot are never wiped out between differential GObjects sweeps!
        // Tolerate brief transient read misses so an enemy is never permanently evicted while prevGObj still holds it.
        for (auto it = gobjTracked.begin(); it != gobjTracked.end(); ) {
            uintptr_t obj = it->first;
            TrackedGObj& entry = it->second;
            if (!wantItems && (entry.meta.kind == ActorKind::PICKUP ||
                               entry.meta.kind == ActorKind::BOX ||
                               entry.meta.kind == ActorKind::BATCH_PICKUP)) {
                ++it;
                continue;
            }
            if (!wantVehicles && entry.meta.kind == ActorKind::VEHICLE) {
                ++it;
                continue;
            }
            uintptr_t liveCls = 0;
            bool okCls = Memory::Read(pid, obj + Offsets::UObjectClass, liveCls);
            if (okCls && liveCls == entry.cls) {
                entry.readMissCount = 0;
                if (seenActors.insert(obj).second) {
                    processActor(obj, entry.meta, liveCls);
                }
                ++it;
            } else if (!okCls && entry.readMissCount < 6) {
                entry.readMissCount++;
                ++it;
            } else {
                if (entry.gobjSlot < prevGObj.size() && prevGObj[entry.gobjSlot] == obj) {
                    prevGObj[entry.gobjSlot] = 0;
                }
                it = gobjTracked.erase(it);
            }
        }

        if (doClassDump && !dumpCounts.empty()) {
            DumpClassesSnapshot(dumpCounts, uWorld, totalWorldLevels, scannedLevelsCount,
                                freshPlayers.size(), freshVehicles.size(), freshItems.size(), batchSeenCount);
            lastDumpPos = refCamPos;
            hasDumpedWorld = true;
        }

        if (Memory::IsValidPtr(bestCam)) {
            if (bestCam != lockedCam) {
                lockedCam = bestCam;
                lockedCamTs = bestTs;
                camStallCount = 0;
            }
            if (!Memory::IsValidPtr(localPawn)) {
                uintptr_t camPc = 0;
                if (Memory::Read(pid, bestCam + Offsets::CameraPCOwner, camPc) && Memory::IsValidPtr(camPc)) {
                    Memory::Read(pid, camPc + Offsets::PC_STExtraBaseCharacter, localPawn);
                    if (!Memory::IsValidPtr(localPawn)) Memory::Read(pid, camPc + Offsets::ControllerCharacter, localPawn);
                    if (!Memory::IsValidPtr(localPawn)) Memory::Read(pid, camPc + Offsets::AcknowledgedPawn, localPawn);
                }
            }
        }

        if (freshItems.size() > 320) {
            std::partial_sort(freshItems.begin(), freshItems.begin() + 320, freshItems.end(),
                [](const CachedWorldObj& a, const CachedWorldObj& b) {
                    bool aHigh = a.isBox || a.category == 1;
                    bool bHigh = b.isBox || b.category == 1;
                    if (aHigh != bHigh) return aHigh;
                    return a.scanDist < b.scanDist;
                });
            freshItems.resize(320);
        }

        {
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.pid = pid;
            gState.ue4 = ue4;
            if (Memory::IsValidPtr(localPawn)) gState.localPawn = localPawn;
            if (Memory::IsValidPtr(bestCam)) gState.activeCam = bestCam;
            if (!freshPlayers.empty() || gState.players.empty()) gState.players = std::move(freshPlayers);
            if (!wantVehicles) gState.vehicles.clear();
            else if (scanAllSubLevels || !freshVehicles.empty() || gState.vehicles.empty()) gState.vehicles = std::move(freshVehicles);
            if (!wantItems) gState.items.clear();
            else if (scanAllSubLevels || !freshItems.empty() || gState.items.empty()) gState.items = std::move(freshItems);
            gState.grenades = std::move(freshGrenades);
            gState.status = gState.activeCam ? Proto::STATUS_OK : Proto::STATUS_VMATRIX_INVALID;
        }

        SleepJitteredUs(220000, 15);
    }
}

int main(int argc, char** argv) {
    // Stage 1 ghost load path: replace the on-disk image with an anonymous memfd before any thread,
    // socket, signal handler or file handle exists. execveat keeps the pid, so the pid file the app
    // wrote from the shell stays valid and the reconnect path is unchanged.
    // `--no-ghost` keeps the old disk image for debugging; `--ghost-audit` prints the footprint and exits.
    // The flag is captured here because the argv scrub further down zeroes the whole span.
    const bool ghostAudit = GhostImage::HasArg(argc, argv, "--ghost-audit");
    if (!GhostImage::HasArg(argc, argv, "--no-ghost")) {
        GhostImage::Prepare(argc, argv);
    }

    // One-tap live UE4 offset & Lua symbol scanner CLI mode (`--dump-offsets [--game <id>] [--pkg <pkg>] [--offsets <path>]`)
    for (int i = 1; i < argc; ++i) {
        if (strcmp(argv[i], "--dump-offsets") == 0) {
            int reqGame = -1;
            std::string reqPkg;
            std::string outCfgPath;
            for (int j = 1; j < argc; ++j) {
                if (strcmp(argv[j], "--game") == 0 && j + 1 < argc) {
                    reqGame = atoi(argv[++j]);
                } else if (strcmp(argv[j], "--pkg") == 0 && j + 1 < argc) {
                    reqPkg = argv[++j];
                } else if (strcmp(argv[j], "--offsets") == 0 && j + 1 < argc) {
                    outCfgPath = argv[++j];
                }
            }
            return OffsetDumper::RunDumpOffsets(reqGame, reqPkg, outCfgPath);
        }
    }

    // Keep main 60Hz projection/socket thread responsive (never starved by background su/iptables/Android jobs on LITTLE cores).
    // Heavy ScannerThread pins itself to LITTLE cores (0..3) at nice(12).
    nice(-2);
    signal(SIGPIPE, SIG_IGN);
    signal(SIGTERM, HandleSignal);
    signal(SIGINT, HandleSignal);

    // Clean up temporary per-session svc_* executable copy once loaded into memory
    if (argc > 0 && argv[0] != nullptr) {
        const char* base = strrchr(argv[0], '/');
        base = base ? (base + 1) : argv[0];
        if (strncmp(base, "svc_", 4) == 0) {
            unlink(argv[0]);
        }
    }

    float screenW = 2400.0f;
    float screenH = 1080.0f;
    std::string sockName = Proto::UNIX_SOCKET_NAME;
    if (argc >= 3) {
        float aw = static_cast<float>(atof(argv[1]));
        float ah = static_cast<float>(atof(argv[2]));
        if (aw >= 320.0f && aw <= 8192.0f && ah >= 320.0f && ah <= 8192.0f) {
            screenW = aw;
            screenH = ah;
        }
    }
    bool loadedCustomOffsets = false;
    for (int i = 3; i < argc; ++i) {
        if (strcmp(argv[i], "--debug-log") == 0) {
            gEnableDebugLog = true;
        } else if (strcmp(argv[i], "--offsets") == 0 && i + 1 < argc) {
            if (LoadDynamicOffsetsFromFile(argv[++i])) {
                loadedCustomOffsets = true;
            }
        } else if (strcmp(argv[i], "--game") == 0 && i + 1 < argc) {
            int gid = atoi(argv[++i]);
            if (gid >= 0 && gid < Offsets::GAME_COUNT) {
                gRequestedGameId = gid;
                gActiveGameId.store(gid);
            }
        } else if (argv[i][0] != '-' && strlen(argv[i]) >= 4 && strlen(argv[i]) < 96) {
            sockName = argv[i];
        }
    }
    if (!loadedCustomOffsets) {
        LoadDynamicOffsetsFromFile("/data/local/tmp/cryonex_offsets.cfg");
    }

    // Mask process comm and scrub ALL argv[0..argc-1] so /proc/<pid>/cmdline never leaks paths or flags.
    // comm is a name harvested from the running client's own thread list: a userspace process wearing
    // a kworker/su comm is what libanogs' mvm_bk_task sweep is written to catch.
    const char* commMask = GhostImage::MaskIdentity(GetActiveProfile().packageName);
    if (argc > 0 && argv[0] != nullptr) {
        char* cmdStart = argv[0];
        char* cmdEnd = argv[0] + strlen(argv[0]);
        for (int i = 1; i < argc; ++i) {
            if (argv[i] != nullptr) {
                char* e = argv[i] + strlen(argv[i]);
                if (e > cmdEnd) cmdEnd = e;
            }
        }
        size_t span = static_cast<size_t>(cmdEnd - cmdStart);
        if (span > 0) {
            memset(cmdStart, 0, span);
            // cmdline is world-readable; it has to agree with comm, not contradict it.
            snprintf(cmdStart, span + 1, "%s", commMask ? commMask : "app_process");
        }
    }

    // Runs after ghosting, comm masking and the argv scrub, so the report reflects the production
    // footprint rather than the launcher's. Exits without binding the socket or spawning a thread.
    if (ghostAudit) {
        EnumerationSet::Report report;
        EnumerationSet::Audit(report);
        EnumerationSet::Print(report, stdout);
        return EnumerationSet::ExitCode(report);
    }

    LogMsg("Cryonex daemon V1.6.1 starting...");

    int srv = socket(AF_UNIX, SOCK_STREAM, 0);
    if (srv < 0) return 1;

    sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    addr.sun_path[0] = '\0';
    size_t nameLen = sockName.size();
    if (nameLen > sizeof(addr.sun_path) - 2) nameLen = sizeof(addr.sun_path) - 2;
    memcpy(addr.sun_path + 1, sockName.data(), nameLen);
    socklen_t addrLen = static_cast<socklen_t>(offsetof(sockaddr_un, sun_path) + 1 + nameLen);

    bool bound = false;
    for (int attempt = 0; attempt < 25; ++attempt) {
        if (bind(srv, reinterpret_cast<sockaddr*>(&addr), addrLen) == 0) {
            bound = true;
            break;
        }
        usleep(80000);
    }
    if (!bound || listen(srv, 4) < 0) {
        close(srv);
        return 1;
    }

    std::thread scanner(ScannerThread);
    scanner.detach();
    std::thread webRadar(WebRadarThread);
    webRadar.detach();

    // Auto-exit after 90s with no connected client so orphaned daemons never accumulate in RAM
    struct timeval acceptTv{};
    acceptTv.tv_sec = 90;
    acceptTv.tv_usec = 0;
    setsockopt(srv, SOL_SOCKET, SO_RCVTIMEO, &acceptTv, sizeof(acceptTv));

    while (gRunning.load()) {
        int client = accept(srv, nullptr, nullptr);
        if (client < 0) {
            if (!gRunning.load()) break;
            if (errno == EAGAIN || errno == EWOULDBLOCK) {
                LogMsg("No client connected for 90s; exiting cleanly.");
                gRunning.store(false);
                break;
            }
            usleep(20000);
            continue;
        }

        // Enforce cryptographic HMAC-SHA256 session handshake before streaming ANY data
        struct timeval hsTv{};
        hsTv.tv_sec = 3;
        hsTv.tv_usec = 0;
        setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &hsTv, sizeof(hsTv));

        Proto::AuthHandshake hs{};
        bool authOk = false;
        int64_t authMonoDeadline = 0;
        if (RecvAllBlocking(client, &hs, sizeof(hs)) && hs.magic == Proto::AUTH_MAGIC &&
            hs.tokenLen > 0 && hs.tokenLen < sizeof(hs.token) &&
            hs.deviceLen > 0 && hs.deviceLen < sizeof(hs.deviceId)) {
            std::string tok(hs.token, hs.tokenLen);
            std::string dev(hs.deviceId, hs.deviceLen);
            AuthCrypto::VerifiedSession sess{};
            if (AuthCrypto::VerifySignedToken(tok, dev, sess)) {
                authOk = true;
                authMonoDeadline = AuthCrypto::MonotonicNowSec() + sess.remainingSec;
            }
        }
        if (!authOk) {
            Proto::FramePacket rejectPkt{};
            rejectPkt.magic = Proto::MAGIC;
            rejectPkt.status = Proto::STATUS_AUTH_REQUIRED;
            (void)SendAll(client, &rejectPkt, sizeof(rejectPkt));
            close(client);
            continue;
        }
        hsTv.tv_sec = 0;
        hsTv.tv_usec = 0;
        setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &hsTv, sizeof(hsTv));
        int sndBuf = 262144;
        setsockopt(client, SOL_SOCKET, SO_SNDBUF, &sndBuf, sizeof(sndBuf));
        gClientConnected.store(true);

        constexpr int kVelHistCap = 10;
        struct TrackCache {
            Vec3 pos{};
            Vec3 vel{};
            Vec3 estVel{};
            bool hasEstVel = false;
            Vec3 velHistPos[kVelHistCap]{};
            int64_t velHistUs[kVelHistCap]{};
            int velHistHead = 0;
            int velHistCount = 0;
            Vec3 prevWorldPos{};
            int64_t prevWorldUs = 0;
            bool hasPrevWorld = false;
            Vec3 pendingJumpPos{};
            bool hasPendingJump = false;
            uintptr_t actorClass = 0;
            uintptr_t meshPtr = 0;
            FTransform meshCtw{};
            bool hasMeshCtw = false;
            float hp = 100.0f;
            float halfH = 88.0f;
            int32_t team = -1;
            uint8_t isBot = 0;
            uint8_t isKnocked = 0;
            int knockedStreak = 0;
            uint8_t pose = 0;
            uint8_t isVisible = 0;
            float prevRenderOnScreen = -1.0f;
            int64_t renderAdvanceUs = 0;
            float lookYaw = 0.0f;
            float lookPitch = 0.0f;
            bool hasLookDir = false;
            bool nameLoaded = false;
            bool humanPsSeen = false;
            char name[22]{};
            char weapon[20]{};
            int16_t ammo = -1;
            int missFrames = 0;
            int invalidStreak = 0;
            int deadStreak = 0;
            int behindStreak = 0;
            bool wasOnScreen = false;
            bool seenThisFrame = false;
            // Bot spawn grounding state machine (eliminates floating boxes/lines over trees & sky)
            bool hasLanded = false;
            int groundedStreak = 0;
            bool suppressed = false;
            // Screen-space micro-jitter smoothing state
            bool hasPrevScreen = false;
            float prevScrX = 0.0f;
            float prevScrY = 0.0f;
            float prevScrH = 0.0f;
            // Lead hysteresis & smoothing state
            bool leadActive = false;
            bool hasPrevLead = false;
            float prevLeadX = 0.0f;
            float prevLeadY = 0.0f;
            // World-space bone hold cache
            Vec3 boneWorld[Proto::BONE_COUNT]{};
            uint32_t boneWorldMask = 0;
            int boneMissFrames = 99;
        };
        std::unordered_map<uintptr_t, TrackCache> trackMap;

        struct CachedWorldScreenItem {
            Vec3 pos{};
            uint8_t category = 0;
            int32_t itemId = 0;
            float hp = -1.0f;
            float fuel = -1.0f;
            uint8_t passengers = 0;
            uint8_t maxSeats = 0;
            char label[19]{};
        };
        std::vector<CachedWorldScreenItem> cachedVehWorld;
        std::vector<CachedWorldScreenItem> cachedItemWorld;

        Proto::FramePacket pkt{};
        std::vector<uintptr_t> localPlayers;
        std::vector<CachedWorldObj> localVehicles;
        std::vector<CachedWorldObj> localItems;
        std::vector<CachedWorldObj> localGrenades;
        std::vector<Proto::WorldObject> candVehicles;
        std::vector<Proto::WorldObject> candItems;
        MinimalViewInfo lastValidPov{};
        MinimalViewInfo pendingPovOutlier{};
        bool hasPendingPovOutlier = false;
        int povFailStreak = 0;
        int32_t localTeamID = -1;
        bool hasLocalTeam = false;
        uint32_t lastWorldGen = 0;
        uint32_t frameTick = 0;
        uintptr_t cachedUe4 = 0;
        uintptr_t cachedGNames = 0;
        float localBulletSpeedMps = 780.0f;
        float localShootIntervalSec = 0.09f;
        float localAccVRecoilFactor = 1.0f;
        uint8_t localPose = 0;
        char localWeaponName[24]{};
        bool localInVehicle = false;
        Vec3 localVehVel{0.0f, 0.0f, 0.0f};
        bool smoothTrackingEnabled = true;
        bool antiFlickerEnabled = true;
        bool itemsEnabled = true;
        bool vehiclesEnabled = true;
        bool fightModeEnabled = false;
        int aimBoneMode = 0;
        int aimWhenMode = 0;
        int aimPriorityMode = 0;
        bool visualAimEnabled = false;
        uintptr_t stickyActor = 0;
        uintptr_t prevAimActor = 0;
        uintptr_t switchCandActor = 0;
        int switchCandStreak = 0;
        int stickyMissTicks = 0;
        int postLossSwitchCooldown = 0;
        int trigGraceTicks = 0;
        int fireGraceTicks = 0;
        int recoilGraceTicks = 0;
        uint32_t lastAppliedCalibAck = 0;

        TouchAim touchAim;
        touchAim.ProbePanelOnce();
        Proto::TouchAimConfig touchCfg{};
        touchCfg.enabled = 0;
        touchCfg.useLead = 1;
        touchCfg.ignoreBots = 0;
        touchCfg.ignoreKnocked = 1;
        touchCfg.smoothness = 5;
        touchCfg.rotationMode = 0;
        touchCfg.axisFlags = Proto::AXIS_PREFER_UINPUT;
        touchCfg.displayRot = 255;
        touchCfg.maxDist = 250;
        touchCfg.fovRadius = 150.0f;
        touchCfg.sensScaleX = 1.0f;
        touchCfg.sensScaleY = 1.0f;
        touchCfg.anchorXNorm = 0.75f;
        touchCfg.anchorYNorm = 0.52f;
        touchCfg.dragRadiusPx = 140.0f;
        touchCfg.recoilComp = 0.0f;
        touchCfg.deadzonePx = 3.0f;

        // Properly framed non-blocking ClientRequest stream accumulator
        uint8_t reqAccum[sizeof(Proto::ClientRequest)]{};
        size_t reqAccumLen = 0;

        auto monotonicUs = []() -> int64_t {
            struct timespec ts{};
            clock_gettime(CLOCK_MONOTONIC, &ts);
            return static_cast<int64_t>(ts.tv_sec) * 1000000LL + (ts.tv_nsec / 1000LL);
        };

        bool clientAlive = true;
        while (gRunning.load() && clientAlive) {
            // Hard monotonic subscription expiration check inside daemon loop
            if (AuthCrypto::MonotonicNowSec() >= authMonoDeadline) {
                touchAim.Release();
                memset(&pkt, 0, sizeof(pkt));
                pkt.magic = Proto::MAGIC;
                pkt.status = Proto::STATUS_AUTH_REQUIRED;
                (void)SendAll(client, &pkt, sizeof(pkt));
                break;
            }
            int64_t frameStartUs = monotonicUs();
            frameTick++;

            // Drain ALL queued ClientRequest frames safely without losing byte alignment
            while (true) {
                ssize_t need = static_cast<ssize_t>(sizeof(Proto::ClientRequest) - reqAccumLen);
                ssize_t r = recv(client, reqAccum + reqAccumLen, static_cast<size_t>(need), MSG_DONTWAIT);
                if (r > 0) {
                    reqAccumLen += static_cast<size_t>(r);
                    if (reqAccumLen == sizeof(Proto::ClientRequest)) {
                        Proto::ClientRequest creq{};
                        memcpy(&creq, reqAccum, sizeof(creq));
                        reqAccumLen = 0;
                        if (creq.base.mode == 1) {
                            if (creq.base.screenWidth >= 320 && creq.base.screenWidth <= 8192 &&
                                creq.base.screenHeight >= 320 && creq.base.screenHeight <= 8192) {
                                screenW = static_cast<float>(creq.base.screenWidth);
                                screenH = static_cast<float>(creq.base.screenHeight);
                            }
                            // bit 0: smoothTracking, bit 1: antiFlickerHold, bit 2: espItems, bit 3: espVehicle, bit 4: fightMode
                            if (creq.base.options.tracingStatus != 0) {
                                smoothTrackingEnabled = ((creq.base.options.tracingStatus & 0x01u) != 0);
                                antiFlickerEnabled = ((creq.base.options.tracingStatus & 0x02u) != 0);
                                itemsEnabled = ((creq.base.options.tracingStatus & 0x04u) != 0);
                                vehiclesEnabled = ((creq.base.options.tracingStatus & 0x08u) != 0);
                                fightModeEnabled = ((creq.base.options.tracingStatus & 0x10u) != 0);
                                gScanItems.store(itemsEnabled && !fightModeEnabled);
                                gScanVehicles.store(vehiclesEnabled && !fightModeEnabled);
                            }
                            if (creq.base.options.aimbotMode >= 0 && creq.base.options.aimbotMode <= 3) {
                                aimBoneMode = creq.base.options.aimbotMode;
                            }
                            if (creq.base.options.aimingState >= 0 && creq.base.options.aimingState <= 3) {
                                aimWhenMode = creq.base.options.aimingState;
                            }
                            if (creq.base.options.priority >= 0 && creq.base.options.priority <= 2) {
                                aimPriorityMode = creq.base.options.priority;
                            }
                            visualAimEnabled = (creq.base.options.openState == 0);
                            touchCfg = creq.touch;
                            gWebRadarEnabled.store((touchCfg.lootFlags & Proto::LOOT_OPT_WEB_RADAR) != 0);
                            touchAim.HandleCalibCommand(touchCfg.calibCmd, touchCfg.calibSeq, screenW, screenH);
                            if (touchCfg.enabled == 0 && !touchAim.IsCalibrating()) {
                                touchAim.Close();
                            }
                        }
                    }
                } else if (r == 0) {
                    clientAlive = false;
                    break;
                } else {
                    break; // EAGAIN / EWOULDBLOCK
                }
            }
            if (!clientAlive) break;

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
                hasLocalTeam = false;
                trackMap.clear();
                cachedVehWorld.clear();
                cachedItemWorld.clear();
                candVehicles.clear();
                candItems.clear();
                povFailStreak = 99;
                hasPendingPovOutlier = false;
                gHasCamPos.store(false);
                stickyActor = 0;
                prevAimActor = 0;
                switchCandActor = 0;
                switchCandStreak = 0;
                stickyMissTicks = 0;
                postLossSwitchCooldown = 0;
                trigGraceTicks = 0;
                if (!touchAim.IsCalibrating()) touchAim.Release();
            }

            if (pid <= 0 || !activeCam) {
                MinimalViewInfo dummyPov{};
                ViewBasis dummyBasis{};
                if (touchAim.IsCalibrating()) {
                    touchAim.TickCalibration(false, dummyPov, dummyBasis, screenW, screenH, touchCfg);
                } else {
                    touchAim.Release();
                }
                touchAim.FillTelemetry(pkt.touch);
                pkt.status = status;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                SleepJitteredUs(45000, 15);
                continue;
            }

            // Lock-free bit-identical double-read POV sampler (0x0520..0x0558 = 56 bytes read twice back-to-back)
            // + LastFrameCameraCache (0x0AE0) immutable fallback:
            // Eliminates UE4 non-atomic POV-before-TimeStamp torn reads that caused 1-frame all-ESP blinks!
            auto parseCamBlock = [](const uint8_t buf[0x38], MinimalViewInfo& out) -> bool {
                MinimalViewInfo cur{};
                memcpy(&cur, buf + (Offsets::CameraCachePOV - Offsets::CameraCacheTimeStamp), sizeof(MinimalViewInfo));
                if (!IsValidWorldPos(cur.location) || !IsFiniteVec3(cur.rotation) ||
                    !std::isfinite(cur.fov) || cur.fov < 3.0f || cur.fov > 165.0f) {
                    return false;
                }
                cur.rotation.x = NormalizeDeg180(cur.rotation.x);
                cur.rotation.y = NormalizeDeg180(cur.rotation.y);
                cur.rotation.z = NormalizeDeg180(cur.rotation.z);
                if (std::fabs(cur.rotation.x) > 95.0f) return false;
                out = cur;
                return true;
            };

            auto readValidPov = [&](MinimalViewInfo& outPov) -> bool {
                MinimalViewInfo lastCur{};
                bool hasLastCur = false;
                uint8_t bufA[0x38]{}, bufB[0x38]{};
                for (int retry = 0; retry < 6; ++retry) {
                    if (!ReadBytes(pid, activeCam + Offsets::CameraCacheTimeStamp, bufA, sizeof(bufA))) {
                        return false;
                    }
                    if (!ReadBytes(pid, activeCam + Offsets::CameraCacheTimeStamp, bufB, sizeof(bufB))) {
                        return false;
                    }
                    MinimalViewInfo cur{};
                    if (!parseCamBlock(bufB, cur)) continue;
                    lastCur = cur;
                    hasLastCur = true;
                    // Bit-for-bit identical consecutive reads guarantee UE4 was not mid-write on Location/Rotation/FOV
                    if (memcmp(bufA, bufB, sizeof(bufA)) == 0) {
                        outPov = cur;
                        return true;
                    }
                }
                // Fallback 1: Immutable LastFrameCameraCache (0x0AE0) is already finished for the previous frame
                if (Offsets::LastFrameCameraCacheTS != 0) {
                    uint8_t prevA[0x38]{}, prevB[0x38]{};
                    if (ReadBytes(pid, activeCam + Offsets::LastFrameCameraCacheTS, prevA, sizeof(prevA)) &&
                        ReadBytes(pid, activeCam + Offsets::LastFrameCameraCacheTS, prevB, sizeof(prevB)) &&
                        memcmp(prevA, prevB, sizeof(prevA)) == 0) {
                        MinimalViewInfo prevCur{};
                        if (parseCamBlock(prevB, prevCur)) {
                            outPov = prevCur;
                            return true;
                        }
                    }
                }
                // Fallback 2: Validated sample coherent with previous camera frame
                if (hasLastCur) {
                    bool coherentWithPrev = (lastValidPov.fov < 3.0f) || (povFailStreak >= 2) ||
                        (DistMeters(lastCur.location, lastValidPov.location) < 80.0f &&
                         AngleDeltaDeg(lastCur.rotation.x, lastValidPov.rotation.x) < 35.0f &&
                         AngleDeltaDeg(lastCur.rotation.y, lastValidPov.rotation.y) < 40.0f);
                    if (coherentWithPrev) {
                        outPov = lastCur;
                        return true;
                    }
                }
                return false;
            };

            auto isPovSingleFrameOutlier = [](const MinimalViewInfo& cur, const MinimalViewInfo& ref) -> bool {
                if (ref.fov < 3.0f) return false;
                float jumpM = DistMeters(cur.location, ref.location);
                float dPitch = AngleDeltaDeg(cur.rotation.x, ref.rotation.x);
                float dYaw = AngleDeltaDeg(cur.rotation.y, ref.rotation.y);
                return (jumpM > 150.0f) || (dPitch > 65.0f) || (dYaw > 110.0f);
            };

            MinimalViewInfo pov{};
            bool okPov = readValidPov(pov);
            if (okPov && povFailStreak == 0 && isPovSingleFrameOutlier(pov, lastValidPov)) {
                if (hasPendingPovOutlier && !isPovSingleFrameOutlier(pov, pendingPovOutlier)) {
                    // 2nd consecutive frame confirms genuine camera cut (spectate/respawn/fast flick)
                    hasPendingPovOutlier = false;
                } else {
                    pendingPovOutlier = pov;
                    hasPendingPovOutlier = true;
                    okPov = false; // Hold lastValidPov for 1 frame to absorb torn camera glitches
                }
            } else if (okPov) {
                hasPendingPovOutlier = false;
            }
            if (!okPov) {
                int maxHold = antiFlickerEnabled ? 30 : 6;
                if (povFailStreak < maxHold && lastValidPov.fov >= 3.0f) {
                    pov = lastValidPov;
                    povFailStreak++;
                } else {
                    MinimalViewInfo dummyPov{};
                    ViewBasis dummyBasis{};
                    if (touchAim.IsCalibrating()) {
                        touchAim.TickCalibration(false, dummyPov, dummyBasis, screenW, screenH, touchCfg);
                    } else {
                        touchAim.Release();
                    }
                    touchAim.FillTelemetry(pkt.touch);
                    pkt.status = Proto::STATUS_VMATRIX_INVALID;
                    if (!SendAll(client, &pkt, sizeof(pkt))) break;
                    SleepJitteredUs(25000, 15);
                    continue;
                }
            } else {
                lastValidPov = pov;
                povFailStreak = 0;
                gCamX.store(pov.location.x);
                gCamY.store(pov.location.y);
                gCamZ.store(pov.location.z);
                gHasCamPos.store(true);
            }

            // Authoritative Self + TeamID + Local Firing/ADS state + Active Weapon Bullet Speed
            uintptr_t localChar = 0;
            uintptr_t ackPawn = 0;
            uintptr_t camPc = 0;
            if (Memory::Read(pid, activeCam + Offsets::CameraPCOwner, camPc) && Memory::IsValidPtr(camPc)) {
                Memory::Read(pid, camPc + Offsets::PC_STExtraBaseCharacter, localChar);
                if (!Memory::IsValidPtr(localChar)) Memory::Read(pid, camPc + Offsets::ControllerCharacter, localChar);
                Memory::Read(pid, camPc + Offsets::AcknowledgedPawn, ackPawn);
                if (!Memory::IsValidPtr(localChar) && Memory::IsValidPtr(ackPawn)) localChar = ackPawn;
                if (!Memory::IsValidPtr(localChar)) Memory::Read(pid, camPc + Offsets::ControllerPawn, localChar);
            }
            if (!Memory::IsValidPtr(localChar) && Memory::IsValidPtr(localPawn)) {
                localChar = localPawn;
            }

            uint32_t frameFlags = 0;
            bool fovScoped = (pov.fov >= 3.0f && pov.fov <= 64.0f);
            bool rawFiringNow = false;
            localVehVel = {0.0f, 0.0f, 0.0f};
            if (Memory::IsValidPtr(localChar)) {
                int32_t tid = -1;
                if (Memory::Read(pid, localChar + Offsets::TeamID, tid) && tid > 0 && tid < 1000) {
                    localTeamID = tid;
                    hasLocalTeam = true;
                }
                uint8_t firing = 0, ads = 0;
                if (Memory::Read(pid, localChar + Offsets::bIsWeaponFiring, firing) && firing != 0) {
                    rawFiringNow = true;
                    fireGraceTicks = 10;   // ~200ms hold prevents burst/recoil target-lock flicker
                    recoilGraceTicks = 2;  // ~40ms tight bridge prevents post-burst downward dip
                } else {
                    if (fireGraceTicks > 0) fireGraceTicks--;
                    if (recoilGraceTicks > 0) recoilGraceTicks--;
                }
                if (fireGraceTicks > 0) {
                    frameFlags |= Proto::FLAG_LOCAL_FIRING;
                }
                if ((Memory::Read(pid, localChar + Offsets::bIsGunADS, ads) && ads != 0) || fovScoped) {
                    frameFlags |= Proto::FLAG_LOCAL_ADS;
                }
                // Live shooter vehicle velocity (for accurate drive-by relative lead)
                uintptr_t localVehNow = 0;
                if (Memory::Read(pid, localChar + Offsets::CurrentVehicle, localVehNow) && Memory::IsValidPtr(localVehNow)) {
                    localInVehicle = true;
                    ReadVehicleVelocity(pid, localVehNow, localVehVel);
                } else {
                    localInVehicle = false;
                }
                // Refresh actual equipped weapon projectile speed, weapon name, stance & recoil metadata every 5 ticks (~100ms)
                if ((frameTick % 5) == 1) {
                    uint8_t lp = 0;
                    if (Offsets::PoseState != 0 && Memory::Read(pid, localChar + Offsets::PoseState, lp)) {
                        localPose = NormalizePoseState(lp, false);
                    }
                    uintptr_t lWpnMgr = 0, lCurWpn = 0, lEntity = 0;
                    float bSpeedCm = 0.0f;
                    bool gotLiveSpeed = false;
                    localShootIntervalSec = 0.09f;
                    localAccVRecoilFactor = 1.0f;
                    if (Memory::Read(pid, localChar + Offsets::WeaponManagerComponent, lWpnMgr) && Memory::IsValidPtr(lWpnMgr)) {
                        Memory::Read(pid, lWpnMgr + Offsets::CurrentWeaponReplicated, lCurWpn);
                        if (!Memory::IsValidPtr(lCurWpn) && Offsets::CurrentWeaponSimulate != 0) {
                            Memory::Read(pid, lWpnMgr + Offsets::CurrentWeaponSimulate, lCurWpn);
                        }
                        if (Memory::IsValidPtr(lCurWpn)) {
                            if (cachedGNames) {
                                int32_t lwIdx = 0;
                                if (Memory::Read(pid, lCurWpn + Offsets::UObjectName, lwIdx)) {
                                    std::string lwn = GetFName(pid, cachedGNames, lwIdx);
                                    if (!lwn.empty()) {
                                        char tmpWpn[20]{};
                                        CleanWeaponName(lwn, tmpWpn);
                                        strncpy(localWeaponName, tmpWpn, sizeof(localWeaponName) - 1);
                                        localWeaponName[sizeof(localWeaponName) - 1] = '\0';
                                    }
                                }
                            }
                            if (Memory::Read(pid, lCurWpn + Offsets::ShootWeaponEntityComp, lEntity) && Memory::IsValidPtr(lEntity)) {
                                if (Memory::Read(pid, lEntity + Offsets::BulletFireSpeed, bSpeedCm) &&
                                    std::isfinite(bSpeedCm) && bSpeedCm >= 15000.0f && bSpeedCm <= 150000.0f) {
                                    localBulletSpeedMps = bSpeedCm * 0.01f;
                                    gotLiveSpeed = true;
                                }
                                float sInt = 0.0f;
                                if (Memory::Read(pid, lEntity + Offsets::ShootInterval, sInt) &&
                                    std::isfinite(sInt) && sInt >= 0.02f && sInt <= 4.0f) {
                                    localShootIntervalSec = sInt;
                                }
                                float accV = 1.0f;
                                if (Memory::Read(pid, lEntity + Offsets::AccessoriesVRecoilFactor, accV) &&
                                    std::isfinite(accV) && accV >= 0.45f && accV <= 1.25f) {
                                    localAccVRecoilFactor = accV;
                                }
                            }
                        }
                    }
                    if (!gotLiveSpeed && localWeaponName[0] != '\0') {
                        // Accurate per-weapon PUBG muzzle velocity fallback when BulletFireSpeed read is unavailable
                        std::string wn(localWeaponName);
                        for (char& c : wn) c = static_cast<char>(std::toupper(static_cast<unsigned char>(c)));
                        if (wn.find("MINI") != std::string::npos) localBulletSpeedMps = 990.0f;
                        else if (wn.find("AWM") != std::string::npos) localBulletSpeedMps = 945.0f;
                        else if (wn.find("AUG") != std::string::npos) localBulletSpeedMps = 940.0f;
                        else if (wn.find("M249") != std::string::npos) localBulletSpeedMps = 915.0f;
                        else if (wn.find("M16") != std::string::npos) localBulletSpeedMps = 900.0f;
                        else if (wn.find("M416") != std::string::npos) localBulletSpeedMps = 880.0f;
                        else if (wn.find("SCAR") != std::string::npos || wn.find("G36") != std::string::npos || wn.find("QBZ") != std::string::npos) localBulletSpeedMps = 870.0f;
                        else if (wn.find("MK14") != std::string::npos) localBulletSpeedMps = 853.0f;
                        else if (wn.find("SLR") != std::string::npos) localBulletSpeedMps = 840.0f;
                        else if (wn.find("MG3") != std::string::npos) localBulletSpeedMps = 820.0f;
                        else if (wn.find("SKS") != std::string::npos) localBulletSpeedMps = 800.0f;
                        else if (wn.find("M24") != std::string::npos) localBulletSpeedMps = 790.0f;
                        else if (wn.find("KAR98") != std::string::npos || wn.find("MOSIN") != std::string::npos) localBulletSpeedMps = 760.0f;
                        else if (wn.find("AKM") != std::string::npos || wn.find("M762") != std::string::npos || wn.find("GROZA") != std::string::npos || wn.find("DP") != std::string::npos || wn.find("P90") != std::string::npos) localBulletSpeedMps = 715.0f;
                        else if (wn.find("MP5") != std::string::npos) localBulletSpeedMps = 400.0f;
                        else if (wn.find("BIZON") != std::string::npos || wn.find("PP-19") != std::string::npos) localBulletSpeedMps = 380.0f;
                        else if (wn.find("UMP") != std::string::npos) localBulletSpeedMps = 360.0f;
                        else if (wn.find("VECTOR") != std::string::npos || wn.find("UZI") != std::string::npos) localBulletSpeedMps = 350.0f;
                        else if (wn.find("VSS") != std::string::npos) localBulletSpeedMps = 330.0f;
                        else if (wn.find("THOMPSON") != std::string::npos || wn.find("TOMMY") != std::string::npos) localBulletSpeedMps = 280.0f;
                    }
                }
            } else {
                if (fovScoped) {
                    frameFlags |= Proto::FLAG_LOCAL_ADS;
                }
                if (!hasLocalTeam) {
                    float bestSelfD = 6.0f;
                    for (uintptr_t actor : localPlayers) {
                        Vec3 pos{};
                        bool inVeh = false;
                        if (!ReadPlayerWorldPos(pid, actor, 88.0f, pos, inVeh)) continue;
                        float d = DistMeters(pov.location, pos);
                        if (d < bestSelfD) {
                            int32_t tid = -1;
                            if (Memory::Read(pid, actor + Offsets::TeamID, tid) && tid > 0 && tid < 1000) {
                                bestSelfD = d;
                                localTeamID = tid;
                                hasLocalTeam = true;
                                localChar = actor;
                            }
                        }
                    }
                }
            }
            pkt.frameFlags = frameFlags;

            if (ue4 != cachedUe4 || !cachedGNames) {
                cachedUe4 = ue4;
                cachedGNames = ResolveGNames(pid, ue4, GetActiveProfile().gNames);
            }
            uintptr_t gNames = cachedGNames;

            for (auto& kv : trackMap) kv.second.seenThisFrame = false;

            bool refreshMeta = ((frameTick % 12) == 0);
            auto updateTrackedActor = [&](uintptr_t actor, bool fromScanner) -> bool {
                if ((localChar && actor == localChar) || (localPawn && actor == localPawn) || (ackPawn && actor == ackPawn)) {
                    trackMap.erase(actor);
                    return false;
                }
                auto existing = trackMap.find(actor);
                bool isNew = (existing == trackMap.end());
                uint8_t dead = 0;
                if (Memory::Read(pid, actor + Offsets::bDead, dead) && ((dead & 1) != 0)) {
                    if (isNew) return false;
                    // Require 2 consecutive dead reads (~32ms) so a 1-frame transient read never blinks out a live enemy
                    existing->second.deadStreak++;
                    if (existing->second.deadStreak >= 2) {
                        trackMap.erase(existing);
                        return false;
                    }
                    if (fromScanner) existing->second.seenThisFrame = true;
                    return false;
                } else if (!isNew) {
                    existing->second.deadStreak = 0;
                }
                float prevHalfH = isNew ? 88.0f : existing->second.halfH;

                int32_t team = isNew ? -1 : existing->second.team;
                if (isNew || refreshMeta || team < 0) {
                    int32_t tRead = -1;
                    if (Memory::Read(pid, actor + Offsets::TeamID, tRead) && tRead >= 0 && tRead < 100000) {
                        team = tRead;
                    }
                }
                if (hasLocalTeam && team == localTeamID) {
                    trackMap.erase(actor);
                    return false;
                }

                float hp = isNew ? 100.0f : existing->second.hp;
                float rawHp = 0.0f;
                bool okHp = Memory::Read(pid, actor + Offsets::Health, rawHp) && std::isfinite(rawHp) && rawHp >= 0.0f && rawHp <= 100000.0f;
                if (okHp) {
                    float maxHp = 100.0f;
                    if (rawHp > 100.0f && Memory::Read(pid, actor + Offsets::HealthMax, maxHp) &&
                        std::isfinite(maxHp) && maxHp > 100.0f && maxHp <= 100000.0f) {
                        hp = std::clamp((rawHp / maxHp) * 100.0f, 0.0f, 100.0f);
                    } else {
                        hp = std::clamp(rawHp, 0.0f, 100.0f);
                    }
                }
                PlayerPosSample sample{};
                bool okPos = ReadPlayerWorldPosEx(pid, actor, prevHalfH, sample);

                if (!okPos) {
                    if (!isNew) {
                        existing->second.invalidStreak++;
                        if (fromScanner) existing->second.seenThisFrame = true;
                    }
                    return false;
                }
                if (!okHp && isNew) return false;

                uint8_t curIsBot = isNew ? 0 : existing->second.isBot;
                if (isNew || refreshMeta) {
                    bool nameReady = !isNew && existing->second.nameLoaded;
                    bool psSeen = !isNew && existing->second.humanPsSeen;
                    if (!psSeen && ResolveBotPlayerState(pid, actor)) {
                        psSeen = true;
                        if (!isNew) existing->second.humanPsSeen = 1;
                    }
                    curIsBot = IsBotActorVerified(pid, actor, gNames, nameReady, psSeen) ? 1 : 0;
                }

                auto& tr = trackMap[actor];
                if (tr.actorClass == 0) {
                    uintptr_t clsNow = 0;
                    if (Memory::Read(pid, actor + Offsets::UObjectClass, clsNow) && Memory::IsValidPtr(clsNow)) {
                        tr.actorClass = clsNow;
                    }
                }
                tr.invalidStreak = 0;
                tr.isBot = curIsBot;
                tr.team = team;

                // --- PHYSICS-BASED SKY-SPAWN & BOT GROUNDING GUARD (Live-verified velocity & Root/Mesh sync only) ---
                // Only suppresses unlanded sky-dropping bots (>100m above camera or actively falling).
                // Once confirmed grounded (hasLanded == true), never re-suppresses on hills or cover!
                if (curIsBot != 0 && !sample.inVehicle) {
                    if (!tr.hasLanded) {
                        bool highSkyUnrendered = ((sample.pos.z - pov.location.z) > 10000.0f) && !sample.isVisible;
                        bool activelyFalling = (sample.vel.z < -180.0f) ||
                                               (!isNew && IsValidWorldPos(tr.pos) && (tr.pos.z - sample.pos.z) > 80.0f);
                        bool rootMeshDiverged = sample.hasRootPos && sample.hasMeshPos &&
                                                (DistMeters(sample.rootPos, sample.meshPos) > 2.8f);
                        if (highSkyUnrendered || activelyFalling || rootMeshDiverged) {
                            tr.groundedStreak = 0;
                            tr.suppressed = true;
                        } else {
                            tr.groundedStreak++;
                            if (tr.groundedStreak >= 3) {
                                tr.hasLanded = true;
                                tr.suppressed = false;
                            } else {
                                tr.suppressed = true;
                            }
                        }
                    } else {
                        tr.suppressed = false;
                    }
                } else {
                    tr.hasLanded = true;
                    tr.suppressed = false;
                }

                // Single-frame teleport/torn-read outlier guard for confirmed tracked enemies
                if (!isNew && IsValidWorldPos(tr.pos) && DistMeters(tr.pos, sample.pos) > 18.0f && !sample.inVehicle) {
                    if (tr.hasPendingJump && DistMeters(tr.pendingJumpPos, sample.pos) < 8.0f) {
                        tr.pos = sample.pos;
                        tr.hasPendingJump = false;
                    } else {
                        tr.pendingJumpPos = sample.pos;
                        tr.hasPendingJump = true;
                        // Hold previous position for 1 frame to absorb torn memory reads
                    }
                } else {
                    tr.pos = sample.pos;
                    tr.hasPendingJump = false;
                }

                tr.vel = sample.vel;
                // Multi-frame sliding-window (60..160ms) world velocity estimator using stable rootPos (immune to mesh/halfH jitter)
                // with strict per-pose physical speed caps so replication spikes NEVER explode velocity lead!
                const Vec3& velSamplePos = sample.hasRootPos ? sample.rootPos : tr.pos;
                if (tr.hasPrevWorld && ((frameStartUs - tr.prevWorldUs) > 350000LL || DistMeters(tr.prevWorldPos, velSamplePos) > 16.0f)) {
                    tr.velHistHead = 0;
                    tr.velHistCount = 0;
                    tr.estVel = {0.0f, 0.0f, 0.0f};
                    tr.hasEstVel = false;
                }
                tr.velHistPos[tr.velHistHead] = velSamplePos;
                tr.velHistUs[tr.velHistHead] = frameStartUs;
                tr.velHistHead = (tr.velHistHead + 1) % kVelHistCap;
                if (tr.velHistCount < kVelHistCap) tr.velHistCount++;

                int bestOldIdx = -1;
                int64_t bestDtUs = 0;
                for (int k = 0; k < tr.velHistCount; ++k) {
                    int64_t dtUs = frameStartUs - tr.velHistUs[k];
                    if (dtUs >= 60000LL && dtUs <= 160000LL && dtUs > bestDtUs) {
                        bestDtUs = dtUs;
                        bestOldIdx = k;
                    }
                }
                if (bestOldIdx >= 0) {
                    float dtSec = static_cast<float>(bestDtUs) * 1e-6f;
                    Vec3 winVel = {
                        (velSamplePos.x - tr.velHistPos[bestOldIdx].x) / dtSec,
                        (velSamplePos.y - tr.velHistPos[bestOldIdx].y) / dtSec,
                        (velSamplePos.z - tr.velHistPos[bestOldIdx].z) / dtSec
                    };
                    float maxSpeedCm = sample.inVehicle ? 5500.0f : 1000.0f;
                    float winSq = winVel.x * winVel.x + winVel.y * winVel.y + winVel.z * winVel.z;
                    if (winSq <= (maxSpeedCm * 1.45f) * (maxSpeedCm * 1.45f)) {
                        winVel = ClampVec3Length(winVel, maxSpeedCm);
                        if (!tr.hasEstVel) {
                            tr.estVel = winVel;
                            tr.hasEstVel = true;
                        } else {
                            float alpha = sample.inVehicle ? 0.65f : 0.48f;
                            tr.estVel.x = tr.estVel.x * (1.0f - alpha) + winVel.x * alpha;
                            tr.estVel.y = tr.estVel.y * (1.0f - alpha) + winVel.y * alpha;
                            tr.estVel.z = tr.estVel.z * (1.0f - alpha) + winVel.z * alpha;
                        }
                    } else {
                        // Decay smoothly instead of adopting an impossible teleport spike
                        tr.estVel.x *= 0.70f;
                        tr.estVel.y *= 0.70f;
                        tr.estVel.z *= 0.70f;
                    }
                }
                tr.prevWorldPos = velSamplePos;
                tr.prevWorldUs = frameStartUs;
                tr.hasPrevWorld = true;

                tr.meshPtr = sample.meshPtr;
                tr.meshCtw = sample.meshCtw;
                tr.hasMeshCtw = sample.hasMeshCtw;
                tr.lookYaw = sample.lookYaw;
                tr.lookPitch = sample.lookPitch;
                tr.hasLookDir = sample.hasLookDir;

                // Visibility: the mesh must have actually rendered on screen THIS window.
                // LastRenderTimeOnScreen only advances while the primitive is drawn (not culled
                // behind walls or off-screen) and the component visibility flags must be set.
                if (sample.hasRenderTimes && sample.isVisible) {
                    bool advanced = tr.prevRenderOnScreen >= 0.0f &&
                                    (sample.lastRenderOnScreen > tr.prevRenderOnScreen + 1e-4f);
                    if (advanced) tr.renderAdvanceUs = frameStartUs;
                    tr.prevRenderOnScreen = sample.lastRenderOnScreen;
                    bool caughtUp = (sample.lastRenderOnScreen >= sample.lastSubmitTime - 0.03f);
                    bool fresh = caughtUp && tr.renderAdvanceUs > 0 &&
                                 (frameStartUs - tr.renderAdvanceUs) <= 70000LL;
                    tr.isVisible = fresh ? 1 : 0;
                } else if (sample.hasRenderTimes) {
                    tr.prevRenderOnScreen = sample.lastRenderOnScreen;
                    tr.renderAdvanceUs = 0;
                    tr.isVisible = 0;
                } else {
                    tr.prevRenderOnScreen = -1.0f;
                    tr.renderAdvanceUs = 0;
                    tr.isVisible = 0;
                }
                if (okHp) {
                    tr.hp = hp;
                    if (hp <= 0.1f) {
                        if (tr.knockedStreak < 10) tr.knockedStreak++;
                        if (tr.knockedStreak >= 3) tr.isKnocked = 1;
                    } else {
                        tr.knockedStreak = 0;
                        tr.isKnocked = 0;
                    }
                }
                if (fromScanner) {
                    tr.missFrames = 0;
                }
                tr.seenThisFrame = true;

                // Pose is stance + movement class. PoseState stays 0 for stand/walk/run, so refine
                // on-foot movement from the smoothed horizontal velocity estimator.
                if (sample.inVehicle) {
                    tr.pose = 3;
                } else {
                    uint8_t poseByte = 0;
                    float hSpeed = 0.0f;
                    const Vec3& hv = tr.hasEstVel ? tr.estVel : tr.vel;
                    if (std::isfinite(hv.x) && std::isfinite(hv.y)) {
                        hSpeed = std::sqrt(hv.x * hv.x + hv.y * hv.y);
                    }
                    if (Offsets::PoseState != 0 && Memory::Read(pid, actor + Offsets::PoseState, poseByte)) {
                        tr.pose = NormalizePoseState(poseByte, false, hSpeed);
                    } else {
                        tr.pose = NormalizePoseState(0, false, hSpeed);
                    }
                }

                if (isNew || refreshMeta) {
                    if (!tr.nameLoaded) {
                        ReadFString(pid, actor + Offsets::PlayerName, tr.name, sizeof(tr.name));
                        if (tr.name[0] != '\0') {
                            tr.nameLoaded = true;
                            if (ResolveBotPlayerState(pid, actor)) tr.humanPsSeen = true;
                            tr.isBot = IsBotActorVerified(pid, actor, gNames, true, tr.humanPsSeen) ? 1 : 0;
                        }
                    }
                    uintptr_t capsule = 0;
                    float capH = 0.0f;
                    if (Memory::Read(pid, actor + Offsets::CapsuleComponent, capsule) &&
                        Memory::Read(pid, capsule + Offsets::CapsuleHalfHeight, capH) &&
                        std::isfinite(capH) && capH >= 25.0f && capH <= 110.0f) {
                        tr.halfH = capH;
                    }
                    uintptr_t wpnMgr = 0, curWpn = 0;
                    tr.ammo = -1;
                    if (gNames && Offsets::WeaponManagerComponent != 0 && Offsets::CurrentWeaponReplicated != 0
                        && Memory::Read(pid, actor + Offsets::WeaponManagerComponent, wpnMgr) && Memory::IsValidPtr(wpnMgr)
                        && Memory::Read(pid, wpnMgr + Offsets::CurrentWeaponReplicated, curWpn) && Memory::IsValidPtr(curWpn)) {
                        int32_t wpnNameIdx = 0;
                        if (Memory::Read(pid, curWpn + Offsets::UObjectName, wpnNameIdx)) {
                            std::string wpnNm = GetFName(pid, gNames, wpnNameIdx);
                            if (!wpnNm.empty()) CleanWeaponName(wpnNm, tr.weapon);
                        }
                        int32_t clipAmmo = -1;
                        if (Offsets::CurBulletInClip != 0 &&
                            Memory::Read(pid, curWpn + Offsets::CurBulletInClip, clipAmmo) &&
                            clipAmmo >= 0 && clipAmmo <= 999) {
                            tr.ammo = static_cast<int16_t>(clipAmmo);
                        }
                    }
                }
                return true;
            };

            for (uintptr_t actor : localPlayers) {
                updateTrackedActor(actor, true);
            }

            // Active direct-read refresh for enemies temporarily missed by 220ms ScannerThread sweep!
            // Verifies live UObjectClass + HealthMax + bDead so genuinely alive actors NEVER blink off
            // every 1.8s when a sublevel/GObjects sweep transiently misses them, while recycled/dead actors drop instantly.
            std::vector<uintptr_t> missedActors;
            for (const auto& kv : trackMap) {
                if (!kv.second.seenThisFrame) missedActors.push_back(kv.first);
            }
            int maxMissFrames = antiFlickerEnabled ? 180 : 30;
            int maxInvalidStreak = antiFlickerEnabled ? 20 : 6;
            for (uintptr_t actor : missedActors) {
                auto it = trackMap.find(actor);
                if (it == trackMap.end()) continue;
                it->second.missFrames++;
                if (it->second.invalidStreak >= maxInvalidStreak) {
                    trackMap.erase(it);
                    continue;
                }
                if (it->second.missFrames > maxMissFrames) {
                    // Only evict if UObjectClass changed/unreadable, HealthMax invalid, or far out of range (>520m)
                    uintptr_t liveCls = 0;
                    float liveMaxHp = 0.0f;
                    bool sameClass = (it->second.actorClass != 0) &&
                                     Memory::Read(pid, actor + Offsets::UObjectClass, liveCls) &&
                                     (liveCls == it->second.actorClass);
                    bool aliveStats = Memory::Read(pid, actor + Offsets::HealthMax, liveMaxHp) &&
                                      std::isfinite(liveMaxHp) && liveMaxHp >= 50.0f && liveMaxHp <= 100000.0f;
                    bool inRange = IsValidWorldPos(it->second.pos) && DistMeters(pov.location, it->second.pos) <= 520.0f;
                    if (!sameClass || !aliveStats || !inRange) {
                        trackMap.erase(it);
                        continue;
                    }
                    it->second.missFrames = maxMissFrames / 2;
                }
                updateTrackedActor(actor, false);
            }

            std::vector<uintptr_t> emitActors;
            emitActors.reserve(trackMap.size());
            for (auto it = trackMap.begin(); it != trackMap.end(); ) {
                uintptr_t actor = it->first;
                TrackCache& tr = it->second;
                if ((localChar && actor == localChar) || (hasLocalTeam && tr.team == localTeamID)) {
                    it = trackMap.erase(it);
                    continue;
                }
                if (tr.invalidStreak >= maxInvalidStreak) {
                    it = trackMap.erase(it);
                    continue;
                }
                if (!tr.suppressed) {
                    emitActors.push_back(actor);
                }
                ++it;
            }

            // Refresh POV with atomic double-read right before screen projection so ALL boxes, lines & bones share one basis
            MinimalViewInfo freshPov{};
            if (readValidPov(freshPov) && !isPovSingleFrameOutlier(freshPov, pov)) {
                pov = freshPov;
                lastValidPov = pov;
            }
            ViewBasis basis = BuildViewBasis(pov, screenW, screenH);
            if (!basis.valid) {
                if (touchAim.IsCalibrating()) {
                    touchAim.TickCalibration(false, pov, basis, screenW, screenH, touchCfg);
                } else {
                    touchAim.Release();
                }
                touchAim.FillTelemetry(pkt.touch);
                pkt.status = Proto::STATUS_VMATRIX_INVALID;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                SleepJitteredUs(20000, 15);
                continue;
            }

            std::sort(emitActors.begin(), emitActors.end(), [&](uintptr_t a, uintptr_t b) {
                float da = DistMeters(pov.location, trackMap[a].pos);
                float db = DistMeters(pov.location, trackMap[b].pos);
                if (std::fabs(da - db) > 0.25f) return da < db;
                return a < b;
            });

            pkt.fov = pov.fov;
            uintptr_t pktActorAddrs[Proto::MAX_PLAYERS]{};
            Vec3 pktTargetVel[Proto::MAX_PLAYERS]{};
            Vec3 pktTargetWorldPos[Proto::MAX_PLAYERS]{};
            uint32_t outIdx = 0;
            for (uintptr_t actor : emitActors) {
                if (outIdx >= Proto::MAX_PLAYERS) break;
                TrackCache& tr = trackMap[actor];
                if (!IsValidWorldPos(tr.pos)) continue;

                float dist = DistMeters(pov.location, tr.pos);
                if (dist < 1.2f || dist > 500.0f) continue;

                Vec3 headPos = { tr.pos.x, tr.pos.y, tr.pos.z + tr.halfH };
                Vec3 footPos = { tr.pos.x, tr.pos.y, tr.pos.z - tr.halfH };

                Vec2 headScr{}, centerScr{}, footScr{};
                bool headBehind = false, centerBehind = false;
                float headDepth = 0.0f, centerDepth = 0.0f, footDepth = 0.0f;
                if (!Project360WithBasis(headPos, pov, basis, screenW, screenH, headScr, headBehind, headDepth)) continue;
                bool okCenter = Project360WithBasis(tr.pos, pov, basis, screenW, screenH, centerScr, centerBehind, centerDepth);
                bool okFoot = ProjectWithBasis(footPos, pov, basis, footScr, footDepth);

                // Only mark behind-camera if BOTH head and center are genuinely behind the camera!
                // Plus 1-frame hysteresis when an enemy was just on-screen so a single camera jitter never blinks Box+Line into a 360 badge.
                bool rawBehind = headBehind && (!okCenter || centerBehind);
                bool isBehind = rawBehind;
                if (rawBehind) {
                    if (tr.behindStreak < 10) tr.behindStreak++;
                    if (tr.wasOnScreen && tr.hasPrevScreen && tr.behindStreak < 2) {
                        isBehind = false;
                    }
                } else {
                    tr.behindStreak = 0;
                }

                float boxX = headScr.x;
                float boxY = headScr.y;
                float boxH = 24.0f;

                if (!isBehind) {
                    if (rawBehind && tr.hasPrevScreen) {
                        boxX = tr.prevScrX;
                        boxY = tr.prevScrY;
                        boxH = tr.prevScrH;
                    } else if (!headBehind && okFoot && (footScr.y - headScr.y) > 4.0f) {
                        boxH = footScr.y - headScr.y;
                        boxX = headScr.x;
                        boxY = headScr.y;
                    } else if (okCenter && !centerBehind && centerDepth >= 15.0f) {
                        boxH = ((tr.halfH * 2.0f) * basis.projScale) / centerDepth;
                        boxX = centerScr.x;
                        boxY = centerScr.y - boxH * 0.5f;
                    } else {
                        boxH = ((tr.halfH * 2.0f) * basis.projScale) / std::max(dist * 100.0f, 100.0f);
                        boxX = headScr.x;
                        boxY = headScr.y;
                    }
                    // Preserve visible vertical span when zoomed in with high-power scopes (4x/6x/8x)
                    // so a close/mid enemy whose head is above the screen top NEVER gets clipped off-screen!
                    if (boxH > screenH * 1.45f) {
                        float boxBot = boxY + boxH;
                        if (boxY < -screenH * 0.45f && boxBot > 0.0f) {
                            boxY = std::max(boxY, -screenH * 0.45f);
                            boxH = std::clamp(boxBot - boxY, 10.0f, screenH * 1.45f);
                        } else {
                            boxH = screenH * 1.45f;
                        }
                    } else if (boxH < 10.0f) {
                        boxH = 10.0f;
                    }
                }

                pktActorAddrs[outIdx] = actor;
                pktTargetWorldPos[outIdx] = tr.pos;
                Proto::PlayerData& p = pkt.players[outIdx++];
                p.health = tr.hp;
                p.dist = dist;
                p.team = tr.team;
                p.isBot = tr.isBot;
                p.isKnocked = tr.isKnocked;
                p.pose = tr.pose;
                p.isBehind = isBehind ? 1 : 0;
                p.weaponAmmo = tr.ammo;
                p.isVisible = 0;
                WorldToRadarLocal(tr.pos, pov, basis, p.radarX, p.radarY);
                memcpy(p.name, tr.name, sizeof(p.name));
                memcpy(p.weapon, tr.weapon, sizeof(p.weapon));

                // Bone projection using the SAME unified meshCtw (eliminates box-vs-skeleton desync!)
                p.hasBones = 0;
                p.boneMask = 0;
                bool onScreen = (!isBehind &&
                                 boxX >= -120.0f && boxX <= screenW + 120.0f &&
                                 boxY + boxH >= -120.0f && boxY <= screenH + 120.0f);
                float maxBoneDist = (pov.fov < 45.0f) ? 380.0f : 220.0f;
                if (onScreen && dist <= maxBoneDist && Offsets::BoneArray != 0) {
                    float scale = std::clamp(screenH / 900.0f, 0.75f, 2.2f);
                    float boxW = boxH * 0.5f;
                    float padX = std::max(scale * 110.0f, boxW * 2.2f);
                    float padTop = std::max(scale * 80.0f, boxH * 0.55f);
                    float padBot = std::max(scale * 100.0f, boxH * 0.65f);
                    float minX = boxX - padX, maxX = boxX + padX;
                    float minY = boxY - padTop, maxY = boxY + boxH + padBot;
                    auto isValidJoint = [&](const Vec2& pt) -> bool {
                        if (!std::isfinite(pt.x) || !std::isfinite(pt.y)) return false;
                        if (std::fabs(pt.x) < 0.01f && std::fabs(pt.y) < 0.01f) return false;
                        return pt.x >= minX && pt.x <= maxX && pt.y >= minY && pt.y <= maxY;
                    };

                    bool gotFreshBones = false;
                    uintptr_t boneArr = 0;
                    int32_t boneCount = 0;
                    // Verified v4.7.0 BP_PlayerPawn_C rigs (bone names read live from the SkeletalMesh ref table):
                    //   67-bone players: head 6, neck 5, chest 4, pelvis 1;
                    //     arm L 14/15/16, R 35/36/37; legs L 55/56/57/58, R 59/60/61/62.
                    //   65-bone bots: L_eye/R_eye (11/12) absent, so everything from clavicle_l shifts -2:
                    //     arm L 12/13/14, R 33/34/35; legs L 53/54/55/56, R 57/58/59/60.
                    if (tr.hasMeshCtw && Memory::IsValidPtr(tr.meshPtr) &&
                        Memory::Read(pid, tr.meshPtr + Offsets::BoneArray, boneArr) && Memory::IsValidPtr(boneArr) &&
                        Memory::Read(pid, tr.meshPtr + Offsets::BoneArray + sizeof(uintptr_t), boneCount) &&
                        (boneCount == 65 || boneCount >= 67)) {
                        FTransform bonesBuf[72]{};
                        int32_t toRead = (boneCount > 72) ? 72 : boneCount;
                        if (ReadBytes(pid, boneArr, bonesBuf, static_cast<size_t>(toRead) * sizeof(FTransform))) {
                            static constexpr int kBoneIds67[Proto::BONE_COUNT] = {
                                6, 5, 4, 1, 14, 15, 16, 35, 36, 37,
                                55, 56, 57, 58, 59, 60, 61, 62
                            };
                            static constexpr int kBoneIds65[Proto::BONE_COUNT] = {
                                6, 5, 4, 1, 12, 13, 14, 33, 34, 35,
                                53, 54, 55, 56, 57, 58, 59, 60
                            };
                            const int* kBoneIds = (boneCount == 65) ? kBoneIds65 : kBoneIds67;
                            uint32_t wMask = 0;
                            uint32_t sMask = 0;
                            for (int b = 0; b < Proto::BONE_COUNT; ++b) {
                                int id = kBoneIds[b];
                                if (id >= toRead) continue;
                                Vec3 bw = BoneTransformToWorld(bonesBuf[id], tr.meshCtw);
                                if (!IsValidWorldPos(bw)) continue;
                                tr.boneWorld[b] = bw;
                                wMask |= (1u << b);
                                Vec2 bScr{};
                                float bDepth = 0.0f;
                                if (ProjectWithBasis(bw, pov, basis, bScr, bDepth) && isValidJoint(bScr)) {
                                    p.boneX[b] = bScr.x;
                                    p.boneY[b] = bScr.y;
                                    sMask |= (1u << b);
                                }
                            }
                            if ((sMask & (1u << 1)) && (sMask & (1u << 2)) && (sMask & (1u << 3))) {
                                float dx = p.boneX[1] - p.boneX[2];
                                float dy = p.boneY[1] - p.boneY[2];
                                if (std::sqrt(dx * dx + dy * dy) < 2.0f) {
                                    p.boneX[2] = p.boneX[1] + (p.boneX[3] - p.boneX[1]) * 0.38f;
                                    p.boneY[2] = p.boneY[1] + (p.boneY[3] - p.boneY[1]) * 0.38f;
                                }
                            }
                            if (wMask != 0) {
                                tr.boneWorldMask = wMask;
                                tr.boneMissFrames = 0;
                                p.boneMask = sMask;
                                p.hasBones = (sMask != 0) ? 1 : 0;
                                gotFreshBones = true;
                            }
                        }
                    }
                    if (!gotFreshBones && tr.boneWorldMask != 0 && tr.boneMissFrames < 18) {
                        tr.boneMissFrames++;
                        uint32_t sMask = 0;
                        for (int b = 0; b < Proto::BONE_COUNT; ++b) {
                            if (((tr.boneWorldMask >> b) & 1u) == 0) continue;
                            Vec2 bScr{};
                            float bDepth = 0.0f;
                            if (ProjectWithBasis(tr.boneWorld[b], pov, basis, bScr, bDepth) && isValidJoint(bScr)) {
                                p.boneX[b] = bScr.x;
                                p.boneY[b] = bScr.y;
                                sMask |= (1u << b);
                            }
                        }
                        p.boneMask = sMask;
                        p.hasBones = (sMask != 0) ? 1 : 0;
                    }

                    // Lock box bounds cleanly to skeleton without abrupt height snaps when feet briefly occlude
                    if (p.hasBones && (p.boneMask & (1u << 0)) && ((p.boneMask & (1u << 12)) || (p.boneMask & (1u << 16)))) {
                        float topBoneY = p.boneY[0];
                        float botBoneY = ((p.boneMask & (1u << 12)) && (p.boneMask & (1u << 16)))
                            ? std::max(p.boneY[12], p.boneY[16])
                            : ((p.boneMask & (1u << 12)) ? p.boneY[12] : p.boneY[16]);
                        float skelH = botBoneY - topBoneY;
                        if (skelH > 8.0f && skelH < screenH * 1.3f) {
                            float padHead = skelH * 0.14f;
                            float padFeet = skelH * 0.06f;
                            float bTop = topBoneY - padHead;
                            float bBot = botBoneY + padFeet;
                            float bH = std::clamp(bBot - bTop, 10.0f, screenH * 1.45f);
                            float bCx = (p.boneMask & (1u << 3)) ? (0.5f * (p.boneX[0] + p.boneX[3])) : p.boneX[0];
                            if (std::fabs(bCx - boxX) < boxH * 0.55f &&
                                std::fabs(bTop - boxY) < boxH * 0.55f &&
                                std::fabs(bH - boxH) < boxH * 0.45f) {
                                // Smooth blend (65% skeleton / 35% capsule) prevents binary height snaps when feet transiently occlude
                                boxX = boxX * 0.35f + bCx * 0.65f;
                                boxY = boxY * 0.35f + bTop * 0.65f;
                                boxH = boxH * 0.35f + bH * 0.65f;
                            }
                        }
                    }
                }

                // Visibility: mesh rendered on screen this window (fresh render times) AND core body
                // on screen. Close-range targets clip feet/legs off the viewport edge, so require
                // head + chest on screen (15% margin) and at least 5 of 9 key joints inside; a
                // head-only or fully off-screen body does not earn VIS.
                bool fullBodyVisible = (tr.isVisible != 0) && (p.hasBones != 0);
                if (fullBodyVisible) {
                    static constexpr int kVisBones[] = {0, 2, 3, 10, 11, 12, 14, 15, 16};
                    const float mx = screenW * 0.15f;
                    const float my = screenH * 0.15f;
                    if ((p.boneMask & (1u << 0)) == 0 || (p.boneMask & (1u << 2)) == 0) {
                        fullBodyVisible = false;
                    } else {
                        int inside = 0;
                        for (int b : kVisBones) {
                            if ((p.boneMask & (1u << b)) == 0) continue;
                            float bx = p.boneX[b], by = p.boneY[b];
                            if (!std::isfinite(bx) || !std::isfinite(by)) continue;
                            if (bx >= -mx && bx <= screenW + mx && by >= -my && by <= screenH + my) {
                                ++inside;
                            } else if (b == 0 || b == 2) {
                                inside = -100;
                                break;
                            }
                        }
                        if (inside < 5) fullBodyVisible = false;
                    }
                }
                uint8_t visBits = fullBodyVisible ? Proto::VIS_BIT_LOS : 0u;
                if (fullBodyVisible && tr.hasLookDir && tr.isKnocked == 0 && tr.pose != 3 && dist >= 2.0f && dist <= 260.0f) {
                    constexpr float kDeg2Rad = 3.14159265358979323846f / 180.0f;
                    float ep = tr.lookPitch * kDeg2Rad;
                    float ey = tr.lookYaw * kDeg2Rad;
                    float cp = std::cos(ep);
                    Vec3 enemyFwd = { cp * std::cos(ey), cp * std::sin(ey), std::sin(ep) };
                    Vec3 toMe = { pov.location.x - tr.pos.x, pov.location.y - tr.pos.y, pov.location.z - tr.pos.z };
                    float toMeLen = std::sqrt(toMe.x * toMe.x + toMe.y * toMe.y + toMe.z * toMe.z);
                    if (toMeLen > 50.0f) {
                        float dotLook = (enemyFwd.x * toMe.x + enemyFwd.y * toMe.y + enemyFwd.z * toMe.z) / toMeLen;
                        if (dotLook >= 0.976f) { // Within ~12.5 deg aim cone toward local player
                            visBits |= Proto::VIS_BIT_AIMING_AT_YOU;
                        }
                    }
                }
                p.isVisible = visBits;

                // Adaptive screen-space jitter damping (< 18px smoothed; >= 18px fast catch-up -> zero pan lag & zero flicker!)
                if (!isBehind && smoothTrackingEnabled && tr.hasPrevScreen) {
                    float dx = std::fabs(boxX - tr.prevScrX);
                    float dy = std::fabs(boxY - tr.prevScrY);
                    float dh = std::fabs(boxH - tr.prevScrH);
                    if (dx < 18.0f && dy < 18.0f && dh < 22.0f) {
                        float w = (dx < 6.0f && dy < 6.0f) ? 0.52f : 0.72f;
                        boxX = tr.prevScrX * (1.0f - w) + boxX * w;
                        boxY = tr.prevScrY * (1.0f - w) + boxY * w;
                        boxH = tr.prevScrH * (1.0f - w) + boxH * w;
                    }
                }
                if (!isBehind) {
                    tr.prevScrX = boxX;
                    tr.prevScrY = boxY;
                    tr.prevScrH = boxH;
                    tr.hasPrevScreen = true;
                    tr.wasOnScreen = (boxX >= -screenW * 0.12f && boxX <= screenW * 1.12f &&
                                      boxY + boxH >= -screenH * 0.12f && boxY <= screenH * 1.12f);
                } else {
                    tr.hasPrevScreen = false;
                    tr.wasOnScreen = false;
                }

                p.x = boxX;
                p.y = boxY;
                p.h = boxH;

                // Ballistic velocity lead for running targets & fast vehicles
                // (authoritative CharacterMovement/VehicleMovement velocity + capped estVel + hysteresis + 100m zeroing drop)
                p.leadX = 0.0f;
                p.leadY = 0.0f;
                Vec3 resolvedVel{};
                if (!isBehind && dist >= 4.0f && dist <= 450.0f) {
                    float maxPhysSpeed = (tr.pose == 3) ? 5500.0f : 950.0f;
                    float maxPhysSq = maxPhysSpeed * maxPhysSpeed;
                    float rawSq = tr.vel.x * tr.vel.x + tr.vel.y * tr.vel.y + tr.vel.z * tr.vel.z;
                    float estSq = tr.hasEstVel ? (tr.estVel.x * tr.estVel.x + tr.estVel.y * tr.estVel.y + tr.estVel.z * tr.estVel.z) : 0.0f;
                    bool rawOk = (rawSq >= 1600.0f && rawSq <= maxPhysSq * 1.44f);
                    bool estOk = (tr.hasEstVel && estSq >= 1600.0f && estSq <= maxPhysSq * 1.44f);

                    Vec3 useVel{};
                    if (rawOk && estOk) {
                        float dot = tr.vel.x * tr.estVel.x + tr.vel.y * tr.estVel.y + tr.vel.z * tr.estVel.z;
                        float ratio = rawSq / std::max(estSq, 1.0f);
                        if (dot <= 0.0f || ratio > 3.5f || ratio < 0.28f) {
                            // Prefer authoritative CharacterMovement/VehicleMovement unless estVel is smaller & sane
                            useVel = (rawSq <= estSq) ? tr.vel : tr.estVel;
                        } else {
                            float rawW = (tr.pose == 3) ? 0.72f : 0.68f;
                            useVel.x = tr.vel.x * rawW + tr.estVel.x * (1.0f - rawW);
                            useVel.y = tr.vel.y * rawW + tr.estVel.y * (1.0f - rawW);
                            useVel.z = tr.vel.z * rawW + tr.estVel.z * (1.0f - rawW);
                        }
                    } else if (rawOk) {
                        useVel = tr.vel;
                    } else if (estOk) {
                        useVel = tr.estVel;
                    }
                    useVel = ClampVec3Length(useVel, maxPhysSpeed);
                    // Suppress minor terrain slope Z-noise on foot unless genuinely jumping/falling
                    if (tr.pose != 3 && std::fabs(useVel.z) < 65.0f) {
                        useVel.z = 0.0f;
                    }
                    // Subtract shooter's own vehicle velocity during drive-by fights
                    Vec3 relVel = {
                        useVel.x - localVehVel.x,
                        useVel.y - localVehVel.y,
                        useVel.z - localVehVel.z
                    };
                    float speedCm = std::sqrt(relVel.x * relVel.x + relVel.y * relVel.y + relVel.z * relVel.z);
                    // Hysteresis prevents lead indicator & aim point from flickering on/off near movement threshold
                    float enterThresh = (tr.pose == 3) ? 120.0f : 75.0f;
                    float exitThresh  = (tr.pose == 3) ? 70.0f  : 45.0f;
                    if (tr.leadActive) {
                        tr.leadActive = (speedCm >= exitThresh && speedCm <= 6000.0f);
                    } else {
                        tr.leadActive = (speedCm >= enterThresh && speedCm <= 6000.0f);
                    }
                    bool isMoving = tr.leadActive;
                    if (isMoving) {
                        resolvedVel = relVel;
                    }
                    if (isMoving || dist >= 105.0f) {
                        int leadBoneIdx = (aimBoneMode == 0) ? 0 : (aimBoneMode == 1 ? 2 : (aimBoneMode == 2 ? 3 : 11));
                        Vec3 baseAimWorld = {
                            tr.pos.x,
                            tr.pos.y,
                            tr.pos.z + ((aimBoneMode == 0) ? tr.halfH * 0.78f : (aimBoneMode == 1 ? tr.halfH * 0.36f : 0.0f))
                        };
                        if (tr.boneMissFrames <= 4 && tr.boneWorldMask != 0 &&
                            ((tr.boneWorldMask >> leadBoneIdx) & 1u) != 0 &&
                            DistMeters(tr.boneWorld[leadBoneIdx], tr.pos) < 2.5f) {
                            baseAimWorld = tr.boneWorld[leadBoneIdx];
                        }
                        float extraLatency = (tr.pose == 3) ? 0.040f : 0.020f;
                        float effDist = dist;
                        float flightT = 0.0f;
                        float muzzleMps = std::max(localBulletSpeedMps, 260.0f);
                        for (int iter = 0; iter < 2; ++iter) {
                            float rawT = effDist / muzzleMps;
                            float dragMult = 1.0f + std::clamp(effDist * 0.00075f, 0.0f, 0.34f);
                            flightT = std::clamp(rawT * dragMult, 0.0f, 1.05f);
                            if (!isMoving) break;
                            float predT = std::clamp(flightT + extraLatency, extraLatency, 1.10f);
                            Vec3 predPos = {
                                baseAimWorld.x + resolvedVel.x * predT,
                                baseAimWorld.y + resolvedVel.y * predT,
                                baseAimWorld.z + resolvedVel.z * predT
                            };
                            effDist = DistMeters(pov.location, predPos);
                        }
                        float leadT = isMoving ? std::clamp(flightT + extraLatency, extraLatency, 1.10f) : flightT;
                        // PUBG rifles are zeroed at 100m: apply gravity drop compensation above 100m zeroing
                        float dropCm = 0.0f;
                        if (effDist > 100.0f) {
                            float zeroT = 100.0f / muzzleMps;
                            float excessT2 = std::max(0.0f, flightT * flightT - zeroT * zeroT);
                            dropCm = 0.5f * 980.0f * excessT2 * 0.52f;
                        }
                        Vec3 aimWorld = {
                            baseAimWorld.x + resolvedVel.x * leadT,
                            baseAimWorld.y + resolvedVel.y * leadT,
                            baseAimWorld.z + resolvedVel.z * leadT + dropCm
                        };
                        Vec2 leadScr{};
                        float lDepth = 0.0f;
                        float leadPadX = screenW * 0.30f;
                        float leadPadY = screenH * 0.30f;
                        if (ProjectWithBasis(aimWorld, pov, basis, leadScr, lDepth) &&
                            leadScr.x >= -leadPadX && leadScr.x <= screenW + leadPadX &&
                            leadScr.y >= -leadPadY && leadScr.y <= screenH + leadPadY) {
                            if (tr.hasPrevLead && std::hypot(leadScr.x - tr.prevLeadX, leadScr.y - tr.prevLeadY) < 42.0f) {
                                leadScr.x = tr.prevLeadX * 0.35f + leadScr.x * 0.65f;
                                leadScr.y = tr.prevLeadY * 0.35f + leadScr.y * 0.65f;
                            }
                            tr.prevLeadX = leadScr.x;
                            tr.prevLeadY = leadScr.y;
                            tr.hasPrevLead = true;
                            p.leadX = leadScr.x;
                            p.leadY = leadScr.y;
                        } else {
                            tr.hasPrevLead = false;
                        }
                    } else {
                        tr.hasPrevLead = false;
                    }
                } else {
                    tr.leadActive = false;
                    tr.hasPrevLead = false;
                }
                pktTargetVel[outIdx - 1] = resolvedVel;
            }
            pkt.playerCount = outIdx;

            // 2. Vehicles (6-tick ~120ms) & Ground Loot (20-tick ~400ms) — skipped in Fight Mode
            bool allowVeh = vehiclesEnabled && !fightModeEnabled;
            bool allowItem = itemsEnabled && !fightModeEnabled;

            if (!allowVeh) {
                cachedVehWorld.clear();
            } else if (((frameTick % 6) == 1) || (cachedVehWorld.empty() && !localVehicles.empty())) {
                cachedVehWorld.clear();
                for (const auto& v : localVehicles) {
                    Vec3 pos{};
                    if (!ReadVehicleWorldPos(pid, v.addr, pos)) continue;
                    float dist = DistMeters(pov.location, pos);
                    if (dist < 2.0f || dist > 500.0f) continue;
                    CachedWorldScreenItem cw{};
                    cw.pos = pos; cw.category = 4;
                    memcpy(cw.label, v.label, sizeof(cw.label));
                    uintptr_t vCommon = 0;
                    if (Memory::Read(pid, v.addr + Offsets::VehicleCommon, vCommon) && Memory::IsValidPtr(vCommon)) {
                        float hp = 0, hpMax = 0, fuel = 0, fuelMax = 0;
                        if (Memory::Read(pid, vCommon + Offsets::VehicleHP, hp) &&
                            Memory::Read(pid, vCommon + Offsets::VehicleHPMax, hpMax) && hpMax > 1.0f) {
                            cw.hp = std::clamp((hp / hpMax) * 100.0f, 0.0f, 100.0f);
                        }
                        if (Memory::Read(pid, vCommon + Offsets::VehicleFuel, fuel) &&
                            Memory::Read(pid, vCommon + Offsets::VehicleFuelMax, fuelMax) && fuelMax > 1.0f) {
                            cw.fuel = std::clamp((fuel / fuelMax) * 100.0f, 0.0f, 100.0f);
                        }
                    }
                    uintptr_t vSeats = 0;
                    if (Memory::Read(pid, v.addr + Offsets::VehicleSeats, vSeats) && Memory::IsValidPtr(vSeats)) {
                        int32_t occ = 0, seats = 0;
                        if (Memory::Read(pid, vSeats + Offsets::SeatOccupiers + sizeof(uintptr_t), occ) && occ >= 0 && occ <= 12) {
                            cw.passengers = static_cast<uint8_t>(occ);
                        }
                        if (Memory::Read(pid, vSeats + Offsets::SeatList + sizeof(uintptr_t), seats) && seats > 0 && seats <= 12) {
                            cw.maxSeats = static_cast<uint8_t>(seats);
                        }
                    }
                    cachedVehWorld.push_back(cw);
                }
            }

            if (!allowItem) {
                cachedItemWorld.clear();
            } else if (((frameTick % 20) == 1) || (cachedItemWorld.empty() && !localItems.empty())) {
                bool hideEmptyCrates = (touchCfg.lootFlags & Proto::LOOT_OPT_HIDE_OPENED_CRATES) != 0;
                bool hideLowLoot = (touchCfg.lootFlags & Proto::LOOT_OPT_HIDE_LOW_LEVEL) != 0;
                cachedItemWorld.clear();
                for (const auto& it : localItems) {
                    if (hideLowLoot && !it.isBox && IsLowLevelLoot(it.itemId, it.category, it.label)) {
                        continue;
                    }
                    Vec3 pos{};
                    if (it.hasFixedPos) {
                        pos = it.fixedPos;
                    } else {
                        if (it.isBox) {
                            if (hideEmptyCrates && IsBoxEmpty(pid, it.addr)) continue;
                        } else if (IsItemPickedUp(pid, it.addr)) {
                            continue;
                        }
                        if (!ReadActorWorldPos(pid, it.addr, pos)) continue;
                    }
                    float dist = DistMeters(pov.location, pos);
                    float maxLootDist = (it.isBox || it.category == 1) ? 450.0f : 320.0f;
                    if (dist < 0.8f || dist > maxLootDist) continue;
                    CachedWorldScreenItem cw{};
                    cw.pos = pos; cw.category = it.category; cw.itemId = it.itemId;
                    memcpy(cw.label, it.label, sizeof(cw.label));
                    cachedItemWorld.push_back(cw);
                }
            }

            candVehicles.clear();
            for (const auto& cw : cachedVehWorld) {
                float dist = DistMeters(pov.location, cw.pos);
                if (dist < 2.0f || dist > 500.0f) continue;
                Vec2 scr{};
                float depth = 0.0f;
                if (!ProjectWithBasis(cw.pos, pov, basis, scr, depth)) continue;
                if (scr.x < -80.0f || scr.x > screenW + 80.0f || scr.y < -80.0f || scr.y > screenH + 80.0f) continue;
                Proto::WorldObject wo{};
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist; wo.category = 4;
                wo.hp = cw.hp; wo.fuel = cw.fuel;
                wo.passengers = cw.passengers; wo.maxSeats = cw.maxSeats;
                memcpy(wo.label, cw.label, sizeof(wo.label));
                candVehicles.push_back(wo);
            }
            if (candVehicles.size() > Proto::MAX_VEHICLES) {
                std::partial_sort(candVehicles.begin(), candVehicles.begin() + Proto::MAX_VEHICLES, candVehicles.end(),
                    [](const Proto::WorldObject& a, const Proto::WorldObject& b) { return a.dist < b.dist; });
            }
            uint32_t vCnt = static_cast<uint32_t>(std::min<size_t>(candVehicles.size(), Proto::MAX_VEHICLES));
            for (uint32_t i = 0; i < vCnt; ++i) pkt.vehicles[i] = candVehicles[i];
            pkt.vehicleCount = vCnt;

            candItems.clear();
            for (const auto& cw : cachedItemWorld) {
                float dist = DistMeters(pov.location, cw.pos);
                float maxEmitDist = (cw.category == 1) ? 450.0f : 320.0f;
                if (dist < 0.8f || dist > maxEmitDist) continue;
                Vec2 scr{};
                float depth = 0.0f;
                if (!ProjectWithBasis(cw.pos, pov, basis, scr, depth)) continue;
                if (scr.x < -40.0f || scr.x > screenW + 40.0f || scr.y < -40.0f || scr.y > screenH + 40.0f) continue;
                Proto::WorldObject wo{};
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist;
                wo.category = cw.category;
                wo.itemId = cw.itemId;
                memcpy(wo.label, cw.label, sizeof(wo.label));
                candItems.push_back(wo);
            }
            static constexpr size_t MAX_EMIT_ITEMS = 96;
            if (candItems.size() > MAX_EMIT_ITEMS) {
                std::partial_sort(candItems.begin(), candItems.begin() + MAX_EMIT_ITEMS, candItems.end(),
                    [](const Proto::WorldObject& a, const Proto::WorldObject& b) {
                        if ((a.category == 1) != (b.category == 1)) return a.category == 1;
                        return a.dist < b.dist;
                    });
            }
            uint32_t iCnt = static_cast<uint32_t>(std::min<size_t>(candItems.size(), MAX_EMIT_ITEMS));
            for (uint32_t i = 0; i < iCnt; ++i) pkt.items[i] = candItems[i];
            pkt.itemCount = iCnt;

            uint32_t gIdx = 0;
            std::vector<Vec3> smokeWorlds;
            for (const auto& gr : localGrenades) {
                if (gIdx >= Proto::MAX_GRENADES) break;
                Vec3 pos{};
                if (!ReadActorWorldPos(pid, gr.addr, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (strcmp(gr.label, "SMOKE") == 0 && dist <= 220.0f) {
                    smokeWorlds.push_back(pos);
                }
                if (dist > 120.0f) continue;
                Vec2 scr{};
                bool grBehind = false;
                float depth = 0.0f;
                if (!Project360WithBasis(pos, pov, basis, screenW, screenH, scr, grBehind, depth)) continue;
                Proto::WorldObject& wo = pkt.grenades[gIdx++];
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist; wo.category = 5;
                wo.isBehind = grBehind ? 1 : 0;
                memcpy(wo.label, gr.label, sizeof(wo.label));
            }
            pkt.grenadeCount = gIdx;

            if (gWebRadarEnabled.load() && (frameTick % 3) == 1) {
                std::string j = "{\"active\":true,\"players\":[";
                for (uint32_t i = 0; i < pkt.playerCount; ++i) {
                    const auto& rp = pkt.players[i];
                    if (i > 0) j += ',';
                    char buf[96]{};
                    snprintf(buf, sizeof(buf), "{\"rx\":%.3f,\"ry\":%.3f,\"d\":%.1f,\"vis\":%u,\"bot\":%u}",
                             rp.radarX, rp.radarY, rp.dist, rp.isVisible, rp.isBot);
                    j += buf;
                }
                j += "],\"vehicles\":[";
                size_t vehRadarMax = std::min<size_t>(cachedVehWorld.size(), 16);
                for (size_t i = 0; i < vehRadarMax; ++i) {
                    float rx = 0.0f, ry = 0.0f;
                    WorldToRadarLocal(cachedVehWorld[i].pos, pov, basis, rx, ry);
                    if (i > 0) j += ',';
                    char buf[96]{};
                    snprintf(buf, sizeof(buf), "{\"rx\":%.3f,\"ry\":%.3f,\"l\":\"%.12s\"}", rx, ry, cachedVehWorld[i].label);
                    j += buf;
                }
                j += "],\"grenades\":[";
                bool firstG = true;
                for (const auto& gr : localGrenades) {
                    Vec3 gpos{};
                    if (!ReadActorWorldPos(pid, gr.addr, gpos)) continue;
                    float rx = 0.0f, ry = 0.0f;
                    WorldToRadarLocal(gpos, pov, basis, rx, ry);
                    if (!firstG) j += ',';
                    firstG = false;
                    char buf[96]{};
                    snprintf(buf, sizeof(buf), "{\"rx\":%.3f,\"ry\":%.3f,\"l\":\"%.10s\"}", rx, ry, gr.label);
                    j += buf;
                }
                j += "]}";
                std::lock_guard<std::mutex> lk(gWebRadarMtx);
                gWebRadarJson.swap(j);
            }

            bool skipSmokeTargets = (touchCfg.aimFlags & Proto::AIM_OPT_SKIP_SMOKE) != 0 && !smokeWorlds.empty();
            auto isOccludedBySmoke = [&](const Vec3& targetPos) -> bool {
                if (!skipSmokeTargets) return false;
                for (const Vec3& sPos : smokeWorlds) {
                    if (RayIntersectsSphere(pov.location, targetPos, sPos, 460.0f)) return true;
                }
                return false;
            };

            // --- Authoritative Sticky Target Selection (100% synced between Visual Lock Line & Touch Aimbot) ---
            auto resolveAimPoint = [&](const Proto::PlayerData& pl, float& outX, float& outY) -> bool {
                float tx = pl.x;
                float ty = pl.y + pl.h * 0.10f;
                if (aimBoneMode == 0) {
                    if (pl.hasBones && (pl.boneMask & 1u)) { tx = pl.boneX[0]; ty = pl.boneY[0]; }
                    else { ty = pl.y + pl.h * 0.10f; }
                } else if (aimBoneMode == 1) {
                    if (pl.hasBones && (pl.boneMask & (1u << 2))) { tx = pl.boneX[2]; ty = pl.boneY[2]; }
                    else { ty = pl.y + pl.h * 0.28f; }
                } else if (aimBoneMode == 2) {
                    if (pl.hasBones && (pl.boneMask & (1u << 3))) { tx = pl.boneX[3]; ty = pl.boneY[3]; }
                    else { ty = pl.y + pl.h * 0.52f; }
                } else {
                    if (pl.hasBones && (pl.boneMask & (1u << 11))) { tx = pl.boneX[11]; ty = pl.boneY[11]; }
                    else if (pl.hasBones && (pl.boneMask & (1u << 15))) { tx = pl.boneX[15]; ty = pl.boneY[15]; }
                    else { ty = pl.y + pl.h * 0.77f; }
                }
                if (!std::isfinite(tx) || !std::isfinite(ty)) return false;
                outX = tx;
                outY = ty;
                return true;
            };

            bool firingNow = (frameFlags & Proto::FLAG_LOCAL_FIRING) != 0;
            bool adsNow    = (frameFlags & Proto::FLAG_LOCAL_ADS) != 0;
            bool trigOk = (aimWhenMode == 0) ||
                          (aimWhenMode == 1 && firingNow) ||
                          (aimWhenMode == 2 && adsNow) ||
                          (aimWhenMode == 3 && (firingNow || adsNow));

            touchAim.UpdateScreenMetrics(screenW, screenH, touchCfg.displayRot);
            bool hardFiringLock = rawFiringNow || (recoilGraceTicks > 0);
            bool userMovingCam  = !hardFiringLock && touchAim.IsUserOverridingCamera();
            bool visibleOnlyAim = (touchCfg.aimFlags & Proto::AIM_OPT_VISIBLE_ONLY) != 0;

            if (trigOk && !userMovingCam) {
                trigGraceTicks = 12; // ~240ms bridge across tap-fire/burst/quick-scope so sticky lock never drops mid-duel
            } else if (userMovingCam) {
                trigGraceTicks = 0;
            } else if (trigGraceTicks > 0) {
                trigGraceTicks--;
            }

            int lockedIdx = -1;
            float lockedAimX = screenW * 0.5f;
            float lockedAimY = screenH * 0.5f;
            bool holdExistingLock = false;

            if (postLossSwitchCooldown > 0) postLossSwitchCooldown--;
            if (visualAimEnabled || touchCfg.enabled != 0) {
                float cx = screenW * 0.5f;
                float cy = screenH * 0.5f;
                float maxFov = std::clamp(touchCfg.fovRadius, 40.0f, 400.0f);
                float maxFovSq = maxFov * maxFov;
                // Strict hard fight hold while firing; soft & manually switchable when user drags camera while not firing!
                bool activeFightHold = hardFiringLock || (!userMovingCam && (trigOk || ((firingNow || trigGraceTicks > 0) && stickyActor != 0)));
                float stickyFov = hardFiringLock ? std::max(maxFov * 2.8f, 480.0f)
                                                 : (userMovingCam ? maxFov : (activeFightHold ? std::max(maxFov * 2.0f, 360.0f) : (maxFov * 1.35f)));
                float stickyFovSq = stickyFov * stickyFov;
                float maxDistM = static_cast<float>(std::clamp<int32_t>(touchCfg.maxDist, 50, 450));

                auto scoreCandidate = [&](const Proto::PlayerData& pl, float d2) -> float {
                    if (aimPriorityMode == 1) return pl.dist;
                    if (aimPriorityMode == 2) return std::max(1.0f, pl.health) * 10.0f + pl.dist;
                    return d2;
                };

                // 1. Hold onto existing sticky target (100% hard-locked while firing; releases cleanly if user manually swipes away while not firing)
                float currentStickyScore = 1e30f;
                if (stickyActor != 0 && !userMovingCam) {
                    bool targetTerminated = false;
                    for (uint32_t i = 0; i < pkt.playerCount; ++i) {
                        if (pktActorAddrs[i] != stickyActor) continue;
                        const auto& pl = pkt.players[i];
                        bool plLos = ((pl.isVisible & Proto::VIS_BIT_LOS) != 0);
                        if (pl.isBehind != 0 || pl.dist > maxDistM ||
                            (visibleOnlyAim && !plLos) ||
                            (touchCfg.ignoreKnocked != 0 && pl.isKnocked != 0) ||
                            (touchCfg.ignoreBots != 0 && pl.isBot != 0) ||
                            isOccludedBySmoke(pktTargetWorldPos[i])) {
                            targetTerminated = true;
                            break;
                        }
                        float tx = 0.0f, ty = 0.0f;
                        if (!resolveAimPoint(pl, tx, ty)) break;
                        bool hasLeadPt = (touchCfg.useLead != 0 && (pl.leadX > 1.0f || pl.leadY > 1.0f) &&
                                          std::isfinite(pl.leadX) && std::isfinite(pl.leadY));
                        float dxBody = tx - cx, dyBody = ty - cy;
                        float d2Check = dxBody * dxBody + dyBody * dyBody;
                        if (hasLeadPt) {
                            float dxLead = pl.leadX - cx, dyLead = pl.leadY - cy;
                            d2Check = std::min(d2Check, dxLead * dxLead + dyLead * dyLead);
                        }
                        if (d2Check <= stickyFovSq) {
                            lockedIdx = static_cast<int>(i);
                            currentStickyScore = scoreCandidate(pl, d2Check);
                            stickyMissTicks = 0;
                            postLossSwitchCooldown = 0;
                            lockedAimX = hasLeadPt ? pl.leadX : tx;
                            lockedAimY = hasLeadPt ? pl.leadY : ty;
                        }
                        break;
                    }

                    if (lockedIdx < 0 && !targetTerminated && hardFiringLock && stickyMissTicks < 25) {
                        // Hold lock for up to ~500ms across brief ESP/recoil glitches while firing instead of jumping to enemy #2!
                        stickyMissTicks++;
                        holdExistingLock = true;
                    } else if (lockedIdx < 0) {
                        if (!targetTerminated && hardFiringLock) {
                            postLossSwitchCooldown = 10; // 200ms guard against snapping straight to another enemy mid-spray
                        }
                        stickyActor = 0;
                        switchCandActor = 0;
                        switchCandStreak = 0;
                        stickyMissTicks = 0;
                    }
                } else if (userMovingCam) {
                    stickyActor = 0;
                    switchCandActor = 0;
                    switchCandStreak = 0;
                    stickyMissTicks = 0;
                    postLossSwitchCooldown = 0;
                }

                // 2. When NOT firing with an existing lock, allow switching if another visible enemy clearly dominates for 5+ ticks!
                if (lockedIdx >= 0 && !hardFiringLock) {
                    int rivalIdx = -1;
                    float rivalBestScore = currentStickyScore * 0.50f;
                    float rivalAimX = lockedAimX, rivalAimY = lockedAimY;
                    for (uint32_t i = 0; i < pkt.playerCount; ++i) {
                        if (pktActorAddrs[i] == stickyActor) continue;
                        const auto& pl = pkt.players[i];
                        bool plLos = ((pl.isVisible & Proto::VIS_BIT_LOS) != 0);
                        if (pl.isBehind != 0 || pl.dist > maxDistM) continue;
                        if (visibleOnlyAim && !plLos) continue;
                        if (touchCfg.ignoreKnocked != 0 && pl.isKnocked != 0) continue;
                        if (touchCfg.ignoreBots != 0 && pl.isBot != 0) continue;
                        if (isOccludedBySmoke(pktTargetWorldPos[i])) continue;

                        float tx = 0.0f, ty = 0.0f;
                        if (!resolveAimPoint(pl, tx, ty)) continue;
                        bool hasLeadPt = (touchCfg.useLead != 0 && (pl.leadX > 1.0f || pl.leadY > 1.0f) &&
                                          std::isfinite(pl.leadX) && std::isfinite(pl.leadY));
                        float dxBody = tx - cx, dyBody = ty - cy;
                        float d2 = dxBody * dxBody + dyBody * dyBody;
                        if (hasLeadPt) {
                            float dxLead = pl.leadX - cx, dyLead = pl.leadY - cy;
                            d2 = std::min(d2, dxLead * dxLead + dyLead * dyLead);
                        }
                        if (d2 > maxFovSq) continue;
                        float sc = scoreCandidate(pl, d2);
                        if (sc < rivalBestScore) {
                            rivalBestScore = sc;
                            rivalIdx = static_cast<int>(i);
                            rivalAimX = hasLeadPt ? pl.leadX : tx;
                            rivalAimY = hasLeadPt ? pl.leadY : ty;
                        }
                    }
                    if (rivalIdx >= 0) {
                        uintptr_t rAddr = pktActorAddrs[rivalIdx];
                        if (rAddr == switchCandActor) {
                            switchCandStreak++;
                        } else {
                            switchCandActor = rAddr;
                            switchCandStreak = 1;
                        }
                        if (switchCandStreak >= 5) {
                            lockedIdx = rivalIdx;
                            lockedAimX = rivalAimX;
                            lockedAimY = rivalAimY;
                            stickyActor = rAddr;
                            switchCandActor = 0;
                            switchCandStreak = 0;
                        }
                    } else {
                        switchCandActor = 0;
                        switchCandStreak = 0;
                    }
                } else {
                    switchCandActor = 0;
                    switchCandStreak = 0;
                }

                // 3. Otherwise acquire best visible target inside FOV
                if (lockedIdx < 0 && !holdExistingLock && postLossSwitchCooldown == 0) {
                    float bestScore = 1e30f;
                    for (uint32_t i = 0; i < pkt.playerCount; ++i) {
                        const auto& pl = pkt.players[i];
                        bool plLos = ((pl.isVisible & Proto::VIS_BIT_LOS) != 0);
                        if (pl.isBehind != 0 || pl.dist > maxDistM) continue;
                        if (visibleOnlyAim && !plLos) continue;
                        if (touchCfg.ignoreKnocked != 0 && pl.isKnocked != 0) continue;
                        if (touchCfg.ignoreBots != 0 && pl.isBot != 0) continue;
                        if (isOccludedBySmoke(pktTargetWorldPos[i])) continue;

                        float tx = 0.0f, ty = 0.0f;
                        if (!resolveAimPoint(pl, tx, ty)) continue;
                        bool hasLeadPt = (touchCfg.useLead != 0 && (pl.leadX > 1.0f || pl.leadY > 1.0f) &&
                                          std::isfinite(pl.leadX) && std::isfinite(pl.leadY));
                        float dxBody = tx - cx, dyBody = ty - cy;
                        float d2 = dxBody * dxBody + dyBody * dyBody;
                        if (hasLeadPt) {
                            float dxLead = pl.leadX - cx, dyLead = pl.leadY - cy;
                            d2 = std::min(d2, dxLead * dxLead + dyLead * dyLead);
                        }
                        if (d2 > maxFovSq) continue;

                        float score = scoreCandidate(pl, d2);
                        if (score < bestScore) {
                            bestScore = score;
                            lockedIdx = static_cast<int>(i);
                            lockedAimX = hasLeadPt ? pl.leadX : tx;
                            lockedAimY = hasLeadPt ? pl.leadY : ty;
                        }
                    }
                }

                if (lockedIdx >= 0) {
                    stickyActor = pktActorAddrs[lockedIdx];
                    stickyMissTicks = 0;
                    pkt.players[lockedIdx].boneMask |= Proto::BONE_MASK_LOCKED;
                } else if (!holdExistingLock) {
                    stickyActor = 0;
                    stickyMissTicks = 0;
                }
            } else {
                stickyActor = 0;
                switchCandActor = 0;
                switchCandStreak = 0;
                stickyMissTicks = 0;
                postLossSwitchCooldown = 0;
                trigGraceTicks = 0;
            }

            // --- Calibrated Touch Proxy Execution & Closed-Loop Auto-Calibration ---
            if (touchAim.IsCalibrating()) {
                touchAim.TickCalibration(true, pov, basis, screenW, screenH, touchCfg);
                Proto::TouchTelemetry tel{};
                touchAim.FillTelemetry(tel);
                if (tel.calibState == Proto::CALIB_DONE && tel.calibSeqAck != 0 &&
                    tel.calibSeqAck != lastAppliedCalibAck) {
                    lastAppliedCalibAck = tel.calibSeqAck;
                    touchCfg.sensScaleX = tel.calibScaleX;
                    touchCfg.sensScaleY = tel.calibScaleY;
                    uint8_t keepPrefer = touchCfg.axisFlags & Proto::AXIS_PREFER_UINPUT;
                    touchCfg.axisFlags = keepPrefer | (tel.detectedAxisFlags & 0x07u);
                }
            } else if (touchCfg.enabled != 0) {
                if (!touchAim.IsOpen()) {
                    touchAim.EnsureInit(screenW, screenH);
                }
                if (trigOk && lockedIdx >= 0) {
                    uintptr_t curAimActor = pktActorAddrs[lockedIdx];
                    if (prevAimActor != 0 && prevAimActor != curAimActor) {
                        touchAim.OnTargetChanged();
                    }
                    prevAimActor = curAimActor;

                    const auto& lockedPl = pkt.players[lockedIdx];
                    bool targetInVeh = (lockedPl.pose == 3);
                    float feedYawDeg = 0.0f;
                    float feedPitchDeg = 0.0f;
                    if (touchCfg.useLead != 0 && lockedPl.dist >= 8.0f) {
                        const Vec3& tv = pktTargetVel[lockedIdx];
                        float distCm = std::max(lockedPl.dist * 100.0f, 800.0f);
                        float vRight = tv.x * basis.axisY.x + tv.y * basis.axisY.y + tv.z * basis.axisY.z;
                        float vUp    = tv.x * basis.axisZ.x + tv.y * basis.axisZ.y + tv.z * basis.axisZ.z;
                        float closeFade = std::clamp((lockedPl.dist - 8.0f) / 14.0f, 0.20f, 1.0f);
                        static constexpr float kRad2DegTick = (180.0f / 3.14159265358979323846f) * 0.02f;
                        float maxFfYaw = targetInVeh ? 2.2f : 1.15f;
                        feedYawDeg   = std::clamp((vRight / distCm) * kRad2DegTick * closeFade, -maxFfYaw, maxFfYaw);
                        feedPitchDeg = std::clamp((vUp / distCm) * kRad2DegTick * closeFade, -0.8f, 0.8f);
                    }
                    bool recoilFiring = hardFiringLock;
                    float smartBaseRecoilDeg = ComputeSmartRecoilDegPerTick(
                        localWeaponName, localShootIntervalSec, localAccVRecoilFactor,
                        localPose, localInVehicle, pov.fov, adsNow, lockedPl.dist, touchCfg);
                    touchAim.AimStep(lockedAimX, lockedAimY, screenW * 0.5f, screenH * 0.5f,
                                     screenW, screenH, pov.fov, basis.projScale, touchCfg, recoilFiring,
                                     feedYawDeg, feedPitchDeg, smartBaseRecoilDeg,
                                     pov.rotation.x, pov.rotation.y, adsNow, targetInVeh, hardFiringLock);
                } else if (trigOk && holdExistingLock && hardFiringLock) {
                    // Hold steady recoil compensation across brief 1-2 tick lock glitches without dropping touch slot
                    float smartBaseRecoilDeg = ComputeSmartRecoilDegPerTick(
                        localWeaponName, localShootIntervalSec, localAccVRecoilFactor,
                        localPose, localInVehicle, pov.fov, adsNow, 60.0f, touchCfg);
                    touchAim.AimStep(screenW * 0.5f, screenH * 0.5f, screenW * 0.5f, screenH * 0.5f,
                                     screenW, screenH, pov.fov, basis.projScale, touchCfg, true,
                                     0.0f, 0.0f, smartBaseRecoilDeg,
                                     pov.rotation.x, pov.rotation.y, adsNow, false, true);
                } else {
                    prevAimActor = 0;
                    touchAim.Release();
                }
            } else if (touchAim.IsOpen()) {
                prevAimActor = 0;
                touchAim.Close();
            }

            touchAim.FillTelemetry(pkt.touch);
            pkt.status = Proto::STATUS_OK;
            if ((frameTick % 300) == 1) {
                char logBuf[320]{};
                snprintf(logBuf, sizeof(logBuf),
                         "LIVE_STAT cam=(%.0f,%.0f,%.0f) fov=%.1f bSpd=%.0fm/s flags=%u | ply=%zu/%u veh=%u item=%u | tch=%u/%u",
                         pov.location.x, pov.location.y, pov.location.z, pov.fov,
                         localBulletSpeedMps, frameFlags,
                         localPlayers.size(), pkt.playerCount, pkt.vehicleCount, pkt.itemCount,
                         pkt.touch.backendType, pkt.touch.calibState);
                LogMsg(logBuf);
            }
            if (!SendAll(client, &pkt, sizeof(pkt))) break;
            // ~60 Hz pacing with light jitter (15.6..16.8ms) aligned to 60/120Hz VSync
            int64_t targetUs = 15600LL + static_cast<int64_t>((frameTick * 1103515245u + 12345u) % 1201u);
            int64_t elapsedUs = monotonicUs() - frameStartUs;
            if (elapsedUs < targetUs) {
                usleep(static_cast<useconds_t>(targetUs - elapsedUs));
            }
        }
        gClientConnected.store(false);
        touchAim.Close();
        close(client);
    }
    gRunning.store(false);
    close(srv);
    return 0;
}
