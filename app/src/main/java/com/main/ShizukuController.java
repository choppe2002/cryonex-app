// CryonexApp/app/src/main/java/com/main/ShizukuController.java
package com.main;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import rikka.shizuku.Shizuku;

/**
 * Safe lifecycle wrapper around rikka.shizuku API for Non-Root Scoped-Storage Pak+Lua deployment.
 */
public final class ShizukuController {
    public static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    public static final int REQ_CODE_SHIZUKU = 4180;

    public interface StatusListener {
        void onShizukuStateChanged();
    }

    private static volatile StatusListener activeListener = null;
    private static volatile boolean listenersRegistered = false;

    private static final Shizuku.OnBinderReceivedListener BINDER_RX = () -> notifyListener();
    private static final Shizuku.OnBinderDeadListener BINDER_DEAD = () -> notifyListener();
    private static final Shizuku.OnRequestPermissionResultListener PERM_RX = (reqCode, grantResult) -> {
        if (reqCode == REQ_CODE_SHIZUKU) {
            notifyListener();
        }
    };

    private ShizukuController() {}

    private static void notifyListener() {
        StatusListener l = activeListener;
        if (l != null) {
            try { l.onShizukuStateChanged(); } catch (Throwable ignored) {}
        }
    }

    public static void init(StatusListener listener) {
        activeListener = listener;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        if (!listenersRegistered) {
            try {
                Shizuku.addBinderReceivedListenerSticky(BINDER_RX);
                Shizuku.addBinderDeadListener(BINDER_DEAD);
                Shizuku.addRequestPermissionResultListener(PERM_RX);
                listenersRegistered = true;
            } catch (Throwable ignored) {}
        }
    }

    public static void dispose() {
        activeListener = null;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        if (listenersRegistered) {
            try {
                Shizuku.removeBinderReceivedListener(BINDER_RX);
                Shizuku.removeBinderDeadListener(BINDER_DEAD);
                Shizuku.removeRequestPermissionResultListener(PERM_RX);
            } catch (Throwable ignored) {}
            listenersRegistered = false;
        }
    }

    public static boolean isInstalled(Context ctx) {
        if (ctx == null) return false;
        try {
            ctx.getPackageManager().getPackageInfo(SHIZUKU_PKG, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isBinderReady() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false;
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        try {
            if (!isBinderReady()) return false;
            if (Shizuku.isPreV11()) return false;
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean canRunShell() {
        return isBinderReady() && hasPermission();
    }

    public static void requestPermission() {
        try {
            if (isBinderReady() && !hasPermission()) {
                Shizuku.requestPermission(REQ_CODE_SHIZUKU);
            }
        } catch (Throwable ignored) {}
    }

    public static String getBadgeText(Context ctx) {
        if (canRunShell()) return "SHIZUKU READY";
        if (isBinderReady()) return "PERM NEEDED";
        if (isInstalled(ctx)) return "SHIZUKU STOPPED";
        return "NOT INSTALLED";
    }
}
