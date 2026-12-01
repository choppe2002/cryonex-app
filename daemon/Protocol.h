#pragma once
#include <cstdint>

// Cryonex V1.2 binary frame sent over localhost TCP (127.0.0.1:27015)
namespace Proto {
    inline constexpr uint16_t PORT = 27015;
    inline constexpr uint32_t MAGIC = 0x43583132; // "CX12"
    inline constexpr int MAX_PLAYERS  = 48;
    inline constexpr int MAX_VEHICLES = 24;
    inline constexpr int MAX_ITEMS    = 48;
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
        uint8_t pad[3];
    }; // 192 bytes

    struct WorldObject {
        float x;
        float y;
        float dist;
        uint8_t category; // 0=Weapon, 1=Rare, 2=Med, 3=Armor, 4=Vehicle, 5=Grenade
        char label[19];
    }; // 32 bytes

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
    };
#pragma pack(pop)
}
