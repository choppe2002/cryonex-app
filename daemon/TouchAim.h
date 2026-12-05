// CryonexApp/daemon/TouchAim.h — Calibrated dual-backend (uinput + evdev) Android touch aim engine & closed-loop calibrator
#pragma once

#include "Math.h"
#include "Protocol.h"

#include <dirent.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <sys/ioctl.h>
#include <unistd.h>

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>

class TouchAim {
public:
    static constexpr uint8_t BACKEND_NONE   = 0;
    static constexpr uint8_t BACKEND_UINPUT = 1;
    static constexpr uint8_t BACKEND_EVDEV  = 2;

    ~TouchAim() { Close(); }

    void ProbePanelOnce() {
        if (mPanelProbed) return;
        mPanelProbed = true;
        ProbeRealTouchDevice();
    }

    bool EnsureInit(bool preferUinput, float screenW, float screenH) {
        ProbePanelOnce();
        if (mFd >= 0 && mPreferUinput == preferUinput) {
            return true;
        }
        if (mFd >= 0) {
            Close();
        }
        mPreferUinput = preferUinput;

        if (preferUinput) {
            if (InitUinput(screenW, screenH)) return true;
            if (InitEvdev()) return true;
        } else {
            if (InitEvdev()) return true;
            if (InitUinput(screenW, screenH)) return true;
        }
        return false;
    }

    void Close() {
        Release();
        if (mFd >= 0) {
            if (mBackend == BACKEND_UINPUT) {
                ioctl(mFd, UI_DEV_DESTROY);
            }
            close(mFd);
            mFd = -1;
        }
        mBackend = BACKEND_NONE;
        mWarmupTicks = 0;
    }

