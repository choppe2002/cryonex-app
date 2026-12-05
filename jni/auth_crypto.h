// CryonexApp/jni/auth_crypto.h — Self-contained C++20 SHA-256 + HMAC-SHA256 + Monotonic Session Verifier
#pragma once
#include "auth_config.h"

#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <string>
#include <time.h>

namespace AuthCrypto {

inline int64_t MonotonicNowSec() {
    struct timespec ts{};
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec);
}

struct Sha256 {
    uint32_t state[8];
    uint64_t bitLen;
    uint8_t data[64];
    size_t dataLen;

    static inline uint32_t RotR(uint32_t x, uint32_t n) { return (x >> n) | (x << (32 - n)); }

    void Init() {
        dataLen = 0;
        bitLen = 0;
        state[0] = 0x6a09e667u; state[1] = 0xbb67ae85u; state[2] = 0x3c6ef372u; state[3] = 0xa54ff53au;
        state[4] = 0x510e527fu; state[5] = 0x9b05688cu; state[6] = 0x1f83d9abu; state[7] = 0x5be0cd19u;
    }

    void Transform() {
        static constexpr uint32_t k[64] = {
            0x428a2f98u,0x71374491u,0xb5c0fbcfu,0xe9b5dba5u,0x3956c25bu,0x59f111f1u,0x923f82a4u,0xab1c5ed5u,
            0xd807aa98u,0x12835b01u,0x243185beu,0x550c7dc3u,0x72be5d74u,0x80deb1feu,0x9bdc06a7u,0xc19bf174u,
            0xe49b69c1u,0xefbe4786u,0x0fc19dc6u,0x240ca1ccu,0x2de92c6fu,0x4a7484aau,0x5cb0a9dcu,0x76f988dau,
            0x983e5152u,0xa831c66du,0xb00327c8u,0xbf597fc7u,0xc6e00bf3u,0xd5a79147u,0x06ca6351u,0x14292967u,
            0x27b70a85u,0x2e1b2138u,0x4d2c6dfcu,0x53380d13u,0x650a7354u,0x766a0abbu,0x81c2c92eu,0x92722c85u,
            0xa2bfe8a1u,0xa81a664bu,0xc24b8b70u,0xc76c51a3u,0xd192e819u,0xd6990624u,0xf40e3585u,0x106aa070u,
            0x19a4c116u,0x1e376c08u,0x2748774cu,0x34b0bcb5u,0x391c0cb3u,0x4ed8aa4au,0x5b9cca4fu,0x682e6ff3u,
            0x748f82eeu,0x78a5636fu,0x84c87814u,0x8cc70208u,0x90befffau,0xa4506cebu,0xbef9a3f7u,0xc67178f2u
        };
        uint32_t m[64];
        for (int i = 0; i < 16; ++i) {
            m[i] = (static_cast<uint32_t>(data[i * 4]) << 24)
                 | (static_cast<uint32_t>(data[i * 4 + 1]) << 16)
                 | (static_cast<uint32_t>(data[i * 4 + 2]) << 8)
                 | (static_cast<uint32_t>(data[i * 4 + 3]));
        }
        for (int i = 16; i < 64; ++i) {
            uint32_t s0 = RotR(m[i - 15], 7) ^ RotR(m[i - 15], 18) ^ (m[i - 15] >> 3);
            uint32_t s1 = RotR(m[i - 2], 17) ^ RotR(m[i - 2], 19) ^ (m[i - 2] >> 10);
            m[i] = m[i - 16] + s0 + m[i - 7] + s1;
        }
        uint32_t a = state[0], b = state[1], c = state[2], d = state[3];
        uint32_t e = state[4], f = state[5], g = state[6], h = state[7];
        for (int i = 0; i < 64; ++i) {
            uint32_t S1 = RotR(e, 6) ^ RotR(e, 11) ^ RotR(e, 25);
            uint32_t ch = (e & f) ^ ((~e) & g);
            uint32_t t1 = h + S1 + ch + k[i] + m[i];
            uint32_t S0 = RotR(a, 2) ^ RotR(a, 13) ^ RotR(a, 22);
            uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
            uint32_t t2 = S0 + maj;
            h = g; g = f; f = e; e = d + t1;
            d = c; c = b; b = a; a = t1 + t2;
        }
        state[0] += a; state[1] += b; state[2] += c; state[3] += d;
        state[4] += e; state[5] += f; state[6] += g; state[7] += h;
    }

    void Update(const uint8_t* bytes, size_t len) {
        for (size_t i = 0; i < len; ++i) {
            data[dataLen++] = bytes[i];
            if (dataLen == 64) {
                Transform();
                bitLen += 512;
                dataLen = 0;
            }
        }
    }

