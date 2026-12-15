package com.main;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.cryonex.app.R;
import com.esp.ESPView;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class FloatLogo extends Service {
    static {
        try {
            System.loadLibrary("cryonex");
        } catch (UnsatisfiedLinkError ignored) {}
    }

    public static native void SettingValue(int code, boolean value);
    public static native void SettingMemory(int code, boolean value);
    public static native void Range(int range);
    public static native void Target(int target);
    public static native void AimWhen(int when);
    public static native void AimBy(int by);
    public static native void SetTouchAimEnabled(boolean enabled);
    public static native void SetAimFilters(boolean ignoreKnocked, boolean ignoreBots, boolean useLead, int smoothness);
    public static native void SetTouchCalibration(float scaleX, float scaleY, float anchorX, float anchorY,
                                                  float dragRadius, float recoilComp, float deadzone,
                                                  int rotMode, int axisFlags);
    public static native int TriggerTouchCalib(int cmd);
    public static native float[] GetTouchTelemetry();

    public static volatile boolean isRunning = false;
    public static volatile boolean isTouchZoneMoving = false;
    private static volatile FloatLogo instance = null;

    private WindowManager windowManager;
    private WindowManager.LayoutParams params;
    private LinearLayout rootLayout;
    private LinearLayout menuWindow;
    private View touchZoneView;
    private WindowManager.LayoutParams touchZoneParams;
    private AimQuickIconView aimQuickIconView;
    private WindowManager.LayoutParams aimQuickIconParams;
    private TextView btnMoveLockZone;
    private final LinearLayout[] tabs = new LinearLayout[8];
    private final TextView[] tabBtns = new TextView[8];
    private TextView txtFloatShieldBadge;
    private TextView txtFloatShieldCounts;
    private TextView txtFloatShieldLog;
    private TextView txtFloatPanelTitle;
    private LinearLayout shieldPanelHost;
    private Button btnFloatOffsets;
    private TextView txtFloatOffsetStatus;
    private LinearLayout cardFloatMissingOffsets;
    private TextView txtMissingOffsetsTitle;
    private TextView txtMissingOffsetsDesc;
    private Button btnBannerScanOffsets;
    private volatile boolean offsetScanRunning = false;
    private Switch swFloatShield;
    private Switch swFloatCapturePrivacy;
    private Switch swFloatDotQuic;
    private Switch swFloatAutoArm;
    private Switch swFloatAutoClean;
    private Runnable refreshShieldProfileSeg;
    private boolean syncingFloatShield = false;
    private Button btnOverlayToggle;
    private TextView btnQuickFight;
    private TextView btnQuickAim;
    private TextView txtLiveState;
    private Switch swAimEnable;
    private Switch swAimLead;
    private Switch swTouchAim;
    private Switch swAimQuickIcon;
    private Switch swAimVisOnly;
    private Switch swTouchZone;
    private Switch swTouchSwapXY;
    private Switch swTouchInvX;
    private Switch swTouchInvY;
    private SeekBar sbAimFov;
    private TextView tvAimFovVal;
    private SeekBar sbAimSmooth;
    private TextView tvAimSmoothVal;
    private SeekBar sbTouchSensX;
    private TextView tvTouchSensXVal;
    private SeekBar sbTouchSensY;
    private TextView tvTouchSensYVal;
    private SeekBar sbTouchRadius;
    private TextView tvTouchRadiusVal;
    private SeekBar sbTouchDeadzone;
    private TextView tvTouchDeadzoneVal;
    private SeekBar sbTouchRecoil;
    private TextView tvTouchRecoilVal;
    private TextView txtTouchCalibStatus;
    private Runnable refreshAimBoneSeg;
    private boolean syncingAimUi = false;
    private boolean menuOpen = false;
    private int currentTab = 6;

    private final Handler calibPollHandler = new Handler(Looper.getMainLooper());
    private int pendingCalibSeq = 0;
    private int pendingCalibCmd = 0;
    private boolean calibPolling = false;
    private int calibPollTicks = 0;

    // Custom Canvas Floating Aim Quick-Toggle Icon:
    // Normal Crosshair (⊕) = Aim Paused | Kathiraya / Cross (✕) = Aim Active
    private final class AimQuickIconView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        AimQuickIconView(Context ctx) {
            super(ctx);
            bgPaint.setStyle(Paint.Style.FILL);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(dp(2));
            glowPaint.setStyle(Paint.Style.STROKE);
            glowPaint.setStrokeWidth(dp(4));
            glowPaint.setStrokeCap(Paint.Cap.ROUND);
            glyphPaint.setStyle(Paint.Style.STROKE);
            glyphPaint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float r = Math.min(w, h) * 0.5f - dp(3);
            boolean armed = CryonexConfig.aimQuickIconArmed;

            // Circular Aurora Glass dark background + status border ring
            bgPaint.setColor(armed ? 0xE8240A12 : 0xDE0E1424);
            canvas.drawCircle(cx, cy, r, bgPaint);

            ringPaint.setColor(armed ? 0xFFEF4444 : 0xCC38BDF8);
            canvas.drawCircle(cx, cy, r, ringPaint);

            if (armed) {
                // Active State: Bold Kathiraya (✕) -> Aim ACTIVE
                float arm = r * 0.44f;
                glowPaint.setColor(0x55EF4444);
                canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, glowPaint);
                canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, glowPaint);

                glyphPaint.setStrokeWidth(dp(3));
                glyphPaint.setColor(0xFFFCA5A5);
                canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, glyphPaint);
                canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, glyphPaint);
            } else {
                // Standby State: Crisp Normal Crosshair (⊕) -> Aim PAUSED
                float innerR = r * 0.36f;
                float outerLen = r * 0.62f;
                float gap = r * 0.16f;
                glyphPaint.setStrokeWidth(dp(2));
                glyphPaint.setColor(0xFFE2E8F0);
                canvas.drawCircle(cx, cy, innerR, glyphPaint);
                canvas.drawLine(cx - outerLen, cy, cx - gap, cy, glyphPaint);
                canvas.drawLine(cx + gap, cy, cx + outerLen, cy, glyphPaint);
                canvas.drawLine(cx, cy - outerLen, cx, cy - gap, glyphPaint);
                canvas.drawLine(cx, cy + gap, cx, cy + outerLen, glyphPaint);

                bgPaint.setColor(0xFF38BDF8);
                canvas.drawCircle(cx, cy, dp(2), bgPaint);
            }
        }
    }

    private void updateAimQuickIconVisibility() {
        if (windowManager == null) return;
        boolean shouldShow = CryonexConfig.touchAimEnabled && CryonexConfig.aimQuickIconEnabled;
        if (!shouldShow) {
            if (aimQuickIconView != null) {
                try { windowManager.removeView(aimQuickIconView); } catch (Throwable ignored) {}
                aimQuickIconView = null;
                aimQuickIconParams = null;
            }
            return;
        }
        if (aimQuickIconView != null) {
            aimQuickIconView.invalidate();
            return;
        }
        int sz = dp(52);
        aimQuickIconView = new AimQuickIconView(this);
        int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (CryonexConfig.hideFromCapture) {
            flags |= WindowManager.LayoutParams.FLAG_SECURE;
        }
        aimQuickIconParams = new WindowManager.LayoutParams(
                sz, sz, layoutType, flags, PixelFormat.TRANSLUCENT);
        aimQuickIconParams.dimAmount = 0f;
        aimQuickIconParams.setTitle("AimQuickToggle");
        Overlay.configureLayoutParamsPrivacy(aimQuickIconParams, CryonexConfig.hideFromCapture, CryonexConfig.trustedOverlay);
        aimQuickIconParams.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(dm);
        int defX = Math.max(dp(18), dm.widthPixels - sz - dp(24));
        int defY = Math.max(dp(72), dm.heightPixels / 2 - sz / 2);
        aimQuickIconParams.x = (CryonexConfig.aimQuickIconX >= 0) ? CryonexConfig.aimQuickIconX : defX;
        aimQuickIconParams.y = (CryonexConfig.aimQuickIconY >= 0) ? CryonexConfig.aimQuickIconY : defY;

        aimQuickIconView.setOnTouchListener(new View.OnTouchListener() {
            private int initX, initY;
            private float downX, downY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = aimQuickIconParams.x;
                        initY = aimQuickIconParams.y;
                        downX = event.getRawX();
                        downY = event.getRawY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - downX);
                        int dy = (int) (event.getRawY() - downY);
                        if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) dragged = true;
                        aimQuickIconParams.x = initX + dx;
                        aimQuickIconParams.y = initY + dy;
                        if (windowManager != null && aimQuickIconView != null) {
                            windowManager.updateViewLayout(aimQuickIconView, aimQuickIconParams);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragged) {
                            CryonexConfig.aimQuickIconArmed = !CryonexConfig.aimQuickIconArmed;
                            aimQuickIconView.invalidate();
                            syncTouchAimToNative();
                        } else {
                            CryonexConfig.aimQuickIconX = aimQuickIconParams.x;
                            CryonexConfig.aimQuickIconY = aimQuickIconParams.y;
                            save();
                        }
                        return true;
                }
                return false;
            }
        });
        Overlay.safeAddOverlayView(windowManager, aimQuickIconView, aimQuickIconParams);
    }

    public static void syncAimFromConfig() {
        FloatLogo inst = instance;
        if (inst != null && inst.rootLayout != null) {
            inst.rootLayout.post(() -> {
                inst.applyAimConfigToMenu();
                inst.updateAimQuickIconVisibility();
            });
        }
    }

    public static void requestAutoCalibration() {
        FloatLogo inst = instance;
        if (inst != null && inst.rootLayout != null) {
            inst.rootLayout.post(() -> inst.startTouchCalibCommand(1));
        }
    }

    public static void toggleMoveTouchZone() {
        FloatLogo inst = instance;
        if (inst != null && inst.rootLayout != null) {
            inst.rootLayout.post(inst::toggleMovableTouchZone);
        }
    }

    private void toggleMovableTouchZone() {
        if (isTouchZoneMoving) {
            lockTouchZone(true);
        } else {
            showMovableTouchZone();
        }
    }

    private void showMovableTouchZone() {
        if (windowManager == null) return;
        if (touchZoneView != null) {
            try { windowManager.removeView(touchZoneView); } catch (Throwable ignored) {}
            touchZoneView = null;
        }

        DisplayMetrics dm = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(dm);
        final int realW = Math.max(320, dm.widthPixels);
        final int realH = Math.max(320, dm.heightPixels);
        final int radPx = Math.max(50, Math.min(280, Math.round(CryonexConfig.touchDragRadius)));
        final int diam = radPx * 2;

        FrameLayout circle = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#38FACC15"));
        bg.setStroke(dp(2), Color.parseColor("#FFFACC15"));
        circle.setBackground(bg);

        // Center crosshair lines
        View hLine = new View(this);
        hLine.setBackgroundColor(Color.parseColor("#CCFACC15"));
        FrameLayout.LayoutParams hLp = new FrameLayout.LayoutParams(dp(26), dp(2), Gravity.CENTER);
        circle.addView(hLine, hLp);

        View vLine = new View(this);
        vLine.setBackgroundColor(Color.parseColor("#CCFACC15"));
        FrameLayout.LayoutParams vLp = new FrameLayout.LayoutParams(dp(2), dp(26), Gravity.CENTER);
        circle.addView(vLine, vLp);

        TextView lbl = new TextView(this);
        lbl.setText("DRAG ZONE");
        lbl.setTextColor(Color.parseColor("#FFFACC15"));
        lbl.setTextSize(9.5f);
        lbl.setTypeface(null, Typeface.BOLD);
        lbl.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams lblLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lblLp.topMargin = dp(10);
        circle.addView(lbl, lblLp);

        TextView lockPill = new TextView(this);
        lockPill.setText("✓ LOCK");
        lockPill.setTextColor(Color.parseColor("#FF080A10"));
        lockPill.setTextSize(10f);
        lockPill.setTypeface(null, Typeface.BOLD);
        lockPill.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable lpBg = new GradientDrawable();
        lpBg.setColor(Color.parseColor("#FF4ADE80"));
        lpBg.setCornerRadius(dp(10));
        lockPill.setBackground(lpBg);
        FrameLayout.LayoutParams lpLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lpLp.bottomMargin = dp(10);
        lockPill.setOnClickListener(v -> lockTouchZone(true));
        circle.addView(lockPill, lpLp);

        int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        int tzFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_FULLSCREEN;
        if (CryonexConfig.hideFromCapture) {
            tzFlags |= WindowManager.LayoutParams.FLAG_SECURE;
        }
        touchZoneParams = new WindowManager.LayoutParams(
                diam, diam,
                layoutType,
                tzFlags,
                PixelFormat.TRANSLUCENT
        );
        touchZoneParams.dimAmount = 0f;
        touchZoneParams.setTitle("TouchCalibration");
        Overlay.configureLayoutParamsPrivacy(touchZoneParams, CryonexConfig.hideFromCapture, CryonexConfig.trustedOverlay);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            touchZoneParams.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        touchZoneParams.gravity = Gravity.TOP | Gravity.START;
        int cxPx = Math.round(Math.max(0.12f, Math.min(0.92f, CryonexConfig.touchAnchorX)) * realW);
        int cyPx = Math.round(Math.max(0.15f, Math.min(0.88f, CryonexConfig.touchAnchorY)) * realH);
        touchZoneParams.x = cxPx - radPx;
        touchZoneParams.y = cyPx - radPx;

        circle.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float downX, downY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = touchZoneParams.x;
                        startY = touchZoneParams.y;
                        downX = event.getRawX();
                        downY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int curRad = touchZoneParams.width / 2;
                        int nx = startX + (int) (event.getRawX() - downX);
                        int ny = startY + (int) (event.getRawY() - downY);
                        int minCx = Math.round(realW * 0.12f);
                        int maxCx = Math.round(realW * 0.92f);
                        int minCy = Math.round(realH * 0.15f);
                        int maxCy = Math.round(realH * 0.88f);
                        int clampedCx = Math.max(minCx, Math.min(maxCx, nx + curRad));
                        int clampedCy = Math.max(minCy, Math.min(maxCy, ny + curRad));
                        touchZoneParams.x = clampedCx - curRad;
                        touchZoneParams.y = clampedCy - curRad;
                        CryonexConfig.touchAnchorX = clampedCx / (float) realW;
                        CryonexConfig.touchAnchorY = clampedCy / (float) realH;
                        if (windowManager != null && touchZoneView != null) {
                            windowManager.updateViewLayout(touchZoneView, touchZoneParams);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        save();
                        syncTouchAimToNative();
                        return true;
                }
                return false;
            }
        });

        try {
            touchZoneView = circle;
            Overlay.safeAddOverlayView(windowManager, touchZoneView, touchZoneParams);
            isTouchZoneMoving = true;
            refreshMoveLockButton();
            FloatAimbot.syncFromConfig();
            AppUpdater.showOverlayBanner(this, "Drag Touch Zone to an empty spot, then tap LOCK", AppUpdater.BANNER_INFO);
        } catch (Throwable t) {
            touchZoneView = null;
            isTouchZoneMoving = false;
        }
    }

    private void lockTouchZone(boolean showToast) {
        if (touchZoneView != null && windowManager != null) {
            try { windowManager.removeView(touchZoneView); } catch (Throwable ignored) {}
            touchZoneView = null;
        }
        if (aimQuickIconView != null && windowManager != null) {
            try { windowManager.removeView(aimQuickIconView); } catch (Throwable ignored) {}
            aimQuickIconView = null;
            aimQuickIconParams = null;
        }
        CryonexConfig.aimQuickIconArmed = false;
        isTouchZoneMoving = false;
        save();
        syncTouchAimToNative();
        refreshMoveLockButton();
        FloatAimbot.syncFromConfig();
        if (showToast) {
            AppUpdater.showOverlayBanner(this, "Touch Drag Zone locked ✓", AppUpdater.BANNER_SUCCESS);
        }
    }

    private void updateMovableTouchZoneRadius(int newRadiusPx) {
        if (!isTouchZoneMoving || touchZoneView == null || touchZoneParams == null || windowManager == null) return;
        int oldRad = touchZoneParams.width / 2;
        int cx = touchZoneParams.x + oldRad;
        int cy = touchZoneParams.y + oldRad;
        int rad = Math.max(50, Math.min(280, newRadiusPx));
        touchZoneParams.width = rad * 2;
        touchZoneParams.height = rad * 2;
        touchZoneParams.x = cx - rad;
        touchZoneParams.y = cy - rad;
        try {
            windowManager.updateViewLayout(touchZoneView, touchZoneParams);
        } catch (Throwable ignored) {}
    }

    private void refreshMoveLockButton() {
        if (btnMoveLockZone == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(7));
        if (isTouchZoneMoving) {
            btnMoveLockZone.setText("LOCK ZONE ✓");
            bg.setColor(Color.parseColor("#FF4ADE80"));
            btnMoveLockZone.setTextColor(Color.parseColor("#FF080A10"));
        } else {
            btnMoveLockZone.setText("MOVE ZONE");
            bg.setColor(Color.parseColor("#24FACC15"));
            bg.setStroke(dp(1), Color.parseColor("#88FACC15"));
            btnMoveLockZone.setTextColor(Color.parseColor("#FFFACC15"));
        }
        btnMoveLockZone.setBackground(bg);
    }

    private void applyAimConfigToMenu() {
        if (syncingAimUi) return;
        syncingAimUi = true;
        try {
            if (swAimEnable != null) swAimEnable.setChecked(CryonexConfig.aimVisualEnabled);
            if (swAimLead != null) swAimLead.setChecked(CryonexConfig.aimShowLead);
            if (swTouchAim != null) swTouchAim.setChecked(CryonexConfig.touchAimEnabled);
            if (swAimQuickIcon != null) swAimQuickIcon.setChecked(CryonexConfig.aimQuickIconEnabled);
            if (swAimVisOnly != null) swAimVisOnly.setChecked(CryonexConfig.aimVisibleOnly);
            if (swTouchZone != null) swTouchZone.setChecked(CryonexConfig.touchShowZone);
            if (swTouchSwapXY != null) swTouchSwapXY.setChecked(CryonexConfig.touchSwapXY);
            if (swTouchInvX != null) swTouchInvX.setChecked(CryonexConfig.touchInvertX);
            if (swTouchInvY != null) swTouchInvY.setChecked(CryonexConfig.touchInvertY);
            if (refreshAimBoneSeg != null) refreshAimBoneSeg.run();
            refreshMoveLockButton();
            int fov = Math.max(40, Math.min(400, (int) CryonexConfig.aimFovRadius));
            if (sbAimFov != null) sbAimFov.setProgress(fov - 40);
            if (tvAimFovVal != null) tvAimFovVal.setText(fov + "px");
            int sm = Math.max(1, Math.min(20, CryonexConfig.aimSmoothness));
            if (sbAimSmooth != null) sbAimSmooth.setProgress(sm - 1);
            if (tvAimSmoothVal != null) tvAimSmoothVal.setText(String.valueOf(sm));

            int sx = Math.max(10, Math.min(500, Math.round(CryonexConfig.touchSensX * 100f)));
            if (sbTouchSensX != null) sbTouchSensX.setProgress(sx - 10);
            if (tvTouchSensXVal != null) tvTouchSensXVal.setText(String.format(Locale.US, "%.2fx", sx / 100f));

            int sy = Math.max(10, Math.min(500, Math.round(CryonexConfig.touchSensY * 100f)));
            if (sbTouchSensY != null) sbTouchSensY.setProgress(sy - 10);
            if (tvTouchSensYVal != null) tvTouchSensYVal.setText(String.format(Locale.US, "%.2fx", sy / 100f));

            int rad = Math.max(50, Math.min(280, Math.round(CryonexConfig.touchDragRadius)));
            if (sbTouchRadius != null) sbTouchRadius.setProgress(rad - 50);
            if (tvTouchRadiusVal != null) tvTouchRadiusVal.setText(rad + "px");

            int dz = Math.max(0, Math.min(24, Math.round(CryonexConfig.touchDeadzone * 2f)));
            if (sbTouchDeadzone != null) sbTouchDeadzone.setProgress(dz);
            if (tvTouchDeadzoneVal != null) tvTouchDeadzoneVal.setText(String.format(Locale.US, "%.1fpx", dz * 0.5f));

            int rc = Math.max(0, Math.min(30, Math.round(CryonexConfig.touchRecoilComp)));
            if (sbTouchRecoil != null) sbTouchRecoil.setProgress(rc);
            if (tvTouchRecoilVal != null) tvTouchRecoilVal.setText(rc == 0 ? "Auto" : ("+" + rc));

            refreshTouchStatusCard(null);
        } finally {
            syncingAimUi = false;
        }
    }

    private void startTouchCalibCommand(int cmd) {
        if (!Overlay.isRunning) {
            AppUpdater.showOverlayBanner(this, "Start Overlay first before calibrating touch", AppUpdater.BANNER_INFO);
            return;
        }
        syncTouchAimToNative();
        int seq = 0;
        try {
            seq = TriggerTouchCalib(cmd);
        } catch (Throwable ignored) {}
        if (seq <= 0) {
            AppUpdater.showOverlayBanner(this, "Native bridge unavailable", AppUpdater.BANNER_ERROR);
            return;
        }
        pendingCalibSeq = seq;
        pendingCalibCmd = cmd;
        calibPollTicks = 0;
        if (cmd == 1) {
            ESPView.activeCalibState = 1;
            AppUpdater.showOverlayBanner(this, "Calibrating touch — keep hands off screen (~1.2s)...", AppUpdater.BANNER_LOADING);
        } else if (cmd == 3) {
            ESPView.activeCalibState = 8;
            AppUpdater.showOverlayBanner(this, "Running touch test swipe...", AppUpdater.BANNER_LOADING);
        } else if (cmd == 2) {
            ESPView.activeCalibState = 0;
        }
        startCalibPoller();
    }

    private void startCalibPoller() {
        calibPollHandler.removeCallbacks(calibPollTask);
        calibPolling = true;
        calibPollHandler.postDelayed(calibPollTask, 120L);
    }

    private final Runnable calibPollTask = new Runnable() {
        @Override
        public void run() {
            if (!isRunning || !calibPolling) return;
            calibPollTicks++;
            float[] tel = null;
            try {
                tel = GetTouchTelemetry();
            } catch (Throwable ignored) {}

            refreshTouchStatusCard(tel);

            if (tel != null && tel.length >= 11) {
                int state = Math.round(tel[0]);
                int seqAck = Math.round(tel[4]);
                ESPView.activeCalibState = state;

                if (pendingCalibSeq > 0 && seqAck == pendingCalibSeq) {
                    calibPolling = false;
                    pendingCalibSeq = 0;
                    ESPView.activeCalibState = 0;
                    if (pendingCalibCmd == 1 && state == 4) {
                        int detFlags = Math.round(tel[3]);
                        CryonexConfig.touchSensX = Math.max(0.10f, Math.min(5.0f, tel[5]));
                        CryonexConfig.touchSensY = Math.max(0.10f, Math.min(5.0f, tel[6]));
                        CryonexConfig.touchDegPerPxX = tel[7];
                        CryonexConfig.touchDegPerPxY = tel[8];
                        CryonexConfig.touchSwapXY = (detFlags & 1) != 0;
                        CryonexConfig.touchInvertX = (detFlags & 2) != 0;
                        CryonexConfig.touchInvertY = (detFlags & 4) != 0;
                        CryonexConfig.touchCalibrated = true;
                        save();
                        syncTouchAimToNative();
                        applyAimConfigToMenu();
                        FloatAimbot.syncFromConfig();
                        refreshTouchStatusCard(tel);
                        AppUpdater.showOverlayBanner(FloatLogo.this,
                                String.format(Locale.US, "Touch Calibrated! Gain X=%.2fx Y=%.2fx",
                                        CryonexConfig.touchSensX, CryonexConfig.touchSensY),
                                AppUpdater.BANNER_SUCCESS);
                    } else if (state == 5) {
                        AppUpdater.showOverlayBanner(FloatLogo.this, "Touch device failed — Root access required", AppUpdater.BANNER_ERROR);
                    } else if (state == 6) {
                        AppUpdater.showOverlayBanner(FloatLogo.this, "Enter Training Ground / Match first so camera is active", AppUpdater.BANNER_INFO);
                    } else if (state == 7) {
                        AppUpdater.showOverlayBanner(FloatLogo.this, "No camera motion detected — move Touch Zone off buttons & retry", AppUpdater.BANNER_ERROR);
                    } else if (pendingCalibCmd == 3) {
                        AppUpdater.showOverlayBanner(FloatLogo.this, "Touch test swipe complete", AppUpdater.BANNER_SUCCESS);
                    }
                    return;
                }
            }

            if (calibPollTicks >= 55) { // ~6.5s safety timeout
                calibPolling = false;
                pendingCalibSeq = 0;
                ESPView.activeCalibState = 0;
                refreshTouchStatusCard(tel);
                return;
            }
            calibPollHandler.postDelayed(this, 120L);
        }
    };

    private void refreshTouchStatusCard(float[] telIn) {
        if (txtTouchCalibStatus == null) return;
        float[] tel = telIn;
        if (tel == null) {
            try { tel = GetTouchTelemetry(); } catch (Throwable ignored) {}
        }
        int state = (tel != null && tel.length >= 11) ? Math.round(tel[0]) : 0;
        int backend = (tel != null && tel.length >= 11) ? Math.round(tel[2]) : 0;
        int pMaxX = (tel != null && tel.length >= 11) ? Math.round(tel[9]) : 0;
        int pMaxY = (tel != null && tel.length >= 11) ? Math.round(tel[10]) : 0;

        String bName = (backend == 1) ? "PROXY (MULTI-TOUCH)" : (backend == 2 ? "EVDEV FALLBACK" : "STANDBY");
        String panelStr = (pMaxX > 0 && pMaxY > 0) ? (pMaxX + "×" + pMaxY) : "Detecting";

        String statusLine;
        int col = Color.parseColor("#FF94A3B8");
        if (state == 1) {
            statusLine = "● CALIBRATING: Waiting for live camera...";
            col = Color.parseColor("#FFFACC15");
        } else if (state == 2) {
            statusLine = "● CALIBRATING: Measuring X swipe...";
            col = Color.parseColor("#FFFACC15");
        } else if (state == 3) {
            statusLine = "● CALIBRATING: Measuring Y swipe...";
            col = Color.parseColor("#FFFACC15");
        } else if (state == 8) {
            statusLine = "● TESTING: Injecting test swipe...";
            col = Color.parseColor("#FFA78BFA");
        } else if (state == 5) {
            statusLine = "✕ ERROR: Touch device denied (Root required)";
            col = Color.parseColor("#FFF87171");
        } else if (state == 6) {
            statusLine = "✕ ERROR: No live game camera (Enter Match)";
            col = Color.parseColor("#FFF87171");
        } else if (state == 7) {
            statusLine = "✕ ERROR: No camera motion (Check Touch Zone)";
            col = Color.parseColor("#FFF87171");
        } else if (CryonexConfig.touchCalibrated) {
            statusLine = String.format(Locale.US, "✓ CALIBRATED  •  X: %.2fx  Y: %.2fx",
                    CryonexConfig.touchSensX, CryonexConfig.touchSensY);
            col = Color.parseColor("#FF4ADE80");
        } else {
            statusLine = String.format(Locale.US, "● UNCALIBRATED  •  X: %.2fx  Y: %.2fx",
                    CryonexConfig.touchSensX, CryonexConfig.touchSensY);
            col = Color.parseColor("#FFCBD5E1");
        }

        String detail = "Backend: " + bName + "  |  Panel: " + panelStr;
        if (CryonexConfig.touchDegPerPxX > 0.001f) {
            detail += String.format(Locale.US, "  |  %.3f°/px", CryonexConfig.touchDegPerPxX);
        }
        txtTouchCalibStatus.setText(statusLine + "\n" + detail);
        txtTouchCalibStatus.setTextColor(col);
    }
    private final Handler authHeartbeat = new Handler(Looper.getMainLooper());
    private static final long HEARTBEAT_INTERVAL_MS = 5L * 60L * 1000L;
    private final Runnable authCheckTask = new Runnable() {
        @Override
        public void run() {
            if (!isRunning) return;
            new Thread(() -> {
                AuthManager.AuthResult res = AuthManager.verifySavedSession(FloatLogo.this);
                if (!res.ok && !AuthManager.isAuthorized()) {
                    authHeartbeat.post(() -> {
                        if (!isRunning) return;
                        AppUpdater.showOverlayBanner(FloatLogo.this,
                                res.disabled ? "Key disabled" : "Key expired",
                                AppUpdater.BANNER_ERROR);
                        AuthManager.enforceOrStopServices(FloatLogo.this);
                        stopSelf();
                    });
                } else if (isRunning) {
                    authHeartbeat.postDelayed(authCheckTask, HEARTBEAT_INTERVAL_MS);
                }
            }).start();
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    private void startForegroundNotification() {
        String channelId = "display_sync";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    channelId, "Display Sync", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, channelId)
                : new Notification.Builder(this);
        Notification n = nb.setContentTitle("Display Calibration")
                .setContentText("Display service active")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true)
                .build();
        startForeground(101, n);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundNotification();
        if (!AuthManager.restoreAuthIfNeeded(this)) {
            stopSelf();
            return;
        }
        try {
            CryonexConfig.load(this);
            RootShieldToolkit.protectProcessFromLmk(this);
            syncAllJniSettings();
            setTheme(R.style.Theme_Cryonex);
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

            int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            int wmFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            if (CryonexConfig.hideFromCapture) {
                wmFlags |= WindowManager.LayoutParams.FLAG_SECURE;
            }
            params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    layoutType,
                    wmFlags,
                    PixelFormat.TRANSLUCENT
            );
            params.dimAmount = 0f;
            params.setTitle("DisplayCalibration");
            Overlay.configureLayoutParamsPrivacy(params, CryonexConfig.hideFromCapture, CryonexConfig.trustedOverlay);
            params.gravity = Gravity.TOP | Gravity.START;
            params.x = dp(18);
            params.y = dp(64);

            buildUi();
            Overlay.safeAddOverlayView(windowManager, rootLayout, params);
            updateAimQuickIconVisibility();
            instance = this;
            isRunning = true;
            authHeartbeat.postDelayed(authCheckTask, HEARTBEAT_INTERVAL_MS);
            // Re-pin OOM protection shortly after launch (when user switches to PUBG)
            authHeartbeat.postDelayed(() -> {
                if (isRunning) RootShieldToolkit.protectProcessFromLmk(FloatLogo.this);
            }, 5000L);
            // If process was restarted by Android after lmkd kill, revive Overlay & reattach live Kernel Shield
            boolean shouldRunOverlay = getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                    .getBoolean("overlayShouldRun", false);
            if (shouldRunOverlay && !Overlay.isRunning) {
                Intent ov = new Intent(this, Overlay.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(ov);
                } else {
                    startService(ov);
                }
            }
            if (CryonexConfig.execMode == CryonexConfig.MODE_ROOT && CryonexConfig.firewallEnabled) {
                final String gPkg = VirtualSpaceManager.resolveInstalledPackage(this, CryonexConfig.gameVersion);
                new Thread(() -> RootIptablesFirewall.reattachOrRefresh(FloatLogo.this, gPkg), "cx-fw-reattach").start();
            }
            if (!RootShieldToolkit.hasOffsetsForGame(this, CryonexConfig.gameVersion)) {
                AppUpdater.showOverlayBanner(this,
                        "No offsets for PUBG " + CryonexConfig.getGameLabel(CryonexConfig.gameVersion)
                                + " — open menu & scan offsets first!",
                        AppUpdater.BANNER_INFO);
            }
        } catch (Throwable t) {
            AppUpdater.showOverlayBanner(this, "FloatLogo error: " + t.getMessage(), AppUpdater.BANNER_ERROR);
            stopSelf();
        }
    }

    private View.OnTouchListener makeDragListener(boolean clickTogglesMenu) {
        return new View.OnTouchListener() {
            private int initX, initY;
            private float touchX, touchY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = params.x;
                        initY = params.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - touchX);
                        int dy = (int) (event.getRawY() - touchY);
                        if (Math.abs(dx) > 8 || Math.abs(dy) > 8) moved = true;
                        params.x = initX + dx;
                        params.y = initY + dy;
                        if (windowManager != null && rootLayout != null) {
                            windowManager.updateViewLayout(rootLayout, params);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (clickTogglesMenu && !moved) toggleMenu();
                        return true;
                }
                return false;
            }
        };
    }

    private void buildUi() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);

        // 1. Draggable CX Floating Icon (Unified Glowing Circular Logo)
        FrameLayout cxIcon = new FrameLayout(this);
        int iconPx = dp(54);
        cxIcon.setLayoutParams(new LinearLayout.LayoutParams(iconPx, iconPx));
        cxIcon.setBackgroundResource(R.drawable.logo_glow_circle);
        int iconPad = dp(9);
        cxIcon.setPadding(iconPad, iconPad, iconPad, iconPad);
        ImageView cxLogoImg = new ImageView(this);
        cxLogoImg.setImageResource(R.drawable.cx_logo);
        cxLogoImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cxLogoImg.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            cxLogoImg.setClipToOutline(true);
            cxIcon.setElevation(dp(8));
        }
        cxIcon.addView(cxLogoImg, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        cxIcon.setOnTouchListener(makeDragListener(true));

        // Responsive menu size (never clips on compact landscape or portrait displays)
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int menuW = Math.min(dp(420), (int) (dm.widthPixels * 0.90f));
        int menuH = Math.min(dp(336), (int) (dm.heightPixels * 0.72f));
        menuW = Math.max(dp(310), menuW);
        menuH = Math.max(dp(250), menuH);

        // 2. Cryonex Aurora Glass 8-Tab Menu Window
        menuWindow = new LinearLayout(this);
        menuWindow.setOrientation(LinearLayout.VERTICAL);
        menuWindow.setVisibility(View.GONE);
        menuWindow.setAlpha(CryonexConfig.menuOpacity / 100f);
        GradientDrawable winBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#F2161B2E"), Color.parseColor("#F70B0E18")});
        winBg.setStroke(dp(1), Color.parseColor("#668B5CF6"));
        winBg.setCornerRadius(dp(16));
        menuWindow.setBackground(winBg);
        menuWindow.setElevation(dp(10));
        LinearLayout.LayoutParams winLp = new LinearLayout.LayoutParams(menuW, menuH);
        winLp.topMargin = dp(6);
        menuWindow.setLayoutParams(winLp);

        // Draggable Top Header Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable topBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#FF12172A"), Color.parseColor("#FF0B0E1A")});
        topBg.setCornerRadii(new float[]{dp(16), dp(16), dp(16), dp(16), 0, 0, 0, 0});
        topBar.setBackground(topBg);
        topBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        topBar.setOnTouchListener(makeDragListener(false));

        // Mini circular logo badge in menu header
        FrameLayout miniHalo = new FrameLayout(this);
        miniHalo.setBackgroundResource(R.drawable.logo_glow_circle);
        int mPad = dp(3);
        miniHalo.setPadding(mPad, mPad, mPad, mPad);
        ImageView miniLogo = new ImageView(this);
        miniLogo.setImageResource(R.drawable.cx_logo);
        miniLogo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            miniLogo.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            miniLogo.setClipToOutline(true);
        }
        miniHalo.addView(miniLogo, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams mhLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        mhLp.rightMargin = dp(7);
        topBar.addView(miniHalo, mhLp);

        TextView title = new TextView(this);
        title.setText("CRYONEX V" + com.cryonex.app.BuildConfig.VERSION_NAME);
        title.setTextColor(Color.parseColor("#FFF8FAFC"));
        title.setTextSize(12f);
        title.setLetterSpacing(0.08f);
        title.setTypeface(null, Typeface.BOLD);
        topBar.addView(title);

        txtLiveState = new TextView(this);
        txtLiveState.setTextSize(9.5f);
        txtLiveState.setTypeface(null, Typeface.BOLD);
        txtLiveState.setPadding(dp(8), dp(2), dp(8), dp(2));
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        stLp.leftMargin = dp(8);
        txtLiveState.setLayoutParams(stLp);
        topBar.addView(txtLiveState);

        btnQuickAim = new TextView(this);
        btnQuickAim.setText("AIM HUD");
        btnQuickAim.setTextSize(9.5f);
        btnQuickAim.setTypeface(null, Typeface.BOLD);
        btnQuickAim.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams qaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qaLp.rightMargin = dp(6);
        btnQuickAim.setLayoutParams(qaLp);
        btnQuickAim.setOnClickListener(v -> {
            if (!FloatAimbot.isRunning) {
                startService(new Intent(this, FloatAimbot.class));
            } else {
                stopService(new Intent(this, FloatAimbot.class));
            }
            btnQuickAim.postDelayed(this::refreshHeaderBadges, 120L);
        });
        topBar.addView(btnQuickAim);

        btnQuickFight = new TextView(this);
        btnQuickFight.setText("FIGHT");
        btnQuickFight.setTextSize(9.5f);
        btnQuickFight.setTypeface(null, Typeface.BOLD);
        btnQuickFight.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams qfLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qfLp.rightMargin = dp(6);
        btnQuickFight.setLayoutParams(qfLp);
        btnQuickFight.setOnClickListener(v -> {
            CryonexConfig.fightMode = !CryonexConfig.fightMode;
            try { SettingValue(14, CryonexConfig.fightMode); } catch (Throwable ignored) {}
            save();
            refreshHeaderBadges();
            AppUpdater.showOverlayBanner(this, CryonexConfig.fightMode ? "Fight Mode ON" : "Fight Mode OFF", AppUpdater.BANNER_INFO);
        });
        topBar.addView(btnQuickFight);

        TextView btnMin = new TextView(this);
        btnMin.setText("✕");
        btnMin.setTextColor(Color.parseColor("#FFF87171"));
        btnMin.setTextSize(15f);
        btnMin.setPadding(dp(6), 0, dp(4), 0);
        btnMin.setOnClickListener(v -> toggleMenu());
        topBar.addView(btnMin);
        menuWindow.addView(topBar);

        // Subtle Aurora violet divider
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#338B5CF6"));
        divider.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
        menuWindow.addView(divider);

        // Missing Offsets Prompt Banner (shown automatically for game versions without offsets)
        cardFloatMissingOffsets = new LinearLayout(this);
        cardFloatMissingOffsets.setOrientation(LinearLayout.HORIZONTAL);
        cardFloatMissingOffsets.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable missBg = new GradientDrawable();
        missBg.setColor(Color.parseColor("#FF241A0B"));
        missBg.setStroke(dp(1), Color.parseColor("#FFFACC15"));
        missBg.setCornerRadius(dp(9));
        cardFloatMissingOffsets.setBackground(missBg);
        cardFloatMissingOffsets.setPadding(dp(9), dp(7), dp(9), dp(7));
        LinearLayout.LayoutParams missLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        missLp.setMargins(dp(8), dp(6), dp(8), dp(2));
        cardFloatMissingOffsets.setLayoutParams(missLp);
        cardFloatMissingOffsets.setVisibility(View.GONE);

        LinearLayout missTextCol = new LinearLayout(this);
        missTextCol.setOrientation(LinearLayout.VERTICAL);
        missTextCol.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        txtMissingOffsetsTitle = new TextView(this);
        txtMissingOffsetsTitle.setText("⚠ SCAN OFFSETS FIRST");
        txtMissingOffsetsTitle.setTextColor(Color.parseColor("#FFFACC15"));
        txtMissingOffsetsTitle.setTextSize(10f);
        txtMissingOffsetsTitle.setTypeface(null, Typeface.BOLD);
        missTextCol.addView(txtMissingOffsetsTitle);

        txtMissingOffsetsDesc = new TextView(this);
        txtMissingOffsetsDesc.setText("No offsets loaded for this version. Enter Lobby / Training Ground and tap Scan (auto-uploads to GitHub).");
        txtMissingOffsetsDesc.setTextColor(Color.parseColor("#FFE2E8F0"));
        txtMissingOffsetsDesc.setTextSize(9f);
        missTextCol.addView(txtMissingOffsetsDesc);
        cardFloatMissingOffsets.addView(missTextCol);

        btnBannerScanOffsets = makeActionBtn("SCAN", "#FFFACC15", "#FF080A10");
        LinearLayout.LayoutParams bsoLp = new LinearLayout.LayoutParams(dp(64), dp(30));
        bsoLp.leftMargin = dp(8);
        btnBannerScanOffsets.setLayoutParams(bsoLp);
        btnBannerScanOffsets.setTextSize(9.5f);
        btnBannerScanOffsets.setPadding(0, 0, 0, 0);
        btnBannerScanOffsets.setOnClickListener(v -> runFloatOffsetSync());
        cardFloatMissingOffsets.addView(btnBannerScanOffsets);
        menuWindow.addView(cardFloatMissingOffsets);

        // Body: Left Sidebar + Right Scrollable Content
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        ScrollView sidebarScroll = new ScrollView(this);
        sidebarScroll.setVerticalScrollBarEnabled(false);
        sidebarScroll.setBackgroundColor(Color.parseColor("#FF0B0F1A"));
        sidebarScroll.setLayoutParams(new LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.MATCH_PARENT));

        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setPadding(dp(6), dp(8), dp(6), dp(8));

        String[] names = { "Visual", "Aiming", "Colors", "Loot", "Vehicles", "Perf", "Engine", "Shield" };
        for (int i = 0; i < 8; i++) {
            final int idx = i;
            tabBtns[i] = makeTabButton(names[i]);
            tabBtns[i].setOnClickListener(v -> selectTab(idx));
            sidebar.addView(tabBtns[i]);

            tabs[i] = new LinearLayout(this);
            tabs[i].setOrientation(LinearLayout.VERTICAL);
        }
        sidebarScroll.addView(sidebar);
        body.addView(sidebarScroll);

        ScrollView contentScroll = new ScrollView(this);
        contentScroll.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        contentScroll.setPadding(dp(12), dp(8), dp(12), dp(10));

        LinearLayout contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);

        // --- TAB 0: VISUAL & RADAR ---
        addHeader(tabs[0], "Player Info & Visuals");
        addToggle(tabs[0], "ESP Box", CryonexConfig.showBox, c -> { CryonexConfig.showBox = c; save(); });
        addToggle(tabs[0], "Corner Box Style", CryonexConfig.cornerBox, c -> { CryonexConfig.cornerBox = c; save(); });
        addToggle(tabs[0], "Box Fill Tint", CryonexConfig.boxFill, c -> { CryonexConfig.boxFill = c; save(); });
        addToggle(tabs[0], "Bone Skeleton", CryonexConfig.showSkeleton, c -> { CryonexConfig.showSkeleton = c; save(); });
        addToggle(tabs[0], "Bone Joint Dots", CryonexConfig.showBoneJoints, c -> { CryonexConfig.showBoneJoints = c; save(); });
        addToggle(tabs[0], "Head Circle", CryonexConfig.showHead, c -> { CryonexConfig.showHead = c; save(); });
        addToggle(tabs[0], "Health Bar", CryonexConfig.showHealth, c -> { CryonexConfig.showHealth = c; save(); });
        addToggle(tabs[0], "HP Number On Bar", CryonexConfig.showHpNumber, c -> { CryonexConfig.showHpNumber = c; save(); });
        addSegmented(tabs[0], "Health Bar Style", new String[]{"TOP BAR", "SIDE BAR"}, CryonexConfig.hpBarTop ? 0 : 1, idx -> {
            CryonexConfig.hpBarTop = (idx == 0);
            save();
        });
        addToggle(tabs[0], "Player Name", CryonexConfig.showPlayerName, c -> { CryonexConfig.showPlayerName = c; save(); });
        addToggle(tabs[0], "Squad / Team ID Badge", CryonexConfig.showTeamBadge, c -> { CryonexConfig.showTeamBadge = c; save(); });
        addToggle(tabs[0], "Show Teams Count (HUD)", CryonexConfig.showTeamsCount, c -> { CryonexConfig.showTeamsCount = c; save(); });
        addToggle(tabs[0], "Enemy Weapon & Clip Ammo", CryonexConfig.showEnemyWeapon, c -> { CryonexConfig.showEnemyWeapon = c; save(); });
        addToggle(tabs[0], "Enemy Pose & VIS Status", CryonexConfig.showEnemyStatus, c -> { CryonexConfig.showEnemyStatus = c; save(); });
        addToggle(tabs[0], "Visibility Colors (LOS)", CryonexConfig.showVisibleHighlight, c -> { CryonexConfig.showVisibleHighlight = c; save(); });
        addToggle(tabs[0], "Aiming At You Alert", CryonexConfig.showAimingAtYou, c -> { CryonexConfig.showAimingAtYou = c; save(); });
        addToggle(tabs[0], "360° Off-Screen Alert", CryonexConfig.showAlert360, c -> {
            CryonexConfig.showAlert360 = c;
            try { SettingValue(13, c); } catch (Throwable ignored) {}
            save();
        });
        addToggle(tabs[0], "Grenade Danger Banner", CryonexConfig.showGrenadeBanner, c -> { CryonexConfig.showGrenadeBanner = c; save(); });
        addToggle(tabs[0], "Fight Mode (Hide Loot/Veh)", CryonexConfig.fightMode, c -> {
            CryonexConfig.fightMode = c;
            try { SettingValue(14, c); } catch (Throwable ignored) {}
            refreshHeaderBadges();
            save();
        });
        addToggle(tabs[0], "Snaplines", CryonexConfig.showLine, c -> { CryonexConfig.showLine = c; save(); });
        int curOrigin = CryonexConfig.lineFromBottom ? 2 : (CryonexConfig.lineFromMiddle ? 1 : 0);
        addSegmented(tabs[0], "Snapline Origin", new String[]{"TOP", "CENTER", "BOTTOM"}, curOrigin, idx -> {
            CryonexConfig.lineFromMiddle = (idx == 1);
            CryonexConfig.lineFromBottom = (idx == 2);
            save();
        });
        addToggle(tabs[0], "Distance Labels", CryonexConfig.showDistance, c -> { CryonexConfig.showDistance = c; save(); });
        addSlider(tabs[0], "Max Player Distance", 100, 500, (int) CryonexConfig.maxDistance, "m", v -> { CryonexConfig.maxDistance = v; save(); });

        addHeader(tabs[0], "2D Tactical Mini-Radar");
        addToggle(tabs[0], "Enable 2D Mini-Radar", CryonexConfig.showRadar, c -> { CryonexConfig.showRadar = c; save(); });
        addSlider(tabs[0], "Radar Range", 60, 300, (int) CryonexConfig.radarRange, "m", v -> { CryonexConfig.radarRange = v; save(); });
        addSlider(tabs[0], "Radar Size", 88, 160, CryonexConfig.radarSize, "dp", v -> { CryonexConfig.radarSize = v; save(); });

        addHeader(tabs[0], "Bot Filters");
        addToggle(tabs[0], "Ignore Bot Box", CryonexConfig.ignoreBotBox, c -> { CryonexConfig.ignoreBotBox = c; save(); });
        addToggle(tabs[0], "Ignore Bot Skeleton", CryonexConfig.ignoreBotSkeleton, c -> { CryonexConfig.ignoreBotSkeleton = c; save(); });
        addToggle(tabs[0], "Ignore Bot Snapline", CryonexConfig.ignoreBotLine, c -> { CryonexConfig.ignoreBotLine = c; save(); });
        addToggle(tabs[0], "Ignore Bot Health", CryonexConfig.ignoreBotHealth, c -> { CryonexConfig.ignoreBotHealth = c; save(); });

        // --- TAB 1: AIMING & TOUCH CALIBRATION ---
        addHeader(tabs[1], "Touch Aimbot & Calibration");
        swTouchAim = addToggle(tabs[1], "Enable Touch Aimbot (Root)", CryonexConfig.touchAimEnabled, c -> {
            if (syncingAimUi) return;
            CryonexConfig.touchAimEnabled = c;
            if (!c) CryonexConfig.aimQuickIconArmed = false;
            save();
            updateAimQuickIconVisibility();
            syncTouchAimToNative();
            FloatAimbot.syncFromConfig();
            refreshTouchStatusCard(null);
        });
        swAimQuickIcon = addToggle(tabs[1], "Floating Aim Quick Icon (⊕ / ✕)", CryonexConfig.aimQuickIconEnabled, c -> {
            if (syncingAimUi) return;
            CryonexConfig.aimQuickIconEnabled = c;
            if (c) CryonexConfig.aimQuickIconArmed = false;
            save();
            updateAimQuickIconVisibility();
            syncTouchAimToNative();
        });
        swAimVisOnly = addToggle(tabs[1], "Aim Visible Only (LOS)", CryonexConfig.aimVisibleOnly, c -> {
            if (syncingAimUi) return;
            CryonexConfig.aimVisibleOnly = c;
            try { SettingValue(22, c); } catch (Throwable ignored) {}
            save();
        });

        txtTouchCalibStatus = new TextView(this);
        txtTouchCalibStatus.setTextSize(10f);
        txtTouchCalibStatus.setTypeface(null, Typeface.BOLD);
        txtTouchCalibStatus.setPadding(dp(9), dp(7), dp(9), dp(7));
        GradientDrawable statusBg = new GradientDrawable();
        statusBg.setColor(Color.parseColor("#FF0E1324"));
        statusBg.setStroke(dp(1), Color.parseColor("#558B5CF6"));
        statusBg.setCornerRadius(dp(9));
        txtTouchCalibStatus.setBackground(statusBg);
        LinearLayout.LayoutParams cstLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cstLp.topMargin = dp(4);
        cstLp.bottomMargin = dp(6);
        txtTouchCalibStatus.setLayoutParams(cstLp);
        tabs[1].addView(txtTouchCalibStatus);
        refreshTouchStatusCard(null);

        LinearLayout calibBtnRow = new LinearLayout(this);
        calibBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cbrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cbrLp.bottomMargin = dp(6);
        calibBtnRow.setLayoutParams(cbrLp);

        TextView btnAutoCalib = makePresetChip("AUTO CALIBRATE");
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.8f);
        acLp.rightMargin = dp(5);
        btnAutoCalib.setLayoutParams(acLp);
        GradientDrawable acBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#FF6366F1"), Color.parseColor("#FF8B5CF6")});
        acBg.setCornerRadius(dp(8));
        btnAutoCalib.setBackground(acBg);
        btnAutoCalib.setTextColor(Color.parseColor("#FFF8FAFC"));
        btnAutoCalib.setOnClickListener(v -> startTouchCalibCommand(1));

        TextView btnTestSwipe = makePresetChip("TEST");
        btnTestSwipe.setOnClickListener(v -> startTouchCalibCommand(3));

        TextView btnResetCalib = makePresetChip("RESET");
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnResetCalib.setLayoutParams(rcLp);
        btnResetCalib.setTextColor(Color.parseColor("#FFF87171"));
        btnResetCalib.setOnClickListener(v -> {
            CryonexConfig.resetTouchCalibration(this);
            syncTouchAimToNative();
            startTouchCalibCommand(2);
            applyAimConfigToMenu();
            FloatAimbot.syncFromConfig();
            AppUpdater.showOverlayBanner(this, "Touch calibration reset to defaults", AppUpdater.BANNER_INFO);
        });

        calibBtnRow.addView(btnAutoCalib);
        calibBtnRow.addView(btnTestSwipe);
        calibBtnRow.addView(btnResetCalib);
        tabs[1].addView(calibBtnRow);

        // Interactive Move / Lock Touch Drag Zone Row
        LinearLayout zoneRow = new LinearLayout(this);
        zoneRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams zrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        zrLp.bottomMargin = dp(6);
        zoneRow.setLayoutParams(zrLp);

        btnMoveLockZone = makePresetChip("MOVE ZONE");
        LinearLayout.LayoutParams mlLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnMoveLockZone.setLayoutParams(mlLp);
        btnMoveLockZone.setPadding(dp(6), dp(8), dp(6), dp(8));
        btnMoveLockZone.setOnClickListener(v -> toggleMovableTouchZone());
        refreshMoveLockButton();
        zoneRow.addView(btnMoveLockZone);
        tabs[1].addView(zoneRow);

        swTouchZone = addToggle(tabs[1], "Show Touch Drag Zone", CryonexConfig.touchShowZone, c -> {
            if (syncingAimUi) return;
            CryonexConfig.touchShowZone = c;
            save();
        });

        int initSensX = Math.max(10, Math.min(500, Math.round(CryonexConfig.touchSensX * 100f)));
        SliderViews sensXSlider = addSlider(tabs[1], "Touch Gain X (Calibrated)", 10, 500, initSensX, "%", v -> {
            if (syncingAimUi) return;
            CryonexConfig.touchSensX = v / 100f;
            if (tvTouchSensXVal != null) tvTouchSensXVal.setText(String.format(Locale.US, "%.2fx", v / 100f));
            syncTouchAimToNative();
            refreshTouchStatusCard(null);
        });
        sbTouchSensX = sensXSlider.seekBar;
        tvTouchSensXVal = sensXSlider.valView;
        tvTouchSensXVal.setText(String.format(Locale.US, "%.2fx", initSensX / 100f));

        int initSensY = Math.max(10, Math.min(500, Math.round(CryonexConfig.touchSensY * 100f)));
        SliderViews sensYSlider = addSlider(tabs[1], "Touch Gain Y (Calibrated)", 10, 500, initSensY, "%", v -> {
            if (syncingAimUi) return;
            CryonexConfig.touchSensY = v / 100f;
            if (tvTouchSensYVal != null) tvTouchSensYVal.setText(String.format(Locale.US, "%.2fx", v / 100f));
            syncTouchAimToNative();
            refreshTouchStatusCard(null);
        });
        sbTouchSensY = sensYSlider.seekBar;
        tvTouchSensYVal = sensYSlider.valView;
        tvTouchSensYVal.setText(String.format(Locale.US, "%.2fx", initSensY / 100f));

        SliderViews radSlider = addSlider(tabs[1], "Drag Zone Radius", 50, 280, Math.round(CryonexConfig.touchDragRadius), "px", v -> {
            if (syncingAimUi) return;
            CryonexConfig.touchDragRadius = v;
            updateMovableTouchZoneRadius(v);
            syncTouchAimToNative();
        });
        sbTouchRadius = radSlider.seekBar;
        tvTouchRadiusVal = radSlider.valView;

        int initDz = Math.max(0, Math.min(24, Math.round(CryonexConfig.touchDeadzone * 2f)));
        SliderViews dzSlider = addSlider(tabs[1], "Aim Deadzone", 0, 24, initDz, "", v -> {
            if (syncingAimUi) return;
            CryonexConfig.touchDeadzone = v * 0.5f;
            if (tvTouchDeadzoneVal != null) tvTouchDeadzoneVal.setText(String.format(Locale.US, "%.1fpx", v * 0.5f));
            syncTouchAimToNative();
        });
        sbTouchDeadzone = dzSlider.seekBar;
        tvTouchDeadzoneVal = dzSlider.valView;
        tvTouchDeadzoneVal.setText(String.format(Locale.US, "%.1fpx", initDz * 0.5f));

        int initRc = Math.max(0, Math.min(30, Math.round(CryonexConfig.touchRecoilComp)));
        SliderViews recSlider = addSlider(tabs[1], "Spray Recoil Control (Auto+Y)", 0, 30, initRc, "", v -> {
            if (syncingAimUi) return;
            CryonexConfig.touchRecoilComp = v;
            if (tvTouchRecoilVal != null) tvTouchRecoilVal.setText(v == 0 ? "Auto" : ("+" + v));
            syncTouchAimToNative();
        });
        sbTouchRecoil = recSlider.seekBar;
        tvTouchRecoilVal = recSlider.valView;
        tvTouchRecoilVal.setText(initRc == 0 ? "Auto" : ("+" + initRc));

        swTouchSwapXY = addToggle(tabs[1], "Swap Touch X / Y Axes", CryonexConfig.touchSwapXY, c -> {
            if (syncingAimUi) return;
            CryonexConfig.touchSwapXY = c;
            save();
            syncTouchAimToNative();
        });
        swTouchInvX = addToggle(tabs[1], "Invert Horizontal (X)", CryonexConfig.touchInvertX, c -> {
            if (syncingAimUi) return;
            CryonexConfig.touchInvertX = c;
            save();
            syncTouchAimToNative();
        });
        swTouchInvY = addToggle(tabs[1], "Invert Vertical (Y)", CryonexConfig.touchInvertY, c -> {
            if (syncingAimUi) return;
            CryonexConfig.touchInvertY = c;
            save();
            syncTouchAimToNative();
        });

        addHeader(tabs[1], "Target Tracking & Visuals");
        swAimEnable = addToggle(tabs[1], "Enable Target Overlay", CryonexConfig.aimVisualEnabled, c -> {
            if (syncingAimUi) return;
            CryonexConfig.aimVisualEnabled = c;
            try { SettingValue(12, c); } catch (Throwable ignored) {}
            save();
            FloatAimbot.syncFromConfig();
        });
        addToggle(tabs[1], "Show Dynamic FOV Ring", CryonexConfig.aimShowFov, c -> { CryonexConfig.aimShowFov = c; save(); });
        addToggle(tabs[1], "Target Lock Line & Anchor", CryonexConfig.aimShowLine, c -> { CryonexConfig.aimShowLine = c; save(); });
        swAimLead = addToggle(tabs[1], "Moving & Vehicle Prediction", CryonexConfig.aimShowLead, c -> {
            if (syncingAimUi) return;
            CryonexConfig.aimShowLead = c;
            save();
            syncTouchAimToNative();
            FloatAimbot.syncFromConfig();
        });
        addToggle(tabs[1], "Lock Telemetry HUD Pill", CryonexConfig.aimShowTelemetry, c -> { CryonexConfig.aimShowTelemetry = c; save(); });
        addToggle(tabs[1], "Ignore Knocked Targets", CryonexConfig.aimIgnoreKnocked, c -> {
            CryonexConfig.aimIgnoreKnocked = c;
            save();
            syncTouchAimToNative();
        });
        addToggle(tabs[1], "Ignore Bots", CryonexConfig.aimIgnoreBots, c -> {
            CryonexConfig.aimIgnoreBots = c;
            save();
            syncTouchAimToNative();
        });
        addToggle(tabs[1], "Skip Targets Behind Smoke", CryonexConfig.aimSkipSmoke, c -> {
            CryonexConfig.aimSkipSmoke = c;
            try { SettingValue(17, c); } catch (Throwable ignored) {}
            save();
        });
        addToggle(tabs[1], "Smart Recoil (Weapon / Scope / Dist)", CryonexConfig.perWeaponRecoil, c -> {
            CryonexConfig.perWeaponRecoil = c;
            try { SettingValue(18, c); } catch (Throwable ignored) {}
            save();
        });

        refreshAimBoneSeg = addSegmented(tabs[1], "Target Bone", new String[]{"HEAD", "CHEST", "PELVIS", "KNEE"}, CryonexConfig.aimTargetBone, idx -> {
            CryonexConfig.aimTargetBone = idx;
            try { Target(idx); } catch (Throwable ignored) {}
            save();
            FloatAimbot.syncFromConfig();
        }, () -> CryonexConfig.aimTargetBone);

        addSegmented(tabs[1], "Target Priority", new String[]{"CROSSHAIR", "DISTANCE", "LOW HP"}, CryonexConfig.aimPriority, idx -> {
            CryonexConfig.aimPriority = idx;
            try { AimBy(idx); } catch (Throwable ignored) {}
            save();
        });

        addSegmented(tabs[1], "Trigger Condition", new String[]{"ALWAYS", "FIRE", "ADS", "BOTH"}, CryonexConfig.aimTriggerMode, idx -> {
            CryonexConfig.aimTriggerMode = idx;
            try { AimWhen(idx); } catch (Throwable ignored) {}
            save();
        });

        SliderViews fovSlider = addSlider(tabs[1], "FOV Radius (Synced)", 40, 400, (int) CryonexConfig.aimFovRadius, "px", v -> {
            if (syncingAimUi) return;
            CryonexConfig.aimFovRadius = v;
            try { FloatAimbot.AimbotPOV(v); } catch (Throwable ignored) {}
            FloatAimbot.syncFromConfig();
        });
        sbAimFov = fovSlider.seekBar;
        tvAimFovVal = fovSlider.valView;

        SliderViews smSlider = addSlider(tabs[1], "Aim Smoothness", 1, 20, CryonexConfig.aimSmoothness, "", v -> {
            if (syncingAimUi) return;
            CryonexConfig.aimSmoothness = v;
            syncTouchAimToNative();
            FloatAimbot.syncFromConfig();
        });
        sbAimSmooth = smSlider.seekBar;
        tvAimSmoothVal = smSlider.valView;

        addSlider(tabs[1], "Max Target Distance", 50, 450, (int) CryonexConfig.aimMaxDist, "m", v -> {
            CryonexConfig.aimMaxDist = v;
            try { Range(v); } catch (Throwable ignored) {}
        });

        Button btnAimHud = makeActionBtn("TOGGLE FLOATING AIM HUD", "#FF181D31", "#FFA78BFA");
        btnAimHud.setOnClickListener(v -> {
            if (!FloatAimbot.isRunning) {
                startService(new Intent(this, FloatAimbot.class));
                AppUpdater.showOverlayBanner(this, "Aim Quick HUD opened", AppUpdater.BANNER_SUCCESS);
            } else {
                stopService(new Intent(this, FloatAimbot.class));
                AppUpdater.showOverlayBanner(this, "Aim Quick HUD closed", AppUpdater.BANNER_INFO);
            }
            btnAimHud.postDelayed(this::refreshHeaderBadges, 120L);
        });
        tabs[1].addView(btnAimHud);

        TextView aimNotice = new TextView(this);
        aimNotice.setText("Tip: Enter Training Ground, place Touch Drag Zone on an empty right-side area, then tap AUTO CALIBRATE.");
        aimNotice.setTextColor(Color.parseColor("#FF7D899E"));
        aimNotice.setTextSize(10f);
        aimNotice.setPadding(dp(2), dp(6), dp(2), dp(4));
        tabs[1].addView(aimNotice);

        // --- TAB 2: COLOR SETTINGS (WITH SELECTED RING INDICATOR!) ---
        addHeader(tabs[2], "Theme & Entity Colors");
        addColorRow(tabs[2], "Box Color", CryonexConfig.colorBox, col -> { CryonexConfig.colorBox = col; save(); });
        addColorRow(tabs[2], "Visible Enemy (LOS) Color", CryonexConfig.colorVisible, col -> { CryonexConfig.colorVisible = col; save(); });
        addColorRow(tabs[2], "Bot Color", CryonexConfig.colorBot, col -> { CryonexConfig.colorBot = col; save(); });
        addColorRow(tabs[2], "Snapline Color", CryonexConfig.colorLine, col -> { CryonexConfig.colorLine = col; save(); });
        addColorRow(tabs[2], "Skeleton Color", CryonexConfig.colorSkeleton, col -> { CryonexConfig.colorSkeleton = col; save(); });
        addColorRow(tabs[2], "Loot Item Color", CryonexConfig.colorItem, col -> { CryonexConfig.colorItem = col; save(); });
        addColorRow(tabs[2], "AirDrop / Rare Color", CryonexConfig.colorRare, col -> { CryonexConfig.colorRare = col; save(); });
        addColorRow(tabs[2], "Vehicle Color", CryonexConfig.colorVehicle, col -> { CryonexConfig.colorVehicle = col; save(); });

        // --- TAB 3: LOOT / ITEM SETTINGS ---
        addHeader(tabs[3], "Loot & Supply ESP");
        addToggle(tabs[3], "Enable Item ESP", CryonexConfig.showItems, c -> {
            CryonexConfig.showItems = c;
            try { SettingValue(9, c); } catch (Throwable ignored) {}
            save();
        });
        addToggle(tabs[3], "Loot PNG Icons", CryonexConfig.showItemIcons, c -> { CryonexConfig.showItemIcons = c; save(); });
        addToggle(tabs[3], "Loot Name Labels", CryonexConfig.showItemNames, c -> { CryonexConfig.showItemNames = c; save(); });
        addToggle(tabs[3], "Weapons, Ammo & Attachments", CryonexConfig.showWeapons, c -> { CryonexConfig.showWeapons = c; save(); });
        addToggle(tabs[3], "AirDrops & Rare Gear", CryonexConfig.showRareItems, c -> { CryonexConfig.showRareItems = c; save(); });
        addToggle(tabs[3], "Medical Supplies", CryonexConfig.showMeds, c -> { CryonexConfig.showMeds = c; save(); });
        addToggle(tabs[3], "Armor, Helmets & Bags", CryonexConfig.showArmor, c -> { CryonexConfig.showArmor = c; save(); });
        addToggle(tabs[3], "Hide Opened / Empty Crates", CryonexConfig.hideOpenedCrates, c -> {
            CryonexConfig.hideOpenedCrates = c;
            try { SettingValue(19, c); } catch (Throwable ignored) {}
            save();
        });
        addToggle(tabs[3], "Hide Low-Level Loot (Lv1-2)", CryonexConfig.hideLowLevelLoot, c -> {
            CryonexConfig.hideLowLevelLoot = c;
            try { SettingValue(20, c); } catch (Throwable ignored) {}
            save();
        });
        addSlider(tabs[3], "Loot Max Distance", 30, 200, (int) CryonexConfig.itemMaxDistance, "m", v -> { CryonexConfig.itemMaxDistance = v; save(); });

        // --- TAB 4: VEHICLE SETTINGS ---
        addHeader(tabs[4], "Vehicle ESP");
        addToggle(tabs[4], "Enable Vehicles", CryonexConfig.showVehicles, c -> {
            CryonexConfig.showVehicles = c;
            try { SettingValue(8, c); } catch (Throwable ignored) {}
            save();
        });
        addToggle(tabs[4], "Show HP & Fuel %", CryonexConfig.showVehicleStatus, c -> { CryonexConfig.showVehicleStatus = c; save(); });
        addToggle(tabs[4], "Show Occupant Seats", CryonexConfig.showPassengerCount, c -> { CryonexConfig.showPassengerCount = c; save(); });
        addSlider(tabs[4], "Vehicle Max Distance", 100, 500, (int) CryonexConfig.vehicleMaxDistance, "m", v -> { CryonexConfig.vehicleMaxDistance = v; save(); });

        // --- TAB 5: PERFORMANCE & STABILITY ---
        addHeader(tabs[5], "Frame Pacing");
        int fpsIdx = (CryonexConfig.targetFps <= 35) ? 0 : (CryonexConfig.targetFps <= 65 ? 1 : 2);
        addSegmented(tabs[5], "Overlay Refresh Rate", new String[]{"30 FPS", "60 FPS", "NATIVE"}, fpsIdx, idx -> {
            CryonexConfig.targetFps = (idx == 0) ? 30 : (idx == 1 ? 60 : 120);
            save();
        });

        // --- TAB 6: ENGINE, HUD & PRESETS ---
        addHeader(tabs[6], "Overlay Engine Control");
        btnOverlayToggle = new Button(this);
        btnOverlayToggle.setTextSize(12f);
        btnOverlayToggle.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams espLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40));
        espLp.bottomMargin = dp(8);
        btnOverlayToggle.setLayoutParams(espLp);
        refreshOverlayToggleBtn();
        btnOverlayToggle.setOnClickListener(v -> {
            if (!Overlay.isRunning) {
                getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                        .edit().putBoolean("overlayShouldRun", true).apply();
                Intent ov = new Intent(this, Overlay.class);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(ov);
                } else {
                    startService(ov);
                }
                Overlay.isRunning = true;
            } else {
                getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                        .edit().putBoolean("overlayShouldRun", false).apply();
                stopService(new Intent(this, Overlay.class));
                Overlay.isRunning = false;
            }
            refreshOverlayToggleBtn();
            refreshHeaderBadges();
        });
        tabs[6].addView(btnOverlayToggle);

        btnFloatOffsets = makeActionBtn("⚡ SYNC OFFSETS (LIVE SCAN)", "#FF102A24", "#FF4ADE80");
        btnFloatOffsets.setOnClickListener(v -> runFloatOffsetSync());
        tabs[6].addView(btnFloatOffsets);

        txtFloatOffsetStatus = new TextView(this);
        txtFloatOffsetStatus.setText("Tap in Lobby or Training Ground to auto-sync new game version offsets.");
        txtFloatOffsetStatus.setTextColor(Color.parseColor("#FF94A3B8"));
        txtFloatOffsetStatus.setTextSize(9.5f);
        txtFloatOffsetStatus.setPadding(dp(2), dp(4), dp(2), dp(4));
        tabs[6].addView(txtFloatOffsetStatus);

        addHeader(tabs[6], "Quick Presets");
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        prLp.bottomMargin = dp(8);
        presetRow.setLayoutParams(prLp);

        TextView pClean = makePresetChip("CLEAN");
        pClean.setOnClickListener(v -> {
            CryonexConfig.applyPresetClean(this);
            rebuildUiAfterConfigChange("Applied Clean preset");
        });
        TextView pCombat = makePresetChip("COMBAT");
        pCombat.setOnClickListener(v -> {
            CryonexConfig.applyPresetCombat(this);
            rebuildUiAfterConfigChange("Applied Combat preset");
        });
        TextView pFull = makePresetChip("FULL INTEL");
        pFull.setOnClickListener(v -> {
            CryonexConfig.applyPresetFullIntel(this);
            rebuildUiAfterConfigChange("Applied Full Intel preset");
        });
        presetRow.addView(pClean);
        presetRow.addView(pCombat);
        presetRow.addView(pFull);
        tabs[6].addView(presetRow);

        addHeader(tabs[6], "HUD & Crosshair");
        addToggle(tabs[6], "Top Player / Bot Pill", CryonexConfig.showHudTop, c -> { CryonexConfig.showHudTop = c; save(); });
        addToggle(tabs[6], "FPS Telemetry Badge", CryonexConfig.showFps, c -> { CryonexConfig.showFps = c; save(); });
        addToggle(tabs[6], "Custom Center Crosshair", CryonexConfig.showCrosshair, c -> { CryonexConfig.showCrosshair = c; save(); });
        addToggle(tabs[6], "Cross Style (Off = Dot)", CryonexConfig.crosshairCross, c -> { CryonexConfig.crosshairCross = c; save(); });
        addSlider(tabs[6], "Crosshair Size", 4, 24, (int) CryonexConfig.crosshairSize, "px", v -> { CryonexConfig.crosshairSize = v; save(); });
        addSlider(tabs[6], "Menu Opacity", 55, 100, CryonexConfig.menuOpacity, "%", v -> {
            CryonexConfig.menuOpacity = v;
            menuWindow.setAlpha(v / 100f);
            save();
        });

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(10), 0, 0);

        Button btnReset = makeActionBtn("RESET", "#FF1E2538", "#FFE2E8F0");
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        rLp.rightMargin = dp(6);
        btnReset.setLayoutParams(rLp);
        btnReset.setOnClickListener(v -> {
            CryonexConfig.reset(this);
            rebuildUiAfterConfigChange("Settings reset to V1.7 defaults");
        });

        Button btnExit = makeActionBtn("EXIT ALL", "#FF2A1419", "#FFF87171");
        btnExit.setLayoutParams(new LinearLayout.LayoutParams(0, dp(36), 1f));
        btnExit.setOnClickListener(v -> {
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            RootShieldToolkit.shutdownShieldAndCleanLogs(getApplicationContext(), false);
            stopSelf();
        });

        footer.addView(btnReset);
        footer.addView(btnExit);
        tabs[6].addView(footer);

        addHeader(tabs[6], "Profile Backup (JSON)");
        LinearLayout jsonRow = new LinearLayout(this);
        jsonRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams jrLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        jrLp.topMargin = dp(4);
        jsonRow.setLayoutParams(jrLp);

        Button btnExportJson = makeActionBtn("EXPORT JSON", "#FF142136", "#FF38BDF8");
        LinearLayout.LayoutParams ejLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        ejLp.rightMargin = dp(6);
        btnExportJson.setLayoutParams(ejLp);
        btnExportJson.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("CryonexProfileJson", CryonexConfig.exportToJson()));
                AppUpdater.showOverlayBanner(this, "Config JSON copied to clipboard", AppUpdater.BANNER_SUCCESS);
            }
        });

        Button btnImportJson = makeActionBtn("IMPORT JSON", "#FF142820", "#FF4ADE80");
        btnImportJson.setLayoutParams(new LinearLayout.LayoutParams(0, dp(34), 1f));
        btnImportJson.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            CharSequence txt = (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null &&
                    cm.getPrimaryClip().getItemCount() > 0)
                    ? cm.getPrimaryClip().getItemAt(0).coerceToText(this)
                    : null;
            if (txt != null && CryonexConfig.importFromJson(this, txt.toString())) {
                rebuildUiAfterConfigChange("Imported Config JSON from clipboard");
            } else {
                AppUpdater.showOverlayBanner(this, "Copy valid Cryonex JSON first, then tap IMPORT", AppUpdater.BANNER_ERROR);
            }
        });

        jsonRow.addView(btnExportJson);
        jsonRow.addView(btnImportJson);
        tabs[6].addView(jsonRow);

        // --- TAB 7: CRYONEX SHIELD (ROOT KERNEL MULTI-LAYER PROTECTION) ---
        addHeader(tabs[7], "Cryonex Shield (Root Kernel)");

        LinearLayout shieldCard = new LinearLayout(this);
        shieldCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable scBg = new GradientDrawable();
        scBg.setColor(Color.parseColor("#FF12162A"));
        scBg.setStroke(dp(1), Color.parseColor("#558B5CF6"));
        scBg.setCornerRadius(dp(11));
        shieldCard.setBackground(scBg);
        shieldCard.setPadding(dp(10), dp(9), dp(10), dp(9));

        txtFloatShieldBadge = new TextView(this);
        txtFloatShieldBadge.setText("● READY");
        txtFloatShieldBadge.setTextColor(Color.parseColor("#FFA78BFA"));
        txtFloatShieldBadge.setTextSize(10.5f);
        txtFloatShieldBadge.setTypeface(null, Typeface.BOLD);
        shieldCard.addView(txtFloatShieldBadge);

        txtFloatShieldCounts = new TextView(this);
        txtFloatShieldCounts.setText("Blocked: 0  (Kernel L3-L7)");
        txtFloatShieldCounts.setTextColor(Color.parseColor("#FFF8FAFC"));
        txtFloatShieldCounts.setTextSize(12f);
        txtFloatShieldCounts.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams fclp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fclp.topMargin = dp(4);
        shieldCard.addView(txtFloatShieldCounts, fclp);
        tabs[7].addView(shieldCard);

        boolean shieldInitOn = CryonexConfig.firewallEnabled;
        swFloatShield = addToggle(tabs[7], "Cryonex Shield (Master ON/OFF)", shieldInitOn, isChecked -> {
            if (syncingFloatShield) return;
            CryonexConfig.firewallEnabled = isChecked;
            CryonexConfig.packetShieldEnabled = isChecked;
            save();
            final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, CryonexConfig.gameVersion);
            new Thread(() -> {
                final String toastMsg;
                if (isChecked) {
                    RootIptablesFirewall.ApplyResult fwRes = RootIptablesFirewall.apply(this, gamePkg);
                    toastMsg = (fwRes != null && fwRes.ok)
                            ? "Cryonex Shield ON (Root Kernel)"
                            : ((fwRes != null && fwRes.message != null) ? fwRes.message : "Root Shield failed");
                } else {
                    RootIptablesFirewall.clear();
                    toastMsg = "Cryonex Shield OFF";
                }
                if (rootLayout != null) {
                    rootLayout.post(() -> {
                        refreshFloatShieldTab();
                        AppUpdater.showOverlayBanner(FloatLogo.this, toastMsg,
                                isChecked ? AppUpdater.BANNER_SUCCESS : AppUpdater.BANNER_INFO);
                    });
                }
            }).start();
        });

        swFloatCapturePrivacy = addToggle(tabs[7], "Hide From Recording (Extra GPU)", CryonexConfig.hideFromCapture, c -> {
            if (syncingFloatShield) return;
            CryonexConfig.hideFromCapture = c;
            save();
            applyCapturePrivacy(c);
            Overlay.applyCapturePrivacy(c);
            FloatAimbot.applyCapturePrivacy(c);
            AppUpdater.showOverlayBanner(this, "Hide from recording " + (c ? "ON" : "OFF") + " (applied)", AppUpdater.BANNER_INFO);
        });

        addToggle(tabs[7], "Trusted Overlay Surface Guard", CryonexConfig.trustedOverlay, c -> {
            CryonexConfig.trustedOverlay = c;
            save();
            applyCapturePrivacy(CryonexConfig.hideFromCapture);
            Overlay.applyCapturePrivacy(CryonexConfig.hideFromCapture);
            FloatAimbot.applyCapturePrivacy(CryonexConfig.hideFromCapture);
        });

        Runnable reloadActiveShield = () -> {
            if (!CryonexConfig.firewallEnabled) return;
            final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, CryonexConfig.gameVersion);
            new Thread(() -> {
                RootIptablesFirewall.apply(this, gamePkg);
                if (rootLayout != null) rootLayout.post(this::refreshFloatShieldTab);
            }).start();
        };

        addHeader(tabs[7], "Shield Profile & Guards");
        refreshShieldProfileSeg = addSegmented(
                tabs[7],
                "Protection Preset",
                new String[]{"BALANCED", "STRICT", "CUSTOM"},
                CryonexConfig.shieldProfile,
                idx -> {
                    if (syncingFloatShield) return;
                    CryonexConfig.applyShieldProfile(this, idx);
                    refreshFloatShieldTab();
                    reloadActiveShield.run();
                },
                () -> CryonexConfig.shieldProfile
        );

        swFloatDotQuic = addToggle(tabs[7], "Block DoT (853) & QUIC (UDP/443)", CryonexConfig.shieldBlockDotQuic, c -> {
            if (syncingFloatShield) return;
            CryonexConfig.shieldBlockDotQuic = c;
            CryonexConfig.shieldProfile = CryonexConfig.SHIELD_PROFILE_CUSTOM;
            save();
            if (refreshShieldProfileSeg != null) refreshShieldProfileSeg.run();
            reloadActiveShield.run();
        });

        swFloatAutoArm = addToggle(tabs[7], "Auto-Arm Shield On Launch", CryonexConfig.shieldAutoArm, c -> {
            if (syncingFloatShield) return;
            CryonexConfig.shieldAutoArm = c;
            save();
        });

        swFloatAutoClean = addToggle(tabs[7], "Auto-Clean Game Logs On Stop", CryonexConfig.shieldAutoCleanOnStop, c -> {
            if (syncingFloatShield) return;
            CryonexConfig.shieldAutoCleanOnStop = c;
            save();
        });

        addHeader(tabs[7], "Shield Tools");
        LinearLayout shieldToolsRow = new LinearLayout(this);
        shieldToolsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams strLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        strLp.bottomMargin = dp(6);
        shieldToolsRow.setLayoutParams(strLp);

        TextView chipSockets = makePresetChip("SOCKETS");
        chipSockets.setOnClickListener(v -> showFloatLiveSockets());
        TextView chipHealth = makePresetChip("HEALTH");
        chipHealth.setOnClickListener(v -> showFloatEnvHealth());
        TextView chipOffsets = makePresetChip("OFFSETS");
        chipOffsets.setTextColor(Color.parseColor("#FF4ADE80"));
        chipOffsets.setOnClickListener(v -> runFloatOffsetSync());
        shieldToolsRow.addView(chipSockets);
        shieldToolsRow.addView(chipHealth);
        shieldToolsRow.addView(chipOffsets);
        tabs[7].addView(shieldToolsRow);

        txtFloatPanelTitle = new TextView(this);
        txtFloatPanelTitle.setText("BLOCKED ACTIVITY LOG");
        txtFloatPanelTitle.setTextColor(Color.parseColor("#FFA78BFA"));
        txtFloatPanelTitle.setTextSize(9.5f);
        txtFloatPanelTitle.setTypeface(null, Typeface.BOLD);
        txtFloatPanelTitle.setLetterSpacing(0.10f);
        txtFloatPanelTitle.setPadding(0, dp(4), 0, dp(4));
        tabs[7].addView(txtFloatPanelTitle);

        shieldPanelHost = new LinearLayout(this);
        shieldPanelHost.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable logBg = new GradientDrawable();
        logBg.setColor(Color.parseColor("#FF0B0E1B"));
        logBg.setStroke(dp(1), Color.parseColor("#384C5D8C"));
        logBg.setCornerRadius(dp(9));
        shieldPanelHost.setBackground(logBg);
        shieldPanelHost.setPadding(dp(9), dp(8), dp(9), dp(8));

        txtFloatShieldLog = new TextView(this);
        txtFloatShieldLog.setText("No blocked activity recorded yet.");
        txtFloatShieldLog.setTextColor(Color.parseColor("#FF94A3B8"));
        txtFloatShieldLog.setTextSize(10f);
        shieldPanelHost.addView(txtFloatShieldLog);
        tabs[7].addView(shieldPanelHost);

        Button btnRefShield = makeActionBtn("↻ REFRESH SHIELD STATS", "#FF181D31", "#FFA78BFA");
        btnRefShield.setOnClickListener(v -> refreshFloatShieldTab());
        tabs[7].addView(btnRefShield);

        Button btnFloatCleanLogs = makeActionBtn("CLEAN GAME LOGS", "#FF181D31", "#FF4ADE80");
        btnFloatCleanLogs.setOnClickListener(v -> {
            final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, CryonexConfig.gameVersion);
            new Thread(() -> {
                final String msg = RootShieldToolkit.cleanAppLogs(gamePkg);
                if (rootLayout != null) {
                    rootLayout.post(() -> AppUpdater.showOverlayBanner(FloatLogo.this, msg, AppUpdater.BANNER_SUCCESS));
                }
            }).start();
        });
        tabs[7].addView(btnFloatCleanLogs);

        for (int i = 0; i < 8; i++) contentHost.addView(tabs[i]);
        contentScroll.addView(contentHost);
        body.addView(contentScroll);
        menuWindow.addView(body);

        rootLayout.addView(cxIcon);
        rootLayout.addView(menuWindow);

        selectTab(currentTab);
        refreshHeaderBadges();
    }

    private void rebuildUiAfterConfigChange(String toastMsg) {
        syncAllJniSettings();
        if (rootLayout != null && windowManager != null) {
            try { windowManager.removeView(rootLayout); } catch (Throwable ignored) {}
        }
        buildUi();
        menuOpen = true;
        menuWindow.setVisibility(View.VISIBLE);
        selectTab(currentTab);
        Overlay.safeAddOverlayView(windowManager, rootLayout, params);
        AppUpdater.showOverlayBanner(this, toastMsg, AppUpdater.BANNER_SUCCESS);
    }

    private TextView makePresetChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#FFA78BFA"));
        tv.setTextSize(9.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(4), dp(7), dp(4), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#228B5CF6"));
        bg.setStroke(dp(1), Color.parseColor("#668B5CF6"));
        bg.setCornerRadius(dp(8));
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(5);
        tv.setLayoutParams(lp);
        return tv;
    }

    private Button makeActionBtn(String label, String bgHex, String textHex) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.parseColor(textHex));
        b.setTextSize(10.5f);
        b.setTypeface(null, Typeface.BOLD);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(8));
        b.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        lp.topMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    private void save() {
        CryonexConfig.save(this);
    }

    private TextView makeTabButton(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11.5f);
        tv.setPadding(dp(10), dp(9), dp(6), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    public static void syncTouchAimToNative() {
        try {
            SetTouchAimEnabled(CryonexConfig.isTouchAimEffectivelyActive());
            SetAimFilters(
                    CryonexConfig.aimIgnoreKnocked,
                    CryonexConfig.aimIgnoreBots,
                    CryonexConfig.aimShowLead,
                    CryonexConfig.aimSmoothness
            );
            SetTouchCalibration(
                    CryonexConfig.touchSensX,
                    CryonexConfig.touchSensY,
                    CryonexConfig.touchAnchorX,
                    CryonexConfig.touchAnchorY,
                    CryonexConfig.touchDragRadius,
                    CryonexConfig.touchRecoilComp,
                    CryonexConfig.touchDeadzone,
                    0,
                    CryonexConfig.getTouchAxisFlags()
            );
        } catch (Throwable ignored) {}
    }

    public static void syncSettingsToNative() {
        try {
            SettingValue(8, CryonexConfig.showVehicles);
            SettingValue(9, CryonexConfig.showItems);
            SettingValue(12, CryonexConfig.aimVisualEnabled);
            SettingValue(13, CryonexConfig.showAlert360);
            SettingValue(14, CryonexConfig.fightMode);
            SettingValue(15, true);
            SettingValue(16, true);
            SettingValue(17, CryonexConfig.aimSkipSmoke);
            SettingValue(18, CryonexConfig.perWeaponRecoil);
            SettingValue(19, CryonexConfig.hideOpenedCrates);
            SettingValue(20, CryonexConfig.hideLowLevelLoot);
            SettingValue(21, false);
            SettingValue(22, CryonexConfig.aimVisibleOnly);
            FloatAimbot.AimbotPOV((int) CryonexConfig.aimFovRadius);
            Range((int) CryonexConfig.aimMaxDist);
            Target(CryonexConfig.aimTargetBone);
            AimWhen(CryonexConfig.aimTriggerMode);
            AimBy(CryonexConfig.aimPriority);
            syncTouchAimToNative();
        } catch (Throwable ignored) {}
    }

    private void syncAllJniSettings() {
        syncSettingsToNative();
    }

    private void refreshOverlayToggleBtn() {
        if (btnOverlayToggle == null) return;
        GradientDrawable bg;
        if (Overlay.isRunning) {
            btnOverlayToggle.setText("STOP OVERLAY");
            bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#FFEF4444"));
            btnOverlayToggle.setTextColor(Color.WHITE);
        } else {
            btnOverlayToggle.setText("START OVERLAY");
            bg = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Color.parseColor("#FF6366F1"), Color.parseColor("#FF8B5CF6"), Color.parseColor("#FFA855F7")});
            btnOverlayToggle.setTextColor(Color.parseColor("#FFF8FAFC"));
        }
        bg.setCornerRadius(dp(11));
        btnOverlayToggle.setBackground(bg);
    }

    private void refreshHeaderBadges() {
        if (txtLiveState != null) {
            if (Overlay.isRunning) {
                int st = Overlay.safeConnectionStatus();
                if (st == 0) {
                    txtLiveState.setText("● LIVE");
                    txtLiveState.setTextColor(Color.parseColor("#FF4ADE80"));
                } else if (st == 1) {
                    txtLiveState.setText("● SCAN OFFSETS");
                    txtLiveState.setTextColor(Color.parseColor("#FFFACC15"));
                } else if (st == 5) {
                    txtLiveState.setText("● NO PERM");
                    txtLiveState.setTextColor(Color.parseColor("#FFF87171"));
                } else if (st == 6) {
                    txtLiveState.setText("● AUTH REQ");
                    txtLiveState.setTextColor(Color.parseColor("#FFF87171"));
                } else {
                    txtLiveState.setText("● SYNC");
                    txtLiveState.setTextColor(Color.parseColor("#FFFACC15"));
                }
            } else {
                txtLiveState.setText("● INACTIVE");
                txtLiveState.setTextColor(Color.parseColor("#FF64748B"));
            }
        }
        refreshOffsetBannerState();
        if (btnQuickFight != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(6));
            if (CryonexConfig.fightMode) {
                bg.setColor(Color.parseColor("#FFEF4444"));
                btnQuickFight.setTextColor(Color.WHITE);
            } else {
                bg.setColor(Color.parseColor("#FF161C2C"));
                bg.setStroke(dp(1), Color.parseColor("#FF334155"));
                btnQuickFight.setTextColor(Color.parseColor("#FF94A3B8"));
            }
            btnQuickFight.setBackground(bg);
        }
        if (btnQuickAim != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(7));
            if (FloatAimbot.isRunning) {
                bg.setColor(Color.parseColor("#FF8B5CF6"));
                btnQuickAim.setTextColor(Color.parseColor("#FFF8FAFC"));
            } else {
                bg.setColor(Color.parseColor("#FF161B2E"));
                bg.setStroke(dp(1), Color.parseColor("#FF334155"));
                btnQuickAim.setTextColor(Color.parseColor("#FF94A3B8"));
            }
            btnQuickAim.setBackground(bg);
        }
    }

    public static void applyCapturePrivacy(final boolean hide) {
        final FloatLogo inst = instance;
        if (inst == null || inst.rootLayout == null || inst.windowManager == null || inst.params == null) {
            return;
        }
        inst.rootLayout.post(() -> {
            if (inst.rootLayout == null || inst.windowManager == null || inst.params == null) return;
            inst.syncingFloatShield = true;
            try {
                if (inst.swFloatCapturePrivacy != null && inst.swFloatCapturePrivacy.isChecked() != hide) {
                    inst.swFloatCapturePrivacy.setChecked(hide);
                }
            } finally {
                inst.syncingFloatShield = false;
            }
            Overlay.rebindWindowWithPrivacy(inst.windowManager, inst.rootLayout, inst.params,
                    hide, CryonexConfig.trustedOverlay);
            if (inst.touchZoneView != null && inst.touchZoneParams != null) {
                Overlay.rebindWindowWithPrivacy(inst.windowManager, inst.touchZoneView, inst.touchZoneParams,
                        hide, CryonexConfig.trustedOverlay);
            }
            if (inst.aimQuickIconView != null && inst.aimQuickIconParams != null) {
                Overlay.rebindWindowWithPrivacy(inst.windowManager, inst.aimQuickIconView, inst.aimQuickIconParams,
                        hide, CryonexConfig.trustedOverlay);
            }
        });
    }

    private static String getLocalLanIp() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "127.0.0.1";
    }

    private void showFloatLiveSockets() {
        if (shieldPanelHost == null || txtFloatPanelTitle == null) return;
        final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, CryonexConfig.gameVersion);
        txtFloatPanelTitle.setText("LIVE SOCKETS (" + CryonexConfig.getGameLabel(CryonexConfig.gameVersion) + ")");
        shieldPanelHost.removeAllViews();
        TextView loading = new TextView(this);
        loading.setText("Reading live game connections...");
        loading.setTextColor(Color.parseColor("#FFA78BFA"));
        loading.setTextSize(10f);
        shieldPanelHost.addView(loading);

        new Thread(() -> {
            final List<RootShieldToolkit.SocketEntry> list = RootShieldToolkit.readLiveSockets(gamePkg);
            if (rootLayout == null) return;
            rootLayout.post(() -> {
                if (shieldPanelHost == null) return;
                shieldPanelHost.removeAllViews();
                if (list.isEmpty()) {
                    TextView empty = new TextView(this);
                    empty.setText("No active remote sockets found for " + gamePkg + ".\nOpen the game first and tap SOCKETS again.");
                    empty.setTextColor(Color.parseColor("#FF94A3B8"));
                    empty.setTextSize(10f);
                    shieldPanelHost.addView(empty);
                    return;
                }
                int lim = Math.min(list.size(), 14);
                for (int i = 0; i < lim; i++) {
                    final RootShieldToolkit.SocketEntry se = list.get(i);
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(0, dp(4), 0, dp(5));

                    TextView tv = new TextView(this);
                    tv.setText(se.formatDisplay());
                    tv.setTextColor(Color.parseColor("#FFE2E8F0"));
                    tv.setTextSize(9.5f);
                    tv.setTypeface(Typeface.MONOSPACE);
                    row.addView(tv);

                    LinearLayout actions = new LinearLayout(this);
                    actions.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    actLp.topMargin = dp(3);
                    actions.setLayoutParams(actLp);

                    TextView btnBlkPort = makeMiniTag("BLOCK :" + se.remotePort, "#26EF4444", "#FFF87171");
                    btnBlkPort.setOnClickListener(v -> {
                        String proto = se.proto.toLowerCase(Locale.US).startsWith("udp") ? "udp" : "tcp";
                        FirewallRuleStore.addRule(this, new FirewallRuleStore.PortRule(proto, se.remotePort, false, false, true));
                        new Thread(() -> {
                            if (RootIptablesFirewall.isRunning.get()) RootIptablesFirewall.apply(this, gamePkg);
                            if (rootLayout != null) {
                                rootLayout.post(() -> {
                                    AppUpdater.showOverlayBanner(this, "Blocked " + proto.toUpperCase(Locale.US) + " :" + se.remotePort, AppUpdater.BANNER_SUCCESS);
                                    refreshFloatShieldTab();
                                });
                            }
                        }).start();
                    });

                    TextView btnBlkIp = makeMiniTag("BLOCK IP", "#26F59E0B", "#FFFBBF24");
                    btnBlkIp.setOnClickListener(v -> {
                        ShieldRulesStore.addBlockedIp(this, se.remoteIp);
                        new Thread(() -> {
                            if (RootIptablesFirewall.isRunning.get()) RootIptablesFirewall.apply(this, gamePkg);
                            if (rootLayout != null) {
                                rootLayout.post(() -> {
                                    AppUpdater.showOverlayBanner(this, "Blocked IP " + se.remoteIp, AppUpdater.BANNER_SUCCESS);
                                    refreshFloatShieldTab();
                                });
                            }
                        }).start();
                    });

                    actions.addView(btnBlkPort);
                    actions.addView(btnBlkIp);
                    row.addView(actions);
                    shieldPanelHost.addView(row);

                    if (i < lim - 1) {
                        View sep = new View(this);
                        sep.setBackgroundColor(Color.parseColor("#248B5CF6"));
                        sep.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
                        shieldPanelHost.addView(sep);
                    }
                }
            });
        }).start();
    }

    private void showFloatEnvHealth() {
        if (shieldPanelHost == null || txtFloatPanelTitle == null) return;
        final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, CryonexConfig.gameVersion);
        txtFloatPanelTitle.setText("SYSTEM HEALTH (" + CryonexConfig.getGameLabel(CryonexConfig.gameVersion) + ")");
        shieldPanelHost.removeAllViews();
        TextView loading = new TextView(this);
        loading.setText("Running root environment health check...");
        loading.setTextColor(Color.parseColor("#FFA78BFA"));
        loading.setTextSize(10f);
        shieldPanelHost.addView(loading);

        new Thread(() -> {
            final List<RootShieldToolkit.HealthRow> rows =
                    RootShieldToolkit.runStructuredHealthCheck(this, gamePkg, true);
            if (rootLayout == null) return;
            rootLayout.post(() -> {
                if (shieldPanelHost == null) return;
                shieldPanelHost.removeAllViews();
                for (int i = 0; i < rows.size(); i++) {
                    RootShieldToolkit.HealthRow hr = rows.get(i);
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(4), 0, dp(4));

                    TextView lbl = new TextView(this);
                    lbl.setText(hr.label);
                    lbl.setTextColor(Color.parseColor("#FFCBD5E1"));
                    lbl.setTextSize(10f);
                    lbl.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    String bgHex = (hr.level == 1) ? "#224ADE80" : (hr.level == 2 ? "#22F59E0B" : "#2264748B");
                    String fgHex = (hr.level == 1) ? "#FF4ADE80" : (hr.level == 2 ? "#FFFBBF24" : "#FF94A3B8");
                    TextView val = makeMiniTag(hr.value, bgHex, fgHex);

                    row.addView(lbl);
                    row.addView(val);
                    shieldPanelHost.addView(row);

                    if (i < rows.size() - 1) {
                        View sep = new View(this);
                        sep.setBackgroundColor(Color.parseColor("#1E8B5CF6"));
                        sep.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
                        shieldPanelHost.addView(sep);
                    }
                }

                Button btnCleanTmp = makeActionBtn("CLEAN /data/local/tmp", "#FF1E2538", "#FFFBBF24");
                btnCleanTmp.setOnClickListener(v -> new Thread(() -> {
                    final String msg = RootShieldToolkit.cleanTempArtifacts(FloatLogo.this);
                    if (rootLayout != null) {
                        rootLayout.post(() -> {
                            AppUpdater.showOverlayBanner(FloatLogo.this, msg, AppUpdater.BANNER_SUCCESS);
                            showFloatEnvHealth();
                        });
                    }
                }).start());
                shieldPanelHost.addView(btnCleanTmp);
            });
        }).start();
    }

    private TextView makeMiniTag(String text, String bgHex, String textHex) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(textHex));
        tv.setTextSize(9f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(dp(7), dp(3), dp(7), dp(3));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(bgHex));
        bg.setCornerRadius(dp(5));
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void runFloatOffsetSync() {
        if (offsetScanRunning) {
            AppUpdater.showOverlayBanner(this, "Offset sync already running...", AppUpdater.BANNER_INFO);
            return;
        }
        String defaultBin = LoaderActivity.getDaemonNameForAbi();
        String savedPath = getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                .getString("daemonPath", MainActivity.daemonPath);
        File bin = (savedPath != null && !savedPath.isEmpty()) ? new File(savedPath) : new File(getFilesDir(), defaultBin);
        if (!bin.exists() || bin.length() < 1024) {
            bin = new File(getFilesDir(), defaultBin);
        }
        if (!bin.exists() || bin.length() < 1024) {
            AppUpdater.showOverlayBanner(this, "Cryonex Engine not synced — tap SYNC ENGINE in Cryonex app.", AppUpdater.BANNER_ERROR);
            return;
        }
        final String binPath = bin.getAbsolutePath();
        final int gameId = CryonexConfig.gameVersion;
        final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, gameId);
        offsetScanRunning = true;

        if (txtFloatOffsetStatus != null) {
            txtFloatOffsetStatus.setText("⏳ Scanning live game (" + CryonexConfig.getGameLabel(gameId) + ")...");
            txtFloatOffsetStatus.setTextColor(Color.parseColor("#FFA78BFA"));
        }
        if (btnFloatOffsets != null) {
            btnFloatOffsets.setEnabled(false);
            btnFloatOffsets.setText("⏳ SCANNING OFFSETS...");
        }
        if (btnBannerScanOffsets != null) {
            btnBannerScanOffsets.setEnabled(false);
            btnBannerScanOffsets.setText("...");
        }
        if (txtFloatPanelTitle != null && shieldPanelHost != null && currentTab == 7) {
            txtFloatPanelTitle.setText("OFFSET SYNC (" + CryonexConfig.getGameLabel(gameId) + ")");
            shieldPanelHost.removeAllViews();
            TextView tv = new TextView(this);
            tv.setText("Checking live game version, please wait...");
            tv.setTextColor(Color.parseColor("#FFA78BFA"));
            tv.setTextSize(10f);
            shieldPanelHost.addView(tv);
        }
        AppUpdater.showOverlayBanner(this, "Checking game offsets, please wait...", AppUpdater.BANNER_LOADING);

        final String offsetsCfgPath = new File(getFilesDir(), "cryonex_offsets.cfg").getAbsolutePath();
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            Process p = null;
            try {
                String cmd = "'" + binPath.replace("'", "'\"'\"'") + "' --dump-offsets --game "
                        + gameId + " --pkg '" + gamePkg.replace("'", "'\"'\"'")
                        + "' --offsets '" + offsetsCfgPath.replace("'", "'\"'\"'") + "' 2>&1";
                p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line).append('\n');
                }
                p.waitFor();
            } catch (Throwable ignored) {
            } finally {
                if (p != null) {
                    try { p.destroy(); } catch (Throwable ignored) {}
                }
            }

            final String report = sb.toString();
            StringBuilder rvaLines = new StringBuilder();
            String parsedPkg = gamePkg;
            String parsedGe = "", parsedGo = "", parsedGn = "";
            for (String line : report.split("\n")) {
                String t = line.trim();
                if (t.startsWith("rva_lua_")) {
                    if (rvaLines.length() > 0) rvaLines.append('\n');
                    rvaLines.append(t);
                } else if (t.startsWith("CX_OFFSET_PKG=")) {
                    parsedPkg = t.substring("CX_OFFSET_PKG=".length()).trim();
                } else if (t.startsWith("CX_OFFSET_GENGINE=")) {
                    parsedGe = t.substring("CX_OFFSET_GENGINE=".length()).trim();
                } else if (t.startsWith("CX_OFFSET_GOBJECTS=")) {
                    parsedGo = t.substring("CX_OFFSET_GOBJECTS=".length()).trim();
                } else if (t.startsWith("CX_OFFSET_GNAMES=")) {
                    parsedGn = t.substring("CX_OFFSET_GNAMES=".length()).trim();
                }
            }

            final boolean dumpOk = !parsedGe.isEmpty() && !"0x00000000".equalsIgnoreCase(parsedGe)
                    && !parsedGo.isEmpty() && !"0x00000000".equalsIgnoreCase(parsedGo)
                    && !parsedGn.isEmpty() && !"0x00000000".equalsIgnoreCase(parsedGn);

            if (!dumpOk) {
                offsetScanRunning = false;
                if (rootLayout != null) {
                    rootLayout.post(() -> {
                        if (btnFloatOffsets != null) {
                            btnFloatOffsets.setEnabled(true);
                            btnFloatOffsets.setText("⚡ SYNC OFFSETS (LIVE SCAN)");
                        }
                        if (btnBannerScanOffsets != null) {
                            btnBannerScanOffsets.setEnabled(true);
                            btnBannerScanOffsets.setText("SCAN");
                        }
                        refreshOffsetBannerState();
                        String msg = "Game not detected — enter Lobby or Training Ground and retry.";
                        if (txtFloatOffsetStatus != null) {
                            txtFloatOffsetStatus.setText("✕ " + msg);
                            txtFloatOffsetStatus.setTextColor(Color.parseColor("#FFF87171"));
                        }
                        if (shieldPanelHost != null && currentTab == 7) {
                            shieldPanelHost.removeAllViews();
                            TextView tv = new TextView(this);
                            tv.setText(msg);
                            tv.setTextColor(Color.parseColor("#FFF87171"));
                            tv.setTextSize(10f);
                            shieldPanelHost.addView(tv);
                        }
                        AppUpdater.showOverlayBanner(FloatLogo.this, msg, AppUpdater.BANNER_ERROR);
                    });
                }
                return;
            }

            String pkgVer = "unknown";
            try {
                PackageInfo pi = getPackageManager().getPackageInfo(parsedPkg, 0);
                if (pi != null && pi.versionName != null) pkgVer = pi.versionName;
            } catch (Throwable ignored) {}
            final String abi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                    ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";

            if (rootLayout != null) {
                rootLayout.post(() -> {
                    if (txtFloatOffsetStatus != null) {
                        txtFloatOffsetStatus.setText("⏳ New version ready to play, syncing...");
                    }
                    if (btnFloatOffsets != null) {
                        btnFloatOffsets.setText("⏳ SYNCING CLOUD...");
                    }
                });
            }

            AuthManager.submitOffsetsToGitHub(this, parsedPkg, pkgVer, abi, parsedGe, parsedGo, parsedGn,
                    rvaLines.toString(), report);
            getSharedPreferences("cryonex_prefs", MODE_PRIVATE).edit()
                    .putBoolean("offsets_scanned_" + parsedPkg, true)
                    .putBoolean("offsets_scanned_" + gamePkg, true)
                    .apply();
            offsetScanRunning = false;

            if (rootLayout != null) {
                rootLayout.post(() -> {
                    if (btnFloatOffsets != null) {
                        btnFloatOffsets.setEnabled(true);
                        btnFloatOffsets.setText("⚡ SYNC OFFSETS (LIVE SCAN)");
                    }
                    if (btnBannerScanOffsets != null) {
                        btnBannerScanOffsets.setEnabled(true);
                        btnBannerScanOffsets.setText("SCAN");
                    }
                    if (cardFloatMissingOffsets != null) {
                        cardFloatMissingOffsets.setVisibility(View.GONE);
                    }
                    if (txtFloatOffsetStatus != null) {
                        txtFloatOffsetStatus.setText("✓ New version ready to play! (Uploaded to GitHub)");
                        txtFloatOffsetStatus.setTextColor(Color.parseColor("#FF4ADE80"));
                    }
                    if (shieldPanelHost != null && currentTab == 7) {
                        shieldPanelHost.removeAllViews();
                        TextView tv = new TextView(this);
                        tv.setText("✓ New version ready to play!");
                        tv.setTextColor(Color.parseColor("#FF4ADE80"));
                        tv.setTextSize(10.5f);
                        tv.setTypeface(null, Typeface.BOLD);
                        shieldPanelHost.addView(tv);
                    }
                    boolean shouldReviveOverlay = Overlay.isRunning || getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                            .getBoolean("overlayShouldRun", false);
                    if (shouldReviveOverlay) {
                        stopService(new Intent(FloatLogo.this, Overlay.class));
                        rootLayout.postDelayed(() -> {
                            if (!isRunning) return;
                            Intent ov = new Intent(FloatLogo.this, Overlay.class);
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                startForegroundService(ov);
                            } else {
                                startService(ov);
                            }
                            refreshOverlayToggleBtn();
                            refreshHeaderBadges();
                            if (rootLayout != null) {
                                rootLayout.postDelayed(() -> {
                                    if (isRunning) refreshHeaderBadges();
                                }, 900L);
                            }
                        }, 280L);
                    }
                    AppUpdater.showOverlayBanner(FloatLogo.this, "New version ready to play!", AppUpdater.BANNER_SUCCESS);
                });
            }
        }).start();
    }

    private void refreshFloatShieldTab() {
        if (txtFloatShieldBadge == null || txtFloatShieldCounts == null || txtFloatShieldLog == null) return;
        final boolean shieldOn = CryonexConfig.firewallEnabled;

        new Thread(() -> {
            if (shieldOn) {
                String gPkg = VirtualSpaceManager.resolveInstalledPackage(this, CryonexConfig.gameVersion);
                RootIptablesFirewall.reattachOrRefresh(this, gPkg);
            }
            final long l4Blk = RootIptablesFirewall.blockedPackets.get();
            final long l4Alw = RootIptablesFirewall.allowedPackets.get();
            final boolean l4Active = RootIptablesFirewall.isRunning.get();
            final List<String> portHits = RootIptablesFirewall.getBlockedSummary();

            StringBuilder sb = new StringBuilder();
            sb.append("Mode: Root (Kernel L3-L7 + Hosts)\n");
            sb.append("Engine: External Safe (Zero-Injection) | Allowed: ").append(l4Alw).append('\n');
            if (!portHits.isEmpty()) {
                sb.append("\nNetwork Blocked:\n");
                int lim = Math.min(portHits.size(), 12);
                for (int i = 0; i < lim; i++) sb.append("• ").append(portHits.get(i)).append('\n');
            } else {
                sb.append("No blocked hits recorded yet.");
            }
            final String logTxt = sb.toString().trim();

            if (rootLayout != null) {
                rootLayout.post(() -> {
                    if (txtFloatShieldBadge == null) return;
                    syncingFloatShield = true;
                    try {
                        if (swFloatShield != null && swFloatShield.isChecked() != shieldOn) {
                            swFloatShield.setChecked(shieldOn);
                        }
                        if (swFloatCapturePrivacy != null && swFloatCapturePrivacy.isChecked() != CryonexConfig.hideFromCapture) {
                            swFloatCapturePrivacy.setChecked(CryonexConfig.hideFromCapture);
                        }
                        if (swFloatDotQuic != null && swFloatDotQuic.isChecked() != CryonexConfig.shieldBlockDotQuic) {
                            swFloatDotQuic.setChecked(CryonexConfig.shieldBlockDotQuic);
                        }
                        if (swFloatAutoArm != null && swFloatAutoArm.isChecked() != CryonexConfig.shieldAutoArm) {
                            swFloatAutoArm.setChecked(CryonexConfig.shieldAutoArm);
                        }
                        if (swFloatAutoClean != null && swFloatAutoClean.isChecked() != CryonexConfig.shieldAutoCleanOnStop) {
                            swFloatAutoClean.setChecked(CryonexConfig.shieldAutoCleanOnStop);
                        }
                        if (refreshShieldProfileSeg != null) {
                            refreshShieldProfileSeg.run();
                        }
                    } finally {
                        syncingFloatShield = false;
                    }
                    if (!shieldOn) {
                        txtFloatShieldBadge.setText("● SHIELD OFF");
                        txtFloatShieldBadge.setTextColor(Color.parseColor("#FF64748B"));
                    } else if (l4Active) {
                        txtFloatShieldBadge.setText("● ROOT SHIELD ACTIVE");
                        txtFloatShieldBadge.setTextColor(Color.parseColor("#FF4ADE80"));
                    } else {
                        txtFloatShieldBadge.setText("● SHIELD READY");
                        txtFloatShieldBadge.setTextColor(Color.parseColor("#FFA78BFA"));
                    }
                    txtFloatShieldCounts.setText(String.format(Locale.US,
                            "Blocked: %d  (Kernel L3-L7)", l4Blk));
                    if (txtFloatPanelTitle != null) {
                        txtFloatPanelTitle.setText("BLOCKED ACTIVITY LOG");
                    }
                    if (shieldPanelHost != null) {
                        shieldPanelHost.removeAllViews();
                        txtFloatShieldLog.setText(logTxt);
                        shieldPanelHost.addView(txtFloatShieldLog);
                    }
                });
            }
        }).start();
    }

    private void selectTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < 8; i++) {
            boolean active = (i == idx);
            tabs[i].setVisibility(active ? View.VISIBLE : View.GONE);
            tabBtns[i].setTextColor(active ? Color.parseColor("#FFF8FAFC") : Color.parseColor("#FF94A3B8"));
            tabBtns[i].setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            GradientDrawable bg;
            if (active) {
                bg = new GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{Color.parseColor("#FF6366F1"), Color.parseColor("#FF8B5CF6")});
            } else {
                bg = new GradientDrawable();
                bg.setColor(Color.TRANSPARENT);
            }
            bg.setCornerRadius(dp(8));
            tabBtns[i].setBackground(bg);
        }
        if (idx == 1) {
            refreshTouchStatusCard(null);
        } else if (idx == 7) {
            refreshFloatShieldTab();
        }
    }

    private void addHeader(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text.toUpperCase());
        tv.setTextColor(Color.parseColor("#FFA78BFA"));
        tv.setTextSize(9.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setLetterSpacing(0.10f);
        tv.setPadding(0, dp(8), 0, dp(5));
        parent.addView(tv);
    }

    private interface ToggleCb { void onChange(boolean checked); }
    private interface SliderCb { void onChange(int val); }
    private interface ColorCb  { void onPick(int color); }
    private interface SegCb    { void onSelect(int idx); }
    private interface IntGetter { int get(); }

    private static final class SliderViews {
        final SeekBar seekBar;
        final TextView valView;
        SliderViews(SeekBar sb, TextView tv) { this.seekBar = sb; this.valView = tv; }
    }

    private Switch addToggle(LinearLayout parent, String label, boolean init, ToggleCb cb) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(Color.parseColor("#FFE2E8F0"));
        sw.setTextSize(11.5f);
        sw.setPadding(0, dp(3), 0, dp(3));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            int[][] states = new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}};
            sw.setThumbTintList(new ColorStateList(states, new int[]{
                    Color.parseColor("#FF8B5CF6"), Color.parseColor("#FF64748B")}));
            sw.setTrackTintList(new ColorStateList(states, new int[]{
                    Color.parseColor("#558B5CF6"), Color.parseColor("#FF1E2538")}));
        }
        sw.setChecked(init);
        sw.setOnCheckedChangeListener((b, isChecked) -> cb.onChange(isChecked));
        parent.addView(sw);
        return sw;
    }

    private void addSegmented(LinearLayout parent, String label, String[] options, int initIdx, SegCb cb) {
        addSegmented(parent, label, options, initIdx, cb, null);
    }

    private Runnable addSegmented(LinearLayout parent, String label, String[] options, int initIdx, SegCb cb, IntGetter externalGetter) {
        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(Color.parseColor("#FFCBD5E1"));
        lbl.setTextSize(11f);
        lbl.setPadding(0, dp(5), 0, dp(4));
        parent.addView(lbl);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView[] btns = new TextView[options.length];
        final int[] cur = { Math.max(0, Math.min(options.length - 1, initIdx)) };

        Runnable refresh = () -> {
            if (externalGetter != null) {
                cur[0] = Math.max(0, Math.min(options.length - 1, externalGetter.get()));
            }
            for (int i = 0; i < options.length; i++) {
                boolean sel = (cur[0] == i);
                btns[i].setTextColor(sel ? Color.parseColor("#FFF8FAFC") : Color.parseColor("#FFCBD5E1"));
                GradientDrawable bg;
                if (sel) {
                    bg = new GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            new int[]{Color.parseColor("#FF6366F1"), Color.parseColor("#FF8B5CF6")});
                    bg.setStroke(dp(1), Color.parseColor("#88A855F7"));
                } else {
                    bg = new GradientDrawable();
                    bg.setColor(Color.parseColor("#FF14192B"));
                    bg.setStroke(dp(1), Color.parseColor("#FF28324D"));
                }
                bg.setCornerRadius(dp(7));
                btns[i].setBackground(bg);
            }
        };

        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView btn = new TextView(this);
            btn.setText(options[i]);
            btn.setTextSize(9.5f);
            btn.setTypeface(null, Typeface.BOLD);
            btn.setGravity(Gravity.CENTER);
            btn.setPadding(dp(3), dp(7), dp(3), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < options.length - 1) lp.rightMargin = dp(4);
            btn.setLayoutParams(lp);
            btn.setOnClickListener(v -> {
                cur[0] = idx;
                cb.onSelect(idx);
                refresh.run();
            });
            btns[i] = btn;
            row.addView(btn);
        }
        refresh.run();
        parent.addView(row);
        return refresh;
    }

    private SliderViews addSlider(LinearLayout parent, String label, int min, int max, int init, String unit, SliderCb cb) {
        LinearLayout lblRow = new LinearLayout(this);
        lblRow.setOrientation(LinearLayout.HORIZONTAL);
        lblRow.setPadding(0, dp(5), 0, dp(2));

        TextView tvLbl = new TextView(this);
        tvLbl.setText(label);
        tvLbl.setTextColor(Color.parseColor("#FFCBD5E1"));
        tvLbl.setTextSize(11f);
        tvLbl.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvVal = new TextView(this);
        tvVal.setText(init + unit);
        tvVal.setTextColor(Color.parseColor("#FFA78BFA"));
        tvVal.setTextSize(11f);
        tvVal.setTypeface(null, Typeface.BOLD);

        lblRow.addView(tvLbl);
        lblRow.addView(tvVal);
        parent.addView(lblRow);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, init - min)));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ColorStateList accent = ColorStateList.valueOf(Color.parseColor("#FF8B5CF6"));
            sb.setProgressTintList(accent);
            sb.setThumbTintList(accent);
        }
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int val = min + progress;
                tvVal.setText(val + unit);
                if (fromUser) cb.onChange(val);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                save();
            }
        });
        parent.addView(sb);
        return new SliderViews(sb, tvVal);
    }

    private void addColorRow(LinearLayout parent, String label, int current, ColorCb cb) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#FFCBD5E1"));
        tv.setTextSize(11f);
        tv.setPadding(0, dp(6), 0, dp(4));
        parent.addView(tv);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        View[] swatches = new View[CryonexConfig.PALETTE.length];
        final int[] picked = { current };

        Runnable refreshSwatches = () -> {
            for (int i = 0; i < CryonexConfig.PALETTE.length; i++) {
                int col = CryonexConfig.PALETTE[i];
                boolean isSel = (col == picked[0]);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(col);
                bg.setCornerRadius(dp(6));
                bg.setStroke(dp(isSel ? 2 : 1), isSel ? Color.parseColor("#FF8B5CF6") : Color.parseColor("#FF334155"));
                swatches[i].setBackground(bg);
            }
        };

        for (int i = 0; i < CryonexConfig.PALETTE.length; i++) {
            final int col = CryonexConfig.PALETTE[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(24), dp(24));
            lp.rightMargin = dp(6);
            swatch.setLayoutParams(lp);
            swatch.setOnClickListener(v -> {
                picked[0] = col;
                refreshSwatches.run();
                cb.onPick(col);
            });
            swatches[i] = swatch;
            row.addView(swatch);
        }
        refreshSwatches.run();
        parent.addView(row);
    }

    private void refreshOffsetBannerState() {
        if (cardFloatMissingOffsets == null) return;
        int st = Overlay.isRunning ? Overlay.safeConnectionStatus() : -1;
        boolean missing = (st == 1) || !RootShieldToolkit.hasOffsetsForGame(this, CryonexConfig.gameVersion);
        String label = CryonexConfig.getGameLabel(CryonexConfig.gameVersion);

        if (missing) {
            cardFloatMissingOffsets.setVisibility(View.VISIBLE);
            if (txtMissingOffsetsTitle != null) {
                txtMissingOffsetsTitle.setText("⚠ SCAN OFFSETS FIRST (" + label + ")");
            }
            if (txtMissingOffsetsDesc != null) {
                txtMissingOffsetsDesc.setText("No offsets for PUBG " + label
                        + ". Enter Lobby / Training Ground & tap SCAN (auto-uploads to GitHub).");
            }
            if (btnBannerScanOffsets != null) {
                btnBannerScanOffsets.setEnabled(!offsetScanRunning);
                btnBannerScanOffsets.setText(offsetScanRunning ? "..." : "SCAN");
            }
            if (btnFloatOffsets != null && !offsetScanRunning) {
                btnFloatOffsets.setText("⚡ SCAN OFFSETS FIRST (" + label + ")");
            }
            if (txtFloatOffsetStatus != null && !offsetScanRunning) {
                txtFloatOffsetStatus.setText("No offsets for PUBG " + label
                        + ". Scan in Lobby / Training Ground first — auto-uploads to GitHub.");
                txtFloatOffsetStatus.setTextColor(Color.parseColor("#FFFACC15"));
            }
        } else {
            cardFloatMissingOffsets.setVisibility(View.GONE);
            if (btnFloatOffsets != null && !offsetScanRunning) {
                btnFloatOffsets.setText("⚡ SYNC OFFSETS (LIVE SCAN)");
            }
        }
    }

    private void toggleMenu() {
        menuOpen = !menuOpen;
        if (menuOpen) {
            refreshOverlayToggleBtn();
            refreshHeaderBadges();
            refreshOffsetBannerState();
            refreshTouchStatusCard(null);
            if (currentTab == 7) refreshFloatShieldTab();
        }
        menuWindow.setVisibility(menuOpen ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        stopService(new Intent(this, FloatAimbot.class));
        stopService(new Intent(this, Overlay.class));
        RootShieldToolkit.shutdownShieldAndCleanLogs(getApplicationContext(), true);
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isRunning = false;
        if (instance == this) instance = null;
        authHeartbeat.removeCallbacksAndMessages(null);
        calibPollHandler.removeCallbacksAndMessages(null);
        calibPolling = false;
        ESPView.activeCalibState = 0;
        if (touchZoneView != null && windowManager != null) {
            try { windowManager.removeView(touchZoneView); } catch (Throwable ignored) {}
            touchZoneView = null;
        }
        if (aimQuickIconView != null && windowManager != null) {
            try { windowManager.removeView(aimQuickIconView); } catch (Throwable ignored) {}
            aimQuickIconView = null;
            aimQuickIconParams = null;
        }
        CryonexConfig.aimQuickIconArmed = false;
        isTouchZoneMoving = false;
        if (FloatAimbot.isRunning) {
            stopService(new Intent(this, FloatAimbot.class));
        }
        if (Overlay.isRunning) {
            stopService(new Intent(this, Overlay.class));
            Overlay.isRunning = false;
        }
        if (rootLayout != null && windowManager != null) {
            try {
                windowManager.removeView(rootLayout);
            } catch (Throwable ignored) {}
        }
    }
}
