#pragma once
#include <cstdint>

// Cryonex V1.4 binary frame sent over abstract Unix Domain Socket (@cryonex_sock)
namespace Proto {
    inline constexpr const char* UNIX_SOCKET_NAME = "cryonex_sock";
    inline constexpr uint16_t PORT = 27015;
    inline constexpr uint32_t MAGIC = 0x43583132; // "CX12"
    inline constexpr int MAX_PLAYERS  = 48;
    inline constexpr int MAX_VEHICLES = 24;
    inline constexpr int MAX_ITEMS    = 128;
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
    struct PlayerData {
        float x;        // Screen top-center X
        float y;        // Screen top-center Y
        float h;        // Screen box height
        float health;   // 0..100 (0 + !bDead = Knocked)
        float dist;     // Distance in meters
        int32_t team;
        uint8_t isBot;
        uint8_t isKnocked;
        char name[22];  // UTF-8 player name (null-terminated)
        float boneX[BONE_COUNT];
        float boneY[BONE_COUNT];
        uint8_t hasBones;
        char weapon[20]; // Held weapon name (null-terminated)
        uint8_t pose;    // 0=Stand, 1=Crouch, 2=Prone
        uint16_t boneMask;
    }; // 192 bytes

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
        uint8_t pad[2];
    }; // 48 bytes

    struct FramePacket {
        uint32_t magic;
        uint32_t status;
        uint32_t playerCount;
        uint32_t vehicleCount;
        uint32_t itemCount;
        uint32_t grenadeCount;
        PlayerData  players[MAX_PLAYERS];
        WorldObject vehicles[MAX_VEHICLES];
        WorldObject items[MAX_ITEMS];
        WorldObject grenades[MAX_GRENADES];
    }; // 17304 bytes
#pragma pack(pop)
}
