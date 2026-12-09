package com.main;

import android.app.Service;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import com.cryonex.app.R;

public class FloatAimbot extends Service {
    static {
        try {
            System.loadLibrary("cryonex");
        } catch (UnsatisfiedLinkError ignored) {}
    }

    public static native void AimbotPOV(int fov);
    public static volatile boolean isRunning = false;
    private static volatile FloatAimbot instance = null;

    private static final String[] BONE_NAMES = { "HEAD", "CHEST", "PELVIS", "KNEE" };

    private WindowManager windowManager;
    private View floatingView;
    private WindowManager.LayoutParams params;
    private Switch swTouchAim;
    private Switch swFov;
    private Switch swLead;
    private TextView boneBtn;
    private TextView calibBtn;
    private TextView moveZoneBtn;
    private TextView txtFov;
    private SeekBar sbFov;
    private TextView txtSm;
    private SeekBar sbSm;
    private boolean syncingUi = false;

    public static void syncFromConfig() {
        FloatAimbot inst = instance;
        if (inst != null && inst.floatingView != null) {
            inst.floatingView.post(inst::applyConfigToViews);
        }
    }

    public static void applyCapturePrivacy(final boolean hide) {
        final FloatAimbot inst = instance;
        if (inst == null || inst.floatingView == null || inst.windowManager == null || inst.params == null) {
            return;
        }
        inst.floatingView.post(() -> {
            if (inst.floatingView == null || inst.windowManager == null || inst.params == null) return;
            if (hide) {
                inst.params.flags |= WindowManager.LayoutParams.FLAG_SECURE;
            } else {
                inst.params.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
            }
            try {
                inst.windowManager.removeViewImmediate(inst.floatingView);
            } catch (Throwable t) {
                try { inst.windowManager.removeView(inst.floatingView); } catch (Throwable ignored) {}
            }
            try {
                inst.windowManager.addView(inst.floatingView, inst.params);
            } catch (Throwable t) {
                try { inst.windowManager.updateViewLayout(inst.floatingView, inst.params); } catch (Throwable ignored) {}
            }
        });
    }

