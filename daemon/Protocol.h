// AuroraApp/daemon/Protocol.h — Omega Request/Response layout + Aurora V1.6 binary IPC protocol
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
        int32_t aimbotMode;    // +0x00 (0=Head, 1=Chest, 2=Pelvis, 3=Knee)
        int32_t openState;     // +0x04 (0=Active/FOV On, -1=Off)
        int32_t aimingState;   // +0x08 (AimWhen: 0=Always, 1=Fire, 2=ADS, 3=ADS+Fire)
        uint8_t tracingStatus; // +0x0C (bit 0: smoothTracking, bit 1: antiFlickerHold)
        uint8_t pad0[3];
        int32_t priority;      // +0x10 (AimBy: 0=Crosshair, 1=Distance, 2=LowHP)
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
        uint8_t isWeapon; // +0x00
        uint8_t pad[3];
        int32_t id;       // +0x04
        int32_t ammo;     // +0x08
    }; // 0x0C (12 bytes)

    struct PlayerBone {
        uint8_t isBone;
        uint8_t pad[3];
        Vec2f neck, chest, pelvis;
        Vec2f lSh, rSh, lElb, rElb, lWr, rWr;
        Vec2f lTh, rTh, lKn, rKn, lAn, rAn;
    }; // 0x7C (124 bytes)

    struct PlayerData {
        char         headNamePad[100];
        char         playerName[100];
        int32_t      teamID;
        float        health;
        float        distance;
        uint8_t      isBot;
        uint8_t      pad0[3];
        Vec3f        headLocation;
        PlayerWeapon weapon;
        PlayerBone   bone;
    }; // 0x16C (364 bytes)

    struct VehicleData {
        char    vehicleName[50];
        uint8_t pad[2];
        float   distance;
        Vec3f   location;
    }; // 0x44 (68 bytes)

    struct ItemData {
        char    itemName[50];
        uint8_t pad[2];
        float   distance;
        Vec3f   location;
    }; // 0x44 (68 bytes)

    struct GrenadeData {
        int32_t type;
        float   distance;
        Vec3f   location;
    }; // 0x14 (20 bytes)

    struct Response {
        uint8_t     success;
        uint8_t     pad[3];
        int32_t     playerCount;
        int32_t     vehicleCount;
        int32_t     itemsCount;
        int32_t     grenadeCount;
        float       fov;
        PlayerData  players[MAX_PLAYERS];
        VehicleData vehicles[MAX_VEHICLES];
        ItemData    items[MAX_ITEMS];
        GrenadeData grenades[MAX_GRENADES];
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

// Session frame protocol over a per-session randomized abstract Unix Domain Socket.
// The wire tags are opaque build constants shared by the JNI bridge and the daemon.
namespace Proto {
    inline constexpr const char* UNIX_SOCKET_NAME = "3f7c1a9e5b2d48";
    inline constexpr uint16_t PORT = 27015;
    inline constexpr uint32_t MAGIC = 0x7A3D91C5;
    inline constexpr uint32_t AUTH_MAGIC = 0x5E2B84F1;
    inline constexpr int MAX_PLAYERS  = 64;
    inline constexpr int MAX_VEHICLES = 32;
    inline constexpr int MAX_ITEMS    = 160;
    inline constexpr int MAX_GRENADES = 16;
    inline constexpr int BONE_COUNT   = 18;
    inline constexpr uint32_t BONE_MASK_LOCKED = 0x40000000u; // Bit 30: authoritative sticky aim-locked target
    inline constexpr uint32_t BONE_MASK_AIMING_AT_YOU = 0x20000000u; // Bit 29: enemy aim cone toward local player

    enum StatusCode : uint32_t {
        STATUS_OK              = 0,
        STATUS_OFFSETS_UNSET   = 1,
        STATUS_GAME_NOT_FOUND  = 2,
        STATUS_UE4_NOT_FOUND   = 3,
        STATUS_VMATRIX_INVALID = 4,
        STATUS_NO_PERMISSION   = 5,
        STATUS_AUTH_REQUIRED   = 6,
    };

    enum FrameFlagBits : uint32_t {
        FLAG_LOCAL_FIRING = 1u << 0,
        FLAG_LOCAL_ADS    = 1u << 1,
    };

    enum TouchCalibState : uint8_t {
        CALIB_IDLE        = 0,
        CALIB_WAIT_CAM    = 1,
        CALIB_SWIPE_X     = 2,
        CALIB_SWIPE_Y     = 3,
        CALIB_DONE        = 4,
        CALIB_ERR_NO_DEV  = 5,
        CALIB_ERR_NO_CAM  = 6,
        CALIB_ERR_NO_MOVE = 7,
        CALIB_TESTING     = 8,
    };

    enum TouchAxisBits : uint8_t {
        AXIS_SWAP_XY       = 1u << 0,
        AXIS_INVERT_X      = 1u << 1,
        AXIS_INVERT_Y      = 1u << 2,
        AXIS_PREFER_UINPUT = 1u << 3,
    };

    enum AimExtraBits : uint8_t {
        AIM_OPT_SKIP_SMOKE        = 1u << 0,
        AIM_OPT_PER_WEAPON_RECOIL = 1u << 1,
        AIM_OPT_VISIBLE_ONLY      = 1u << 2,
    };

    enum VisStatusBits : uint8_t {
        VIS_BIT_LOS           = 1u << 0,
        VIS_BIT_AIMING_AT_YOU = 1u << 1,
    };

    enum LootExtraBits : uint8_t {
        LOOT_OPT_HIDE_OPENED_CRATES = 1u << 0,
        LOOT_OPT_HIDE_LOW_LEVEL     = 1u << 1,
        LOOT_OPT_WEB_RADAR          = 1u << 2,
    };

#pragma pack(push, 1)
    struct TouchAimConfig {
        uint8_t  enabled;       // 1 = active touch aimbot, 0 = visual overlay only
        uint8_t  useLead;       // 1 = track ballistic lead point when moving
        uint8_t  ignoreBots;    // 1 = skip bot targets
        uint8_t  ignoreKnocked; // 1 = skip knocked targets
        uint8_t  smoothness;    // 1..20 (1 = snappy, 20 = ultra smooth)
        uint8_t  rotationMode;  // 0=AUTO, 1=0deg, 2=90deg, 3=180deg, 4=270deg
        uint8_t  axisFlags;     // TouchAxisBits bitmask
        uint8_t  calibCmd;      // 0=none, 1=auto-calibrate, 2=reset/cancel, 3=test swipe
        uint8_t  displayRot;    // Android Surface.ROTATION_* (0=0, 1=90, 2=180, 3=270, 255=unknown)
        uint8_t  aimFlags;      // AimExtraBits bitmask (smoke skip, per-weapon recoil)
        uint8_t  lootFlags;     // LootExtraBits bitmask (opened crates, low-level loot, web radar)
        uint8_t  pad;
        uint32_t calibSeq;      // Monotonic sequence ID to edge-trigger calibCmd
        int32_t  maxDist;       // Max target lock distance in meters (50..400)
        float    fovRadius;     // FOV lock radius in screen pixels (40..400)
        float    sensScaleX;    // Calibrated touch gain X (0.15..4.00)
        float    sensScaleY;    // Calibrated touch gain Y (0.15..4.00)
        float    anchorXNorm;   // Camera drag anchor X normalized [0.15..0.92]
        float    anchorYNorm;   // Camera drag anchor Y normalized [0.18..0.85]
        float    dragRadiusPx;  // Max drag excursion from anchor before re-anchor [60..280]
        float    recoilComp;    // Downward recoil compensation while firing [0..20]
        float    deadzonePx;    // Crosshair deadzone radius in px [0..15]
    }; // 52 bytes

    struct ClientRequest {
        OmegaProto::Request base;  // 52 bytes
        TouchAimConfig      touch; // 52 bytes
    }; // 104 bytes

    struct TouchTelemetry {
        uint8_t  calibState;        // TouchCalibState
        uint8_t  touchReady;        // 1 = input backend open & ready
        uint8_t  backendType;       // 0=none, 1=uinput virtual touch, 2=evdev direct slot
        uint8_t  detectedAxisFlags; // Calibrated AXIS_SWAP_XY | AXIS_INVERT_X | AXIS_INVERT_Y
        uint32_t calibSeqAck;       // Sequence ID of last finished/failed calibration
        float    calibScaleX;       // Measured optimal sensScaleX
        float    calibScaleY;       // Measured optimal sensScaleY
        float    degPerPxX;         // Measured camera yaw deg per 1 screen-px swipe
        float    degPerPxY;         // Measured camera pitch deg per 1 screen-px swipe
        int32_t  panelMaxX;         // Hardware touch panel ABS_MT_POSITION_X max
        int32_t  panelMaxY;         // Hardware touch panel ABS_MT_POSITION_Y max
    }; // 32 bytes

    struct AuthHandshake {
        uint32_t magic;      // AUTH_MAGIC
        uint16_t tokenLen;
        uint16_t deviceLen;
        char     token[256];
        char     deviceId[96];
    }; // 360 bytes

    struct PlayerData {
        float x;             // Screen top-center X (or 0 / screenW edge when isBehind == 1)
        float y;             // Screen top-center Y (or clamped vertical edge Y when isBehind == 1)
        float h;             // Screen box height
        float health;        // 0..100 (0 + !bDead = Knocked)
        float dist;          // Distance in meters
        int32_t team;
        uint8_t isBot;
        uint8_t isKnocked;
        char name[22];       // Null-terminated sanitized ASCII/UTF-8 player name
        float boneX[BONE_COUNT];
        float boneY[BONE_COUNT];
        uint8_t hasBones;
        char weapon[20];     // Held weapon name (null-terminated)
        uint8_t pose;        // 0=Stand, 1=Crouch, 2=Prone, 3=InVehicle, 4=Walk, 5=Run, 6=Sprint
        uint32_t boneMask;   // bits 0..17 bones; bit 30 locked; bit 29 aiming-at-you
        uint8_t isBehind;    // 1=Behind camera (360 Alert), 0=Front hemisphere
        int16_t weaponAmmo;  // Current bullets in clip (-1 if unknown/melee)
        uint8_t isVisible;   // 1=Rendered on screen this frame (full-body LOS heuristic)
        float leadX;         // Screen-projected ballistic lead X (0 if stationary/N/A)
        float leadY;         // Screen-projected ballistic lead Y (0 if stationary/N/A)
        float radarX;        // Relative right offset in meters for 2D Mini-Radar
        float radarY;        // Relative forward offset in meters for 2D Mini-Radar
    }; // 238 bytes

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
        uint32_t frameFlags; // Bitmask: FLAG_LOCAL_FIRING | FLAG_LOCAL_ADS
        TouchTelemetry touch; // 32 bytes: live touch calibration & backend telemetry
        PlayerData  players[MAX_PLAYERS];
        WorldObject vehicles[MAX_VEHICLES];
        WorldObject items[MAX_ITEMS];
        WorldObject grenades[MAX_GRENADES];
    }; // 32 + 32 + (64*238) + (32*48) + (160*48) + (16*48) = 25,280 bytes
#pragma pack(pop)

    static_assert(sizeof(TouchAimConfig) == 52,    "Proto::TouchAimConfig must be 52 bytes");
    static_assert(sizeof(ClientRequest)  == 104,   "Proto::ClientRequest must be 104 bytes");
    static_assert(sizeof(TouchTelemetry) == 32,    "Proto::TouchTelemetry must be 32 bytes");
    static_assert(sizeof(AuthHandshake)  == 360,   "Proto::AuthHandshake must be 360 bytes");
    static_assert(sizeof(PlayerData)     == 238,   "Proto::PlayerData must be 238 bytes");
    static_assert(sizeof(WorldObject)    == 48,    "Proto::WorldObject must be 48 bytes");
    static_assert(sizeof(FramePacket)    == 25280, "Proto::FramePacket must be 25280 bytes");
}
