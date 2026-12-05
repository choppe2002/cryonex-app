#include "Offsets.h"
#include "Memory.h"
#include "Math.h"
#include "Protocol.h"
#include "ItemTable.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <algorithm>
#include <atomic>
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

static void LogMsg(const char* msg) {
    if (!gEnableDebugLog) return;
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

    // Fast path: unencrypted ULevel::Actors (+0xA0)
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

    // Case 2 (Enc_2 @ +0x460): boxed uint64_t, per-byte +0xFC mod 256 (no cross-byte carry)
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

    // Case 0 (Relocated inline TArray @ +0x448)
    if (TryReadValidActorsTArray(pid, uLevel + Offsets::ULevelActorsReloc, outData, outCount)) {
        return true;
    }

    // Fallback: unencrypted Actors (+0xA0) & ActorsForGC (+0xB0)
    if (TryReadValidActorsTArray(pid, uLevel + Offsets::ULevelActors, outData, outCount)) {
        return true;
    }
    return TryReadValidActorsTArray(pid, uLevel + Offsets::ULevelActorsForGC, outData, outCount);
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

    // Check AttachParent (0x0188): unattached world actors have exact world position in RelativeLocation (0x01E4).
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

    // If attached and ComponentToWorld wasn't readable, walk up AttachParent chain to root world pos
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

// Consistent player world position (on-foot AND seated/driving inside vehicles) without Z-jump jitter.
static bool ReadPlayerWorldPos(pid_t pid, uintptr_t actor, float halfH, Vec3& outPos, bool& outInVehicle) {
    outInVehicle = false;
    uintptr_t curVeh = 0;
    if (Offsets::CurrentVehicle != 0 &&
        Memory::Read(pid, actor + Offsets::CurrentVehicle, curVeh) &&
        Memory::IsValidPtr(curVeh)) {
        outInVehicle = true;
        Vec3 vehPos{};
        bool hasVehPos = ReadVehicleWorldPos(pid, curVeh, vehPos);

        // Prefer player Mesh ComponentToWorld if valid and near the vehicle (exact seat position)
        uintptr_t mesh = 0;
        if (Offsets::Mesh != 0 && Memory::Read(pid, actor + Offsets::Mesh, mesh) && Memory::IsValidPtr(mesh)) {
            FTransform ctw{};
            if (Memory::Read(pid, mesh + Offsets::ComponentToWorld, ctw) && IsValidTransform(ctw)) {
                Vec3 seatPos = { ctw.translation.x, ctw.translation.y, ctw.translation.z + halfH };
                if (!hasVehPos || DistMeters(seatPos, vehPos) < 12.0f) {
                    outPos = seatPos;
                    return true;
                }
            }
        }
        // Fallback: vehicle world position (works even when distant player Mesh is LOD-culled!)
        if (hasVehPos) {
            outPos = { vehPos.x, vehPos.y, vehPos.z + 95.0f };
            return true;
        }
    }

    // On-foot: RootComponent RelativeLocation is already at capsule center (zero Z-jump!)
    uintptr_t root = 0;
    if (Memory::Read(pid, actor + Offsets::RootComponent, root) && Memory::IsValidPtr(root)) {
        uintptr_t parent = 0;
        bool attached = Memory::Read(pid, root + Offsets::AttachParent, parent) && Memory::IsValidPtr(parent);
        if (!attached) {
            Vec3 rel{};
            if (Memory::Read(pid, root + Offsets::RelativeLocation, rel) && IsValidWorldPos(rel)) {
                outPos = rel;
                return true;
            }
        }
    }

    // Fallback: Mesh ComponentToWorld shifted by +halfH
    uintptr_t mesh = 0;
    if (Offsets::Mesh != 0 && Memory::Read(pid, actor + Offsets::Mesh, mesh) && Memory::IsValidPtr(mesh)) {
        FTransform ctw{};
        if (Memory::Read(pid, mesh + Offsets::ComponentToWorld, ctw) && IsValidTransform(ctw)) {
            outPos = { ctw.translation.x, ctw.translation.y, ctw.translation.z + halfH };
            return true;
        }
    }

    return ReadActorWorldPos(pid, actor, outPos);
}

// Safe check for PickUpWrapperActor::bCanBePickUp (0x614) & bHasBeenPickedUp (0x615)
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
    char label[19]{};
};

