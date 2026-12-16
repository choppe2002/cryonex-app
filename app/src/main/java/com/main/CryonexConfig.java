package com.main;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

import org.json.JSONObject;

/**
 * Cryonex V1.6 central configuration — persisted in SharedPreferences.
 */
public final class CryonexConfig {
    private static final String PREFS = "cryonex_v14_cfg";

    // Execution mode (Root Daemon only)
    public static final int MODE_ROOT    = 0;
    public static final int MODE_VM      = 1;

    // Cryonex Shield preset profiles
    public static final int SHIELD_PROFILE_BALANCED = 0;
    public static final int SHIELD_PROFILE_STRICT   = 1;
    public static final int SHIELD_PROFILE_CUSTOM   = 2;

    public static String getShieldProfileLabel(int profile) {
        switch (profile) {
            case SHIELD_PROFILE_STRICT: return "STRICT";
            case SHIELD_PROFILE_CUSTOM: return "CUSTOM";
            default:                    return "BALANCED";
        }
    }

    // Target game clients (must match daemon/Offsets.h Offsets::GAME_* IDs)
    public static final int GAME_GLOBAL  = 0;
    public static final int GAME_FLASH   = 1;
    public static final int GAME_KR      = 2;
    public static final int GAME_BGMI    = 3;
    public static final int GAME_VN      = 4;
    public static final int GAME_TW      = 5;

    public static String getGamePackage(int game) {
        switch (game) {
            case GAME_FLASH: return "com.tencent.igfit";
            case GAME_KR:    return "com.pubg.krmobile";
            case GAME_BGMI:  return "com.pubg.imobile";
            case GAME_VN:    return "com.vng.pubgmobile";
            case GAME_TW:    return "com.rekoo.pubgm";
            default:         return "com.tencent.ig";
        }
    }

    public static String getGameLabel(int game) {
        switch (game) {
            case GAME_FLASH: return "FLASH";
            case GAME_KR:    return "KR";
            case GAME_BGMI:  return "BGMI";
            case GAME_VN:    return "VN";
            case GAME_TW:    return "TW";
            default:         return "Global";
        }
    }

    // 1. Visual Settings
    public static volatile boolean showBox = true;
    public static volatile boolean cornerBox = true;
    public static volatile boolean boxFill = false;
    public static volatile boolean showSkeleton = true;
    public static volatile boolean showLine = true;
    public static volatile boolean lineFromBottom = false;
    public static volatile boolean lineFromMiddle = false;
    public static volatile boolean showHead = true;
    public static volatile boolean showBoneJoints = true;
    public static volatile boolean showHealth = true;
    public static volatile boolean showHpNumber = true;
    public static volatile boolean hpBarTop = true;
    public static volatile boolean showDistance = true;
    public static volatile boolean showPlayerName = true;
    public static volatile boolean showTeamBadge = true;
    public static volatile boolean showTeamsCount = false;
    public static volatile boolean showEnemyWeapon = true;
    public static volatile boolean showEnemyStatus = true;
    public static volatile boolean showAimingAtYou = true;
    public static volatile boolean showAlert360 = true;
    public static volatile boolean showVisibleHighlight = true;
    public static volatile boolean showGrenadeBanner = true;
    public static volatile boolean fightMode = false;
    public static volatile boolean ignoreBotBox = false;
    public static volatile boolean ignoreBotSkeleton = false;
    public static volatile boolean ignoreBotLine = false;
    public static volatile boolean ignoreBotHealth = false;
    public static volatile float maxDistance = 400f;

    // 2. Tactical 2D Mini-Radar Settings
    public static volatile boolean showRadar = true;
    public static volatile float radarRange = 150f;
    public static volatile int radarSize = 132;
    public static volatile boolean webRadarEnabled = false;

    // 3. Color Settings
    public static volatile int colorAccent   = Color.parseColor("#FF8B5CF6");
    public static volatile int colorMenuBg   = Color.parseColor("#F20E1320");
    public static volatile int colorHudPly   = Color.parseColor("#E616A34A");
    public static volatile int colorHudBot   = Color.parseColor("#E61E293B");
    public static volatile int colorBox      = Color.WHITE;
    public static volatile int colorVisible  = Color.parseColor("#FFFACC15");
    public static volatile int colorBot      = Color.parseColor("#FF4ADE80");
    public static volatile int colorAlert    = Color.parseColor("#FFF87171");
    public static volatile int colorRare     = Color.parseColor("#FFFF3838");
    public static volatile int colorLine     = Color.parseColor("#FF4ADE80");
    public static volatile int colorHead     = Color.WHITE;
    public static volatile int colorSkeleton = Color.parseColor("#FFE2E6EE");
    public static volatile int colorText     = Color.WHITE;
    public static volatile int colorItem     = Color.parseColor("#FFC48AFF");
    public static volatile int colorVehicle  = Color.parseColor("#FF38BDF8");

    // 4. Item Settings
    public static volatile boolean showItems = true;
    public static volatile boolean showItemIcons = true;
    public static volatile boolean showItemNames = true;
    public static volatile boolean showWeapons = true;
    public static volatile boolean showRareItems = true;
    public static volatile boolean showMeds = true;
    public static volatile boolean showArmor = true;
    public static volatile boolean hideOpenedCrates = false;
    public static volatile boolean hideLowLevelLoot = false;
    public static volatile float itemMaxDistance = 150f;

