// CryonexApp/app/src/main/java/com/main/PakInstallRecords.java
package com.main;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Tracks installed Pak+Lua files and optional backups for clean 1-tap Restore/Uninstall.
 */
public final class PakInstallRecords {
    private static final String PREFS = "cryonex_pak_records";
    private static final String KEY_JSON = "records_json";

    public static final class Entry {
        public final String targetPath;
        public final String backupPath;

        public Entry(String targetPath, String backupPath) {
            this.targetPath = targetPath != null ? targetPath : "";
            this.backupPath = backupPath != null ? backupPath : "";
        }
    }

    public static final class RecordSet {
        public final String packageName;
        public final long installedAtMs;
        public final List<Entry> entries;

        public RecordSet(String packageName, long installedAtMs, List<Entry> entries) {
            this.packageName = packageName != null ? packageName : "";
            this.installedAtMs = installedAtMs;
            this.entries = entries != null ? entries : new ArrayList<>();
        }
    }

    private PakInstallRecords() {}

    public static void save(Context ctx, String pkg, List<Entry> entries) {
        if (ctx == null) return;
        try {
            JSONObject root = new JSONObject();
            root.put("pkg", pkg != null ? pkg : "");
            root.put("ts", System.currentTimeMillis());
            JSONArray arr = new JSONArray();
            for (Entry e : entries) {
                JSONObject o = new JSONObject();
                o.put("target", e.targetPath);
                o.put("backup", e.backupPath);
                arr.put(o);
            }
            root.put("entries", arr);
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_JSON, root.toString())
                    .apply();
        } catch (Throwable ignored) {}
    }

    public static RecordSet load(Context ctx) {
        if (ctx == null) return null;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_JSON, "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(raw);
            String pkg = root.optString("pkg", "");
            long ts = root.optLong("ts", 0L);
            JSONArray arr = root.optJSONArray("entries");
            List<Entry> list = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null) {
                        list.add(new Entry(o.optString("target", ""), o.optString("backup", "")));
                    }
                }
            }
            return list.isEmpty() ? null : new RecordSet(pkg, ts, list);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void clear(Context ctx) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_JSON).apply();
    }
}
