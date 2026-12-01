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
        Notification n = nb.setContentTitle("Cryonex V1.1 Active")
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
        iconBg.setColor(Color.parseColor("#FF0D0D0F"));
        iconBg.setStroke(dp(1), Color.parseColor("#FFC0C5CE"));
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

        // 2. Cryonex V1.1 6-Tab Menu Window
        menuWindow = new LinearLayout(this);
        menuWindow.setOrientation(LinearLayout.VERTICAL);
        menuWindow.setVisibility(View.GONE);
        menuWindow.setAlpha(CryonexConfig.menuOpacity / 100f);
        GradientDrawable winBg = new GradientDrawable();
        winBg.setColor(Color.parseColor("#F214151A"));
        winBg.setStroke(dp(1), Color.parseColor("#FF2C2E38"));
        winBg.setCornerRadius(dp(12));
        menuWindow.setBackground(winBg);
        LinearLayout.LayoutParams winLp = new LinearLayout.LayoutParams(dp(390), dp(290));
        winLp.topMargin = dp(8);
        menuWindow.setLayoutParams(winLp);

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#FF101116"));
        topBar.setPadding(dp(12), dp(8), dp(12), dp(8));

        TextView title = new TextView(this);
        title.setText("CX  •  CRYONEX V1.2");
        title.setTextColor(Color.WHITE);
        title.setTextSize(12f);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        topBar.addView(title);

        TextView btnMin = new TextView(this);
        btnMin.setText("✕");
        btnMin.setTextColor(Color.parseColor("#FFC0C5CE"));
        btnMin.setTextSize(14f);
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
        addToggle(tabs[0], "Skeleton ESP", CryonexConfig.showSkeleton, c -> { CryonexConfig.showSkeleton = c; save(); });
        addToggle(tabs[0], "Head Circle", CryonexConfig.showHead, c -> { CryonexConfig.showHead = c; save(); });
        addToggle(tabs[0], "Health Bar", CryonexConfig.showHealth, c -> { CryonexConfig.showHealth = c; save(); });
        addToggle(tabs[0], "Player Names & Knocked", CryonexConfig.showPlayerName, c -> { CryonexConfig.showPlayerName = c; save(); });
        addToggle(tabs[0], "Snaplines", CryonexConfig.showLine, c -> { CryonexConfig.showLine = c; save(); });
        addToggle(tabs[0], "Line From Bottom", CryonexConfig.lineFromBottom, c -> { CryonexConfig.lineFromBottom = c; save(); });
        addToggle(tabs[0], "Distance Labels", CryonexConfig.showDistance, c -> { CryonexConfig.showDistance = c; save(); });
        addSlider(tabs[0], "Max Distance", 100, 500, (int) CryonexConfig.maxDistance, "m", v -> { CryonexConfig.maxDistance = v; save(); });

        // TAB 1: AIMBOT / TARGET ASSIST
        addHeader(tabs[1], "Aimbot & Target Lock");
        addToggle(tabs[1], "Aim Active", CryonexConfig.aimActive, c -> { CryonexConfig.aimActive = c; save(); });
        String[] areaLabels = { "Target: HEAD", "Target: CHEST", "Target: KNEE" };
        Button btnArea = new Button(this);
        btnArea.setText(areaLabels[CryonexConfig.aimTargetArea % 3]);
        btnArea.setTextColor(Color.WHITE);
        btnArea.setBackgroundColor(Color.parseColor("#FF242630"));
        btnArea.setTextSize(11f);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(34));
        aLp.bottomMargin = dp(6);
        btnArea.setLayoutParams(aLp);
        btnArea.setOnClickListener(v -> {
            CryonexConfig.aimTargetArea = (CryonexConfig.aimTargetArea + 1) % 3;
            btnArea.setText(areaLabels[CryonexConfig.aimTargetArea]);
            save();
        });
        tabs[1].addView(btnArea);
        addToggle(tabs[1], "Target Line", CryonexConfig.aimTargetLine, c -> { CryonexConfig.aimTargetLine = c; save(); });
        addToggle(tabs[1], "Draw FOV Circle", CryonexConfig.aimDrawFov, c -> { CryonexConfig.aimDrawFov = c; save(); });
        addToggle(tabs[1], "Skip Knocked Out", CryonexConfig.aimSkipKnocked, c -> { CryonexConfig.aimSkipKnocked = c; save(); });
        addToggle(tabs[1], "Recoil Control (Uncalibrated)", CryonexConfig.aimRecoilControl, c -> { CryonexConfig.aimRecoilControl = c; save(); });
        addSlider(tabs[1], "FOV Radius", 50, 350, (int) CryonexConfig.aimFovRadius, "px", v -> { CryonexConfig.aimFovRadius = v; save(); });
        addSlider(tabs[1], "Smoothing", 1, 15, CryonexConfig.aimSmoothing, "", v -> { CryonexConfig.aimSmoothing = v; save(); });

        // TAB 2: COLOR SETTINGS
        addHeader(tabs[2], "Visual Customization Colors");
        addColorRow(tabs[2], "Box Color (Standard)", CryonexConfig.colorBox, col -> { CryonexConfig.colorBox = col; save(); });
        addColorRow(tabs[2], "Bot Color", CryonexConfig.colorBot, col -> { CryonexConfig.colorBot = col; save(); });
        addColorRow(tabs[2], "Line Color", CryonexConfig.colorLine, col -> { CryonexConfig.colorLine = col; save(); });
        addColorRow(tabs[2], "Head Circle Color", CryonexConfig.colorHead, col -> { CryonexConfig.colorHead = col; save(); });
        addColorRow(tabs[2], "Skeleton Color", CryonexConfig.colorSkeleton, col -> { CryonexConfig.colorSkeleton = col; save(); });
        addColorRow(tabs[2], "Text Color", CryonexConfig.colorText, col -> { CryonexConfig.colorText = col; save(); });
        addColorRow(tabs[2], "Item / Rare Color", CryonexConfig.colorItem, col -> { CryonexConfig.colorItem = col; save(); });

        // TAB 3: ITEM SETTINGS (LIVE + DEMO)
        addHeader(tabs[3], "Live & Demo Item ESP");
        addToggle(tabs[3], "Enable Item Labels", CryonexConfig.showItems, c -> { CryonexConfig.showItems = c; save(); });
        addToggle(tabs[3], "Weapons (M416, AKM, M762)", CryonexConfig.showWeapons, c -> { CryonexConfig.showWeapons = c; save(); });
        addToggle(tabs[3], "Rare (AWM, M24, Kar98k, Groza)", CryonexConfig.showRareItems, c -> { CryonexConfig.showRareItems = c; save(); });
        addToggle(tabs[3], "Medical Supplies", CryonexConfig.showMeds, c -> { CryonexConfig.showMeds = c; save(); });
        addToggle(tabs[3], "Armor & Helmets Lv.3", CryonexConfig.showArmor, c -> { CryonexConfig.showArmor = c; save(); });
        addSlider(tabs[3], "Item Max Distance", 30, 200, (int) CryonexConfig.itemMaxDistance, "m", v -> { CryonexConfig.itemMaxDistance = v; save(); });

        // TAB 4: VEHICLE SETTINGS (LIVE + DEMO)
        addHeader(tabs[4], "Live & Demo Vehicle ESP");
        addToggle(tabs[4], "Enable Vehicles", CryonexConfig.showVehicles, c -> { CryonexConfig.showVehicles = c; save(); });
        addToggle(tabs[4], "Vehicle Status", CryonexConfig.showVehicleStatus, c -> { CryonexConfig.showVehicleStatus = c; save(); });
        addToggle(tabs[4], "Passenger Count", CryonexConfig.showPassengerCount, c -> { CryonexConfig.showPassengerCount = c; save(); });
        addSlider(tabs[4], "Vehicle Max Distance", 100, 500, (int) CryonexConfig.vehicleMaxDistance, "m", v -> { CryonexConfig.vehicleMaxDistance = v; save(); });

        // TAB 5: PERFORMANCE SETTINGS
        addHeader(tabs[5], "Performance & Stability");
        addToggle(tabs[5], "Anti-Flicker Frame Hold", CryonexConfig.antiFlickerHold, c -> { CryonexConfig.antiFlickerHold = c; save(); });
        addToggle(tabs[5], "Smooth Tracking", CryonexConfig.smoothTracking, c -> { CryonexConfig.smoothTracking = c; save(); });
        addToggle(tabs[5], "Demo Test Mode (Mock)", CryonexConfig.demoMode, c -> { CryonexConfig.demoMode = c; save(); });

        // TAB 6: UI SETTINGS & ENGINE CONTROL
        addHeader(tabs[6], "Engine & UI Settings");
        Button btnEspToggle = new Button(this);
        btnEspToggle.setText("START ESP");
        btnEspToggle.setTextColor(Color.parseColor("#FF0D0D0F"));
        btnEspToggle.setBackgroundColor(Color.WHITE);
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
                btnEspToggle.setBackgroundColor(Color.parseColor("#FF2E303A"));
                btnEspToggle.setTextColor(Color.WHITE);
            } else {
                stopService(new Intent(this, Overlay.class));
                espRunning = false;
                btnEspToggle.setText("START ESP");
                btnEspToggle.setBackgroundColor(Color.WHITE);
                btnEspToggle.setTextColor(Color.parseColor("#FF0D0D0F"));
            }
        });
        tabs[6].addView(btnEspToggle);

        addToggle(tabs[6], "Top HUD Counters", CryonexConfig.showHudTop, c -> { CryonexConfig.showHudTop = c; save(); });
        addToggle(tabs[6], "Bottom Brand (CX V1.2)", CryonexConfig.showBrandFooter, c -> { CryonexConfig.showBrandFooter = c; save(); });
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
            tabBtns[i].setTextColor(active ? Color.WHITE : Color.parseColor("#FF7A808D"));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(active ? Color.parseColor("#FF1F212B") : Color.TRANSPARENT);
            bg.setCornerRadius(dp(6));
            if (active) bg.setStroke(dp(1), Color.parseColor("#FF4A4E5C"));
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
