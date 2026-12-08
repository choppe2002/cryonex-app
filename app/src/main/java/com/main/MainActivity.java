package com.main;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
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
import androidx.core.content.FileProvider;

import com.cryonex.app.BuildConfig;
import com.cryonex.app.R;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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
    private TextView txtShieldBadge;
    private Switch swCryonexShield;
    private TextView txtShieldModeInfo;
    private LinearLayout rowShieldBlocked;
    private TextView txtShieldTotalBlocked;
    private TextView txtShieldSubStatus;
    private Button btnLiveSockets;
    private Button btnEnvHealth;
    private Button btnCleanLogs;
    private TextView btnDumpOffsets;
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

        TextView txtMainTitle = findViewById(R.id.txtMainTitle);
        if (txtMainTitle != null) {
            txtMainTitle.setText("CRYONEX V" + BuildConfig.VERSION_NAME);
        }
        TextView txtEngineLabel = findViewById(R.id.txtEngineLabel);
        if (txtEngineLabel != null) {
            txtEngineLabel.setText("Engine Binary (v" + BuildConfig.VERSION_NAME + ")");
        }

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
        txtShieldBadge = findViewById(R.id.txtShieldBadge);
        swCryonexShield = findViewById(R.id.swCryonexShield);
        txtShieldModeInfo = findViewById(R.id.txtShieldModeInfo);
        rowShieldBlocked = findViewById(R.id.rowShieldBlocked);
        txtShieldTotalBlocked = findViewById(R.id.txtShieldTotalBlocked);
        txtShieldSubStatus = findViewById(R.id.txtShieldSubStatus);
        btnLiveSockets = findViewById(R.id.btnLiveSockets);
        btnEnvHealth = findViewById(R.id.btnEnvHealth);
        btnCleanLogs = findViewById(R.id.btnCleanLogs);
        btnStart = findViewById(R.id.btnStart);
        Button btnStop = findViewById(R.id.btnStop);
        btnUpdateDaemon = findViewById(R.id.btnUpdateDaemon);
        Button btnCheckUpdate = findViewById(R.id.btnCheckUpdate);
        Button btnTelegram = findViewById(R.id.btnTelegram);
        btnCheckUpdate.setText("CHECK FOR UPDATES (v" + BuildConfig.VERSION_NAME + ")");
        TextView btnNonRootGuide = findViewById(R.id.btnNonRootGuide);
        TextView btnSpaceLog = findViewById(R.id.btnSpaceLog);
        btnDumpOffsets = findViewById(R.id.btnDumpOffsets);

        refreshAccountCard();

        btnLogout.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            stopFirewallService();
            VirtualSpaceManager.stopAllVirtualGames();
            PacketShieldStore.clearLiveStats(this);
            final String curPkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
            LiveTelemetry.sendOfflineAsync(this);
            new Thread(() -> {
                RootIptablesFirewall.clear();
                RootPacketShield.disarm(curPkg);
            }).start();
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
                showLockedToast(requested == CryonexConfig.MODE_ROOT ? "Root Mode" : "Non-Root Mode");
                suppressRadioCallbacks = true;
                rbRootMode.setChecked(selectedMode == CryonexConfig.MODE_ROOT);
                rbNonRootMode.setChecked(selectedMode == CryonexConfig.MODE_VM);
                suppressRadioCallbacks = false;
                return;
            }
            selectedMode = requested;
            if (selectedMode == CryonexConfig.MODE_VM) {
                new Thread(() -> CryonexApplication.ensureVirtualEngineReady(getApplicationContext()), "cx-bcore-init").start();
            }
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

        btnSpaceLog.setOnClickListener(v -> showSpaceLogcatDialog());
        if (btnDumpOffsets != null) {
            btnDumpOffsets.setOnClickListener(v -> runOffsetDumperAsync());
        }

        boolean shieldOn = CryonexConfig.firewallEnabled || CryonexConfig.packetShieldEnabled;
        CryonexConfig.firewallEnabled = shieldOn;
        CryonexConfig.packetShieldEnabled = shieldOn;
        PacketShieldStore.syncNativeConfig(this, shieldOn);
        swCryonexShield.setChecked(shieldOn);
        swCryonexShield.setOnCheckedChangeListener((btn, isChecked) -> {
            CryonexConfig.firewallEnabled = isChecked;
            CryonexConfig.packetShieldEnabled = isChecked;
            CryonexConfig.save(this);
            syncPacketShieldConfigAll(isChecked, true);
            if (selectedMode == CryonexConfig.MODE_ROOT) {
                if (isChecked) {
                    if (CryonexFirewallService.isRunning) stopFirewallService();
                    applyRootIptablesFirewallAsync(false);
                } else {
                    clearRootIptablesFirewallAsync();
                }
            } else {
                if (isChecked) {
                    requestStartFirewall(false, selectedMode);
                } else {
                    stopFirewallService();
                    refreshUnifiedShieldCard();
                }
            }
        });
        rowShieldBlocked.setOnClickListener(v -> showShieldBlockedDialog());
        if (btnLiveSockets != null) btnLiveSockets.setOnClickListener(v -> showLiveSocketsDialog());
        if (btnEnvHealth != null) btnEnvHealth.setOnClickListener(v -> showEnvHealthDialog());
        if (btnCleanLogs != null) btnCleanLogs.setOnClickListener(v -> runCleanLogsAsync());

        btnNonRootGuide.setOnClickListener(v -> showNonRootGuideDialog());

        applyRemoteLockControls();
        refreshSelectedGameInfo();
        refreshFirewallCard();
        refreshPacketShieldCard();

        btnStart.setOnClickListener(v -> launchCryonex(selectedMode));

        btnStop.setOnClickListener(v -> {
            getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                    .edit().putBoolean("overlayShouldRun", false).apply();
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            stopFirewallService();
            VirtualSpaceManager.stopAllVirtualGames();
            PacketShieldStore.clearLiveStats(this);
            final String curPkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
            final boolean autoClean = CryonexConfig.shieldAutoCleanOnStop && (selectedMode == CryonexConfig.MODE_ROOT);
            new Thread(() -> {
                RootIptablesFirewall.clear();
                RootPacketShield.disarm(curPkg);
                if (autoClean) {
                    RootShieldToolkit.cleanAppLogs(curPkg);
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    refreshFirewallCard();
                    refreshPacketShieldCard();
                });
            }).start();
            refreshServiceBadge();
            refreshFirewallCard();
            refreshPacketShieldCard();
            Toast.makeText(this, "All Cryonex services, firewall & shield stopped", Toast.LENGTH_SHORT).show();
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

        // Sync remote Admin lock controls + start live telemetry + silently check GitHub Releases for newer APK
        LiveTelemetry.start(this);
        LiveTelemetry.pingNow(this);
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
        refreshFirewallCard();
        refreshPacketShieldCard();
        refreshRemoteConfigAsync();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (FloatLogo.isRunning || Overlay.isRunning) {
            RootShieldToolkit.protectProcessFromLmk(this);
        }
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
        rbNonRootMode.setText(cfg.modeNonRoot ? "Non-Root" : "Non-Root 🔒");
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
            showLockedToast("Non-Root Mode");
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

        if (mode == CryonexConfig.MODE_VM && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && !Environment.isExternalStorageManager()) {
            new AlertDialog.Builder(this)
                    .setTitle("All Files Access Required (OBB/PAK)")
                    .setMessage("Non-Root Virtual Space needs 'All files access' permission so PUBG Mobile can read its OBB & PAK files without crashing.\n\nEnable Cryonex on the next screen, then tap LAUNCH PUBG again.")
                    .setPositiveButton("Grant Permission", (d, w) -> {
                        try {
                            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Throwable t) {
                            try {
                                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                            } catch (Throwable ignored) {}
                        }
                    })
                    .setNegativeButton("Continue Anyway", (d, w) -> continueLaunchAfterPermissions(mode))
                    .show();
            return;
        }

        continueLaunchAfterPermissions(mode);
    }

    private void continueLaunchAfterPermissions(int mode) {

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

        if (CryonexConfig.shieldAutoArm && !CryonexConfig.firewallEnabled) {
            CryonexConfig.firewallEnabled = true;
            CryonexConfig.packetShieldEnabled = true;
            CryonexConfig.save(this);
            refreshFirewallCard();
            refreshPacketShieldCard();
        }

        if (CryonexConfig.firewallEnabled) {
            if (mode == CryonexConfig.MODE_ROOT) {
                if (CryonexFirewallService.isRunning) {
                    stopFirewallService();
                }
                applyRootIptablesFirewallAsync(true);
                return;
            }
            if (!CryonexFirewallService.isRunning) {
                Intent vpnIntent = VpnService.prepare(this);
                if (vpnIntent != null) {
                    pendingLaunchAfterVpn = true;
                    pendingLaunchMode = mode;
                    startActivityForResult(vpnIntent, REQ_VPN_CONSENT);
                    return;
                }
                startFirewallServiceNow();
            }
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

        PacketShieldStore.syncNativeConfig(this, CryonexConfig.packetShieldEnabled);
        if (mode == CryonexConfig.MODE_VM) {
            PacketShieldStore.clearLiveStats(this);
        } else {
            new Thread(() -> {
                if (CryonexConfig.packetShieldEnabled) {
                    RootPacketShield.arm(this, gamePkg);
                } else {
                    RootPacketShield.disarm(gamePkg);
                }
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) refreshPacketShieldCard();
                });
            }).start();
        }

        startFloatServices(mode == CryonexConfig.MODE_VM);
        refreshFirewallCard();
        refreshPacketShieldCard();

        if (mode == CryonexConfig.MODE_VM) {
            launchPackageInVirtualSpaceAsync(gamePkg);
        } else {
            Toast.makeText(this,
                    "Cryonex V" + BuildConfig.VERSION_NAME + " started (" + gameLabel + ")",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void showSpaceLogcatDialog() {
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            String savedCrash = VirtualSpaceManager.readLastCrashLog(this);
            if (!savedCrash.isEmpty()) {
                sb.append("=== SAVED CRASH ===\n").append(savedCrash).append("\n\n");
            }
            sb.append("=== CRASH BUFFER ===\n");
            try {
                Process pc = Runtime.getRuntime().exec(new String[]{"logcat", "-b", "crash", "-d", "-t", "50"});
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(pc.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                }
                pc.destroy();
            } catch (Throwable ignored) {}
            sb.append("\n=== LIVE LOGCAT TAIL (LAST 120 LINES) ===\n");
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-t", "500"});
                java.util.ArrayDeque<String> tail = new java.util.ArrayDeque<>(140);
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.contains("W Bundle") || line.contains("avc:  denied")) continue;
                        if (line.contains("D NativeCore: set addIORule") || line.contains("D NativeCore: AccessFlag")) continue;
                        if (tail.size() >= 120) tail.removeFirst();
                        tail.addLast(line);
                    }
                }
                p.destroy();
                for (String l : tail) {
                    sb.append(l).append('\n');
                }
            } catch (Throwable t) {
                sb.append("logcat error: ").append(t.getMessage());
            }
            final String fullLog = sb.toString();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                showVirtualCrashDialog(fullLog);
            });
        }).start();
    }

    private void showVirtualCrashDialog(String crashLog) {
        new AlertDialog.Builder(this)
                .setTitle("Non-Root Virtual Space Diagnostic Log")
                .setMessage(crashLog.length() > 3500 ? crashLog.substring(0, 3500) + "\n..." : crashLog)
                .setPositiveButton("Copy Log", (d, w) -> {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("cryonex_vspace_log", crashLog));
                        Toast.makeText(this, "Diagnostic log copied!", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("Clear", (d, w) -> {
                    VirtualSpaceManager.clearLastCrashLog(this);
                    Toast.makeText(this, "Saved crash log cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void launchPackageInVirtualSpaceAsync(String pkg) {
        btnStart.setEnabled(false);
        btnStart.setText("LAUNCHING PUBG...");
        new Thread(() -> {
            VirtualSpaceManager.ActionResult res = VirtualSpaceManager.launchInVirtualSpace(this, pkg);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                btnStart.setEnabled(true);
                btnStart.setText(selectedMode == CryonexConfig.MODE_VM
                        ? "LAUNCH PUBG"
                        : ("START CRYONEX V" + BuildConfig.VERSION_NAME));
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
        if (txtShieldBadge != null) {
            txtShieldBadge.postDelayed(this::refreshUnifiedShieldCard, 250L);
        }
    }

    private void stopFirewallService() {
        Intent i = new Intent(this, CryonexFirewallService.class);
        i.setAction(CryonexFirewallService.ACTION_STOP);
        startService(i);
    }

    private void applyRootIptablesFirewallAsync(boolean continueLaunch) {
        final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        new Thread(() -> {
            RootIptablesFirewall.ApplyResult res = RootIptablesFirewall.apply(this, gamePkg);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshFirewallCard();
                if (!res.ok) {
                    Toast.makeText(this, "iptables: " + res.message, Toast.LENGTH_SHORT).show();
                } else if (!continueLaunch) {
                    Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
                }
                if (continueLaunch) {
                    completeLaunchCryonex(CryonexConfig.MODE_ROOT);
                }
            });
        }).start();
    }

    private void clearRootIptablesFirewallAsync() {
        new Thread(() -> {
            RootIptablesFirewall.clear();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshFirewallCard();
            });
        }).start();
    }

    private void refreshFirewallCard() {
        refreshUnifiedShieldCard();
    }

    private void refreshPacketShieldCard() {
        refreshUnifiedShieldCard();
    }

    private void refreshUnifiedShieldCard() {
        if (txtShieldBadge == null || txtShieldTotalBlocked == null || txtShieldSubStatus == null) return;

        boolean shieldOn = CryonexConfig.firewallEnabled || CryonexConfig.packetShieldEnabled;
        boolean isRoot = (selectedMode == CryonexConfig.MODE_ROOT);

        if (txtShieldModeInfo != null) {
            txtShieldModeInfo.setText(isRoot
                    ? "Root Protection • Automatic Multi-Layer Shield"
                    : "Non-Root Protection • Automatic Multi-Layer Shield");
        }

        PacketShieldStore.LiveStats luaSt = isRoot
                ? RootPacketShield.readLiveStats()
                : PacketShieldStore.readLiveStats(this);

        long l4Blocked = isRoot ? RootIptablesFirewall.blockedPackets.get() : CryonexFirewallService.blockedPackets.get();
        long l4Allowed = isRoot ? RootIptablesFirewall.allowedPackets.get() : CryonexFirewallService.allowedPackets.get();
        long l7Blocked = luaSt.blocked;
        long totalBlocked = l4Blocked + l7Blocked;

        if (isRoot) {
            txtShieldTotalBlocked.setText(String.format(Locale.US,
                    "Blocked: %d  (Kernel L3-L7)", l4Blocked));
        } else {
            txtShieldTotalBlocked.setText(String.format(Locale.US,
                    "Blocked: %d  (Ports: %d • Lua: %d)", totalBlocked, l4Blocked, l7Blocked));
        }

        if (!shieldOn) {
            txtShieldBadge.setText("● OFF");
            txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_muted));
            txtShieldSubStatus.setText("Cryonex Shield OFF • Toggle switch to protect");
            return;
        }

        boolean l4Active = isRoot ? RootIptablesFirewall.isRunning.get() : CryonexFirewallService.isRunning;
        boolean l7Hooked = "HOOKED_NETUTIL".equals(luaSt.status);

        if (l4Active || l7Hooked) {
            txtShieldBadge.setText(isRoot ? "● ROOT ACTIVE" : "● SHIELD ACTIVE");
            txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
        } else if ("SYMBOLS_STRIPPED".equals(luaSt.status)) {
            txtShieldBadge.setText("● NEED RVA");
            txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_warn));
        } else if (isRoot && RootPacketShield.isArmed.get()) {
            txtShieldBadge.setText("● ROOT ARMED");
            txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
        } else {
            txtShieldBadge.setText("● READY");
            txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
        }

        String luaLabel;
        if ("HOOKED_NETUTIL".equals(luaSt.status)) {
            luaLabel = "Lua: HOOKED";
        } else if ("ZERO_INJECT".equals(luaSt.status)) {
            luaLabel = "VPN L3-L7 (Zero-Injection)";
        } else if ("HOOKED_VM".equals(luaSt.status)) {
            luaLabel = "Lua: VM Attached";
        } else if ("WAITING_LIB".equals(luaSt.status)) {
            luaLabel = "Lua: Watching";
        } else if ("SYMBOLS_STRIPPED".equals(luaSt.status)) {
            luaLabel = "Lua: Need RVA";
        } else if (isRoot && RootPacketShield.isArmed.get()) {
            luaLabel = "Lua: Armed";
        } else {
            luaLabel = "Lua: Ready";
        }

        if (isRoot) {
            txtShieldSubStatus.setText("Kernel L3-L7 (Zero-Injection) • Allowed: " + l4Allowed + " • Tap to inspect");
        } else {
            String lastInfo = (luaSt.lastBlocked != null && !luaSt.lastBlocked.isEmpty() && !"none".equals(luaSt.lastBlocked))
                    ? (" • Last: " + luaSt.lastBlocked)
                    : (" • Allowed: " + (l4Allowed + luaSt.allowed));
            txtShieldSubStatus.setText(luaLabel + lastInfo + " • Tap to inspect");
        }

        // Async refresh/reattach kernel iptables counters in Root mode (survives process restart)
        if (isRoot && shieldOn) {
            final String gPkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
            new Thread(() -> {
                boolean active = RootIptablesFirewall.reattachOrRefresh(this, gPkg);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || selectedMode != CryonexConfig.MODE_ROOT) return;
                    long pBlk = RootIptablesFirewall.blockedPackets.get();
                    long pAlw = RootIptablesFirewall.allowedPackets.get();
                    txtShieldTotalBlocked.setText(String.format(Locale.US,
                            "Blocked: %d  (Kernel L3-L7)", pBlk));
                    if (active) {
                        txtShieldBadge.setText("● ROOT ACTIVE");
                        txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
                    }
                    txtShieldSubStatus.setText("Kernel L3-L7 (Zero-Injection) • Allowed: " + pAlw + " • Tap to inspect");
                });
            }).start();
        }
    }

    private void showShieldBlockedDialog() {
        final boolean isRoot = (selectedMode == CryonexConfig.MODE_ROOT);
        new Thread(() -> {
            if (isRoot && RootIptablesFirewall.isRunning.get()) {
                RootIptablesFirewall.refreshStats();
            }
            PacketShieldStore.LiveStats luaSt = isRoot
                    ? RootPacketShield.readLiveStats()
                    : PacketShieldStore.readLiveStats(this);

            long l4Blocked = isRoot ? RootIptablesFirewall.blockedPackets.get() : CryonexFirewallService.blockedPackets.get();
            long l4Allowed = isRoot ? RootIptablesFirewall.allowedPackets.get() : CryonexFirewallService.allowedPackets.get();
            long totalBlocked = l4Blocked + luaSt.blocked;

            StringBuilder sb = new StringBuilder();
            if (isRoot) {
                sb.append("Mode: Root (Kernel L3-L7 + Hosts — External Safe)\n");
                sb.append("Total Blocked: ").append(l4Blocked).append('\n').append('\n');
            } else {
                sb.append("Mode: Non-Root (VPN Firewall + Bcore Lua)\n");
                sb.append("Total Blocked: ").append(totalBlocked)
                  .append("  (Ports: ").append(l4Blocked)
                  .append(" | Lua: ").append(luaSt.blocked).append(")\n\n");
            }

            sb.append("=== NETWORK BLOCKED (L3/L4/L6/L7) ===\n");
            List<String> portHits = isRoot
                    ? RootIptablesFirewall.getBlockedSummary()
                    : CryonexFirewallService.getBlockedPortSummary();
            if (portHits.isEmpty()) {
                sb.append("No blocked network hits recorded yet.\n");
            } else {
                for (String line : portHits) sb.append("• ").append(line).append('\n');
            }
            if (!isRoot) {
                List<String> recent = CryonexFirewallService.getRecentBlockedEvents();
                if (!recent.isEmpty()) {
                    sb.append("\nRecent Blocked Connections:\n");
                    int lim = Math.min(recent.size(), 15);
                    for (int i = 0; i < lim; i++) sb.append("  ").append(recent.get(i)).append('\n');
                }
            }
            sb.append("Allowed Packets: ").append(l4Allowed).append("\n\n");

            if (!isRoot) {
                sb.append("=== BLOCKED LUA PACKETS (LAYER-7) ===\n");
                sb.append("Status: ").append(luaSt.status).append(" (").append(luaSt.module).append(")\n");
                if (luaSt.blockedItems.isEmpty()) {
                    if (luaSt.blocked > 0 && luaSt.lastBlocked != null && !"none".equals(luaSt.lastBlocked)) {
                        sb.append("• ").append(luaSt.lastBlocked).append(" (").append(luaSt.blocked).append(" blocked)\n");
                    } else {
                        sb.append("No blocked Lua NetUtil packets recorded yet.\n");
                    }
                } else {
                    for (String item : luaSt.blockedItems) sb.append("• ").append(item).append('\n');
                }
                sb.append("Allowed Lua Packets: ").append(luaSt.allowed).append('\n');
            }

            final String msg = sb.toString();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshUnifiedShieldCard();
                AppUpdater.showStyledBlockedActivityDialog(
                        this,
                        totalBlocked,
                        msg,
                        this::showShieldBlockedDialog,
                        () -> {
                            android.content.ClipboardManager cm =
                                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("cryonex_shield_log", msg));
                                AppUpdater.showBanner(this, "Shield log copied!", AppUpdater.BANNER_SUCCESS);
                            }
                        },
                        () -> exportShieldLog(msg));
            });
        }).start();
    }

    private void exportShieldLog(String logContent) {
        try {
            File logsDir = new File(getCacheDir(), "logs");
            if (!logsDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                logsDir.mkdirs();
            }
            File outFile = new File(logsDir, "cryonex_shield_log.txt");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write((logContent != null ? logContent : "").getBytes(StandardCharsets.UTF_8));
            }
            Uri uri = FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".fileprovider", outFile);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.putExtra(Intent.EXTRA_SUBJECT, "Cryonex Shield Activity Log");
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "Export Shield Log"));
        } catch (Throwable t) {
            AppUpdater.showBanner(this, "Export failed: " + t.getMessage(), AppUpdater.BANNER_ERROR);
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
        etPort.setHint("Port (0 - 65535)");
        etPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(etPort);

        RadioGroup rgProto = new RadioGroup(this);
        rgProto.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton rbTcp = new RadioButton(this);
        rbTcp.setText("TCP");
        rbTcp.setChecked(true);
        RadioButton rbUdp = new RadioButton(this);
        rbUdp.setText("UDP");
        rgProto.addView(rbTcp);
        rgProto.addView(rbUdp);
        box.addView(rgProto);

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
                .setTitle("Add Layer-4 TCP/UDP Port Rule")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    try {
                        int port = Integer.parseInt(etPort.getText().toString().trim());
                        if (port < 0 || port > 65535) throw new NumberFormatException();
                        boolean deny = rbDeny.isChecked();
                        String proto = rbUdp.isChecked() ? "udp" : "tcp";
                        FirewallRuleStore.addRule(this,
                                new FirewallRuleStore.PortRule(proto, port, !deny, !deny, deny));
                        reloadFirewallIfRunning();
                        refreshUnifiedShieldCard();
                    } catch (Exception e) {
                        Toast.makeText(this, "Enter a valid port (0-65535)", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showIpDomainRulesDialog() {
        final List<String> ips = ShieldRulesStore.loadBlockedIps(this);
        final List<String> domains = ShieldRulesStore.loadBlockedDomains(this);
        final List<String> items = new ArrayList<>();
        final int ipCount = ips.size();
        for (String ip : ips) items.add("L3 IP     " + ip);
        for (String dom : domains) items.add("L6/7 SNI  " + dom);
        if (items.isEmpty()) items.add("(No IP or Domain rules yet)");

        new AlertDialog.Builder(this)
                .setTitle("Layer-3 IP & Layer-6/7 TLS SNI / DNS Rules")
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    if (ips.isEmpty() && domains.isEmpty()) return;
                    final boolean isIp = which < ipCount;
                    final String label = items.get(which);
                    new AlertDialog.Builder(this)
                            .setTitle("Remove Rule?")
                            .setMessage("Delete " + label + "?")
                            .setPositiveButton("Delete", (d2, w2) -> {
                                if (isIp) ShieldRulesStore.removeBlockedIpAt(this, which);
                                else ShieldRulesStore.removeBlockedDomainAt(this, which - ipCount);
                                reloadFirewallIfRunning();
                                refreshUnifiedShieldCard();
                            })
                            .setNegativeButton("Cancel", null)
                            .show();
                })
                .setPositiveButton("Add IP / Domain", (d, w) -> showAddIpOrDomainDialog())
                .setNeutralButton("Privacy / Reset", (d, w) -> showShieldPrivacyOptionsDialog())
                .setNegativeButton("Close", null)
                .show();
    }

    private void showAddIpOrDomainDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton rbDom = new RadioButton(this);
        rbDom.setText("Domain / TLS SNI");
        rbDom.setChecked(true);
        RadioButton rbIp = new RadioButton(this);
        rbIp.setText("IP / CIDR");
        rg.addView(rbDom);
        rg.addView(rbIp);
        box.addView(rg);

        EditText etVal = new EditText(this);
        etVal.setHint("e.g. crashsight.qq.com or 101.226.0.0/16");
        etVal.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(etVal);

        new AlertDialog.Builder(this)
                .setTitle("Block Layer-3 IP or Layer-6/7 Domain")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String val = etVal.getText().toString().trim();
                    if (val.isEmpty()) return;
                    if (rbIp.isChecked()) {
                        if (!ShieldRulesStore.isValidIpOrCidr(val)) {
                            Toast.makeText(this, "Enter a valid IPv4/IPv6 or CIDR (e.g. 1.2.3.4/24)", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        ShieldRulesStore.addBlockedIp(this, val);
                    } else {
                        ShieldRulesStore.addBlockedDomain(this, val);
                    }
                    reloadFirewallIfRunning();
                    refreshUnifiedShieldCard();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showShieldPrivacyOptionsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        final Switch swCapture = new Switch(this);
        swCapture.setText("Hide overlay from screenshots & recording (FLAG_SECURE)");
        swCapture.setChecked(CryonexConfig.hideFromCapture);
        box.addView(swCapture);

        new AlertDialog.Builder(this)
                .setTitle("Shield Privacy & Defaults")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    boolean hide = swCapture.isChecked();
                    CryonexConfig.hideFromCapture = hide;
                    CryonexConfig.save(this);
                    FloatLogo.applyCapturePrivacy(hide);
                    Overlay.applyCapturePrivacy(hide);
                    FloatAimbot.applyCapturePrivacy(hide);
                    Toast.makeText(this, "Privacy setting " + (hide ? "ON" : "OFF") + " (applied)", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Reset L3/L6 Defaults", (d, w) -> {
                    ShieldRulesStore.resetDefaults(this);
                    reloadFirewallIfRunning();
                    Toast.makeText(this, "Default L3/L6/L7 rules restored", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showLiveSocketsDialog() {
        if (!hasRoot && selectedMode != CryonexConfig.MODE_ROOT) {
            AppUpdater.showBanner(this, "Live Socket Monitor requires Root mode", AppUpdater.BANNER_INFO);
            return;
        }
        final String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        AppUpdater.showBanner(this, "Reading live game connections...", AppUpdater.BANNER_LOADING);
        new Thread(() -> {
            final List<RootShieldToolkit.SocketEntry> list = RootShieldToolkit.readLiveSockets(pkg);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (list.isEmpty()) {
                    AppUpdater.showStyledMessageDialog(this, "Live Sockets",
                            "No active remote connections found for " + pkg + ".\nLaunch the game first and try again.", false);
                    return;
                }
                String[] labels = new String[list.size()];
                for (int i = 0; i < list.size(); i++) labels[i] = list.get(i).formatDisplay();
                new AlertDialog.Builder(this)
                        .setTitle("Live Game Sockets (" + list.size() + ") — Tap to Block")
                        .setItems(labels, (d, which) -> {
                            final RootShieldToolkit.SocketEntry se = list.get(which);
                            new AlertDialog.Builder(this)
                                    .setTitle("Block Endpoint")
                                    .setMessage(se.formatDisplay())
                                    .setPositiveButton("Block Port :" + se.remotePort, (d2, w2) -> {
                                        FirewallRuleStore.addRule(this,
                                                new FirewallRuleStore.PortRule(se.proto.toLowerCase(Locale.US), se.remotePort, false, false, true));
                                        reloadFirewallIfRunning();
                                        refreshUnifiedShieldCard();
                                        AppUpdater.showBanner(this, "Blocked " + se.proto + " :" + se.remotePort, AppUpdater.BANNER_SUCCESS);
                                    })
                                    .setNeutralButton("Block IP " + se.remoteIp, (d2, w2) -> {
                                        ShieldRulesStore.addBlockedIp(this, se.remoteIp);
                                        reloadFirewallIfRunning();
                                        refreshUnifiedShieldCard();
                                        AppUpdater.showBanner(this, "Blocked IP " + se.remoteIp, AppUpdater.BANNER_SUCCESS);
                                    })
                                    .setNegativeButton("Cancel", null)
                                    .show();
                        })
                        .setPositiveButton("Refresh", (d, w) -> showLiveSocketsDialog())
                        .setNegativeButton("Close", null)
                        .show();
            });
        }).start();
    }

    private void showEnvHealthDialog() {
        final String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        final String label = CryonexConfig.getGameLabel(selectedGame);
        final boolean isRoot = (selectedMode == CryonexConfig.MODE_ROOT);
        new Thread(() -> {
            final List<RootShieldToolkit.HealthRow> rows =
                    RootShieldToolkit.runStructuredHealthCheck(this, pkg, isRoot);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                AppUpdater.showStyledHealthDialog(
                        this,
                        label,
                        rows,
                        this::runCleanLogsAsync,
                        isRoot ? this::runCleanTempAsync : null);
            });
        }).start();
    }

    private void runCleanTempAsync() {
        AppUpdater.showBanner(this, "Cleaning stale /data/local/tmp files...", AppUpdater.BANNER_LOADING);
        new Thread(() -> {
            final String msg = RootShieldToolkit.cleanTempArtifacts();
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    AppUpdater.showBanner(this, msg, AppUpdater.BANNER_SUCCESS);
                }
            });
        }).start();
    }

    private void runCleanLogsAsync() {
        final String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        AppUpdater.showBanner(this, "Cleaning local game logs & caches...", AppUpdater.BANNER_LOADING);
        new Thread(() -> {
            final String msg = RootShieldToolkit.cleanAppLogs(pkg);
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    AppUpdater.showBanner(this, msg, AppUpdater.BANNER_SUCCESS);
                }
            });
        }).start();
    }

    private void reloadFirewallIfRunning() {
        if (RootIptablesFirewall.isRunning.get()) {
            applyRootIptablesFirewallAsync(false);
        }
        if (CryonexFirewallService.isRunning) {
            Intent i = new Intent(this, CryonexFirewallService.class);
            i.setAction(CryonexFirewallService.ACTION_RELOAD_RULES);
            startService(i);
        }
    }

    private void syncPacketShieldConfigAll(boolean enabled, boolean applyWrapToggle) {
        PacketShieldStore.syncNativeConfig(this, enabled);
        if (selectedMode == CryonexConfig.MODE_ROOT) {
            final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
            new Thread(() -> {
                if (enabled) {
                    if (applyWrapToggle) {
                        RootPacketShield.arm(this, gamePkg);
                    } else {
                        RootPacketShield.syncRootConfig(this, true);
                    }
                } else {
                    RootPacketShield.syncRootConfig(this, false);
                    if (applyWrapToggle) {
                        RootPacketShield.disarm(gamePkg);
                    }
                }
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) refreshUnifiedShieldCard();
                });
            }).start();
        }
    }

    private void showPacketShieldRulesDialog() {
        final List<String> rules = PacketShieldStore.loadRules(this);
        final String[] items = new String[rules.size()];
        for (int i = 0; i < rules.size(); i++) {
            items[i] = "BLOCK  " + rules.get(i);
        }
        String modeTag = PacketShieldStore.isExactMatch(this) ? "EXACT" : "CONTAINS";
        new AlertDialog.Builder(this)
                .setTitle("Layer-7 Lua Packet Rules (" + modeTag + ")")
                .setItems(items, (d, which) -> new AlertDialog.Builder(this)
                        .setTitle("Remove Packet Rule?")
                        .setMessage("Remove blocked packet pattern '" + rules.get(which) + "'?")
                        .setPositiveButton("Delete", (d2, w2) -> {
                            PacketShieldStore.removeRuleAt(this, which);
                            syncPacketShieldConfigAll(CryonexConfig.packetShieldEnabled, false);
                            refreshPacketShieldCard();
                        })
                        .setNegativeButton("Cancel", null)
                        .show())
                .setPositiveButton("Add Packet", (d, w) -> showAddPacketRuleDialog())
                .setNeutralButton("Options / RVA", (d, w) -> showPacketShieldOptionsDialog())
                .setNegativeButton("Close", null)
                .show();
    }

    private void showAddPacketRuleDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        EditText etName = new EditText(this);
        etName.setHint("Packet name (e.g. TssSdkReport)");
        etName.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(etName);

        new AlertDialog.Builder(this)
                .setTitle("Block Lua NetUtil Packet")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, "Enter a non-empty packet name", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    PacketShieldStore.addRule(this, name);
                    syncPacketShieldConfigAll(CryonexConfig.packetShieldEnabled, false);
                    refreshPacketShieldCard();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showPacketShieldOptionsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        final Switch swExact = new Switch(this);
        swExact.setText("Exact packet-name match (off = substring)");
        swExact.setChecked(PacketShieldStore.isExactMatch(this));
        box.addView(swExact);

        TextView tvHint = new TextView(this);
        tvHint.setText("\nOptional RVA overrides (for stripped libUE4.so):\n"
                + "rva_lua_loadbufferx=0x...\n"
                + "rva_lua_pcallk=0x...\n"
                + "rva_lua_pushcclosure=0x...\n"
                + "rva_lua_tolstring=0x...");
        tvHint.setTextSize(11f);
        box.addView(tvHint);

        final EditText etRva = new EditText(this);
        etRva.setHint("key=0xOFFSET (one per line, optional)");
        etRva.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etRva.setMinLines(3);
        etRva.setMaxLines(8);
        etRva.setText(PacketShieldStore.getRvaOverrides(this));
        box.addView(etRva);

        new AlertDialog.Builder(this)
                .setTitle("Lua Packet Shield Options")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    PacketShieldStore.setExactMatch(this, swExact.isChecked());
                    PacketShieldStore.setRvaOverrides(this, etRva.getText().toString());
                    syncPacketShieldConfigAll(CryonexConfig.packetShieldEnabled, false);
                    refreshPacketShieldCard();
                    Toast.makeText(this, "Packet Shield config synced", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Reset Defaults", (d, w) -> {
                    PacketShieldStore.resetDefaults(this);
                    PacketShieldStore.setExactMatch(this, false);
                    PacketShieldStore.setRvaOverrides(this, "");
                    syncPacketShieldConfigAll(CryonexConfig.packetShieldEnabled, false);
                    refreshPacketShieldCard();
                    Toast.makeText(this, "Default Layer-7 packet rules restored", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void runOffsetDumperAsync() {
        if (selectedMode == CryonexConfig.MODE_ROOT && !hasRoot) {
            showRootDialog();
            return;
        }
        final String assetName = resolveDaemonAssetName();
        File candidate = new File(getFilesDir(), assetName);
        if (!candidate.exists() || candidate.length() < 1024) {
            String nativeDir = getApplicationInfo().nativeLibraryDir;
            if (nativeDir != null) {
                File f64 = new File(nativeDir, selected64 ? "libsock64.so" : "libsock.so");
                if (f64.exists()) candidate = f64;
            }
        }
        if (!candidate.exists()) {
            Toast.makeText(this, "Engine binary not found — tap SYNC ENGINE first.", Toast.LENGTH_LONG).show();
            return;
        }
        final String binPath = candidate.getAbsolutePath();
        final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        final int gameId = selectedGame;
        final boolean useRoot = (selectedMode == CryonexConfig.MODE_ROOT) || hasRoot;

        // Sleek Cyber-Dark animated progress modal (matching Cryonex OTA updater style)
        final AppUpdater.StyledProgressHandle prog = AppUpdater.showStyledProgressDialog(
                this,
                "Cryonex Game Sync",
                CryonexConfig.getGameLabel(selectedGame),
                "Checking game version, please wait...",
                false,
                null);

        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            Process p = null;
            try {
                if (useRoot) {
                    String cmd = "'" + binPath.replace("'", "'\"'\"'") + "' --dump-offsets --game "
                            + gameId + " --pkg '" + gamePkg.replace("'", "'\"'\"'") + "' 2>&1";
                    p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                } else {
                    p = Runtime.getRuntime().exec(new String[]{
                            binPath, "--dump-offsets", "--game", String.valueOf(gameId), "--pkg", gamePkg
                    });
                }
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                }
                p.waitFor();
            } catch (Throwable ignored) {
            } finally {
                if (p != null) {
                    try { p.destroy(); } catch (Throwable ignored) {}
                }
            }

            final String report = sb.toString();
            StringBuilder rvaLines = new StringBuilder();
            String parsedPkg = gamePkg;
            String parsedGe = "", parsedGo = "", parsedGn = "";
            for (String line : report.split("\n")) {
                String t = line.trim();
                if (t.startsWith("rva_lua_")) {
                    if (rvaLines.length() > 0) rvaLines.append('\n');
                    rvaLines.append(t);
                } else if (t.startsWith("CX_OFFSET_PKG=")) {
                    parsedPkg = t.substring("CX_OFFSET_PKG=".length()).trim();
                } else if (t.startsWith("CX_OFFSET_GENGINE=")) {
                    parsedGe = t.substring("CX_OFFSET_GENGINE=".length()).trim();
                } else if (t.startsWith("CX_OFFSET_GOBJECTS=")) {
                    parsedGo = t.substring("CX_OFFSET_GOBJECTS=".length()).trim();
                } else if (t.startsWith("CX_OFFSET_GNAMES=")) {
                    parsedGn = t.substring("CX_OFFSET_GNAMES=".length()).trim();
                }
            }

            final boolean dumpOk = !parsedGe.isEmpty() && !"0x00000000".equalsIgnoreCase(parsedGe)
                    && !parsedGo.isEmpty() && !"0x00000000".equalsIgnoreCase(parsedGo)
                    && !parsedGn.isEmpty() && !"0x00000000".equalsIgnoreCase(parsedGn);

            if (!dumpOk) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    prog.dismissSafe();
                    AppUpdater.showStyledMessageDialog(
                            this,
                            "Game Not Detected",
                            "Launch the game first (Lobby or Training Ground) and try again.",
                            false);
                });
                return;
            }

            final String detectedRvas = rvaLines.toString();
            if (!detectedRvas.isEmpty()) {
                PacketShieldStore.setRvaOverrides(this, detectedRvas);
                syncPacketShieldConfigAll(CryonexConfig.packetShieldEnabled, false);
            }

            String pkgVer = "unknown";
            try {
                PackageInfo pi = getPackageManager().getPackageInfo(parsedPkg, 0);
                if (pi != null && pi.versionName != null) pkgVer = pi.versionName;
            } catch (Throwable ignored) {}
            final String fPkg = parsedPkg;
            final String fVer = pkgVer;
            final String fAbi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                    ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
            final String fGe = parsedGe;
            final String fGo = parsedGo;
            final String fGn = parsedGn;

            // Show "New version ready to play, please wait..." with animated glowing progress bar while uploading
            final java.util.concurrent.atomic.AtomicBoolean uploadDone = new java.util.concurrent.atomic.AtomicBoolean(false);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                prog.titleView.setText("New Version Ready to Play");
                prog.subtitleView.setText("New version ready to play, please wait...");
                prog.setSmoothProgress(15);
            });

            Thread ticker = new Thread(() -> {
                int pct = 15;
                while (!uploadDone.get() && pct < 92) {
                    try { Thread.sleep(160L); } catch (InterruptedException ignored) { break; }
                    pct = Math.min(92, pct + 7);
                    final int cur = pct;
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed() && prog.dialog.isShowing()) {
                            prog.setSmoothProgress(cur);
                        }
                    });
                }
            });
            ticker.start();

            AuthManager.submitOffsetsToGitHub(this, fPkg, fVer, fAbi, fGe, fGo, fGn, detectedRvas, report);
            uploadDone.set(true);
            try { ticker.join(400L); } catch (InterruptedException ignored) {}

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                prog.setSmoothProgress(100);
                prog.dismissSafe();
                refreshUnifiedShieldCard();
                AppUpdater.showStyledMessageDialog(
                        this,
                        "Ready to Play",
                        "New version ready to play!",
                        true);
            });
        }).start();
    }

    private void startFloatServices(boolean autoStartOverlay) {
        Intent floatIntent = new Intent(this, FloatLogo.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(floatIntent);
        } else {
            startService(floatIntent);
        }
        if (autoStartOverlay) {
            getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                    .edit().putBoolean("overlayShouldRun", true).apply();
            Intent ovIntent = new Intent(this, Overlay.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(ovIntent);
            } else {
                startService(ovIntent);
            }
        }
        txtServiceBadge.postDelayed(this::refreshServiceBadge, 200L);
    }

    private void applyModeUi(int mode, boolean showPopupIfDenied) {
        if (mode == CryonexConfig.MODE_VM) {
            btnStart.setText("LAUNCH PUBG");
            txtRoot.setText("Non-Root Space");
            txtRoot.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
            txtModeHint.setText("Launches selected PUBG client inside Cryonex Virtual Space with ESP overlay, Lua Packet Shield & TCP Firewall.");
        } else {
            btnStart.setText("START CRYONEX V" + BuildConfig.VERSION_NAME);
            txtModeHint.setText("Direct Root mode (Magisk/KSU/APatch): kernel iptables firewall, LD_PRELOAD Lua Packet Shield, uinput touch & live offset dumper.");
            refreshRootStatus(showPopupIfDenied);
        }
        refreshFirewallCard();
        refreshPacketShieldCard();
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
