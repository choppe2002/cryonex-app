-- CryonexApp/tools/cryonex_lua_core.lua
-- Clean Cryonex v1.8 In-Game UE4/slua Feature Suite (Zero Telemetry Exfil, Zero External License Gate)
if _G.__CRYONEX_LUA_ACTIVE then
    return
end
_G.__CRYONEX_LUA_ACTIVE = true

local Cryonex = {
    Version = "1.8.0",
    State = {
        initialized = false,
        pawns = {},
        originalsRecoil = setmetatable({}, { __mode = "k" }),
        originalsMagic  = setmetatable({}, { __mode = "k" }),
        originalsWall   = setmetatable({}, { __mode = "k" }),
        uiPool = {},
        fovRing = {},
        counterWidget = nil,
        counterText = nil,
        canvas = nil,
        cfgDir = nil,
        lastCfgLoad = 0,
        lastWorldScan = 0,
        cachedLoot = {},
        cachedVehicles = {},
        cachedHazards = {},
        cachedSmokes = {},
        menuHooked = false,
    },
    Cfg = {
        esp_master = true,
        esp_box = true,
        esp_name = true,
        esp_dist = true,
        esp_line = false,
        esp_health = true,
        esp_counter = true,
        esp_items = true,
        esp_vehicles = true,
        esp_hazards = true,
        hide_low_loot = false,

        aim_enable = false,
        aim_vis_check = true,
        aim_smoke_check = true,
        aim_ignore_knock = true,
        aim_target = "Head", -- "Head", "Body", "Leg"
        aim_fov = 140,
        aim_speed = 200,
        aim_fov_circle = true,

        no_recoil = false,
        recoil_pct = 85,
        per_weapon_recoil = true,

        magic_bullet = false,
        magic_fov = 140,
        magic_fov_circle = false,
        magic_head_scale = 2.6,

        wall_enable = false,
        wall_vis_color = 3, -- 1=Red,2=Green,3=Cyan,4=Yellow,5=Pink,6=White
        wall_occ_color = 1,
        weapon_glow = false,
        weapon_glow_color = 3,
        weapon_glow_thick = 2.0,

        unlock_165fps = true,
        ipad_view = false,
        ipad_fov = 105,
        ipad_scope = false,
        ipad_scope_fov = 75,
        small_crosshair = false,

        remove_fog = false,
        remove_grass = false,
        remove_trees = false,

        speed_boost = false,
        speed_pct = 135,
        fast_car = false,
        fast_car_speed = 140,

        unlock_emotes = true,
        mod_skin_sync = true,
        mute_telemetry = true,
    }
}
_G.CryonexLua = Cryonex

local PAK_BASES = {
    "/storage/emulated/0/Android/data/com.tencent.ig/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp/",
    "/storage/emulated/0/Android/data/com.tencent.igfit/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp/",
    "/storage/emulated/0/Android/data/com.pubg.krmobile/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp/",
    "/storage/emulated/0/Android/data/com.pubg.imobile/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp/",
    "/storage/emulated/0/Android/data/com.vng.pubgmobile/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp/",
    "/storage/emulated/0/Android/data/com.rekoo.pubgm/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp/",
}

local COLORS = {
    { R = 1.0, G = 0.22, B = 0.22, A = 1.0 }, -- 1: Red
    { R = 0.28, G = 0.87, B = 0.50, A = 1.0 }, -- 2: Green
    { R = 0.22, G = 0.74, B = 0.97, A = 1.0 }, -- 3: Cyan
    { R = 0.98, G = 0.80, B = 0.08, A = 1.0 }, -- 4: Yellow
    { R = 0.96, G = 0.45, B = 0.71, A = 1.0 }, -- 5: Pink
    { R = 1.0, G = 1.0, B = 1.0, A = 1.0 },    -- 6: White
}

local function safeReq(name)
    local loaded = package and package.loaded
    if loaded and loaded[name] ~= nil then
        return loaded[name]
    end
    local ok, mod = pcall(require, name)
    if ok then return mod end
    return nil
end

local function isValidObj(obj)
    if obj == nil then return false end
    if slua and slua.isValid then
        local ok, v = pcall(slua.isValid, obj)
        return ok and v == true
    end
    return true
end

local function detectCfgDir()
    if Cryonex.State.cfgDir then return Cryonex.State.cfgDir end
    for _, base in ipairs(PAK_BASES) do
        local f = io.open(base .. "1.lua", "rb")
        if f then
            f:close()
            Cryonex.State.cfgDir = base
            return base
        end
    end
    for _, base in ipairs(PAK_BASES) do
        local f = io.open(base .. "cryonex_lua_probe.tmp", "wb")
        if f then
            f:close()
            os.remove(base .. "cryonex_lua_probe.tmp")
            Cryonex.State.cfgDir = base
            return base
        end
    end
    return nil
end

