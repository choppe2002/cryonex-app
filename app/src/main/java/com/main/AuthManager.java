package com.main;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.cryonex.app.BuildConfig;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Cryonex V1.6 Server-Authoritative Auth & Subscription Manager.
 * - All session tokens are HMAC-SHA256 verified inside stripped native C++ (libcryonex.so + sock64)
 * - Uses kernel CLOCK_MONOTONIC deadline so device clock rollback cannot extend subscriptions
 */
public final class AuthManager {
    static {
        try {
            System.loadLibrary("cryonex");
        } catch (UnsatisfiedLinkError ignored) {}
    }

    public static native boolean nativeVerifyToken(String token, String deviceId);
    public static native boolean nativeIsAuthorized();
    public static native void nativeClearAuth();
    public static native String nativeGetAuthUrl();

    private static final String PREFS = "cryonex_auth_session";

    public static volatile String currentEmail = "";
    public static volatile String currentPlan = "";
    public static volatile long currentExpiresAt = 0L;
    public static volatile long currentServerNow = 0L;

    public static final class AuthResult {
        public boolean ok;
        public boolean expired;
        public boolean banned;
        public boolean trialAlreadyUsed;
        public boolean otpRequired;
        public boolean trialActiveHint;
        public String message = "";
        public String email = "";
        public String plan = "";
        public String hintEmail = "";
        public String hintRemaining = "";
        public String hintMessage = "";
        public long expiresAt = 0L;
        public long serverNow = 0L;
    }

    private AuthManager() {}

    public static String getAuthBaseUrl() {
        try {
            String u = nativeGetAuthUrl();
            if (u != null && !u.isEmpty()) return u;
        } catch (Throwable ignored) {}
        return "https://cryonex-auth.go.altare.global";
    }

