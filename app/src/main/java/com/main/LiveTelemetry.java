package com.main;

import android.content.Context;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lightweight background live telemetry client for Cryonex Admin Command Center.
 * Reports online presence, ROOT / NON-ROOT mode, active game client, IN_MATCH vs LOBBY vs IDLE state,
 * Cryonex Shield counters, and accurate match-played increments every ~20s.
 */
public final class LiveTelemetry {
    private static final long HEARTBEAT_INTERVAL_MS = 20_000L;
    private static final long MATCH_SUSTAIN_MS      = 8_000L;   // 8s sustained >=2 entities = real match
    private static final long MATCH_COOLDOWN_MS     = 90_000L;  // Min 90s between match increments
    private static final long LOBBY_EXIT_GRACE_MS   = 15_000L;  // 15s grace before exiting in_match

    private static final AtomicBoolean started = new AtomicBoolean(false);
    private static final AtomicInteger pendingMatchDelta = new AtomicInteger(0);

    private static volatile Context appCtx = null;
    private static volatile int lastHudStatus = -1;
    private static volatile int lastEntityCount = 0;
    private static volatile long lastHudUpdateMs = 0L;

    private static volatile long matchCandidateSinceMs = 0L;
    private static volatile long lastMatchEntityMs = 0L;
    private static volatile long lastMatchCountedMs = 0L;
    private static volatile boolean inActiveMatch = false;

    private LiveTelemetry() {}

    public static void start(Context ctx) {
        if (ctx == null) return;
        appCtx = ctx.getApplicationContext();
        if (!started.compareAndSet(false, true)) return;

        Thread t = new Thread(() -> {
            // Short initial delay so auth state & config settle
            try { Thread.sleep(1500L); } catch (InterruptedException ignored) {}
            while (started.get()) {
                try {
                    Context c = appCtx;
                    if (c != null && AuthManager.isAuthorized()) {
                        dispatchHeartbeat(c, false);
                    }
                } catch (Throwable ignored) {}
                try {
                    Thread.sleep(HEARTBEAT_INTERVAL_MS);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }, "cx-telemetry");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Zero-allocation per-frame hook invoked from ESPView.DrawHud().
     */
    public static void onHudFrame(int status, int realPlayers, int bots) {
        long now = SystemClock.elapsedRealtime();
        int entities = Math.max(0, realPlayers) + Math.max(0, bots);
        lastHudStatus = status;
        lastEntityCount = entities;
        lastHudUpdateMs = now;

        if (status == 0 && entities >= 2) {
            lastMatchEntityMs = now;
            if (!inActiveMatch) {
                if (matchCandidateSinceMs == 0L) {
                    matchCandidateSinceMs = now;
                } else if (now - matchCandidateSinceMs >= MATCH_SUSTAIN_MS) {
                    inActiveMatch = true;
                    if (lastMatchCountedMs == 0L || (now - lastMatchCountedMs) >= MATCH_COOLDOWN_MS) {
                        lastMatchCountedMs = now;
                        pendingMatchDelta.incrementAndGet();
                    }
                }
            }
        } else {
            matchCandidateSinceMs = 0L;
            if (inActiveMatch && (now - lastMatchEntityMs) >= LOBBY_EXIT_GRACE_MS) {
                inActiveMatch = false;
            }
        }
    }

    public static void onOverlayStopped() {
        inActiveMatch = false;
        matchCandidateSinceMs = 0L;
        lastHudStatus = -1;
        lastEntityCount = 0;
        Context c = appCtx;
        if (c != null) pingNow(c);
    }

    public static void pingNow(Context ctx) {
        if (ctx == null) return;
        appCtx = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                if (AuthManager.isAuthorized()) {
                    dispatchHeartbeat(appCtx, false);
                }
            } catch (Throwable ignored) {}
        }).start();
    }

    public static void sendOfflineAsync(Context ctx) {
        if (ctx == null) return;
        // Snapshot credentials synchronously before AuthManager.logout() clears SharedPreferences
        android.content.SharedPreferences p = ctx.getSharedPreferences("cryonex_auth_v16", Context.MODE_PRIVATE);
        final String email = p.getString("email", AuthManager.currentEmail != null ? AuthManager.currentEmail : "");
        final String sessionKey = p.getString("sessionKey", "");
        final String execMode = (CryonexConfig.execMode == CryonexConfig.MODE_ROOT) ? "ROOT" : "NON-ROOT";
        final String gameClient = CryonexConfig.getGameLabel(CryonexConfig.gameVersion);
        if (email.isEmpty() || sessionKey.isEmpty()) return;
        new Thread(() -> {
            try {
                AuthManager.sendHeartbeatWithCreds(
                        email, sessionKey, execMode, gameClient, "offline", 0, false, 0L, 0);
            } catch (Throwable ignored) {}
        }).start();
    }

    private static String computePlayState() {
        if (!Overlay.isRunning) return "idle";
        long now = SystemClock.elapsedRealtime();
        boolean freshHud = (lastHudUpdateMs > 0L) && ((now - lastHudUpdateMs) <= 8_000L);
        if (!freshHud) return "idle";
        if (inActiveMatch) return "in_match";
        if (lastHudStatus == 0 || lastHudStatus == 3 || lastHudStatus == 4) {
            return "lobby";
        }
        return "idle";
    }

    private static void dispatchHeartbeat(Context ctx, boolean forceOffline) {
        String playState = forceOffline ? "offline" : computePlayState();
        boolean isRoot = (CryonexConfig.execMode == CryonexConfig.MODE_ROOT);
        String execMode = isRoot ? "ROOT" : "NON-ROOT";
        String gameClient = CryonexConfig.getGameLabel(CryonexConfig.gameVersion);
        boolean shieldOn = CryonexConfig.firewallEnabled || CryonexConfig.packetShieldEnabled;

        long l4Blocked = isRoot ? RootIptablesFirewall.blockedPackets.get()
                : CryonexFirewallService.blockedPackets.get();
        PacketShieldStore.LiveStats luaSt = isRoot
                ? RootPacketShield.readLiveStats()
                : PacketShieldStore.readLiveStats(ctx);
        long totalBlocked = l4Blocked + luaSt.blocked;

        int matchDelta = (!forceOffline && pendingMatchDelta.get() > 0) ? 1 : 0;
        boolean ok = AuthManager.sendHeartbeat(
                ctx, execMode, gameClient, playState, matchDelta,
                shieldOn, totalBlocked, inActiveMatch ? lastEntityCount : 0);
        if (ok && matchDelta > 0) {
            pendingMatchDelta.decrementAndGet();
        }
    }
}
