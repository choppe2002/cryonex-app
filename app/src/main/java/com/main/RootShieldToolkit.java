package com.main;

import android.content.Context;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Root-mode diagnostic and network utility helper for Aurora Shield:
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
     * Protects the Aurora overlay/menu process from Android lmkd low-memory kills when
     * PUBG streams heavy ground assets on landing (Root mode). Throttled to once per 3s.
     */
    public static void protectProcessFromLmk(Context ctx) {
        if (ctx == null || AppConfig.execMode != AppConfig.MODE_ROOT) return;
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
        }, "hud-oom-guard");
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

    private static int currentAppUserId() {
        try {
            return android.os.Process.myUid() / 100000;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * Emits PKG, APP_USER, DATA_DIR and TARGET_USER for the target package.
     * Work profiles and dual-app clones keep app data under /data/user/<userId>/<pkg>,
     * so the current process user is tried first and other user dirs are scanned as fallback.
     */
    private static void appendPackageDataDirDiscovery(StringBuilder script, String pkg) {
        script.append("PKG='").append(pkg).append("'; ");
        script.append("APP_USER=").append(currentAppUserId()).append("; ");
        script.append("DATA_DIR=''; ");
        // PackageManager knows the real CE data dir even when app-data isolation or
        // adoptable storage hides it from a plain path probe.
        script.append("PM_DIR=$(dumpsys package \"$PKG\" 2>/dev/null | sed -n 's/^[[:space:]]*dataDir=//p' | head -n 1); ");
        script.append("[ -n \"$PM_DIR\" ] && [ -d \"$PM_DIR\" ] && DATA_DIR=\"$PM_DIR\"; ");
        script.append("if [ -z \"$DATA_DIR\" ]; then ");
        script.append("for CAND in \"/data/user/$APP_USER/$PKG\" \"/data/user/0/$PKG\" \"/data/data/$PKG\" /data/user/[0-9]*/\"$PKG\" /mnt/expand/*/user/[0-9]*/\"$PKG\" /data_mirror/data_ce/*/[0-9]*/\"$PKG\"; do ");
        script.append("[ -d \"$CAND\" ] && { DATA_DIR=\"$CAND\"; break; }; done; ");
        script.append("fi; ");
        script.append("DATA_VOL=''; TARGET_USER=0; ");
        script.append("case \"$DATA_DIR\" in ");
        script.append("/mnt/expand/*/user/*/*) DATA_VOL=${DATA_DIR#/mnt/expand/}; DATA_VOL=${DATA_VOL%%/*}; TARGET_USER=${DATA_DIR#/mnt/expand/*/user/}; TARGET_USER=${TARGET_USER%%/*} ;; ");
        script.append("/data/user/*/*) TARGET_USER=${DATA_DIR#/data/user/}; TARGET_USER=${TARGET_USER%%/*} ;; ");
        script.append("/data_mirror/data_ce/*/*/*) TARGET_USER=${DATA_DIR#/data_mirror/data_ce/*/}; TARGET_USER=${TARGET_USER%%/*} ;; ");
        script.append("esac; ");
        script.append("case \"$TARGET_USER\" in ''|*[!0-9]*) TARGET_USER=0 ;; esac; ");
        script.append("if [ -n \"$DATA_VOL\" ]; then MEDIA_ROOT=\"/mnt/expand/$DATA_VOL/media/$TARGET_USER\"; DE_DIR=\"/mnt/expand/$DATA_VOL/user_de/$TARGET_USER/$PKG\"; else MEDIA_ROOT=\"/data/media/$TARGET_USER\"; DE_DIR=\"/data/user_de/$TARGET_USER/$PKG\"; fi; ");
        script.append("EXT_BASE=\"$MEDIA_ROOT/Android/data/$PKG\"; ");
    }

    public interface GuestResetProgressListener {
        void onProgress(int percent, String status);
    }

    private static String runSu(String script) {
        return runSu(script, null);
    }

    /**
     * Magisk/KernelSU root shells inherit the calling app's mount namespace by default.
     * On Android 11+ app-data isolation that namespace hides other packages' /data dirs,
     * so the guest-reset script cannot see the game's data even as root. Probe for the
     * global-namespace flag once and reuse it; fall back to a plain su shell.
     */
    private static volatile String sSuMountFlag;

    private static String resolveSuMountFlag() {
        String cached = sSuMountFlag;
        if (cached != null) return cached;
        synchronized (RootShieldToolkit.class) {
            if (sSuMountFlag != null) return sSuMountFlag;
            for (String flag : new String[]{"-M", "--mount-master", ""}) {
                if (probeSu(flag)) {
                    sSuMountFlag = flag;
                    return flag;
                }
            }
            sSuMountFlag = "";
            return "";
        }
    }

    private static boolean probeSu(String flag) {
        Process p = null;
        try {
            String[] cmd = flag.isEmpty()
                    ? new String[]{"su", "-c", "echo HUD_SU_PROBE"}
                    : new String[]{"su", flag, "-c", "echo HUD_SU_PROBE"};
            p = Runtime.getRuntime().exec(cmd);
            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) out.append(line);
            }
            p.waitFor();
            return out.toString().contains("HUD_SU_PROBE");
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String runSu(String script, GuestResetProgressListener listener) {
        Process p = null;
        StringBuilder out = new StringBuilder();
        try {
            String mountFlag = resolveSuMountFlag();
            String[] cmd = mountFlag.isEmpty()
                    ? new String[]{"su", "-c", script}
                    : new String[]{"su", mountFlag, "-c", script};
            p = Runtime.getRuntime().exec(cmd);
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (listener != null && line.startsWith("SG_STEP|")) {
                        String rest = line.substring(8);
                        int bar = rest.indexOf('|');
                        if (bar > 0) {
                            try {
                                int pct = Integer.parseInt(rest.substring(0, bar).trim());
                                String msg = rest.substring(bar + 1).trim();
                                int clamped = Math.max(0, Math.min(100, pct));
                                listener.onProgress(clamped, msg);
                            } catch (Throwable ignored) {}
                        }
                    } else {
                        out.append(line).append('\n');
                    }
                }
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
     * Migrates legacy /data/local/tmp/offsets.cfg into app-private filesDir (0600, app UID)
     * when filesDir/offsets.cfg does not exist yet, and removes the legacy /data/local/tmp copy.
     */
    public static void migrateLegacyOffsetsCfg(Context ctx) {
        if (ctx == null) return;
        final String dstPath = new java.io.File(ctx.getFilesDir(), "offsets.cfg").getAbsolutePath();
        final String safeDst = dstPath.replace("'", "'\"'\"'");
        final int uid = android.os.Process.myUid();
        String script =
                "SRC='/data/local/tmp/offsets.cfg'; " +
                "DST='" + safeDst + "'; " +
                "if [ -s \"$SRC\" ]; then " +
                "  if [ ! -s \"$DST\" ]; then " +
                "    mkdir -p \"$(dirname \"$DST\")\" 2>/dev/null || true; " +
                "    if cp -f \"$SRC\" \"$DST\" 2>/dev/null; then " +
                "      chown " + uid + ":" + uid + " \"$DST\" 2>/dev/null || true; " +
                "      chmod 600 \"$DST\" 2>/dev/null || true; " +
                "      restorecon \"$DST\" >/dev/null 2>&1 || true; " +
                "      rm -f \"$SRC\" 2>/dev/null || true; " +
                "    fi; " +
                "  else " +
                "    rm -f \"$SRC\" 2>/dev/null || true; " +
                "  fi; " +
                "fi";
        runSu(script);
    }

    /**
     * Migrates legacy offsets config (if context is available), migrates legacy guest backups
     * into /data/adb/.gbak_<pkg> (0700) when /data/adb exists, and cleans stale temp files.
     */
    public static String cleanTempArtifacts(Context ctx) {
        if (ctx != null) {
            try {
                migrateLegacyOffsetsCfg(ctx.getApplicationContext());
            } catch (Throwable ignored) {}
        }
        return cleanTempArtifacts();
    }

    /**
     * Cleans stale diagnostic and legacy temp files in /data/local/tmp, migrating any
     * legacy guest backups into /data/adb/.gbak_<pkg> (0700) when /data/adb exists.
     */
    public static String cleanTempArtifacts() {
        String script =
                "if [ -d /data/adb ]; then " +
                "  for d in /data/local/tmp/aurora_guest_bak_*; do " +
                "    if [ -d \"$d\" ]; then " +
                "      bname=\"${d##*/}\"; pkg=\"${bname#aurora_guest_bak_}\"; [ -n \"$pkg\" ] || continue; " +
                "      dst=\"/data/adb/.gbak_$pkg\"; " +
                "      if [ ! -s \"$dst/device_id.xml\" ]; then " +
                "        rm -rf \"$dst\" 2>/dev/null || true; " +
                "        if mv -f \"$d\" \"$dst\" 2>/dev/null || { cp -rf \"$d\" \"$dst\" 2>/dev/null && rm -rf \"$d\" 2>/dev/null; }; then " +
                "          chmod 700 \"$dst\" \"$dst/shared_prefs\" \"$dst/databases\" 2>/dev/null || true; " +
                "          for f in \"$dst/\"* \"$dst/shared_prefs/\"* \"$dst/databases/\"*; do [ -f \"$f\" ] && chmod 600 \"$f\" 2>/dev/null || true; done; " +
                "        fi; " +
                "      else " +
                "        rm -rf \"$d\" 2>/dev/null || true; " +
                "      fi; " +
                "    elif [ -f \"$d\" ]; then " +
                "      case \"$d\" in " +
                "        *.xml) " +
                "          bname=\"${d##*/}\"; bname=\"${bname%.xml}\"; pkg=\"${bname#aurora_guest_bak_}\"; [ -n \"$pkg\" ] || continue; " +
                "          dst=\"/data/adb/.gbak_$pkg\"; lid=\"/data/local/tmp/aurora_loginid_bak_${pkg}.txt\"; " +
                "          if [ ! -s \"$dst/device_id.xml\" ]; then " +
                "            mkdir -p \"$dst/shared_prefs\" \"$dst/databases\" 2>/dev/null || true; " +
                "            if mv -f \"$d\" \"$dst/device_id.xml\" 2>/dev/null || { cp -f \"$d\" \"$dst/device_id.xml\" 2>/dev/null && rm -f \"$d\" 2>/dev/null; }; then " +
                "              [ -f \"$lid\" ] && { mv -f \"$lid\" \"$dst/login-identifier.txt\" 2>/dev/null || { cp -f \"$lid\" \"$dst/login-identifier.txt\" 2>/dev/null && rm -f \"$lid\" 2>/dev/null; }; }; " +
                "              chmod 700 \"$dst\" \"$dst/shared_prefs\" \"$dst/databases\" 2>/dev/null || true; " +
                "              for f in \"$dst/\"*; do [ -f \"$f\" ] && chmod 600 \"$f\" 2>/dev/null || true; done; " +
                "            fi; " +
                "          else " +
                "            rm -f \"$d\" \"$lid\" 2>/dev/null || true; " +
                "          fi ;; " +
                "      esac; " +
                "    fi; " +
                "  done; " +
                "fi; " +
                "rm -f /data/local/tmp/*.log /data/local/tmp/*.tmp /data/local/tmp/hudrun_old /data/local/tmp/sock " +
                "/data/local/tmp/run_* /data/local/tmp/libhud_shield.so /data/local/tmp/aurora_shield* " +
                "/data/local/tmp/aurora_offsets* /data/local/tmp/frida-server* /data/local/tmp/re.frida.server* " +
                "/data/local/tmp/MobileDumper* /data/local/tmp/module_*.apk /data/local/tmp/eplus-*.apk 2>/dev/null; " +
                "echo SG_TMP_OK";
        String out = runSu(script);
        return out.contains("SG_TMP_OK")
                ? "Cleaned stale diagnostic tools & temp files in /data/local/tmp"
                : "Temp cleanup requires root access.";
    }

    /**
     * Surgically clears cached ACE MRPCS bytecode payloads (ano_tmp/mpmc.dat) and tss_tmp
     * inside the target package's private files directory without touching user settings or Paks.
     */
    public static void cleanAceRuntimeCache(String pkg) {
        String safe = sanitizePkg(pkg);
        if (safe.isEmpty()) return;
        String script =
                "for DATA_DIR in \"/data/user/0/" + safe + "\" \"/data/data/" + safe + "\"; do " +
                "[ -d \"$DATA_DIR\" ] || continue; " +
                "rm -rf \"$DATA_DIR/files/tss_tmp/\"* \"$DATA_DIR/files/ano_tmp/\"* " +
                "\"$DATA_DIR/cache/bugly\"* \"$DATA_DIR/cache/crash\"* 2>/dev/null || true; " +
                "done";
        runSu(script);
    }

    /**
     * Cleans local UE4 log and temporary crash cache files for the selected package.
     */
    public static String cleanAppLogs(String pkg) {
        String safe = sanitizePkg(pkg);
        if (safe.isEmpty()) return "No target package selected.";
        String script =
                "for EXT_DIR in \"/data/media/0/Android/data/" + safe + "\" \"/storage/emulated/0/Android/data/" + safe + "\"; do " +
                "[ -d \"$EXT_DIR\" ] || continue; " +
                "rm -rf \"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Logs/\"* " +
                "\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Crashes/\"* 2>/dev/null || true; " +
                "done; " +
                "for DATA_DIR in \"/data/user/0/" + safe + "\" \"/data/data/" + safe + "\"; do " +
                "[ -d \"$DATA_DIR\" ] || continue; " +
                "rm -rf \"$DATA_DIR/files/tss_tmp/\"* \"$DATA_DIR/files/ano_tmp/\"* " +
                "\"$DATA_DIR/cache/bugly\"* \"$DATA_DIR/cache/crash\"* 2>/dev/null || true; " +
                "done; " +
                "echo SG_CLEAN_OK";
        String out = runSu(script);
        return out.contains("SG_CLEAN_OK")
                ? ("Cleaned local logs & crash caches for " + safe)
                : "Log cleanup requires root access.";
    }

    /**
     * Returns true if built-in offsets exist for gameId (Global or FLASH),
     * or if dynamic offsets were already scanned and cached for its package.
     */
    public static boolean hasOffsetsForGame(Context ctx, int gameId) {
        if (gameId == AppConfig.GAME_GLOBAL || gameId == AppConfig.GAME_FLASH) {
            return true;
        }
        if (ctx == null) return false;
        String pkg = VirtualSpaceManager.resolveInstalledPackage(ctx, gameId);
        if (pkg == null || pkg.isEmpty()) pkg = AppConfig.getGamePackage(gameId);
        boolean cached = ctx.getSharedPreferences("ui_prefs", Context.MODE_PRIVATE)
                .getBoolean("offsets_scanned_" + pkg, false);
        if (cached) return true;
        // Check app-private filesDir/offsets.cfg first, then legacy /data/local/tmp fallback
        String needle = "pkg=" + pkg + "|";
        java.io.File[] candidates = new java.io.File[]{
                new java.io.File(ctx.getFilesDir(), "offsets.cfg"),
                new java.io.File("/data/local/tmp/offsets.cfg")
        };
        for (java.io.File cfg : candidates) {
            if (cfg.exists() && cfg.canRead()) {
                try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(cfg))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.startsWith(needle)) return true;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return false;
    }

    /**
     * Turns off Aurora Shield (flushes kernel iptables + hosts sinkhole) and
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
        final String pkg = VirtualSpaceManager.resolveInstalledPackage(appCtx, AppConfig.gameVersion);

        AppConfig.firewallEnabled = false;
        AppConfig.packetShieldEnabled = false;
        AppConfig.save(appCtx);
        try {
            appCtx.getSharedPreferences("ui_prefs", Context.MODE_PRIVATE)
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
                migrateLegacyOffsetsCfg(appCtx);
            } catch (Throwable ignored) {}
            try {
                cleanTempArtifacts();
            } catch (Throwable ignored) {}
        }, "hud-shield-shutdown");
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
                "echo IPT=$(iptables -L NET_FW -n 2>/dev/null | grep -E -c '^Chain NET_FW'); " +
                "echo IPT6=$(ip6tables -L NET_FW -n 2>/dev/null | grep -E -c '^Chain NET_FW'); " +
                "echo NATDNS=$(iptables -t nat -L OUTPUT -n 2>/dev/null | grep -E -c 'NET_DNS'); " +
                "echo HOSTSSINK=$(grep -Fq '# AURORA_SHIELD_BEGIN' /system/etc/hosts /data/adb/modules/hosts_guard/system/etc/hosts /data/adb/modules/hosts/system/etc/hosts 2>/dev/null && echo 1 || echo 0); " +
                "echo XTS=$(iptables -m string --help >/dev/null 2>&1 && echo YES || echo NO); " +
                "if [ -d /data/adb ]; then " +
                "  echo TMPSTALE=$(ls -d /data/local/tmp/*.log /data/local/tmp/*.tmp /data/local/tmp/hudrun_old /data/local/tmp/sock /data/local/tmp/run_* /data/local/tmp/libhud_shield.so /data/local/tmp/aurora_shield* /data/local/tmp/aurora_offsets* /data/local/tmp/aurora_guest_bak* /data/local/tmp/aurora_loginid_bak* /data/local/tmp/frida-server* /data/local/tmp/re.frida.server* /data/local/tmp/MobileDumper* /data/local/tmp/module_*.apk /data/local/tmp/eplus-*.apk 2>/dev/null | wc -l); " +
                "else " +
                "  echo TMPSTALE=$(ls -d /data/local/tmp/*.log /data/local/tmp/*.tmp /data/local/tmp/hudrun_old /data/local/tmp/sock /data/local/tmp/run_* /data/local/tmp/libhud_shield.so /data/local/tmp/aurora_shield* /data/local/tmp/aurora_offsets* /data/local/tmp/frida-server* /data/local/tmp/re.frida.server* /data/local/tmp/MobileDumper* /data/local/tmp/module_*.apk /data/local/tmp/eplus-*.apk 2>/dev/null | wc -l); " +
                "fi; " +
                "if command -v magisk >/dev/null 2>&1; then " +
                "  DENY=$(magisk --denylist ls 2>/dev/null | grep -F -c " + safe + "); " +
                "  echo ROOT_TYPE=MAGISK:$DENY; " +
                "elif [ -d /data/adb/ksu ]; then " +
                "  SUSFS=$(/data/adb/ksu/bin/ksud susfs support 2>/dev/null | head -n 1); " +
                "  ALLOW=$(strings /data/adb/ksu/.allowlist 2>/dev/null | grep -F -c " + safe + "); " +
                "  echo ROOT_TYPE=KSU:${SUSFS:-NONE}:$ALLOW; " +
                "else echo ROOT_TYPE=OTHER; fi; " +
                "HMA_STAT=$(grep -q '\"workMode\"' /data/misc/hide_my_applist_*/status.json 2>/dev/null && echo 1 || echo 0); " +
                "HMA_CFG=$(grep -Fq com.aurora.hud /data/misc/hide_my_applist_*/config.json 2>/dev/null && echo 1 || echo 0); " +
                "HMA_MOD=$(ls -d /data/adb/modules/hma* 2>/dev/null | head -n 1); " +
                "HMA_DIS=$([ -n \"$HMA_MOD\" ] && [ -f \"$HMA_MOD/disable\" ] && echo 1 || echo 0); " +
                "echo HMA=${HMA_STAT}:${HMA_CFG}:${HMA_DIS}; " +
                "echo DBG=$(getprop ro.debuggable 2>/dev/null || echo 0); " +
                "echo WRAP=$(getprop wrap." + safe + " 2>/dev/null); " +
                "echo ACE10012=$(iptables -L NET_FW -n 2>/dev/null | grep -F -c '150.109.0.38'); " +
                "ANO_CNT=0; for D in \"/data/user/0/" + safe + "\" \"/data/data/" + safe + "\"; do " +
                "if [ -d \"$D/files/ano_tmp\" ]; then ANO_CNT=$((ANO_CNT + $(ls -A \"$D/files/ano_tmp\" 2>/dev/null | wc -l))); fi; done; " +
                "echo ANOTMP=$ANO_CNT; " +
                // Ghost probe: the running daemon's exe link is the one field that proves the image is
                // memory-backed. A kill -0 probe instead of -e, because a memfd target never resolves.
                "GHOSTPID=$(cat '" + ctx.getFilesDir().getAbsolutePath() + "/run.pid' 2>/dev/null); " +
                "if [ -n \"$GHOSTPID\" ] && kill -0 \"$GHOSTPID\" 2>/dev/null; then " +
                "echo GHOSTEXE=$(readlink /proc/$GHOSTPID/exe 2>/dev/null); " +
                "else echo GHOSTEXE=NONE; fi; ";
        String raw = runSu(script);

        String selinux = "Unknown", adb = "0", pdns = "off", iptVer = "", ipt = "0", ipt6 = "0", natDns = "0", hostsSink = "0", xts = "NO", tmpStale = "0", rootType = "OTHER", hmaRaw = "", dbgProp = "0", wrap = "", ace10012 = "0", anoTmp = "0", ghostExe = "NONE";
        for (String l : raw.split("\n")) {
            if (l.startsWith("SELINUX=")) selinux = l.substring(8).trim();
            else if (l.startsWith("ADB=")) adb = l.substring(4).trim();
            else if (l.startsWith("PDNS=")) pdns = l.substring(5).trim();
            else if (l.startsWith("IPTVER=")) iptVer = l.substring(7).trim();
            else if (l.startsWith("IPT=")) ipt = l.substring(4).trim();
            else if (l.startsWith("IPT6=")) ipt6 = l.substring(5).trim();
            else if (l.startsWith("NATDNS=")) natDns = l.substring(7).trim();
            else if (l.startsWith("HOSTSSINK=")) hostsSink = l.substring(10).trim();
            else if (l.startsWith("XTS=")) xts = l.substring(4).trim();
            else if (l.startsWith("TMPSTALE=")) tmpStale = l.substring(9).trim();
            else if (l.startsWith("ROOT_TYPE=")) rootType = l.substring(10).trim();
            else if (l.startsWith("HMA=")) hmaRaw = l.substring(4).trim();
            else if (l.startsWith("DBG=")) dbgProp = l.substring(4).trim();
            else if (l.startsWith("WRAP=")) wrap = l.substring(5).trim();
            else if (l.startsWith("ACE10012=")) ace10012 = l.substring(9).trim();
            else if (l.startsWith("ANOTMP=")) anoTmp = l.substring(7).trim();
            else if (l.startsWith("GHOSTEXE=")) ghostExe = l.substring(9).trim();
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
            rows.add(new HealthRow("Package Visibility (HMA)", "ADD AURORA TO HMA", 2));
        } else {
            rows.add(new HealthRow("Package Visibility (HMA)", hmaDisabled ? "DISABLED" : "NOT INSTALLED", 2));
        }
        boolean iptOk = false;
        try { iptOk = Integer.parseInt(ipt.trim()) > 0; } catch (NumberFormatException ignored) {}
        boolean ipt6Ok = false;
        try { ipt6Ok = Integer.parseInt(ipt6.trim()) > 0; } catch (NumberFormatException ignored) {}
        boolean natDnsOk = false;
        try { natDnsOk = Integer.parseInt(natDns.trim()) > 0; } catch (NumberFormatException ignored) {}
        boolean hostsOk = RootIptablesFirewall.hostsSinkholeActive || "1".equals(hostsSink);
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
                hostsOk ? "ACTIVE" : "STANDBY",
                hostsOk ? 1 : 0));
        boolean dbgDirty = "1".equals(dbgProp);
        rows.add(new HealthRow("ro.debuggable Property", dbgDirty ? "1 (WARN)" : "0 (SAFE)", dbgDirty ? 2 : 1));
        boolean wrapDirty = !wrap.isEmpty();
        rows.add(new HealthRow("Root Shield Isolation", wrapDirty ? "WRAP SET (WARN)" : "EXTERNAL-ONLY (SAFE)", wrapDirty ? 2 : 1));
        // Ghost image: memfd = the daemon's own executable never had a surviving filesystem origin.
        boolean ghostImg = ghostExe.contains("memfd:");
        boolean ghostDisk = ghostExe.contains("/run_") || ghostExe.contains("/files/");
        rows.add(new HealthRow("Ghost Image (no disk origin)",
                ghostImg ? "MEMFD (STEADY)" : (ghostDisk ? "DISK IMAGE (RELAUNCH)" : "NOT RUNNING"),
                ghostImg ? 1 : (ghostDisk ? 2 : 0)));
        boolean aceGuardOk = false;
        try { aceGuardOk = Integer.parseInt(ace10012.trim()) > 0; } catch (NumberFormatException ignored) {}
        rows.add(new HealthRow("ACE Cloud Guard (150.109.0.38)",
                aceGuardOk ? "BLOCKED (TCP:10012)" : "STANDBY",
                aceGuardOk ? 1 : 2));
        int anoCount = 0;
        try { anoCount = Integer.parseInt(anoTmp.trim()); } catch (NumberFormatException ignored) {}
        rows.add(new HealthRow("ACE MRPCS Cache (ano_tmp)",
                anoCount > 0 ? (anoCount + " CACHED (TAP CLEAN)") : "CLEAN",
                anoCount > 0 ? 2 : 1));
        boolean dnsProxyListening = RootDnsProxy.isRunning();
        boolean dnsProxyActive = dnsProxyListening && (RootIptablesFirewall.dnsNatActive || natDnsOk);
        String dnsLabel;
        int dnsState;
        if (dnsProxyActive) {
            dnsLabel = "ACTIVE (" + RootDnsProxy.LISTEN_PORT + ")";
            dnsState = 1;
        } else if (natDnsOk) {
            dnsLabel = "NAT ONLY (RE-ARM)";
            dnsState = 2;
        } else {
            dnsLabel = "STANDBY";
            dnsState = iptOk ? 2 : 0;
        }
        rows.add(new HealthRow("Local DNS Filter (nat:" + RootDnsProxy.LISTEN_PORT + ")", dnsLabel, dnsState));
        rows.add(new HealthRow("Capture Privacy (FLAG_SECURE)",
                AppConfig.hideFromCapture ? "ON" : "OFF",
                AppConfig.hideFromCapture ? 1 : 2));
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

    public static final class GuestResetResult {
        public final boolean ok;
        public final String newUuid;
        public final boolean hadBackup;
        public final boolean ssaidRotated;
        public final boolean rebootRequired;
        public final boolean lsposedMissing;
        public final String message;

        public GuestResetResult(boolean ok, String newUuid, boolean hadBackup, String message) {
            this(ok, newUuid, hadBackup, false, false, false, message);
        }

        public GuestResetResult(boolean ok, String newUuid, boolean hadBackup, boolean ssaidRotated, String message) {
            this(ok, newUuid, hadBackup, ssaidRotated, ssaidRotated, false, message);
        }

        public GuestResetResult(boolean ok, String newUuid, boolean hadBackup, boolean ssaidRotated,
                                boolean rebootRequired, String message) {
            this(ok, newUuid, hadBackup, ssaidRotated, rebootRequired, false, message);
        }

        public GuestResetResult(boolean ok, String newUuid, boolean hadBackup, boolean ssaidRotated,
                                boolean rebootRequired, boolean lsposedMissing, String message) {
            this.ok = ok;
            this.newUuid = newUuid;
            this.hadBackup = hadBackup;
            this.ssaidRotated = ssaidRotated;
            this.rebootRequired = rebootRequired;
            this.lsposedMissing = lsposedMissing;
            this.message = message;
        }
    }

    /**
     * Cleanly reboots the device via root so Android's SettingsProvider reloads settings_ssaid.xml.
     */
    public static void rebootDevice() {
        runSu("sync; svc power reboot 2>/dev/null || reboot");
    }

    private static String randomHex(int chars) {
        final char[] hex = "0123456789abcdef".toCharArray();
        SecureRandom rng = new SecureRandom();
        char[] out = new char[chars];
        for (int i = 0; i < chars; i++) {
            out[i] = hex[rng.nextInt(hex.length)];
        }
        return new String(out);
    }

    private static String sha256Hex(String input, String fallback) {
        try {
            byte[] b = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            final char[] hex = "0123456789abcdef".toCharArray();
            char[] out = new char[b.length * 2];
            for (int i = 0; i < b.length; i++) {
                int v = b[i] & 0xFF;
                out[i * 2] = hex[v >>> 4];
                out[i * 2 + 1] = hex[v & 0x0F];
            }
            return new String(out);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public static boolean hasGuestBackup(String pkg) {
        String safe = sanitizePkg(pkg);
        if (safe.isEmpty()) return false;
        String out = runSu(
                "if [ -s '/data/adb/.gbak_" + safe + "/device_id.xml' ] || " +
                "[ -s '/data/local/tmp/aurora_guest_bak_" + safe + "/device_id.xml' ] || " +
                "[ -s '/data/local/tmp/aurora_guest_bak_" + safe + ".xml' ]; then echo YES; else echo NO; fi");
        return out.contains("YES");
    }

    /**
     * Resets the PUBG Mobile guest session for the selected package without deleting OBB/Paks:
     * force-stops all game processes, auto-enables/auto-scopes Aurora's Xposed hook via
     * /data/adb/lspd/cli (Vector/LSPosed) when available, snapshots the previous guest identity,
     * clears SDK/login caches, applies a fresh SSAID via .hud_ssaid (instant, zero reboot) or
     * removes the target user's settings_ssaid.xml for regeneration on boot, snapshots and
     * restores the installed arm64 libs around the reset launch cycle, and writes a fresh
     * device_id.xml owned by the target app UID with SELinux context restored.
     */
    public static GuestResetResult resetGuestAccount(String pkg) {
        return resetGuestAccount(pkg, null);
    }

    public static GuestResetResult resetGuestAccount(String pkg, GuestResetProgressListener listener) {
        String safe = sanitizePkg(pkg);
        if (safe.isEmpty()) {
            return new GuestResetResult(false, "", false, "No target game package selected.");
        }

        final String newRandom = randomHex(16);
        final String newInstall = randomHex(16);
        final String newUuid = UUID.randomUUID().toString().toLowerCase(Locale.US);
        final String newSsaid = randomHex(16);
        final String newUgId = sha256Hex(newSsaid + ":hud_xid", randomHex(64));
        final String newDeviceTag = randomHex(32);
        final String newGameDeviceId = newSsaid;

        StringBuilder script = new StringBuilder();
        script.append("echo 'SG_STEP|8|Preparing environment...'; ");
        appendPackageDataDirDiscovery(script, safe);
        script.append("if [ -d /data/adb ]; then BAK_DIR=\"/data/adb/.gbak_$PKG\"; ")
              .append("else BAK_DIR=\"/data/local/tmp/aurora_guest_bak_$PKG\"; fi; ");
        // Some installers do not create the CE data dir until the game runs once.
        script.append("if [ -z \"$DATA_DIR\" ] || [ ! -d \"$DATA_DIR\" ]; then ");
        script.append("echo 'SG_STEP|9|Starting game once to initialize data...'; ");
        script.append("for U in $(ls /data/user 2>/dev/null); do ");
        script.append("if pm list packages --user \"$U\" 2>/dev/null | grep -qx \"package:$PKG\"; then TARGET_USER=\"$U\"; break; fi; ");
        script.append("done; ");
        script.append("am start --user \"$TARGET_USER\" -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p \"$PKG\" >/dev/null 2>&1 || true; ");
        script.append("sleep 3; ");
        appendPackageDataDirDiscovery(script, safe);
        script.append("fi; ");
        script.append("if [ -z \"$DATA_DIR\" ] || [ ! -d \"$DATA_DIR\" ]; then echo SG_GUEST_ERR_NODIR; exit 0; fi; ");
        script.append("am force-stop --user \"$TARGET_USER\" \"$PKG\" >/dev/null 2>&1 || true; ");
        script.append("pkill -f \"^$PKG\" >/dev/null 2>&1 || true; ");
        script.append("sleep 0.3 2>/dev/null || sleep 1; ");
        script.append("UID_GID=$(stat -c '%u:%g' \"$DATA_DIR\" 2>/dev/null); ");
        script.append("[ -n \"$UID_GID\" ] || UID_GID=$(ls -nd \"$DATA_DIR\" 2>/dev/null | awk '{print $3\":\"$4}'); ");

        // Auto-detect & auto-enable/auto-scope Vector / LSPosed module before cache wipe
        script.append("XP_ACTIVE=0; XP_INSTALLED=0; XP_AUTO_ENABLED=0; XP_DB_SCOPED=0; XP_CLI_DOWN=0; ");
        script.append("for XMOD in /data/adb/modules/*lsposed* /data/adb/modules/*vector* /data/adb/modules/zygisk_vector /data/adb/modules/zygisk_lsposed /data/adb/modules/riru_lsposed; do ");
        script.append("if [ -d \"$XMOD\" ] && [ ! -f \"$XMOD/remove\" ]; then XP_INSTALLED=1; ");
        script.append("if [ -f \"$XMOD/disable\" ]; then rm -f \"$XMOD/disable\" 2>/dev/null && XP_AUTO_ENABLED=1; fi; ");
        script.append("fi; done; ");
        script.append("if [ -d /data/adb/lspd ]; then XP_INSTALLED=1; fi; ");
        script.append("if [ -x /data/adb/lspd/cli ]; then ");
        script.append("CLI_ERR=$(/data/adb/lspd/cli modules enable com.aurora.hud 2>&1 || true); ");
        script.append("if echo \"$CLI_ERR\" | grep -Eiq 'Connection refused|Socket Failure|No such file'; then XP_CLI_DOWN=1; else ");
        script.append("/data/adb/lspd/cli scope add com.aurora.hud \"$PKG/$TARGET_USER\" >/dev/null 2>&1 || true; ");
        script.append("MOD_OUT=$(/data/adb/lspd/cli --json modules ls 2>/dev/null | tr -d ' \\n\\r\\t'); ");
        script.append("if echo \"$MOD_OUT\" | grep -Fq 'com.aurora.hud' && ")
              .append("echo \"$MOD_OUT\" | grep -Eiq '\"STATUS\":\"enabled\"|\"enabled\":true' && ")
              .append("/data/adb/lspd/cli scope ls com.aurora.hud 2>/dev/null | grep -Fq \"$PKG\"; then XP_ACTIVE=1; fi; ");
        script.append("fi; fi; ");
        // Standard LSPosed SQLite fallback when /data/adb/lspd/cli is absent or daemon is stopped
        script.append("if [ \"$XP_ACTIVE\" -eq 0 ] && [ -f /data/adb/lspd/config/modules_config.db ]; then ");
        script.append("SQLBIN=''; for SB in sqlite3 /system/bin/sqlite3 /system/xbin/sqlite3 /data/adb/ksu/bin/sqlite3 /data/adb/ap/bin/sqlite3 /data/adb/magisk/sqlite3; do ");
        script.append("if command -v \"$SB\" >/dev/null 2>&1 || [ -x \"$SB\" ]; then SQLBIN=\"$SB\"; break; fi; done; ");
        script.append("if [ -n \"$SQLBIN\" ]; then ");
        script.append("\"$SQLBIN\" /data/adb/lspd/config/modules_config.db \"UPDATE modules SET enabled=1 WHERE module_pkg_name='com.aurora.hud';\" >/dev/null 2>&1 || true; ");
        script.append("MID=$(\"$SQLBIN\" /data/adb/lspd/config/modules_config.db \"SELECT mid FROM modules WHERE module_pkg_name='com.aurora.hud' LIMIT 1;\" 2>/dev/null); ");
        script.append("if [ -n \"$MID\" ]; then \"$SQLBIN\" /data/adb/lspd/config/modules_config.db \"INSERT OR IGNORE INTO scope (mid, app_pkg_name, user_id) VALUES ($MID, '$PKG', $TARGET_USER);\" >/dev/null 2>&1 && XP_DB_SCOPED=1; fi; ");
        script.append("fi; ");
        script.append("fi; ");
        script.append("if [ \"$XP_ACTIVE\" -eq 0 ] && [ \"$XP_AUTO_ENABLED\" -eq 0 ] && [ \"$XP_CLI_DOWN\" -eq 0 ] && [ -f \"$DATA_DIR/cache/.hud_xp_ready\" ]; then XP_ACTIVE=1; fi; ");

        // Snapshot previous guest session (reverse path)
        script.append("echo 'SG_STEP|18|Saving guest snapshot...'; ");
        script.append("SSAID_FILE=\"/data/system/users/$TARGET_USER/settings_ssaid.xml\"; ");
        script.append("HAD_BAK=0; ");
        script.append("if [ -s \"$DATA_DIR/shared_prefs/device_id.xml\" ]; then ");
        script.append("rm -rf \"$BAK_DIR\" 2>/dev/null || true; ");
        script.append("mkdir -p \"$BAK_DIR/shared_prefs\" \"$BAK_DIR/databases\" 2>/dev/null || true; ");
        script.append("chmod 700 \"$BAK_DIR\" 2>/dev/null || true; ");
        script.append("cp -f \"$DATA_DIR/shared_prefs/device_id.xml\" \"$BAK_DIR/device_id.xml\" 2>/dev/null && HAD_BAK=1; ");
        script.append("for f in \"$DATA_DIR/shared_prefs/\"*.xml; do [ -f \"$f\" ] && cp -f \"$f\" \"$BAK_DIR/shared_prefs/\" 2>/dev/null || true; done; ");
        script.append("for f in \"$DATA_DIR/databases/\"*; do [ -f \"$f\" ] && cp -f \"$f\" \"$BAK_DIR/databases/\" 2>/dev/null || true; done; ");
        script.append("if [ -s \"$DATA_DIR/files/login-identifier.txt\" ]; then cp -f \"$DATA_DIR/files/login-identifier.txt\" \"$BAK_DIR/login-identifier.txt\" 2>/dev/null || true; ");
        script.append("elif [ -s \"$EXT_BASE/files/login-identifier.txt\" ]; then cp -f \"$EXT_BASE/files/login-identifier.txt\" \"$BAK_DIR/login-identifier.txt\" 2>/dev/null || true; ");
        script.append("elif [ -s \"/storage/emulated/$TARGET_USER/Android/data/$PKG/files/login-identifier.txt\" ]; then cp -f \"/storage/emulated/$TARGET_USER/Android/data/$PKG/files/login-identifier.txt\" \"$BAK_DIR/login-identifier.txt\" 2>/dev/null || true; fi; ");
        script.append("chmod 700 \"$BAK_DIR\" \"$BAK_DIR/shared_prefs\" \"$BAK_DIR/databases\" 2>/dev/null || true; ");
        script.append("for f in \"$BAK_DIR/device_id.xml\" \"$BAK_DIR/login-identifier.txt\" \"$BAK_DIR/shared_prefs/\"* \"$BAK_DIR/databases/\"*; do [ -f \"$f\" ] && chmod 600 \"$f\" 2>/dev/null || true; done; ");
        script.append("if [ -d /data/adb ] && [ \"$HAD_BAK\" -eq 1 ]; then rm -rf \"/data/local/tmp/aurora_guest_bak_$PKG\" \"/data/local/tmp/aurora_guest_bak_$PKG.xml\" \"/data/local/tmp/aurora_loginid_bak_$PKG.txt\" 2>/dev/null || true; fi; ");
        script.append("fi; ");

        // GuestResetSH sequence: snapshot the installed arm64 libs, remove them during the reset
        // launch cycle, then restore them before exit. The EXIT trap restores libs/timezone on failure.
        script.append("echo 'SG_STEP|24|Backing up game libraries...'; ");
        script.append("mkdir -p \"$BAK_DIR\" 2>/dev/null || true; chmod 700 \"$BAK_DIR\" 2>/dev/null || true; ");
        script.append("ORIG_TZ=$(getprop persist.sys.timezone 2>/dev/null); ");
        script.append("LIB_DIR=$(find /data/app /mnt/expand/*/app -type d -path \"*/$PKG-*/lib/arm64\" 2>/dev/null | head -n 1); ");
        script.append("LIB_BAK=0; ");
        script.append("if [ -n \"$LIB_DIR\" ] && [ -d \"$LIB_DIR\" ]; then ");
        script.append("  rm -f \"$BAK_DIR/arm64.tar\" 2>/dev/null || true; ");
        script.append("  if tar -cpf \"$BAK_DIR/arm64.tar\" -C \"$(dirname \"$LIB_DIR\")\" arm64 >/dev/null 2>&1 && [ -s \"$BAK_DIR/arm64.tar\" ]; then LIB_BAK=1; chmod 600 \"$BAK_DIR/arm64.tar\" 2>/dev/null || true; fi; ");
        script.append("fi; ");
        script.append("IPT_OUT=0; IPT_IN=0; ");
        script.append("if [ \"$XP_ACTIVE\" -eq 0 ] && command -v iptables >/dev/null 2>&1; then ");
        script.append("  if ! iptables -C OUTPUT -d cloud.vmp.onezapp.com -j REJECT >/dev/null 2>&1; then iptables -I OUTPUT -d cloud.vmp.onezapp.com -j REJECT >/dev/null 2>&1 && IPT_OUT=1 || true; fi; ");
        script.append("  if ! iptables -C INPUT -s cloud.vmp.onezapp.com -j REJECT >/dev/null 2>&1; then iptables -I INPUT -s cloud.vmp.onezapp.com -j REJECT >/dev/null 2>&1 && IPT_IN=1 || true; fi; ");
        script.append("fi; ");
        script.append("restore_arm64_lib() { ");
        script.append("  if [ \"$LIB_BAK\" -eq 1 ] && [ -s \"$BAK_DIR/arm64.tar\" ] && [ -n \"$LIB_DIR\" ]; then ");
        script.append("    L_PARENT=$(dirname \"$LIB_DIR\"); mkdir -p \"$L_PARENT\" 2>/dev/null || true; ");
        script.append("    rm -rf \"$LIB_DIR\" 2>/dev/null || true; ");
        script.append("    tar -xpf \"$BAK_DIR/arm64.tar\" -C \"$L_PARENT\" >/dev/null 2>&1 || true; ");
        script.append("    restorecon -R \"$LIB_DIR\" >/dev/null 2>&1 || true; ");
        script.append("  fi; ");
        script.append("}; ");
        script.append("restore_tz() { if [ -n \"$ORIG_TZ\" ]; then setprop persist.sys.timezone \"$ORIG_TZ\" >/dev/null 2>&1 || true; fi; }; ");
        script.append("restore_ipt() { ");
        script.append("  if [ \"$IPT_OUT\" -eq 1 ]; then iptables -D OUTPUT -d cloud.vmp.onezapp.com -j REJECT >/dev/null 2>&1 || true; fi; ");
        script.append("  if [ \"$IPT_IN\" -eq 1 ]; then iptables -D INPUT -s cloud.vmp.onezapp.com -j REJECT >/dev/null 2>&1 || true; fi; ");
        script.append("}; ");
        script.append("trap 'restore_arm64_lib; restore_tz; restore_ipt' EXIT; ");
        script.append("if [ -n \"$ORIG_TZ\" ]; then setprop persist.sys.timezone Asia/Hong_Kong >/dev/null 2>&1 || true; fi; ");

        // Clear all SDK SharedPreferences, SQLite DBs, no_backup, caches, CrashSight/WebView, internal files/ (incl. dotfiles),
        // and external TGPA/, Intermediate/, SaveGames/*, MMKV/*, LightData/*, Gamelet/*, Pandora/*, file_cnf/* while preserving Paks/, Config/, and obb/
        script.append("echo 'SG_STEP|32|Clearing SDK & session caches...'; ");
        script.append("rm -rf \"$DATA_DIR/shared_prefs\" \"$DE_DIR/shared_prefs\" 2>/dev/null || true; ");
        script.append("mkdir -p \"$DATA_DIR/shared_prefs\" 2>/dev/null || true; ");
        script.append("rm -rf \"$DATA_DIR/databases\" \"$DATA_DIR/no_backup\" 2>/dev/null || true; ");
        script.append("rm -rf \"$DATA_DIR/cache/\"* \"$DATA_DIR/code_cache/\"* ")
              .append("\"$DATA_DIR/app_bugly/\"* \"$DATA_DIR/app_crashSight/\"* \"$DATA_DIR/app_crashrecord/\"* ")
              .append("\"$DATA_DIR/app_flutter/\"* ")
              .append("\"$DATA_DIR/app_webview/\"* \"$DATA_DIR/app_webview_\"*/* ")
              .append("2>/dev/null || true; ");
        script.append("rm -rf \"$DATA_DIR/files\" 2>/dev/null || true; ");

        script.append("for EXT_DIR in \"$EXT_BASE\" \"/storage/emulated/$TARGET_USER/Android/data/$PKG\"; do ")
              .append("[ -d \"$EXT_DIR\" ] || continue; ")
              .append("rm -rf ")
              .append("\"$EXT_DIR/files/login-identifier.txt\" ")
              .append("\"$EXT_DIR/files/file_cnf/\"* ")
              .append("\"$EXT_DIR/files/log/\"* ")
              .append("\"$EXT_DIR/files/centauri_log/\"* ")
              .append("\"$EXT_DIR/files/\".[!.]* \"$EXT_DIR/files/\"..?* ")
              .append("\"$EXT_DIR/files/TGPA\" ")
              .append("\"$EXT_DIR/files/iMSDK\" ")
              .append("\"$EXT_DIR/files/conch\" ")
              .append("\"$EXT_DIR/files/ProgramBinaryCache\" ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/Intermediate\" ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Intermediate\" ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/TGPA\" ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/ODPakData.txt\" ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/SaveGames/loginInfoFile.json\" ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/SaveGames/\"* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/SaveGames/\".[!.]* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/SaveGames/\"..?* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/MMKV/\"* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/LightData/\"* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Gamelet/\"* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Pandora/\"* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/FeatureFlags/\"* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/RoleInfo/\"* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Logs/\"* ")
              .append("\"$EXT_DIR/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Crashes/\"* ")
              .append("\"$EXT_DIR/cache/\"* ")
              .append("2>/dev/null || true; ")
              .append("done; ");
        script.append("rm -rf \"$MEDIA_ROOT/.backups/$PKG\" \"/storage/emulated/$TARGET_USER/.backups/$PKG\" 2>/dev/null || true; ");

        // SSAID rotation: Vector/LSPosed .hud_ssaid (instant, zero reboot) -> delete settings_ssaid.xml
        // so Android regenerates it on boot. pm uninstall + reinstall is intentionally omitted because
        // Android 8+ derives SSAID deterministically from userKey + package + signing certificate.
        script.append("SSAID_OK=0; SSAID_MODE='NONE'; ");
        script.append("if [ \"$XP_ACTIVE\" -eq 1 ] || [ \"$XP_INSTALLED\" -eq 1 ]; then ");
        script.append("echo 'SG_STEP|70|Applying virtual device profile...'; ");
        script.append("mkdir -p \"$DATA_DIR/shared_prefs\" 2>/dev/null || true; ");
        script.append("printf '%s\\n' '").append(newSsaid).append("' > \"$DATA_DIR/shared_prefs/.hud_ssaid\"; ");
        script.append("if [ -n \"$UID_GID\" ]; then chown \"$UID_GID\" \"$DATA_DIR/shared_prefs\" \"$DATA_DIR/shared_prefs/.hud_ssaid\" 2>/dev/null || true; fi; ");
        script.append("chmod 771 \"$DATA_DIR/shared_prefs\" 2>/dev/null || true; ");
        script.append("chmod 600 \"$DATA_DIR/shared_prefs/.hud_ssaid\" 2>/dev/null || true; ");
        script.append("restorecon -RF \"$DATA_DIR/shared_prefs\" >/dev/null 2>&1 || true; ");
        script.append("if [ \"$XP_ACTIVE\" -eq 1 ] && grep -Fq '").append(newSsaid).append("' \"$DATA_DIR/shared_prefs/.hud_ssaid\" 2>/dev/null; then SSAID_OK=1; SSAID_MODE='XPOSED'; fi; ");
        script.append("fi; ");

        // Fallback from GuestResetSH: back up and remove settings_ssaid.xml. Android regenerates
        // the SSAID on the next boot; the in-place ABX rewrite is unreliable on Android 10+.
        script.append("if [ \"$SSAID_OK\" -eq 0 ] && [ -f \"$SSAID_FILE\" ]; then ");
        script.append("echo 'SG_STEP|70|Resetting system device profile...'; ");
        script.append("mkdir -p \"$BAK_DIR\" 2>/dev/null || true; ");
        script.append("cp -f \"$SSAID_FILE\" \"$BAK_DIR/settings_ssaid.xml\" 2>/dev/null && chmod 600 \"$BAK_DIR/settings_ssaid.xml\" 2>/dev/null || true; ");
        script.append("rm -f \"$SSAID_FILE\" 2>/dev/null || true; ");
        script.append("if [ ! -e \"$SSAID_FILE\" ]; then SSAID_OK=1; SSAID_MODE='DELETE_REBOOT'; fi; ");
        script.append("fi; ");

        script.append("echo 'SG_STEP|95|Writing fresh guest identity...'; ");
        script.append("mkdir -p \"$DATA_DIR/shared_prefs\" 2>/dev/null || true; ");
        script.append("printf \"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\\n<map>\\n")
              .append("    <string name=\\\"random\\\">%s</string>\\n")
              .append("    <string name=\\\"install\\\">%s</string>\\n")
              .append("    <string name=\\\"ugId\\\">%s</string>\\n")
              .append("    <string name=\\\"uuid\\\">%s</string>\\n")
              .append("    <string name=\\\"gameDeviceId\\\">%s</string>\\n")
              .append("</map>\\n\" '")
              .append(newRandom).append("' '")
              .append(newInstall).append("' '")
              .append(newUgId).append("' '")
              .append(newUuid).append("' '")
              .append(newGameDeviceId)
              .append("' > \"$DATA_DIR/shared_prefs/device_id.xml\"; ");
        script.append("printf \"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\\n<map>\\n")
              .append("    <string name=\\\"XID\\\">%s</string>\\n")
              .append("    <string name=\\\"XIDV8\\\">%s</string>\\n")
              .append("    <string name=\\\"DeviceTag\\\">%s</string>\\n")
              .append("</map>\\n\" '").append(newUgId).append("' '").append(newUgId).append("' '").append(newDeviceTag)
              .append("' > \"$DATA_DIR/shared_prefs/tgpa.xml\"; ");
        script.append("if [ -n \"$UID_GID\" ]; then chown \"$UID_GID\" \"$DATA_DIR/shared_prefs\" \"$DATA_DIR/shared_prefs/device_id.xml\" \"$DATA_DIR/shared_prefs/tgpa.xml\" 2>/dev/null || true; fi; ");
        script.append("chmod 771 \"$DATA_DIR/shared_prefs\" 2>/dev/null || true; ");
        script.append("chmod 660 \"$DATA_DIR/shared_prefs/device_id.xml\" \"$DATA_DIR/shared_prefs/tgpa.xml\" 2>/dev/null || true; ");
        script.append("restorecon -RF \"$DATA_DIR/shared_prefs\" >/dev/null 2>&1 || true; ");
        script.append("if grep -Fq '").append(newUuid).append("' \"$DATA_DIR/shared_prefs/device_id.xml\" 2>/dev/null && ")
              .append("grep -Fq '").append(newUgId).append("' \"$DATA_DIR/shared_prefs/tgpa.xml\" 2>/dev/null; then ");
        script.append("echo 'SG_STEP|97|Refreshing game session...'; ");
        script.append("if [ \"$LIB_BAK\" -eq 1 ]; then rm -rf \"$LIB_DIR\" 2>/dev/null || true; fi; ");
        script.append("for i in 1 2 3; do monkey --user \"$TARGET_USER\" -p \"$PKG\" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || am start --user \"$TARGET_USER\" -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p \"$PKG\" >/dev/null 2>&1 || true; sleep 2; am force-stop --user \"$TARGET_USER\" \"$PKG\" >/dev/null 2>&1 || true; done; ");
        script.append("echo 'SG_STEP|99|Restoring game libraries...'; ");
        script.append("restore_arm64_lib; restore_tz; restore_ipt; trap - 0 2>/dev/null || true; ");
        script.append("echo 'SG_STEP|100|Guest reset complete.'; ");
        script.append("echo \"SG_GUEST_OK|BAK=$HAD_BAK|SSAID=$SSAID_OK|MODE=$SSAID_MODE|XPINST=$XP_INSTALLED|XPAUTO=$XP_AUTO_ENABLED|XPDB=$XP_DB_SCOPED|XPDOWN=$XP_CLI_DOWN\"; else echo SG_GUEST_ERR_WRITE; fi");

        String out = runSu(script.toString(), listener);
        if (out.contains("SG_GUEST_OK")) {
            boolean hadBak = out.contains("BAK=1");
            boolean ssaidRotated = out.contains("SSAID=1");
            boolean isXposed = out.contains("MODE=XPOSED");
            boolean xpInstalled = out.contains("XPINST=1");
            boolean xpAutoEnabled = out.contains("XPAUTO=1");
            boolean xpDbScoped = out.contains("XPDB=1");
            boolean xpCliDown = out.contains("XPDOWN=1");
            boolean ssaidDeleted = out.contains("MODE=DELETE_REBOOT");
            boolean offerReboot = !isXposed;
            boolean lsposedMissing = !xpInstalled;
            StringBuilder msg = new StringBuilder();
            msg.append("Guest session reset for ").append(safe).append(".\n\n")
               .append("New Device UUID:\n").append(newUuid);
            if (isXposed) {
                msg.append("\n\nNew SSAID:\n").append(newSsaid);
                msg.append("\n\nLSPosed / Vector auto-linked & instant ID rotation active — no reboot required. OBB, Paks & Config were preserved.");
            } else if (xpAutoEnabled || xpCliDown) {
                msg.append("\n\nFresh TGPA XID & guest profile written.");
                msg.append("\n\nIMPORTANT: LSPosed / Vector is installed on this device, but its service is not running yet. The system device profile was removed for regeneration. Tap REBOOT NOW once, then open PUBG and tap Guest.");
            } else if (lsposedMissing) {
                msg.append("\n\nFresh TGPA XID & guest profile written. The system device profile was removed for regeneration. Tap REBOOT NOW before opening PUBG, and keep Aurora Shield ON so TGPA does not restore your hardware XID.");
                msg.append("\n\nRECOMMENDATION: No LSPosed / Vector module was detected on this device. For guaranteed zero-reboot Guest Reset across Global & FLASH, install LSPosed (JingMatrix) in Magisk / KernelSU — Aurora will auto-enable and auto-scope it on your next reset.");
            } else if (xpDbScoped) {
                msg.append("\n\nAurora auto-enabled & auto-scoped itself in LSPosed for ").append(safe).append(". The system device profile was removed for regeneration; tap REBOOT NOW, then open PUBG and tap Guest.");
            } else {
                msg.append("\n\nFresh TGPA XID & guest profile written. The system device profile was removed for regeneration; tap REBOOT NOW before opening PUBG.");
            }
            if (ssaidDeleted) {
                msg.append("\n\nSSAID will regenerate on the next boot.");
            }
            return new GuestResetResult(true, newUuid, hadBak, ssaidRotated, offerReboot, lsposedMissing, msg.toString());
        }
        if (out.contains("SG_GUEST_ERR_NODIR")) {
            return new GuestResetResult(false, "", false,
                    "App data directory for " + safe + " was not found. Launch PUBG once first.");
        }
        if (out.contains("SG_GUEST_ERR_WRITE")) {
            return new GuestResetResult(false, "", false,
                    "Failed to write new device_id.xml for " + safe + ". Check root permissions.");
        }
        return new GuestResetResult(false, "", false,
                "Guest reset requires root (su) permission.");
    }

    /**
     * Reverse path: restores the previously backed-up guest snapshot (device_id.xml,
     * shared_prefs, iMSDK/GCloud databases, login-identifier.txt, and settings_ssaid.xml) for pkg.
     */
    public static GuestResetResult restoreLastGuestAccount(String pkg) {
        String safe = sanitizePkg(pkg);
        if (safe.isEmpty()) {
            return new GuestResetResult(false, "", false, "No target game package selected.");
        }
        String adbBakDir = "/data/adb/.gbak_" + safe;
        String tmpBakDir = "/data/local/tmp/aurora_guest_bak_" + safe;
        String legacyBakXml = "/data/local/tmp/aurora_guest_bak_" + safe + ".xml";
        String legacyBakLoginId = "/data/local/tmp/aurora_loginid_bak_" + safe + ".txt";

        StringBuilder script = new StringBuilder();
        appendPackageDataDirDiscovery(script, safe);
        script.append("ADB_BAK='").append(adbBakDir).append("'; ");
        script.append("TMP_BAK='").append(tmpBakDir).append("'; ");
        script.append("LEGACY_XML='").append(legacyBakXml).append("'; ");
        script.append("LEGACY_LID='").append(legacyBakLoginId).append("'; ");
        script.append("if [ -z \"$DATA_DIR\" ] || [ ! -d \"$DATA_DIR\" ]; then echo SG_RESTORE_NODIR; exit 0; fi; ");
        script.append("BAK_DIR=''; ");
        script.append("if [ -s \"$ADB_BAK/device_id.xml\" ]; then BAK_DIR=\"$ADB_BAK\"; ");
        script.append("elif [ -s \"$TMP_BAK/device_id.xml\" ]; then BAK_DIR=\"$TMP_BAK\"; fi; ");
        script.append("if [ -z \"$BAK_DIR\" ] && [ ! -s \"$LEGACY_XML\" ]; then echo SG_RESTORE_NOBAK; exit 0; fi; ");
        script.append("am force-stop --user \"$TARGET_USER\" \"$PKG\" >/dev/null 2>&1 || true; ");
        script.append("pkill -f \"^$PKG\" >/dev/null 2>&1 || true; ");
        script.append("sleep 0.3 2>/dev/null || sleep 1; ");
        script.append("UID_GID=$(stat -c '%u:%g' \"$DATA_DIR\" 2>/dev/null); ");
        script.append("[ -n \"$UID_GID\" ] || UID_GID=$(ls -nd \"$DATA_DIR\" 2>/dev/null | awk '{print $3\":\"$4}'); ");
        script.append("mkdir -p \"$DATA_DIR/shared_prefs\" \"$DATA_DIR/databases\" 2>/dev/null || true; ");
        script.append("if [ -n \"$BAK_DIR\" ] && [ -s \"$BAK_DIR/arm64.tar\" ]; then ");
        script.append("LIB_DIR=$(find /data/app /mnt/expand/*/app -type d -path \"*/$PKG-*/lib/arm64\" 2>/dev/null | head -n 1); ");
        script.append("if [ -n \"$LIB_DIR\" ]; then L_PARENT=$(dirname \"$LIB_DIR\"); rm -rf \"$LIB_DIR\" 2>/dev/null || true; tar -xpf \"$BAK_DIR/arm64.tar\" -C \"$L_PARENT\" >/dev/null 2>&1 || true; restorecon -R \"$LIB_DIR\" >/dev/null 2>&1 || true; fi; ");
        script.append("fi; ");

        script.append("SSAID_RST=0; ");
        script.append("rm -f \"$DATA_DIR/shared_prefs/.hud_ssaid\" \"/data/user/$TARGET_USER/$PKG/shared_prefs/.hud_ssaid\" \"/data/data/$PKG/shared_prefs/.hud_ssaid\" 2>/dev/null || true; ");
        script.append("if [ -n \"$BAK_DIR\" ]; then ");
        script.append("rm -f \"$DATA_DIR/shared_prefs/\"*.xml 2>/dev/null || true; ");
        script.append("rm -rf \"$DATA_DIR/databases/\"* 2>/dev/null || true; ");
        script.append("for f in \"$BAK_DIR/shared_prefs/\"*.xml; do [ -f \"$f\" ] && cp -f \"$f\" \"$DATA_DIR/shared_prefs/\" 2>/dev/null || true; done; ");
        script.append("cp -f \"$BAK_DIR/device_id.xml\" \"$DATA_DIR/shared_prefs/device_id.xml\" 2>/dev/null || { echo SG_RESTORE_FAIL; exit 0; }; ");
        script.append("for f in \"$BAK_DIR/databases/\"*; do [ -f \"$f\" ] && cp -f \"$f\" \"$DATA_DIR/databases/\" 2>/dev/null || true; done; ");
        script.append("if [ -s \"$BAK_DIR/login-identifier.txt\" ]; then ");
        script.append("mkdir -p \"$DATA_DIR/files\" 2>/dev/null || true; ");
        script.append("cp -f \"$BAK_DIR/login-identifier.txt\" \"$DATA_DIR/files/login-identifier.txt\" 2>/dev/null || true; ");
        script.append("for EXT_DIR in \"$EXT_BASE\" \"/storage/emulated/$TARGET_USER/Android/data/$PKG\"; do ");
        script.append("[ -d \"$EXT_DIR\" ] || continue; mkdir -p \"$EXT_DIR/files\" 2>/dev/null || true; ");
        script.append("cp -f \"$BAK_DIR/login-identifier.txt\" \"$EXT_DIR/files/login-identifier.txt\" 2>/dev/null || true; done; ");
        script.append("fi; ");
        script.append("if [ -s \"$BAK_DIR/settings_ssaid.xml\" ]; then ");
        script.append("TMP_RST=\"/data/system/users/$TARGET_USER/.hud_ssaid_rst_$$.xml\"; ");
        script.append("if cp -f \"$BAK_DIR/settings_ssaid.xml\" \"$TMP_RST\" 2>/dev/null && mv -f \"$TMP_RST\" /data/system/users/$TARGET_USER/settings_ssaid.xml 2>/dev/null; then ");
        script.append("chown system:system /data/system/users/$TARGET_USER/settings_ssaid.xml 2>/dev/null || chown 1000:1000 /data/system/users/$TARGET_USER/settings_ssaid.xml 2>/dev/null || true; ");
        script.append("chmod 600 /data/system/users/$TARGET_USER/settings_ssaid.xml 2>/dev/null || true; ");
        script.append("restorecon /data/system/users/$TARGET_USER/settings_ssaid.xml >/dev/null 2>&1 || true; ");
        script.append("SSAID_RST=1; fi; ");
        script.append("rm -f \"$TMP_RST\" 2>/dev/null || true; ");
        script.append("fi; ");
        script.append("else ");
        script.append("cp -f \"$LEGACY_XML\" \"$DATA_DIR/shared_prefs/device_id.xml\" 2>/dev/null || { echo SG_RESTORE_FAIL; exit 0; }; ");
        script.append("if [ -s \"$LEGACY_LID\" ]; then ");
        script.append("mkdir -p \"$DATA_DIR/files\" 2>/dev/null || true; ");
        script.append("cp -f \"$LEGACY_LID\" \"$DATA_DIR/files/login-identifier.txt\" 2>/dev/null || true; ");
        script.append("for EXT_DIR in \"$EXT_BASE\" \"/storage/emulated/$TARGET_USER/Android/data/$PKG\"; do ");
        script.append("[ -d \"$EXT_DIR\" ] || continue; mkdir -p \"$EXT_DIR/files\" 2>/dev/null || true; ");
        script.append("cp -f \"$LEGACY_LID\" \"$EXT_DIR/files/login-identifier.txt\" 2>/dev/null || true; done; ");
        script.append("fi; ");
        script.append("fi; ");

        script.append("if [ -n \"$UID_GID\" ]; then ");
        script.append("chown -R \"$UID_GID\" \"$DATA_DIR/shared_prefs\" \"$DATA_DIR/databases\" 2>/dev/null || true; ");
        script.append("[ -f \"$DATA_DIR/files/login-identifier.txt\" ] && chown \"$UID_GID\" \"$DATA_DIR/files/login-identifier.txt\" 2>/dev/null || true; ");
        script.append("fi; ");
        script.append("chmod 771 \"$DATA_DIR/shared_prefs\" \"$DATA_DIR/databases\" 2>/dev/null || true; ");
        script.append("for f in \"$DATA_DIR/shared_prefs/\"*.xml \"$DATA_DIR/databases/\"*; do [ -f \"$f\" ] && chmod 660 \"$f\" 2>/dev/null || true; done; ");
        script.append("restorecon -RF \"$DATA_DIR/shared_prefs\" \"$DATA_DIR/databases\" >/dev/null 2>&1 || true; ");
        script.append("echo \"SG_RESTORE_OK|SSAID=$SSAID_RST\"");

        String out = runSu(script.toString());
        if (out.contains("SG_RESTORE_OK")) {
            boolean ssaidRestored = out.contains("SSAID=1");
            String msg = "Previous guest session snapshot restored for " + safe + ".";
            if (ssaidRestored) {
                msg += "\n\nIMPORTANT: Original SSAID was restored — reboot the device BEFORE opening PUBG so Android loads it.";
            }
            return new GuestResetResult(true, "", true, ssaidRestored, msg);
        }
        if (out.contains("SG_RESTORE_NOBAK")) {
            return new GuestResetResult(false, "", false,
                    "No previous guest backup found for " + safe + ".");
        }
        if (out.contains("SG_RESTORE_NODIR")) {
            return new GuestResetResult(false, "", false,
                    "App data directory for " + safe + " was not found.");
        }
        return new GuestResetResult(false, "", false,
                "Guest restore requires root (su) permission.");
    }
}
