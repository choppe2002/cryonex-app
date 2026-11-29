package com.main;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.view.Gravity;
import android.view.WindowManager;

import com.esp.ESPView;

public class Overlay extends Service {
    private static Overlay instance;
    private static Context ctx;
    private ESPView overlayView;
    private WindowManager windowManager;

    private native void Close();
    public static native void DrawOn(ESPView espView, Canvas canvas);
    public static native boolean getReady(int gameType);

    static {
        System.loadLibrary("omega");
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
        try {
            instance = this;
            ctx = this;

            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            overlayView = new ESPView(this);

            int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY;

            int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_FULLSCREEN;

            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    layoutType,
                    flags,
                    PixelFormat.TRANSLUCENT
            );
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            params.gravity = Gravity.TOP | Gravity.START;
            // 1. Start native socket server (gameType 1 = PUBG Mobile Global)
            new Thread(() -> {
                try {
                    getReady(1);
                } catch (Throwable t) {
                    t.printStackTrace();
                }
            }).start();

            // 2. Launch bundled root daemon (read path from SharedPreferences so it survives Activity kill)
            String savedPath = getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                    .getString("daemonPath", MainActivity.daemonPath);
            if (savedPath == null || savedPath.isEmpty()) {
                savedPath = new java.io.File(getFilesDir(), "sock64").getAbsolutePath();
            }
            final String finalDaemonPath = savedPath;
            new Thread(() -> {
                try {
                    Thread.sleep(250L);
                    Runtime.getRuntime().exec(new String[]{"su", "-c", "chmod 755 " + finalDaemonPath + " && " + finalDaemonPath});
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }).start();

            // 3. Attach ESPView canvas after socket server & daemon startup
            windowManager.addView(overlayView, params);
        } catch (Throwable t) {
            android.widget.Toast.makeText(this, "Overlay error: " + t.getMessage(), android.widget.Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            Close();
        } catch (Throwable ignored) {}
        if (overlayView != null && windowManager != null) {
            windowManager.removeView(overlayView);
            overlayView = null;
        }
        instance = null;
    }

    public static boolean getConfig(String key) {
        if (ctx == null) return false;
        return ctx.getSharedPreferences("espValue", MODE_PRIVATE).getBoolean(key, false);
    }
}