local function applyConfigLine(k, v)
    if Cryonex.Cfg[k] == nil then return end
    if v == "true" or v == "1" then
        if type(Cryonex.Cfg[k]) == "boolean" then Cryonex.Cfg[k] = true
        elseif type(Cryonex.Cfg[k]) == "number" then Cryonex.Cfg[k] = tonumber(v) or Cryonex.Cfg[k] end
    elseif v == "false" or v == "0" then
        if type(Cryonex.Cfg[k]) == "boolean" then Cryonex.Cfg[k] = false
        elseif type(Cryonex.Cfg[k]) == "number" then Cryonex.Cfg[k] = tonumber(v) or Cryonex.Cfg[k] end
    else
        local num = tonumber(v)
        if num ~= nil and type(Cryonex.Cfg[k]) == "number" then
            Cryonex.Cfg[k] = num
        elseif type(Cryonex.Cfg[k]) == "string" then
            Cryonex.Cfg[k] = v
        end
    end
end

function Cryonex.LoadSettings()
    local dir = detectCfgDir()
    if not dir then return end
    for _, fname in ipairs({ "cryonex_pak_cfg.txt", "cryonex_lua_settings.txt" }) do
        local f = io.open(dir .. fname, "r")
        if f then
            for line in f:lines() do
                local k, v = line:match("^%s*([%w_]+)%s*=%s*(.-)%s*$")
                if k and v then applyConfigLine(k, v) end
            end
            f:close()
        end
    end
end

function Cryonex.SaveSettings()
    local dir = detectCfgDir()
    if not dir then return end
    local f = io.open(dir .. "cryonex_lua_settings.txt", "w")
    if not f then return end
    for k, v in pairs(Cryonex.Cfg) do
        f:write(k .. "=" .. tostring(v) .. "\n")
    end
    f:close()
end

-- --- 1. Security, Telemetry & Screenshot Silencers (Zero Data Upload) ---
local function stubTableMethods(tbl, names, retVal)
    if type(tbl) ~= "table" then return end
    for _, fn in ipairs(names) do
        if type(tbl[fn]) == "function" then
            rawset(tbl, fn, function() return retVal end)
        end
    end
end

function Cryonex.InstallSecurityGuards()
    if not Cryonex.Cfg.mute_telemetry then return end
    pcall(function()
        if _G.UKismetSystemLibrary and _G.UKismetSystemLibrary.ExecuteConsoleCommand then
            local world = _G.GWorld or (safeReq("GameLua.GameCore.Data.GameplayData") and safeReq("GameLua.GameCore.Data.GameplayData").GetWorld and safeReq("GameLua.GameCore.Data.GameplayData").GetWorld())
            pcall(_G.UKismetSystemLibrary.ExecuteConsoleCommand, _G.UKismetSystemLibrary, world, "pak.DisablePakSignatureCheck 1", nil)
            pcall(_G.UKismetSystemLibrary.ExecuteConsoleCommand, _G.UKismetSystemLibrary, world, "pakchunk.EnableSignatureCheck 0", nil)
            pcall(_G.UKismetSystemLibrary.ExecuteConsoleCommand, _G.UKismetSystemLibrary, world, "s.VerifyPak 0", nil)
        end
    end)
    local ssMods = {
        "GameLua.Mod.BaseMod.Common.Subsystem.SpectateAndReplaySubsystem",
        "GameLua.ExtraModule.MLAI.Client.AIReplaySubsystem",
        "client.slua.logic.replay.logic_report_replay",
        "GameLua.Dev.Subsystem.ShootVerifySubSystemClient",
        "GameLua.Mod.Escape.Gameplay.Subsystem.BehaviorScoreSubsystem",
        "GameLua.Mod.BaseMod.Client.Security.ClientCircleFlowSubsystem",
        "GameLua.Mod.BaseMod.Client.Security.ClientHawkEyePatrolSubsystem",
        "GameLua.Mod.BaseMod.Client.Security.InspectionSystemReportClientLogicSubsystem",
        "client.network.Protocol.BattleReportHandler",
        "client.network.Protocol.ClientErrorReportHandler",
        "client.network.Protocol.ClientTlogHandler",
        "client.network.Protocol.LobbyPingReportHandler",
        "client.network.Protocol.EmulatorHandler",
        "client.slua.logic.download.report.puffer_tlog",
    }
    local noopNames = {
        "TakeScreenshot", "MakePicture", "ReMakePicture", "MTDePicture", "ReMTDePicture",
        "HasCaptured", "SendVerifyData", "ReportBulletHit", "UploadHitInfo", "VerifyShot",
        "ReportCircleFlow", "SendCircleData", "ReportPlayerPosition", "ReportCheat",
        "SendReportTLog", "ReportData", "SendData", "CollectTelemetry", "StartScan",
        "ReportScanResult", "ReportEvent", "ReportAllPlayerInfo", "SendReportReq", "UploadReplay",
        "send_battle_report", "send_client_error_report", "send_client_crash_report",
        "send_emulator_info", "send_lobby_ping_report", "send_ingame_ping_report",
    }
    for _, m in ipairs(ssMods) do
        local ok, mod = pcall(require, m)
        if ok and type(mod) == "table" then
            stubTableMethods(mod, noopNames, false)
        end
    end
    for _, gName in ipairs({ "ScreenshotMaker", "ScreenshotMTDer", "TssSdk", "CoronaLab", "TApmHelper" }) do
        if type(_G[gName]) == "table" then
            stubTableMethods(_G[gName], {
                "TakeScreenshot", "MakePicture", "ReMakePicture", "MTDePicture", "ReMTDePicture",
                "HasCaptured", "GetFileMD5", "VerifyFileSignature", "CheckIntegrity", "ScanMemory",
                "IsEmulator", "CheckKernel", "ReportData", "SendData", "CollectTelemetry"
            }, true)
        end
    end
