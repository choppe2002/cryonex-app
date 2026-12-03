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
    private boolean selectedNonRoot = false;
    private RadioButton rb64;
    private RadioButton rb32;
    private TextView txtRoot;
    private TextView txtDaemon;
    private Button btnStart;
    private Button btnUpdateDaemon;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        txtRoot = findViewById(R.id.txtRootStatus);
        TextView txtPubg = findViewById(R.id.txtPubgStatus);
        TextView txtAbi = findViewById(R.id.txtAbiStatus);
        txtDaemon = findViewById(R.id.txtDaemonStatus);
        RadioGroup radioMode = findViewById(R.id.radioMode);
        RadioButton rbRootMode = findViewById(R.id.rbRootMode);
        RadioButton rbNonRootMode = findViewById(R.id.rbNonRootMode);
        rb64 = findViewById(R.id.rb64);
        rb32 = findViewById(R.id.rb32);
        btnStart = findViewById(R.id.btnStart);
        Button btnStop = findViewById(R.id.btnStop);
        btnUpdateDaemon = findViewById(R.id.btnUpdateDaemon);
        Button btnTelegram = findViewById(R.id.btnTelegram);

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        if (daemonPath == null || daemonPath.isEmpty()) {
            daemonPath = prefs.getString("daemonPath", "");
        }
        String daemonSrc = prefs.getString("daemonSource", "Ready");
        if (daemonSrc.startsWith("Remote")) daemonSrc = "Remote";
        txtDaemon.setText(daemonSrc);
        txtDaemon.setTextColor(ContextCompat.getColor(this,
                "Missing".equals(daemonSrc) ? R.color.cx_err : R.color.cx_ok));

        selectedNonRoot = prefs.getBoolean("nonRootMode", false);
        if (selectedNonRoot) {
            rbNonRootMode.setChecked(true);
            applyModeUi(true, false);
        } else {
            rbRootMode.setChecked(true);
            applyModeUi(false, false);
        }

        radioMode.setOnCheckedChangeListener((group, checkedId) -> {
            selectedNonRoot = (checkedId == R.id.rbNonRootMode);
            prefs.edit().putBoolean("nonRootMode", selectedNonRoot).apply();
            applyModeUi(selectedNonRoot, !selectedNonRoot);
        });

        // Auto-detect PUBG Mobile Global (com.tencent.ig) version & ABI
        try {
            PackageInfo info = getPackageManager().getPackageInfo(PUBG_GLOBAL_PKG, 0);
            hasPubg = true;
            String ver = info.versionName != null ? info.versionName : "Installed";
            txtPubg.setText("v" + ver);
            txtPubg.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));

            String nativeDir = info.applicationInfo.nativeLibraryDir;
            boolean is64 = nativeDir != null && nativeDir.contains("64");
            txtAbi.setText(is64 ? "64-Bit (arm64)" : "32-Bit (armv7)");
            rb64.setChecked(is64);
            rb32.setChecked(!is64);
        } catch (PackageManager.NameNotFoundException e) {
            hasPubg = false;
            txtPubg.setText("Not Installed");
            txtPubg.setTextColor(ContextCompat.getColor(this, R.color.cx_err));
            txtAbi.setText(Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0
                    ? Build.SUPPORTED_ABIS[0] : "—");
        }

        btnStart.setOnClickListener(v -> {
            if (!hasPubg) {
                Toast.makeText(this, "PUBG Mobile Global (com.tencent.ig) not found!", Toast.LENGTH_SHORT).show();
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
                Toast.makeText(this, "Grant overlay permission and tap Start again", Toast.LENGTH_SHORT).show();
                return;
            }

            String assetName = rb64.isChecked() ? "sock64" : "sock";
            File daemonFile = new File(getFilesDir(), assetName);
            if (!daemonFile.exists() || daemonFile.length() < 1024) {
                try {
                    daemonFile = ArchiveExtractor.extractAssetExecutable(this, assetName, assetName);
                } catch (Exception e) {
                    Toast.makeText(this, "Daemon missing! Tap UPDATE DAEMON first.", Toast.LENGTH_LONG).show();
                    return;
                }
            } else {
                //noinspection ResultOfMethodCallIgnored
                daemonFile.setExecutable(true, false);
            }

            daemonPath = daemonFile.getAbsolutePath();
            if (!selectedNonRoot && !hasRoot) {
                showRootDialog();
                return;
            }

            prefs.edit()
                    .putString("daemonPath", daemonPath)
                    .putBoolean("nonRootMode", selectedNonRoot)
                    .apply();

            Intent floatIntent = new Intent(this, FloatLogo.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(floatIntent);
            } else {
                startService(floatIntent);
            }

            if (selectedNonRoot) {
                startService(new Intent(this, Overlay.class));
                Toast.makeText(this, "Cryonex V1.4 started (Non-Root)", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Cryonex V1.4 floating menu started", Toast.LENGTH_SHORT).show();
            }
        });

        btnStop.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            Toast.makeText(this, "Cryonex overlay stopped", Toast.LENGTH_SHORT).show();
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

    private void applyModeUi(boolean nonRoot, boolean showPopupIfDenied) {
        if (nonRoot) {
            btnStart.setText("START CRYONEX (NON-ROOT)");
            txtRoot.setText("Virtual Mode");
            txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
        } else {
            btnStart.setText("START CRYONEX ESP");
            refreshRootStatus(showPopupIfDenied);
        }
    }

    private void downloadDaemonFromServer() {
        String assetName = rb64.isChecked() ? "sock64" : "sock";
        String url = SplashActivity.safeDaemonBaseUrl() + assetName;
        btnUpdateDaemon.setEnabled(false);
        btnUpdateDaemon.setText("DOWNLOADING...");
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
                    btnUpdateDaemon.setText("UPDATE DAEMON");
                    txtDaemon.setText("Remote");
                    txtDaemon.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                    Toast.makeText(this, "Downloaded " + assetName + " successfully!", Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    btnUpdateDaemon.setEnabled(true);
                    btnUpdateDaemon.setText("UPDATE DAEMON");
                    txtDaemon.setText("Bundled / Offline");
                    txtDaemon.setTextColor(ContextCompat.getColor(this, R.color.cx_silver));
                    Toast.makeText(this, "Server download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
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
                hasRoot = granted;
                if (hasRoot) {
                    txtRoot.setText("GRANTED");
                    txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                } else {
                    txtRoot.setText("DENIED");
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
                .setTitle("Root Access Required")
                .setMessage("Cryonex requires Root (su) permission in Root Mode.\n\n" +
                        "• Magisk / APatch: Tap 'Grant Access' to trigger the superuser prompt.\n" +
                        "• KernelSU: Enable Cryonex in KernelSU Manager, then tap 'Grant Access'.")
                .setCancelable(false)
                .setPositiveButton("Grant Access", (d, w) -> refreshRootStatus(true))
                .setNegativeButton("Later", (d, w) -> d.dismiss())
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
