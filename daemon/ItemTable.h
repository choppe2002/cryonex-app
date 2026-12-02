#pragma once
#include <cstdint>
#include <cstring>
#include <string>
#include <cctype>

struct ItemDef {
    int32_t id;
    uint8_t cat;
    const char* key;
    const char* label;
};

inline std::string ToLowerAscii(const std::string& s) {
    std::string out = s;
    for (char& c : out) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return out;
}

inline bool LookupItemById(int32_t id, uint8_t& outCat, char outLabel[19]) {
    if (id <= 0) return false;
    static constexpr ItemDef kById[] = {
        {101001, 0, "", "AKM"},
        {101002, 0, "", "M16A4"},
        {101003, 0, "", "SCAR-L"},
        {101004, 0, "", "M416"},
        {101005, 1, "", "Groza"},
        {101006, 1, "", "AUG"},
        {101007, 0, "", "QBZ"},
        {101008, 0, "", "M762"},
        {101009, 0, "", "Mk47"},
        {101010, 0, "", "G36C"},
        {102001, 0, "", "Uzi"},
        {102002, 0, "", "UMP45"},
        {102003, 0, "", "Vector"},
        {102004, 0, "", "TommyGun"},
        {102005, 0, "", "PP-19"},
        {102007, 0, "", "MP5K"},
        {103001, 1, "", "Kar98k"},
        {103002, 1, "", "M24"},
        {103003, 1, "", "AWM"},
        {103004, 0, "", "SKS"},
        {103005, 0, "", "VSS"},
        {103006, 0, "", "Mini14"},
        {103007, 1, "", "Mk14"},
        {103008, 0, "", "Win94"},
        {103009, 0, "", "SLR"},
        {103010, 0, "", "QBU"},
        {104001, 0, "", "S686"},
        {104002, 0, "", "S1897"},
        {104003, 0, "", "S12K"},
        {104004, 0, "", "DBS"},
        {105001, 0, "", "M249"},
        {105002, 0, "", "DP28"},
        {106001, 0, "", "P92"},
        {106002, 0, "", "P1911"},
        {106003, 0, "", "R1895"},
        {106004, 0, "", "P18C"},
        {106005, 0, "", "R45"},
        {106006, 0, "", "SawedOff"},
        {106007, 1, "", "Flaregun"},
        {106008, 0, "", "Vz61"},
        {106010, 0, "", "Deagle"},
        {107001, 0, "", "Crowbar"},
        {108001, 0, "", "Machete"},
        {108003, 0, "", "Sickle"},
        {108004, 0, "", "Pan"},
        {201001, 3, "", "Choke"},
        {201002, 3, "", "SMG Compensator"},
        {201003, 3, "", "SR Compensator"},
        {201004, 3, "", "SMG Flash Hider"},
        {201005, 3, "", "SR Flash Hider"},
        {201006, 3, "", "SMG Suppressor"},
        {201007, 3, "", "SR Suppressor"},
        {201009, 3, "", "AR Compensator"},
        {201010, 3, "", "AR Flash Hider"},
        {201011, 3, "", "AR Suppressor"},
        {201012, 3, "", "Duckbill"},
        {202001, 3, "", "Angled Grip"},
        {202002, 3, "", "Vertical Grip"},
        {202004, 3, "", "Light Grip"},
        {202006, 3, "", "Thumb Grip"},
        {202007, 3, "", "Laser Sight"},
        {203001, 3, "", "Red Dot"},
        {203002, 3, "", "Holo"},
        {203003, 3, "", "2x Scope"},
        {203004, 3, "", "4x Scope"},
        {203005, 3, "", "8x Scope"},
        {203014, 3, "", "3x Scope"},
        {203015, 3, "", "6x Scope"},
        {204004, 3, "", "SMG Ext. Mag"},
        {204005, 3, "", "SMG QD Mag"},
        {204006, 3, "", "SMG Ext. QD"},
        {204007, 3, "", "SR Ext. Mag"},
        {204008, 3, "", "SR QD Mag"},
        {204009, 3, "", "SR Ext. QD"},
        {204011, 3, "", "AR Ext. Mag"},
        {204012, 3, "", "AR QD Mag"},
        {204013, 3, "", "AR Ext. QD"},
        {204014, 3, "", "Bullet Loops"},
        {205001, 3, "", "UZI Stock"},
        {205002, 3, "", "Tact. Stock"},
        {205003, 3, "", "Cheek Pad"},
        {205004, 3, "", "Quiver"},
        {301001, 0, "", "9mm"},
        {302001, 0, "", "7.62mm"},
        {303001, 0, "", "5.56mm"},
        {304001, 0, "", "12 Gauge"},
        {305001, 0, "", ".45 ACP"},
        {306001, 1, "", ".300 Mag"},
        {307001, 0, "", "Crossbow Bolt"},
        {308001, 1, "", "Flaregun"},
        {403045, 1, "", "Ghillie Wood"},
        {403187, 1, "", "Ghillie Desert"},
        {403188, 1, "", "Ghillie Desert"},
        {403989, 1, "", "Ghillie Arctic"},
        {501001, 3, "", "Bag Lv1"},
        {501002, 3, "", "Bag Lv2"},
        {501003, 3, "", "Bag Lv3"},
        {501004, 3, "", "Bag Lv1"},
        {501005, 3, "", "Bag Lv2"},
        {501006, 3, "", "Bag Lv3"},
        {502001, 3, "", "Helmet Lv1"},
        {502002, 3, "", "Helmet Lv2"},
        {502003, 3, "", "Helmet Lv3"},
        {502005, 3, "", "Helmet Lv2"},
        {503001, 3, "", "Vest Lv1"},
        {503002, 3, "", "Vest Lv2"},
        {503003, 3, "", "Vest Lv3"},
        {601001, 2, "", "Energy Drink"},
        {601002, 2, "", "Adrenaline"},
        {601003, 2, "", "Painkiller"},
        {601004, 2, "", "Bandage"},
        {601005, 2, "", "First Aid"},
        {601006, 2, "", "Medkit"},
        {602002, 0, "", "Smoke"},
        {602003, 0, "", "Molotof"},
        {602004, 0, "", "Grenade"},
        {602005, 0, "", "Apple"},
        {603001, 0, "", "Gas Can"},
        {3000312, 0, "", "GameCoin"},
    };
    for (const auto& d : kById) {
        if (d.id == id) {
            outCat = d.cat;
            strncpy(outLabel, d.label, 18);
            outLabel[18] = '\0';
            return true;
        }
    }
    return false;
}

