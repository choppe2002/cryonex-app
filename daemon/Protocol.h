#pragma once
#include <cstdint>

// Simple fixed-size binary frame sent over localhost TCP (127.0.0.1:27015)
namespace Proto {
    inline constexpr uint16_t PORT = 27015;
    inline constexpr uint32_t MAGIC = 0x43584553; // "CXES"
    inline constexpr int MAX_PLAYERS = 64;

    enum StatusCode : uint32_t {
        STATUS_OK              = 0,
        STATUS_OFFSETS_UNSET   = 1,
        STATUS_GAME_NOT_FOUND  = 2,
        STATUS_UE4_NOT_FOUND   = 3,
        STATUS_VMATRIX_INVALID = 4,
    };

#pragma pack(push, 1)
    struct PlayerData {
        float x;       // Screen top-center X
        float y;       // Screen top-center Y
        float h;       // Screen box height
        float health;  // 0..100
        float dist;    // Distance in meters
        int32_t team;
        uint8_t isBot;
        uint8_t pad[3];
    };

    struct FramePacket {
        uint32_t magic;
        uint32_t status;
        uint32_t playerCount;
        PlayerData players[MAX_PLAYERS];
    };
#pragma pack(pop)
}
