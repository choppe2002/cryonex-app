// AuroraApp/jni/aurora_jni.cpp — Aurora V1.6 JNI bridge (thread-safe lifecycle, zero-leak cached arrays, sanitized UTF-8, instant ClientRequest sync)
#include <jni.h>
#include <android/log.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <sys/un.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>

#include "../daemon/Protocol.h"
#include "auth_crypto.h"

#ifdef ENABLE_DEBUG_LOGS
#define LOG_TAG "AuroraJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#else
#define LOGI(...) ((void)0)
#endif

namespace {

struct EspSettings {
    std::atomic<bool> espLine{true};
    std::atomic<bool> espBox{true};
    std::atomic<bool> espSkeleton{true};
    std::atomic<bool> espHealth{true};
    std::atomic<bool> espName{true};
    std::atomic<bool> espDistance{true};
    std::atomic<bool> espWeapon{true};
    std::atomic<bool> espVehicle{true};
    std::atomic<bool> espItems{true};
    std::atomic<bool> espGrenadeWarning{true};
    std::atomic<bool> espEnemyCount{true};
    std::atomic<bool> espFovCircle{false};
    std::atomic<bool> espAlert360{true};
    std::atomic<bool> fightMode{false};
    std::atomic<bool> antiFlickerHold{true};
    std::atomic<bool> smoothTracking{true};

    // Targeting & calibrated touch aimbot state
    std::atomic<int> aimbotFov{150};
    std::atomic<int> aimRange{250};
    std::atomic<int> aimTarget{0};
    std::atomic<int> aimWhen{0};
    std::atomic<int> aimBy{0};

    std::atomic<bool> touchAimEnabled{false};
    std::atomic<bool> aimUseLead{true};
    std::atomic<bool> aimIgnoreBots{false};
    std::atomic<bool> aimIgnoreKnocked{true};
    std::atomic<bool> aimSkipSmoke{true};
    std::atomic<bool> perWeaponRecoil{true};
    std::atomic<bool> aimVisibleOnly{true};
    std::atomic<bool> hideOpenedCrates{false};
    std::atomic<bool> hideLowLevelLoot{false};
    std::atomic<bool> webRadarEnabled{false};
    std::atomic<int>  aimSmoothness{5};
    std::atomic<int>  touchRotMode{0};
    std::atomic<int>  touchAxisFlags{Proto::AXIS_PREFER_UINPUT};
    std::atomic<int>  displayRot{255};
    std::atomic<int>  touchCalibCmd{0};
    std::atomic<uint32_t> touchCalibSeq{0};
    std::atomic<float> touchSensX{1.0f};
    std::atomic<float> touchSensY{1.0f};
    std::atomic<float> touchAnchorX{0.75f};
    std::atomic<float> touchAnchorY{0.52f};
    std::atomic<float> touchDragRadius{140.0f};
    std::atomic<float> touchRecoilComp{0.0f};
    std::atomic<float> touchDeadzone{2.5f};
};

EspSettings gSettings;

std::mutex gTouchTelMutex;
Proto::TouchTelemetry gTouchTel{};

std::mutex gLifecycleMutex;
std::mutex gSockNameMutex;
std::mutex gSendMutex;
std::string gSocketName{Proto::UNIX_SOCKET_NAME};
std::atomic<uint64_t> gFrameSeq{0};

// Interned jstring cache (UI thread only during DrawESP) — eliminates thousands of per-second NewStringUTF allocations
std::unordered_map<std::string, jstring> gStringCache;
static constexpr size_t MAX_CACHED_JSTRINGS = 512;

void TrimInternedStringCache(JNIEnv* env) {
    if (gStringCache.size() >= MAX_CACHED_JSTRINGS) {
        for (auto& kv : gStringCache) {
            if (kv.second) env->DeleteGlobalRef(kv.second);
        }
        gStringCache.clear();
    }
}

jstring GetInternedJString(JNIEnv* env, const char* s) {
    if (!s) s = "";
    std::string key(s);
    auto it = gStringCache.find(key);
    if (it != gStringCache.end()) return it->second;
    jstring local = env->NewStringUTF(s);
    if (!local) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        return nullptr;
    }
    jstring glob = static_cast<jstring>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    if (!glob) return nullptr;
    gStringCache.emplace(std::move(key), glob);
    return glob;
}

// Native cryptographic session state (HMAC-SHA256 verified + monotonic clock deadline)
std::mutex gAuthMutex;
std::string gAuthToken;
std::string gAuthDeviceId;
std::atomic<bool> gAuthVerified{false};
std::atomic<int64_t> gAuthMonoDeadline{0};

bool IsNativeAuthValid() {
    if (!gAuthVerified.load()) return false;
    return AuthCrypto::MonotonicNowSec() < gAuthMonoDeadline.load();
}

bool SendAuthHandshake(int fd) {
    Proto::AuthHandshake hs{};
    hs.magic = Proto::AUTH_MAGIC;
    {
        std::lock_guard<std::mutex> lk(gAuthMutex);
        if (!IsNativeAuthValid() || gAuthToken.empty() || gAuthDeviceId.empty()) return false;
        size_t tLen = std::min(gAuthToken.size(), sizeof(hs.token) - 1);
        size_t dLen = std::min(gAuthDeviceId.size(), sizeof(hs.deviceId) - 1);
        hs.tokenLen = static_cast<uint16_t>(tLen);
        hs.deviceLen = static_cast<uint16_t>(dLen);
        memcpy(hs.token, gAuthToken.data(), tLen);
        memcpy(hs.deviceId, gAuthDeviceId.data(), dLen);
    }
    const uint8_t* p = reinterpret_cast<const uint8_t*>(&hs);
    size_t rem = sizeof(hs);
    while (rem > 0) {
        ssize_t n = send(fd, p, rem, MSG_NOSIGNAL);
        if (n <= 0) return false;
        p += n;
        rem -= static_cast<size_t>(n);
    }
    return true;
}

