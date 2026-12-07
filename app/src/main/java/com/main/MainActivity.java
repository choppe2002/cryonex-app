package com.main;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.cryonex.app.BuildConfig;
import com.cryonex.app.R;

import java.io.File;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    public static final String PUBG_GLOBAL_PKG = "com.tencent.ig";
    public static String daemonPath = "";
    private static final int REQ_VPN_CONSENT = 4108;

    private boolean hasRoot = false;
    private boolean hasSelectedGame = false;
    private int selectedMode = CryonexConfig.MODE_ROOT; // 0=Root, 1=VM/Non-Root
    private int selectedGame = CryonexConfig.GAME_GLOBAL;
    private boolean selected64 = true;
    private boolean suppressRadioCallbacks = false;
    private boolean pendingLaunchAfterVpn = false;
    private int pendingLaunchMode = CryonexConfig.MODE_ROOT;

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
    private Button btnGameVn;
    private Button btnGameTw;
    private TextView txtVirtualBadge;
    private TextView txtVirtualInfo;
    private Button btnVirtualClone;
    private Button btnVirtualLaunch;
    private TextView txtFirewallBadge;
    private Switch swFirewall;
    private TextView txtFirewallRules;
    private TextView txtFirewallStats;
    private Button btnFirewallRules;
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
        btnGameVn = findViewById(R.id.btnGameVn);
        btnGameTw = findViewById(R.id.btnGameTw);
        txtVirtualBadge = findViewById(R.id.txtVirtualBadge);
        txtVirtualInfo = findViewById(R.id.txtVirtualInfo);
        btnVirtualClone = findViewById(R.id.btnVirtualClone);
        btnVirtualLaunch = findViewById(R.id.btnVirtualLaunch);
        txtFirewallBadge = findViewById(R.id.txtFirewallBadge);
        swFirewall = findViewById(R.id.swFirewall);
        txtFirewallRules = findViewById(R.id.txtFirewallRules);
        txtFirewallStats = findViewById(R.id.txtFirewallStats);
        btnFirewallRules = findViewById(R.id.btnFirewallRules);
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
            stopFirewallService();
            VirtualSpaceManager.stopAllVirtualGames();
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
        if (selectedGame < CryonexConfig.GAME_GLOBAL || selectedGame > CryonexConfig.GAME_TW) {
            selectedGame = CryonexConfig.GAME_GLOBAL;
        }
        // Smart first-launch pick: if Global isn't installed but FLASH is installed & unlocked, auto-select FLASH
        if (!isPackageInstalled(VirtualSpaceManager.resolveInstalledPackage(this, selectedGame))) {
            int[] priority = {
                    CryonexConfig.GAME_FLASH, CryonexConfig.GAME_GLOBAL,
                    CryonexConfig.GAME_KR, CryonexConfig.GAME_BGMI,
                    CryonexConfig.GAME_VN, CryonexConfig.GAME_TW
            };
            for (int gid : priority) {
                if (AuthManager.appConfig.isGameUnlocked(gid)
                        && isPackageInstalled(VirtualSpaceManager.resolveInstalledPackage(this, gid))) {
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
        btnGameVn.setOnClickListener(v -> onGameVersionClicked(CryonexConfig.GAME_VN));
        btnGameTw.setOnClickListener(v -> onGameVersionClicked(CryonexConfig.GAME_TW));

        btnVirtualClone.setOnClickListener(v -> cloneSelectedGameToVirtualSpace());
        btnVirtualLaunch.setOnClickListener(v -> launchSelectedGameInVirtualSpace());
        txtVirtualInfo.setOnClickListener(v -> {
            String crash = VirtualSpaceManager.readLastCrashLog(this);
            if (!crash.isEmpty()) showVirtualCrashDialog(crash);
        });

        swFirewall.setChecked(CryonexConfig.firewallEnabled);
        swFirewall.setOnCheckedChangeListener((btn, isChecked) -> {
            CryonexConfig.firewallEnabled = isChecked;
            CryonexConfig.save(this);
            if (isChecked) {
                requestStartFirewall(false, selectedMode);
            } else {
                stopFirewallService();
                refreshFirewallCard();
            }
        });
        btnFirewallRules.setOnClickListener(v -> showFirewallRulesDialog());

        btnNonRootGuide.setOnClickListener(v -> showNonRootGuideDialog());

        applyRemoteLockControls();
        refreshSelectedGameInfo();
        refreshVirtualSpaceCard();
        refreshFirewallCard();

        btnStart.setOnClickListener(v -> launchCryonex(selectedMode));

        btnStop.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            stopFirewallService();
            VirtualSpaceManager.stopAllVirtualGames();
            refreshServiceBadge();
            refreshFirewallCard();
            refreshVirtualSpaceCard();
            Toast.makeText(this, "All Cryonex services, firewall & virtual space stopped", Toast.LENGTH_SHORT).show();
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
        refreshVirtualSpaceCard();
        refreshFirewallCard();
        refreshRemoteConfigAsync();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN_CONSENT) {
            if (resultCode == RESULT_OK) {
                startFirewallServiceNow();
                if (pendingLaunchAfterVpn) {
                    pendingLaunchAfterVpn = false;
                    completeLaunchCryonex(pendingLaunchMode);
                }
            } else {
                pendingLaunchAfterVpn = false;
                Toast.makeText(this, "VPN Firewall permission denied", Toast.LENGTH_SHORT).show();
                refreshFirewallCard();
            }
        }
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
        refreshVirtualSpaceCard();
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
                    CryonexConfig.GAME_BGMI,
                    CryonexConfig.GAME_VN,
                    CryonexConfig.GAME_TW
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
        styleGameButton(btnGameVn, CryonexConfig.GAME_VN, "VN", cfg.gameVn);
        styleGameButton(btnGameTw, CryonexConfig.GAME_TW, "TW", cfg.gameTw);
    }

    private void refreshSelectedGameInfo() {
        String label = CryonexConfig.getGameLabel(selectedGame);
        String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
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
        String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        boolean inVirtual = VirtualSpaceManager.isVirtualInstalled(gamePkg);
        if (!hasSelectedGame && !inVirtual) {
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

        if (CryonexConfig.firewallEnabled && !CryonexFirewallService.isRunning) {
            Intent vpnIntent = VpnService.prepare(this);
            if (vpnIntent != null) {
                pendingLaunchAfterVpn = true;
                pendingLaunchMode = mode;
                startActivityForResult(vpnIntent, REQ_VPN_CONSENT);
                return;
            }
            startFirewallServiceNow();
        }
        completeLaunchCryonex(mode);
    }

    private void completeLaunchCryonex(int mode) {
        String gameLabel = CryonexConfig.getGameLabel(selectedGame);
        String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);

        CryonexConfig.execMode = mode;
        CryonexConfig.gameVersion = selectedGame;
        CryonexConfig.save(this);
        prefs.edit()
                .putString("daemonPath", daemonPath)
                .putBoolean("nonRootMode", mode == CryonexConfig.MODE_VM)
                .apply();

        startFloatServices(mode == CryonexConfig.MODE_VM);
        refreshFirewallCard();

        if (mode == CryonexConfig.MODE_VM && VirtualSpaceManager.isEngineAvailable()
                && CryonexConfig.virtualSpaceAutoLaunch) {
            launchPackageInVirtualSpaceAsync(gamePkg);
        } else {
            Toast.makeText(this,
                    "Cryonex V" + BuildConfig.VERSION_NAME + " started (" + gameLabel
                            + (mode == CryonexConfig.MODE_VM ? " • Non-Root)" : ")"),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshVirtualSpaceCard() {
        if (txtVirtualBadge == null || txtVirtualInfo == null) return;
        String label = CryonexConfig.getGameLabel(selectedGame);
        String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        if (!VirtualSpaceManager.isEngineAvailable()) {
            String err = CryonexApplication.virtualEngineError;
            if (!VirtualSpaceManager.isArmDevice()) {
                txtVirtualBadge.setText("ARM ONLY");
                txtVirtualBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_warn));
                txtVirtualInfo.setText("Virtual Space container requires ARM64/ARMv7 device (" + pkg + ").");
            } else {
                txtVirtualBadge.setText("INIT ERR");
                txtVirtualBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_err));
                txtVirtualInfo.setText("Engine init failed: " + ((err != null && !err.isEmpty()) ? err : "restart app"));
            }
            return;
        }
        boolean cloned = VirtualSpaceManager.isVirtualInstalled(pkg);
        boolean hostInst = VirtualSpaceManager.isHostInstalled(this, pkg);
        if (cloned) {
            String lastCrash = VirtualSpaceManager.readLastCrashLog(this);
            if (!lastCrash.isEmpty()) {
                txtVirtualBadge.setText("CRASH LOG");
                txtVirtualBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_err));
                String firstLine = lastCrash.replace("\r", "").split("\n")[0];
                txtVirtualInfo.setText("Last launch crashed (" + firstLine + "). Tap here to view crash log.");
            } else {
                txtVirtualBadge.setText("CLONED");
                txtVirtualBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                txtVirtualInfo.setText(label + " (" + pkg + ") is cloned inside Cryonex Virtual Space and ready for Non-Root launch.");
            }
        } else if (hostInst) {
            txtVirtualBadge.setText("NOT CLONED");
            txtVirtualBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
            txtVirtualInfo.setText(label + " (" + pkg + ") detected on host. Tap CLONE GAME or LAUNCH IN SPACE.");
        } else {
            txtVirtualBadge.setText("NO GAME");
            txtVirtualBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_warn));
            txtVirtualInfo.setText("Install " + label + " (" + pkg + ") on device to clone into Virtual Space.");
        }
    }

    private void showVirtualCrashDialog(String crashLog) {
        new AlertDialog.Builder(this)
                .setTitle("Virtual Space Crash Diagnostic")
                .setMessage(crashLog.length() > 2500 ? crashLog.substring(0, 2500) + "\n..." : crashLog)
                .setPositiveButton("Copy Log", (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("cryonex_vspace_crash", crashLog));
                        Toast.makeText(this, "Crash log copied!", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("Clear", (d, w) -> {
                    VirtualSpaceManager.clearLastCrashLog(this);
                    refreshVirtualSpaceCard();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void cloneSelectedGameToVirtualSpace() {
        final String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        btnVirtualClone.setEnabled(false);
        btnVirtualClone.setText("CLONING...");
        new Thread(() -> {
            VirtualSpaceManager.ActionResult res = VirtualSpaceManager.cloneToVirtualSpace(this, pkg);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                btnVirtualClone.setEnabled(true);
                btnVirtualClone.setText("CLONE GAME");
                refreshVirtualSpaceCard();
                Toast.makeText(this, res.message, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private void launchSelectedGameInVirtualSpace() {
        final String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        if (CryonexConfig.firewallEnabled && !CryonexFirewallService.isRunning) {
            requestStartFirewall(false, CryonexConfig.MODE_VM);
        }
        launchPackageInVirtualSpaceAsync(pkg);
    }

    private void launchPackageInVirtualSpaceAsync(String pkg) {
        btnVirtualLaunch.setEnabled(false);
        btnVirtualLaunch.setText("LAUNCHING...");
        new Thread(() -> {
            VirtualSpaceManager.ActionResult res = VirtualSpaceManager.launchInVirtualSpace(this, pkg);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                btnVirtualLaunch.setEnabled(true);
                btnVirtualLaunch.setText("LAUNCH IN SPACE");
                refreshVirtualSpaceCard();
                Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    private void requestStartFirewall(boolean continueLaunch, int mode) {
        Intent vpnIntent = VpnService.prepare(this);
        if (vpnIntent != null) {
            pendingLaunchAfterVpn = continueLaunch;
            pendingLaunchMode = mode;
            startActivityForResult(vpnIntent, REQ_VPN_CONSENT);
        } else {
            startFirewallServiceNow();
            if (continueLaunch) {
                completeLaunchCryonex(mode);
            }
        }
    }

    private void startFirewallServiceNow() {
        Intent i = new Intent(this, CryonexFirewallService.class);
        i.setAction(CryonexFirewallService.ACTION_START);
        i.putExtra(CryonexFirewallService.EXTRA_INCLUDE_SELF, selectedMode == CryonexConfig.MODE_VM);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(i);
        } else {
            startService(i);
        }
        txtFirewallBadge.postDelayed(this::refreshFirewallCard, 250L);
    }

    private void stopFirewallService() {
        Intent i = new Intent(this, CryonexFirewallService.class);
        i.setAction(CryonexFirewallService.ACTION_STOP);
        startService(i);
    }

    private void refreshFirewallCard() {
        if (txtFirewallBadge == null || txtFirewallRules == null || txtFirewallStats == null) return;
        List<FirewallRuleStore.PortRule> rules = FirewallRuleStore.loadRules(this);
        txtFirewallRules.setText(FirewallRuleStore.summarizeRules(rules));
        txtFirewallStats.setText(String.format(Locale.US, "Blocked: %d • Allowed: %d",
                CryonexFirewallService.blockedPackets.get(),
                CryonexFirewallService.allowedPackets.get()));
        if (CryonexFirewallService.isRunning) {
            txtFirewallBadge.setText("● ACTIVE");
            txtFirewallBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
        } else {
            txtFirewallBadge.setText("● OFF");
            txtFirewallBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_muted));
        }
    }

    private void showFirewallRulesDialog() {
        final List<FirewallRuleStore.PortRule> rules = FirewallRuleStore.loadRules(this);
        final String[] items = new String[rules.size()];
        for (int i = 0; i < rules.size(); i++) {
            items[i] = rules.get(i).formatDisplay();
        }
        new AlertDialog.Builder(this)
                .setTitle("Pre-Loaded TCP Firewall Rules")
                .setItems(items, (d, which) -> new AlertDialog.Builder(this)
                        .setTitle("Remove Rule?")
                        .setMessage("Delete rule: " + items[which] + "?")
                        .setPositiveButton("Delete", (d2, w2) -> {
                            FirewallRuleStore.removeRuleAt(this, which);
                            reloadFirewallIfRunning();
                            refreshFirewallCard();
                        })
                        .setNegativeButton("Cancel", null)
                        .show())
                .setPositiveButton("Add Port", (d, w) -> showAddFirewallRuleDialog())
                .setNeutralButton("Reset Defaults", (d, w) -> {
                    FirewallRuleStore.resetDefaults(this);
                    reloadFirewallIfRunning();
                    refreshFirewallCard();
                    Toast.makeText(this, "Default TCP port rules restored", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showAddFirewallRuleDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        EditText etPort = new EditText(this);
        etPort.setHint("TCP Port (0 - 65535)");
        etPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(etPort);

        RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton rbDeny = new RadioButton(this);
        rbDeny.setText("DENY");
        rbDeny.setChecked(true);
        RadioButton rbAllow = new RadioButton(this);
        rbAllow.setText("ALLOW");
        rg.addView(rbDeny);
        rg.addView(rbAllow);
        box.addView(rg);

        new AlertDialog.Builder(this)
                .setTitle("Add TCP Port Rule (WiFi + Mobile)")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    try {
                        int port = Integer.parseInt(etPort.getText().toString().trim());
                        if (port < 0 || port > 65535) throw new NumberFormatException();
                        boolean deny = rbDeny.isChecked();
                        FirewallRuleStore.addRule(this,
                                new FirewallRuleStore.PortRule("tcp", port, !deny, !deny, deny));
                        reloadFirewallIfRunning();
                        refreshFirewallCard();
                    } catch (Exception e) {
                        Toast.makeText(this, "Enter a valid port (0-65535)", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void reloadFirewallIfRunning() {
        if (CryonexFirewallService.isRunning) {
            Intent i = new Intent(this, CryonexFirewallService.class);
            i.setAction(CryonexFirewallService.ACTION_RELOAD_RULES);
            startService(i);
        }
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
            btnStart.setText("START CRYONEX V" + BuildConfig.VERSION_NAME + " (VIRTUAL SPACE)");
            txtRoot.setText("Virtual Space (Non-Root)");
            txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
            txtModeHint.setText("Runs cloned PUBG Mobile inside Cryonex Virtual Space with Non-Root engine + built-in TCP VPN Firewall.");
        } else {
            btnStart.setText("START CRYONEX V" + BuildConfig.VERSION_NAME);
            txtModeHint.setText("Direct native execution via Magisk, KernelSU, APatch, or rooted emulator (highest stability).");
            refreshRootStatus(showPopupIfDenied);
        }
    }

    private void showNonRootGuideDialog() {
        new AlertDialog.Builder(this)
                .setTitle("Non-Root Virtual Space & Firewall Guide")
                .setMessage(
                        "1. Built-in Virtual Space (ARM64 / ARMv7):\n" +
                        "   • Select VM / Non-Root Mode.\n" +
                        "   • Tap CLONE GAME (or LAUNCH IN SPACE) to clone your installed target client (Global, FLASH, KR, BGMI, VN, TW) into Cryonex's isolated sandbox container.\n" +
                        "   • Toggle TCP PORT FIREWALL (VPN) to enforce pre-loaded WiFi + Mobile TCP rules (ALLOW: 17500, 430, 1999, 0 | DENY: 600, 8085, 8086, 9999, 0).\n\n" +
                        "2. Alternative — 64-Bit Android VM (Virtual Master / VPhoneGaga):\n" +
                        "   • If your device OEM blocks userspace containers, run Cryonex inside a 64-bit Android VM with Root Mode enabled.\n\n" +
                        "3. Rooted PC Emulator (MuMu 12 / LDPlayer 9 / AVD):\n" +
                        "   • Cryonex ships x86_64 binaries for direct desktop testing.")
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
