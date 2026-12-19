package com.esp;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ItemIconCache {
    private static final HashMap<Integer, String> ID_TO_FILE = new HashMap<>();
    private static final HashMap<String, String> LABEL_TO_FILE = new HashMap<>();
    private static final HashMap<String, String> LOWER_LABEL_TO_FILE = new HashMap<>();
    private static final ConcurrentHashMap<String, Bitmap> BITMAPS = new ConcurrentHashMap<>();
    private static final Set<String> MISSING = ConcurrentHashMap.newKeySet();
    private static final Set<String> LOADING = ConcurrentHashMap.newKeySet();
    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "hud-icon-dec");
        t.setPriority(Thread.MIN_PRIORITY);
        t.setDaemon(true);
        return t;
    });
    private static final int ICON_PX = 34;

    static {
        ID_TO_FILE.put(101001, "BP_Rifle_AKM_Wrapper_C.png");
        ID_TO_FILE.put(101002, "BP_Rifle_M16A4_Wrapper_C.png");
        ID_TO_FILE.put(101003, "BP_Rifle_SCAR_Wrapper_C.png");
        ID_TO_FILE.put(101004, "BP_Rifle_M416_Wrapper_C.png");
        ID_TO_FILE.put(101005, "BP_Rifle_Groza_Wrapper_C.png");
        ID_TO_FILE.put(101006, "BP_Rifle_AUG_Wrapper_C.png");
        ID_TO_FILE.put(101007, "BP_Rifle_QBZ_Wrapper_C.png");
        ID_TO_FILE.put(101008, "BP_Rifle_M762_Wrapper_C.png");
        ID_TO_FILE.put(101009, "BP_Rifle_Mk47_Wrapper_C.png");
        ID_TO_FILE.put(101010, "BP_Rifle_G36_Wrapper_C.png");
        ID_TO_FILE.put(102001, "BP_MachineGun_Uzi_Wrapper_C.png");
        ID_TO_FILE.put(102002, "BP_MachineGun_UMP9_Wrapper_C.png");
        ID_TO_FILE.put(102003, "BP_MachineGun_Vector_Wrapper_C.png");
        ID_TO_FILE.put(102004, "BP_MachineGun_TommyGun_Wrapper_C.png");
        ID_TO_FILE.put(102005, "BP_MachineGun_PP19_Wrapper_C.png");
        ID_TO_FILE.put(102007, "BP_MachineGun_MP5K_Wrapper_C.png");
        ID_TO_FILE.put(103001, "BP_Sniper_Kar98k_Wrapper_C.png");
        ID_TO_FILE.put(103002, "BP_Sniper_M24_Wrapper_C.png");
        ID_TO_FILE.put(103003, "BP_Sniper_AWM_Wrapper_C.png");
        ID_TO_FILE.put(103004, "BP_Sniper_SKS_Wrapper_C.png");
        ID_TO_FILE.put(103005, "BP_Sniper_VSS_Wrapper_C.png");
        ID_TO_FILE.put(103006, "BP_Sniper_Mini14_Wrapper_C.png");
        ID_TO_FILE.put(103007, "BP_WEP_Mk14_Pickup_C.png");
        ID_TO_FILE.put(103008, "BP_Sniper_Win94_Wrapper_C.png");
        ID_TO_FILE.put(103009, "BP_Sniper_SLR_Wrapper_C.png");
        ID_TO_FILE.put(103010, "BP_Sniper_QBU_Wrapper_C.png");
        ID_TO_FILE.put(104001, "BP_ShotGun_S686_Wrapper_C.png");
        ID_TO_FILE.put(104002, "BP_ShotGun_S1897_Wrapper_C.png");
        ID_TO_FILE.put(104003, "BP_ShotGun_S12K_Wrapper_C.png");
        ID_TO_FILE.put(104004, "BP_ShotGun_DP12_Wrapper_C.png");
        ID_TO_FILE.put(105001, "BP_Other_M249_Wrapper_C.png");
        ID_TO_FILE.put(105002, "BP_Other_DP28_Wrapper_C.png");
        ID_TO_FILE.put(106001, "BP_Pistol_P92_Wrapper_C.png");
        ID_TO_FILE.put(106002, "BP_Pistol_P1911_Wrapper_C.png");
        ID_TO_FILE.put(106003, "BP_Pistol_R1895_Wrapper_C.png");
        ID_TO_FILE.put(106004, "BP_Pistol_P18C_Wrapper_C.png");
        ID_TO_FILE.put(106005, "BP_Pistol_R45_Wrapper_C.png");
        ID_TO_FILE.put(106006, "BP_ShotGun_SawedOff_Wrapper_C.png");
        ID_TO_FILE.put(106007, "BP_Pistol_Flaregun_Wrapper_C.png");
        ID_TO_FILE.put(106008, "BP_Pistol_Vz61_Wrapper_C.png");
        ID_TO_FILE.put(106010, "BP_Pistol_DesertEagle_Wrapper_C.png");
        ID_TO_FILE.put(107001, "BP_WEP_Cowbar_Pickup_C.png");
        ID_TO_FILE.put(108001, "BP_WEP_Machete_Pickup_C.png");
        ID_TO_FILE.put(108003, "BP_WEP_Sickle_Pickup_C.png");
        ID_TO_FILE.put(108004, "BP_WEP_Pan_Pickup_C.png");
        ID_TO_FILE.put(201001, "BP_QK_Choke_Pickup_C.png");
        ID_TO_FILE.put(201003, "BP_QK_Sniper_Compensator_Pickup_C.png");
        ID_TO_FILE.put(201004, "BP_QK_Mid_FlashHider_Pickup_C.png");
        ID_TO_FILE.put(201005, "BP_QK_Sniper_FlashHider_Pickup_C.png");
        ID_TO_FILE.put(201006, "BP_QK_Mid_Suppressor_Pickup_C.png");
        ID_TO_FILE.put(201007, "BP_QK_Sniper_Suppressor_Pickup_C.png");
        ID_TO_FILE.put(201009, "BP_QK_Large_Compensator_Pickup_C.png");
        ID_TO_FILE.put(201010, "BP_QK_Large_FlashHider_Pickup_C.png");
        ID_TO_FILE.put(201011, "BP_QK_Large_Suppressor_Pickup_C.png");
        ID_TO_FILE.put(201012, "BP_QK_DuckBill_Pickup_C.png");
        ID_TO_FILE.put(202001, "BP_WB_Angled_Pickup_C.png");
        ID_TO_FILE.put(202002, "BP_WB_Vertical_Pickup_C.png");
        ID_TO_FILE.put(202004, "BP_WB_LightGrip_Pickup_C.png");
        ID_TO_FILE.put(202006, "BP_WB_ThumbGrip_Pickup_C.png");
        ID_TO_FILE.put(202007, "BP_WB_Lasersight_Pickup_C.png");
        ID_TO_FILE.put(203001, "BP_MZJ_HD_Pickup_C.png");
        ID_TO_FILE.put(203002, "BP_MZJ_QX_Pickup_C.png");
        ID_TO_FILE.put(203003, "BP_MZJ_2X_Pickup_C.png");
        ID_TO_FILE.put(203004, "BP_MZJ_4X_Pickup_C.png");
        ID_TO_FILE.put(203005, "BP_MZJ_8X_Pickup_C.png");
        ID_TO_FILE.put(203014, "BP_MZJ_3X_Pickup_C.png");
        ID_TO_FILE.put(203015, "BP_MZJ_6X_Pickup_C.png");
        ID_TO_FILE.put(204004, "BP_DJ_Mid_E_Pickup_C.png");
        ID_TO_FILE.put(204005, "BP_DJ_Mid_Q_Pickup_C.png");
        ID_TO_FILE.put(204006, "BP_DJ_Mid_EQ_Pickup_C.png");
        ID_TO_FILE.put(204007, "BP_DJ_Sniper_E_Pickup_C.png");
        ID_TO_FILE.put(204008, "BP_DJ_Sniper_Q_Pickup_C.png");
        ID_TO_FILE.put(204009, "BP_DJ_Sniper_EQ_Pickup_C.png");
        ID_TO_FILE.put(204011, "BP_DJ_Large_E_Pickup_C.png");
        ID_TO_FILE.put(204012, "BP_DJ_Large_Q_Pickup_C.png");
        ID_TO_FILE.put(204013, "BP_DJ_Large_EQ_Pickup_C.png");
        ID_TO_FILE.put(204014, "BP_ZDD_Sniper_Pickup_C.png");
        ID_TO_FILE.put(205001, "BP_QT_UZI_Pickup_C.png");
        ID_TO_FILE.put(205002, "BP_QT_A_Pickup_C.png");
        ID_TO_FILE.put(205003, "BP_QT_Sniper_Pickup_C.png");
        ID_TO_FILE.put(205004, "BP_ZDD_Crossbow_Q_Pickup_C.png");
        ID_TO_FILE.put(301001, "BP_Ammo_9mm_Pickup_C.png");
        ID_TO_FILE.put(302001, "BP_Ammo_762mm_Pickup_C.png");
        ID_TO_FILE.put(303001, "BP_Ammo_556mm_Pickup_C.png");
        ID_TO_FILE.put(304001, "BP_Ammo_12Guage_Pickup_C.png");
        ID_TO_FILE.put(305001, "BP_Ammo_45ACP_Pickup_C.png");
        ID_TO_FILE.put(306001, "BP_Ammo_300Magnum_Pickup_C.png");
        ID_TO_FILE.put(307001, "BP_Ammo_Bolt_Pickup_C.png");
        ID_TO_FILE.put(308001, "BP_Ammo_Flare_Pickup_C.png");
        ID_TO_FILE.put(403045, "PickUp_BP_Ghillie_1_C.png");
        ID_TO_FILE.put(403187, "PickUp_BP_Ghillie_2_C.png");
        ID_TO_FILE.put(403188, "PickUp_BP_Ghillie_3_C.png");
        ID_TO_FILE.put(403989, "PickUp_BP_Ghillie_4_C.png");
        ID_TO_FILE.put(501001, "PickUp_BP_Bag_Lv1_Inbox_C.png");
        ID_TO_FILE.put(501002, "PickUp_BP_Bag_Lv2_Inbox_C.png");
        ID_TO_FILE.put(501003, "PickUp_BP_Bag_Lv3_Inbox_C.png");
        ID_TO_FILE.put(501004, "PickUp_BP_Bag_Lv1_C.png");
        ID_TO_FILE.put(501005, "PickUp_BP_Bag_Lv2_C.png");
        ID_TO_FILE.put(501006, "PickUp_BP_Bag_Lv3_C.png");
        ID_TO_FILE.put(502001, "PickUp_BP_Helmet_Lv1_C.png");
        ID_TO_FILE.put(502002, "PickUp_BP_Helmet_Lv2_C.png");
        ID_TO_FILE.put(502003, "PickUp_BP_Helmet_Lv3_C.png");
        ID_TO_FILE.put(502005, "PickUp_BP_Helmet_Lv2_Inbox_C.png");
        ID_TO_FILE.put(503001, "PickUp_BP_Armor_Lv1_C.png");
        ID_TO_FILE.put(503002, "PickUp_BP_Armor_Lv2_C.png");
        ID_TO_FILE.put(503003, "PickUp_BP_Armor_Lv3_C.png");
        ID_TO_FILE.put(601001, "Drink_Pickup_C.png");
        ID_TO_FILE.put(601002, "Injection_Pickup_C.png");
        ID_TO_FILE.put(601003, "Pills_Pickup_C.png");
        ID_TO_FILE.put(601004, "Bandage_Pickup_C.png");
        ID_TO_FILE.put(601005, "Firstaid_Pickup_C.png");
        ID_TO_FILE.put(601006, "FirstAidbox_Pickup_C.png");
        ID_TO_FILE.put(602002, "BP_Grenade_Smoke_Weapon_Wrapper_C.png");
        ID_TO_FILE.put(602003, "BP_Grenade_Burn_Weapon_Wrapper_C.png");
        ID_TO_FILE.put(602004, "BP_Grenade_Shoulei_Weapon_Wrapper_C.png");
        ID_TO_FILE.put(602005, "BP_Grenade_Apple_Weapon_Wrapper_C.png");
        ID_TO_FILE.put(603001, "GasCan_Destructible_Pickup_C.png");
        LABEL_TO_FILE.put(".300 Mag", "BP_Ammo_300Magnum_Pickup_C.png");
        LABEL_TO_FILE.put(".45 ACP", "BP_Ammo_45ACP_Pickup_C.png");
        LABEL_TO_FILE.put("12 Gauge", "BP_Ammo_12Guage_Pickup_C.png");
        LABEL_TO_FILE.put("2x Scope", "BP_MZJ_2X_Pickup_C.png");
        LABEL_TO_FILE.put("3x Scope", "BP_MZJ_3X_Pickup_C.png");
        LABEL_TO_FILE.put("4x Scope", "BP_MZJ_4X_Pickup_C.png");
        LABEL_TO_FILE.put("5.56mm", "BP_Ammo_556mm_Pickup_C.png");
        LABEL_TO_FILE.put("6x Scope", "BP_MZJ_6X_Pickup_C.png");
        LABEL_TO_FILE.put("7.62mm", "BP_Ammo_762mm_Pickup_C.png");
        LABEL_TO_FILE.put("8x Scope", "BP_MZJ_8X_Pickup_C.png");
        LABEL_TO_FILE.put("9mm", "BP_Ammo_9mm_Pickup_C.png");
        LABEL_TO_FILE.put("AKM", "BP_Rifle_AKM_Wrapper_C.png");
        LABEL_TO_FILE.put("AR Compensator", "BP_QK_Large_Compensator_Pickup_C.png");
        LABEL_TO_FILE.put("AR Ext. Mag", "BP_DJ_Large_E_Pickup_C.png");
        LABEL_TO_FILE.put("AR Ext. QD", "BP_DJ_Large_EQ_Pickup_C.png");
        LABEL_TO_FILE.put("AR Flash Hider", "BP_QK_Large_FlashHider_Pickup_C.png");
        LABEL_TO_FILE.put("AR QD Mag", "BP_DJ_Large_Q_Pickup_C.png");
        LABEL_TO_FILE.put("AR Suppressor", "BP_QK_Large_Suppressor_Pickup_C.png");
        LABEL_TO_FILE.put("AUG", "BP_Rifle_AUG_Wrapper_C.png");
        LABEL_TO_FILE.put("AWM", "BP_Sniper_AWM_Wrapper_C.png");
        LABEL_TO_FILE.put("Adrenaline", "Injection_Pickup_C.png");
        LABEL_TO_FILE.put("Angled Grip", "BP_WB_Angled_Pickup_C.png");
        LABEL_TO_FILE.put("Apple", "BP_Grenade_Apple_Weapon_Wrapper_C.png");
        LABEL_TO_FILE.put("Bag Lv1", "PickUp_BP_Bag_Lv1_C.png");
        LABEL_TO_FILE.put("Bag Lv2", "PickUp_BP_Bag_Lv2_C.png");
        LABEL_TO_FILE.put("Bag Lv3", "PickUp_BP_Bag_Lv3_C.png");
        LABEL_TO_FILE.put("Bandage", "Bandage_Pickup_C.png");
        LABEL_TO_FILE.put("Bullet Loops", "BP_ZDD_Sniper_Pickup_C.png");
        LABEL_TO_FILE.put("Cheek Pad", "BP_QT_Sniper_Pickup_C.png");
        LABEL_TO_FILE.put("Choke", "BP_QK_Choke_Pickup_C.png");
        LABEL_TO_FILE.put("Crossbow", "BP_Other_CrossBow_Wrapper_C.png");
        LABEL_TO_FILE.put("Crossbow Bolt", "BP_Ammo_Bolt_Pickup_C.png");
        LABEL_TO_FILE.put("Crowbar", "BP_WEP_Cowbar_Pickup_C.png");
        LABEL_TO_FILE.put("DBS", "BP_ShotGun_DP12_Wrapper_C.png");
        LABEL_TO_FILE.put("DP28", "BP_Other_DP28_Wrapper_C.png");
        LABEL_TO_FILE.put("Deagle", "BP_Pistol_DesertEagle_Wrapper_C.png");
        LABEL_TO_FILE.put("Duckbill", "BP_QK_DuckBill_Pickup_C.png");
        LABEL_TO_FILE.put("Energy Drink", "Drink_Pickup_C.png");
        LABEL_TO_FILE.put("First Aid", "Firstaid_Pickup_C.png");
        LABEL_TO_FILE.put("Flaregun", "BP_Pistol_Flaregun_Wrapper_C.png");
        LABEL_TO_FILE.put("G36C", "BP_Rifle_G36_Wrapper_C.png");
        LABEL_TO_FILE.put("Gas Can", "GasCan_Destructible_Pickup_C.png");
        LABEL_TO_FILE.put("Ghillie Arctic", "PickUp_BP_Ghillie_4_C.png");
        LABEL_TO_FILE.put("Ghillie Desert", "PickUp_BP_Ghillie_2_C.png");
        LABEL_TO_FILE.put("Ghillie Wood", "PickUp_BP_Ghillie_1_C.png");
        LABEL_TO_FILE.put("Grenade", "BP_Grenade_Shoulei_Weapon_Wrapper_C.png");
        LABEL_TO_FILE.put("Groza", "BP_Rifle_Groza_Wrapper_C.png");
        LABEL_TO_FILE.put("Half Grip", "BP_WB_HalfGrip_Pickup_C.png");
        LABEL_TO_FILE.put("Helmet Lv1", "PickUp_BP_Helmet_Lv1_C.png");
        LABEL_TO_FILE.put("Helmet Lv2", "PickUp_BP_Helmet_Lv2_C.png");
        LABEL_TO_FILE.put("Helmet Lv3", "PickUp_BP_Helmet_Lv3_C.png");
        LABEL_TO_FILE.put("Holo", "BP_MZJ_QX_Pickup_C.png");
        LABEL_TO_FILE.put("Kar98k", "BP_Sniper_Kar98k_Wrapper_C.png");
        LABEL_TO_FILE.put("Laser Sight", "BP_WB_Lasersight_Pickup_C.png");
        LABEL_TO_FILE.put("Light Grip", "BP_WB_LightGrip_Pickup_C.png");
        LABEL_TO_FILE.put("M16A4", "BP_Rifle_M16A4_Wrapper_C.png");
        LABEL_TO_FILE.put("M24", "BP_Sniper_M24_Wrapper_C.png");
        LABEL_TO_FILE.put("M249", "BP_Other_M249_Wrapper_C.png");
        LABEL_TO_FILE.put("M416", "BP_Rifle_M416_Wrapper_C.png");
        LABEL_TO_FILE.put("M762", "BP_Rifle_M762_Wrapper_C.png");
        LABEL_TO_FILE.put("MP5K", "BP_MachineGun_MP5K_Wrapper_C.png");
        LABEL_TO_FILE.put("Machete", "BP_WEP_Machete_Pickup_C.png");
        LABEL_TO_FILE.put("Medkit", "FirstAidbox_Pickup_C.png");
        LABEL_TO_FILE.put("Mini14", "BP_Sniper_Mini14_Wrapper_C.png");
        LABEL_TO_FILE.put("Mk14", "BP_WEP_Mk14_Pickup_C.png");
        LABEL_TO_FILE.put("Mk47", "BP_Rifle_Mk47_Wrapper_C.png");
        LABEL_TO_FILE.put("Molotof", "BP_Grenade_Burn_Weapon_Wrapper_C.png");
        LABEL_TO_FILE.put("P18C", "BP_Pistol_P18C_Wrapper_C.png");
        LABEL_TO_FILE.put("P1911", "BP_Pistol_P1911_Wrapper_C.png");
        LABEL_TO_FILE.put("P92", "BP_Pistol_P92_Wrapper_C.png");
        LABEL_TO_FILE.put("PP-19", "BP_MachineGun_PP19_Wrapper_C.png");
        LABEL_TO_FILE.put("Painkiller", "Pills_Pickup_C.png");
        LABEL_TO_FILE.put("Pan", "BP_WEP_Pan_Pickup_C.png");
        LABEL_TO_FILE.put("QBU", "BP_Sniper_QBU_Wrapper_C.png");
        LABEL_TO_FILE.put("QBZ", "BP_Rifle_QBZ_Wrapper_C.png");
        LABEL_TO_FILE.put("Quiver", "BP_ZDD_Crossbow_Q_Pickup_C.png");
        LABEL_TO_FILE.put("R1895", "BP_Pistol_R1895_Wrapper_C.png");
        LABEL_TO_FILE.put("R45", "BP_Pistol_R45_Wrapper_C.png");
        LABEL_TO_FILE.put("Red Dot", "BP_MZJ_HD_Pickup_C.png");
        LABEL_TO_FILE.put("S12K", "BP_ShotGun_S12K_Wrapper_C.png");
        LABEL_TO_FILE.put("S1897", "BP_ShotGun_S1897_Wrapper_C.png");
        LABEL_TO_FILE.put("S686", "BP_ShotGun_S686_Wrapper_C.png");
        LABEL_TO_FILE.put("SCAR-L", "BP_Rifle_SCAR_Wrapper_C.png");
        LABEL_TO_FILE.put("SKS", "BP_Sniper_SKS_Wrapper_C.png");
        LABEL_TO_FILE.put("SLR", "BP_Sniper_SLR_Wrapper_C.png");
        LABEL_TO_FILE.put("SMG Compensator", "BP_QK_Mid_Compensator_Pickup_C.png");
        LABEL_TO_FILE.put("SMG Ext. Mag", "BP_DJ_Mid_E_Pickup_C.png");
        LABEL_TO_FILE.put("SMG Ext. QD", "BP_DJ_Mid_EQ_Pickup_C.png");
        LABEL_TO_FILE.put("SMG Flash Hider", "BP_QK_Mid_FlashHider_Pickup_C.png");
        LABEL_TO_FILE.put("SMG QD Mag", "BP_DJ_Mid_Q_Pickup_C.png");
        LABEL_TO_FILE.put("SMG Suppressor", "BP_QK_Mid_Suppressor_Pickup_C.png");
        LABEL_TO_FILE.put("SR Compensator", "BP_QK_Sniper_Compensator_Pickup_C.png");
        LABEL_TO_FILE.put("SR Ext. Mag", "BP_DJ_Sniper_E_Pickup_C.png");
        LABEL_TO_FILE.put("SR Ext. QD", "BP_DJ_Sniper_EQ_Pickup_C.png");
        LABEL_TO_FILE.put("SR Flash Hider", "BP_QK_Sniper_FlashHider_Pickup_C.png");
        LABEL_TO_FILE.put("SR QD Mag", "BP_DJ_Sniper_Q_Pickup_C.png");
        LABEL_TO_FILE.put("SR Suppressor", "BP_QK_Sniper_Suppressor_Pickup_C.png");
        LABEL_TO_FILE.put("SawedOff", "BP_ShotGun_SawedOff_Wrapper_C.png");
        LABEL_TO_FILE.put("Sickle", "BP_WEP_Sickle_Pickup_C.png");
        LABEL_TO_FILE.put("Smoke", "BP_Grenade_Smoke_Weapon_Wrapper_C.png");
        LABEL_TO_FILE.put("Tact. Stock", "BP_QT_A_Pickup_C.png");
        LABEL_TO_FILE.put("Thumb Grip", "BP_WB_ThumbGrip_Pickup_C.png");
        LABEL_TO_FILE.put("TommyGun", "BP_MachineGun_TommyGun_Wrapper_C.png");
        LABEL_TO_FILE.put("UMP45", "BP_MachineGun_UMP9_Wrapper_C.png");
        LABEL_TO_FILE.put("UZI Stock", "BP_QT_UZI_Pickup_C.png");
        LABEL_TO_FILE.put("Uzi", "BP_MachineGun_Uzi_Wrapper_C.png");
        LABEL_TO_FILE.put("VSS", "BP_Sniper_VSS_Wrapper_C.png");
        LABEL_TO_FILE.put("Vector", "BP_MachineGun_Vector_Wrapper_C.png");
        LABEL_TO_FILE.put("Vertical Grip", "BP_WB_Vertical_Pickup_C.png");
        LABEL_TO_FILE.put("Vest Lv1", "PickUp_BP_Armor_Lv1_C.png");
        LABEL_TO_FILE.put("Vest Lv2", "PickUp_BP_Armor_Lv2_C.png");
        LABEL_TO_FILE.put("Vest Lv3", "PickUp_BP_Armor_Lv3_C.png");
        LABEL_TO_FILE.put("Vz61", "BP_Pistol_Vz61_Wrapper_C.png");
        LABEL_TO_FILE.put("Win94", "BP_Sniper_Win94_Wrapper_C.png");
        LABEL_TO_FILE.put("Molotov", "BP_Grenade_Burn_Weapon_Wrapper_C.png");
        LABEL_TO_FILE.put("Frag Grenade", "BP_Grenade_Shoulei_Weapon_Wrapper_C.png");
        LABEL_TO_FILE.put("MedKit", "FirstAidbox_Pickup_C.png");
        LABEL_TO_FILE.put("UZI", "BP_MachineGun_Uzi_Wrapper_C.png");
        LABEL_TO_FILE.put("DP-28", "BP_Other_DP28_Wrapper_C.png");
        LABEL_TO_FILE.put("Thompson", "BP_MachineGun_TommyGun_Wrapper_C.png");

        for (java.util.Map.Entry<String, String> e : LABEL_TO_FILE.entrySet()) {
            LOWER_LABEL_TO_FILE.put(e.getKey().toLowerCase(java.util.Locale.US), e.getValue());
        }
    }

    private ItemIconCache() {}

    private static int calcInSampleSize(int rawW, int rawH, int reqPx) {
        int sample = 1;
        while ((rawW / (sample * 2)) >= reqPx && (rawH / (sample * 2)) >= reqPx) {
            sample *= 2;
        }
        return sample;
    }

    public static void trimMemory() {
        BITMAPS.clear();
    }

    public static Bitmap getIcon(Context ctx, int itemId, String label) {
        String file = (itemId > 0) ? ID_TO_FILE.get(itemId) : null;
        if (file == null && label != null) {
            file = LABEL_TO_FILE.get(label);
            if (file == null) {
                file = LOWER_LABEL_TO_FILE.get(label.toLowerCase(java.util.Locale.US));
            }
        }
        if (file == null) return null;
        Bitmap cached = BITMAPS.get(file);
        if (cached != null) return cached;
        if (MISSING.contains(file)) return null;

        // Non-blocking async decode on background thread so onDraw() NEVER stalls the UI thread!
        if (LOADING.add(file)) {
            final Context appCtx = ctx.getApplicationContext();
            final String fName = file;
            DECODER.execute(() -> {
                try {
                    AssetManager am = appCtx.getAssets();
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    try (InputStream bs = am.open("item_icons/" + fName)) {
                        BitmapFactory.decodeStream(bs, null, bounds);
                    }
                    try (InputStream is = am.open("item_icons/" + fName)) {
                        BitmapFactory.Options opts = new BitmapFactory.Options();
                        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                        opts.inSampleSize = calcInSampleSize(bounds.outWidth, bounds.outHeight, ICON_PX);
                        Bitmap raw = BitmapFactory.decodeStream(is, null, opts);
                        if (raw != null) {
                            Bitmap scaled = Bitmap.createScaledBitmap(raw, ICON_PX, ICON_PX, true);
                            if (scaled != raw) raw.recycle();
                            BITMAPS.put(fName, scaled);
                            LOADING.remove(fName);
                            return;
                        }
                    }
                } catch (Throwable ignored) {}
                MISSING.add(fName);
                LOADING.remove(fName);
            });
        }
        return null;
    }

    public static Bitmap getVehicleIcon(Context ctx, String label) {
        if (label == null || label.isEmpty()) return null;
        String low = label.toLowerCase(java.util.Locale.US);
        String key = "veh:" + low;
        Bitmap cached = BITMAPS.get(key);
        if (cached != null) return cached;
        if (MISSING.contains(key)) return null;

        String resName = null;
        if (low.contains("uaz")) resName = "uaz";
        else if (low.contains("dacia")) resName = "dacia";
        else if (low.contains("buggy")) resName = "buggy";
        else if (low.contains("mirado")) resName = "mirado";
        else if (low.contains("rony")) resName = "rony";
        else if (low.contains("pickup")) resName = "pickup";
        else if (low.contains("sidecar")) resName = "motocycle_cart";
        else if (low.contains("bike")) resName = "motocycle";
        else if (low.contains("scooter")) resName = "scooter";
        else if (low.contains("tuk")) resName = "tuktuk";
        else if (low.contains("snowbike")) resName = "snowbike";
        else if (low.contains("snowmobile")) resName = "snow_mobile";
        else if (low.contains("aquarail")) resName = "aquarail";
        else if (low.contains("boat")) resName = "big_boat";
        else if (low.contains("brdm")) resName = "brdm";
        else if (low.contains("minibus")) resName = "mini_bus";
        else if (low.contains("niva")) resName = "lada_niva";
        else if (low.contains("glider") || low.contains("plane")) resName = "plane";

        if (resName == null) {
            MISSING.add(key);
            return null;
        }
        if (LOADING.add(key)) {
            final Context appCtx = ctx.getApplicationContext();
            final String rName = resName;
            final String k = key;
            DECODER.execute(() -> {
                try {
                    int resId = appCtx.getResources().getIdentifier(rName, "drawable", appCtx.getPackageName());
                    if (resId != 0) {
                        BitmapFactory.Options bounds = new BitmapFactory.Options();
                        bounds.inJustDecodeBounds = true;
                        BitmapFactory.decodeResource(appCtx.getResources(), resId, bounds);
                        BitmapFactory.Options opts = new BitmapFactory.Options();
                        opts.inSampleSize = calcInSampleSize(bounds.outWidth, bounds.outHeight, ICON_PX);
                        Bitmap raw = BitmapFactory.decodeResource(appCtx.getResources(), resId, opts);
                        if (raw != null) {
                            Bitmap scaled = Bitmap.createScaledBitmap(raw, ICON_PX, ICON_PX, true);
                            if (scaled != raw) raw.recycle();
                            BITMAPS.put(k, scaled);
                            LOADING.remove(k);
                            return;
                        }
                    }
                } catch (Throwable ignored) {}
                MISSING.add(k);
                LOADING.remove(k);
            });
        }
        return null;
    }
}
