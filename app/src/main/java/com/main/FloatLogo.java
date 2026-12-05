package com.main;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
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
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.cryonex.app.R;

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

    public static volatile boolean isRunning = false;
    private static volatile FloatLogo instance = null;

    private WindowManager windowManager;
    private WindowManager.LayoutParams params;
    private LinearLayout rootLayout;
    private LinearLayout menuWindow;
    private final LinearLayout[] tabs = new LinearLayout[7];
    private final TextView[] tabBtns = new TextView[7];
    private Button btnOverlayToggle;
    private TextView btnQuickFight;
    private TextView btnQuickAim;
    private TextView txtLiveState;
    private Switch swAimEnable;
    private Switch swAimLead;
    private SeekBar sbAimFov;
    private TextView tvAimFovVal;
    private SeekBar sbAimSmooth;
    private TextView tvAimSmoothVal;
    private Runnable refreshAimBoneSeg;
    private boolean syncingAimUi = false;
    private boolean menuOpen = false;
    private int currentTab = 6;

    public static void syncAimFromConfig() {
        FloatLogo inst = instance;
        if (inst != null && inst.rootLayout != null) {
            inst.rootLayout.post(inst::applyAimConfigToMenu);
        }
    }

    private void applyAimConfigToMenu() {
        if (syncingAimUi) return;
        syncingAimUi = true;
        try {
            if (swAimEnable != null) swAimEnable.setChecked(CryonexConfig.aimVisualEnabled);
            if (swAimLead != null) swAimLead.setChecked(CryonexConfig.aimShowLead);
            if (refreshAimBoneSeg != null) refreshAimBoneSeg.run();
            int fov = Math.max(40, Math.min(400, (int) CryonexConfig.aimFovRadius));
            if (sbAimFov != null) sbAimFov.setProgress(fov - 40);
            if (tvAimFovVal != null) tvAimFovVal.setText(fov + "px");
            int sm = Math.max(1, Math.min(20, CryonexConfig.aimSmoothness));
            if (sbAimSmooth != null) sbAimSmooth.setProgress(sm - 1);
            if (tvAimSmoothVal != null) tvAimSmoothVal.setText(String.valueOf(sm));
        } finally {
            syncingAimUi = false;
        }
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
                        Toast.makeText(FloatLogo.this,
                                res.banned ? "Account banned" : "Subscription expired — renew on Telegram",
                                Toast.LENGTH_LONG).show();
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
        String channelId = "cryonex_overlay";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    channelId, "Cryonex Overlay", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, channelId)
                : new Notification.Builder(this);
        Notification n = nb.setContentTitle("Cryonex V1.6 Active")
                .setContentText("External read-only overlay service running")
                .setSmallIcon(R.drawable.cx_logo)
                .setOngoing(true)
                .build();
        startForeground(101, n);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!AuthManager.isAuthorized()) {
            stopSelf();
            return;
        }
        try {
            CryonexConfig.load(this);
            syncAllJniSettings();
            startForegroundNotification();
            setTheme(R.style.Theme_Cryonex);
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);

            int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    layoutType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
            );
            params.gravity = Gravity.TOP | Gravity.START;
            params.x = dp(18);
            params.y = dp(64);

            buildUi();
            windowManager.addView(rootLayout, params);
            instance = this;
            isRunning = true;
            authHeartbeat.postDelayed(authCheckTask, HEARTBEAT_INTERVAL_MS);
        } catch (Throwable t) {
            Toast.makeText(this, "FloatLogo error: " + t.getMessage(), Toast.LENGTH_LONG).show();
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

        // 1. Draggable CX Floating Icon
        ImageView cxIcon = new ImageView(this);
        cxIcon.setImageResource(R.drawable.cx_logo);
        int iconPx = dp(48);
        cxIcon.setLayoutParams(new LinearLayout.LayoutParams(iconPx, iconPx));
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setColor(Color.parseColor("#EE0E1320"));
        iconBg.setStroke(dp(2), Color.parseColor("#FF38BDF8"));
        iconBg.setCornerRadius(dp(24));
        cxIcon.setBackground(iconBg);
        cxIcon.setPadding(dp(7), dp(7), dp(7), dp(7));
        cxIcon.setElevation(dp(6));
        cxIcon.setOnTouchListener(makeDragListener(true));

        // Responsive menu size (never clips on compact landscape or portrait displays)
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int menuW = Math.min(dp(420), (int) (dm.widthPixels * 0.90f));
        int menuH = Math.min(dp(336), (int) (dm.heightPixels * 0.72f));
        menuW = Math.max(dp(310), menuW);
        menuH = Math.max(dp(250), menuH);

        // 2. Cryonex V1.6 Obsidian-Glass 7-Tab Menu Window
        menuWindow = new LinearLayout(this);
        menuWindow.setOrientation(LinearLayout.VERTICAL);
        menuWindow.setVisibility(View.GONE);
        menuWindow.setAlpha(CryonexConfig.menuOpacity / 100f);
        GradientDrawable winBg = new GradientDrawable();
        winBg.setColor(Color.parseColor("#F50C101B"));
        winBg.setStroke(dp(1), Color.parseColor("#7738BDF8"));
        winBg.setCornerRadius(dp(14));
        menuWindow.setBackground(winBg);
        menuWindow.setElevation(dp(8));
        LinearLayout.LayoutParams winLp = new LinearLayout.LayoutParams(menuW, menuH);
        winLp.topMargin = dp(6);
        menuWindow.setLayoutParams(winLp);

        // Draggable Top Header Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable topBg = new GradientDrawable();
        topBg.setColor(Color.parseColor("#FF080B14"));
        topBg.setCornerRadii(new float[]{dp(14), dp(14), dp(14), dp(14), 0, 0, 0, 0});
        topBar.setBackground(topBg);
        topBar.setPadding(dp(12), dp(9), dp(10), dp(9));
        topBar.setOnTouchListener(makeDragListener(false));

        TextView title = new TextView(this);
        title.setText("CRYONEX V1.6");
        title.setTextColor(Color.parseColor("#FF38BDF8"));
        title.setTextSize(12.5f);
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
            Toast.makeText(this, CryonexConfig.fightMode ? "Fight Mode ON" : "Fight Mode OFF", Toast.LENGTH_SHORT).show();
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

        // Subtle cyan divider
        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#2A38BDF8"));
        divider.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
        menuWindow.addView(divider);

        // Body: Left Sidebar + Right Scrollable Content
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackgroundColor(Color.parseColor("#FF0B0F1A"));
        sidebar.setLayoutParams(new LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.MATCH_PARENT));
        sidebar.setPadding(dp(6), dp(8), dp(6), dp(8));

        String[] names = { "Visual", "Aiming", "Colors", "Loot", "Vehicles", "Perf", "Engine" };
        for (int i = 0; i < 7; i++) {
            final int idx = i;
            tabBtns[i] = makeTabButton(names[i]);
            tabBtns[i].setOnClickListener(v -> selectTab(idx));
            sidebar.addView(tabBtns[i]);

            tabs[i] = new LinearLayout(this);
            tabs[i].setOrientation(LinearLayout.VERTICAL);
        }
        body.addView(sidebar);

        ScrollView contentScroll = new ScrollView(this);
        contentScroll.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        contentScroll.setPadding(dp(12), dp(8), dp(12), dp(10));

        LinearLayout contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);

        // --- TAB 0: VISUAL & RADAR ---
        addHeader(tabs[0], "Player Visuals");
        addToggle(tabs[0], "ESP Box", CryonexConfig.showBox, c -> { CryonexConfig.showBox = c; save(); });
        addToggle(tabs[0], "Corner Box Style", CryonexConfig.cornerBox, c -> { CryonexConfig.cornerBox = c; save(); });
        addToggle(tabs[0], "Box Fill Tint", CryonexConfig.boxFill, c -> { CryonexConfig.boxFill = c; save(); });
        addToggle(tabs[0], "Bone Skeleton", CryonexConfig.showSkeleton, c -> { CryonexConfig.showSkeleton = c; save(); });
        addToggle(tabs[0], "Head Circle", CryonexConfig.showHead, c -> { CryonexConfig.showHead = c; save(); });
        addToggle(tabs[0], "Health Bar", CryonexConfig.showHealth, c -> { CryonexConfig.showHealth = c; save(); });
        addToggle(tabs[0], "Health Bar On Top", CryonexConfig.hpBarTop, c -> { CryonexConfig.hpBarTop = c; save(); });
        addToggle(tabs[0], "Player Name & Knocked", CryonexConfig.showPlayerName, c -> { CryonexConfig.showPlayerName = c; save(); });
        addToggle(tabs[0], "Squad / Team ID Badge", CryonexConfig.showTeamBadge, c -> { CryonexConfig.showTeamBadge = c; save(); });
        addToggle(tabs[0], "Enemy Weapon & Clip Ammo", CryonexConfig.showEnemyWeapon, c -> { CryonexConfig.showEnemyWeapon = c; save(); });
        addToggle(tabs[0], "Visible LOS Highlight", CryonexConfig.showVisibleHighlight, c -> { CryonexConfig.showVisibleHighlight = c; save(); });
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

        // --- TAB 1: AIMING & TARGET TRACKING OVERLAY ---
        addHeader(tabs[1], "Aiming & Target Tracking");
        swAimEnable = addToggle(tabs[1], "Enable Target Tracking", CryonexConfig.aimVisualEnabled, c -> {
            if (syncingAimUi) return;
            CryonexConfig.aimVisualEnabled = c;
            try { SettingValue(12, c); } catch (Throwable ignored) {}
            save();
            FloatAimbot.syncFromConfig();
        });
        addToggle(tabs[1], "Show Dynamic FOV Ring", CryonexConfig.aimShowFov, c -> { CryonexConfig.aimShowFov = c; save(); });
        addToggle(tabs[1], "Target Lock Line & Anchor", CryonexConfig.aimShowLine, c -> { CryonexConfig.aimShowLine = c; save(); });
        swAimLead = addToggle(tabs[1], "Ballistic Velocity Lead", CryonexConfig.aimShowLead, c -> {
            if (syncingAimUi) return;
            CryonexConfig.aimShowLead = c;
            save();
            FloatAimbot.syncFromConfig();
        });
        addToggle(tabs[1], "Lock Telemetry HUD Pill", CryonexConfig.aimShowTelemetry, c -> { CryonexConfig.aimShowTelemetry = c; save(); });
        addToggle(tabs[1], "Ignore Knocked Targets", CryonexConfig.aimIgnoreKnocked, c -> { CryonexConfig.aimIgnoreKnocked = c; save(); });
        addToggle(tabs[1], "Ignore Bots", CryonexConfig.aimIgnoreBots, c -> { CryonexConfig.aimIgnoreBots = c; save(); });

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

        SliderViews smSlider = addSlider(tabs[1], "Tracking Smoothness", 1, 20, CryonexConfig.aimSmoothness, "", v -> {
            if (syncingAimUi) return;
            CryonexConfig.aimSmoothness = v;
            FloatAimbot.syncFromConfig();
        });
        sbAimSmooth = smSlider.seekBar;
        tvAimSmoothVal = smSlider.valView;

        addSlider(tabs[1], "Max Target Distance", 50, 400, (int) CryonexConfig.aimMaxDist, "m", v -> {
            CryonexConfig.aimMaxDist = v;
            try { Range(v); } catch (Throwable ignored) {}
        });

        Button btnAimHud = makeActionBtn("TOGGLE FLOATING AIM HUD", "#FF1E293B", "#FF38BDF8");
        btnAimHud.setOnClickListener(v -> {
            if (!FloatAimbot.isRunning) {
                startService(new Intent(this, FloatAimbot.class));
                Toast.makeText(this, "Aim Quick HUD opened", Toast.LENGTH_SHORT).show();
            } else {
                stopService(new Intent(this, FloatAimbot.class));
                Toast.makeText(this, "Aim Quick HUD closed", Toast.LENGTH_SHORT).show();
            }
            btnAimHud.postDelayed(this::refreshHeaderBadges, 120L);
        });
        tabs[1].addView(btnAimHud);

        TextView aimNotice = new TextView(this);
        aimNotice.setText("Visual target acquisition, ballistic lead & smooth reticle tracking.");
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
        addHeader(tabs[5], "Anti-Flicker & Frame Pacing");
        addToggle(tabs[5], "Anti-Flicker Frame Hold", CryonexConfig.antiFlickerHold, c -> {
            CryonexConfig.antiFlickerHold = c;
            try { SettingValue(15, c); } catch (Throwable ignored) {}
            save();
        });
        addToggle(tabs[5], "Micro-Jitter Smoothing", CryonexConfig.smoothTracking, c -> {
            CryonexConfig.smoothTracking = c;
            try { SettingValue(16, c); } catch (Throwable ignored) {}
            save();
        });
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
                startService(new Intent(this, Overlay.class));
                Overlay.isRunning = true;
            } else {
                stopService(new Intent(this, Overlay.class));
                Overlay.isRunning = false;
            }
            refreshOverlayToggleBtn();
            refreshHeaderBadges();
        });
        tabs[6].addView(btnOverlayToggle);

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
            rebuildUiAfterConfigChange("Settings reset to V1.6 defaults");
        });

        Button btnExit = makeActionBtn("EXIT ALL", "#FF2A1419", "#FFF87171");
        btnExit.setLayoutParams(new LinearLayout.LayoutParams(0, dp(36), 1f));
        btnExit.setOnClickListener(v -> {
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            stopSelf();
        });

        footer.addView(btnReset);
        footer.addView(btnExit);
        tabs[6].addView(footer);

        for (int i = 0; i < 7; i++) contentHost.addView(tabs[i]);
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
        windowManager.addView(rootLayout, params);
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show();
    }

    private TextView makePresetChip(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#FF38BDF8"));
        tv.setTextSize(9.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(4), dp(7), dp(4), dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1A38BDF8"));
        bg.setStroke(dp(1), Color.parseColor("#5538BDF8"));
        bg.setCornerRadius(dp(7));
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

    public static void syncSettingsToNative() {
        try {
            SettingValue(8, CryonexConfig.showVehicles);
            SettingValue(9, CryonexConfig.showItems);
            SettingValue(12, CryonexConfig.aimVisualEnabled);
            SettingValue(13, CryonexConfig.showAlert360);
            SettingValue(14, CryonexConfig.fightMode);
            SettingValue(15, CryonexConfig.antiFlickerHold);
            SettingValue(16, CryonexConfig.smoothTracking);
            FloatAimbot.AimbotPOV((int) CryonexConfig.aimFovRadius);
            Range((int) CryonexConfig.aimMaxDist);
            Target(CryonexConfig.aimTargetBone);
            AimWhen(CryonexConfig.aimTriggerMode);
            AimBy(CryonexConfig.aimPriority);
        } catch (Throwable ignored) {}
    }

    private void syncAllJniSettings() {
        syncSettingsToNative();
    }

    private void refreshOverlayToggleBtn() {
        if (btnOverlayToggle == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        if (Overlay.isRunning) {
            btnOverlayToggle.setText("STOP OVERLAY");
            bg.setColor(Color.parseColor("#FFEF4444"));
            btnOverlayToggle.setTextColor(Color.WHITE);
        } else {
            btnOverlayToggle.setText("START OVERLAY");
            bg.setColor(Color.parseColor("#FF38BDF8"));
            btnOverlayToggle.setTextColor(Color.parseColor("#FF080A10"));
        }
        btnOverlayToggle.setBackground(bg);
    }

    private void refreshHeaderBadges() {
        if (txtLiveState != null) {
            if (Overlay.isRunning) {
                int st = Overlay.safeConnectionStatus();
                if (st == 0) {
                    txtLiveState.setText("● LIVE");
                    txtLiveState.setTextColor(Color.parseColor("#FF4ADE80"));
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
            bg.setCornerRadius(dp(6));
            if (FloatAimbot.isRunning) {
                bg.setColor(Color.parseColor("#FF38BDF8"));
                btnQuickAim.setTextColor(Color.parseColor("#FF080A10"));
            } else {
                bg.setColor(Color.parseColor("#FF161C2C"));
                bg.setStroke(dp(1), Color.parseColor("#FF334155"));
                btnQuickAim.setTextColor(Color.parseColor("#FF94A3B8"));
            }
            btnQuickAim.setBackground(bg);
        }
    }

    private void selectTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < 7; i++) {
            boolean active = (i == idx);
            tabs[i].setVisibility(active ? View.VISIBLE : View.GONE);
            tabBtns[i].setTextColor(active ? Color.parseColor("#FF080A10") : Color.parseColor("#FF94A3B8"));
            tabBtns[i].setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(active ? Color.parseColor("#FF38BDF8") : Color.TRANSPARENT);
            bg.setCornerRadius(dp(7));
            tabBtns[i].setBackground(bg);
        }
    }

    private void addHeader(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text.toUpperCase());
        tv.setTextColor(Color.parseColor("#FF38BDF8"));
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
                btns[i].setTextColor(sel ? Color.parseColor("#FF080A10") : Color.parseColor("#FFCBD5E1"));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(sel ? Color.parseColor("#FF38BDF8") : Color.parseColor("#FF161C2C"));
                bg.setStroke(dp(1), sel ? Color.parseColor("#FF38BDF8") : Color.parseColor("#FF263147"));
                bg.setCornerRadius(dp(6));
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
        tvVal.setTextColor(Color.parseColor("#FF38BDF8"));
        tvVal.setTextSize(11f);
        tvVal.setTypeface(null, Typeface.BOLD);

        lblRow.addView(tvLbl);
        lblRow.addView(tvVal);
        parent.addView(lblRow);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, init - min)));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ColorStateList accent = ColorStateList.valueOf(Color.parseColor("#FF38BDF8"));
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
                bg.setStroke(dp(isSel ? 2 : 1), isSel ? Color.parseColor("#FF38BDF8") : Color.parseColor("#FF334155"));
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

    private void toggleMenu() {
        menuOpen = !menuOpen;
        if (menuOpen) {
            refreshOverlayToggleBtn();
            refreshHeaderBadges();
        }
        menuWindow.setVisibility(menuOpen ? View.VISIBLE : View.GONE);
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
