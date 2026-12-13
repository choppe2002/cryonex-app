// CryonexApp/app/src/main/java/com/main/CryonexPakDeployer.java
package com.main;

import android.content.Context;
import android.content.Intent;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * YAHIKO-inspired Non-Root Shizuku (+ Root `su` fallback) Pak+Lua Deployer & Clean Restorer.
 * Deploys Cryonex's clean UE4/Lua package (`res_pufferpatch_jshF9Ad02_4.7.0.21799.pak` + `1.lua`
 * + `cryonex_core.lua` + `cryonex_pak_cfg.txt`) into PUBG Mobile's `Saved/Paks/` directory.
 */
public final class CryonexPakDeployer {
    public static final String ASSET_PAK = "pak_mode/res_pufferpatch_jshF9Ad02_4.7.0.21799.pak";
    public static final String ASSET_1LUA = "pak_mode/1.lua";
    public static final String ASSET_CORE = "pak_mode/cryonex_core.lua";

    public static final String TARGET_PAK_NAME = "res_pufferpatch_jshF9Ad02_4.7.0.21799.pak";
    private static final String LEGACY_PAK_NAME = "res_pufferpatch_cryonex_4.7.0.21799.pak";

    public static final class DeployResult {
        public final boolean ok;
        public final String message;
        public final String backend;

        public DeployResult(boolean ok, String message, String backend) {
            this.ok = ok;
            this.message = message;
            this.backend = backend;
        }
    }

    private CryonexPakDeployer() {}

    public static String getGamePaksDir(String gamePkg) {
        String extRoot = Environment.getExternalStorageDirectory().getAbsolutePath();
        return extRoot + "/Android/data/" + gamePkg
                + "/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks";
    }

    public static String buildLiveLuaConfigText() {
        StringBuilder sb = new StringBuilder();
        sb.append("esp_master=").append(CryonexConfig.showBox || CryonexConfig.showSkeleton || CryonexConfig.showLine).append('\n');
        sb.append("esp_box=").append(CryonexConfig.showBox).append('\n');
        sb.append("esp_name=").append(CryonexConfig.showPlayerName).append('\n');
        sb.append("esp_dist=").append(CryonexConfig.showDistance).append('\n');
        sb.append("esp_line=").append(CryonexConfig.showLine).append('\n');
        sb.append("esp_health=").append(CryonexConfig.showHealth).append('\n');
        sb.append("esp_counter=").append(CryonexConfig.showHudTop).append('\n');
        sb.append("esp_items=").append(CryonexConfig.showItems).append('\n');
        sb.append("esp_vehicles=").append(CryonexConfig.showVehicles).append('\n');
        sb.append("hide_low_loot=").append(CryonexConfig.hideLowLevelLoot).append('\n');
        sb.append("aim_enable=").append(CryonexConfig.touchAimEnabled || CryonexConfig.aimVisualEnabled).append('\n');
        sb.append("aim_vis_check=true\n");
        sb.append("aim_smoke_check=").append(CryonexConfig.aimSkipSmoke).append('\n');
        sb.append("aim_ignore_knock=").append(CryonexConfig.aimIgnoreKnocked).append('\n');
        String targetBone = (CryonexConfig.aimTargetBone == 0) ? "Head"
                : (CryonexConfig.aimTargetBone == 1 || CryonexConfig.aimTargetBone == 2) ? "Body" : "Leg";
        sb.append("aim_target=").append(targetBone).append('\n');
        sb.append(String.format(Locale.US, "aim_fov=%d\n", Math.max(80, Math.min(320, Math.round(CryonexConfig.aimFovRadius)))));
        sb.append("per_weapon_recoil=").append(CryonexConfig.perWeaponRecoil).append('\n');
        sb.append("no_recoil=").append(CryonexConfig.touchRecoilComp > 0.1f).append('\n');
        sb.append(String.format(Locale.US, "recoil_pct=%d\n", Math.max(0, Math.min(100, Math.round(CryonexConfig.touchRecoilComp * 4.5f)))));
        sb.append("unlock_165fps=true\n");
        sb.append("mute_telemetry=true\n");
        return sb.toString();
    }

