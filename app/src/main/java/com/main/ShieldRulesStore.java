package com.main;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persistent Layer-3 (IP / CIDR) and Layer-6/7 (TLS SNI + DNS Domain) rule store
 * shared by both RootIptablesFirewall (kernel) and CryonexFirewallService (VPN).
 */
public final class ShieldRulesStore {
    private static final String PREFS = "cryonex_shield_l3_l6_v1";
    private static final String KEY_IPS_JSON = "blocked_ips_json";
    private static final String KEY_DOMAINS_JSON = "blocked_domains_json";
    private static final String KEY_IP_PORTS_JSON = "blocked_ip_ports_json";
    private static final String KEY_REMOTE_VER = "remote_rules_ver";
    private static final String KEY_DEFAULTS_VER = "defaults_ver";
    private static final String KEY_IP_DEFAULTS_VER = "ip_defaults_ver";
    private static final int DEFAULTS_VERSION = 8;

    // Reverse lookup cache (IP -> Domain) populated by DNS/SNI parsers and domain->IP resolver
    private static final ConcurrentHashMap<String, String> IP_TO_DOMAIN_CACHE = new ConcurrentHashMap<>();

    // Hardcoded ACE fallback / HTTPDNS / probe IPs verified from libanort.so & DEX analysis
    public static final String[] DEFAULT_BLOCKED_IPS = {
            "150.109.0.38",      // libanort.so XOR-0x5A fallback ACE cloud IP (TCP:10012)
            "119.29.29.99",      // DNSPod Public HTTPDNS (bypasses UDP/53 & hosts sinkhole)
            "120.196.166.156"    // Subao telemetry/probe endpoint
    };

