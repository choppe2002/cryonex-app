package com.main;

import android.content.ContentResolver;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Optional LSPosed / Vector Xposed hook for instant zero-reboot guest identity rotation.
 * Reads the per-package 16-hex seed from the target app's own private shared_prefs/.cx_ssaid
 * (0600, target UID owned) and coherently derives & overrides:
 *  - Settings.Secure / Settings.System ANDROID_ID (16-hex)
 *  - android.media.MediaDrm deviceUniqueId (32-byte SHA-256)
 *  - TGPA / VmpHelper XID (64-hex) & OAID (32-hex)
 *  - iMSDK DeviceUtils ugId, gameDeviceId & Google Ad ID
 *  - iMSDK GuestLogin.login2Channel extraJson ugId/ugId1
 */
public class CryonexXposedHook implements IXposedHookLoadPackage {
    private static volatile long cachedMtime = -1L;
    private static volatile String cachedSsaid = null;
    private static final Pattern PAT_TOUCH_FLAGS = Pattern.compile("\\|flags=(-?\\d+)");
    private static final Pattern PAT_TOUCH_EXT   = Pattern.compile("\\|external=(-?\\d+)");
    private static final Pattern PAT_ANO_MI_MA   = Pattern.compile("\\|mi=([0-9.]+)\\|ma=([0-9.]+)");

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

    private static boolean isHiddenToolPackage(String pkg) {
        if (pkg == null) return false;
        return "com.cryonex.app".equals(pkg)
                || "com.cryonex.firewall".equals(pkg)
                || "com.excean.gspace".equals(pkg);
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

    private static byte[] sha256Bytes(String input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return null;
        }
    }

    private static String sha256Hex(String input) {
        byte[] b = sha256Bytes(input);
        if (b == null) return null;
        final char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            int v = b[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    private static String deriveXid(String ssaid) {
        return sha256Hex(ssaid + ":cx_xid");
    }

    private static String deriveOaid(String ssaid) {
        String h = sha256Hex(ssaid + ":cx_oaid");
        return (h != null && h.length() >= 32) ? h.substring(0, 32) : null;
    }

    private static String deriveGaid(String ssaid) {
        String h = sha256Hex(ssaid + ":cx_gaid");
        if (h == null || h.length() < 32) return null;
        return h.substring(0, 8) + "-" + h.substring(8, 12)
                + "-4" + h.substring(13, 16)
                + "-8" + h.substring(17, 20)
                + "-" + h.substring(20, 32);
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

    private static void hookAllSafe(ClassLoader cl, String className, String methodName, XC_MethodHook cb) {
        try {
            Class<?> cls = XposedHelpers.findClassIfExists(className, cl);
            if (cls != null) {
                XposedBridge.hookAllMethods(cls, methodName, cb);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !isSupportedPackage(lpparam.packageName)) return;
        final String pkg = lpparam.packageName;
        final ClassLoader cl = lpparam.classLoader;
        touchReadyMarker(pkg);

        // 1. Settings.Secure & Settings.System ANDROID_ID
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
                    "android.provider.Settings$Secure", cl, "getStringForUser",
                    ContentResolver.class, String.class, int.class, ssaidHook);
        } catch (Throwable ignored) {}
        try {
            XposedHelpers.findAndHookMethod(
                    "android.provider.Settings$Secure", cl, "getString",
                    ContentResolver.class, String.class, ssaidHook);
        } catch (Throwable ignored) {}
        try {
            XposedHelpers.findAndHookMethod(
                    "android.provider.Settings$System", cl, "getStringForUser",
                    ContentResolver.class, String.class, int.class, ssaidHook);
        } catch (Throwable ignored) {}
        try {
            XposedHelpers.findAndHookMethod(
                    "android.provider.Settings$System", cl, "getString",
                    ContentResolver.class, String.class, ssaidHook);
        } catch (Throwable ignored) {}

        // 2. Widevine MediaDrm deviceUniqueId
        try {
            XposedHelpers.findAndHookMethod(
                    "android.media.MediaDrm", cl, "getPropertyByteArray",
                    String.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param == null || param.args == null || param.args.length < 1) return;
                            if (!"deviceUniqueId".equals(param.args[0])) return;
                            String override = readOverrideSsaid(pkg);
                            if (override == null) return;
                            byte[] derived = sha256Bytes(override + ":cx_wv");
                            if (derived != null) {
                                param.setResult(derived);
                            }
                        }
                    });
        } catch (Throwable ignored) {}

