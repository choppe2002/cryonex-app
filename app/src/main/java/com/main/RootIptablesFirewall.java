package com.main;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Kernel-level Root Multi-Layer Shield (iptables / ip6tables + Hosts Sinkhole + Netd Watchdog):
 *  - Layer 3: IPv4 / IPv6 IP & CIDR blocklist
 *  - Layer 4: Per-UID TCP (tcp-reset) & UDP (DROP) port rules
 *  - Layer 6: TLS SNI string-match filter (xt_string on TCP/443 when kernel supports it)
 *  - Layer 7: DNS UDP/53 string-match + writable hosts sinkhole for blocked telemetry domains
 *  - Watchdog: Automatically re-applies CRYONEX_FW if Android netd flushes rules on WiFi <-> 4G+ switch
 */
public final class RootIptablesFirewall {
    private static final String CHAIN = "CRYONEX_FW";
    private static final String HOSTS_BEGIN = "# CRYONEX_SHIELD_BEGIN";
    private static final String HOSTS_END   = "# CRYONEX_SHIELD_END";

    public static final AtomicBoolean isRunning = new AtomicBoolean(false);
    public static final AtomicLong blockedPackets = new AtomicLong(0);
    public static final AtomicLong allowedPackets = new AtomicLong(0);
    public static final AtomicInteger watchdogReapplies = new AtomicInteger(0);
    public static final ConcurrentHashMap<String, Long> blockedRuleHits = new ConcurrentHashMap<>();
    public static volatile String activePackage = "";
    public static volatile int activeUid = -1;
    public static volatile String lastError = "";
    public static volatile boolean hostsSinkholeActive = false;

    private static final AtomicBoolean watchdogRunning = new AtomicBoolean(false);
    private static volatile Context watchdogCtx = null;

    private RootIptablesFirewall() {}

    public static final class ApplyResult {
        public final boolean ok;
        public final String message;
        public final int uid;

        public ApplyResult(boolean ok, String message, int uid) {
            this.ok = ok;
            this.message = message;
            this.uid = uid;
        }
    }

