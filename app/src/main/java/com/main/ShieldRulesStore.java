package com.main;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Persistent Layer-3 (IP / CIDR) and Layer-6/7 (TLS SNI + DNS Domain) rule store
 * shared by both RootIptablesFirewall (kernel) and CryonexFirewallService (VPN).
 */
public final class ShieldRulesStore {
    private static final String PREFS = "cryonex_shield_l3_l6_v1";
    private static final String KEY_IPS_JSON = "blocked_ips_json";
    private static final String KEY_DOMAINS_JSON = "blocked_domains_json";

    // Safe default telemetry / crash-upload domains (never blocks login, matchmaking, or CDN)
    public static final String[] DEFAULT_BLOCKED_DOMAINS = {
            "android.bugly.qq.com",
            "rqd.uu.qq.com",
            "crashsight.qq.com",
            "telemetry.crashsight.qq.com",
            "beacon.qq.com",
            "h.trace.qq.com",
            "otheve.beacon.qq.com",
            "othstr.beacon.qq.com"
    };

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

    public static List<String> loadBlockedIps(Context ctx) {
        if (ctx == null) return new ArrayList<>();
        String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_IPS_JSON, "[]");
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {}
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

    public static void resetDefaults(Context ctx) {
        saveBlockedIps(ctx, new ArrayList<>());
        saveBlockedDomains(ctx, buildDefaultDomains());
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
