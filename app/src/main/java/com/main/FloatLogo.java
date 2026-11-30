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

import com.cryonex.app.R;
import com.esp.ESPView;

public class FloatLogo extends Service {
    private WindowManager windowManager;
    private WindowManager.LayoutParams params;
    private LinearLayout rootLayout;
    private LinearLayout menuWindow;
    private LinearLayout tabVisuals, tabMisc, tabMain;
    private TextView btnTabVisuals, btnTabMisc, btnTabMain;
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
        Notification n = nb.setContentTitle("Cryonex Active")
                .setContentText("Floating ESP overlay running")
                .setSmallIcon(R.drawable.cx_logo)
                .setOngoing(true)
                .build();
        startForeground(101, n);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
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
            params.x = 40;
            params.y = 140;

            buildUi();
            windowManager.addView(rootLayout, params);
        } catch (Throwable t) {
            android.widget.Toast.makeText(this, "FloatLogo error: " + t.getMessage(), android.widget.Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    private void buildUi() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);

        // 1. Draggable CX Floating Logo Button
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

        // 2. PC-Style Tabbed Dark + White/Silver Menu Window
        menuWindow = new LinearLayout(this);
        menuWindow.setOrientation(LinearLayout.VERTICAL);
        menuWindow.setVisibility(View.GONE);
        GradientDrawable winBg = new GradientDrawable();
        winBg.setColor(Color.parseColor("#F214151A"));
        winBg.setStroke(dp(1), Color.parseColor("#FF2C2E38"));
        winBg.setCornerRadius(dp(12));
        menuWindow.setBackground(winBg);
        LinearLayout.LayoutParams winLp = new LinearLayout.LayoutParams(dp(360), dp(265));
        winLp.topMargin = dp(8);
        menuWindow.setLayoutParams(winLp);

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#FF101116"));
        topBar.setPadding(dp(12), dp(8), dp(12), dp(8));

        TextView title = new TextView(this);
        title.setText("CRYONEX  •  PUBG 4.7");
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

        // Body: Left Sidebar + Right Content
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Left Sidebar
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackgroundColor(Color.parseColor("#FF111217"));
        sidebar.setLayoutParams(new LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.MATCH_PARENT));
        sidebar.setPadding(dp(6), dp(8), dp(6), dp(8));

        btnTabVisuals = makeTabButton("Visuals");
        btnTabMisc    = makeTabButton("Misc");
        btnTabMain    = makeTabButton("Main");

        btnTabVisuals.setOnClickListener(v -> selectTab(0));
        btnTabMisc.setOnClickListener(v -> selectTab(1));
        btnTabMain.setOnClickListener(v -> selectTab(2));

        sidebar.addView(btnTabVisuals);
        sidebar.addView(btnTabMisc);
        sidebar.addView(btnTabMain);
        body.addView(sidebar);

        // Right Content Area (Scrollable)
        ScrollView contentScroll = new ScrollView(this);
        contentScroll.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        contentScroll.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);

        // --- TAB 0: VISUALS ---
        tabVisuals = new LinearLayout(this);
        tabVisuals.setOrientation(LinearLayout.VERTICAL);
        addSectionHeader(tabVisuals, "Visual Settings");
        addToggle(tabVisuals, "ESP Box", ESPView.showBox, c -> ESPView.showBox = c);
        addToggle(tabVisuals, "Corner Box Style", ESPView.cornerBox, c -> ESPView.cornerBox = c);
        addToggle(tabVisuals, "Skeleton ESP", ESPView.showSkeleton, c -> ESPView.showSkeleton = c);
        addToggle(tabVisuals, "Head Circle", ESPView.showHead, c -> ESPView.showHead = c);
        addToggle(tabVisuals, "Health Bar", ESPView.showHealth, c -> ESPView.showHealth = c);
        addToggle(tabVisuals, "Snaplines", ESPView.showLine, c -> ESPView.showLine = c);
        addToggle(tabVisuals, "Line From Bottom", ESPView.lineFromBottom, c -> ESPView.lineFromBottom = c);
        addToggle(tabVisuals, "Distance Text", ESPView.showDistance, c -> ESPView.showDistance = c);
        addSlider(tabVisuals, "Max Distance", 100, 500, (int) ESPView.maxDistance, "m", v -> ESPView.maxDistance = v);

        // --- TAB 1: MISC ---
        tabMisc = new LinearLayout(this);
        tabMisc.setOrientation(LinearLayout.VERTICAL);
        addSectionHeader(tabMisc, "Crosshair & HUD");
        addToggle(tabMisc, "Custom Crosshair", ESPView.showCrosshair, c -> ESPView.showCrosshair = c);
        addToggle(tabMisc, "Cross Style (Off=Dot)", ESPView.crosshairCross, c -> ESPView.crosshairCross = c);
        addSlider(tabMisc, "Crosshair Size", 4, 24, (int) ESPView.crosshairSize, "px", v -> ESPView.crosshairSize = v);
        addToggle(tabMisc, "Show FPS & Status", ESPView.showStatus, c -> ESPView.showStatus = c);

        // --- TAB 2: MAIN ---
        tabMain = new LinearLayout(this);
        tabMain.setOrientation(LinearLayout.VERTICAL);
        addSectionHeader(tabMain, "Engine Control");

        Button btnEspToggle = new Button(this);
        btnEspToggle.setText("START ESP");
        btnEspToggle.setTextColor(Color.parseColor("#FF0D0D0F"));
        btnEspToggle.setBackgroundColor(Color.WHITE);
        btnEspToggle.setTextSize(12f);
        LinearLayout.LayoutParams espLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        espLp.bottomMargin = dp(10);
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
        tabMain.addView(btnEspToggle);

        addSlider(tabMain, "Menu Opacity", 50, 100, 95, "%", v -> menuWindow.setAlpha(v / 100f));

        Button btnExit = new Button(this);
        btnExit.setText("EXIT CRYONEX");
        btnExit.setTextColor(Color.parseColor("#FFF87171"));
        btnExit.setBackgroundColor(Color.parseColor("#FF1E1F26"));
        btnExit.setTextSize(11f);
        LinearLayout.LayoutParams exLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(34));
        exLp.topMargin = dp(10);
        btnExit.setLayoutParams(exLp);
        btnExit.setOnClickListener(v -> {
            stopService(new Intent(this, Overlay.class));
            stopSelf();
        });
        tabMain.addView(btnExit);

        contentHost.addView(tabVisuals);
        contentHost.addView(tabMisc);
        contentHost.addView(tabMain);
        contentScroll.addView(contentHost);
        body.addView(contentScroll);
        menuWindow.addView(body);

        rootLayout.addView(cxIcon);
        rootLayout.addView(menuWindow);

        // Default to Main tab so START ESP is immediately visible
        selectTab(2);
    }

    private TextView makeTabButton(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12f);
        tv.setPadding(dp(10), dp(10), dp(8), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void selectTab(int idx) {
        tabVisuals.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        tabMisc.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        tabMain.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);

        TextView[] btns = { btnTabVisuals, btnTabMisc, btnTabMain };
        for (int i = 0; i < btns.length; i++) {
            boolean active = (i == idx);
            btns[i].setTextColor(active ? Color.WHITE : Color.parseColor("#FF7A808D"));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(active ? Color.parseColor("#FF1F212B") : Color.TRANSPARENT);
            bg.setCornerRadius(dp(6));
            if (active) bg.setStroke(dp(1), Color.parseColor("#FF4A4E5C"));
            btns[i].setBackground(bg);
        }
    }

    private void addSectionHeader(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text.toUpperCase());
        tv.setTextColor(Color.parseColor("#FF8A909E"));
        tv.setTextSize(10f);
        tv.setPadding(0, 0, 0, dp(6));
        parent.addView(tv);
    }

    private interface ToggleCb { void onChange(boolean checked); }
    private interface SliderCb { void onChange(int val); }

    private void addToggle(LinearLayout parent, String label, boolean init, ToggleCb cb) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(Color.parseColor("#FFE2E6EE"));
        sw.setTextSize(12f);
        sw.setPadding(0, dp(4), 0, dp(4));
        sw.setChecked(init);
        sw.setOnCheckedChangeListener((b, isChecked) -> cb.onChange(isChecked));
        parent.addView(sw);
    }

    private void addSlider(LinearLayout parent, String label, int min, int max, int init, String unit, SliderCb cb) {
        TextView tv = new TextView(this);
        tv.setText(label + ": " + init + unit);
        tv.setTextColor(Color.parseColor("#FFC0C5CE"));
        tv.setTextSize(11f);
        tv.setPadding(0, dp(6), 0, dp(2));
        parent.addView(tv);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(init - min);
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
