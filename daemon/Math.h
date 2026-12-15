// CryonexApp/daemon/Math.h — UE4 3D-to-2D POV projection, 360 off-screen math, 2D radar, and bone transforms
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

struct ViewBasis {
    Vec3 axisX; // Forward
    Vec3 axisY; // Right
    Vec3 axisZ; // Up
    float halfW;
    float halfH;
    float projScale; // halfW / tan(fov/2)
    float yawCos;
    float yawSin;
    bool valid;
};

inline bool IsFiniteVec3(const Vec3& v) {
    return std::isfinite(v.x) && std::isfinite(v.y) && std::isfinite(v.z);
}

// Normalize UE4 FRotator angle (often wrapped 0..360 for downward pitch) into [-180, 180]
inline float NormalizeDeg180(float deg) {
    if (!std::isfinite(deg)) return 0.0f;
    deg = std::fmod(deg, 360.0f);
    if (deg > 180.0f) deg -= 360.0f;
    if (deg < -180.0f) deg += 360.0f;
    return deg;
}

inline float AngleDeltaDeg(float a, float b) {
    return std::fabs(NormalizeDeg180(a - b));
}

inline float DistMeters(const Vec3& a, const Vec3& b) {
    float dx = a.x - b.x, dy = a.y - b.y, dz = a.z - b.z;
    return std::sqrt(dx * dx + dy * dy + dz * dz) * 0.01f; // UE4 cm -> meters
}

inline Vec3 ClampVec3Length(const Vec3& v, float maxLen) {
    if (!IsFiniteVec3(v) || maxLen <= 0.0f) return { 0.0f, 0.0f, 0.0f };
    float sq = v.x * v.x + v.y * v.y + v.z * v.z;
    float maxSq = maxLen * maxLen;
    if (sq <= maxSq) return v;
    float scale = maxLen / std::sqrt(sq);
    return { v.x * scale, v.y * scale, v.z * scale };
}

// Precompute camera basis once per frame (avoids hundreds of redundant sin/cos/tan calls per frame!)
inline ViewBasis BuildViewBasis(const MinimalViewInfo& pov, float screenW, float screenH) {
    ViewBasis b{};
    if (!IsFiniteVec3(pov.location) || !IsFiniteVec3(pov.rotation)) return b;
    if (!std::isfinite(pov.fov) || pov.fov < 3.0f || pov.fov > 165.0f) return b;
    if (screenW < 64.0f || screenH < 64.0f) return b;

    constexpr float DEG2RAD = 3.14159265358979323846f / 180.0f;
    float radPitch = pov.rotation.x * DEG2RAD;
    float radYaw   = pov.rotation.y * DEG2RAD;
    float radRoll  = pov.rotation.z * DEG2RAD;

    float sp = std::sin(radPitch), cp = std::cos(radPitch);
    float sy = std::sin(radYaw),   cy = std::cos(radYaw);
    float sr = std::sin(radRoll),  cr = std::cos(radRoll);

    b.axisX = { cp * cy, cp * sy, sp };
    b.axisY = { sr * sp * cy - cr * sy, sr * sp * sy + cr * cy, -sr * cp };
    b.axisZ = { -(cr * sp * cy + sr * sy), cy * sr - cr * sp * sy, cr * cp };
    b.halfW = screenW * 0.5f;
    b.halfH = screenH * 0.5f;
    float fovTan = std::tan(pov.fov * 0.5f * DEG2RAD);
    if (fovTan <= 0.001f) return b;
    b.projScale = b.halfW / fovTan;
    b.yawCos = cy;
    b.yawSin = sy;
    b.valid = true;
    return b;
}

inline bool ProjectWithBasis(const Vec3& world, const MinimalViewInfo& pov, const ViewBasis& b,
                             Vec2& out, float& outDepth) {
    if (!b.valid || !IsFiniteVec3(world)) return false;
    Vec3 delta = { world.x - pov.location.x, world.y - pov.location.y, world.z - pov.location.z };
    float tx = delta.x * b.axisY.x + delta.y * b.axisY.y + delta.z * b.axisY.z;
    float ty = delta.x * b.axisZ.x + delta.y * b.axisZ.y + delta.z * b.axisZ.z;
    float tz = delta.x * b.axisX.x + delta.y * b.axisX.y + delta.z * b.axisX.z;
    outDepth = tz;
    if (tz < 15.0f) return false;
    out.x = b.halfW + (tx * b.projScale) / tz;
    out.y = b.halfH - (ty * b.projScale) / tz;
    return std::isfinite(out.x) && std::isfinite(out.y);
}

inline bool Project360WithBasis(const Vec3& world, const MinimalViewInfo& pov, const ViewBasis& b,
                                float screenW, float screenH, Vec2& out, bool& outBehind, float& outDepth) {
    outBehind = false;
    if (!b.valid || !IsFiniteVec3(world)) return false;
    Vec3 delta = { world.x - pov.location.x, world.y - pov.location.y, world.z - pov.location.z };
    float tx = delta.x * b.axisY.x + delta.y * b.axisY.y + delta.z * b.axisY.z;
    float ty = delta.x * b.axisZ.x + delta.y * b.axisZ.y + delta.z * b.axisZ.z;
    float tz = delta.x * b.axisX.x + delta.y * b.axisX.y + delta.z * b.axisX.z;
    outDepth = tz;
    if (tz < 15.0f) {
        outBehind = true;
        float horizDist = std::sqrt(tx * tx + tz * tz);
        if (horizDist < 15.0f) horizDist = 15.0f;
        out.x = (tx < 0.0f) ? 0.0f : screenW;
        out.y = std::clamp(b.halfH - (ty / horizDist) * b.halfH, 48.0f, screenH - 48.0f);
        return std::isfinite(out.x) && std::isfinite(out.y);
    }
    out.x = b.halfW + (tx * b.projScale) / tz;
    out.y = b.halfH - (ty * b.projScale) / tz;
    return std::isfinite(out.x) && std::isfinite(out.y);
}

// Compute camera-heading-aligned horizontal offsets in meters for 2D Tactical Mini-Radar
// (+outRightM = right of player, +outForwardM = in front of player)
inline void WorldToRadarLocal(const Vec3& world, const MinimalViewInfo& pov, const ViewBasis& b,
                              float& outRightM, float& outForwardM) {
    if (!b.valid || !IsFiniteVec3(world)) {
        outRightM = 0.0f;
        outForwardM = 0.0f;
        return;
    }
    float dx = (world.x - pov.location.x) * 0.01f;
    float dy = (world.y - pov.location.y) * 0.01f;
    // UE4 horizontal forward = (cos(yaw), sin(yaw)), horizontal right = (-sin(yaw), cos(yaw))
    outForwardM = dx * b.yawCos + dy * b.yawSin;
    outRightM   = -dx * b.yawSin + dy * b.yawCos;
}

inline bool WorldToScreenPOV(const Vec3& world, const MinimalViewInfo& pov, float screenW, float screenH, Vec2& out) {
    ViewBasis b = BuildViewBasis(pov, screenW, screenH);
    float d = 0.0f;
    return ProjectWithBasis(world, pov, b, out, d);
}

inline bool WorldToScreen360(const Vec3& world, const MinimalViewInfo& pov, float screenW, float screenH,
                             Vec2& out, bool& outBehind) {
    ViewBasis b = BuildViewBasis(pov, screenW, screenH);
    float d = 0.0f;
    return Project360WithBasis(world, pov, b, screenW, screenH, out, outBehind, d);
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
