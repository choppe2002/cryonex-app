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
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;

import com.cryonex.app.BuildConfig;
import com.cryonex.app.R;

import java.util.Locale;

public class LoginActivity extends AppCompatActivity {
    private LinearLayout cardAuthForm;
    private LinearLayout cardExpired;
    private LinearLayout boxKeyInput;
    private EditText etLicenseKey;
    private CheckBox cbRememberKey;
    private TextView txtAuthError;
    private AppCompatButton btnAuthSubmit;
    private ProgressBar authProgress;

    private TextView txtExpiredTitle;
    private TextView txtExpiredDesc;
    private TextView txtExpiredKey;

    private String lastRejectedKey = "";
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
        boxKeyInput = findViewById(R.id.boxKeyInput);
        etLicenseKey = findViewById(R.id.etLicenseKey);
        TextView btnPasteKey = findViewById(R.id.btnPasteKey);
        cbRememberKey = findViewById(R.id.cbRememberKey);
        txtAuthError = findViewById(R.id.txtAuthError);
        btnAuthSubmit = findViewById(R.id.btnAuthSubmit);
        authProgress = findViewById(R.id.authProgress);

        LinearLayout btnLoginTelegram = findViewById(R.id.btnLoginTelegram);
        LinearLayout btnBuyKey = findViewById(R.id.btnBuyKey);

        txtExpiredTitle = findViewById(R.id.txtExpiredTitle);
        txtExpiredDesc = findViewById(R.id.txtExpiredDesc);
        txtExpiredKey = findViewById(R.id.txtExpiredKey);
        AppCompatButton btnBuyTelegram = findViewById(R.id.btnBuyTelegram);
        AppCompatButton btnCopyKey = findViewById(R.id.btnCopyKey);
        AppCompatButton btnRecheckSub = findViewById(R.id.btnRecheckSub);
        TextView btnSwitchKey = findViewById(R.id.btnSwitchKey);
        TextView txtDeviceIdFoot = findViewById(R.id.txtDeviceIdFoot);

        String devId = DeviceIdHelper.getDeviceId(this);
        txtDeviceIdFoot.setText("Device ID: " + devId.substring(0, Math.min(16, devId.length())).toUpperCase(Locale.US));

        SharedPreferences uiPrefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        boolean remember = uiPrefs.getBoolean("rememberKey", true);
        if (cbRememberKey != null) {
            cbRememberKey.setChecked(remember);
            cbRememberKey.setOnCheckedChangeListener((b, isChecked) -> {
                uiPrefs.edit().putBoolean("rememberKey", isChecked).apply();
                if (!isChecked) {
                    uiPrefs.edit().remove("rememberedKeyText").apply();
                }
            });
        }

        String savedKey = remember ? AuthManager.getSavedKey(this) : "";
        if (savedKey.isEmpty() && remember) {
            savedKey = uiPrefs.getString("rememberedKeyText", "");
        }
        if (!savedKey.isEmpty()) {
            etLicenseKey.setText(savedKey);
        }

        if (btnPasteKey != null) {
            btnPasteKey.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                    CharSequence clip = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                    if (clip != null) {
                        String cleaned = clip.toString().trim().toUpperCase(Locale.US);
                        etLicenseKey.setText(cleaned);
                        etLicenseKey.setSelection(cleaned.length());
                    }
                }
            });
        }

        bindInputFocusHighlight(etLicenseKey, boxKeyInput);
        attachPressScale(btnAuthSubmit);

        if (btnLoginTelegram != null) {
            attachPressScale(btnLoginTelegram);
            btnLoginTelegram.setOnClickListener(v -> openTelegramChannel());
        }
        if (btnBuyKey != null) {
            attachPressScale(btnBuyKey);
            btnBuyKey.setOnClickListener(v -> openTelegramChannel());
        }

        btnAuthSubmit.setOnClickListener(v -> submitKey());
        btnBuyTelegram.setOnClickListener(v -> openTelegramChannel());

        btnCopyKey.setOnClickListener(v -> {
            String k = !lastRejectedKey.isEmpty() ? lastRejectedKey : etLicenseKey.getText().toString().trim();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && !k.isEmpty()) {
                cm.setPrimaryClip(ClipData.newPlainText("Cryonex Key", k));
                AppUpdater.showBanner(this, "Key copied", AppUpdater.BANNER_SUCCESS);
            }
        });

        btnRecheckSub.setOnClickListener(v -> {
            String k = !lastRejectedKey.isEmpty() ? lastRejectedKey : etLicenseKey.getText().toString().trim();
            if (!k.isEmpty()) {
                etLicenseKey.setText(k);
                submitKey();
            } else {
                autoVerifySession();
            }
        });

        btnSwitchKey.setOnClickListener(v -> {
            AuthManager.logout(this);
            cardExpired.setVisibility(View.GONE);
            cardAuthForm.setVisibility(View.VISIBLE);
            txtAuthError.setVisibility(View.GONE);
        });

        startIntroAnimations();
        AppUpdater.checkForUpdate(this, true);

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
        AppUpdater.showBanner(this, "Telegram: @CryonexPubg", AppUpdater.BANNER_INFO);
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
        if (dotPulseAnim != null) {
            dotPulseAnim.cancel();
            dotPulseAnim = null;
        }
        if (logoPulseAnim != null) {
            logoPulseAnim.cancel();
            logoPulseAnim = null;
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

    private void showBlockedCard(String key, boolean disabled, String msg) {
        lastRejectedKey = key != null ? key : "";
        cardAuthForm.setVisibility(View.GONE);
        cardExpired.setVisibility(View.VISIBLE);
        txtExpiredKey.setText("Key: " + (lastRejectedKey.isEmpty() ? "—" : lastRejectedKey));
        txtExpiredTitle.setText(disabled ? "KEY DISABLED" : "KEY EXPIRED");
        txtExpiredDesc.setText(msg != null && !msg.isEmpty()
                ? msg
                : (disabled
                ? "This key is currently disabled by admin."
                : "This license key has expired. Contact admin on Telegram for a new key."));
    }

    private void openDashboard() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
        finish();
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
                    openDashboard();
                } else if (res.disabled || res.expired) {
                    showBlockedCard(res.licenseKey, res.disabled, res.message);
                } else if (res.message != null && !res.message.isEmpty() && !"No saved session".equals(res.message)) {
                    showError(res.message);
                }
            });
        }).start();
    }

    private void submitKey() {
        String key = etLicenseKey.getText().toString().trim().toUpperCase(Locale.US);
        txtAuthError.setVisibility(View.GONE);
        if (key.length() < 4) {
            showError("Enter a valid license key.");
            return;
        }
        SharedPreferences uiPrefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        if (cbRememberKey != null && cbRememberKey.isChecked()) {
            uiPrefs.edit().putString("rememberedKeyText", key).apply();
        }
        setBusy(true);
        new Thread(() -> {
            AuthManager.AuthResult res = AuthManager.loginWithKey(this, key);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                if (res.ok && AuthManager.isAuthorized()) {
                    AppUpdater.showBanner(this, res.message, AppUpdater.BANNER_SUCCESS);
                    openDashboard();
                } else if (res.disabled || res.expired) {
                    showBlockedCard(res.licenseKey, res.disabled, res.message);
                } else {
                    showError(res.message != null && !res.message.isEmpty() ? res.message : "Invalid license key.");
                }
            });
        }).start();
    }
}
