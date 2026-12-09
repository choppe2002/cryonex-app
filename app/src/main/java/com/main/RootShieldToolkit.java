package com.main;

import android.content.Context;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Root-mode diagnostic and network utility helper for Cryonex Shield:
 *  - Cleans local UE4 log/crash cache directories
 *  - Reads active TCP/UDP endpoints for the target app from /proc/<pid>/net/
 *  - Runs a quick system environment health check (SELinux, iptables, ADB, Shield status)
 */
public final class RootShieldToolkit {
    private static final AtomicLong LAST_OOM_GUARD_MS = new AtomicLong(0L);
    private static final AtomicLong LAST_SHUTDOWN_MS = new AtomicLong(0L);
    private static final AtomicBoolean DOZE_WHITELIST_APPLIED = new AtomicBoolean(false);

    private RootShieldToolkit() {}

    /**
     * Protects the Cryonex overlay/menu process from Android lmkd low-memory kills when
     * PUBG streams heavy ground assets on landing (Root mode). Throttled to once per 3s.
     */
    public static void protectProcessFromLmk(Context ctx) {
        if (ctx == null || CryonexConfig.execMode != CryonexConfig.MODE_ROOT) return;
        long now = SystemClock.elapsedRealtime();
        long prev = LAST_OOM_GUARD_MS.get();
        if (now - prev < 3000L) return;
        if (!LAST_OOM_GUARD_MS.compareAndSet(prev, now)) return;

        final int pid = android.os.Process.myPid();
        final String pkg = sanitizePkg(ctx.getPackageName());
        final boolean doWhitelist = DOZE_WHITELIST_APPLIED.compareAndSet(false, true);
        Thread t = new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("echo -500 > /proc/").append(pid).append("/oom_score_adj 2>/dev/null || true");
            if (doWhitelist && !pkg.isEmpty()) {
                sb.append("; dumpsys deviceidle whitelist +").append(pkg).append(" >/dev/null 2>&1 || true");
                sb.append("; cmd appops set ").append(pkg).append(" RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true");
                sb.append("; cmd appops set ").append(pkg).append(" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true");
            }
            runSu(sb.toString());
        }, "cx-oom-guard");
        t.setDaemon(true);
        t.start();
    }

    public static final class SocketEntry {
        public final String proto;
        public final String remoteIp;
        public final int remotePort;
        public final String state;

        public SocketEntry(String proto, String remoteIp, int remotePort, String state) {
            this.proto = proto;
            this.remoteIp = remoteIp;
            this.remotePort = remotePort;
            this.state = state;
        }

        public String formatDisplay() {
            return proto + "  " + remoteIp + ":" + remotePort + "  [" + state + "]";
        }
    }

    private static String sanitizePkg(String pkg) {
        if (pkg == null) return "";
        return pkg.replaceAll("[^a-zA-Z0-9._-]", "");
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
     * Cleans stale diagnostic files in /data/local/tmp while keeping active Cryonex config/offset files intact.
     */
    public static String cleanTempArtifacts() {
        String script =
                "rm -f /data/local/tmp/*.log /data/local/tmp/*.tmp /data/local/tmp/sock64 /data/local/tmp/sock " +
                "/data/local/tmp/svc_* /data/local/tmp/frida-server* /data/local/tmp/re.frida.server* " +
                "/data/local/tmp/MobileDumper* /data/local/tmp/module_*.apk /data/local/tmp/eplus-*.apk 2>/dev/null; " +
                "echo CX_TMP_OK";
        String out = runSu(script);
        return out.contains("CX_TMP_OK")
                ? "Cleaned stale diagnostic tools & temp files in /data/local/tmp"
                : "Temp cleanup requires root access.";
    }

    /**
     * Cleans local UE4 log and temporary crash cache files for the selected package.
     */
    public static String cleanAppLogs(String pkg) {
        String safe = sanitizePkg(pkg);
        if (safe.isEmpty()) return "No target package selected.";
        String script =
                "rm -rf /storage/emulated/0/Android/data/" + safe + "/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Logs/* 2>/dev/null; " +
                "rm -rf /storage/emulated/0/Android/data/" + safe + "/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Crashes/* 2>/dev/null; " +
                "rm -rf /data/data/" + safe + "/files/tss_tmp/* /data/data/" + safe + "/files/ano_tmp/* 2>/dev/null; " +
                "rm -rf /data/data/" + safe + "/cache/bugly* /data/data/" + safe + "/cache/crash* 2>/dev/null; " +
                "rm -f /storage/emulated/0/Cryonex_log.txt /storage/emulated/0/Cryonex_classes.txt 2>/dev/null; " +
                "echo CX_CLEAN_OK";
        String out = runSu(script);
        return out.contains("CX_CLEAN_OK")
                ? ("Cleaned local logs & crash caches for " + safe)
                : "Log cleanup requires root access.";
    }

    /**
     * Returns true if built-in offsets exist for gameId (Global or FLASH),
     * or if dynamic offsets were already scanned and cached for its package.
     */
    public static boolean hasOffsetsForGame(Context ctx, int gameId) {
        if (gameId == CryonexConfig.GAME_GLOBAL || gameId == CryonexConfig.GAME_FLASH) {
            return true;
        }
        if (ctx == null) return false;
        String pkg = VirtualSpaceManager.resolveInstalledPackage(ctx, gameId);
        if (pkg == null || pkg.isEmpty()) pkg = CryonexConfig.getGamePackage(gameId);
        boolean cached = ctx.getSharedPreferences("cryonex_prefs", Context.MODE_PRIVATE)
                .getBoolean("offsets_scanned_" + pkg, false);
        if (cached) return true;
        // Also check /data/local/tmp/cryonex_offsets.cfg directly if readable
        java.io.File cfg = new java.io.File("/data/local/tmp/cryonex_offsets.cfg");
        if (cfg.exists() && cfg.canRead()) {
            try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(cfg))) {
                String line;
                String needle = "pkg=" + pkg + "|";
                while ((line = br.readLine()) != null) {
                    if (line.startsWith(needle)) return true;
                }
            } catch (Throwable ignored) {}
        }
        return false;
    }

    /**
     * Turns off Cryonex Shield (flushes kernel iptables + hosts sinkhole) and
     * auto-cleans local game logs + temp artifacts when the app stops or closes.
     */
    public static void shutdownShieldAndCleanLogs(Context ctx, boolean waitBriefly) {
        if (ctx == null) return;
        long now = SystemClock.elapsedRealtime();
        long prev = LAST_SHUTDOWN_MS.get();
        if (now - prev < 2000L || !LAST_SHUTDOWN_MS.compareAndSet(prev, now)) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        final String pkg = VirtualSpaceManager.resolveInstalledPackage(appCtx, CryonexConfig.gameVersion);

        CryonexConfig.firewallEnabled = false;
        CryonexConfig.packetShieldEnabled = false;
        CryonexConfig.save(appCtx);
        try {
            appCtx.getSharedPreferences("cryonex_prefs", Context.MODE_PRIVATE)
                    .edit().putBoolean("overlayShouldRun", false).apply();
        } catch (Throwable ignored) {}

        Thread t = new Thread(() -> {
            try {
                RootIptablesFirewall.clear();
            } catch (Throwable ignored) {}
            try {
                cleanAppLogs(pkg);
            } catch (Throwable ignored) {}
            try {
                cleanTempArtifacts();
            } catch (Throwable ignored) {}
        }, "cx-shield-shutdown");
        t.start();
        if (waitBriefly) {
            try {
                t.join(1400L);
            } catch (InterruptedException ignored) {}
        }
    }

    /**
     * Reads active remote IPv4 & IPv6 (including ::ffff: mapped IPv4) TCP/UDP endpoints for the target package.
     */
    public static List<SocketEntry> readLiveSockets(String pkg) {
        List<SocketEntry> out = new ArrayList<>();
        String safe = sanitizePkg(pkg);
        if (safe.isEmpty()) return out;

        String script = "PID=$(pidof " + safe + " 2>/dev/null | awk '{print $1}'); " +
                "if [ -z \"$PID\" ]; then PID=$(ps -A -o PID,NAME 2>/dev/null | awk -v p=\"" + safe + "\" '$2==p {print $1; exit}'); fi; " +
                "if [ -n \"$PID\" ]; then " +
                "TUID=$(stat -c '%u' /proc/$PID 2>/dev/null || echo ''); " +
                "echo \"===UID=$TUID===\"; " +
                "echo '===TCP==='; cat /proc/$PID/net/tcp 2>/dev/null; " +
                "echo '===TCP6==='; cat /proc/$PID/net/tcp6 2>/dev/null; " +
                "echo '===UDP==='; cat /proc/$PID/net/udp 2>/dev/null; " +
                "echo '===UDP6==='; cat /proc/$PID/net/udp6 2>/dev/null; " +
                "fi";
        String raw = runSu(script);
        if (raw.isEmpty()) return out;

        String targetUid = "";
        String curProto = "TCP";
        boolean isV6Table = false;
        Set<String> seen = new LinkedHashSet<>();
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.startsWith("===UID=") && t.endsWith("===")) {
                targetUid = t.substring(7, t.length() - 3).trim();
                continue;
            }
            if ("===TCP===".equals(t)) { curProto = "TCP"; isV6Table = false; continue; }
            if ("===TCP6===".equals(t)) { curProto = "TCP"; isV6Table = true; continue; }
            if ("===UDP===".equals(t)) { curProto = "UDP"; isV6Table = false; continue; }
            if ("===UDP6===".equals(t)) { curProto = "UDP"; isV6Table = true; continue; }
            if (t.isEmpty() || t.startsWith("sl")) continue;
            String[] cols = t.split("\\s+");
            if (cols.length < 4) continue;
            if (!targetUid.isEmpty() && cols.length >= 8 && !targetUid.equals(cols[7])) continue;
            String rem = cols[2];
            String stHex = cols[3];
            int colon = rem.indexOf(':');
            if (colon <= 0) continue;
            String ipHex = rem.substring(0, colon);
            String portHex = rem.substring(colon + 1);
            try {
                int port = Integer.parseInt(portHex, 16);
                if (port <= 0) continue;
                String ip = decodeProcIp(ipHex, isV6Table);
                if (ip == null || ip.isEmpty()) continue;
                if ("0.0.0.0".equals(ip) || "127.0.0.1".equals(ip) || "::".equals(ip) || "::1".equals(ip)) continue;
                String state = decodeTcpState(curProto, stHex);
                String protoTag = (isV6Table && ip.contains(":")) ? (curProto + "6") : curProto;
                String dedup = protoTag + ":" + ip + ":" + port;
                if (seen.add(dedup)) {
                    out.add(new SocketEntry(protoTag, ip, port, state));
                }
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    private static String decodeProcIp(String ipHex, boolean v6) {
        if (!v6 && ipHex.length() == 8) {
            int b3 = Integer.parseInt(ipHex.substring(0, 2), 16);
            int b2 = Integer.parseInt(ipHex.substring(2, 4), 16);
            int b1 = Integer.parseInt(ipHex.substring(4, 6), 16);
            int b0 = Integer.parseInt(ipHex.substring(6, 8), 16);
            return b0 + "." + b1 + "." + b2 + "." + b3;
        }
        if (v6 && ipHex.length() == 32) {
            // Linux /proc/net/tcp6 stores four 32-bit little-endian words; check IPv4-mapped ::ffff:a.b.c.d
            if (ipHex.startsWith("0000000000000000FFFF0000") || ipHex.startsWith("0000000000000000ffff0000")) {
                return decodeProcIp(ipHex.substring(24, 32), false);
            }
            if ("00000000000000000000000000000000".equals(ipHex)) return "::";
            if ("00000000000000000000000001000000".equals(ipHex)) return "::1";
            StringBuilder sb = new StringBuilder(39);
            for (int w = 0; w < 4; w++) {
                String word = ipHex.substring(w * 8, w * 8 + 8);
                String hi = word.substring(6, 8) + word.substring(4, 6);
                String lo = word.substring(2, 4) + word.substring(0, 2);
                if (w > 0) sb.append(':');
                sb.append(hi.toLowerCase(Locale.US)).append(':').append(lo.toLowerCase(Locale.US));
            }
            return sb.toString();
        }
        return null;
    }

    private static String decodeTcpState(String proto, String hex) {
        if ("UDP".equals(proto)) return "ACTIVE";
        switch (hex.toUpperCase(Locale.US)) {
            case "01": return "ESTABLISHED";
            case "02": return "SYN_SENT";
            case "06": return "TIME_WAIT";
            case "08": return "CLOSE_WAIT";
            case "0A": return "LISTEN";
            default:   return "STATE_" + hex;
        }
    }

    public static final class HealthRow {
        public final String label;
        public final String value;
        public final int level; // 1 = OK (green), 2 = WARN (amber), 0 = NEUTRAL (muted)

        public HealthRow(String label, String value, int level) {
            this.label = label;
            this.value = value;
            this.level = level;
        }
    }

    /**
     * Runs a structured Root/Non-Root environment health check with color-coded status rows.
     */
    public static List<HealthRow> runStructuredHealthCheck(Context ctx, String targetPkg, boolean isRootMode) {
        List<HealthRow> rows = new ArrayList<>();
        String safe = sanitizePkg(targetPkg);

        String script =
                "echo SELINUX=$(getenforce 2>/dev/null || echo unknown); " +
                "echo ADB=$(settings get global adb_enabled 2>/dev/null || echo unknown); " +
                "echo PDNS=$(settings get global private_dns_mode 2>/dev/null || echo off); " +
                "echo IPTVER=$(iptables --version 2>/dev/null | head -n 1); " +
                "echo IPT=$(iptables -L CRYONEX_FW -n 2>/dev/null | head -n 1 | grep -c CRYONEX_FW); " +
                "echo IPT6=$(ip6tables -L CRYONEX_FW -n 2>/dev/null | head -n 1 | grep -c CRYONEX_FW); " +
                "echo XTS=$(iptables -m string --help >/dev/null 2>&1 && echo YES || echo NO); " +
                "echo TMPSTALE=$(ls /data/local/tmp/*.log /data/local/tmp/*.tmp /data/local/tmp/sock64 /data/local/tmp/sock /data/local/tmp/svc_* /data/local/tmp/frida-server* /data/local/tmp/re.frida.server* /data/local/tmp/MobileDumper* /data/local/tmp/module_*.apk /data/local/tmp/eplus-*.apk 2>/dev/null | wc -l); " +
                "if command -v magisk >/dev/null 2>&1; then " +
                "  DENY=$(magisk --denylist ls 2>/dev/null | grep -F -c " + safe + "); " +
                "  echo ROOT_TYPE=MAGISK:$DENY; " +
                "elif [ -d /data/adb/ksu ]; then " +
                "  SUSFS=$(/data/adb/ksu/bin/ksud susfs support 2>/dev/null | head -n 1); " +
                "  ALLOW=$(strings /data/adb/ksu/.allowlist 2>/dev/null | grep -F -c " + safe + "); " +
                "  echo ROOT_TYPE=KSU:${SUSFS:-NONE}:$ALLOW; " +
                "else echo ROOT_TYPE=OTHER; fi; " +
                "HMA_STAT=$(grep -q '\"workMode\"' /data/misc/hide_my_applist_*/status.json 2>/dev/null && echo 1 || echo 0); " +
                "HMA_CFG=$(grep -Fq com.cryonex.app /data/misc/hide_my_applist_*/config.json 2>/dev/null && echo 1 || echo 0); " +
                "HMA_MOD=$(ls -d /data/adb/modules/hma* 2>/dev/null | head -n 1); " +
                "HMA_DIS=$([ -n \"$HMA_MOD\" ] && [ -f \"$HMA_MOD/disable\" ] && echo 1 || echo 0); " +
                "echo HMA=${HMA_STAT}:${HMA_CFG}:${HMA_DIS}; " +
                "echo DBG=$(getprop ro.debuggable 2>/dev/null || echo 0); " +
                "echo WRAP=$(getprop wrap." + safe + " 2>/dev/null); ";
        String raw = runSu(script);

        String selinux = "Unknown", adb = "0", pdns = "off", iptVer = "", ipt = "0", ipt6 = "0", xts = "NO", tmpStale = "0", rootType = "OTHER", hmaRaw = "", dbgProp = "0", wrap = "";
        for (String l : raw.split("\n")) {
            if (l.startsWith("SELINUX=")) selinux = l.substring(8).trim();
            else if (l.startsWith("ADB=")) adb = l.substring(4).trim();
            else if (l.startsWith("PDNS=")) pdns = l.substring(5).trim();
            else if (l.startsWith("IPTVER=")) iptVer = l.substring(7).trim();
            else if (l.startsWith("IPT=")) ipt = l.substring(4).trim();
            else if (l.startsWith("IPT6=")) ipt6 = l.substring(5).trim();
            else if (l.startsWith("XTS=")) xts = l.substring(4).trim();
            else if (l.startsWith("TMPSTALE=")) tmpStale = l.substring(9).trim();
            else if (l.startsWith("ROOT_TYPE=")) rootType = l.substring(10).trim();
            else if (l.startsWith("HMA=")) hmaRaw = l.substring(4).trim();
            else if (l.startsWith("DBG=")) dbgProp = l.substring(4).trim();
            else if (l.startsWith("WRAP=")) wrap = l.substring(5).trim();
        }

        boolean seOk = "Enforcing".equalsIgnoreCase(selinux);
        rows.add(new HealthRow("SELinux Mode", selinux.toUpperCase(Locale.US), seOk ? 1 : 2));
        boolean adbOn = "1".equals(adb);
        rows.add(new HealthRow("USB Debugging (ADB)", adbOn ? "ON (WARN)" : "OFF (SAFE)", adbOn ? 2 : 1));
        boolean pdnsOn = "hostname".equalsIgnoreCase(pdns) || "opportunistic".equalsIgnoreCase(pdns);
        rows.add(new HealthRow("Private DNS (DoT)", pdnsOn ? pdns.toUpperCase(Locale.US) : "OFF", pdnsOn ? 2 : 1));
        if (rootType.startsWith("MAGISK:")) {
            boolean inDeny = !"MAGISK:0".equals(rootType);
            rows.add(new HealthRow("Magisk DenyList", inDeny ? "ENROLLED" : "MISSING TARGET", inDeny ? 1 : 2));
        } else if (rootType.startsWith("KSU:")) {
            String[] kparts = rootType.split(":");
            boolean susfsOk = kparts.length > 1 && "Supported".equalsIgnoreCase(kparts[1].trim());
            boolean targetAllowlisted = kparts.length > 2 && !"0".equals(kparts[2].trim());
            String kVal = targetAllowlisted
                    ? "TARGET GRANTED ROOT (WARN)"
                    : (susfsOk ? "UMOUNT + SUSFS" : "UMOUNT ACTIVE");
            rows.add(new HealthRow("KernelSU Isolation", kVal, targetAllowlisted ? 2 : 1));
        } else {
            rows.add(new HealthRow("Root Hiding / DenyList", "UNVERIFIED", 0));
        }
        String[] hparts = hmaRaw.split(":");
        boolean hmaRunning = hparts.length > 0 && "1".equals(hparts[0].trim());
        boolean hmaAppIsolated = hparts.length > 1 && "1".equals(hparts[1].trim());
        boolean hmaDisabled = hparts.length > 2 && "1".equals(hparts[2].trim());
        if (hmaRunning && !hmaDisabled && hmaAppIsolated) {
            rows.add(new HealthRow("Package Visibility (HMA)", "ISOLATED", 1));
        } else if (hmaRunning && !hmaDisabled) {
            rows.add(new HealthRow("Package Visibility (HMA)", "ADD CRYONEX TO HMA", 2));
        } else {
            rows.add(new HealthRow("Package Visibility (HMA)", hmaDisabled ? "DISABLED" : "NOT INSTALLED", 2));
        }
        boolean iptOk = "1".equals(ipt);
        boolean ipt6Ok = "1".equals(ipt6);
        String backend = iptVer.toLowerCase(Locale.US).contains("nf_tables") ? "nft" : "legacy";
        rows.add(new HealthRow("Kernel Firewall (" + backend + ")",
                iptOk ? (ipt6Ok ? "ACTIVE (V4+V6)" : "ACTIVE (V4)") : "STANDBY",
                iptOk ? 1 : 0));
        int staleCount = 0;
        try { staleCount = Integer.parseInt(tmpStale.trim()); } catch (NumberFormatException ignored) {}
        rows.add(new HealthRow("Temp Files (/data/local/tmp)",
                staleCount > 0 ? (staleCount + " STALE") : "CLEAN",
                staleCount > 0 ? 2 : 1));
        int reapp = RootIptablesFirewall.watchdogReapplies.get();
        rows.add(new HealthRow("Netd Auto-Watchdog", iptOk ? ("GUARDING (" + reapp + ")") : "STANDBY", iptOk ? 1 : 0));
        boolean xtsOk = "YES".equalsIgnoreCase(xts);
        rows.add(new HealthRow("Kernel L6/L7 Filter", xtsOk ? "SUPPORTED" : "FALLBACK", xtsOk ? 1 : 2));
        rows.add(new HealthRow("Hosts Sinkhole",
                RootIptablesFirewall.hostsSinkholeActive ? "ACTIVE" : "STANDBY",
                RootIptablesFirewall.hostsSinkholeActive ? 1 : 0));
        boolean dbgDirty = "1".equals(dbgProp);
        rows.add(new HealthRow("ro.debuggable Property", dbgDirty ? "1 (WARN)" : "0 (SAFE)", dbgDirty ? 2 : 1));
        boolean wrapDirty = !wrap.isEmpty();
        rows.add(new HealthRow("Root Shield Isolation", wrapDirty ? "WRAP SET (WARN)" : "EXTERNAL-ONLY (SAFE)", wrapDirty ? 2 : 1));
        rows.add(new HealthRow("Capture Privacy (FLAG_SECURE)",
                CryonexConfig.hideFromCapture ? "ON" : "OFF",
                CryonexConfig.hideFromCapture ? 1 : 2));
        return rows;
    }

    /**
     * Runs a clean Root environment health summary for the dashboard dialog.
     */
    public static String runSystemHealthCheck(Context ctx, String targetPkg) {
        List<HealthRow> rows = runStructuredHealthCheck(ctx, targetPkg, true);
        StringBuilder sb = new StringBuilder();
        sb.append("Target Package: ").append(sanitizePkg(targetPkg)).append("\n\n");
        for (HealthRow r : rows) {
            sb.append("• ").append(r.label).append(": ").append(r.value).append('\n');
        }
        return sb.toString();
    }
}
