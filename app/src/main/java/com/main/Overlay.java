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
import android.view.WindowManager;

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

    public static void applyCapturePrivacy(final boolean hide) {
        final Overlay inst = instance;
        if (inst == null || inst.overlayView == null || inst.windowManager == null || inst.overlayParams == null) {
            return;
        }
        inst.overlayView.post(() -> {
            if (inst.overlayView == null || inst.windowManager == null || inst.overlayParams == null) return;
            if (hide) {
                inst.overlayParams.flags |= WindowManager.LayoutParams.FLAG_SECURE;
            } else {
                inst.overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
            }
            try {
                inst.windowManager.removeViewImmediate(inst.overlayView);
            } catch (Throwable t) {
                try { inst.windowManager.removeView(inst.overlayView); } catch (Throwable ignored) {}
            }
            try {
                inst.windowManager.addView(inst.overlayView, inst.overlayParams);
            } catch (Throwable t) {
                try { inst.windowManager.updateViewLayout(inst.overlayView, inst.overlayParams); } catch (Throwable ignored) {}
            }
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

    private void promoteToForeground() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        FG_CHANNEL_ID,
                        "Cryonex Overlay",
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
                    .setContentTitle("Cryonex Active")
                    .setContentText("Overlay service running")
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
                    | WindowManager.LayoutParams.FLAG_FULLSCREEN;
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                overlayParams.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
            overlayParams.gravity = Gravity.TOP | Gravity.START;
            windowManager.addView(overlayView, overlayParams);
            instance = this;
            isRunning = true;
            LiveTelemetry.start(this);
            LiveTelemetry.pingNow(this);

            DisplayMetrics dm = new DisplayMetrics();
            windowManager.getDefaultDisplay().getRealMetrics(dm);
            final int initRot = windowManager.getDefaultDisplay().getRotation();
            safeSetDisplayRotation(initRot);
            final int w = Math.max(dm.widthPixels, dm.heightPixels);
            final int h = Math.min(dm.widthPixels, dm.heightPixels);

            SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
            String defaultBin = LoaderActivity.getDaemonNameForAbi();
            String savedPath = prefs.getString("daemonPath", MainActivity.daemonPath);
            if (savedPath == null || savedPath.isEmpty() || !new File(savedPath).exists()) {
                savedPath = new File(getFilesDir(), defaultBin).getAbsolutePath();
            }
            final String daemonPath = savedPath;
            final boolean nonRootMode = (CryonexConfig.execMode == CryonexConfig.MODE_VM)
                    || prefs.getBoolean("nonRootMode", false);
            final String sessionSock = randomHex(14);
            final int targetGame = CryonexConfig.gameVersion;
            final String prevActiveBin = prefs.getString("activeDaemonBin", "");
            final String prevSessionSock = prefs.getString("activeSessionSock", "");
            final int prevSessionGame = prefs.getInt("activeSessionGame", -1);
            final String pidFilePath = new File(getFilesDir(), "daemon.pid").getAbsolutePath();
            final String newRandBin = new File(getFilesDir(), "svc_" + randomHex(8)).getAbsolutePath();
            final int myGen = SESSION_GEN.incrementAndGet();

            DAEMON_EXEC.execute(() -> {
                if (SESSION_GEN.get() != myGen) return;
                try {
                    FloatLogo.syncSettingsToNative();
                    destroyNonRootDaemon();

                    if (nonRootMode) {
                        try {
                            //noinspection ResultOfMethodCallIgnored
                            new File("/storage/emulated/0/Cryonex_log.txt").delete();
                            //noinspection ResultOfMethodCallIgnored
                            new File("/storage/emulated/0/Cryonex_classes.txt").delete();
                        } catch (Throwable ignored) {}
                        // Android 10-16 SELinux W^X blocks execve() from app_data_file (/files/);
                        // execute from nativeLibraryDir (libsock64.so / libsock.so) where exec is permitted.
                        String nativeLibDir = getApplicationInfo().nativeLibraryDir;
                        String execPath = daemonPath;
                        if (nativeLibDir != null && !nativeLibDir.isEmpty()) {
                            File lib64 = new File(nativeLibDir, "libsock64.so");
                            File lib32 = new File(nativeLibDir, "libsock.so");
                            if (lib64.exists()) execPath = lib64.getAbsolutePath();
                            else if (lib32.exists()) execPath = lib32.getAbsolutePath();
                        }
                        File fBin = new File(execPath);
                        if (fBin.exists()) {
                            if (execPath.equals(daemonPath)) {
                                //noinspection ResultOfMethodCallIgnored
                                fBin.setExecutable(true, false);
                            }
                            nonRootProcess = Runtime.getRuntime().exec(new String[]{
                                    execPath, String.valueOf(w), String.valueOf(h), sessionSock,
                                    "--game", String.valueOf(targetGame)
                            });
                        }
                        Thread.sleep(160L);
                        if (SESSION_GEN.get() == myGen) {
                            getReadyWithSocket(1, sessionSock);
                        }
                    } else {
                        // Fast seamless reattach if a live root daemon is already running (e.g. after lmkd app restart).
                        // Avoids killing/respawning daemon, re-scanning GObjects, and audio stutter!
                        if (prevSessionGame == targetGame && isSafeToken(prevSessionSock)) {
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
                        // Kill masked kworker daemon instances (matches only userspace --game arg, never kernel [kworker/...])
                        killCmd.append("pkill -9 -f 'kworker.*game' 2>/dev/null; ");
                        killCmd.append("pkill -9 -f ").append(shellQuote(svcPrefix)).append(" 2>/dev/null; ");
                        killCmd.append("pkill -9 -f sock64 2>/dev/null; killall -9 sock64 sock_x86_64 libsock64.so 2>/dev/null; ");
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

                        if (SESSION_GEN.get() != myGen) return;
                        prefs.edit()
                                .putString("activeDaemonBin", newRandBin)
                                .putString("activeSessionSock", sessionSock)
                                .putInt("activeSessionGame", targetGame)
                                .apply();
                        String launchCmd = "cp " + shellQuote(daemonPath) + " " + shellQuote(newRandBin)
                                + " && chmod 755 " + shellQuote(newRandBin)
                                + " && (" + shellQuote(newRandBin) + " " + w + " " + h + " " + shellQuote(sessionSock)
                                + " --game " + targetGame + " >/dev/null 2>&1 & echo $! > " + shellQuote(pidFilePath) + ")";
                        Runtime.getRuntime().exec(new String[]{"su", "-c", launchCmd});

                        Thread.sleep(160L);
                        if (SESSION_GEN.get() == myGen) {
                            getReadyWithSocket(1, sessionSock);
                        }
                    }
                } catch (Throwable e) {
                    e.printStackTrace();
                }
            });
        } catch (Throwable t) {
            android.widget.Toast.makeText(this, "Overlay error: " + t.getMessage(), android.widget.Toast.LENGTH_LONG).show();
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
        LiveTelemetry.onOverlayStopped();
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
        final boolean nonRootMode = (CryonexConfig.execMode == CryonexConfig.MODE_VM)
                || prefs.getBoolean("nonRootMode", false);
        prefs.edit().remove("activeSessionSock").remove("activeSessionGame").apply();

        DAEMON_EXEC.execute(() -> {
            if (SESSION_GEN.get() != stopGen) return;
            destroyNonRootDaemon();
            if (nonRootMode) return;
            try {
                String filesDirPath = getFilesDir().getAbsolutePath();
                String svcPrefix = filesDirPath + "/svc_";
                StringBuilder cmd = new StringBuilder();
                cmd.append("if [ -f ").append(shellQuote(pidFilePath)).append(" ]; then kill -9 $(cat ")
                   .append(shellQuote(pidFilePath)).append(") 2>/dev/null; rm -f ")
                   .append(shellQuote(pidFilePath)).append(" 2>/dev/null; fi; ");
                cmd.append("pkill -9 -f 'kworker.*game' 2>/dev/null; ");
                cmd.append("pkill -9 -f ").append(shellQuote(svcPrefix)).append(" 2>/dev/null; ");
                cmd.append("pkill -9 -f sock64 2>/dev/null; killall -9 sock64 sock_x86_64 libsock64.so 2>/dev/null; ");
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