    // 5. Vehicle Settings
    public static volatile boolean showVehicles = true;
    public static volatile boolean showVehicleStatus = true;
    public static volatile boolean showPassengerCount = true;
    public static volatile float vehicleMaxDistance = 350f;

    // 6. Performance & Stability Settings
    public static volatile int targetFps = 60;
    public static volatile boolean antiFlickerHold = true;
    public static volatile boolean smoothTracking = true;
    public static volatile int execMode = MODE_ROOT;
    public static volatile int gameVersion = GAME_GLOBAL;
    public static volatile boolean firewallEnabled = true;
    public static volatile boolean packetShieldEnabled = true;
    public static volatile boolean hideFromCapture = true;
    public static volatile boolean trustedOverlay = true;
    public static volatile boolean virtualSpaceAutoLaunch = true;
    public static volatile int shieldProfile = SHIELD_PROFILE_BALANCED;
    public static volatile boolean shieldBlockDotQuic = false;
    public static volatile boolean shieldBlockIpv6Leak = false;
    public static volatile boolean shieldAutoArm = true;
    public static volatile boolean shieldAutoCleanOnStop = true;
    public static volatile int remoteShieldRulesVersion = 0;

    // 7. UI Settings
    public static volatile boolean showHudTop = true;
    public static volatile boolean showFps = true;
    public static volatile boolean showCrosshair = false;
    public static volatile boolean crosshairCross = true;
    public static volatile float crosshairSize = 10f;
    public static volatile int menuOpacity = 95;

    // 8. Aiming & Target Tracking Overlay Settings
    public static volatile boolean aimVisualEnabled = false;
    public static volatile boolean aimShowFov = true;
    public static volatile boolean aimShowLine = true;
    public static volatile boolean aimShowLead = true;
    public static volatile boolean aimShowTelemetry = true;
    public static volatile boolean aimQuickWidget = false;
    public static volatile int aimTargetBone = 1;   // 0=Head, 1=Chest, 2=Pelvis, 3=Knee
    public static volatile int aimPriority = 0;     // 0=Crosshair, 1=Distance, 2=Low HP
    public static volatile int aimTriggerMode = 3;  // 0=Always, 1=Firing, 2=ADS, 3=ADS+Fire
    public static volatile int aimSmoothness = 8;   // 1 (instant) .. 20 (ultra smooth)
    public static volatile float aimFovRadius = 120f;
    public static volatile float aimMaxDist = 250f;
    public static volatile boolean aimIgnoreKnocked = true;
    public static volatile boolean aimIgnoreBots = false;
    public static volatile boolean aimVisibleOnly = true;
    public static volatile boolean aimSkipSmoke = true;
    public static volatile boolean perWeaponRecoil = true;

    // 9. Touch Aimbot & Calibration Settings
    public static volatile boolean touchAimEnabled = false;
    public static volatile boolean aimQuickIconEnabled = true;
    public static volatile boolean aimQuickIconArmed = false; // false = normal crosshair (paused), true = X (active)
    public static volatile int aimQuickIconX = -1;
    public static volatile int aimQuickIconY = -1;
    public static volatile boolean touchShowZone = false;

    public static boolean isTouchAimEffectivelyActive() {
        return touchAimEnabled && (!aimQuickIconEnabled || aimQuickIconArmed);
    }
    public static volatile boolean touchCalibrated = false;
    public static volatile float touchSensX = 1.00f;       // 0.15 .. 4.00
    public static volatile float touchSensY = 1.00f;       // 0.15 .. 4.00
    public static volatile float touchAnchorX = 0.75f;     // 0.15 .. 0.92 (screen fraction)
    public static volatile float touchAnchorY = 0.52f;     // 0.18 .. 0.85 (screen fraction)
    public static volatile float touchDragRadius = 140f;   // 60 .. 280 px
    public static volatile float touchRecoilComp = 5f;     // 0 (Auto) .. 30 (Scope-Scaled Y-Pull)
    public static volatile float touchDeadzone = 3.0f;     // 0 .. 12 px
    public static volatile int touchRotationMode = 0;      // Always AUTO orientation
    public static volatile boolean touchSwapXY = false;
    public static volatile boolean touchInvertX = false;
    public static volatile boolean touchInvertY = false;
    public static volatile boolean touchPreferUinput = true;
    public static volatile float touchDegPerPxX = 0f;
    public static volatile float touchDegPerPxY = 0f;

    public static int getTouchAxisFlags() {
        int f = 0;
        if (touchSwapXY)       f |= 1;
        if (touchInvertX)      f |= 2;
        if (touchInvertY)      f |= 4;
        if (touchPreferUinput) f |= 8;
        return f;
    }

    public static void resetTouchCalibration(Context ctx) {
        touchCalibrated = false;
        touchSensX = 1.00f;
        touchSensY = 1.00f;
        touchAnchorX = 0.75f;
        touchAnchorY = 0.52f;
        touchDragRadius = 140f;
        touchDeadzone = 3.0f;
        touchRotationMode = 0;
        touchSwapXY = false;
        touchInvertX = false;
        touchInvertY = false;
        touchDegPerPxX = 0f;
        touchDegPerPxY = 0f;
        save(ctx);
    }

