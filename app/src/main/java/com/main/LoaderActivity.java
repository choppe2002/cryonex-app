package com.main;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.cryonex.app.R;

import java.io.File;

public class LoaderActivity extends AppCompatActivity {
    private TextView statusText;
    private ProgressBar progressBar;
    private final Handler ui = new Handler(Looper.getMainLooper());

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.parseColor("#FF0B0D13"));
        root.setPadding(dp(28), dp(28), dp(28), dp(28));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.cx_logo);
        root.addView(logo, new LinearLayout.LayoutParams(dp(72), dp(72)));

        TextView title = new TextView(this);
        title.setText("CRYONEX LOADER");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20f);
        title.setTypeface(null, Typeface.BOLD);
        title.setLetterSpacing(0.14f);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(16), 0, dp(6));
        root.addView(title);

        statusText = new TextView(this);
        statusText.setText("Syncing daemon engine...");
        statusText.setTextColor(Color.parseColor("#FF38BDF8"));
        statusText.setTextSize(13f);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, dp(8), 0, dp(22));
        root.addView(statusText);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setIndeterminate(true);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        root.addView(progressBar, pbLp);

        setContentView(root);

        new Thread(this::prepareDaemonAndLaunch).start();
    }

    private void setStatus(String msg) {
        ui.post(() -> statusText.setText(msg));
    }

    private void prepareDaemonAndLaunch() {
        String assetName = getDaemonNameForAbi();
        String baseUrl = SplashActivity.safeDaemonBaseUrl();
        String remoteUrl = baseUrl + assetName;
        String sourceTag = "Local";

        File localFile = new File(getFilesDir(), assetName);
        boolean ready = false;

        // 1. Try remote GitHub / Server daemon download first (Omega-style remote loader)
        try {
            setStatus("Checking remote daemon (" + assetName + ")...");
            File downloaded = ArchiveExtractor.downloadExecutable(this, remoteUrl, assetName,
                    (pct, dl, total) -> ui.post(() -> {
                        if (pct >= 0) {
                            progressBar.setIndeterminate(false);
                            progressBar.setProgress(pct);
                            statusText.setText("Downloading " + assetName + " (" + pct + "%)...");
                        }
                    }));
            MainActivity.daemonPath = downloaded.getAbsolutePath();
            sourceTag = "Remote (GitHub)";
            ready = true;
        } catch (Exception ignored) {
            // Remote release not uploaded yet or offline -> fall back smoothly
        }

        // 2. Fallback to bundled asset if remote download is unavailable
        if (!ready) {
            try {
                setStatus("Extracting bundled " + assetName + "...");
                File extracted = ArchiveExtractor.extractAssetExecutable(this, assetName, assetName);
                MainActivity.daemonPath = extracted.getAbsolutePath();
                sourceTag = "Bundled";
                ready = true;
            } catch (Exception ignored) {}
        }

        // 3. Fallback to previously downloaded cached daemon
        if (!ready && localFile.exists() && localFile.length() > 1024) {
            //noinspection ResultOfMethodCallIgnored
            localFile.setExecutable(true, false);
            MainActivity.daemonPath = localFile.getAbsolutePath();
            sourceTag = "Cached";
            ready = true;
        }

        getSharedPreferences("cryonex_prefs", MODE_PRIVATE)
                .edit()
                .putString("daemonPath", MainActivity.daemonPath)
                .putString("daemonSource", ready ? sourceTag : "Missing")
                .apply();

        final String finalMsg = ready ? ("Engine ready (" + sourceTag + ")") : "Engine pending download";
        ui.postDelayed(() -> {
            progressBar.setIndeterminate(false);
            progressBar.setProgress(100);
            statusText.setText(finalMsg);
            startActivity(new Intent(LoaderActivity.this, MainActivity.class));
            finish();
        }, 350);
    }
}
