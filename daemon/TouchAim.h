// CryonexApp/daemon/TouchAim.h — Hardened Hardware-Cloned EVIOCGRAB Multi-Touch Proxy + Angle-Based Calibrator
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
#include <cctype>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

/**
 * Hardened Universal Android Multi-Touch Engine:
 *  - Clones the real hardware touchscreen's exact EVIOCGNAME, EVIOCGID (bus/vendor/product/version),
 *    EVIOCGPHYS (UI_SET_PHYS), and ABS_MT axis descriptors 1:1 into a single uinput device.
 *  - Grabs the physical panel with EVIOCGRAB and multiplexes physical fingers + virtual tracking
 *    onto dynamically allocated lowest-free MT-B slots with sequential natural tracking IDs,
 *    unified BTN_TOUCH state, and subtle humanized micro-variance.
 */
class TouchAim {
public:
    static constexpr uint8_t BACKEND_NONE   = 0;
    static constexpr uint8_t BACKEND_UINPUT = 1;
    static constexpr uint8_t BACKEND_EVDEV  = 2;

    static constexpr int32_t kMaxSlots     = 10;
    static constexpr float   kBasePxPerDeg = 2.5f;

    TouchAim() {
        struct timespec ts{};
        clock_gettime(CLOCK_MONOTONIC, &ts);
        mRngState = static_cast<uint32_t>(ts.tv_nsec ^ (ts.tv_sec << 13) ^ 0x9E3779B9u);
        if (mRngState == 0) mRngState = 0x13579BDFu;
    }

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
                for (int i = 0; i < kMaxSlots; ++i) {
                    if (mOutSlotOwner[i] != OWNER_NONE) {
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, i);
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                        mOutSlotOwner[i] = OWNER_NONE;
                    }
                    mPhysToOutSlot[i] = -1;
                }
                mVirtDown = false;
                mActiveVirtSlot = -1;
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
        mSprayIntDegY = 0.0f;
        mInFlightYawDeg = 0.0f;
        mInFlightPitchDeg = 0.0f;
        mHasPrevCam = false;
        mSubPxAccX = 0.0f;
        mSubPxAccY = 0.0f;
        mOscFlipCountX = 0;
        mOscFlipCountY = 0;
        mOscWindowTicks = 0;
        mSentHistHead = 0;
        mSentHistCount = 0;
        mVirtDownTicks = 0;
        mOppositeYawStreak = 0;
        mOppositePitchStreak = 0;
    }

    void OnTargetChanged() {
        mHasPrevErr = false;
        mInFlightYawDeg = 0.0f;
        mInFlightPitchDeg = 0.0f;
        mSubPxAccX = 0.0f;
        mSubPxAccY = 0.0f;
        mOscFlipCountX = 0;
        mOscFlipCountY = 0;
        mOscWindowTicks = 0;
        mSentHistHead = 0;
        mSentHistCount = 0;
        mOppositeYawStreak = 0;
        mOppositePitchStreak = 0;
        mSprayIntDegY *= 0.40f;
    }

    void Release() {
        mHasPrevErr = false;
        mSprayIntDegY = 0.0f;
        mInFlightYawDeg = 0.0f;
        mInFlightPitchDeg = 0.0f;
        mHasPrevCam = false;
        mSubPxAccX = 0.0f;
        mSubPxAccY = 0.0f;
        mOscFlipCountX = 0;
        mOscFlipCountY = 0;
        mOscWindowTicks = 0;
        mSentHistHead = 0;
        mSentHistCount = 0;
        mVirtDownTicks = 0;
        mOppositeYawStreak = 0;
        mOppositePitchStreak = 0;
        std::lock_guard<std::mutex> lk(mEmitMtx);
        if (!mVirtDown) return;

        if (mBackend == BACKEND_UINPUT && mUinputFd >= 0 && mActiveVirtSlot >= 0) {
            if (mLastEmittedSlot != mActiveVirtSlot) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, mActiveVirtSlot);
                mLastEmittedSlot = mActiveVirtSlot;
            }
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
            mOutSlotOwner[mActiveVirtSlot] = OWNER_NONE;
            mActiveVirtSlot = -1;
            mVirtDown = false;

            if (CountOutActiveLocked() == 0 && mLastBtnTouch) {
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
            mActiveVirtSlot = -1;
        } else {
            mVirtDown = false;
            mActiveVirtSlot = -1;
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
                mCalibFov  = std::clamp(pov.fov, 3.0f, 110.0f);
                TouchDownScreen(ax, ay, screenW, screenH, cfg.displayRot);
                mCalibAnchorInit = true;
                mStepSubTick = 0;
                return;
            }
            mStepSubTick++;
            if (mStepSubTick >= 4) {
                mBasePitch = pov.rotation.x;
                mBaseYaw   = pov.rotation.y;
                mCalibFov  = std::clamp(pov.fov, 3.0f, 110.0f);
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

    static int ClassifyScopeBracket(float povFov, bool isAds) {
        if (!isAds && povFov >= 66.0f) return 0; // Hipfire / TPP / FPP
        if (povFov >= 48.0f) return 1;           // Red Dot / Holo / Iron Sight
        if (povFov >= 34.0f) return 2;           // 2x Scope
        if (povFov >= 22.0f) return 3;           // 3x Scope
        if (povFov >= 15.5f) return 4;           // 4x Scope
        if (povFov >= 10.5f) return 5;           // 6x Scope
        return 6;                                // 8x / 15x Scope
    }

    void UpdateScreenMetrics(float screenW, float screenH, uint8_t displayRot) {
        if (screenW >= 64.0f && screenH >= 64.0f) {
            mLastScreenW.store(screenW, std::memory_order_relaxed);
            mLastScreenH.store(screenH, std::memory_order_relaxed);
            mLastDisplayRot.store(displayRot, std::memory_order_relaxed);
        }
    }

    bool IsUserOverridingCamera() const {
        int64_t lastMove = mLastPhysLookMoveUs.load(std::memory_order_relaxed);
        if (lastMove <= 0) return false;
        return (MonotonicNowUs() - lastMove) < 180000LL;
    }

    // Closed-loop per-scope adaptive PD tracking with real camera-delta damping (zero hipfire orbiting),
    // online sensitivity learning per scope (Hipfire..8x), sub-pixel accumulator & smart weapon/scope/distance recoil.
    // When hardLock == false (not firing), gently tracks and immediately yields to physical thumb camera swipes!
    void AimStep(float targetX, float targetY, float cx, float cy,
                 float screenW, float screenH, float povFov, float projScale,
                 const Proto::TouchAimConfig& cfg, bool isFiring,
                 float feedYawDegPerTick = 0.0f, float feedPitchDegPerTick = 0.0f,
                 float smartBaseRecoilDeg = 0.0f, float camPitchDeg = 0.0f,
                 float camYawDeg = 0.0f, bool isAds = false, bool targetInVehicle = false,
                 bool hardLock = true) {
        UpdateScreenMetrics(screenW, screenH, cfg.displayRot);
        if (IsCalibrating()) return;
        if (!EnsureInit(screenW, screenH)) return;
        if (mWarmupTicks > 0) {
            mWarmupTicks--;
            return;
        }
        if (screenW < 64.0f || screenH < 64.0f || projScale < 50.0f) return;

        // When NOT firing (!hardLock), yield effortlessly to physical thumb look swipes so user can switch targets freely!
        if (!hardLock && IsUserOverridingCamera()) {
            mHasPrevErr = false;
            mInFlightYawDeg = 0.0f;
            mInFlightPitchDeg = 0.0f;
            mSubPxAccX = 0.0f;
            mSubPxAccY = 0.0f;
            mSentHistHead = 0;
            mSentHistCount = 0;
            if (mVirtDown) {
                Release();
            }
            return;
        }

        int scopeIdx = ClassifyScopeBracket(povFov, isAds);
        bool scopeChanged = (mPrevScopeIdx >= 0 && scopeIdx != mPrevScopeIdx) ||
                            (mHasPrevCam && std::fabs(povFov - mPrevFov) > 5.5f);
        if (scopeChanged) {
            mInFlightYawDeg = 0.0f;
            mInFlightPitchDeg = 0.0f;
            mHasPrevErr = false;
            mSubPxAccX = 0.0f;
            mSubPxAccY = 0.0f;
            mOscFlipCountX = 0;
            mOscFlipCountY = 0;
            mOscWindowTicks = 0;
            mSentHistHead = 0;
            mSentHistCount = 0;
            mSprayIntDegY *= 0.45f;
        }
        mPrevScopeIdx = scopeIdx;

        // Measure actual live camera rotation since previous tick
        float actualCamYaw = 0.0f;
        float actualCamDown = 0.0f; // > 0 means camera pitched DOWN (matching +errY)
        bool hasCamDelta = false;
        if (mHasPrevCam && !scopeChanged) {
            actualCamYaw  = NormalizeDeg180(camYawDeg - mPrevCamYaw);
            actualCamDown = -NormalizeDeg180(camPitchDeg - mPrevCamPitch);
            if (std::fabs(actualCamYaw) < 25.0f && std::fabs(actualCamDown) < 20.0f) {
                hasCamDelta = true;
            }
        }
        mPrevCamPitch = camPitchDeg;
        mPrevCamYaw   = camYawDeg;
        mPrevFov      = povFov;
        mHasPrevCam   = true;

        float scaleX = std::clamp(cfg.sensScaleX, 0.10f, 5.0f);
        float scaleY = std::clamp(cfg.sensScaleY, 0.10f, 5.0f);
        float fovFactor = ComputeFovGainFactor(povFov);
        // Slightly conservative initial prior on hipfire prevents first-tick overshoot/orbiting on high-sens phones;
        // online closed-loop learner converges to exact per-scope px/deg within ~80ms.
        float hipPriorMult = (scopeIdx == 0) ? 0.72f : 1.0f;
        float priorPxPerDegX = std::clamp(scaleX * kBasePxPerDeg * fovFactor * hipPriorMult, 0.40f, 115.0f);
        float priorPxPerDegY = std::clamp(scaleY * kBasePxPerDeg * fovFactor * hipPriorMult, 0.40f, 115.0f);

        // Initialize or re-anchor per-scope learned gain when user changes calibration/sensitivity sliders
        if (std::fabs(scaleX - mLastCfgScaleX) > 0.02f || std::fabs(scaleY - mLastCfgScaleY) > 0.02f) {
            for (int i = 0; i < kScopeBrackets; ++i) {
                mScopeGainInitX[i] = false;
                mScopeGainInitY[i] = false;
            }
            mLastCfgScaleX = scaleX;
            mLastCfgScaleY = scaleY;
        }
        if (!mScopeGainInitX[scopeIdx]) {
            mScopePxPerDegX[scopeIdx] = priorPxPerDegX;
            mScopeGainInitX[scopeIdx] = true;
        }
        if (!mScopeGainInitY[scopeIdx]) {
            mScopePxPerDegY[scopeIdx] = priorPxPerDegY;
            mScopeGainInitY[scopeIdx] = true;
        }

        // Online closed-loop gain learning from latency-aligned (t-2, ~40ms) sent pixels vs actual camera rotation.
        // Tight bounds [0.35x..1.85x] + meaningful minCamDeg (0.35 deg) prevent latency lag from inflating gain into spinouts!
        bool brakeYaw = false;
        bool brakePitch = false;
        if (hasCamDelta && mVirtDownTicks >= 4 && mSentHistCount >= 3) {
            int idx2 = (mSentHistHead - 2 + kSentHistCap) % kSentHistCap;
            int idx3 = (mSentHistHead - 3 + kSentHistCap) % kSentHistCap;
            float delayedDx = 0.65f * mSentHistDx[idx2] + 0.35f * mSentHistDx[idx3];
            float delayedDy = 0.65f * mSentHistDy[idx2] + 0.35f * mSentHistDy[idx3];
            float minCamDeg = (scopeIdx >= 4) ? 0.18f : 0.35f;

            if (std::fabs(delayedDx) >= 2.5f && std::fabs(actualCamYaw) >= minCamDeg && std::fabs(actualCamYaw) <= 12.0f) {
                if ((actualCamYaw * delayedDx) > 0.0f) {
                    mOppositeYawStreak = 0;
                    float obsX = std::clamp(std::fabs(delayedDx) / std::fabs(actualCamYaw),
                                            priorPxPerDegX * 0.35f, priorPxPerDegX * 1.85f);
                    mScopePxPerDegX[scopeIdx] = mScopePxPerDegX[scopeIdx] * 0.92f + obsX * 0.08f;
                } else {
                    mOppositeYawStreak++;
                    if (mOppositeYawStreak >= 3) {
                        brakeYaw = true;
                        mScopePxPerDegX[scopeIdx] = std::max(priorPxPerDegX * 0.35f, mScopePxPerDegX[scopeIdx] * 0.80f);
                    }
                }
            } else {
                mOppositeYawStreak = 0;
            }

            if (!isFiring && std::fabs(delayedDy) >= 2.5f && std::fabs(actualCamDown) >= minCamDeg && std::fabs(actualCamDown) <= 10.0f) {
                if ((actualCamDown * delayedDy) > 0.0f) {
                    mOppositePitchStreak = 0;
                    float obsY = std::clamp(std::fabs(delayedDy) / std::fabs(actualCamDown),
                                            priorPxPerDegY * 0.35f, priorPxPerDegY * 1.85f);
                    mScopePxPerDegY[scopeIdx] = mScopePxPerDegY[scopeIdx] * 0.92f + obsY * 0.08f;
                } else {
                    mOppositePitchStreak++;
                    if (mOppositePitchStreak >= 3) {
                        brakePitch = true;
                        mScopePxPerDegY[scopeIdx] = std::max(priorPxPerDegY * 0.35f, mScopePxPerDegY[scopeIdx] * 0.80f);
                    }
                }
            } else {
                mOppositePitchStreak = 0;
            }
        }

        // Decay previous in-flight virtual rotation & subtract actual measured camera progress
        mInFlightYawDeg   *= 0.45f;
        mInFlightPitchDeg *= 0.45f;
        if (hasCamDelta) {
            if (mInFlightYawDeg * actualCamYaw > 0.0f) {
                mInFlightYawDeg = (mInFlightYawDeg > 0.0f)
                    ? std::max(0.0f, mInFlightYawDeg - actualCamYaw)
                    : std::min(0.0f, mInFlightYawDeg - actualCamYaw);
            }
            if (mInFlightPitchDeg * actualCamDown > 0.0f) {
                mInFlightPitchDeg = (mInFlightPitchDeg > 0.0f)
                    ? std::max(0.0f, mInFlightPitchDeg - actualCamDown)
                    : std::min(0.0f, mInFlightPitchDeg - actualCamDown);
            }
        }

        if (mReanchorPauseTicks > 0) {
            mReanchorPauseTicks--;
            return;
        }

        float errX = targetX - cx;
        float errY = targetY - cy;
        float errDist = std::hypot(errX, errY);
        float deadzone = std::clamp(cfg.deadzonePx, 0.0f, 15.0f);

        static constexpr float kRad2Deg = 180.0f / 3.14159265358979323846f;
        float rawYawDeg  = std::atan2(errX, projScale) * kRad2Deg;
        float rawDownDeg = std::atan2(errY, projScale) * kRad2Deg; // > 0 when target is below crosshair (recoil kicked UP)

        // Abrupt target-jump reset (e.g. bone switch or teleport) prevents stale derivative/in-flight overshoot
        if (mHasPrevErr && std::hypot(errX - mPrevErrX, errY - mPrevErrY) > 95.0f) {
            mHasPrevErr = false;
            mInFlightYawDeg = 0.0f;
            mInFlightPitchDeg = 0.0f;
            mSubPxAccX = 0.0f;
            mSubPxAccY = 0.0f;
            mOscFlipCountX = 0;
            mOscFlipCountY = 0;
            mOscWindowTicks = 0;
            mSentHistHead = 0;
            mSentHistCount = 0;
        }

        // Oscillation / orbiting detector: damp learned gain immediately on rapid bidirectional sign flips
        if (mHasPrevErr) {
            mOscWindowTicks++;
            if (errX * mPrevErrX < 0.0f && std::fabs(errX - mPrevErrX) > 3.5f) mOscFlipCountX++;
            float yFlipThresh = isFiring ? 14.0f : 3.5f;
            if (errY * mPrevErrY < 0.0f && std::fabs(errY - mPrevErrY) > yFlipThresh) mOscFlipCountY++;
            if (mOscWindowTicks >= 6) {
                if (mOscFlipCountX >= 2) {
                    mScopePxPerDegX[scopeIdx] = std::max(priorPxPerDegX * 0.28f, mScopePxPerDegX[scopeIdx] * 0.72f);
                    mInFlightYawDeg *= 0.25f;
                }
                if (mOscFlipCountY >= 2) {
                    mScopePxPerDegY[scopeIdx] = std::max(priorPxPerDegY * 0.30f, mScopePxPerDegY[scopeIdx] * 0.72f);
                    mInFlightPitchDeg *= 0.25f;
                }
                mOscFlipCountX = 0;
                mOscFlipCountY = 0;
                mOscWindowTicks = 0;
            }
        }

        // Subtract in-flight rotation + real camera-velocity PD derivative term (kills circling/overshoot!)
        float dampGain = (scopeIdx == 0) ? 0.62f : 0.50f;
        float velDampYaw  = (hasCamDelta && (actualCamYaw * rawYawDeg > 0.0f)) ? (actualCamYaw * dampGain) : 0.0f;
        float velDampDown = (hasCamDelta && !isFiring && (actualCamDown * rawDownDeg > 0.0f)) ? (actualCamDown * dampGain) : 0.0f;
        float errYawDeg  = rawYawDeg  - mInFlightYawDeg   * 0.64f - velDampYaw;
        float errDownDeg = rawDownDeg - mInFlightPitchDeg * 0.64f - velDampDown;

        // Prevent derivative/in-flight subtraction from reversing the pull away from target
        if (errYawDeg * rawYawDeg < 0.0f)   errYawDeg = 0.0f;
        if (errDownDeg * rawDownDeg < 0.0f) errDownDeg = 0.0f;

        float pxPerDegX = std::clamp(mScopePxPerDegX[scopeIdx], priorPxPerDegX * 0.28f, priorPxPerDegX * 1.85f);
        float pxPerDegY = isFiring
            ? std::clamp(mScopePxPerDegY[scopeIdx], priorPxPerDegY * 0.42f, priorPxPerDegY * 1.85f)
            : std::clamp(mScopePxPerDegY[scopeIdx], priorPxPerDegY * 0.28f, priorPxPerDegY * 1.85f);

        // Smart Recoil Control: weapon + attachments + stance + scope + enemy distance + fast closed-loop spray integral
        float baseRecoilDeg = std::clamp(smartBaseRecoilDeg, 0.0f, 1.15f);
        bool allowAutoRecoil = isFiring && (baseRecoilDeg > 0.001f);
        if (allowAutoRecoil) {
            float maxSprayCap = std::clamp(std::max(0.45f, baseRecoilDeg * 1.35f), 0.45f, 0.95f);
            float alignGateDeg = (scopeIdx >= 4) ? 3.5f : 5.0f;
            if (std::fabs(rawYawDeg) < alignGateDeg) {
                if (rawDownDeg > 0.03f) {
                    mSprayIntDegY = std::clamp(mSprayIntDegY + rawDownDeg * 0.16f, 0.0f, maxSprayCap);
                } else if (rawDownDeg < -0.03f) {
                    mSprayIntDegY = std::max(0.0f, mSprayIntDegY + rawDownDeg * 0.42f);
                }
            } else {
                mSprayIntDegY *= 0.88f;
            }
        } else {
            mSprayIntDegY *= 0.25f;
            if (mSprayIntDegY < 0.004f) mSprayIntDegY = 0.0f;
        }

        float totalRecoilDeg = allowAutoRecoil ? std::clamp(baseRecoilDeg + mSprayIntDegY, 0.0f, 1.45f) : 0.0f;

        float ffYawDeg   = std::clamp(feedYawDegPerTick, -2.2f, 2.2f);
        float ffPitchDeg = std::clamp(feedPitchDegPerTick, -1.0f, 1.0f);
        bool hasFeed = (std::fabs(ffYawDeg) > 0.015f || std::fabs(ffPitchDeg) > 0.015f);

        if (errDist <= deadzone && totalRecoilDeg <= 0.004f && !hasFeed) {
            mPrevErrX = errX;
            mPrevErrY = errY;
            mHasPrevErr = true;
            mSentHistDx[mSentHistHead] = 0.0f;
            mSentHistDy[mSentHistHead] = 0.0f;
            mSentHistHead = (mSentHistHead + 1) % kSentHistCap;
            if (mSentHistCount < kSentHistCap) mSentHistCount++;
            return;
        }

        // Critically-damped proportional gain: softer & manually overridable when not firing, crisp hard lock while firing
        float smooth = static_cast<float>(std::clamp<int>(cfg.smoothness, 1, 20));
        float baseGain = (scopeIdx == 0) ? 0.28f : ((scopeIdx >= 4) ? 0.44f : 0.40f);
        if (!hardLock) {
            baseGain *= 0.62f;
        }
        float stepFactor = baseGain / (1.0f + (smooth - 1.0f) * 0.24f);
        float stepFactorY = (allowAutoRecoil && rawDownDeg > 0.04f && std::fabs(rawYawDeg) < 5.0f)
                ? std::clamp(std::max(stepFactor, 0.38f), 0.12f, 0.55f)
                : stepFactor;

        float modX = 0.96f + RandUnit() * 0.08f;
        float modY = 0.96f + RandUnit() * 0.08f;

        float cmdYawDeg  = (errDist > deadzone) ? (errYawDeg  * stepFactor  * modX) : 0.0f;
        float cmdDownDeg = (errDist > deadzone) ? (errDownDeg * stepFactorY * modY) : 0.0f;

        // Zero-crossing anti-overshoot damper
        if (mHasPrevErr) {
            if (errX * mPrevErrX < 0.0f) cmdYawDeg *= 0.28f;
            if (!allowAutoRecoil && errY * mPrevErrY < 0.0f) cmdDownDeg *= 0.28f;
            else if (allowAutoRecoil && errY < 0.0f && mPrevErrY > 0.0f) cmdDownDeg *= 0.36f;
        }
        mPrevErrX = errX;
        mPrevErrY = errY;
        mHasPrevErr = true;

        // Target angular-velocity feedforward for sprinting targets & fast vehicles
        if (hasFeed) {
            float ffGainX = targetInVehicle ? 0.75f : 0.48f;
            float ffGainY = targetInVehicle ? 0.50f : 0.35f;
            cmdYawDeg  += ffYawDeg * ffGainX;
            cmdDownDeg += (-ffPitchDeg) * ffGainY;
        }
        if (brakeYaw)   cmdYawDeg *= 0.35f;
        if (brakePitch) cmdDownDeg *= 0.35f;

        // Convert degrees -> pixels using per-scope learned gain + carry sub-pixel fractional remainder
        float desiredDx = cmdYawDeg * pxPerDegX + mSubPxAccX;
        float desiredDy = (cmdDownDeg + totalRecoilDeg) * pxPerDegY + mSubPxAccY;

        float maxStepPx = (scopeIdx >= 4) ? (isFiring ? 58.0f : (hardLock ? 44.0f : 26.0f))
                        : (scopeIdx >= 1) ? (isFiring ? 46.0f : (hardLock ? 34.0f : 22.0f))
                                          : (isFiring ? 28.0f : (hardLock ? 20.0f : 15.0f));
        float stepMag = std::hypot(desiredDx, desiredDy);
        if (stepMag > maxStepPx) {
            float s = maxStepPx / stepMag;
            desiredDx *= s;
            desiredDy *= s;
        }

        // Sub-pixel accumulator prevents 4x/6x/8x slow tracking from stalling below 1px touch quantization
        float emitDx = (std::fabs(desiredDx) >= 0.35f) ? desiredDx : 0.0f;
        float emitDy = (std::fabs(desiredDy) >= 0.35f) ? desiredDy : 0.0f;
        mSubPxAccX = std::clamp(desiredDx - emitDx, -1.5f, 1.5f);
        mSubPxAccY = std::clamp(desiredDy - emitDy, -1.5f, 1.5f);

        if (emitDx == 0.0f && emitDy == 0.0f) {
            return;
        }

        float scrDx = 0.0f, scrDy = 0.0f;
        ApplyAxisFlags(emitDx, emitDy, cfg.axisFlags, scrDx, scrDy);

        float ax = std::clamp(cfg.anchorXNorm, 0.12f, 0.92f) * screenW;
        float ay = std::clamp(cfg.anchorYNorm, 0.15f, 0.88f) * screenH;
        float maxRad = std::clamp(cfg.dragRadiusPx, 50.0f, 280.0f);

        if (!mVirtDown) {
            float startX = ax + (RandUnit() - 0.5f) * 10.0f;
            float startY = ay + (isFiring ? (-0.82f * maxRad) : 0.0f) + (RandUnit() - 0.5f) * 8.0f;
            startX = std::clamp(startX, 36.0f, std::max(37.0f, screenW - 36.0f));
            startY = std::clamp(startY, 44.0f, std::max(45.0f, screenH - 44.0f));
            TouchDownScreen(startX, startY, screenW, screenH, cfg.displayRot);
            return;
        }

        float nextX = mCurScrX + scrDx;
        float nextY = mCurScrY + scrDy;
        float offFromAnchor = std::hypot(nextX - ax, nextY - ay);
        bool outOfBounds = (offFromAnchor > maxRad) ||
                           (nextX < 28.0f || nextX > screenW - 28.0f ||
                            nextY < 28.0f || nextY > screenH - 28.0f);

        if (outOfBounds) {
            if (isFiring) {
                // Lift-and-reanchor on a distinct MT slot with 1.2ms separation so InputReader/UE4 never merges jump into a camera whip
                float startX = ax + (RandUnit() - 0.5f) * 10.0f;
                float startY = ay - 0.72f * maxRad + (RandUnit() - 0.5f) * 8.0f;
                startX = std::clamp(startX, 36.0f, std::max(37.0f, screenW - 36.0f));
                startY = std::clamp(startY, 44.0f, std::max(45.0f, screenH - 44.0f));
                AtomicReanchorScreen(startX, startY, screenW, screenH, cfg.displayRot);
                mInFlightYawDeg = 0.0f;
                mInFlightPitchDeg = 0.0f;
                mSentHistHead = 0;
                mSentHistCount = 0;
                // Carry partial unemitted recoil pull into next tick's immediate drag
                mSubPxAccX = std::clamp(emitDx * 0.30f, -10.0f, 10.0f);
                mSubPxAccY = std::clamp(emitDy * 0.50f, -18.0f, 18.0f);
                return;
            }
            float savedIntY = mSprayIntDegY;
            Release();
            mSprayIntDegY = savedIntY;
            mReanchorPauseTicks = 1;
            return;
        }

        MoveToScreen(nextX, nextY, screenW, screenH, cfg.displayRot);
        if (mVirtDownTicks < 1000) mVirtDownTicks++;
        mSentHistDx[mSentHistHead] = emitDx;
        mSentHistDy[mSentHistHead] = emitDy;
        mSentHistHead = (mSentHistHead + 1) % kSentHistCap;
        if (mSentHistCount < kSentHistCap) mSentHistCount++;

        float sentYawDeg  = (emitDx != 0.0f && pxPerDegX > 0.1f) ? (emitDx / pxPerDegX) : 0.0f;
        float sentDownDeg = (emitDy != 0.0f && pxPerDegY > 0.1f)
            ? std::clamp((emitDy / pxPerDegY) - totalRecoilDeg, -12.0f, 12.0f)
            : 0.0f;
        mInFlightYawDeg   = std::clamp(mInFlightYawDeg   + sentYawDeg,  -12.0f, 12.0f);
        mInFlightPitchDeg = std::clamp(mInFlightPitchDeg + sentDownDeg, -12.0f, 12.0f);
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
    static constexpr uint8_t OWNER_NONE = 0;
    static constexpr uint8_t OWNER_PHYS = 1;
    static constexpr uint8_t OWNER_VIRT = 2;

    float RandUnit() {
        uint32_t x = mRngState;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        mRngState = x ? x : 0x2468ACE1u;
        return static_cast<float>(mRngState & 0xFFFFu) / 65535.0f;
    }

    static float ComputeFovGainFactor(float povFov) {
        static constexpr float kDeg2Rad = 3.14159265358979323846f / 180.0f;
        float fov = std::clamp(povFov, 3.0f, 110.0f);
        float tanRef = std::tan(40.0f * kDeg2Rad); // 80 deg hipfire reference
        float tanCur = std::tan(fov * 0.5f * kDeg2Rad);
        if (tanCur < 0.005f) tanCur = 0.005f;
        return std::clamp(tanRef / tanCur, 0.75f, 14.0f);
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

    int CountOutActiveLocked() const {
        int cnt = 0;
        for (int i = 0; i < kMaxSlots; ++i) {
            if (mOutSlotOwner[i] != OWNER_NONE) cnt++;
        }
        return cnt;
    }

    // Pick lowest free slot in [0..kMaxSlots-1], optionally avoiding a just-lifted slot
    int AllocFreeOutSlotLocked(int preferSlot, int avoidSlot = -1) const {
        if (preferSlot >= 0 && preferSlot < kMaxSlots && preferSlot != avoidSlot &&
            mOutSlotOwner[preferSlot] == OWNER_NONE) {
            return preferSlot;
        }
        for (int i = 0; i < kMaxSlots; ++i) {
            if (i != avoidSlot && mOutSlotOwner[i] == OWNER_NONE) return i;
        }
        if (avoidSlot >= 0 && avoidSlot < kMaxSlots && mOutSlotOwner[avoidSlot] == OWNER_NONE) {
            return avoidSlot;
        }
        return -1;
    }

    int32_t NextNaturalTrackIdLocked() {
        mNextTrackId++;
        if (mNextTrackId > 60000 || mNextTrackId < 10) mNextTrackId = 100;
        return mNextTrackId;
    }

    void ProbeRealTouchDevice() {
        DIR* dir = opendir("/dev/input");
        if (!dir) return;

        // Collect and sort event nodes by ascending number so boot-time physical panel ALWAYS beats runtime uinput clones
        std::vector<int> eventNums;
        struct dirent* ent = nullptr;
        while ((ent = readdir(dir)) != nullptr) {
            if (strncmp(ent->d_name, "event", 5) != 0) continue;
            char* endPtr = nullptr;
            long num = strtol(ent->d_name + 5, &endPtr, 10);
            if (endPtr && *endPtr == '\0' && num >= 0 && num < 256) {
                eventNums.push_back(static_cast<int>(num));
            }
        }
        closedir(dir);
        std::sort(eventNums.begin(), eventNums.end());

        char path[256]{};
        constexpr size_t kBitsPerLong = sizeof(unsigned long) * 8;
        constexpr size_t kAbsLongs  = (ABS_MAX + kBitsPerLong) / kBitsPerLong;
        constexpr size_t kKeyLongs  = (KEY_MAX + kBitsPerLong) / kBitsPerLong;
#ifdef INPUT_PROP_MAX
        constexpr size_t kPropLongs = (INPUT_PROP_MAX + kBitsPerLong) / kBitsPerLong;
#endif

        int bestScore = -1;

        for (int evNum : eventNums) {
            snprintf(path, sizeof(path), "/dev/input/event%d", evNum);
            int fd = open(path, O_RDONLY | O_NONBLOCK);
            if (fd < 0) continue;

            char devName[128]{};
            if (ioctl(fd, EVIOCGNAME(sizeof(devName) - 1), devName) >= 0) {
                if (strstr(devName, "fts_ts_aux") != nullptr ||
                    strstr(devName, "cryonex") != nullptr) {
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
                    struct input_id devId{};
                    bool gotId = (ioctl(fd, EVIOCGID, &devId) == 0);
                    if (gotId && devId.bustype == BUS_VIRTUAL) {
                        close(fd);
                        continue;
                    }
                    // Strictly '>' ensures lowest event number wins on tie (real hardware beats later clones)
                    if (score > bestScore) {
                        bestScore = score;
                        mEvdevPath = path;
                        mRealName = (devName[0] != '\0') ? devName : "sec_touchscreen";
                        mRealId = devId;
                        mHasRealId = gotId;

                        char physBuf[128]{};
                        if (ioctl(fd, EVIOCGPHYS(sizeof(physBuf) - 1), physBuf) > 0) {
                            mRealPhys = physBuf;
                        } else {
                            mRealPhys.clear();
                        }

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
#ifdef UI_SET_PHYS
        if (!mRealPhys.empty()) {
            (void)ioctl(ufd, UI_SET_PHYS, mRealPhys.c_str());
        }
#endif
        ok = ok && (ioctl(ufd, UI_SET_ABSBIT, ABS_MT_SLOT) == 0);
        ok = ok && (ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID) == 0);
        ok = ok && (ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_X) == 0);
        ok = ok && (ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_Y) == 0);
        if (mHasTouchMajor) (void)ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TOUCH_MAJOR);
        if (mHasWidthMajor) (void)ioctl(ufd, UI_SET_ABSBIT, ABS_MT_WIDTH_MAJOR);
        if (mHasPressure)   (void)ioctl(ufd, UI_SET_ABSBIT, ABS_MT_PRESSURE);

        // The clone must be a *second* input device, not a duplicate of the panel. Cloning name, phys
        // and id 1:1 leaves two identical entries in /proc/bus/input/devices — a shape no stock device
        // produces, and the first thing a duplicate-driver sweep matches on. This box already carries
        // uinput_<vendor> nodes from its own stack, so an "uinput_" name reads as routine here.
        struct uinput_user_dev uidev{};
        char cloneName[UINPUT_MAX_NAME_SIZE] = {0};
        {
            const char* src = mRealName.empty() ? "touchscreen" : mRealName.c_str();
            char alias[24] = {0};
            size_t a = 0;
            for (const char* p = src; *p && a + 1 < sizeof(alias); ++p) {
                unsigned char ch = static_cast<unsigned char>(*p);
                if (isalnum(ch)) alias[a++] = static_cast<char>(tolower(ch));
            }
            if (a == 0) snprintf(alias, sizeof(alias), "touchscreen");
            snprintf(cloneName, sizeof(cloneName), "uinput_%.14s", alias);
        }
        snprintf(uidev.name, UINPUT_MAX_NAME_SIZE, "%s", cloneName);
        if (mHasRealId) {
            uidev.id = mRealId;
            // Same vendor, different product: the node stays plausible for the panel's family while
            // no longer being a byte-identical copy of the primary.
            uidev.id.product = static_cast<uint16_t>(mRealId.product ^ 0x010B);
            if (uidev.id.product == mRealId.product) uidev.id.product ^= 0x0001;
        } else {
            uidev.id.bustype = BUS_I2C;
            uidev.id.vendor  = 0x0000;
            uidev.id.product = 0x0000;
            uidev.id.version = 0x0000;
        }

        uidev.absmin[ABS_MT_SLOT]        = 0;
        uidev.absmax[ABS_MT_SLOT]        = kMaxSlots - 1;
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

        useconds_t settleUs = 90000u + static_cast<useconds_t>(RandUnit() * 35000.0f);
        usleep(settleUs);

        if (ioctl(realFd, EVIOCGRAB, 1) != 0) {
            (void)ioctl(ufd, UI_DEV_DESTROY);
            close(ufd);
            close(realFd);
            return false;
        }

        for (int i = 0; i < kMaxSlots; ++i) {
            mOutSlotOwner[i] = OWNER_NONE;
            mPhysToOutSlot[i] = -1;
        }
        mVirtDown = false;
        mActiveVirtSlot = -1;
        mLastBtnTouch = false;
        mLastEmittedSlot = -1;
        mCurPhysSlot = 0;
        if (mHasMtSlot) {
            struct input_absinfo curSlot{};
            if (ioctl(realFd, EVIOCGABS(ABS_MT_SLOT), &curSlot) == 0 &&
                curSlot.value >= 0 && curSlot.value < kMaxSlots) {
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

    static int64_t MonotonicNowUs() {
        struct timespec ts{};
        clock_gettime(CLOCK_MONOTONIC, &ts);
        return static_cast<int64_t>(ts.tv_sec) * 1000000LL + (ts.tv_nsec / 1000LL);
    }

    void NotePhysicalSlotPos(int pSlot, int32_t rawX, int32_t rawY, bool hasX, bool hasY) {
        if (pSlot < 0 || pSlot >= kMaxSlots) return;
        int32_t nx = hasX ? rawX : mPhysLastX[pSlot];
        int32_t ny = hasY ? rawY : mPhysLastY[pSlot];
        if (mPhysPosValid[pSlot]) {
            int32_t dx = std::abs(nx - mPhysLastX[pSlot]);
            int32_t dy = std::abs(ny - mPhysLastY[pSlot]);
            if (dx + dy >= 6) {
                float spanX = static_cast<float>(std::max(1, mPanelMaxX - mPanelMinX));
                float spanY = static_cast<float>(std::max(1, mPanelMaxY - mPanelMinY));
                float pu = std::clamp(static_cast<float>(nx - mPanelMinX) / spanX, 0.0f, 1.0f);
                float pv = std::clamp(static_cast<float>(ny - mPanelMinY) / spanY, 0.0f, 1.0f);
                int rot = ResolveAutoRotation(mLastDisplayRot.load(std::memory_order_relaxed),
                                              mLastScreenW.load(std::memory_order_relaxed),
                                              mLastScreenH.load(std::memory_order_relaxed));
                float scrU = pu;
                if (rot == 1)      scrU = pv;
                else if (rot == 2) scrU = 1.0f - pu;
                else if (rot == 3) scrU = 1.0f - pv;
                // Ignore left movement joystick (< 35% of screen width); right-side drag = manual camera look!
                if (scrU >= 0.35f) {
                    mLastPhysLookMoveUs.store(MonotonicNowUs(), std::memory_order_relaxed);
                }
            }
        }
        mPhysLastX[pSlot] = nx;
        mPhysLastY[pSlot] = ny;
        mPhysPosValid[pSlot] = true;
    }

    void ClearPhysicalSlotPos(int pSlot) {
        if (pSlot >= 0 && pSlot < kMaxSlots) {
            mPhysPosValid[pSlot] = false;
        }
    }

    void ResetPhysicalSlots() {
        std::lock_guard<std::mutex> lk(mEmitMtx);
        bool changed = false;
        for (int p = 0; p < kMaxSlots; ++p) {
            ClearPhysicalSlotPos(p);
            int outS = mPhysToOutSlot[p];
            if (outS >= 0 && outS < kMaxSlots && mOutSlotOwner[outS] == OWNER_PHYS) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, outS);
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                mOutSlotOwner[outS] = OWNER_NONE;
                mLastEmittedSlot = outS;
                changed = true;
            }
            mPhysToOutSlot[p] = -1;
        }
        if (changed) {
            bool anyDown = (CountOutActiveLocked() > 0);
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
        int32_t pSlot = mCurPhysSlot;

        for (const auto& ev : frame) {
            if (ev.type == EV_KEY && (ev.code == BTN_TOUCH || ev.code == BTN_TOOL_FINGER)) {
                continue;
            }
            if (ev.type == EV_ABS && ev.code == ABS_MT_SLOT) {
                pSlot = ev.value;
                mCurPhysSlot = pSlot;
                continue;
            }
            if (ev.type == EV_ABS && ev.code >= ABS_MT_SLOT && ev.code <= ABS_MT_TOOL_Y) {
                if (pSlot < 0 || pSlot >= kMaxSlots) continue;

                if (ev.code == ABS_MT_TRACKING_ID) {
                    if (ev.value >= 0) {
                        int outS = mPhysToOutSlot[pSlot];
                        if (outS < 0) {
                            outS = AllocFreeOutSlotLocked(pSlot);
                            if (outS < 0) continue;
                            mPhysToOutSlot[pSlot] = outS;
                            mOutSlotOwner[outS] = OWNER_PHYS;
                        }
                        if (mLastEmittedSlot != outS) {
                            EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, outS);
                            mLastEmittedSlot = outS;
                        }
                        int32_t tid = ev.value;
                        if (tid >= mNextTrackId && tid < 58000) mNextTrackId = tid + 1;
                        if (tid == mVirtTrackId) tid = NextNaturalTrackIdLocked();
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, tid);
                        emittedAny = true;
                    } else {
                        int outS = mPhysToOutSlot[pSlot];
                        if (outS < 0) continue;
                        if (mLastEmittedSlot != outS) {
                            EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, outS);
                            mLastEmittedSlot = outS;
                        }
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                        mOutSlotOwner[outS] = OWNER_NONE;
                        mPhysToOutSlot[pSlot] = -1;
                        ClearPhysicalSlotPos(pSlot);
                        emittedAny = true;
                    }
                    continue;
                }

                // Ensure an active output slot exists if physical finger was already down before EVIOCGRAB
                int outS = mPhysToOutSlot[pSlot];
                if (outS < 0 && (ev.code == ABS_MT_POSITION_X || ev.code == ABS_MT_POSITION_Y)) {
                    outS = AllocFreeOutSlotLocked(pSlot);
                    if (outS < 0) continue;
                    mPhysToOutSlot[pSlot] = outS;
                    mOutSlotOwner[outS] = OWNER_PHYS;
                    if (mLastEmittedSlot != outS) {
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, outS);
                        mLastEmittedSlot = outS;
                    }
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, NextNaturalTrackIdLocked());
                }
                if (outS < 0) continue;

                if (ev.code == ABS_MT_POSITION_X || ev.code == ABS_MT_POSITION_Y ||
                    (ev.code == ABS_MT_TOUCH_MAJOR && mHasTouchMajor) ||
                    (ev.code == ABS_MT_WIDTH_MAJOR && mHasWidthMajor) ||
                    (ev.code == ABS_MT_PRESSURE && mHasPressure)) {
                    if (ev.code == ABS_MT_POSITION_X) {
                        NotePhysicalSlotPos(pSlot, ev.value, 0, true, false);
                    } else if (ev.code == ABS_MT_POSITION_Y) {
                        NotePhysicalSlotPos(pSlot, 0, ev.value, false, true);
                    }
                    if (ev.code == ABS_MT_TOUCH_MAJOR && ev.value > 0) {
                        mLastPhysMajor = ev.value;
                    } else if (ev.code == ABS_MT_PRESSURE && ev.value > 0) {
                        mLastPhysPressure = ev.value;
                    }
                    if (mLastEmittedSlot != outS) {
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, outS);
                        mLastEmittedSlot = outS;
                    }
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

        bool anyDown = (CountOutActiveLocked() > 0);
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

    void ForwardPhysFrameMtA(const std::vector<struct input_event>& frame) {
        struct Contact {
            bool hasX = false, hasY = false;
            int32_t x = 0, y = 0;
        };
        Contact contacts[kMaxSlots]{};
        int cCount = 0;
        Contact cur{};

        for (const auto& ev : frame) {
            if (ev.type == EV_SYN && ev.code == SYN_MT_REPORT) {
                if ((cur.hasX || cur.hasY) && cCount < kMaxSlots - 1) {
                    contacts[cCount++] = cur;
                }
                cur = Contact{};
            } else if (ev.type == EV_ABS) {
                if (ev.code == ABS_MT_POSITION_X) { cur.x = ev.value; cur.hasX = true; }
                else if (ev.code == ABS_MT_POSITION_Y) { cur.y = ev.value; cur.hasY = true; }
            }
        }
        if ((cur.hasX || cur.hasY) && cCount < kMaxSlots - 1) {
            contacts[cCount++] = cur;
        }

        std::lock_guard<std::mutex> lk(mEmitMtx);
        if (mUinputFd < 0) return;

        for (int i = 0; i < cCount; ++i) {
            int outS = mPhysToOutSlot[i];
            bool isNew = false;
            if (outS < 0) {
                outS = AllocFreeOutSlotLocked(i);
                if (outS < 0) continue;
                mPhysToOutSlot[i] = outS;
                mOutSlotOwner[outS] = OWNER_PHYS;
                isNew = true;
            }
            if (mLastEmittedSlot != outS) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, outS);
                mLastEmittedSlot = outS;
            }
            if (isNew) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, NextNaturalTrackIdLocked());
            }
            if (contacts[i].hasX) EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_X, contacts[i].x);
            if (contacts[i].hasY) EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_Y, contacts[i].y);
        }
        for (int i = cCount; i < kMaxSlots; ++i) {
            int outS = mPhysToOutSlot[i];
            if (outS >= 0) {
                if (mLastEmittedSlot != outS) {
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, outS);
                    mLastEmittedSlot = outS;
                }
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                mOutSlotOwner[outS] = OWNER_NONE;
                mPhysToOutSlot[i] = -1;
            }
        }

        bool anyDown = (CountOutActiveLocked() > 0);
        if (anyDown != mLastBtnTouch) {
            EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, anyDown ? 1 : 0);
            EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, anyDown ? 1 : 0);
            mLastBtnTouch = anyDown;
        }
        EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
    }

    int ResolveAutoRotation(uint8_t displayRot, float screenW, float screenH) const {
        int32_t spanX = mPanelMaxX - mPanelMinX;
        int32_t spanY = mPanelMaxY - mPanelMinY;
        bool panelIsPortrait = (spanX > 0 && spanY > 0 && spanX < spanY);
        bool screenIsLandscape = (screenW > screenH);

        if (panelIsPortrait && screenIsLandscape) {
            if (displayRot == 3) return 3;
            return 1;
        }
        if (!panelIsPortrait && screenIsLandscape) {
            if (displayRot == 2) return 2;
            return 0;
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
        mVirtDownTicks = 0;
        int32_t px = 0, py = 0;
        ScreenToPanel(sx, sy, screenW, screenH, displayRot, px, py);

        std::lock_guard<std::mutex> lk(mEmitMtx);
        mVirtTrackId = NextNaturalTrackIdLocked();

        if (mBackend == BACKEND_UINPUT && mUinputFd >= 0) {
            int slot = AllocFreeOutSlotLocked(1);
            if (slot < 0) return;
            mActiveVirtSlot = slot;
            mOutSlotOwner[slot] = OWNER_VIRT;

            if (mLastEmittedSlot != slot) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, slot);
                mLastEmittedSlot = slot;
            }
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, mVirtTrackId);
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_Y, py);
            if (mHasTouchMajor) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TOUCH_MAJOR, SampleNaturalTouchMajor());
            }
            if (mHasPressure) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_PRESSURE, SampleNaturalPressure());
            }
            mVirtDown = true;
            if (!mLastBtnTouch) {
                EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, 1);
                EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, 1);
                mLastBtnTouch = true;
            }
            EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV && mRealFd >= 0) {
            mActiveVirtSlot = mEvdevSlot;
            EmitRaw(mRealFd, EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_TRACKING_ID, mVirtTrackId);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_Y, py);
            if (mHasTouchMajor) EmitRaw(mRealFd, EV_ABS, ABS_MT_TOUCH_MAJOR, SampleNaturalTouchMajor());
            if (mHasPressure)   EmitRaw(mRealFd, EV_ABS, ABS_MT_PRESSURE, SampleNaturalPressure());
            EmitRaw(mRealFd, EV_KEY, BTN_TOUCH, 1);
            EmitRaw(mRealFd, EV_KEY, BTN_TOOL_FINGER, 1);
            EmitRaw(mRealFd, EV_SYN, SYN_REPORT, 0);
            mVirtDown = true;
        }
    }

    void AtomicReanchorScreen(float sx, float sy, float screenW, float screenH, uint8_t displayRot) {
        int32_t px = 0, py = 0;
        ScreenToPanel(sx, sy, screenW, screenH, displayRot, px, py);

        int prevSlot = -1;
        {
            std::lock_guard<std::mutex> lk(mEmitMtx);
            // 1. Cleanly lift existing virtual finger with its own SYN_REPORT so InputReader ends old gesture
            if (mVirtDown) {
                prevSlot = mActiveVirtSlot;
                if (mBackend == BACKEND_UINPUT && mUinputFd >= 0 && mActiveVirtSlot >= 0) {
                    if (mLastEmittedSlot != mActiveVirtSlot) {
                        EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, mActiveVirtSlot);
                        mLastEmittedSlot = mActiveVirtSlot;
                    }
                    EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                    mOutSlotOwner[mActiveVirtSlot] = OWNER_NONE;
                    mActiveVirtSlot = -1;
                    mVirtDown = false;
                    if (CountOutActiveLocked() == 0 && mLastBtnTouch) {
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
                    mActiveVirtSlot = -1;
                } else {
                    mVirtDown = false;
                    mActiveVirtSlot = -1;
                }
            }
        }

        // Brief 1.2ms kernel/InputReader separation ensures lift + fresh touchdown never coalesce into a 240px jump
        usleep(1200);

        std::lock_guard<std::mutex> lk(mEmitMtx);
        // 2. Touch down fresh tracking ID on a distinct MT slot at top of drag zone
        mCurScrX = sx;
        mCurScrY = sy;
        mVirtDownTicks = 0;
        mVirtTrackId = NextNaturalTrackIdLocked();
        if (mBackend == BACKEND_UINPUT && mUinputFd >= 0) {
            int prefer = (prevSlot == 1) ? 2 : 1;
            int slot = AllocFreeOutSlotLocked(prefer, prevSlot);
            if (slot < 0) return;
            mActiveVirtSlot = slot;
            mOutSlotOwner[slot] = OWNER_VIRT;
            if (mLastEmittedSlot != slot) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, slot);
                mLastEmittedSlot = slot;
            }
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_TRACKING_ID, mVirtTrackId);
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_Y, py);
            if (mHasTouchMajor) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TOUCH_MAJOR, SampleNaturalTouchMajor());
            }
            if (mHasPressure) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_PRESSURE, SampleNaturalPressure());
            }
            mVirtDown = true;
            if (!mLastBtnTouch) {
                EmitRaw(mUinputFd, EV_KEY, BTN_TOUCH, 1);
                EmitRaw(mUinputFd, EV_KEY, BTN_TOOL_FINGER, 1);
                mLastBtnTouch = true;
            }
            EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV && mRealFd >= 0) {
            mActiveVirtSlot = mEvdevSlot;
            EmitRaw(mRealFd, EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_TRACKING_ID, mVirtTrackId);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_Y, py);
            if (mHasTouchMajor) EmitRaw(mRealFd, EV_ABS, ABS_MT_TOUCH_MAJOR, SampleNaturalTouchMajor());
            if (mHasPressure)   EmitRaw(mRealFd, EV_ABS, ABS_MT_PRESSURE, SampleNaturalPressure());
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
        if (!mVirtDown || mActiveVirtSlot < 0) return;

        if (mBackend == BACKEND_UINPUT && mUinputFd >= 0) {
            if (mLastEmittedSlot != mActiveVirtSlot) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_SLOT, mActiveVirtSlot);
                mLastEmittedSlot = mActiveVirtSlot;
            }
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mUinputFd, EV_ABS, ABS_MT_POSITION_Y, py);
            if (mHasTouchMajor) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_TOUCH_MAJOR, SampleNaturalTouchMajor());
            }
            if (mHasPressure) {
                EmitRaw(mUinputFd, EV_ABS, ABS_MT_PRESSURE, SampleNaturalPressure());
            }
            EmitRaw(mUinputFd, EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV && mRealFd >= 0) {
            EmitRaw(mRealFd, EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_X, px);
            EmitRaw(mRealFd, EV_ABS, ABS_MT_POSITION_Y, py);
            if (mHasTouchMajor) EmitRaw(mRealFd, EV_ABS, ABS_MT_TOUCH_MAJOR, SampleNaturalTouchMajor());
            if (mHasPressure)   EmitRaw(mRealFd, EV_ABS, ABS_MT_PRESSURE, SampleNaturalPressure());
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

    int SampleNaturalTouchMajor() {
        int32_t span = std::max<int32_t>(1, mAbsTouchMajor.maximum - mAbsTouchMajor.minimum);
        int32_t fallback = mAbsTouchMajor.minimum + std::clamp<int32_t>(span / 5, 4, 28);
        int32_t center = (mLastPhysMajor > 0) ? mLastPhysMajor : fallback;
        int32_t delta = static_cast<int32_t>(std::lround((RandUnit() - 0.5f) * 4.0f));
        return std::clamp(center + delta, mAbsTouchMajor.minimum, mAbsTouchMajor.maximum);
    }

    int SampleNaturalPressure() {
        int32_t span = std::max<int32_t>(1, mAbsPressure.maximum - mAbsPressure.minimum);
        int32_t fallback = mAbsPressure.minimum + std::clamp<int32_t>(span / 3, 12, 54);
        int32_t center = (mLastPhysPressure > 0) ? mLastPhysPressure : fallback;
        int32_t delta = static_cast<int32_t>(std::lround((RandUnit() - 0.5f) * 8.0f));
        return std::clamp(center + delta, mAbsPressure.minimum, mAbsPressure.maximum);
    }

    int mRealFd = -1;
    int mUinputFd = -1;
    uint8_t mBackend = BACKEND_NONE;
    bool mPanelProbed = false;
    std::string mEvdevPath;
    std::string mRealName;
    std::string mRealPhys;
    struct input_id mRealId{};
    bool mHasRealId = false;
    int32_t mLastPhysMajor = -1;
    int32_t mLastPhysPressure = -1;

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
    int32_t mNextTrackId = 128;
    int32_t mVirtTrackId = 128;
    int mWarmupTicks = 0;
    int mReanchorPauseTicks = 0;

    std::mutex mEmitMtx;
    std::atomic<bool> mProxyRunning{false};
    std::thread mProxyThread;
    uint8_t mOutSlotOwner[kMaxSlots]{};
    int32_t mPhysToOutSlot[kMaxSlots]{ -1, -1, -1, -1, -1, -1, -1, -1, -1, -1 };
    int32_t mPhysLastX[kMaxSlots]{};
    int32_t mPhysLastY[kMaxSlots]{};
    bool    mPhysPosValid[kMaxSlots]{};
    std::atomic<int64_t> mLastPhysLookMoveUs{0};
    std::atomic<float>   mLastScreenW{2400.0f};
    std::atomic<float>   mLastScreenH{1080.0f};
    std::atomic<uint8_t> mLastDisplayRot{255};
    int32_t mCurPhysSlot = 0;
    int32_t mLastEmittedSlot = -1;
    int32_t mActiveVirtSlot = -1;
    bool mVirtDown = false;
    bool mLastBtnTouch = false;

    static constexpr int kScopeBrackets = 7;
    static constexpr int kSentHistCap   = 6;

    float mCurScrX = 0.0f;
    float mCurScrY = 0.0f;
    bool  mHasPrevErr = false;
    float mPrevErrX = 0.0f;
    float mPrevErrY = 0.0f;
    float mSprayIntDegY = 0.0f;
    float mInFlightYawDeg = 0.0f;
    float mInFlightPitchDeg = 0.0f;
    int   mPrevScopeIdx = -1;
    bool  mHasPrevCam = false;
    float mPrevCamPitch = 0.0f;
    float mPrevCamYaw = 0.0f;
    float mPrevFov = 80.0f;
    float mLastCfgScaleX = -1.0f;
    float mLastCfgScaleY = -1.0f;
    bool  mScopeGainInitX[kScopeBrackets]{};
    bool  mScopeGainInitY[kScopeBrackets]{};
    float mScopePxPerDegX[kScopeBrackets]{};
    float mScopePxPerDegY[kScopeBrackets]{};
    float mSubPxAccX = 0.0f;
    float mSubPxAccY = 0.0f;
    int   mOscFlipCountX = 0;
    int   mOscFlipCountY = 0;
    int   mOscWindowTicks = 0;
    float mSentHistDx[kSentHistCap]{};
    float mSentHistDy[kSentHistCap]{};
    int   mSentHistHead = 0;
    int   mSentHistCount = 0;
    int   mVirtDownTicks = 0;
    int   mOppositeYawStreak = 0;
    int   mOppositePitchStreak = 0;
    uint32_t mRngState = 0x13579BDFu;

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