    public static final int[] PALETTE = {
            Color.WHITE,
            Color.parseColor("#FF4ADE80"), // Emerald
            Color.parseColor("#FFFF3838"), // Crimson
            Color.parseColor("#FFC48AFF"), // Violet
            Color.parseColor("#FF38BDF8"), // Electric Cyan
            Color.parseColor("#FFFACC15"), // Amber Yellow
            Color.parseColor("#FFFB923C"), // Sunset Orange
            Color.parseColor("#FF94A3B8")  // Slate Silver
    };

    private CryonexConfig() {}

    public static void load(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        showBox = p.getBoolean("showBox", true);
        cornerBox = p.getBoolean("cornerBox", true);
        boxFill = p.getBoolean("boxFill", false);
        showSkeleton = p.getBoolean("showSkeleton", true);
        showLine = p.getBoolean("showLine", true);
        lineFromBottom = p.getBoolean("lineFromBottom", false);
        lineFromMiddle = p.getBoolean("lineFromMiddle", false);
        showHead = p.getBoolean("showHead", true);
        showBoneJoints = p.getBoolean("showBoneJoints", true);
        showHealth = p.getBoolean("showHealth", true);
        showHpNumber = p.getBoolean("showHpNumber", true);
        hpBarTop = p.getBoolean("hpBarTop", true);
        showDistance = p.getBoolean("showDistance", true);
        showPlayerName = p.getBoolean("showPlayerName", true);
        showTeamBadge = p.getBoolean("showTeamBadge", true);
        showTeamsCount = false;
        showEnemyWeapon = p.getBoolean("showEnemyWeapon", true);
        showEnemyStatus = p.getBoolean("showEnemyStatus", true);
        showAimingAtYou = p.getBoolean("showAimingAtYou", true);
        showAlert360 = p.getBoolean("showAlert360", true);
        showVisibleHighlight = p.getBoolean("showVisibleHighlight", true);
        showGrenadeBanner = p.getBoolean("showGrenadeBanner", true);
        fightMode = p.getBoolean("fightMode", false);
        ignoreBotBox = p.getBoolean("ignoreBotBox", false);
        ignoreBotSkeleton = p.getBoolean("ignoreBotSkeleton", false);
        ignoreBotLine = p.getBoolean("ignoreBotLine", false);
        ignoreBotHealth = p.getBoolean("ignoreBotHealth", false);
        maxDistance = p.getFloat("maxDistance", 400f);

        showRadar = p.getBoolean("showRadar", true);
        radarRange = p.getFloat("radarRange", 150f);
        radarSize = p.getInt("radarSize", 132);
        webRadarEnabled = false;

        colorBox = p.getInt("colorBox", Color.WHITE);
        colorVisible = p.getInt("colorVisible", Color.parseColor("#FFFACC15"));
        colorBot = p.getInt("colorBot", Color.parseColor("#FF4ADE80"));
        colorLine = p.getInt("colorLine", Color.parseColor("#FF4ADE80"));
        colorHead = p.getInt("colorHead", Color.WHITE);
        colorSkeleton = p.getInt("colorSkeleton", Color.parseColor("#FFE2E6EE"));
        colorText = p.getInt("colorText", Color.WHITE);
        colorItem = p.getInt("colorItem", Color.parseColor("#FFC48AFF"));
        colorRare = p.getInt("colorRare", Color.parseColor("#FFFF3838"));
        colorVehicle = p.getInt("colorVehicle", Color.parseColor("#FF38BDF8"));

        showItems = p.getBoolean("showItems", true);
        showItemIcons = p.getBoolean("showItemIcons", true);
        showItemNames = p.getBoolean("showItemNames", true);
        showWeapons = p.getBoolean("showWeapons", true);
        showRareItems = p.getBoolean("showRareItems", true);
        showMeds = p.getBoolean("showMeds", true);
        showArmor = p.getBoolean("showArmor", true);
        hideOpenedCrates = p.getBoolean("hideOpenedCrates", false);
        hideLowLevelLoot = p.getBoolean("hideLowLevelLoot", false);
        itemMaxDistance = p.getFloat("itemMaxDistance", 150f);

        showVehicles = p.getBoolean("showVehicles", true);
        showVehicleStatus = p.getBoolean("showVehicleStatus", true);
        showPassengerCount = p.getBoolean("showPassengerCount", true);
        vehicleMaxDistance = p.getFloat("vehicleMaxDistance", 350f);

        targetFps = p.getInt("targetFps", 60);
        antiFlickerHold = true;
        smoothTracking = true;
        execMode = MODE_ROOT;
        gameVersion = p.getInt("gameVersion", GAME_GLOBAL);
        if (gameVersion < GAME_GLOBAL || gameVersion > GAME_TW) gameVersion = GAME_GLOBAL;
        firewallEnabled = p.getBoolean("firewallEnabled", true);
        packetShieldEnabled = p.getBoolean("packetShieldEnabled", true);
        if (!p.getBoolean("hideFromCaptureMigratedV30", false)) {
            // Capture-hiding defaults ON. A compositor screenshot is the one overlay signal that
            // survives every other mitigation, and FLAG_SECURE is what removes the overlay from it.
            // Still toggleable off for anyone who wants their own screenshots.
            hideFromCapture = true;
            p.edit()
                    .putBoolean("hideFromCapture", true)
                    .putBoolean("hideFromCaptureMigratedV30", true)
                    .apply();
        } else {
            hideFromCapture = p.getBoolean("hideFromCapture", true);
        }
        trustedOverlay = p.getBoolean("trustedOverlay", true);
        virtualSpaceAutoLaunch = p.getBoolean("virtualSpaceAutoLaunch", true);
        shieldProfile = p.getInt("shieldProfile", SHIELD_PROFILE_BALANCED);
        if (shieldProfile < SHIELD_PROFILE_BALANCED || shieldProfile > SHIELD_PROFILE_CUSTOM) {
            shieldProfile = SHIELD_PROFILE_BALANCED;
        }
        if (!p.getBoolean("shieldBalancedNetV1910", false)) {
            boolean strict = (shieldProfile == SHIELD_PROFILE_STRICT);
            shieldBlockDotQuic = strict;
            shieldBlockIpv6Leak = strict;
            p.edit()
                    .putBoolean("shieldBlockDotQuic", strict)
                    .putBoolean("shieldBlockIpv6Leak", strict)
                    .putBoolean("shieldBalancedNetV1910", true)
                    .apply();
        } else {
            shieldBlockDotQuic = p.getBoolean("shieldBlockDotQuic", shieldProfile == SHIELD_PROFILE_STRICT);
            shieldBlockIpv6Leak = p.getBoolean("shieldBlockIpv6Leak", shieldProfile == SHIELD_PROFILE_STRICT);
        }
        shieldAutoArm = p.getBoolean("shieldAutoArm", true);
        shieldAutoCleanOnStop = p.getBoolean("shieldAutoCleanOnStop", true);
        remoteShieldRulesVersion = p.getInt("remoteShieldRulesVersion", 0);

        showHudTop = p.getBoolean("showHudTop", true);
        showFps = p.getBoolean("showFps", true);
        showCrosshair = p.getBoolean("showCrosshair", false);
        crosshairCross = p.getBoolean("crosshairCross", true);
        crosshairSize = p.getFloat("crosshairSize", 10f);
        menuOpacity = p.getInt("menuOpacity", 95);

        aimVisualEnabled = p.getBoolean("aimVisualEnabled", false);
        aimShowFov = p.getBoolean("aimShowFov", true);
        aimShowLine = p.getBoolean("aimShowLine", true);
        aimShowLead = p.getBoolean("aimShowLead", true);
        aimShowTelemetry = p.getBoolean("aimShowTelemetry", true);
        aimQuickWidget = p.getBoolean("aimQuickWidget", false);
        aimTargetBone = p.getInt("aimTargetBone", 1);
        aimPriority = p.getInt("aimPriority", 0);
        aimTriggerMode = p.getInt("aimTriggerMode", 3);
        aimSmoothness = p.getInt("aimSmoothness", 8);
        aimFovRadius = p.getFloat("aimFovRadius", 120f);
        aimMaxDist = p.getFloat("aimMaxDist", 250f);
        aimIgnoreKnocked = p.getBoolean("aimIgnoreKnocked", true);
        aimIgnoreBots = p.getBoolean("aimIgnoreBots", false);
        aimVisibleOnly = p.getBoolean("aimVisibleOnly", true);
        aimSkipSmoke = p.getBoolean("aimSkipSmoke", true);
        perWeaponRecoil = p.getBoolean("perWeaponRecoil", true);

        touchAimEnabled = p.getBoolean("touchAimEnabled", false);
        aimQuickIconEnabled = p.getBoolean("aimQuickIconEnabled", true);
        aimQuickIconX = p.getInt("aimQuickIconX", -1);
        aimQuickIconY = p.getInt("aimQuickIconY", -1);
        touchShowZone = p.getBoolean("touchShowZone", false);
        touchCalibrated = p.getBoolean("touchCalibrated", false);
        touchSensX = p.getFloat("touchSensX", 1.00f);
        touchSensY = p.getFloat("touchSensY", 1.00f);
        touchAnchorX = p.getFloat("touchAnchorX", 0.75f);
        touchAnchorY = p.getFloat("touchAnchorY", 0.52f);
        touchDragRadius = p.getFloat("touchDragRadius", 140f);
        touchRecoilComp = p.getFloat("touchRecoilComp", 5f);
        touchDeadzone = p.getFloat("touchDeadzone", 3.0f);
        touchRotationMode = 0;
        touchSwapXY = p.getBoolean("touchSwapXY", false);
        touchInvertX = p.getBoolean("touchInvertX", false);
        touchInvertY = p.getBoolean("touchInvertY", false);
        touchPreferUinput = true;
        touchDegPerPxX = p.getFloat("touchDegPerPxX", 0f);
        touchDegPerPxY = p.getFloat("touchDegPerPxY", 0f);
    }

