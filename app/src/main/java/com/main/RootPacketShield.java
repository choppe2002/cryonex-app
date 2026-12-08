package com.main;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Root-mode Layer-7 Lua Packet Shield manager.
 * Stages libcx_shield.so + packet_shield.cfg to /data/local/tmp and attaches it
 * to the target game client via Android's native Zygote `wrap.<pkg>` LD_PRELOAD hook.
 */
public final class RootPacketShield {
    public static final String ROOT_CFG_PATH   = "/data/local/tmp/cryonex_shield.cfg";
    public static final String ROOT_STATS_PATH = "/data/local/tmp/cryonex_shield_stats.txt";
    public static final String ROOT_SO_PATH    = "/data/local/tmp/libcx_shield.so";

    public static final AtomicBoolean isArmed = new AtomicBoolean(false);
    public static volatile String armedPackage = "";
    public static volatile String lastNote = "";
    private static volatile String prevDebuggable = null;

    private RootPacketShield() {}

    private static String shellQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    private static String runSu(String script) {
        Process p = null;
        StringBuilder out = new StringBuilder();
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", script});
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) out.append(line).append('\n');
            }
            p.waitFor();
            return out.toString();
        } catch (Throwable t) {
            return "";
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    /**
     * Syncs local packet_shield.cfg to /data/local/tmp/cryonex_shield.cfg so a running
     * root-mode libcx_shield.so hot-reloads rules immediately via stat() mtime check.
     */
    public static void syncRootConfig(Context ctx, boolean enabled) {
        if (ctx == null) return;
        PacketShieldStore.syncNativeConfig(ctx, enabled);
        File localCfg = new File(ctx.getFilesDir(), PacketShieldStore.CONFIG_FILE_NAME);
        if (!localCfg.exists()) return;
        String cmd = "cp " + shellQuote(localCfg.getAbsolutePath()) + " " + ROOT_CFG_PATH
                + " && chmod 644 " + ROOT_CFG_PATH
                + " && (chcon u:object_r:apk_data_file:s0 " + ROOT_CFG_PATH + " 2>/dev/null || true)";
        runSu(cmd);
    }

    /**
     * Stages libcx_shield.so and configures Android's native `wrap.<pkg>` LD_PRELOAD property
     * so launching the target game loads libcx_shield.so in-process automatically.
     */
    public static boolean arm(Context ctx, String targetPkg) {
        if (ctx == null || targetPkg == null || targetPkg.isEmpty()) return false;
        syncRootConfig(ctx, true);

        String nativeLibDir = ctx.getApplicationInfo().nativeLibraryDir;
        File srcSo = (nativeLibDir != null) ? new File(nativeLibDir, "libcx_shield.so") : null;
        if (srcSo == null || !srcSo.exists()) {
            lastNote = "libcx_shield.so missing in APK (sync/update v1.6.18+)";
            isArmed.set(false);
            return false;
        }

        String wrapProp = "wrap." + targetPkg;
        // Keep wrap.<pkg> strictly under Android's 91-byte PROP_VALUE_MAX limit (42 chars).
        // libcx_shield.so already defaults to /data/local/tmp/cryonex_shield.cfg and cryonex_shield_stats.txt.
        String wrapVal = "LD_PRELOAD=" + ROOT_SO_PATH;

        // Clear any previous wrap property, stage .so with readable SELinux label, enable wrap.<pkg>
        StringBuilder sb = new StringBuilder();
        if (!armedPackage.isEmpty() && !armedPackage.equals(targetPkg)) {
            sb.append("setprop ").append(shellQuote("wrap." + armedPackage)).append(" '' 2>/dev/null; ");
        }
        // Pre-create stats file as 0666 apk_data_file so untrusted_app can open(O_WRONLY|O_TRUNC) without dir add_name
        sb.append(": > ").append(ROOT_STATS_PATH).append(" && ");
        sb.append("chmod 666 ").append(ROOT_STATS_PATH).append(" && ");
        sb.append("(chcon u:object_r:apk_data_file:s0 ").append(ROOT_STATS_PATH).append(" 2>/dev/null || true); ");
        sb.append("cp ").append(shellQuote(srcSo.getAbsolutePath())).append(" ").append(ROOT_SO_PATH).append(" && ");
        sb.append("chmod 755 ").append(ROOT_SO_PATH).append(" && ");
        sb.append("(chcon u:object_r:apk_data_file:s0 ").append(ROOT_SO_PATH).append(" 2>/dev/null || true); ");
        // Record prior ro.debuggable so disarm() can restore it cleanly instead of leaving it dirty
        sb.append("PREV_DBG=$(getprop ro.debuggable 2>/dev/null); echo CX_PREV_DBG=$PREV_DBG; ");
        sb.append("if [ \"$PREV_DBG\" != \"1\" ] && command -v resetprop >/dev/null 2>&1; then resetprop ro.debuggable 1 2>/dev/null || true; fi; ");
        sb.append("setprop ").append(shellQuote(wrapProp)).append(" ").append(shellQuote(wrapVal)).append(" && echo CX_WRAP_OK");

        String out = runSu(sb.toString());
        if (prevDebuggable == null) {
            for (String line : out.split("\n")) {
                if (line.startsWith("CX_PREV_DBG=")) {
                    String val = line.substring(12).trim();
                    if ("0".equals(val) || "1".equals(val)) {
                        prevDebuggable = val;
                    }
                    break;
                }
            }
        }
        if (out.contains("CX_WRAP_OK")) {
            armedPackage = targetPkg;
            isArmed.set(true);
            lastNote = "Root LD_PRELOAD armed for " + targetPkg;
            return true;
        }
        isArmed.set(false);
        lastNote = "Failed to set wrap." + targetPkg;
        return false;
    }

    public static void disarm(String targetPkg) {
        StringBuilder sb = new StringBuilder();
        if (targetPkg != null && !targetPkg.isEmpty()) {
            sb.append("setprop ").append(shellQuote("wrap." + targetPkg)).append(" '' 2>/dev/null; ");
        }
        if (!armedPackage.isEmpty() && !armedPackage.equals(targetPkg)) {
            sb.append("setprop ").append(shellQuote("wrap." + armedPackage)).append(" '' 2>/dev/null; ");
        }
        if ("0".equals(prevDebuggable)) {
            sb.append("if command -v resetprop >/dev/null 2>&1; then resetprop ro.debuggable 0 2>/dev/null || true; fi; ");
            prevDebuggable = null;
        }
        sb.append("rm -f ").append(ROOT_STATS_PATH).append(" ").append(ROOT_STATS_PATH).append(".tmp 2>/dev/null; true");
        runSu(sb.toString());
        isArmed.set(false);
        armedPackage = "";
        lastNote = "";
    }

    private static void parseStatsLines(BufferedReader br, PacketShieldStore.LiveStats st) throws java.io.IOException {
        String line;
        while ((line = br.readLine()) != null) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            if ("status".equals(k)) st.status = v;
            else if ("module".equals(k)) st.module = v;
            else if ("blocked".equals(k)) {
                try { st.blocked = Long.parseLong(v); } catch (NumberFormatException ignored) {}
            } else if ("allowed".equals(k)) {
                try { st.allowed = Long.parseLong(v); } catch (NumberFormatException ignored) {}
            } else if ("last_blocked".equals(k)) {
                st.lastBlocked = v;
            } else if ("blocked_item".equals(k) && !v.isEmpty()) {
                int colon = v.lastIndexOf(':');
                if (colon > 0) {
                    st.blockedItems.add(v.substring(0, colon) + "  (" + v.substring(colon + 1) + " blocked)");
                } else {
                    st.blockedItems.add(v);
                }
            }
        }
    }

    public static PacketShieldStore.LiveStats readLiveStats() {
        PacketShieldStore.LiveStats st = new PacketShieldStore.LiveStats();
        File f = new File(ROOT_STATS_PATH);
        if (f.exists() && f.canRead()) {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                parseStatsLines(br, st);
            } catch (Throwable ignored) {}
        }
        // Under Enforcing SELinux, untrusted_app may be blocked from stat/open on /data/local/tmp
        if ("OFF".equals(st.status) && isArmed.get()) {
            String raw = runSu("cat " + ROOT_STATS_PATH + " 2>/dev/null");
            if (raw != null && !raw.isEmpty()) {
                try (BufferedReader br = new BufferedReader(new java.io.StringReader(raw))) {
                    parseStatsLines(br, st);
                } catch (Throwable ignored) {}
            }
        }
        return st;
    }
}
