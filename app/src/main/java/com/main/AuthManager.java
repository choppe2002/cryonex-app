package com.main;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

import com.cryonex.app.BuildConfig;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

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
    private static final String CFG_PREFS = "cryonex_app_config";

    public static volatile String currentEmail = "";
    public static volatile String currentPlan = "";
    public static volatile long currentExpiresAt = 0L;
    public static volatile long currentServerNow = 0L;

    public static final class AppConfig {
        public volatile boolean modeRoot = true;
        public volatile boolean modeNonRoot = true;
        public volatile boolean arch64 = true;
        public volatile boolean arch32 = false;
        public volatile boolean gameGlobal = true;
        public volatile boolean gameFlash = true;
        public volatile boolean gameKr = true;
        public volatile boolean gameBgmi = true;
        public volatile boolean gameVn = true;
        public volatile boolean gameTw = true;
        public volatile boolean syncedFromServer = false;

        public boolean isGameUnlocked(int gameId) {
            switch (gameId) {
                case CryonexConfig.GAME_GLOBAL: return gameGlobal;
                case CryonexConfig.GAME_FLASH:  return gameFlash;
                case CryonexConfig.GAME_KR:     return gameKr;
                case CryonexConfig.GAME_BGMI:   return gameBgmi;
                case CryonexConfig.GAME_VN:     return gameVn;
                case CryonexConfig.GAME_TW:     return gameTw;
                default: return false;
            }
        }
    }

    public static final AppConfig appConfig = new AppConfig();

    public static void loadCachedAppConfig(Context ctx) {
        if (ctx == null) return;
        SharedPreferences p = ctx.getSharedPreferences(CFG_PREFS, Context.MODE_PRIVATE);
        appConfig.modeRoot = p.getBoolean("mode_root", true);
        appConfig.modeNonRoot = p.getBoolean("mode_nonroot", true);
        appConfig.arch64 = p.getBoolean("arch_64", true);
        appConfig.arch32 = p.getBoolean("arch_32", false);
        appConfig.gameGlobal = p.getBoolean("game_global", true);
        appConfig.gameFlash = p.getBoolean("game_flash", true);
        appConfig.gameKr = p.getBoolean("game_kr", true);
        appConfig.gameBgmi = p.getBoolean("game_bgmi", true);
        appConfig.gameVn = p.getBoolean("game_vn", true);
        appConfig.gameTw = p.getBoolean("game_tw", true);
    }

    public static void applyAppConfigJson(Context ctx, JSONObject cfg) {
        if (cfg == null) return;
        appConfig.modeRoot = cfg.optBoolean("mode_root", appConfig.modeRoot);
        appConfig.modeNonRoot = cfg.optBoolean("mode_nonroot", appConfig.modeNonRoot);
        appConfig.arch64 = cfg.optBoolean("arch_64", appConfig.arch64);
        appConfig.arch32 = cfg.optBoolean("arch_32", appConfig.arch32);
        appConfig.gameGlobal = cfg.optBoolean("game_global", appConfig.gameGlobal);
        appConfig.gameFlash = cfg.optBoolean("game_flash", appConfig.gameFlash);
        appConfig.gameKr = cfg.optBoolean("game_kr", appConfig.gameKr);
        appConfig.gameBgmi = cfg.optBoolean("game_bgmi", appConfig.gameBgmi);
        appConfig.gameVn = cfg.optBoolean("game_vn", appConfig.gameVn);
        appConfig.gameTw = cfg.optBoolean("game_tw", appConfig.gameTw);
        appConfig.syncedFromServer = true;
        if (ctx != null) {
            ctx.getSharedPreferences(CFG_PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean("mode_root", appConfig.modeRoot)
                    .putBoolean("mode_nonroot", appConfig.modeNonRoot)
                    .putBoolean("arch_64", appConfig.arch64)
                    .putBoolean("arch_32", appConfig.arch32)
                    .putBoolean("game_global", appConfig.gameGlobal)
                    .putBoolean("game_flash", appConfig.gameFlash)
                    .putBoolean("game_kr", appConfig.gameKr)
                    .putBoolean("game_bgmi", appConfig.gameBgmi)
                    .putBoolean("game_vn", appConfig.gameVn)
                    .putBoolean("game_tw", appConfig.gameTw)
                    .apply();
        }
    }

    public static boolean fetchAppConfig(Context ctx) {
        loadCachedAppConfig(ctx);
        URL origUrl;
        List<String> ipv4List = Collections.emptyList();
        try {
            origUrl = new URL(getAuthBaseUrl() + "/api/app-config");
            if ("https".equalsIgnoreCase(origUrl.getProtocol())) {
                ipv4List = resolveIpv4Addresses(origUrl.getHost());
            }
        } catch (Exception e) {
            return false;
        }
        for (int attempt = 1; attempt <= 3; attempt++) {
            HttpURLConnection conn = null;
            try {
                conn = openAuthConnection(origUrl, ipv4List, attempt);
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(attempt == 1 ? 6000 : 10000);
                conn.setReadTimeout(attempt == 1 ? 8000 : 12000);
                conn.setUseCaches(false);
                conn.setRequestProperty("Connection", "close");
                conn.setRequestProperty("User-Agent", "CryonexApp/" + BuildConfig.VERSION_NAME);
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    StringBuilder raw = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) raw.append(line);
                    }
                    JSONObject json = new JSONObject(raw.toString());
                    JSONObject cfg = json.optJSONObject("config");
                    JSONObject shieldRules = json.optJSONObject("shield_rules");
                    boolean anyApplied = false;
                    if (cfg != null) {
                        applyAppConfigJson(ctx, cfg);
                        anyApplied = true;
                    }
                    if (shieldRules != null) {
                        if (ShieldRulesStore.applyRemoteShieldRules(ctx, shieldRules)) {
                            anyApplied = true;
                        }
                    }
                    if (anyApplied) {
                        return true;
                    }
                }
            } catch (IOException ignored) {
                if (attempt < 3) {
                    try { Thread.sleep(450L * attempt); } catch (InterruptedException ignored2) {}
                }
            } catch (Exception ignored) {
                break;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return false;
    }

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
        return "";
    }

    public static boolean isAuthorized() {
        try {
            return nativeIsAuthorized();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Restores native cryptographic session authorization from the last server-signed token
     * after an OS low-memory process restart (START_STICKY), without weakening expiry or device checks.
     */
    public static boolean restoreAuthIfNeeded(Context ctx) {
        if (isAuthorized()) return true;
        if (ctx == null) return false;
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String tok = p.getString("signedToken", "");
            long savedMono = p.getLong("tokenSavedMonoSec", 0L);
            long deadlineMono = p.getLong("tokenMonoDeadlineSec", 0L);
            long nowMono = SystemClock.elapsedRealtime() / 1000L;
            if (tok.isEmpty() || deadlineMono <= 0L || nowMono < savedMono || nowMono >= deadlineMono) {
                return false;
            }
            String deviceId = DeviceIdHelper.getDeviceId(ctx);
            if (deviceId == null || deviceId.length() < 8) return false;
            if (nativeVerifyToken(tok, deviceId)) {
                currentEmail = p.getString("email", "");
                currentPlan = p.getString("plan", "");
                currentExpiresAt = p.getLong("expiresAt", 0L);
                currentServerNow = p.getLong("serverNow", 0L);
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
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
                ctx.getSharedPreferences("cryonex_prefs", Context.MODE_PRIVATE)
                        .edit().putBoolean("overlayShouldRun", false).apply();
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

    public static AuthResult submitOffsetsToGitHub(Context ctx, String pkg, String gameVer, String abi,
                                                   String gEngine, String gObjects, String gNames,
                                                   String luaRvas, String rawReport) {
        AuthResult res = new AuthResult();
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String email = p.getString("email", currentEmail != null ? currentEmail : "");
        String sessionKey = p.getString("sessionKey", "");
        String deviceId = DeviceIdHelper.getDeviceId(ctx);
        if (email.isEmpty() || sessionKey.isEmpty()) {
            res.ok = false;
            res.message = "Active login session required.";
            return res;
        }

        List<String> ipv4List = Collections.emptyList();
        URL origUrl;
        try {
            origUrl = new URL(getAuthBaseUrl() + "/api/submit-offsets");
            if ("https".equalsIgnoreCase(origUrl.getProtocol())) {
                ipv4List = resolveIpv4Addresses(origUrl.getHost());
            }
        } catch (Exception e) {
            res.ok = false;
            res.message = "Invalid auth URL";
            return res;
        }

        Exception lastErr = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            HttpURLConnection conn = null;
            try {
                JSONObject body = new JSONObject();
                body.put("email", email.trim().toLowerCase(Locale.US));
                body.put("session_key", sessionKey);
                body.put("device_id", deviceId);
                body.put("package_name", pkg != null ? pkg : "");
                body.put("game_version", gameVer != null ? gameVer : "");
                body.put("abi", abi != null ? abi : "");
                body.put("gengine", gEngine != null ? gEngine : "");
                body.put("gobjects", gObjects != null ? gObjects : "");
                body.put("gnames", gNames != null ? gNames : "");
                body.put("lua_rvas", luaRvas != null ? luaRvas : "");
                body.put("raw_report", rawReport != null ? rawReport : "");

                conn = openAuthConnection(origUrl, ipv4List, attempt);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(attempt == 1 ? 8000 : 12000);
                conn.setReadTimeout(attempt == 1 ? 15000 : 20000);
                conn.setUseCaches(false);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Connection", "close");
                conn.setRequestProperty("User-Agent", "CryonexApp/" + BuildConfig.VERSION_NAME);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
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
                res.ok = json.optBoolean("ok", false);
                res.message = json.optString("message", res.ok ? "Uploaded to GitHub!" : ("HTTP " + code));
                return res;
            } catch (IOException ioe) {
                lastErr = ioe;
                if (attempt < 3) {
                    try { Thread.sleep(600L * attempt); } catch (InterruptedException ignored) {}
                }
            } catch (Exception e) {
                lastErr = e;
                break;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        res.ok = false;
        res.message = "Upload failed (" + (lastErr != null ? lastErr.getClass().getSimpleName() : "NetworkError") + ")";
        return res;
    }

    public static boolean sendHeartbeat(Context ctx, String execMode, String gameClient, String playState,
                                        int matchDelta, boolean shieldActive, long shieldBlocked, int livePlayers) {
        if (ctx == null) return false;
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String email = p.getString("email", currentEmail != null ? currentEmail : "");
        String sessionKey = p.getString("sessionKey", "");
        return sendHeartbeatWithCreds(email, sessionKey, execMode, gameClient, playState, matchDelta, shieldActive, shieldBlocked, livePlayers);
    }

    public static boolean sendHeartbeatWithCreds(String email, String sessionKey, String execMode, String gameClient,
                                                 String playState, int matchDelta, boolean shieldActive,
                                                 long shieldBlocked, int livePlayers) {
        if (email == null || email.isEmpty() || sessionKey == null || sessionKey.isEmpty()) return false;

        List<String> ipv4List = Collections.emptyList();
        URL origUrl;
        try {
            origUrl = new URL(getAuthBaseUrl() + "/api/heartbeat");
            if ("https".equalsIgnoreCase(origUrl.getProtocol())) {
                ipv4List = resolveIpv4Addresses(origUrl.getHost());
            }
        } catch (Exception e) {
            return false;
        }

        for (int attempt = 1; attempt <= 2; attempt++) {
            HttpURLConnection conn = null;
            try {
                JSONObject body = new JSONObject();
                body.put("email", email.trim().toLowerCase(Locale.US));
                body.put("session_key", sessionKey);
                body.put("app_version", "v" + BuildConfig.VERSION_NAME);
                body.put("exec_mode", execMode != null ? execMode : "");
                body.put("game_client", gameClient != null ? gameClient : "");
                body.put("play_state", playState != null ? playState : "idle");
                body.put("match_delta", matchDelta);
                body.put("shield_active", shieldActive);
                body.put("shield_blocked", shieldBlocked);
                body.put("live_players", livePlayers);

                conn = openAuthConnection(origUrl, ipv4List, attempt);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(8000);
                conn.setUseCaches(false);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setRequestProperty("Connection", "close");
                conn.setRequestProperty("User-Agent", "CryonexApp/" + BuildConfig.VERSION_NAME);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }

                int code = conn.getResponseCode();
                return code >= 200 && code < 300;
            } catch (Exception ignored) {
                if (attempt < 2) {
                    try { Thread.sleep(350L); } catch (InterruptedException ignored2) {}
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return false;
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

    /**
     * Custom SSLSocketFactory that preserves TLS SNI (Server Name Indication) when connecting
     * directly to a resolved IPv4 address on 4G+ carriers where IPv6 routes time out.
     */
    private static final class SniSslSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        private final String sniHost;

        SniSslSocketFactory(SSLSocketFactory delegate, String sniHost) {
            this.delegate = delegate;
            this.sniHost = sniHost;
        }

        private Socket configureSni(Socket s) {
            if (s instanceof SSLSocket && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    SSLSocket ssl = (SSLSocket) s;
                    SSLParameters params = ssl.getSSLParameters();
                    params.setServerNames(Collections.singletonList(new SNIHostName(sniHost)));
                    ssl.setSSLParameters(params);
                } catch (Throwable ignored) {}
            }
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return configureSni(delegate.createSocket(s, sniHost, port, autoClose));
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            return configureSni(delegate.createSocket(sniHost, port));
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return configureSni(delegate.createSocket(sniHost, port, localHost, localPort));
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            return configureSni(delegate.createSocket(host, port));
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return configureSni(delegate.createSocket(address, port, localAddress, localPort));
        }
    }

    private static List<String> resolveIpv4Addresses(String host) {
        List<String> out = new ArrayList<>();
        try {
            InetAddress[] all = InetAddress.getAllByName(host);
            for (InetAddress addr : all) {
                if (addr instanceof Inet4Address) {
                    String ip = addr.getHostAddress();
                    if (ip != null && !ip.isEmpty() && !out.contains(ip)) {
                        out.add(ip);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static HttpURLConnection openAuthConnection(URL origUrl, List<String> ipv4List, int attempt) throws IOException {
        boolean isHttps = "https".equalsIgnoreCase(origUrl.getProtocol());
        String origHost = origUrl.getHost();
        int port = origUrl.getPort();

        // Attempt 1 & 3: Direct IPv4 + TLS SNI (bypasses broken 4G+ mobile IPv6 routes!)
        // Attempt 2: Standard Android dual-stack (supports IPv6-only / NAT64 networks)
        if (isHttps && (attempt == 1 || attempt == 3) && !ipv4List.isEmpty()) {
            String ip = ipv4List.get((attempt == 3 && ipv4List.size() > 1) ? 1 : 0);
            String file = origUrl.getFile();
            URL ipUrl = (port > 0)
                    ? new URL("https", ip, port, file)
                    : new URL("https", ip, file);
            HttpsURLConnection https = (HttpsURLConnection) ipUrl.openConnection();
            https.setSSLSocketFactory(new SniSslSocketFactory(HttpsURLConnection.getDefaultSSLSocketFactory(), origHost));
            https.setHostnameVerifier((hostname, session) -> {
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(origHost, session)) return false;
                try {
                    java.security.cert.Certificate[] certs = session.getPeerCertificates();
                    if (certs == null || certs.length == 0) return false;
                    if (certs[0] instanceof java.security.cert.X509Certificate) {
                        ((java.security.cert.X509Certificate) certs[0]).checkValidity();
                    }
                    return true;
                } catch (Throwable t) {
                    return false;
                }
            });
            https.setRequestProperty("Host", origHost);
            return https;
        }

        return (HttpURLConnection) origUrl.openConnection();
    }

    private static AuthResult performAuthPost(Context ctx, String path, String email, String password, String sessionKey, String otpCode, boolean requiresSignedToken) {
        AuthResult res = new AuthResult();
        String normEmail = (email != null) ? email.trim().toLowerCase(Locale.US) : "";
        String deviceId = DeviceIdHelper.getDeviceId(ctx);
        String legacyDeviceId = DeviceIdHelper.getLegacyDeviceId(ctx);

        Exception lastErr = null;
        final int maxAttempts = 3;
        List<String> ipv4List = Collections.emptyList();
        URL origUrl;
        try {
            origUrl = new URL(getAuthBaseUrl() + path);
            if ("https".equalsIgnoreCase(origUrl.getProtocol())) {
                ipv4List = resolveIpv4Addresses(origUrl.getHost());
            }
        } catch (Exception e) {
            res.ok = false;
            res.message = "Invalid auth URL";
            return res;
        }

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            HttpURLConnection conn = null;
            try {
                JSONObject body = new JSONObject();
                body.put("email", normEmail);
                body.put("device_id", deviceId);
                if (legacyDeviceId != null && !legacyDeviceId.isEmpty() && !legacyDeviceId.equals(deviceId)) {
                    body.put("legacy_device_id", legacyDeviceId);
                }
                body.put("app_version", "v" + BuildConfig.VERSION_NAME);
                body.put("token_alg", "ed25519");
                if (password != null) body.put("password", password);
                if (sessionKey != null) body.put("session_key", sessionKey);
                if (otpCode != null && !otpCode.isEmpty()) body.put("otp_code", otpCode.trim());

                conn = openAuthConnection(origUrl, ipv4List, attempt);
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(attempt == 1 ? 8000 : 12000);
                conn.setReadTimeout(attempt == 1 ? 12000 : 18000);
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
                JSONObject embeddedCfg = json.optJSONObject("app_config");
                if (embeddedCfg != null) {
                    applyAppConfigJson(ctx, embeddedCfg);
                }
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
                    long nowMono = SystemClock.elapsedRealtime() / 1000L;
                    long remSec = Math.max(0L, res.expiresAt - res.serverNow);
                    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putString("signedToken", signedToken)
                            .putString("plan", res.plan != null ? res.plan : "")
                            .putLong("expiresAt", res.expiresAt)
                            .putLong("serverNow", res.serverNow)
                            .putLong("tokenSavedMonoSec", nowMono)
                            .putLong("tokenMonoDeadlineSec", nowMono + remSec)
                            .apply();
                } else {
                    res.ok = false;
                    boolean explicitAuthReject = (code == 401 || code == 403 || res.banned || res.expired || serverOk);
                    if (explicitAuthReject) {
                        try { nativeClearAuth(); } catch (Throwable ignored) {}
                        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                                .remove("signedToken")
                                .remove("tokenMonoDeadlineSec")
                                .apply();
                    }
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