// Double-buffered frame handoff minimizes lock hold time between ReceiverLoop and UI DrawESP
std::mutex gFrameMutex;
Proto::FramePacket gFrames[2]{};
int gReadIdx = 0;
std::atomic<bool> gHasFrame{false};
std::atomic<int> gConnStatus{-1};
std::atomic<bool> gRunning{false};
std::atomic<int> gSockFd{-1};
std::atomic<int> gLastScreenW{0};
std::atomic<int> gLastScreenH{0};
std::thread gRecvThread;

bool RecvAll(int fd, void* buf, size_t len) {
    uint8_t* p = static_cast<uint8_t*>(buf);
    while (len > 0) {
        ssize_t n = recv(fd, p, len, 0);
        if (n <= 0) return false;
        p += n;
        len -= static_cast<size_t>(n);
    }
    return true;
}

void SendClientRequest(int fd, int screenW, int screenH) {
    if (fd < 0 || screenW <= 0 || screenH <= 0) return;
    Proto::ClientRequest req{};
    req.base.mode = 1;
    req.base.options.aimbotMode = gSettings.aimTarget.load();
    req.base.options.openState = gSettings.espFovCircle.load() ? 0 : -1;
    req.base.options.aimingState = gSettings.aimWhen.load();
    uint8_t traceFlags = 0x80u; // non-zero sentinel indicating valid bitflags
    if (gSettings.smoothTracking.load()) traceFlags |= 0x01u;
    if (gSettings.antiFlickerHold.load()) traceFlags |= 0x02u;
    if (gSettings.espItems.load()) traceFlags |= 0x04u;
    if (gSettings.espVehicle.load()) traceFlags |= 0x08u;
    if (gSettings.fightMode.load()) traceFlags |= 0x10u;
    req.base.options.tracingStatus = traceFlags;
    req.base.options.priority = gSettings.aimBy.load();
    req.base.options.ignoreKnocked = gSettings.aimIgnoreKnocked.load() ? 1 : 0;
    req.base.options.aimingRange = gSettings.aimbotFov.load();
    req.base.screenWidth = screenW;
    req.base.screenHeight = screenH;

    req.touch.enabled       = gSettings.touchAimEnabled.load() ? 1 : 0;
    req.touch.useLead       = gSettings.aimUseLead.load() ? 1 : 0;
    req.touch.ignoreBots    = gSettings.aimIgnoreBots.load() ? 1 : 0;
    req.touch.ignoreKnocked = gSettings.aimIgnoreKnocked.load() ? 1 : 0;
    req.touch.smoothness    = static_cast<uint8_t>(std::clamp(gSettings.aimSmoothness.load(), 1, 20));
    req.touch.rotationMode  = static_cast<uint8_t>(std::clamp(gSettings.touchRotMode.load(), 0, 4));
    req.touch.axisFlags     = static_cast<uint8_t>(gSettings.touchAxisFlags.load() & 0x0Fu);
    req.touch.calibCmd      = static_cast<uint8_t>(gSettings.touchCalibCmd.load() & 0xFF);
    req.touch.displayRot    = static_cast<uint8_t>(gSettings.displayRot.load() & 0xFF);
    uint8_t af = 0;
    if (gSettings.aimSkipSmoke.load())    af |= Proto::AIM_OPT_SKIP_SMOKE;
    if (gSettings.perWeaponRecoil.load()) af |= Proto::AIM_OPT_PER_WEAPON_RECOIL;
    if (gSettings.aimVisibleOnly.load())  af |= Proto::AIM_OPT_VISIBLE_ONLY;
    uint8_t lf = 0;
    if (gSettings.hideOpenedCrates.load()) lf |= Proto::LOOT_OPT_HIDE_OPENED_CRATES;
    if (gSettings.hideLowLevelLoot.load()) lf |= Proto::LOOT_OPT_HIDE_LOW_LEVEL;
    // Web/LAN 2D Radar removed from UI (always off)
    req.touch.aimFlags      = af;
    req.touch.lootFlags     = lf;
    req.touch.pad           = 0;
    req.touch.calibSeq      = gSettings.touchCalibSeq.load();
    req.touch.maxDist       = std::clamp(gSettings.aimRange.load(), 50, 450);
    req.touch.fovRadius     = static_cast<float>(std::clamp(gSettings.aimbotFov.load(), 40, 400));
    req.touch.sensScaleX    = std::clamp(gSettings.touchSensX.load(), 0.10f, 5.0f);
    req.touch.sensScaleY    = std::clamp(gSettings.touchSensY.load(), 0.10f, 5.0f);
    req.touch.anchorXNorm   = std::clamp(gSettings.touchAnchorX.load(), 0.12f, 0.92f);
    req.touch.anchorYNorm   = std::clamp(gSettings.touchAnchorY.load(), 0.15f, 0.88f);
    req.touch.dragRadiusPx  = std::clamp(gSettings.touchDragRadius.load(), 50.0f, 280.0f);
    req.touch.recoilComp    = std::clamp(gSettings.touchRecoilComp.load(), 0.0f, 30.0f);
    req.touch.deadzonePx    = std::clamp(gSettings.touchDeadzone.load(), 0.0f, 15.0f);

    std::lock_guard<std::mutex> slk(gSendMutex);
    (void)send(fd, &req, sizeof(req), MSG_NOSIGNAL | MSG_DONTWAIT);
}