    public static boolean isAuthorized() {
        try {
            return nativeIsAuthorized();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasSavedSession(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String em = p.getString("email", "");
        String sk = p.getString("sessionKey", "");
        return !em.isEmpty() && !sk.isEmpty();
    }

    public static String getSavedEmail(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("email", "");
    }

    public static void logout(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        currentEmail = "";
        currentPlan = "";
        currentExpiresAt = 0L;
        currentServerNow = 0L;
        try {
            nativeClearAuth();
        } catch (Throwable ignored) {}
    }

    public static void enforceOrStopServices(Context ctx) {
        if (!isAuthorized()) {
            try {
                ctx.stopService(new Intent(ctx, Overlay.class));
                ctx.stopService(new Intent(ctx, FloatLogo.class));
                ctx.stopService(new Intent(ctx, FloatAimbot.class));
            } catch (Throwable ignored) {}
        }
    }

    public static String formatRemainingTime() {
        long rem = currentExpiresAt - currentServerNow;
        if (rem <= 0L) return "Expired";
        long days = rem / 86400L;
        long hrs = (rem % 86400L) / 3600L;
        long mins = (rem % 3600L) / 60L;
        if (days > 0) return days + "d " + hrs + "h left";
        if (hrs > 0) return hrs + "h " + mins + "m left";
        return Math.max(1L, mins) + "m left";
    }

    public static AuthResult login(Context ctx, String email, String password) {
        return performAuthPost(ctx, "/api/login", email, password, null, null, true);
    }

    public static AuthResult register(Context ctx, String email, String password) {
        return register(ctx, email, password, "");
    }

    public static AuthResult register(Context ctx, String email, String password, String otpCode) {
        return performAuthPost(ctx, "/api/register", email, password, null, otpCode, true);
    }

    public static AuthResult sendOtp(Context ctx, String email) {
        return performAuthPost(ctx, "/api/send-otp", email, null, null, null, false);
    }

    public static AuthResult checkDeviceStatus(Context ctx) {
        return performAuthPost(ctx, "/api/device-status", "", null, null, null, false);
    }

    public static AuthResult verifySavedSession(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String email = p.getString("email", "");
        String sessionKey = p.getString("sessionKey", "");
        if (email.isEmpty() || sessionKey.isEmpty()) {
            AuthResult r = new AuthResult();
            r.ok = false;
            r.message = "No saved session";
            return r;
        }
        return performAuthPost(ctx, "/api/verify", email, null, sessionKey, null, true);
    }

    private static AuthResult performAuthPost(Context ctx, String path, String email, String password, String sessionKey, String otpCode, boolean requiresSignedToken) {
        AuthResult res = new AuthResult();
        String normEmail = (email != null) ? email.trim().toLowerCase(Locale.US) : "";
        String deviceId = DeviceIdHelper.getDeviceId(ctx);

        Exception lastErr = null;
        final int maxAttempts = 3;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            HttpURLConnection conn = null;
            try {
                // On retry after a timeout/connect failure, prefer IPv4 to avoid broken 4G+ IPv6 routes
                if (attempt >= 2) {
                    try {
                        System.setProperty("java.net.preferIPv4Stack", "true");
                        System.setProperty("http.keepAlive", "false");
                    } catch (Throwable ignored) {}
                }

                JSONObject body = new JSONObject();
                body.put("email", normEmail);
                body.put("device_id", deviceId);
                body.put("app_version", BuildConfig.RELEASE_TAG);
                if (password != null) body.put("password", password);
                if (sessionKey != null) body.put("session_key", sessionKey);
                if (otpCode != null && !otpCode.isEmpty()) body.put("otp_code", otpCode.trim());

                URL url = new URL(getAuthBaseUrl() + path);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setUseCaches(false);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Connection", "close");
                conn.setRequestProperty("User-Agent", "CryonexApp/" + BuildConfig.VERSION_NAME);

                byte[] payloadBytes = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payloadBytes);
                    os.flush();
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
                StringBuilder raw = new StringBuilder();
                if (is != null) {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) raw.append(line);
                    }
                }

                JSONObject json = raw.length() > 0 ? new JSONObject(raw.toString()) : new JSONObject();
                res.message = json.optString("message", code == 200 ? "OK" : ("Server error (" + code + ")"));
                res.email = json.optString("email", normEmail);
                res.plan = json.optString("plan", "none");
                res.expiresAt = json.optLong("expires_at", 0L);
                res.serverNow = json.optLong("server_now", 0L);
                res.expired = json.optBoolean("expired", false);
                res.banned = json.optBoolean("banned", false);
                res.trialAlreadyUsed = json.optBoolean("trial_blocked", false);
                res.otpRequired = json.optBoolean("otp_required", false);
                res.trialActiveHint = json.optBoolean("trial_active_hint", false);
                res.hintEmail = json.optString("hint_email", "");
                res.hintRemaining = json.optString("hint_remaining", "");
                res.hintMessage = json.optString("hint_message", "");

                if (!requiresSignedToken) {
                    res.ok = json.optBoolean("ok", false);
                    return res;
                }

                String newSessionKey = json.optString("session_key", "");
                if (!newSessionKey.isEmpty() && !res.email.isEmpty()) {
                    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putString("email", res.email)
                            .putString("sessionKey", newSessionKey)
                            .apply();
                }

                boolean serverOk = json.optBoolean("ok", false);
                String signedToken = json.optString("token", "");

                if (serverOk && !signedToken.isEmpty() && nativeVerifyToken(signedToken, deviceId)) {
                    res.ok = true;
                    currentEmail = res.email;
                    currentPlan = res.plan;
                    currentExpiresAt = res.expiresAt;
                    currentServerNow = res.serverNow;
                } else {
                    res.ok = false;
                    try { nativeClearAuth(); } catch (Throwable ignored) {}
                    if (serverOk) {
                        res.message = "Security signature verification failed";
                    }
                }
                return res;
            } catch (IOException ioe) {
                lastErr = ioe;
                if (attempt < maxAttempts) {
                    try { Thread.sleep(650L * attempt); } catch (InterruptedException ignored) {}
                    continue;
                }
            } catch (Exception e) {
                lastErr = e;
                break;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        res.ok = false;
        if (lastErr instanceof SocketTimeoutException) {
            res.message = "Server timed out. Check your internet or switch Wi-Fi / Mobile Data and retry.";
        } else {
            res.message = "Cannot reach auth server (" + (lastErr != null ? lastErr.getClass().getSimpleName() : "NetworkError") + ")";
        }
        return res;
    }
}
