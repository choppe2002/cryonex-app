#pragma once
#include <linux/input.h>
#include <fcntl.h>
#include <unistd.h>
#include <dirent.h>
#include <sys/ioctl.h>
#include <cstring>
#include <cstdio>
#include <cmath>
#include <algorithm>

/**
 * Lightweight /dev/input/event* touch-drag helper for aim assist.
 * Uses a dedicated multitouch slot (slot 9) so it does not collide with
 * finger slots 0..4, and releases cleanly on target loss or shutdown.
 */
class TouchAim {
public:
    ~TouchAim() { Close(); }

    bool Init() {
        if (mFd >= 0) return true;
        DIR* dir = opendir("/dev/input");
        if (!dir) return false;

        struct dirent* ent = nullptr;
        char path[256]{};
        while ((ent = readdir(dir)) != nullptr) {
            if (strncmp(ent->d_name, "event", 5) != 0) continue;
            snprintf(path, sizeof(path), "/dev/input/%s", ent->d_name);
            int fd = open(path, O_RDWR | O_NONBLOCK);
            if (fd < 0) continue;

            unsigned long absBits[(ABS_MAX + 63) / 64]{};
            if (ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(absBits)), absBits) >= 0) {
                bool hasX = (absBits[ABS_MT_POSITION_X / 64] >> (ABS_MT_POSITION_X % 64)) & 1;
                bool hasY = (absBits[ABS_MT_POSITION_Y / 64] >> (ABS_MT_POSITION_Y % 64)) & 1;
                if (hasX && hasY) {
                    struct input_absinfo absX{}, absY{};
                    if (ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &absX) == 0 &&
                        ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &absY) == 0 &&
                        absX.maximum > 0 && absY.maximum > 0) {
                        mFd = fd;
                        mMaxX = absX.maximum;
                        mMaxY = absY.maximum;
                        closedir(dir);
                        return true;
                    }
                }
            }
            close(fd);
        }
        closedir(dir);
        return false;
    }

    void Close() {
        Release();
        if (mFd >= 0) {
            close(mFd);
            mFd = -1;
        }
    }

    // Move aim toward (targetX, targetY) from screen center (cx, cy).
    // smooth >= 1.0f (higher = slower/smoother); uncalibrated sensitivity.
    void AimStep(float targetX, float targetY, float cx, float cy,
                 float screenW, float screenH, float smooth = 6.0f) {
        if (mFd < 0 && !Init()) return;
        if (screenW <= 1.0f || screenH <= 1.0f) return;

        float dx = (targetX - cx) / std::max(1.0f, smooth);
        float dy = (targetY - cy) / std::max(1.0f, smooth);
        if (std::fabs(dx) < 0.5f && std::fabs(dy) < 0.5f) return;

        // Anchor touch in right half of screen (camera drag zone)
        if (!mTouching) {
            mCurX = (screenW * 0.72f) * (static_cast<float>(mMaxX) / screenW);
            mCurY = (screenH * 0.50f) * (static_cast<float>(mMaxY) / screenH);
            SendEvent(EV_ABS, ABS_MT_SLOT, 9);
            SendEvent(EV_ABS, ABS_MT_TRACKING_ID, 9001);
            SendEvent(EV_ABS, ABS_MT_POSITION_X, static_cast<int32_t>(mCurX));
            SendEvent(EV_ABS, ABS_MT_POSITION_Y, static_cast<int32_t>(mCurY));
            SendEvent(EV_SYN, SYN_REPORT, 0);
            mTouching = true;
        }

        mCurX += dx * (static_cast<float>(mMaxX) / screenW);
        mCurY += dy * (static_cast<float>(mMaxY) / screenH);
        mCurX = std::clamp(mCurX, 10.0f, static_cast<float>(mMaxX - 10));
        mCurY = std::clamp(mCurY, 10.0f, static_cast<float>(mMaxY - 10));

        SendEvent(EV_ABS, ABS_MT_SLOT, 9);
        SendEvent(EV_ABS, ABS_MT_POSITION_X, static_cast<int32_t>(mCurX));
        SendEvent(EV_ABS, ABS_MT_POSITION_Y, static_cast<int32_t>(mCurY));
        SendEvent(EV_SYN, SYN_REPORT, 0);
    }

    void Release() {
        if (!mTouching || mFd < 0) return;
        SendEvent(EV_ABS, ABS_MT_SLOT, 9);
        SendEvent(EV_ABS, ABS_MT_TRACKING_ID, -1);
        SendEvent(EV_SYN, SYN_REPORT, 0);
        mTouching = false;
    }

private:
    void SendEvent(uint16_t type, uint16_t code, int32_t value) {
        struct input_event ev{};
        ev.type = type;
        ev.code = code;
        ev.value = value;
        ssize_t n = write(mFd, &ev, sizeof(ev));
        (void)n;
    }

    int mFd = -1;
    int32_t mMaxX = 0;
    int32_t mMaxY = 0;
    float mCurX = 0.0f;
    float mCurY = 0.0f;
    bool mTouching = false;
};