    public static void save(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("showBox", showBox)
                .putBoolean("cornerBox", cornerBox)
                .putBoolean("boxFill", boxFill)
                .putBoolean("showSkeleton", showSkeleton)
                .putBoolean("showLine", showLine)
                .putBoolean("lineFromBottom", lineFromBottom)
                .putBoolean("lineFromMiddle", lineFromMiddle)
                .putBoolean("showHead", showHead)
                .putBoolean("showBoneJoints", showBoneJoints)
                .putBoolean("showHealth", showHealth)
                .putBoolean("showHpNumber", showHpNumber)
                .putBoolean("hpBarTop", hpBarTop)
                .putBoolean("showDistance", showDistance)
                .putBoolean("showPlayerName", showPlayerName)
                .putBoolean("showTeamBadge", showTeamBadge)
                .putBoolean("showTeamsCount", showTeamsCount)
                .putBoolean("showEnemyWeapon", showEnemyWeapon)
                .putBoolean("showEnemyStatus", showEnemyStatus)
                .putBoolean("showAimingAtYou", showAimingAtYou)
                .putBoolean("showAlert360", showAlert360)
                .putBoolean("showVisibleHighlight", showVisibleHighlight)
                .putBoolean("showGrenadeBanner", showGrenadeBanner)
                .putBoolean("fightMode", fightMode)
                .putBoolean("ignoreBotBox", ignoreBotBox)
                .putBoolean("ignoreBotSkeleton", ignoreBotSkeleton)
                .putBoolean("ignoreBotLine", ignoreBotLine)
                .putBoolean("ignoreBotHealth", ignoreBotHealth)
                .putFloat("maxDistance", maxDistance)
                .putBoolean("showRadar", showRadar)
                .putFloat("radarRange", radarRange)
                .putInt("radarSize", radarSize)
                .putBoolean("webRadarEnabled", webRadarEnabled)
                .putInt("colorBox", colorBox)
                .putInt("colorVisible", colorVisible)
                .putInt("colorBot", colorBot)
                .putInt("colorLine", colorLine)
                .putInt("colorHead", colorHead)
                .putInt("colorSkeleton", colorSkeleton)
                .putInt("colorText", colorText)
                .putInt("colorItem", colorItem)
                .putInt("colorRare", colorRare)
                .putInt("colorVehicle", colorVehicle)
                .putBoolean("showItems", showItems)
                .putBoolean("showItemIcons", showItemIcons)
                .putBoolean("showItemNames", showItemNames)
                .putBoolean("showWeapons", showWeapons)
                .putBoolean("showRareItems", showRareItems)
                .putBoolean("showMeds", showMeds)
                .putBoolean("showArmor", showArmor)
                .putBoolean("hideOpenedCrates", hideOpenedCrates)
                .putBoolean("hideLowLevelLoot", hideLowLevelLoot)
                .putFloat("itemMaxDistance", itemMaxDistance)
                .putBoolean("showVehicles", showVehicles)
                .putBoolean("showVehicleStatus", showVehicleStatus)
                .putBoolean("showPassengerCount", showPassengerCount)
                .putFloat("vehicleMaxDistance", vehicleMaxDistance)
                .putInt("targetFps", targetFps)
                .putBoolean("antiFlickerHold", antiFlickerHold)
                .putBoolean("smoothTracking", smoothTracking)
                .putInt("execMode", execMode)
                .putInt("gameVersion", gameVersion)
                .putBoolean("firewallEnabled", firewallEnabled)
                .putBoolean("packetShieldEnabled", packetShieldEnabled)
                .putBoolean("hideFromCapture", hideFromCapture)
                .putBoolean("trustedOverlay", trustedOverlay)
                .putBoolean("virtualSpaceAutoLaunch", virtualSpaceAutoLaunch)
                .putInt("shieldProfile", shieldProfile)
                .putBoolean("shieldBlockDotQuic", shieldBlockDotQuic)
                .putBoolean("shieldBlockIpv6Leak", shieldBlockIpv6Leak)
                .putBoolean("shieldAutoArm", shieldAutoArm)
                .putBoolean("shieldAutoCleanOnStop", shieldAutoCleanOnStop)
                .putInt("remoteShieldRulesVersion", remoteShieldRulesVersion)
                .putBoolean("showHudTop", showHudTop)
                .putBoolean("showFps", showFps)
                .putBoolean("showCrosshair", showCrosshair)
                .putBoolean("crosshairCross", crosshairCross)
                .putFloat("crosshairSize", crosshairSize)
                .putInt("menuOpacity", menuOpacity)
                .putBoolean("aimVisualEnabled", aimVisualEnabled)
                .putBoolean("aimShowFov", aimShowFov)
                .putBoolean("aimShowLine", aimShowLine)
                .putBoolean("aimShowLead", aimShowLead)
                .putBoolean("aimShowTelemetry", aimShowTelemetry)
                .putBoolean("aimQuickWidget", aimQuickWidget)
                .putInt("aimTargetBone", aimTargetBone)
                .putInt("aimPriority", aimPriority)
                .putInt("aimTriggerMode", aimTriggerMode)
                .putInt("aimSmoothness", aimSmoothness)
                .putFloat("aimFovRadius", aimFovRadius)
                .putFloat("aimMaxDist", aimMaxDist)
                .putBoolean("aimIgnoreKnocked", aimIgnoreKnocked)
                .putBoolean("aimIgnoreBots", aimIgnoreBots)
                .putBoolean("aimVisibleOnly", aimVisibleOnly)
                .putBoolean("aimSkipSmoke", aimSkipSmoke)
                .putBoolean("perWeaponRecoil", perWeaponRecoil)
                .putBoolean("touchAimEnabled", touchAimEnabled)
                .putBoolean("aimQuickIconEnabled", aimQuickIconEnabled)
                .putInt("aimQuickIconX", aimQuickIconX)
                .putInt("aimQuickIconY", aimQuickIconY)
                .putBoolean("touchShowZone", touchShowZone)
                .putBoolean("touchCalibrated", touchCalibrated)
                .putFloat("touchSensX", touchSensX)
                .putFloat("touchSensY", touchSensY)
                .putFloat("touchAnchorX", touchAnchorX)
                .putFloat("touchAnchorY", touchAnchorY)
                .putFloat("touchDragRadius", touchDragRadius)
                .putFloat("touchRecoilComp", touchRecoilComp)
                .putFloat("touchDeadzone", touchDeadzone)
                .putInt("touchRotationMode", touchRotationMode)
                .putBoolean("touchSwapXY", touchSwapXY)
                .putBoolean("touchInvertX", touchInvertX)
                .putBoolean("touchInvertY", touchInvertY)
                .putBoolean("touchPreferUinput", touchPreferUinput)
                .putFloat("touchDegPerPxX", touchDegPerPxX)
                .putFloat("touchDegPerPxY", touchDegPerPxY)
                .apply();
    }

