package com.main;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * Cryonex V1.4 central configuration — synchronized with cryonex_v14_design.json.
 */
public final class CryonexConfig {
    private static final String PREFS = "cryonex_v14_cfg";

    // 1. Visual Settings
    public static volatile boolean showBox = true;
    public static volatile boolean cornerBox = true;
    public static volatile boolean boxFill = false;
    public static volatile boolean showSkeleton = true;
    public static volatile boolean showLine = true;
    public static volatile boolean lineFromBottom = false;
    public static volatile boolean lineFromMiddle = false;
    public static volatile boolean showHead = true;
    public static volatile boolean showHealth = true;
    public static volatile boolean hpBarTop = true;
    public static volatile boolean showDistance = true;
    public static volatile boolean showPlayerName = true;
    public static volatile boolean showEnemyWeapon = true;
    public static volatile boolean showAlert360 = true;
    public static volatile boolean fightMode = false;
    public static volatile boolean ignoreBotBox = false;
    public static volatile boolean ignoreBotSkeleton = false;
    public static volatile boolean ignoreBotLine = false;
    public static volatile boolean ignoreBotHealth = false;
    public static volatile float maxDistance = 400f;

    // 2. Color Settings (from cryonex_v14_design.json)
    public static volatile int colorAccent   = Color.parseColor("#FF38BDF8");
    public static volatile int colorMenuBg   = Color.parseColor("#F212141C");
    public static volatile int colorHudPly   = Color.parseColor("#E61CBA3C");
    public static volatile int colorHudBot   = Color.parseColor("#E61E293B");
    public static volatile int colorBox      = Color.WHITE;
    public static volatile int colorBot      = Color.parseColor("#FF4ADE80");
    public static volatile int colorAlert    = Color.parseColor("#FFF87171");
    public static volatile int colorRare     = Color.parseColor("#FFFF3838");
    public static volatile int colorLine     = Color.parseColor("#FF4ADE80");
    public static volatile int colorHead     = Color.WHITE;
    public static volatile int colorSkeleton = Color.parseColor("#FFE2E6EE");
    public static volatile int colorText     = Color.WHITE;
    public static volatile int colorItem     = Color.parseColor("#FFC48AFF");
    public static volatile int colorVehicle  = Color.parseColor("#FF38BDF8");

    // 3. Item Settings
    public static volatile boolean showItems = true;
    public static volatile boolean showItemIcons = true;
    public static volatile boolean showItemNames = true;
    public static volatile boolean showWeapons = true;
    public static volatile boolean showRareItems = true;
    public static volatile boolean showMeds = true;
    public static volatile boolean showArmor = true;
    public static volatile float itemMaxDistance = 150f;

    // 4. Vehicle Settings
    public static volatile boolean showVehicles = true;
    public static volatile boolean showVehicleStatus = true;
    public static volatile boolean showPassengerCount = true;
    public static volatile float vehicleMaxDistance = 350f;

    // 5. Performance & Stability Settings
    public static volatile int targetFps = 60;
    public static volatile boolean antiFlickerHold = true;
    public static volatile boolean smoothTracking = true;
    public static volatile boolean demoMode = false;

    // 6. UI Settings
    public static volatile boolean showHudTop = true;
    public static volatile boolean showFps = true;
    public static volatile boolean showCrosshair = false;
    public static volatile boolean crosshairCross = true;
    public static volatile float crosshairSize = 10f;
    public static volatile int menuOpacity = 95;

    // 7. FOV Target Overlay Settings (visual only, no input injection)
    public static volatile boolean aimVisualEnabled = false;
    public static volatile boolean aimShowFov = true;
    public static volatile boolean aimShowLine = true;
    public static volatile int aimTargetBone = 0; // 0=Head, 1=Chest, 2=Knee
    public static volatile float aimFovRadius = 140f;
    public static volatile float aimMaxDist = 250f;
    public static volatile boolean aimIgnoreKnocked = true;
    public static volatile boolean aimIgnoreBots = false;