    void Release() {
        if (!mTouching || mFd < 0) {
            mTouching = false;
            return;
        }
        if (mBackend == BACKEND_UINPUT) {
            Emit(EV_ABS, ABS_MT_SLOT, 0);
            Emit(EV_ABS, ABS_MT_TRACKING_ID, -1);
            Emit(EV_KEY, BTN_TOUCH, 0);
            Emit(EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV) {
            // Never emit BTN_TOUCH 0 on shared physical evdev so user's real fingers stay active
            Emit(EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            Emit(EV_ABS, ABS_MT_TRACKING_ID, -1);
            Emit(EV_SYN, SYN_REPORT, 0);
        }
        mTouching = false;
    }

    bool IsCalibrating() const {
        return mCalibState == Proto::CALIB_WAIT_CAM ||
               mCalibState == Proto::CALIB_SWIPE_X ||
               mCalibState == Proto::CALIB_SWIPE_Y ||
               mCalibState == Proto::CALIB_TESTING;
    }

    // Handle edge-triggered calibration / test commands from Proto::ClientRequest
    void HandleCalibCommand(uint8_t cmd, uint32_t seq, bool preferUinput, float screenW, float screenH) {
        if (seq == 0 || seq == mLastSeenSeq) return;
        mLastSeenSeq = seq;

        if (cmd == 2) {
            // Cancel / Reset calibration telemetry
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

            if (!EnsureInit(preferUinput, screenW, screenH)) {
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

        float ax = std::clamp(cfg.anchorXNorm, 0.15f, 0.92f) * screenW;
        float ay = std::clamp(cfg.anchorYNorm, 0.18f, 0.85f) * screenH;
        // Keep test swipe clear of screen borders
        ax = std::clamp(ax, 150.0f, std::max(151.0f, screenW - 150.0f));
        ay = std::clamp(ay, 130.0f, std::max(131.0f, screenH - 130.0f));

        // --- QUICK TEST SWIPE (cmd == 3): +64px right then -64px back ---
        if (mCalibState == Proto::CALIB_TESTING) {
            mCalibTick++;
            if (mCalibTick == 1) {
                TouchDownScreen(ax, ay, screenW, screenH, cfg.rotationMode, cfg.displayRot);
                return;
            }
            if (mCalibTick <= 9) {
                float dx = 8.0f, dy = 0.0f;
                float sdx = 0.0f, sdy = 0.0f;
                ApplyAxisFlags(dx, dy, cfg.axisFlags, sdx, sdy);
                MoveByScreenDelta(sdx, sdy, screenW, screenH, cfg.rotationMode, cfg.displayRot);
                return;
            }
            if (mCalibTick <= 13) return;
            if (mCalibTick <= 21) {
                float dx = -8.0f, dy = 0.0f;
                float sdx = 0.0f, sdy = 0.0f;
                ApplyAxisFlags(dx, dy, cfg.axisFlags, sdx, sdy);
                MoveByScreenDelta(sdx, sdy, screenW, screenH, cfg.rotationMode, cfg.displayRot);
                return;
            }
            Release();
            mCalibState = Proto::CALIB_IDLE;
            mCalibSeqAck = mActiveSeq;
            return;
        }

        // --- AUTO-CALIBRATION requires valid live camera POV ---
        if (!povValid || !basis.valid || basis.projScale <= 10.0f) {
            mCalibTick++;
            if (mCalibTick > 40) { // ~800ms timeout without valid camera
                Release();
                mCalibState = Proto::CALIB_ERR_NO_CAM;
                mCalibSeqAck = mActiveSeq;
            }
            return;
        }

        static constexpr float kSwipeXDist = 120.0f;
        static constexpr float kSwipeYDist = 100.0f;
        static constexpr int   kSwipeSteps = 10;
        static constexpr float kRad2Deg    = 180.0f / 3.14159265358979323846f;

        if (mCalibState == Proto::CALIB_WAIT_CAM) {
            if (!mCalibAnchorInit) {
                mBasePitch = pov.rotation.x;
                mBaseYaw   = pov.rotation.y;
                mCalibProjScale = basis.projScale;
                TouchDownScreen(ax, ay, screenW, screenH, cfg.rotationMode, cfg.displayRot);
                mCalibAnchorInit = true;
                mStepSubTick = 0;
                return;
            }
            mStepSubTick++;
            if (mStepSubTick >= 4) {
                // Re-capture steady baseline right before moving
                mBasePitch = pov.rotation.x;
                mBaseYaw   = pov.rotation.y;
                mCalibProjScale = basis.projScale;
                mStepSubTick = 0;
                mCalibState = Proto::CALIB_SWIPE_X;
            }
            return;
        }

        if (mCalibState == Proto::CALIB_SWIPE_X) {
            mStepSubTick++;
            if (mStepSubTick <= kSwipeSteps) {
                // Raw un-inverted screen +X swipe to measure physical touch axes cleanly
                MoveByScreenDelta(kSwipeXDist / static_cast<float>(kSwipeSteps), 0.0f,
                                  screenW, screenH, cfg.rotationMode, cfg.displayRot);
                return;
            }
            if (mStepSubTick <= kSwipeSteps + 4) {
                return; // Wait ~80ms for game camera pipeline to integrate touch
            }
            if (mStepSubTick == kSwipeSteps + 5) {
                mSwipeX_dYaw   = NormalizeDeg180(pov.rotation.y - mBaseYaw);
                mSwipeX_dPitch = NormalizeDeg180(pov.rotation.x - mBasePitch);
                Release();
                return;
            }
            if (mStepSubTick <= kSwipeSteps + 8) {
                return; // Brief lift pause before Y swipe
            }
            // Start Y swipe phase
            mBasePitch = pov.rotation.x;
            mBaseYaw   = pov.rotation.y;
            TouchDownScreen(ax, ay, screenW, screenH, cfg.rotationMode, cfg.displayRot);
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
                                  screenW, screenH, cfg.rotationMode, cfg.displayRot);
                return;
            }
            if (moveIdx <= kSwipeSteps + 4) {
                return; // Settle
            }

            float swipeY_dYaw   = NormalizeDeg180(pov.rotation.y - mBaseYaw);
            float swipeY_dPitch = NormalizeDeg180(pov.rotation.x - mBasePitch);
            Release();

            // Analyze both swipes to determine axis swap, signs, and exact deg/px gains
            float absXYaw   = std::fabs(mSwipeX_dYaw);
            float absXPitch = std::fabs(mSwipeX_dPitch);
            float absYYaw   = std::fabs(swipeY_dYaw);
            float absYPitch = std::fabs(swipeY_dPitch);

            float maxMotion = std::max(std::max(absXYaw, absXPitch), std::max(absYYaw, absYPitch));
            if (maxMotion < 0.75f) {
                // Touch did not rotate camera at all (lobby, blocked anchor, or wrong rotation)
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
                // Standard: screen +X -> +Yaw, screen +Y (down) -> -Pitch
                invX = (mSwipeX_dYaw < 0.0f);
                degPerPxX = (absXYaw >= 0.5f) ? (absXYaw / kSwipeXDist) : 0.0f;
                if (absYPitch >= 0.45f) {
                    invY = (swipeY_dPitch > 0.0f);
                    degPerPxY = absYPitch / kSwipeYDist;
                } else {
                    invY = false;
                    degPerPxY = degPerPxX; // Pitch may be clamped near +/-85 deg; fall back to X gain
                }
            } else {
                // Swapped: screen +Y moved Yaw, screen +X moved Pitch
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

            // Optimal gain: touch screen-pixels per 1 screen-pixel of target offset at current FOV
            float degPerScreenPx = std::atan2(1.0f, std::max(50.0f, mCalibProjScale)) * kRad2Deg;
            mDegPerPxX = degPerPxX;
            mDegPerPxY = degPerPxY;
            mCalibScaleX = std::clamp(degPerScreenPx / degPerPxX, 0.15f, 4.0f);
            mCalibScaleY = std::clamp(degPerScreenPx / degPerPxY, 0.15f, 4.0f);

            uint8_t flags = 0;
            if (swapped) flags |= Proto::AXIS_SWAP_XY;
            if (invX)    flags |= Proto::AXIS_INVERT_X;
            if (invY)    flags |= Proto::AXIS_INVERT_Y;
            mDetectedAxisFlags = flags;
            mCalibState = Proto::CALIB_DONE;
            mCalibSeqAck = mActiveSeq;
        }
    }

    // Active aimbot tracking step using calibrated sensitivity, deadzone, smoothing & boundary re-anchoring
    void AimStep(float targetX, float targetY, float cx, float cy,
                 float screenW, float screenH, const Proto::TouchAimConfig& cfg, bool isFiring) {
        if (IsCalibrating()) return;
        bool preferUinput = (cfg.axisFlags & Proto::AXIS_PREFER_UINPUT) != 0;
        if (!EnsureInit(preferUinput, screenW, screenH)) return;
        if (mWarmupTicks > 0) {
            mWarmupTicks--;
            return;
        }
        if (screenW < 64.0f || screenH < 64.0f) return;

        // One-tick pause after boundary re-anchor release so game registers clean finger lift
        if (mReanchorPauseTicks > 0) {
            mReanchorPauseTicks--;
            return;
        }

        float errX = targetX - cx;
        float errY = targetY - cy;
        float errDist = std::hypot(errX, errY);
        float deadzone = std::clamp(cfg.deadzonePx, 0.0f, 15.0f);
        float recoilY = (isFiring && cfg.recoilComp > 0.05f) ? (cfg.recoilComp * 0.45f) : 0.0f;

        if (errDist <= deadzone && recoilY <= 0.01f) {
            return; // Locked inside deadzone — hold steady with zero jitter
        }

        float smooth = static_cast<float>(std::clamp<int>(cfg.smoothness, 1, 20));
        float stepFactor = 1.0f / (1.0f + (smooth - 1.0f) * 0.45f);
        float scaleX = std::clamp(cfg.sensScaleX, 0.15f, 4.0f);
        float scaleY = std::clamp(cfg.sensScaleY, 0.15f, 4.0f);

        float desiredDx = (errDist > deadzone) ? (errX * scaleX * stepFactor) : 0.0f;
        float desiredDy = ((errDist > deadzone) ? (errY * stepFactor) : 0.0f) * scaleY + (recoilY * scaleY);

        // Clamp single-tick delta to realistic human swipe velocity
        float stepMag = std::hypot(desiredDx, desiredDy);
        constexpr float kMaxStepPx = 95.0f;
        if (stepMag > kMaxStepPx) {
            float s = kMaxStepPx / stepMag;
            desiredDx *= s;
            desiredDy *= s;
        }

        float scrDx = 0.0f, scrDy = 0.0f;
        ApplyAxisFlags(desiredDx, desiredDy, cfg.axisFlags, scrDx, scrDy);

        float ax = std::clamp(cfg.anchorXNorm, 0.15f, 0.92f) * screenW;
        float ay = std::clamp(cfg.anchorYNorm, 0.18f, 0.85f) * screenH;
        float maxRad = std::clamp(cfg.dragRadiusPx, 60.0f, 280.0f);

        if (!mTouching) {
            TouchDownScreen(ax, ay, screenW, screenH, cfg.rotationMode, cfg.displayRot);
        }

        float nextX = mCurScrX + scrDx;
        float nextY = mCurScrY + scrDy;
        float offFromAnchor = std::hypot(nextX - ax, nextY - ay);
        bool outOfBounds = (offFromAnchor > maxRad) ||
                           (nextX < 36.0f || nextX > screenW - 36.0f ||
                            nextY < 36.0f || nextY > screenH - 36.0f);

        if (outOfBounds) {
            // Cleanly lift and re-anchor at center of safe drag zone on next frame
            Release();
            mReanchorPauseTicks = 1;
            return;
        }

        MoveToScreen(nextX, nextY, screenW, screenH, cfg.rotationMode, cfg.displayRot);
    }

    void FillTelemetry(Proto::TouchTelemetry& out) {
        ProbePanelOnce();
        out.calibState = mCalibState;
        out.touchReady = (mFd >= 0) ? 1 : 0;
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
    static constexpr const char* kVirtualDevName = "fts_ts_aux";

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

    void ProbeRealTouchDevice() {
        DIR* dir = opendir("/dev/input");
        if (!dir) return;

        struct dirent* ent = nullptr;
        char path[256]{};
        constexpr size_t kBitsPerLong = sizeof(unsigned long) * 8;
        constexpr size_t kAbsLongs = (ABS_MAX + kBitsPerLong) / kBitsPerLong;

        while ((ent = readdir(dir)) != nullptr) {
            if (strncmp(ent->d_name, "event", 5) != 0) continue;
            snprintf(path, sizeof(path), "/dev/input/%s", ent->d_name);
            int fd = open(path, O_RDONLY | O_NONBLOCK);
            if (fd < 0) continue;

            char devName[128]{};
            if (ioctl(fd, EVIOCGNAME(sizeof(devName) - 1), devName) >= 0) {
                if (strstr(devName, kVirtualDevName) != nullptr) {
                    close(fd);
                    continue;
                }
            }

            unsigned long absBits[kAbsLongs]{};
            if (ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(absBits)), absBits) >= 0) {
                if (TestBit(absBits, ABS_MT_POSITION_X) && TestBit(absBits, ABS_MT_POSITION_Y)) {
                    struct input_absinfo absX{}, absY{}, absSlot{};
                    if (ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &absX) == 0 &&
                        ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &absY) == 0 &&
                        absX.maximum > absX.minimum && absY.maximum > absY.minimum) {
                        mEvdevPath = path;
                        mPanelMinX = absX.minimum;
                        mPanelMaxX = absX.maximum;
                        mPanelMinY = absY.minimum;
                        mPanelMaxY = absY.maximum;
                        if (ioctl(fd, EVIOCGABS(ABS_MT_SLOT), &absSlot) == 0 && absSlot.maximum >= 4) {
                            mEvdevSlot = std::clamp<int32_t>(absSlot.maximum, 5, 9);
                        } else {
                            mEvdevSlot = 9;
                        }
                        close(fd);
                        closedir(dir);
                        return;
                    }
                }
            }
            close(fd);
        }
        closedir(dir);
    }

