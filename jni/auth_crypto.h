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

inline bool ConstantTimeMemEquals(const uint8_t* a, const uint8_t* b, size_t n) {
    volatile uint8_t diff = 0;
    for (size_t i = 0; i < n; ++i) {
        diff |= static_cast<uint8_t>(a[i] ^ b[i]);
    }
    return diff == 0;
}

// ------------------------------------------------------------------
// Self-contained SHA-512 + RFC 8032 Ed25519 Verifier (zero dependencies)
// ------------------------------------------------------------------
struct Sha512 {
    uint64_t state[8];
    uint64_t bitLenLo;
    uint64_t bitLenHi;
    uint8_t data[128];
    size_t dataLen;

    static inline uint64_t RotR64(uint64_t x, int n) { return (x >> n) | (x << (64 - n)); }

    void Init() {
        dataLen = 0;
        bitLenLo = 0;
        bitLenHi = 0;
        state[0] = 0x6a09e667f3bcc908ULL; state[1] = 0xbb67ae8584caa73bULL;
        state[2] = 0x3c6ef372fe94f82bULL; state[3] = 0xa54ff53a5f1d36f1ULL;
        state[4] = 0x510e527fade682d1ULL; state[5] = 0x9b05688c2b3e6c1fULL;
        state[6] = 0x1f83d9abfb41bd6bULL; state[7] = 0x5be0cd19137e2179ULL;
    }

    void Transform() {
        static constexpr uint64_t k[80] = {
            0x428a2f98d728ae22ULL,0x7137449123ef65cdULL,0xb5c0fbcfec4d3b2fULL,0xe9b5dba58189dbbcULL,
            0x3956c25bf348b538ULL,0x59f111f1b605d019ULL,0x923f82a4af194f9bULL,0xab1c5ed5da6d8118ULL,
            0xd807aa98a3030242ULL,0x12835b0145706fbeULL,0x243185be4ee4b28cULL,0x550c7dc3d5ffb4e2ULL,
            0x72be5d74f27b896fULL,0x80deb1fe3b1696b1ULL,0x9bdc06a725c71235ULL,0xc19bf174cf692694ULL,
            0xe49b69c19ef14ad2ULL,0xefbe4786384f25e3ULL,0x0fc19dc68b8cd5b5ULL,0x240ca1cc77ac9c65ULL,
            0x2de92c6f592b0275ULL,0x4a7484aa6ea6e483ULL,0x5cb0a9dcbd41fbd4ULL,0x76f988da831153b5ULL,
            0x983e5152ee66dfabULL,0xa831c66d2db43210ULL,0xb00327c898fb213fULL,0xbf597fc7beef0ee4ULL,
            0xc6e00bf33da88fc2ULL,0xd5a79147930aa725ULL,0x06ca6351e003826fULL,0x142929670a0e6e70ULL,
            0x27b70a8546d22ffcULL,0x2e1b21385c26c926ULL,0x4d2c6dfc5ac42aedULL,0x53380d139d95b3dfULL,
            0x650a73548baf63deULL,0x766a0abb3c77b2a8ULL,0x81c2c92e47edaee6ULL,0x92722c851482353bULL,
            0xa2bfe8a14cf10364ULL,0xa81a664bbc423001ULL,0xc24b8b70d0f89791ULL,0xc76c51a30654be30ULL,
            0xd192e819d6ef5218ULL,0xd69906245565a910ULL,0xf40e35855771202aULL,0x106aa07032bbd1b8ULL,
            0x19a4c116b8d2d0c8ULL,0x1e376c085141ab53ULL,0x2748774cdf8eeb99ULL,0x34b0bcb5e19b48a8ULL,
            0x391c0cb3c5c95a63ULL,0x4ed8aa4ae3418acbULL,0x5b9cca4f7763e373ULL,0x682e6ff3d6b2b8a3ULL,
            0x748f82ee5defb2fcULL,0x78a5636f43172f60ULL,0x84c87814a1f0ab72ULL,0x8cc702081a6439ecULL,
            0x90befffa23631e28ULL,0xa4506cebde82bde9ULL,0xbef9a3f7b2c67915ULL,0xc67178f2e372532bULL,
            0xca273eceea26619cULL,0xd186b8c721c0c207ULL,0xeada7dd6cde0eb1eULL,0xf57d4f7fee6ed178ULL,
            0x06f067aa72176fbaULL,0x0a637dc5a2c898a6ULL,0x113f9804bef90daeULL,0x1b710b35131c471bULL,
            0x28db77f523047d84ULL,0x32caab7b40c72493ULL,0x3c9ebe0a15c9bebcULL,0x431d67c49c100d4cULL,
            0x4cc5d4becb3e42b6ULL,0x597f299cfc657e2aULL,0x5fcb6fab3ad6faecULL,0x6c44198c4a475817ULL
        };
        uint64_t m[80];
        for (int i = 0; i < 16; ++i) {
            m[i] = (static_cast<uint64_t>(data[i * 8 + 0]) << 56) |
                   (static_cast<uint64_t>(data[i * 8 + 1]) << 48) |
                   (static_cast<uint64_t>(data[i * 8 + 2]) << 40) |
                   (static_cast<uint64_t>(data[i * 8 + 3]) << 32) |
                   (static_cast<uint64_t>(data[i * 8 + 4]) << 24) |
                   (static_cast<uint64_t>(data[i * 8 + 5]) << 16) |
                   (static_cast<uint64_t>(data[i * 8 + 6]) << 8)  |
                   (static_cast<uint64_t>(data[i * 8 + 7]));
        }
        for (int i = 16; i < 80; ++i) {
            uint64_t s0 = RotR64(m[i - 15], 1) ^ RotR64(m[i - 15], 8) ^ (m[i - 15] >> 7);
            uint64_t s1 = RotR64(m[i - 2], 19) ^ RotR64(m[i - 2], 61) ^ (m[i - 2] >> 6);
            m[i] = m[i - 16] + s0 + m[i - 7] + s1;
        }
        uint64_t a = state[0], b = state[1], c = state[2], d = state[3];
        uint64_t e = state[4], f = state[5], g = state[6], h = state[7];
        for (int i = 0; i < 80; ++i) {
            uint64_t S1 = RotR64(e, 14) ^ RotR64(e, 18) ^ RotR64(e, 41);
            uint64_t ch = (e & f) ^ ((~e) & g);
            uint64_t t1 = h + S1 + ch + k[i] + m[i];
            uint64_t S0 = RotR64(a, 28) ^ RotR64(a, 34) ^ RotR64(a, 39);
            uint64_t maj = (a & b) ^ (a & c) ^ (b & c);
            uint64_t t2 = S0 + maj;
            h = g; g = f; f = e; e = d + t1;
            d = c; c = b; b = a; a = t1 + t2;
        }
        state[0] += a; state[1] += b; state[2] += c; state[3] += d;
        state[4] += e; state[5] += f; state[6] += g; state[7] += h;
    }

