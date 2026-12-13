// CryonexApp/app/src/main/java/com/main/LiveTelemetry.java
package com.main;

import android.content.Context;

/**
 * Telemetry / user watching removed in Cryonex v1.8.5.
 * Kept as an inert no-op stub (stripped by R8 in release builds).
 */
public final class LiveTelemetry {
    private LiveTelemetry() {}
    public static void start(Context ctx) {}
    public static void onHudFrame(int status, int realPlayers, int bots) {}
    public static void onOverlayStopped() {}
    public static void pingNow(Context ctx) {}
    public static void sendOfflineAsync(Context ctx) {}
}
