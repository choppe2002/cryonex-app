package com.main;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.core.content.ContextCompat;

import com.cryonex.app.R;

public class LoginActivity extends AppCompatActivity {
    private boolean isRegisterMode = false;
    private boolean otpSent = false;
    private boolean serverOtpRequired = true;

    private LinearLayout cardAuthForm;
    private LinearLayout cardExpired;
    private LinearLayout layoutOtpSection;
    private TextView tabSignIn;
    private TextView tabRegister;
    private TextView txtDeviceHintBanner;
    private TextView txtTrialBanner;
    private TextView txtOtpInfo;
    private TextView btnChangeEmail;
    private EditText etEmail;
    private EditText etPassword;
    private EditText etOtpCode;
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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        cardAuthForm = findViewById(R.id.cardAuthForm);
        cardExpired = findViewById(R.id.cardExpired);
        layoutOtpSection = findViewById(R.id.layoutOtpSection);
        tabSignIn = findViewById(R.id.tabSignIn);
        tabRegister = findViewById(R.id.tabRegister);
        txtDeviceHintBanner = findViewById(R.id.txtDeviceHintBanner);
        txtTrialBanner = findViewById(R.id.txtTrialBanner);
        txtOtpInfo = findViewById(R.id.txtOtpInfo);
        btnChangeEmail = findViewById(R.id.btnChangeEmail);
        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        etOtpCode = findViewById(R.id.etOtpCode);
        txtAuthError = findViewById(R.id.txtAuthError);
        btnAuthSubmit = findViewById(R.id.btnAuthSubmit);
        btnResendOtp = findViewById(R.id.btnResendOtp);
        authProgress = findViewById(R.id.authProgress);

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

        String savedEmail = AuthManager.getSavedEmail(this);
        if (!savedEmail.isEmpty()) {
            etEmail.setText(savedEmail);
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
                Toast.makeText(this, "Filled your device email. Enter password to Sign In.", Toast.LENGTH_SHORT).show();
            }
        });

        btnBuyTelegram.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(SplashActivity.safeTelegramUrl())));
            } catch (Exception e) {
                Toast.makeText(this, "Telegram: https://t.me/CryonexPubg", Toast.LENGTH_LONG).show();
            }
        });

        btnCopyEmail.setOnClickListener(v -> {
            String em = !lastExpiredEmail.isEmpty() ? lastExpiredEmail : etEmail.getText().toString().trim();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && !em.isEmpty()) {
                cm.setPrimaryClip(ClipData.newPlainText("Cryonex Email", em));
                Toast.makeText(this, "Copied email: " + em, Toast.LENGTH_SHORT).show();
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

        // Always check device trial status in background (persists even after app uninstall/reinstall)
        checkDeviceHintInBackground();

        // If user already has a saved session, silently verify with the server first
        if (AuthManager.hasSavedSession(this)) {
            autoVerifySession();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cancelResendTimer();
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
            btnAuthSubmit.setText(serverOtpRequired ? "SEND VERIFICATION CODE" : "CREATE ACCOUNT & START 7D TRIAL");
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
                        btnAuthSubmit.setText(serverOtpRequired ? "SEND VERIFICATION CODE" : "CREATE ACCOUNT & START 7D TRIAL");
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
            tabRegister.setTextColor(ContextCompat.getColor(this, R.color.cx_bg));
            tabSignIn.setBackgroundResource(R.drawable.btn_outline_cyan);
            tabSignIn.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
            txtTrialBanner.setVisibility(View.VISIBLE);
            btnAuthSubmit.setText(serverOtpRequired ? "SEND VERIFICATION CODE" : "CREATE ACCOUNT & START 7D TRIAL");
        } else {
            tabSignIn.setBackgroundResource(R.drawable.btn_primary);
            tabSignIn.setTextColor(ContextCompat.getColor(this, R.color.cx_bg));
            tabRegister.setBackgroundResource(R.drawable.btn_outline_cyan);
            tabRegister.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
            txtTrialBanner.setVisibility(View.GONE);
            btnAuthSubmit.setText("SIGN IN");
        }
    }

    private void setBusy(boolean busy) {
        btnAuthSubmit.setEnabled(!busy);
        authProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void showError(String msg) {
        txtAuthError.setText(msg);
        txtAuthError.setVisibility(View.VISIBLE);
    }

    private void showExpiredCard(AuthManager.AuthResult res) {
        lastExpiredEmail = !res.hintEmail.isEmpty() ? res.hintEmail : res.email;
        cardAuthForm.setVisibility(View.GONE);
        cardExpired.setVisibility(View.VISIBLE);
        txtExpiredEmail.setText("Account: " + lastExpiredEmail);
        if (res.banned) {
            txtExpiredTitle.setText("ACCOUNT SUSPENDED");
            txtExpiredDesc.setText("This account has been suspended by the administrator.\nContact @CryonexPubg on Telegram for support.");
        } else if (res.trialAlreadyUsed) {
            txtExpiredTitle.setText("FREE TRIAL ALREADY USED");
            String desc = !res.hintMessage.isEmpty()
                    ? res.hintMessage + "\nPurchase a 1D / 3D / 7D / 30D subscription on Telegram and send your account email below for activation."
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
                    if (!res.otpRequired) {
                        // Server has OTP disabled -> complete registration directly
                        completeRegistration(email, pass, "");
                        return;
                    }
                    otpSent = true;
                    etEmail.setEnabled(false);
                    layoutOtpSection.setVisibility(View.VISIBLE);
                    txtOtpInfo.setText("6-digit code sent to " + email + " (check Inbox / Spam)");
                    btnAuthSubmit.setText("VERIFY & CREATE ACCOUNT");
                    etOtpCode.requestFocus();
                    startResendCooldown();
                    Toast.makeText(this, res.message, Toast.LENGTH_LONG).show();
                } else if (res.trialActiveHint && !res.hintMessage.isEmpty()) {
                    // Device still has an active trial under a prior email -> guide user back to Sign In!
                    applyDeviceHintBanner(res.hintEmail, res.hintMessage, false);
                    setMode(false);
                    if (!res.hintEmail.isEmpty()) {
                        etEmail.setText(res.hintEmail);
                    }
                    showError(res.hintMessage);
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
                    Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
                    proceedToDashboard();
                } else if (res.trialActiveHint && !res.hintMessage.isEmpty()) {
                    applyDeviceHintBanner(res.hintEmail, res.hintMessage, false);
                    setMode(false);
                    if (!res.hintEmail.isEmpty()) {
                        etEmail.setText(res.hintEmail);
                    }
                    showError(res.hintMessage);
                } else if (res.expired || res.banned || res.trialAlreadyUsed) {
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

        // Sign In flow
        setBusy(true);
        txtAuthError.setVisibility(View.GONE);
        new Thread(() -> {
            AuthManager.AuthResult res = AuthManager.login(this, email, pass);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                if (res.ok && AuthManager.isAuthorized()) {
                    Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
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

    private void proceedToDashboard() {
        startActivity(new Intent(LoginActivity.this, MainActivity.class));
        finish();
    }
}