    void Final(uint8_t out[32]) {
        uint64_t totalBits = bitLen + static_cast<uint64_t>(dataLen) * 8ULL;
        data[dataLen++] = 0x80u;
        if (dataLen > 56) {
            while (dataLen < 64) data[dataLen++] = 0;
            Transform();
            dataLen = 0;
        }
        while (dataLen < 56) data[dataLen++] = 0;
        for (int i = 7; i >= 0; --i) {
            data[dataLen++] = static_cast<uint8_t>((totalBits >> (i * 8)) & 0xFFu);
        }
        Transform();
        for (int i = 0; i < 8; ++i) {
            out[i * 4 + 0] = static_cast<uint8_t>((state[i] >> 24) & 0xFFu);
            out[i * 4 + 1] = static_cast<uint8_t>((state[i] >> 16) & 0xFFu);
            out[i * 4 + 2] = static_cast<uint8_t>((state[i] >> 8) & 0xFFu);
            out[i * 4 + 3] = static_cast<uint8_t>(state[i] & 0xFFu);
        }
    }
};

inline void HmacSha256(const uint8_t* key, size_t keyLen, const uint8_t* msg, size_t msgLen, uint8_t outMac[32]) {
    uint8_t kPad[64]{};
    if (keyLen > 64) {
        Sha256 hk;
        hk.Init();
        hk.Update(key, keyLen);
        hk.Final(kPad);
    } else {
        memcpy(kPad, key, keyLen);
    }
    uint8_t iPad[64], oPad[64];
    for (int i = 0; i < 64; ++i) {
        iPad[i] = static_cast<uint8_t>(kPad[i] ^ 0x36u);
        oPad[i] = static_cast<uint8_t>(kPad[i] ^ 0x5Cu);
    }
    uint8_t inner[32];
    Sha256 sIn;
    sIn.Init();
    sIn.Update(iPad, 64);
    sIn.Update(msg, msgLen);
    sIn.Final(inner);

    Sha256 sOut;
    sOut.Init();
    sOut.Update(oPad, 64);
    sOut.Update(inner, 32);
    sOut.Final(outMac);

    memset(kPad, 0, sizeof(kPad));
    memset(iPad, 0, sizeof(iPad));
    memset(oPad, 0, sizeof(oPad));
}

inline std::string ToHexLower(const uint8_t* data, size_t len) {
    static constexpr char kHex[] = "0123456789abcdef";
    std::string out;
    out.resize(len * 2);
    for (size_t i = 0; i < len; ++i) {
        out[i * 2 + 0] = kHex[(data[i] >> 4) & 0x0Fu];
        out[i * 2 + 1] = kHex[data[i] & 0x0Fu];
    }
    return out;
}

inline bool ConstantTimeEquals(const std::string& a, const std::string& b) {
    if (a.size() != b.size()) return false;
    volatile uint8_t diff = 0;
    for (size_t i = 0; i < a.size(); ++i) {
        diff |= static_cast<uint8_t>(a[i] ^ b[i]);
    }
    return diff == 0;
}

struct VerifiedSession {
    std::string email;
    std::string deviceId;
    std::string plan;
    int64_t expiresAt = 0;
    int64_t serverNow = 0;
    int64_t remainingSec = 0;
};

// Token format: email|deviceId|plan|expiresAt|serverNow|nonce|hmacHex64
inline bool VerifySignedToken(const std::string& token, const std::string& expectedDeviceId, VerifiedSession& out) {
    if (token.size() < 80 || token.size() > 255 || expectedDeviceId.size() < 8) return false;
    size_t lastPipe = token.rfind('|');
    if (lastPipe == std::string::npos || lastPipe == 0) return false;

    std::string payload = token.substr(0, lastPipe);
    std::string sigHex = token.substr(lastPipe + 1);
    if (sigHex.size() != 64) return false;

    uint8_t secret[32]{};
    AuthConfig::UnmaskSecret(secret);
    uint8_t mac[32]{};
    HmacSha256(secret, sizeof(secret), reinterpret_cast<const uint8_t*>(payload.data()), payload.size(), mac);
    memset(secret, 0, sizeof(secret));

    std::string expectedHex = ToHexLower(mac, sizeof(mac));
    if (!ConstantTimeEquals(expectedHex, sigHex)) return false;

    // Parse 6 pipe-separated payload fields: email|deviceId|plan|expiresAt|serverNow|nonce
    std::string parts[6];
    size_t start = 0;
    int idx = 0;
    while (idx < 6) {
        size_t pos = payload.find('|', start);
        if (idx < 5) {
            if (pos == std::string::npos) return false;
            parts[idx++] = payload.substr(start, pos - start);
            start = pos + 1;
        } else {
            if (pos != std::string::npos) return false;
            parts[idx++] = payload.substr(start);
        }
    }

    if (parts[0].empty() || parts[1].empty() || parts[2].empty()) return false;
    if (!ConstantTimeEquals(parts[1], expectedDeviceId)) return false;

    int64_t expEpoch = strtoll(parts[3].c_str(), nullptr, 10);
    int64_t srvEpoch = strtoll(parts[4].c_str(), nullptr, 10);
    if (srvEpoch < 1700000000LL || expEpoch <= srvEpoch) return false;
    int64_t rem = expEpoch - srvEpoch;
    if (rem <= 0 || rem > 3650LL * 86400LL) return false;

    out.email = parts[0];
    out.deviceId = parts[1];
    out.plan = parts[2];
    out.expiresAt = expEpoch;
    out.serverNow = srvEpoch;
    out.remainingSec = rem;
    return true;
}

} // namespace AuthCrypto
