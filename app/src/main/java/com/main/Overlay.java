package com.main;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.SurfaceControl;
import android.view.View;
import android.view.WindowManager;

import com.cryonex.app.BuildConfig;
import com.cryonex.app.R;
import com.esp.ESPView;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Cryonex V1.6 Overlay Window Service.
 * - Serializes daemon start/stop lifecycle via single-thread executor + session generation guard
 * - Properly tracks and cleans up non-root child processes (zero zombie daemon leaks)
 * - Strictly quotes shell paths and enforces native HMAC-SHA256 authorization
 */
public class Overlay extends Service {
    static {
        try {
            System.loadLibrary("cryonex");
        } catch (UnsatisfiedLinkError ignored) {}
    }

    public static native boolean getReady(int typeofgame);
    public static native boolean getReadyWithSocket(int typeofgame, String sockName);
    public static native int getConnectionStatus();
    public static native long getFrameSeq();
    public static native void setDisplayRotation(int rot);
    public static native void DrawOn(ESPView espView, Canvas canvas);
    public static native void Close();

    public static volatile boolean isRunning = false;
    private static volatile Overlay instance = null;

    private static final String FG_CHANNEL_ID = "cryonex_overlay_channel";
    private static final int FG_NOTIF_ID = 4108;

    private static final ExecutorService DAEMON_EXEC = Executors.newSingleThreadExecutor();
    private static final AtomicInteger SESSION_GEN = new AtomicInteger(0);
    private static volatile Process nonRootProcess = null;

    private ESPView overlayView;
    private WindowManager windowManager;
    private WindowManager.LayoutParams overlayParams;

    private static final int PRIVATE_FLAG_TRUSTED_OVERLAY = 0x20000000;

    public static void configureLayoutParamsPrivacy(WindowManager.LayoutParams lp, boolean hide, boolean trusted) {
        if (lp == null) return;
        if (hide) {
            lp.flags |= WindowManager.LayoutParams.FLAG_SECURE;
        } else {
            lp.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
        }
        // Never set PRIVATE_FLAG_TRUSTED_OVERLAY (0x20000000) on LayoutParams.privateFlags:
        // Android 12-15 WindowManagerService rejects addView() with "Adding window failed"
        // for non-system apps. Clear it defensively if present.
        try {
            java.lang.reflect.Field pf = WindowManager.LayoutParams.class.getField("privateFlags");
            int cur = pf.getInt(lp);
            if ((cur & PRIVATE_FLAG_TRUSTED_OVERLAY) != 0) {
                pf.setInt(lp, cur & ~PRIVATE_FLAG_TRUSTED_OVERLAY);
            }
        } catch (Throwable ignored) {}
    }

    public static void safeAddOverlayView(WindowManager wm, View view, WindowManager.LayoutParams lp) {
        if (wm == null || view == null || lp == null) return;
        try {
            wm.addView(view, lp);
        } catch (Throwable firstErr) {
            // Strip any reflected privateFlags / cutout flags and retry cleanly
            try {
                java.lang.reflect.Field pf = WindowManager.LayoutParams.class.getField("privateFlags");
                pf.setInt(lp, 0);
            } catch (Throwable ignored) {}
            try {
                wm.addView(view, lp);
            } catch (Throwable secondErr) {
                // Final fallback: drop FLAG_SECURE if OEM window manager rejected it
                if ((lp.flags & WindowManager.LayoutParams.FLAG_SECURE) != 0) {
                    lp.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
                    wm.addView(view, lp);
                } else {
                    throw secondErr;
                }
            }
        }
    }