    void Update(const uint8_t* bytes, size_t len) {
        for (size_t i = 0; i < len; ++i) {
            data[dataLen++] = bytes[i];
            if (dataLen == 128) {
                Transform();
                bitLenLo += 1024;
                if (bitLenLo < 1024) bitLenHi++;
                dataLen = 0;
            }
        }
    }

    void Final(uint8_t out[64]) {
        uint64_t addBits = static_cast<uint64_t>(dataLen) * 8ULL;
        uint64_t lo = bitLenLo + addBits;
        uint64_t hi = bitLenHi + (lo < bitLenLo ? 1ULL : 0ULL);
        data[dataLen++] = 0x80u;
        if (dataLen > 112) {
            while (dataLen < 128) data[dataLen++] = 0;
            Transform();
            dataLen = 0;
        }
        while (dataLen < 112) data[dataLen++] = 0;
        for (int i = 7; i >= 0; --i) data[dataLen++] = static_cast<uint8_t>((hi >> (i * 8)) & 0xFFu);
        for (int i = 7; i >= 0; --i) data[dataLen++] = static_cast<uint8_t>((lo >> (i * 8)) & 0xFFu);
        Transform();
        for (int i = 0; i < 8; ++i) {
            for (int j = 0; j < 8; ++j) {
                out[i * 8 + j] = static_cast<uint8_t>((state[i] >> ((7 - j) * 8)) & 0xFFu);
            }
        }
    }
};