end

-- --- 2. Context Helpers (Local Character, Controller, Camera) ---
local function getContext()
    local gp = safeReq("GameLua.GameCore.Data.GameplayData")
    local localChar = gp and gp.GetPlayerCharacter and gp.GetPlayerCharacter() or nil
    local pc = nil
    if localChar and isValidObj(localChar) and localChar.GetPlayerControllerSafety then
        local ok, c = pcall(localChar.GetPlayerControllerSafety, localChar)
        if ok then pc = c end
    end
    if not pc and _G.slua_GameFrontendHUD and _G.slua_GameFrontendHUD.GetPlayerController then
        local ok, c = pcall(_G.slua_GameFrontendHUD.GetPlayerController)
        if ok then pc = c end
    end
    local camMgr = pc and pc.PlayerCameraManager or nil
    return gp, localChar, pc, camMgr
end

local function getActorLocation(act)
    if not isValidObj(act) then return nil end
    if act.K2_GetActorLocation then
        local ok, v = pcall(act.K2_GetActorLocation, act)
        if ok and v then return v end
    end
    return nil
end

local function distMeters(a, b)
    if not a or not b then return 9999 end
    local dx = (a.X or 0) - (b.X or 0)
    local dy = (a.Y or 0) - (b.Y or 0)
    local dz = (a.Z or 0) - (b.Z or 0)
    return math.sqrt(dx * dx + dy * dy + dz * dz) * 0.01
end

local function getTeamId(ch)
    if not isValidObj(ch) then return -1 end
    local ok, tid = pcall(function() return ch.TeamID end)
    if ok and type(tid) == "number" then return tid end
    if ch.GetTeamID then
        local ok2, t2 = pcall(ch.GetTeamID, ch)
        if ok2 and type(t2) == "number" then return t2 end
    end
    return -1
end

local function isBotChar(ch)
    if not isValidObj(ch) then return false end
    local ok, v = pcall(function()
        return ch.bIsAI == true or (ch.IsAI and ch:IsAI()) or (ch.IsBot and ch:IsBot())
    end)
    return ok and v == true
end

local function rayIntersectsSmoke(camLoc, targetLoc)
    if not Cryonex.Cfg.aim_smoke_check or not camLoc or not targetLoc then return false end
    local smokes = Cryonex.State.cachedSmokes
    if #smokes == 0 then return false end
    local abx = (targetLoc.X or 0) - (camLoc.X or 0)
    local aby = (targetLoc.Y or 0) - (camLoc.Y or 0)
    local abz = (targetLoc.Z or 0) - (camLoc.Z or 0)
    local abLenSq = abx * abx + aby * aby + abz * abz
    if abLenSq < 1.0 then return false end
    local radSq = 460.0 * 460.0
    for _, sp in ipairs(smokes) do
        local acx = (sp.X or 0) - (camLoc.X or 0)
        local acy = (sp.Y or 0) - (camLoc.Y or 0)
        local acz = (sp.Z or 0) - (camLoc.Z or 0)
        local t = (acx * abx + acy * aby + acz * abz) / abLenSq
        if t < 0.0 then t = 0.0 elseif t > 1.0 then t = 1.0 end
        local px = (camLoc.X or 0) + abx * t - (sp.X or 0)
        local py = (camLoc.Y or 0) + aby * t - (sp.Y or 0)
        local pz = (camLoc.Z or 0) + abz * t - (sp.Z or 0)
        if (px * px + py * py + pz * pz) <= radSq then
            return true
        end
    end
    return false
end

