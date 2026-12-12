package com.main;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.core.content.ContextCompat;

import com.cryonex.app.BuildConfig;
import com.cryonex.app.R;

public class LoginActivity extends AppCompatActivity {
    private boolean isRegisterMode = false;
    private boolean otpSent = false;
    private boolean serverOtpRequired = true;
    private boolean passwordVisible = false;

    private LinearLayout cardAuthForm;
    private LinearLayout cardExpired;
    private LinearLayout layoutOtpSection;
    private LinearLayout boxEmailInput;
    private LinearLayout boxPasswordInput;
    private TextView tabSignIn;
    private TextView tabRegister;
    private TextView txtDeviceHintBanner;
    private TextView txtTrialBanner;
    private TextView txtOtpInfo;
    private TextView btnChangeEmail;
    private EditText etEmail;
    private EditText etPassword;
    private EditText etOtpCode;
    private ImageView btnTogglePassword;
    private CheckBox cbRememberEmail;
    private TextView txtAuthError;
    private AppCompatButton btnAuthSubmit;
    private AppCompatButton btnResendOtp;
    private ProgressBar authProgress;

    private TextView txtExpiredTitle;
    private TextView txtExpiredDesc;
    private TextView txtExpiredEmail;

    private String lastExpiredEmail = "";
    private String detectedHintEmail = "";
    private String detectedHintMessage = "";
    private CountDownTimer resendTimer = null;
    private ObjectAnimator dotPulseAnim = null;
    private AnimatorSet logoPulseAnim = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        TextView txtLoginTitle = findViewById(R.id.txtLoginTitle);
        if (txtLoginTitle != null) {
            String left = "CRYONEX ";
            String right = "V" + BuildConfig.VERSION_NAME;
            SpannableString ss = new SpannableString(left + right);
            ss.setSpan(new ForegroundColorSpan(Color.parseColor("#FFF8FAFC")),
                    0, left.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ss.setSpan(new ForegroundColorSpan(Color.parseColor("#FFF43F5E")),
                    left.length(), left.length() + right.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            txtLoginTitle.setText(ss);
        }

        ImageView imgLoginLogo = findViewById(R.id.imgLoginLogo);
        if (imgLoginLogo != null) {
            imgLoginLogo.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            imgLoginLogo.setClipToOutline(true);
        }

        cardAuthForm = findViewById(R.id.cardAuthForm);
        cardExpired = findViewById(R.id.cardExpired);
        layoutOtpSection = findViewById(R.id.layoutOtpSection);
        boxEmailInput = findViewById(R.id.boxEmailInput);
        boxPasswordInput = findViewById(R.id.boxPasswordInput);
        tabSignIn = findViewById(R.id.tabSignIn);
        tabRegister = findViewById(R.id.tabRegister);
        txtDeviceHintBanner = findViewById(R.id.txtDeviceHintBanner);
        txtTrialBanner = findViewById(R.id.txtTrialBanner);
        txtOtpInfo = findViewById(R.id.txtOtpInfo);
        btnChangeEmail = findViewById(R.id.btnChangeEmail);
        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        etOtpCode = findViewById(R.id.etOtpCode);
        btnTogglePassword = findViewById(R.id.btnTogglePassword);
        cbRememberEmail = findViewById(R.id.cbRememberEmail);
        TextView btnForgotHint = findViewById(R.id.btnForgotHint);
        txtAuthError = findViewById(R.id.txtAuthError);
        btnAuthSubmit = findViewById(R.id.btnAuthSubmit);
        btnResendOtp = findViewById(R.id.btnResendOtp);
        authProgress = findViewById(R.id.authProgress);

        LinearLayout btnLoginTelegram = findViewById(R.id.btnLoginTelegram);
        LinearLayout btnBuyKey = findViewById(R.id.btnBuyKey);

        txtExpiredTitle = findViewById(R.id.txtExpiredTitle);
        txtExpiredDesc = findViewById(R.id.txtExpiredDesc);
        txtExpiredEmail = findViewById(R.id.txtExpiredEmail);
        AppCompatButton btnBuyTelegram = findViewById(R.id.btnBuyTelegram);
        AppCompatButton btnCopyEmail = findViewById(R.id.btnCopyEmail);
        AppCompatButton btnRecheckSub = findViewById(R.id.btnRecheckSub);
        TextView btnSwitchAccount = findViewById(R.id.btnSwitchAccount);
        TextView txtDeviceIdFoot = findViewById(R.id.txtDeviceIdFoot);

        String devId = DeviceIdHelper.getDeviceId(this);
        txtDeviceIdFoot.setText("Device ID: " + devId.substring(0, Math.min(16, devId.length())).toUpperCase());

        SharedPreferences uiPrefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        boolean remember = uiPrefs.getBoolean("rememberEmail", true);
        if (cbRememberEmail != null) {
            cbRememberEmail.setChecked(remember);
            cbRememberEmail.setOnCheckedChangeListener((b, isChecked) -> {
                uiPrefs.edit().putBoolean("rememberEmail", isChecked).apply();
                if (!isChecked) {
                    uiPrefs.edit().remove("rememberedEmailText").apply();
                }
            });
        }

        String savedEmail = remember ? AuthManager.getSavedEmail(this) : "";
        if (savedEmail.isEmpty() && remember) {
            savedEmail = uiPrefs.getString("rememberedEmailText", "");
        }
        if (!savedEmail.isEmpty()) {
            etEmail.setText(savedEmail);
        }

        if (btnTogglePassword != null) {
            btnTogglePassword.setOnClickListener(v -> togglePasswordVisibility());
        }

        bindInputFocusHighlight(etEmail, boxEmailInput);
        bindInputFocusHighlight(etPassword, boxPasswordInput);
        attachPressScale(btnAuthSubmit);

        if (btnForgotHint != null) {
            btnForgotHint.setOnClickListener(v -> {
                AppUpdater.showBanner(this, "Contact @CryonexPubg on Telegram for password or license recovery.", AppUpdater.BANNER_INFO);
                openTelegramChannel();
            });
        }

        if (btnLoginTelegram != null) {
            attachPressScale(btnLoginTelegram);
            btnLoginTelegram.setOnClickListener(v -> openTelegramChannel());
        }
        if (btnBuyKey != null) {
            attachPressScale(btnBuyKey);
            btnBuyKey.setOnClickListener(v -> {
                AppUpdater.showBanner(this, "Plans: 1D / 3D / 7D / 30D via @CryonexPubg", AppUpdater.BANNER_INFO);
                openTelegramChannel();
            });
        }

        tabSignIn.setOnClickListener(v -> setMode(false));
        tabRegister.setOnClickListener(v -> setMode(true));
        btnAuthSubmit.setOnClickListener(v -> submitForm());
        btnResendOtp.setOnClickListener(v -> requestOtpCode());
        btnChangeEmail.setOnClickListener(v -> resetOtpStep());

        txtDeviceHintBanner.setOnClickListener(v -> {
            if (!detectedHintEmail.isEmpty()) {
                setMode(false);
                etEmail.setText(detectedHintEmail);
                etPassword.requestFocus();
                AppUpdater.showBanner(this, "Filled your device email. Enter password to Sign In.", AppUpdater.BANNER_INFO);
            }
        });

        btnBuyTelegram.setOnClickListener(v -> openTelegramChannel());

        btnCopyEmail.setOnClickListener(v -> {
            String em = !lastExpiredEmail.isEmpty() ? lastExpiredEmail : etEmail.getText().toString().trim();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && !em.isEmpty()) {
                cm.setPrimaryClip(ClipData.newPlainText("Cryonex Email", em));
                AppUpdater.showBanner(this, "Copied email: " + em, AppUpdater.BANNER_SUCCESS);
            }
        });

        btnRecheckSub.setOnClickListener(v -> autoVerifySession());

        btnSwitchAccount.setOnClickListener(v -> {
            AuthManager.logout(this);
            cardExpired.setVisibility(View.GONE);
            cardAuthForm.setVisibility(View.VISIBLE);
            txtAuthError.setVisibility(View.GONE);
            setMode(false);
        });

        setMode(false);
        startIntroAnimations();

        // Always check device trial status in background (persists even after app uninstall/reinstall)
        checkDeviceHintInBackground();
        AppUpdater.checkForUpdate(this, true);

        // If user already has a saved session, silently verify with the server first
        if (AuthManager.hasSavedSession(this)) {
            autoVerifySession();
        }
    }