void NotifySettingsChanged() {
    int fd = gSockFd.load();
    int sw = gLastScreenW.load();
    int sh = gLastScreenH.load();
    if (fd >= 0 && sw > 0 && sh > 0) {
        SendClientRequest(fd, sw, sh);
    }
}

// Guarantees strict null-terminated ASCII/Modified-UTF8 safety so ART NewStringUTF NEVER aborts
void SanitizeString(const char* src, size_t srcCap, char* dst, size_t dstCap, const char* fallback) {
    if (dstCap == 0) return;
    size_t pos = 0;
    if (src) {
        for (size_t i = 0; i < srcCap && pos + 1 < dstCap; ++i) {
            unsigned char c = static_cast<unsigned char>(src[i]);
            if (c == 0) break;
            if (c >= 32 && c < 127) {
                dst[pos++] = static_cast<char>(c);
            } else if (c >= 128) {
                dst[pos++] = '?';
            }
        }
    }
    if (pos == 0 && fallback) {
        strncpy(dst, fallback, dstCap - 1);
        dst[dstCap - 1] = '\0';
        return;
    }
    dst[pos] = '\0';
}

int ConnectUnixDaemon() {
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) return -1;

    struct timeval tv{};
    tv.tv_sec = 5;
    tv.tv_usec = 0;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    int rcvBuf = 262144;
    setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &rcvBuf, sizeof(rcvBuf));

    std::string sockName;
    {
        std::lock_guard<std::mutex> lk(gSockNameMutex);
        sockName = gSocketName;
    }
    if (sockName.empty()) sockName = Proto::UNIX_SOCKET_NAME;

    sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    addr.sun_path[0] = '\0';
    size_t nameLen = sockName.size();
    if (nameLen > sizeof(addr.sun_path) - 2) nameLen = sizeof(addr.sun_path) - 2;
    memcpy(addr.sun_path + 1, sockName.data(), nameLen);
    socklen_t addrLen = static_cast<socklen_t>(offsetof(sockaddr_un, sun_path) + 1 + nameLen);

    if (connect(fd, reinterpret_cast<sockaddr*>(&addr), addrLen) < 0) {
        close(fd);
        return -1;
    }
    return fd;
}

void ReceiverLoop() {
    nice(-1);
    int emptyHold = 0;

    while (gRunning.load()) {
        if (!IsNativeAuthValid()) {
            gConnStatus.store(static_cast<int>(Proto::STATUS_AUTH_REQUIRED));
            gHasFrame.store(false);
            usleep(300000);
            continue;
        }
        int fd = ConnectUnixDaemon();
        if (fd < 0) {
            gConnStatus.store(-1);
            usleep(180000);
            continue;
        }
        if (!SendAuthHandshake(fd)) {
            close(fd);
            gConnStatus.store(static_cast<int>(Proto::STATUS_AUTH_REQUIRED));
            usleep(300000);
            continue;
        }
        gSockFd.store(fd);
        LOGI("Connected & authenticated to abstract Unix domain socket");

        int sw = gLastScreenW.load();
        int sh = gLastScreenH.load();
        if (sw > 0 && sh > 0) {
            SendClientRequest(fd, sw, sh);
        }

        while (gRunning.load()) {
            if (!IsNativeAuthValid()) {
                gConnStatus.store(static_cast<int>(Proto::STATUS_AUTH_REQUIRED));
                break;
            }
            int writeIdx = 1 - gReadIdx;
            Proto::FramePacket& tmp = gFrames[writeIdx];
            if (!RecvAll(fd, &tmp, sizeof(tmp))) {
                break;
            }
            if (tmp.magic != Proto::MAGIC) {
                continue;
            }
            if (tmp.status == Proto::STATUS_AUTH_REQUIRED) {
                gAuthVerified.store(false);
                gConnStatus.store(static_cast<int>(Proto::STATUS_AUTH_REQUIRED));
                break;
            }
            {
                std::lock_guard<std::mutex> tlk(gTouchTelMutex);
                gTouchTel = tmp.touch;
            }

            const bool holdEnabled = gSettings.antiFlickerHold.load();
            const int maxHold = holdEnabled ? 36 : 0;

            std::lock_guard<std::mutex> lk(gFrameMutex);
            Proto::FramePacket& cur = gFrames[gReadIdx];
            // Never hold stale players if permission denied or game exited
            bool fatalStatus = (tmp.status == Proto::STATUS_GAME_NOT_FOUND ||
                                tmp.status == Proto::STATUS_NO_PERMISSION);

            if (!fatalStatus && tmp.status != Proto::STATUS_OK && gHasFrame.load() &&
                cur.status == Proto::STATUS_OK && emptyHold < maxHold) {
                emptyHold++;
            } else if (tmp.status == Proto::STATUS_OK && tmp.playerCount == 0 &&
                       gHasFrame.load() && cur.playerCount > 0 && emptyHold < maxHold) {
                emptyHold++;
                cur.vehicleCount = tmp.vehicleCount;
                memcpy(cur.vehicles, tmp.vehicles, sizeof(tmp.vehicles));
                cur.itemCount = tmp.itemCount;
                memcpy(cur.items, tmp.items, sizeof(tmp.items));
                cur.grenadeCount = tmp.grenadeCount;
                memcpy(cur.grenades, tmp.grenades, sizeof(tmp.grenades));
                cur.frameFlags = tmp.frameFlags;
                gFrameSeq.fetch_add(1u, std::memory_order_release);
            } else {
                emptyHold = 0;
                gReadIdx = writeIdx;
                gHasFrame.store(true);
                gConnStatus.store(static_cast<int>(tmp.status));
                gFrameSeq.fetch_add(1u, std::memory_order_release);
            }
        }

        int oldFd = gSockFd.exchange(-1);
        if (oldFd >= 0) close(oldFd);
        gHasFrame.store(false);
        gConnStatus.store(-1);
        gFrameSeq.fetch_add(1u, std::memory_order_release);
        {
            std::lock_guard<std::mutex> tlk(gTouchTelMutex);
            gTouchTel = Proto::TouchTelemetry{};
        }
        emptyHold = 0;
        usleep(150000);
    }
}

