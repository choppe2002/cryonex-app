// CryonexApp/daemon/TouchAim.h — Universal EVIOCGRAB Multi-Touch Proxy + Angle-Based Closed-Loop Calibrator
#pragma once

#include "Math.h"
#include "Protocol.h"

#include <dirent.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <poll.h>
#include <sys/ioctl.h>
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
#include <vector>

/**
 * Universal Android Multi-Touch Injection Engine:
 *  - Primary Backend (BACKEND_UINPUT = 1): Opens the real hardware touchscreen with EVIOCGRAB,
 *    clones its exact ABS_MT ranges into a single virtual uinput device, and runs a low-latency
 *    multiplexer thread forwarding physical fingers (slots 0..8) alongside the virtual aim finger
 *    (slot 9) under ONE InputDevice ID and unified BTN_TOUCH state.
 *    Result: zero ACTION_CANCEL on automatic weapons, full simultaneous manual camera/movement,
 *    and universal compatibility across MT-B and MT-A Android panels & emulators.
 *  - Fallback Backend (BACKEND_EVDEV = 2): Direct evdev injection if /dev/uinput is unavailable.
 */
class TouchAim {
public:
    static constexpr uint8_t BACKEND_NONE   = 0;
    static constexpr uint8_t BACKEND_UINPUT = 1;
    static constexpr uint8_t BACKEND_EVDEV  = 2;

    static constexpr int32_t kVirtSlot      = 9;
    static constexpr float   kBasePxPerDeg  = 2.5f;

    ~TouchAim() { Close(); }

    void ProbePanelOnce() {
        if (mPanelProbed) return;
        mPanelProbed = true;
        ProbeRealTouchDevice();
    }

    bool EnsureInit(float screenW, float screenH) {
        ProbePanelOnce();
        if (mBackend != BACKEND_NONE) {
            return true;
        }
        if (InitUinputProxy(screenW, screenH)) return true;
        if (InitEvdevFallback()) return true;
        return false;
    }

    bool IsOpen() const {
        return mBackend != BACKEND_NONE;
    }

