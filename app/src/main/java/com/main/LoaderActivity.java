package com.main;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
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
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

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
        return "libsock.so";
    }

    /**
     * Resolves the APK-bundled Cryonex daemon (`libsock.so`).
     * 1) Fast path: `applicationInfo.nativeLibraryDir/libsock.so` (extracted on install with useLegacyPackaging=true).
     * 2) Fallback: extracts `lib/<abi>/libsock.so` from the installed APK zip into `filesDir/sock`.
     */
    public static File resolveBundledDaemon(Context ctx) {
        if (ctx == null) return null;
        ApplicationInfo ai = ctx.getApplicationInfo();
        if (ai != null && ai.nativeLibraryDir != null) {
            File nativeLib = new File(ai.nativeLibraryDir, "libsock.so");
            if (nativeLib.exists() && nativeLib.length() > 1024) {
                return nativeLib;
            }
        }
        File outFile = new File(ctx.getFilesDir(), "sock");
        SharedPreferences prefs = ctx.getSharedPreferences("cryonex_prefs", Context.MODE_PRIVATE);
        String expectedStamp = "bundled_b" + BuildConfig.VERSION_CODE;
        if (expectedStamp.equals(prefs.getString("daemonVersion", ""))
                && outFile.exists() && outFile.length() > 1024) {
            //noinspection ResultOfMethodCallIgnored
            outFile.setExecutable(true, false);
            return outFile;
        }
        if (ai == null || ai.sourceDir == null) return null;
        String[] abis = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
                ? Build.SUPPORTED_ABIS : new String[]{"arm64-v8a", "armeabi-v7a", "x86_64", "x86"};
        File tmpFile = new File(ctx.getFilesDir(), "sock.tmp");
        try (ZipFile zf = new ZipFile(ai.sourceDir)) {
            ZipEntry entry = null;
            for (String abi : abis) {
                entry = zf.getEntry("lib/" + abi + "/libsock.so");
                if (entry != null) break;
            }
            if (entry == null) return null;
            byte[] magic = new byte[4];
            int magicGot = 0;
            try (InputStream in = zf.getInputStream(entry);
                 FileOutputStream fos = new FileOutputStream(tmpFile)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (magicGot < 4) {
                        int copy = Math.min(4 - magicGot, n);
                        System.arraycopy(buf, 0, magic, magicGot, copy);
                        magicGot += copy;
                    }
                    fos.write(buf, 0, n);
                }
            }
            if (magicGot < 4 || magic[0] != 0x7F || magic[1] != 'E' || magic[2] != 'L' || magic[3] != 'F') {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
                return null;
            }
            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }
            if (!tmpFile.renameTo(outFile)) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
                return null;
            }
            //noinspection ResultOfMethodCallIgnored
            outFile.setExecutable(true, false);
            prefs.edit().putString("daemonVersion", expectedStamp).apply();
            return outFile;
        } catch (Throwable ignored) {
            if (tmpFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
            }
            return null;
        }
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
        statusText.setText("Preparing Engine...");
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
        String buildStamp = "bundled_b" + BuildConfig.VERSION_CODE;
        SharedPreferences prefs = getSharedPreferences("cryonex_prefs", MODE_PRIVATE);

        setStatus("Preparing Bundled Engine...");
        File bundled = resolveBundledDaemon(this);
        boolean ready = (bundled != null && bundled.exists() && bundled.length() > 1024);
        String sourceTag = ready ? ("Bundled (v" + BuildConfig.VERSION_NAME + ")") : "Missing";
        if (ready) {
            MainActivity.daemonPath = bundled.getAbsolutePath();
        }

        // Remove any legacy remotely-downloaded daemon files left over from older versions
        String[] legacyNames = { "sock64", "sock_x86_64", "sock_x86" };
        for (String legacy : legacyNames) {
            File lf = new File(getFilesDir(), legacy);
            if (lf.exists()) {
                //noinspection ResultOfMethodCallIgnored
                lf.delete();
            }
        }

        prefs.edit()
                .putString("daemonPath", ready ? MainActivity.daemonPath : "")
                .putString("daemonVersion", ready ? buildStamp : "")
                .putString("daemonSource", sourceTag)
                .apply();

        final String finalMsg = ready ? "Engine ready (Bundled)" : "Engine binary missing";
        ui.postDelayed(() -> {
            if (cancelled || isFinishing() || isDestroyed()) return;
            progressBar.setIndeterminate(false);
            progressBar.setProgress(100);
            statusText.setText(finalMsg);
            startActivity(new Intent(LoaderActivity.this, LoginActivity.class));
            finish();
        }, 250);
    }
}
