package com.main;

import android.app.Service;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;

import com.esp.ESPView;

import java.io.File;

public class Overlay extends Service {
    static {
        try {
            System.loadLibrary("cryonex");
        } catch (UnsatisfiedLinkError ignored) {}
    }

    public static native boolean getReady(int typeofgame);
    public static native void DrawOn(ESPView espView, Canvas canvas);
    public static native void Close();

    private ESPView overlayView;
    private WindowManager windowManager;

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
            windowManager.addView(overlayView, params);

            // Launch Cryonex C++ sock64 daemon cleanly (kill old instance synchronously first so OFF->ON never races!)
            DisplayMetrics dm = new DisplayMetrics();
            windowManager.getDefaultDisplay().getRealMetrics(dm);
            final int w = Math.max(dm.widthPixels, dm.heightPixels);
            final int h = Math.min(dm.widthPixels, dm.heightPixels);

            String savedPath = getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                    .getString("daemonPath", MainActivity.daemonPath);
            if (savedPath == null || savedPath.isEmpty()) {
                savedPath = new File(getFilesDir(), "sock64").getAbsolutePath();
            }
            final String daemonPath = savedPath;
            final boolean nonRootMode = getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                    .getBoolean("nonRootMode", false);
            final String nativeBin = new File(getApplicationInfo().nativeLibraryDir, "libsock64.so").getAbsolutePath();

            new Thread(() -> {
                try {
                    if (nonRootMode) {
                        String execBin = new File(nativeBin).exists() ? nativeBin : daemonPath;
                        Runtime.getRuntime().exec(new String[]{ execBin, String.valueOf(w), String.valueOf(h) });
                    } else {
                        Process pKill = Runtime.getRuntime().exec(new String[]{
                                "su", "-c", "pkill -9 -f sock64 2>/dev/null; killall -9 sock64 libsock64.so 2>/dev/null; true"
                        });
                        pKill.waitFor();
                        Runtime.getRuntime().exec(new String[]{
                                "su", "-c",
                                "chmod 755 " + daemonPath + " && " + daemonPath + " " + w + " " + h + " >/dev/null 2>&1 &"
                        });
                    }
                    Thread.sleep(150L);
                    getReady(1);
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            }).start();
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
        if (overlayView != null) {
            overlayView.shutdown();
            if (windowManager != null) {
                windowManager.removeView(overlayView);
            }
            overlayView = null;
        }
        new Thread(() -> {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{
                        "su", "-c", "pkill -9 -f sock64 2>/dev/null; killall -9 sock64 libsock64.so 2>/dev/null; true"
                });
                p.waitFor();
            } catch (Exception ignored) {}
        }).start();
    }
}