    public static void applyPresetClean(Context ctx) {
        showBox = true;
        cornerBox = true;
        boxFill = false;
        showSkeleton = true;
        showLine = false;
        showHead = true;
        showHealth = true;
        showPlayerName = true;
        showTeamBadge = true;
        showEnemyWeapon = false;
        showAlert360 = true;
        showVisibleHighlight = true;
        showRadar = true;
        fightMode = false;
        showItems = true;
        showItemIcons = true;
        showItemNames = false;
        showVehicles = true;
        save(ctx);
    }

    public static void applyPresetCombat(Context ctx) {
        showBox = true;
        cornerBox = true;
        boxFill = false;
        showSkeleton = true;
        showLine = true;
        showHead = true;
        showHealth = true;
        showPlayerName = true;
        showTeamBadge = true;
        showEnemyWeapon = true;
        showAlert360 = true;
        showVisibleHighlight = true;
        showRadar = true;
        fightMode = true;
        aimVisualEnabled = true;
        aimShowFov = true;
        aimShowLine = true;
        aimShowLead = true;
        save(ctx);
    }

    public static void applyPresetFullIntel(Context ctx) {
        showBox = true;
        cornerBox = false;
        boxFill = true;
        showSkeleton = true;
        showLine = true;
        showHead = true;
        showHealth = true;
        showPlayerName = true;
        showTeamBadge = true;
        showEnemyWeapon = true;
        showAlert360 = true;
        showVisibleHighlight = true;
        showRadar = true;
        fightMode = false;
        showItems = true;
        showItemIcons = true;
        showItemNames = true;
        showVehicles = true;
        showVehicleStatus = true;
        showPassengerCount = true;
        save(ctx);
    }