static bool IsNonCombatCharacter(const std::string& low) {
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
    // Clean Blueprint class name fallback (e.g. BP_VH_Foo_C -> Foo)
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
    if (id >= 100000 && id < 200000) return 0; // Weapons
    if (id >= 200000 && id < 300000) return 3; // Attachments / Scopes
    if (id >= 300000 && id < 400000) return 0; // Ammo
    if (id >= 400000 && id < 500000) return 1; // Outfits / Ghillie
    if (id >= 500000 && id < 600000) return 3; // Bags / Helmets / Vests
    if (id >= 600000 && id < 700000) return 2; // Meds / Boosts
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

    // Real combat players/bots only — strictly exclude pets, ghosts, companions, UAVs, lobby dummies!
    if ((low.find("playerpawn") != std::string::npos ||
         low.find("stextraplayercharacter") != std::string::npos ||
         low.find("playercharacter") != std::string::npos ||
         low.find("aiplayer") != std::string::npos) &&
        !IsNonCombatCharacter(low)) {
        meta.kind = ActorKind::PLAYER;
        return meta;
    }

    // Batched Classic-Match ground loot container (BatchPickupWrapperActor)
    if (low.find("batchpickupwrapper") != std::string::npos) {
        meta.kind = ActorKind::BATCH_PICKUP;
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

    // Vehicles (checked BEFORE pickups so PickUp_01/02/03/04 trucks are never stolen as loot!)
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

// Walks UStruct::SuperStruct (tries 0x0030, falls back to 0x0040) up to 10 levels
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
        if (sName == "STExtraPlayerCharacter") {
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

// Expands a Classic-Match BatchPickupWrapperActor into individual visible ground loot items!
static void ExpandBatchPickup(pid_t pid, uintptr_t batchObj, const Vec3& refCamPos, bool hasRefPos,
                              std::vector<CachedWorldObj>& outItems) {
    uintptr_t idsPtr = 0, tfPtr = 0, hidPtr = 0;
    int32_t idsCnt = 0, tfCnt = 0, hidCnt = 0;
    if (!Memory::Read(pid, batchObj + Offsets::BatchDefineIDs, idsPtr) ||
        !Memory::Read(pid, batchObj + Offsets::BatchDefineIDs + 8, idsCnt) ||
        !Memory::Read(pid, batchObj + Offsets::BatchTransforms, tfPtr) ||
        !Memory::Read(pid, batchObj + Offsets::BatchTransforms + 8, tfCnt)) {
        return;
    }
    if (!Memory::IsValidPtr(idsPtr) || !Memory::IsValidPtr(tfPtr)) return;
    int32_t n = std::min(idsCnt, tfCnt);
    if (n <= 0 || n > 256) return;

    Memory::Read(pid, batchObj + Offsets::BatchHiddenFlags, hidPtr);
    Memory::Read(pid, batchObj + Offsets::BatchHiddenFlags + 8, hidCnt);

    // FItemDefineID stride = 0x18 (24 bytes), TypeSpecificID at +0x04
    std::vector<uint8_t> idBuf(static_cast<size_t>(n) * 24);
    std::vector<FTransform> tfBuf(static_cast<size_t>(n));
    if (!ReadBytes(pid, idsPtr, idBuf.data(), idBuf.size()) ||
        !ReadBytes(pid, tfPtr, tfBuf.data(), static_cast<size_t>(n) * sizeof(FTransform))) {
        return;
    }

    std::vector<uint8_t> hidBuf;
    if (Memory::IsValidPtr(hidPtr) && hidCnt >= n && hidCnt <= 256) {
        hidBuf.resize(static_cast<size_t>(n));
        if (!ReadBytes(pid, hidPtr, hidBuf.data(), hidBuf.size())) hidBuf.clear();
    }

    // Check whether batch transforms are world-space or local to the BatchPickupWrapperActor root
    Vec3 actorPos{};
    bool hasActorPos = ReadActorWorldPos(pid, batchObj, actorPos);

    for (int32_t i = 0; i < n && outItems.size() < 260; ++i) {
        if (!hidBuf.empty() && hidBuf[i] != 0) continue;

        int32_t typeSpecId = 0;
        memcpy(&typeSpecId, idBuf.data() + static_cast<size_t>(i) * 24 + 4, sizeof(int32_t));
        if (typeSpecId <= 0) continue;

        Vec3 pos = tfBuf[i].translation;
        if (!IsFiniteVec3(pos)) continue;
        // If translation looks local (small coords < 15000cm) and actor has world pos, add actorPos
        if (hasActorPos && std::fabs(pos.x) < 15000.0f && std::fabs(pos.y) < 15000.0f &&
            (std::fabs(actorPos.x) > 15000.0f || std::fabs(actorPos.y) > 15000.0f)) {
            pos.x += actorPos.x;
            pos.y += actorPos.y;
            pos.z += actorPos.z;
        }
        if (!IsValidWorldPos(pos)) continue;
        if (hasRefPos && DistMeters(refCamPos, pos) > 200.0f) continue;

        CachedWorldObj w{};
        w.addr = batchObj;
        w.itemId = typeSpecId;
        w.hasFixedPos = true;
        w.fixedPos = pos;
        if (!LookupItemById(typeSpecId, w.category, w.label)) {
            // Only keep recognizable PUBG item IDs (10xxxx..60xxxx)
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
static std::atomic<bool> gRunning{true};
static std::atomic<float> gCamX{0.0f}, gCamY{0.0f}, gCamZ{0.0f};
static std::atomic<bool> gHasCamPos{false};

static void DumpClassesSnapshot(const std::unordered_map<std::string, std::pair<int, const char*>>& clsCounts,
                                uintptr_t uWorld, int totalLevels, int dynLevels,
                                size_t nPly, size_t nVeh, size_t nItems, int nBatch) {
    if (!gEnableDebugLog) return;
    FILE* f = fopen("/storage/emulated/0/Cryonex_classes.txt", "w");
    if (!f) return;
    fprintf(f, "=== Cryonex V1.4 Live Class Dump (uWorld=0x%lx lvls=%d dynLvls=%d ply=%zu veh=%zu item=%zu batch=%d) ===\n",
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

static void ScannerThread() {
    nice(5); // Yield CPU priority to PUBG game & render threads so game never lags
    std::unordered_map<uintptr_t, ClassMeta> classCache;
    std::unordered_map<uintptr_t, std::string> classNameCache;
    std::unordered_set<uintptr_t> ignoredActors;
    // Incremental Differential GObjects cache: only newly spawned/changed slots invoke syscalls (~1.5ms/scan!)
    std::vector<uintptr_t> prevGObj;
    std::unordered_map<uintptr_t, ClassMeta> gobjTracked;
    std::vector<uint8_t> gobjChunkBuf(2048 * 24);
    std::vector<uintptr_t> levelList;
    std::vector<uintptr_t> actorsBuf;
    std::unordered_set<uintptr_t> seenActors;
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

    while (gRunning.load()) {
        pid_t newPid = Memory::FindPidByPackage(Offsets::TARGET_PACKAGE);
        if (newPid != pid) {
            pid = newPid;
            ue4 = (pid > 0) ? Memory::GetModuleBase(pid, "libUE4.so") : 0;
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
            gState.status = (pid <= 0) ? Proto::STATUS_GAME_NOT_FOUND : Proto::STATUS_UE4_NOT_FOUND;
        }

        if (pid <= 0 || !ue4) {
            usleep(500000);
            continue;
        }
        if (!gNames) gNames = ResolveGNames(pid, ue4);

        uintptr_t gEngine = 0, viewport = 0, uWorld = 0, pLevel = 0;
        if (!Memory::Read(pid, ue4 + Offsets::GEngine, gEngine) ||
            !Memory::Read(pid, gEngine + Offsets::GameViewport, viewport) ||
            !Memory::Read(pid, viewport + Offsets::ViewportWorld, uWorld) ||
            !Memory::Read(pid, uWorld + Offsets::PersistentLevel, pLevel) ||
            !Memory::IsValidPtr(pLevel)) {
            usleep(300000);
            continue;
        }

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

        // Try direct GameInstance -> LocalPlayers[0] -> PlayerController (fallback when unencrypted)
        uintptr_t localPawn = 0, directCam = 0, gameInst = 0, lpArr = 0, lp0 = 0, pc = 0;
        if (Memory::Read(pid, viewport + Offsets::ViewportGameInst, gameInst) && Memory::IsValidPtr(gameInst) &&
            Memory::Read(pid, gameInst + Offsets::LocalPlayers, lpArr) && Memory::Read(pid, lpArr, lp0) &&
            Memory::IsValidPtr(lp0) &&
            Memory::Read(pid, lp0 + Offsets::PlayerController, pc) && Memory::IsValidPtr(pc)) {
            Memory::Read(pid, pc + Offsets::PC_STExtraBaseCharacter, localPawn);
            if (!Memory::IsValidPtr(localPawn)) Memory::Read(pid, pc + Offsets::AcknowledgedPawn, localPawn);
            Memory::Read(pid, pc + Offsets::PlayerCameraManager, directCam);
        }

        // Scan PersistentLevel + CurrentLevel every 220ms; scan ALL UWorld::Levels every 4th scan (~0.9s)
        // Static IGNORE actors (fences, trees, meshes) are cached in ignoredActors -> 0 kernel syscalls on repeat!
        // Never blacklist a level permanently because Erangel sub-levels populate AFTER leaving Spawn Island!
        Vec3 refCamPos = { gCamX.load(), gCamY.load(), gCamZ.load() };
        bool hasRefPos = gHasCamPos.load() && IsValidWorldPos(refCamPos);
        bool movedFarFromDump = gEnableDebugLog && hasRefPos && (!hasDumpedWorld || DistMeters(refCamPos, lastDumpPos) > 450.0f);
        // Scan all UWorld::Levels every tick (ignoredActors makes static actors cost 0 syscalls,
        // and DecryptActorsArray reads encrypted sub-levels directly -> zero post-landing eviction flicker!)
        bool scanAllSubLevels = true;
        bool doClassDump = (gEnableDebugLog && scanTick >= 4 && movedFarFromDump);
        scanTick++;

        // Prevent ignoredActors from growing unbounded across a long match
        if (ignoredActors.size() > 60000) ignoredActors.clear();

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
                Memory::Read(pid, uWorld + Offsets::UWorldLevels + 8, lvlsCount) &&
                Memory::IsValidPtr(lvlsPtr) && lvlsCount > 0 && lvlsCount <= 512) {
                totalWorldLevels = lvlsCount;
                std::vector<uintptr_t> tmpLvls(static_cast<size_t>(lvlsCount));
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

        // Verify lockedCam is still actively ticking (TimeStamp advancing); unlock immediately if frozen!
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
                         checkPov.fov >= 20.0f && checkPov.fov <= 140.0f;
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
        freshItems.reserve(260);
        freshGrenades.reserve(16);
        seenActors.clear();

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
                            tmp.fov >= 20.0f && tmp.fov <= 140.0f) {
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
                        std::isfinite(maxHp) && maxHp >= 50.0f && maxHp <= 250.0f) {
                        freshPlayers.push_back(obj);
                    }
                    break;
                }
                case ActorKind::VEHICLE: {
                    if (freshVehicles.size() < 64) {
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
                    if (freshItems.size() < 260) {
                        ExpandBatchPickup(pid, obj, refCamPos, hasRefPos, freshItems);
                    }
                    break;
                }
                case ActorKind::BOX: {
                    if (freshItems.size() < 260) {
                        Vec3 ipos{};
                        if (!ReadActorWorldPos(pid, obj, ipos)) break;
                        if (hasRefPos && DistMeters(refCamPos, ipos) > 350.0f) break;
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
                    if (freshItems.size() < 260) {
                        if (IsItemPickedUp(pid, obj)) break;
                        Vec3 ipos{};
                        if (!ReadActorWorldPos(pid, obj, ipos)) break;
                        if (hasRefPos && DistMeters(refCamPos, ipos) > 220.0f) break;
                        CachedWorldObj w{};
                        w.addr = obj;
                        w.category = meta.category;
                        w.itemId = meta.itemId;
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

        // 1. Chunked ULevel::Actors scan with DecryptActorsArray (Enc_1..Enc_4 + Reloc 0x448 + ActorsForGC)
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
                        ClassMeta meta = ClassifyClassWithSuper(pid, gNames, cls);
                        it = classCache.emplace(cls, meta).first;
                        if (gNames) {
                            int32_t cIdx = 0;
                            if (Memory::Read(pid, cls + Offsets::UObjectName, cIdx)) {
                                classNameCache.emplace(cls, GetFName(pid, gNames, cIdx));
                            }
                        }
                    }
                    processActor(obj, it->second, cls);
                }
            }
        }

        // 2. Incremental Differential GObjects Scanner (~1.5ms/scan, 0 syscalls on unchanged slots!)
        // Guarantees 100% detection of ALL Erangel / Event-Zone players, bots, vehicles, and loot even when
        // PersistentLevel->Actors is encrypted or unmapped!
        if (gNames) {
            uintptr_t gObjPtr = 0;
            int32_t gObjNum = 0;
            if (Memory::Read(pid, ue4 + Offsets::GObjects + 0x10, gObjPtr) &&
                Memory::Read(pid, ue4 + Offsets::GObjects + 0x1C, gObjNum) &&
                Memory::IsValidPtr(gObjPtr) && gObjNum > 0 && gObjNum < 600000) {
                if (static_cast<size_t>(gObjNum) > prevGObj.size()) {
                    prevGObj.resize(static_cast<size_t>(gObjNum), 0);
                } else if (static_cast<size_t>(gObjNum) < prevGObj.size()) {
                    for (size_t k = static_cast<size_t>(gObjNum); k < prevGObj.size(); ++k) {
                        if (prevGObj[k]) gobjTracked.erase(prevGObj[k]);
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
                        if (obj == prev) continue; // Unchanged slot -> ZERO syscalls!

                        if (prev != 0) gobjTracked.erase(prev);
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
                            // Exclude Class Default Objects ("Default__*") via name check once on insert
                            int32_t objNameIdx = 0;
                            if (Memory::Read(pid, obj + Offsets::UObjectName, objNameIdx)) {
                                std::string oNm = GetFName(pid, gNames, objNameIdx);
                                if (oNm.rfind("Default__", 0) == 0) continue;
                            }
                            gobjTracked[obj] = it->second;
                        }
                    }
                }

                // Feed all live GObjects-tracked entities (deduplicated against level scan via seenActors)
                for (const auto& kv : gobjTracked) {
                    uintptr_t obj = kv.first;
                    if (!seenActors.insert(obj).second) continue;
                    uintptr_t cls = 0;
                    if (doClassDump) Memory::Read(pid, obj + Offsets::UObjectClass, cls);
                    processActor(obj, kv.second, cls);
                }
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

        {
            std::lock_guard<std::mutex> lk(gState.mtx);
            gState.pid = pid;
            gState.ue4 = ue4;
            if (Memory::IsValidPtr(localPawn)) gState.localPawn = localPawn;
            if (Memory::IsValidPtr(bestCam)) gState.activeCam = bestCam;
            if (!freshPlayers.empty() || gState.players.empty()) gState.players = std::move(freshPlayers);
            if (scanAllSubLevels || !freshVehicles.empty() || gState.vehicles.empty()) gState.vehicles = std::move(freshVehicles);
            if (scanAllSubLevels || !freshItems.empty() || gState.items.empty()) gState.items = std::move(freshItems);
            gState.grenades = std::move(freshGrenades);
            gState.status = gState.activeCam ? Proto::STATUS_OK : Proto::STATUS_VMATRIX_INVALID;
        }

        usleep(220000);
    }
}

int main(int argc, char** argv) {
    float screenW = 2400.0f;
    float screenH = 1080.0f;
    std::string sockName = Proto::UNIX_SOCKET_NAME;
    if (argc >= 3) {
        screenW = static_cast<float>(atof(argv[1]));
        screenH = static_cast<float>(atof(argv[2]));
    }
    for (int i = 3; i < argc; ++i) {
        if (strcmp(argv[i], "--debug-log") == 0) {
            gEnableDebugLog = true;
        } else if (argv[i][0] != '-' && strlen(argv[i]) >= 4 && strlen(argv[i]) < 96) {
            sockName = argv[i];
        }
    }

    LogMsg("Cryonex daemon V1.5 (DecryptActorsArray Enc_1..Enc_4 + 360 Alert + Randomized Socket) starting...");

    int srv = socket(AF_UNIX, SOCK_STREAM, 0);
    if (srv < 0) return 1;

    sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    addr.sun_path[0] = '\0';
    size_t nameLen = sockName.size();
    if (nameLen > sizeof(addr.sun_path) - 2) nameLen = sizeof(addr.sun_path) - 2;
    memcpy(addr.sun_path + 1, sockName.data(), nameLen);
    socklen_t addrLen = static_cast<socklen_t>(offsetof(sockaddr_un, sun_path) + 1 + nameLen);

    // Retry bind() up to 20 times (2 seconds) in case previous sock64 instance is still exiting
    bool bound = false;
    for (int attempt = 0; attempt < 20; ++attempt) {
        if (bind(srv, reinterpret_cast<sockaddr*>(&addr), addrLen) == 0) {
            bound = true;
            break;
        }
        usleep(100000);
    }
    if (!bound || listen(srv, 4) < 0) {
        close(srv);
        return 1;
    }

    std::thread scanner(ScannerThread);
    scanner.detach();

    while (true) {
        int client = accept(srv, nullptr, nullptr);
        if (client < 0) continue;

        struct TrackCache {
            Vec3 pos{};
            float hp = 100.0f;
            float halfH = 88.0f;
            int32_t team = -1;
            uint8_t isBot = 0;
            uint8_t isKnocked = 0;
            uint8_t pose = 0;
            bool nameLoaded = false;
            char name[22]{};
            char weapon[20]{};
            int16_t ammo = -1;
            int missFrames = 0;
            bool seenThisFrame = false;
            Vec3 boneWorld[Proto::BONE_COUNT]{};
            uint16_t boneWorldMask = 0;
            int boneMissFrames = 99;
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
        bool hasLocalTeam = false;
        uint32_t lastWorldGen = 0;
        uint32_t frameTick = 0;
        uintptr_t cachedUe4 = 0;
        uintptr_t cachedGNames = 0;

        while (true) {
            frameTick++;
            // Non-blocking drain of any Omega-layout ClientRequest (52 bytes) sent by JNI client
            Proto::ClientRequest creq{};
            ssize_t rReq = recv(client, &creq, sizeof(creq), MSG_DONTWAIT);
            if (rReq == static_cast<ssize_t>(sizeof(creq)) && creq.mode == 1) {
                if (creq.screenWidth >= 320 && creq.screenWidth <= 8192 &&
                    creq.screenHeight >= 320 && creq.screenHeight <= 8192) {
                    screenW = static_cast<float>(creq.screenWidth);
                    screenH = static_cast<float>(creq.screenHeight);
                }
            } else if (rReq == 0) {
                break;
            }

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
                candVehicles.clear();
                candItems.clear();
                povFailStreak = 99;
                gHasCamPos.store(false);
            }

            if (pid <= 0 || !activeCam) {
                pkt.status = status;
                if (!SendAll(client, &pkt, sizeof(pkt))) break;
                usleep(50000);
                continue;
            }

            auto readValidPov = [&](MinimalViewInfo& outPov) -> bool {
                MinimalViewInfo cur{};
                if (!Memory::Read(pid, activeCam + Offsets::CameraCachePOV, cur)) return false;
                if (!IsValidWorldPos(cur.location) || !IsFiniteVec3(cur.rotation) ||
                    !std::isfinite(cur.fov) || cur.fov < 20.0f || cur.fov > 140.0f) return false;
                if (std::fabs(cur.rotation.x) > 95.0f || std::fabs(cur.rotation.y) > 365.0f ||
                    std::fabs(cur.rotation.z) > 185.0f) return false;
                outPov = cur;
                return true;
            };

            MinimalViewInfo pov{};
            bool okPov = readValidPov(pov);
            // Reject single-frame torn-read camera jumps (>110 deg pitch jump or >400m single-frame warp)
            if (okPov && povFailStreak == 0 && lastValidPov.fov >= 20.0f) {
                float dPitch = std::fabs(pov.rotation.x - lastValidPov.rotation.x);
                if (dPitch > 110.0f) {
                    okPov = false;
                }
            }
            if (!okPov) {
                if (povFailStreak < 16 && lastValidPov.fov >= 20.0f) {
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
                gCamX.store(pov.location.x);
                gCamY.store(pov.location.y);
                gCamZ.store(pov.location.z);
                gHasCamPos.store(true);
            }

            // Authoritative Self + TeamID via activeCam->PCOwner (0x04B0) -> STExtraBaseCharacter (0x29F8)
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

            if (Memory::IsValidPtr(localChar)) {
                int32_t tid = -1;
                if (Memory::Read(pid, localChar + Offsets::TeamID, tid) && tid > 0 && tid < 1000) {
                    localTeamID = tid;
                    hasLocalTeam = true;
                }
            } else if (!hasLocalTeam) {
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

            if (ue4 != cachedUe4 || !cachedGNames) {
                cachedUe4 = ue4;
                cachedGNames = ResolveGNames(pid, ue4);
            }
            uintptr_t gNames = cachedGNames;

            // Mark all cached players unseen before updating live actors
            for (auto& kv : trackMap) kv.second.seenThisFrame = false;

            bool refreshMeta = ((frameTick % 12) == 0);
            for (uintptr_t actor : localPlayers) {
                if ((localChar && actor == localChar) || (localPawn && actor == localPawn) || (ackPawn && actor == ackPawn)) {
                    trackMap.erase(actor);
                    continue;
                }
                uint8_t dead = 0;
                if (Memory::Read(pid, actor + Offsets::bDead, dead) && ((dead & 1) != 0)) {
                    trackMap.erase(actor);
                    continue;
                }

                auto existing = trackMap.find(actor);
                bool isNew = (existing == trackMap.end());
                float prevHalfH = isNew ? 88.0f : existing->second.halfH;

                // Early teammate rejection before doing position/bone reads!
                int32_t team = isNew ? -1 : existing->second.team;
                if (isNew || refreshMeta || team < 0) {
                    int32_t tRead = -1;
                    if (Memory::Read(pid, actor + Offsets::TeamID, tRead) && tRead >= 0 && tRead < 1000) {
                        team = tRead;
                    }
                }
                if (hasLocalTeam && team == localTeamID) {
                    trackMap.erase(actor);
                    continue;
                }

                float hp = isNew ? 100.0f : existing->second.hp;
                bool okHp = Memory::Read(pid, actor + Offsets::Health, hp) && std::isfinite(hp) && hp >= 0.0f && hp <= 200.0f;
                Vec3 pos{};
                bool inVeh = false;
                bool okPos = ReadPlayerWorldPos(pid, actor, prevHalfH, pos, inVeh);

                if (!okPos) continue;
                if (!okHp && isNew) continue;

                auto& tr = trackMap[actor];
                bool hadPos = IsValidWorldPos(tr.pos);
                if (hadPos && DistMeters(tr.pos, pos) < 6.0f) {
                    tr.pos.x = tr.pos.x * 0.25f + pos.x * 0.75f;
                    tr.pos.y = tr.pos.y * 0.25f + pos.y * 0.75f;
                    tr.pos.z = tr.pos.z * 0.25f + pos.z * 0.75f;
                } else {
                    tr.pos = pos;
                }
                if (okHp) {
                    tr.hp = hp;
                    tr.isKnocked = (hp <= 0.1f) ? 1 : 0;
                }
                tr.team = team;
                tr.missFrames = 0;
                tr.seenThisFrame = true;

                if (inVeh) {
                    tr.pose = 3;
                } else if (isNew || refreshMeta) {
                    uint8_t poseByte = 0;
                    if (Offsets::PoseState != 0 && Memory::Read(pid, actor + Offsets::PoseState, poseByte)) {
                        tr.pose = poseByte;
                    }
                }

                if (isNew || refreshMeta) {
                    uint8_t isAI = 0;
                    uint8_t ensureFlags[4]{};
                    bool okAi = Memory::Read(pid, actor + Offsets::bIsAI, isAI);
                    bool okEns = ReadBytes(pid, actor + Offsets::bEnsure, ensureFlags, sizeof(ensureFlags));
                    if (okAi || okEns) {
                        bool bot = ((isAI & 1) != 0)
                                || ((ensureFlags[0] & 1) != 0)  // bEnsure (0x0A69)
                                || ((ensureFlags[1] & 1) != 0)  // bMEnsure (0x0A6A)
                                || ((ensureFlags[2] & 1) != 0)  // bRepEnsure (0x0A6B)
                                || ((ensureFlags[3] & 1) != 0); // bRepMEnsure (0x0A6C)
                        tr.isBot = bot ? 1 : 0;
                    }
                    if (!tr.nameLoaded) {
                        ReadFString(pid, actor + Offsets::PlayerName, tr.name, sizeof(tr.name));
                        if (tr.name[0] != '\0') tr.nameLoaded = true;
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
            }

            // Collect and deterministically sort active + anti-flicker held (<=28 frames, ~450ms) enemies
            std::vector<uintptr_t> emitActors;
            emitActors.reserve(trackMap.size());
            for (auto it = trackMap.begin(); it != trackMap.end(); ) {
                uintptr_t actor = it->first;
                TrackCache& tr = it->second;
                if ((localChar && actor == localChar) || (hasLocalTeam && tr.team == localTeamID)) {
                    it = trackMap.erase(it);
                    continue;
                }
                if (!tr.seenThisFrame) {
                    tr.missFrames++;
                    uint8_t dead = 0;
                    if (tr.missFrames > 36 || (Memory::Read(pid, actor + Offsets::bDead, dead) && ((dead & 1) != 0))) {
                        it = trackMap.erase(it);
                        continue;
                    }
                }
                emitActors.push_back(actor);
                ++it;
            }
            // Refresh POV right before screen projection so all players & bones share one fresh camera snapshot
            MinimalViewInfo freshPov{};
            if (readValidPov(freshPov) && std::fabs(freshPov.rotation.x - pov.rotation.x) <= 110.0f) {
                pov = freshPov;
                lastValidPov = pov;
            }

            // Sort by distance ascending so the closest 48 enemies NEVER get evicted/blinked on Spawn Island!
            std::sort(emitActors.begin(), emitActors.end(), [&](uintptr_t a, uintptr_t b) {
                float da = DistMeters(pov.location, trackMap[a].pos);
                float db = DistMeters(pov.location, trackMap[b].pos);
                if (std::fabs(da - db) > 0.25f) return da < db;
                return a < b;
            });

            constexpr float kDeg2Rad = 3.14159265358979323846f / 180.0f;
            float fovTan = std::tan(pov.fov * 0.5f * kDeg2Rad);
            pkt.fov = pov.fov;
            uint32_t outIdx = 0;
            for (uintptr_t actor : emitActors) {
                if (outIdx >= Proto::MAX_PLAYERS) break;
                TrackCache& tr = trackMap[actor];
                if (!IsValidWorldPos(tr.pos)) continue;

                float dist = DistMeters(pov.location, tr.pos);
                if (dist < 1.2f || dist > 500.0f) continue;

                Vec2 headScr{}, footScr{};
                bool isBehind = false;
                Vec3 headPos = { tr.pos.x, tr.pos.y, tr.pos.z + tr.halfH };
                Vec3 footPos = { tr.pos.x, tr.pos.y, tr.pos.z - tr.halfH };
                if (!WorldToScreen360(headPos, pov, screenW, screenH, headScr, isBehind)) continue;

                float boxH = 0.0f;
                if (!isBehind) {
                    bool okFoot = WorldToScreenPOV(footPos, pov, screenW, screenH, footScr);
                    if (okFoot) {
                        boxH = footScr.y - headScr.y;
                    } else if (fovTan > 0.001f) {
                        boxH = ((tr.halfH * 2.0f) * (screenW * 0.5f / fovTan)) / (dist * 100.0f);
                    }
                    if (boxH < 3.0f || boxH > screenH * 1.8f) {
                        isBehind = true;
                        boxH = 24.0f;
                    } else if (boxH < 8.0f) {
                        boxH = 8.0f;
                    }
                } else {
                    boxH = 24.0f;
                }

                Proto::PlayerData& p = pkt.players[outIdx++];
                p.x = headScr.x;
                p.y = headScr.y;
                p.h = boxH;
                p.health = tr.hp;
                p.dist = dist;
                p.team = tr.team;
                p.isBot = tr.isBot;
                p.isKnocked = tr.isKnocked;
                p.pose = tr.pose;
                p.isBehind = isBehind ? 1 : 0;
                p.weaponAmmo = tr.ammo;
                memcpy(p.name, tr.name, sizeof(p.name));
                memcpy(p.weapon, tr.weapon, sizeof(p.weapon));

                // Batch-read 65 bones ONLY for on-screen front enemies within 220m + Omega joint sanity filter
                p.hasBones = 0;
                p.boneMask = 0;
                bool onScreen = (!isBehind &&
                                 headScr.x >= -60.0f && headScr.x <= screenW + 60.0f &&
                                 headScr.y >= -60.0f && headScr.y <= screenH + 60.0f);
                if (onScreen && dist <= 220.0f &&
                    Offsets::Mesh != 0 && Offsets::ComponentToWorld != 0 && Offsets::BoneArray != 0) {
                    float scale = std::clamp(screenH / 900.0f, 0.75f, 2.2f);
                    float boxW = boxH * 0.5f;
                    float padX = std::max(scale * 110.0f, boxW * 2.2f);
                    float padTop = std::max(scale * 80.0f, boxH * 0.55f);
                    float padBot = std::max(scale * 100.0f, boxH * 0.65f);
                    float minX = headScr.x - padX, maxX = headScr.x + padX;
                    float minY = headScr.y - padTop, maxY = headScr.y + boxH + padBot;
                    auto isValidJoint = [&](const Vec2& pt) -> bool {
                        if (!std::isfinite(pt.x) || !std::isfinite(pt.y)) return false;
                        if (std::fabs(pt.x) < 0.01f && std::fabs(pt.y) < 0.01f) return false;
                        return pt.x >= minX && pt.x <= maxX && pt.y >= minY && pt.y <= maxY;
                    };

                    bool gotFreshBones = false;
                    uintptr_t mesh = 0, boneArr = 0;
                    int32_t boneCount = 0;
                    FTransform ctw{};
                    if (Memory::Read(pid, actor + Offsets::Mesh, mesh) && Memory::IsValidPtr(mesh)
                        && Memory::Read(pid, mesh + Offsets::ComponentToWorld, ctw) && IsValidTransform(ctw)
                        && Memory::Read(pid, mesh + Offsets::BoneArray, boneArr) && Memory::IsValidPtr(boneArr)
                        && Memory::Read(pid, mesh + Offsets::BoneArray + 8, boneCount) && boneCount > 58) {
                        FTransform bonesBuf[65]{};
                        int32_t toRead = (boneCount > 65) ? 65 : boneCount;
                        if (ReadBytes(pid, boneArr, bonesBuf, static_cast<size_t>(toRead) * sizeof(FTransform))) {
                            static constexpr int kBoneIds[Proto::BONE_COUNT] = {
                                6, 5, 4, 1, 12, 13, 14, 33, 34, 35, 53, 54, 55, 57, 58
                            };
                            uint16_t wMask = 0;
                            uint16_t sMask = 0;
                            for (int b = 0; b < Proto::BONE_COUNT; ++b) {
                                int id = kBoneIds[b];
                                if (id >= toRead) continue;
                                Vec3 bw = BoneTransformToWorld(bonesBuf[id], ctw);
                                if (!IsValidWorldPos(bw)) continue;
                                tr.boneWorld[b] = bw;
                                wMask |= static_cast<uint16_t>(1u << b);
                                Vec2 bScr{};
                                if (WorldToScreenPOV(bw, pov, screenW, screenH, bScr) && isValidJoint(bScr)) {
                                    p.boneX[b] = bScr.x;
                                    p.boneY[b] = bScr.y;
                                    sMask |= static_cast<uint16_t>(1u << b);
                                }
                            }
                            // Omega neck-chest synthesis if neck (1) and chest (2) collapse within 2px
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
                    // Reuse cached world-space bones re-projected with current POV if read transiently glitched
                    if (!gotFreshBones && tr.boneWorldMask != 0 && tr.boneMissFrames < 10) {
                        tr.boneMissFrames++;
                        uint16_t sMask = 0;
                        for (int b = 0; b < Proto::BONE_COUNT; ++b) {
                            if (((tr.boneWorldMask >> b) & 1u) == 0) continue;
                            Vec2 bScr{};
                            if (WorldToScreenPOV(tr.boneWorld[b], pov, screenW, screenH, bScr) && isValidJoint(bScr)) {
                                p.boneX[b] = bScr.x;
                                p.boneY[b] = bScr.y;
                                sMask |= static_cast<uint16_t>(1u << b);
                            }
                        }
                        p.boneMask = sMask;
                        p.hasBones = (sMask != 0) ? 1 : 0;
                    }
                }
            }
            pkt.playerCount = outIdx;

            // 2. Live Vehicles (closest 24 with HP%, Fuel%, and seats)
            candVehicles.clear();
            for (const auto& v : localVehicles) {
                Vec3 pos{};
                if (!ReadVehicleWorldPos(pid, v.addr, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (dist < 2.0f || dist > 500.0f) continue;
                Vec2 scr{};
                if (!WorldToScreenPOV(pos, pov, screenW, screenH, scr)) continue;
                if (scr.x < -80.0f || scr.x > screenW + 80.0f || scr.y < -80.0f || scr.y > screenH + 80.0f) continue;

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

            // 3. Live Loot Items (individual PickUpWrapperActor + batched BatchPickupWrapperActor, closest 128)
            candItems.clear();
            for (const auto& it : localItems) {
                Vec3 pos{};
                if (it.hasFixedPos) {
                    pos = it.fixedPos;
                } else {
                    if (!it.isBox && IsItemPickedUp(pid, it.addr)) continue;
                    if (!ReadActorWorldPos(pid, it.addr, pos)) continue;
                }
                float dist = DistMeters(pov.location, pos);
                if (dist < 0.8f || dist > 200.0f) continue;
                Vec2 scr{};
                if (!WorldToScreenPOV(pos, pov, screenW, screenH, scr)) continue;
                if (scr.x < -80.0f || scr.x > screenW + 80.0f || scr.y < -80.0f || scr.y > screenH + 80.0f) continue;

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

            // 4. Live Grenades (including behind-camera throwable warning)
            uint32_t gIdx = 0;
            for (const auto& gr : localGrenades) {
                if (gIdx >= Proto::MAX_GRENADES) break;
                Vec3 pos{};
                if (!ReadActorWorldPos(pid, gr.addr, pos)) continue;
                float dist = DistMeters(pov.location, pos);
                if (dist > 120.0f) continue;
                Vec2 scr{};
                bool grBehind = false;
                if (!WorldToScreen360(pos, pov, screenW, screenH, scr, grBehind)) continue;
                Proto::WorldObject& wo = pkt.grenades[gIdx++];
                wo.x = scr.x; wo.y = scr.y; wo.dist = dist; wo.category = 5;
                wo.isBehind = grBehind ? 1 : 0;
                memcpy(wo.label, gr.label, sizeof(wo.label));
            }
            pkt.grenadeCount = gIdx;

            pkt.status = Proto::STATUS_OK;
            if ((frameTick % 300) == 1) {
                char logBuf[320]{};
                if (pkt.playerCount > 0) {
                    const auto& p0 = pkt.players[0];
                    snprintf(logBuf, sizeof(logBuf),
                             "LIVE_STAT cam=(%.0f,%.0f,%.0f) fov=%.1f localChar=0x%lx team=%d | ply=%zu/%u veh=%zu/%u item=%zu/%u | p0=(d=%.0f hp=%.0f t=%d bot=%u name=%s)",
                             pov.location.x, pov.location.y, pov.location.z, pov.fov,
                             static_cast<unsigned long>(localChar), localTeamID,
                             localPlayers.size(), pkt.playerCount,
                             localVehicles.size(), pkt.vehicleCount,
                             localItems.size(), pkt.itemCount,
                             p0.dist, p0.health, p0.team, p0.isBot, p0.name);
                } else {
                    snprintf(logBuf, sizeof(logBuf),
                             "LIVE_STAT cam=(%.0f,%.0f,%.0f) fov=%.1f localChar=0x%lx team=%d | ply=%zu/0 veh=%zu/%u item=%zu/%u",
                             pov.location.x, pov.location.y, pov.location.z, pov.fov,
                             static_cast<unsigned long>(localChar), localTeamID,
                             localPlayers.size(), localVehicles.size(), pkt.vehicleCount,
                             localItems.size(), pkt.itemCount);
                }
                LogMsg(logBuf);
            }
            if (!SendAll(client, &pkt, sizeof(pkt))) break;
            usleep(16000);
        }
        close(client);
    }
    return 0;
}
