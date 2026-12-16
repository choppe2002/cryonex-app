package com.main;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
    private static final String DNS_CHAIN = "CRYONEX_DNS";
    private static final String HOSTS_BEGIN = "# CRYONEX_SHIELD_BEGIN";
    private static final String HOSTS_END   = "# CRYONEX_SHIELD_END";
    private static final String[] ACE_CHANNEL_10012_TARGETS = {
            "150.109.0.38",
            "150.109.0.45",
            "101.32.143.171",
            "119.28.121.174",
            "129.226.0.0/16"
    };
    private static final String[][] TELEMETRY_IP_PORT_TARGETS = {
            {"49.51.129.54", "18081"},
            {"101.32.110.252", "8013"},
            {"101.32.110.253", "8013"},
            {"101.32.110.254", "8013"},
            {"101.32.171.190", "8013"},
            {"101.32.171.191", "8013"},
            {"103.134.189.138", "8013"},
            {"150.109.0.77", "8013"},
            {"119.28.183.144", "8085"},
            {"129.226.2.165", "15692"},
            {"150.109.22.214", "3031"},
            {"150.109.250.19", "8088"}
    };
    // Dedicated ACE/crash-only hosts safe for raw L3 IP fallback resolution without colliding with shared Tencent/GCloud game VIPs
    private static final String[] ACE_IP_FALLBACK_DOMAINS = {
            "asia.csoversea.mbgame.anticheatexpert.com",
            "asia.cschannel.anticheatexpert.com",
            "nj.cschannel.anticheatexpert.com",
            "anticheatcloud.tencent.com",
            "down.anticheatexpert.com",
            "acs.anticheatexpert.com",
            "api.anticheatexpert.com",
            "data.anticheatexpert.com",
            "reportcomplaintpubgm.iegcom.com",
            "cloud.gsdk.proximabeta.com",
            "android.bugly.qq.com",
            "crashsight.wetest.net"
    };

    public static final AtomicBoolean isRunning = new AtomicBoolean(false);
    public static final AtomicLong blockedPackets = new AtomicLong(0);
    public static final AtomicLong allowedPackets = new AtomicLong(0);
    public static final AtomicInteger watchdogReapplies = new AtomicInteger(0);
    public static final ConcurrentHashMap<String, Long> blockedRuleHits = new ConcurrentHashMap<>();
    private static final AtomicLong baseBlockedPackets = new AtomicLong(0);
    private static final AtomicLong baseAllowedPackets = new AtomicLong(0);
    private static final ConcurrentHashMap<String, Long> baseRuleHits = new ConcurrentHashMap<>();
    private static final AtomicLong dnsBlockedPackets = new AtomicLong(0);
    private static final ConcurrentHashMap<String, Long> dnsRuleHits = new ConcurrentHashMap<>();
    public static volatile String activePackage = "";
    public static volatile int activeUid = -1;
    public static volatile String lastError = "";
    public static volatile boolean hostsSinkholeActive = false;
    public static volatile boolean dotQuicGuardActive = false;
    public static volatile boolean ipv6LeakGuardActive = false;
    public static volatile boolean ipv6ChainSupported = false;
    public static volatile boolean dnsNatActive = false;
    public static volatile int resolvedFallbackIpCount = 0;
    private static volatile List<String> cachedResolvedDomIps = new ArrayList<>();

    private static final Object APPLY_LOCK = new Object();
    private static final AtomicBoolean watchdogRunning = new AtomicBoolean(false);
    private static final AtomicLong lastReapplyMs = new AtomicLong(0L);
    private static volatile Context watchdogCtx = null;
    private static volatile ConnectivityManager.NetworkCallback activeNetCallback = null;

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

    public static void recordDnsBlocked(String domain) {
        dnsBlockedPackets.incrementAndGet();
        blockedPackets.incrementAndGet();
        String key = "[L7 DNS] " + (domain != null ? domain : "blocked");
        dnsRuleHits.merge(key, 1L, Long::sum);
        blockedRuleHits.merge(key, 1L, Long::sum);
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
            if (script != null && script.length() > 8192) {
                // Feed large rule scripts over stdin so Android execve 128 KB ARG_MAX (E2BIG) is never hit
                p = Runtime.getRuntime().exec(new String[]{"su"});
                try (OutputStream os = p.getOutputStream()) {
                    os.write(script.getBytes(StandardCharsets.UTF_8));
                    os.write("\nexit\n".getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
            } else {
                p = Runtime.getRuntime().exec(new String[]{"su", "-c", script});
            }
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

    private static String buildDnsWireHex(String dom) {
        if (dom == null || dom.isEmpty()) return "";
        String[] parts = dom.toLowerCase(Locale.US).split("\\.");
        if (parts.length < 2) return "";
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 63) return "";
            sb.append(String.format(Locale.US, "|%02x|", p.length())).append(p);
        }
        sb.append("|00|");
        return sb.toString();
    }

    private static String decodeDnsWireHex(String rawHexMatch) {
        if (rawHexMatch == null || rawHexMatch.isEmpty()) return "dns";
        StringBuilder out = new StringBuilder();
        int i = 0;
        int n = rawHexMatch.length();
        while (i < n) {
            char c = rawHexMatch.charAt(i);
            if (c == '|') {
                int end = rawHexMatch.indexOf('|', i + 1);
                if (end < 0) break;
                String hexBytes = rawHexMatch.substring(i + 1, end).replaceAll("\\s+", "");
                for (int j = 0; j + 1 < hexBytes.length(); j += 2) {
                    try {
                        int b = Integer.parseInt(hexBytes.substring(j, j + 2), 16);
                        if (b == 0) {
                            // terminator
                        } else if (b < 32 && out.length() > 0) {
                            out.append('.');
                        } else if (b >= 33 && b <= 126) {
                            out.append((char) b);
                        }
                    } catch (NumberFormatException ignored) {}
                }
                i = end + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        String res = out.toString().trim();
        return res.isEmpty() ? "dns" : res;
    }

    private static String buildNatDnsCleanupSnippet() {
        return "for n in $(iptables -t nat -L OUTPUT --line-numbers -n 2>/dev/null | grep " + DNS_CHAIN
                + " | awk '{print $1}' | sort -rn); do "
                + "iptables -t nat -D OUTPUT \"$n\" 2>/dev/null; done; "
                + "iptables -t nat -F " + DNS_CHAIN + " 2>/dev/null; "
                + "iptables -t nat -X " + DNS_CHAIN + " 2>/dev/null; ";
    }

    private static String buildNatDnsApplySnippet(int uid) {
        String redir = "iptables -t nat -A " + DNS_CHAIN + " -p udp --dport 53 -j REDIRECT --to-ports "
                + RootDnsProxy.LISTEN_PORT + " 2>/dev/null || iptables -t nat -A " + DNS_CHAIN
                + " -p udp --dport 53 -j DNAT --to-destination 127.0.0.1:" + RootDnsProxy.LISTEN_PORT + " 2>/dev/null";
        return buildNatDnsCleanupSnippet()
                + "iptables -t nat -N " + DNS_CHAIN + " 2>/dev/null || iptables -t nat -F " + DNS_CHAIN + "; "
                + "(" + redir + ") && "
                + "iptables -t nat -I OUTPUT 1 -m owner --uid-owner " + uid + " -j " + DNS_CHAIN
                + " 2>/dev/null && echo CX_DNS_NAT_OK; ";
    }

    private static String buildApplySnippet(String bin, int uid,
                                            List<FirewallRuleStore.PortRule> portRules,
                                            List<String> blockedIps,
                                            List<ShieldRulesStore.IpPortRule> extraIpPorts,
                                            List<String> blockedDomains,
                                            boolean blockDotQuic,
                                            boolean blockIpv6Leak,
                                            boolean dnsProxyReady,
                                            boolean ipv6) {
        StringBuilder sb = new StringBuilder();
        sb.append(buildCleanupSnippet(bin));
        sb.append(bin).append(" -N ").append(CHAIN).append(" 2>/dev/null || ")
          .append(bin).append(" -F ").append(CHAIN).append("; ");

        // Fast path: when IPv6 Leak Guard is enabled, external IPv6 egress is unconditionally dropped
        // except loopback ::1, so emitting hundreds of ip6tables string/port rules beforehand is wasted work.
        if (ipv6 && blockIpv6Leak) {
            sb.append(bin).append(" -A ").append(CHAIN).append(" -d ::1 -j RETURN; ");
            sb.append(bin).append(" -A ").append(CHAIN).append(" -j DROP; ");
            sb.append(bin).append(" -I OUTPUT 1 -m owner --uid-owner ").append(uid).append(" -j ").append(CHAIN);
            sb.append(" 2>/dev/null && echo CX_IPT6_OK; ");
            return sb.toString();
        }

        // Layer 3/4: Explicit ACE channel (:10012) & verified telemetry IP:port hard blocks for non-xt_string kernels
        if (!ipv6) {
            for (String aceTarget : ACE_CHANNEL_10012_TARGETS) {
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -d ").append(aceTarget)
                  .append(" -p tcp --dport 10012 -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
            }
            for (String[] pair : TELEMETRY_IP_PORT_TARGETS) {
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -d ").append(pair[0])
                  .append(" -p tcp --dport ").append(pair[1])
                  .append(" -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
            }
            if (extraIpPorts != null && !extraIpPorts.isEmpty()) {
                int cap = Math.min(extraIpPorts.size(), 256);
                for (int i = 0; i < cap; i++) {
                    ShieldRulesStore.IpPortRule r = extraIpPorts.get(i);
                    if (r == null) continue;
                    String cleanIp = sanitizeShellToken(r.ip);
                    if (cleanIp.isEmpty() || cleanIp.contains(":")) continue;
                    if ("udp".equals(r.proto)) {
                        sb.append(bin).append(" -A ").append(CHAIN)
                          .append(" -d ").append(cleanIp)
                          .append(" -p udp --dport ").append(r.port)
                          .append(" -j DROP 2>/dev/null || true; ");
                    } else {
                        sb.append(bin).append(" -A ").append(CHAIN)
                          .append(" -d ").append(cleanIp)
                          .append(" -p tcp --dport ").append(r.port)
                          .append(" -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
                    }
                }
            }
            sb.append(bin).append(" -A ").append(CHAIN)
              .append(" -d 150.109.0.38 -j DROP 2>/dev/null || true; ");
            sb.append(bin).append(" -A ").append(CHAIN)
              .append(" -d 119.29.29.99 -j DROP 2>/dev/null || true; ");
        }

        // Layer 3: IP / CIDR blocklist (includes dynamic DNS->IP fallback for kernels without xt_string)
        if (blockedIps != null) {
            for (String rawIp : blockedIps) {
                String clean = sanitizeShellToken(rawIp);
                if (clean.isEmpty()) continue;
                boolean isV6Addr = clean.contains(":");
                if (isV6Addr != ipv6) continue;
                if (!ipv6 && ("150.109.0.38".equals(clean) || "119.29.29.99".equals(clean))) continue;
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -d ").append(clean).append(" -j DROP 2>/dev/null || true; ");
            }
        }

        // Layer 7 HTTP URI path guard for ACE MRPCS / config2.xml / EagleEye / GSDK endpoints
        for (String uriPat : new String[]{"/iedsafe/", "mrpcsc.data", "config2.xml", "EagleEye_TransFile"}) {
            sb.append(bin).append(" -A ").append(CHAIN)
              .append(" -p tcp --dport 80 -m string --string '").append(uriPat)
              .append("' --algo bm -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
        }
        sb.append(bin).append(" -A ").append(CHAIN)
          .append(" -p tcp --dport 18081 -m string --string 'cmdid=' --algo bm -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");

        // Optional Private DNS (DoT TCP/853) & HTTP/3 QUIC (UDP/443) guard
        if (blockDotQuic) {
            sb.append(bin).append(" -A ").append(CHAIN)
              .append(" -p tcp --dport 853 -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
            sb.append(bin).append(" -A ").append(CHAIN)
              .append(" -p udp --dport 443 -j DROP 2>/dev/null || true; ");
        }

        // Layer 6 (TLS SNI on TCP/443) & Layer 7 (HTTP Host on TCP/80 + wire-format DNS QNAME on UDP/TCP 53)
        // When RootDnsProxy (nat:15353) is active, it handles all 128+ UDP/53 domains with instant NXDOMAIN,
        // so cap kernel xt_string Boyer-Moore scans to top 12 ACE-critical hosts to eliminate per-packet game jitter.
        if (blockedDomains != null && !blockedDomains.isEmpty()) {
            int maxDomains = Math.min(blockedDomains.size(), dnsProxyReady ? 12 : 36);
            for (int i = 0; i < maxDomains; i++) {
                String dom = sanitizeShellToken(blockedDomains.get(i));
                if (dom.isEmpty() || dom.length() < 4) continue;
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -p tcp --dport 443 -m string --string '").append(dom)
                  .append("' --algo bm -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
                sb.append(bin).append(" -A ").append(CHAIN)
                  .append(" -p tcp --dport 80 -m string --string '").append(dom)
                  .append("' --algo bm -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
                String dnsHex = buildDnsWireHex(dom);
                if (!dnsHex.isEmpty()) {
                    if (!dnsProxyReady || ipv6) {
                        sb.append(bin).append(" -A ").append(CHAIN)
                          .append(" -p udp --dport 53 -m string --hex-string '").append(dnsHex)
                          .append("' --algo bm -j DROP 2>/dev/null || true; ");
                    }
                    sb.append(bin).append(" -A ").append(CHAIN)
                      .append(" -p tcp --dport 53 -m string --hex-string '").append(dnsHex)
                      .append("' --algo bm -j REJECT --reject-with tcp-reset 2>/dev/null || true; ");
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

        // Optional IPv6 Leak Guard (allows IPv6 loopback ::1, drops all external IPv6 egress for target UID)
        if (ipv6 && blockIpv6Leak) {
            sb.append(bin).append(" -A ").append(CHAIN).append(" -d ::1 -j RETURN; ");
            sb.append(bin).append(" -A ").append(CHAIN).append(" -j DROP; ");
        } else {
            // Catch-all RETURN so normal traffic passes and gets counted
            sb.append(bin).append(" -A ").append(CHAIN).append(" -j RETURN; ");
        }
        sb.append(bin).append(" -I OUTPUT 1 -m owner --uid-owner ").append(uid).append(" -j ").append(CHAIN);
        if (!ipv6) {
            sb.append(" && echo CX_IPT_OK");
        } else {
            sb.append(" 2>/dev/null && echo CX_IPT6_OK");
        }
        sb.append("; ");
        return sb.toString();
    }

    private static String buildHostsSinkholeSnippet(List<String> domains) {
        // Prefer KernelSU/Magisk systemless writable hosts paths; verify actual writability (erofs/ro /system fails touch)
        StringBuilder sb = new StringBuilder();
        sb.append("HFILE=''; ");
        sb.append("for f in /data/adb/modules/bindhosts/system/etc/hosts /data/adb/modules/hosts/system/etc/hosts /data/adb/modules/cryonex_hosts/system/etc/hosts /system/etc/hosts; do ");
        sb.append("if [ -f \"$f\" ] && (cat \"$f\" >/dev/null 2>&1) && (touch \"$f\" 2>/dev/null); then HFILE=\"$f\"; break; fi; done; ");
        // /system is read-only on every modern device and no hosts module may be installed yet, which
        // used to leave HFILE empty and the sinkhole permanently in STANDBY. First use creates a
        // systemless module of its own; KernelSU overlays it on /system/etc/hosts at next boot.
        sb.append("if [ -z \"$HFILE\" ] && [ -d /data/adb/modules ]; then ");
        sb.append("HM=/data/adb/modules/cryonex_hosts; ");
        sb.append("mkdir -p \"$HM/system/etc\" 2>/dev/null; ");
        sb.append("if [ ! -f \"$HM/system/etc/hosts\" ]; then ");
        sb.append("cp /system/etc/hosts \"$HM/system/etc/hosts\" 2>/dev/null || printf '127.0.0.1 localhost\\n::1 ip6-localhost\\n' > \"$HM/system/etc/hosts\"; ");
        sb.append("fi; ");
        sb.append("if [ ! -f \"$HM/module.prop\" ]; then ");
        sb.append("printf 'id=cryonex_hosts\\nname=Cryonex Hosts Sinkhole\\nversion=1\\nversionCode=1\\nauthor=Cryonex\\ndescription=Systemless hosts sinkhole for Cryonex Shield\\n' > \"$HM/module.prop\"; ");
        sb.append("fi; ");
        sb.append("if touch \"$HM/system/etc/hosts\" 2>/dev/null; then HFILE=\"$HM/system/etc/hosts\"; fi; ");
        sb.append("fi; ");
        sb.append("if [ -n \"$HFILE\" ]; then ");
        sb.append("sed -i '/").append(HOSTS_BEGIN).append("/,/").append(HOSTS_END).append("/d' \"$HFILE\" 2>/dev/null; ");
        if (domains != null && !domains.isEmpty()) {
            sb.append("printf '\\n").append(HOSTS_BEGIN).append("\\n");
            for (String d : domains) {
                String clean = sanitizeShellToken(d);
                if (!clean.isEmpty()) {
                    sb.append("0.0.0.0 ").append(clean).append("\\n");
                    sb.append(":: ").append(clean).append("\\n");
                }
            }
            sb.append(HOSTS_END).append("\\n' >> \"$HFILE\" 2>/dev/null && echo CX_HOSTS_OK; ");
        }
        sb.append("fi; ");
        return sb.toString();
    }

    public static ApplyResult apply(Context ctx, String targetPkg) {
        boolean sameRunning = isRunning.get() && targetPkg != null && targetPkg.equals(activePackage);
        return applyInternal(ctx, targetPkg, sameRunning);
    }

    private static ApplyResult applyInternal(Context ctx, String targetPkg, boolean preserveCounters) {
      synchronized (APPLY_LOCK) {
        int uid = resolvePackageUid(ctx, targetPkg);
        if (uid <= 0) {
            lastError = "Target package not installed: " + targetPkg;
            isRunning.set(false);
            return new ApplyResult(false, lastError, -1);
        }

        if (preserveCounters && isRunning.get()) {
            refreshStatsInternal(false);
            baseBlockedPackets.set(blockedPackets.get());
            baseAllowedPackets.set(allowedPackets.get());
            baseRuleHits.clear();
            baseRuleHits.putAll(blockedRuleHits);
        }

        List<FirewallRuleStore.PortRule> portRules = FirewallRuleStore.loadRules(ctx);
        List<String> userBlockedIps = ShieldRulesStore.loadBlockedIps(ctx);
        List<ShieldRulesStore.IpPortRule> extraIpPorts = ShieldRulesStore.loadBlockedIpPorts(ctx);
        List<String> blockedDomains = ShieldRulesStore.loadBlockedDomains(ctx);
        boolean blockDotQuic = CryonexConfig.shieldBlockDotQuic
                || CryonexConfig.shieldProfile == CryonexConfig.SHIELD_PROFILE_STRICT;
        boolean blockIpv6Leak = CryonexConfig.shieldBlockIpv6Leak
                || CryonexConfig.shieldProfile == CryonexConfig.SHIELD_PROFILE_STRICT;

        // Wipe stale ACE MRPCS / tss_tmp bytecode cache before fresh arming (skip on watchdog re-apply)
        if (!preserveCounters) {
            RootShieldToolkit.cleanAceRuntimeCache(targetPkg);
        }

        // Start local Root DNS filter proxy (127.0.0.1:15353) so UDP/53 blocks work even without xt_string or bindhosts
        boolean dnsProxyReady = RootDnsProxy.start(blockedDomains, blockIpv6Leak);

        // Resolve ONLY dedicated ACE/crash-only domains to raw L3 IPs (never resolve all 128 cloud/qq/igamecj domains
        // into unscoped IP DROPs, which collide with shared Tencent Cloud gameplay VIPs and bloat CRYONEX_FW!).
        // All 128+ domains remain blocked cleanly at L7 via RootDnsProxy (NXDOMAIN) + hosts sinkhole.
        List<String> resolvedDomIps;
        if (preserveCounters && !cachedResolvedDomIps.isEmpty()) {
            resolvedDomIps = cachedResolvedDomIps;
        } else {
            List<String> ipFallbackDoms = java.util.Arrays.asList(ACE_IP_FALLBACK_DOMAINS);
            resolvedDomIps = ShieldRulesStore.resolveDomainsToIps(ipFallbackDoms);
            cachedResolvedDomIps = resolvedDomIps;
        }
        Set<String> allBlockedIps = new LinkedHashSet<>(userBlockedIps);
        allBlockedIps.addAll(resolvedDomIps);
        List<String> mergedIps = new ArrayList<>(allBlockedIps);
        resolvedFallbackIpCount = resolvedDomIps.size();

        String script = buildApplySnippet("iptables", uid, portRules, mergedIps, extraIpPorts, blockedDomains, blockDotQuic, false, dnsProxyReady, false)
                + buildApplySnippet("ip6tables", uid, portRules, mergedIps, extraIpPorts, blockedDomains, blockDotQuic, blockIpv6Leak, dnsProxyReady, true)
                + (dnsProxyReady ? buildNatDnsApplySnippet(uid) : buildNatDnsCleanupSnippet())
                + buildHostsSinkholeSnippet(blockedDomains)
                + "ss -K dport = :10012 2>/dev/null || true; "
                + "ss -K dst 150.109.0.38 2>/dev/null || true; ";

        String out = runSu(script);
        boolean ok = out.contains("CX_IPT_OK");
        ipv6ChainSupported = out.contains("CX_IPT6_OK");
        hostsSinkholeActive = out.contains("CX_HOSTS_OK");
        dnsNatActive = dnsProxyReady && out.contains("CX_DNS_NAT_OK");
        if (!dnsNatActive && dnsProxyReady) {
            RootDnsProxy.stop();
        }
        dotQuicGuardActive = ok && blockDotQuic;
        ipv6LeakGuardActive = ipv6ChainSupported && blockIpv6Leak;
        if (ok) {
            activePackage = targetPkg;
            activeUid = uid;
            lastError = "";
            lastReapplyMs.set(System.currentTimeMillis());
            if (!preserveCounters) {
                baseBlockedPackets.set(0);
                baseAllowedPackets.set(0);
                baseRuleHits.clear();
                dnsBlockedPackets.set(0);
                dnsRuleHits.clear();
                blockedPackets.set(0);
                allowedPackets.set(0);
                blockedRuleHits.clear();
            }
            isRunning.set(true);
            startWatchdog(ctx);
            String profile = CryonexConfig.getShieldProfileLabel(CryonexConfig.shieldProfile);
            return new ApplyResult(true, "Kernel Shield active (" + profile + ", UID " + uid + ")", uid);
        } else {
            RootDnsProxy.stop();
            dnsNatActive = false;
            isRunning.set(false);
            if (lastError.isEmpty()) {
                lastError = "iptables command failed (check root/kernel owner match)";
            }
            return new ApplyResult(false, lastError, uid);
        }
      }
    }

    public static void clear() {
      synchronized (APPLY_LOCK) {
        stopWatchdog();
        RootDnsProxy.stop();
        String script = buildCleanupSnippet("iptables")
                + buildCleanupSnippet("ip6tables")
                + buildNatDnsCleanupSnippet()
                + buildHostsSinkholeSnippet(null)
                + "true";
        runSu(script);
        isRunning.set(false);
        ipv6ChainSupported = false;
        hostsSinkholeActive = false;
        dnsNatActive = false;
        dotQuicGuardActive = false;
        ipv6LeakGuardActive = false;
        resolvedFallbackIpCount = 0;
        cachedResolvedDomIps = new ArrayList<>();
        activePackage = "";
        activeUid = -1;
        baseBlockedPackets.set(0);
        baseAllowedPackets.set(0);
        baseRuleHits.clear();
        dnsBlockedPackets.set(0);
        dnsRuleHits.clear();
        blockedPackets.set(0);
        allowedPackets.set(0);
        blockedRuleHits.clear();
      }
    }

    private static void triggerImmediateWatchdogCheck() {
        long now = System.currentTimeMillis();
        long prev = lastReapplyMs.get();
        if (now - prev < 8000L) return;
        final Context ctx = watchdogCtx;
        final String pkg = activePackage;
        if (!isRunning.get() || ctx == null || pkg == null || pkg.isEmpty()) return;
        new Thread(() -> {
            if (!isRunning.get()) return;
            String check = runSu(
                    "V4=$(iptables -L OUTPUT -n 2>/dev/null | grep -c " + CHAIN + "); "
                    + "V6=$(ip6tables -L OUTPUT -n 2>/dev/null | grep -c " + CHAIN + "); "
                    + "echo ${V4:-0}:${V6:-0}");
            String[] parts = check.trim().split(":");
            int v4 = 0, v6 = 0;
            try { if (parts.length > 0) v4 = Integer.parseInt(parts[0].trim()); } catch (NumberFormatException ignored) {}
            try { if (parts.length > 1) v6 = Integer.parseInt(parts[1].trim()); } catch (NumberFormatException ignored) {}
            boolean missingV6 = ipv6ChainSupported && (v6 == 0);
            if ((v4 == 0 || missingV6) && isRunning.get()) {
                if (lastReapplyMs.compareAndSet(prev, System.currentTimeMillis())) {
                    watchdogReapplies.incrementAndGet();
                    applyInternal(ctx, pkg, true);
                }
            }
        }, "cx-fw-netcb").start();
    }

    private static void registerNetworkCallback(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        if (activeNetCallback != null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    triggerImmediateWatchdogCheck();
                }

                @Override
                public void onLost(Network network) {
                    triggerImmediateWatchdogCheck();
                }
            };
            NetworkRequest req = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.registerNetworkCallback(req, cb);
            activeNetCallback = cb;
        } catch (Throwable ignored) {}
    }

    private static void unregisterNetworkCallback() {
        ConnectivityManager.NetworkCallback cb = activeNetCallback;
        activeNetCallback = null;
        Context ctx = watchdogCtx;
        if (cb != null && ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(cb);
            } catch (Throwable ignored) {}
        }
    }

    private static void startWatchdog(Context ctx) {
        if (ctx != null) watchdogCtx = ctx.getApplicationContext();
        registerNetworkCallback(watchdogCtx);
        if (!watchdogRunning.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            while (watchdogRunning.get() && isRunning.get()) {
                try { Thread.sleep(30000L); } catch (InterruptedException ignored) { break; }
                if (!watchdogRunning.get() || !isRunning.get()) break;
                String check = runSu(
                        "V4=$(iptables -L OUTPUT -n 2>/dev/null | grep -c " + CHAIN + "); "
                        + "V6=$(ip6tables -L OUTPUT -n 2>/dev/null | grep -c " + CHAIN + "); "
                        + "NAT=$(iptables -t nat -L OUTPUT -n 2>/dev/null | grep -c " + DNS_CHAIN + "); "
                        + "echo ${V4:-0}:${V6:-0}:${NAT:-0}");
                String[] parts = check.trim().split(":");
                int v4 = 0, v6 = 0, nat = 0;
                try { if (parts.length > 0) v4 = Integer.parseInt(parts[0].trim()); } catch (NumberFormatException ignored) {}
                try { if (parts.length > 1) v6 = Integer.parseInt(parts[1].trim()); } catch (NumberFormatException ignored) {}
                try { if (parts.length > 2) nat = Integer.parseInt(parts[2].trim()); } catch (NumberFormatException ignored) {}
                boolean missingV6 = ipv6ChainSupported && (v6 == 0);
                boolean missingNat = (dnsNatActive || nat > 0) && (nat == 0 || !RootDnsProxy.isRunning());
                long nowMs = System.currentTimeMillis();
                if ((v4 == 0 || missingV6 || missingNat) && (nowMs - lastReapplyMs.get() >= 30000L)
                        && isRunning.get() && watchdogCtx != null && !activePackage.isEmpty()) {
                    // Android netd flushed IPv4, IPv6, or nat DNS OUTPUT, or DNS proxy stopped — re-apply immediately!
                    watchdogReapplies.incrementAndGet();
                    applyInternal(watchdogCtx, activePackage, true);
                }
            }
            watchdogRunning.set(false);
        }, "cx-fw-watchdog");
        t.setDaemon(true);
        t.start();
    }

    private static void stopWatchdog() {
        watchdogRunning.set(false);
        unregisterNetworkCallback();
    }

    /**
     * Re-attaches to an already-live CRYONEX_FW kernel chain after an OS process restart
     * without flushing or zeroing live blocked/allowed counters, and restores RootDnsProxy if needed.
     */
    public static boolean reattachOrRefresh(Context ctx, String targetPkg) {
        boolean saw = refreshStatsInternal(true);
        if (saw) {
            if (targetPkg != null && !targetPkg.isEmpty()) {
                activePackage = targetPkg;
                if (activeUid <= 0 && ctx != null) {
                    activeUid = resolvePackageUid(ctx, targetPkg);
                }
            }
            String probe = runSu(
                    "V6=$(ip6tables -L " + CHAIN + " -n 2>/dev/null | grep -E -c '^Chain " + CHAIN + "'); "
                    + "NAT=$(iptables -t nat -L OUTPUT -n 2>/dev/null | grep -c " + DNS_CHAIN + "); "
                    + "QUIC=$(iptables -L " + CHAIN + " -n 2>/dev/null | grep -E -c 'udp dpt:443'); "
                    + "IPV6DROP=$(ip6tables -L " + CHAIN + " -n 2>/dev/null | grep -E -c 'DROP'); "
                    + "HOSTS=$(grep -Fq '" + HOSTS_BEGIN + "' /system/etc/hosts /data/adb/modules/cryonex_hosts/system/etc/hosts /data/adb/modules/hosts/system/etc/hosts 2>/dev/null && echo 1 || echo 0); "
                    + "echo ${V6:-0}:${NAT:-0}:${QUIC:-0}:${IPV6DROP:-0}:${HOSTS:-0}");
            String[] p = probe.trim().split(":");
            int v6 = 0, nat = 0, quic = 0, ipv6Drop = 0, hosts = 0;
            try { if (p.length > 0) v6 = Integer.parseInt(p[0].trim()); } catch (NumberFormatException ignored) {}
            try { if (p.length > 1) nat = Integer.parseInt(p[1].trim()); } catch (NumberFormatException ignored) {}
            try { if (p.length > 2) quic = Integer.parseInt(p[2].trim()); } catch (NumberFormatException ignored) {}
            try { if (p.length > 3) ipv6Drop = Integer.parseInt(p[3].trim()); } catch (NumberFormatException ignored) {}
            try { if (p.length > 4) hosts = Integer.parseInt(p[4].trim()); } catch (NumberFormatException ignored) {}

            ipv6ChainSupported = (v6 > 0);
            dotQuicGuardActive = (quic > 0);
            ipv6LeakGuardActive = (v6 > 0 && ipv6Drop > 0);
            hostsSinkholeActive = (hosts > 0);

            if (nat > 0) {
                if (!RootDnsProxy.isRunning() && ctx != null) {
                    Context appCtx = ctx.getApplicationContext();
                    CryonexConfig.load(appCtx);
                    List<String> doms = ShieldRulesStore.loadBlockedDomains(appCtx);
                    if (!doms.isEmpty()) {
                        RootDnsProxy.start(doms, CryonexConfig.shieldBlockIpv6Leak);
                    }
                }
                dnsNatActive = RootDnsProxy.isRunning();
                if (!dnsNatActive) {
                    // Never leave CRYONEX_DNS redirecting UID UDP/53 to a closed listener port
                    runSu(buildNatDnsCleanupSnippet() + "true");
                }
            } else {
                dnsNatActive = false;
            }
            isRunning.set(true);
            if (ctx != null) startWatchdog(ctx);
            return true;
        }
        return false;
    }

    /**
     * Queries exact kernel packet counters across L3 IP, L4 Port, and L6/L7 String match rules.
     */
    public static void refreshStats() {
        if (!isRunning.get()) return;
        refreshStatsInternal(false);
    }

    private static boolean refreshStatsInternal(boolean allowReattach) {
        if (!allowReattach && !isRunning.get()) return false;
        String out = runSu("iptables -L " + CHAIN + " -v -n -x 2>/dev/null; echo ---V6---; ip6tables -L " + CHAIN + " -v -n -x 2>/dev/null");
        if (out.isEmpty()) return false;

        long blocked = 0;
        long allowed = 0;
        boolean sawChain = false;
        boolean inV6 = false;
        Map<String, Long> perRule = new LinkedHashMap<>();
        String[] lines = out.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.equals("---V6---")) {
                inV6 = true;
                continue;
            }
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
                boolean hasOpt = cols.length > 4 && "--".equals(cols[4]);
                int dstCol = (inV6 && !hasOpt) ? 7 : 8;
                if ("REJECT".equals(target) || "DROP".equals(target)) {
                    blocked += pkts;
                    if (pkts > 0) {
                        String key;
                        int strIdx = line.indexOf("STRING match");
                        if (strIdx >= 0) {
                            int q1 = line.indexOf('"', strIdx);
                            int q2 = (q1 >= 0) ? line.indexOf('"', q1 + 1) : -1;
                            String matched = (q1 >= 0 && q2 > q1) ? line.substring(q1 + 1, q2) : "domain";
                            if (matched.indexOf('|') >= 0) {
                                matched = decodeDnsWireHex(matched);
                            }
                            if (line.contains("dpt:443")) {
                                key = "[L6 SNI] " + matched;
                            } else if (line.contains("dpt:80")) {
                                key = "[L7 HTTP] " + matched;
                            } else {
                                key = "[L7 DNS] " + matched;
                            }
                        } else if (line.contains("dpt:")) {
                            int idx = line.indexOf("dpt:");
                            int end = idx + 4;
                            while (end < line.length() && Character.isDigit(line.charAt(end))) end++;
                            String portStr = line.substring(idx + 4, end);
                            if ("853".equals(portStr) && "TCP".equals(proto)) {
                                key = "[L7 DoT] TCP:853 (Private DNS)";
                            } else if ("443".equals(portStr) && "UDP".equals(proto)) {
                                key = "[L6 QUIC] UDP:443 (HTTP/3)";
                            } else if ("10012".equals(portStr) && "TCP".equals(proto)
                                    && cols.length > dstCol && !"0.0.0.0/0".equals(cols[dstCol])) {
                                key = "[L4 ACE] " + cols[dstCol] + ":10012";
                            } else if (("8013".equals(portStr) || "18081".equals(portStr) || "8085".equals(portStr)
                                    || "15692".equals(portStr) || "8088".equals(portStr) || "3031".equals(portStr))
                                    && "TCP".equals(proto) && cols.length > dstCol && !"0.0.0.0/0".equals(cols[dstCol])) {
                                key = "[L4 Telemetry] " + cols[dstCol] + ":" + portStr;
                            } else {
                                key = "[L4 " + proto + "] :" + portStr;
                            }
                        } else if (cols.length > dstCol && !"0.0.0.0/0".equals(cols[dstCol]) && !"::/0".equals(cols[dstCol])) {
                            String dstAddr = cols[dstCol];
                            String domTag = ShieldRulesStore.lookupDomainForIp(dstAddr);
                            key = domTag.isEmpty()
                                    ? ("[L3 IP] " + dstAddr)
                                    : ("[L3 IP] " + dstAddr + " (" + domTag + ")");
                        } else if (inV6 && cols.length > dstCol && "::/0".equals(cols[dstCol])) {
                            key = "[L3 IPv6 Leak]";
                        } else {
                            key = "[L4 " + proto + "]";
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
            blockedPackets.set(baseBlockedPackets.get() + blocked + dnsBlockedPackets.get());
            allowedPackets.set(baseAllowedPackets.get() + allowed);
            Map<String, Long> merged = new LinkedHashMap<>(baseRuleHits);
            for (Map.Entry<String, Long> e : perRule.entrySet()) {
                merged.merge(e.getKey(), e.getValue(), Long::sum);
            }
            for (Map.Entry<String, Long> e : dnsRuleHits.entrySet()) {
                merged.merge(e.getKey(), e.getValue(), Long::sum);
            }
            blockedRuleHits.clear();
            blockedRuleHits.putAll(merged);
            return true;
        } else {
            isRunning.set(false);
            return false;
        }
    }
}
