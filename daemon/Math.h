#pragma once
#include <cmath>

struct Vec3 {
    float x, y, z;
};

struct Vec2 {
    float x, y;
};

struct Mat4 {
    float m[4][4];
};

inline bool IsFiniteVec3(const Vec3& v) {
    return std::isfinite(v.x) && std::isfinite(v.y) && std::isfinite(v.z);
}

// UE4 Row-Major ViewProjection Matrix -> Screen Coordinates
inline bool WorldToScreen(const Vec3& world, const Mat4& vm, float screenW, float screenH, Vec2& out) {
    if (!IsFiniteVec3(world)) return false;
    float w = world.x * vm.m[0][3] + world.y * vm.m[1][3] + world.z * vm.m[2][3] + vm.m[3][3];
    if (!std::isfinite(w) || w < 0.01f) return false;

    float x = world.x * vm.m[0][0] + world.y * vm.m[1][0] + world.z * vm.m[2][0] + vm.m[3][0];
    float y = world.x * vm.m[0][1] + world.y * vm.m[1][1] + world.z * vm.m[2][1] + vm.m[3][1];

    float invW = 1.0f / w;
    out.x = (screenW * 0.5f) + (x * invW) * (screenW * 0.5f);
    out.y = (screenH * 0.5f) - (y * invW) * (screenH * 0.5f);
    return std::isfinite(out.x) && std::isfinite(out.y);
}