    // Safe default telemetry / crash-upload / analytics / anti-cheat-report domains
    // (never blocks login, matchmaking, voice, or CDN)
    public static final String[] DEFAULT_BLOCKED_DOMAINS = {
            "asia.csoversea.mbgame.anticheatexpert.com",
            "asia.cschannel.anticheatexpert.com",
            "nj.cschannel.anticheatexpert.com",
            "anticheatcloud.tencent.com",
            "down.anticheatexpert.com",
            "acs.anticheatexpert.com",
            "api.anticheatexpert.com",
            "data.anticheatexpert.com",
            "anticheatexpert.com",
            "down.qq.com",
            "dl.listdl.com",
            "log.igamecj.com",
            "live-log.igamecj.com",
            "analytics.igamecj.com",
            "report.igamecj.com",
            "monitor.igamecj.com",
            "audit.igamecj.com",
            "ad.igamecj.com",
            "reportcomplaintpubgm.iegcom.com",
            "cloud.gsdk.proximabeta.com",
            "security.proximabeta.com",
            "security.tencent.com",
            "tpstelemetry.tencent.com",
            "taps-api.tencent.com",
            "android.perfsight.wetest.net",
            "appsupport.qq.com",
            "tdm.oa.com",
            "android.bugly.qq.com",
            "crash.bugly.qq.com",
            "bugly.qq.com",
            "rqd.uu.qq.com",
            "crashsight.qq.com",
            "telemetry.crashsight.qq.com",
            "crashsight.wetest.net",
            "android.crashsight.wetest.net",
            "ios.crashsight.wetest.net",
            "crash2.gcloud.qq.com",
            "logupload.gcloud.qq.com",
            "report.gcloud.qq.com",
            "cloud.gcloud.qq.com",
            "tdos.gcloud.qq.com",
            "log.tdos.qq.com",
            "cloudctrl.gcloud.qq.com",
            "sngd.gcloud.qq.com",
            "tracer.gcloud.qq.com",
            "feedback.wh.gcloud.qq.com",
            "beacon.qq.com",
            "otheve.beacon.qq.com",
            "othstr.beacon.qq.com",
            "h.trace.qq.com",
            "c.trace.qq.com",
            "f.trace.qq.com",
            "v.trace.qq.com",
            "oth.eve.mdt.qq.com",
            "oth.str.mdt.qq.com",
            "mdt.qq.com",
            "tdid.m.qq.com",
            "tp.m.qq.com",
            "analytics.m.qq.com",
            "data.qq.com",
            "monitor.qq.com",
            "mtgs.qq.com",
            "sdkostrace.qq.com",
            "syzsdk.qq.com",
            "ac.tgc.qq.com",
            "acs.tgc.qq.com",
            "log.tgc.qq.com",
            "report.tgc.qq.com",
            "report.qq.com",
            "privacy.qq.com",
            "privacy.tencent.com",
            "tss.tencent.com",
            "log.tav.qq.com",
            "act.tencentyun.com",
            "logiservice.qcloud.com",
            "telemetry.pubgmobile.com",
            "report.pubgmobile.com",
            "log.pubgmobile.com",
            "shield.pubgmobile.com",
            "stats.pubgcorp.com",
            "firebaselogging-pa.googleapis.com",
            "firebaseremoteconfig.googleapis.com",
            "googleads.g.doubleclick.net",
            "api.helpshift.com",
            "exp.helpshift.com",
            "helpshift.me",
            "cloud.vmp.onezapp.com",
            "ac.anticheatexpert.com",
            "ace.tencent.com",
            "analytics.tencent.com",
            "analyze.tencent.com",
            "anti.tencent.com",
            "anticheat.me",
            "anticheat.net",
            "anticheat.report.com",
            "anticheat.tencent.com",
            "app-measurement.com",
            "audit.tencent.com",
            "cheatdetect.pubg.com",
            "crashlytics.com",
            "data.tencent.com",
            "datamining.tencent.com",
            "downanticheat.com",
            "fairplay.pubg.com",
            "feedback.tencent.com",
            "filescan.tencent.com",
            "firebaselogging.googleapis.com",
            "integrity.tencent.com",
            "log.tencent.com",
            "matchban.pubg.com",
            "monitor.tencent.com",
            "pubg.report.com",
            "punish.tencent.com",
            "report.tencent.com",
            "reportlog.cdn.qq.com",
            "restriction.pubg.com",
            "rootcheck.tencent.com",
            "sanction.tencent.com",
            "statics.tencent.com",
            "suspicious.pubg.com",
            "tamper.tencent.com",
            "tempban.tencent.com",
            "trace.tencent.com",
            "track.tencent.com",
            "verify.pubg.com",
            "verify.tencent.com",
            "violation.tencent.com",
            "vpncheck.tencent.com"
    };

    // Core PUBG login, lobby, patch, CDN & social auth domains that must NEVER be blocked
    private static final Set<String> PROTECTED_DOMAINS = new HashSet<>(Arrays.asList(
            "igamecj.com", "intlgame.com", "pubgmobile.com", "lobby.igamecj.com",
            "gcloud.pubgmobile.com", "gcloud.intlgame.com", "gcloud.qq.com",
            "game.pubgmobile.com", "api.pubgmobile.com", "www.pubgmobile.com",
            "download.pubgmobile.com", "file.igamecj.com", "config.igamecj.com",
            "updata.igamecj.com", "p.igamecj.com", "live.igamecj.com",
            "ig-us-notice.igamecj.com", "opensdk.tencent.com",
            "api.facebook.com", "graph.facebook.com", "b-api.facebook.com",
            "api.twitter.com", "abs.twimg.com", "android.googleapis.com",
            "fonts.googleapis.com", "qq.com", "tencent.com"
    ));

    public static boolean isSafeBlockableDomain(String raw) {
        if (raw == null) return false;
        String d = raw.trim().toLowerCase(Locale.US);
        if (d.startsWith("*.")) d = d.substring(2);
        if (d.isEmpty() || d.contains("*") || !d.contains(".") || d.length() < 4) return false;
        int lastDot = d.lastIndexOf('.');
        String tld = (lastDot >= 0 && lastDot + 1 < d.length()) ? d.substring(lastDot + 1) : "";
        if (tld.length() < 2) return false;
        boolean hasLetter = false;
        for (int i = 0; i < tld.length(); i++) {
            char c = tld.charAt(i);
            if (c >= 'a' && c <= 'z') hasLetter = true;
            else if (c < '0' || c > '9') return false;
        }
        return hasLetter && !PROTECTED_DOMAINS.contains(d);
    }

