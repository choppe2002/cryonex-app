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

import com.cryonex.app.R;

import java.io.File;

public class MainActivity extends AppCompatActivity {
    public static final String PUBG_GLOBAL_PKG = "com.tencent.ig";
    public static String daemonPath = "";

    private boolean hasRoot = false;
    private boolean hasPubg = false;
    private int selectedMode = 0; // 0=Root, 1=VM/Non-Root, 2=Offline Sandbox
    private RadioButton rb64;
    private RadioButton rb32;
    private TextView txtRoot;
    private TextView txtDaemon;
    private TextView txtServiceBadge;
    private TextView txtModeHint;
    private Button btnStart;
    private Button btnUpdateDaemon;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        CryonexConfig.load(this);

        txtRoot = findViewById(R.id.txtRootStatus);
        TextView txtPubg = findViewById(R.id.txtPubgStatus);
        TextView txtAbi = findViewById(R.id.txtAbiStatus);
        txtDaemon = findViewById(R.id.txtDaemonStatus);
        txtServiceBadge = findViewById(R.id.txtServiceBadge);
        txtModeHint = findViewById(R.id.txtModeHint);
        RadioGroup radioMode = findViewById(R.id.radioMode);
        RadioButton rbRootMode = findViewById(R.id.rbRootMode);
        RadioButton rbNonRootMode = findViewById(R.id.rbNonRootMode);
        RadioButton rbSandboxMode = findViewById(R.id.rbSandboxMode);
        rb64 = findViewById(R.id.rb64);
        rb32 = findViewById(R.id.rb32);
        btnStart = findViewById(R.id.btnStart);
        Button btnOfflineSandbox = findViewById(R.id.btnOfflineSandbox);
        Button btnStop = findViewById(R.id.btnStop);
        btnUpdateDaemon = findViewById(R.id.btnUpdateDaemon);
        Button btnTelegram = findViewById(R.id.btnTelegram);
        TextView btnNonRootGuide = findViewById(R.id.btnNonRootGuide);

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        if (daemonPath == null || daemonPath.isEmpty()) {
            daemonPath = prefs.getString("daemonPath", "");
        }
        String daemonSrc = prefs.getString("daemonSource", "Ready");
        if (daemonSrc.startsWith("Remote")) daemonSrc = "Remote";
        txtDaemon.setText(daemonSrc);
        txtDaemon.setTextColor(ContextCompat.getColor(this,
                "Missing".equals(daemonSrc) ? R.color.cx_err : R.color.cx_ok));

        selectedMode = CryonexConfig.execMode;
        if (selectedMode == 0 && prefs.getBoolean("nonRootMode", false)) {
            selectedMode = 1;
        }
        if (selectedMode == 2) {
            rbSandboxMode.setChecked(true);
            applyModeUi(2, false);
        } else if (selectedMode == 1) {
            rbNonRootMode.setChecked(true);
            applyModeUi(1, false);
        } else {
            rbRootMode.setChecked(true);
            applyModeUi(0, false);
        }