    public static void applyShieldProfile(Context ctx, int profile) {
        if (profile < SHIELD_PROFILE_BALANCED || profile > SHIELD_PROFILE_CUSTOM) {
            profile = SHIELD_PROFILE_BALANCED;
        }
        shieldProfile = profile;
        if (profile == SHIELD_PROFILE_BALANCED) {
            shieldBlockDotQuic = false;
            shieldBlockIpv6Leak = false;
        } else if (profile == SHIELD_PROFILE_STRICT) {
            shieldBlockDotQuic = true;
            shieldBlockIpv6Leak = true;
            shieldAutoCleanOnStop = true;
        }
        if (ctx != null) save(ctx);
    }

    public static String exportToJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("schema", 2);
            o.put("showBox", showBox);
            o.put("cornerBox", cornerBox);
            o.put("boxFill", boxFill);
            o.put("showSkeleton", showSkeleton);
            o.put("showLine", showLine);
            o.put("lineFromBottom", lineFromBottom);
            o.put("lineFromMiddle", lineFromMiddle);
            o.put("showHead", showHead);
            o.put("showBoneJoints", showBoneJoints);
            o.put("showHealth", showHealth);
            o.put("showHpNumber", showHpNumber);
            o.put("hpBarTop", hpBarTop);
            o.put("showDistance", showDistance);
            o.put("showPlayerName", showPlayerName);
            o.put("showTeamBadge", showTeamBadge);
            o.put("showTeamsCount", showTeamsCount);
            o.put("showEnemyWeapon", showEnemyWeapon);
            o.put("showEnemyStatus", showEnemyStatus);
            o.put("showAimingAtYou", showAimingAtYou);
            o.put("showAlert360", showAlert360);
            o.put("showVisibleHighlight", showVisibleHighlight);
            o.put("showGrenadeBanner", showGrenadeBanner);
            o.put("fightMode", fightMode);
            o.put("ignoreBotBox", ignoreBotBox);
            o.put("ignoreBotSkeleton", ignoreBotSkeleton);
            o.put("ignoreBotLine", ignoreBotLine);
            o.put("ignoreBotHealth", ignoreBotHealth);
            o.put("maxDistance", maxDistance);
            o.put("showRadar", showRadar);
            o.put("radarRange", radarRange);
            o.put("radarSize", radarSize);
            o.put("webRadarEnabled", webRadarEnabled);
            o.put("showItems", showItems);
            o.put("showItemIcons", showItemIcons);
            o.put("showItemNames", showItemNames);
            o.put("showWeapons", showWeapons);
            o.put("showRareItems", showRareItems);
            o.put("showMeds", showMeds);
            o.put("showArmor", showArmor);
            o.put("hideOpenedCrates", hideOpenedCrates);
            o.put("hideLowLevelLoot", hideLowLevelLoot);
            o.put("itemMaxDistance", itemMaxDistance);
            o.put("showVehicles", showVehicles);
            o.put("showVehicleStatus", showVehicleStatus);
            o.put("showPassengerCount", showPassengerCount);
            o.put("vehicleMaxDistance", vehicleMaxDistance);
            o.put("targetFps", targetFps);
            o.put("antiFlickerHold", antiFlickerHold);
            o.put("smoothTracking", smoothTracking);
            o.put("hideFromCapture", hideFromCapture);
            o.put("trustedOverlay", trustedOverlay);
            o.put("aimVisualEnabled", aimVisualEnabled);
            o.put("aimShowFov", aimShowFov);
            o.put("aimShowLine", aimShowLine);
            o.put("aimShowLead", aimShowLead);
            o.put("aimShowTelemetry", aimShowTelemetry);
            o.put("aimTargetBone", aimTargetBone);
            o.put("aimPriority", aimPriority);
            o.put("aimTriggerMode", aimTriggerMode);
            o.put("aimSmoothness", aimSmoothness);
            o.put("aimFovRadius", aimFovRadius);
            o.put("aimMaxDist", aimMaxDist);
            o.put("aimIgnoreKnocked", aimIgnoreKnocked);
            o.put("aimIgnoreBots", aimIgnoreBots);
            o.put("aimVisibleOnly", aimVisibleOnly);
            o.put("aimSkipSmoke", aimSkipSmoke);
            o.put("perWeaponRecoil", perWeaponRecoil);
            o.put("touchAimEnabled", touchAimEnabled);
            o.put("aimQuickIconEnabled", aimQuickIconEnabled);
            o.put("touchSensX", touchSensX);
            o.put("touchSensY", touchSensY);
            o.put("touchAnchorX", touchAnchorX);
            o.put("touchAnchorY", touchAnchorY);
            o.put("touchDragRadius", touchDragRadius);
            o.put("touchRecoilComp", touchRecoilComp);
            o.put("touchDeadzone", touchDeadzone);
            return o.toString(2);
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static boolean importFromJson(Context ctx, String jsonStr) {
        if (jsonStr == null || jsonStr.trim().isEmpty()) return false;
        try {
            JSONObject o = new JSONObject(jsonStr.trim());
            showBox = o.optBoolean("showBox", showBox);
            cornerBox = o.optBoolean("cornerBox", cornerBox);
            boxFill = o.optBoolean("boxFill", boxFill);
            showSkeleton = o.optBoolean("showSkeleton", showSkeleton);
            showLine = o.optBoolean("showLine", showLine);
            lineFromBottom = o.optBoolean("lineFromBottom", lineFromBottom);
            lineFromMiddle = o.optBoolean("lineFromMiddle", lineFromMiddle);
            showHead = o.optBoolean("showHead", showHead);
            showBoneJoints = o.optBoolean("showBoneJoints", showBoneJoints);
            showHealth = o.optBoolean("showHealth", showHealth);
            showHpNumber = o.optBoolean("showHpNumber", showHpNumber);
            hpBarTop = o.optBoolean("hpBarTop", hpBarTop);
            showDistance = o.optBoolean("showDistance", showDistance);
            showPlayerName = o.optBoolean("showPlayerName", showPlayerName);
            showTeamBadge = o.optBoolean("showTeamBadge", showTeamBadge);
            showTeamsCount = false;
            showEnemyWeapon = o.optBoolean("showEnemyWeapon", showEnemyWeapon);
            showEnemyStatus = o.optBoolean("showEnemyStatus", showEnemyStatus);
            showAimingAtYou = o.optBoolean("showAimingAtYou", showAimingAtYou);
            showAlert360 = o.optBoolean("showAlert360", showAlert360);
            showVisibleHighlight = o.optBoolean("showVisibleHighlight", showVisibleHighlight);
            showGrenadeBanner = o.optBoolean("showGrenadeBanner", showGrenadeBanner);
            fightMode = o.optBoolean("fightMode", fightMode);
            ignoreBotBox = o.optBoolean("ignoreBotBox", ignoreBotBox);
            ignoreBotSkeleton = o.optBoolean("ignoreBotSkeleton", ignoreBotSkeleton);
            ignoreBotLine = o.optBoolean("ignoreBotLine", ignoreBotLine);
            ignoreBotHealth = o.optBoolean("ignoreBotHealth", ignoreBotHealth);
            maxDistance = Math.max(50f, Math.min(500f, (float) o.optDouble("maxDistance", maxDistance)));
            showRadar = o.optBoolean("showRadar", showRadar);
            radarRange = Math.max(40f, Math.min(350f, (float) o.optDouble("radarRange", radarRange)));
            radarSize = Math.max(80, Math.min(200, o.optInt("radarSize", radarSize)));
            webRadarEnabled = o.optBoolean("webRadarEnabled", webRadarEnabled);
            showItems = o.optBoolean("showItems", showItems);
            showItemIcons = o.optBoolean("showItemIcons", showItemIcons);
            showItemNames = o.optBoolean("showItemNames", showItemNames);
            showWeapons = o.optBoolean("showWeapons", showWeapons);
            showRareItems = o.optBoolean("showRareItems", showRareItems);
            showMeds = o.optBoolean("showMeds", showMeds);
            showArmor = o.optBoolean("showArmor", showArmor);
            hideOpenedCrates = o.optBoolean("hideOpenedCrates", hideOpenedCrates);
            hideLowLevelLoot = o.optBoolean("hideLowLevelLoot", hideLowLevelLoot);
            itemMaxDistance = Math.max(20f, Math.min(250f, (float) o.optDouble("itemMaxDistance", itemMaxDistance)));
            showVehicles = o.optBoolean("showVehicles", showVehicles);
            showVehicleStatus = o.optBoolean("showVehicleStatus", showVehicleStatus);
            showPassengerCount = o.optBoolean("showPassengerCount", showPassengerCount);
            vehicleMaxDistance = Math.max(50f, Math.min(500f, (float) o.optDouble("vehicleMaxDistance", vehicleMaxDistance)));
            targetFps = Math.max(30, Math.min(120, o.optInt("targetFps", targetFps)));
            antiFlickerHold = true;
            smoothTracking = true;
            webRadarEnabled = false;
            hideFromCapture = o.optBoolean("hideFromCapture", hideFromCapture);
            trustedOverlay = o.optBoolean("trustedOverlay", trustedOverlay);
            aimVisualEnabled = o.optBoolean("aimVisualEnabled", aimVisualEnabled);
            aimShowFov = o.optBoolean("aimShowFov", aimShowFov);
            aimShowLine = o.optBoolean("aimShowLine", aimShowLine);
            aimShowLead = o.optBoolean("aimShowLead", aimShowLead);
            aimShowTelemetry = o.optBoolean("aimShowTelemetry", aimShowTelemetry);
            aimTargetBone = Math.max(0, Math.min(3, o.optInt("aimTargetBone", aimTargetBone)));
            aimPriority = Math.max(0, Math.min(2, o.optInt("aimPriority", aimPriority)));
            aimTriggerMode = Math.max(0, Math.min(3, o.optInt("aimTriggerMode", aimTriggerMode)));
            aimSmoothness = Math.max(1, Math.min(20, o.optInt("aimSmoothness", aimSmoothness)));
            aimFovRadius = Math.max(40f, Math.min(400f, (float) o.optDouble("aimFovRadius", aimFovRadius)));
            aimMaxDist = Math.max(50f, Math.min(450f, (float) o.optDouble("aimMaxDist", aimMaxDist)));
            aimIgnoreKnocked = o.optBoolean("aimIgnoreKnocked", aimIgnoreKnocked);
            aimIgnoreBots = o.optBoolean("aimIgnoreBots", aimIgnoreBots);
            aimVisibleOnly = o.optBoolean("aimVisibleOnly", aimVisibleOnly);
            aimSkipSmoke = o.optBoolean("aimSkipSmoke", aimSkipSmoke);
            perWeaponRecoil = o.optBoolean("perWeaponRecoil", perWeaponRecoil);
            touchAimEnabled = o.optBoolean("touchAimEnabled", touchAimEnabled);
            aimQuickIconEnabled = o.optBoolean("aimQuickIconEnabled", aimQuickIconEnabled);
            touchSensX = Math.max(0.10f, Math.min(5.0f, (float) o.optDouble("touchSensX", touchSensX)));
            touchSensY = Math.max(0.10f, Math.min(5.0f, (float) o.optDouble("touchSensY", touchSensY)));
            touchAnchorX = Math.max(0.12f, Math.min(0.92f, (float) o.optDouble("touchAnchorX", touchAnchorX)));
            touchAnchorY = Math.max(0.15f, Math.min(0.88f, (float) o.optDouble("touchAnchorY", touchAnchorY)));
            touchDragRadius = Math.max(50f, Math.min(280f, (float) o.optDouble("touchDragRadius", touchDragRadius)));
            touchRecoilComp = Math.max(0f, Math.min(30f, (float) o.optDouble("touchRecoilComp", touchRecoilComp)));
            touchDeadzone = Math.max(0f, Math.min(15f, (float) o.optDouble("touchDeadzone", touchDeadzone)));
            if (ctx != null) save(ctx);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void reset(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        load(ctx);
    }
}