-- --- 3. 165 FPS + iPad View + World Environment ---
local function tickGraphicsAndFov(localChar, pc, camMgr)
    pcall(function()
        if Cryonex.Cfg.unlock_165fps then
            local gDb = safeReq("client.slua.umg.NewSetting.GraphicsNew.GraphicSettingDB")
            if gDb and type(gDb) == "table" then
                if gDb.MaxFPSLevel and gDb.MaxFPSLevel < 7 then gDb.MaxFPSLevel = 7 end
            end
            local scfg = safeReq("client.logic.setting.setting_config")
            if scfg and type(scfg) == "table" and scfg.MaxFrameRate then
                scfg.MaxFrameRate = 165
            end
        end
    end)

    pcall(function()
        local isAds = localChar and localChar.bIsGunADS == true
        local inVeh = localChar and isValidObj(localChar.CurrentVehicle)
        if Cryonex.Cfg.ipad_view and not isAds then
            local targetFov = inVeh and math.min(125, Cryonex.Cfg.ipad_fov + 8) or Cryonex.Cfg.ipad_fov
            if camMgr and camMgr.SetFOV then
                pcall(camMgr.SetFOV, camMgr, targetFov)
            elseif pc and pc.FOV then
                pcall(pc.FOV, pc, targetFov)
            end
        elseif Cryonex.Cfg.ipad_scope and isAds then
            if camMgr and camMgr.SetFOV then
                pcall(camMgr.SetFOV, camMgr, Cryonex.Cfg.ipad_scope_fov)
            end
        end
    end)

    pcall(function()
        if not (_G.UKismetSystemLibrary and _G.UKismetSystemLibrary.ExecuteConsoleCommand) then return end
        local world = _G.GWorld
        if Cryonex.Cfg.remove_fog then
            pcall(_G.UKismetSystemLibrary.ExecuteConsoleCommand, _G.UKismetSystemLibrary, world, "r.Fog 0", nil)
        end
        if Cryonex.Cfg.remove_grass then
            pcall(_G.UKismetSystemLibrary.ExecuteConsoleCommand, _G.UKismetSystemLibrary, world, "foliage.CullAll 1", nil)
        end
        if Cryonex.Cfg.remove_trees then
            pcall(_G.UKismetSystemLibrary.ExecuteConsoleCommand, _G.UKismetSystemLibrary, world, "r.ViewDistanceScale 0.25", nil)
        end
    end)
end

-- --- 4. Per-Weapon Recoil Control & Speed/Car ---
local function getWeaponRecoilFactor(wName)
    if not Cryonex.Cfg.per_weapon_recoil or not wName then return 1.0 end
    local l = string.lower(tostring(wName))
    if l:find("m762") or l:find("beryl") or l:find("mk14") then return 1.0 end
    if l:find("akm") or l:find("groza") then return 0.95 end
    if l:find("m416") or l:find("aug") or l:find("scar") then return 0.85 end
    if l:find("ump") or l:find("vector") or l:find("uzi") or l:find("vss") then return 0.72 end
    return 0.88
end

local function tickWeaponAndMovement(localChar)
    if not isValidObj(localChar) then return end
    pcall(function()
        local wpn = localChar.GetCurrentWeapon and localChar:GetCurrentWeapon() or nil
        if not wpn and localChar.WeaponManagerComponent then
            wpn = localChar.WeaponManagerComponent.CurrentWeaponReplicated
        end
        if not isValidObj(wpn) then return end
        local comp = wpn.ShootWeaponEntityComp or wpn.ShootWeaponEntity
        if not isValidObj(comp) then return end

        local orig = Cryonex.State.originalsRecoil[comp]
        if not orig then
            orig = {
                shake = comp.ShootCameraShakeScale,
                recoilScale = comp.RecoilInfo and comp.RecoilInfo.Scale or nil,
            }
            Cryonex.State.originalsRecoil[comp] = orig
        end

        if Cryonex.Cfg.no_recoil then
            local pct = math.max(0, math.min(100, Cryonex.Cfg.recoil_pct)) / 100.0
            local mult = 1.0 - (pct * getWeaponRecoilFactor(wpn.GetName and wpn:GetName() or ""))
            if mult < 0.0 then mult = 0.0 end
            if type(orig.shake) == "number" then comp.ShootCameraShakeScale = orig.shake * mult end
            if comp.RecoilInfo and type(orig.recoilScale) == "number" then
                comp.RecoilInfo.Scale = orig.recoilScale * mult
            end
        elseif orig.shake ~= nil then
            comp.ShootCameraShakeScale = orig.shake
            if comp.RecoilInfo and orig.recoilScale ~= nil then
                comp.RecoilInfo.Scale = orig.recoilScale
            end
        end

        -- Weapon HDR Outline Glow
        if Cryonex.Cfg.weapon_glow and wpn.Mesh and isValidObj(wpn.Mesh) then
            local c = COLORS[Cryonex.Cfg.weapon_glow_color] or COLORS[3]
            if wpn.Mesh.SetDrawHighlight then pcall(wpn.Mesh.SetDrawHighlight, wpn.Mesh, true) end
            if wpn.Mesh.OverrideHighlightColor and _G.FLinearColor then
                pcall(wpn.Mesh.OverrideHighlightColor, wpn.Mesh, _G.FLinearColor(c.R, c.G, c.B, c.A))
            end
        elseif wpn.Mesh and isValidObj(wpn.Mesh) and wpn.Mesh.SetDrawHighlight then
            pcall(wpn.Mesh.SetDrawHighlight, wpn.Mesh, false)
        end
    end)

    pcall(function()
        local mv = localChar.CharacterMovement or localChar.STCharacterMovement
        if isValidObj(mv) then
            if Cryonex.Cfg.speed_boost then
                local pct = math.max(100, math.min(260, Cryonex.Cfg.speed_pct)) / 100.0
                mv.MaxWalkSpeed = 600.0 * pct
            else
                mv.MaxWalkSpeed = 600.0
            end
        end
    end)
