package com.main;

import android.content.ContentResolver;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Optional LSPosed / Vector Xposed hook for instant zero-reboot guest SSAID rotation.
 * Reads the per-package 16-hex override from the target app's own private
 * shared_prefs/.cx_ssaid file (0600, target UID owned) and returns it for Settings.Secure.ANDROID_ID.
 */
public class CryonexXposedHook implements IXposedHookLoadPackage {
    private static volatile long cachedMtime = -1L;
    private static volatile String cachedSsaid = null;

    private static boolean isSupportedPackage(String pkg) {
        if (pkg == null) return false;
        return "com.tencent.ig".equals(pkg)
                || "com.tencent.igfit".equals(pkg)
                || "com.pubg.krmobile".equals(pkg)
                || "com.pubg.imobile".equals(pkg)
                || "com.vng.pubgmobile".equals(pkg)
                || "com.rekoo.pubgm".equals(pkg)
                || "com.rekoo.pubg".equals(pkg);
    }

    private static boolean isValidHex16(String s) {
        if (s == null || s.length() != 16) return false;
        for (int i = 0; i < 16; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!ok) return false;
        }
        return true;
    }

    private static String readOverrideSsaid(String pkg) {
        File f = new File("/data/user/0/" + pkg + "/shared_prefs/.cx_ssaid");
        if (!f.exists()) {
            f = new File("/data/data/" + pkg + "/shared_prefs/.cx_ssaid");
        }
        if (!f.exists() || !f.canRead()) {
            cachedMtime = -1L;
            cachedSsaid = null;
            return null;
        }
        long mt = f.lastModified();
        if (mt == cachedMtime && cachedSsaid != null) {
            return cachedSsaid;
        }
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line = br.readLine();
            if (line != null) {
                line = line.trim();
                if (isValidHex16(line)) {
                    cachedMtime = mt;
                    cachedSsaid = line;
                    return line;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static void touchReadyMarker(String pkg) {
        try {
            File dir = new File("/data/user/0/" + pkg + "/cache");
            if (!dir.exists()) dir = new File("/data/data/" + pkg + "/cache");
            if (dir.exists() && dir.canWrite()) {
                File marker = new File(dir, ".cx_xp_ready");
                try (FileOutputStream fos = new FileOutputStream(marker)) {
                    fos.write('1');
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !isSupportedPackage(lpparam.packageName)) return;
        final String pkg = lpparam.packageName;
        touchReadyMarker(pkg);

        XC_MethodHook ssaidHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 2) return;
                if (!"android_id".equals(param.args[1])) return;
                String override = readOverrideSsaid(pkg);
                if (override != null) {
                    param.setResult(override);
                }
            }
        };

        try {
            XposedHelpers.findAndHookMethod(
                    "android.provider.Settings$Secure",
                    lpparam.classLoader,
                    "getStringForUser",
                    ContentResolver.class,
                    String.class,
                    int.class,
                    ssaidHook);
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(
                    "android.provider.Settings$Secure",
                    lpparam.classLoader,
                    "getString",
                    ContentResolver.class,
                    String.class,
                    ssaidHook);
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(
                    "android.provider.Settings$System",
                    lpparam.classLoader,
                    "getStringForUser",
                    ContentResolver.class,
                    String.class,
                    int.class,
                    ssaidHook);
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(
                    "android.provider.Settings$System",
                    lpparam.classLoader,
                    "getString",
                    ContentResolver.class,
                    String.class,
                    ssaidHook);
        } catch (Throwable ignored) {}

        try {
            XposedHelpers.findAndHookMethod(
                    "android.media.MediaDrm",
                    lpparam.classLoader,
                    "getPropertyByteArray",
                    String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param == null || param.args == null || param.args.length < 1) return;
                            if (!"deviceUniqueId".equals(param.args[0])) return;
                            String override = readOverrideSsaid(pkg);
                            if (override == null) return;
                            try {
                                MessageDigest md = MessageDigest.getInstance("SHA-256");
                                byte[] derived = md.digest((override + ":cx_wv").getBytes(StandardCharsets.UTF_8));
                                param.setResult(derived);
                            } catch (Throwable ignored) {}
                        }
                    });
        } catch (Throwable ignored) {}
    }
}
