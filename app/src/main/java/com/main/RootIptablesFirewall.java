package com.main;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Kernel-level Root iptables/ip6tables per-UID firewall for Cryonex Root Mode.
 * Enforces FirewallRuleStore TCP/UDP ALLOW & DENY rules directly in the kernel OUTPUT
 * chain (zero VPN slot usage, zero userspace TUN forwarding overhead) and reads live
 * kernel packet counters.
 */
public final class RootIptablesFirewall {
    private static final String CHAIN = "CRYONEX_FW";

    public static final AtomicBoolean isRunning = new AtomicBoolean(false);
    public static final AtomicLong blockedPackets = new AtomicLong(0);
    public static final AtomicLong allowedPackets = new AtomicLong(0);
    public static volatile String activePackage = "";
    public static volatile int activeUid = -1;
    public static volatile String lastError = "";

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

    private static int resolvePackageUid(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return -1;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return ai.uid;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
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
        // Detach any prior jumps to CRYONEX_FW in OUTPUT, then flush & delete the chain
        return "for n in $(" + bin + " -L OUTPUT --line-numbers -n 2>/dev/null | grep " + CHAIN
                + " | awk '{print $1}' | sort -rn); do "
                + bin + " -D OUTPUT \"$n\" 2>/dev/null; done; "
                + bin + " -F " + CHAIN + " 2>/dev/null; "
                + bin + " -X " + CHAIN + " 2>/dev/null; ";
    }

    private static String buildApplySnippet(String bin, int uid, List<FirewallRuleStore.PortRule> rules, boolean ipv6) {
        StringBuilder sb = new StringBuilder();
        sb.append(buildCleanupSnippet(bin));
        sb.append(bin).append(" -N ").append(CHAIN).append(" 2>/dev/null || ").append(bin).append(" -F ").append(CHAIN).append("; ");

        // Pass 1: explicit non-zero DENY rules (highest priority)
        for (FirewallRuleStore.PortRule r : rules) {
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

        // Pass 2: explicit non-zero ALLOW rules (counted then returned)
        for (FirewallRuleStore.PortRule r : rules) {
            if (r == null || r.isDeny || r.port <= 0 || r.port > 65535) continue;
            String proto = "udp".equalsIgnoreCase(r.proto) ? "udp" : "tcp";
            sb.append(bin).append(" -A ").append(CHAIN)
                    .append(" -p ").append(proto).append(" --dport ").append(r.port)
                    .append(" -j RETURN; ");
        }

        // Catch-all RETURN so standard game/HTTPS traffic passes through and is counted
        sb.append(bin).append(" -A ").append(CHAIN).append(" -j RETURN; ");
        sb.append(bin).append(" -I OUTPUT 1 -m owner --uid-owner ").append(uid).append(" -j ").append(CHAIN);
        if (!ipv6) {
            sb.append(" && echo CX_IPT_OK");
        }
        sb.append("; ");
        return sb.toString();
    }

    /**
     * Installs kernel iptables + ip6tables rules scoped strictly to the target game's UID.
     */
    public static ApplyResult apply(Context ctx, String targetPkg) {
        int uid = resolvePackageUid(ctx, targetPkg);
        if (uid <= 0) {
            lastError = "Target package not installed: " + targetPkg;
            isRunning.set(false);
            return new ApplyResult(false, lastError, -1);
        }

        List<FirewallRuleStore.PortRule> rules = FirewallRuleStore.loadRules(ctx);
        String script = buildApplySnippet("iptables", uid, rules, false)
                + buildApplySnippet("ip6tables", uid, rules, true);

        String out = runSu(script);
        boolean ok = out.contains("CX_IPT_OK");
        if (ok) {
            activePackage = targetPkg;
            activeUid = uid;
            lastError = "";
            blockedPackets.set(0);
            allowedPackets.set(0);
            isRunning.set(true);
            return new ApplyResult(true, "Kernel iptables active (UID " + uid + ")", uid);
        } else {
            isRunning.set(false);
            if (lastError.isEmpty()) {
                lastError = "iptables command failed (check root/kernel owner match)";
            }
            return new ApplyResult(false, lastError, uid);
        }
    }

    public static void clear() {
        String script = buildCleanupSnippet("iptables") + buildCleanupSnippet("ip6tables") + "true";
        runSu(script);
        isRunning.set(false);
        activePackage = "";
        activeUid = -1;
        blockedPackets.set(0);
        allowedPackets.set(0);
    }

    /**
     * Queries exact kernel packet counters from `iptables -L CRYONEX_FW -v -n -x`.
     */
    public static void refreshStats() {
        if (!isRunning.get()) return;
        String out = runSu("iptables -L " + CHAIN + " -v -n -x 2>/dev/null; echo ---V6---; ip6tables -L " + CHAIN + " -v -n -x 2>/dev/null");
        if (out.isEmpty()) return;

        long blocked = 0;
        long allowed = 0;
        boolean sawChain = false;
        String[] lines = out.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.startsWith("Chain " + CHAIN)) {
                sawChain = true;
                continue;
            }
            if (line.isEmpty() || line.startsWith("pkts") || line.startsWith("---")) continue;
            String[] cols = line.split("\\s+");
            if (cols.length < 3) continue;
            try {
                long pkts = Long.parseLong(cols[0]);
                String target = cols[2];
                if ("REJECT".equals(target) || "DROP".equals(target)) {
                    blocked += pkts;
                } else if ("RETURN".equals(target) || "ACCEPT".equals(target)) {
                    allowed += pkts;
                }
            } catch (NumberFormatException ignored) {}
        }
        if (sawChain) {
            blockedPackets.set(blocked);
            allowedPackets.set(allowed);
        } else {
            isRunning.set(false);
        }
    }
}
