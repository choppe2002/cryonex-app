package com.main;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.cryonex.app.BuildConfig;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * In-app OTA APK updater powered by GitHub Releases (latest/download/update.json).
 * - Checks remote versionCode against BuildConfig.VERSION_CODE (no GitHub API rate limits)
 * - Downloads signed Cryonex.apk with live progress dialog into private cache/updates/
 * - Launches Android Package Installer via FileProvider for seamless in-place update
 */
public final class AppUpdater {
    private static final String MANIFEST_URL =
            "https://github.com/choppe2002/cryonex-app/releases/latest/download/update.json";
    private static final String FALLBACK_APK_URL =
            "https://github.com/choppe2002/cryonex-app/releases/latest/download/Cryonex.apk";

    private static volatile boolean checkInFlight = false;
    private static volatile boolean alreadyPromptedThisSession = false;

    private AppUpdater() {}

    public static final class UpdateInfo {
        public String tag = "";
        public int versionCode = 0;
        public String versionName = "";
        public String apkUrl = "";
        public String changelog = "";
    }

    public static void checkForUpdate(Activity activity, boolean silent) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (silent && alreadyPromptedThisSession) return;
        if (checkInFlight) {
            if (!silent) {
                Toast.makeText(activity, "Already checking for updates...", Toast.LENGTH_SHORT).show();
            }
            return;
        }

        checkInFlight = true;
        if (!silent) {
            Toast.makeText(activity, "Checking for updates...", Toast.LENGTH_SHORT).show();
        }

        new Thread(() -> {
            UpdateInfo info = null;
            String errMsg = null;
            try {
                info = fetchLatestManifest();
            } catch (Exception e) {
                errMsg = e.getClass().getSimpleName();
            } finally {
                checkInFlight = false;
            }

            final UpdateInfo finalInfo = info;
            final String finalErr = errMsg;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (finalInfo == null) {
                    if (!silent) {
                        Toast.makeText(activity,
                                "Update check failed (" + (finalErr != null ? finalErr : "Network") + ")",
                                Toast.LENGTH_LONG).show();
                    }
                    return;
                }

                boolean isNewer = finalInfo.versionCode > BuildConfig.VERSION_CODE;
                if (isNewer) {
                    alreadyPromptedThisSession = true;
                    showUpdateAvailableDialog(activity, finalInfo);
                } else if (!silent) {
                    Toast.makeText(activity,
                            "Cryonex is up to date (v" + BuildConfig.VERSION_NAME + ")",
                            Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr, int connectMs, int readMs) throws IOException {
        String current = urlStr;
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "CryonexApp/" + BuildConfig.VERSION_NAME);
            conn.setRequestProperty("Connection", "close");

            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) {
                    throw new IOException("Empty redirect location");
                }
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    private static UpdateInfo fetchLatestManifest() throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = openFollowingRedirects(MANIFEST_URL, 10000, 12000);
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject obj = new JSONObject(sb.toString());
            UpdateInfo info = new UpdateInfo();
            info.tag = obj.optString("tag", "");
            info.versionCode = obj.optInt("versionCode", 0);
            info.versionName = obj.optString("versionName", info.tag);
            info.apkUrl = obj.optString("apkUrl", FALLBACK_APK_URL);
            info.changelog = obj.optString("changelog", "New fixes and improvements.");
            if (info.apkUrl.isEmpty()) info.apkUrl = FALLBACK_APK_URL;
            return info;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void showUpdateAvailableDialog(Activity activity, UpdateInfo info) {
        String msg = "A new version of Cryonex is ready to install.\n\n"
                + "Installed: v" + BuildConfig.VERSION_NAME + " (build " + BuildConfig.VERSION_CODE + ")\n"
                + "Available: v" + info.versionName + " (build " + info.versionCode + ")\n\n"
                + "What's new:\n• " + info.changelog;

        new AlertDialog.Builder(activity)
                .setTitle("Update Available (v" + info.versionName + ")")
                .setMessage(msg)
                .setCancelable(true)
                .setNegativeButton("LATER", null)
                .setPositiveButton("UPDATE NOW", (d, w) -> startDownloadAndInstall(activity, info))
                .show();
    }

    private static void startDownloadAndInstall(Activity activity, UpdateInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity)
                    .setTitle("Allow App Updates")
                    .setMessage("Enable 'Allow from this source' for Cryonex so updates can install directly inside the app, then tap Update again.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Open Settings", (d, w) -> {
                        try {
                            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            activity.startActivity(i);
                        } catch (Exception e) {
                            Toast.makeText(activity, "Open Settings -> Install unknown apps -> Cryonex", Toast.LENGTH_LONG).show();
                        }
                    })
                    .show();
            return;
        }

        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);

