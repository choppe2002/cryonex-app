// CryonexApp/jni/auth_config.h — Obfuscated Auth Server URL, Version-Locked Release Tag & 256-bit HMAC Secret
// Update AUTH_URL via CryonexAdmin/set_server_url.py when deploying to your cloud HTTPS server.
#pragma once
#include <cstddef>
#include <cstdint>
#include <string>

namespace AuthConfig {

inline constexpr const char* RELEASE_TAG = "v1.6";
inline constexpr uint8_t KEY_MASK = 0x5Au;

// 32-byte HMAC-SHA256 shared secret (XOR-masked with KEY_MASK so plain strings cannot extract it)
inline constexpr uint8_t MASKED_SECRET[32] = {
    0xF5, 0x11, 0x08, 0xD0, 0x3F, 0x66, 0x53, 0x65,
    0x3A, 0x5E, 0x36, 0x44, 0x0E, 0xBD, 0xC4, 0xAF,
    0x88, 0x13, 0x66, 0xF9, 0xAE, 0x85, 0x28, 0x22,
    0xF3, 0xC6, 0x38, 0x0B, 0x31, 0x48, 0xB9, 0x7C
};

// Default Auth API Base URL (update with CryonexAdmin/set_server_url.py for cloud HTTPS deployment)
// BEGIN_AUTH_URL
inline constexpr uint8_t URL_MASK = 0x3Cu;
inline constexpr uint8_t MASKED_AUTH_URL[] = {
    0x54, 0x48, 0x48, 0x4C, 0x4F, 0x06, 0x13, 0x13, 0x5F, 0x4E, 0x45, 0x53, 0x52, 0x59,
    0x44, 0x11, 0x5D, 0x49, 0x48, 0x54, 0x12, 0x5B, 0x53, 0x12, 0x5D, 0x50, 0x48, 0x5D,
    0x4E, 0x59, 0x12, 0x5B, 0x50, 0x53, 0x5E, 0x5D, 0x50
}; // https://cryonex-auth.go.altare.global
// END_AUTH_URL

inline void UnmaskSecret(uint8_t outKey[32]) {
    for (size_t i = 0; i < 32; ++i) {
        outKey[i] = static_cast<uint8_t>(MASKED_SECRET[i] ^ KEY_MASK);
    }
}

inline std::string GetAuthBaseUrl() {
    std::string s;
    s.reserve(sizeof(MASKED_AUTH_URL));
    for (uint8_t b : MASKED_AUTH_URL) {
        s.push_back(static_cast<char>(b ^ URL_MASK));
    }
    return s;
}

inline std::string GetVersionedDaemonBaseUrl() {
    return std::string("https://github.com/choppe2002/cryonex-app/releases/download/")
         + RELEASE_TAG + "/";
}

} // namespace AuthConfig