    private void openTelegramChannel() {
        String url = SplashActivity.safeTelegramUrl();
        try {
            if (!url.isEmpty()) {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                return;
            }
        } catch (Exception ignored) {}
        AppUpdater.showBanner(this, "Contact @CryonexPubg on Telegram", AppUpdater.BANNER_INFO);
    }

    private void togglePasswordVisibility() {
        passwordVisible = !passwordVisible;
        int sel = etPassword.getSelectionStart();
        if (passwordVisible) {
            etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
            btnTogglePassword.setImageResource(R.drawable.ic_eye_closed);
        } else {
            etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            btnTogglePassword.setImageResource(R.drawable.ic_eye_open);
        }
        if (sel >= 0) {
            etPassword.setSelection(Math.min(sel, etPassword.getText().length()));
        }
    }

    private void bindInputFocusHighlight(EditText editText, LinearLayout container) {
        if (editText == null || container == null) return;
        editText.setOnFocusChangeListener((v, hasFocus) -> {
            container.setSelected(hasFocus);
            container.animate()
                    .scaleX(hasFocus ? 1.012f : 1.0f)
                    .scaleY(hasFocus ? 1.012f : 1.0f)
                    .setDuration(140L)
                    .start();
        });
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

    private void startIntroAnimations() {
        if (cardAuthForm != null) {
            cardAuthForm.setAlpha(0f);
            cardAuthForm.setTranslationY(40f);
            cardAuthForm.setScaleX(0.96f);
            cardAuthForm.setScaleY(0.96f);
            cardAuthForm.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(520L)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
        }

        View dot = findViewById(R.id.dotEncryptedPulse);
        if (dot != null) {
            dotPulseAnim = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.25f);
            dotPulseAnim.setDuration(1100L);
            dotPulseAnim.setRepeatCount(ValueAnimator.INFINITE);
            dotPulseAnim.setRepeatMode(ValueAnimator.REVERSE);
            dotPulseAnim.setInterpolator(new AccelerateDecelerateInterpolator());
            dotPulseAnim.start();
        }

        FrameLayout halo = findViewById(R.id.logoHaloWrap);
        if (halo != null) {
            ObjectAnimator sx = ObjectAnimator.ofFloat(halo, "scaleX", 1f, 1.055f);
            ObjectAnimator sy = ObjectAnimator.ofFloat(halo, "scaleY", 1f, 1.055f);
            sx.setDuration(2200L);
            sy.setDuration(2200L);
            sx.setRepeatCount(ValueAnimator.INFINITE);
            sy.setRepeatCount(ValueAnimator.INFINITE);
            sx.setRepeatMode(ValueAnimator.REVERSE);
            sy.setRepeatMode(ValueAnimator.REVERSE);
            logoPulseAnim = new AnimatorSet();
            logoPulseAnim.playTogether(sx, sy);
            logoPulseAnim.setInterpolator(new AccelerateDecelerateInterpolator());
            logoPulseAnim.start();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelResendTimer();
        if (dotPulseAnim != null) {
            dotPulseAnim.cancel();
            dotPulseAnim = null;
        }
        if (logoPulseAnim != null) {
            logoPulseAnim.cancel();
            logoPulseAnim = null;
        }
    }

    private void cancelResendTimer() {
        if (resendTimer != null) {
            resendTimer.cancel();
            resendTimer = null;
        }
    }

    private void startResendCooldown() {
        cancelResendTimer();
        btnResendOtp.setEnabled(false);
        resendTimer = new CountDownTimer(60000L, 1000L) {
            @Override
            public void onTick(long ms) {
                btnResendOtp.setText("WAIT " + (ms / 1000L) + "s");
            }

            @Override
            public void onFinish() {
                btnResendOtp.setEnabled(true);
                btnResendOtp.setText("RESEND");
            }
        }.start();
    }

    private void resetOtpStep() {
        otpSent = false;
        cancelResendTimer();
        layoutOtpSection.setVisibility(View.GONE);
        etOtpCode.setText("");
        etEmail.setEnabled(true);
        btnResendOtp.setEnabled(true);
        btnResendOtp.setText("RESEND");
        if (isRegisterMode) {
            btnAuthSubmit.setText(serverOtpRequired ? "Send Verification Code  →" : "Create Account & Start 7D Trial  →");
        }
    }

    private void applyDeviceHintBanner(String hintEmail, String hintMsg, boolean autoFillEmail) {
        if (hintMsg == null || hintMsg.isEmpty()) return;
        detectedHintEmail = (hintEmail != null) ? hintEmail : "";
        detectedHintMessage = hintMsg;
        txtDeviceHintBanner.setText(hintMsg);
        txtDeviceHintBanner.setVisibility(View.VISIBLE);
        if (autoFillEmail && !detectedHintEmail.isEmpty()) {
            String cur = etEmail.getText().toString().trim();
            if (cur.isEmpty()) {
                etEmail.setText(detectedHintEmail);
            }
        }
    }

    private void checkDeviceHintInBackground() {
        new Thread(() -> {
            AuthManager.AuthResult st = AuthManager.checkDeviceStatus(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (st.ok) {
                    serverOtpRequired = st.otpRequired;
                    if (isRegisterMode && !otpSent) {
                        btnAuthSubmit.setText(serverOtpRequired ? "Send Verification Code  →" : "Create Account & Start 7D Trial  →");
                    }
                    if (st.trialActiveHint && !st.hintMessage.isEmpty()) {
                        applyDeviceHintBanner(st.hintEmail, st.hintMessage, true);
                    }
                }
            });
        }).start();
    }