    bool InitUinput(float screenW, float screenH) {
        int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
        if (fd < 0) fd = open("/dev/input/uinput", O_WRONLY | O_NONBLOCK);
        if (fd < 0) return false;

        int32_t minX = mPanelMinX;
        int32_t maxX = mPanelMaxX;
        int32_t minY = mPanelMinY;
        int32_t maxY = mPanelMaxY;
        if (maxX <= minX || maxY <= minY) {
            // Fallback to portrait native dimensions derived from screenW/screenH
            int32_t shortSide = static_cast<int32_t>(std::min(screenW, screenH));
            int32_t longSide  = static_cast<int32_t>(std::max(screenW, screenH));
            minX = 0; maxX = std::max(720, shortSide) - 1;
            minY = 0; maxY = std::max(1280, longSide) - 1;
            mPanelMinX = minX; mPanelMaxX = maxX;
            mPanelMinY = minY; mPanelMaxY = maxY;
        }

        bool ok = true;
        (void)ioctl(fd, UI_SET_EVBIT, EV_SYN);
        ok = ok && (ioctl(fd, UI_SET_EVBIT, EV_KEY) == 0);
        ok = ok && (ioctl(fd, UI_SET_EVBIT, EV_ABS) == 0);
        ok = ok && (ioctl(fd, UI_SET_KEYBIT, BTN_TOUCH) == 0);
#if defined(UI_SET_PROPBIT) && defined(INPUT_PROP_DIRECT)
        (void)ioctl(fd, UI_SET_PROPBIT, INPUT_PROP_DIRECT);
#endif
        ok = ok && (ioctl(fd, UI_SET_ABSBIT, ABS_MT_SLOT) == 0);
        ok = ok && (ioctl(fd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID) == 0);
        ok = ok && (ioctl(fd, UI_SET_ABSBIT, ABS_MT_POSITION_X) == 0);
        ok = ok && (ioctl(fd, UI_SET_ABSBIT, ABS_MT_POSITION_Y) == 0);
        ok = ok && (ioctl(fd, UI_SET_ABSBIT, ABS_MT_TOUCH_MAJOR) == 0);

        struct uinput_user_dev uidev{};
        snprintf(uidev.name, UINPUT_MAX_NAME_SIZE, "%s", kVirtualDevName);
        uidev.id.bustype = BUS_VIRTUAL;
        uidev.id.vendor  = 0x18D1;
        uidev.id.product = 0x4EE7;
        uidev.id.version = 1;

        uidev.absmin[ABS_MT_SLOT]        = 0;
        uidev.absmax[ABS_MT_SLOT]        = 9;
        uidev.absmin[ABS_MT_TRACKING_ID] = 0;
        uidev.absmax[ABS_MT_TRACKING_ID] = 65535;
        uidev.absmin[ABS_MT_POSITION_X]  = minX;
        uidev.absmax[ABS_MT_POSITION_X]  = maxX;
        uidev.absmin[ABS_MT_POSITION_Y]  = minY;
        uidev.absmax[ABS_MT_POSITION_Y]  = maxY;
        uidev.absmin[ABS_MT_TOUCH_MAJOR] = 0;
        uidev.absmax[ABS_MT_TOUCH_MAJOR] = 255;

        if (!ok || write(fd, &uidev, sizeof(uidev)) != static_cast<ssize_t>(sizeof(uidev)) ||
            ioctl(fd, UI_DEV_CREATE) != 0) {
            close(fd);
            return false;
        }

        mFd = fd;
        mBackend = BACKEND_UINPUT;
        mWarmupTicks = 6; // ~120ms for Android EventHub/InputReader to bind new uinput node
        return true;
    }