    private static boolean isPrivateOrReservedIpv4(int ip) {
        int a = (ip >>> 24) & 0xFF;
        int b = (ip >>> 16) & 0xFF;
        return (a == 10 || a == 127 || a == 0 || (a == 192 && b == 168)
                || (a == 172 && b >= 16 && b <= 31) || (a == 169 && b == 254));
    }

    public static final class IpPortRule {
        public final String ip;
        public final int port;
        public final String proto;

        public IpPortRule(String ip, int port, String proto) {
            this.ip = ip;
            this.port = port;
            this.proto = proto;
        }
    }

    public static final class ImportSummary {
        public final int addedDomains;
        public final int addedIpPorts;

        public ImportSummary(int addedDomains, int addedIpPorts) {
            this.addedDomains = addedDomains;
            this.addedIpPorts = addedIpPorts;
        }
    }

    public static final class CidrRule {
        public final String raw;
        public final int network;
        public final int mask;
        public final boolean validIpv4;

        public CidrRule(String raw, int network, int mask, boolean validIpv4) {
            this.raw = raw;
            this.network = network;
            this.mask = mask;
            this.validIpv4 = validIpv4;
        }

        public boolean matchesIpv4(int ip) {
            return validIpv4 && ((ip & mask) == network);
        }
    }

    private ShieldRulesStore() {}

    public static List<String> buildDefaultIps() {
        return new ArrayList<>(Arrays.asList(DEFAULT_BLOCKED_IPS));
    }

