package com.main;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persistent TCP/UDP port rule store for CryonexFirewallService.
 * Pre-loads the default WiFi + Mobile TCP port rules:
 *   ALLOW (WiFi + Mobile, TCP): 17500, 430, 1999, 0
 *   DENY  (WiFi + Mobile, TCP): 600, 8085, 8086, 9999, 0
 */
public final class FirewallRuleStore {
    private static final String PREFS = "cryonex_fw_rules_v1";
    private static final String KEY_RULES_JSON = "rules_json";

    public static final int[] DEFAULT_ALLOW_TCP_PORTS = {17500, 430, 1999, 0};
    public static final int[] DEFAULT_DENY_TCP_PORTS  = {600, 8085, 8086, 9999, 0};

    public static final class PortRule {
        public final String proto;     // "tcp" or "udp"
        public final int port;         // 0..65535 (0 = wildcard/default entry)
        public final boolean allowWifi;
        public final boolean allowMobile;
        public final boolean isDeny;   // true = DENY, false = ALLOW

        public PortRule(String proto, int port, boolean allowWifi, boolean allowMobile, boolean isDeny) {
            this.proto = (proto == null || proto.isEmpty()) ? "tcp" : proto.toLowerCase();
            this.port = port;
            this.allowWifi = allowWifi;
            this.allowMobile = allowMobile;
            this.isDeny = isDeny;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("proto", proto);
                o.put("port", port);
                o.put("wifi", isDeny ? "deny" : (allowWifi ? "allow" : "deny"));
                o.put("mobile", isDeny ? "deny" : (allowMobile ? "allow" : "deny"));
                o.put("action", isDeny ? "deny" : "allow");
            } catch (Exception ignored) {}
            return o;
        }

        public static PortRule fromJson(JSONObject o) {
            if (o == null) return null;
            String proto = o.optString("proto", "tcp");
            int port = o.optInt("port", -1);
            if (port < 0 || port > 65535) return null;
            String action = o.optString("action", "");
            String wifi = o.optString("wifi", "allow");
            String mobile = o.optString("mobile", "allow");
            boolean deny = "deny".equalsIgnoreCase(action)
                    || ("deny".equalsIgnoreCase(wifi) && "deny".equalsIgnoreCase(mobile));
            boolean w = !"deny".equalsIgnoreCase(wifi);
            boolean m = !"deny".equalsIgnoreCase(mobile);
            return new PortRule(proto, port, w, m, deny);
        }

        public String formatDisplay() {
            return (isDeny ? "DENY  " : "ALLOW ") + proto.toUpperCase()
                    + " :" + port + " (WiFi + Mobile)";
        }
    }

    private FirewallRuleStore() {}

    public static List<PortRule> buildDefaultRules() {
        List<PortRule> list = new ArrayList<>();
        for (int p : DEFAULT_ALLOW_TCP_PORTS) {
            list.add(new PortRule("tcp", p, true, true, false));
        }
        for (int p : DEFAULT_DENY_TCP_PORTS) {
            list.add(new PortRule("tcp", p, false, false, true));
        }
        return list;
    }

    public static List<PortRule> loadRules(Context ctx) {
        if (ctx == null) return buildDefaultRules();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_RULES_JSON, "");
        if (raw == null || raw.isEmpty()) {
            List<PortRule> defaults = buildDefaultRules();
            saveRules(ctx, defaults);
            return defaults;
        }
        List<PortRule> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                PortRule r = PortRule.fromJson(arr.optJSONObject(i));
                if (r != null) out.add(r);
            }
        } catch (Exception ignored) {}
        if (out.isEmpty()) {
            out = buildDefaultRules();
            saveRules(ctx, out);
        }
        return out;
    }

    public static void saveRules(Context ctx, List<PortRule> rules) {
        if (ctx == null || rules == null) return;
        JSONArray arr = new JSONArray();
        for (PortRule r : rules) {
            if (r != null) arr.put(r.toJson());
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_RULES_JSON, arr.toString())
                .apply();
    }

    public static void resetDefaults(Context ctx) {
        saveRules(ctx, buildDefaultRules());
    }

    public static void addRule(Context ctx, PortRule rule) {
        if (ctx == null || rule == null) return;
        List<PortRule> rules = loadRules(ctx);
        rules.add(rule);
        saveRules(ctx, rules);
    }

    public static void removeRuleAt(Context ctx, int index) {
        if (ctx == null) return;
        List<PortRule> rules = loadRules(ctx);
        if (index >= 0 && index < rules.size()) {
            rules.remove(index);
            saveRules(ctx, rules);
        }
    }

    /**
     * Evaluates an outgoing TCP connection to destPort on WiFi or Mobile.
     * Priority:
     *   1. Specific non-zero DENY port rules (e.g. 600, 8085, 8086, 9999) always block.
     *   2. Specific non-zero ALLOW port rules (e.g. 17500, 430, 1999) always allow.
     *   3. Port 0 entries act as literal port-0 / default fallback (normal game/HTTPS ports allowed).
     */
    public static boolean isTcpAllowed(List<PortRule> rules, int destPort, boolean isWifi) {
        return isPortAllowed(rules, "tcp", destPort, isWifi);
    }

    public static boolean isPortAllowed(List<PortRule> rules, String proto, int destPort, boolean isWifi) {
        if (rules == null || rules.isEmpty()) return true;
        String p = (proto == null || proto.isEmpty()) ? "tcp" : proto.toLowerCase();
        if (destPort <= 0) {
            for (PortRule r : rules) {
                if (!p.equals(r.proto) || r.port != 0) continue;
                if (r.isDeny) return false;
                return isWifi ? r.allowWifi : r.allowMobile;
            }
            return true;
        }
        // Pass 1: explicit non-zero DENY rules take highest priority
        for (PortRule r : rules) {
            if (!p.equals(r.proto) || r.port != destPort) continue;
            if (r.isDeny) return false;
        }
        // Pass 2: explicit non-zero ALLOW rules
        for (PortRule r : rules) {
            if (!p.equals(r.proto) || r.port != destPort) continue;
            if (!r.isDeny) return isWifi ? r.allowWifi : r.allowMobile;
        }
        return true;
    }

    public static String summarizeRules(List<PortRule> rules) {
        StringBuilder allow = new StringBuilder();
        StringBuilder deny = new StringBuilder();
        for (PortRule r : rules) {
            String tag = "udp".equals(r.proto) ? ("U:" + r.port) : String.valueOf(r.port);
            if (r.isDeny) {
                if (deny.length() > 0) deny.append(",");
                deny.append(tag);
            } else {
                if (allow.length() > 0) allow.append(",");
                allow.append(tag);
            }
        }
        return "ALLOW [" + allow + "] • DENY [" + deny + "]";
    }
}