    bool InitEvdev() {
        if (mEvdevPath.empty()) {
            ProbeRealTouchDevice();
        }
        if (mEvdevPath.empty()) return false;
        int fd = open(mEvdevPath.c_str(), O_RDWR | O_NONBLOCK);
        if (fd < 0) return false;
        mFd = fd;
        mBackend = BACKEND_EVDEV;
        mWarmupTicks = 0;
        return true;
    }

    // Resolve effective panel rotation: 0=0deg, 1=90deg (CCW standard landscape), 2=180deg, 3=270deg (reverse landscape)
    int ResolveRotation(uint8_t rotMode, uint8_t displayRot, float screenW, float screenH) const {
        if (rotMode >= 1 && rotMode <= 4) {
            return static_cast<int>(rotMode - 1);
        }
        // AUTO mode: compare panel aspect ratio vs logical screen aspect ratio
        int32_t spanX = mPanelMaxX - mPanelMinX;
        int32_t spanY = mPanelMaxY - mPanelMinY;
        bool panelIsPortrait = (spanX > 0 && spanY > 0 && spanX < spanY);
        bool screenIsLandscape = (screenW > screenH);

        if (panelIsPortrait && screenIsLandscape) {
            // Use live Android Surface.ROTATION_* if provided (1 = 90 deg, 3 = 270 deg)
            if (displayRot == 3) return 3;
            return 1; // Standard ROTATION_90
        }
        if (!panelIsPortrait && screenIsLandscape) {
            // Landscape-native panel (e.g. PC emulator / tablet)
            if (displayRot == 2) return 2;
            return 0;
        }
        if (displayRot <= 3) return static_cast<int>(displayRot);
        return 0;
    }

