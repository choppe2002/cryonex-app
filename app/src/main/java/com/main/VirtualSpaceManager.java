package com.main;

import android.content.Context;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Target game client package resolver for supported PUBG Mobile variants
 * (Global, FLASH, KR, BGMI, VN, TW).
 */
public final class VirtualSpaceManager {
    public static final String[] SUPPORTED_PACKAGES = {
            "com.tencent.ig",      // PUBG Mobile Global
            "com.tencent.igfit",   // PUBG Mobile FLASH
            "com.pubg.krmobile",   // PUBG Mobile KR
            "com.pubg.imobile",    // Battlegrounds Mobile India (BGMI)
            "com.vng.pubgmobile",  // PUBG Mobile VN
            "com.rekoo.pubgm",     // PUBG Mobile TW (standard package)
            "com.rekoo.pubg"       // PUBG Mobile TW (legacy/alt package)
    };

    private VirtualSpaceManager() {}

    public static boolean isHostInstalled(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Resolves the best installed package name for a game ID (handles TW dual package names).
     */
    public static String resolveInstalledPackage(Context ctx, int gameId) {
        String primary = CryonexConfig.getGamePackage(gameId);
        if (isHostInstalled(ctx, primary)) {
            return primary;
        }
        if (gameId == CryonexConfig.GAME_TW) {
            String alt = "com.rekoo.pubg";
            if (isHostInstalled(ctx, alt)) {
                return alt;
            }
        }
        return primary;
    }

    public static List<String> getHostInstalledSupportedGames(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        for (String pkg : SUPPORTED_PACKAGES) {
            if (isHostInstalled(ctx, pkg)) {
                out.add(pkg);
            }
        }
        return out;
    }
}
