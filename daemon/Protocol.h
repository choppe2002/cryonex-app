// CryonexApp/daemon/Protocol.h — Omega exact Request/Response layout + Cryonex V1.5 binary IPC protocol
#pragma once
#include <cstddef>
#include <cstdint>

/**
 * Exact binary IPC structs recovered from Omega Birthday Edition (libomega.so, arm64-v8a):
 *  - Request  = 0x34 (52 bytes)
 *  - Response = 0x10698 (67,224 bytes)
 */
namespace OmegaProto {
    inline constexpr int MAX_PLAYERS  = 100;
    inline constexpr int MAX_VEHICLES = 50;
    inline constexpr int MAX_ITEMS    = 400;
    inline constexpr int MAX_GRENADES = 10;

#pragma pack(push, 1)
    struct Vec2f {
        float x;
        float y;
    };

    struct Vec3f {
        float x;
        float y;
        float z; // z == 1.0f indicates behind-camera enemy for 360 Alert
    };

    struct Options {
        int32_t aimbotMode;    // +0x00 (0=Head, 1=Chest, 2=Pelvis/Knee)
        int32_t openState;     // +0x04 (0=Active/FOV On, -1=Off)
        int32_t aimingState;   // +0x08 (AimWhen)
        uint8_t tracingStatus; // +0x0C
        uint8_t pad0[3];
        int32_t priority;      // +0x10 (AimBy)
        uint8_t ignoreKnocked; // +0x14
        uint8_t pad1[3];
        int32_t aimingRange;   // +0x18 (FOV radius in px)
    }; // 0x1C (28 bytes)

    struct Memory {
        uint8_t lessRecoil;        // +0x00 (code 2)
        uint8_t zeroRecoil;        // +0x01 (code 3)
        uint8_t instantHit;        // +0x02 (code 5)
        uint8_t fastShootInterval; // +0x03 (code 6)
        uint8_t hitX;              // +0x04 (code 7)
        uint8_t smallCrosshair;    // +0x05 (code 8)
        uint8_t fastSwitchWeapon;  // +0x06 (code 9)
        uint8_t noShake;           // +0x07 (code 4)
        uint8_t wideView;          // +0x08 (code 10)
        uint8_t aimbot;            // +0x09 (code 1)
    }; // 0x0A (10 bytes)

    struct Request {
        int32_t mode;        // +0x00 (= 1)
        Options options;     // +0x04..+0x1F (28 bytes)
        Memory  memory;      // +0x20..+0x29 (10 bytes)
        uint8_t pad[2];      // +0x2A..+0x2B
        int32_t screenWidth; // +0x2C
        int32_t screenHeight;// +0x30
    }; // 0x34 (52 bytes)

    struct PlayerWeapon {
        uint8_t isWeapon; // +0x00 (resp + 0xFC)
        uint8_t pad[3];
        int32_t id;       // +0x04 (resp + 0x100)
        int32_t ammo;     // +0x08 (resp + 0x104)
    }; // 0x0C (12 bytes)

    struct PlayerBone {
        uint8_t isBone;   // +0x00 (resp + 0x108)
        uint8_t pad[3];
        Vec2f neck;       // +0x04 (resp + 0x10C)
        Vec2f chest;      // +0x0C (resp + 0x114)
        Vec2f pelvis;     // +0x14 (resp + 0x11C)
        Vec2f lSh;        // +0x1C (resp + 0x124)
        Vec2f rSh;        // +0x24 (resp + 0x12C)
        Vec2f lElb;       // +0x2C (resp + 0x134)
        Vec2f rElb;       // +0x34 (resp + 0x13C)
        Vec2f lWr;        // +0x3C (resp + 0x144)
        Vec2f rWr;        // +0x44 (resp + 0x14C)
        Vec2f lTh;        // +0x4C (resp + 0x154)
        Vec2f rTh;        // +0x54 (resp + 0x15C)
        Vec2f lKn;        // +0x5C (resp + 0x164)
        Vec2f rKn;        // +0x64 (resp + 0x16C)
        Vec2f lAn;        // +0x6C (resp + 0x174)
        Vec2f rAn;        // +0x74 (resp + 0x17C)
    }; // 0x7C (124 bytes)

    struct PlayerData {
        char         headNamePad[100]; // +0x00..+0x63
        char         playerName[100];  // +0x64..+0xC7 (resp + 0x7C..0xDF)
        int32_t      teamID;           // +0xC8 (resp + 0xE0)
        float        health;           // +0xCC (resp + 0xE4)
        float        distance;         // +0xD0 (resp + 0xE8)
        uint8_t      isBot;            // +0xD4 (resp + 0xEC)
        uint8_t      pad0[3];
        Vec3f        headLocation;     // +0xD8 (resp + 0xF0..0xFB)
        PlayerWeapon weapon;           // +0xE4 (resp + 0xFC..0x107)
        PlayerBone   bone;             // +0xF0 (resp + 0x108..0x183)
    }; // 0x16C (364 bytes)

    struct VehicleData {
        char  vehicleName[50]; // +0x00..+0x31
        uint8_t pad[2];        // +0x32..+0x33
        float distance;        // +0x34
        Vec3f location;        // +0x38..+0x43 (z == 1.0f -> behind camera)
    }; // 0x44 (68 bytes)

    struct ItemData {
        char  itemName[50];    // +0x00..+0x31
        uint8_t pad[2];        // +0x32..+0x33
        float distance;        // +0x34
        Vec3f location;        // +0x38..+0x43 (z == 1.0f -> behind camera)
    }; // 0x44 (68 bytes)

