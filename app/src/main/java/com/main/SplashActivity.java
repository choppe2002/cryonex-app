package com.main;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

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

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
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
        GradientDrawable logoBg = new GradientDrawable();
        logoBg.setColor(Color.parseColor("#FF121520"));
        logoBg.setStroke(dp(2), Color.parseColor("#FF38BDF8"));
        logoBg.setCornerRadius(dp(22));
        logo.setBackground(logoBg);
        logo.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(96), dp(96));
        root.addView(logo, logoLp);

        TextView title = new TextView(this);
        title.setText("CRYONEX V1.4");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26f);
        title.setTypeface(null, Typeface.BOLD);
        title.setLetterSpacing(0.16f);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(18), 0, dp(4));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("PUBG Mobile Global  •  Engine Initializing");
        sub.setTextColor(Color.parseColor("#FF38BDF8"));
        sub.setTextSize(12f);
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);

        statusText = new TextView(this);
        statusText.setText("Checking server status...");
        statusText.setTextColor(Color.parseColor("#FF7D899E"));
        statusText.setTextSize(13f);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(0, dp(24), 0, dp(18));
        root.addView(statusText);

        ProgressBar pb = new ProgressBar(this);
        root.addView(pb);

        Button btnTg = new Button(this);
        btnTg.setText("TELEGRAM  •  @CryonexPubg");
        btnTg.setTextColor(Color.WHITE);
        btnTg.setTextSize(12f);
        btnTg.setTypeface(null, Typeface.BOLD);
        btnTg.setBackgroundResource(R.drawable.btn_telegram);
        LinearLayout.LayoutParams tgLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        tgLp.topMargin = dp(36);
        btnTg.setOnClickListener(v -> openUrl(safeTelegramUrl()));
        root.addView(btnTg, tgLp);

        setContentView(root);

        new Thread(this::checkVersionAndProceed).start();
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
        try {
            String u = daemonBaseURL();
            return (u != null && !u.isEmpty())
                    ? u : "https://github.com/choppe2002/cryonex-app/releases/latest/download/";
        } catch (Throwable t) {
            return "https://github.com/choppe2002/cryonex-app/releases/latest/download/";
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {}
    }

    private void checkVersionAndProceed() {
        String msg = "Ready";
        try {
            String checkUrl = versionCheckURL();
            HttpURLConnection conn = (HttpURLConnection) new URL(checkUrl).openConnection();
            conn.setConnectTimeout(1800);
            conn.setReadTimeout(1800);
            int code = conn.getResponseCode();
            conn.disconnect();
            msg = (code == 200) ? "Online verified" : "Ready (Local mode)";
        } catch (Throwable t) {
            msg = "Ready (Offline mode)";
        }
        final String finalMsg = msg;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            statusText.setText(finalMsg);
            startActivity(new Intent(SplashActivity.this, LoaderActivity.class));
            finish();
        }, 550);
    }
}