    private static File stageAssetToExternal(Context ctx, File stageDir, String assetPath, String outName) throws Exception {
        File outFile = new File(stageDir, outName);
        try (InputStream is = ctx.getAssets().open(assetPath);
             FileOutputStream fos = new FileOutputStream(outFile)) {
            byte[] buf = new byte[16384];
            int r;
            while ((r = is.read(buf)) > 0) {
                fos.write(buf, 0, r);
            }
        }
        return outFile;
    }

    public static DeployResult deploy(Context ctx, String gamePkg, boolean hasRoot) {
        return deploy(ctx, gamePkg, hasRoot, null);
    }

    public static DeployResult deploy(Context ctx, String gamePkg, boolean hasRoot, String signedLease) {
        if (ctx == null || gamePkg == null || gamePkg.isEmpty()) {
            return new DeployResult(false, "Invalid game package", "none");
        }
        if (signedLease == null || signedLease.trim().isEmpty()) {
            return new DeployResult(false, "Active key session required", "none");
        }
        if (!ShizukuController.canRunShell() && !hasRoot) {
            return new DeployResult(false, "Grant Shizuku permission or Root access first", "none");
        }

        File stageDir = ctx.getExternalFilesDir("cryonex_pak_stage");
        if (stageDir == null) {
            return new DeployResult(false, "External staging storage unavailable", "none");
        }
        if (!stageDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            stageDir.mkdirs();
        }

        try {
            File stPak   = stageAssetToExternal(ctx, stageDir, ASSET_PAK, TARGET_PAK_NAME);
            File stLua   = stageAssetToExternal(ctx, stageDir, ASSET_1LUA, "1.lua");
            File stCore  = stageAssetToExternal(ctx, stageDir, ASSET_CORE, "cryonex_core.lua");
            File stCfg   = new File(stageDir, "cryonex_pak_cfg.txt");
            File stLease = new File(stageDir, "cryonex_lease.dat");
            try (FileOutputStream fos = new FileOutputStream(stCfg)) {
                fos.write(buildLiveLuaConfigText().getBytes(StandardCharsets.UTF_8));
            }
            try (FileOutputStream fos = new FileOutputStream(stLease)) {
                fos.write(signedLease.trim().getBytes(StandardCharsets.UTF_8));
            }

            String paksDir = getGamePaksDir(gamePkg);
            String pufferDir = paksDir + "/puffer_temp";
            String dstPak   = paksDir + "/" + TARGET_PAK_NAME;
            String dstLua   = pufferDir + "/1.lua";
            String dstCore  = pufferDir + "/cryonex_core.lua";
            String dstCfg   = pufferDir + "/cryonex_pak_cfg.txt";
            String dstLease = pufferDir + "/cryonex_lease.dat";

            StringBuilder cmd = new StringBuilder();
            cmd.append("mkdir -p ").append(ShizukuShell.shellQuote(pufferDir)).append(" && ");
            cmd.append("rm -f ").append(ShizukuShell.shellQuote(paksDir + "/" + LEGACY_PAK_NAME)).append(" ")
               .append(ShizukuShell.shellQuote(paksDir + "/res_pufferpatch_cryonex_4.7.0.21799.corrupted")).append(" ")
               .append(ShizukuShell.shellQuote(paksDir + "/res_pufferpatch_jshF9Ad02_4.7.0.21799.corrupted")).append(" && ");
            cmd.append("cp -f ").append(ShizukuShell.shellQuote(stPak.getAbsolutePath())).append(" ").append(ShizukuShell.shellQuote(dstPak)).append(" && ");
            cmd.append("cp -f ").append(ShizukuShell.shellQuote(stLua.getAbsolutePath())).append(" ").append(ShizukuShell.shellQuote(dstLua)).append(" && ");
            cmd.append("cp -f ").append(ShizukuShell.shellQuote(stCore.getAbsolutePath())).append(" ").append(ShizukuShell.shellQuote(dstCore)).append(" && ");
            cmd.append("cp -f ").append(ShizukuShell.shellQuote(stCfg.getAbsolutePath())).append(" ").append(ShizukuShell.shellQuote(dstCfg)).append(" && ");
            cmd.append("cp -f ").append(ShizukuShell.shellQuote(stLease.getAbsolutePath())).append(" ").append(ShizukuShell.shellQuote(dstLease)).append(" && ");
            cmd.append("chmod 0644 ").append(ShizukuShell.shellQuote(dstPak)).append(" ")
               .append(ShizukuShell.shellQuote(dstLua)).append(" ")
               .append(ShizukuShell.shellQuote(dstCore)).append(" ")
               .append(ShizukuShell.shellQuote(dstCfg)).append(" && ");
            cmd.append("chmod 0666 ").append(ShizukuShell.shellQuote(dstLease));

            ShizukuShell.ExecResult res = ShizukuShell.execAuto(hasRoot, cmd.toString());
            // Clean staging files cleanly
            //noinspection ResultOfMethodCallIgnored
            stPak.delete(); stLua.delete(); stCore.delete(); stCfg.delete(); stLease.delete();

            if (!res.ok()) {
                return new DeployResult(false, "Deploy failed (" + res.backend + "): " + res.output, res.backend);
            }

            List<PakInstallRecords.Entry> records = new ArrayList<>();
            records.add(new PakInstallRecords.Entry(dstPak, ""));
            records.add(new PakInstallRecords.Entry(dstLua, ""));
            records.add(new PakInstallRecords.Entry(dstCore, ""));
            records.add(new PakInstallRecords.Entry(dstCfg, ""));
            records.add(new PakInstallRecords.Entry(dstLease, ""));
            PakInstallRecords.save(ctx, gamePkg, records);

            return new DeployResult(true, "Injected successfully", res.backend);
        } catch (Throwable t) {
            return new DeployResult(false, "Pak staging failed: " + t.getMessage(), "none");
        }
    }