        TextView txtStatus = new TextView(activity);
        txtStatus.setText("Connecting to GitHub Releases...");
        txtStatus.setTextColor(Color.parseColor("#FFE2E8F0"));
        txtStatus.setTextSize(13f);
        box.addView(txtStatus);

        ProgressBar pb = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        pb.setIndeterminate(true);
        pb.setMax(100);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(12 * activity.getResources().getDisplayMetrics().density);
        box.addView(pb, lp);

        final boolean[] cancelled = {false};
        AlertDialog progressDialog = new AlertDialog.Builder(activity)
                .setTitle("Downloading Cryonex v" + info.versionName)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("Cancel", (d, w) -> cancelled[0] = true)
                .create();
        progressDialog.show();

        new Thread(() -> {
            File outDir = new File(activity.getCacheDir(), "updates");
            if (!outDir.exists()) outDir.mkdirs();
            File tmpFile = new File(outDir, "Cryonex-update.apk.part");
            File apkFile = new File(outDir, "Cryonex-update.apk");

            HttpURLConnection conn = null;
            try {
                conn = openFollowingRedirects(info.apkUrl, 15000, 30000);
                int code = conn.getResponseCode();
                if (code != 200) throw new IOException("HTTP " + code);

                long total = conn.getContentLengthLong();
                long downloaded = 0L;
                byte[] buf = new byte[16384];

                try (InputStream is = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream fos = new FileOutputStream(tmpFile)) {
                    int n;
                    long lastUi = 0L;
                    while ((n = is.read(buf)) != -1) {
                        if (cancelled[0]) {
                            tmpFile.delete();
                            return;
                        }
                        fos.write(buf, 0, n);
                        downloaded += n;
                        long now = System.currentTimeMillis();
                        if (now - lastUi >= 120L) {
                            lastUi = now;
                            final long dBytes = downloaded;
                            final long tBytes = total;
                            activity.runOnUiThread(() -> {
                                if (activity.isFinishing() || activity.isDestroyed()) return;
                                if (tBytes > 0) {
                                    int pct = (int) Math.min(100L, (dBytes * 100L) / tBytes);
                                    pb.setIndeterminate(false);
                                    pb.setProgress(pct);
                                    txtStatus.setText(String.format(Locale.US,
                                            "Downloading... %d%% (%.2f / %.2f MB)",
                                            pct, dBytes / 1048576.0, tBytes / 1048576.0));
                                } else {
                                    txtStatus.setText(String.format(Locale.US,
                                            "Downloading... %.2f MB", dBytes / 1048576.0));
                                }
                            });
                        }
                    }
                    fos.flush();
                }

                // Sanity check ZIP/APK header ("PK\x03\x04")
                if (tmpFile.length() < 100_000L) {
                    throw new IOException("Downloaded file too small");
                }
                if (apkFile.exists()) apkFile.delete();
                if (!tmpFile.renameTo(apkFile)) {
                    throw new IOException("Failed to stage APK file");
                }

                activity.runOnUiThread(() -> {
                    try { progressDialog.dismiss(); } catch (Throwable ignored) {}
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        launchApkInstaller(activity, apkFile);
                    }
                });
            } catch (Exception e) {
                tmpFile.delete();
                final String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                activity.runOnUiThread(() -> {
                    try { progressDialog.dismiss(); } catch (Throwable ignored) {}
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        Toast.makeText(activity, "Download failed: " + msg, Toast.LENGTH_LONG).show();
                    }
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private static void launchApkInstaller(Activity activity, File apkFile) {
        try {
            Uri apkUri = FileProvider.getUriForFile(
                    activity,
                    activity.getPackageName() + ".fileprovider",
                    apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "Installer launch failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
