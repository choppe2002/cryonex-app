package com.main;

import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;

import com.esp.ESPView;

import java.io.File;
import java.util.UUID;

public class Overlay extends Service {
    static {
        try {
            System.loadLibrary("cryonex");
        } catch (UnsatisfiedLinkError ignored) {}
    }

    public static native boolean getReady(int typeofgame);
    public static native boolean getReadyWithSocket(int typeofgame, String sockName);
    public static native void DrawOn(ESPView espView, Canvas canvas);
    public static native void Close();

    private ESPView overlayView;
    private WindowManager windowManager;

    private static String randomHex(int len) {
        String s = UUID.randomUUID().toString().replace("-", "");
        return s.length() >= len ? s.substring(0, len) : s;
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
            CryonexConfig.load(this);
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

            // Launch daemon with per-session randomized abstract Unix socket name & binary name
            DisplayMetrics dm = new DisplayMetrics();
            windowManager.getDefaultDisplay().getRealMetrics(dm);
            final int w = Math.max(dm.widthPixels, dm.heightPixels);
            final int h = Math.min(dm.widthPixels, dm.heightPixels);

            SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
            String savedPath = prefs.getString("daemonPath", MainActivity.daemonPath);
            if (savedPath == null || savedPath.isEmpty()) {
                savedPath = new File(getFilesDir(), "sock64").getAbsolutePath();
            }
            final String daemonPath = savedPath;
            final boolean nonRootMode = prefs.getBoolean("nonRootMode", false);
            final String nativeBin = new File(getApplicationInfo().nativeLibraryDir, "libsock64.so").getAbsolutePath();
            final String sessionSock = randomHex(14);
            final String prevActiveBin = prefs.getString("activeDaemonBin", "");
            final String newRandBin = new File(getFilesDir(), "svc_" + randomHex(8)).getAbsolutePath();

            new Thread(() -> {
                try {
                    try {
                        FloatLogo.SettingValue(13, CryonexConfig.showAlert360);
                        FloatLogo.SettingValue(14, CryonexConfig.fightMode);
                    } catch (Throwable ignored) {}

                    if (nonRootMode) {
                        String execBin = new File(nativeBin).exists() ? nativeBin : daemonPath;
                        Runtime.getRuntime().exec(new String[]{
                                execBin, String.valueOf(w), String.valueOf(h), sessionSock
                        });
                    } else {
                        StringBuilder killCmd = new StringBuilder();
                        killCmd.append("pkill -9 -f sock64 2>/dev/null; killall -9 sock64 libsock64.so 2>/dev/null; ");
                        if (prevActiveBin != null && !prevActiveBin.isEmpty()) {
                            String prevName = new File(prevActiveBin).getName();
                            killCmd.append("pkill -9 -f ").append(prevName).append(" 2>/dev/null; ");
                            killCmd.append("rm -f ").append(prevActiveBin).append(" 2>/dev/null; ");
                        }
                        killCmd.append("true");
                        Process pKill = Runtime.getRuntime().exec(new String[]{"su", "-c", killCmd.toString()});
                        pKill.waitFor();

                        prefs.edit().putString("activeDaemonBin", newRandBin).apply();
                        Runtime.getRuntime().exec(new String[]{
                                "su", "-c",
                                "cp " + daemonPath + " " + newRandBin
                                        + " && chmod 755 " + newRandBin
                                        + " && " + newRandBin + " " + w + " " + h + " " + sessionSock
                                        + " >/dev/null 2>&1 &"
                        });
                    }
                    Thread.sleep(160L);
                    getReadyWithSocket(1, sessionSock);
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
        final String activeBin = getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                .getString("activeDaemonBin", "");
        new Thread(() -> {
            try {
                StringBuilder cmd = new StringBuilder(
                        "pkill -9 -f sock64 2>/dev/null; killall -9 sock64 libsock64.so 2>/dev/null; ");
                if (activeBin != null && !activeBin.isEmpty()) {
                    String bn = new File(activeBin).getName();
                    cmd.append("pkill -9 -f ").append(bn).append(" 2>/dev/null; ");
                    cmd.append("rm -f ").append(activeBin).append(" 2>/dev/null; ");
                }
                cmd.append("true");
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd.toString()});
                p.waitFor();
            } catch (Exception ignored) {}
        }).start();
    }
}
