package com.main;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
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

    private boolean hasRoot = false;
    private boolean hasSelectedGame = false;
    private int selectedGame = CryonexConfig.GAME_GLOBAL;
    private boolean selected64 = true;
    private boolean suppressRadioCallbacks = false;

    private RadioGroup radioArch;
    private RadioButton rb64;
    private RadioButton rb32;
    private Button btnGameGlobal;
    private Button btnGameFlash;
    private Button btnGameKr;
    private Button btnGameBgmi;
    private Button btnGameVn;
    private Button btnGameTw;
    private Button btnResetGuest;
    private TextView txtShieldBadge;
    private Switch swCryonexShield;
    private TextView txtShieldModeInfo;
    private LinearLayout rowShieldBlocked;
    private TextView txtShieldTotalBlocked;
    private TextView txtShieldSubStatus;
    private Button btnLiveSockets;
    private Button btnEnvHealth;
    private Button btnCleanLogs;
    private TextView txtRoot;
    private TextView txtPubgLabel;
    private TextView txtPubg;
    private TextView txtAbi;
    private TextView txtDaemon;
    private TextView txtServiceBadge;
    private TextView txtModeHint;
    private Button btnModeRoot;
    private Button btnModePak;
    private LinearLayout panelPakControls;
    private TextView txtShizukuStatus;
    private Button btnShizukuAuth;
    private Button btnPakRestore;
    private TextView txtAccountEmail;
    private TextView txtAccountPlan;
    private TextView txtAccountRemaining;
    private Button btnStart;
    private Button btnUpdateDaemon;
    private boolean syncingShieldSwitch = false;
    private boolean guestResetInFlight = false;
    private AnimatorSet mainLogoPulseAnim = null;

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
            String left = "CRYONEX ";
            String right = "V" + BuildConfig.VERSION_NAME;
            SpannableString ss = new SpannableString(left + right);
            ss.setSpan(new ForegroundColorSpan(Color.parseColor("#FFF8FAFC")),
                    0, left.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ss.setSpan(new ForegroundColorSpan(Color.parseColor("#FFF43F5E")),
                    left.length(), left.length() + right.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            txtMainTitle.setText(ss);
        }
        ImageView imgMainLogo = findViewById(R.id.imgMainLogo);
        if (imgMainLogo != null) {
            imgMainLogo.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            imgMainLogo.setClipToOutline(true);
        }
        TextView txtEngineLabel = findViewById(R.id.txtEngineLabel);
        if (txtEngineLabel != null) {
            txtEngineLabel.setText("Engine");
        }

        txtRoot = findViewById(R.id.txtRootStatus);
        txtPubgLabel = findViewById(R.id.txtPubgLabel);
        txtPubg = findViewById(R.id.txtPubgStatus);
        txtAbi = findViewById(R.id.txtAbiStatus);
        txtDaemon = findViewById(R.id.txtDaemonStatus);
        txtServiceBadge = findViewById(R.id.txtServiceBadge);
        txtModeHint = findViewById(R.id.txtModeHint);
        btnModeRoot = findViewById(R.id.btnModeRoot);
        btnModePak = findViewById(R.id.btnModePak);
        panelPakControls = findViewById(R.id.panelPakControls);
        txtShizukuStatus = findViewById(R.id.txtShizukuStatus);
        btnShizukuAuth = findViewById(R.id.btnShizukuAuth);
        btnPakRestore = findViewById(R.id.btnPakRestore);
        txtAccountEmail = findViewById(R.id.txtAccountEmail);
        txtAccountPlan = findViewById(R.id.txtAccountPlan);
        txtAccountRemaining = findViewById(R.id.txtAccountRemaining);
        TextView btnLogout = findViewById(R.id.btnLogout);
        radioArch = findViewById(R.id.radioArch);
        rb64 = findViewById(R.id.rb64);
        rb32 = findViewById(R.id.rb32);
        btnGameGlobal = findViewById(R.id.btnGameGlobal);
        btnGameFlash = findViewById(R.id.btnGameFlash);
        btnGameKr = findViewById(R.id.btnGameKr);
        btnGameBgmi = findViewById(R.id.btnGameBgmi);
        btnGameVn = findViewById(R.id.btnGameVn);
        btnGameTw = findViewById(R.id.btnGameTw);
        btnResetGuest = findViewById(R.id.btnResetGuest);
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

        refreshAccountCard();

        btnLogout.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            RootShieldToolkit.shutdownShieldAndCleanLogs(getApplicationContext(), false);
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

        if (CryonexConfig.execMode != CryonexConfig.MODE_PAK_LUA) {
            CryonexConfig.execMode = CryonexConfig.MODE_ROOT;
        }
        ShizukuController.init(() -> runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) refreshShizukuUi();
        }));
        if (btnModeRoot != null) {
            btnModeRoot.setOnClickListener(v -> {
                CryonexConfig.execMode = CryonexConfig.MODE_ROOT;
                CryonexConfig.save(this);
                applyRootModeUi(false);
            });
        }
        if (btnModePak != null) {
            btnModePak.setOnClickListener(v -> {
                CryonexConfig.execMode = CryonexConfig.MODE_PAK_LUA;
                CryonexConfig.save(this);
                applyRootModeUi(false);
            });
        }
        if (btnShizukuAuth != null) {
            btnShizukuAuth.setOnClickListener(v -> onShizukuAuthorizeClicked());
        }
        if (btnPakRestore != null) {
            btnPakRestore.setOnClickListener(v -> runPakRestoreAsync());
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
                if (isPackageInstalled(VirtualSpaceManager.resolveInstalledPackage(this, gid))) {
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
        if (btnResetGuest != null) {
            btnResetGuest.setOnClickListener(v -> onResetGuestClicked());
            attachPressScale(btnResetGuest);
        }

        boolean shieldOn = CryonexConfig.firewallEnabled;
        CryonexConfig.firewallEnabled = shieldOn;
        CryonexConfig.packetShieldEnabled = shieldOn;
        syncingShieldSwitch = true;
        swCryonexShield.setChecked(shieldOn);
        syncingShieldSwitch = false;
        swCryonexShield.setOnCheckedChangeListener((btn, isChecked) -> {
            if (syncingShieldSwitch) return;
            CryonexConfig.firewallEnabled = isChecked;
            CryonexConfig.packetShieldEnabled = isChecked;
            CryonexConfig.save(this);
            if (isChecked) {
                applyRootIptablesFirewallAsync(false);
            } else {
                clearRootIptablesFirewallAsync();
            }
        });
        rowShieldBlocked.setOnClickListener(v -> showShieldBlockedDialog());
        if (btnLiveSockets != null) btnLiveSockets.setOnClickListener(v -> showLiveSocketsDialog());
        if (btnEnvHealth != null) btnEnvHealth.setOnClickListener(v -> showEnvHealthDialog());
        if (btnCleanLogs != null) btnCleanLogs.setOnClickListener(v -> runCleanLogsAsync());

        applyRemoteLockControls();
        refreshSelectedGameInfo();
        refreshUnifiedShieldCard();

        btnStart.setOnClickListener(v -> launchCryonex());
        attachPressScale(btnStart);

        btnStop.setOnClickListener(v -> {
            stopService(new Intent(this, FloatLogo.class));
            stopService(new Intent(this, FloatAimbot.class));
            stopService(new Intent(this, Overlay.class));
            RootShieldToolkit.shutdownShieldAndCleanLogs(getApplicationContext(), false);
            refreshServiceBadge();
            refreshUnifiedShieldCard();
            btnStop.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    refreshUnifiedShieldCard();
                }
            }, 600L);
            AppUpdater.showBanner(this, "All Cryonex services stopped, shield OFF & logs cleaned", AppUpdater.BANNER_INFO);
        });

        btnUpdateDaemon.setOnClickListener(v -> downloadDaemonFromServer());
        btnCheckUpdate.setOnClickListener(v -> AppUpdater.checkForUpdate(this, false));

        btnTelegram.setOnClickListener(v -> {
            String url = SplashActivity.safeTelegramUrl();
            try {
                if (!url.isEmpty()) {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    return;
                }
            } catch (Exception ignored) {}
            AppUpdater.showBanner(this, "Telegram: @CryonexPubg", AppUpdater.BANNER_INFO);
        });

        // Sync remote Admin lock controls + silently check GitHub Releases for newer APK
        refreshRemoteConfigAsync();
        AppUpdater.checkForUpdate(this, true);
        startDashboardAnimations();
    }

    private void attachPressScale(View target) {
        if (target == null) return;
        target.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90L).start();
            } else if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120L).start();
            }
            return false;
        });
    }

    private void startDashboardAnimations() {
        FrameLayout halo = findViewById(R.id.mainLogoHaloWrap);
        if (halo != null) {
            ObjectAnimator sx = ObjectAnimator.ofFloat(halo, "scaleX", 1f, 1.05f);
            ObjectAnimator sy = ObjectAnimator.ofFloat(halo, "scaleY", 1f, 1.05f);
            sx.setDuration(2400L);
            sy.setDuration(2400L);
            sx.setRepeatCount(ValueAnimator.INFINITE);
            sy.setRepeatCount(ValueAnimator.INFINITE);
            sx.setRepeatMode(ValueAnimator.REVERSE);
            sy.setRepeatMode(ValueAnimator.REVERSE);
            mainLogoPulseAnim = new AnimatorSet();
            mainLogoPulseAnim.playTogether(sx, sy);
            mainLogoPulseAnim.setInterpolator(new AccelerateDecelerateInterpolator());
            mainLogoPulseAnim.start();
        }
        LinearLayout content = findViewById(R.id.mainContentRoot);
        if (content != null) {
            int n = content.getChildCount();
            for (int i = 0; i < n; i++) {
                View child = content.getChildAt(i);
                child.setAlpha(0f);
                child.setTranslationY(24f);
                child.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setStartDelay(i * 45L)
                        .setDuration(360L)
                        .setInterpolator(new DecelerateInterpolator(1.4f))
                        .start();
            }
        }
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
        refreshShizukuUi();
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
    protected void onDestroy() {
        ShizukuController.dispose();
        if (mainLogoPulseAnim != null) {
            mainLogoPulseAnim.cancel();
            mainLogoPulseAnim = null;
        }
        if (!isChangingConfigurations() && !FloatLogo.isRunning && !Overlay.isRunning
                && (CryonexConfig.firewallEnabled || RootIptablesFirewall.isRunning.get())) {
            RootShieldToolkit.shutdownShieldAndCleanLogs(getApplicationContext(), RootIptablesFirewall.isRunning.get());
        }
        super.onDestroy();
    }

    private void showLockedToast(String featureName) {
        AppUpdater.showBanner(this, featureName + " is locked by Admin (under maintenance).", AppUpdater.BANNER_ERROR);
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
        selectedGame = gameId;
        CryonexConfig.gameVersion = gameId;
        CryonexConfig.save(this);
        updateGameButtonsUi();
        refreshSelectedGameInfo();
        if (!RootShieldToolkit.hasOffsetsForGame(this, gameId)) {
            AppUpdater.showBanner(this,
                    "PUBG " + CryonexConfig.getGameLabel(gameId)
                            + " selected — scan offsets in the floating menu inside the game.",
                    AppUpdater.BANNER_INFO);
        }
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

        if (CryonexConfig.execMode != CryonexConfig.MODE_PAK_LUA || !cfg.modeNonRoot) {
            CryonexConfig.execMode = CryonexConfig.MODE_ROOT;
            CryonexConfig.save(this);
        }

        // 1. Architecture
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
        rb64.setChecked(selected64);
        rb32.setChecked(!selected64);
        suppressRadioCallbacks = false;

        applyRootModeUi(false);
        updateGameButtonsUi();
    }

    private void styleGameButton(Button btn, int gameId, String baseLabel) {
        boolean isSelected = (selectedGame == gameId);
        btn.setText(baseLabel);
        btn.setAlpha(1.0f);
        if (isSelected) {
            btn.setBackgroundResource(R.drawable.btn_primary);
            btn.setTextColor(ContextCompat.getColor(this, R.color.cx_white));
        } else {
            btn.setBackgroundResource(R.drawable.btn_outline_cyan);
            btn.setTextColor(ContextCompat.getColor(this, R.color.cx_silver));
        }
    }

    private void updateGameButtonsUi() {
        styleGameButton(btnGameGlobal, CryonexConfig.GAME_GLOBAL, "GLOBAL");
        styleGameButton(btnGameFlash, CryonexConfig.GAME_FLASH, "FLASH");
        styleGameButton(btnGameKr, CryonexConfig.GAME_KR, "KR");
        styleGameButton(btnGameBgmi, CryonexConfig.GAME_BGMI, "BGMI");
        styleGameButton(btnGameVn, CryonexConfig.GAME_VN, "VN");
        styleGameButton(btnGameTw, CryonexConfig.GAME_TW, "TW");
        if (btnResetGuest != null) {
            btnResetGuest.setText("RESET GUEST ACCOUNT ("
                    + CryonexConfig.getGameLabel(selectedGame).toUpperCase(Locale.US) + ")");
        }
    }

    private void refreshSelectedGameInfo() {
        String label = CryonexConfig.getGameLabel(selectedGame);
        String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        txtPubgLabel.setText("PUBG Version");

        String primaryAbi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";

        try {
            PackageInfo info = getPackageManager().getPackageInfo(pkg, 0);
            hasSelectedGame = true;
            String ver = info.versionName != null ? info.versionName : "Installed";
            txtPubg.setText(label + " • v" + ver);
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
            txtPubg.setText(label + " • Not Installed");
            txtPubg.setTextColor(ContextCompat.getColor(this, R.color.cx_warn));
            txtAbi.setText(primaryAbi);
        }
    }

    private void refreshAccountCard() {
        if (txtAccountEmail == null) return;
        String key = AuthManager.currentKey;
        if (key == null || key.isEmpty()) key = AuthManager.getSavedKey(this);
        String plan = AuthManager.currentPlan != null ? AuthManager.currentPlan.toUpperCase(Locale.US) : "ACTIVE";
        if ("ADMIN".equals(plan)) {
            txtAccountEmail.setText("ADMIN KEY");
            txtAccountPlan.setText("ADMIN");
            txtAccountPlan.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
        } else if ("FREE".equals(plan)) {
            txtAccountEmail.setText(key.isEmpty() ? "CX-FREE2026-PV47" : key);
            txtAccountPlan.setText("FREE");
            txtAccountPlan.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
        } else {
            txtAccountEmail.setText(key.isEmpty() ? "Active Key" : key);
            txtAccountPlan.setText("PAID");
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

    private void launchCryonex() {
        if (!enforceAuthOrRedirect()) return;

        // Non-Root / Shizuku Pak+Lua Mode
        if (CryonexConfig.execMode == CryonexConfig.MODE_PAK_LUA) {
            launchPakLuaMode();
            return;
        }

        // Enforce server-controlled Admin locks before launching
        AuthManager.AppConfig cfg = AuthManager.appConfig;
        if (!cfg.modeRoot) {
            showLockedToast("Root Mode");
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            AppUpdater.showBanner(this, "Grant overlay permission and tap Start again", AppUpdater.BANNER_INFO);
            return;
        }

        refreshSelectedGameInfo();
        String gameLabel = CryonexConfig.getGameLabel(selectedGame);
        String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        if (!hasSelectedGame) {
            AppUpdater.showStyledMessageDialog(
                    this,
                    "Target Client Not Installed",
                    "PUBG Mobile " + gameLabel + " (" + gamePkg + ") was not detected on this device.\n\n"
                            + "Install PUBG " + gameLabel + " or switch Target Game Version, then tap Start again.",
                    false);
            return;
        }

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        String assetName = resolveDaemonAssetName();
        String cachedVer = prefs.getString("daemonVersion", "");
        File daemonFile = new File(getFilesDir(), assetName);
        if (!getExpectedDaemonBuildStamp().equals(cachedVer) || !daemonFile.exists() || daemonFile.length() < 1024) {
            AppUpdater.showBanner(this, "Remote engine (" + assetName + " v" + BuildConfig.VERSION_NAME + ") not synced! Tap SYNC ENGINE first.", AppUpdater.BANNER_ERROR);
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        daemonFile.setExecutable(true, false);

        daemonPath = daemonFile.getAbsolutePath();
        if (!hasRoot) {
            showRootDialog();
            return;
        }

        if (CryonexConfig.shieldAutoArm && !CryonexConfig.firewallEnabled) {
            CryonexConfig.firewallEnabled = true;
            CryonexConfig.packetShieldEnabled = true;
            CryonexConfig.save(this);
            refreshUnifiedShieldCard();
        }

        if (CryonexConfig.firewallEnabled) {
            applyRootIptablesFirewallAsync(true);
            return;
        }
        completeLaunchCryonex();
    }

    private void completeLaunchCryonex() {
        String gameLabel = CryonexConfig.getGameLabel(selectedGame);
        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);

        CryonexConfig.execMode = CryonexConfig.MODE_ROOT;
        CryonexConfig.gameVersion = selectedGame;
        CryonexConfig.save(this);
        prefs.edit()
                .putString("daemonPath", daemonPath)
                .putBoolean("nonRootMode", false)
                .apply();

        startFloatServices(false);
        refreshUnifiedShieldCard();

        AppUpdater.showBanner(this,
                "Cryonex V" + BuildConfig.VERSION_NAME + " started (" + gameLabel + ")",
                AppUpdater.BANNER_SUCCESS);
    }

    private void applyRootIptablesFirewallAsync(boolean continueLaunch) {
        final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        new Thread(() -> {
            RootIptablesFirewall.ApplyResult res = RootIptablesFirewall.apply(this, gamePkg);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshUnifiedShieldCard();
                if (!res.ok) {
                    AppUpdater.showBanner(this, "iptables: " + res.message, AppUpdater.BANNER_ERROR);
                } else if (!continueLaunch) {
                    AppUpdater.showBanner(this, res.message, AppUpdater.BANNER_SUCCESS);
                }
                if (continueLaunch) {
                    completeLaunchCryonex();
                }
            });
        }).start();
    }

    private void clearRootIptablesFirewallAsync() {
        new Thread(() -> {
            RootIptablesFirewall.clear();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshUnifiedShieldCard();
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

        boolean shieldOn = CryonexConfig.firewallEnabled;
        if (swCryonexShield != null && swCryonexShield.isChecked() != shieldOn) {
            syncingShieldSwitch = true;
            swCryonexShield.setChecked(shieldOn);
            syncingShieldSwitch = false;
        }

        if (txtShieldModeInfo != null) {
            txtShieldModeInfo.setText("Root Protection • Automatic Kernel L3-L7 Shield");
        }

        long l4Blocked = RootIptablesFirewall.blockedPackets.get();
        long l4Allowed = RootIptablesFirewall.allowedPackets.get();

        txtShieldTotalBlocked.setText(String.format(Locale.US,
                "Blocked: %d  (Kernel L3-L7)", l4Blocked));

        if (!shieldOn) {
            txtShieldBadge.setText("● OFF");
            txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_muted));
            txtShieldSubStatus.setText("Cryonex Shield OFF • Toggle switch to protect");
            return;
        }

        boolean l4Active = RootIptablesFirewall.isRunning.get();
        if (l4Active) {
            txtShieldBadge.setText("● ROOT ACTIVE");
            txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_ok));
        } else {
            txtShieldBadge.setText("● READY");
            txtShieldBadge.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
        }

        txtShieldSubStatus.setText("Kernel L3-L7 (Zero-Injection) • Allowed: " + l4Allowed + " • Tap to inspect");

        // Async refresh/reattach kernel iptables counters in Root mode (survives process restart)
        final String gPkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        new Thread(() -> {
            boolean active = RootIptablesFirewall.reattachOrRefresh(this, gPkg);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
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

    private void showShieldBlockedDialog() {
        new Thread(() -> {
            if (RootIptablesFirewall.isRunning.get()) {
                RootIptablesFirewall.refreshStats();
            }
            long l4Blocked = RootIptablesFirewall.blockedPackets.get();
            long l4Allowed = RootIptablesFirewall.allowedPackets.get();

            StringBuilder sb = new StringBuilder();
            sb.append("Mode: Root (Kernel L3-L7 + Hosts — External Safe)\n");
            sb.append("Total Blocked: ").append(l4Blocked).append('\n').append('\n');

            sb.append("=== NETWORK BLOCKED (L3/L4/L6/L7) ===\n");
            List<String> portHits = RootIptablesFirewall.getBlockedSummary();
            if (portHits.isEmpty()) {
                sb.append("No blocked network hits recorded yet.\n");
            } else {
                for (String line : portHits) sb.append("• ").append(line).append('\n');
            }
            sb.append("Allowed Packets: ").append(l4Allowed).append('\n');

            final String msg = sb.toString();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshUnifiedShieldCard();
                AppUpdater.showStyledBlockedActivityDialog(
                        this,
                        l4Blocked,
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
                    AppUpdater.showBanner(this, "Default TCP port rules restored", AppUpdater.BANNER_SUCCESS);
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
                        AppUpdater.showBanner(this, "Enter a valid port (0-65535)", AppUpdater.BANNER_ERROR);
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
                            AppUpdater.showBanner(this, "Enter a valid IPv4/IPv6 or CIDR (e.g. 1.2.3.4/24)", AppUpdater.BANNER_ERROR);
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

        final Switch swTrusted = new Switch(this);
        swTrusted.setText("Trusted Overlay Surface Guard (API 29+)");
        swTrusted.setChecked(CryonexConfig.trustedOverlay);
        box.addView(swTrusted);

        new AlertDialog.Builder(this)
                .setTitle("Shield Privacy & Defaults")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    boolean hide = swCapture.isChecked();
                    CryonexConfig.hideFromCapture = hide;
                    CryonexConfig.trustedOverlay = swTrusted.isChecked();
                    CryonexConfig.save(this);
                    FloatLogo.applyCapturePrivacy(hide);
                    Overlay.applyCapturePrivacy(hide);
                    FloatAimbot.applyCapturePrivacy(hide);
                    AppUpdater.showBanner(this, "Privacy setting " + (hide ? "ON" : "OFF") + " (applied)", AppUpdater.BANNER_SUCCESS);
                })
                .setNeutralButton("Reset L3/L6 Defaults", (d, w) -> {
                    ShieldRulesStore.resetDefaults(this);
                    reloadFirewallIfRunning();
                    AppUpdater.showBanner(this, "Default L3/L6/L7 rules restored", AppUpdater.BANNER_SUCCESS);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showLiveSocketsDialog() {
        if (!hasRoot) {
            AppUpdater.showBanner(this, "Root access required for Live Sockets", AppUpdater.BANNER_INFO);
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
        new Thread(() -> {
            final List<RootShieldToolkit.HealthRow> rows =
                    RootShieldToolkit.runStructuredHealthCheck(this, pkg, true);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                AppUpdater.showStyledHealthDialog(
                        this,
                        label,
                        rows,
                        this::runCleanLogsAsync,
                        this::runCleanTempAsync);
            });
        }).start();
    }

    private void runCleanTempAsync() {
        AppUpdater.showBanner(this, "Cleaning stale /data/local/tmp files...", AppUpdater.BANNER_LOADING);
        new Thread(() -> {
            final String msg = RootShieldToolkit.cleanTempArtifacts(this);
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

    private void onResetGuestClicked() {
        if (guestResetInFlight) return;
        if (!hasRoot) {
            showRootDialog();
            return;
        }
        refreshSelectedGameInfo();
        final String gameLabel = CryonexConfig.getGameLabel(selectedGame);
        final String pkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        if (!hasSelectedGame) {
            AppUpdater.showStyledMessageDialog(
                    this,
                    "Target Client Not Installed",
                    "PUBG Mobile " + gameLabel + " (" + pkg + ") was not detected on this device.\n\n"
                            + "Install PUBG " + gameLabel + " or switch Target Game Version, then try again.",
                    false);
            return;
        }

        guestResetInFlight = true;
        if (btnResetGuest != null) btnResetGuest.setEnabled(false);
        new Thread(() -> {
            final boolean hasBak = RootShieldToolkit.hasGuestBackup(pkg);
            runOnUiThread(() -> {
                guestResetInFlight = false;
                if (isFinishing() || isDestroyed()) return;
                if (btnResetGuest != null) btnResetGuest.setEnabled(true);
                AppUpdater.showStyledGuestResetDialog(
                        this,
                        gameLabel,
                        pkg,
                        hasBak,
                        () -> runGuestResetAsync(gameLabel, pkg),
                        () -> runGuestRestoreAsync(gameLabel, pkg));
            });
        }).start();
    }

    private void runGuestResetAsync(String gameLabel, String pkg) {
        if (guestResetInFlight) return;
        guestResetInFlight = true;
        if (btnResetGuest != null) btnResetGuest.setEnabled(false);
        final AppUpdater.StyledProgressHandle prog = AppUpdater.showStyledProgressDialog(
                this,
                "Resetting Guest Account",
                gameLabel.toUpperCase(Locale.US),
                "Preparing environment...",
                false,
                null);
        prog.setSmoothProgress(5);
        new Thread(() -> {
            final RootShieldToolkit.GuestResetResult res = RootShieldToolkit.resetGuestAccount(
                    pkg,
                    (pct, status) -> runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        prog.setSmoothProgress(pct);
                        if (status != null && !status.isEmpty()) {
                            prog.subtitleView.setText(status);
                        }
                    }));
            runOnUiThread(() -> {
                guestResetInFlight = false;
                prog.dismissSafe();
                if (isFinishing() || isDestroyed()) return;
                if (btnResetGuest != null) btnResetGuest.setEnabled(true);
                if (res.ok) {
                    AppUpdater.showBanner(this, "Guest account reset (" + gameLabel + ")", AppUpdater.BANNER_SUCCESS);
                    if (res.rebootRequired) {
                        AppUpdater.showStyledMessageDialog(
                                this, "Guest Account Reset", res.message, true,
                                "REBOOT NOW", () -> new Thread(RootShieldToolkit::rebootDevice, "cx-reboot").start());
                    } else {
                        AppUpdater.showStyledMessageDialog(this, "Guest Account Reset", res.message, true);
                    }
                } else {
                    AppUpdater.showBanner(this, "Guest reset failed", AppUpdater.BANNER_ERROR);
                    AppUpdater.showStyledMessageDialog(this, "Guest Reset Failed", res.message, false);
                }
            });
        }, "cx-guest-reset").start();
    }

    private void runGuestRestoreAsync(String gameLabel, String pkg) {
        if (guestResetInFlight) return;
        guestResetInFlight = true;
        if (btnResetGuest != null) btnResetGuest.setEnabled(false);
        AppUpdater.showBanner(this, "Restoring previous " + gameLabel + " guest...", AppUpdater.BANNER_LOADING);
        new Thread(() -> {
            final RootShieldToolkit.GuestResetResult res = RootShieldToolkit.restoreLastGuestAccount(pkg);
            runOnUiThread(() -> {
                guestResetInFlight = false;
                if (isFinishing() || isDestroyed()) return;
                if (btnResetGuest != null) btnResetGuest.setEnabled(true);
                AppUpdater.showBanner(this,
                        res.ok ? "Previous guest restored" : "Guest restore failed",
                        res.ok ? AppUpdater.BANNER_SUCCESS : AppUpdater.BANNER_ERROR);
                if (res.ok && res.rebootRequired) {
                    AppUpdater.showStyledMessageDialog(
                            this,
                            "Guest Restored",
                            res.message,
                            true,
                            "REBOOT NOW",
                            () -> new Thread(RootShieldToolkit::rebootDevice, "cx-reboot").start());
                } else {
                    AppUpdater.showStyledMessageDialog(
                            this,
                            res.ok ? "Guest Restored" : "Restore Failed",
                            res.message,
                            res.ok);
                }
            });
        }).start();
    }

    private void reloadFirewallIfRunning() {
        if (RootIptablesFirewall.isRunning.get()) {
            applyRootIptablesFirewallAsync(false);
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

    private void launchPakLuaMode() {
        refreshSelectedGameInfo();
        final String gameLabel = CryonexConfig.getGameLabel(selectedGame);
        final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        if (!hasSelectedGame) {
            AppUpdater.showStyledMessageDialog(
                    this,
                    "Target Client Not Installed",
                    "PUBG Mobile " + gameLabel + " (" + gamePkg + ") was not detected on this device.",
                    false);
            return;
        }
        if (!ShizukuController.canRunShell() && !hasRoot) {
            if (ShizukuController.isBinderReady()) {
                ShizukuController.requestPermission();
                AppUpdater.showBanner(this, "Grant Shizuku permission, then tap INJECT PAK + LUA again", AppUpdater.BANNER_INFO);
            } else {
                AppUpdater.showStyledMessageDialog(
                        this,
                        "Shizuku or Root Required",
                        "Non-Root Pak+Lua mode requires Shizuku (Android 11+ scoped storage) or Root access.\n\n"
                                + "Start Shizuku via Wireless Debugging and tap AUTHORIZE SHIZUKU.",
                        false);
            }
            return;
        }
        int gameUid = 0;
        try {
            gameUid = getPackageManager().getApplicationInfo(gamePkg, 0).uid;
        } catch (Throwable ignored) {}
        final int targetUid = gameUid;

        btnStart.setEnabled(false);
        btnStart.setText("INJECTING...");
        AppUpdater.showBanner(this, "Injecting " + gameLabel + "...", AppUpdater.BANNER_LOADING);
        new Thread(() -> {
            AuthManager.LeaseResult leaseRes = AuthManager.requestPakLease(this, gamePkg, targetUid);
            if (!leaseRes.ok || leaseRes.lease.isEmpty()) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    btnStart.setEnabled(true);
                    applyRootModeUi(false);
                    AppUpdater.showBanner(this, leaseRes.message, AppUpdater.BANNER_ERROR);
                    if (leaseRes.disabled || leaseRes.expired || !AuthManager.isAuthorized()) {
                        enforceAuthOrRedirect();
                    }
                });
                return;
            }
            CryonexPakDeployer.DeployResult res = CryonexPakDeployer.deploy(this, gamePkg, hasRoot, leaseRes.lease);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                btnStart.setEnabled(true);
                applyRootModeUi(false);
                AppUpdater.showBanner(this, res.ok ? ("Injected (" + gameLabel + ")") : res.message,
                        res.ok ? AppUpdater.BANNER_SUCCESS : AppUpdater.BANNER_ERROR);
                if (res.ok) {
                    AppUpdater.showStyledMessageDialog(
                            this,
                            "Injected (" + gameLabel + ")",
                            "Ready to launch " + gameLabel + ".",
                            true,
                            "LAUNCH " + gameLabel,
                            () -> CryonexPakDeployer.launchGame(this, gamePkg));
                }
            });
        }, "cx-pak-deploy").start();
    }

    private void runPakRestoreAsync() {
        final String gameLabel = CryonexConfig.getGameLabel(selectedGame);
        final String gamePkg = VirtualSpaceManager.resolveInstalledPackage(this, selectedGame);
        if (!ShizukuController.canRunShell() && !hasRoot) {
            AppUpdater.showBanner(this, "Authorize Shizuku or Root first to clean Pak+Lua files", AppUpdater.BANNER_ERROR);
            return;
        }
        AppUpdater.showBanner(this, "Removing Cryonex Pak + Lua from " + gameLabel + "...", AppUpdater.BANNER_LOADING);
        new Thread(() -> {
            CryonexPakDeployer.DeployResult res = CryonexPakDeployer.restoreAndClean(this, gamePkg, hasRoot);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshShizukuUi();
                AppUpdater.showBanner(this, res.message, res.ok ? AppUpdater.BANNER_SUCCESS : AppUpdater.BANNER_ERROR);
            });
        }, "cx-pak-restore").start();
    }

    private void onShizukuAuthorizeClicked() {
        if (ShizukuController.canRunShell()) {
            AppUpdater.showBanner(this, "Shizuku already authorized & ready!", AppUpdater.BANNER_SUCCESS);
            refreshShizukuUi();
            return;
        }
        if (ShizukuController.isBinderReady()) {
            ShizukuController.requestPermission();
            return;
        }
        if (ShizukuController.isInstalled(this)) {
            CryonexPakDeployer.launchGame(this, ShizukuController.SHIZUKU_PKG);
            AppUpdater.showBanner(this, "Start Shizuku service via Wireless Debugging, then return here", AppUpdater.BANNER_INFO);
        } else {
            AppUpdater.showStyledMessageDialog(
                    this,
                    "Install Shizuku",
                    "Shizuku app (moe.shizuku.privileged.api) is not installed.\nInstall Shizuku to inject Pak+Lua without root.",
                    false);
        }
    }

    private void refreshShizukuUi() {
        if (txtShizukuStatus == null) return;
        String badge = ShizukuController.getBadgeText(this);
        PakInstallRecords.RecordSet rec = PakInstallRecords.load(this);
        if (rec != null && !rec.packageName.isEmpty()) {
            txtShizukuStatus.setText(badge + " • INSTALLED");
        } else {
            txtShizukuStatus.setText(badge);
        }
        int col = ShizukuController.canRunShell() ? R.color.cx_ok
                : (ShizukuController.isBinderReady() ? R.color.cx_warn : R.color.cx_silver);
        txtShizukuStatus.setTextColor(ContextCompat.getColor(this, col));
        if (btnShizukuAuth != null) {
            btnShizukuAuth.setText(ShizukuController.canRunShell() ? "SHIZUKU OK ✓" : "AUTHORIZE SHIZUKU");
        }
    }

    private void applyRootModeUi(boolean showPopupIfDenied) {
        boolean isPak = (CryonexConfig.execMode == CryonexConfig.MODE_PAK_LUA);
        if (btnModeRoot != null && btnModePak != null) {
            btnModeRoot.setBackgroundResource(isPak ? R.drawable.btn_outline_cyan : R.drawable.btn_primary);
            btnModeRoot.setTextColor(ContextCompat.getColor(this, isPak ? R.color.cx_silver : R.color.cx_white));
            btnModePak.setBackgroundResource(isPak ? R.drawable.btn_primary : R.drawable.btn_outline_cyan);
            btnModePak.setTextColor(ContextCompat.getColor(this, isPak ? R.color.cx_white : R.color.cx_silver));
        }
        if (panelPakControls != null) {
            panelPakControls.setVisibility(isPak ? View.VISIBLE : View.GONE);
        }
        if (radioArch != null) {
            radioArch.setVisibility(isPak ? View.GONE : View.VISIBLE);
        }
        if (isPak) {
            btnStart.setText("INJECT V" + BuildConfig.VERSION_NAME);
            txtModeHint.setText("Non-Root (Shizuku) or Root Pak mode.");
            refreshShizukuUi();
        } else {
            btnStart.setText("START CRYONEX V" + BuildConfig.VERSION_NAME);
            txtModeHint.setText("Root mode for rooted devices.");
        }
        refreshRootStatus(showPopupIfDenied && !isPak);
        refreshUnifiedShieldCard();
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
                    AppUpdater.showBanner(this, "Synced " + assetName + " (" + tag + " / v" + BuildConfig.VERSION_NAME + ")!", AppUpdater.BANNER_SUCCESS);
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
                    AppUpdater.showBanner(this, hint, AppUpdater.BANNER_ERROR);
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
                if (isFinishing() || isDestroyed()) return;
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
        AppUpdater.showStyledMessageDialog(
                this,
                "Root Access Required",
                "Cryonex requires root (su) permission via Magisk, KernelSU, APatch, or a rooted emulator.",
                false,
                "RETRY ROOT",
                () -> refreshRootStatus(true));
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
