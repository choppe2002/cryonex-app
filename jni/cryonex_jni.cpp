// CryonexApp/jni/cryonex_jni.cpp — JNI bridge (randomized Unix socket, Omega ClientRequest sync, 360 Alert)
#include <jni.h>
#include <android/log.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>

#include "../daemon/Protocol.h"

#ifdef CRYONEX_DEBUG_LOG
#define LOG_TAG "CryonexJNI"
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

    // UI/overlay state only (no live memory-write or input injection)
    std::atomic<int> aimbotFov{120};
    std::atomic<int> aimRange{150};
    std::atomic<int> aimTarget{0};
    std::atomic<int> aimWhen{0};
    std::atomic<int> aimBy{0};
};

EspSettings gSettings;

std::mutex gSockNameMutex;
std::string gSocketName{Proto::UNIX_SOCKET_NAME};

std::mutex gFrameMutex;
Proto::FramePacket gLatestFrame{};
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
    req.mode = 1;
    req.options.aimbotMode = gSettings.aimTarget.load();
    req.options.openState = gSettings.espFovCircle.load() ? 0 : -1;
    req.options.aimingState = gSettings.aimWhen.load();
    req.options.priority = gSettings.aimBy.load();
    req.options.aimingRange = gSettings.aimbotFov.load();
    req.screenWidth = screenW;
    req.screenHeight = screenH;
    (void)send(fd, &req, sizeof(req), MSG_NOSIGNAL | MSG_DONTWAIT);
}

int ConnectUnixDaemon() {
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) return -1;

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
    Proto::FramePacket tmp{};
    int emptyHold = 0;

    while (gRunning.load()) {
        int fd = ConnectUnixDaemon();
        if (fd < 0) {
            gConnStatus.store(-1);
            usleep(200000);
            continue;
        }
        gSockFd.store(fd);
        LOGI("Connected to abstract Unix domain socket");

        int sw = gLastScreenW.load();
        int sh = gLastScreenH.load();
        if (sw > 0 && sh > 0) {
            SendClientRequest(fd, sw, sh);
        }

        while (gRunning.load()) {
            if (!RecvAll(fd, &tmp, sizeof(tmp))) {
                break;
            }
            if (tmp.magic != Proto::MAGIC) {
                continue;
            }

            {
                std::lock_guard<std::mutex> lk(gFrameMutex);
                // Anti-flicker hold: survive transient STATUS_VMATRIX_INVALID or brief 0-player spikes
                if (tmp.status != Proto::STATUS_OK && gHasFrame.load() &&
                    gLatestFrame.status == Proto::STATUS_OK && emptyHold < 16) {
                    emptyHold++;
                } else if (tmp.status == Proto::STATUS_OK && tmp.playerCount == 0 &&
                    gHasFrame.load() && gLatestFrame.playerCount > 0 && emptyHold < 18) {
                    emptyHold++;
                    gLatestFrame.vehicleCount = tmp.vehicleCount;
                    memcpy(gLatestFrame.vehicles, tmp.vehicles, sizeof(tmp.vehicles));
                    gLatestFrame.itemCount = tmp.itemCount;
                    memcpy(gLatestFrame.items, tmp.items, sizeof(tmp.items));
                    gLatestFrame.grenadeCount = tmp.grenadeCount;
                    memcpy(gLatestFrame.grenades, tmp.grenades, sizeof(tmp.grenades));
                } else {
                    emptyHold = 0;
                    gLatestFrame = tmp;
                    gHasFrame.store(true);
                    gConnStatus.store(static_cast<int>(tmp.status));
                }
            }
        }

        int oldFd = gSockFd.exchange(-1);
        if (oldFd >= 0) close(oldFd);
        gHasFrame.store(false);
        gConnStatus.store(-1);
        emptyHold = 0;
        usleep(150000);
    }
}

struct CachedMethods {
    jmethodID drawHud{nullptr};
    jmethodID drawPlayer{nullptr};
    jmethodID drawAlert360{nullptr};
    jmethodID drawVehicle{nullptr};
    jmethodID drawItem{nullptr};
    jmethodID drawGrenade{nullptr};
    jmethodID drawCircle{nullptr};
    jmethodID getWidth{nullptr};
    jmethodID getHeight{nullptr};
    bool initialized{false};
};