        // 3. TGPA / VmpHelper XID & OAID (source of persistent ugId / XID)
        XC_MethodHook tgpaDataHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 1) return;
                if (!(param.args[0] instanceof String)) return;
                String key = (String) param.args[0];
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                if ("XID".equalsIgnoreCase(key) || "XIDV8".equalsIgnoreCase(key)) {
                    String xid = deriveXid(override);
                    if (xid != null) param.setResult(xid);
                } else if ("OAID".equalsIgnoreCase(key)) {
                    String oaid = deriveOaid(override);
                    if (oaid != null) param.setResult(oaid);
                }
            }
        };
        hookAllSafe(cl, "com.ihoc.mgpa.MgpaManager", "getDataFromTGPA", tgpaDataHook);
        hookAllSafe(cl, "com.tencent.hawk.bridge.VmpHelper", "getDataFromTGPA", tgpaDataHook);

        // Hook native TGPA XID generators (MGPANative.zkf / zkf_v8 expect 66-char prefix+64-hex;
        // gradish q0/p0 0-arg helpers return 64-hex and 1-arg Context helpers return 66-char raw)
        XC_MethodHook zkfHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                String xid = deriveXid(override);
                if (xid != null) param.setResult("00" + xid);
            }
        };
        hookAllSafe(cl, "com.ihoc.mgpa.MGPANative", "zkf", zkfHook);
        hookAllSafe(cl, "com.ihoc.mgpa.MGPANative", "zkf_v8", zkfHook);

        XC_MethodHook gradishXidHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                String xid = deriveXid(override);
                if (xid == null) return;
                boolean noArgs = (param == null || param.args == null || param.args.length == 0);
                param.setResult(noArgs ? xid : ("00" + xid));
            }
        };
        hookAllSafe(cl, "com.ihoc.mgpa.gradish.q0", "b", gradishXidHook);
        hookAllSafe(cl, "com.ihoc.mgpa.gradish.q0", "j", gradishXidHook);
        hookAllSafe(cl, "com.ihoc.mgpa.gradish.p0", "b", gradishXidHook);
        hookAllSafe(cl, "com.ihoc.mgpa.gradish.p0", "g", gradishXidHook);

        hookAllSafe(cl, "com.tencent.hawk.bridge.VmpHelper", "getXid", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                String xid = deriveXid(override);
                if (xid != null) param.setResult(xid);
            }
        });
        hookAllSafe(cl, "com.tencent.hawk.bridge.VmpHelper", "getOAID", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                String oaid = deriveOaid(override);
                if (oaid != null) param.setResult(oaid);
            }
        });

        // 4. iMSDK DeviceUtils ugId, gameDeviceId & Google Ad ID
        hookAllSafe(cl, "com.tencent.imsdk.android.tools.DeviceUtils", "getUgId", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                String xid = deriveXid(override);
                if (xid != null) param.setResult(xid);
            }
        });
        hookAllSafe(cl, "com.tencent.imsdk.android.tools.DeviceUtils", "setUgId", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 2) return;
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                String xid = deriveXid(override);
                if (xid != null) param.args[1] = xid;
            }
        });
        hookAllSafe(cl, "com.tencent.imsdk.android.tools.DeviceUtils", "getGameDeviceId", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                String override = readOverrideSsaid(pkg);
                if (override != null) param.setResult(override);
            }
        });
        hookAllSafe(cl, "com.tencent.imsdk.android.tools.DeviceUtils", "setGameDeviceId", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 2) return;
                String override = readOverrideSsaid(pkg);
                if (override != null) param.args[1] = override;
            }
        });
        hookAllSafe(cl, "com.tencent.imsdk.android.tools.DeviceUtils", "getGoogleAdId", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                String gaid = deriveGaid(override);
                if (gaid != null) param.setResult(gaid);
            }
        });

        // 5. iMSDK GuestLogin.login2Channel extraJson rewrite (catches native-sourced ugId/ugId1)
        hookAllSafe(cl, "com.tencent.imsdk.android.base.login.GuestLogin", "login2Channel", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 2) return;
                if (!(param.args[1] instanceof String)) return;
                String override = readOverrideSsaid(pkg);
                if (override == null) return;
                String xid = deriveXid(override);
                if (xid == null) return;
                String raw = ((String) param.args[1]).trim();
                if (!raw.startsWith("{")) return;
                try {
                    JSONObject jo = new JSONObject(raw);
                    boolean changed = false;
                    if (jo.has("ugId")) {
                        jo.put("ugId", xid);
                        changed = true;
                    }
                    if (jo.has("ugId1")) {
                        jo.put("ugId1", xid);
                        changed = true;
                    }
                    if (changed) {
                        param.args[1] = jo.toString();
                    }
                } catch (Throwable ignored) {}
            }
        });

        // 6. PackageManager visibility guard (hides Cryonex packages from libanort/AnoSdk enumeration when HMA is absent)
        try {
            final Class<?> apmCls = XposedHelpers.findClassIfExists("android.app.ApplicationPackageManager", cl);
            if (apmCls != null) {
                XC_MethodHook throwIfHidden = new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param != null && param.args != null && param.args.length > 0 && param.args[0] instanceof String) {
                            String target = (String) param.args[0];
                            if (isHiddenToolPackage(target)) {
                                param.setThrowable(new PackageManager.NameNotFoundException(target));
                            }
                        }
                    }
                };
                XposedBridge.hookAllMethods(apmCls, "getPackageInfo", throwIfHidden);
                XposedBridge.hookAllMethods(apmCls, "getApplicationInfo", throwIfHidden);

                XposedBridge.hookAllMethods(apmCls, "getInstalledPackages", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object res = param != null ? param.getResult() : null;
                        if (!(res instanceof java.util.List<?>)) return;
                        java.util.List<?> src = (java.util.List<?>) res;
                        java.util.ArrayList<Object> filtered = new java.util.ArrayList<>(src.size());
                        boolean changed = false;
                        for (Object item : src) {
                            if (item instanceof PackageInfo && isHiddenToolPackage(((PackageInfo) item).packageName)) {
                                changed = true;
                            } else {
                                filtered.add(item);
                            }
                        }
                        if (changed) param.setResult(filtered);
                    }
                });
                XposedBridge.hookAllMethods(apmCls, "getInstalledApplications", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object res = param != null ? param.getResult() : null;
                        if (!(res instanceof java.util.List<?>)) return;
                        java.util.List<?> src = (java.util.List<?>) res;
                        java.util.ArrayList<Object> filtered = new java.util.ArrayList<>(src.size());
                        boolean changed = false;
                        for (Object item : src) {
                            if (item instanceof ApplicationInfo && isHiddenToolPackage(((ApplicationInfo) item).packageName)) {
                                changed = true;
                            } else {
                                filtered.add(item);
                            }
                        }
                        if (changed) param.setResult(filtered);
                    }
                });
            }
        } catch (Throwable ignored) {}

        // 7. Java ACE SDK Touch Telemetry & Debug State Neutralizer (zero native .text patching)
        hookAllSafe(cl, "com.gamesafe.ano.AnoSdk", "ioctl", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 1) return;
                if (!(param.args[0] instanceof String)) return;
                String cmd = (String) param.args[0];
                if ("EnableGameReport".equals(cmd)) {
                    param.setResult("");
                    return;
                }
                if (cmd.startsWith("AddTouchEvent:")) {
                    String fixed = cmd;
                    Matcher mf = PAT_TOUCH_FLAGS.matcher(fixed);
                    if (mf.find()) {
                        try {
                            int fl = Integer.parseInt(mf.group(1));
                            // Clear FLAG_WINDOW_IS_OBSCURED (0x1) & FLAG_WINDOW_IS_PARTIALLY_OBSCURED (0x2)
                            int cleanFl = fl & ~0x3;
                            if (cleanFl != fl) {
                                fixed = mf.replaceFirst("|flags=" + cleanFl);
                            }
                        } catch (NumberFormatException ignored) {}
                    }
                    Matcher me = PAT_TOUCH_EXT.matcher(fixed);
                    if (me.find() && !"0".equals(me.group(1))) {
                        fixed = me.replaceFirst("|external=0");
                    }
                    if (!fixed.equals(cmd)) {
                        param.args[0] = fixed;
                    }
                } else if (cmd.startsWith("AddAnoTouchEvent:") && !cmd.contains("capt_proc=")) {
                    Matcher ma = PAT_ANO_MI_MA.matcher(cmd);
                    if (ma.find()) {
                        try {
                            double mi = Double.parseDouble(ma.group(1));
                            double mx = Double.parseDouble(ma.group(2));
                            if (mi <= 0.1 || mx <= 0.1) {
                                double nMi = 5.4 + ThreadLocalRandom.current().nextDouble(2.2);
                                double nMa = nMi + 2.1 + ThreadLocalRandom.current().nextDouble(2.4);
                                param.args[0] = ma.replaceFirst(String.format(Locale.ENGLISH, "|mi=%.1f|ma=%.1f", nMi, nMa));
                            }
                        } catch (NumberFormatException ignored) {}
                    }
                }
            }
        });

        hookAllSafe(cl, "com.gamesafe.ano.AnoSdk", "onruntimeinfo", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 1) return;
                if (!(param.args[0] instanceof byte[])) return;
                byte[] data = (byte[]) param.args[0];
                if (data.length >= 6 && data[0] == '*' && data[1] == '#' && data[2] == '0'
                        && data[3] == '6' && data[4] == '#' && data[5] == ':') {
                    param.setResult(null);
                }
            }
        });

        hookAllSafe(cl, "android.os.Debug", "isDebuggerConnected", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param != null) param.setResult(Boolean.FALSE);
            }
        });

        XC_MethodHook adbHideStringHook = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 2) return;
                Object keyObj = param.args[1];
                if ("adb_enabled".equals(keyObj) || "development_settings_enabled".equals(keyObj)) {
                    param.setResult("0");
                }
            }
        };
        hookAllSafe(cl, "android.provider.Settings$Global", "getStringForUser", adbHideStringHook);
        hookAllSafe(cl, "android.provider.Settings$Global", "getString", adbHideStringHook);
        hookAllSafe(cl, "android.provider.Settings$Global", "getInt", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (param == null || param.args == null || param.args.length < 2) return;
                Object keyObj = param.args[1];
                if ("adb_enabled".equals(keyObj) || "development_settings_enabled".equals(keyObj)) {
                    param.setResult(0);
                }
            }
        });
    }
}
