package com.main;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;

import com.cryonex.app.BuildConfig;
import com.cryonex.app.R;

import java.net.HttpURLConnection;
import java.net.URL;

public class SplashActivity extends AppCompatActivity {
    public static final String TELEGRAM_URL = "https://t.me/CryonexPubg";

    static {
        try {
            System.loadLibrary("cryonex");
        } catch (UnsatisfiedLinkError ignored) {}
    }

    public static native String versionCheckURL();
    public static native String downloadlink();
    public static native String daemonBaseURL();
    public static native String telegram();
    public static native String website();

    private TextView statusText;
    private AnimatorSet logoPulseAnim;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled = false;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout outer = new FrameLayout(this);
        outer.setBackgroundResource(R.drawable.bg_aurora_dark);

        AuroraBackgroundView aurora = new AuroraBackgroundView(this);
        outer.addView(aurora, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout centerWrap = new LinearLayout(this);
        centerWrap.setOrientation(LinearLayout.VERTICAL);
        centerWrap.setGravity(Gravity.CENTER);
        centerWrap.setPadding(dp(22), dp(28), dp(22), dp(28));

        // Aurora Glass Hero Card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackgroundResource(R.drawable.card_dark);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            card.setElevation(dp(12));
        }
        card.setPadding(dp(24), dp(28), dp(24), dp(24));

        // Glowing Circular Hero Logo (identical to Login & Main)
        FrameLayout logoHalo = new FrameLayout(this);
        logoHalo.setBackgroundResource(R.drawable.logo_glow_circle);
        int haloPad = dp(14);
        logoHalo.setPadding(haloPad, haloPad, haloPad, haloPad);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.cx_logo);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            logo.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            logo.setClipToOutline(true);
        }
        logoHalo.addView(logo, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        card.addView(logoHalo, new LinearLayout.LayoutParams(dp(92), dp(92)));

        ObjectAnimator px = ObjectAnimator.ofFloat(logoHalo, "scaleX", 1f, 1.06f);
        ObjectAnimator py = ObjectAnimator.ofFloat(logoHalo, "scaleY", 1f, 1.06f);
        px.setDuration(1400L);
        py.setDuration(1400L);
        px.setRepeatCount(ValueAnimator.INFINITE);
        py.setRepeatCount(ValueAnimator.INFINITE);
        px.setRepeatMode(ValueAnimator.REVERSE);
        py.setRepeatMode(ValueAnimator.REVERSE);
        logoPulseAnim = new AnimatorSet();
        logoPulseAnim.setInterpolator(new AccelerateDecelerateInterpolator());
        logoPulseAnim.playTogether(px, py);
        logoPulseAnim.start();

        TextView title = new TextView(this);
        title.setText("CRYONEX V" + BuildConfig.VERSION_NAME);
        title.setTextColor(Color.parseColor("#FFF8FAFC"));
        title.setTextSize(23f);
        title.setTypeface(null, Typeface.BOLD);
        title.setLetterSpacing(0.14f);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(16), 0, dp(4));
        card.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Aurora Engine  •  External Root Suite");
        sub.setTextColor(Color.parseColor("#FFA78BFA"));
        sub.setTextSize(12f);
        sub.setGravity(Gravity.CENTER);
        card.addView(sub);

        statusText = new TextView(this);
        statusText.setText("● Initializing runtime...");
        statusText.setTextColor(Color.parseColor("#FFCBD5E1"));
        statusText.setTextSize(11.5f);
        statusText.setTypeface(null, Typeface.BOLD);
        statusText.setGravity(Gravity.CENTER);
        statusText.setBackgroundResource(R.drawable.badge_pill);
        statusText.setPadding(dp(14), dp(6), dp(14), dp(6));
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(18);
        card.addView(statusText, stLp);

        ProgressBar pb = new ProgressBar(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            pb.setIndeterminateTintList(ColorStateList.valueOf(Color.parseColor("#FF8B5CF6")));
        }
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        pbLp.topMargin = dp(18);
        card.addView(pb, pbLp);

        AppCompatButton btnTg = new AppCompatButton(this);
        btnTg.setText("JOIN TELEGRAM CHANNEL");
        btnTg.setTextColor(Color.parseColor("#FFF8FAFC"));
        btnTg.setTextSize(12f);
        btnTg.setTypeface(null, Typeface.BOLD);
        btnTg.setBackgroundResource(R.drawable.btn_telegram_glass);
        btnTg.setAllCaps(true);
        LinearLayout.LayoutParams tgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        tgLp.topMargin = dp(24);
        btnTg.setOnClickListener(v -> openUrl(safeTelegramUrl()));
        card.addView(btnTg, tgLp);

        centerWrap.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(centerWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(outer);
        new Thread(this::checkVersionAndProceed).start();
    }

    @Override
    protected void onDestroy() {
        cancelled = true;
        if (logoPulseAnim != null) {
            try { logoPulseAnim.cancel(); } catch (Throwable ignored) {}
        }
        uiHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    public static String safeTelegramUrl() {
        try {
            String u = telegram();
            return (u != null && !u.isEmpty()) ? u : TELEGRAM_URL;
        } catch (Throwable t) {
            return TELEGRAM_URL;
        }
    }

    public static String safeDaemonBaseUrl() {
        String pinnedFallback = "https://github.com/choppe2002/cryonex-app/releases/download/"
                + BuildConfig.RELEASE_TAG + "/";
        try {
            String u = daemonBaseURL();
            return (u != null && !u.isEmpty()) ? u : pinnedFallback;
        } catch (Throwable t) {
            return pinnedFallback;
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {}
    }

    private void checkVersionAndProceed() {
        String msg = "● Ready";
        try {
            String checkUrl = versionCheckURL();
            HttpURLConnection conn = (HttpURLConnection) new URL(checkUrl).openConnection();
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(1500);
            int code = conn.getResponseCode();
            conn.disconnect();
            msg = (code == 200) ? "● Online verified" : "● Ready (Local mode)";
        } catch (Throwable t) {
            msg = "● Ready (Offline mode)";
        }
        final String finalMsg = msg;
        uiHandler.postDelayed(() -> {
            if (cancelled || isFinishing() || isDestroyed()) return;
            statusText.setText(finalMsg);
            statusText.setTextColor(Color.parseColor("#FF4ADE80"));
            startActivity(new Intent(SplashActivity.this, LoaderActivity.class));
            finish();
        }, 450);
    }
}
