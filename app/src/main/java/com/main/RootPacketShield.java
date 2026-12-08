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
     * Root mode stays 100% external & zero-injection (kernel iptables/ip6tables + hosts sinkhole).
     * Loading libcx_shield.so via Zygote wrap.<pkg> LD_PRELOAD + flipping ro.debuggable=1 triggers
     * target-client SI_TKILL self-termination during startup. Calling arm() therefore auto-heals
     * any legacy wrap.<pkg> / ro.debuggable=1 state left over from older builds.
     */
    public static boolean arm(Context ctx, String targetPkg) {
        disarm(targetPkg);
        lastNote = "External Kernel Shield active (zero-injection)";
        return false;
    }

    public static void disarm(String targetPkg) {
        StringBuilder sb = new StringBuilder();
        String[] allPkgs = {
                targetPkg, armedPackage,
                "com.tencent.ig", "com.tencent.igfit",
                "com.pubg.krmobile", "com.pubg.imobile",
                "com.vng.pubgmobile", "com.rekoo.pubgm"
        };
        for (String p : allPkgs) {
            if (p != null && !p.isEmpty()) {
                sb.append("setprop ").append(shellQuote("wrap." + p)).append(" '' 2>/dev/null; ");
            }
        }
        sb.append("if [ \"$(getprop ro.build.type 2>/dev/null)\" = \"user\" ] && [ \"$(getprop ro.debuggable 2>/dev/null)\" = \"1\" ] && command -v resetprop >/dev/null 2>&1; then ");
        sb.append("resetprop ro.debuggable 0 2>/dev/null || true; fi; ");
        sb.append("rm -f ").append(ROOT_SO_PATH).append(" ")
          .append(ROOT_STATS_PATH).append(" ").append(ROOT_STATS_PATH).append(".tmp 2>/dev/null; true");
        runSu(sb.toString());
        prevDebuggable = null;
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