        radioMode.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.rbSandboxMode) selectedMode = 2;
            else if (checkedId == R.id.rbNonRootMode) selectedMode = 1;
            else selectedMode = 0;

            CryonexConfig.execMode = selectedMode;
            CryonexConfig.demoMode = (selectedMode == 2);
            CryonexConfig.save(this);
            prefs.edit().putBoolean("nonRootMode", selectedMode == 1).apply();
            applyModeUi(selectedMode, selectedMode == 0);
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

        btnOfflineSandbox.setOnClickListener(v -> {
            selectedMode = 2;
            rbSandboxMode.setChecked(true);
            CryonexConfig.execMode = 2;
            CryonexConfig.demoMode = true;
            CryonexConfig.aimVisualEnabled = true;
            CryonexConfig.save(this);
            launchCryonex(2);
        });

        btnStop.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            refreshServiceBadge();
            Toast.makeText(this, "All Cryonex services stopped", Toast.LENGTH_SHORT).show();
        });

        btnUpdateDaemon.setOnClickListener(v -> downloadDaemonFromServer());

        btnTelegram.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(SplashActivity.safeTelegramUrl())));
            } catch (Exception e) {
                Toast.makeText(this, "Telegram: https://t.me/CryonexPubg", Toast.LENGTH_LONG).show();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshServiceBadge();
    }

    private void refreshServiceBadge() {
        if (txtServiceBadge == null) return;
        if (Overlay.isRunning || FloatLogo.isRunning) {
            txtServiceBadge.setText(CryonexConfig.demoMode ? "● SANDBOX" : "● ACTIVE");
            txtServiceBadge.setTextColor(ContextCompat.getColor(this,
                    CryonexConfig.demoMode ? R.color.cx_accent : R.color.cx_ok));
        } else {
            txtServiceBadge.setText("● STANDBY");
            txtServiceBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_muted));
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            Toast.makeText(this, "Grant overlay permission and tap Start again", Toast.LENGTH_SHORT).show();
            return;
        }

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);

        if (mode == 2) {
            CryonexConfig.execMode = 2;
            CryonexConfig.demoMode = true;
            CryonexConfig.save(this);
            startFloatServices(true);
            Toast.makeText(this, "Cryonex V1.6 Offline Sandbox started (tap CX icon for menu)", Toast.LENGTH_SHORT).show();
            return;
        }

        if (!hasPubg) {
            new AlertDialog.Builder(this)
                    .setTitle("Target Client Not Installed")
                    .setMessage("PUBG Mobile Global (com.tencent.ig) was not detected on this device.\n\n" +
                            "Would you like to test all ESP, 2D Radar, and Aiming controls in the built-in Offline Sandbox instead?")
                    .setPositiveButton("Launch Sandbox", (d, w) -> {
                        CryonexConfig.execMode = 2;
                        CryonexConfig.demoMode = true;
                        CryonexConfig.aimVisualEnabled = true;
                        CryonexConfig.save(this);
                        startFloatServices(true);
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }

        String assetName = resolveDaemonAssetName();
        File daemonFile = new File(getFilesDir(), assetName);
        if (!daemonFile.exists() || daemonFile.length() < 1024) {
            try {
                daemonFile = ArchiveExtractor.extractAssetExecutable(this, assetName, assetName);
            } catch (Exception e) {
                Toast.makeText(this, "Engine binary (" + assetName + ") missing! Tap SYNC ENGINE first.", Toast.LENGTH_LONG).show();
                return;
            }
        } else {
            //noinspection ResultOfMethodCallIgnored
            daemonFile.setExecutable(true, false);
        }

        daemonPath = daemonFile.getAbsolutePath();
        if (mode == 0 && !hasRoot) {
            showRootDialog();
            return;
        }

        CryonexConfig.execMode = mode;
        CryonexConfig.demoMode = false;
        CryonexConfig.save(this);
        prefs.edit()
                .putString("daemonPath", daemonPath)
                .putBoolean("nonRootMode", mode == 1)
                .apply();

        startFloatServices(mode == 1);
        Toast.makeText(this,
                mode == 1 ? "Cryonex V1.6 started (VM / Non-Root Mode)" : "Cryonex V1.6 floating menu started",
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
        if (mode == 2) {
            btnStart.setText("START OFFLINE SANDBOX");
            txtRoot.setText("Sandbox (No Root)");
            txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
            txtModeHint.setText("Animated offline testing range with moving targets, 2D radar & aiming — zero root required.");
        } else if (mode == 1) {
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
                        "   Cryonex natively ships x86_64 binaries for zero-crash desktop testing.\n\n" +
                        "3. Cryonex Offline Sandbox:\n" +
                        "   Test all ESP, 2D Radar, and Aiming overlay features right now on any unrooted device with zero setup.")
                .setPositiveButton("Got It", null)
                .setNeutralButton("Try Sandbox", (d, w) -> {
                    CryonexConfig.execMode = 2;
                    CryonexConfig.demoMode = true;
                    CryonexConfig.aimVisualEnabled = true;
                    CryonexConfig.save(this);
                    launchCryonex(2);
                })
                .show();
    }

    private void downloadDaemonFromServer() {
        String assetName = resolveDaemonAssetName();
        String url = SplashActivity.safeDaemonBaseUrl() + assetName;
        btnUpdateDaemon.setEnabled(false);
        btnUpdateDaemon.setText("SYNCING...");
        txtDaemon.setText("Syncing...");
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
                        .putString("daemonSource", "Remote")
                        .apply();
                runOnUiThread(() -> {
                    btnUpdateDaemon.setEnabled(true);
                    btnUpdateDaemon.setText("SYNC ENGINE");
                    txtDaemon.setText("Remote");
                    txtDaemon.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                    Toast.makeText(this, "Synced " + assetName + " over HTTPS!", Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    btnUpdateDaemon.setEnabled(true);
                    btnUpdateDaemon.setText("SYNC ENGINE");
                    txtDaemon.setText("Bundled / Offline");
                    txtDaemon.setTextColor(ContextCompat.getColor(this, R.color.cx_silver));
                    Toast.makeText(this, "Remote sync unavailable: " + e.getMessage(), Toast.LENGTH_LONG).show();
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
                if (isFinishing() || isDestroyed() || selectedMode != 0) return;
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
                        "No root? Tap 'Non-Root Guide' for stable VM options or launch the built-in Offline Sandbox.")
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
