package com.main;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.cryonex.app.BuildConfig;
import com.cryonex.app.R;

import java.io.File;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    public static final String PUBG_GLOBAL_PKG = "com.tencent.ig";
    public static String daemonPath = "";

    private boolean hasRoot = false;
    private boolean hasPubg = false;
    private int selectedMode = CryonexConfig.MODE_ROOT; // 0=Root, 1=VM/Non-Root
    private RadioButton rb64;
    private RadioButton rb32;
    private TextView txtRoot;
    private TextView txtDaemon;
    private TextView txtServiceBadge;
    private TextView txtModeHint;
    private TextView txtAccountEmail;
    private TextView txtAccountPlan;
    private TextView txtAccountRemaining;
    private Button btnStart;
    private Button btnUpdateDaemon;

    private boolean enforceAuthOrRedirect() {
        if (!AuthManager.isAuthorized()) {
            AuthManager.enforceOrStopServices(this);
            Intent i = new Intent(this, LoginActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
            finish();
            return false;
        }
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!enforceAuthOrRedirect()) return;

        setContentView(R.layout.activity_main);
        CryonexConfig.load(this);

        txtRoot = findViewById(R.id.txtRootStatus);
        TextView txtPubg = findViewById(R.id.txtPubgStatus);
        TextView txtAbi = findViewById(R.id.txtAbiStatus);
        txtDaemon = findViewById(R.id.txtDaemonStatus);
        txtServiceBadge = findViewById(R.id.txtServiceBadge);
        txtModeHint = findViewById(R.id.txtModeHint);
        txtAccountEmail = findViewById(R.id.txtAccountEmail);
        txtAccountPlan = findViewById(R.id.txtAccountPlan);
        txtAccountRemaining = findViewById(R.id.txtAccountRemaining);
        TextView btnLogout = findViewById(R.id.btnLogout);
        RadioGroup radioMode = findViewById(R.id.radioMode);
        RadioButton rbRootMode = findViewById(R.id.rbRootMode);
        RadioButton rbNonRootMode = findViewById(R.id.rbNonRootMode);
        rb64 = findViewById(R.id.rb64);
        rb32 = findViewById(R.id.rb32);
        btnStart = findViewById(R.id.btnStart);
        Button btnStop = findViewById(R.id.btnStop);
        btnUpdateDaemon = findViewById(R.id.btnUpdateDaemon);
        Button btnCheckUpdate = findViewById(R.id.btnCheckUpdate);
        Button btnTelegram = findViewById(R.id.btnTelegram);
        btnCheckUpdate.setText("CHECK FOR UPDATES (v" + BuildConfig.VERSION_NAME + ")");
        TextView btnNonRootGuide = findViewById(R.id.btnNonRootGuide);

        refreshAccountCard();

        btnLogout.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            AuthManager.logout(this);
            Intent i = new Intent(this, LoginActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
            finish();
        });

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        if (daemonPath == null || daemonPath.isEmpty()) {
            daemonPath = prefs.getString("daemonPath", "");
        }
        String daemonSrc = prefs.getString("daemonSource", "Not Synced");
        String cachedVer = prefs.getString("daemonVersion", "");
        if (!BuildConfig.RELEASE_TAG.equals(cachedVer) || daemonPath == null || daemonPath.isEmpty() || !new File(daemonPath).exists()) {
            daemonSrc = "Not Synced";
        } else if (daemonSrc.startsWith("Remote")) {
            daemonSrc = "Remote (" + BuildConfig.RELEASE_TAG + ")";
        }
        txtDaemon.setText(daemonSrc);
        txtDaemon.setTextColor(ContextCompat.getColor(this,
                "Not Synced".equals(daemonSrc) ? R.color.cx_err : R.color.cx_ok));

        selectedMode = CryonexConfig.execMode;
        if (selectedMode != CryonexConfig.MODE_ROOT && selectedMode != CryonexConfig.MODE_VM) {
            selectedMode = CryonexConfig.MODE_ROOT;
        }
        if (selectedMode == CryonexConfig.MODE_ROOT && prefs.getBoolean("nonRootMode", false)) {
            selectedMode = CryonexConfig.MODE_VM;
        }
        if (selectedMode == CryonexConfig.MODE_VM) {
            rbNonRootMode.setChecked(true);
            applyModeUi(CryonexConfig.MODE_VM, false);
        } else {
            rbRootMode.setChecked(true);
            applyModeUi(CryonexConfig.MODE_ROOT, false);
        }

        radioMode.setOnCheckedChangeListener((group, checkedId) -> {
            selectedMode = (checkedId == R.id.rbNonRootMode)
                    ? CryonexConfig.MODE_VM : CryonexConfig.MODE_ROOT;
            CryonexConfig.execMode = selectedMode;
            CryonexConfig.save(this);
            prefs.edit().putBoolean("nonRootMode", selectedMode == CryonexConfig.MODE_VM).apply();
            applyModeUi(selectedMode, selectedMode == CryonexConfig.MODE_ROOT);
        });

        btnNonRootGuide.setOnClickListener(v -> showNonRootGuideDialog());

        // Auto-detect device ABI + PUBG Mobile Global (com.tencent.ig)
        String primaryAbi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        boolean dev64 = primaryAbi.contains("64");
        rb64.setChecked(dev64);
        rb32.setChecked(!dev64);

        try {
            PackageInfo info = getPackageManager().getPackageInfo(PUBG_GLOBAL_PKG, 0);
            hasPubg = true;
            String ver = info.versionName != null ? info.versionName : "Installed";
            txtPubg.setText("v" + ver);
            txtPubg.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));

            String nativeDir = info.applicationInfo.nativeLibraryDir;
            boolean is64 = nativeDir != null && nativeDir.contains("64");
            txtAbi.setText(primaryAbi + (is64 ? " • 64b" : " • 32b"));
            if (!primaryAbi.startsWith("x86")) {
                rb64.setChecked(is64);
                rb32.setChecked(!is64);
            }
        } catch (PackageManager.NameNotFoundException e) {
            hasPubg = false;
            txtPubg.setText("Not Installed");
            txtPubg.setTextColor(ContextCompat.getColor(this, R.color.cx_warn));
            txtAbi.setText(primaryAbi);
        }

        btnStart.setOnClickListener(v -> launchCryonex(selectedMode));

        btnStop.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            refreshServiceBadge();
            Toast.makeText(this, "All Cryonex services stopped", Toast.LENGTH_SHORT).show();
        });

        btnUpdateDaemon.setOnClickListener(v -> downloadDaemonFromServer());
        btnCheckUpdate.setOnClickListener(v -> AppUpdater.checkForUpdate(this, false));

        btnTelegram.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(SplashActivity.safeTelegramUrl())));
            } catch (Exception e) {
                Toast.makeText(this, "Telegram: https://t.me/CryonexPubg", Toast.LENGTH_LONG).show();
            }
        });

        // Silently check GitHub Releases for a newer APK build
        AppUpdater.checkForUpdate(this, true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!enforceAuthOrRedirect()) return;
        refreshAccountCard();
        refreshServiceBadge();
    }

    private void refreshAccountCard() {
        if (txtAccountEmail == null) return;
        String email = AuthManager.currentEmail;
        if (email == null || email.isEmpty()) email = AuthManager.getSavedEmail(this);
        txtAccountEmail.setText(email.isEmpty() ? "Signed In" : email);

        String plan = AuthManager.currentPlan != null ? AuthManager.currentPlan.toUpperCase(Locale.US) : "ACTIVE";
        if ("TRIAL".equals(plan)) {
            txtAccountPlan.setText("7D TRIAL");
            txtAccountPlan.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
        } else {
            txtAccountPlan.setText(plan.isEmpty() ? "PRO" : plan);
            txtAccountPlan.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
        }
        txtAccountRemaining.setText(AuthManager.formatRemainingTime());
    }

    private void refreshServiceBadge() {
        if (txtServiceBadge == null) return;
        if (Overlay.isRunning || FloatLogo.isRunning) {
            txtServiceBadge.setText("● ACTIVE");
            txtServiceBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
        } else {
            txtServiceBadge.setText("● INACTIVE");
            txtServiceBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_err));
        }
    }

    private String resolveDaemonAssetName() {
        String primaryAbi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        if ("x86_64".equals(primaryAbi)) {
            return rb64.isChecked() ? "sock_x86_64" : "sock_x86";
        }
        if ("x86".equals(primaryAbi)) {
            return "sock_x86";
        }
        return rb64.isChecked() ? "sock64" : "sock";
    }

    private void launchCryonex(int mode) {
        if (!enforceAuthOrRedirect()) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            Toast.makeText(this, "Grant overlay permission and tap Start again", Toast.LENGTH_SHORT).show();
            return;
        }

        if (!hasPubg) {
            new AlertDialog.Builder(this)
                    .setTitle("Target Client Not Installed")
                    .setMessage("PUBG Mobile Global (com.tencent.ig) was not detected on this device.\n\n" +
                            "Install PUBG Mobile Global first, then tap Start again.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        String assetName = resolveDaemonAssetName();
        String cachedVer = prefs.getString("daemonVersion", "");
        File daemonFile = new File(getFilesDir(), assetName);
        if (!BuildConfig.RELEASE_TAG.equals(cachedVer) || !daemonFile.exists() || daemonFile.length() < 1024) {
            Toast.makeText(this, "Remote engine (" + assetName + " " + BuildConfig.RELEASE_TAG + ") not synced! Tap SYNC ENGINE first.", Toast.LENGTH_LONG).show();
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        daemonFile.setExecutable(true, false);

        daemonPath = daemonFile.getAbsolutePath();
        if (mode == CryonexConfig.MODE_ROOT && !hasRoot) {
            showRootDialog();
            return;
        }

        CryonexConfig.execMode = mode;
        CryonexConfig.save(this);
        prefs.edit()
                .putString("daemonPath", daemonPath)
                .putBoolean("nonRootMode", mode == CryonexConfig.MODE_VM)
                .apply();

        startFloatServices(mode == CryonexConfig.MODE_VM);
        Toast.makeText(this,
                mode == CryonexConfig.MODE_VM ? "Cryonex V1.6 started (VM / Non-Root Mode)" : "Cryonex V1.6 floating menu started",
                Toast.LENGTH_SHORT).show();
    }

    private void startFloatServices(boolean autoStartOverlay) {
        Intent floatIntent = new Intent(this, FloatLogo.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(floatIntent);
        } else {
            startService(floatIntent);
        }
        if (autoStartOverlay) {
            startService(new Intent(this, Overlay.class));
        }
        txtServiceBadge.postDelayed(this::refreshServiceBadge, 200L);
    }

    private void applyModeUi(int mode, boolean showPopupIfDenied) {
        if (mode == CryonexConfig.MODE_VM) {
            btnStart.setText("START CRYONEX (VM / NON-ROOT)");
            txtRoot.setText("VM / Container");
            txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
            txtModeHint.setText("Best non-root stability: run inside a 64-bit Android VM (Virtual Master / VPhoneGaga), NOT hook-based Virtual Space.");
        } else {
            btnStart.setText("START CRYONEX V1.6");
            txtModeHint.setText("Direct native execution via Magisk, KernelSU, APatch, or rooted emulator (highest stability).");
            refreshRootStatus(showPopupIfDenied);
        }
    }

    private void showNonRootGuideDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Non-Root Deployment & Virtual Space Guide")
                .setMessage(
                        "Why Virtual Space (BlackBox / Parallel Space / DualSpace) crashes:\n" +
                        "• Android 13–15 breaks reflection & Binder hooks used by app cloners.\n" +
                        "• 64-bit UE4 split APKs + multi-GB OBB I/O redirection trigger SIGSEGV & OOM kills.\n" +
                        "• Native runtime integrity checks terminate hooked app containers.\n\n" +
                        "Recommended Non-Root Alternatives (Most Stable):\n" +
                        "1. 64-Bit Android VM (Virtual Master / VPhoneGaga / TwoYi):\n" +
                        "   Runs a real isolated Android guest OS with built-in VM Root — keeps your host phone unrooted and avoids hook crashes. Inside the VM, select Root Mode.\n\n" +
                        "2. Rooted PC Emulator (MuMu 12 / LDPlayer 9 / AVD):\n" +
                        "   Cryonex natively ships x86_64 binaries for zero-crash desktop testing.")
                .setPositiveButton("Got It", null)
                .show();
    }

    private void downloadDaemonFromServer() {
        String assetName = resolveDaemonAssetName();
        String tag = BuildConfig.RELEASE_TAG;
        String url = SplashActivity.safeDaemonBaseUrl() + assetName;
        btnUpdateDaemon.setEnabled(false);
        btnUpdateDaemon.setText("SYNCING...");
        txtDaemon.setText("Syncing " + tag + "...");
        txtDaemon.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));

        new Thread(() -> {
            try {
                File f = ArchiveExtractor.downloadExecutable(this, url, assetName,
                        (pct, dl, total) -> runOnUiThread(() -> {
                            if (pct >= 0) btnUpdateDaemon.setText(pct + "%");
                        }));
                daemonPath = f.getAbsolutePath();
                getSharedPreferences("cryonex_prefs", MODE_PRIVATE).edit()
                        .putString("daemonPath", daemonPath)
                        .putString("daemonVersion", tag)
                        .putString("daemonSource", "Remote (" + tag + ")")
                        .apply();
                runOnUiThread(() -> {
                    btnUpdateDaemon.setEnabled(true);
                    btnUpdateDaemon.setText("SYNC ENGINE");
                    txtDaemon.setText("Remote (" + tag + ")");
                    txtDaemon.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                    Toast.makeText(this, "Synced " + assetName + " from release " + tag + "!", Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                String rawErr = e.getMessage() != null ? e.getMessage() : "Network error";
                String hint = rawErr.contains("404")
                        ? ("HTTP 404: Publish GitHub release tag '" + tag + "' with '" + assetName + "'")
                        : ("Sync failed (" + tag + "): " + rawErr);
                runOnUiThread(() -> {
                    btnUpdateDaemon.setEnabled(true);
                    btnUpdateDaemon.setText("SYNC ENGINE");
                    txtDaemon.setText("Not Synced");
                    txtDaemon.setTextColor(ContextCompat.getColor(this, R.color.cx_err));
                    Toast.makeText(this, hint, Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void refreshRootStatus(boolean showPopupIfDenied) {
        txtRoot.setText("Checking...");
        txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_silver));
        new Thread(() -> {
            boolean granted = checkRoot();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || selectedMode != CryonexConfig.MODE_ROOT) return;
                hasRoot = granted;
                if (hasRoot) {
                    txtRoot.setText("ROOT GRANTED");
                    txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                } else {
                    txtRoot.setText("NO ROOT");
                    txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_err));
                    if (showPopupIfDenied) {
                        showRootDialog();
                    }
                }
            });
        }).start();
    }

    private void showRootDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Root Access Required for Root Mode")
                .setMessage("Root Mode requires su permission (Magisk, KernelSU, APatch, or rooted emulator).\n\n" +
                        "No root? Tap 'Non-Root Guide' for stable Android VM options.")
                .setCancelable(true)
                .setPositiveButton("Retry Root", (d, w) -> refreshRootStatus(true))
                .setNeutralButton("Non-Root Guide", (d, w) -> showNonRootGuideDialog())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private boolean checkRoot() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            int exit = p.waitFor();
            return exit == 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (p != null) p.destroy();
        }
    }
}