struct CachedJni {
    jmethodID drawHud{nullptr};
    jmethodID drawPlayer{nullptr};
    jmethodID drawAlert360{nullptr};
    jmethodID drawVehicle{nullptr};
    jmethodID drawItem{nullptr};
    jmethodID drawGrenade{nullptr};
    jmethodID drawCircle{nullptr};
    jmethodID getWidth{nullptr};
    jmethodID getHeight{nullptr};
    jfloatArray boneXGlobal{nullptr};
    jfloatArray boneYGlobal{nullptr};
    bool initialized{false};
};

CachedJni gJni;

jmethodID SafeGetMethod(JNIEnv* env, jclass cls, const char* name, const char* sig) {
    jmethodID id = env->GetMethodID(cls, name, sig);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return id;
}

void EnsureJni(JNIEnv* env, jobject espView) {
    if (gJni.initialized) return;
    jclass cls = env->GetObjectClass(espView);
    if (!cls) return;

    gJni.drawHud = SafeGetMethod(env, cls, "DrawHud", "(Landroid/graphics/Canvas;IIII)V");
    gJni.drawPlayer = SafeGetMethod(
        env, cls, "DrawPlayer",
        "(Landroid/graphics/Canvas;FFFFFIZZILjava/lang/String;Ljava/lang/String;[F[FIIZFFFF)V");
    gJni.drawAlert360 = SafeGetMethod(
        env, cls, "DrawAlert360",
        "(Landroid/graphics/Canvas;FFFZZFF)V");
    gJni.drawVehicle = SafeGetMethod(
        env, cls, "DrawVehicle",
        "(Landroid/graphics/Canvas;Ljava/lang/String;FFFFFII)V");
    gJni.drawItem = SafeGetMethod(
        env, cls, "DrawItem",
        "(Landroid/graphics/Canvas;Ljava/lang/String;IIFFF)V");
    gJni.drawGrenade = SafeGetMethod(
        env, cls, "DrawGrenade",
        "(Landroid/graphics/Canvas;Ljava/lang/String;FFF)V");
    gJni.drawCircle = SafeGetMethod(
        env, cls, "DrawCircle",
        "(Landroid/graphics/Canvas;IIIIFFFF)V");
    gJni.getWidth = SafeGetMethod(env, cls, "getWidth", "()I");
    gJni.getHeight = SafeGetMethod(env, cls, "getHeight", "()I");
    env->DeleteLocalRef(cls);

    if (!gJni.boneXGlobal) {
        jfloatArray localX = env->NewFloatArray(Proto::BONE_COUNT);
        if (localX) {
            gJni.boneXGlobal = static_cast<jfloatArray>(env->NewGlobalRef(localX));
            env->DeleteLocalRef(localX);
        }
    }
    if (!gJni.boneYGlobal) {
        jfloatArray localY = env->NewFloatArray(Proto::BONE_COUNT);
        if (localY) {
            gJni.boneYGlobal = static_cast<jfloatArray>(env->NewGlobalRef(localY));
            env->DeleteLocalRef(localY);
        }
    }

    if (gJni.drawHud && gJni.drawPlayer && gJni.getWidth && gJni.getHeight) {
        gJni.initialized = true;
    }
}