    void ScreenToPanel(float sx, float sy, float screenW, float screenH,
                       uint8_t rotMode, uint8_t displayRot, int32_t& outX, int32_t& outY) const {
        float u = std::clamp(sx / std::max(1.0f, screenW), 0.0f, 1.0f);
        float v = std::clamp(sy / std::max(1.0f, screenH), 0.0f, 1.0f);
        int rot = ResolveRotation(rotMode, displayRot, screenW, screenH);

        float pu = u, pv = v;
        if (rot == 1) {
            // ROTATION_90 (standard landscape: earpiece/notch on left)
            pu = 1.0f - v;
            pv = u;
        } else if (rot == 2) {
            // ROTATION_180
            pu = 1.0f - u;
            pv = 1.0f - v;
        } else if (rot == 3) {
            // ROTATION_270 (reverse landscape: earpiece/notch on right)
            pu = v;
            pv = 1.0f - u;
        }

        float spanX = static_cast<float>(std::max(1, mPanelMaxX - mPanelMinX));
        float spanY = static_cast<float>(std::max(1, mPanelMaxY - mPanelMinY));
        outX = std::clamp(mPanelMinX + static_cast<int32_t>(std::lround(pu * spanX)), mPanelMinX, mPanelMaxX);
        outY = std::clamp(mPanelMinY + static_cast<int32_t>(std::lround(pv * spanY)), mPanelMinY, mPanelMaxY);
    }

