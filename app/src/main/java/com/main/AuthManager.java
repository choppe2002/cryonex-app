package com.main;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.cryonex.app.BuildConfig;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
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
        public String message = "";
        public String email = "";
        public String plan = "";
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
        return performAuthPost(ctx, "/api/login", email, password, null);
    }

    public static AuthResult register(Context ctx, String email, String password) {
        return performAuthPost(ctx, "/api/register", email, password, null);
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
        return performAuthPost(ctx, "/api/verify", email, null, sessionKey);
    }

    private static AuthResult performAuthPost(Context ctx, String path, String email, String password, String sessionKey) {
        AuthResult res = new AuthResult();
        String normEmail = (email != null) ? email.trim().toLowerCase(Locale.US) : "";
        String deviceId = DeviceIdHelper.getDeviceId(ctx);
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            body.put("email", normEmail);
            body.put("device_id", deviceId);
            body.put("app_version", BuildConfig.RELEASE_TAG);
            if (password != null) body.put("password", password);
            if (sessionKey != null) body.put("session_key", sessionKey);

            URL url = new URL(getAuthBaseUrl() + path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("User-Agent", "CryonexApp/" + BuildConfig.VERSION_NAME);

            byte[] payloadBytes = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payloadBytes);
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
        } catch (Exception e) {
            res.ok = false;
            res.message = "Cannot reach auth server (" + e.getClass().getSimpleName() + ")";
        } finally {
            if (conn != null) conn.disconnect();
        }
        return res;
    }
}