    private void setMode(boolean register) {
        isRegisterMode = register;
        txtAuthError.setVisibility(View.GONE);
        resetOtpStep();
        if (register) {
            tabRegister.setBackgroundResource(R.drawable.btn_primary);
            tabRegister.setTextColor(ContextCompat.getColor(this, R.color.cx_white));
            tabSignIn.setBackgroundColor(Color.TRANSPARENT);
            tabSignIn.setTextColor(ContextCompat.getColor(this, R.color.cx_muted));
            txtTrialBanner.setVisibility(View.VISIBLE);
            btnAuthSubmit.setText(serverOtpRequired ? "Send Verification Code  →" : "Create Account & Start 7D Trial  →");
        } else {
            tabSignIn.setBackgroundResource(R.drawable.btn_primary);
            tabSignIn.setTextColor(ContextCompat.getColor(this, R.color.cx_white));
            tabRegister.setBackgroundColor(Color.TRANSPARENT);
            tabRegister.setTextColor(ContextCompat.getColor(this, R.color.cx_muted));
            txtTrialBanner.setVisibility(View.GONE);
            btnAuthSubmit.setText("Unlock Access  →");
        }
    }

    private void setBusy(boolean busy) {
        btnAuthSubmit.setEnabled(!busy);
        btnAuthSubmit.setAlpha(busy ? 0.72f : 1.0f);
        authProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void showError(String msg) {
        txtAuthError.setText(msg);
        txtAuthError.setVisibility(View.VISIBLE);
        txtAuthError.setAlpha(0f);
        txtAuthError.animate().alpha(1f).setDuration(180L).start();
    }

    private void showExpiredCard(AuthManager.AuthResult res) {
        lastExpiredEmail = !res.email.isEmpty() ? res.email : res.hintEmail;
        cardAuthForm.setVisibility(View.GONE);
        cardExpired.setVisibility(View.VISIBLE);
        cardExpired.setAlpha(0f);
        cardExpired.setTranslationY(24f);
        cardExpired.animate().alpha(1f).translationY(0f).setDuration(320L)
                .setInterpolator(new OvershootInterpolator(0.8f)).start();
        txtExpiredEmail.setText("Account: " + lastExpiredEmail);
        if (res.banned) {
            txtExpiredTitle.setText("ACCOUNT SUSPENDED");
            txtExpiredDesc.setText("This account has been suspended by the administrator.\nContact @CryonexPubg on Telegram for support.");
        } else if (res.trialAlreadyUsed) {
            txtExpiredTitle.setText("ACCOUNT CREATED (NO FREE TRIAL)");
            String desc = !res.hintMessage.isEmpty()
                    ? res.hintMessage + "\n\nOr purchase a 1D / 3D / 7D / 30D plan on Telegram and send your new account email below for activation."
                    : "This device has already claimed its 1-time 7-day free trial.\nPurchase a 1D / 3D / 7D / 30D subscription on Telegram and send your account email below for activation.";
            txtExpiredDesc.setText(desc);
        } else {
            txtExpiredTitle.setText("SUBSCRIPTION EXPIRED");
            txtExpiredDesc.setText("Your free trial or subscription has ended.\nPurchase a 1 Day, 3 Days, 7 Days, or 30 Days plan on Telegram and send your account email for instant activation.");
        }
    }

    private void autoVerifySession() {
        setBusy(true);
        txtAuthError.setVisibility(View.GONE);
        new Thread(() -> {
            AuthManager.AuthResult res = AuthManager.verifySavedSession(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                if (res.ok && AuthManager.isAuthorized()) {
                    proceedToDashboard();
                } else if (res.expired || res.banned) {
                    showExpiredCard(res);
                } else {
                    cardExpired.setVisibility(View.GONE);
                    cardAuthForm.setVisibility(View.VISIBLE);
                }
            });
        }).start();
    }