    void TouchDownScreen(float sx, float sy, float screenW, float screenH,
                         uint8_t rotMode, uint8_t displayRot) {
        if (mFd < 0) return;
        mCurScrX = sx;
        mCurScrY = sy;
        int32_t px = 0, py = 0;
        ScreenToPanel(sx, sy, screenW, screenH, rotMode, displayRot, px, py);

        mTrackId = (mTrackId >= 60000) ? 9001 : (mTrackId + 1);
        if (mBackend == BACKEND_UINPUT) {
            Emit(EV_ABS, ABS_MT_SLOT, 0);
            Emit(EV_ABS, ABS_MT_TRACKING_ID, mTrackId);
            Emit(EV_ABS, ABS_MT_POSITION_X, px);
            Emit(EV_ABS, ABS_MT_POSITION_Y, py);
            Emit(EV_ABS, ABS_MT_TOUCH_MAJOR, 12);
            Emit(EV_KEY, BTN_TOUCH, 1);
            Emit(EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV) {
            Emit(EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            Emit(EV_ABS, ABS_MT_TRACKING_ID, mTrackId);
            Emit(EV_ABS, ABS_MT_POSITION_X, px);
            Emit(EV_ABS, ABS_MT_POSITION_Y, py);
            Emit(EV_SYN, SYN_REPORT, 0);
        }
        mTouching = true;
    }

    void MoveToScreen(float sx, float sy, float screenW, float screenH,
                      uint8_t rotMode, uint8_t displayRot) {
        if (mFd < 0 || !mTouching) return;
        mCurScrX = sx;
        mCurScrY = sy;
        int32_t px = 0, py = 0;
        ScreenToPanel(sx, sy, screenW, screenH, rotMode, displayRot, px, py);

        if (mBackend == BACKEND_UINPUT) {
            Emit(EV_ABS, ABS_MT_SLOT, 0);
            Emit(EV_ABS, ABS_MT_POSITION_X, px);
            Emit(EV_ABS, ABS_MT_POSITION_Y, py);
            Emit(EV_SYN, SYN_REPORT, 0);
        } else if (mBackend == BACKEND_EVDEV) {
            Emit(EV_ABS, ABS_MT_SLOT, mEvdevSlot);
            Emit(EV_ABS, ABS_MT_POSITION_X, px);
            Emit(EV_ABS, ABS_MT_POSITION_Y, py);
            Emit(EV_SYN, SYN_REPORT, 0);
        }
    }

    void MoveByScreenDelta(float dx, float dy, float screenW, float screenH,
                           uint8_t rotMode, uint8_t displayRot) {
        float nx = std::clamp(mCurScrX + dx, 12.0f, std::max(13.0f, screenW - 12.0f));
        float ny = std::clamp(mCurScrY + dy, 12.0f, std::max(13.0f, screenH - 12.0f));
        MoveToScreen(nx, ny, screenW, screenH, rotMode, displayRot);
    }

    void Emit(uint16_t type, uint16_t code, int32_t value) {
        struct input_event ev{};
        ev.type = type;
        ev.code = code;
        ev.value = value;
        ssize_t n = write(mFd, &ev, sizeof(ev));
        (void)n;
    }

    int mFd = -1;
    uint8_t mBackend = BACKEND_NONE;
    bool mPreferUinput = true;
    bool mPanelProbed = false;
    std::string mEvdevPath;
    int32_t mPanelMinX = 0;
    int32_t mPanelMaxX = 0;
    int32_t mPanelMinY = 0;
    int32_t mPanelMaxY = 0;
    int32_t mEvdevSlot = 9;
    int32_t mTrackId = 9001;
    int mWarmupTicks = 0;
    int mReanchorPauseTicks = 0;

    bool mTouching = false;
    float mCurScrX = 0.0f;
    float mCurScrY = 0.0f;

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
    float    mCalibProjScale = 1000.0f;
    float    mSwipeX_dYaw = 0.0f;
    float    mSwipeX_dPitch = 0.0f;

    float    mCalibScaleX = 1.0f;
    float    mCalibScaleY = 1.0f;
    float    mDegPerPxX = 0.0f;
    float    mDegPerPxY = 0.0f;
    uint8_t  mDetectedAxisFlags = 0;
};