    struct GrenadeData {
        int32_t type;          // +0x00
        float   distance;      // +0x04
        Vec3f   location;      // +0x08..+0x13 (z == 1.0f -> offscreen warning)
    }; // 0x14 (20 bytes)

    struct Response {
        uint8_t     success;               // +0x00
        uint8_t     pad[3];                // +0x01..+0x03
        int32_t     playerCount;           // +0x04
        int32_t     vehicleCount;          // +0x08
        int32_t     itemsCount;            // +0x0C
        int32_t     grenadeCount;          // +0x10
        float       fov;                   // +0x14
        PlayerData  players[MAX_PLAYERS];  // +0x18     (36,400 bytes)
        VehicleData vehicles[MAX_VEHICLES];// +0x8E48   ( 3,400 bytes)
        ItemData    items[MAX_ITEMS];      // +0x9B90   (27,200 bytes)
        GrenadeData grenades[MAX_GRENADES];// +0x105D0  (   200 bytes)
    }; // 0x10698 (67,224 bytes)
#pragma pack(pop)

    static_assert(sizeof(Options)     == 0x1C,    "OmegaProto::Options must be 28 bytes");
    static_assert(sizeof(Memory)      == 0x0A,    "OmegaProto::Memory must be 10 bytes");
    static_assert(sizeof(Request)     == 0x34,    "OmegaProto::Request must be 52 bytes");
    static_assert(sizeof(PlayerData)  == 0x16C,   "OmegaProto::PlayerData must be 364 bytes");
    static_assert(sizeof(VehicleData) == 0x44,    "OmegaProto::VehicleData must be 68 bytes");
    static_assert(sizeof(ItemData)    == 0x44,    "OmegaProto::ItemData must be 68 bytes");
    static_assert(sizeof(GrenadeData) == 0x14,    "OmegaProto::GrenadeData must be 20 bytes");
    static_assert(sizeof(Response)    == 0x10698, "OmegaProto::Response must be 67,224 bytes");
}

// Cryonex V1.5 active frame protocol over randomized abstract Unix Domain Socket
namespace Proto {
    // Neutral fallback abstract socket name (overridden at runtime with per-session random token)
    inline constexpr const char* UNIX_SOCKET_NAME = "a9c4e71b3d08f2";
    inline constexpr uint16_t PORT = 27015;
    inline constexpr uint32_t MAGIC = 0x43583135; // "CX15"
    inline constexpr int MAX_PLAYERS  = 64;
    inline constexpr int MAX_VEHICLES = 32;
    inline constexpr int MAX_ITEMS    = 160;
    inline constexpr int MAX_GRENADES = 16;
    inline constexpr int BONE_COUNT   = 15;

    enum StatusCode : uint32_t {
        STATUS_OK              = 0,
        STATUS_OFFSETS_UNSET   = 1,
        STATUS_GAME_NOT_FOUND  = 2,
        STATUS_UE4_NOT_FOUND   = 3,
        STATUS_VMATRIX_INVALID = 4,
    };

#pragma pack(push, 1)
    // Client -> Daemon control packet (exact 52-byte OmegaProto::Request layout)
    using ClientRequest = OmegaProto::Request;

    struct PlayerData {
        float x;             // Screen top-center X (or 0 / screenW edge when isBehind == 1)
        float y;             // Screen top-center Y (or clamped vertical edge Y when isBehind == 1)
        float h;             // Screen box height
        float health;        // 0..100 (0 + !bDead = Knocked)
        float dist;          // Distance in meters
        int32_t team;
        uint8_t isBot;
        uint8_t isKnocked;
        char name[22];       // UTF-8 player name (null-terminated)
        float boneX[BONE_COUNT];
        float boneY[BONE_COUNT];
        uint8_t hasBones;
        char weapon[20];     // Held weapon name (null-terminated)
        uint8_t pose;        // 0=Stand, 1=Crouch, 2=Prone, 3=InVehicle
        uint16_t boneMask;
        uint8_t isBehind;    // 1=Behind camera (360 Alert), 0=Front hemisphere
        int16_t weaponAmmo;  // Current bullets in clip (-1 if unknown/melee)
        uint8_t pad0;
    }; // 196 bytes

    struct WorldObject {
        float x;
        float y;
        float dist;
        uint8_t category; // 0=Weapon/Ammo, 1=Rare, 2=Med, 3=Armor/Attach, 4=Vehicle, 5=Grenade
        char label[19];
        int32_t itemId;   // PUBG item entityId for icon lookup
        float hp;         // Vehicle HP% (0..100)
        float fuel;       // Vehicle Fuel% (0..100)
        uint8_t passengers;
        uint8_t maxSeats;
        uint8_t isBehind; // 1=Off-screen/behind-camera grenade warning
        uint8_t pad;
    }; // 48 bytes

    struct FramePacket {
        uint32_t magic;
        uint32_t status;
        uint32_t playerCount;
        uint32_t vehicleCount;
        uint32_t itemCount;
        uint32_t grenadeCount;
        float    fov;
        PlayerData  players[MAX_PLAYERS];
        WorldObject vehicles[MAX_VEHICLES];
        WorldObject items[MAX_ITEMS];
        WorldObject grenades[MAX_GRENADES];
    }; // 28 + (64*196) + (32*48) + (160*48) + (16*48) = 22,556 bytes
#pragma pack(pop)

    static_assert(sizeof(PlayerData)  == 196,   "Proto::PlayerData must be 196 bytes");
    static_assert(sizeof(WorldObject) == 48,    "Proto::WorldObject must be 48 bytes");
    static_assert(sizeof(FramePacket) == 22556, "Proto::FramePacket must be 22556 bytes");
}