    public static List<String> loadBlockedIps(Context ctx) {
        if (ctx == null) return buildDefaultIps();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sp.contains(KEY_IPS_JSON)) {
            List<String> defs = buildDefaultIps();
            saveBlockedIps(ctx, defs);
            sp.edit().putInt(KEY_IP_DEFAULTS_VER, DEFAULTS_VERSION).apply();
            return defs;
        }
        String raw = sp.getString(KEY_IPS_JSON, "[]");
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {}
        int curIpDefVer = sp.getInt(KEY_IP_DEFAULTS_VER, 1);
        if (curIpDefVer < DEFAULTS_VERSION) {
            Set<String> merged = new LinkedHashSet<>(out);
            for (String ip : DEFAULT_BLOCKED_IPS) merged.add(ip);
            out = new ArrayList<>(merged);
            saveBlockedIps(ctx, out);
            sp.edit().putInt(KEY_IP_DEFAULTS_VER, DEFAULTS_VERSION).apply();
        }
        return out;
    }

    public static void saveBlockedIps(Context ctx, List<String> ips) {
        if (ctx == null || ips == null) return;
        JSONArray arr = new JSONArray();
        for (String s : ips) {
            if (s != null && !s.trim().isEmpty()) arr.put(s.trim());
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_IPS_JSON, arr.toString()).apply();
    }

    public static void addBlockedIp(Context ctx, String ipOrCidr) {
        if (ctx == null || ipOrCidr == null) return;
        String clean = ipOrCidr.trim();
        if (clean.isEmpty()) return;
        List<String> list = loadBlockedIps(ctx);
        for (String existing : list) {
            if (existing.equalsIgnoreCase(clean)) return;
        }
        list.add(clean);
        saveBlockedIps(ctx, list);
    }

    public static void removeBlockedIpAt(Context ctx, int idx) {
        List<String> list = loadBlockedIps(ctx);
        if (idx >= 0 && idx < list.size()) {
            list.remove(idx);
            saveBlockedIps(ctx, list);
        }
    }

    public static List<String> buildDefaultDomains() {
        return new ArrayList<>(Arrays.asList(DEFAULT_BLOCKED_DOMAINS));
    }

    public static List<String> loadBlockedDomains(Context ctx) {
        if (ctx == null) return buildDefaultDomains();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!sp.contains(KEY_DOMAINS_JSON)) {
            List<String> defs = buildDefaultDomains();
            saveBlockedDomains(ctx, defs);
            sp.edit().putInt(KEY_DEFAULTS_VER, DEFAULTS_VERSION).apply();
            return defs;
        }
        String raw = sp.getString(KEY_DOMAINS_JSON, "[]");
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim().toLowerCase(Locale.US);
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {}
        int curDefVer = sp.getInt(KEY_DEFAULTS_VER, 1);
        if (curDefVer < DEFAULTS_VERSION) {
            Set<String> merged = new LinkedHashSet<>(out);
            for (String d : DEFAULT_BLOCKED_DOMAINS) merged.add(d);
            out = new ArrayList<>(merged);
            saveBlockedDomains(ctx, out);
            sp.edit().putInt(KEY_DEFAULTS_VER, DEFAULTS_VERSION).apply();
        }
        return out;
    }

    public static void saveBlockedDomains(Context ctx, List<String> domains) {
        if (ctx == null || domains == null) return;
        JSONArray arr = new JSONArray();
        for (String s : domains) {
            if (s != null && !s.trim().isEmpty()) arr.put(s.trim().toLowerCase(Locale.US));
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_DOMAINS_JSON, arr.toString()).apply();
    }

    public static void addBlockedDomain(Context ctx, String domain) {
        if (ctx == null || domain == null) return;
        String clean = domain.trim().toLowerCase(Locale.US);
        if (clean.startsWith("https://")) clean = clean.substring(8);
        if (clean.startsWith("http://")) clean = clean.substring(7);
        int slash = clean.indexOf('/');
        if (slash > 0) clean = clean.substring(0, slash);
        if (clean.isEmpty()) return;
        List<String> list = loadBlockedDomains(ctx);
        for (String existing : list) {
            if (existing.equalsIgnoreCase(clean)) return;
        }
        list.add(clean);
        saveBlockedDomains(ctx, list);
    }

    public static void removeBlockedDomainAt(Context ctx, int idx) {
        List<String> list = loadBlockedDomains(ctx);
        if (idx >= 0 && idx < list.size()) {
            list.remove(idx);
            saveBlockedDomains(ctx, list);
        }
    }

    public static List<IpPortRule> loadBlockedIpPorts(Context ctx) {
        List<IpPortRule> out = new ArrayList<>();
        if (ctx == null) return out;
        String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_IP_PORTS_JSON, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String ip = o.optString("ip", "").trim();
                int port = o.optInt("port", -1);
                String proto = "udp".equalsIgnoreCase(o.optString("proto", "tcp")) ? "udp" : "tcp";
                if (!ip.isEmpty() && port >= 1 && port <= 65535 && parseIpv4Cidr(ip) != null) {
                    out.add(new IpPortRule(ip, port, proto));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static void saveBlockedIpPorts(Context ctx, List<IpPortRule> rules) {
        if (ctx == null) return;
        JSONArray arr = new JSONArray();
        if (rules != null) {
            for (IpPortRule r : rules) {
                if (r == null) continue;
                try {
                    JSONObject o = new JSONObject();
                    o.put("ip", r.ip);
                    o.put("port", r.port);
                    o.put("proto", r.proto);
                    arr.put(o);
                } catch (Exception ignored) {}
            }
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_IP_PORTS_JSON, arr.toString()).apply();
    }

    public static ImportSummary importCryonexFilterJson(Context ctx, String jsonText, String targetPkg) throws Exception {
        JSONObject root = new JSONObject(jsonText);
        JSONArray filters = root.optJSONArray("filters");
        if (filters == null) throw new IllegalArgumentException("Missing 'filters' array.");

        Set<String> domains = new LinkedHashSet<>(loadBlockedDomains(ctx));
        List<IpPortRule> ipPorts = new ArrayList<>();
        Set<String> ipPortDedup = new HashSet<>();
        int domAdded = 0, ipPortAdded = 0;

        for (int i = 0; i < filters.length(); i++) {
            JSONObject f = filters.optJSONObject(i);
            if (f == null) continue;
            String pkg = f.optString("pkg1Name", "").trim();
            if (!"*".equals(pkg) && !pkg.equals(targetPkg)) continue;
            if (!"deny".equalsIgnoreCase(f.optString("wifi", "")) || !"deny".equalsIgnoreCase(f.optString("mobile", ""))) continue;

            String server = f.optString("server", "").trim();
            int port = f.optInt("port", -1);
            String proto = "udp".equalsIgnoreCase(f.optString("proto", "tcp")) ? "udp" : "tcp";
            if ("*".equals(server)) continue;

            for (String token : server.split(",")) {
                String t = token.trim();
                if (t.isEmpty()) continue;
                int sp = t.indexOf(' ');
                if (sp > 0) t = t.substring(0, sp).trim();
                CidrRule cidr = parseIpv4Cidr(t);
                if (cidr != null) {
                    if (isPrivateOrReservedIpv4(cidr.network) || port < 1 || port > 65535) continue;
                    // Never block essential match/login ports (443, 80, 17500, 17000, 10013, 3013, 53) globally via raw JSON
                    if (port == 53 || port == 80 || port == 443 || port == 3013 || port == 10013 || port == 17000 || port == 17500) continue;
                    String k = proto + "|" + t + "|" + port;
                    if (ipPortDedup.add(k)) {
                        ipPorts.add(new IpPortRule(t, port, proto));
                        ipPortAdded++;
                    }
                } else {
                    String clean = t.toLowerCase(Locale.US);
                    if (clean.startsWith("https://")) clean = clean.substring(8);
                    if (clean.startsWith("http://")) clean = clean.substring(7);
                    int sl = clean.indexOf('/');
                    if (sl > 0) clean = clean.substring(0, sl);
                    int co = clean.indexOf(':');
                    if (co > 0) clean = clean.substring(0, co);
                    if (isSafeBlockableDomain(clean) && domains.add(clean)) {
                        domAdded++;
                    }
                }
            }
        }
        saveBlockedDomains(ctx, new ArrayList<>(domains));
        saveBlockedIpPorts(ctx, ipPorts);
        return new ImportSummary(domAdded, ipPortAdded);
    }

    public static void resetDefaults(Context ctx) {
        saveBlockedIps(ctx, buildDefaultIps());
        saveBlockedDomains(ctx, buildDefaultDomains());
        saveBlockedIpPorts(ctx, new ArrayList<>());
        if (ctx != null) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putInt(KEY_DEFAULTS_VER, DEFAULTS_VERSION)
                    .putInt(KEY_IP_DEFAULTS_VER, DEFAULTS_VERSION)
                    .apply();
        }
    }

    public static List<CidrRule> compileIpv4Cidrs(List<String> rawList) {
        List<CidrRule> out = new ArrayList<>();
        if (rawList == null) return out;
        for (String s : rawList) {
            CidrRule r = parseIpv4Cidr(s);
            if (r != null) out.add(r);
        }
        return out;
    }

    public static CidrRule parseIpv4Cidr(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.contains(":")) return null; // IPv6 handled via ip6tables
        String ipPart = s;
        int prefix = 32;
        int slash = s.indexOf('/');
        if (slash > 0) {
            ipPart = s.substring(0, slash).trim();
            try {
                prefix = Integer.parseInt(s.substring(slash + 1).trim());
            } catch (NumberFormatException e) {
                return null;
            }
            if (prefix < 0 || prefix > 32) return null;
        }
        String[] octs = ipPart.split("\\.");
        if (octs.length != 4) return null;
        int ip = 0;
        try {
            for (int i = 0; i < 4; i++) {
                int o = Integer.parseInt(octs[i]);
                if (o < 0 || o > 255) return null;
                ip = (ip << 8) | o;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        int mask = (prefix == 0) ? 0 : (0xFFFFFFFF << (32 - prefix));
        return new CidrRule(s, ip & mask, mask, true);
    }

    public static boolean isValidIpOrCidr(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty() || t.length() > 64) return false;
        if (parseIpv4Cidr(t) != null) return true;
        // Basic IPv6/CIDR validation for ip6tables
        return t.matches("[0-9a-fA-F:]+(/[0-9]{1,3})?");
    }

    public static boolean isIpv4Blocked(List<CidrRule> rules, int dstIp) {
        if (rules == null || rules.isEmpty()) return false;
        for (CidrRule r : rules) {
            if (r.matchesIpv4(dstIp)) return true;
        }
        return false;
    }

    public static boolean isDomainBlocked(List<String> domains, String host) {
        if (domains == null || domains.isEmpty() || host == null || host.isEmpty()) return false;
        String h = host.trim().toLowerCase(Locale.US);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        for (String d : domains) {
            if (d == null || d.isEmpty()) continue;
            if (h.equals(d) || h.endsWith("." + d)) return true;
        }
        return false;
    }

    public static void rememberIpDomain(String ip, String domain) {
        if (ip == null || ip.isEmpty() || domain == null || domain.isEmpty()) return;
        String cleanIp = ip.trim();
        String cleanDom = domain.trim().toLowerCase(Locale.US);
        if (cleanDom.endsWith(".")) cleanDom = cleanDom.substring(0, cleanDom.length() - 1);
        if (cleanIp.isEmpty() || cleanDom.isEmpty()) return;
        if (IP_TO_DOMAIN_CACHE.size() > 1024) {
            IP_TO_DOMAIN_CACHE.clear();
        }
        IP_TO_DOMAIN_CACHE.put(cleanIp, cleanDom);
    }

    public static String lookupDomainForIp(String ip) {
        if (ip == null || ip.isEmpty()) return "";
        String key = ip.trim();
        int slash = key.indexOf('/');
        if (slash > 0) key = key.substring(0, slash);
        String dom = IP_TO_DOMAIN_CACHE.get(key);
        return dom != null ? dom : "";
    }

    /**
     * Resolves blocked telemetry domains to live IPv4/IPv6 addresses in parallel (capped to a fast
     * 2.5s budget so Shield arming never stalls on slow/unreachable mobile DNS).
     */
    public static List<String> resolveDomainsToIps(List<String> domains) {
        if (domains == null || domains.isEmpty()) return new ArrayList<>();
        int limit = Math.min(domains.size(), 128);
        List<String> validDoms = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            String dom = domains.get(i);
            if (dom != null && dom.length() >= 4) validDoms.add(dom);
        }
        if (validDoms.isEmpty()) return new ArrayList<>();

        final Set<String> resolved = java.util.Collections.synchronizedSet(new LinkedHashSet<>());
        int threads = Math.min(8, validDoms.size());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        for (final String dom : validDoms) {
            pool.submit(() -> {
                try {
                    InetAddress[] addrs = InetAddress.getAllByName(dom);
                    if (addrs == null) return;
                    int perDom = 0;
                    for (InetAddress a : addrs) {
                        if (a == null || a.isAnyLocalAddress() || a.isLoopbackAddress()) continue;
                        String hostAddr = a.getHostAddress();
                        if (hostAddr == null || hostAddr.isEmpty()) continue;
                        int pct = hostAddr.indexOf('%');
                        if (pct > 0) hostAddr = hostAddr.substring(0, pct);
                        if ("0.0.0.0".equals(hostAddr) || "::".equals(hostAddr)) continue;
                        rememberIpDomain(hostAddr, dom);
                        resolved.add(hostAddr);
                        if (++perDom >= 4) break;
                    }
                } catch (Throwable ignored) {}
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(2500L, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        pool.shutdownNow();
        synchronized (resolved) {
            return new ArrayList<>(resolved);
        }
    }

    public static int getSyncedRemoteVersion(Context ctx) {
        if (ctx == null) return 0;
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_REMOTE_VER, 0);
    }

    /**
     * Applies OTA remote Shield rules pushed from cryonex-auth (/api/app-config -> shield_rules).
     * Returns true if a newer rules version was synced and applied.
     */
    public static boolean applyRemoteShieldRules(Context ctx, JSONObject sr) {
        if (ctx == null || sr == null) return false;
        int remoteVer = sr.optInt("version", 0);
        if (remoteVer <= 0) return false;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int localVer = sp.getInt(KEY_REMOTE_VER, 0);
        if (remoteVer <= localVer) {
            CryonexConfig.remoteShieldRulesVersion = localVer;
            return false;
        }

        boolean isCustom = (CryonexConfig.shieldProfile == CryonexConfig.SHIELD_PROFILE_CUSTOM);

        // 1. Domains
        JSONArray domArr = sr.optJSONArray("domains");
        if (domArr != null) {
            Set<String> merged = new LinkedHashSet<>();
            if (isCustom) merged.addAll(loadBlockedDomains(ctx));
            for (int i = 0; i < domArr.length(); i++) {
                String d = domArr.optString(i, "").trim().toLowerCase(Locale.US);
                if (d.length() >= 4 && d.contains(".")) merged.add(d);
            }
            if (!merged.isEmpty()) saveBlockedDomains(ctx, new ArrayList<>(merged));
        }

        // 2. IPs / CIDRs
        JSONArray ipArr = sr.optJSONArray("ips");
        if (ipArr != null) {
            Set<String> merged = new LinkedHashSet<>();
            if (isCustom) merged.addAll(loadBlockedIps(ctx));
            for (int i = 0; i < ipArr.length(); i++) {
                String ip = ipArr.optString(i, "").trim();
                if (isValidIpOrCidr(ip)) merged.add(ip);
            }
            saveBlockedIps(ctx, new ArrayList<>(merged));
        }

        // 3. Layer-4 Deny TCP & UDP ports
        JSONArray tcpArr = sr.optJSONArray("deny_tcp_ports");
        JSONArray udpArr = sr.optJSONArray("deny_udp_ports");
        if (tcpArr != null || udpArr != null) {
            List<FirewallRuleStore.PortRule> nextRules = new ArrayList<>();
            Set<String> dedup = new LinkedHashSet<>();
            if (isCustom) {
                for (FirewallRuleStore.PortRule r : FirewallRuleStore.loadRules(ctx)) {
                    if (r == null) continue;
                    String k = r.proto + ":" + r.port + ":" + (r.isDeny ? "D" : "A");
                    if (dedup.add(k)) nextRules.add(r);
                }
            } else {
                for (int p : FirewallRuleStore.DEFAULT_ALLOW_TCP_PORTS) {
                    String k = "tcp:" + p + ":A";
                    if (dedup.add(k)) nextRules.add(new FirewallRuleStore.PortRule("tcp", p, true, true, false));
                }
            }
            if (tcpArr != null) {
                for (int i = 0; i < tcpArr.length(); i++) {
                    int p = tcpArr.optInt(i, -1);
                    if (p >= 1 && p <= 65535 && dedup.add("tcp:" + p + ":D")) {
                        nextRules.add(new FirewallRuleStore.PortRule("tcp", p, false, false, true));
                    }
                }
            }
            if (udpArr != null) {
                for (int i = 0; i < udpArr.length(); i++) {
                    int p = udpArr.optInt(i, -1);
                    if (p >= 1 && p <= 65535 && dedup.add("udp:" + p + ":D")) {
                        nextRules.add(new FirewallRuleStore.PortRule("udp", p, false, false, true));
                    }
                }
            }
            if (!isCustom && dedup.add("tcp:0:D")) {
                nextRules.add(new FirewallRuleStore.PortRule("tcp", 0, false, false, true));
            }
            if (!nextRules.isEmpty()) FirewallRuleStore.saveRules(ctx, nextRules);
        }

        // 4. Optional forced DoT / QUIC guard
        if (sr.optBoolean("force_dot_quic", false) && !CryonexConfig.shieldBlockDotQuic) {
            CryonexConfig.shieldBlockDotQuic = true;
            CryonexConfig.save(ctx);
        }

        sp.edit().putInt(KEY_REMOTE_VER, remoteVer).apply();
        CryonexConfig.remoteShieldRulesVersion = remoteVer;
        CryonexConfig.save(ctx);
        return true;
    }

    /**
     * Layer-6 TLS ClientHello SNI (Server Name Indication, extension 0x0000) extractor.
     * Inspects encrypted HTTPS handshake metadata without decrypting traffic.
     */
    public static String extractTlsSni(byte[] pkt, int offset, int len) {
        if (pkt == null || len < 43 || offset < 0 || offset + len > pkt.length) return null;
        // Record header: ContentType=0x16 (Handshake), Version=0x03 0x00..0x04
        if ((pkt[offset] & 0xFF) != 0x16 || (pkt[offset + 1] & 0xFF) != 0x03) return null;
        int pos = offset + 5;
        int end = offset + len;
        if (pos + 4 > end) return null;
        // HandshakeType=0x01 (ClientHello)
        if ((pkt[pos] & 0xFF) != 0x01) return null;
        pos += 4; // type(1) + length(3)
        pos += 2 + 32; // client_version(2) + random(32)
        if (pos + 1 > end) return null;
        int sessLen = pkt[pos] & 0xFF;
        pos += 1 + sessLen;
        if (pos + 2 > end) return null;
        int cipherLen = ((pkt[pos] & 0xFF) << 8) | (pkt[pos + 1] & 0xFF);
        pos += 2 + cipherLen;
        if (pos + 1 > end) return null;
        int compLen = pkt[pos] & 0xFF;
        pos += 1 + compLen;
        if (pos + 2 > end) return null;
        int extTotalLen = ((pkt[pos] & 0xFF) << 8) | (pkt[pos + 1] & 0xFF);
        pos += 2;
        int extEnd = Math.min(end, pos + extTotalLen);
        while (pos + 4 <= extEnd) {
            int extType = ((pkt[pos] & 0xFF) << 8) | (pkt[pos + 1] & 0xFF);
            int extLen  = ((pkt[pos + 2] & 0xFF) << 8) | (pkt[pos + 3] & 0xFF);
            pos += 4;
            if (pos + extLen > extEnd) break;
            if (extType == 0x0000 && extLen >= 5) {
                int listLen = ((pkt[pos] & 0xFF) << 8) | (pkt[pos + 1] & 0xFF);
                int sp = pos + 2;
                int sEnd = Math.min(pos + extLen, sp + listLen);
                while (sp + 3 <= sEnd) {
                    int nameType = pkt[sp] & 0xFF;
                    int nameLen = ((pkt[sp + 1] & 0xFF) << 8) | (pkt[sp + 2] & 0xFF);
                    sp += 3;
                    if (sp + nameLen > sEnd) break;
                    if (nameType == 0 && nameLen > 0 && nameLen <= 253) {
                        return new String(pkt, sp, nameLen).toLowerCase(Locale.US);
                    }
                    sp += nameLen;
                }
            }
            pos += extLen;
        }
        return null;
    }

    /**
     * Layer-7 DNS UDP/53 query QNAME extractor.
     */
    public static String extractDnsQueryName(byte[] pkt, int offset, int len) {
        if (pkt == null || len < 17 || offset < 0 || offset + len > pkt.length) return null;
        int pos = offset + 12; // Skip 12-byte DNS header
        int end = offset + len;
        StringBuilder name = new StringBuilder(64);
        int safety = 0;
        while (pos < end && safety++ < 64) {
            int labelLen = pkt[pos++] & 0xFF;
            if (labelLen == 0) break;
            if ((labelLen & 0xC0) != 0 || pos + labelLen > end) return null;
            if (name.length() > 0) name.append('.');
            for (int i = 0; i < labelLen; i++) {
                char c = (char) (pkt[pos++] & 0xFF);
                if (c < 33 || c > 126) return null;
                name.append(Character.toLowerCase(c));
            }
        }
        return name.length() > 0 ? name.toString() : null;
    }
}