namespace Ed25519 {
using gf = int64_t[16];

inline constexpr gf kGf0  = {0};
inline constexpr gf kGf1  = {1};
inline constexpr gf kD    = {0x78a3,0x1359,0x4dca,0x75eb,0xd8ab,0x4141,0x0a4d,0x0070,0xe898,0x7779,0x4079,0x8cc7,0xfe73,0x2b6f,0x6cee,0x5203};
inline constexpr gf kD2   = {0xf159,0x26b2,0x9b94,0xebd6,0xb156,0x8283,0x149a,0x00e0,0xd130,0xeef3,0x80f2,0x198e,0xfce7,0x56df,0xd9dc,0x2406};
inline constexpr gf kX    = {0xd51a,0x8f25,0x2d60,0xc956,0xa7b2,0x9525,0xc760,0x692c,0xdc5c,0xfdd6,0xe231,0xc0a4,0x53fe,0xcd6e,0x36d3,0x2169};
inline constexpr gf kY    = {0x6658,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666,0x6666};
inline constexpr gf kI    = {0xa0b0,0x4a0e,0x1b27,0xc4ee,0xe478,0xad2f,0x1806,0x2f43,0xd7a7,0x3dfb,0x0099,0x2b4d,0xdf0b,0x4fc1,0x2480,0x2b83};

inline void Set25519(gf r, const gf a) { for (int i = 0; i < 16; ++i) r[i] = a[i]; }
inline void Car25519(gf o) {
    for (int i = 0; i < 16; ++i) {
        o[i] += (1LL << 16);
        int64_t c = o[i] >> 16;
        o[(i + 1) * (i < 15)] += c - 1 + 37 * (c - 1) * (i == 15);
        o[i] -= c << 16;
    }
}
inline void Sel25519(gf p, gf q, int b) {
    int64_t c = ~(static_cast<int64_t>(b) - 1);
    for (int i = 0; i < 16; ++i) {
        int64_t t = c & (p[i] ^ q[i]);
        p[i] ^= t;
        q[i] ^= t;
    }
}
inline void Pack25519(uint8_t o[32], const gf n) {
    gf m{}, t{};
    for (int i = 0; i < 16; ++i) t[i] = n[i];
    Car25519(t); Car25519(t); Car25519(t);
    for (int j = 0; j < 2; ++j) {
        m[0] = t[0] - 0xffed;
        for (int i = 1; i < 15; ++i) {
            m[i] = t[i] - 0xffff - ((m[i - 1] >> 16) & 1);
            m[i - 1] &= 0xffff;
        }
        m[15] = t[15] - 0x7fff - ((m[14] >> 16) & 1);
        int b = static_cast<int>((m[15] >> 16) & 1);
        m[14] &= 0xffff;
        Sel25519(t, m, 1 - b);
    }
    for (int i = 0; i < 16; ++i) {
        o[2 * i]     = static_cast<uint8_t>(t[i] & 0xff);
        o[2 * i + 1] = static_cast<uint8_t>(t[i] >> 8);
    }
}
inline bool Neq25519(const gf a, const gf b) {
    uint8_t c[32], d[32];
    Pack25519(c, a); Pack25519(d, b);
    return !ConstantTimeMemEquals(c, d, 32);
}
inline uint8_t Par25519(const gf a) {
    uint8_t d[32];
    Pack25519(d, a);
    return d[0] & 1u;
}
inline void Unpack25519(gf o, const uint8_t n[32]) {
    for (int i = 0; i < 16; ++i) o[i] = static_cast<int64_t>(n[2 * i]) + (static_cast<int64_t>(n[2 * i + 1]) << 8);
    o[15] &= 0x7fff;
}
inline void A(gf o, const gf a, const gf b) { for (int i = 0; i < 16; ++i) o[i] = a[i] + b[i]; }
inline void Z(gf o, const gf a, const gf b) { for (int i = 0; i < 16; ++i) o[i] = a[i] - b[i]; }
inline void M(gf o, const gf a, const gf b) {
    int64_t t[31]{};
    for (int i = 0; i < 16; ++i)
        for (int j = 0; j < 16; ++j)
            t[i + j] += a[i] * b[j];
    for (int i = 0; i < 15; ++i) t[i] += 38 * t[i + 16];
    for (int i = 0; i < 16; ++i) o[i] = t[i];
    Car25519(o); Car25519(o);
}
inline void S(gf o, const gf a) { M(o, a, a); }
inline void Inv25519(gf o, const gf i) {
    gf c{};
    Set25519(c, i);
    for (int a = 253; a >= 0; --a) {
        S(c, c);
        if (a != 2 && a != 4) M(c, c, i);
    }
    Set25519(o, c);
}
inline void Pow2523(gf o, const gf i) {
    gf c{};
    Set25519(c, i);
    for (int a = 250; a >= 0; --a) {
        S(c, c);
        if (a != 1) M(c, c, i);
    }
    Set25519(o, c);
}
inline void AddPoint(gf p[4], gf q[4]) {
    gf a, b, c, d, t, e, f, g, h;
    Z(a, p[1], p[0]); Z(t, q[1], q[0]); M(a, a, t);
    A(b, p[0], p[1]); A(t, q[0], q[1]); M(b, b, t);
    M(c, p[3], q[3]); M(c, c, kD2);
    M(d, p[2], q[2]); A(d, d, d);
    Z(e, b, a); Z(f, d, c); A(g, d, c); A(h, b, a);
    M(p[0], e, f); M(p[1], h, g); M(p[2], g, f); M(p[3], e, h);
}
inline void CSwap(gf p[4], gf q[4], uint8_t b) {
    for (int i = 0; i < 4; ++i) Sel25519(p[i], q[i], b);
}
inline void PackPoint(uint8_t r[32], gf p[4]) {
    gf tx, ty, zi;
    Inv25519(zi, p[2]);
    M(tx, p[0], zi);
    M(ty, p[1], zi);
    Pack25519(r, ty);
    r[31] ^= static_cast<uint8_t>(Par25519(tx) << 7);
}
inline void ScalarMult(gf p[4], gf q[4], const uint8_t s[32]) {
    Set25519(p[0], kGf0); Set25519(p[1], kGf1);
    Set25519(p[2], kGf1); Set25519(p[3], kGf0);
    for (int i = 255; i >= 0; --i) {
        uint8_t b = (s[i / 8] >> (i & 7)) & 1u;
        CSwap(p, q, b);
        AddPoint(q, p);
        AddPoint(p, p);
        CSwap(p, q, b);
    }
}
inline void ScalarBase(gf p[4], const uint8_t s[32]) {
    gf q[4];
    Set25519(q[0], kX); Set25519(q[1], kY);
    Set25519(q[2], kGf1); M(q[3], kX, kY);
    ScalarMult(p, q, s);
}
inline bool UnpackNeg(gf r[4], const uint8_t p[32]) {
    gf t, chk, num, den, den2, den4, den6;
    Set25519(r[2], kGf1);
    Unpack25519(r[1], p);
    S(num, r[1]);
    M(den, num, kD);
    Z(num, num, r[2]);
    A(den, r[2], den);
    S(den2, den);
    S(den4, den2);
    M(den6, den4, den2);
    M(t, den6, num);
    M(t, t, den);
    Pow2523(t, t);
    M(t, t, num);
    M(t, t, den);
    M(t, t, den);
    M(r[0], t, den);
    S(chk, r[0]);
    M(chk, chk, den);
    if (Neq25519(chk, num)) M(r[0], r[0], kI);
    S(chk, r[0]);
    M(chk, chk, den);
    if (Neq25519(chk, num)) return false;
    if (Par25519(r[0]) == (p[31] >> 7)) Z(r[0], kGf0, r[0]);
    M(r[3], r[0], r[1]);
    return true;
}
inline void ModL(uint8_t r[32], int64_t x[64]) {
    static constexpr uint8_t kL[32] = {
        0xed,0xd3,0xf5,0x5c,0x1a,0x63,0x12,0x58,0xd6,0x9c,0xf7,0xa2,0xde,0xf9,0xde,0x14,
        0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x10
    };
    for (int i = 63; i >= 32; --i) {
        int64_t carry = 0;
        for (int j = i - 32; j < i - 12; ++j) {
            x[j] += carry - 16 * x[i] * kL[j - (i - 32)];
            carry = (x[j] + 128) >> 8;
            x[j] -= carry << 8;
        }
        x[i - 12] += carry;
        x[i] = 0;
    }
    int64_t carry = 0;
    for (int j = 0; j < 32; ++j) {
        x[j] += carry - (x[31] >> 4) * kL[j];
        carry = x[j] >> 8;
        x[j] &= 255;
    }
    for (int j = 0; j < 32; ++j) x[j] -= carry * kL[j];
    for (int i = 0; i < 32; ++i) {
        x[i + 1] += x[i] >> 8;
        r[i] = static_cast<uint8_t>(x[i] & 255);
    }
}
inline void Reduce(uint8_t r[64]) {
    int64_t x[64];
    for (int i = 0; i < 64; ++i) x[i] = static_cast<int64_t>(r[i]);
    for (int i = 0; i < 64; ++i) r[i] = 0;
    ModL(r, x);
}
inline bool IsCanonicalS(const uint8_t s[32]) {
    static constexpr uint8_t kL[32] = {
        0xed,0xd3,0xf5,0x5c,0x1a,0x63,0x12,0x58,0xd6,0x9c,0xf7,0xa2,0xde,0xf9,0xde,0x14,
        0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x00,0x10
    };
    for (int i = 31; i >= 0; --i) {
        if (s[i] < kL[i]) return true;
        if (s[i] > kL[i]) return false;
    }
    return false; // S == L is non-canonical
}
inline bool Verify(const uint8_t sig[64], const uint8_t* msg, size_t msgLen, const uint8_t pk[32]) {
    if (!IsCanonicalS(sig + 32)) return false;
    gf p[4], q[4];
    if (!UnpackNeg(q, pk)) return false;

    uint8_t h[64]{};
    Sha512 st;
    st.Init();
    st.Update(sig, 32);
    st.Update(pk, 32);
    st.Update(msg, msgLen);
    st.Final(h);
    Reduce(h);

    ScalarMult(p, q, h);
    ScalarBase(q, sig + 32);
    AddPoint(p, q);

    uint8_t t[32]{};
    PackPoint(t, p);
    return ConstantTimeMemEquals(t, sig, 32);
}
} // namespace Ed25519

