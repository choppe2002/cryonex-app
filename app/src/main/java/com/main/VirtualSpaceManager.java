package com.main;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.entity.pm.InstallResult;

/**
 * Cryonex Virtual Space Container Manager (Non-Root Sandbox).
 * Clones, manages, and launches PUBG Mobile variants inside an isolated userspace container
 * (com.tencent.ig, com.tencent.igfit, com.pubg.krmobile, com.pubg.imobile,
 *  com.vng.pubgmobile, com.rekoo.pubgm / com.rekoo.pubg) so Cryonex's non-root engine,
 * BanShield Lua hook, and TCP VPN Firewall run seamlessly without root privileges.
 */
public final class VirtualSpaceManager {
    public static final int DEFAULT_USER_ID = 0;

    public static final String[] SUPPORTED_PACKAGES = {
            "com.tencent.ig",      // PUBG Mobile Global
            "com.tencent.igfit",   // PUBG Mobile FLASH
            "com.pubg.krmobile",   // PUBG Mobile KR
            "com.pubg.imobile",    // Battlegrounds Mobile India (BGMI)
            "com.vng.pubgmobile",  // PUBG Mobile VN
            "com.rekoo.pubgm",     // PUBG Mobile TW (standard package)
            "com.rekoo.pubg"       // PUBG Mobile TW (legacy/alt package)
    };

    public static final class ActionResult {
        public final boolean ok;
        public final String message;

