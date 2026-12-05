// CryonexApp/daemon/Math.h — UE4 3D-to-2D POV projection, 360 off-screen math, and bone transforms
#pragma once
#include <algorithm>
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

// UE4 POV (Location, Rotation, FOV) -> Screen Coordinates (front hemisphere only)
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

// Omega-style 360-degree projection: projects front-hemisphere enemies normally and maps behind-camera
// enemies (tz < 1.0f -> outBehind = true) onto left/right screen edge coordinates for 360 Alert & HUD counts.
inline bool WorldToScreen360(const Vec3& world, const MinimalViewInfo& pov, float screenW, float screenH,
                             Vec2& out, bool& outBehind) {
    outBehind = false;
    if (!IsFiniteVec3(world) || !IsFiniteVec3(pov.location) || !IsFiniteVec3(pov.rotation)) return false;
    if (!std::isfinite(pov.fov) || pov.fov < 10.0f || pov.fov > 160.0f) return false;

    constexpr float DEG2RAD = 3.14159265358979323846f / 180.0f;
    float radPitch = pov.rotation.x * DEG2RAD;
    float radYaw   = pov.rotation.y * DEG2RAD;
    float radRoll  = pov.rotation.z * DEG2RAD;

    float sp = std::sin(radPitch), cp = std::cos(radPitch);
    float sy = std::sin(radYaw),   cy = std::cos(radYaw);
    float sr = std::sin(radRoll),  cr = std::cos(radRoll);

    Vec3 axisX = { cp * cy, cp * sy, sp };
    Vec3 axisY = { sr * sp * cy - cr * sy, sr * sp * sy + cr * cy, -sr * cp };
    Vec3 axisZ = { -(cr * sp * cy + sr * sy), cy * sr - cr * sp * sy, cr * cp };

    Vec3 delta = { world.x - pov.location.x, world.y - pov.location.y, world.z - pov.location.z };
    float tx = delta.x * axisY.x + delta.y * axisY.y + delta.z * axisY.z;
    float ty = delta.x * axisZ.x + delta.y * axisZ.y + delta.z * axisZ.z;
    float tz = delta.x * axisX.x + delta.y * axisX.y + delta.z * axisX.z;

    float halfW = screenW * 0.5f;
    float halfH = screenH * 0.5f;
    float fovTan = std::tan(pov.fov * 0.5f * DEG2RAD);
    if (fovTan <= 0.001f) return false;

    if (tz < 1.0f) {
        outBehind = true;
        float horizDist = std::sqrt(tx * tx + tz * tz);
        if (horizDist < 1.0f) horizDist = 1.0f;
        out.x = (tx < 0.0f) ? 0.0f : screenW;
        out.y = std::clamp(halfH - (ty / horizDist) * halfH, 48.0f, screenH - 48.0f);
        return std::isfinite(out.x) && std::isfinite(out.y);
    }

    out.x = halfW + (tx * (halfW / fovTan)) / tz;
    out.y = halfH - (ty * (halfW / fovTan)) / tz;
    return std::isfinite(out.x) && std::isfinite(out.y);
}

struct FQuat {
    float x, y, z, w;
};

struct FTransform {
    FQuat rotation;
    Vec3 translation;
    float pad0;
    Vec3 scale3d;
    float pad1;
};

struct FMatrix {
    float m[4][4];
};

inline FMatrix TransformToMatrix(const FTransform& t) {
    FMatrix m{};
    m.m[3][0] = t.translation.x;
    m.m[3][1] = t.translation.y;
    m.m[3][2] = t.translation.z;
    m.m[3][3] = 1.0f;

    float x2 = t.rotation.x + t.rotation.x;
    float y2 = t.rotation.y + t.rotation.y;
    float z2 = t.rotation.z + t.rotation.z;

    float xx2 = t.rotation.x * x2;
    float yy2 = t.rotation.y * y2;
    float zz2 = t.rotation.z * z2;
    m.m[0][0] = (1.0f - (yy2 + zz2)) * t.scale3d.x;
    m.m[1][1] = (1.0f - (xx2 + zz2)) * t.scale3d.y;
    m.m[2][2] = (1.0f - (xx2 + yy2)) * t.scale3d.z;

    float yz2 = t.rotation.y * z2;
    float wx2 = t.rotation.w * x2;
    m.m[2][1] = (yz2 - wx2) * t.scale3d.z;
    m.m[1][2] = (yz2 + wx2) * t.scale3d.y;

    float xy2 = t.rotation.x * y2;
    float wz2 = t.rotation.w * z2;
    m.m[1][0] = (xy2 - wz2) * t.scale3d.y;
    m.m[0][1] = (xy2 + wz2) * t.scale3d.x;

    float xz2 = t.rotation.x * z2;
    float wy2 = t.rotation.w * y2;
    m.m[2][0] = (xz2 + wy2) * t.scale3d.z;
    m.m[0][2] = (xz2 - wy2) * t.scale3d.x;
    return m;
}

inline FMatrix MatrixMultiply(const FMatrix& a, const FMatrix& b) {
    FMatrix out{};
    for (int r = 0; r < 4; ++r) {
        for (int c = 0; c < 4; ++c) {
            out.m[r][c] = a.m[r][0] * b.m[0][c] + a.m[r][1] * b.m[1][c]
                        + a.m[r][2] * b.m[2][c] + a.m[r][3] * b.m[3][c];
        }
    }
    return out;
}

inline Vec3 BoneTransformToWorld(const FTransform& bone, const FTransform& compToWorld) {
    FMatrix m = MatrixMultiply(TransformToMatrix(bone), TransformToMatrix(compToWorld));
    return { m.m[3][0], m.m[3][1], m.m[3][2] };
}
