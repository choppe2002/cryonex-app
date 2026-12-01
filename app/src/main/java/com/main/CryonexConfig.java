package com.main;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * Cryonex V1.1 central configuration — cleanly separated from UI and rendering logic.
 */
public final class CryonexConfig {
    private static final String PREFS = "cryonex_v11_cfg";

    // 1. Visual Settings
    public static volatile boolean showBox = true;
    public static volatile boolean cornerBox = true;
    public static volatile boolean showSkeleton = true;
    public static volatile boolean showLine = true;
    public static volatile boolean lineFromBottom = false;
    public static volatile boolean showHead = true;
    public static volatile boolean showHealth = true;
    public static volatile boolean showDistance = true;
    public static volatile boolean showPlayerName = true;
    public static volatile float maxDistance = 400f;

    // 1b. Aimbot / Target Assist Settings
    public static volatile boolean aimActive = false;
    public static volatile int aimTargetArea = 0; // 0 = Head, 1 = Chest, 2 = Knee
    public static volatile int aimSmoothing = 5;
    public static volatile boolean aimRecoilControl = false;
    public static volatile boolean aimSkipKnocked = true;
    public static volatile boolean aimTargetLine = true;
    public static volatile boolean aimDrawFov = true;
    public static volatile float aimFovRadius = 140f;

    // 2. Color Settings (defaults: White standard, Green bots, Red alert, Purple rare)
    public static volatile int colorBox      = Color.WHITE;
    public static volatile int colorBot      = Color.parseColor("#FF4ADE80");
    public static volatile int colorAlert    = Color.parseColor("#FFF87171");
    public static volatile int colorRare     = Color.parseColor("#FFC084FC");
    public static volatile int colorLine     = Color.parseColor("#B0C0C5CE");
    public static volatile int colorHead     = Color.WHITE;
    public static volatile int colorSkeleton = Color.parseColor("#FFE2E6EE");
    public static volatile int colorText     = Color.WHITE;
    public static volatile int colorItem     = Color.parseColor("#FFC084FC");

    // 3. Item Settings (Demo / Simulated environment)
    public static volatile boolean showItems = false;
    public static volatile boolean showWeapons = true;
    public static volatile boolean showRareItems = true;
    public static volatile boolean showMeds = true;
    public static volatile boolean showArmor = true;
    public static volatile float itemMaxDistance = 150f;

    // 4. Vehicle Settings (Demo / Simulated environment)
    public static volatile boolean showVehicles = false;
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
    public static volatile boolean showBrandFooter = true;
    public static volatile boolean showFps = true;
    public static volatile boolean showCrosshair = false;
    public static volatile boolean crosshairCross = true;
    public static volatile float crosshairSize = 10f;
    public static volatile int menuOpacity = 95;

    // Curated color palette for the Color Picker
    public static final int[] PALETTE = {
            Color.WHITE,
            Color.parseColor("#FF4ADE80"), // Green
            Color.parseColor("#FFF87171"), // Red
            Color.parseColor("#FFC084FC"), // Purple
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
        showSkeleton = p.getBoolean("showSkeleton", true);
        showLine = p.getBoolean("showLine", true);
        lineFromBottom = p.getBoolean("lineFromBottom", false);
        showHead = p.getBoolean("showHead", true);
        showHealth = p.getBoolean("showHealth", true);
        showDistance = p.getBoolean("showDistance", true);
        maxDistance = p.getFloat("maxDistance", 400f);

        colorBox = p.getInt("colorBox", Color.WHITE);
        colorBot = p.getInt("colorBot", Color.parseColor("#FF4ADE80"));
        colorLine = p.getInt("colorLine", Color.parseColor("#B0C0C5CE"));
        colorHead = p.getInt("colorHead", Color.WHITE);
        colorSkeleton = p.getInt("colorSkeleton", Color.parseColor("#FFE2E6EE"));
        colorText = p.getInt("colorText", Color.WHITE);
        colorItem = p.getInt("colorItem", Color.parseColor("#FFC084FC"));

        showItems = p.getBoolean("showItems", false);
        showWeapons = p.getBoolean("showWeapons", true);
        showRareItems = p.getBoolean("showRareItems", true);
        showMeds = p.getBoolean("showMeds", true);
        showArmor = p.getBoolean("showArmor", true);
        itemMaxDistance = p.getFloat("itemMaxDistance", 150f);

        showVehicles = p.getBoolean("showVehicles", false);
        showVehicleStatus = p.getBoolean("showVehicleStatus", true);
        showPassengerCount = p.getBoolean("showPassengerCount", true);
        vehicleMaxDistance = p.getFloat("vehicleMaxDistance", 350f);

        targetFps = p.getInt("targetFps", 60);
        antiFlickerHold = p.getBoolean("antiFlickerHold", true);
        smoothTracking = p.getBoolean("smoothTracking", true);
        demoMode = p.getBoolean("demoMode", false);

        showHudTop = p.getBoolean("showHudTop", true);
        showBrandFooter = p.getBoolean("showBrandFooter", true);
        showFps = p.getBoolean("showFps", true);
        showCrosshair = p.getBoolean("showCrosshair", false);
        crosshairCross = p.getBoolean("crosshairCross", true);
        crosshairSize = p.getFloat("crosshairSize", 10f);
        menuOpacity = p.getInt("menuOpacity", 95);
    }

    public static void save(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("showBox", showBox)
                .putBoolean("cornerBox", cornerBox)
                .putBoolean("showSkeleton", showSkeleton)
                .putBoolean("showLine", showLine)
                .putBoolean("lineFromBottom", lineFromBottom)
                .putBoolean("showHead", showHead)
                .putBoolean("showHealth", showHealth)
                .putBoolean("showDistance", showDistance)
                .putFloat("maxDistance", maxDistance)
                .putInt("colorBox", colorBox)
                .putInt("colorBot", colorBot)
                .putInt("colorLine", colorLine)
                .putInt("colorHead", colorHead)
                .putInt("colorSkeleton", colorSkeleton)
                .putInt("colorText", colorText)
                .putInt("colorItem", colorItem)
                .putBoolean("showItems", showItems)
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
                .putBoolean("showBrandFooter", showBrandFooter)
                .putBoolean("showFps", showFps)
                .putBoolean("showCrosshair", showCrosshair)
                .putBoolean("crosshairCross", crosshairCross)
                .putFloat("crosshairSize", crosshairSize)
                .putInt("menuOpacity", menuOpacity)
                .apply();
    }

    public static void reset(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        load(ctx);
    }
}