    private void applyConfigToViews() {
        if (syncingUi) return;
        syncingUi = true;
        try {
            if (swTouchAim != null) swTouchAim.setChecked(CryonexConfig.touchAimEnabled);
            if (swFov != null) swFov.setChecked(CryonexConfig.aimVisualEnabled);
            if (swLead != null) swLead.setChecked(CryonexConfig.aimShowLead);
            int curBone = Math.max(0, Math.min(3, CryonexConfig.aimTargetBone));
            if (boneBtn != null) boneBtn.setText("BONE: " + BONE_NAMES[curBone] + "  ↻");
            if (calibBtn != null) {
                calibBtn.setText(CryonexConfig.touchCalibrated ? "RECALIBRATE TOUCH ✓" : "AUTO CALIBRATE TOUCH");
            }
            if (moveZoneBtn != null) {
                moveZoneBtn.setText(FloatLogo.isTouchZoneMoving ? "LOCK TOUCH ZONE ✓" : "MOVE TOUCH ZONE");
            }
            int fov = Math.max(40, Math.min(400, (int) CryonexConfig.aimFovRadius));
            if (txtFov != null) txtFov.setText("FOV Radius: " + fov + "px");
            if (sbFov != null) sbFov.setProgress(fov - 40);
            int sm = Math.max(1, Math.min(20, CryonexConfig.aimSmoothness));
            if (txtSm != null) txtSm.setText("Smoothness: " + sm);
            if (sbSm != null) sbSm.setProgress(sm - 1);
        } finally {
            syncingUi = false;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!AuthManager.restoreAuthIfNeeded(this)) {
            stopSelf();
            return;
        }
        try {
            CryonexConfig.load(this);
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

            LinearLayout container = new LinearLayout(this);
            container.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{Color.parseColor("#F2161B2E"), Color.parseColor("#F70B0E18")});
            bg.setStroke(dp(1), Color.parseColor("#668B5CF6"));
            bg.setCornerRadius(dp(16));
            container.setBackground(bg);
            container.setPadding(dp(12), dp(10), dp(12), dp(10));
            container.setMinimumWidth(dp(216));

            // Draggable Header Row with Circular Mini Logo
            LinearLayout headerRow = new LinearLayout(this);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            headerRow.setPadding(0, 0, 0, dp(6));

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
            LinearLayout.LayoutParams mhLp = new LinearLayout.LayoutParams(dp(22), dp(22));
            mhLp.rightMargin = dp(6);
            headerRow.addView(miniHalo, mhLp);

            TextView header = new TextView(this);
            header.setText("AIM QUICK HUD");
            header.setTextColor(Color.parseColor("#FFA78BFA"));
            header.setTextSize(11.5f);
            header.setTypeface(null, Typeface.BOLD);
            header.setLetterSpacing(0.08f);
            header.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            headerRow.addView(header);

            TextView btnClose = new TextView(this);
            btnClose.setText("✕");
            btnClose.setTextColor(Color.parseColor("#FFF87171"));
            btnClose.setTextSize(13.5f);
            btnClose.setPadding(dp(8), 0, dp(2), 0);
            btnClose.setOnClickListener(v -> stopSelf());
            headerRow.addView(btnClose);
            container.addView(headerRow);

            // Touch Aimbot Master Toggle
            swTouchAim = new Switch(this);
            swTouchAim.setText("Touch Aimbot");
            swTouchAim.setTextColor(Color.parseColor("#FF4ADE80"));
            swTouchAim.setTextSize(11.5f);
            swTouchAim.setChecked(CryonexConfig.touchAimEnabled);
            swTouchAim.setOnCheckedChangeListener((b, checked) -> {
                if (syncingUi) return;
                CryonexConfig.touchAimEnabled = checked;
                CryonexConfig.save(this);
                FloatLogo.syncTouchAimToNative();
                FloatLogo.syncAimFromConfig();
            });
            container.addView(swTouchAim);

            // Visual Target Lock Toggle
            swFov = new Switch(this);
            swFov.setText("Target Overlay");
            swFov.setTextColor(Color.parseColor("#FFE2E8F0"));
            swFov.setTextSize(11.5f);
            swFov.setChecked(CryonexConfig.aimVisualEnabled);
            swFov.setOnCheckedChangeListener((b, checked) -> {
                if (syncingUi) return;
                CryonexConfig.aimVisualEnabled = checked;
                CryonexConfig.save(this);
                try { FloatLogo.SettingValue(12, checked); } catch (Throwable ignored) {}
                FloatLogo.syncAimFromConfig();
            });
            container.addView(swFov);

            // Lead Prediction Toggle
            swLead = new Switch(this);
            swLead.setText("Velocity Lead");
            swLead.setTextColor(Color.parseColor("#FFCBD5E1"));
            swLead.setTextSize(11f);
            swLead.setChecked(CryonexConfig.aimShowLead);
            swLead.setOnCheckedChangeListener((b, checked) -> {
                if (syncingUi) return;
                CryonexConfig.aimShowLead = checked;
                CryonexConfig.save(this);
                FloatLogo.syncTouchAimToNative();
                FloatLogo.syncAimFromConfig();
            });
            container.addView(swLead);

            // One-Tap Touch Auto-Calibration Pill
            calibBtn = new TextView(this);
            calibBtn.setText(CryonexConfig.touchCalibrated ? "RECALIBRATE TOUCH ✓" : "AUTO CALIBRATE TOUCH");
            calibBtn.setTextColor(Color.parseColor("#FFFACC15"));
            calibBtn.setTextSize(10f);
            calibBtn.setTypeface(null, Typeface.BOLD);
            calibBtn.setGravity(Gravity.CENTER);
            calibBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
            GradientDrawable cBg = new GradientDrawable();
            cBg.setColor(Color.parseColor("#24FACC15"));
            cBg.setStroke(dp(1), Color.parseColor("#88FACC15"));
            cBg.setCornerRadius(dp(8));
            calibBtn.setBackground(cBg);
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            cLp.topMargin = dp(5);
            calibBtn.setLayoutParams(cLp);
            calibBtn.setOnClickListener(v -> FloatLogo.requestAutoCalibration());
            container.addView(calibBtn);

            // Interactive Move / Lock Touch Zone Pill
            moveZoneBtn = new TextView(this);
            moveZoneBtn.setText(FloatLogo.isTouchZoneMoving ? "LOCK TOUCH ZONE ✓" : "MOVE TOUCH ZONE");
            moveZoneBtn.setTextColor(Color.parseColor("#FF4ADE80"));
            moveZoneBtn.setTextSize(10f);
            moveZoneBtn.setTypeface(null, Typeface.BOLD);
            moveZoneBtn.setGravity(Gravity.CENTER);
            moveZoneBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
            GradientDrawable mzBg = new GradientDrawable();
            mzBg.setColor(Color.parseColor("#1E4ADE80"));
            mzBg.setStroke(dp(1), Color.parseColor("#774ADE80"));
            mzBg.setCornerRadius(dp(8));
            moveZoneBtn.setBackground(mzBg);
            LinearLayout.LayoutParams mzLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            mzLp.topMargin = dp(5);
            moveZoneBtn.setLayoutParams(mzLp);
            moveZoneBtn.setOnClickListener(v -> FloatLogo.toggleMoveTouchZone());
            container.addView(moveZoneBtn);

            // Quick Bone Cycle Pill
            boneBtn = new TextView(this);
            int curBone = Math.max(0, Math.min(3, CryonexConfig.aimTargetBone));
            boneBtn.setText("BONE: " + BONE_NAMES[curBone] + "  ↻");
            boneBtn.setTextColor(Color.parseColor("#FFF8FAFC"));
            boneBtn.setTextSize(10.5f);
            boneBtn.setTypeface(null, Typeface.BOLD);
            boneBtn.setGravity(Gravity.CENTER);
            boneBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
            GradientDrawable bBg = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Color.parseColor("#FF6366F1"), Color.parseColor("#FF8B5CF6")});
            bBg.setCornerRadius(dp(9));
            boneBtn.setBackground(bBg);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bLp.topMargin = dp(6);
            bLp.bottomMargin = dp(6);
            boneBtn.setLayoutParams(bLp);
            boneBtn.setOnClickListener(v -> {
                CryonexConfig.aimTargetBone = (CryonexConfig.aimTargetBone + 1) % 4;
                boneBtn.setText("BONE: " + BONE_NAMES[CryonexConfig.aimTargetBone] + "  ↻");
                CryonexConfig.save(this);
                try { FloatLogo.Target(CryonexConfig.aimTargetBone); } catch (Throwable ignored) {}
                FloatLogo.syncAimFromConfig();
            });
            container.addView(boneBtn);

            // Synchronized FOV Radius Slider (shared live with Menu Aiming Tab!)
            int initFov = Math.max(40, Math.min(400, (int) CryonexConfig.aimFovRadius));
            txtFov = new TextView(this);
            txtFov.setText("FOV Radius: " + initFov + "px");
            txtFov.setTextColor(Color.parseColor("#FF94A3B8"));
            txtFov.setTextSize(10.5f);
            container.addView(txtFov);

            sbFov = new SeekBar(this);
            sbFov.setMax(360);
            sbFov.setProgress(initFov - 40);
            tintSeekBar(sbFov);
            sbFov.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int val = 40 + progress;
                    txtFov.setText("FOV Radius: " + val + "px");
                    if (syncingUi || !fromUser) return;
                    CryonexConfig.aimFovRadius = val;
                    try { AimbotPOV(val); } catch (Throwable ignored) {}
                    FloatLogo.syncAimFromConfig();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    CryonexConfig.save(FloatAimbot.this);
                }
            });
            container.addView(sbFov);

            // Synchronized Smoothness Slider
            int initSm = Math.max(1, Math.min(20, CryonexConfig.aimSmoothness));
            txtSm = new TextView(this);
            txtSm.setText("Smoothness: " + initSm);
            txtSm.setTextColor(Color.parseColor("#FF94A3B8"));
            txtSm.setTextSize(10.5f);
            txtSm.setPadding(0, dp(4), 0, 0);
            container.addView(txtSm);

            sbSm = new SeekBar(this);
            sbSm.setMax(19);
            sbSm.setProgress(initSm - 1);
            tintSeekBar(sbSm);
            sbSm.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int val = 1 + progress;
                    txtSm.setText("Smoothness: " + val);
                    if (syncingUi || !fromUser) return;
                    CryonexConfig.aimSmoothness = val;
                    FloatLogo.syncTouchAimToNative();
                    FloatLogo.syncAimFromConfig();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    CryonexConfig.save(FloatAimbot.this);
                }
            });
            container.addView(sbSm);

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
            params.setTitle("PointerCalibration");
            params.gravity = Gravity.TOP | Gravity.END;
            params.x = dp(14);
            params.y = dp(90);

            headerRow.setOnTouchListener(new View.OnTouchListener() {
                private int initialX, initialY;
                private float initialTouchX, initialTouchY;
                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    switch (event.getAction()) {
                        case MotionEvent.ACTION_DOWN:
                            initialX = params.x;
                            initialY = params.y;
                            initialTouchX = event.getRawX();
                            initialTouchY = event.getRawY();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            params.x = initialX - (int) (event.getRawX() - initialTouchX);
                            params.y = initialY + (int) (event.getRawY() - initialTouchY);
                            if (windowManager != null && floatingView != null) {
                                windowManager.updateViewLayout(floatingView, params);
                            }
                            return true;
                    }
                    return false;
                }
            });

            floatingView = container;
            windowManager.addView(floatingView, params);
            instance = this;
            isRunning = true;
        } catch (Throwable t) {
            stopSelf();
        }
    }

    private void tintSeekBar(SeekBar sb) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ColorStateList accent = ColorStateList.valueOf(Color.parseColor("#FF8B5CF6"));
            sb.setProgressTintList(accent);
            sb.setThumbTintList(accent);
        }
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        RootShieldToolkit.shutdownShieldAndCleanLogs(getApplicationContext(), true);
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isRunning = false;
        if (instance == this) instance = null;
        if (floatingView != null && windowManager != null) {
            try {
                windowManager.removeView(floatingView);
            } catch (Throwable ignored) {}
            floatingView = null;
        }
    }
}