inline bool LookupItemByClassLower(const std::string& lowerName, uint8_t& outCat, char outLabel[19], int32_t& outId) {
    static constexpr ItemDef kByCls[] = {
        {602004, 0, "bp_grenade_shoulei_weapon_wrapper", "Grenade"},
        {201003, 3, "bp_qk_sniper_compensator_pickup", "SR Compensator"},
        {602002, 0, "bp_grenade_smoke_weapon_wrapper", "Smoke"},
        {602005, 0, "bp_grenade_apple_weapon_wrapper", "Apple"},
        {102004, 0, "bp_machinegun_tommygun_wrapper", "TommyGun"},
        {201009, 3, "bp_qk_large_compensator_pickup", "AR Compensator"},
        {201005, 3, "bp_qk_sniper_flashhider_pickup", "SR Flash Hider"},
        {201007, 3, "bp_qk_sniper_suppressor_pickup", "SR Suppressor"},
        {602003, 0, "bp_grenade_burn_weapon_wrapper", "Molotof"},
        {106010, 0, "bp_pistol_deserteagle_wrapper", "Deagle"},
        {201010, 3, "bp_qk_large_flashhider_pickup", "AR Flash Hider"},
        {201011, 3, "bp_qk_large_suppressor_pickup", "AR Suppressor"},
        {102003, 0, "bp_machinegun_vector_wrapper", "Vector"},
        {201004, 3, "bp_qk_mid_compensator_pickup", "SMG Compensator"},
        {106006, 0, "bp_shotgun_sawedoff_wrapper", "SawedOff"},
        {201004, 3, "bp_qk_mid_flashhider_pickup", "SMG Flash Hider"},
        {201006, 3, "bp_qk_mid_suppressor_pickup", "SMG Suppressor"},
        {201002, 3, "bp_qk_mid_compensator_inbox", "SMG Compensator"},
        {102005, 0, "bp_machinegun_pp19_wrapper", "PP-19"},
        {102007, 0, "bp_machinegun_mp5k_wrapper", "MP5K"},
        {102002, 0, "bp_machinegun_ump9_wrapper", "UMP45"},
        {106007, 1, "bp_pistol_flaregun_wrapper", "Flaregun"},
        {603001, 0, "gascan_destructible_pickup", "Gas Can"},
        {502005, 3, "pickup_bp_helmet_lv2_inbox", "Helmet Lv2"},
        {102001, 0, "bp_machinegun_uzi_wrapper", "Uzi"},
        {107001, 0, "bp_other_crossbow_wrapper", "Crossbow"},
        {103006, 0, "bp_sniper_mini14_wrapper", "Mini14"},
        {103001, 1, "bp_sniper_kar98k_wrapper", "Kar98k"},
        {104002, 0, "bp_shotgun_s1897_wrapper", "S1897"},
        {306001, 1, "bp_ammo_300magnum_pickup", ".300 Mag"},
        {205004, 3, "bp_zdd_crossbow_q_pickup", "Quiver"},
        {103008, 0, "bp_sniper_win94_wrapper", "Win94"},
        {104003, 0, "bp_shotgun_s12k_wrapper", "S12K"},
        {104004, 0, "bp_shotgun_dp12_wrapper", "DBS"},
        {104001, 0, "bp_shotgun_s686_wrapper", "S686"},
        {106003, 0, "bp_pistol_r1895_wrapper", "R1895"},
        {106002, 0, "bp_pistol_p1911_wrapper", "P1911"},
        {202007, 3, "bp_wb_lasersight_pickup", "Laser Sight"},
        {0, 1, "airdroplistwrapperactor", "AirDrop"},
        {501003, 3, "pickup_bp_bag_lv3_inbox", "Bag Lv3"},
        {501002, 3, "pickup_bp_bag_lv2_inbox", "Bag Lv2"},
        {501001, 3, "pickup_bp_bag_lv1_inbox", "Bag Lv1"},
        {101002, 0, "bp_rifle_m16a4_wrapper", "M16A4"},
        {101005, 1, "bp_rifle_groza_wrapper", "Groza"},
        {106008, 0, "bp_pistol_vz61_wrapper", "Vz61"},
        {106004, 0, "bp_pistol_p18c_wrapper", "P18C"},
        {304001, 0, "bp_ammo_12guage_pickup", "12 Gauge"},
        {204009, 3, "bp_dj_sniper_eq_pickup", "SR Ext. QD"},
        {502002, 3, "pickup_bp_helmet_lv2_b", "Helmet Lv2"},
        {502001, 3, "pickup_bp_helmet_lv1_b", "Helmet Lv1"},
        {502003, 3, "pickup_bp_helmet_lv3_b", "Helmet Lv3"},
        {202006, 3, "bp_wb_thumbgrip_pickup", "Thumb Grip"},
        {202004, 3, "bp_wb_lightgrip_pickup", "Light Grip"},
        {0, 0, "playerdeadinventorybox", "Death Box"},
        {0, 0, "pickuplistwrapperactor", "Loot Box"},
        {103003, 1, "bp_sniper_awm_wrapper", "AWM"},
        {103010, 0, "bp_sniper_qbu_wrapper", "QBU"},
        {103009, 0, "bp_sniper_slr_wrapper", "SLR"},
        {103004, 0, "bp_sniper_sks_wrapper", "SKS"},
        {103002, 1, "bp_sniper_m24_wrapper", "M24"},
        {103005, 0, "bp_sniper_vss_wrapper", "VSS"},
        {101008, 0, "bp_rifle_m762_wrapper", "M762"},
        {101003, 0, "bp_rifle_scar_wrapper", "SCAR-L"},
        {101004, 0, "bp_rifle_m416_wrapper", "M416"},
        {101009, 0, "bp_rifle_mk47_wrapper", "Mk47"},
        {106001, 0, "bp_pistol_p92_wrapper", "P92"},
        {106005, 0, "bp_pistol_r45_wrapper", "R45"},
        {108001, 0, "bp_wep_machete_pickup", "Machete"},
        {201012, 3, "bp_qk_duckbill_pickup", "Duckbill"},
        {204007, 3, "bp_dj_sniper_e_pickup", "SR Ext. Mag"},
        {204008, 3, "bp_dj_sniper_q_pickup", "SR QD Mag"},
        {204013, 3, "bp_dj_large_eq_pickup", "AR Ext. QD"},
        {105002, 0, "bp_other_dp28_wrapper", "DP28"},
        {105001, 0, "bp_other_m249_wrapper", "M249"},
        {503002, 3, "pickup_bp_armor_lv2_b", "Vest Lv2"},
        {503001, 3, "pickup_bp_armor_lv1_b", "Vest Lv1"},
        {503003, 3, "pickup_bp_armor_lv3_b", "Vest Lv3"},
        {0, 3, "bp_wb_halfgrip_pickup", "Half Grip"},
        {202002, 3, "bp_wb_vertical_pickup", "Vertical Grip"},
        {101010, 0, "bp_rifle_g36_wrapper", "G36C"},
        {101007, 0, "bp_rifle_qbz_wrapper", "QBZ"},
        {101001, 0, "bp_rifle_akm_wrapper", "AKM"},
        {101006, 1, "bp_rifle_aug_wrapper", "AUG"},
        {108003, 0, "bp_wep_sickle_pickup", "Sickle"},
        {107001, 0, "bp_wep_cowbar_pickup", "Crowbar"},
        {302001, 0, "bp_ammo_762mm_pickup", "7.62mm"},
        {305001, 0, "bp_ammo_45acp_pickup", ".45 ACP"},
        {303001, 0, "bp_ammo_556mm_pickup", "5.56mm"},
        {204012, 3, "bp_dj_large_q_pickup", "AR QD Mag"},
        {204011, 3, "bp_dj_large_e_pickup", "AR Ext. Mag"},
        {204014, 3, "bp_zdd_sniper_pickup", "Bullet Loops"},
        {502002, 3, "pickup_bp_helmet_lv2", "Helmet Lv2"},
        {502001, 3, "pickup_bp_helmet_lv1", "Helmet Lv1"},
        {502003, 3, "pickup_bp_helmet_lv3", "Helmet Lv3"},
        {0, 0, "bp_grenade_colorball", "ColorBall"},
        {308001, 1, "bp_ammo_flare_pickup", "Flaregun"},
        {307001, 0, "bp_ammo_bolt_pickup", "Crossbow Bolt"},
        {205003, 3, "bp_qt_sniper_pickup", "Cheek Pad"},
        {204006, 3, "bp_dj_mid_eq_pickup", "SMG Ext. QD"},
        {501006, 3, "pickup_bp_bag_lv3_b", "Bag Lv3"},
        {501004, 3, "pickup_bp_bag_lv1_b", "Bag Lv1"},
        {501005, 3, "pickup_bp_bag_lv2_b", "Bag Lv2"},
        {503002, 3, "pickup_bp_armor_lv2", "Vest Lv2"},
        {503001, 3, "pickup_bp_armor_lv1", "Vest Lv1"},
        {503003, 3, "pickup_bp_armor_lv3", "Vest Lv3"},
        {202001, 3, "bp_wb_angled_pickup", "Angled Grip"},
        {403989, 1, "pickup_bp_ghillie_4", "Ghillie Arctic"},
        {403045, 1, "pickup_bp_ghillie_1", "Ghillie Wood"},
        {403187, 1, "pickup_bp_ghillie_2", "Ghillie Desert"},
        {403188, 1, "pickup_bp_ghillie_3", "Ghillie Desert"},
        {103007, 1, "bp_wep_mk14_pickup", "Mk14"},
        {301001, 0, "bp_ammo_9mm_pickup", "9mm"},
        {201001, 3, "bp_qk_choke_pickup", "Choke"},
        {204004, 3, "bp_dj_mid_e_pickup", "SMG Ext. Mag"},
        {204005, 3, "bp_dj_mid_q_pickup", "SMG QD Mag"},
        {0, 5, "bp_grenade_shoulei", "Bomb!"},
        {3000312, 0, "bp_gamecoin_pickup", "GameCoin"},
        {0, 0, "bp_blindboxmachine", "BlindBoxMachine"},
        {0, 0, "bp_minigamemachine", "MiniGameMachine"},
        {601006, 2, "firstaidbox_pickup", "Medkit"},
        {108004, 0, "bp_wep_pan_pickup", "Pan"},
        {501006, 3, "pickup_bp_bag_lv3", "Bag Lv3"},
        {501004, 3, "pickup_bp_bag_lv1", "Bag Lv1"},
        {501005, 3, "pickup_bp_bag_lv2", "Bag Lv2"},
        {205001, 3, "bp_qt_uzi_pickup", "UZI Stock"},
        {203005, 3, "bp_mzj_8x_pickup", "8x Scope"},
        {203003, 3, "bp_mzj_2x_pickup", "2x Scope"},
        {203001, 3, "bp_mzj_hd_pickup", "Red Dot"},
        {203014, 3, "bp_mzj_3x_pickup", "3x Scope"},
        {203002, 3, "bp_mzj_qx_pickup", "Holo"},
        {203015, 3, "bp_mzj_6x_pickup", "6x Scope"},
        {203004, 3, "bp_mzj_4x_pickup", "4x Scope"},
        {602002, 5, "bp_grenade_smoke", "Smoke!"},
        {601002, 2, "injection_pickup", "Adrenaline"},
        {0, 5, "bp_grenade_burn", "Burn!"},
        {601005, 2, "firstaid_pickup", "First Aid"},
        {205002, 3, "bp_qt_a_pickup", "Tact. Stock"},
        {601004, 2, "bandage_pickup", "Bandage"},
        {103003, 1, "bp_sniper_awm", "AWM"},
        {0, 1, "bp_airdropbox", "AirDrop"},
        {101006, 1, "bp_rifle_aug", "AUG"},
        {601003, 2, "pills_pickup", "Painkiller"},
        {601001, 2, "drink_pickup", "Energy Drink"},
        {101013, 0, "honeybadger", "HoneyBadger"},
        {108004, 0, "bp_wep_pan", "Pan"},
        {0, 1, "airdrop", "AirDrop"},
        {602003, 0, "molotov", "Molotov"},
        {602004, 0, "shoulei", "Frag Grenade"},
        {101012, 1, "famas", "FAMAS"},
        {101102, 0, "ace32", "ACE32"},
        {102002, 0, "ump45", "UMP45"},
        {103012, 1, "amr", "AMR"},
        {102105, 1, "p90", "P90"},
        {105010, 1, "mg3", "MG3"},
        {104004, 0, "dbs", "DBS"},
    };
    for (const auto& d : kByCls) {
        if (lowerName.find(d.key) != std::string::npos) {
            outCat = d.cat;
            outId = d.id;
            strncpy(outLabel, d.label, 18);
            outLabel[18] = '\0';
            return true;
        }
    }
    return false;
}

inline void CleanWeaponName(const std::string& rawName, char out[20]) {
    std::string low = ToLowerAscii(rawName);
    uint8_t cat = 0; int32_t id = 0; char tmp[19]{};
    if (LookupItemByClassLower(low, cat, tmp, id)) {
        strncpy(out, tmp, 19); out[19] = '\0';
        return;
    }
    // Shorten fallback BP_Rifle_M416_C -> M416
    std::string s = rawName;
    if (s.rfind("BP_", 0) == 0) s = s.substr(3);
    for (const char* pfx : {"Rifle_", "Sniper_", "MachineGun_", "ShotGun_", "Pistol_", "Other_", "WEP_"}) {
        if (s.rfind(pfx, 0) == 0) { s = s.substr(strlen(pfx)); break; }
    }
    size_t cut = s.find("_Wrapper");
    if (cut == std::string::npos) cut = s.rfind("_C");
    if (cut != std::string::npos && cut > 0) s = s.substr(0, cut);
    strncpy(out, s.c_str(), 19);
    out[19] = '\0';
}
