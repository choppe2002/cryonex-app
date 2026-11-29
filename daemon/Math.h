#pragma once
#include <cmath>

struct Vec3 {
    float x, y, z;
};

struct Vec2 {
    float x, y;
};

struct MinimalViewInfo {
    Vec3 location;           // 0x00
    Vec3 locationLocalSpace; // 0x0C
    Vec3 rotation;           // 0x18 (Pitch, Yaw, Roll in degrees)
    float fov;               // 0x24
};

inline bool IsFiniteVec3(const Vec3& v) {
    return std::isfinite(v.x) && std::isfinite(v.y) && std::isfinite(v.z);
}

inline float DistMeters(const Vec3& a, const Vec3& b) {
    float dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z;
    return std::sqrt(dx * dx + dy * dy + dz * dz) * 0.01f; // UE4 cm -> meters
}

// UE4 POV (Location, Rotation, FOV) -> Screen Coordinates
inline bool WorldToScreenPOV(const Vec3& world, const MinimalViewInfo& pov, float screenW, float screenH, Vec2& out) {
    if (!IsFiniteVec3(world) || !IsFiniteVec3(pov.location) || !IsFiniteVec3(pov.rotation)) return false;
    if (!std::isfinite(pov.fov) || pov.fov < 10.0f || pov.fov > 160.0f) return false;

    constexpr float DEG2RAD = 3.14159265358979323846f / 180.0f;
    float radPitch = pov.rotation.x * DEG2RAD;
    float radYaw   = pov.rotation.y * DEG2RAD;
    float radRoll  = pov.rotation.z * DEG2RAD;

    float sp = std::sin(radPitch), cp = std::cos(radPitch);
    float sy = std::sin(radYaw),   cy = std::cos(radYaw);
    float sr = std::sin(radRoll),  cr = std::cos(radRoll);

    // UE4 basis axes: X = Forward, Y = Right, Z = Up
    Vec3 axisX = { cp * cy, cp * sy, sp };
    Vec3 axisY = { sr * sp * cy - cr * sy, sr * sp * sy + cr * cy, -sr * cp };
    Vec3 axisZ = { -(cr * sp * cy + sr * sy), cy * sr - cr * sp * sy, cr * cp };

    Vec3 delta = { world.x - pov.location.x, world.y - pov.location.y, world.z - pov.location.z };
    float tx = delta.x * axisY.x + delta.y * axisY.y + delta.z * axisY.z;
    float ty = delta.x * axisZ.x + delta.y * axisZ.y + delta.z * axisZ.z;
    float tz = delta.x * axisX.x + delta.y * axisX.y + delta.z * axisX.z;

    if (tz < 1.0f) return false; // Behind camera

    float halfW = screenW * 0.5f;
    float halfH = screenH * 0.5f;
    float fovTan = std::tan(pov.fov * 0.5f * DEG2RAD);
    if (fovTan <= 0.001f) return false;

    out.x = halfW + (tx * (halfW / fovTan)) / tz;
    out.y = halfH - (ty * (halfW / fovTan)) / tz;
    return std::isfinite(out.x) && std::isfinite(out.y);
}