CachedMethods gMethods;

void EnsureMethods(JNIEnv* env, jobject espView) {
    if (gMethods.initialized) return;
    jclass cls = env->GetObjectClass(espView);
    if (!cls) return;
    gMethods.drawHud = env->GetMethodID(cls, "DrawHud", "(Landroid/graphics/Canvas;III)V");
    gMethods.drawPlayer = env->GetMethodID(
        cls, "DrawPlayer",
        "(Landroid/graphics/Canvas;FFFFFIZZILjava/lang/String;Ljava/lang/String;[F[FII)V");
    gMethods.drawAlert360 = env->GetMethodID(
        cls, "DrawAlert360",
        "(Landroid/graphics/Canvas;FFFZZ)V");
    gMethods.drawVehicle = env->GetMethodID(
        cls, "DrawVehicle",
        "(Landroid/graphics/Canvas;Ljava/lang/String;FFFFFII)V");
    gMethods.drawItem = env->GetMethodID(
        cls, "DrawItem",
        "(Landroid/graphics/Canvas;Ljava/lang/String;IIFFF)V");
    gMethods.drawGrenade = env->GetMethodID(
        cls, "DrawGrenade",
        "(Landroid/graphics/Canvas;Ljava/lang/String;FFF)V");
    gMethods.drawCircle = env->GetMethodID(
        cls, "DrawCircle",
        "(Landroid/graphics/Canvas;IIIIFFFF)V");
    gMethods.getWidth = env->GetMethodID(cls, "getWidth", "()I");
    gMethods.getHeight = env->GetMethodID(cls, "getHeight", "()I");
    env->DeleteLocalRef(cls);
    gMethods.initialized = true;
}