inline bool DecodeBase64Url64(const std::string& b64, uint8_t out[64]) {
    // 64 bytes -> 86 base64url chars (unpadded)
    if (b64.size() != 86) return false;
    auto valOf = [](char c) -> int {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '-') return 62;
        if (c == '_') return 63;
        return -1;
    };
    size_t o = 0;
    for (size_t i = 0; i < 84; i += 4) {
        int a = valOf(b64[i]), b = valOf(b64[i + 1]), c = valOf(b64[i + 2]), d = valOf(b64[i + 3]);
        if (a < 0 || b < 0 || c < 0 || d < 0) return false;
        uint32_t v = (static_cast<uint32_t>(a) << 18) | (static_cast<uint32_t>(b) << 12)
                   | (static_cast<uint32_t>(c) << 6)  | static_cast<uint32_t>(d);
        out[o++] = static_cast<uint8_t>((v >> 16) & 0xFFu);
        out[o++] = static_cast<uint8_t>((v >> 8) & 0xFFu);
        out[o++] = static_cast<uint8_t>(v & 0xFFu);
    }
    int a = valOf(b64[84]), b = valOf(b64[85]);
    if (a < 0 || b < 0 || (b & 0x0F) != 0) return false;
    out[o++] = static_cast<uint8_t>((a << 2) | (b >> 4));
    return o == 64;
}