    private void requestOtpCode() {
        String email = etEmail.getText().toString().trim();
        String pass = etPassword.getText().toString();
        if (email.isEmpty() || !email.contains("@") || !email.contains(".")) {
            showError("Please enter a valid email address.");
            return;
        }
        if (pass.length() < 6) {
            showError("Password must be at least 6 characters.");
            return;
        }

        setBusy(true);
        txtAuthError.setVisibility(View.GONE);
        new Thread(() -> {
            AuthManager.AuthResult res = AuthManager.sendOtp(this, email);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                if (res.ok) {
                    serverOtpRequired = res.otpRequired;
                    if (res.trialActiveHint && !res.hintMessage.isEmpty()) {
                        applyDeviceHintBanner(res.hintEmail, res.hintMessage, false);
                    }
                    if (!res.otpRequired) {
                        completeRegistration(email, pass, "");
                        return;
                    }
                    otpSent = true;
                    etEmail.setEnabled(false);
                    layoutOtpSection.setVisibility(View.VISIBLE);
                    layoutOtpSection.setAlpha(0f);
                    layoutOtpSection.animate().alpha(1f).setDuration(240L).start();
                    txtOtpInfo.setText("6-digit code sent to " + email + " (check Inbox / Spam)");
                    btnAuthSubmit.setText("Verify & Create Account  →");
                    etOtpCode.requestFocus();
                    startResendCooldown();
                    AppUpdater.showBanner(this, res.message, AppUpdater.BANNER_SUCCESS);
                } else if (res.expired || res.banned || res.trialAlreadyUsed) {
                    showExpiredCard(res);
                } else {
                    showError(res.message);
                }
            });
        }).start();
    }

    private void completeRegistration(String email, String pass, String otpCode) {
        setBusy(true);
        txtAuthError.setVisibility(View.GONE);
        new Thread(() -> {
            AuthManager.AuthResult res = AuthManager.register(this, email, pass, otpCode);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                if (res.ok && AuthManager.isAuthorized()) {
                    persistRememberedEmail(email);
                    AppUpdater.showBanner(this, res.message, AppUpdater.BANNER_SUCCESS);
                    proceedToDashboard();
                } else if (res.expired || res.banned || res.trialAlreadyUsed) {
                    if (res.trialActiveHint && !res.hintMessage.isEmpty()) {
                        applyDeviceHintBanner(res.hintEmail, res.hintMessage, false);
                    }
                    showExpiredCard(res);
                } else {
                    showError(res.message);
                }
            });
        }).start();
    }

    private void submitForm() {
        String email = etEmail.getText().toString().trim();
        String pass = etPassword.getText().toString();
        if (email.isEmpty() || !email.contains("@") || !email.contains(".")) {
            showError("Please enter a valid email address.");
            return;
        }
        if (pass.length() < 6) {
            showError("Password must be at least 6 characters.");
            return;
        }

        if (isRegisterMode) {
            if (!otpSent && serverOtpRequired) {
                requestOtpCode();
                return;
            }
            String otpCode = etOtpCode.getText().toString().trim();
            if (serverOtpRequired && otpCode.length() != 6) {
                showError("Enter the 6-digit verification code from your email.");
                return;
            }
            completeRegistration(email, pass, otpCode);
            return;
        }

        setBusy(true);
        txtAuthError.setVisibility(View.GONE);
        new Thread(() -> {
            AuthManager.AuthResult res = AuthManager.login(this, email, pass);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                if (res.ok && AuthManager.isAuthorized()) {
                    persistRememberedEmail(email);
                    AppUpdater.showBanner(this, res.message, AppUpdater.BANNER_SUCCESS);
                    proceedToDashboard();
                } else if (res.expired || res.banned || res.trialAlreadyUsed) {
                    showExpiredCard(res);
                } else {
                    if (res.trialActiveHint && !res.hintMessage.isEmpty()) {
                        applyDeviceHintBanner(res.hintEmail, res.hintMessage, false);
                    }
                    showError(res.message);
                }
            });
        }).start();
    }

    private void persistRememberedEmail(String email) {
        SharedPreferences uiPrefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        if (cbRememberEmail == null || cbRememberEmail.isChecked()) {
            uiPrefs.edit().putString("rememberedEmailText", email).apply();
        } else {
            uiPrefs.edit().remove("rememberedEmailText").apply();
        }
    }

    private void proceedToDashboard() {
        startActivity(new Intent(LoginActivity.this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }
}
