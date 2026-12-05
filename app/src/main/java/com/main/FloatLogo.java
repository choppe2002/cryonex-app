package com.main;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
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

    private WindowManager windowManager;
    private WindowManager.LayoutParams params;
    private LinearLayout rootLayout;
    private LinearLayout menuWindow;
    private final LinearLayout[] tabs = new LinearLayout[7];
    private final TextView[] tabBtns = new TextView[7];
    private boolean menuOpen = false;
    private boolean espRunning = false;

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
        Notification n = nb.setContentTitle("Cryonex V1.4 Active")
                .setContentText("Floating overlay running")
                .setSmallIcon(R.drawable.cx_logo)
                .setOngoing(true)
                .build();
        startForeground(101, n);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            CryonexConfig.load(this);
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
            params.x = 36;
            params.y = 120;

            buildUi();
            windowManager.addView(rootLayout, params);
        } catch (Throwable t) {
            Toast.makeText(this, "FloatLogo error: " + t.getMessage(), Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    private void buildUi() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);

        // 1. Draggable CX Floating Logo
        ImageView cxIcon = new ImageView(this);
        cxIcon.setImageResource(R.drawable.cx_logo);
        int iconPx = dp(48);
        cxIcon.setLayoutParams(new LinearLayout.LayoutParams(iconPx, iconPx));
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setColor(Color.parseColor("#FF11131A"));
        iconBg.setStroke(dp(2), Color.parseColor("#FF38BDF8"));
        iconBg.setCornerRadius(dp(24));
        cxIcon.setBackground(iconBg);
        cxIcon.setPadding(dp(6), dp(6), dp(6), dp(6));

        cxIcon.setOnTouchListener(new View.OnTouchListener() {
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
                        windowManager.updateViewLayout(rootLayout, params);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) toggleMenu();
                        return true;
                }
                return false;
            }
        });

        // 2. Cryonex V1.4 Cyber-Dark 7-Tab Menu Window
        menuWindow = new LinearLayout(this);
        menuWindow.setOrientation(LinearLayout.VERTICAL);
        menuWindow.setVisibility(View.GONE);
        menuWindow.setAlpha(CryonexConfig.menuOpacity / 100f);
        GradientDrawable winBg = new GradientDrawable();
        winBg.setColor(Color.parseColor("#F212141C"));
        winBg.setStroke(dp(1), Color.parseColor("#FF38BDF8"));
        winBg.setCornerRadius(dp(12));
        menuWindow.setBackground(winBg);
        LinearLayout.LayoutParams winLp = new LinearLayout.LayoutParams(dp(390), dp(300));
        winLp.topMargin = dp(8);
        menuWindow.setLayoutParams(winLp);

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#FF0E1018"));
        topBar.setPadding(dp(12), dp(9), dp(12), dp(9));

        TextView title = new TextView(this);
        title.setText("CRYONEX V1.4");
        title.setTextColor(Color.parseColor("#FF38BDF8"));
        title.setTextSize(13f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        topBar.addView(title);

        TextView btnMin = new TextView(this);
        btnMin.setText("✕");
        btnMin.setTextColor(Color.parseColor("#FFF87171"));
        btnMin.setTextSize(15f);
        btnMin.setPadding(dp(8), 0, dp(4), 0);
        btnMin.setOnClickListener(v -> toggleMenu());
        topBar.addView(btnMin);
        menuWindow.addView(topBar);

        // Body: Left 6-Tab Sidebar + Right Scrollable Content
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackgroundColor(Color.parseColor("#FF111217"));
        sidebar.setLayoutParams(new LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.MATCH_PARENT));
        sidebar.setPadding(dp(6), dp(6), dp(6), dp(6));

        String[] names = { "Visual", "Aimbot", "Colors", "Items", "Vehicles", "Perf", "UI" };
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
        contentScroll.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);

        // TAB 0: VISUAL SETTINGS
        addHeader(tabs[0], "Visual Settings");
        addToggle(tabs[0], "ESP Box", CryonexConfig.showBox, c -> { CryonexConfig.showBox = c; save(); });
        addToggle(tabs[0], "Corner Box Style", CryonexConfig.cornerBox, c -> { CryonexConfig.cornerBox = c; save(); });
        addToggle(tabs[0], "Box Fill", CryonexConfig.boxFill, c -> { CryonexConfig.boxFill = c; save(); });
        addToggle(tabs[0], "Skeleton", CryonexConfig.showSkeleton, c -> { CryonexConfig.showSkeleton = c; save(); });
        addToggle(tabs[0], "Head Circle", CryonexConfig.showHead, c -> { CryonexConfig.showHead = c; save(); });
        addToggle(tabs[0], "Health Bar", CryonexConfig.showHealth, c -> { CryonexConfig.showHealth = c; save(); });
        addToggle(tabs[0], "Health Bar On Top", CryonexConfig.hpBarTop, c -> { CryonexConfig.hpBarTop = c; save(); });
        addToggle(tabs[0], "Player Names & Knocked", CryonexConfig.showPlayerName, c -> { CryonexConfig.showPlayerName = c; save(); });
        addToggle(tabs[0], "Enemy Weapon & Ammo", CryonexConfig.showEnemyWeapon, c -> { CryonexConfig.showEnemyWeapon = c; save(); });
        addToggle(tabs[0], "360° Off-Screen Alert", CryonexConfig.showAlert360, c -> {
            CryonexConfig.showAlert360 = c;
            try { SettingValue(13, c); } catch (Throwable ignored) {}
            save();
        });
        addToggle(tabs[0], "Fight Mode (Hide Loot/Veh)", CryonexConfig.fightMode, c -> {
            CryonexConfig.fightMode = c;
            try { SettingValue(14, c); } catch (Throwable ignored) {}
            save();
        });
        addToggle(tabs[0], "Snaplines", CryonexConfig.showLine, c -> { CryonexConfig.showLine = c; save(); });
        addToggle(tabs[0], "Line From Middle", CryonexConfig.lineFromMiddle, c -> { CryonexConfig.lineFromMiddle = c; save(); });
        addToggle(tabs[0], "Line From Bottom", CryonexConfig.lineFromBottom, c -> { CryonexConfig.lineFromBottom = c; save(); });
        addToggle(tabs[0], "Distance Labels", CryonexConfig.showDistance, c -> { CryonexConfig.showDistance = c; save(); });
        addSlider(tabs[0], "Max Distance", 100, 500, (int) CryonexConfig.maxDistance, "m", v -> { CryonexConfig.maxDistance = v; save(); });
        addHeader(tabs[0], "Bot Filters");
        addToggle(tabs[0], "Ignore Bot Box", CryonexConfig.ignoreBotBox, c -> { CryonexConfig.ignoreBotBox = c; save(); });
        addToggle(tabs[0], "Ignore Bot Skeleton", CryonexConfig.ignoreBotSkeleton, c -> { CryonexConfig.ignoreBotSkeleton = c; save(); });
        addToggle(tabs[0], "Ignore Bot Line", CryonexConfig.ignoreBotLine, c -> { CryonexConfig.ignoreBotLine = c; save(); });
        addToggle(tabs[0], "Ignore Bot Health", CryonexConfig.ignoreBotHealth, c -> { CryonexConfig.ignoreBotHealth = c; save(); });

        // TAB 1: TARGET FOV OVERLAY (Visual Only)
        addHeader(tabs[1], "Target FOV Overlay");
        addToggle(tabs[1], "Enable Target Overlay", CryonexConfig.aimVisualEnabled, c -> {
            CryonexConfig.aimVisualEnabled = c;
            save();
        });
        addToggle(tabs[1], "Show FOV Circle", CryonexConfig.aimShowFov, c -> {
            CryonexConfig.aimShowFov = c;
            save();
        });
        addToggle(tabs[1], "FOV Target Line", CryonexConfig.aimShowLine, c -> {
            CryonexConfig.aimShowLine = c;
            save();
        });
        addToggle(tabs[1], "Ignore Knocked", CryonexConfig.aimIgnoreKnocked, c -> {
            CryonexConfig.aimIgnoreKnocked = c;
            save();
        });
        addToggle(tabs[1], "Ignore Bots", CryonexConfig.aimIgnoreBots, c -> {
            CryonexConfig.aimIgnoreBots = c;
            save();
        });

        // Target Bone Selector Row: Head / Chest / Knee
        TextView boneLbl = new TextView(this);
        boneLbl.setText("Target Bone");
        boneLbl.setTextColor(Color.parseColor("#FFC8D1E0"));
        boneLbl.setTextSize(12f);
        boneLbl.setPadding(0, dp(6), 0, dp(4));
        tabs[1].addView(boneLbl);

        LinearLayout boneRow = new LinearLayout(this);
        boneRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] boneNames = { "HEAD", "CHEST", "KNEE" };
        TextView[] boneBtns = new TextView[3];
        Runnable refreshBones = () -> {
            for (int bi = 0; bi < 3; bi++) {
                boolean sel = (CryonexConfig.aimTargetBone == bi);
                boneBtns[bi].setTextColor(sel ? Color.parseColor("#FF0B0D12") : Color.parseColor("#FFC8D1E0"));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(sel ? Color.parseColor("#FF38BDF8") : Color.parseColor("#FF191E2D"));
                bg.setCornerRadius(dp(6));
                boneBtns[bi].setBackground(bg);
            }
        };
        for (int bi = 0; bi < 3; bi++) {
            final int bIdx = bi;
            TextView btn = new TextView(this);
            btn.setText(boneNames[bi]);
            btn.setTextSize(11f);
            btn.setTypeface(null, android.graphics.Typeface.BOLD);
            btn.setGravity(Gravity.CENTER);
            btn.setPadding(dp(8), dp(7), dp(8), dp(7));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (bi < 2) bLp.rightMargin = dp(5);
            btn.setLayoutParams(bLp);
            btn.setOnClickListener(v -> {
                CryonexConfig.aimTargetBone = bIdx;
                try { Target(bIdx); } catch (Throwable ignored) {}
                refreshBones.run();
                save();
            });
            boneBtns[bi] = btn;
            boneRow.addView(btn);
        }
        refreshBones.run();
        tabs[1].addView(boneRow);

        addSlider(tabs[1], "FOV Radius", 40, 400, (int) CryonexConfig.aimFovRadius, "px", v -> {
            CryonexConfig.aimFovRadius = v;
            try { FloatAimbot.AimbotPOV(v); } catch (Throwable ignored) {}
            save();
        });
        addSlider(tabs[1], "Max Target Dist", 50, 400, (int) CryonexConfig.aimMaxDist, "m", v -> {
            CryonexConfig.aimMaxDist = v;
            try { Range(v); } catch (Throwable ignored) {}
            save();
        });

        TextView aimNotice = new TextView(this);
        aimNotice.setText("Visual FOV & bone-lock line only (touch injection disabled).");
        aimNotice.setTextColor(Color.parseColor("#FF7D899E"));
        aimNotice.setTextSize(10.5f);
        aimNotice.setPadding(dp(6), dp(8), dp(6), dp(4));
        tabs[1].addView(aimNotice);

        // TAB 2: COLOR SETTINGS
        addHeader(tabs[2], "Colors");
        addColorRow(tabs[2], "Box Color", CryonexConfig.colorBox, col -> { CryonexConfig.colorBox = col; save(); });
        addColorRow(tabs[2], "Bot Color", CryonexConfig.colorBot, col -> { CryonexConfig.colorBot = col; save(); });
        addColorRow(tabs[2], "Line Color", CryonexConfig.colorLine, col -> { CryonexConfig.colorLine = col; save(); });
        addColorRow(tabs[2], "Skeleton Color", CryonexConfig.colorSkeleton, col -> { CryonexConfig.colorSkeleton = col; save(); });
        addColorRow(tabs[2], "Item Color", CryonexConfig.colorItem, col -> { CryonexConfig.colorItem = col; save(); });
        addColorRow(tabs[2], "Rare / AirDrop Color", CryonexConfig.colorRare, col -> { CryonexConfig.colorRare = col; save(); });
        addColorRow(tabs[2], "Vehicle Color", CryonexConfig.colorVehicle, col -> { CryonexConfig.colorVehicle = col; save(); });

        // TAB 3: ITEM SETTINGS
        addHeader(tabs[3], "Item ESP");
        addToggle(tabs[3], "Enable Item", CryonexConfig.showItems, c -> { CryonexConfig.showItems = c; save(); });
        addToggle(tabs[3], "Loot Icons", CryonexConfig.showItemIcons, c -> { CryonexConfig.showItemIcons = c; save(); });
        addToggle(tabs[3], "Item Names", CryonexConfig.showItemNames, c -> { CryonexConfig.showItemNames = c; save(); });
        addToggle(tabs[3], "Weapons, Ammo & Attachments", CryonexConfig.showWeapons, c -> { CryonexConfig.showWeapons = c; save(); });
        addToggle(tabs[3], "Air Drops & Rare", CryonexConfig.showRareItems, c -> { CryonexConfig.showRareItems = c; save(); });
        addToggle(tabs[3], "Medical Supplies", CryonexConfig.showMeds, c -> { CryonexConfig.showMeds = c; save(); });
        addToggle(tabs[3], "Armor & Bags", CryonexConfig.showArmor, c -> { CryonexConfig.showArmor = c; save(); });
        addSlider(tabs[3], "Item Max Distance", 30, 200, (int) CryonexConfig.itemMaxDistance, "m", v -> { CryonexConfig.itemMaxDistance = v; save(); });

        // TAB 4: VEHICLE SETTINGS
        addHeader(tabs[4], "Vehicle ESP");
        addToggle(tabs[4], "Enable Vehicles", CryonexConfig.showVehicles, c -> { CryonexConfig.showVehicles = c; save(); });
        addToggle(tabs[4], "Vehicle HP & Fuel", CryonexConfig.showVehicleStatus, c -> { CryonexConfig.showVehicleStatus = c; save(); });
        addSlider(tabs[4], "Vehicle Max Distance", 100, 500, (int) CryonexConfig.vehicleMaxDistance, "m", v -> { CryonexConfig.vehicleMaxDistance = v; save(); });

        // TAB 5: PERFORMANCE SETTINGS
        addHeader(tabs[5], "Performance");
        addToggle(tabs[5], "Anti-Flicker Frame Hold", CryonexConfig.antiFlickerHold, c -> { CryonexConfig.antiFlickerHold = c; save(); });
        addToggle(tabs[5], "Smooth Tracking", CryonexConfig.smoothTracking, c -> { CryonexConfig.smoothTracking = c; save(); });
        addToggle(tabs[5], "Demo Test Mode", CryonexConfig.demoMode, c -> { CryonexConfig.demoMode = c; save(); });

        // TAB 6: UI SETTINGS & ENGINE CONTROL
        addHeader(tabs[6], "Engine & UI");
        Button btnEspToggle = new Button(this);
        btnEspToggle.setText("START ESP");
        btnEspToggle.setTextColor(Color.parseColor("#FF0B0D12"));
        btnEspToggle.setBackgroundColor(Color.parseColor("#FF38BDF8"));
        btnEspToggle.setTextSize(12f);
        LinearLayout.LayoutParams espLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        espLp.bottomMargin = dp(8);
        btnEspToggle.setLayoutParams(espLp);
        btnEspToggle.setOnClickListener(v -> {
            if (!espRunning) {
                startService(new Intent(this, Overlay.class));
                espRunning = true;
                btnEspToggle.setText("STOP ESP");
                btnEspToggle.setBackgroundColor(Color.parseColor("#FFEF4444"));
                btnEspToggle.setTextColor(Color.WHITE);
            } else {
                stopService(new Intent(this, Overlay.class));
                espRunning = false;
                btnEspToggle.setText("START ESP");
                btnEspToggle.setBackgroundColor(Color.parseColor("#FF38BDF8"));
                btnEspToggle.setTextColor(Color.parseColor("#FF0B0D12"));
            }
        });
        tabs[6].addView(btnEspToggle);

        addToggle(tabs[6], "Top HUD Counters", CryonexConfig.showHudTop, c -> { CryonexConfig.showHudTop = c; save(); });
        addToggle(tabs[6], "FPS Counter", CryonexConfig.showFps, c -> { CryonexConfig.showFps = c; save(); });
        addToggle(tabs[6], "Custom Crosshair", CryonexConfig.showCrosshair, c -> { CryonexConfig.showCrosshair = c; save(); });
        addToggle(tabs[6], "Cross Style (Off=Dot)", CryonexConfig.crosshairCross, c -> { CryonexConfig.crosshairCross = c; save(); });
        addSlider(tabs[6], "Crosshair Size", 4, 24, (int) CryonexConfig.crosshairSize, "px", v -> { CryonexConfig.crosshairSize = v; save(); });
        addSlider(tabs[6], "Menu Opacity", 50, 100, CryonexConfig.menuOpacity, "%", v -> {
            CryonexConfig.menuOpacity = v;
            menuWindow.setAlpha(v / 100f);
            save();
        });

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(8), 0, 0);

        Button btnReset = new Button(this);
        btnReset.setText("RESET");
        btnReset.setTextColor(Color.WHITE);
        btnReset.setBackgroundColor(Color.parseColor("#FF242630"));
        btnReset.setTextSize(11f);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        rLp.rightMargin = dp(6);
        btnReset.setLayoutParams(rLp);
        btnReset.setOnClickListener(v -> {
            CryonexConfig.reset(this);
            Toast.makeText(this, "Settings reset to defaults", Toast.LENGTH_SHORT).show();
        });

        Button btnExit = new Button(this);
        btnExit.setText("EXIT");
        btnExit.setTextColor(Color.parseColor("#FFF87171"));
        btnExit.setBackgroundColor(Color.parseColor("#FF1E1F26"));
        btnExit.setTextSize(11f);
        btnExit.setLayoutParams(new LinearLayout.LayoutParams(0, dp(34), 1f));
        btnExit.setOnClickListener(v -> {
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

        // Open on UI / Engine tab by default so START ESP is 1 tap away
        selectTab(6);
    }

    private void save() {
        CryonexConfig.save(this);
    }

    private TextView makeTabButton(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11.5f);
        tv.setPadding(dp(10), dp(8), dp(6), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(3);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void selectTab(int idx) {
        for (int i = 0; i < 7; i++) {
            boolean active = (i == idx);
            tabs[i].setVisibility(active ? View.VISIBLE : View.GONE);
            tabBtns[i].setTextColor(active ? Color.parseColor("#FF0B0D12") : Color.parseColor("#FF94A3B8"));
            tabBtns[i].setTypeface(null, active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(active ? Color.parseColor("#FF38BDF8") : Color.TRANSPARENT);
            bg.setCornerRadius(dp(6));
            tabBtns[i].setBackground(bg);
        }
    }

    private void addHeader(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text.toUpperCase());
        tv.setTextColor(Color.parseColor("#FF8A909E"));
        tv.setTextSize(10f);
        tv.setPadding(0, 0, 0, dp(6));
        parent.addView(tv);
    }

    private interface ToggleCb { void onChange(boolean checked); }
    private interface SliderCb { void onChange(int val); }
    private interface ColorCb  { void onPick(int color); }

    private void addToggle(LinearLayout parent, String label, boolean init, ToggleCb cb) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(Color.parseColor("#FFE2E6EE"));
        sw.setTextSize(12f);
        sw.setPadding(0, dp(3), 0, dp(3));
        sw.setChecked(init);
        sw.setOnCheckedChangeListener((b, isChecked) -> cb.onChange(isChecked));
        parent.addView(sw);
    }

    private void addSlider(LinearLayout parent, String label, int min, int max, int init, String unit, SliderCb cb) {
        TextView tv = new TextView(this);
        tv.setText(label + ": " + init + unit);
        tv.setTextColor(Color.parseColor("#FFC0C5CE"));
        tv.setTextSize(11f);
        tv.setPadding(0, dp(5), 0, dp(2));
        parent.addView(tv);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, init - min));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int val = min + progress;
                tv.setText(label + ": " + val + unit);
                cb.onChange(val);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        parent.addView(sb);
    }

    private void addColorRow(LinearLayout parent, String label, int current, ColorCb cb) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#FFC0C5CE"));
        tv.setTextSize(11f);
        tv.setPadding(0, dp(5), 0, dp(3));
        parent.addView(tv);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int col : CryonexConfig.PALETTE) {
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(22), dp(22));
            lp.rightMargin = dp(6);
            swatch.setLayoutParams(lp);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(col);
            bg.setCornerRadius(dp(5));
            bg.setStroke(dp(1), Color.parseColor("#FF4A4E5C"));
            swatch.setBackground(bg);
            swatch.setOnClickListener(v -> {
                cb.onPick(col);
                Toast.makeText(this, label + " updated", Toast.LENGTH_SHORT).show();
            });
            row.addView(swatch);
        }
        parent.addView(row);
    }

    private void toggleMenu() {
        menuOpen = !menuOpen;
        menuWindow.setVisibility(menuOpen ? View.VISIBLE : View.GONE);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (espRunning) {
            stopService(new Intent(this, Overlay.class));
            espRunning = false;
        }
        if (rootLayout != null && windowManager != null) {
            windowManager.removeView(rootLayout);
        }
    }
}