    public static void applySurfaceControlPrivacy(View view, boolean trusted) {
        if (view == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        try {
            Object vri = View.class.getMethod("getViewRootImpl").invoke(view);
            if (vri == null) return;
            Object scObj = vri.getClass().getMethod("getSurfaceControl").invoke(vri);
            if (scObj instanceof SurfaceControl && ((SurfaceControl) scObj).isValid()) {
                SurfaceControl.Transaction tx = new SurfaceControl.Transaction();
                SurfaceControl.Transaction.class.getMethod("setTrustedOverlay", SurfaceControl.class, boolean.class)
                        .invoke(tx, scObj, trusted);
                tx.apply();
                tx.close();
            }
        } catch (Throwable ignored) {}
    }

    public static void rebindWindowWithPrivacy(WindowManager wm, View view, WindowManager.LayoutParams lp,
                                             boolean hide, boolean trusted) {
        if (wm == null || view == null || lp == null) return;
        configureLayoutParamsPrivacy(lp, hide, trusted);
        try {
            wm.removeViewImmediate(view);
        } catch (Throwable t) {
            try { wm.removeView(view); } catch (Throwable ignored) {}
        }
        try {
            safeAddOverlayView(wm, view, lp);
        } catch (Throwable t) {
            try { wm.updateViewLayout(view, lp); } catch (Throwable ignored) {}
        }
        view.post(() -> applySurfaceControlPrivacy(view, trusted));
    }

    public static void applyCapturePrivacy(final boolean hide) {
        final Overlay inst = instance;
        if (inst == null || inst.overlayView == null || inst.windowManager == null || inst.overlayParams == null) {
            return;
        }
        inst.overlayView.post(() -> {
            if (inst.overlayView == null || inst.windowManager == null || inst.overlayParams == null) return;
            rebindWindowWithPrivacy(inst.windowManager, inst.overlayView, inst.overlayParams,
                    hide, CryonexConfig.trustedOverlay);
        });
    }

    private static String randomHex(int len) {
        String s = UUID.randomUUID().toString().replace("-", "");
        return s.length() >= len ? s.substring(0, len) : s;
    }

    private static String shellQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    private static boolean isSafeToken(String s) {
        return s != null && s.matches("[a-zA-Z0-9_.-]{3,64}");
    }

    public static int safeConnectionStatus() {
        try {
            return getConnectionStatus();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static long safeGetFrameSeq() {
        try {
            return getFrameSeq();
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static void safeSetDisplayRotation(int rot) {
        try {
            setDisplayRotation(rot);
        } catch (Throwable ignored) {}
    }

    private static void destroyNonRootDaemon() {
        Process proc = nonRootProcess;
        nonRootProcess = null;
        if (proc != null) {
            try {
                proc.destroy();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && proc.isAlive()) {
                    proc.destroyForcibly();
                }
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        RootShieldToolkit.shutdownShieldAndCleanLogs(getApplicationContext(), true);
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    private void promoteToForeground() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        FG_CHANNEL_ID,
                        "Display Sync",
                        NotificationManager.IMPORTANCE_MIN
                );
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? new Notification.Builder(this, FG_CHANNEL_ID)
                    : new Notification.Builder(this);
            Notification notif = b.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("Display Overlay")
                    .setContentText("Display layer active")
                    .setOngoing(true)
                    .build();
            startForeground(FG_NOTIF_ID, notif);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        promoteToForeground();
        if (!AuthManager.restoreAuthIfNeeded(this)) {
            stopSelf();
            return;
        }
        try {
            CryonexConfig.load(this);
            getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                    .edit().putBoolean("overlayShouldRun", true).apply();
            RootShieldToolkit.protectProcessFromLmk(this);
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            overlayView = new ESPView(this);

            int layoutType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY;

            int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_FULLSCREEN
                    | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
            if (CryonexConfig.hideFromCapture) {
                flags |= WindowManager.LayoutParams.FLAG_SECURE;
            }

            overlayParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    layoutType,
                    flags,
                    PixelFormat.TRANSLUCENT
            );
            overlayParams.dimAmount = 0f;
            overlayParams.setTitle("SurfaceOverlay");
            configureLayoutParamsPrivacy(overlayParams, CryonexConfig.hideFromCapture, CryonexConfig.trustedOverlay);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                overlayParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            overlayParams.gravity = Gravity.TOP | Gravity.START;
            safeAddOverlayView(windowManager, overlayView, overlayParams);
            overlayView.post(() -> applySurfaceControlPrivacy(overlayView, CryonexConfig.trustedOverlay));
            instance = this;
            isRunning = true;

            DisplayMetrics dm = new DisplayMetrics();
            windowManager.getDefaultDisplay().getRealMetrics(dm);
            final int initRot = windowManager.getDefaultDisplay().getRotation();
            safeSetDisplayRotation(initRot);
            final int w = Math.max(dm.widthPixels, dm.heightPixels);
            final int h = Math.min(dm.widthPixels, dm.heightPixels);

            SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
            File bundledBin = LoaderActivity.resolveBundledDaemon(this);
            String savedPath = (bundledBin != null && bundledBin.exists())
                    ? bundledBin.getAbsolutePath()
                    : prefs.getString("daemonPath", MainActivity.daemonPath);
            if (savedPath == null || savedPath.isEmpty() || !new File(savedPath).exists()) {
                savedPath = new File(getApplicationInfo().nativeLibraryDir, "libsock.so").getAbsolutePath();
            }
            final String daemonPath = savedPath;
            final String sessionSock = randomHex(14);
            final int targetGame = CryonexConfig.gameVersion;
            final String prevActiveBin = prefs.getString("activeDaemonBin", "");
            final String prevSessionSock = prefs.getString("activeSessionSock", "");
            final int prevSessionGame = prefs.getInt("activeSessionGame", -1);
            final int prevSessionVer = prefs.getInt("activeSessionVer", 0);
            final String pidFilePath = new File(getFilesDir(), "daemon.pid").getAbsolutePath();
            final String newRandBin = new File(getFilesDir(), "svc_" + randomHex(8)).getAbsolutePath();
            final int myGen = SESSION_GEN.incrementAndGet();

            DAEMON_EXEC.execute(() -> {
                if (SESSION_GEN.get() != myGen) return;
                try {
                    FloatLogo.syncSettingsToNative();
                    destroyNonRootDaemon();
                    RootShieldToolkit.migrateLegacyOffsetsCfg(Overlay.this);

                    // Fast seamless reattach only if same APK build and live root daemon is already running.
                    if (prevSessionVer == BuildConfig.VERSION_CODE
                            && prevSessionGame == targetGame && isSafeToken(prevSessionSock)) {
                        getReadyWithSocket(1, prevSessionSock);
                        boolean reattached = false;
                        for (int i = 0; i < 8; i++) {
                            Thread.sleep(50L);
                            if (SESSION_GEN.get() != myGen) return;
                            if (safeConnectionStatus() >= 0) {
                                reattached = true;
                                break;
                            }
                        }
                        if (reattached) {
                            return;
                        }
                        try { Close(); } catch (Throwable ignored) {}
                    }

                    if (SESSION_GEN.get() != myGen) return;
                    String filesDirPath = getFilesDir().getAbsolutePath();
                    String svcPrefix = filesDirPath + "/svc_";
                    StringBuilder killCmd = new StringBuilder();
                    killCmd.append("rm -f /storage/emulated/0/Cryonex_log.txt /storage/emulated/0/Cryonex_classes.txt 2>/dev/null; ");
                    killCmd.append("if [ -f ").append(shellQuote(pidFilePath)).append(" ]; then kill -9 $(cat ")
                           .append(shellQuote(pidFilePath)).append(") 2>/dev/null; rm -f ")
                           .append(shellQuote(pidFilePath)).append(" 2>/dev/null; fi; ");
                    // Kill masked daemon instances via /proc/<pid>/exe target (works even after argv scrubbing)
                    killCmd.append("for p in /proc/[0-9]*; do e=$(readlink \"$p/exe\" 2>/dev/null); case \"$e\" in *svc_*|*libsock*|*sock64*|*sock_x86*|*com.cryonex.app/files/*) kill -9 \"${p#/proc/}\" 2>/dev/null;; esac; done; ");
                    killCmd.append("pkill -9 -f 'kworker.*game' 2>/dev/null; ");
                    killCmd.append("pkill -9 -f ").append(shellQuote(svcPrefix)).append(" 2>/dev/null; ");
                    killCmd.append("pkill -9 -f sock64 2>/dev/null; killall -9 sock64 sock_x86_64 libsock.so libsock64.so 2>/dev/null; ");
                    killCmd.append("rm -f ").append(shellQuote(filesDirPath)).append("/svc_* 2>/dev/null; ");
                    if (prevActiveBin != null && !prevActiveBin.isEmpty()) {
                        String prevName = new File(prevActiveBin).getName();
                        if (isSafeToken(prevName)) {
                            killCmd.append("pkill -9 -f ").append(shellQuote(prevName)).append(" 2>/dev/null; ");
                            killCmd.append("rm -f ").append(shellQuote(prevActiveBin)).append(" 2>/dev/null; ");
                        }
                    }
                    killCmd.append("true");
                    Process pKill = Runtime.getRuntime().exec(new String[]{"su", "-c", killCmd.toString()});
                    pKill.waitFor();
                    Thread.sleep(75L);

                    if (SESSION_GEN.get() != myGen) return;
                    prefs.edit()
                            .putString("activeDaemonBin", newRandBin)
                            .putString("activeSessionSock", sessionSock)
                            .putInt("activeSessionGame", targetGame)
                            .putInt("activeSessionVer", BuildConfig.VERSION_CODE)
                            .apply();
                    final String offsetsCfgPath = new File(getFilesDir(), "cryonex_offsets.cfg").getAbsolutePath();
                    String launchCmd = "cp " + shellQuote(daemonPath) + " " + shellQuote(newRandBin)
                            + " && chmod 755 " + shellQuote(newRandBin)
                            + " && (" + shellQuote(newRandBin) + " " + w + " " + h + " " + shellQuote(sessionSock)
                            + " --game " + targetGame
                            + " --offsets " + shellQuote(offsetsCfgPath)
                            + " >/dev/null 2>&1 & echo $! > " + shellQuote(pidFilePath) + ")";
                    Runtime.getRuntime().exec(new String[]{"su", "-c", launchCmd});

                    Thread.sleep(160L);
                    if (SESSION_GEN.get() == myGen) {
                        getReadyWithSocket(1, sessionSock);
                    }
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            });
        } catch (Throwable t) {
            AppUpdater.showOverlayBanner(this, "Overlay error: " + t.getMessage(), AppUpdater.BANNER_ERROR);
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            stopForeground(true);
        } catch (Throwable ignored) {}
        isRunning = false;
        if (instance == this) instance = null;
        final int stopGen = SESSION_GEN.incrementAndGet();

        try {
            Close();
        } catch (Throwable ignored) {}

        if (overlayView != null) {
            overlayView.shutdown();
            if (windowManager != null) {
                try {
                    windowManager.removeView(overlayView);
                } catch (IllegalArgumentException ignored) {}
            }
            overlayView = null;
        }

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        final String activeBin = prefs.getString("activeDaemonBin", "");
        final String pidFilePath = new File(getFilesDir(), "daemon.pid").getAbsolutePath();
        prefs.edit().remove("activeSessionSock").remove("activeSessionGame").remove("activeSessionVer").apply();

        DAEMON_EXEC.execute(() -> {
            if (SESSION_GEN.get() != stopGen) return;
            destroyNonRootDaemon();
            try {
                String filesDirPath = getFilesDir().getAbsolutePath();
                String svcPrefix = filesDirPath + "/svc_";
                StringBuilder cmd = new StringBuilder();
                cmd.append("if [ -f ").append(shellQuote(pidFilePath)).append(" ]; then kill -9 $(cat ")
                   .append(shellQuote(pidFilePath)).append(") 2>/dev/null; rm -f ")
                   .append(shellQuote(pidFilePath)).append(" 2>/dev/null; fi; ");
                cmd.append("for p in /proc/[0-9]*; do e=$(readlink \"$p/exe\" 2>/dev/null); case \"$e\" in *svc_*|*libsock*|*sock64*|*sock_x86*|*com.cryonex.app/files/*) kill -9 \"${p#/proc/}\" 2>/dev/null;; esac; done; ");
                cmd.append("pkill -9 -f 'kworker.*game' 2>/dev/null; ");
                cmd.append("pkill -9 -f ").append(shellQuote(svcPrefix)).append(" 2>/dev/null; ");
                cmd.append("pkill -9 -f sock64 2>/dev/null; killall -9 sock64 sock_x86_64 libsock.so libsock64.so 2>/dev/null; ");
                cmd.append("rm -f ").append(shellQuote(filesDirPath)).append("/svc_* 2>/dev/null; ");
                if (activeBin != null && !activeBin.isEmpty()) {
                    String bn = new File(activeBin).getName();
                    if (isSafeToken(bn)) {
                        cmd.append("pkill -9 -f ").append(shellQuote(bn)).append(" 2>/dev/null; ");
                        cmd.append("rm -f ").append(shellQuote(activeBin)).append(" 2>/dev/null; ");
                    }
                }
                cmd.append("true");
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd.toString()});
                p.waitFor();
            } catch (Exception ignored) {}
        });
    }
}