    void Close() {
        Release();
        mHasPrevErr = false;

        if (mProxyRunning.exchange(false)) {
            if (mProxyThread.joinable()) {
                mProxyThread.join();
            }
        }

        if (mBackend == BACKEND_UINPUT) {
            {
                std::lock_guard<std::mutex> lk(mEmitMtx);
                // Cleanly lift any active slots before destroying virtual device
                for (int i = 0; i < kVirtSlot; ++i) {
                    if (mPhysTrackId[i] >= 0) {
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, i);
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                        mPhysTrackId[i] = -1;
                    }
                }
                if (mVirtDown) {
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, kVirtSlot);
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                    mVirtDown = false;
                }
                if (mLastBtnTouch) {
                    EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, 0);
                    EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, 0);
                    mLastBtnTouch = false;
                }
                EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
                mLastEmittedSlot = -1;
            }

            if (mRealFd >= 0) {
                (void)ioctl(mRealFd, EVIOCGRAB, 0);
                close(mRealFd);
                mRealFd = -1;
            }
            if (mUinputFd >= 0) {
                (void)ioctl(mUinputFd, UI_DEV_DESTROY);
                close(mUinputFd);
                mUinputFd = -1;
            }
        } else if (mBackend == BACKEND_EVDEV) {
            if (mRealFd >= 0) {
                close(mRealFd);
                mRealFd = -1;
            }
        }

        mBackend = BACKEND_NONE;
        mWarmupTicks = 0;
        mReanchorPauseTicks = 0;
    }

    void Release() {
        mHasPrevErr = false;
        std::lock_guard<std::mutex> lk(mEmitMtx);
        if (!mVirtDown) return;

        if (mBackend == BACKEND_UINPUT && mUinputFd >= 0) {
            if (mLastEmittedSlot != kVirtSlot) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, kVirtSlot);
                mLastEmittedSlot = kVirtSlot;
            }
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
            mVirtDown = false;

            if (CountPhysActiveLocked() == 0 && mLastBtnTouch) {
                EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, 0);
                EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, 0);
                mLastBtnTouch = false;
            }
            EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV && mRealFd >= 0) {
            EmitRaw(mRealFd, EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
            EmitRaw(mRealFd, EV_SYN, SYN_REPORT, 0);
            mVirtDown = false;
        } else {
            mVirtDown = false;
        }
    }

    bool IsCalibrating() const {
        return mCalibState == Proto::CALIB_WAIT_CAM ||
               mCalibState == Proto::CALIB_SWIPE_X ||
               mCalibState == Proto::CALIB_SWIPE_Y ||
               mCalibState == Proto::CALIB_TESTING;
    }

    void HandleCalibCommand(uint8_t cmd, uint32_t seq, float screenW, float screenH) {
        if (seq == 0 || seq == mLastSeenSeq) return;
        mLastSeenSeq = seq;

        if (cmd == 2) {
            Release();
            mCalibState = Proto::CALIB_IDLE;
            mCalibSeqAck = seq;
            mCalibScaleX = 1.0f;
            mCalibScaleY = 1.0f;
            mDegPerPxX = 0.0f;
            mDegPerPxY = 0.0f;
            mDetectedAxisFlags = 0;
            return;
        }

        if (cmd == 1 || cmd == 3) {
            Release();
            mActiveSeq = seq;
            mCalibTick = 0;
            mStepSubTick = 0;
            mCalibAnchorInit = false;

            if (!EnsureInit(screenW, screenH)) {
                mCalibState = Proto::CALIB_ERR_NO_DEV;
                mCalibSeqAck = seq;
                return;
            }
            mCalibState = (cmd == 1) ? Proto::CALIB_WAIT_CAM : Proto::CALIB_TESTING;
        }
    }

    // Non-blocking frame-by-frame closed-loop camera-verified calibration & test swipe
    void TickCalibration(bool povValid, const MinimalViewInfo& pov, const ViewBasis& basis,
                         float screenW, float screenH, const Proto::TouchAimConfig& cfg) {
        if (!IsCalibrating()) return;
        if (screenW < 64.0f || screenH < 64.0f) return;

        if (mWarmupTicks > 0) {
            mWarmupTicks--;
            return;
        }

        float ax = std::clamp(cfg.anchorXNorm, 0.12f, 0.92f) * screenW;
        float ay = std::clamp(cfg.anchorYNorm, 0.15f, 0.88f) * screenH;
        ax = std::clamp(ax, 140.0f, std::max(141.0f, screenW - 140.0f));
        ay = std::clamp(ay, 120.0f, std::max(121.0f, screenH - 120.0f));

        // --- QUICK TEST SWIPE (cmd == 3): +64px right then -64px back ---
        if (mCalibState == Proto::CALIB_TESTING) {
            mCalibTick++;
            if (mCalibTick == 1) {
                TouchDownScreen(ax, ay, screenW, screenH, cfg.displayRot);
                return;
            }
            if (mCalibTick <= 9) {
                float sdx = 0.0f, sdy = 0.0f;
                ApplyAxisFlags(8.0f, 0.0f, cfg.axisFlags, sdx, sdy);
                MoveByScreenDelta(sdx, sdy, screenW, screenH, cfg.displayRot);
                return;
            }
            if (mCalibTick <= 13) return;
            if (mCalibTick <= 21) {
                float sdx = 0.0f, sdy = 0.0f;
                ApplyAxisFlags(-8.0f, 0.0f, cfg.axisFlags, sdx, sdy);
                MoveByScreenDelta(sdx, sdy, screenW, screenH, cfg.displayRot);
                return;
            }
            Release();
            mCalibState = Proto::CALIB_IDLE;
            mCalibSeqAck = mActiveSeq;
            return;
        }

        // --- AUTO-CALIBRATION requires live game camera POV ---
        if (!povValid || !basis.valid || basis.projScale <= 10.0f) {
            mCalibTick++;
            if (mCalibTick > 40) {
                Release();
                mCalibState = Proto::CALIB_ERR_NO_CAM;
                mCalibSeqAck = mActiveSeq;
            }
            return;
        }

        static constexpr float kSwipeXDist = 110.0f;
        static constexpr float kSwipeYDist = 90.0f;
        static constexpr int   kSwipeSteps = 10;

        if (mCalibState == Proto::CALIB_WAIT_CAM) {
            if (!mCalibAnchorInit) {
                mBasePitch = pov.rotation.x;
                mBaseYaw   = pov.rotation.y;
                mCalibFov  = std::clamp(pov.fov, 10.0f, 100.0f);
                TouchDownScreen(ax, ay, screenW, screenH, cfg.displayRot);
                mCalibAnchorInit = true;
                mStepSubTick = 0;
                return;
            }
            mStepSubTick++;
            if (mStepSubTick >= 4) {
                mBasePitch = pov.rotation.x;
                mBaseYaw   = pov.rotation.y;
                mCalibFov  = std::clamp(pov.fov, 10.0f, 100.0f);
                mStepSubTick = 0;
                mCalibState = Proto::CALIB_SWIPE_X;
            }
            return;
        }

        if (mCalibState == Proto::CALIB_SWIPE_X) {
            mStepSubTick++;
            if (mStepSubTick <= kSwipeSteps) {
                MoveByScreenDelta(kSwipeXDist / static_cast<float>(kSwipeSteps), 0.0f,
                                  screenW, screenH, cfg.displayRot);
                return;
            }
            if (mStepSubTick <= kSwipeSteps + 4) return;
            if (mStepSubTick == kSwipeSteps + 5) {
                mSwipeX_dYaw   = NormalizeDeg180(pov.rotation.y - mBaseYaw);
                mSwipeX_dPitch = NormalizeDeg180(pov.rotation.x - mBasePitch);
                Release();
                return;
            }
            if (mStepSubTick <= kSwipeSteps + 8) return;
            mBasePitch = pov.rotation.x;
            mBaseYaw   = pov.rotation.y;
            TouchDownScreen(ax, ay, screenW, screenH, cfg.displayRot);
            mStepSubTick = 0;
            mCalibState = Proto::CALIB_SWIPE_Y;
            return;
        }

        if (mCalibState == Proto::CALIB_SWIPE_Y) {
            mStepSubTick++;
            if (mStepSubTick <= 3) {
                mBasePitch = pov.rotation.x;
                mBaseYaw   = pov.rotation.y;
                return;
            }
            int moveIdx = mStepSubTick - 3;
            if (moveIdx <= kSwipeSteps) {
                MoveByScreenDelta(0.0f, kSwipeYDist / static_cast<float>(kSwipeSteps),
                                  screenW, screenH, cfg.displayRot);
                return;
            }
            if (moveIdx <= kSwipeSteps + 4) return;

            float swipeY_dYaw   = NormalizeDeg180(pov.rotation.y - mBaseYaw);
            float swipeY_dPitch = NormalizeDeg180(pov.rotation.x - mBasePitch);
            Release();

            float absXYaw   = std::fabs(mSwipeX_dYaw);
            float absXPitch = std::fabs(mSwipeX_dPitch);
            float absYYaw   = std::fabs(swipeY_dYaw);
            float absYPitch = std::fabs(swipeY_dPitch);

            float maxMotion = std::max(std::max(absXYaw, absXPitch), std::max(absYYaw, absYPitch));
            if (maxMotion < 0.75f) {
                mCalibState = Proto::CALIB_ERR_NO_MOVE;
                mCalibSeqAck = mActiveSeq;
                return;
            }

            bool swapped = (absXPitch > absXYaw * 1.4f) || (absYYaw > absYPitch * 1.4f);
            bool invX = false;
            bool invY = false;
            float degPerPxX = 0.0f;
            float degPerPxY = 0.0f;

            if (!swapped) {
                invX = (mSwipeX_dYaw < 0.0f);
                degPerPxX = (absXYaw >= 0.5f) ? (absXYaw / kSwipeXDist) : 0.0f;
                if (absYPitch >= 0.45f) {
                    invY = (swipeY_dPitch > 0.0f);
                    degPerPxY = absYPitch / kSwipeYDist;
                } else {
                    invY = false;
                    degPerPxY = degPerPxX;
                }
            } else {
                invX = (swipeY_dYaw < 0.0f);
                degPerPxX = (absYYaw >= 0.5f) ? (absYYaw / kSwipeYDist) : 0.0f;
                if (absXPitch >= 0.45f) {
                    invY = (mSwipeX_dPitch > 0.0f);
                    degPerPxY = absXPitch / kSwipeXDist;
                } else {
                    invY = false;
                    degPerPxY = degPerPxX;
                }
            }

            if (degPerPxX < 0.002f && degPerPxY < 0.002f) {
                mCalibState = Proto::CALIB_ERR_NO_MOVE;
                mCalibSeqAck = mActiveSeq;
                return;
            }
            if (degPerPxX < 0.002f) degPerPxX = degPerPxY;
            if (degPerPxY < 0.002f) degPerPxY = degPerPxX;

            // Convert measured deg/px into FOV-normalized gain relative to kBasePxPerDeg (2.5 px/deg @ 80 deg FOV)
            float fovFactor = ComputeFovGainFactor(mCalibFov);
            float measuredPxPerDegX = 1.0f / degPerPxX;
            float measuredPxPerDegY = 1.0f / degPerPxY;

            mDegPerPxX = degPerPxX;
            mDegPerPxY = degPerPxY;
            mCalibScaleX = std::clamp(measuredPxPerDegX / (kBasePxPerDeg * fovFactor), 0.10f, 5.0f);
            mCalibScaleY = std::clamp(measuredPxPerDegY / (kBasePxPerDeg * fovFactor), 0.10f, 5.0f);

            uint8_t flags = 0;
            if (swapped) flags |= Proto::AXIS_SWAP_XY;
            if (invX)    flags |= Proto::AXIS_INVERT_X;
            if (invY)    flags |= Proto::AXIS_INVERT_Y;
            mDetectedAxisFlags = flags;
            mCalibState = Proto::CALIB_DONE;
            mCalibSeqAck = mActiveSeq;
        }
    }

    // Angle-based closed-loop tracking step with FOV scope compensation & anti-overshoot damping
    void AimStep(float targetX, float targetY, float cx, float cy,
                 float screenW, float screenH, float povFov, float projScale,
                 const Proto::TouchAimConfig& cfg, bool isFiring) {
        if (IsCalibrating()) return;
        if (!EnsureInit(screenW, screenH)) return;
        if (mWarmupTicks > 0) {
            mWarmupTicks--;
            return;
        }
        if (screenW < 64.0f || screenH < 64.0f || projScale < 50.0f) return;

        if (mReanchorPauseTicks > 0) {
            mReanchorPauseTicks--;
            return;
        }

        float errX = targetX - cx;
        float errY = targetY - cy;
        float errDist = std::hypot(errX, errY);
        float deadzone = std::clamp(cfg.deadzonePx, 0.0f, 15.0f);
        float scaleX = std::clamp(cfg.sensScaleX, 0.10f, 5.0f);
        float scaleY = std::clamp(cfg.sensScaleY, 0.10f, 5.0f);
        float recoilY = (isFiring && cfg.recoilComp > 0.05f) ? (cfg.recoilComp * 0.35f * scaleY) : 0.0f;

        if (errDist <= deadzone && recoilY <= 0.01f) {
            mPrevErrX = errX;
            mPrevErrY = errY;
            mHasPrevErr = true;
            return;
        }

        // Convert screen offset into exact camera angular error (degrees)
        static constexpr float kRad2Deg = 180.0f / 3.14159265358979323846f;
        float errYawDeg   = std::atan2(errX, projScale) * kRad2Deg;
        float errPitchDeg = std::atan2(-errY, projScale) * kRad2Deg;

        // Effective touch pixels per degree (automatically adapts across Hipfire, Red Dot, 2x, 3x, 4x, 6x, 8x)
        float fovFactor = ComputeFovGainFactor(povFov);
        float pxPerDegX = scaleX * kBasePxPerDeg * fovFactor;
        float pxPerDegY = scaleY * kBasePxPerDeg * fovFactor;

        float smooth = static_cast<float>(std::clamp<int>(cfg.smoothness, 1, 20));
        // Critically damped step fraction (max 0.78 even at smoothness=1 to prevent discrete-time oscillation)
        float stepFactor = std::min(0.78f, 1.0f / (1.0f + (smooth - 1.0f) * 0.55f));

        float desiredDx = (errDist > deadzone) ? (errYawDeg * pxPerDegX * stepFactor) : 0.0f;
        float desiredDy = (errDist > deadzone) ? (-errPitchDeg * pxPerDegY * stepFactor) : 0.0f;

        // Anti-overshoot sign-reversal damper: eliminates crosshair left-right / up-down oscillation
        if (mHasPrevErr) {
            if (errX * mPrevErrX < 0.0f) desiredDx *= 0.45f;
            if (errY * mPrevErrY < 0.0f) desiredDy *= 0.45f;
        }
        mPrevErrX = errX;
        mPrevErrY = errY;
        mHasPrevErr = true;

        desiredDy += recoilY;

        // Smooth velocity cap per 20ms tick (28px @ 50Hz = ~550 deg/s max — fast lock, zero wild whip)
        float stepMag = std::hypot(desiredDx, desiredDy);
        constexpr float kMaxStepPx = 28.0f;
        if (stepMag > kMaxStepPx) {
            float s = kMaxStepPx / stepMag;
            desiredDx *= s;
            desiredDy *= s;
        }

        if (std::fabs(desiredDx) < 0.12f && std::fabs(desiredDy) < 0.12f) {
            return;
        }

        float scrDx = 0.0f, scrDy = 0.0f;
        ApplyAxisFlags(desiredDx, desiredDy, cfg.axisFlags, scrDx, scrDy);

        float ax = std::clamp(cfg.anchorXNorm, 0.12f, 0.92f) * screenW;
        float ay = std::clamp(cfg.anchorYNorm, 0.15f, 0.88f) * screenH;
        float maxRad = std::clamp(cfg.dragRadiusPx, 50.0f, 280.0f);

        if (!mVirtDown) {
            TouchDownScreen(ax, ay, screenW, screenH, cfg.displayRot);
        }

        float nextX = mCurScrX + scrDx;
        float nextY = mCurScrY + scrDy;
        float offFromAnchor = std::hypot(nextX - ax, nextY - ay);
        bool outOfBounds = (offFromAnchor > maxRad) ||
                           (nextX < 28.0f || nextX > screenW - 28.0f ||
                            nextY < 28.0f || nextY > screenH - 28.0f);

        if (outOfBounds) {
            Release();
            mReanchorPauseTicks = 1;
            return;
        }

        MoveToScreen(nextX, nextY, screenW, screenH, cfg.displayRot);
    }

    void FillTelemetry(Proto::TouchTelemetry& out) {
        ProbePanelOnce();
        out.calibState = mCalibState;
        out.touchReady = (mBackend != BACKEND_NONE) ? 1 : 0;
        out.backendType = mBackend;
        out.detectedAxisFlags = mDetectedAxisFlags;
        out.calibSeqAck = mCalibSeqAck;
        out.calibScaleX = mCalibScaleX;
        out.calibScaleY = mCalibScaleY;
        out.degPerPxX = mDegPerPxX;
        out.degPerPxY = mDegPerPxY;
        out.panelMaxX = mPanelMaxX;
        out.panelMaxY = mPanelMaxY;
    }