    public static DeployResult restoreAndClean(Context ctx, String fallbackPkg, boolean hasRoot) {
        if (ctx == null) return new DeployResult(false, "No context", "none");
        if (!ShizukuController.canRunShell() && !hasRoot) {
            return new DeployResult(false, "Grant Shizuku permission or Root access to clean files", "none");
        }
        PakInstallRecords.RecordSet rec = PakInstallRecords.load(ctx);
        String pkg = (rec != null && !rec.packageName.isEmpty()) ? rec.packageName : fallbackPkg;
        StringBuilder cmd = new StringBuilder();
        if (rec != null && !rec.entries.isEmpty()) {
            for (PakInstallRecords.Entry e : rec.entries) {
                cmd.append("rm -f ").append(ShizukuShell.shellQuote(e.targetPath)).append("; ");
            }
        }
        if (pkg != null && !pkg.isEmpty()) {
            String paksDir = getGamePaksDir(pkg);
            String pufferDir = paksDir + "/puffer_temp";
            cmd.append("rm -f ").append(ShizukuShell.shellQuote(paksDir + "/" + TARGET_PAK_NAME)).append(" ")
               .append(ShizukuShell.shellQuote(paksDir + "/" + LEGACY_PAK_NAME)).append(" ")
               .append(ShizukuShell.shellQuote(paksDir + "/res_pufferpatch_cryonex_4.7.0.21799.corrupted")).append(" ")
               .append(ShizukuShell.shellQuote(paksDir + "/res_pufferpatch_jshF9Ad02_4.7.0.21799.corrupted")).append(" ")
               .append(ShizukuShell.shellQuote(pufferDir + "/1.lua")).append(" ")
               .append(ShizukuShell.shellQuote(pufferDir + "/cryonex_core.lua")).append(" ")
               .append(ShizukuShell.shellQuote(pufferDir + "/cryonex_pak_cfg.txt")).append(" ")
               .append(ShizukuShell.shellQuote(pufferDir + "/cryonex_status.txt")).append(" ")
               .append(ShizukuShell.shellQuote(pufferDir + "/cryonex_lease.dat")).append(" ")
               .append(ShizukuShell.shellQuote(pufferDir + "/cryonex_lua_settings.txt")).append("; ");
        }
        cmd.append("true");
        ShizukuShell.ExecResult res = ShizukuShell.execAuto(hasRoot, cmd.toString());
        if (res.ok()) {
            PakInstallRecords.clear(ctx);
            return new DeployResult(true, "Restored to stock", res.backend);
        }
        return new DeployResult(false, "Cleanup failed: " + res.output, res.backend);
    }

    public static boolean launchGame(Context ctx, String pkg) {
        if (ctx == null || pkg == null || pkg.isEmpty()) return false;
        try {
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch == null) return false;
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(launch);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
