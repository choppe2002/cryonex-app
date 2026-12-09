package com.main;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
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

import com.cryonex.app.BuildConfig;
import com.cryonex.app.R;

import java.io.File;

public class LoaderActivity extends AppCompatActivity {
    private TextView statusText;
    private ProgressBar progressBar;
    private AnimatorSet logoPulseAnim;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled = false;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    public static String getDaemonNameForAbi() {
        String primaryAbi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        if ("arm64-v8a".equals(primaryAbi)) return "sock64";
        if ("x86_64".equals(primaryAbi)) return "sock_x86_64";
        if ("x86".equals(primaryAbi)) return "sock_x86";
        return "sock";
    }

    private Drawable buildAuroraProgressDrawable() {
        float r = dp(8);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(r);
        bg.setColor(Color.parseColor("#FF181D31"));

        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#FF6366F1"), Color.parseColor("#FF8B5CF6"), Color.parseColor("#FFA855F7")});
        fill.setCornerRadius(r);
        ClipDrawable clip = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);

        LayerDrawable ld = new LayerDrawable(new Drawable[]{bg, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        return ld;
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

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackgroundResource(R.drawable.card_dark);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            card.setElevation(dp(12));
        }
        card.setPadding(dp(24), dp(28), dp(24), dp(26));

        // Glowing Circular Hero Logo (identical to Splash, Login & Main)
        FrameLayout logoHalo = new FrameLayout(this);
        logoHalo.setBackgroundResource(R.drawable.logo_glow_circle);
        int haloPad = dp(13);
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
        card.addView(logoHalo, new LinearLayout.LayoutParams(dp(84), dp(84)));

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
        title.setTextSize(21f);
        title.setTypeface(null, Typeface.BOLD);
        title.setLetterSpacing(0.14f);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(16), 0, dp(4));
        card.addView(title);

        statusText = new TextView(this);
        statusText.setText("Preparing native engine...");
        statusText.setTextColor(Color.parseColor("#FFA78BFA"));
        statusText.setTextSize(12.5f);
        statusText.setTypeface(null, Typeface.BOLD);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, dp(6), 0, dp(20));
        card.addView(statusText);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setIndeterminate(true);
        progressBar.setProgressDrawable(buildAuroraProgressDrawable());
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        card.addView(progressBar, pbLp);

        centerWrap.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        outer.addView(centerWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(outer);
        new Thread(this::prepareDaemonAndLaunch).start();
    }

    @Override
    protected void onDestroy() {
        cancelled = true;
        if (logoPulseAnim != null) {
            try { logoPulseAnim.cancel(); } catch (Throwable ignored) {}
        }
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void setStatus(String msg) {
        ui.post(() -> {
            if (!cancelled && !isFinishing() && !isDestroyed()) {
                statusText.setText(msg);
            }
        });
    }

    private void prepareDaemonAndLaunch() {
        String assetName = getDaemonNameForAbi();
        String tag = BuildConfig.RELEASE_TAG;
        String buildStamp = tag + "_b" + BuildConfig.VERSION_CODE;
        String baseUrl = SplashActivity.safeDaemonBaseUrl();
        String remoteUrl = baseUrl + assetName;
        String sourceTag = "Not Synced";

        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);
        File localFile = new File(getFilesDir(), assetName);
        boolean ready = false;

        try {
            setStatus("Downloading " + assetName + " (" + tag + ")...");
            File downloaded = ArchiveExtractor.downloadExecutable(this, remoteUrl, assetName,
                    (pct, dl, total) -> ui.post(() -> {
                        if (cancelled || isFinishing() || isDestroyed()) return;
                        if (pct >= 0) {
                            progressBar.setIndeterminate(false);
                            progressBar.setProgress(pct);
                            statusText.setText("Downloading " + assetName + " (" + pct + "%)...");
                        }
                    }));
            MainActivity.daemonPath = downloaded.getAbsolutePath();
            sourceTag = "Remote (" + tag + ")";
            ready = true;
            prefs.edit().putString("daemonVersion", buildStamp).apply();
        } catch (Exception ignored) {}

        String cachedVer = prefs.getString("daemonVersion", "");
        if (!ready && buildStamp.equals(cachedVer) && localFile.exists() && localFile.length() > 1024) {
            //noinspection ResultOfMethodCallIgnored
            localFile.setExecutable(true, false);
            MainActivity.daemonPath = localFile.getAbsolutePath();
            sourceTag = "Remote (" + tag + ")";
            ready = true;
        }

        prefs.edit()
                .putString("daemonPath", ready ? MainActivity.daemonPath : "")
                .putString("daemonSource", ready ? sourceTag : "Not Synced")
                .apply();

        final String finalMsg = ready ? ("Engine synced (" + tag + ")") : "Sync required — tap Sync Engine after login";
        ui.postDelayed(() -> {
            if (cancelled || isFinishing() || isDestroyed()) return;
            progressBar.setIndeterminate(false);
            progressBar.setProgress(100);
            statusText.setText(finalMsg);
            startActivity(new Intent(LoaderActivity.this, LoginActivity.class));
            finish();
        }, 300);
    }
}