    public static List<String> getBlockedSummary() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Long> e : blockedRuleHits.entrySet()) {
            if (e.getValue() != null && e.getValue() > 0) {
                out.add(e.getKey() + "  (" + e.getValue() + " blocked)");
            }
        }
        return out;
    }

    private static int resolvePackageUid(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return -1;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return ai.uid;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    private static String sanitizeShellToken(String s) {
        if (s == null) return "";
        return s.replaceAll("[^a-zA-Z0-9.:/_-]", "");
    }

    private static String runSu(String script) {
        Process p = null;
        StringBuilder out = new StringBuilder();
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", script});
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            p.waitFor();
            return out.toString();
        } catch (Throwable t) {
            lastError = t.getMessage() != null ? t.getMessage() : "su exec failed";
            return "";
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String buildCleanupSnippet(String bin) {
        return "for n in $(" + bin + " -L OUTPUT --line-numbers -n 2>/dev/null | grep " + CHAIN
                + " | awk '{print $1}' | sort -rn); do "
                + bin + " -D OUTPUT \"$n\" 2>/dev/null; done; "
                + bin + " -F " + CHAIN + " 2>/dev/null; "
                + bin + " -X " + CHAIN + " 2>/dev/null; ";
    }

    private static String buildApplySnippet(String bin, int uid,
                                            List<FirewallRuleStore.PortRule> portRules,
                                            List<String> blockedIps,
                                            List<String> blockedDomains,
                                            boolean ipv6) {
        StringBuilder sb = new StringBuilder();
        sb.append(buildCleanupSnippet(bin));
        sb.append(bin).append(" -N ").append(CHAIN).append(" 2>/dev/null || ")
          .append(bin).append(" -F ").append(CHAIN).append("; ");

        // Layer 3: IP / CIDR blocklist
        if (blockedIps != null) {
            for (String rawIp : blockedIps) {
                String clean = sanitizeShellToken(rawIp);
                if (clean.isEmpty()) continue;
                boolean isV6Addr = clean.contains(":");
                if (isV6Addr != ipv6) continue;
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -d ").append(clean).append(" -j DROP 2>/dev/null || true; ");
            }
        }

        // Layer 6 (TLS SNI on TCP/443) & Layer 7 (DNS on UDP/53) via xt_string (gracefully skipped if kernel lacks xt_string)
        if (blockedDomains != null && !blockedDomains.isEmpty()) {
            int maxDomains = Math.min(blockedDomains.size(), 24);
            for (int i = 0; i < maxDomains; i++) {
                String dom = sanitizeShellToken(blockedDomains.get(i));
                if (dom.isEmpty() || dom.length() < 4) continue;
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -p tcp --dport 443 -m string --string '").append(dom)
                  .append("' --algo bm -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
                // DNS QNAME uses length-prefixed labels; match longest distinctive label
                String[] parts = dom.split("\\.");
                String label = parts.length >= 2 ? parts[parts.length - 2] : dom;
                if (label.length() >= 4 && !"qq".equals(label) && !"com".equals(label)) {
                    sb.append(bin).append(" -A ").append(CHAIN)
                      .append(" -p udp --dport 53 -m string --string '").append(label)
                      .append("' --algo bm -j DROP 2>/dev/null || true; ");
                }
            }
        }

        // Layer 4 Pass 1: explicit non-zero DENY TCP & UDP rules
        for (FirewallRuleStore.PortRule r : portRules) {
            if (r == null || !r.isDeny || r.port <= 0 || r.port > 65535) continue;
            String proto = "udp".equalsIgnoreCase(r.proto) ? "udp" : "tcp";
            if ("tcp".equals(proto)) {
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -p tcp --dport ").append(r.port)
                  .append(" -j REJECT --reject-with tcp-reset; ");
            } else {
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -p udp --dport ").append(r.port)
                  .append(" -j DROP; ");
            }
        }

        // Layer 4 Pass 2: explicit non-zero ALLOW rules (counted then returned)
        for (FirewallRuleStore.PortRule r : portRules) {
            if (r == null || r.isDeny || r.port <= 0 || r.port > 65535) continue;
            String proto = "udp".equalsIgnoreCase(r.proto) ? "udp" : "tcp";
            sb.append(bin).append(" -A ").append(CHAIN)
              .append(" -p ").append(proto).append(" --dport ").append(r.port)
              .append(" -j RETURN; ");
        }

        // Catch-all RETURN so normal traffic passes and gets counted
        sb.append(bin).append(" -A ").append(CHAIN).append(" -j RETURN; ");
        sb.append(bin).append(" -I OUTPUT 1 -m owner --uid-owner ").append(uid).append(" -j ").append(CHAIN);
        if (!ipv6) {
            sb.append(" && echo CX_IPT_OK");
        }
        sb.append("; ");
        return sb.toString();
    }

    private static String buildHostsSinkholeSnippet(List<String> domains) {
        // Prefer Magisk systemless hosts file if present, else /system/etc/hosts if writable
        StringBuilder sb = new StringBuilder();
        sb.append("HFILE=''; ");
        sb.append("for f in /data/adb/modules/hosts/system/etc/hosts /system/etc/hosts; do ");
        sb.append("if [ -w \"$f\" ]; then HFILE=\"$f\"; break; fi; done; ");
        sb.append("if [ -n \"$HFILE\" ]; then ");
        sb.append("sed -i '/").append(HOSTS_BEGIN).append("/,/").append(HOSTS_END).append("/d' \"$HFILE\" 2>/dev/null; ");
        if (domains != null && !domains.isEmpty()) {
            sb.append("printf '\\n").append(HOSTS_BEGIN).append("\\n");
            for (String d : domains) {
                String clean = sanitizeShellToken(d);
                if (!clean.isEmpty()) {
                    sb.append("0.0.0.0 ").append(clean).append("\\n");
                }
            }
            sb.append(HOSTS_END).append("\\n' >> \"$HFILE\" && echo CX_HOSTS_OK; ");
        }
        sb.append("fi; ");
        return sb.toString();
    }

    public static ApplyResult apply(Context ctx, String targetPkg) {
        int uid = resolvePackageUid(ctx, targetPkg);
        if (uid <= 0) {
            lastError = "Target package not installed: " + targetPkg;
            isRunning.set(false);
            return new ApplyResult(false, lastError, -1);
        }

        List<FirewallRuleStore.PortRule> portRules = FirewallRuleStore.loadRules(ctx);
        List<String> blockedIps = ShieldRulesStore.loadBlockedIps(ctx);
        List<String> blockedDomains = ShieldRulesStore.loadBlockedDomains(ctx);

        String script = buildApplySnippet("iptables", uid, portRules, blockedIps, blockedDomains, false)
                + buildApplySnippet("ip6tables", uid, portRules, blockedIps, blockedDomains, true)
                + buildHostsSinkholeSnippet(blockedDomains);

        String out = runSu(script);
        boolean ok = out.contains("CX_IPT_OK");
        hostsSinkholeActive = out.contains("CX_HOSTS_OK");
        if (ok) {
            activePackage = targetPkg;
            activeUid = uid;
            lastError = "";
            blockedPackets.set(0);
            allowedPackets.set(0);
            blockedRuleHits.clear();
            isRunning.set(true);
            startWatchdog(ctx);
            return new ApplyResult(true, "Kernel Shield active (L3/L4/L6/L7, UID " + uid + ")", uid);
        } else {
            isRunning.set(false);
            if (lastError.isEmpty()) {
                lastError = "iptables command failed (check root/kernel owner match)";
            }
            return new ApplyResult(false, lastError, uid);
        }
    }

    public static void clear() {
        stopWatchdog();
        String script = buildCleanupSnippet("iptables")
                + buildCleanupSnippet("ip6tables")
                + buildHostsSinkholeSnippet(null)
                + "true";
        runSu(script);
        isRunning.set(false);
        hostsSinkholeActive = false;
        activePackage = "";
        activeUid = -1;
        blockedPackets.set(0);
        allowedPackets.set(0);
        blockedRuleHits.clear();
    }

    private static void startWatchdog(Context ctx) {
        if (ctx != null) watchdogCtx = ctx.getApplicationContext();
        if (!watchdogRunning.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            while (watchdogRunning.get() && isRunning.get()) {
                try { Thread.sleep(4500L); } catch (InterruptedException ignored) { break; }
                if (!watchdogRunning.get() || !isRunning.get()) break;
                String check = runSu("iptables -L OUTPUT -n 2>/dev/null | grep -c " + CHAIN);
                int hits = 0;
                try { hits = Integer.parseInt(check.trim()); } catch (NumberFormatException ignored) {}
                if (hits == 0 && isRunning.get() && watchdogCtx != null && !activePackage.isEmpty()) {
                    // Android netd flushed OUTPUT on WiFi <-> 4G+ switch — re-apply immediately!
                    watchdogReapplies.incrementAndGet();
                    apply(watchdogCtx, activePackage);
                }
            }
            watchdogRunning.set(false);
        }, "cx-fw-watchdog");
        t.setDaemon(true);
        t.start();
    }

    private static void stopWatchdog() {
        watchdogRunning.set(false);
    }

    /**
     * Queries exact kernel packet counters across L3 IP, L4 Port, and L6/L7 String match rules.
     */
    public static void refreshStats() {
        if (!isRunning.get()) return;
        String out = runSu("iptables -L " + CHAIN + " -v -n -x 2>/dev/null; echo ---V6---; ip6tables -L " + CHAIN + " -v -n -x 2>/dev/null");
        if (out.isEmpty()) return;

        long blocked = 0;
        long allowed = 0;
        boolean sawChain = false;
        Map<String, Long> perRule = new LinkedHashMap<>();
        String[] lines = out.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("Chain " + CHAIN)) {
                sawChain = true;
                continue;
            }
            if (line.isEmpty() || line.startsWith("pkts") || line.startsWith("---")) continue;
            String[] cols = line.split("\\s+");
            if (cols.length < 4) continue;
            try {
                long pkts = Long.parseLong(cols[0]);
                String target = cols[2];
                String proto = cols[3].toUpperCase(Locale.US);
                if ("REJECT".equals(target) || "DROP".equals(target)) {
                    blocked += pkts;
                    if (pkts > 0) {
                        String key;
                        int strIdx = line.indexOf("STRING match");
                        if (strIdx >= 0) {
                            int q1 = line.indexOf('"', strIdx);
                            int q2 = (q1 >= 0) ? line.indexOf('"', q1 + 1) : -1;
                            String matched = (q1 >= 0 && q2 > q1) ? line.substring(q1 + 1, q2) : "domain";
                            key = (line.contains("dpt:443") ? "L6 SNI " : "L7 DNS ") + matched;
                        } else if (line.contains("dpt:")) {
                            int idx = line.indexOf("dpt:");
                            int end = idx + 4;
                            while (end < line.length() && Character.isDigit(line.charAt(end))) end++;
                            key = "L4 " + proto + " :" + line.substring(idx + 4, end);
                        } else if (cols.length >= 9 && !"0.0.0.0/0".equals(cols[8]) && !"::/0".equals(cols[8])) {
                            key = "L3 IP " + cols[8];
                        } else {
                            key = "L4 " + proto;
                        }
                        Long prev = perRule.get(key);
                        perRule.put(key, (prev != null ? prev : 0L) + pkts);
                    }
                } else if ("RETURN".equals(target) || "ACCEPT".equals(target)) {
                    allowed += pkts;
                }
            } catch (NumberFormatException ignored) {}
        }
        if (sawChain) {
            blockedPackets.set(blocked);
            allowedPackets.set(allowed);
            blockedRuleHits.clear();
            blockedRuleHits.putAll(perRule);
        } else {
            isRunning.set(false);
        }
    }
}
