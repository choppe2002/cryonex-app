package com.main;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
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

    private LinearLayout cardAuthForm;
    private LinearLayout cardExpired;
    private TextView tabSignIn;
    private TextView tabRegister;
    private TextView txtTrialBanner;
    private EditText etEmail;
    private EditText etPassword;
    private TextView txtAuthError;
    private AppCompatButton btnAuthSubmit;
    private ProgressBar authProgress;

    private TextView txtExpiredTitle;
    private TextView txtExpiredDesc;
    private TextView txtExpiredEmail;

    private String lastExpiredEmail = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        cardAuthForm = findViewById(R.id.cardAuthForm);
        cardExpired = findViewById(R.id.cardExpired);
        tabSignIn = findViewById(R.id.tabSignIn);
        tabRegister = findViewById(R.id.tabRegister);
        txtTrialBanner = findViewById(R.id.txtTrialBanner);
        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        txtAuthError = findViewById(R.id.txtAuthError);
        btnAuthSubmit = findViewById(R.id.btnAuthSubmit);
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
        });

        setMode(false);

        // If user already has a saved session, silently verify with the server first
        if (AuthManager.hasSavedSession(this)) {
            autoVerifySession();
        }
    }

    private void setMode(boolean register) {
        isRegisterMode = register;
        txtAuthError.setVisibility(View.GONE);
        if (register) {
            tabRegister.setBackgroundResource(R.drawable.btn_primary);
            tabRegister.setTextColor(ContextCompat.getColor(this, R.color.cx_bg));
            tabSignIn.setBackgroundResource(R.drawable.btn_outline_cyan);
            tabSignIn.setTextColor(ContextCompat.getColor(this, R.color.cx_accent));
            txtTrialBanner.setVisibility(View.VISIBLE);
            btnAuthSubmit.setText("CREATE ACCOUNT & START 7D TRIAL");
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
        lastExpiredEmail = res.email;
        cardAuthForm.setVisibility(View.GONE);
        cardExpired.setVisibility(View.VISIBLE);
        txtExpiredEmail.setText("Account: " + res.email);
        if (res.banned) {
            txtExpiredTitle.setText("ACCOUNT SUSPENDED");
            txtExpiredDesc.setText("This account has been suspended by the administrator.\nContact @CryonexPubg on Telegram for support.");
        } else if (res.trialAlreadyUsed) {
            txtExpiredTitle.setText("FREE TRIAL ALREADY USED");
            txtExpiredDesc.setText("This device has already claimed its 1-time 7-day free trial.\nPurchase a 1D / 3D / 7D / 30D subscription on Telegram and send your account email below for activation.");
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

        setBusy(true);
        txtAuthError.setVisibility(View.GONE);
        new Thread(() -> {
            AuthManager.AuthResult res = isRegisterMode
                    ? AuthManager.register(this, email, pass)
                    : AuthManager.login(this, email, pass);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                if (res.ok && AuthManager.isAuthorized()) {
                    Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
                    proceedToDashboard();
                } else if (res.expired || res.banned || res.trialAlreadyUsed) {
                    showExpiredCard(res);
                } else {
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