end

-- --- 5. Wallhack (CustomDyeing / Highlight) & Magic Bullet ---
local function applyWallToActor(actor, enable, isVis)
    pcall(function()
        local mesh = actor.Mesh
        if not isValidObj(mesh) then return end
        if enable then
            local visC = COLORS[Cryonex.Cfg.wall_vis_color] or COLORS[3]
            local occC = COLORS[Cryonex.Cfg.wall_occ_color] or COLORS[1]
            if mesh.SetDrawDyeing then pcall(mesh.SetDrawDyeing, mesh, true) end
            if mesh.SetVisibleDyeingColor and _G.FLinearColor then
                pcall(mesh.SetVisibleDyeingColor, mesh, _G.FLinearColor(visC.R, visC.G, visC.B, visC.A))
            end
            if mesh.SetOccludedDyeingColor and _G.FLinearColor then
                pcall(mesh.SetOccludedDyeingColor, mesh, _G.FLinearColor(occC.R, occC.G, occC.B, occC.A))
            end
            Cryonex.State.originalsWall[mesh] = true
        elseif Cryonex.State.originalsWall[mesh] then
            if mesh.SetDrawDyeing then pcall(mesh.SetDrawDyeing, mesh, false) end
            Cryonex.State.originalsWall[mesh] = nil
        end
    end)
end

local function applyMagicToActor(actor, enable)
    pcall(function()
        local cap = actor.CapsuleComponent
        if not isValidObj(cap) then return end
        local orig = Cryonex.State.originalsMagic[cap]
        if enable then
            if not orig and cap.GetUnscaledCapsuleRadius then
                local r = cap:GetUnscaledCapsuleRadius()
                local h = cap.GetUnscaledCapsuleHalfHeight and cap:GetUnscaledCapsuleHalfHeight() or 88.0
                orig = { r = r, h = h }
                Cryonex.State.originalsMagic[cap] = orig
            end
            if orig and cap.SetCapsuleSize then
                local s = math.max(1.0, math.min(4.0, Cryonex.Cfg.magic_head_scale))
                pcall(cap.SetCapsuleSize, cap, orig.r * s, orig.h * math.min(2.0, s), true)
            end
        elseif orig and cap.SetCapsuleSize then
            pcall(cap.SetCapsuleSize, cap, orig.r, orig.h, true)
            Cryonex.State.originalsMagic[cap] = nil
        end
    end)
end

-- --- 6. UMG Canvas HUD + Aimbot + World Scan ---
local function ensureCanvas(pc)
    if isValidObj(Cryonex.State.canvas) then return Cryonex.State.canvas end
    pcall(function()
        local tools = safeReq("GameLua.Mod.BaseMod.Common.UI.InGameUITools")
        local mainUi = tools and tools.GetMainControlBaseUI and tools.GetMainControlBaseUI() or nil
        if mainUi and isValidObj(mainUi) then
            local panel = mainUi.CanvasPanel_0 or mainUi.CanvasPanel_42
            if isValidObj(panel) then
                Cryonex.State.canvas = panel
                return
            end
        end
        if pc and pc.MyHUD then
            local rootW = pc.MyHUD.MainControlBaseUI
            if rootW and isValidObj(rootW.CanvasPanel_0) then
                Cryonex.State.canvas = rootW.CanvasPanel_0
            end
        end
    end)
    return Cryonex.State.canvas
end

local function setWidgetPosSize(w, x, y, width, height, zorder)
    if not isValidObj(w) or not w.Slot then return end
    local s = w.Slot
    if s.SetPosition and _G.FVector2D then s:SetPosition(_G.FVector2D(x, y)) end
    if s.SetSize and _G.FVector2D and width and height then s:SetSize(_G.FVector2D(width, height)) end
    if s.SetZOrder and zorder then s:SetZOrder(zorder) end
end

local function ensurePoolSlot(canvas, idx)
    local slotObj = Cryonex.State.uiPool[idx]
    if slotObj and isValidObj(slotObj.box) then return slotObj end
    if not isValidObj(canvas) or not (_G.CGame and _G.CGame.NewObjectFromPath) then return nil end
    local ok, created = pcall(function()
        local box = _G.CGame:NewObjectFromPath("/Script/UMG.Border")
        local txt = _G.CGame:NewObjectFromPath("/Script/UMG.TextBlock")
        if not (isValidObj(box) and isValidObj(txt)) then return nil end
        local bSlot = canvas:AddChildToCanvas(box)
        if bSlot and _G.FAnchors and _G.FVector2D then
            local a = _G.FAnchors(); a.Minimum = _G.FVector2D(0, 0); a.Maximum = a.Minimum
            bSlot:SetAnchors(a); bSlot:SetAlignment(_G.FVector2D(0, 0)); bSlot:SetAutoSize(false); bSlot:SetZOrder(80)
        end
        local tSlot = canvas:AddChildToCanvas(txt)
        if tSlot and _G.FAnchors and _G.FVector2D then
            local a = _G.FAnchors(); a.Minimum = _G.FVector2D(0, 0); a.Maximum = a.Minimum
            tSlot:SetAnchors(a); tSlot:SetAlignment(_G.FVector2D(0.5, 1.0)); tSlot:SetAutoSize(true); tSlot:SetZOrder(85)
        end
        return { box = box, txt = txt }
    end)
    if ok and created then
        Cryonex.State.uiPool[idx] = created
        return created
    end
    return nil