void DrawESP(JNIEnv* env, jobject espView, jobject canvas) {
    EnsureMethods(env, espView);
    int screenW = gMethods.getWidth ? env->CallIntMethod(espView, gMethods.getWidth) : 0;
    int screenH = gMethods.getHeight ? env->CallIntMethod(espView, gMethods.getHeight) : 0;
    if (screenW <= 0 || screenH <= 0) return;

    if (screenW != gLastScreenW.load() || screenH != gLastScreenH.load()) {
        gLastScreenW.store(screenW);
        gLastScreenH.store(screenH);
        int fd = gSockFd.load();
        if (fd >= 0) SendClientRequest(fd, screenW, screenH);
    }

    if (gSettings.espFovCircle.load() && gMethods.drawCircle) {
        float fov = static_cast<float>(gSettings.aimbotFov.load());
        if (fov >= 20.0f && fov <= 600.0f) {
            env->CallVoidMethod(espView, gMethods.drawCircle, canvas,
                                200, 56, 189, 248, 2.2f,
                                screenW * 0.5f, screenH * 0.5f, fov);
        }
    }

    Proto::FramePacket pkt{};
    bool hasFrame = false;
    int connSt = gConnStatus.load();
    {
        std::lock_guard<std::mutex> lk(gFrameMutex);
        if (gHasFrame.load()) {
            pkt = gLatestFrame;
            hasFrame = true;
        }
    }

    if (!hasFrame || pkt.status != Proto::STATUS_OK) {
        if (gMethods.drawHud) {
            env->CallVoidMethod(espView, gMethods.drawHud, canvas, connSt, 0, 0);
        }
        return;
    }

    // Count ALL nearby 360-degree enemies (front + behind camera) so HUD never drops when turning!
    uint32_t pCount = pkt.playerCount <= Proto::MAX_PLAYERS ? pkt.playerCount : Proto::MAX_PLAYERS;
    int realPlayers = 0;
    int botPlayers = 0;
    for (uint32_t i = 0; i < pCount; ++i) {
        if (pkt.players[i].isBot) botPlayers++;
        else realPlayers++;
    }

    if (gMethods.drawHud) {
        env->CallVoidMethod(espView, gMethods.drawHud, canvas, 0, realPlayers, botPlayers);
    }

    // 1. Grenades (always active even in Fight Mode)
    if (gSettings.espGrenadeWarning.load() && gMethods.drawGrenade) {
        uint32_t gCount = pkt.grenadeCount <= Proto::MAX_GRENADES ? pkt.grenadeCount : Proto::MAX_GRENADES;
        for (uint32_t i = 0; i < gCount; ++i) {
            const auto& gr = pkt.grenades[i];
            if (!std::isfinite(gr.x) || !std::isfinite(gr.y)) continue;
            float gx = gr.x;
            float gy = gr.y;
            if (gr.isBehind) {
                gx = screenW * 0.5f;
                gy = screenH * 0.16f + static_cast<float>(i) * 28.0f;
            }
            jstring jlbl = env->NewStringUTF(gr.label[0] ? gr.label : "GRENADE");
            env->CallVoidMethod(espView, gMethods.drawGrenade, canvas, jlbl, gr.dist, gx, gy);
            env->DeleteLocalRef(jlbl);
        }
    }

    bool fightMode = gSettings.fightMode.load();

    // 2. Vehicles (hidden when Fight Mode is active)
    if (!fightMode && gSettings.espVehicle.load() && gMethods.drawVehicle) {
        uint32_t vCount = pkt.vehicleCount <= Proto::MAX_VEHICLES ? pkt.vehicleCount : Proto::MAX_VEHICLES;
        for (uint32_t i = 0; i < vCount; ++i) {
            const auto& v = pkt.vehicles[i];
            if (!std::isfinite(v.x) || !std::isfinite(v.y)) continue;
            jstring jlbl = env->NewStringUTF(v.label[0] ? v.label : "Vehicle");
            env->CallVoidMethod(espView, gMethods.drawVehicle, canvas, jlbl,
                                v.dist, v.x, v.y, v.hp, v.fuel,
                                static_cast<jint>(v.passengers), static_cast<jint>(v.maxSeats));
            env->DeleteLocalRef(jlbl);
        }
    }

    // 3. Loot Items (hidden when Fight Mode is active)
    if (!fightMode && gSettings.espItems.load() && gMethods.drawItem) {
        uint32_t iCount = pkt.itemCount <= Proto::MAX_ITEMS ? pkt.itemCount : Proto::MAX_ITEMS;
        for (uint32_t i = 0; i < iCount; ++i) {
            const auto& it = pkt.items[i];
            if (!std::isfinite(it.x) || !std::isfinite(it.y)) continue;
            jstring jlbl = env->NewStringUTF(it.label[0] ? it.label : "Item");
            env->CallVoidMethod(espView, gMethods.drawItem, canvas, jlbl,
                                static_cast<jint>(it.itemId), static_cast<jint>(it.category),
                                it.dist, it.x, it.y);
            env->DeleteLocalRef(jlbl);
        }
    }

    // 4. Players + Omega 360-Degree Off-Screen Alert
    if (pCount > 0) {
        jfloatArray jBoneX = gMethods.drawPlayer ? env->NewFloatArray(Proto::BONE_COUNT) : nullptr;
        jfloatArray jBoneY = gMethods.drawPlayer ? env->NewFloatArray(Proto::BONE_COUNT) : nullptr;
        float marginX = screenW * 0.08f;

        for (uint32_t i = 0; i < pCount; ++i) {
            const auto& p = pkt.players[i];
            if (!std::isfinite(p.x) || !std::isfinite(p.y) || !std::isfinite(p.h)) continue;

            bool offScreen = (p.isBehind != 0) ||
                             (p.x < -marginX) || (p.x > screenW + marginX) ||
                             (p.y + p.h < -40.0f) || (p.y > screenH + 40.0f);

            if (offScreen) {
                if (gSettings.espAlert360.load() && gMethods.drawAlert360) {
                    env->CallVoidMethod(
                        espView, gMethods.drawAlert360, canvas,
                        p.x, p.y, p.dist,
                        p.isBot ? JNI_TRUE : JNI_FALSE,
                        p.isBehind ? JNI_TRUE : JNI_FALSE);
                }
                continue;
            }

            if (!gMethods.drawPlayer || p.h <= 2.0f) continue;

            if (jBoneX && jBoneY && p.hasBones && p.boneMask != 0) {
                env->SetFloatArrayRegion(jBoneX, 0, Proto::BONE_COUNT, p.boneX);
                env->SetFloatArrayRegion(jBoneY, 0, Proto::BONE_COUNT, p.boneY);
            }
            jstring jName = env->NewStringUTF(p.name);
            jstring jWpn = env->NewStringUTF(p.weapon);
            env->CallVoidMethod(
                espView, gMethods.drawPlayer, canvas,
                p.x, p.y, p.h, p.health, p.dist,
                static_cast<jint>(p.team),
                p.isBot ? JNI_TRUE : JNI_FALSE,
                p.isKnocked ? JNI_TRUE : JNI_FALSE,
                static_cast<jint>(p.pose),
                jName, jWpn,
                jBoneX, jBoneY,
                static_cast<jint>(p.hasBones ? p.boneMask : 0),
                static_cast<jint>(p.weaponAmmo));
            env->DeleteLocalRef(jName);
            env->DeleteLocalRef(jWpn);
        }
        if (jBoneX) env->DeleteLocalRef(jBoneX);
        if (jBoneY) env->DeleteLocalRef(jBoneY);
    }
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_main_Overlay_getReadyWithSocket(JNIEnv* env, jclass, jint /*typeofgame*/, jstring jSockName) {
    if (jSockName) {
        const char* s = env->GetStringUTFChars(jSockName, nullptr);
        if (s && s[0] != '\0') {
            std::lock_guard<std::mutex> lk(gSockNameMutex);
            gSocketName = s;
        }
        if (s) env->ReleaseStringUTFChars(jSockName, s);
    }
    if (gRunning.exchange(true)) {
        return JNI_TRUE;
    }
    gRecvThread = std::thread(ReceiverLoop);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_main_Overlay_getReady(JNIEnv*, jclass, jint /*typeofgame*/) {
    if (gRunning.exchange(true)) {
        return JNI_TRUE;
    }
    gRecvThread = std::thread(ReceiverLoop);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_main_Overlay_Close(JNIEnv*, jclass) {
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
        case 8: gSettings.espVehicle.store(v); break;
        case 9: gSettings.espItems.store(v); break;
        case 10: gSettings.espGrenadeWarning.store(v); break;
        case 11: gSettings.espEnemyCount.store(v); break;
        case 12: gSettings.espFovCircle.store(v); break;
        case 13: gSettings.espAlert360.store(v); break;
        case 14: gSettings.fightMode.store(v); break;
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
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_Range(JNIEnv*, jclass, jint range) {
    gSettings.aimRange.store(range);
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_Target(JNIEnv*, jclass, jint target) {
    gSettings.aimTarget.store(target);
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_AimWhen(JNIEnv*, jclass, jint when) {
    gSettings.aimWhen.store(when);
}

JNIEXPORT void JNICALL
Java_com_main_FloatLogo_AimBy(JNIEnv*, jclass, jint by) {
    gSettings.aimBy.store(by);
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_versionCheckURL(JNIEnv* env, jclass) {
    return env->NewStringUTF("https://raw.githubusercontent.com/choppe2002/cryonex-app/main/version.json");
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_downloadlink(JNIEnv* env, jclass) {
    return env->NewStringUTF("https://github.com/choppe2002/cryonex-app/releases/latest");
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_daemonBaseURL(JNIEnv* env, jclass) {
    return env->NewStringUTF("https://github.com/choppe2002/cryonex-app/releases/latest/download/");
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_telegram(JNIEnv* env, jclass) {
    return env->NewStringUTF("https://t.me/CryonexPubg");
}

JNIEXPORT jstring JNICALL
Java_com_main_SplashActivity_website(JNIEnv* env, jclass) {
    return env->NewStringUTF("https://github.com/choppe2002/cryonex-app");
}

} // extern "C"
