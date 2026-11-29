package com.main;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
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
import android.widget.Switch;
import android.widget.TextView;

import com.cryonex.app.R;

public class FloatLogo extends Service {
    private WindowManager windowManager;
    private WindowManager.LayoutParams params;
    private LinearLayout rootLayout;
    private ImageView cxIcon;
    private LinearLayout menuCard;
    private boolean menuOpen = false;
    private boolean espRunning = false;

    public native void SettingValue(int id, boolean enabled);
    public native void SettingMemory(int id, boolean enabled);
    public native void Range(int value);
    public native void Target(int value);
    public native void AimWhen(int value);
    public native void AimBy(int value);

    static {
        System.loadLibrary("omega");
    }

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
            params.y = 200;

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
        cxIcon = new ImageView(this);
        cxIcon.setImageResource(R.drawable.cx_logo);
        int iconPx = dp(52);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconPx, iconPx);
        cxIcon.setLayoutParams(iconLp);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setColor(Color.parseColor("#FF0D0D0F"));
        iconBg.setStroke(dp(1), Color.parseColor("#FFC0C5CE"));
        iconBg.setCornerRadius(dp(26));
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

        // 2. Dark + White/Silver Floating Menu Card
        menuCard = new LinearLayout(this);
        menuCard.setOrientation(LinearLayout.VERTICAL);
        menuCard.setVisibility(View.GONE);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#EE141418"));
        cardBg.setStroke(dp(1), Color.parseColor("#FF2C2C34"));
        cardBg.setCornerRadius(dp(14));
        menuCard.setBackground(cardBg);
        menuCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(dp(240), LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(8);
        menuCard.setLayoutParams(cardLp);

        // Header
        TextView header = new TextView(this);
        header.setText("CRYONEX • ESP");
        header.setTextColor(Color.WHITE);
        header.setTextSize(14f);
        header.setPadding(0, 0, 0, dp(8));
        menuCard.addView(header);

        // Start / Stop ESP Engine button (tap AFTER PUBG Mobile is running!)
        Button btnEspToggle = new Button(this);
        btnEspToggle.setText("START ESP");
        btnEspToggle.setTextColor(Color.parseColor("#FF0D0D0F"));
        btnEspToggle.setBackgroundColor(Color.WHITE);
        btnEspToggle.setTextSize(12f);
        LinearLayout.LayoutParams espBtnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        espBtnLp.bottomMargin = dp(8);
        btnEspToggle.setLayoutParams(espBtnLp);
        btnEspToggle.setOnClickListener(v -> {
            if (!espRunning) {
                startService(new Intent(this, Overlay.class));
                espRunning = true;
                btnEspToggle.setText("STOP ESP");
                btnEspToggle.setBackgroundColor(Color.parseColor("#FF2E2E36"));
                btnEspToggle.setTextColor(Color.WHITE);
            } else {
                stopService(new Intent(this, Overlay.class));
                espRunning = false;
                btnEspToggle.setText("START ESP");
                btnEspToggle.setBackgroundColor(Color.WHITE);
                btnEspToggle.setTextColor(Color.parseColor("#FF0D0D0F"));
            }
        });
        menuCard.addView(btnEspToggle);

        // Scrollable ESP switches (verified IDs from libomega.so)
        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(260));
        scroll.setLayoutParams(scrollLp);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        addEspSwitch(list, "ESP Box", 1);
        addEspSwitch(list, "ESP Box Fill", 14);
        addEspSwitch(list, "ESP Line (Top)", 2);
        addEspSwitch(list, "ESP Skeleton", 8);
        addEspSwitch(list, "ESP Head Dot", 6);
        addEspSwitch(list, "ESP Health Bar", 4);
        addEspSwitch(list, "ESP Player Name", 5);
        addEspSwitch(list, "360° Enemy Alert", 7);
        addEspSwitch(list, "Grenade Warning", 9);
        addEspSwitch(list, "Enemy Weapon", 10);

        scroll.addView(list);
        menuCard.addView(scroll);

        // Footer buttons: Hide Menu & Stop
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(10), 0, 0);

        Button btnHide = new Button(this);
        btnHide.setText("HIDE");
        btnHide.setTextColor(Color.parseColor("#FF0D0D0F"));
        btnHide.setBackgroundColor(Color.WHITE);
        btnHide.setTextSize(11f);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        bLp.rightMargin = dp(6);
        btnHide.setLayoutParams(bLp);
        btnHide.setOnClickListener(v -> toggleMenu());

        Button btnClose = new Button(this);
        btnClose.setText("EXIT");
        btnClose.setTextColor(Color.parseColor("#FFC0C5CE"));
        btnClose.setBackgroundColor(Color.parseColor("#FF24242C"));
        btnClose.setTextSize(11f);
        btnClose.setLayoutParams(new LinearLayout.LayoutParams(0, dp(34), 1f));
        btnClose.setOnClickListener(v -> {
            stopService(new Intent(this, Overlay.class));
            stopSelf();
        });

        footer.addView(btnHide);
        footer.addView(btnClose);
        menuCard.addView(footer);

        rootLayout.addView(cxIcon);
        rootLayout.addView(menuCard);
    }

    private void addEspSwitch(LinearLayout parent, String label, int settingId) {
        SharedPreferences prefs = getSharedPreferences("espValue", MODE_PRIVATE);
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(Color.parseColor("#FFC0C5CE"));
        sw.setTextSize(13f);
        sw.setPadding(0, dp(6), 0, dp(6));
        boolean saved = prefs.getBoolean(label, false);
        sw.setChecked(saved);

        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(label, isChecked).apply();
            try {
                SettingValue(settingId, isChecked);
            } catch (Throwable ignored) {}
        });
        parent.addView(sw);
    }

    private void toggleMenu() {
        menuOpen = !menuOpen;
        menuCard.setVisibility(menuOpen ? View.VISIBLE : View.GONE);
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