        public ActionResult(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    private VirtualSpaceManager() {}

    public static boolean isEngineAvailable() {
        if (!CryonexApplication.virtualEngineReady) return false;
        try {
            return BlackBoxCore.get() != null && BlackBoxCore.getContext() != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isArmDevice() {
        if (Build.SUPPORTED_ABIS == null) return true;
        for (String abi : Build.SUPPORTED_ABIS) {
            if (abi != null && (abi.startsWith("arm64") || abi.startsWith("armeabi"))) {
                return true;
            }
        }
        return false;
    }

    public static boolean isHostInstalled(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Resolves the best installed package name for a game ID (handles TW dual package names).
     */
    public static String resolveInstalledPackage(Context ctx, int gameId) {
        String primary = CryonexConfig.getGamePackage(gameId);
        if (isHostInstalled(ctx, primary) || isVirtualInstalled(primary)) {
            return primary;
        }
        if (gameId == CryonexConfig.GAME_TW) {
            String alt = "com.rekoo.pubg";
            if (isHostInstalled(ctx, alt) || isVirtualInstalled(alt)) {
                return alt;
            }
        }
        return primary;
    }

    public static boolean isVirtualInstalled(String pkg) {
        if (!isEngineAvailable() || pkg == null || pkg.isEmpty()) return false;
        try {
            return BlackBoxCore.get().isInstalled(pkg, DEFAULT_USER_ID);
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isVirtualRunning(String pkg) {
        if (!isEngineAvailable() || pkg == null || pkg.isEmpty()) return false;
        try {
            return BlackBoxCore.isRunningApplication(pkg, DEFAULT_USER_ID);
        } catch (Throwable t) {
            return false;
        }
    }

    public static List<String> getHostInstalledSupportedGames(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        for (String pkg : SUPPORTED_PACKAGES) {
            if (isHostInstalled(ctx, pkg)) {
                out.add(pkg);
            }
        }
        return out;
    }

    public static List<String> getVirtualInstalledSupportedGames() {
        List<String> out = new ArrayList<>();
        if (!isEngineAvailable()) return out;
        for (String pkg : SUPPORTED_PACKAGES) {
            if (isVirtualInstalled(pkg)) {
                out.add(pkg);
            }
        }
        return out;
    }

    public static ActionResult cloneToVirtualSpace(Context ctx, String pkg) {
        if (!isEngineAvailable()) {
            CryonexApplication.ensureVirtualEngineReady(ctx);
        }
        if (!isEngineAvailable()) {
            String err = CryonexApplication.virtualEngineError;
            String detail = (err != null && !err.isEmpty()) ? (" (" + err + ")") : "";
            return new ActionResult(false, "Virtual Space engine not initialized" + detail);
        }
        if (!isHostInstalled(ctx, pkg)) {
            return new ActionResult(false, pkg + " is not installed on host device.");
        }
        try {
            BlackBoxCore.get().waitForServicesAvailable(5000L);
            if (BlackBoxCore.get().isInstalled(pkg, DEFAULT_USER_ID)) {
                return new ActionResult(true, pkg + " is already cloned in Virtual Space.");
            }
            InstallResult res = BlackBoxCore.get().installPackageAsUser(pkg, DEFAULT_USER_ID);
            if (res != null && res.success) {
                return new ActionResult(true, "Cloned " + pkg + " into Virtual Space.");
            }
            String err = (res != null && res.msg != null && !res.msg.isEmpty())
                    ? res.msg : "Unknown container install error";
            return new ActionResult(false, "Clone failed: " + err);
        } catch (Throwable t) {
            return new ActionResult(false, "Clone exception: " + t.getMessage());
        }
    }

    public static ActionResult launchInVirtualSpace(Context ctx, String pkg) {
        if (!isEngineAvailable()) {
            CryonexApplication.ensureVirtualEngineReady(ctx);
        }
        if (!isEngineAvailable()) {
            String err = CryonexApplication.virtualEngineError;
            String detail = (err != null && !err.isEmpty()) ? (" (" + err + ")") : "";
            return new ActionResult(false, "Virtual Space engine unavailable" + detail);
        }
        try {
            BlackBoxCore.get().waitForServicesAvailable(5000L);
            if (!BlackBoxCore.getBPackageManager().isServiceHealthy()) {
                BlackBoxCore.getBPackageManager().forceReinitialize();
            }
            if (!BlackBoxCore.getBActivityManager().isServiceHealthy()) {
                BlackBoxCore.getBActivityManager().clearServiceCache();
            }
            if (!BlackBoxCore.get().isInstalled(pkg, DEFAULT_USER_ID)) {
                ActionResult cloned = cloneToVirtualSpace(ctx, pkg);
                if (!cloned.ok) return cloned;
            }
            clearLastCrashLog(ctx);
            boolean launched = BlackBoxCore.get().launchApk(pkg, DEFAULT_USER_ID);
            if (launched) {
                return new ActionResult(true, "Launched " + pkg + " inside Virtual Space.");
            }
            return new ActionResult(false, "Failed to launch " + pkg + " in Virtual Space.");
        } catch (Throwable t) {
            CryonexApplication.writeCrashLog(ctx, "launchInVirtualSpace", t);
            return new ActionResult(false, "Launch error: " + t.getMessage());
        }
    }

    public static void clearLastCrashLog(Context ctx) {
        try {
            File f = CryonexApplication.getCrashLogFile(ctx);
            if (f != null && f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            if (ctx != null && ctx.getFilesDir() != null) {
                File fb = new File(ctx.getFilesDir(), "vspace_crash.txt");
                if (fb.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    fb.delete();
                }
            }
        } catch (Throwable ignored) {}
    }

    public static String readLastCrashLog(Context ctx) {
        try {
            File f = CryonexApplication.getCrashLogFile(ctx);
            if ((f == null || !f.exists() || f.length() == 0) && ctx != null && ctx.getFilesDir() != null) {
                f = new File(ctx.getFilesDir(), "vspace_crash.txt");
            }
            if (f == null || !f.exists() || f.length() == 0) return "";
            byte[] buf = new byte[(int) Math.min(f.length(), 8192)];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                int n = fis.read(buf);
                return n > 0 ? new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8) : "";
            }
        } catch (Throwable t) {
            return "";
        }
    }

    public static void stopInVirtualSpace(String pkg) {
        if (!isEngineAvailable() || pkg == null || pkg.isEmpty()) return;
        try {
            BlackBoxCore.get().stopPackage(pkg, DEFAULT_USER_ID);
        } catch (Throwable ignored) {}
    }

    public static void stopAllVirtualGames() {
        if (!isEngineAvailable()) return;
        for (String pkg : SUPPORTED_PACKAGES) {
            try {
                if (BlackBoxCore.get().isInstalled(pkg, DEFAULT_USER_ID)) {
                    BlackBoxCore.get().stopPackage(pkg, DEFAULT_USER_ID);
                }
            } catch (Throwable ignored) {}
        }
    }

    public static void uninstallFromVirtualSpace(String pkg) {
        if (!isEngineAvailable() || pkg == null || pkg.isEmpty()) return;
        try {
            BlackBoxCore.get().uninstallPackageAsUser(pkg, DEFAULT_USER_ID);
        } catch (Throwable ignored) {}
    }

    public static File getVirtualExternalFilesDir(Context ctx, String pkg) {
        try {
            if (isEngineAvailable()) {
                File dir = BEnvironment.getExternalDataFilesDir(pkg, DEFAULT_USER_ID);
                if (dir != null) return dir;
            }
        } catch (Throwable ignored) {}
        if (ctx != null) {
            File ext = ctx.getExternalFilesDir("blackbox");
            if (ext != null) {
                return new File(ext, "storage/emulated/0/Android/data/" + pkg + "/files");
            }
        }
        return null;
    }

    public static File getVirtualPufferTempDir(Context ctx, String pkg) {
        File filesDir = getVirtualExternalFilesDir(ctx, pkg);
        if (filesDir == null) return null;
        return new File(filesDir, "UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp");
    }

    public static String getHostVersionName(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return "";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(pkg, 0);
            return pi.versionName != null ? pi.versionName : "";
        } catch (Throwable t) {
            return "";
        }
    }
}
