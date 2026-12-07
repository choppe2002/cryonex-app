package com.main;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Persistent Layer-7 Lua packet-name rule store and native config bridge
 * for Cryonex's in-process NetUtil.SendPacket filter.
 */
public final class PacketShieldStore {
    private static final String PREFS = "cryonex_packet_shield_v1";
    private static final String KEY_RULES_JSON = "blocked_packets_json";
    private static final String KEY_EXACT_MATCH = "exact_match";
    private static final String KEY_RVA_EXTRA = "rva_extra_lines";

    public static final String CONFIG_FILE_NAME = "packet_shield.cfg";
    public static final String STATS_FILE_NAME  = "packet_shield_stats.txt";

    public static final String[] DEFAULT_BLOCKED_PACKETS = {
            "TssSdkReport",
            "AntiCheatReport",
            "OperationalStats",
            "TssDataReport",
            "SendTssData",
            "ClientLogReport",
            "SecurityReport",
            "ReportCheat"
    };

    public static final class LiveStats {
        public String status = "OFF";
        public String module = "none";
        public long blocked = 0;
        public long allowed = 0;
        public String lastBlocked = "none";
        public final List<String> blockedItems = new ArrayList<>();
    }

    private PacketShieldStore() {}

    public static List<String> buildDefaultRules() {
        return new ArrayList<>(Arrays.asList(DEFAULT_BLOCKED_PACKETS));
    }

    public static List<String> loadRules(Context ctx) {
        if (ctx == null) return buildDefaultRules();
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_RULES_JSON, "");
        if (raw == null || raw.isEmpty()) {
            List<String> defaults = buildDefaultRules();
            saveRules(ctx, defaults);
            return defaults;
        }
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String name = arr.optString(i, "").trim();
                if (!name.isEmpty()) out.add(name);
            }
        } catch (Exception ignored) {}
        if (out.isEmpty()) {
            out = buildDefaultRules();
            saveRules(ctx, out);
        }
        return out;
    }

    public static void saveRules(Context ctx, List<String> rules) {
        if (ctx == null || rules == null) return;
        JSONArray arr = new JSONArray();
        for (String r : rules) {
            if (r != null) {
                String t = r.trim();
                if (!t.isEmpty()) arr.put(t);
            }
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_RULES_JSON, arr.toString())
                .apply();
    }

    public static boolean isExactMatch(Context ctx) {
        if (ctx == null) return false;
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_EXACT_MATCH, false);
    }

    public static void setExactMatch(Context ctx, boolean exact) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_EXACT_MATCH, exact)
                .apply();
    }

    public static String getRvaOverrides(Context ctx) {
        if (ctx == null) return "";
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_RVA_EXTRA, "");
    }

    public static void setRvaOverrides(Context ctx, String lines) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_RVA_EXTRA, lines == null ? "" : lines.trim())
                .apply();
    }

    public static void addRule(Context ctx, String packetName) {
        if (ctx == null || packetName == null) return;
        String clean = packetName.trim();
        if (clean.isEmpty()) return;
        List<String> rules = loadRules(ctx);
        for (String existing : rules) {
            if (existing.equalsIgnoreCase(clean)) return;
        }
        rules.add(clean);
        saveRules(ctx, rules);
    }

    public static void removeRuleAt(Context ctx, int index) {
        if (ctx == null) return;
        List<String> rules = loadRules(ctx);
        if (index >= 0 && index < rules.size()) {
            rules.remove(index);
            saveRules(ctx, rules);
        }
    }

    public static void resetDefaults(Context ctx) {
        saveRules(ctx, buildDefaultRules());
    }

    public static String summarizeRules(List<String> rules) {
        if (rules == null || rules.isEmpty()) return "BLOCK [None]";
        StringBuilder sb = new StringBuilder("BLOCK [");
        int limit = Math.min(rules.size(), 4);
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append(", ");
            sb.append(rules.get(i));
        }
        if (rules.size() > limit) {
            sb.append(" +").append(rules.size() - limit).append(" more");
        }
        sb.append("]");
        return sb.toString();
    }

    /**
     * Writes packet_shield.cfg to app filesDir (same UID as Bcore guest container)
     * so libblackbox.so loads rules automatically on guest startup.
     */
    public static void syncNativeConfig(Context ctx, boolean enabled) {
        if (ctx == null) return;
        File cfgFile = new File(ctx.getFilesDir(), CONFIG_FILE_NAME);
        List<String> rules = loadRules(ctx);
        boolean exact = isExactMatch(ctx);
        String rvaExtra = getRvaOverrides(ctx);

        StringBuilder sb = new StringBuilder();
        sb.append("# Cryonex Layer-7 Lua Packet Shield Config\n");
        sb.append("enabled=").append(enabled ? "1" : "0").append('\n');
        sb.append("match_mode=").append(exact ? "exact" : "contains").append('\n');
        for (String r : rules) {
            if (r != null && !r.trim().isEmpty()) {
                sb.append("block=").append(r.trim()).append('\n');
            }
        }
        if (rvaExtra != null && !rvaExtra.isEmpty()) {
            sb.append("# Optional RVA overrides for stripped builds\n");
            sb.append(rvaExtra).append('\n');
        }

        try (FileOutputStream fos = new FileOutputStream(cfgFile, false)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}

        if (!enabled) {
            clearLiveStats(ctx);
        }
    }

    public static void clearLiveStats(Context ctx) {
        if (ctx == null) return;
        File statsFile = new File(ctx.getFilesDir(), STATS_FILE_NAME);
        if (statsFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            statsFile.delete();
        }
    }

    public static LiveStats readLiveStats(Context ctx) {
        LiveStats st = new LiveStats();
        if (ctx == null) return st;
        File statsFile = new File(ctx.getFilesDir(), STATS_FILE_NAME);
        if (!statsFile.exists()) return st;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(statsFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                if ("status".equals(k)) {
                    st.status = v;
                } else if ("module".equals(k)) {
                    st.module = v;
                } else if ("blocked".equals(k)) {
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
        } catch (Throwable ignored) {}
        return st;
    }
}
