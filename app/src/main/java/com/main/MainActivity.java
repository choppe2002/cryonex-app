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
    private boolean hasSelectedGame = false;
    private int selectedMode = CryonexConfig.MODE_ROOT; // 0=Root, 1=VM/Non-Root
    private int selectedGame = CryonexConfig.GAME_GLOBAL;
    private boolean selected64 = true;
    private boolean suppressRadioCallbacks = false;

    private RadioGroup radioMode;
    private RadioButton rbRootMode;
    private RadioButton rbNonRootMode;
    private RadioGroup radioArch;
    private RadioButton rb64;
    private RadioButton rb32;
    private Button btnGameGlobal;
    private Button btnGameFlash;
    private Button btnGameKr;
    private Button btnGameBgmi;
    private TextView txtRoot;
    private TextView txtPubgLabel;
    private TextView txtPubg;
    private TextView txtAbi;
    private TextView txtDaemon;
    private TextView txtServiceBadge;
    private TextView txtModeHint;
    private TextView txtAccountEmail;
    private TextView txtAccountPlan;
    private TextView txtAccountRemaining;
    private Button btnStart;
    private Button btnUpdateDaemon;

    private String getExpectedDaemonBuildStamp() {
        return BuildConfig.RELEASE_TAG + "_b" + BuildConfig.VERSION_CODE;
    }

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
        AuthManager.loadCachedAppConfig(this);

        txtRoot = findViewById(R.id.txtRootStatus);
        txtPubgLabel = findViewById(R.id.txtPubgLabel);
        txtPubg = findViewById(R.id.txtPubgStatus);
        txtAbi = findViewById(R.id.txtAbiStatus);
        txtDaemon = findViewById(R.id.txtDaemonStatus);
        txtServiceBadge = findViewById(R.id.txtServiceBadge);
        txtModeHint = findViewById(R.id.txtModeHint);
        txtAccountEmail = findViewById(R.id.txtAccountEmail);
        txtAccountPlan = findViewById(R.id.txtAccountPlan);
        txtAccountRemaining = findViewById(R.id.txtAccountRemaining);
        TextView btnLogout = findViewById(R.id.btnLogout);
        radioMode = findViewById(R.id.radioMode);
        rbRootMode = findViewById(R.id.rbRootMode);
        rbNonRootMode = findViewById(R.id.rbNonRootMode);
        radioArch = findViewById(R.id.radioArch);
        rb64 = findViewById(R.id.rb64);
        rb32 = findViewById(R.id.rb32);
        btnGameGlobal = findViewById(R.id.btnGameGlobal);
        btnGameFlash = findViewById(R.id.btnGameFlash);
        btnGameKr = findViewById(R.id.btnGameKr);
        btnGameBgmi = findViewById(R.id.btnGameBgmi);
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
        if (!getExpectedDaemonBuildStamp().equals(cachedVer) || daemonPath == null || daemonPath.isEmpty() || !new File(daemonPath).exists()) {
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

        selectedGame = CryonexConfig.gameVersion;
        if (selectedGame < CryonexConfig.GAME_GLOBAL || selectedGame > CryonexConfig.GAME_BGMI) {
            selectedGame = CryonexConfig.GAME_GLOBAL;
        }
        // Smart first-launch pick: if Global isn't installed but FLASH is installed & unlocked, auto-select FLASH
        if (!isPackageInstalled(CryonexConfig.getGamePackage(selectedGame))) {
            int[] priority = {CryonexConfig.GAME_FLASH, CryonexConfig.GAME_GLOBAL, CryonexConfig.GAME_KR, CryonexConfig.GAME_BGMI};
            for (int gid : priority) {
                if (AuthManager.appConfig.isGameUnlocked(gid) && isPackageInstalled(CryonexConfig.getGamePackage(gid))) {
                    selectedGame = gid;
                    CryonexConfig.gameVersion = selectedGame;
                    CryonexConfig.save(this);
                    break;
                }
            }
        }

        String primaryAbi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        selected64 = primaryAbi.contains("64");

        radioMode.setOnCheckedChangeListener((group, checkedId) -> {
            if (suppressRadioCallbacks) return;
            int requested = (checkedId == R.id.rbNonRootMode)
                    ? CryonexConfig.MODE_VM : CryonexConfig.MODE_ROOT;
            boolean unlocked = (requested == CryonexConfig.MODE_ROOT)
                    ? AuthManager.appConfig.modeRoot : AuthManager.appConfig.modeNonRoot;
            if (!unlocked) {
                showLockedToast(requested == CryonexConfig.MODE_ROOT ? "Root Mode" : "VM / Non-Root Mode");
                suppressRadioCallbacks = true;
                rbRootMode.setChecked(selectedMode == CryonexConfig.MODE_ROOT);
                rbNonRootMode.setChecked(selectedMode == CryonexConfig.MODE_VM);
                suppressRadioCallbacks = false;
                return;
            }
            selectedMode = requested;
            CryonexConfig.execMode = selectedMode;
            CryonexConfig.save(this);
            prefs.edit().putBoolean("nonRootMode", selectedMode == CryonexConfig.MODE_VM).apply();
            applyModeUi(selectedMode, selectedMode == CryonexConfig.MODE_ROOT);
        });

        radioArch.setOnCheckedChangeListener((group, checkedId) -> {
            if (suppressRadioCallbacks) return;
            boolean req64 = (checkedId == R.id.rb64);
            boolean unlocked = req64 ? AuthManager.appConfig.arch64 : AuthManager.appConfig.arch32;
            if (!unlocked) {
                showLockedToast(req64 ? "64-Bit Engine" : "32-Bit Engine");
                suppressRadioCallbacks = true;
                rb64.setChecked(selected64);
                rb32.setChecked(!selected64);
                suppressRadioCallbacks = false;
                return;
            }
            selected64 = req64;
        });

        btnGameGlobal.setOnClickListener(v -> onGameVersionClicked(CryonexConfig.GAME_GLOBAL));
        btnGameFlash.setOnClickListener(v -> onGameVersionClicked(CryonexConfig.GAME_FLASH));
        btnGameKr.setOnClickListener(v -> onGameVersionClicked(CryonexConfig.GAME_KR));
        btnGameBgmi.setOnClickListener(v -> onGameVersionClicked(CryonexConfig.GAME_BGMI));

        btnNonRootGuide.setOnClickListener(v -> showNonRootGuideDialog());

        applyRemoteLockControls();
        refreshSelectedGameInfo();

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

        // Sync remote Admin lock controls + silently check GitHub Releases for newer APK
        refreshRemoteConfigAsync();
        AppUpdater.checkForUpdate(this, true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!enforceAuthOrRedirect()) return;
        refreshAccountCard();
        refreshServiceBadge();
        refreshSelectedGameInfo();
        refreshRemoteConfigAsync();
    }

    private void showLockedToast(String featureName) {
        Toast.makeText(this, featureName + " is locked by Admin (under maintenance).", Toast.LENGTH_SHORT).show();
    }

    private boolean isPackageInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void onGameVersionClicked(int gameId) {
        if (!AuthManager.appConfig.isGameUnlocked(gameId)) {
            showLockedToast("PUBG " + CryonexConfig.getGameLabel(gameId));
            return;
        }
        selectedGame = gameId;
        CryonexConfig.gameVersion = gameId;
        CryonexConfig.save(this);
        updateGameButtonsUi();
        refreshSelectedGameInfo();
    }

    private void refreshRemoteConfigAsync() {
        new Thread(() -> {
            boolean updated = AuthManager.fetchAppConfig(this);
            if (updated) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    applyRemoteLockControls();
                    refreshSelectedGameInfo();
                });
            }
        }).start();
    }

    private void applyRemoteLockControls() {
        AuthManager.AppConfig cfg = AuthManager.appConfig;

        // 1. Execution Modes
        rbRootMode.setText(cfg.modeRoot ? "Root" : "Root 🔒");
        rbRootMode.setAlpha(cfg.modeRoot ? 1.0f : 0.45f);
        rbNonRootMode.setText(cfg.modeNonRoot ? "VM / Non-Root" : "VM / Non-Root 🔒");
        rbNonRootMode.setAlpha(cfg.modeNonRoot ? 1.0f : 0.45f);

        if (selectedMode == CryonexConfig.MODE_ROOT && !cfg.modeRoot && cfg.modeNonRoot) {
            selectedMode = CryonexConfig.MODE_VM;
        } else if (selectedMode == CryonexConfig.MODE_VM && !cfg.modeNonRoot && cfg.modeRoot) {
            selectedMode = CryonexConfig.MODE_ROOT;
        }
        CryonexConfig.execMode = selectedMode;
        CryonexConfig.save(this);
        getSharedPreferences("cryonex_prefs", MODE_PRIVATE).edit()
                .putBoolean("nonRootMode", selectedMode == CryonexConfig.MODE_VM)
                .apply();

        // 2. Architecture
        rb64.setText(cfg.arch64 ? "64-Bit (arm64 / x86_64)" : "64-Bit 🔒");
        rb64.setAlpha(cfg.arch64 ? 1.0f : 0.45f);
        rb32.setText(cfg.arch32 ? "32-Bit (armv7 / x86)" : "32-Bit 🔒");
        rb32.setAlpha(cfg.arch32 ? 1.0f : 0.45f);

        if (selected64 && !cfg.arch64 && cfg.arch32) {
            selected64 = false;
        } else if (!selected64 && !cfg.arch32 && cfg.arch64) {
            selected64 = true;
        }

        suppressRadioCallbacks = true;
        rbRootMode.setChecked(selectedMode == CryonexConfig.MODE_ROOT);
        rbNonRootMode.setChecked(selectedMode == CryonexConfig.MODE_VM);
        rb64.setChecked(selected64);
        rb32.setChecked(!selected64);
        suppressRadioCallbacks = false;

        applyModeUi(selectedMode, false);

        // 3. Game Versions (auto-switch away if current selection got locked by admin)
        if (!cfg.isGameUnlocked(selectedGame)) {
            int[] fallbackOrder = {
                    CryonexConfig.GAME_GLOBAL,
                    CryonexConfig.GAME_FLASH,
                    CryonexConfig.GAME_KR,
                    CryonexConfig.GAME_BGMI
            };
            for (int gid : fallbackOrder) {
                if (cfg.isGameUnlocked(gid)) {
                    selectedGame = gid;
                    CryonexConfig.gameVersion = gid;
                    CryonexConfig.save(this);
                    break;
                }
            }
        }
        updateGameButtonsUi();
    }

    private void styleGameButton(Button btn, int gameId, String baseLabel, boolean unlocked) {
        boolean isSelected = (selectedGame == gameId) && unlocked;
        btn.setText(unlocked ? baseLabel : (baseLabel + " 🔒"));
        btn.setAlpha(unlocked ? 1.0f : 0.45f);
        if (isSelected) {
            btn.setBackgroundResource(R.drawable.btn_primary);
            btn.setTextColor(ContextCompat.getColor(this, R.color.cx_bg));
        } else if (unlocked) {
            btn.setBackgroundResource(R.drawable.btn_outline_cyan);
            btn.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
        } else {
            btn.setBackgroundResource(R.drawable.btn_outline_cyan);
            btn.setTextColor(ContextCompat.getColor(this, R.color.cx_muted));
        }
    }

    private void updateGameButtonsUi() {
        AuthManager.AppConfig cfg = AuthManager.appConfig;
        styleGameButton(btnGameGlobal, CryonexConfig.GAME_GLOBAL, "GLOBAL", cfg.gameGlobal);
        styleGameButton(btnGameFlash, CryonexConfig.GAME_FLASH, "FLASH", cfg.gameFlash);
        styleGameButton(btnGameKr, CryonexConfig.GAME_KR, "KR", cfg.gameKr);
        styleGameButton(btnGameBgmi, CryonexConfig.GAME_BGMI, "BGMI", cfg.gameBgmi);
    }

    private void refreshSelectedGameInfo() {
        String label = CryonexConfig.getGameLabel(selectedGame);
        String pkg = CryonexConfig.getGamePackage(selectedGame);
        txtPubgLabel.setText("Target Client (" + label + ")");

        String primaryAbi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";

        try {
            PackageInfo info = getPackageManager().getPackageInfo(pkg, 0);
            hasSelectedGame = true;
            String ver = info.versionName != null ? info.versionName : "Installed";
            txtPubg.setText("v" + ver);
            txtPubg.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));

            String nativeDir = info.applicationInfo.nativeLibraryDir;
            boolean is64 = nativeDir != null && nativeDir.contains("64");
            txtAbi.setText(primaryAbi + (is64 ? " • 64b" : " • 32b"));

            if (!primaryAbi.startsWith("x86")) {
                boolean target64 = is64;
                if (target64 && !AuthManager.appConfig.arch64 && AuthManager.appConfig.arch32) target64 = false;
                if (!target64 && !AuthManager.appConfig.arch32 && AuthManager.appConfig.arch64) target64 = true;
                selected64 = target64;
                suppressRadioCallbacks = true;
                rb64.setChecked(selected64);
                rb32.setChecked(!selected64);
                suppressRadioCallbacks = false;
            }
        } catch (PackageManager.NameNotFoundException e) {
            hasSelectedGame = false;
            txtPubg.setText("Not Installed");
            txtPubg.setTextColor(ContextCompat.getColor(this, R.color.cx_warn));
            txtAbi.setText(primaryAbi);
        }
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
            return selected64 ? "sock_x86_64" : "sock_x86";
        }
        if ("x86".equals(primaryAbi)) {
            return "sock_x86";
        }
        return selected64 ? "sock64" : "sock";
    }

    private void launchCryonex(int mode) {
        if (!enforceAuthOrRedirect()) return;

        // Enforce server-controlled Admin locks before launching
        AuthManager.AppConfig cfg = AuthManager.appConfig;
        if (mode == CryonexConfig.MODE_ROOT && !cfg.modeRoot) {
            showLockedToast("Root Mode");
            return;
        }
        if (mode == CryonexConfig.MODE_VM && !cfg.modeNonRoot) {
            showLockedToast("VM / Non-Root Mode");
            return;
        }
        if (selected64 && !cfg.arch64) {
            showLockedToast("64-Bit Engine");
            return;
        }
        if (!selected64 && !cfg.arch32) {
            showLockedToast("32-Bit Engine");
            return;
        }
        if (!cfg.isGameUnlocked(selectedGame)) {
            showLockedToast("PUBG " + CryonexConfig.getGameLabel(selectedGame));
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            Toast.makeText(this, "Grant overlay permission and tap Start again", Toast.LENGTH_SHORT).show();
            return;
        }

        refreshSelectedGameInfo();
        String gameLabel = CryonexConfig.getGameLabel(selectedGame);
        String gamePkg = CryonexConfig.getGamePackage(selectedGame);
        if (!hasSelectedGame) {
            new AlertDialog.Builder(this)
                    .setTitle("Target Client Not Installed")
                    .setMessage("PUBG Mobile " + gameLabel + " (" + gamePkg + ") was not detected on this device.\n\n" +
                            "Install PUBG " + gameLabel + " or switch Target Game Version, then tap Start again.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        String assetName = resolveDaemonAssetName();
        String cachedVer = prefs.getString("daemonVersion", "");
        File daemonFile = new File(getFilesDir(), assetName);
        if (!getExpectedDaemonBuildStamp().equals(cachedVer) || !daemonFile.exists() || daemonFile.length() < 1024) {
            Toast.makeText(this, "Remote engine (" + assetName + " v" + BuildConfig.VERSION_NAME + ") not synced! Tap SYNC ENGINE first.", Toast.LENGTH_LONG).show();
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
        CryonexConfig.gameVersion = selectedGame;
        CryonexConfig.save(this);
        prefs.edit()
                .putString("daemonPath", daemonPath)
                .putBoolean("nonRootMode", mode == CryonexConfig.MODE_VM)
                .apply();

        startFloatServices(mode == CryonexConfig.MODE_VM);
        Toast.makeText(this,
                "Cryonex V" + BuildConfig.VERSION_NAME + " started (" + gameLabel + (mode == CryonexConfig.MODE_VM ? " • Non-Root)" : ")"),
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
            btnStart.setText("START CRYONEX V" + BuildConfig.VERSION_NAME + " (NON-ROOT)");
            txtRoot.setText("VM / Container");
            txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
            txtModeHint.setText("Best non-root stability: run inside a 64-bit Android VM (Virtual Master / VPhoneGaga), NOT hook-based Virtual Space.");
        } else {
            btnStart.setText("START CRYONEX V" + BuildConfig.VERSION_NAME);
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
        String buildStamp = getExpectedDaemonBuildStamp();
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
                        .putString("daemonVersion", buildStamp)
                        .putString("daemonSource", "Remote (" + tag + ")")
                        .apply();
                runOnUiThread(() -> {
                    btnUpdateDaemon.setEnabled(true);
                    btnUpdateDaemon.setText("SYNC ENGINE");
                    txtDaemon.setText("Remote (" + tag + ")");
                    txtDaemon.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                    Toast.makeText(this, "Synced " + assetName + " (" + tag + " / v" + BuildConfig.VERSION_NAME + ")!", Toast.LENGTH_SHORT).show();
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