private:
    static constexpr const char* kVirtualDevName = "cryonex_vts";

    static float ComputeFovGainFactor(float povFov) {
        float fov = std::clamp(povFov, 10.0f, 100.0f);
        return std::clamp(std::pow(80.0f / fov, 0.85f), 0.75f, 5.0f);
    }

    static void ApplyAxisFlags(float desiredDx, float desiredDy, uint8_t flags,
                               float& outScrDx, float& outScrDy) {
        float x = (flags & Proto::AXIS_INVERT_X) ? -desiredDx : desiredDx;
        float y = (flags & Proto::AXIS_INVERT_Y) ? -desiredDy : desiredDy;
        if (flags & Proto::AXIS_SWAP_XY) {
            outScrDx = y;
            outScrDy = x;
        } else {
            outScrDx = x;
            outScrDy = y;
        }
    }

    static bool TestBit(const unsigned long* bits, size_t code) {
        constexpr size_t kBitsPerLong = sizeof(unsigned long) * 8;
        return ((bits[code / kBitsPerLong] >> (code % kBitsPerLong)) & 1UL) != 0;
    }

    int CountPhysActiveLocked() const {
        int cnt = 0;
        for (int i = 0; i < kVirtSlot; ++i) {
            if (mPhysTrackId[i] >= 0) cnt++;
        }
        return cnt;
    }

    void ProbeRealTouchDevice() {
        DIR* dir = opendir("/dev/input");
        if (!dir) return;

        struct dirent* ent = nullptr;
        char path[256]{};
        constexpr size_t kBitsPerLong = sizeof(unsigned long) * 8;
        constexpr size_t kAbsLongs  = (ABS_MAX + kBitsPerLong) / kBitsPerLong;
        constexpr size_t kKeyLongs  = (KEY_MAX + kBitsPerLong) / kBitsPerLong;
#ifdef INPUT_PROP_MAX
        constexpr size_t kPropLongs = (INPUT_PROP_MAX + kBitsPerLong) / kBitsPerLong;
#endif

        int bestScore = -1;

        while ((ent = readdir(dir)) != nullptr) {
            if (strncmp(ent->d_name, "event", 5) != 0) continue;
            snprintf(path, sizeof(path), "/dev/input/%s", ent->d_name);
            int fd = open(path, O_RDONLY | O_NONBLOCK);
            if (fd < 0) continue;

            char devName[128]{};
            if (ioctl(fd, EVIOCGNAME(sizeof(devName) - 1), devName) >= 0) {
                if (strstr(devName, kVirtualDevName) != nullptr ||
                    strstr(devName, "fts_ts_aux") != nullptr) {
                    close(fd);
                    continue;
                }
            }

            unsigned long absBits[kAbsLongs]{};
            if (ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(absBits)), absBits) >= 0 &&
                TestBit(absBits, ABS_MT_POSITION_X) && TestBit(absBits, ABS_MT_POSITION_Y)) {
                struct input_absinfo absX{}, absY{}, absSlot{};
                if (ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &absX) == 0 &&
                    ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &absY) == 0 &&
                    absX.maximum > absX.minimum && absY.maximum > absY.minimum) {

                    int score = 10;
                    bool hasSlot = TestBit(absBits, ABS_MT_SLOT);
                    if (hasSlot) score += 20;
#if defined(EVIOCGPROP) && defined(INPUT_PROP_DIRECT)
                    unsigned long propBits[kPropLongs]{};
                    if (ioctl(fd, EVIOCGPROP(sizeof(propBits)), propBits) >= 0 &&
                        TestBit(propBits, INPUT_PROP_DIRECT)) {
                        score += 50;
                    }
#endif
                    if (score > bestScore) {
                        bestScore = score;
                        mEvdevPath = path;
                        mAbsX = absX;
                        mAbsY = absY;
                        mPanelMinX = absX.minimum;
                        mPanelMaxX = absX.maximum;
                        mPanelMinY = absY.minimum;
                        mPanelMaxY = absY.maximum;
                        mHasMtSlot = hasSlot;
                        if (hasSlot && ioctl(fd, EVIOCGABS(ABS_MT_SLOT), &absSlot) == 0 && absSlot.maximum >= 4) {
                            mEvdevSlot = std::clamp<int32_t>(absSlot.maximum, 5, 9);
                        } else {
                            mEvdevSlot = 9;
                        }

                        mHasTouchMajor = TestBit(absBits, ABS_MT_TOUCH_MAJOR) &&
                                         ioctl(fd, EVIOCGABS(ABS_MT_TOUCH_MAJOR), &mAbsTouchMajor) == 0 &&
                                         mAbsTouchMajor.maximum > mAbsTouchMajor.minimum;
                        mHasWidthMajor = TestBit(absBits, ABS_MT_WIDTH_MAJOR) &&
                                         ioctl(fd, EVIOCGABS(ABS_MT_WIDTH_MAJOR), &mAbsWidthMajor) == 0 &&
                                         mAbsWidthMajor.maximum > mAbsWidthMajor.minimum;
                        mHasPressure = TestBit(absBits, ABS_MT_PRESSURE) &&
                                       ioctl(fd, EVIOCGABS(ABS_MT_PRESSURE), &mAbsPressure) == 0 &&
                                       mAbsPressure.maximum > mAbsPressure.minimum;

                        unsigned long keyBits[kKeyLongs]{};
                        mHasKeyWakeup = (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keyBits)), keyBits) >= 0 &&
                                         TestBit(keyBits, KEY_WAKEUP));
                    }
                }
            }
            close(fd);
        }
        closedir(dir);
    }

    bool InitUinputProxy(float screenW, float screenH) {
        if (mEvdevPath.empty()) {
            ProbeRealTouchDevice();
        }
        if (mEvdevPath.empty()) return false;

        int realFd = open(mEvdevPath.c_str(), O_RDONLY | O_NONBLOCK);
        if (realFd < 0) realFd = open(mEvdevPath.c_str(), O_RDWR | O_NONBLOCK);
        if (realFd < 0) return false;

        int ufd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
        if (ufd < 0) ufd = open("/dev/input/uinput", O_WRONLY | O_NONBLOCK);
        if (ufd < 0) {
            close(realFd);
            return false;
        }

        int32_t minX = mPanelMinX, maxX = mPanelMaxX;
        int32_t minY = mPanelMinY, maxY = mPanelMaxY;
        if (maxX <= minX || maxY <= minY) {
            int32_t shortSide = static_cast<int32_t>(std::min(screenW, screenH));
            int32_t longSide  = static_cast<int32_t>(std::max(screenW, screenH));
            minX = 0; maxX = std::max(720, shortSide) - 1;
            minY = 0; maxY = std::max(1280, longSide) - 1;
            mPanelMinX = minX; mPanelMaxX = maxX;
            mPanelMinY = minY; mPanelMaxY = maxY;
        }

        bool ok = true;
        (void)ioctl(ufd, UI_SET_EVBIT, EV_SYN);
        ok = ok && (ioctl(ufd, UI_SET_EVBIT, EV_KEY) == 0);
        ok = ok && (ioctl(ufd, UI_SET_EVBIT, EV_ABS) == 0);
        ok = ok && (ioctl(ufd, UI_SET_KEYBIT, BTN_TOUCH) == 0);
        (void)ioctl(ufd, UI_SET_KEYBIT, BTN_TOOL_FINGER);
        if (mHasKeyWakeup) {
            (void)ioctl(ufd, UI_SET_KEYBIT, KEY_WAKEUP);
        }
#if defined(UI_SET_PROPBIT) && defined(INPUT_PROP_DIRECT)
        (void)ioctl(ufd, UI_SET_PROPBIT, INPUT_PROP_DIRECT);
#endif
        ok = ok && (ioctl(ufd, UI_SET_ABSBIT, ABS_MT_SLOT) == 0);
        ok = ok && (ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID) == 0);
        ok = ok && (ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_X) == 0);
        ok = ok && (ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_Y) == 0);
        if (mHasTouchMajor) (void)ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TOUCH_MAJOR);
        if (mHasWidthMajor) (void)ioctl(ufd, UI_SET_ABSBIT, ABS_MT_WIDTH_MAJOR);
        if (mHasPressure)   (void)ioctl(ufd, UI_SET_ABSBIT, ABS_MT_PRESSURE);

        struct uinput_user_dev uidev{};
        snprintf(uidev.name, UINPUT_MAX_NAME_SIZE, "%s", kVirtualDevName);
        uidev.id.bustype = BUS_VIRTUAL;
        uidev.id.vendor  = 0x18D1;
        uidev.id.product = 0x4EE8;
        uidev.id.version = 2;

        uidev.absmin[ABS_MT_SLOT]        = 0;
        uidev.absmax[ABS_MT_SLOT]        = kVirtSlot;
        uidev.absmin[ABS_MT_TRACKING_ID] = 0;
        uidev.absmax[ABS_MT_TRACKING_ID] = 65535;
        uidev.absmin[ABS_MT_POSITION_X]  = minX;
        uidev.absmax[ABS_MT_POSITION_X]  = maxX;
        uidev.absfuzz[ABS_MT_POSITION_X] = mAbsX.fuzz;
        uidev.absflat[ABS_MT_POSITION_X] = mAbsX.flat;
        uidev.absmin[ABS_MT_POSITION_Y]  = minY;
        uidev.absmax[ABS_MT_POSITION_Y]  = maxY;
        uidev.absfuzz[ABS_MT_POSITION_Y] = mAbsY.fuzz;
        uidev.absflat[ABS_MT_POSITION_Y] = mAbsY.flat;
        if (mHasTouchMajor) {
            uidev.absmin[ABS_MT_TOUCH_MAJOR] = mAbsTouchMajor.minimum;
            uidev.absmax[ABS_MT_TOUCH_MAJOR] = mAbsTouchMajor.maximum;
        }
        if (mHasWidthMajor) {
            uidev.absmin[ABS_MT_WIDTH_MAJOR] = mAbsWidthMajor.minimum;
            uidev.absmax[ABS_MT_WIDTH_MAJOR] = mAbsWidthMajor.maximum;
        }
        if (mHasPressure) {
            uidev.absmin[ABS_MT_PRESSURE] = mAbsPressure.minimum;
            uidev.absmax[ABS_MT_PRESSURE] = mAbsPressure.maximum;
        }

        if (!ok || write(ufd, &uidev, sizeof(uidev)) != static_cast<ssize_t>(sizeof(uidev)) ||
            ioctl(ufd, UI_DEV_CREATE) != 0) {
            close(ufd);
            close(realFd);
            return false;
        }

        // Let Android EventHub bind the new virtual touchscreen before grabbing the hardware node
        usleep(100000);

        if (ioctl(realFd, EVIOCGRAB, 1) != 0) {
            (void)ioctl(ufd, UI_DEV_DESTROY);
            close(ufd);
            close(realFd);
            return false;
        }

        for (int i = 0; i < kVirtSlot; ++i) mPhysTrackId[i] = -1;
        mVirtDown = false;
        mLastBtnTouch = false;
        mLastEmittedSlot = -1;
        mCurPhysSlot = 0;
        if (mHasMtSlot) {
            struct input_absinfo curSlot{};
            if (ioctl(realFd, EVIOCGABS(ABS_MT_SLOT), &curSlot) == 0 &&
                curSlot.value >= 0 && curSlot.value < kVirtSlot) {
                mCurPhysSlot = curSlot.value;
            }
        }

        mRealFd = realFd;
        mUinputFd = ufd;
        mBackend = BACKEND_UINPUT;
        mWarmupTicks = 2;

        mProxyRunning.store(true);
        mProxyThread = std::thread(&TouchAim::ProxyLoop, this);
        return true;
    }

    bool InitEvdevFallback() {
        if (mEvdevPath.empty()) {
            ProbeRealTouchDevice();
        }
        if (mEvdevPath.empty()) return false;
        int fd = open(mEvdevPath.c_str(), O_RDWR | O_NONBLOCK);
        if (fd < 0) return false;
        mRealFd = fd;
        mBackend = BACKEND_EVDEV;
        mWarmupTicks = 0;
        return true;
    }

    // Low-latency background multiplexer: forwards all physical touches (slots 0..8) into mUinputFd
    void ProxyLoop() {
        struct input_event evBuf[64]{};
        std::vector<struct input_event> frame;
        frame.reserve(64);

        while (mProxyRunning.load()) {
            struct pollfd pfd{};
            pfd.fd = mRealFd;
            pfd.events = POLLIN;
            int pr = poll(&pfd, 1, 40);
            if (pr <= 0) continue;

            while (mProxyRunning.load()) {
                ssize_t n = read(mRealFd, evBuf, sizeof(evBuf));
                if (n <= 0) break;
                size_t cnt = static_cast<size_t>(n) / sizeof(struct input_event);
                for (size_t i = 0; i < cnt; ++i) {
                    const auto& ev = evBuf[i];
                    if (ev.type == EV_SYN && ev.code == SYN_DROPPED) {
                        frame.clear();
                        ResetPhysicalSlots();
                        continue;
                    }
                    if (ev.type == EV_SYN && ev.code == SYN_REPORT) {
                        if (!frame.empty()) {
                            if (mHasMtSlot) {
                                ForwardPhysFrameMtB(frame);
                            } else {
                                ForwardPhysFrameMtA(frame);
                            }
                            frame.clear();
                        }
                        continue;
                    }
                    frame.push_back(ev);
                }
            }
        }
    }

    void ResetPhysicalSlots() {
        std::lock_guard<std::mutex> lk(mEmitMtx);
        bool changed = false;
        for (int i = 0; i < kVirtSlot; ++i) {
            if (mPhysTrackId[i] >= 0) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, i);
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                mPhysTrackId[i] = -1;
                mLastEmittedSlot = i;
                changed = true;
            }
        }
        if (changed) {
            bool anyDown = mVirtDown;
            if (anyDown != mLastBtnTouch) {
                EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, anyDown ? 1 : 0);
                EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, anyDown ? 1 : 0);
                mLastBtnTouch = anyDown;
            }
            EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
        }
    }

    void ForwardPhysFrameMtB(const std::vector<struct input_event>& frame) {
        std::lock_guard<std::mutex> lk(mEmitMtx);
        if (mUinputFd < 0) return;

        bool emittedAny = false;
        int32_t slot = mCurPhysSlot;

        for (const auto& ev : frame) {
            if (ev.type == EV_KEY && (ev.code == BTN_TOUCH || ev.code == BTN_TOOL_FINGER)) {
                continue; // Unified BTN_TOUCH synthesized below
            }
            if (ev.type == EV_ABS && ev.code == ABS_MT_SLOT) {
                slot = ev.value;
                mCurPhysSlot = slot;
                continue;
            }
            if (ev.type == EV_ABS && ev.code >= ABS_MT_SLOT && ev.code <= ABS_MT_TOOL_Y) {
                if (slot < 0 || slot >= kVirtSlot) continue; // Keep virtual slot 9 isolated

                if (mLastEmittedSlot != slot) {
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, slot);
                    mLastEmittedSlot = slot;
                }

                if (ev.code == ABS_MT_TRACKING_ID) {
                    int32_t tid = ev.value;
                    if (tid >= 0) {
                        if (tid >= 60000) tid = (tid % 59998) + 1;
                        mPhysTrackId[slot] = tid;
                    } else {
                        if (mPhysTrackId[slot] < 0) continue; // Already lifted
                        mPhysTrackId[slot] = -1;
                    }
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, tid);
                    emittedAny = true;
                    continue;
                }

                // If finger was already down when EVIOCGRAB engaged, open a tracking ID first
                if ((ev.code == ABS_MT_POSITION_X || ev.code == ABS_MT_POSITION_Y) && mPhysTrackId[slot] < 0) {
                    int32_t synthId = 50000 + slot;
                    mPhysTrackId[slot] = synthId;
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, synthId);
                }

                // Only forward ABS_MT codes registered on our uinput clone
                if (ev.code == ABS_MT_POSITION_X || ev.code == ABS_MT_POSITION_Y ||
                    (ev.code == ABS_MT_TOUCH_MAJOR && mHasTouchMajor) ||
                    (ev.code == ABS_MT_WIDTH_MAJOR && mHasWidthMajor) ||
                    (ev.code == ABS_MT_PRESSURE && mHasPressure)) {
                    EmitRaw(mUinputFd, ev.type, ev.code, ev.value);
                    emittedAny = true;
                }
                continue;
            }

            if (ev.type == EV_KEY && ev.code == KEY_WAKEUP && mHasKeyWakeup) {
                EmitRaw(mUinputFd, ev.type, ev.code, ev.value);
                emittedAny = true;
            }
        }

        bool anyDown = (CountPhysActiveLocked() > 0) || mVirtDown;
        if (anyDown != mLastBtnTouch) {
            EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, anyDown ? 1 : 0);
            EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, anyDown ? 1 : 0);
            mLastBtnTouch = anyDown;
            emittedAny = true;
        }
        if (emittedAny) {
            EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
        }
    }

    // Translates MT Protocol A panels (no ABS_MT_SLOT) into clean MT-B slots 0..8
    void ForwardPhysFrameMtA(const std::vector<struct input_event>& frame) {
        struct Contact {
            bool hasX = false, hasY = false;
            int32_t x = 0, y = 0;
            int32_t id = -1;
        };
        Contact contacts[kVirtSlot]{};
        int cCount = 0;
        Contact cur{};

        for (const auto& ev : frame) {
            if (ev.type == EV_SYN && ev.code == SYN_MT_REPORT) {
                if ((cur.hasX || cur.hasY) && cCount < kVirtSlot) {
                    contacts[cCount++] = cur;
                }
                cur = Contact{};
            } else if (ev.type == EV_ABS) {
                if (ev.code == ABS_MT_POSITION_X) { cur.x = ev.value; cur.hasX = true; }
                else if (ev.code == ABS_MT_POSITION_Y) { cur.y = ev.value; cur.hasY = true; }
                else if (ev.code == ABS_MT_TRACKING_ID) { cur.id = ev.value; }
            }
        }
        if ((cur.hasX || cur.hasY) && cCount < kVirtSlot) {
            contacts[cCount++] = cur;
        }

        std::lock_guard<std::mutex> lk(mEmitMtx);
        if (mUinputFd < 0) return;

        for (int i = 0; i < cCount; ++i) {
            if (mLastEmittedSlot != i) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, i);
                mLastEmittedSlot = i;
            }
            if (mPhysTrackId[i] < 0) {
                int32_t tid = (contacts[i].id >= 0 && contacts[i].id < 60000) ? contacts[i].id : (40000 + i);
                mPhysTrackId[i] = tid;
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, tid);
            }
            if (contacts[i].hasX) EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_X, contacts[i].x);
            if (contacts[i].hasY) EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_Y, contacts[i].y);
        }
        for (int i = cCount; i < kVirtSlot; ++i) {
            if (mPhysTrackId[i] >= 0) {
                if (mLastEmittedSlot != i) {
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, i);
                    mLastEmittedSlot = i;
                }
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                mPhysTrackId[i] = -1;
            }
        }

        bool anyDown = (CountPhysActiveLocked() > 0) || mVirtDown;
        if (anyDown != mLastBtnTouch) {
            EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, anyDown ? 1 : 0);
            EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, anyDown ? 1 : 0);
            mLastBtnTouch = anyDown;
        }
        EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
    }

    // Automatic orientation resolution across all phones, tablets, and emulators
    int ResolveAutoRotation(uint8_t displayRot, float screenW, float screenH) const {
        int32_t spanX = mPanelMaxX - mPanelMinX;
        int32_t spanY = mPanelMaxY - mPanelMinY;
        bool panelIsPortrait = (spanX > 0 && spanY > 0 && spanX < spanY);
        bool screenIsLandscape = (screenW > screenH);

        if (panelIsPortrait && screenIsLandscape) {
            if (displayRot == 3) return 3; // Reverse landscape (ROTATION_270)
            return 1;                      // Standard landscape (ROTATION_90)
        }
        if (!panelIsPortrait && screenIsLandscape) {
            if (displayRot == 2) return 2;
            return 0;                      // Landscape-native panel (emulator / tablet)
        }
        if (displayRot <= 3) return static_cast<int>(displayRot);
        return 0;
    }

    void ScreenToPanel(float sx, float sy, float screenW, float screenH,
                       uint8_t displayRot, int32_t& outX, int32_t& outY) const {
        float u = std::clamp(sx / std::max(1.0f, screenW), 0.0f, 1.0f);
        float v = std::clamp(sy / std::max(1.0f, screenH), 0.0f, 1.0f);
        int rot = ResolveAutoRotation(displayRot, screenW, screenH);

        float pu = u, pv = v;
        if (rot == 1) {
            pu = 1.0f - v;
            pv = u;
        } else if (rot == 2) {
            pu = 1.0f - u;
            pv = 1.0f - v;
        } else if (rot == 3) {
            pu = v;
            pv = 1.0f - u;
        }

        float spanX = static_cast<float>(std::max(1, mPanelMaxX - mPanelMinX));
        float spanY = static_cast<float>(std::max(1, mPanelMaxY - mPanelMinY));
        outX = std::clamp(mPanelMinX + static_cast<int32_t>(std::lround(pu * spanX)), mPanelMinX, mPanelMaxX);
        outY = std::clamp(mPanelMinY + static_cast<int32_t>(std::lround(pv * spanY)), mPanelMinY, mPanelMaxY);
    }

    void TouchDownScreen(float sx, float sy, float screenW, float screenH, uint8_t displayRot) {
        mCurScrX = sx;
        mCurScrY = sy;
        int32_t px = 0, py = 0;
        ScreenToPanel(sx, sy, screenW, screenH, displayRot, px, py);

        std::lock_guard<std::mutex> lk(mEmitMtx);
        mVirtTrackId = (mVirtTrackId >= 65000) ? 60001 : (mVirtTrackId + 1);

        if (mBackend == BACKEND_UINPUT && mUinputFd >= 0) {
            if (mLastEmittedSlot != kVirtSlot) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, kVirtSlot);
                mLastEmittedSlot = kVirtSlot;
            }
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, mVirtTrackId);
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_Y, py);
            if (mHasTouchMajor) EmitRaw(mUinputFd, EV_ABS, ABS_MT_TOUCH_MAJOR, std::clamp(12, mAbsTouchMajor.minimum, mAbsTouchMajor.maximum));
            if (mHasPressure)   EmitRaw(mUinputFd, EV_ABS, ABS_MT_PRESSURE, std::clamp(40, mAbsPressure.minimum, mAbsPressure.maximum));
            mVirtDown = true;
            if (!mLastBtnTouch) {
                EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, 1);
                EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, 1);
                mLastBtnTouch = true;
            }
            EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV && mRealFd >= 0) {
            EmitRaw(mRealFd, EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_TRACKING_ID, mVirtTrackId);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_Y, py);
            EmitRaw(mRealFd, EV_KEY, BTN_TOUCH, 1);
            EmitRaw(mRealFd, EV_KEY, BTN_TOOL_FINGER, 1);
            EmitRaw(mRealFd, EV_SYN, SYN_REPORT, 0);
            mVirtDown = true;
        }
    }

    void MoveToScreen(float sx, float sy, float screenW, float screenH, uint8_t displayRot) {
        mCurScrX = sx;
        mCurScrY = sy;
        int32_t px = 0, py = 0;
        ScreenToPanel(sx, sy, screenW, screenH, displayRot, px, py);

        std::lock_guard<std::mutex> lk(mEmitMtx);
        if (!mVirtDown) return;

        if (mBackend == BACKEND_UINPUT && mUinputFd >= 0) {
            if (mLastEmittedSlot != kVirtSlot) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, kVirtSlot);
                mLastEmittedSlot = kVirtSlot;
            }
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_Y, py);
            EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV && mRealFd >= 0) {
            EmitRaw(mRealFd, EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_Y, py);
            EmitRaw(mRealFd, EV_SYN, SYN_REPORT, 0);
        }
    }

    void MoveByScreenDelta(float dx, float dy, float screenW, float screenH, uint8_t displayRot) {
        float nx = std::clamp(mCurScrX + dx, 12.0f, std::max(13.0f, screenW - 12.0f));
        float ny = std::clamp(mCurScrY + dy, 12.0f, std::max(13.0f, screenH - 12.0f));
        MoveToScreen(nx, ny, screenW, screenH, displayRot);
    }

    static void EmitRaw(int fd, uint16_t type, uint16_t code, int32_t value) {
        if (fd < 0) return;
        struct input_event ev{};
        ev.type = type;
        ev.code = code;
        ev.value = value;
        ssize_t n = write(fd, &ev, sizeof(ev));
        (void)n;
    }

    int mRealFd = -1;
    int mUinputFd = -1;
    uint8_t mBackend = BACKEND_NONE;
    bool mPanelProbed = false;
    std::string mEvdevPath;

    struct input_absinfo mAbsX{};
    struct input_absinfo mAbsY{};
    struct input_absinfo mAbsTouchMajor{};
    struct input_absinfo mAbsWidthMajor{};
    struct input_absinfo mAbsPressure{};
    bool mHasMtSlot = true;
    bool mHasTouchMajor = false;
    bool mHasWidthMajor = false;
    bool mHasPressure = false;
    bool mHasKeyWakeup = false;

    int32_t mPanelMinX = 0;
    int32_t mPanelMaxX = 0;
    int32_t mPanelMinY = 0;
    int32_t mPanelMaxY = 0;
    int32_t mEvdevSlot = 9;
    int32_t mVirtTrackId = 60001;
    int mWarmupTicks = 0;
    int mReanchorPauseTicks = 0;

    std::mutex mEmitMtx;
    std::atomic<bool> mProxyRunning{false};
    std::thread mProxyThread;
    int32_t mPhysTrackId[kVirtSlot]{ -1, -1, -1, -1, -1, -1, -1, -1, -1 };
    int32_t mCurPhysSlot = 0;
    int32_t mLastEmittedSlot = -1;
    bool mVirtDown = false;
    bool mLastBtnTouch = false;

    float mCurScrX = 0.0f;
    float mCurScrY = 0.0f;
    bool  mHasPrevErr = false;
    float mPrevErrX = 0.0f;
    float mPrevErrY = 0.0f;

    // Closed-loop calibration state
    uint8_t  mCalibState = Proto::CALIB_IDLE;
    uint32_t mLastSeenSeq = 0;
    uint32_t mActiveSeq = 0;
    uint32_t mCalibSeqAck = 0;
    int      mCalibTick = 0;
    int      mStepSubTick = 0;
    bool     mCalibAnchorInit = false;
    float    mBasePitch = 0.0f;
    float    mBaseYaw = 0.0f;
    float    mCalibFov = 80.0f;
    float    mSwipeX_dYaw = 0.0f;
    float    mSwipeX_dPitch = 0.0f;

    float    mCalibScaleX = 1.0f;
    float    mCalibScaleY = 1.0f;
    float    mDegPerPxX = 0.0f;
    float    mDegPerPxY = 0.0f;
    uint8_t  mDetectedAxisFlags = 0;
};