void DrawESP(JNIEnv* env, jobject espView, jobject canvas) {
    if (!IsNativeAuthValid()) return;
    EnsureJni(env, espView);
    TrimInternedStringCache(env);
    int screenW = gJni.getWidth ? env->CallIntMethod(espView, gJni.getWidth) : 0;
    int screenH = gJni.getHeight ? env->CallIntMethod(espView, gJni.getHeight) : 0;
    if (screenW <= 0 || screenH <= 0) return;

    if (screenW != gLastScreenW.load() || screenH != gLastScreenH.load()) {
        gLastScreenW.store(screenW);
        gLastScreenH.store(screenH);
        int fd = gSockFd.load();
        if (fd >= 0) SendClientRequest(fd, screenW, screenH);
    }

    static thread_local Proto::FramePacket pkt{};
    bool hasFrame = false;
    int connSt = gConnStatus.load();
    {
        std::lock_guard<std::mutex> lk(gFrameMutex);
        if (gHasFrame.load()) {
            pkt = gFrames[gReadIdx];
            hasFrame = true;
        }
    }

    if (!hasFrame || pkt.status != Proto::STATUS_OK) {
        if (gJni.drawHud) {
            env->CallVoidMethod(espView, gJni.drawHud, canvas, connSt, 0, 0, 0);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
        return;
    }

    uint32_t pCount = pkt.playerCount <= Proto::MAX_PLAYERS ? pkt.playerCount : Proto::MAX_PLAYERS;
    int realPlayers = 0;
    int botPlayers = 0;
    for (uint32_t i = 0; i < pCount; ++i) {
        if (pkt.players[i].isBot) botPlayers++;
        else realPlayers++;
    }

    if (gJni.drawHud) {
        env->CallVoidMethod(espView, gJni.drawHud, canvas, 0, realPlayers, botPlayers,
                            static_cast<jint>(pkt.frameFlags));
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    char safeBuf1[32]{};
    char safeBuf2[32]{};

    // 1. Grenades (always active even in Fight Mode)
    if (gSettings.espGrenadeWarning.load() && gJni.drawGrenade) {
        uint32_t gCount = pkt.grenadeCount <= Proto::MAX_GRENADES ? pkt.grenadeCount : Proto::MAX_GRENADES;
        if (gCount > 0 && env->PushLocalFrame(32) == 0) {
            for (uint32_t i = 0; i < gCount; ++i) {
                const auto& gr = pkt.grenades[i];
                if (!std::isfinite(gr.x) || !std::isfinite(gr.y)) continue;
                float gx = gr.x;
                float gy = gr.y;
                if (gr.isBehind) {
                    gx = screenW * 0.5f;
                    gy = screenH * 0.16f + static_cast<float>(i) * 28.0f;
                }
                SanitizeString(gr.label, sizeof(gr.label), safeBuf1, sizeof(safeBuf1), "GRENADE");
                jstring jlbl = GetInternedJString(env, safeBuf1);
                if (jlbl) {
                    env->CallVoidMethod(espView, gJni.drawGrenade, canvas, jlbl, gr.dist, gx, gy);
                }
                if (env->ExceptionCheck()) env->ExceptionClear();
            }
            env->PopLocalFrame(nullptr);
        }
    }

    bool fightMode = gSettings.fightMode.load();

    // 2. Vehicles (hidden in Fight Mode)
    if (!fightMode && gSettings.espVehicle.load() && gJni.drawVehicle) {
        uint32_t vCount = pkt.vehicleCount <= Proto::MAX_VEHICLES ? pkt.vehicleCount : Proto::MAX_VEHICLES;
        if (vCount > 0 && env->PushLocalFrame(64) == 0) {
            for (uint32_t i = 0; i < vCount; ++i) {
                const auto& v = pkt.vehicles[i];
                if (!std::isfinite(v.x) || !std::isfinite(v.y)) continue;
                SanitizeString(v.label, sizeof(v.label), safeBuf1, sizeof(safeBuf1), "Vehicle");
                jstring jlbl = GetInternedJString(env, safeBuf1);
                if (jlbl) {
                    env->CallVoidMethod(espView, gJni.drawVehicle, canvas, jlbl,
                                        v.dist, v.x, v.y, v.hp, v.fuel,
                                        static_cast<jint>(v.passengers), static_cast<jint>(v.maxSeats));
                }
                if (env->ExceptionCheck()) env->ExceptionClear();
            }
            env->PopLocalFrame(nullptr);
        }
    }

    // 3. Loot Items (hidden in Fight Mode, capped to 48 closest to keep UI thread smooth)
    if (!fightMode && gSettings.espItems.load() && gJni.drawItem) {
        uint32_t iCount = pkt.itemCount <= Proto::MAX_ITEMS ? pkt.itemCount : Proto::MAX_ITEMS;
        if (iCount > 48u) iCount = 48u;
        if (iCount > 0 && env->PushLocalFrame(64) == 0) {
            for (uint32_t i = 0; i < iCount; ++i) {
                const auto& it = pkt.items[i];
                if (!std::isfinite(it.x) || !std::isfinite(it.y)) continue;
                SanitizeString(it.label, sizeof(it.label), safeBuf1, sizeof(safeBuf1), "Item");
                jstring jlbl = GetInternedJString(env, safeBuf1);
                if (jlbl) {
                    env->CallVoidMethod(espView, gJni.drawItem, canvas, jlbl,
                                        static_cast<jint>(it.itemId), static_cast<jint>(it.category),
                                        it.dist, it.x, it.y);
                }
                if (env->ExceptionCheck()) env->ExceptionClear();
            }
            env->PopLocalFrame(nullptr);
        }
    }

    // 4. Players + 360-Degree Off-Screen Alert + 2D Mini-Radar coords
    if (pCount > 0 && env->PushLocalFrame(64) == 0) {
        jfloatArray jBoneX = gJni.boneXGlobal;
        jfloatArray jBoneY = gJni.boneYGlobal;
        float marginX = screenW * 0.12f;
        float marginY = screenH * 0.12f;

        for (uint32_t i = 0; i < pCount; ++i) {
            const auto& p = pkt.players[i];
            if (!std::isfinite(p.x) || !std::isfinite(p.y) || !std::isfinite(p.h)) continue;
            float rx = std::isfinite(p.radarX) ? p.radarX : 0.0f;
            float ry = std::isfinite(p.radarY) ? p.radarY : 0.0f;

            bool bodyOffScreen = (p.isBehind != 0) ||
                                 (p.x < -marginX) || (p.x > screenW + marginX) ||
                                 (p.y + p.h < -marginY) || (p.y > screenH + marginY);
            bool hasOnScreenLead = (p.isBehind == 0) &&
                                   std::isfinite(p.leadX) && std::isfinite(p.leadY) &&
                                   (p.leadX > 1.0f || p.leadY > 1.0f) &&
                                   (p.leadX >= -marginX && p.leadX <= screenW + marginX &&
                                    p.leadY >= -marginY && p.leadY <= screenH + marginY);
            bool isDaemonLocked = (p.isBehind == 0) && ((p.boneMask & Proto::BONE_MASK_LOCKED) != 0);
            bool offScreen = bodyOffScreen && !hasOnScreenLead && !isDaemonLocked;

            if (offScreen) {
                if (gJni.drawAlert360) {
                    env->CallVoidMethod(
                        espView, gJni.drawAlert360, canvas,
                        p.x, p.y, p.dist,
                        p.isBot ? JNI_TRUE : JNI_FALSE,
                        p.isBehind ? JNI_TRUE : JNI_FALSE,
                        rx, ry);
                    if (env->ExceptionCheck()) env->ExceptionClear();
                }
                continue;
            }

            if (!gJni.drawPlayer || p.h <= 2.0f) continue;

            uint32_t rawBones = p.hasBones ? (p.boneMask & 0x3FFFFu) : 0u;
            if (jBoneX && jBoneY && rawBones != 0) {
                env->SetFloatArrayRegion(jBoneX, 0, Proto::BONE_COUNT, p.boneX);
                env->SetFloatArrayRegion(jBoneY, 0, Proto::BONE_COUNT, p.boneY);
            }
            bool plVis = ((p.isVisible & Proto::VIS_BIT_LOS) != 0);
            bool plAimAtMe = ((p.isVisible & Proto::VIS_BIT_AIMING_AT_YOU) != 0);
            jint packedMask = static_cast<jint>(rawBones | (p.boneMask & Proto::BONE_MASK_LOCKED)) |
                              (plAimAtMe ? static_cast<jint>(Proto::BONE_MASK_AIMING_AT_YOU) : 0);
            SanitizeString(p.name, sizeof(p.name), safeBuf1, sizeof(safeBuf1), "");
            SanitizeString(p.weapon, sizeof(p.weapon), safeBuf2, sizeof(safeBuf2), "");
            jstring jName = GetInternedJString(env, safeBuf1);
            jstring jWpn = GetInternedJString(env, safeBuf2);
            if (jName && jWpn) {
                env->CallVoidMethod(
                    espView, gJni.drawPlayer, canvas,
                    p.x, p.y, p.h, p.health, p.dist,
                    static_cast<jint>(p.team),
                    p.isBot ? JNI_TRUE : JNI_FALSE,
                    p.isKnocked ? JNI_TRUE : JNI_FALSE,
                    static_cast<jint>(p.pose),
                    jName, jWpn,
                    jBoneX, jBoneY,
                    packedMask,
                    static_cast<jint>(p.weaponAmmo),
                    plVis ? JNI_TRUE : JNI_FALSE,
                    std::isfinite(p.leadX) ? p.leadX : 0.0f,
                    std::isfinite(p.leadY) ? p.leadY : 0.0f,
                    rx, ry);
            }
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
        env->PopLocalFrame(nullptr);
    }
}

void StartReceiverLocked() {
    if (gRunning.load()) {
        // Re-connect cleanly if socket name changed while already running
        int fd = gSockFd.exchange(-1);
        if (fd >= 0) {
            shutdown(fd, SHUT_RDWR);
            close(fd);
        }
        return;
    }
    if (gRecvThread.joinable()) {
        gRecvThread.join();
    }
    gRunning.store(true);
    gRecvThread = std::thread(ReceiverLoop);
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_main_Overlay_getReadyWithSocket(JNIEnv* env, jclass, jint /*typeofgame*/, jstring jSockName) {
    if (!IsNativeAuthValid()) return JNI_FALSE;
    if (jSockName) {
        const char* s = env->GetStringUTFChars(jSockName, nullptr);
        if (s && s[0] != '\0') {
            std::lock_guard<std::mutex> lk(gSockNameMutex);
            gSocketName = s;
        }
        if (s) env->ReleaseStringUTFChars(jSockName, s);
    }
    std::lock_guard<std::mutex> lk(gLifecycleMutex);
    StartReceiverLocked();
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_main_Overlay_getReady(JNIEnv*, jclass, jint /*typeofgame*/) {
    if (!IsNativeAuthValid()) return JNI_FALSE;
    std::lock_guard<std::mutex> lk(gLifecycleMutex);
    StartReceiverLocked();
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_main_Overlay_getConnectionStatus(JNIEnv*, jclass) {
    return static_cast<jint>(gConnStatus.load());
}

JNIEXPORT jlong JNICALL
Java_com_main_Overlay_getFrameSeq(JNIEnv*, jclass) {
    return static_cast<jlong>(gFrameSeq.load(std::memory_order_acquire));
}

JNIEXPORT void JNICALL
Java_com_main_Overlay_setDisplayRotation(JNIEnv*, jclass, jint rot) {
    int r = (rot >= 0 && rot <= 3) ? rot : 255;
    if (gSettings.displayRot.exchange(r) != r) {
        NotifySettingsChanged();
    }
}

JNIEXPORT void JNICALL
Java_com_main_Overlay_Close(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lk(gLifecycleMutex);
    gRunning.store(false);
    int fd = gSockFd.exchange(-1);
    if (fd >= 0) {
        shutdown(fd, SHUT_RDWR);
        close(fd);
    }
    if (gRecvThread.joinable()) {
        gRecvThread.join();
    }
    gHasFrame.store(false);
    gConnStatus.store(-1);
}

JNIEXPORT void JNICALL
Java_com_main_Overlay_DrawOn(JNIEnv* env, jclass, jobject espView, jobject canvas) {
    if (!espView || !canvas) return;
    DrawESP(env, espView, canvas);
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_SettingValue(JNIEnv*, jclass, jint code, jboolean value) {
    bool v = (value == JNI_TRUE);
    switch (code) {
        case 1: gSettings.espLine.store(v); break;
        case 2: gSettings.espBox.store(v); break;
        case 3: gSettings.espSkeleton.store(v); break;
        case 4: gSettings.espHealth.store(v); break;
        case 5: gSettings.espName.store(v); break;
        case 6: gSettings.espDistance.store(v); break;
        case 7: gSettings.espWeapon.store(v); break;
        case 8: gSettings.espVehicle.store(v); NotifySettingsChanged(); break;
        case 9: gSettings.espItems.store(v); NotifySettingsChanged(); break;
        case 10: gSettings.espGrenadeWarning.store(v); break;
        case 11: gSettings.espEnemyCount.store(v); break;
        case 12: gSettings.espFovCircle.store(v); NotifySettingsChanged(); break;
        case 13: gSettings.espAlert360.store(v); break;
        case 14: gSettings.fightMode.store(v); NotifySettingsChanged(); break;
        case 15: gSettings.antiFlickerHold.store(true); NotifySettingsChanged(); break;
        case 16: gSettings.smoothTracking.store(true); NotifySettingsChanged(); break;
        case 17: gSettings.aimSkipSmoke.store(v); NotifySettingsChanged(); break;
        case 18: gSettings.perWeaponRecoil.store(v); NotifySettingsChanged(); break;
        case 19: gSettings.hideOpenedCrates.store(v); NotifySettingsChanged(); break;
        case 20: gSettings.hideLowLevelLoot.store(v); NotifySettingsChanged(); break;
        case 21: gSettings.webRadarEnabled.store(false); NotifySettingsChanged(); break;
        case 22: gSettings.aimVisibleOnly.store(v); NotifySettingsChanged(); break;
        default: break;
    }
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_SettingMemory(JNIEnv*, jclass, jint /*code*/, jboolean /*value*/) {
    // Intentionally read-only: no live game memory writes performed.
}

JNIEXPORT void JNICALL
Java_com_main_FloatAimbot_AimbotPOV(JNIEnv*, jclass, jint fov) {
    gSettings.aimbotFov.store(fov);
    NotifySettingsChanged();
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_Range(JNIEnv*, jclass, jint range) {
    gSettings.aimRange.store(range);
    NotifySettingsChanged();
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_Target(JNIEnv*, jclass, jint target) {
    gSettings.aimTarget.store(target);
    NotifySettingsChanged();
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_AimWhen(JNIEnv*, jclass, jint when) {
    gSettings.aimWhen.store(when);
    NotifySettingsChanged();
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_AimBy(JNIEnv*, jclass, jint by) {
    gSettings.aimBy.store(by);
    NotifySettingsChanged();
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_SetTouchAimEnabled(JNIEnv*, jclass, jboolean enabled) {
    gSettings.touchAimEnabled.store(enabled == JNI_TRUE);
    NotifySettingsChanged();
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_SetAimFilters(JNIEnv*, jclass, jboolean ignoreKnocked,
                                      jboolean ignoreBots, jboolean useLead, jint smoothness) {
    gSettings.aimIgnoreKnocked.store(ignoreKnocked == JNI_TRUE);
    gSettings.aimIgnoreBots.store(ignoreBots == JNI_TRUE);
    gSettings.aimUseLead.store(useLead == JNI_TRUE);
    gSettings.aimSmoothness.store(std::clamp(static_cast<int>(smoothness), 1, 20));
    NotifySettingsChanged();
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_SetTouchCalibration(JNIEnv*, jclass,
                                            jfloat scaleX, jfloat scaleY,
                                            jfloat anchorX, jfloat anchorY,
                                            jfloat dragRadius, jfloat recoilComp,
                                            jfloat deadzone, jint rotMode, jint axisFlags) {
    if (std::isfinite(scaleX)) gSettings.touchSensX.store(std::clamp(scaleX, 0.10f, 5.0f));
    if (std::isfinite(scaleY)) gSettings.touchSensY.store(std::clamp(scaleY, 0.10f, 5.0f));
    if (std::isfinite(anchorX)) gSettings.touchAnchorX.store(std::clamp(anchorX, 0.12f, 0.92f));
    if (std::isfinite(anchorY)) gSettings.touchAnchorY.store(std::clamp(anchorY, 0.15f, 0.88f));
    if (std::isfinite(dragRadius)) gSettings.touchDragRadius.store(std::clamp(dragRadius, 50.0f, 280.0f));
    if (std::isfinite(recoilComp)) gSettings.touchRecoilComp.store(std::clamp(recoilComp, 0.0f, 30.0f));
    if (std::isfinite(deadzone)) gSettings.touchDeadzone.store(std::clamp(deadzone, 0.0f, 15.0f));
    gSettings.touchRotMode.store(std::clamp(static_cast<int>(rotMode), 0, 4));
    gSettings.touchAxisFlags.store(static_cast<int>(axisFlags) & 0x0F);
    NotifySettingsChanged();
}

JNIEXPORT jint JNICALL
Java_com_main_FloatLogo_TriggerTouchCalib(JNIEnv*, jclass, jint cmd) {
    uint32_t seq = gSettings.touchCalibSeq.fetch_add(1u) + 1u;
    gSettings.touchCalibCmd.store(static_cast<int>(cmd) & 0xFF);
    NotifySettingsChanged();
    return static_cast<jint>(seq);
}

JNIEXPORT jfloatArray JNICALL
Java_com_main_FloatLogo_GetTouchTelemetry(JNIEnv* env, jclass) {
    Proto::TouchTelemetry tel{};
    {
        std::lock_guard<std::mutex> tlk(gTouchTelMutex);
        tel = gTouchTel;
    }
    jfloat out[11] = {
        static_cast<jfloat>(tel.calibState),
        static_cast<jfloat>(tel.touchReady),
        static_cast<jfloat>(tel.backendType),
        static_cast<jfloat>(tel.detectedAxisFlags),
        static_cast<jfloat>(tel.calibSeqAck),
        std::isfinite(tel.calibScaleX) ? tel.calibScaleX : 1.0f,
        std::isfinite(tel.calibScaleY) ? tel.calibScaleY : 1.0f,
        std::isfinite(tel.degPerPxX)   ? tel.degPerPxX   : 0.0f,
        std::isfinite(tel.degPerPxY)   ? tel.degPerPxY   : 0.0f,
        static_cast<jfloat>(tel.panelMaxX),
        static_cast<jfloat>(tel.panelMaxY)
    };
    jfloatArray arr = env->NewFloatArray(11);
    if (arr) {
        env->SetFloatArrayRegion(arr, 0, 11, out);
    }
    return arr;
}

JNIEXPORT jboolean JNICALL
Java_com_main_AuthManager_nativeVerifyToken(JNIEnv* env, jclass, jstring jToken, jstring jDeviceId) {
    if (!jToken || !jDeviceId) return JNI_FALSE;
    const char* tStr = env->GetStringUTFChars(jToken, nullptr);
    const char* dStr = env->GetStringUTFChars(jDeviceId, nullptr);
    std::string tok = tStr ? tStr : "";
    std::string dev = dStr ? dStr : "";
    if (tStr) env->ReleaseStringUTFChars(jToken, tStr);
    if (dStr) env->ReleaseStringUTFChars(jDeviceId, dStr);

    AuthCrypto::VerifiedSession sess{};
    if (!AuthCrypto::VerifySignedToken(tok, dev, sess)) {
        gAuthVerified.store(false);
        gAuthMonoDeadline.store(0);
        return JNI_FALSE;
    }

    std::lock_guard<std::mutex> lk(gAuthMutex);
    gAuthToken = tok;
    gAuthDeviceId = dev;
    gAuthMonoDeadline.store(AuthCrypto::MonotonicNowSec() + sess.remainingSec);
    gAuthVerified.store(true);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_main_AuthManager_nativeIsAuthorized(JNIEnv*, jclass) {
    return IsNativeAuthValid() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_main_AuthManager_nativeClearAuth(JNIEnv*, jclass) {
    gAuthVerified.store(false);
    gAuthMonoDeadline.store(0);
    {
        std::lock_guard<std::mutex> lk(gAuthMutex);
        gAuthToken.clear();
        gAuthDeviceId.clear();
    }
    int fd = gSockFd.exchange(-1);
    if (fd >= 0) {
        shutdown(fd, SHUT_RDWR);
        close(fd);
    }
    gHasFrame.store(false);
}

JNIEXPORT jstring JNICALL
Java_com_main_AuthManager_nativeGetAuthUrl(JNIEnv* env, jclass) {
    std::string url = AuthConfig::GetAuthBaseUrl();
    return env->NewStringUTF(url.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_versionCheckURL(JNIEnv* env, jclass) {
    std::string url = AuthConfig::GetVersionCheckUrl();
    return env->NewStringUTF(url.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_downloadlink(JNIEnv* env, jclass) {
    std::string url = AuthConfig::GetReleasePageUrl();
    return env->NewStringUTF(url.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_daemonBaseURL(JNIEnv* env, jclass) {
    std::string url = AuthConfig::GetVersionedDaemonBaseUrl();
    return env->NewStringUTF(url.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_telegram(JNIEnv* env, jclass) {
    std::string url = AuthConfig::GetTelegramUrl();
    return env->NewStringUTF(url.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_website(JNIEnv* env, jclass) {
    std::string url = AuthConfig::GetWebsiteUrl();
    return env->NewStringUTF(url.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_updateManifestUrl(JNIEnv* env, jclass) {
    std::string url = AuthConfig::GetUpdateManifestUrl();
    return env->NewStringUTF(url.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_apkDownloadUrl(JNIEnv* env, jclass) {
    std::string url = AuthConfig::GetApkDownloadUrl();
    return env->NewStringUTF(url.c_str());
}

} // extern "C"
