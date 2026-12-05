package com.main;

import android.content.Context;
import android.media.MediaDrm;
import android.os.Build;
import android.provider.Settings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

/**
 * Hardware-bound persistent Device ID generator (survives app uninstall / data clear).
 * Prevents multi-account 7-day free trial abuse on the same physical device.
 */
public final class DeviceIdHelper {
    private static final UUID WIDEVINE_UUID = new UUID(0xEDEF8BA979D64ACEL, 0xA3C827DCD51D21EDL);
    private static volatile String cachedId = null;

    private DeviceIdHelper() {}

    public static String getDeviceId(Context ctx) {
        if (cachedId != null && !cachedId.isEmpty()) return cachedId;
        StringBuilder raw = new StringBuilder(160);

        // 1. Hardware-backed Widevine DRM Unique ID (survives uninstall & most resets)
        String drmHex = readWidevineId();
        if (drmHex != null && !drmHex.isEmpty()) {
            raw.append("drm:").append(drmHex).append('|');
        }

        // 2. Android SSAID (persists across reinstalls for same signing key)
        try {
            String androidId = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (androidId != null && !androidId.isEmpty() && !"9774d56d682e549c".equals(androidId)) {
                raw.append("aid:").append(androidId).append('|');
            }
        } catch (Throwable ignored) {}

        // 3. Hardware Build attributes
        raw.append("hw:")
           .append(safe(Build.BOARD)).append('/')
           .append(safe(Build.BRAND)).append('/')
           .append(safe(Build.DEVICE)).append('/')
           .append(safe(Build.HARDWARE)).append('/')
           .append(safe(Build.MANUFACTURER)).append('/')
           .append(safe(Build.MODEL));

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
