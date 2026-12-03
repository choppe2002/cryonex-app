package com.main;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.cryonex.app.R;
import top.niunaijun.blackbox.BlackBoxCore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public class MainActivity extends AppCompatActivity {
    public static final String PUBG_GLOBAL_PKG = "com.tencent.ig";
    public static String daemonPath = "";

    private boolean hasRoot = false;
    private boolean hasPubg = false;
    private boolean selectedNonRoot = false;
    private RadioButton rb64;
    private RadioButton rb32;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        TextView txtRoot = findViewById(R.id.txtRootStatus);
        TextView txtPubg = findViewById(R.id.txtPubgStatus);
        TextView txtAbi = findViewById(R.id.txtAbiStatus);
        rb64 = findViewById(R.id.rb64);
        rb32 = findViewById(R.id.rb32);
        Button btnStart = findViewById(R.id.btnStart);
        Button btnStop = findViewById(R.id.btnStop);

        // 1. Ask user to choose Root vs Non-Root mode on launch
        new AlertDialog.Builder(this)
                .setTitle("Select Cryonex Mode")
                .setCancelable(false)
                .setItems(new String[]{"Root Mode (Standard Floating Menu)", "Non-Root Mode (Virtual Space + Start Game)"}, (d, which) -> {
                    selectedNonRoot = (which == 1);
                    if (selectedNonRoot) {
                        btnStart.setText("START GAME (NON-ROOT)");
                        txtRoot.setText("Non-Root Virtual");
                        txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                    } else {
                        btnStart.setText("START ESP (ROOT)");
                        refreshRootStatus(txtRoot, true);
                    }
                })
                .show();

        // 2. Auto-detect PUBG Mobile Global (com.tencent.ig) version & ABI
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
            txtAbi.setText("—");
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
            File out = extractAsset(assetName);
            if (out == null) {
                Toast.makeText(this, "Failed to extract " + assetName, Toast.LENGTH_SHORT).show();
                return;
            }
            daemonPath = out.getAbsolutePath();
            boolean nonRootMode = selectedNonRoot;
            if (!nonRootMode && !hasRoot) {
                Toast.makeText(this, "Root access required for Root Mode!", Toast.LENGTH_SHORT).show();
                return;
            }
            getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                    .edit()
                    .putString("daemonPath", daemonPath)
                    .putBoolean("nonRootMode", nonRootMode)
                    .apply();

            Intent floatIntent = new Intent(this, FloatLogo.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(floatIntent);
            } else {
                startService(floatIntent);
            }

            if (nonRootMode) {
                startService(new Intent(this, Overlay.class));
                Toast.makeText(this, "Launching PUBG in Non-Root Virtual Space...", Toast.LENGTH_SHORT).show();
                new Thread(() -> {
                    try {
                        if (!BlackBoxCore.get().isInstalled(PUBG_GLOBAL_PKG, 0)) {
                            BlackBoxCore.get().installPackageAsUser(PUBG_GLOBAL_PKG, 0);
                        }
                        BlackBoxCore.get().launchApk(PUBG_GLOBAL_PKG, 0);
                    } catch (Throwable t) {
                        runOnUiThread(() -> Toast.makeText(this, "Virtual launch error: " + t.getMessage(), Toast.LENGTH_LONG).show());
                    }
                }).start();
            } else {
                Toast.makeText(this, "Cryonex floating menu started (Root)", Toast.LENGTH_SHORT).show();
            }
        });

        btnStop.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, Overlay.class));
            Toast.makeText(this, "Cryonex overlay stopped", Toast.LENGTH_SHORT).show();
        });
    }

    private void refreshRootStatus(TextView txtRoot, boolean showPopupIfDenied) {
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
                        showRootDialog(txtRoot);
                    }
                }
            });
        }).start();
    }

    private void showRootDialog(TextView txtRoot) {
        new AlertDialog.Builder(this)
                .setTitle("Root Access Required")
                .setMessage("Cryonex requires Root (su) permission to run.\n\n" +
                        "• Magisk / APatch: Tap 'Grant Access' to trigger the superuser prompt.\n" +
                        "• KernelSU / KernelSU Next: Enable Cryonex in KernelSU Manager, then tap 'Grant Access'.")
                .setCancelable(false)
                .setPositiveButton("Grant Access", (d, w) -> refreshRootStatus(txtRoot, true))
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

    private File extractAsset(String name) {
        File outFile = new File(getFilesDir(), name);
        try (InputStream in = getAssets().open(name);
             FileOutputStream out = new FileOutputStream(outFile)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            outFile.setExecutable(true, false);
            return outFile;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
}