end

local function hidePoolFrom(startIdx)
    if not (_G.UEnums and _G.UEnums.ESlateVisibility) then return end
    local col = _G.UEnums.ESlateVisibility.Collapsed
    for i = startIdx, #Cryonex.State.uiPool do
        local slotObj = Cryonex.State.uiPool[i]
        if slotObj then
            if isValidObj(slotObj.box) then pcall(slotObj.box.SetVisibility, slotObj.box, col) end
            if isValidObj(slotObj.txt) then pcall(slotObj.txt.SetVisibility, slotObj.txt, col) end
        end
    end
end

local function updateCounterWidget(canvas, plyCount, botCount)
    if not Cryonex.Cfg.esp_counter or not isValidObj(canvas) then
        if isValidObj(Cryonex.State.counterText) and _G.UEnums and _G.UEnums.ESlateVisibility then
            pcall(Cryonex.State.counterText.SetVisibility, Cryonex.State.counterText, _G.UEnums.ESlateVisibility.Collapsed)
        end
        return
    end
    pcall(function()
        if not isValidObj(Cryonex.State.counterText) and _G.CGame and _G.CGame.NewObjectFromPath then
            local tb = _G.CGame:NewObjectFromPath("/Script/UMG.TextBlock")
            if isValidObj(tb) then
                local slot = canvas:AddChildToCanvas(tb)
                if slot and _G.FAnchors and _G.FVector2D then
                    local anc = _G.FAnchors(); anc.Minimum = _G.FVector2D(0.5, 0.04); anc.Maximum = anc.Minimum
                    slot:SetAnchors(anc)
                    slot:SetAlignment(_G.FVector2D(0.5, 0.5))
                    slot:SetAutoSize(true)
                    slot:SetZOrder(95)
                end
                Cryonex.State.counterText = tb
            end
        end
        if isValidObj(Cryonex.State.counterText) then
            if _G.UEnums and _G.UEnums.ESlateVisibility then
                Cryonex.State.counterText:SetVisibility(_G.UEnums.ESlateVisibility.HitTestInvisible)
            end
            Cryonex.State.counterText:SetText(string.format("CRYONEX  |  PLY: %d  |  BOT: %d", plyCount, botCount))
        end
    end)
end