struct VerifiedSession {
    std::string email;
    std::string deviceId;
    std::string plan;
    int64_t expiresAt = 0;
    int64_t serverNow = 0;
    int64_t remainingSec = 0;
};

// Token formats:
//   - Ed25519: email|deviceId|plan|expiresAt|serverNow|nonce|ed2:<86-char-b64url>
//   - Legacy:  email|deviceId|plan|expiresAt|serverNow|nonce|hmacHex64
inline bool VerifySignedToken(const std::string& token, const std::string& expectedDeviceId, VerifiedSession& out) {
    if (token.size() < 80 || token.size() > 255 || expectedDeviceId.size() < 8) return false;
    size_t lastPipe = token.rfind('|');
    if (lastPipe == std::string::npos || lastPipe == 0) return false;

    std::string payload = token.substr(0, lastPipe);
    std::string sigField = token.substr(lastPipe + 1);

    bool sigOk = false;
    if (sigField.size() == 90 && sigField.compare(0, 4, "ed2:") == 0) {
        uint8_t rawSig[64]{};
        if (AuthConfig::HasEd25519PubKey() && DecodeBase64Url64(sigField.substr(4), rawSig)) {
            sigOk = Ed25519::Verify(
                rawSig,
                reinterpret_cast<const uint8_t*>(payload.data()),
                payload.size(),
                AuthConfig::ED25519_PUBKEY
            );
        }
    } else if (sigField.size() == 64 && AuthConfig::ALLOW_LEGACY_HMAC) {
        uint8_t secret[32]{};
        AuthConfig::UnmaskSecret(secret);
        uint8_t mac[32]{};
        HmacSha256(secret, sizeof(secret), reinterpret_cast<const uint8_t*>(payload.data()), payload.size(), mac);
        memset(secret, 0, sizeof(secret));
        std::string expectedHex = ToHexLower(mac, sizeof(mac));
        sigOk = ConstantTimeEquals(expectedHex, sigField);
    }
    if (!sigOk) return false;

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
