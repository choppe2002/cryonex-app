package com.main;

import android.content.Context;
import android.media.MediaDrm;
import android.os.Build;
import android.provider.Settings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

/**
 * Persistent hardware & build-bound Device ID generator.
 * - Uses permanent Cryonex signing key + Build Number (DISPLAY) + Build Fingerprint + Widevine DRM + SSAID
 * - Stays 100% identical across uninstalls, reinstalls, and future Cryonex APK updates on the same device
 * - Remains unique per physical device even across identical phone models
 */
public final class DeviceIdHelper {
    private static final UUID WIDEVINE_UUID = new UUID(0xEDEF8BA979D64ACEL, 0xA3C827DCD51D21EDL);
    private static volatile String cachedId = null;

    private DeviceIdHelper() {}

    public static String getDeviceId(Context ctx) {
        if (cachedId != null && !cachedId.isEmpty()) return cachedId;
        StringBuilder raw = new StringBuilder(256);

        // 1. Device Build Number & ROM/Hardware Identity (independent of app install)
        raw.append("bld:")
           .append(safe(Build.DISPLAY)).append('|')
           .append(safe(Build.ID)).append('|')
           .append(safe(Build.FINGERPRINT)).append('|')
           .append(safe(Build.BOARD)).append('/')
           .append(safe(Build.BRAND)).append('/')
           .append(safe(Build.DEVICE)).append('/')
           .append(safe(Build.HARDWARE)).append('/')
           .append(safe(Build.MANUFACTURER)).append('/')
           .append(safe(Build.MODEL)).append('|');

        // 2. Hardware-backed Widevine DRM Unique ID (stable with fixed Cryonex signing key)
        String drmHex = readWidevineId();
        if (drmHex != null && !drmHex.isEmpty()) {
            raw.append("drm:").append(drmHex).append('|');
        }

        // 3. Android SSAID (stable across uninstall/reinstall/updates with fixed Cryonex signing key)
        try {
            String androidId = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (androidId != null && !androidId.isEmpty() && !"9774d56d682e549c".equals(androidId)) {
                raw.append("aid:").append(androidId);
            }
        } catch (Throwable ignored) {}

        String hashed = sha256Hex(raw.toString());
        cachedId = (hashed.length() >= 32) ? hashed.substring(0, 32) : hashed;
        return cachedId;
    }

    private static String readWidevineId() {
        MediaDrm drm = null;
        try {
            drm = new MediaDrm(WIDEVINE_UUID);
            byte[] id = drm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID);
            if (id != null && id.length > 0) {
                return toHex(id);
            }
        } catch (Throwable ignored) {
        } finally {
            if (drm != null) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        drm.close();
                    } else {
                        //noinspection deprecation
                        drm.release();
                    }
                } catch (Throwable ignored) {}
            }
        }
        return null;
    }

    private static String safe(String s) {
        return (s != null) ? s : "";
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return toHex(dig);
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    private static String toHex(byte[] bytes) {
        final char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }
}