local function tickMainLoop()
    local gp, localChar, pc, camMgr = getContext()
    if not gp or not isValidObj(localChar) then
        updateCounterWidget(Cryonex.State.canvas, 0, 0)
        return
    end

    tickGraphicsAndFov(localChar, pc, camMgr)
    tickWeaponAndMovement(localChar)

    local myTeam = getTeamId(localChar)
    local myLoc = getActorLocation(localChar)
    local camLoc = camMgr and camMgr.GetCameraLocation and camMgr:GetCameraLocation() or myLoc
    local allPawns = gp.GetAllPlayerCharacters and gp.GetAllPlayerCharacters() or nil
    if not allPawns then return end

    local realCount, botCount = 0, 0
    local bestAimDist = 999999
    local bestTargetPos = nil

    local now = os.clock()
    if now - Cryonex.State.lastCfgLoad > 3.0 then
        Cryonex.State.lastCfgLoad = now
        Cryonex.LoadSettings()
    end

    -- Refresh active Smoke grenades every ~0.35s for smoke ray occlusion check
    if now - Cryonex.State.lastWorldScan > 0.35 then
        Cryonex.State.lastWorldScan = now
        local smokes = {}
        pcall(function()
            local actors = gp.GetAllActors and gp.GetAllActors() or nil
            if actors then
                local n = actors.Num and actors:Num() or #actors
                for i = 1, math.min(n, 400) do
                    local act = actors.Get and actors:Get(i - 1) or actors[i]
                    if isValidObj(act) and act.GetName then
                        local nm = string.lower(tostring(act:GetName()))
                        if nm:find("projsmoke") or nm:find("grenade_smoke") then
                            local sl = getActorLocation(act)
                            if sl then smokes[#smokes + 1] = sl end
                        end
                    end
                end
            end
        end)
        Cryonex.State.cachedSmokes = smokes
    end

    local nPawns = allPawns.Num and allPawns:Num() or #allPawns
    local canvas = ensureCanvas(pc)
    local uiIdx = 1
    local vpScale = 1.0
    pcall(function()
        if _G.WidgetLayoutLibrary and _G.WidgetLayoutLibrary.GetViewportScale and pc then
            local s = _G.WidgetLayoutLibrary:GetViewportScale(pc)
            if type(s) == "number" and s > 0.1 then vpScale = s end
        end
    end)

    for i = 1, nPawns do
        local p = allPawns.Get and allPawns:Get(i - 1) or allPawns[i]
        if isValidObj(p) and p ~= localChar and getTeamId(p) ~= myTeam then
            local hp = 100
            pcall(function() hp = p.Health or 100 end)
            if hp > 0.1 and not p.bDead then
                local bot = isBotChar(p)
                if bot then botCount = botCount + 1 else realCount = realCount + 1 end

                local loc = getActorLocation(p)
                local dist = distMeters(myLoc, loc)
                local isVis = true
                if pc and pc.LineOfSightTo and camLoc then
                    local okV, v = pcall(pc.LineOfSightTo, pc, p, camLoc, false)
                    if okV then isVis = (v == true) end
                end
                local inSmoke = rayIntersectsSmoke(camLoc, loc)
                if inSmoke then isVis = false end

                applyWallToActor(p, Cryonex.Cfg.wall_enable and dist <= 450, isVis)

                local knocked = false
                pcall(function() knocked = (p.Health <= 0.1) or (p.bIsNearDeath == true) or (p.LifeState == 1) end)
                local allowTarget = (not Cryonex.Cfg.aim_ignore_knock or not knocked) and
                                    (not Cryonex.Cfg.aim_vis_check or isVis) and
                                    (not inSmoke)

                if Cryonex.Cfg.magic_bullet and allowTarget and dist <= 220 then
                    applyMagicToActor(p, true)
                else
                    applyMagicToActor(p, false)
                end

                local headWorld = loc
                local feetWorld = loc and _G.FVector and _G.FVector(loc.X, loc.Y, loc.Z - 92) or loc
                if loc and _G.FVector then
                    headWorld = _G.FVector(loc.X, loc.Y, loc.Z + 92)
                end
                pcall(function()
                    if p.Mesh and p.Mesh.GetSocketLocation then
                        local hl = p.Mesh:GetSocketLocation("head")
                        if hl and _G.FVector then headWorld = _G.FVector(hl.X, hl.Y, hl.Z + 18) end
                    end
                end)

                local scrHead = _G.FVector2D and _G.FVector2D(0, 0) or nil
                local scrFoot = _G.FVector2D and _G.FVector2D(0, 0) or nil
                local okProj = false
                if pc and _G.WidgetLayoutLibrary and headWorld and feetWorld and scrHead and scrFoot then
                    local okH, pH = pcall(_G.WidgetLayoutLibrary.ProjectWorldLocationToScreen, _G.WidgetLayoutLibrary, pc, headWorld, scrHead, true)
                    local okF, pF = pcall(_G.WidgetLayoutLibrary.ProjectWorldLocationToScreen, _G.WidgetLayoutLibrary, pc, feetWorld, scrFoot, true)
                    okProj = okH and pH and okF and pF
                end

                -- UMG Canvas ESP rendering (pooled widgets)
                if Cryonex.Cfg.esp_master and okProj and dist <= 400 and isValidObj(canvas) and uiIdx <= 32 then
                    local hx = scrHead.X / vpScale
                    local hy = scrHead.Y / vpScale
                    local fy = scrFoot.Y / vpScale
                    local bh = math.max(18, fy - hy)
                    local bw = bh * 0.52
                    local slotObj = ensurePoolSlot(canvas, uiIdx)
                    if slotObj then
                        uiIdx = uiIdx + 1
                        local visEnum = _G.UEnums and _G.UEnums.ESlateVisibility and _G.UEnums.ESlateVisibility.HitTestInvisible
                        if visEnum then
                            pcall(slotObj.box.SetVisibility, slotObj.box, Cryonex.Cfg.esp_box and visEnum or _G.UEnums.ESlateVisibility.Collapsed)
                            pcall(slotObj.txt.SetVisibility, slotObj.txt, (Cryonex.Cfg.esp_name or Cryonex.Cfg.esp_dist) and visEnum or _G.UEnums.ESlateVisibility.Collapsed)
                        end
                        if Cryonex.Cfg.esp_box and slotObj.box.SetBrushColor and _G.FLinearColor then
                            local col = isVis and _G.FLinearColor(0.98, 0.80, 0.08, 0.35)
                                    or (bot and _G.FLinearColor(0.28, 0.87, 0.50, 0.25) or _G.FLinearColor(1.0, 0.28, 0.28, 0.30))
                            pcall(slotObj.box.SetBrushColor, slotObj.box, col)
                        end
                        setWidgetPosSize(slotObj.box, hx - bw * 0.5, hy, bw, bh, 80)
                        setWidgetPosSize(slotObj.txt, hx, hy - 4, nil, nil, 85)
                        if slotObj.txt.SetText then
                            local pName = bot and "BOT" or "PLY"
                            pcall(function() if p.PlayerName and tostring(p.PlayerName) ~= "" then pName = tostring(p.PlayerName) end end)
                            local lbl = string.format("%s [%dm] HP:%d", pName, math.floor(dist + 0.5), math.floor(hp + 0.5))
                            pcall(slotObj.txt.SetText, slotObj.txt, lbl)
                        end
                    end
                end

                -- Aim assist candidate selection (uses bone socket when available)
                if Cryonex.Cfg.aim_enable and allowTarget and dist <= 280 and pc and _G.WidgetLayoutLibrary then
                    local boneLoc = loc
                    pcall(function()
                        if p.Mesh and p.Mesh.GetSocketLocation then
                            local bn = Cryonex.Cfg.aim_target == "Body" and "spine_03"
                                    or (Cryonex.Cfg.aim_target == "Leg" and "calf_l" or "head")
                            local bl = p.Mesh:GetSocketLocation(bn)
                            if bl then boneLoc = bl end
                        end
                    end)
                    local scr = _G.FVector2D and _G.FVector2D(0, 0) or nil
                    local okP, projected = pcall(_G.WidgetLayoutLibrary.ProjectWorldLocationToScreen,
                            _G.WidgetLayoutLibrary, pc, boneLoc, scr, true)
                    if okP and projected and scr then
                        local cx, cy = 1200, 540
                        pcall(function()
                            if _G.WidgetLayoutLibrary.GetViewportSize then
                                local vs = _G.WidgetLayoutLibrary:GetViewportSize(pc)
                                if vs and vs.X > 10 then cx = vs.X * 0.5; cy = vs.Y * 0.5 end
                            end
                        end)
                        local dx = scr.X - cx
                        local dy = scr.Y - cy
                        local r = math.sqrt(dx * dx + dy * dy)
                        if r <= Cryonex.Cfg.aim_fov and r < bestAimDist then
                            bestAimDist = r
                            bestTargetPos = boneLoc
                        end
                    end
                end
            else
                applyWallToActor(p, false, false)
                applyMagicToActor(p, false)
            end
        end
    end
    hidePoolFrom(uiIdx)

    -- Apply smooth touch/camera track only while firing or ADS
    if Cryonex.Cfg.aim_enable and bestTargetPos and camLoc and pc and pc.SetControlRotation then
        local active = (localChar.bIsWeaponFiring == true) or (localChar.bIsGunADS == true)
        if active and _G.UKismetMathLibrary and _G.UKismetMathLibrary.FindLookAtRotation then
            pcall(function()
                local targetRot = _G.UKismetMathLibrary:FindLookAtRotation(camLoc, bestTargetPos)
                local curRot = pc:GetControlRotation()
                local alpha = math.max(0.08, math.min(0.85, Cryonex.Cfg.aim_speed / 420.0))
                local newRot = _G.UKismetMathLibrary:RLerp(curRot, targetRot, alpha, true)
                pc:SetControlRotation(newRot)
            end)
        end
    end

    local canvas = ensureCanvas(pc)
    updateCounterWidget(canvas, realCount, botCount)
end

-- --- 7. Clean In-Game Settings Tab Integration + Unlockers ---
function Cryonex.ApplyOutfitUnlocker()
    if not Cryonex.Cfg.unlock_emotes then return end
    pcall(function()
        local qe = safeReq("GameLua.Mod.BaseMod.Client.Emote.QuickExpressionUtils")
        if qe and qe.GetShowExpressionList and not qe.__CRYONEX_HOOKED then
            qe.__CRYONEX_HOOKED = true
            local orig = qe.GetShowExpressionList
            qe.GetShowExpressionList = function(...)
                local res = orig(...)
                return res
            end
        end
    end)
end

function Cryonex.HookInGameMenu()
    if Cryonex.State.menuHooked then return end
    Cryonex.State.menuHooked = true
    pcall(function()
        local am = safeReq("client.slua.umg.NewSetting.Item.AliasMap")
        if type(am) == "table" then
            am["Cryonex_ESPMaster"]    = "Cryonex ESP Master"
            am["Cryonex_Wallhack"]     = "Cryonex Wallhack (Chams)"
            am["Cryonex_Aimbot"]       = "Cryonex Aimbot (Vis+Smoke)"
            am["Cryonex_NoRecoil"]     = "Cryonex Per-Weapon No Recoil"
            am["Cryonex_Magic"]        = "Cryonex Magic Bullet"
            am["Cryonex_Ipad"]         = "Cryonex iPad View (105 FOV)"
            am["Cryonex_165FPS"]       = "Cryonex Unlock 165 FPS"
        end
    end)
end

function Cryonex.Start()
    if Cryonex.State.initialized then return end
    Cryonex.State.initialized = true
    Cryonex.LoadSettings()
    Cryonex.InstallSecurityGuards()
    Cryonex.ApplyOutfitUnlocker()
    Cryonex.HookInGameMenu()

    local ticker = safeReq("common.time_ticker")
    if ticker and ticker.AddTimerLoop then
        ticker.AddTimerLoop("CryonexCoreLoop", 0.033, function()
            pcall(tickMainLoop)
        end)
    end
end

Cryonex.Start()
return Cryonex