    public static final int[] PALETTE = {
            Color.WHITE,
            Color.parseColor("#FF4ADE80"), // Green
            Color.parseColor("#FFFF3838"), // Red
            Color.parseColor("#FFC48AFF"), // Purple
            Color.parseColor("#FF38BDF8"), // Cyan
            Color.parseColor("#FFFACC15"), // Yellow
            Color.parseColor("#FFFB923C"), // Orange
            Color.parseColor("#FFC0C5CE")  // Silver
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
        showHealth = p.getBoolean("showHealth", true);
        hpBarTop = p.getBoolean("hpBarTop", true);
        showDistance = p.getBoolean("showDistance", true);
        showPlayerName = p.getBoolean("showPlayerName", true);
        showEnemyWeapon = p.getBoolean("showEnemyWeapon", true);
        showAlert360 = p.getBoolean("showAlert360", true);
        fightMode = p.getBoolean("fightMode", false);
        ignoreBotBox = p.getBoolean("ignoreBotBox", false);
        ignoreBotSkeleton = p.getBoolean("ignoreBotSkeleton", false);
        ignoreBotLine = p.getBoolean("ignoreBotLine", false);
        ignoreBotHealth = p.getBoolean("ignoreBotHealth", false);
        maxDistance = p.getFloat("maxDistance", 400f);

        colorBox = p.getInt("colorBox", Color.WHITE);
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
        itemMaxDistance = p.getFloat("itemMaxDistance", 150f);

        showVehicles = p.getBoolean("showVehicles", true);
        showVehicleStatus = p.getBoolean("showVehicleStatus", true);
        showPassengerCount = p.getBoolean("showPassengerCount", true);
        vehicleMaxDistance = p.getFloat("vehicleMaxDistance", 350f);

        targetFps = p.getInt("targetFps", 60);
        antiFlickerHold = p.getBoolean("antiFlickerHold", true);
        smoothTracking = p.getBoolean("smoothTracking", true);
        demoMode = p.getBoolean("demoMode", false);

        showHudTop = p.getBoolean("showHudTop", true);
        showFps = p.getBoolean("showFps", true);
        showCrosshair = p.getBoolean("showCrosshair", false);
        crosshairCross = p.getBoolean("crosshairCross", true);
        crosshairSize = p.getFloat("crosshairSize", 10f);
        menuOpacity = p.getInt("menuOpacity", 95);

        aimVisualEnabled = p.getBoolean("aimVisualEnabled", false);
        aimShowFov = p.getBoolean("aimShowFov", true);
        aimShowLine = p.getBoolean("aimShowLine", true);
        aimTargetBone = p.getInt("aimTargetBone", 0);
        aimFovRadius = p.getFloat("aimFovRadius", 140f);
        aimMaxDist = p.getFloat("aimMaxDist", 250f);
        aimIgnoreKnocked = p.getBoolean("aimIgnoreKnocked", true);
        aimIgnoreBots = p.getBoolean("aimIgnoreBots", false);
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
                .putBoolean("showHealth", showHealth)
                .putBoolean("hpBarTop", hpBarTop)
                .putBoolean("showDistance", showDistance)
                .putBoolean("showPlayerName", showPlayerName)
                .putBoolean("showEnemyWeapon", showEnemyWeapon)
                .putBoolean("showAlert360", showAlert360)
                .putBoolean("fightMode", fightMode)
                .putBoolean("ignoreBotBox", ignoreBotBox)
                .putBoolean("ignoreBotSkeleton", ignoreBotSkeleton)
                .putBoolean("ignoreBotLine", ignoreBotLine)
                .putBoolean("ignoreBotHealth", ignoreBotHealth)
                .putFloat("maxDistance", maxDistance)
                .putInt("colorBox", colorBox)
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
                .putFloat("itemMaxDistance", itemMaxDistance)
                .putBoolean("showVehicles", showVehicles)
                .putBoolean("showVehicleStatus", showVehicleStatus)
                .putBoolean("showPassengerCount", showPassengerCount)
                .putFloat("vehicleMaxDistance", vehicleMaxDistance)
                .putInt("targetFps", targetFps)
                .putBoolean("antiFlickerHold", antiFlickerHold)
                .putBoolean("smoothTracking", smoothTracking)
                .putBoolean("demoMode", demoMode)
                .putBoolean("showHudTop", showHudTop)
                .putBoolean("showFps", showFps)
                .putBoolean("showCrosshair", showCrosshair)
                .putBoolean("crosshairCross", crosshairCross)
                .putFloat("crosshairSize", crosshairSize)
                .putInt("menuOpacity", menuOpacity)
                .putBoolean("aimVisualEnabled", aimVisualEnabled)
                .putBoolean("aimShowFov", aimShowFov)
                .putBoolean("aimShowLine", aimShowLine)
                .putInt("aimTargetBone", aimTargetBone)
                .putFloat("aimFovRadius", aimFovRadius)
                .putFloat("aimMaxDist", aimMaxDist)
                .putBoolean("aimIgnoreKnocked", aimIgnoreKnocked)
                .putBoolean("aimIgnoreBots", aimIgnoreBots)
                .apply();
    }

    public static void reset(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        load(ctx);
    }
}
