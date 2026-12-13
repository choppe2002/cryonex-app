-- CryonexApp/tools/cryonex_lua_core.lua
-- Clean Cryonex v1.8.6 In-Game UE4/slua Feature Suite & Native Settings Menu
if _G.__CRYONEX_LUA_ACTIVE then
    return
end
_G.__CRYONEX_LUA_ACTIVE = true

local Cryonex = {
    Version = "1.8.6",
    State = {
        initialized = false,
        tickCount = 0,
        lastDiagWrite = 0,
        lastErr = "none",
        diagGiCmd = false,
        diagWpnOk = false,
        diagWallMeshes = 0,
        diagAimSteps = 0,
        lastPakCfgRaw = nil,
        origHitboxes = {},
        moddedPhysAssets = {},
        origRecoil = setmetatable({}, { __mode = "k" }),
        moddedWeapons = setmetatable({}, { __mode = "k" }),
        moddedWallMeshes = setmetatable({}, { __mode = "k" }),
        speedModifyId = nil,
        speedOwner = nil,
        speedAppliedPct = nil,
        ipadWasActive = false,
        wallCvarsApplied = false,
        fpsCvarsApplied = nil,
        fogApplied = nil,
        grassApplied = nil,
        treesApplied = nil,
        uiPool = {},
        skelPool = {},
        worldPool = {},
        aimRing = {},
        magicRing = {},
        counterBgLeft = nil,
        counterBgRight = nil,
        counterTextLeft = nil,
        counterTextRight = nil,
        counterText = nil,
        canvas = nil,
        lastCanvasCheck = 0,
        cfgDir = nil,
        activePkg = nil,
        lastCfgLoad = 0,
        lastWorldScan = 0,
        cachedLoot = {},
        cachedVehicles = {},
        cachedHazards = {},
        cachedSmokes = {},
        menuHooked = false,
        locHooked = false,
        catalogInjected = false,
        uiManagerHooked = false,
        guardsInstalled = false,
        guardCvarsApplied = false,
        deferredGuardsDone = false,
        guardBackups = {},
        guardPatched = setmetatable({}, { __mode = "k" }),
        blockedHttpReqs = setmetatable({}, { __mode = "k" }),
        blockedHttpCount = 0,
        silencedSubsystems = 0,
    },
    Cfg = {
        esp_master = true,
        esp_box = true,
        esp_skeleton = true,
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
    { R = 1.00, G = 0.22, B = 0.22, A = 1.0 }, -- 1: Red
    { R = 0.28, G = 0.87, B = 0.50, A = 1.0 }, -- 2: Green
    { R = 0.22, G = 0.74, B = 0.97, A = 1.0 }, -- 3: Cyan
    { R = 0.98, G = 0.80, B = 0.08, A = 1.0 }, -- 4: Yellow
    { R = 0.96, G = 0.45, B = 0.71, A = 1.0 }, -- 5: Pink
    { R = 1.00, G = 1.00, B = 1.00, A = 1.0 }, -- 6: White
}

local ueCache = {}
local function imp(name)
    if ueCache[name] ~= nil then
        return ueCache[name] or nil
    end
    local res = nil
    if type(_G.import) == "function" then
        local ok, v = pcall(_G.import, name)
        if ok and v ~= nil then res = v end
    end
    ueCache[name] = res or false
    return res
end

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
    if _G.slua and _G.slua.isValid then
        local ok, v = pcall(_G.slua.isValid, obj)
        return ok and v == true
    end
    return true
end

local function Vec2(x, y)
    local fn = _G.FVector2D or imp("Vector2D")
    if fn then
        local ok, v = pcall(fn, x, y)
        if ok and v then return v end
    end
    return { X = x, Y = y }
end

local function Vec3(x, y, z)
    local fn = _G.FVector or imp("Vector")
    if fn then
        local ok, v = pcall(fn, x, y, z)
        if ok and v then return v end
    end
    return { X = x, Y = y, Z = z }
end

local function Rot3(p, y, r)
    local fn = _G.FRotator or imp("Rotator")
    if fn then
        local ok, v = pcall(fn, p, y, r)
        if ok and v then return v end
    end
    return { Pitch = p, Yaw = y, Roll = r }
end

local function LinCol(r, g, b, a)
    local fn = imp("LinearColor") or _G.FLinearColor
    if fn then
        local ok, v = pcall(fn, r, g, b, a or 1.0)
        if ok and v then return v end
    end
    return { R = r, G = g, B = b, A = a or 1.0 }
end

local function SlateCol(lc)
    local fn = _G.FSlateColor or imp("SlateColor")
    if fn then
        local ok, v = pcall(fn, lc)
        if ok and v then return v end
    end
    return { SpecifiedColor = lc, ColorUseRule = 0 }
end

local function makeAnchors(minX, minY, maxX, maxY)
    local fn = _G.FAnchors or imp("Anchors")
    if fn then
        local ok4, a4 = pcall(fn, minX, minY, maxX, maxY)
        if ok4 and a4 then return a4 end
        local ok, a = pcall(fn)
        if ok and a then
            a.Minimum = Vec2(minX, minY)
            a.Maximum = Vec2(maxX, maxY)
            return a
        end
    end
    return { Minimum = Vec2(minX, minY), Maximum = Vec2(maxX, maxY) }
end

local function getWll()
    return _G.WidgetLayoutLibrary or imp("WidgetLayoutLibrary")
end

local function getMathLib()
    return _G.UKismetMathLibrary or _G.KismetMathLibrary or imp("KismetMathLibrary")
end

local function getSysLib()
    return _G.UKismetSystemLibrary or _G.KismetSystemLibrary or imp("KismetSystemLibrary")
end

local function getExecWorld(gp)
    if isValidObj(_G.GWorld) then return _G.GWorld end
    if gp and gp.GetWorld then
        local ok, w = pcall(gp.GetWorld)
        if ok and isValidObj(w) then return w end
    end
    if _G.Game and isValidObj(_G.Game) then return _G.Game end
    return nil
end

local function getGraphicGameInstance()
    local gi = nil
    pcall(function()
        local lg = safeReq("client.slua.logic.setting.logic_setting_graphics")
        if lg and type(lg.GetGameInstance) == "function" then
            local inst = lg.GetGameInstance()
            if inst and isValidObj(inst) then gi = inst end
        end
    end)
    return gi
end

local function execCvar(key, val, gp, pc)
    local valStr = tostring(val)
    local gi = getGraphicGameInstance()
    if gi and gi.ExecuteCMD then
        local ok = pcall(gi.ExecuteCMD, gi, key, valStr)
        if ok then
            Cryonex.State.diagGiCmd = true
            return true
        end
    end
    local cmd = key .. " " .. valStr
    local sys = getSysLib()
    if sys and sys.ExecuteConsoleCommand then
        local world = getExecWorld(gp)
        if world then
            local ok = pcall(sys.ExecuteConsoleCommand, world, cmd)
            if ok then return true end
        end
        local ok2 = pcall(sys.ExecuteConsoleCommand, nil, cmd)
        if ok2 then return true end
    end
    if isValidObj(pc) and pc.ConsoleCommand then
        local ok3 = pcall(pc.ConsoleCommand, pc, cmd, false)
        if ok3 then return true end
    end
    return false
end

local function execCmd(cmd, gp, pc)
    local k, v = tostring(cmd):match("^%s*(%S+)%s+(.-)%s*$")
    if k and v then
        return execCvar(k, v, gp, pc)
    end
    local sys = getSysLib()
    if sys and sys.ExecuteConsoleCommand then
        local world = getExecWorld(gp)
        if world then
            local ok = pcall(sys.ExecuteConsoleCommand, world, cmd)
            if ok then return true end
        end
        local ok2 = pcall(sys.ExecuteConsoleCommand, nil, cmd)
        if ok2 then return true end
    end
    if isValidObj(pc) and pc.ConsoleCommand then
        local ok3 = pcall(pc.ConsoleCommand, pc, cmd, false)
        if ok3 then return true end
    end
    return false
end

local function detectActivePkg()
    if Cryonex.State.activePkg then return Cryonex.State.activePkg end
    local pkg = nil
    pcall(function()
        local cf = io.open("/proc/self/cmdline", "rb")
        if cf then
            local raw = cf:read(128)
            cf:close()
            if type(raw) == "string" then
                pkg = raw:match("^([%w_.]+)")
            end
        end
    end)
    Cryonex.State.activePkg = pkg
    return pkg
end

local function detectCfgDir()
    if Cryonex.State.cfgDir then return Cryonex.State.cfgDir end
    local activePkg = detectActivePkg()
    if activePkg and activePkg ~= "" then
        local exactBase = "/storage/emulated/0/Android/data/" .. activePkg
            .. "/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp/"
        local f = io.open(exactBase .. "1.lua", "rb")
        if f then
            f:close()
            Cryonex.State.cfgDir = exactBase
            return exactBase
        end
        local w = io.open(exactBase .. "cryonex_lua_probe.tmp", "wb")
        if w then
            w:close()
            os.remove(exactBase .. "cryonex_lua_probe.tmp")
            Cryonex.State.cfgDir = exactBase
            return exactBase
        end
    end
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

local function writeDiagStatus(msg)
    pcall(function()
        local dir = detectCfgDir()
        if not dir then return end
        local f = io.open(dir .. "cryonex_status.txt", "w")
        if f then
            f:write(tostring(msg) .. "\n")
            f:close()
        end
    end)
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

function Cryonex.LoadSettings(initialLoad)
    local dir = detectCfgDir()
    if not dir then return end
    if initialLoad then
        for _, fname in ipairs({ "cryonex_pak_cfg.txt", "cryonex_lua_settings.txt" }) do
            local f = io.open(dir .. fname, "r")
            if f then
                local content = f:read("*a")
                f:close()
                if fname == "cryonex_pak_cfg.txt" then
                    Cryonex.State.lastPakCfgRaw = content
                end
                if type(content) == "string" then
                    for line in content:gmatch("[^\r\n]+") do
                        local k, v = line:match("^%s*([%w_]+)%s*=%s*(.-)%s*$")
                        if k and v then applyConfigLine(k, v) end
                    end
                end
            end
        end
        return
    end
    -- Live reload only if external cryonex_pak_cfg.txt changed on disk (never clobber in-game menu toggles)
    local f = io.open(dir .. "cryonex_pak_cfg.txt", "r")
    if f then
        local content = f:read("*a")
        f:close()
        if type(content) == "string" and content ~= Cryonex.State.lastPakCfgRaw then
            Cryonex.State.lastPakCfgRaw = content
            for line in content:gmatch("[^\r\n]+") do
                local k, v = line:match("^%s*([%w_]+)%s*=%s*(.-)%s*$")
                if k and v then applyConfigLine(k, v) end
            end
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

-- --- 1. Security, Telemetry, HTTP, Material Getter & File-Dump Guards ---
local function recordAndPatch(tbl, key, newVal)
    if type(tbl) ~= "table" and type(tbl) ~= "userdata" then return false end
    local patched = Cryonex.State.guardPatched
    local rec = patched[tbl]
    if not rec then
        rec = {}
        patched[tbl] = rec
    end
    if rec[key] then return true end
    local okGet, origVal = pcall(rawget, tbl, key)
    if not okGet then
        okGet, origVal = pcall(function() return tbl[key] end)
    end
    if not okGet then origVal = nil end
    local okSet = pcall(rawset, tbl, key, newVal)
    if not okSet then
        okSet = pcall(function() tbl[key] = newVal end)
    end
    if okSet then
        rec[key] = true
        local backups = Cryonex.State.guardBackups
        backups[#backups + 1] = { tbl = tbl, key = key, orig = origVal }
        return true
    end
    return false
end

local function stubTableMethods(tbl, names, retVal)
    if type(tbl) ~= "table" then return 0 end
    local count = 0
    for _, fn in ipairs(names) do
        local okF, cur = pcall(function() return tbl[fn] end)
        if okF and type(cur) == "function" then
            if recordAndPatch(tbl, fn, function() return retVal end) then
                count = count + 1
            end
        end
    end
    return count
end

local BLOCKED_HTTP_DOMAINS = {
    "anticheatexpert", "tss.tencent", "syzsdk",
    "android.bugly.qq.com", "crash.bugly.qq.com", "bugly",
    "rqd.uu.qq.com", "crashsight", "wetest",
    "crash2.gcloud", "logupload.gcloud", "gcloud.qq",
    "beacon.qq", "otheve.beacon", "othstr.beacon", "beacon",
    "h.trace.qq.com", "c.trace.qq.com", "f.trace.qq.com", "v.trace.qq.com",
    "oth.eve.mdt.qq.com", "mdt.qq", "analytics.m.qq.com",
    "log.tav", "firebaselogging", "firebaseremoteconfig",
    "feedback.wh", "report.qq", "reportlog", "tdos", "logupload",
    "act.tencentyun", "sngd", "tracer", "intlsdk",
    "igamecj", "gpubgm", "graph.facebook", "googleads", "doubleclick",
    "helpshift", "tdm", "apm", "safeguard", "weiyun",
    "cloudctrl", "sdkostrace", "logiservice.qcloud",
    "privacy.qq", "privacy.tencent", "mbgame", "csoversea",
    "aps_log", "mtp_detect", "network_loss", "client_error", "ue4crash",
}

local function isBlockedHttpUrl(url)
    if type(url) ~= "string" or url == "" then return false end
    local low = string.lower(url)
    for _, pat in ipairs(BLOCKED_HTTP_DOMAINS) do
        if low:find(pat, 1, true) then
            return true
        end
    end
    return false
end

local function makeInertHttpRequest()
    local urlVal = ""
    local req = {}
    function req:SetURL(u) urlVal = tostring(u or "") end
    function req:GetURL() return urlVal end
    function req:SetVerb() end
    function req:GetVerb() return "POST" end
    function req:SetHeader() end
    function req:SetContent() end
    function req:SetContentAsString() end
    function req:GetStatus() return 0 end
    function req:GetElapsedTime() return 0 end
    function req:CancelRequest() end
    function req:ProcessRequest()
        Cryonex.State.blockedHttpCount = Cryonex.State.blockedHttpCount + 1
        return false
    end
    function req:OnProcessRequestComplete() return nil end
    return req
end

local function isDumpSaveBlocked(s1, s2)
    local dumpPats = { "md5", "hash", "integrity", "crc", "sha", "sig", "puffer_temp", "1.lua", "cryonex" }
    for _, arg in ipairs({ s1, s2 }) do
        if type(arg) == "string" and arg ~= "" then
            local low = string.lower(arg)
            for _, p in ipairs(dumpPats) do
                if low:find(p, 1, true) then
                    return true
                end
            end
        end
    end
    return false
end

local SECURITY_SS_MODS = {
    "GameLua.Mod.BaseMod.Common.Subsystem.SpectateAndReplaySubsystem",
    "GameLua.ExtraModule.MLAI.Client.AIReplaySubsystem",
    "client.slua.logic.replay.logic_report_replay",
    "GameLua.Dev.Subsystem.ShootVerifySubSystemClient",
    "GameLua.Mod.Escape.Gameplay.Subsystem.BehaviorScoreSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientCircleFlowSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientHawkEyePatrolSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.InspectionSystemReportClientLogicSubsystem",
    "GameLua.Mod.BaseMod.DS.Security.InspectionSystemReportDSLogicSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientAimTrackingSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientRenderCheckSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientWallhackDetectionSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientESPDetectionSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientGlueHiaSystem",
    "GameLua.Mod.BaseMod.Client.Security.ModifierExceptionSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.PlayerSecurityInfoSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.SimulateCharacterSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientDataStatistcsSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientReportPlayerSubsystem",
    "GameLua.Mod.BaseMod.DS.Security.DSReportPlayerSubsystem",
    "GameLua.Mod.BaseMod.DS.Security.DSHawkEyePatrolSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientMemoryGuardSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientKernelCheckSubsystem",
    "GameLua.Mod.BaseMod.Client.Security.ClientAntiCheatSubsystem",
    "GameLua.Mod.BaseMod.DS.Security.AFKReportorSubsystem",
    "GameLua.Mod.TDM.Gameplay.Subsystem.TDMAFKReportorSubsystem",
    "GameLua.Mod.BaseMod.Common.Security.SecurityNotifyPCFeature",
    "GameLua.Mod.BaseMod.Common.Security.SecurityCommonUtils",
    "GameLua.Mod.BaseMod.DS.Security.DSCommonTLogSubsystem",
    "GameLua.Mod.BaseMod.DS.Security.DSFightTLogSubsystem",
    "GameLua.Mod.BaseMod.DS.Security.DSSecurityTLogSubsystem",
    "GameLua.Mod.BaseMod.GamePlay.AI.AITrackingLogSubsystem",
    "GameLua.Mod.CreativeBase.Gameplay.Subsystem.CreativeDevDebugSubsystem",
    "GameLua.Mod.CreativeBase.Gameplay.Subsystem.CreativeModeDeathRecordSubsystem",
    "GameLua.Mod.PlanBT.Gameplay.Subsystem.DSActiveSubsystem",
    "client.network.Protocol.BattleReportHandler",
    "client.network.Protocol.ClientErrorReportHandler",
    "client.network.Protocol.ClientTlogHandler",
    "client.network.Protocol.LobbyPingReportHandler",
    "client.network.Protocol.EmulatorHandler",
    "client.network.Protocol.GodzillaBanHandler",
    "client.network.Protocol.AccessRestrictionHandler",
    "client.network.Protocol.AntiaddctionHandler",
    "client.network.Protocol.LoginVerifyHandler",
    "client.network.Protocol.BugHandler",
    "client.network.Protocol.WeekRportHandler",
    "client.slua.logic.download.report.puffer_tlog",
    "client.slua.logic.ban.ClientBanLogic",
    "client.common.ban_util",
    "client.logic.login.emulator_scanner",
    "client.slua.logic.report.EquipmentExceptionReport",
    "client.slua.logic.report.ToolReportUtil",
    "client.slua.data.BasicData.BasicDataTLogReport",
    "client.slua.data.BasicData.BasicDataClientReport",
    "client.slua.data.BasicData.BasicDataReport",
    "client.slua.config.tlog.tlog_report_utils",
    "client.logic.data.logic_ds_monitor",
}

local SUBSYSTEM_SHORT_NAMES = {
    "ClientAimTrackingSubsystem", "ClientRenderCheckSubsystem",
    "ClientWallhackDetectionSubsystem", "ClientESPDetectionSubsystem",
    "ClientGlueHiaSystem", "ModifierExceptionSubsystem",
    "PlayerSecurityInfoSubsystem", "SimulateCharacterSubsystem",
    "ClientDataStatistcsSubsystem", "ClientReportPlayerSubsystem",
    "DSReportPlayerSubsystem", "ClientCircleFlowSubsystem",
    "ClientHawkEyePatrolSubsystem", "DSHawkEyePatrolSubsystem",
    "InspectionSystemReportClientLogicSubsystem", "InspectionSystemReportDSLogicSubsystem",
    "ShootVerifySubSystemClient", "BehaviorScoreSubsystem",
    "SpectateAndReplaySubsystem", "AIReplaySubsystem",
    "AFKReportorSubsystem", "TDMAFKReportorSubsystem",
    "HiggsBosonComponent", "FileCheckSubsystem",
    "AssetCheckSubsystem", "IntegrityCheckSubsystem",
    "PakCheckSubsystem", "MemoryCheckSubsystem",
    "SpeedCheckSubsystem", "WallCheckSubsystem",
    "AvatarExceptionSubsystem", "CoronaLabSubsystem",
    "ClientSecMrpcsFlowSubsystem", "AntiCheatSubsystem",
    "SignatureVerifySubsystem", "MD5CheckSubsystem", "PakVerifySubsystem",
}

local NOOP_FALSE_METHODS = {
    "TakeScreenshot", "MakePicture", "ReMakePicture", "MTDePicture", "ReMTDePicture",
    "HasCaptured", "HasESP", "CheckOverlay", "IsEmulator", "IsDebuggerPresent",
    "CheckRemoteDebuggerPresent", "SendVerifyData", "ReportBulletHit", "UploadHitInfo",
    "VerifyShot", "OnShootVerifyFailed", "ReportCircleFlow", "SendCircleData",
    "ReportPlayerPosition", "ReportCheat", "ReportSuspicious", "ReportSuspiciousPlayer",
    "ReportIllegalProgram", "ReportWallHack", "ReportAimbot", "ReportSpeedHack",
    "ReportMagicBullet", "ReportAbnormalMaterial", "ReportDepthTestChange",
    "ReportMemoryException", "ReportMaterialScan", "ReportShaderOverride",
    "SendReportTLog", "ReportTLogEvent", "SendTlog", "SendSecTLog",
    "ReportData", "SendData", "SendToServer", "CollectTelemetry", "CollectData",
    "CollectSecurityInfo", "StopCollection", "StartScan", "GetScanResult",
    "ReportScanResult", "ReportEvent", "ReportAllPlayerInfo", "SendReportReq",
    "UploadReplay", "ReportReplay", "ReportBehavior", "CalcFinalScore",
    "CheckModifier", "ValidateModifier", "ReportModifierError",
    "ReportLocation", "SendLocationData", "StartCheck", "StopCheck",
    "ReportAbnormalFile", "ReportInvalidAvatar", "CheckAvatarIntegrity",
    "CheckIsWeaponInBlackList", "MarkSuspiciousPlayer", "AskForInspector",
    "SendReportToInspector", "DelayKickOutPlayer", "ActiveKickNotify",
    "CanInspectorBroadcast", "SendComplaintReq", "SubmitReport",
    "send_battle_report", "send_client_error_report", "send_client_crash_report",
    "send_emulator_info", "send_lobby_ping_report", "send_ingame_ping_report",
    "send_godzilla_ban_req", "send_access_restriction_req", "send_anti_addiction_req",
    "send_login_verify_req", "send_device_verify_req", "send_report_bug_info",
    "send_week_report", "ReportException", "SendCrash", "ReportUserException",
    "BugglyPostExceptionFull", "CheckCanBugglyPostException", "FlushEvents",
}

local NOOP_TRUE_METHODS = {
    "IsVisionNormal", "IsAimNormal", "IsMemoryClean", "IsValidAvatar",
    "VerifyFileSignature", "CheckIntegrity", "VerifyBoot", "VerifyModule",
    "VerifyLocation", "VerifyFileIntegrity", "CheckFileIntegrity",
}

local function hookRenderTarget(target, isMesh)
    if type(target) ~= "table" and type(target) ~= "userdata" then return false end
    local hooked = false
    local tables = {}
    if type(target) == "table" then
        tables[#tables + 1] = target
    else
        tables[#tables + 1] = target
        local okMt, mt = pcall(getmetatable, target)
        if okMt and type(mt) == "table" then
            tables[#tables + 1] = mt
            if type(mt.__index) == "table" then
                tables[#tables + 1] = mt.__index
            end
        end
    end
    for _, t in ipairs(tables) do
        pcall(function()
            if not isMesh then
                if type(t.GetDisableDepthTest) == "function" then
                    local orig = t.GetDisableDepthTest
                    if recordAndPatch(t, "GetDisableDepthTest", function(...)
                        if Cryonex.Cfg.wall_enable or Cryonex.Cfg.weapon_glow then return false end
                        return orig(...)
                    end) then hooked = true end
                end
                if type(t.GetBlendMode) == "function" then
                    local orig = t.GetBlendMode
                    if recordAndPatch(t, "GetBlendMode", function(...)
                        if Cryonex.Cfg.wall_enable or Cryonex.Cfg.weapon_glow then return 0 end
                        return orig(...)
                    end) then hooked = true end
                end
                if type(t.VerifyMaterial) == "function" then
                    if recordAndPatch(t, "VerifyMaterial", function() return true end) then hooked = true end
                end
            else
                for _, gName in ipairs({ "GetRenderCustomDepth", "IsRenderedOnCustomDepth" }) do
                    if type(t[gName]) == "function" then
                        local orig = t[gName]
                        if recordAndPatch(t, gName, function(selfObj, ...)
                            if Cryonex.State.moddedWallMeshes[selfObj] or Cryonex.State.moddedWeapons[selfObj]
                                or Cryonex.Cfg.wall_enable or Cryonex.Cfg.weapon_glow then
                                return false
                            end
                            return orig(selfObj, ...)
                        end) then hooked = true end
                    end
                end
                for _, sName in ipairs({ "GetCustomDepthStencilValue", "GetCustomDepthStencilWriteMask" }) do
                    if type(t[sName]) == "function" then
                        local orig = t[sName]
                        if recordAndPatch(t, sName, function(selfObj, ...)
                            if Cryonex.State.moddedWallMeshes[selfObj] or Cryonex.State.moddedWeapons[selfObj]
                                or Cryonex.Cfg.wall_enable or Cryonex.Cfg.weapon_glow then
                                return 0
                            end
                            return orig(selfObj, ...)
                        end) then hooked = true end
                    end
                end
            end
        end)
    end
    return hooked
end

local function hookMeshMetatable(mesh)
    if not Cryonex.Cfg.mute_telemetry or not mesh then return end
    hookRenderTarget(mesh, true)
end

function Cryonex.UninstallSecurityGuards(gp, pc)
    local backups = Cryonex.State.guardBackups
    for i = #backups, 1, -1 do
        local b = backups[i]
        if b and b.tbl then
            local ok = pcall(rawset, b.tbl, b.key, b.orig)
            if not ok then
                pcall(function() b.tbl[b.key] = b.orig end)
            end
        end
    end
    pcall(function()
        execCmd("pak.DisablePakSignatureCheck 0", gp, pc)
        execCmd("pakchunk.EnableSignatureCheck 1", gp, pc)
        execCmd("s.VerifyPak 1", gp, pc)
        execCmd("sig.Check 1", gp, pc)
        execCmd("security.DisableChecks 0", gp, pc)
    end)
    Cryonex.State.guardBackups = {}
    Cryonex.State.guardPatched = setmetatable({}, { __mode = "k" })
    Cryonex.State.blockedHttpReqs = setmetatable({}, { __mode = "k" })
    Cryonex.State.guardsInstalled = false
    Cryonex.State.guardCvarsApplied = false
    Cryonex.State.deferredGuardsDone = false
    Cryonex.State.silencedSubsystems = 0
end

function Cryonex.InstallSecurityGuards(gp, pc)
    if not Cryonex.Cfg.mute_telemetry then
        if Cryonex.State.guardsInstalled then
            Cryonex.UninstallSecurityGuards(gp, pc)
        end
        return
    end

    -- 1a. Extra Integrity & Signature CVars (retry until GameInstance/world accepts commands)
    if not Cryonex.State.guardCvarsApplied then
        pcall(function()
            local ok1 = execCmd("pak.DisablePakSignatureCheck 1", gp, pc)
            local ok2 = execCmd("pakchunk.EnableSignatureCheck 0", gp, pc)
            local ok3 = execCmd("s.VerifyPak 0", gp, pc)
            local ok4 = execCmd("sig.Check 0", gp, pc)
            local ok5 = execCmd("security.DisableChecks 1", gp, pc)
            if ok1 or ok2 or ok3 or ok4 or ok5 then
                Cryonex.State.guardCvarsApplied = true
            end
        end)
    end

    local silenced = 0

    -- 1b. Lua Security Subsystems & Protocol Handlers (40+ modules)
    pcall(function()
        for _, m in ipairs(SECURITY_SS_MODS) do
            local mod = safeReq(m)
            if type(mod) == "table" then
                if stubTableMethods(mod, NOOP_FALSE_METHODS, false) > 0 then
                    silenced = silenced + 1
                end
                stubTableMethods(mod, NOOP_TRUE_METHODS, true)
            end
        end
    end)

    -- 1c. Dynamic SubsystemMgr lookups (ClientAimTracking / RenderCheck / WallhackDetection / GlueHia / ModifierException / PlayerSecurityInfo)
    local hasSsMgr = false
    pcall(function()
        local ssMgr = safeReq("GameLua.GameCore.Module.Subsystem.SubsystemMgr")
        if type(ssMgr) == "table" and type(ssMgr.Get) == "function" then
            hasSsMgr = true
            for _, name in ipairs(SUBSYSTEM_SHORT_NAMES) do
                local ok1, inst = pcall(ssMgr.Get, ssMgr, name)
                if not ok1 or not inst then
                    ok1, inst = pcall(ssMgr.Get, name)
                end
                if ok1 and type(inst) == "table" then
                    if stubTableMethods(inst, NOOP_FALSE_METHODS, false) > 0 then
                        silenced = silenced + 1
                    end
                    stubTableMethods(inst, NOOP_TRUE_METHODS, true)
                    stubTableMethods(inst, { "GetVisibilityRate" }, 1.0)
                end
            end
        end
    end)

    -- 1d. HiggsBosonComponent, GameSafeCallbacks, GameplayCallbacks, EventSystem & slua bytecode/signature checks
    pcall(function()
        local higgs = safeReq("GameLua.Mod.BaseMod.Common.Security.HiggsBosonComponent")
        if type(higgs) == "table" then
            recordAndPatch(higgs, "bMHActive", false)
            recordAndPatch(higgs, "bCallPreReplication", false)
            stubTableMethods(higgs, { "Initialize", "ctor", "OnInit", "Check", "Verify" }, false)
            silenced = silenced + 1
        end

        if type(_G.GameSafeCallbacks) == "table" then
            recordAndPatch(_G.GameSafeCallbacks, "BlackList", {})
            stubTableMethods(_G.GameSafeCallbacks, NOOP_FALSE_METHODS, false)
            silenced = silenced + 1
        end

        if type(_G.GameplayCallbacks) == "table" then
            stubTableMethods(_G.GameplayCallbacks, {
                "OnDSPlayerStateChanged", "CheckReportSecAttackFlowWithAttackFlow",
                "CheckReportSecAttackFlow", "OnPlayerRPCValidateFailed",
                "OnPlayerActorChannelError", "OnPlayerSpectateException",
                "OnShutdownAfterError", "ReportAttackFlow", "ReportSecAttackFlow",
                "ReportWallHack", "ReportAimbot", "ReportSpeedHack", "ReportMagicBullet",
                "ReportAbnormalMaterial", "ReportDepthTestChange", "ReportMemoryException",
                "ReportMaterialScan", "ReportShaderOverride",
            }, false)
            silenced = silenced + 1
        end

        for _, evtSrc in ipairs({ _G.EventSystem, safeReq("GameLua.Mod.BaseMod.Common.EventSystem") }) do
            if type(evtSrc) == "table" and type(evtSrc.postEvent) == "function" then
                local origPost = evtSrc.postEvent
                recordAndPatch(evtSrc, "postEvent", function(a, b, ...)
                    local evName = type(a) == "string" and a or (type(b) == "string" and b or nil)
                    if evName then
                        local low = string.lower(evName)
                        if low:find("security", 1, true) or low:find("cheat", 1, true)
                            or low:find("anticheat", 1, true) or low:find("integrity", 1, true)
                            or low:find("wallhack", 1, true) or low:find("aimbot", 1, true) then
                            return false
                        end
                    end
                    return origPost(a, b, ...)
                end)
            end
        end

        if type(_G.slua) == "table" then
            recordAndPatch(_G.slua, "disableSignatureCheck", true)
            stubTableMethods(_G.slua, { "getSignature" }, "")
            stubTableMethods(_G.slua, { "verifyBytecode", "checkIntegrity", "check", "verify" }, true)
        end
        for _, sModName in ipairs({ "slua_loader", "slua.loader", "slua.serialize" }) do
            local sm = safeReq(sModName)
            if type(sm) == "table" then
                recordAndPatch(sm, "disableSignatureCheck", true)
                stubTableMethods(sm, { "getSignature" }, "")
                stubTableMethods(sm, { "verifyBytecode", "checkIntegrity", "check", "verify" }, true)
            end
        end

        for _, gName in ipairs({
            "ScreenshotMaker", "ScreenshotMTDer", "TssSdk", "CoronaLab",
            "TApmHelper", "CrashSight", "TLog", "AvatarUtils", "PlayerSecurityInfo",
        }) do
            if type(_G[gName]) == "table" then
                stubTableMethods(_G[gName], NOOP_FALSE_METHODS, false)
                stubTableMethods(_G[gName], NOOP_TRUE_METHODS, true)
                stubTableMethods(_G[gName], { "GetFileMD5", "GetMD5", "GetModuleHash" }, "")
                silenced = silenced + 1
            end
        end
    end)

    -- 1e. In-Game FHttpModule / http_manager Domain Blocker (~55 telemetry & anti-cheat domains)
    local httpHooked = false
    pcall(function()
        local function hookHttpModuleObj(hm)
            if (type(hm) == "table" or type(hm) == "userdata") and type(hm.CreateRequest) == "function" then
                local origCreate = hm.CreateRequest
                if recordAndPatch(hm, "CreateRequest", function(selfOrArg, ...)
                    local req = origCreate(selfOrArg, ...)
                    if type(req) == "table" or type(req) == "userdata" then
                        pcall(function()
                            local mtHooked = false
                            if type(req) == "userdata" then
                                local okMt, mt = pcall(getmetatable, req)
                                local target = (okMt and type(mt) == "table") and ((type(mt.__index) == "table" and mt.__index) or mt) or nil
                                if type(target) == "table" then
                                    if type(target.SetURL) == "function" then
                                        local origSetUrl = target.SetURL
                                        if recordAndPatch(target, "SetURL", function(rSelf, url, ...)
                                            if isBlockedHttpUrl(url) then
                                                Cryonex.State.blockedHttpReqs[rSelf] = true
                                                return
                                            end
                                            Cryonex.State.blockedHttpReqs[rSelf] = nil
                                            return origSetUrl(rSelf, url, ...)
                                        end) then mtHooked = true end
                                    end
                                    if type(target.ProcessRequest) == "function" then
                                        local origProc = target.ProcessRequest
                                        recordAndPatch(target, "ProcessRequest", function(rSelf, ...)
                                            if Cryonex.State.blockedHttpReqs[rSelf] then
                                                Cryonex.State.blockedHttpCount = Cryonex.State.blockedHttpCount + 1
                                                return false
                                            end
                                            return origProc(rSelf, ...)
                                        end)
                                    end
                                end
                            end
                            if not mtHooked then
                                local blockedUrl = false
                                if type(req.SetURL) == "function" then
                                    local origSetUrl = req.SetURL
                                    req.SetURL = function(rSelf, url, ...)
                                        if isBlockedHttpUrl(url) then
                                            blockedUrl = true
                                            return
                                        end
                                        return origSetUrl(rSelf, url, ...)
                                    end
                                end
                                if type(req.ProcessRequest) == "function" then
                                    local origProc = req.ProcessRequest
                                    req.ProcessRequest = function(rSelf, ...)
                                        if blockedUrl then
                                            Cryonex.State.blockedHttpCount = Cryonex.State.blockedHttpCount + 1
                                            return false
                                        end
                                        return origProc(rSelf, ...)
                                    end
                                end
                            end
                        end)
                    end
                    return req
                end) then
                    httpHooked = true
                end
            end
        end
        hookHttpModuleObj(_G.FHttpModule)
        hookHttpModuleObj(imp("HttpModule"))
        if type(_G.HttpRequest) == "function" then
            local origHttpReq = _G.HttpRequest
            recordAndPatch(_G, "HttpRequest", function(url, ...)
                if isBlockedHttpUrl(url) then
                    Cryonex.State.blockedHttpCount = Cryonex.State.blockedHttpCount + 1
                    return makeInertHttpRequest()
                end
                return origHttpReq(url, ...)
            end)
            httpHooked = true
        elseif type(_G.HttpRequest) == "table" then
            hookHttpModuleObj(_G.HttpRequest)
        end
        for _, netModName in ipairs({
            "client.slua.logic.network.http_manager",
            "common.http_manager",
            "client.slua.logic.network.logic_network",
            "GameLua.GameCore.Module.Network.NetworkManager",
        }) do
            local nm = safeReq(netModName)
            if type(nm) == "table" then
                for _, mName in ipairs({ "CreateRequest", "Request", "HttpGet", "HttpPost", "Send", "SendRequest", "Post", "Get", "Upload", "Report" }) do
                    if type(nm[mName]) == "function" then
                        local origFn = nm[mName]
                        recordAndPatch(nm, mName, function(a, b, ...)
                            local u = (type(a) == "string" and a) or (type(b) == "string" and b)
                            if u and isBlockedHttpUrl(u) then
                                Cryonex.State.blockedHttpCount = Cryonex.State.blockedHttpCount + 1
                                return false
                            end
                            return origFn(a, b, ...)
                        end)
                    end
                end
            end
        end
    end)

    -- 1f. Material & Render Getter Spoofing (for Wallhack / Weapon Glow)
    local matHooked = false
    pcall(function()
        for _, clsName in ipairs({ "Material", "MaterialInstance", "MaterialInstanceDynamic" }) do
            local cls = imp(clsName) or _G["U" .. clsName]
            if hookRenderTarget(cls, false) then
                matHooked = true
            end
        end
        for _, compName in ipairs({ "PrimitiveComponent", "MeshComponent", "SkeletalMeshComponent", "StaticMeshComponent" }) do
            local comp = imp(compName) or _G["U" .. compName]
            if hookRenderTarget(comp, true) then
                matHooked = true
            end
        end
    end)

    -- 1g. FFileHelper.SaveStringToFile Integrity / Hash-Dump Guard
    local fhHooked = false
    pcall(function()
        for _, fh in ipairs({ _G.FFileHelper, imp("FileHelper") }) do
            if (type(fh) == "table" or type(fh) == "userdata") and type(fh.SaveStringToFile) == "function" then
                local origSave = fh.SaveStringToFile
                if recordAndPatch(fh, "SaveStringToFile", function(a, b, c, ...)
                    local s1 = (type(a) == "string") and a or ((type(b) == "string") and b or nil)
                    local s2 = (type(b) == "string" and b ~= s1) and b or ((type(c) == "string") and c or nil)
                    if isDumpSaveBlocked(s1, s2) then
                        return true
                    end
                    return origSave(a, b, c, ...)
                end) then
                    fhHooked = true
                end
            end
        end
    end)

    Cryonex.State.silencedSubsystems = Cryonex.State.silencedSubsystems + silenced
    Cryonex.State.guardsInstalled = true
    if Cryonex.State.guardCvarsApplied and hasSsMgr and httpHooked and matHooked and fhHooked then
        Cryonex.State.deferredGuardsDone = true
    end
end

-- --- 2. Context Helpers ---
local function getContext()
    local gp = _G.GameplayData or safeReq("GameLua.GameCore.Data.GameplayData")
    local localChar = nil
    if gp and gp.GetPlayerCharacter then
        local ok, ch = pcall(gp.GetPlayerCharacter)
        if ok and isValidObj(ch) then localChar = ch end
    end
    local pc = nil
    if localChar and localChar.GetPlayerControllerSafety then
        local ok, c = pcall(localChar.GetPlayerControllerSafety, localChar)
        if ok and isValidObj(c) then pc = c end
    end
    if not pc and _G.slua_GameFrontendHUD and _G.slua_GameFrontendHUD.GetPlayerController then
        local ok, c = pcall(_G.slua_GameFrontendHUD.GetPlayerController)
        if ok and isValidObj(c) then pc = c end
    end
    local camMgr = (pc and pc.PlayerCameraManager) or nil
    if not isValidObj(camMgr) and gp and gp.GetPlayerCameraManager and pc then
        local ok, cm = pcall(gp.GetPlayerCameraManager, pc, 0)
        if ok and isValidObj(cm) then camMgr = cm end
    end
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

local function isAlivePawn(p)
    if not isValidObj(p) then return false end
    local alive = true
    pcall(function()
        if p.bDead == true then alive = false; return end
        if p.HealthStatus ~= nil and p.HealthStatus == 2 then alive = false; return end
        if type(p.Health) == "number" and p.Health <= 0.1 then alive = false; return end
        if type(p.IsAlive) == "function" then
            local ok, v = pcall(p.IsAlive, p)
            if ok and v == false then alive = false; return end
        end
    end)
    return alive
end

local function isBotChar(ch)
    if not isValidObj(ch) then return false end
    local ok, v = pcall(function()
        return ch.bIsAI == true or ch.bIsABot == true or ch.bIsMLAI == true
            or (ch.IsAI and ch:IsAI() == true)
            or (ch.IsBot and ch:IsBot() == true)
    end)
    return ok and v == true
end

local function getBoneWorldPos(p, boneName, fallbackZ)
    if not isValidObj(p) then return nil end
    local loc = getActorLocation(p)
    local pos = nil
    pcall(function()
        if type(p.GetBonePos) == "function" then
            local r1, r2 = p:GetBonePos(boneName, Vec3(0, 0, 0))
            local v = (type(r2) == "userdata" or type(r2) == "table") and r2 or r1
            if (type(v) == "userdata" or type(v) == "table") and ((tonumber(v.X) or 0) ~= 0 or (tonumber(v.Y) or 0) ~= 0 or (tonumber(v.Z) or 0) ~= 0) then
                pos = v; return
            end
        end
        if type(p.GetSocketLocation) == "function" then
            local v = p:GetSocketLocation(boneName)
            if v and ((tonumber(v.X) or 0) ~= 0 or (tonumber(v.Y) or 0) ~= 0 or (tonumber(v.Z) or 0) ~= 0) then
                pos = v; return
            end
        end
        if isValidObj(p.Mesh) and type(p.Mesh.GetSocketLocation) == "function" then
            local v = p.Mesh:GetSocketLocation(boneName)
            if v and ((tonumber(v.X) or 0) ~= 0 or (tonumber(v.Y) or 0) ~= 0 or (tonumber(v.Z) or 0) ~= 0) then
                pos = v; return
            end
        end
    end)
    if pos then
        if loc and boneName == "head" and math.abs((tonumber(pos.Z) or 0) - (tonumber(loc.Z) or 0)) < 25 then
            return Vec3(loc.X, loc.Y, loc.Z + (fallbackZ or 78))
        end
        return pos
    end
    if loc and fallbackZ then
        return Vec3(loc.X, loc.Y, loc.Z + fallbackZ)
    end
    return loc
end

local function projectWorld(pc, worldPos, vpW, vpH, playerRelative)
    if not worldPos or not isValidObj(pc) then return false, 0, 0 end
    local out = Vec2(0, 0)
    local rel = (playerRelative == true)
    local ok, projOk, projVec = false, false, nil
    if type(pc.ProjectWorldLocationToScreen) == "function" then
        ok, projOk, projVec = pcall(pc.ProjectWorldLocationToScreen, pc, worldPos, out, rel)
    else
        local wll = getWll()
        if wll and wll.ProjectWorldLocationToScreen then
            ok, projOk, projVec = pcall(wll.ProjectWorldLocationToScreen, pc, worldPos, out, rel)
        end
    end
    if not ok or projOk ~= true then return false, 0, 0 end
    if type(projVec) == "userdata" or type(projVec) == "table" then
        out = projVec
    end
    if type(out) ~= "userdata" and type(out) ~= "table" then return false, 0, 0 end
    local okXY, sx, sy = pcall(function() return tonumber(out.X) or -9999, tonumber(out.Y) or -9999 end)
    if not okXY then return false, 0, 0 end
    if sx == 0 and sy == 0 then return false, 0, 0 end
    if vpW and vpH then
        if sx < -300 or sx > vpW + 300 or sy < -300 or sy > vpH + 300 then
            return false, sx, sy
        end
    end
    return true, sx, sy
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
local function tickGraphicsAndFov(gp, localChar, pc, camMgr)
    -- 165 FPS unlock
    if Cryonex.Cfg.unlock_165fps then
        if Cryonex.State.fpsCvarsApplied ~= true then
            Cryonex.State.fpsCvarsApplied = true
            execCmd("t.MaxFPS 165", gp, pc)
            execCmd("r.FrameRateLimit 165", gp, pc)
            pcall(function()
                local lg = safeReq("client.slua.logic.setting.logic_setting_graphics")
                if lg and type(lg) == "table" and not lg.__CRYONEX_FPS_HOOKED then
                    lg.__CRYONEX_FPS_HOOKED = true
                    if type(lg.SetFPS) == "function" then
                        local origSet = lg.SetFPS
                        lg.SetFPS = function(selfObj, val, ...)
                            local r = origSet(selfObj, val, ...)
                            if Cryonex.Cfg.unlock_165fps then
                                execCmd("t.MaxFPS 165", gp, pc)
                                execCmd("r.FrameRateLimit 165", gp, pc)
                            end
                            return r
                        end
                    end
                end
            end)
        end
        pcall(function()
            local gDb = safeReq("client.slua.umg.NewSetting.GraphicsNew.GraphicSettingDB")
            if gDb and type(gDb) == "table" and gDb.MaxFPSLevel and gDb.MaxFPSLevel < 7 then
                gDb.MaxFPSLevel = 7
            end
            local scfg = safeReq("client.logic.setting.setting_config")
            if scfg and type(scfg) == "table" and scfg.MaxFrameRate then
                scfg.MaxFrameRate = 165
            end
        end)
    elseif Cryonex.State.fpsCvarsApplied == true then
        Cryonex.State.fpsCvarsApplied = false
        execCmd("t.MaxFPS 60", gp, pc)
        execCmd("r.FrameRateLimit 60", gp, pc)
    end

    -- iPad View & Small Scope FOV (ThirdPersonCameraComponent + pc:FOV + VehicleCameraComponent)
    pcall(function()
        if not isValidObj(localChar) then return end
        local isAds = (localChar.bIsGunADS == true) or (localChar.bIsWeaponAiming == true)
        local veh = localChar.CurrentVehicle
        local inVeh = isValidObj(veh)
        local targetFov = 0

        if Cryonex.Cfg.ipad_scope and isAds then
            targetFov = math.max(30, math.min(120, tonumber(Cryonex.Cfg.ipad_scope_fov) or 75))
        elseif Cryonex.Cfg.ipad_view and not isAds then
            local baseFov = math.max(80, math.min(125, tonumber(Cryonex.Cfg.ipad_fov) or 105))
            targetFov = inVeh and math.min(125, baseFov + 8) or baseFov
        end

        if targetFov > 0 then
            if pc and pc.FOV then pcall(pc.FOV, pc, targetFov) end
            if isValidObj(localChar.ThirdPersonCameraComponent) then
                localChar.ThirdPersonCameraComponent.FieldOfView = targetFov
            end
            if inVeh and isValidObj(veh.VehicleCameraComponent) then
                veh.VehicleCameraComponent.FieldOfView = targetFov
            end
            Cryonex.State.ipadWasActive = true
        elseif Cryonex.State.ipadWasActive then
            Cryonex.State.ipadWasActive = false
            if pc and pc.FOV then pcall(pc.FOV, pc, 0) end
            if isValidObj(localChar.ThirdPersonCameraComponent) then
                localChar.ThirdPersonCameraComponent.FieldOfView = 90
            end
            if inVeh and isValidObj(veh.VehicleCameraComponent) then
                veh.VehicleCameraComponent.FieldOfView = 90
            end
        end
    end)

    -- World Environment CVars (apply on change + periodic refresh every ~2s while active)
    local doPeriodic = (Cryonex.State.tickCount % 60 == 0)
    if Cryonex.Cfg.remove_fog then
        if Cryonex.State.fogApplied ~= true or doPeriodic then
            Cryonex.State.fogApplied = true
            execCmd("r.Fog 0", gp, pc)
            execCmd("r.VolumetricFog 0", gp, pc)
            execCmd("r.SkyAtmosphere 0", gp, pc)
        end
    elseif Cryonex.State.fogApplied == true then
        Cryonex.State.fogApplied = false
        execCmd("r.Fog 1", gp, pc)
        execCmd("r.VolumetricFog 1", gp, pc)
        execCmd("r.SkyAtmosphere 1", gp, pc)
    end

    if Cryonex.Cfg.remove_grass then
        if Cryonex.State.grassApplied ~= true or doPeriodic then
            Cryonex.State.grassApplied = true
            execCvar("grass.DensityScale", "0", gp, pc)
            execCvar("grass.DiscardDataOnLoad", "1", gp, pc)
            execCvar("r.Foliage.DensityScale", "0", gp, pc)
            execCvar("foliage.DensityScale", "0", gp, pc)
            execCvar("foliage.CullAll", "1", gp, pc)
        end
    elseif Cryonex.State.grassApplied == true then
        Cryonex.State.grassApplied = false
        execCvar("grass.DensityScale", "1", gp, pc)
        execCvar("grass.DiscardDataOnLoad", "0", gp, pc)
        execCvar("r.Foliage.DensityScale", "1", gp, pc)
        execCvar("foliage.DensityScale", "1", gp, pc)
        execCvar("foliage.CullAll", "0", gp, pc)
    end

    if Cryonex.Cfg.remove_trees then
        if Cryonex.State.treesApplied ~= true or doPeriodic then
            Cryonex.State.treesApplied = true
            execCvar("foliage.DensityScale", "0", gp, pc)
            execCvar("r.Foliage.DensityScale", "0", gp, pc)
            execCvar("foliage.MinimumScreenSize", "10000", gp, pc)
            execCvar("r.DisableTreeRender", "1", gp, pc)
        end
    elseif Cryonex.State.treesApplied == true then
        Cryonex.State.treesApplied = false
        execCvar("foliage.DensityScale", "1", gp, pc)
        execCvar("r.Foliage.DensityScale", "1", gp, pc)
        execCvar("foliage.MinimumScreenSize", "0.0001", gp, pc)
        execCvar("r.DisableTreeRender", "0", gp, pc)
    end
end

-- --- 4. Per-Weapon Recoil, Crosshair, Glow, Speed & Fast Car ---
local function getWeaponRecoilFactor(wName)
    if not Cryonex.Cfg.per_weapon_recoil or not wName then return 1.0 end
    local l = string.lower(tostring(wName))
    if l:find("m762") or l:find("beryl") or l:find("mk14") then return 1.0 end
    if l:find("akm") or l:find("groza") then return 0.95 end
    if l:find("m416") or l:find("aug") or l:find("scar") then return 0.85 end
    if l:find("ump") or l:find("vector") or l:find("uzi") or l:find("vss") then return 0.72 end
    return 0.88
end

local RECOIL_FIELDS = {
    "AccessoriesHRecoilFactor",
    "AccessoriesVRecoilFactor",
    "RecoilKick",
    "RecoilKickADS",
    "AnimationKick",
    "ShootCameraShakeScale",
    "FireCameraShakeScale",
    "AimCameraShakeScale",
    "VerticalRecoilMax",
    "VerticalRecoilMin",
    "VerticalRecoilVariation",
    "VerticalRecoveryMax",
    "HorizontalRecoilMax",
    "HorizontalRecoilMin",
    "RecoilSpeedHorizontal",
    "RecoilSpeedVertical",
    "RecoilModifierStand",
    "RecoilModifierCrouch",
    "RecoilModifierProne",
}

local SPREAD_FIELDS = {
    "GameDeviationFactor",
    "GameDeviationAccuracy",
    "DeviationMultiplier",
    "ShotGunHorizontalSpread",
    "ShotGunVerticalSpread",
}

local function collectWeaponEntities(wpn)
    local out = {}
    local seen = {}
    local function addComp(c)
        if isValidObj(c) and not seen[c] then
            seen[c] = true
            out[#out + 1] = c
        end
    end
    addComp(wpn.ShootWeaponEntityComp)
    addComp(wpn.ShootWeaponEntity)
    addComp(wpn.ShootWeaponEntity_GEN_VARIABLE)
    local swc = wpn.ShootWeaponComponent
    if not isValidObj(swc) and wpn.GetShootWeaponComponent then
        local ok, c = pcall(wpn.GetShootWeaponComponent, wpn)
        if ok then swc = c end
    end
    if isValidObj(swc) then
        addComp(swc.ShootWeaponEntityComponent)
    end
    return out
end

local function tickWeaponAndMovement(gp, localChar, pc)
    if not isValidObj(localChar) then return end

    -- Weapon Recoil, Small Crosshair & HDR Weapon Glow
    pcall(function()
        local wpn = nil
        if isValidObj(localChar.WeaponManagerComponent) then
            local wmc = localChar.WeaponManagerComponent
            if type(wmc.GetCurrentWeapon) == "function" then
                local ok, w = pcall(wmc.GetCurrentWeapon, wmc)
                if ok and isValidObj(w) then wpn = w end
            end
            if not wpn and isValidObj(wmc.CurrentWeaponReplicated) then
                wpn = wmc.CurrentWeaponReplicated
            end
        end
        if not wpn and type(localChar.GetCurrentShootWeapon) == "function" then
            local ok, w = pcall(localChar.GetCurrentShootWeapon, localChar)
            if ok and isValidObj(w) then wpn = w end
        end
        if not wpn and type(localChar.GetCurrentWeapon) == "function" then
            local ok, w = pcall(localChar.GetCurrentWeapon, localChar)
            if ok and isValidObj(w) then wpn = w end
        end
        Cryonex.State.diagWpnOk = isValidObj(wpn)
        if not isValidObj(wpn) then return end

        local comps = collectWeaponEntities(wpn)
        local wName = wpn.GetName and wpn:GetName() or ""
        for _, comp in ipairs(comps) do
            local orig = Cryonex.State.origRecoil[comp]
            if not orig then
                orig = {}
                for _, f in ipairs(RECOIL_FIELDS) do
                    local ok, val = pcall(function() return comp[f] end)
                    if ok and type(val) == "number" then orig[f] = val end
                end
                for _, f in ipairs(SPREAD_FIELDS) do
                    local ok, val = pcall(function() return comp[f] end)
                    if ok and type(val) == "number" then orig[f] = val end
                end
                if comp.RecoilInfo then
                    local ok, rs = pcall(function() return comp.RecoilInfo.Scale end)
                    if ok and type(rs) == "number" then orig.__recoilInfoScale = rs end
                end
                Cryonex.State.origRecoil[comp] = orig
            end

            if Cryonex.Cfg.no_recoil then
                local pct = math.max(0, math.min(100, tonumber(Cryonex.Cfg.recoil_pct) or 85)) / 100.0
                local mult = 1.0 - (pct * getWeaponRecoilFactor(wName))
                if mult < 0.0 then mult = 0.0 end
                for _, f in ipairs(RECOIL_FIELDS) do
                    if orig[f] ~= nil then
                        pcall(function() comp[f] = orig[f] * mult end)
                    end
                end
                if comp.RecoilInfo and orig.__recoilInfoScale ~= nil then
                    pcall(function() comp.RecoilInfo.Scale = orig.__recoilInfoScale * mult end)
                end
                Cryonex.State.moddedWeapons[comp] = true
            elseif Cryonex.State.moddedWeapons[comp] then
                for _, f in ipairs(RECOIL_FIELDS) do
                    if orig[f] ~= nil then
                        pcall(function() comp[f] = orig[f] end)
                    end
                end
                if comp.RecoilInfo and orig.__recoilInfoScale ~= nil then
                    pcall(function() comp.RecoilInfo.Scale = orig.__recoilInfoScale end)
                end
                Cryonex.State.moddedWeapons[comp] = nil
            end

            if Cryonex.Cfg.small_crosshair or (Cryonex.Cfg.no_recoil and (tonumber(Cryonex.Cfg.recoil_pct) or 0) >= 80) then
                for _, f in ipairs(SPREAD_FIELDS) do
                    if orig[f] ~= nil then
                        pcall(function() comp[f] = 0.0 end)
                    end
                end
            elseif orig then
                for _, f in ipairs(SPREAD_FIELDS) do
                    if orig[f] ~= nil then
                        pcall(function() comp[f] = orig[f] end)
                    end
                end
            end
        end

        -- Weapon HDR Glow across all weapon slots and mesh components
        local meshCls = imp("/Script/Engine.MeshComponent")
        local wpnList = {}
        local wpnSeen = {}
        local function addWpn(w)
            if isValidObj(w) and not wpnSeen[w] then
                wpnSeen[w] = true
                wpnList[#wpnList + 1] = w
            end
        end
        addWpn(wpn)
        if type(localChar.GetWeaponManager) == "function" then
            local okWm, wm = pcall(localChar.GetWeaponManager, localChar)
            if okWm and isValidObj(wm) and type(wm.GetInventoryWeaponByPropSlot) == "function" then
                for slotIdx = 1, 3 do
                    local okSw, sw = pcall(wm.GetInventoryWeaponByPropSlot, wm, slotIdx)
                    if okSw then addWpn(sw) end
                end
            end
        end

        if Cryonex.Cfg.weapon_glow then
            execCvar("r.Highlight.Enable", "1", gp, pc)
            execCvar("r.IdeaOutline.Enable", "1", gp, pc)
        end
        local c = COLORS[Cryonex.Cfg.weapon_glow_color] or COLORS[3]
        local hdrLc = LinCol(c.R * 80.0, c.G * 80.0, c.B * 80.0, 1.0)
        local thick = tonumber(Cryonex.Cfg.weapon_glow_thick) or 3.0
        for _, wObj in ipairs(wpnList) do
            local meshes = {}
            if meshCls and type(wObj.GetComponentsByClass) == "function" then
                local okM, arr = pcall(wObj.GetComponentsByClass, wObj, meshCls)
                if okM and arr then
                    local n = type(arr.Num) == "function" and arr:Num() or #arr
                    for i = 1, n do
                        local mc = type(arr.Get) == "function" and arr:Get(i - 1) or arr[i]
                        if isValidObj(mc) then meshes[#meshes + 1] = mc end
                    end
                end
            end
            if #meshes == 0 and isValidObj(wObj.Mesh) then
                meshes[1] = wObj.Mesh
            end
            for _, wMesh in ipairs(meshes) do
                if Cryonex.Cfg.weapon_glow then
                    hookMeshMetatable(wMesh)
                    pcall(function()
                        wMesh.UseScopeDistanceCulling = false
                        wMesh.PrimitiveShadingStrategy = 1
                        wMesh.ShadingRate = 6
                    end)
                    if wMesh.SetDrawIdeaOutline then
                        pcall(wMesh.SetDrawIdeaOutline, wMesh, true)
                        if wMesh.OverrideIdeaOutlineColor then
                            local okC = pcall(wMesh.OverrideIdeaOutlineColor, wMesh, true, hdrLc)
                            if not okC then pcall(wMesh.OverrideIdeaOutlineColor, wMesh, hdrLc) end
                        end
                        if wMesh.OverrideIdeaOutlineThickness then
                            local okT = pcall(wMesh.OverrideIdeaOutlineThickness, wMesh, true, thick)
                            if not okT then pcall(wMesh.OverrideIdeaOutlineThickness, wMesh, thick) end
                        end
                    elseif wMesh.SetRenderCustomDepth then
                        pcall(wMesh.SetRenderCustomDepth, wMesh, true)
                    end
                    Cryonex.State.moddedWeapons[wMesh] = true
                elseif Cryonex.State.moddedWeapons[wMesh] then
                    if wMesh.SetDrawIdeaOutline then pcall(wMesh.SetDrawIdeaOutline, wMesh, false) end
                    if wMesh.SetDrawHighlight then pcall(wMesh.SetDrawHighlight, wMesh, false) end
                    if wMesh.SetRenderCustomDepth then pcall(wMesh.SetRenderCustomDepth, wMesh, false) end
                    Cryonex.State.moddedWeapons[wMesh] = nil
                end
            end
        end
    end)

    -- Speed Boost via AttrModifyComp:AddModifyItemAndCache("SpeedRate", ...) + MaxWalkSpeed sync
    pcall(function()
        local amc = localChar.AttrModifyComp
        local mv = localChar.CharacterMovement or localChar.STCharacterMovement
        if Cryonex.Cfg.speed_boost then
            local pct = math.max(100, math.min(260, tonumber(Cryonex.Cfg.speed_pct) or 135))
            if isValidObj(amc) and (Cryonex.State.speedOwner ~= localChar or Cryonex.State.speedAppliedPct ~= pct or not Cryonex.State.speedModifyId) then
                if Cryonex.State.speedModifyId and isValidObj(Cryonex.State.speedOwner) and isValidObj(Cryonex.State.speedOwner.AttrModifyComp) then
                    pcall(Cryonex.State.speedOwner.AttrModifyComp.RemoveModifyItemFromCache, Cryonex.State.speedOwner.AttrModifyComp, Cryonex.State.speedModifyId)
                end
                local delta = (pct / 100.0) - 1.0
                local ok, mid = pcall(amc.AddModifyItemAndCache, amc, "SpeedRate", 0, delta, true, localChar, false)
                if ok and mid then
                    Cryonex.State.speedModifyId = mid
                    Cryonex.State.speedOwner = localChar
                    Cryonex.State.speedAppliedPct = pct
                end
            end
            if isValidObj(mv) then
                mv.MaxWalkSpeed = 600.0 * (pct / 100.0)
            end
        else
            if Cryonex.State.speedModifyId then
                local owner = isValidObj(Cryonex.State.speedOwner) and Cryonex.State.speedOwner or localChar
                if isValidObj(owner) and isValidObj(owner.AttrModifyComp) then
                    pcall(owner.AttrModifyComp.RemoveModifyItemFromCache, owner.AttrModifyComp, Cryonex.State.speedModifyId)
                end
                Cryonex.State.speedModifyId = nil
                Cryonex.State.speedOwner = nil
                Cryonex.State.speedAppliedPct = nil
            end
            if isValidObj(mv) and mv.MaxWalkSpeed and mv.MaxWalkSpeed > 610.0 then
                mv.MaxWalkSpeed = 600.0
            end
        end
    end)

    -- Fast Car boost when driving a vehicle (verified SetAllPhysicsLinearVelocity API)
    pcall(function()
        if not Cryonex.Cfg.fast_car then return end
        local veh = localChar.CurrentVehicle
        if not isValidObj(veh) and type(localChar.GetVehicle) == "function" then
            local okV, v = pcall(localChar.GetVehicle, localChar)
            if okV and isValidObj(v) then veh = v end
        end
        if not isValidObj(veh) then return end
        local rootComp = veh.RootComponent
        if not isValidObj(rootComp) and type(veh.K2_GetRootComponent) == "function" then
            local okR, rc = pcall(veh.K2_GetRootComponent, veh)
            if okR and isValidObj(rc) then rootComp = rc end
        end
        if not isValidObj(rootComp) then rootComp = veh.Mesh end
        if not isValidObj(rootComp) then return end

        local pressingGas = false
        local vm = veh.VehicleMovement or veh.MovementComponent or veh.VehicleMovementComponent
        if isValidObj(vm) then
            local throttle = tonumber(vm.ThrottleInput) or 0
            if type(vm.GetThrottleInput) == "function" then
                local okT, t = pcall(vm.GetThrottleInput, vm)
                if okT and type(t) == "number" then throttle = t end
            end
            if throttle > 0.05 or throttle < -0.05 then pressingGas = true end
        end
        if veh.bIsPressingGas == true or (tonumber(veh.Throttle) or 0) ~= 0 then
            pressingGas = true
        end

        local vel = nil
        if type(veh.GetVelocity) == "function" then
            local okVel, v = pcall(veh.GetVelocity, veh)
            if okVel and v then vel = v end
        end
        if not vel and type(rootComp.GetPhysicsLinearVelocity) == "function" then
            local okVel, v = pcall(rootComp.GetPhysicsLinearVelocity, rootComp)
            if okVel and v then vel = v end
        end
        if not vel and rootComp.ComponentVelocity then vel = rootComp.ComponentVelocity end
        if not vel then return end

        local spd = math.sqrt((vel.X or 0)^2 + (vel.Y or 0)^2)
        if spd <= 50.0 then return end
        local boostPct = math.max(100, math.min(250, tonumber(Cryonex.Cfg.fast_car_speed) or 140)) / 100.0
        local maxSpd = 3200.0 * boostPct
        local nx, ny = vel.X / spd, vel.Y / spd
        if pressingGas then
            local newSpd = math.min(maxSpd, spd * 1.15)
            local newVec = Vec3(nx * newSpd, ny * newSpd, vel.Z or 0)
            if type(rootComp.SetAllPhysicsLinearVelocity) == "function" then
                pcall(rootComp.SetAllPhysicsLinearVelocity, rootComp, newVec, false)
            elseif type(rootComp.SetPhysicsLinearVelocity) == "function" then
                pcall(rootComp.SetPhysicsLinearVelocity, rootComp, newVec, false)
            end
        end
    end)
end

-- --- 5. Wallhack (CustomDyeing + Highlight + IdeaOutline + CustomDepth) & Magic Bullet (PhysicsAsset) ---
local function applyWallToMesh(mesh, enable, visC, occC)
    if not isValidObj(mesh) then return end
    if enable then
        hookMeshMetatable(mesh)
        local stateKey = tostring(Cryonex.Cfg.wall_vis_color) .. ":" .. tostring(Cryonex.Cfg.wall_occ_color)
        if Cryonex.State.moddedWallMeshes[mesh] == stateKey and (Cryonex.State.tickCount % 45 ~= 0) then
            return
        end
        local visLc = LinCol(visC.R, visC.G, visC.B, visC.A)
        local occLc = LinCol(occC.R, occC.G, occC.B, occC.A)
        if mesh.SetDrawDyeing then pcall(mesh.SetDrawDyeing, mesh, true) end
        if mesh.SetDrawDyeingMode then pcall(mesh.SetDrawDyeingMode, mesh, 1) end
        if mesh.SetVisibleDyeingColor then pcall(mesh.SetVisibleDyeingColor, mesh, visLc) end
        if mesh.SetOccludedDyeingColor then pcall(mesh.SetOccludedDyeingColor, mesh, occLc) end
        if mesh.SetDyeingColorFadeDistance then pcall(mesh.SetDyeingColorFadeDistance, mesh, 99999.0) end
        if mesh.SetDyeingColorMinMaxDistance then pcall(mesh.SetDyeingColorMinMaxDistance, mesh, 0.0, 99999.0) end
        if mesh.SetDrawHighlight then pcall(mesh.SetDrawHighlight, mesh, true) end
        if mesh.OverrideHighlightColor then pcall(mesh.OverrideHighlightColor, mesh, visLc) end
        if mesh.SetHighlightCanBeOccluded then pcall(mesh.SetHighlightCanBeOccluded, mesh, false) end
        if mesh.SetDrawIdeaOutline then pcall(mesh.SetDrawIdeaOutline, mesh, true) end
        if mesh.SetIdeaOutlineNew then pcall(mesh.SetIdeaOutlineNew, mesh, true) end
        if mesh.SetIdeaOutlineOcclusionHighlight then pcall(mesh.SetIdeaOutlineOcclusionHighlight, mesh, true) end
        if mesh.OverrideIdeaOutlineColor then
            local okC = pcall(mesh.OverrideIdeaOutlineColor, mesh, true, visLc)
            if not okC then pcall(mesh.OverrideIdeaOutlineColor, mesh, visLc) end
        end
        if mesh.SetIdeaOutlineOcclusionColor then pcall(mesh.SetIdeaOutlineOcclusionColor, mesh, occLc) end
        if mesh.OverrideIdeaOutlineThickness then
            local okT = pcall(mesh.OverrideIdeaOutlineThickness, mesh, true, 18.0)
            if not okT then pcall(mesh.OverrideIdeaOutlineThickness, mesh, 18.0) end
        end
        if mesh.SetIdeaOverrideOutlineAndOcclusion then pcall(mesh.SetIdeaOverrideOutlineAndOcclusion, mesh, true) end
        if mesh.SetRenderCustomDepth then pcall(mesh.SetRenderCustomDepth, mesh, true) end
        if mesh.SetCustomDepthStencilValue then pcall(mesh.SetCustomDepthStencilValue, mesh, 255) end
        Cryonex.State.moddedWallMeshes[mesh] = stateKey
        Cryonex.State.diagWallMeshes = Cryonex.State.diagWallMeshes + 1
    elseif Cryonex.State.moddedWallMeshes[mesh] then
        if mesh.SetDrawDyeing then pcall(mesh.SetDrawDyeing, mesh, false) end
        if mesh.SetDrawHighlight then pcall(mesh.SetDrawHighlight, mesh, false) end
        if mesh.SetDrawIdeaOutline then pcall(mesh.SetDrawIdeaOutline, mesh, false) end
        if mesh.SetRenderCustomDepth then pcall(mesh.SetRenderCustomDepth, mesh, false) end
        Cryonex.State.moddedWallMeshes[mesh] = nil
    end
end

local function applyWallToActor(actor, enable, gp, pc)
    pcall(function()
        if enable and (not Cryonex.State.wallCvarsApplied or Cryonex.State.tickCount % 90 == 0) then
            Cryonex.State.wallCvarsApplied = true
            execCvar("r.EnableDrawDyeingColor", "1", gp, pc)
            execCvar("r.CustomDepth", "3", gp, pc)
            execCvar("r.IdeaOutline.Enable", "1", gp, pc)
            execCvar("r.Highlight.Enable", "1", gp, pc)
        end
        local visC = COLORS[Cryonex.Cfg.wall_vis_color] or COLORS[3]
        local occC = COLORS[Cryonex.Cfg.wall_occ_color] or COLORS[1]
        local applied = {}
        local meshCls = imp("/Script/Engine.MeshComponent")
        if meshCls and type(actor.GetComponentsByClass) == "function" then
            local okM, arr = pcall(actor.GetComponentsByClass, actor, meshCls)
            if okM and arr then
                local n = type(arr.Num) == "function" and arr:Num() or #arr
                for i = 1, math.min(24, n) do
                    local mc = type(arr.Get) == "function" and arr:Get(i - 1) or arr[i]
                    if isValidObj(mc) and not applied[mc] then
                        applied[mc] = true
                        applyWallToMesh(mc, enable, visC, occC)
                    end
                end
            end
        end
        if isValidObj(actor.Mesh) and not applied[actor.Mesh] then
            applyWallToMesh(actor.Mesh, enable, visC, occC)
        end
    end)
end

local MAGIC_BONES = { "head", "neck", "spine", "pelvis", "clavicle" }

local function isMagicBone(bname)
    local l = string.lower(tostring(bname or ""))
    for _, pat in ipairs(MAGIC_BONES) do
        if l:find(pat, 1, true) then return pat end
    end
    return nil
end

local function tarrayLen(arr)
    if not arr then return 0 end
    if type(arr.Num) == "function" then return arr:Num() end
    return #arr
end

local function tarrayGet(arr, idx1)
    if type(arr.Get) == "function" then return arr:Get(idx1 - 1) end
    return arr[idx1]
end

local function tarraySet(arr, idx1, val)
    if type(arr.Set) == "function" then
        arr:Set(idx1 - 1, val)
    else
        arr[idx1] = val
    end
end

local function applyMagicToActor(actor, enable)
    pcall(function()
        local mesh = actor.Mesh
        if not isValidObj(mesh) then return end
        local pa = nil
        if isValidObj(mesh.PhysicsAssetOverride) then
            pa = mesh.PhysicsAssetOverride
        elseif isValidObj(mesh.SkeletalMesh) and isValidObj(mesh.SkeletalMesh.PhysicsAsset) then
            pa = mesh.SkeletalMesh.PhysicsAsset
        elseif isValidObj(mesh.PhysicsAsset) then
            pa = mesh.PhysicsAsset
        end
        if not isValidObj(pa) or not pa.SkeletalBodySetups then return end

        local paKey = tostring(pa)
        local targetScale = enable and math.max(1.0, math.min(4.0, tonumber(Cryonex.Cfg.magic_head_scale) or 2.6)) or 1.0
        if Cryonex.State.moddedPhysAssets[paKey] == targetScale then return end

        local setups = pa.SkeletalBodySetups
        local nSetups = math.min(50, tarrayLen(setups))
        if nSetups <= 0 then return end

        local origMap = Cryonex.State.origHitboxes[paKey]
        if not origMap then
            origMap = {}
            Cryonex.State.origHitboxes[paKey] = origMap
        end

        for i = 1, nSetups do
            local bs = tarrayGet(setups, i)
            if isValidObj(bs) then
                local bonePat = isMagicBone(bs.BoneName)
                if bonePat then
                    local bKey = tostring(bs.BoneName) .. "_" .. tostring(i)
                    local ag = bs.AggGeom
                    local boxes = ag and ag.BoxElems or bs.BoxElems
                    local spheres = ag and ag.SphereElems or bs.SphereElems
                    local sphyls = ag and ag.SphylElems or bs.SphylElems

                    local b0 = boxes and tarrayLen(boxes) > 0 and tarrayGet(boxes, 1) or nil
                    local sp0 = spheres and tarrayLen(spheres) > 0 and tarrayGet(spheres, 1) or nil
                    local sy0 = sphyls and tarrayLen(sphyls) > 0 and tarrayGet(sphyls, 1) or nil

                    local rec = origMap[bKey]
                    if not rec then
                        rec = {}
                        if b0 then rec.box = { X = b0.X, Y = b0.Y, Z = b0.Z } end
                        if sp0 then rec.sphere = { Radius = sp0.Radius } end
                        if sy0 then rec.sphyl = { Radius = sy0.Radius, Length = sy0.Length } end
                        origMap[bKey] = rec
                    end

                    local s = targetScale
                    if bonePat ~= "head" and bonePat ~= "neck" then
                        s = 1.0 + (targetScale - 1.0) * 0.55
                    end

                    if rec.box and b0 then
                        b0.X = rec.box.X * s; b0.Y = rec.box.Y * s; b0.Z = rec.box.Z * s
                        tarraySet(boxes, 1, b0)
                        if ag then ag.BoxElems = boxes; bs.AggGeom = ag else bs.BoxElems = boxes end
                    end
                    if rec.sphere and sp0 then
                        sp0.Radius = rec.sphere.Radius * s
                        tarraySet(spheres, 1, sp0)
                        if ag then ag.SphereElems = spheres; bs.AggGeom = ag else bs.SphereElems = spheres end
                    end
                    if rec.sphyl and sy0 then
                        sy0.Radius = rec.sphyl.Radius * s; sy0.Length = rec.sphyl.Length * s
                        tarraySet(sphyls, 1, sy0)
                        if ag then ag.SphylElems = sphyls; bs.AggGeom = ag else bs.SphylElems = sphyls end
                    end
                end
            end
        end

        Cryonex.State.moddedPhysAssets[paKey] = targetScale
        if mesh.SetPhysicsAsset then pcall(mesh.SetPhysicsAsset, mesh, pa, true) end
        mesh.PhysicsAssetOverride = pa
        if mesh.RecreatePhysicsState then pcall(mesh.RecreatePhysicsState, mesh) end
    end)
end

-- --- 6. UMG Canvas HUD (Box Edges, HP Bar, Tracer Line, Counter, Loot/Vehicles/Hazards, FOV Rings) ---
local function clearCanvasPools()
    Cryonex.State.uiPool = {}
    Cryonex.State.skelPool = {}
    Cryonex.State.worldPool = {}
    Cryonex.State.aimRing = {}
    Cryonex.State.magicRing = {}
    Cryonex.State.counterBgLeft = nil
    Cryonex.State.counterBgRight = nil
    Cryonex.State.counterTextLeft = nil
    Cryonex.State.counterTextRight = nil
    Cryonex.State.counterText = nil
end

local function newUmgWidget(classPath, outer)
    if not (_G.CGame and _G.CGame.NewObjectFromPath) then return nil end
    local obj = nil
    if isValidObj(outer) then
        local ok, v = pcall(_G.CGame.NewObjectFromPath, _G.CGame, classPath, outer)
        if ok and isValidObj(v) then obj = v end
    end
    if not isValidObj(obj) then
        local ok, v = pcall(_G.CGame.NewObjectFromPath, _G.CGame, classPath)
        if ok and isValidObj(v) then obj = v end
    end
    return obj
end

local function ensureCanvas(pc)
    local now = os.clock()
    if isValidObj(Cryonex.State.canvas) and (now - Cryonex.State.lastCanvasCheck) < 2.0 then
        return Cryonex.State.canvas
    end
    Cryonex.State.lastCanvasCheck = now
    local resolved = nil
    pcall(function()
        local tools = safeReq("GameLua.Mod.BaseMod.Common.UI.InGameUITools")
        local mainUi = tools and tools.GetMainControlBaseUI and tools.GetMainControlBaseUI() or nil
        if mainUi and isValidObj(mainUi) then
            local panel = isValidObj(mainUi.CanvasPanel_0) and mainUi.CanvasPanel_0 or mainUi.CanvasPanel_42
            if isValidObj(panel) then resolved = panel; return end
        end
        if pc and isValidObj(pc.MyHUD) then
            local rootW = pc.MyHUD.MainControlBaseUI
            if rootW then
                local panel = isValidObj(rootW.CanvasPanel_0) and rootW.CanvasPanel_0 or rootW.CanvasPanel_42
                if isValidObj(panel) then resolved = panel end
            end
        end
    end)
    if isValidObj(resolved) and resolved ~= Cryonex.State.canvas then
        clearCanvasPools()
        Cryonex.State.canvas = resolved
    elseif not isValidObj(Cryonex.State.canvas) then
        Cryonex.State.canvas = resolved
    end
    return Cryonex.State.canvas
end

local function getCanvasSlot(w)
    if not isValidObj(w) then return nil end
    local wll = getWll()
    if wll and wll.SlotAsCanvasSlot then
        local ok, s = pcall(wll.SlotAsCanvasSlot, w)
        if ok and s then return s end
    end
    return w.Slot
end

local function setWidgetVis(w, visible)
    if not isValidObj(w) then return end
    local visTable = _G.UEnums and _G.UEnums.ESlateVisibility
    if not visTable then return end
    local enumVal = visible and (visTable.SelfHitTestInvisible or visTable.HitTestInvisible) or visTable.Collapsed
    if not enumVal then return end
    if w.SetWidgetVisibility then
        pcall(w.SetWidgetVisibility, w, enumVal)
    elseif w.SetVisibility then
        pcall(w.SetVisibility, w, enumVal)
    end
end

local function setTextColor(tb, lc)
    if not isValidObj(tb) then return end
    pcall(function()
        if tb.SetColorAndOpacity then
            local okS = pcall(tb.SetColorAndOpacity, tb, SlateCol(lc))
            if okS then return end
        end
        local col = tb.ColorAndOpacity
        if col then
            col.SpecifiedColor = lc
            if tb.SetColorAndOpacity then tb:SetColorAndOpacity(col) end
        elseif tb.SetColorAndOpacity then
            tb:SetColorAndOpacity(lc)
        end
    end)
end

local function createCanvasBorder(canvas, zorder)
    local b = newUmgWidget("/Script/UMG.Border", canvas)
    if not isValidObj(b) then return nil end
    local slot = canvas:AddChildToCanvas(b)
    if slot then
        if slot.SetAnchors then pcall(slot.SetAnchors, slot, makeAnchors(0, 0, 0, 0)) end
        if slot.SetAlignment then pcall(slot.SetAlignment, slot, Vec2(0, 0)) end
        if slot.SetAutoSize then pcall(slot.SetAutoSize, slot, false) end
        if slot.SetZOrder then pcall(slot.SetZOrder, slot, zorder or 80) end
    end
    setWidgetVis(b, false)
    return b
end

local function createCanvasText(canvas, zorder, alignX, alignY)
    local t = newUmgWidget("/Script/UMG.TextBlock", canvas)
    if not isValidObj(t) then return nil end
    local slot = canvas:AddChildToCanvas(t)
    if slot then
        if slot.SetAnchors then pcall(slot.SetAnchors, slot, makeAnchors(0, 0, 0, 0)) end
        if slot.SetAlignment then pcall(slot.SetAlignment, slot, Vec2(alignX or 0.5, alignY or 1.0)) end
        if slot.SetAutoSize then pcall(slot.SetAutoSize, slot, true) end
        if slot.SetZOrder then pcall(slot.SetZOrder, slot, zorder or 85) end
    end
    pcall(function()
        if t.Font then
            local f = t.Font
            f.Size = 13
            if t.SetFont then t:SetFont(f) else t.Font = f end
        end
        if t.SetShadowOffset then t:SetShadowOffset(Vec2(1, 1)) end
        if t.SetShadowColorAndOpacity then t:SetShadowColorAndOpacity(LinCol(0, 0, 0, 0.85)) end
    end)
    setWidgetVis(t, false)
    return t
end

local function posSize(w, x, y, width, height)
    local s = getCanvasSlot(w)
    if not s then return end
    if s.SetPosition then s:SetPosition(Vec2(x, y)) end
    if width and height and s.SetSize then s:SetSize(Vec2(width, height)) end
end

-- Daemon (ESPView.java) Style UMG Pool: 8 corner brackets + dark top HP bar + name pill + bottom weapon/dist + tracer line
local function ensurePoolSlot(canvas, idx)
    local slotObj = Cryonex.State.uiPool[idx]
    if slotObj and isValidObj(slotObj.c1) then return slotObj end
    if not isValidObj(canvas) then return nil end
    local ok, created = pcall(function()
        local c1 = createCanvasBorder(canvas, 80)
        local c2 = createCanvasBorder(canvas, 80)
        local c3 = createCanvasBorder(canvas, 80)
        local c4 = createCanvasBorder(canvas, 80)
        local c5 = createCanvasBorder(canvas, 80)
        local c6 = createCanvasBorder(canvas, 80)
        local c7 = createCanvasBorder(canvas, 80)
        local c8 = createCanvasBorder(canvas, 80)
        local hpBg = createCanvasBorder(canvas, 82)
        local hpFill = createCanvasBorder(canvas, 83)
        local nameBg = createCanvasBorder(canvas, 84)
        local line = createCanvasBorder(canvas, 78)
        local txt = createCanvasText(canvas, 86, 0.5, 1.0)
        local distTxt = createCanvasText(canvas, 86, 0.5, 0.0)
        if not (c1 and c2 and c3 and c4 and c5 and c6 and c7 and c8 and hpBg and hpFill and nameBg and line and txt and distTxt) then return nil end
        if line.SetRenderTransformPivot then line:SetRenderTransformPivot(Vec2(0.0, 0.5)) end
        pcall(function()
            if txt.Font then
                local f = txt.Font
                f.Size = 11
                f.TypefaceFontName = "Bold"
                if txt.SetFont then txt:SetFont(f) else txt.Font = f end
            end
            if distTxt.Font then
                local f = distTxt.Font
                f.Size = 10
                f.TypefaceFontName = "Bold"
                if distTxt.SetFont then distTxt:SetFont(f) else distTxt.Font = f end
            end
        end)
        return {
            c1 = c1, c2 = c2, c3 = c3, c4 = c4, c5 = c5, c6 = c6, c7 = c7, c8 = c8,
            hpBg = hpBg, hpFill = hpFill, nameBg = nameBg, line = line, txt = txt, distTxt = distTxt
        }
    end)
    if ok and created then
        Cryonex.State.uiPool[idx] = created
        return created
    end
    return nil
end

local function hidePoolFrom(startIdx)
    for i = startIdx, #Cryonex.State.uiPool do
        local s = Cryonex.State.uiPool[i]
        if s then
            setWidgetVis(s.c1, false); setWidgetVis(s.c2, false)
            setWidgetVis(s.c3, false); setWidgetVis(s.c4, false)
            setWidgetVis(s.c5, false); setWidgetVis(s.c6, false)
            setWidgetVis(s.c7, false); setWidgetVis(s.c8, false)
            setWidgetVis(s.hpBg, false); setWidgetVis(s.hpFill, false)
            setWidgetVis(s.nameBg, false)
            setWidgetVis(s.line, false)
            setWidgetVis(s.txt, false); setWidgetVis(s.distTxt, false)
        end
    end
end

local SKEL_BONE_NAMES = {
    "head", "neck_01", "spine_03", "pelvis",
    "upperarm_l", "lowerarm_l", "hand_l",
    "upperarm_r", "lowerarm_r", "hand_r",
    "thigh_l", "calf_l", "foot_l",
    "thigh_r", "calf_r", "foot_r",
}

local SKEL_LINKS = {
    { 1, 2 }, { 2, 3 }, { 3, 4 },
    { 2, 5 }, { 5, 6 }, { 6, 7 },
    { 2, 8 }, { 8, 9 }, { 9, 10 },
    { 4, 11 }, { 11, 12 }, { 12, 13 },
    { 4, 14 }, { 14, 15 }, { 15, 16 },
}

local function ensureSkelLine(canvas, idx)
    local b = Cryonex.State.skelPool[idx]
    if isValidObj(b) then return b end
    if not isValidObj(canvas) then return nil end
    local ok, created = pcall(createCanvasBorder, canvas, 79)
    if ok and isValidObj(created) then
        if created.SetRenderTransformPivot then created:SetRenderTransformPivot(Vec2(0.0, 0.5)) end
        Cryonex.State.skelPool[idx] = created
        return created
    end
    return nil
end

local function hideSkelFrom(startIdx)
    for i = startIdx, #Cryonex.State.skelPool do
        setWidgetVis(Cryonex.State.skelPool[i], false)
    end
end

local function ensureWorldLabel(canvas, idx)
    local tb = Cryonex.State.worldPool[idx]
    if isValidObj(tb) then return tb end
    if not isValidObj(canvas) then return nil end
    local ok, created = pcall(createCanvasText, canvas, 74, 0.5, 0.5)
    if ok and isValidObj(created) then
        pcall(function()
            if created.Font then
                local f = created.Font
                f.Size = 11
                f.TypefaceFontName = "Bold"
                if created.SetFont then created:SetFont(f) else created.Font = f end
            end
        end)
        Cryonex.State.worldPool[idx] = created
        return created
    end
    return nil
end

local function hideWorldFrom(startIdx)
    for i = startIdx, #Cryonex.State.worldPool do
        setWidgetVis(Cryonex.State.worldPool[i], false)
    end
end

local function drawRing(canvas, pool, show, cx, cy, radius, color)
    local segs = 32
    if not show or not isValidObj(canvas) or radius < 10 then
        for i = 1, #pool do setWidgetVis(pool[i], false) end
        return
    end
    local lc = LinCol(color.R, color.G, color.B, color.A)
    local step = (2 * math.pi) / segs
    for i = 1, segs do
        local seg = pool[i]
        if not isValidObj(seg) then
            local ok, b = pcall(createCanvasBorder, canvas, 70)
            if ok and b then
                if b.SetRenderTransformPivot then b:SetRenderTransformPivot(Vec2(0.0, 0.5)) end
                pool[i] = b
                seg = b
            end
        end
        if isValidObj(seg) then
            local a1 = (i - 1) * step
            local a2 = i * step
            local x1 = cx + math.cos(a1) * radius
            local y1 = cy + math.sin(a1) * radius
            local x2 = cx + math.cos(a2) * radius
            local y2 = cy + math.sin(a2) * radius
            local dx, dy = x2 - x1, y2 - y1
            local segLen = math.sqrt(dx * dx + dy * dy) + 1.0
            local deg = math.deg(math.atan(dy, dx))
            posSize(seg, x1, y1 - 0.8, segLen, 1.6)
            if seg.SetRenderAngle then pcall(seg.SetRenderAngle, seg, deg) end
            if seg.SetBrushColor then pcall(seg.SetBrushColor, seg, lc) end
            setWidgetVis(seg, true)
        end
    end
end

-- Daemon ESPView.drawSplitTopHud style: [ PLY X ] [ BOT Y ] split pill at top center
local function updateCounterWidget(canvas, plyCount, botCount, locCx, offY)
    if not Cryonex.Cfg.esp_counter then
        setWidgetVis(Cryonex.State.counterBgLeft, false)
        setWidgetVis(Cryonex.State.counterBgRight, false)
        setWidgetVis(Cryonex.State.counterTextLeft, false)
        setWidgetVis(Cryonex.State.counterTextRight, false)
        setWidgetVis(Cryonex.State.counterText, false)
        return
    end
    pcall(function()
        if not isValidObj(Cryonex.State.counterBgLeft) and isValidObj(canvas) then
            local bgL = createCanvasBorder(canvas, 92)
            local bgR = createCanvasBorder(canvas, 92)
            local txL = createCanvasText(canvas, 95, 0.5, 0.5)
            local txR = createCanvasText(canvas, 95, 0.5, 0.5)
            if bgL and bgR and txL and txR then
                if bgL.SetBrushColor then pcall(bgL.SetBrushColor, bgL, LinCol(0.39, 0.40, 0.95, 0.88)) end
                if bgR.SetBrushColor then pcall(bgR.SetBrushColor, bgR, LinCol(0.05, 0.07, 0.11, 0.88)) end
                for _, tb in ipairs({ txL, txR }) do
                    if tb.Font then
                        local f = tb.Font
                        f.Size = 13
                        f.TypefaceFontName = "Bold"
                        if tb.SetFont then tb:SetFont(f) else tb.Font = f end
                    end
                end
                setTextColor(txL, LinCol(1.0, 1.0, 1.0, 1.0))
                setTextColor(txR, LinCol(0.89, 0.91, 0.94, 1.0))
                Cryonex.State.counterBgLeft = bgL
                Cryonex.State.counterBgRight = bgR
                Cryonex.State.counterTextLeft = txL
                Cryonex.State.counterTextRight = txR
            end
        end
        if isValidObj(Cryonex.State.counterBgLeft) and isValidObj(Cryonex.State.counterBgRight) then
            local cx = locCx or 640
            local topY = (offY or 0) + 26
            local lw, rw, ph = 86, 86, 26
            posSize(Cryonex.State.counterBgLeft,  cx - lw, topY, lw, ph)
            posSize(Cryonex.State.counterBgRight, cx,      topY, rw, ph)
            posSize(Cryonex.State.counterTextLeft,  cx - lw * 0.5, topY + ph * 0.5, nil, nil)
            posSize(Cryonex.State.counterTextRight, cx + rw * 0.5, topY + ph * 0.5, nil, nil)
            Cryonex.State.counterTextLeft:SetText(string.format("PLY %d", plyCount))
            Cryonex.State.counterTextRight:SetText(string.format("BOT %d", botCount))
            setWidgetVis(Cryonex.State.counterBgLeft, true)
            setWidgetVis(Cryonex.State.counterBgRight, true)
            setWidgetVis(Cryonex.State.counterTextLeft, true)
            setWidgetVis(Cryonex.State.counterTextRight, true)
        end
    end)
end

-- Daemon ESPView cornerBox (8 crisp corner segments, cLen = min(w, h) * 0.28)
local function drawCornerBox(slotObj, x, y, w, h, lc)
    local t = 1.8
    local cLen = math.max(5.0, math.min(w, h) * 0.28)
    local segs = { slotObj.c1, slotObj.c2, slotObj.c3, slotObj.c4, slotObj.c5, slotObj.c6, slotObj.c7, slotObj.c8 }
    for _, s in ipairs(segs) do
        if s.SetBrushColor then pcall(s.SetBrushColor, s, lc) end
        setWidgetVis(s, true)
    end
    posSize(slotObj.c1, x, y, cLen, t)
    posSize(slotObj.c2, x, y, t, cLen)
    posSize(slotObj.c3, x + w - cLen, y, cLen, t)
    posSize(slotObj.c4, x + w - t, y, t, cLen)
    posSize(slotObj.c5, x, y + h - t, cLen, t)
    posSize(slotObj.c6, x, y + h - cLen, t, cLen)
    posSize(slotObj.c7, x + w - cLen, y + h - t, cLen, t)
    posSize(slotObj.c8, x + w - t, y + h - cLen, t, cLen)
end

local function drawLineSeg(lineW, x1, y1, x2, y2, thickness, lc)
    local dx = x2 - x1
    local dy = y2 - y1
    local len = math.sqrt(dx * dx + dy * dy)
    if len < 1.5 then setWidgetVis(lineW, false); return end
    local deg = math.deg(math.atan(dy, dx))
    posSize(lineW, x1, y1 - thickness * 0.5, len, thickness)
    if lineW.SetRenderAngle then pcall(lineW.SetRenderAngle, lineW, deg) end
    if lineW.SetBrushColor then pcall(lineW.SetBrushColor, lineW, lc) end
    setWidgetVis(lineW, true)
end

local function getCanvasMetrics(canvas, pc)
    local vpW, vpH = 1600, 720
    local locW, locH = 1280, 720
    local vpScale = 1.0
    local sxMul, syMul = 1.0, 1.0
    local offX, offY = 0.0, 0.0
    pcall(function()
        local uiUtil = safeReq("client.common.ui_util")
        local wll = getWll()
        local vs = uiUtil and uiUtil.GetViewportSize and uiUtil.GetViewportSize()
        if not (vs and vs.X and vs.X > 10) and wll and wll.GetViewportSize and pc then
            local okVs, v2 = pcall(wll.GetViewportSize, pc)
            if okVs and v2 then vs = v2 end
        end
        if vs and vs.X and vs.X > 10 and vs.Y and vs.Y > 10 then
            vpW, vpH = tonumber(vs.X), tonumber(vs.Y)
        end
        if wll and wll.GetViewportScale and pc then
            local okSc, sc = pcall(wll.GetViewportScale, pc)
            local s = okSc and tonumber(sc) or 1.0
            if s > 0.01 and s <= 100.0 then vpScale = s end
        end
        sxMul, syMul = 1.0 / vpScale, 1.0 / vpScale
        locW, locH = vpW / vpScale, vpH / vpScale

        if isValidObj(canvas) and canvas.GetCachedGeometry then
            local geo = canvas:GetCachedGeometry()
            local ls = geo and geo.GetLocalSize and geo:GetLocalSize()
            if not (ls and ls.X and ls.X > 10) and geo and wll and wll.GetLocalSize then
                local okLs, vls = pcall(wll.GetLocalSize, geo)
                if okLs and vls then ls = vls end
            end
            if ls and ls.X and ls.X > 10 and ls.Y and ls.Y > 10 then
                locW, locH = tonumber(ls.X), tonumber(ls.Y)
            end
            -- Exact viewport-pixel -> CanvasPanel local affine transform via AbsoluteToLocal (handles any notch/SafeZone)
            local sbl = _G.USlateBlueprintLibrary or _G.SlateBlueprintLibrary or imp("SlateBlueprintLibrary")
            if sbl and sbl.AbsoluteToLocal and geo then
                local ok0, p0 = pcall(sbl.AbsoluteToLocal, geo, Vec2(0, 0))
                local ok1, p1 = pcall(sbl.AbsoluteToLocal, geo, Vec2(100, 100))
                if ok0 and ok1 and p0 and p1 then
                    local x0, y0 = tonumber(p0.X), tonumber(p0.Y)
                    local x1, y1 = tonumber(p1.X), tonumber(p1.Y)
                    if x0 and y0 and x1 and y1 and x1 > x0 and y1 > y0 and (x1 - x0) < 10000 and (y1 - y0) < 10000 then
                        sxMul = (x1 - x0) / 100.0
                        syMul = (y1 - y0) / 100.0
                        offX = x0
                        offY = y0
                    end
                end
            end
        end
    end)
    return vpW, vpH, locW, locH, sxMul, syMul, offX, offY, vpScale
end

-- Complete ItemTable.h parity + PUBG v4.7.0 weapons/attachments (cat: 0=Weapon/Ammo, 1=Rare/SR/Drop, 2=Med, 3=Scope/Attach/Armor)
local ITEM_BY_ID = {
    -- Assault Rifles
    [101001] = { "AKM", 0 }, [101002] = { "M16A4", 0 }, [101003] = { "SCAR-L", 0 }, [101004] = { "M416", 0 },
    [101005] = { "Groza", 1 }, [101006] = { "AUG", 1 }, [101007] = { "QBZ", 0 }, [101008] = { "M762", 0 },
    [101009] = { "Mk47", 0 }, [101010] = { "G36C", 0 }, [101011] = { "AC-VAL", 0 }, [101012] = { "FAMAS", 1 },
    [101013] = { "HoneyBadger", 0 }, [101102] = { "ACE32", 0 },
    -- SMGs
    [102001] = { "Uzi", 0 }, [102002] = { "UMP45", 0 }, [102003] = { "Vector", 0 }, [102004] = { "TommyGun", 0 },
    [102005] = { "PP-19", 0 }, [102007] = { "MP5K", 0 }, [102105] = { "P90", 1 }, [102107] = { "JS9", 0 },
    -- Snipers & DMRs
    [103001] = { "Kar98k", 1 }, [103002] = { "M24", 1 }, [103003] = { "AWM", 1 }, [103004] = { "SKS", 0 },
    [103005] = { "VSS", 0 }, [103006] = { "Mini14", 0 }, [103007] = { "Mk14", 1 }, [103008] = { "Win94", 0 },
    [103009] = { "SLR", 0 }, [103010] = { "QBU", 0 }, [103011] = { "Mosin", 1 }, [103012] = { "AMR", 1 },
    [103013] = { "M417", 0 }, [103014] = { "Mk12", 0 }, [103015] = { "Dragunov", 1 }, [103108] = { "DSR", 1 },
    -- Shotguns & LMGs
    [104001] = { "S686", 0 }, [104002] = { "S1897", 0 }, [104003] = { "S12K", 0 }, [104004] = { "DBS", 0 },
    [104005] = { "NS2000", 0 }, [104100] = { "M1014", 0 }, [104101] = { "M1014", 0 }, [104102] = { "M1014", 0 },
    [105001] = { "M249", 0 }, [105002] = { "DP28", 0 }, [105010] = { "MG3", 1 }, [105102] = { "PKM", 0 },
    -- Pistols & Melee
    [106001] = { "P92", 0 }, [106002] = { "P1911", 0 }, [106003] = { "R1895", 0 }, [106004] = { "P18C", 0 },
    [106005] = { "R45", 0 }, [106006] = { "SawedOff", 0 }, [106007] = { "Flaregun", 1 }, [106008] = { "Vz61", 0 },
    [106010] = { "Deagle", 0 }, [107001] = { "Crossbow", 0 }, [108001] = { "Machete", 0 }, [108002] = { "Crowbar", 0 },
    [108003] = { "Sickle", 0 }, [108004] = { "Pan", 0 },
    -- Muzzles (201xxx)
    [201001] = { "Choke", 3 }, [201002] = { "SMG Comp", 3 }, [201003] = { "SR Comp", 3 }, [201004] = { "SMG Flash", 3 },
    [201005] = { "SR Flash", 3 }, [201006] = { "SMG Supp", 3 }, [201007] = { "SR Supp", 3 }, [201008] = { "AR Muzzle", 3 },
    [201009] = { "AR Comp", 3 }, [201010] = { "AR Flash", 3 }, [201011] = { "AR Supp", 3 }, [201012] = { "Duckbill", 3 },
    [201013] = { "Muzzle Brake", 3 }, [201014] = { "Heavy Barrel", 3 },
    -- Grips (202xxx)
    [202001] = { "Angled Grip", 3 }, [202002] = { "Vertical Grip", 3 }, [202004] = { "Light Grip", 3 },
    [202005] = { "Half Grip", 3 }, [202006] = { "Thumb Grip", 3 }, [202007] = { "Laser Sight", 3 },
    [202008] = { "Ergonomic Grip", 3 },
    -- Scopes (203xxx)
    [203001] = { "Red Dot", 3 }, [203002] = { "Holo", 3 }, [203003] = { "2x Scope", 3 }, [203004] = { "4x Scope", 3 },
    [203005] = { "8x Scope", 3 }, [203014] = { "3x Scope", 3 }, [203015] = { "6x Scope", 3 }, [203018] = { "Canted Sight", 3 },
    -- Magazines (204xxx)
    [204001] = { "Pistol Ext", 3 }, [204002] = { "Pistol QD", 3 }, [204003] = { "Pistol Ext.QD", 3 },
    [204004] = { "SMG Ext", 3 }, [204005] = { "SMG QD", 3 }, [204006] = { "SMG Ext.QD", 3 },
    [204007] = { "SR Ext", 3 }, [204008] = { "SR QD", 3 }, [204009] = { "SR Ext.QD", 3 },
    [204010] = { "AR Drum", 3 }, [204011] = { "AR Ext", 3 }, [204012] = { "AR QD", 3 }, [204013] = { "AR Ext.QD", 3 },
    [204014] = { "Bullet Loops", 3 }, [204015] = { "Ext. Drum", 3 },
    -- Stocks (205xxx)
    [205001] = { "UZI Stock", 3 }, [205002] = { "Tact. Stock", 3 }, [205003] = { "Cheek Pad", 3 },
    [205004] = { "Quiver", 3 }, [205005] = { "Heavy Stock", 3 },
    -- Ammo (30xxxx)
    [301001] = { "9mm", 0 }, [302001] = { "7.62mm", 0 }, [303001] = { "5.56mm", 0 }, [304001] = { "12 Gauge", 0 },
    [305001] = { ".45 ACP", 0 }, [306001] = { ".300 Mag", 1 }, [307001] = { "Bolts", 0 }, [308001] = { "Flare Ammo", 1 },
    [309001] = { "50 BMG", 1 },
    -- Ghillie & Armor/Bags
    [403045] = { "Ghillie Wood", 1 }, [403187] = { "Ghillie Desert", 1 }, [403188] = { "Ghillie Desert", 1 }, [403989] = { "Ghillie Arctic", 1 },
    [501001] = { "Bag Lv1", 3 }, [501002] = { "Bag Lv2", 3 }, [501003] = { "Bag Lv3", 3 },
    [501004] = { "Bag Lv1", 3 }, [501005] = { "Bag Lv2", 3 }, [501006] = { "Bag Lv3", 3 },
    [502001] = { "Helmet Lv1", 3 }, [502002] = { "Helmet Lv2", 3 }, [502003] = { "Helmet Lv3", 3 }, [502005] = { "Helmet Lv2", 3 },
    [503001] = { "Vest Lv1", 3 }, [503002] = { "Vest Lv2", 3 }, [503003] = { "Vest Lv3", 3 },
    -- Meds & Throwables
    [601001] = { "Energy Drink", 2 }, [601002] = { "Adrenaline", 2 }, [601003] = { "Painkiller", 2 },
    [601004] = { "Bandage", 2 }, [601005] = { "First Aid", 2 }, [601006] = { "Medkit", 2 },
    [602001] = { "Stun", 0 }, [602002] = { "Smoke", 0 }, [602003] = { "Molotov", 0 }, [602004] = { "Grenade", 0 },
    [602005] = { "Apple", 0 }, [603001] = { "Gas Can", 0 }, [3000312] = { "Shop Token", 3 },
}

local ITEM_BY_CLASS = {
    { "bp_rifle_m416", "M416", 0 }, { "bp_rifle_akm", "AKM", 0 }, { "bp_rifle_m762", "M762", 0 },
    { "bp_rifle_scar", "SCAR-L", 0 }, { "bp_rifle_m16a4", "M16A4", 0 }, { "bp_rifle_groza", "Groza", 1 },
    { "bp_rifle_aug", "AUG", 1 }, { "bp_rifle_qbz", "QBZ", 0 }, { "bp_rifle_g36", "G36C", 0 },
    { "bp_rifle_mk47", "Mk47", 0 }, { "famas", "FAMAS", 1 }, { "honeybadger", "HoneyBadger", 0 },
    { "ace32", "ACE32", 0 }, { "acval", "AC-VAL", 0 },
    { "bp_sniper_awm", "AWM", 1 }, { "bp_sniper_m24", "M24", 1 }, { "bp_sniper_kar98k", "Kar98k", 1 },
    { "bp_sniper_sks", "SKS", 0 }, { "bp_sniper_mini14", "Mini14", 0 }, { "bp_sniper_slr", "SLR", 0 },
    { "bp_sniper_qbu", "QBU", 0 }, { "bp_sniper_vss", "VSS", 0 }, { "bp_sniper_win94", "Win94", 0 },
    { "bp_wep_mk14", "Mk14", 1 }, { "mosin", "Mosin", 1 }, { "amr", "AMR", 1 }, { "dsr", "DSR", 1 },
    { "bp_machinegun_ump", "UMP45", 0 }, { "bp_machinegun_uzi", "Uzi", 0 }, { "bp_machinegun_vector", "Vector", 0 },
    { "bp_machinegun_tommygun", "TommyGun", 0 }, { "bp_machinegun_pp19", "PP-19", 0 }, { "bp_machinegun_mp5k", "MP5K", 0 },
    { "p90", "P90", 1 }, { "bp_other_dp28", "DP28", 0 }, { "bp_other_m249", "M249", 0 }, { "mg3", "MG3", 1 },
    { "bp_shotgun_dbs", "DBS", 0 }, { "bp_shotgun_dp12", "DBS", 0 }, { "bp_shotgun_s12k", "S12K", 0 },
    { "bp_shotgun_s1897", "S1897", 0 }, { "bp_shotgun_s686", "S686", 0 }, { "m1014", "M1014", 0 }, { "ns2000", "NS2000", 0 },
    { "bp_pistol_flaregun", "Flaregun", 1 }, { "bp_pistol_deserteagle", "Deagle", 0 }, { "bp_pistol_p18c", "P18C", 0 },
    { "bp_pistol_p1911", "P1911", 0 }, { "bp_pistol_p92", "P92", 0 }, { "bp_pistol_r45", "R45", 0 },
    { "bp_pistol_r1895", "R1895", 0 }, { "bp_pistol_vz61", "Vz61", 0 }, { "bp_shotgun_sawedoff", "SawedOff", 0 },
    { "bp_wep_pan", "Pan", 0 }, { "bp_wep_machete", "Machete", 0 }, { "bp_wep_sickle", "Sickle", 0 },
    { "bp_wep_cowbar", "Crowbar", 0 }, { "crossbow", "Crossbow", 0 },
    { "bp_mzj_8x", "8x Scope", 3 }, { "bp_mzj_6x", "6x Scope", 3 }, { "bp_mzj_4x", "4x Scope", 3 },
    { "bp_mzj_3x", "3x Scope", 3 }, { "bp_mzj_2x", "2x Scope", 3 }, { "bp_mzj_hd", "Red Dot", 3 }, { "bp_mzj_qx", "Holo", 3 },
    { "bp_qk_large_compensator", "AR Comp", 3 }, { "bp_qk_large_suppressor", "AR Supp", 3 }, { "bp_qk_large_flashhider", "AR Flash", 3 },
    { "bp_qk_sniper_compensator", "SR Comp", 3 }, { "bp_qk_sniper_suppressor", "SR Supp", 3 }, { "bp_qk_sniper_flashhider", "SR Flash", 3 },
    { "bp_qk_mid_compensator", "SMG Comp", 3 }, { "bp_qk_mid_suppressor", "SMG Supp", 3 }, { "bp_qk_mid_flashhider", "SMG Flash", 3 },
    { "bp_qk_choke", "Choke", 3 }, { "bp_qk_duckbill", "Duckbill", 3 },
    { "bp_wb_vertical", "Vertical Grip", 3 }, { "bp_wb_angled", "Angled Grip", 3 }, { "bp_wb_halfgrip", "Half Grip", 3 },
    { "bp_wb_lightgrip", "Light Grip", 3 }, { "bp_wb_thumbgrip", "Thumb Grip", 3 }, { "bp_wb_lasersight", "Laser Sight", 3 },
    { "bp_dj_large_eq", "AR Ext.QD", 3 }, { "bp_dj_large_e", "AR Ext", 3 }, { "bp_dj_large_q", "AR QD", 3 },
    { "bp_dj_sniper_eq", "SR Ext.QD", 3 }, { "bp_dj_sniper_e", "SR Ext", 3 }, { "bp_dj_sniper_q", "SR QD", 3 },
    { "bp_dj_mid_eq", "SMG Ext.QD", 3 }, { "bp_dj_mid_e", "SMG Ext", 3 }, { "bp_dj_mid_q", "SMG QD", 3 },
    { "bp_qt_a_", "Tact. Stock", 3 }, { "bp_qt_sniper", "Cheek Pad", 3 }, { "bp_qt_uzi", "UZI Stock", 3 },
    { "bp_zdd_sniper", "Bullet Loops", 3 }, { "bp_zdd_crossbow", "Quiver", 3 },
    { "helmet_lv3", "Helmet Lv3", 3 }, { "helmet_lv2", "Helmet Lv2", 3 }, { "helmet_lv1", "Helmet Lv1", 3 },
    { "armor_lv3", "Vest Lv3", 3 }, { "armor_lv2", "Vest Lv2", 3 }, { "armor_lv1", "Vest Lv1", 3 },
    { "bag_lv3", "Bag Lv3", 3 }, { "bag_lv2", "Bag Lv2", 3 }, { "bag_lv1", "Bag Lv1", 3 },
    { "firstaidbox", "Medkit", 2 }, { "firstaid_", "First Aid", 2 }, { "injection_", "Adrenaline", 2 },
    { "pills_", "Painkiller", 2 }, { "drink_", "Energy Drink", 2 }, { "bandage_", "Bandage", 2 },
    { "bp_ammo_300magnum", ".300 Mag", 1 }, { "bp_ammo_556mm", "5.56mm", 0 }, { "bp_ammo_762mm", "7.62mm", 0 },
    { "bp_ammo_9mm", "9mm", 0 }, { "bp_ammo_45acp", ".45 ACP", 0 }, { "bp_ammo_12guage", "12 Gauge", 0 },
    { "bp_ammo_flare", "Flare Ammo", 1 }, { "bp_ammo_bolt", "Bolts", 0 },
    { "shoulei", "Grenade", 0 }, { "smoke", "Smoke", 0 }, { "molotov", "Molotov", 0 }, { "burn", "Molotov", 0 },
    { "gascan", "Gas Can", 0 }, { "ghillie", "Ghillie", 1 }, { "airdrop", "AirDrop", 1 },
    { "playerdeadinventorybox", "Death Box", 1 }, { "gamecoin", "Shop Token", 3 },
}

local VEHICLE_BY_CLASS = {
    { "uaz", "UAZ" }, { "dacia", "Dacia" }, { "buggy", "Buggy" }, { "couperb", "Coupe RB" },
    { "mirado", "Mirado" }, { "brdm", "BRDM" }, { "monster", "Monster" }, { "pickup", "Pickup" },
    { "ranchero", "Pickup" }, { "scooter", "Scooter" }, { "tuk", "Tukshai" }, { "motorcycle", "Moto" },
    { "moto", "Moto" }, { "snowbike", "Snowbike" }, { "snowmobile", "Snowmobile" }, { "atv", "Quad" },
    { "glider", "Glider" }, { "boat", "Boat" }, { "pg117", "Boat" }, { "aquarail", "JetSki" },
    { "jetski", "JetSki" }, { "minibus", "Van" }, { "van", "Van" }, { "bicycle", "Bike" }, { "tank", "Tank" },
}

local itemNameCache = {}

local function lookupNativeItemName(id)
    if not id or id <= 0 then return nil end
    if itemNameCache[id] ~= nil then return itemNameCache[id] or nil end
    local found = nil
    pcall(function()
        if _G.Client and _G.Client.GetTableData then
            local row = _G.Client.GetTableData("Item", id)
            if row and row.ItemName and tostring(row.ItemName) ~= "" then
                found = tostring(row.ItemName)
            end
        end
        if not found then
            local dm = _G.DataMgr or safeReq("client.data.data_mgr")
            if dm and dm.GetItemData then
                local row = dm.GetItemData(id)
                if row and row.ItemName and tostring(row.ItemName) ~= "" then
                    found = tostring(row.ItemName)
                end
            end
        end
    end)
    itemNameCache[id] = found or false
    return found
end

local function resolvePickupLabel(act)
    local id = nil
    pcall(function()
        if act.DefineID and act.DefineID.TypeSpecificID then
            id = tonumber(act.DefineID.TypeSpecificID)
        elseif act.DefineId and act.DefineId.TypeSpecificID then
            id = tonumber(act.DefineId.TypeSpecificID)
        end
    end)
    if id and ITEM_BY_ID[id] then
        local e = ITEM_BY_ID[id]
        return e[1], e[2], id
    end
    local rawName = ""
    pcall(function()
        if act.ItemName and tostring(act.ItemName) ~= "" then rawName = tostring(act.ItemName)
        elseif act.GetName then rawName = tostring(act:GetName()) end
    end)
    local low = string.lower(rawName)
    for _, entry in ipairs(ITEM_BY_CLASS) do
        if low:find(entry[1], 1, true) then
            return entry[2], entry[3], id
        end
    end
    if id then
        local nativeNm = lookupNativeItemName(id)
        if nativeNm and nativeNm ~= "" then
            local cat = (id >= 601000 and id < 602000) and 2
                    or (id >= 200000 and id < 300000 or id >= 500000 and id < 600000) and 3 or 0
            return nativeNm, cat, id
        end
    end
    local clean = rawName
        :gsub("^PickUp_BP_", ""):gsub("^Pickup_BP_", ""):gsub("^BP_", "")
        :gsub("^Rifle_", ""):gsub("^Sniper_", ""):gsub("^MachineGun_", ""):gsub("^ShotGun_", ""):gsub("^Pistol_", "")
        :gsub("_Wrapper_C.*$", ""):gsub("_Pickup_C.*$", ""):gsub("_C.*$", ""):gsub("_%d+$", "")
    if clean == "" or clean == "PickUpWrapperActor" or clean == "STPickupWrapperActor" then
        return nil, 0, id
    end
    return clean, 0, id
end

local function resolveVehicleLabel(act)
    local rawName = ""
    pcall(function()
        if act.GetName then rawName = tostring(act:GetName()) end
    end)
    local low = string.lower(rawName)
    for _, entry in ipairs(VEHICLE_BY_CLASS) do
        if low:find(entry[1], 1, true) then
            return entry[2]
        end
    end
    local clean = rawName:gsub("^BP_VH_", ""):gsub("^VH_", ""):gsub("_BP_C.*$", ""):gsub("_C.*$", ""):gsub("_%d+$", "")
    if clean == "" or clean == "STExtraVehicleBase" then return "Vehicle" end
    return clean
end

local function getHeldWeaponName(p)
    local out = nil
    pcall(function()
        local wpn = nil
        if isValidObj(p.WeaponManagerComponent) then
            wpn = p.WeaponManagerComponent.CurrentWeaponReplicated
            if not isValidObj(wpn) and type(p.WeaponManagerComponent.GetCurrentWeapon) == "function" then
                local ok, w = pcall(p.WeaponManagerComponent.GetCurrentWeapon, p.WeaponManagerComponent)
                if ok and isValidObj(w) then wpn = w end
            end
        end
        if not isValidObj(wpn) and type(p.GetCurrentShootWeapon) == "function" then
            local ok, w = pcall(p.GetCurrentShootWeapon, p)
            if ok and isValidObj(w) then wpn = w end
        end
        if not isValidObj(wpn) then return end
        local raw = wpn.GetName and tostring(wpn:GetName()) or ""
        local low = string.lower(raw)
        for _, entry in ipairs(ITEM_BY_CLASS) do
            if low:find(entry[1], 1, true) then out = entry[2]; return end
        end
        local clean = raw:gsub("^BP_", ""):gsub("^Rifle_", ""):gsub("^Sniper_", ""):gsub("^MachineGun_", ""):gsub("^ShotGun_", ""):gsub("^Pistol_", ""):gsub("_Wrapper.*$", ""):gsub("_C.*$", ""):gsub("_%d+$", "")
        if clean ~= "" and clean ~= "STExtraShootWeapon" then out = clean end
    end)
    return out
end

local function resolveItemById(id)
    if not id or id <= 0 then return nil, 0 end
    if ITEM_BY_ID[id] then
        local e = ITEM_BY_ID[id]
        return e[1], e[2]
    end
    local nativeNm = lookupNativeItemName(id)
    if nativeNm and nativeNm ~= "" then
        local cat = (id >= 601000 and id < 602000) and 2
                or ((id >= 200000 and id < 300000) or (id >= 500000 and id < 600000)) and 3 or 0
        return nativeNm, cat
    end
    return nil, 0
end

local function refreshWorldCaches(gp, myLoc)
    local smokes, items, vehicles, hazards = {}, {}, {}, {}
    local gameObj = _G.Game
    if not (gameObj and gameObj.GetActorsByClass) then
        Cryonex.State.cachedSmokes = smokes
        Cryonex.State.cachedLoot = items
        Cryonex.State.cachedVehicles = vehicles
        Cryonex.State.cachedHazards = hazards
        return
    end

    -- 1. Ground Loot (Individual PickUpWrapperActor + Classic BatchPickupWrapperActor + DeathBox/AirDrop)
    if Cryonex.Cfg.esp_items then
        local function pushLoot(loc, nm, cat, d, isBox)
            if not loc or not nm or nm == "" then return end
            local maxD = (isBox or cat == 1) and 350 or 220
            if d > maxD then return end
            if Cryonex.Cfg.hide_low_loot and not isBox then
                local low = nm:lower()
                if low:find("bandage", 1, true) or low:find("9mm", 1, true)
                    or low:find("45", 1, true) or low:find("lv1", 1, true)
                    or low:find("apple", 1, true) then
                    return
                end
            end
            items[#items + 1] = {
                loc = loc,
                label = string.format("%s [%dm]", nm, math.floor(d + 0.5)),
                cat = cat or 0,
                dist = d,
                prio = (isBox or cat == 1) and 0 or 1,
            }
        end

        -- 1A. Individual ground pickups (scan full actor array so distant items are never skipped)
        pcall(function()
            local seenCls = {}
            for _, clsName in ipairs({ "PickUpWrapperActor", "STPickupWrapperActor", "MultiPickUpWrapperActor" }) do
                local pCls = imp(clsName)
                if pCls and not seenCls[pCls] then
                    seenCls[pCls] = true
                    local arr = gameObj:GetActorsByClass(pCls)
                    if arr then
                        local n = math.min(1500, tarrayLen(arr))
                        for i = 1, n do
                            local act = tarrayGet(arr, i)
                            if isValidObj(act) then
                                local skip = false
                                pcall(function()
                                    if act.bHidden == true or act.bCanBePickUp == false then skip = true end
                                end)
                                if not skip then
                                    local loc = getActorLocation(act)
                                    if loc then
                                        local d = distMeters(myLoc, loc)
                                        if d <= 350 then
                                            local nm, cat = resolvePickupLabel(act)
                                            pushLoot(loc, nm, cat, d, false)
                                        end
                                    end
                                end
                            end
                        end
                    end
                end
            end
        end)

        -- 1B. Classic Match Batched Ground Loot (BatchPickupWrapperActor — visible from far distance!)
        pcall(function()
            local bCls = imp("BatchPickupWrapperActor")
            if not bCls then return end
            local arr = gameObj:GetActorsByClass(bCls)
            if not arr then return end
            local bn = math.min(256, tarrayLen(arr))
            for bi = 1, bn do
                local act = tarrayGet(arr, bi)
                if isValidObj(act) then
                    local actorLoc = getActorLocation(act)
                    local count = 0
                    local hasApi = (type(act.GetNumPickups) == "function"
                        and type(act.GetPickupDefineID) == "function"
                        and type(act.GetPickupTransform) == "function")
                    if hasApi then
                        local okN, nVal = pcall(act.GetNumPickups, act)
                        if okN and type(nVal) == "number" then count = math.min(512, nVal) end
                    end
                    local defArr = (not hasApi) and act.DefineIDs or nil
                    local tfArr = (not hasApi) and act.Transforms or nil
                    local hidArr = (not hasApi) and act.hiddenFlags or nil
                    if not hasApi and defArr and tfArr then
                        count = math.min(512, math.min(tarrayLen(defArr), tarrayLen(tfArr)))
                    end
                    for idx = 0, count - 1 do
                        local visible = true
                        if hasApi and type(act.IsPickupVisible) == "function" then
                            local okV, v = pcall(act.IsPickupVisible, act, idx)
                            if okV and v == false then visible = false end
                        elseif hidArr then
                            local hf = tarrayGet(hidArr, idx + 1)
                            if hf ~= nil and hf ~= 0 and hf ~= false then visible = false end
                        end
                        if visible then
                            local defId = nil
                            if hasApi then
                                local okD, dObj = pcall(act.GetPickupDefineID, act, idx)
                                if okD and dObj and dObj.TypeSpecificID then
                                    defId = tonumber(dObj.TypeSpecificID)
                                end
                            elseif defArr then
                                local dObj = tarrayGet(defArr, idx + 1)
                                if dObj and dObj.TypeSpecificID then
                                    defId = tonumber(dObj.TypeSpecificID)
                                end
                            end
                            if defId and defId > 0 then
                                local tf = nil
                                if hasApi then
                                    local okT, tObj = pcall(act.GetPickupTransform, act, idx)
                                    if okT then tf = tObj end
                                elseif tfArr then
                                    tf = tarrayGet(tfArr, idx + 1)
                                end
                                local tr = tf and (tf.Translation or tf.translation) or nil
                                if tr then
                                    local lx = tonumber(tr.X) or 0
                                    local ly = tonumber(tr.Y) or 0
                                    local lz = tonumber(tr.Z) or 0
                                    if actorLoc and math.abs(lx) < 15000 and math.abs(ly) < 15000
                                        and (math.abs(actorLoc.X or 0) > 15000 or math.abs(actorLoc.Y or 0) > 15000) then
                                        lx = lx + (actorLoc.X or 0)
                                        ly = ly + (actorLoc.Y or 0)
                                        lz = lz + (actorLoc.Z or 0)
                                    end
                                    if lx ~= 0 or ly ~= 0 then
                                        local loc = Vec3(lx, ly, lz)
                                        local d = distMeters(myLoc, loc)
                                        if d <= 350 then
                                            local nm, cat = resolveItemById(defId)
                                            pushLoot(loc, nm, cat, d, false)
                                        end
                                    end
                                end
                            end
                        end
                    end
                end
            end
        end)

        -- 1C. AirDrops & Death Boxes (PickUpListWrapperActor)
        pcall(function()
            local boxCls = imp("PickUpListWrapperActor")
            if not boxCls then return end
            local arr = gameObj:GetActorsByClass(boxCls)
            if not arr then return end
            local n = math.min(200, tarrayLen(arr))
            for i = 1, n do
                local act = tarrayGet(arr, i)
                if isValidObj(act) then
                    local loc = getActorLocation(act)
                    if loc then
                        local d = distMeters(myLoc, loc)
                        if d <= 350 then
                            local raw = act.GetName and string.lower(tostring(act:GetName())) or ""
                            local lbl = (raw:find("airdrop", 1, true) or raw:find("supply", 1, true)) and "AirDrop" or "Death Box"
                            pushLoot(loc, lbl, 1, d, true)
                        end
                    end
                end
            end
        end)

        -- Sort loot: rare/airdrops & nearest items first so distant rare loot + nearby weapons always show
        if #items > 1 then
            table.sort(items, function(a, b)
                if a.prio ~= b.prio then return a.prio < b.prio end
                return a.dist < b.dist
            end)
        end
    end

    -- 2. Vehicles
    if Cryonex.Cfg.esp_vehicles then
        pcall(function()
            local vCls = imp("STExtraVehicleBase") or imp("VH_Base_C")
            if not vCls then return end
            local arr = gameObj:GetActorsByClass(vCls)
            if not arr then return end
            local n = math.min(80, tarrayLen(arr))
            for i = 1, n do
                local act = tarrayGet(arr, i)
                if isValidObj(act) then
                    local loc = getActorLocation(act)
                    if loc then
                        local d = distMeters(myLoc, loc)
                        if d <= 450 then
                            local nm = resolveVehicleLabel(act)
                            vehicles[#vehicles + 1] = { loc = loc, label = string.format("%s [%dm]", nm, math.floor(d + 0.5)) }
                        end
                    end
                end
            end
        end)
    end

    -- 3. Grenades & Active Smokes
    if Cryonex.Cfg.esp_hazards or Cryonex.Cfg.aim_smoke_check then
        pcall(function()
            local gCls = imp("EliteProjectile") or imp("STExtraGrenade") or imp("Actor")
            if not gCls then return end
            local arr = gameObj:GetActorsByClass(gCls)
            if not arr then return end
            local n = math.min(200, tarrayLen(arr))
            for i = 1, n do
                local act = tarrayGet(arr, i)
                if isValidObj(act) and act.GetName then
                    local nm = string.lower(tostring(act:GetName()))
                    local isSmoke = nm:find("projsmoke", 1, true) or nm:find("grenade_smoke", 1, true)
                    local isFrag = nm:find("projfrag", 1, true) or nm:find("projburn", 1, true) or nm:find("molotov", 1, true) or nm:find("grenade_frag", 1, true)
                    if isSmoke or isFrag then
                        local loc = getActorLocation(act)
                        if loc then
                            if isSmoke then smokes[#smokes + 1] = loc end
                            if Cryonex.Cfg.esp_hazards then
                                local d = distMeters(myLoc, loc)
                                if d <= 90 then
                                    local tag = isSmoke and "SMOKE" or (nm:find("burn", 1, true) or nm:find("molotov", 1, true)) and "MOLOTOV!" or "FRAG!"
                                    hazards[#hazards + 1] = { loc = loc, label = string.format("[%s %dm]", tag, math.floor(d + 0.5)), danger = not isSmoke }
                                end
                            end
                        end
                    end
                end
            end
        end)
    end

    Cryonex.State.cachedSmokes = smokes
    Cryonex.State.cachedLoot = items
    Cryonex.State.cachedVehicles = vehicles
    Cryonex.State.cachedHazards = hazards
end

local function collectAllPlayerPawns(gp)
    local pawns = {}
    pcall(function()
        if gp and gp.GetAllPlayerCharacters then
            local arr = gp.GetAllPlayerCharacters()
            if arr then
                local n = tarrayLen(arr)
                for i = 1, n do
                    local p = tarrayGet(arr, i)
                    if isValidObj(p) then pawns[#pawns + 1] = p end
                end
                if #pawns > 0 then return end
            end
        end
        if gp and type(gp.GameCharacters) == "table" then
            for _, p in pairs(gp.GameCharacters) do
                if isValidObj(p) then pawns[#pawns + 1] = p end
            end
            if #pawns > 0 then return end
        end
        if _G.Game and _G.Game.GetActorsByClass then
            local cls = imp("STExtraPlayerCharacter") or imp("STExtraBaseCharacter")
            if cls then
                local arr = _G.Game:GetActorsByClass(cls)
                if arr then
                    for i = 1, tarrayLen(arr) do
                        local p = tarrayGet(arr, i)
                        if isValidObj(p) then pawns[#pawns + 1] = p end
                    end
                end
            end
        end
    end)
    return pawns
end

local function tickMainLoop()
    Cryonex.State.tickCount = Cryonex.State.tickCount + 1
    local now = os.clock()
    if now - Cryonex.State.lastCfgLoad > 2.5 then
        Cryonex.State.lastCfgLoad = now
        Cryonex.LoadSettings()
    end

    local gp, localChar, pc, camMgr = getContext()
    if Cryonex.Cfg.mute_telemetry then
        if not Cryonex.State.guardsInstalled or (not Cryonex.State.deferredGuardsDone and Cryonex.State.tickCount % 60 == 1) then
            pcall(Cryonex.InstallSecurityGuards, gp, pc)
        end
    elseif Cryonex.State.guardsInstalled then
        pcall(Cryonex.UninstallSecurityGuards, gp, pc)
    end
    local canvas = ensureCanvas(pc)

    if not gp or not isValidObj(localChar) then
        hidePoolFrom(1)
        hideSkelFrom(1)
        hideWorldFrom(1)
        drawRing(canvas, Cryonex.State.aimRing, false, 0, 0, 0, COLORS[3])
        drawRing(canvas, Cryonex.State.magicRing, false, 0, 0, 0, COLORS[4])
        updateCounterWidget(canvas, 0, 0, 640, 0)
        if now - Cryonex.State.lastDiagWrite > 4.0 then
            Cryonex.State.lastDiagWrite = now
            writeDiagStatus(string.format("lobby tick=%d pkg=%s gp=%s char=%s pc=%s canvas=%s err=%s",
                Cryonex.State.tickCount, tostring(detectActivePkg()), tostring(gp ~= nil),
                tostring(isValidObj(localChar)), tostring(isValidObj(pc)), tostring(isValidObj(canvas)),
                tostring(Cryonex.State.lastErr)))
        end
        return
    end

    tickGraphicsAndFov(gp, localChar, pc, camMgr)
    tickWeaponAndMovement(gp, localChar, pc)

    local myTeam = getTeamId(localChar)
    local myLoc = getActorLocation(localChar)
    local camLoc = nil
    if isValidObj(camMgr) and camMgr.GetCameraLocation then
        local ok, cl = pcall(camMgr.GetCameraLocation, camMgr)
        if ok and cl then camLoc = cl end
    end
    camLoc = camLoc or myLoc

    if now - Cryonex.State.lastWorldScan > 0.4 then
        Cryonex.State.lastWorldScan = now
        refreshWorldCaches(gp, myLoc)
    end

    local allPawns = collectAllPlayerPawns(gp)
    local vpW, vpH, locW, locH, sxMul, syMul, offX, offY, vpScale = getCanvasMetrics(canvas, pc)
    local vpCx, vpCy = vpW * 0.5, vpH * 0.5
    local locCx, locCy = vpCx * sxMul + offX, vpCy * syMul + offY

    local realCount, botCount = 0, 0
    local bestAimDist = 999999
    local bestTargetPos = nil
    local uiIdx = 1
    local skelIdx = 1
    local skelPlayersDrawn = 0
    local hudTopY = (offY or 0) + 56

    for _, p in ipairs(allPawns) do
        if isValidObj(p) and p ~= localChar and getTeamId(p) ~= myTeam then
            if isAlivePawn(p) then
                local bot = isBotChar(p)
                if bot then botCount = botCount + 1 else realCount = realCount + 1 end

                local loc = getActorLocation(p)
                local dist = distMeters(myLoc, loc)
                local isVis = true
                if isValidObj(pc) and pc.LineOfSightTo then
                    local okV, v = pcall(pc.LineOfSightTo, pc, p)
                    if not okV and camLoc then
                        okV, v = pcall(pc.LineOfSightTo, pc, p, camLoc, false)
                    end
                    if okV then isVis = (v == true) end
                end
                local inSmoke = rayIntersectsSmoke(camLoc, loc)
                if inSmoke then isVis = false end

                applyWallToActor(p, Cryonex.Cfg.wall_enable and dist <= 450, gp, pc)

                local hp, maxHp = 100, 100
                pcall(function()
                    hp = tonumber(p.Health) or 100
                    maxHp = tonumber(p.HealthMax or p.MaxHealth) or 100
                end)
                if maxHp <= 0 then maxHp = 100 end
                local hpRatio = math.max(0.0, math.min(1.0, hp / maxHp))

                local knocked = false
                pcall(function()
                    knocked = (p.HealthStatus == 1) or (p.bIsNearDeath == true) or (p.LifeState == 1) or (hp <= 0.1)
                end)
                local allowTarget = (not Cryonex.Cfg.aim_ignore_knock or not knocked) and
                                    (not Cryonex.Cfg.aim_vis_check or isVis) and
                                    (not inSmoke)

                if Cryonex.Cfg.magic_bullet and allowTarget and dist <= 240 then
                    applyMagicToActor(p, true)
                else
                    applyMagicToActor(p, false)
                end

                local headWorld = getBoneWorldPos(p, "head", 82)
                if headWorld then headWorld = Vec3(headWorld.X, headWorld.Y, headWorld.Z + 18) end
                local feetWorld = loc and Vec3(loc.X, loc.Y, loc.Z - 90) or nil

                local okH, hsx, hsy = projectWorld(pc, headWorld, vpW, vpH)
                local okF, fsx, fsy = projectWorld(pc, feetWorld, vpW, vpH)

                if Cryonex.Cfg.esp_master and okH and okF and dist <= 400 and isValidObj(canvas) and uiIdx <= 32 then
                    local hx, hy = hsx * sxMul + offX, hsy * syMul + offY
                    local fy = fsy * syMul + offY
                    local bh = math.max(16, fy - hy)
                    local bw = bh * 0.50
                    local bx = hx - bw * 0.5
                    local slotObj = ensurePoolSlot(canvas, uiIdx)
                    if slotObj then
                        uiIdx = uiIdx + 1
                        -- Exact ESPView.java color hierarchy: Knocked/LowHP=Red, Bot=Green, Visible=Cyan, Occluded=Rose/Red
                        local entityCol = (knocked or hp < 25) and LinCol(0.94, 0.27, 0.27, 0.96)
                                or (bot and LinCol(0.29, 0.87, 0.50, 0.95)
                                or (isVis and LinCol(0.22, 0.74, 0.97, 0.96) or LinCol(0.97, 0.44, 0.44, 0.95)))

                        if Cryonex.Cfg.esp_box then
                            drawCornerBox(slotObj, bx, hy, bw, bh, entityCol)
                        else
                            setWidgetVis(slotObj.c1, false); setWidgetVis(slotObj.c2, false)
                            setWidgetVis(slotObj.c3, false); setWidgetVis(slotObj.c4, false)
                            setWidgetVis(slotObj.c5, false); setWidgetVis(slotObj.c6, false)
                            setWidgetVis(slotObj.c7, false); setWidgetVis(slotObj.c8, false)
                        end

                        -- Daemon 14-bone Skeleton ESP (capped to closest 8 players within 180m for smooth FPS)
                        if Cryonex.Cfg.esp_skeleton and dist <= 180 and skelPlayersDrawn < 8 then
                            skelPlayersDrawn = skelPlayersDrawn + 1
                            local bScreen = {}
                            for bi, bName in ipairs(SKEL_BONE_NAMES) do
                                local bWorld = getBoneWorldPos(p, bName, nil)
                                if bWorld then
                                    local okB, bsx, bsy = projectWorld(pc, bWorld, vpW, vpH)
                                    if okB then
                                        bScreen[bi] = { bsx * sxMul + offX, bsy * syMul + offY }
                                    end
                                end
                            end
                            local skelCol = isVis and LinCol(0.22, 0.74, 0.97, 0.92) or LinCol(0.98, 0.98, 0.98, 0.85)
                            local maxSeg = math.max(90.0, bh * 0.95)
                            for _, lk in ipairs(SKEL_LINKS) do
                                local a, b = bScreen[lk[1]], bScreen[lk[2]]
                                if a and b then
                                    local ddx, ddy = b[1] - a[1], b[2] - a[2]
                                    local slen = math.sqrt(ddx * ddx + ddy * ddy)
                                    if slen >= 1.5 and slen <= maxSeg then
                                        local sl = ensureSkelLine(canvas, skelIdx)
                                        if sl then
                                            skelIdx = skelIdx + 1
                                            drawLineSeg(sl, a[1], a[2], b[1], b[2], 1.5, skelCol)
                                        end
                                    end
                                end
                            end
                        end

                        -- Daemon Horizontal Top HP Bar (right above box top, ESPView hpBarTop style)
                        if Cryonex.Cfg.esp_health then
                            local barH = 4.0
                            local barW = math.max(26.0, bw)
                            local barX = hx - barW * 0.5
                            local barY = hy - barH - 4.0
                            posSize(slotObj.hpBg, barX, barY, barW, barH)
                            if slotObj.hpBg.SetBrushColor then pcall(slotObj.hpBg.SetBrushColor, slotObj.hpBg, LinCol(0.05, 0.05, 0.08, 0.78)) end
                            setWidgetVis(slotObj.hpBg, true)
                            local fillW = math.max(1.0, barW * hpRatio)
                            posSize(slotObj.hpFill, barX, barY, fillW, barH)
                            local hpCol = hpRatio > 0.5 and LinCol(0.29, 0.87, 0.50, 1.0)
                                    or (hpRatio > 0.25 and LinCol(0.98, 0.80, 0.08, 1.0) or LinCol(0.94, 0.27, 0.27, 1.0))
                            if slotObj.hpFill.SetBrushColor then pcall(slotObj.hpFill.SetBrushColor, slotObj.hpFill, hpCol) end
                            setWidgetVis(slotObj.hpFill, true)
                        else
                            setWidgetVis(slotObj.hpBg, false)
                            setWidgetVis(slotObj.hpFill, false)
                        end

                        -- Tracer Line (from Split Top HUD bottom center -> enemy box top)
                        if Cryonex.Cfg.esp_line then
                            drawLineSeg(slotObj.line, locCx, hudTopY, hx, hy, 1.3, entityCol)
                        else
                            setWidgetVis(slotObj.line, false)
                        end

                        -- Daemon Name Pill above HP bar
                        if Cryonex.Cfg.esp_name then
                            local pTeam = getTeamId(p)
                            local prefix = ""
                            if knocked then prefix = "[KNK] "
                            elseif bot then prefix = "[BOT] "
                            elseif pTeam > 0 and pTeam <= 200 then prefix = string.format("T%d ", pTeam) end
                            local pName = bot and "BOT" or "Enemy"
                            pcall(function()
                                if p.PlayerName and tostring(p.PlayerName) ~= "" then
                                    pName = tostring(p.PlayerName)
                                end
                            end)
                            local topLbl = prefix .. pName
                            local pillW = math.max(44.0, math.min(165.0, #topLbl * 6.5 + 12.0))
                            local pillH = 16.0
                            local nameBottomY = Cryonex.Cfg.esp_health and (hy - 10.0) or (hy - 4.0)
                            posSize(slotObj.nameBg, hx - pillW * 0.5, nameBottomY - pillH, pillW, pillH)
                            if slotObj.nameBg.SetBrushColor then pcall(slotObj.nameBg.SetBrushColor, slotObj.nameBg, LinCol(0.05, 0.07, 0.11, 0.78)) end
                            setWidgetVis(slotObj.nameBg, true)
                            posSize(slotObj.txt, hx, nameBottomY - 1.0, nil, nil)
                            setTextColor(slotObj.txt, entityCol)
                            if slotObj.txt.SetText then pcall(slotObj.txt.SetText, slotObj.txt, topLbl) end
                            setWidgetVis(slotObj.txt, true)
                        else
                            setWidgetVis(slotObj.nameBg, false)
                            setWidgetVis(slotObj.txt, false)
                        end

                        -- Daemon Weapon + Distance footer below box
                        if Cryonex.Cfg.esp_dist then
                            local wHeld = getHeldWeaponName(p)
                            local dLbl = wHeld and string.format("%s • %dm", wHeld, math.floor(dist + 0.5))
                                    or string.format("%dm", math.floor(dist + 0.5))
                            posSize(slotObj.distTxt, hx, fy + 2.0, nil, nil)
                            setTextColor(slotObj.distTxt, LinCol(0.95, 0.96, 0.98, 0.95))
                            if slotObj.distTxt.SetText then pcall(slotObj.distTxt.SetText, slotObj.distTxt, dLbl) end
                            setWidgetVis(slotObj.distTxt, true)
                        else
                            setWidgetVis(slotObj.distTxt, false)
                        end
                    end
                end

                -- Aimbot target search
                if Cryonex.Cfg.aim_enable and allowTarget and dist <= 300 and isValidObj(pc) then
                    local bn = Cryonex.Cfg.aim_target == "Body" and "spine_03"
                            or (Cryonex.Cfg.aim_target == "Leg" and "calf_l" or "head")
                    local fb = Cryonex.Cfg.aim_target == "Body" and 25 or (Cryonex.Cfg.aim_target == "Leg" and -45 or 62)
                    local boneLoc = getBoneWorldPos(p, bn, fb)
                    local okP, sx, sy = projectWorld(pc, boneLoc, vpW, vpH)
                    if okP then
                        local dx = sx - vpCx
                        local dy = sy - vpCy
                        local r = math.sqrt(dx * dx + dy * dy)
                        local aimRad = tonumber(Cryonex.Cfg.aim_fov) or 140
                        if r <= aimRad and r < bestAimDist then
                            bestAimDist = r
                            bestTargetPos = boneLoc
                        end
                    end
                end
            else
                applyWallToActor(p, false, gp, pc)
                applyMagicToActor(p, false)
            end
        end
    end
    hidePoolFrom(uiIdx)
    hideSkelFrom(skelIdx)

    -- Render Ground Loot (Category-Colored like Daemon ESPView) / Vehicles / Hazards on UMG Canvas
    local wIdx = 1
    if Cryonex.Cfg.esp_master and isValidObj(canvas) then
        local placedWorld = {}
        local lootCols = {
            [0] = LinCol(0.22, 0.74, 0.97, 0.95), -- Weapons / Ammo: Cyan
            [1] = LinCol(0.98, 0.57, 0.24, 0.98), -- Rare SR / Airdrop / Flare: Orange-Gold
            [2] = LinCol(0.29, 0.87, 0.50, 0.95), -- Meds / Boosts: Emerald Green
            [3] = LinCol(0.98, 0.80, 0.08, 0.95), -- Scopes / Attachments / Armor: Yellow
        }
        local function drawWorldList(list, defaultCol, maxCount)
            local added = 0
            for _, entry in ipairs(list) do
                if added >= maxCount or wIdx > 64 then break end
                local okW, sx, sy = projectWorld(pc, entry.loc, vpW, vpH)
                if okW then
                    local lx, ly = sx * sxMul + offX, sy * syMul + offY
                    local crowded = false
                    for _, pt in ipairs(placedWorld) do
                        if math.abs(pt[1] - lx) < 48 and math.abs(pt[2] - ly) < 14 then
                            crowded = true
                            break
                        end
                    end
                    if not crowded then
                        local tb = ensureWorldLabel(canvas, wIdx)
                        if tb then
                            wIdx = wIdx + 1
                            added = added + 1
                            placedWorld[#placedWorld + 1] = { lx, ly }
                            posSize(tb, lx, ly, nil, nil)
                            local c = entry.danger and LinCol(0.94, 0.27, 0.27, 1.0)
                                    or (entry.cat ~= nil and lootCols[entry.cat]) or defaultCol
                            setTextColor(tb, c)
                            if tb.SetText then pcall(tb.SetText, tb, entry.label) end
                            setWidgetVis(tb, true)
                        end
                    end
                end
            end
        end
        if Cryonex.Cfg.esp_hazards then drawWorldList(Cryonex.State.cachedHazards, LinCol(0.85, 0.85, 0.95, 0.95), 8) end
        if Cryonex.Cfg.esp_vehicles then drawWorldList(Cryonex.State.cachedVehicles, LinCol(0.65, 0.55, 0.98, 0.95), 14) end
        if Cryonex.Cfg.esp_items then drawWorldList(Cryonex.State.cachedLoot, LinCol(0.98, 0.85, 0.35, 0.92), 36) end
    end
    hideWorldFrom(wIdx)

    -- Daemon-style Reactive FOV Rings (Red when target inside FOV, Cyan when idle)
    local fovCol = bestTargetPos and { R = 0.97, G = 0.44, B = 0.44, A = 0.88 } or { R = 0.22, G = 0.74, B = 0.97, A = 0.65 }
    drawRing(canvas, Cryonex.State.aimRing, Cryonex.Cfg.aim_enable and Cryonex.Cfg.aim_fov_circle,
        locCx, locCy, (tonumber(Cryonex.Cfg.aim_fov) or 140) * sxMul, fovCol)
    drawRing(canvas, Cryonex.State.magicRing, Cryonex.Cfg.magic_bullet and Cryonex.Cfg.magic_fov_circle,
        locCx, locCy, (tonumber(Cryonex.Cfg.magic_fov) or 140) * sxMul, COLORS[4])

    -- Aimbot Rotation Step (Firing or ADS — static FindLookAtRotation + ADS camera offset compensation)
    if Cryonex.Cfg.aim_enable and bestTargetPos and camLoc and isValidObj(pc) and pc.SetControlRotation and pc.GetControlRotation then
        local isFiring = (localChar.bIsWeaponFiring == true)
        local isAds = (localChar.bIsGunADS == true) or (localChar.bIsWeaponAiming == true)
        local active = isFiring or isAds
        local mathLib = getMathLib()
        if active and mathLib and mathLib.FindLookAtRotation then
            pcall(function()
                local targetRot = mathLib.FindLookAtRotation(camLoc, bestTargetPos)
                local curRot = pc:GetControlRotation()
                if not targetRot or not curRot then return end
                local dPitch = (targetRot.Pitch or 0) - (curRot.Pitch or 0)
                local dYaw   = (targetRot.Yaw   or 0) - (curRot.Yaw   or 0)
                if isAds and isValidObj(camMgr) and camMgr.GetCameraRotation then
                    local okCam, camRot = pcall(camMgr.GetCameraRotation, camMgr)
                    if okCam and camRot then
                        dYaw   = dYaw   - ((camRot.Yaw   or 0) - (curRot.Yaw   or 0))
                        dPitch = dPitch - ((camRot.Pitch or 0) - (curRot.Pitch or 0))
                    end
                end
                if dPitch ~= dPitch or dYaw ~= dYaw then return end
                dPitch = ((dPitch + 180.0) % 360.0) - 180.0
                dYaw   = ((dYaw   + 180.0) % 360.0) - 180.0
                local spd = math.max(60.0, math.min(400.0, tonumber(Cryonex.Cfg.aim_speed) or 200.0))
                local alpha = math.max(0.12, math.min(0.85, spd / 360.0))
                local newRotTbl = {
                    Pitch = (curRot.Pitch or 0) + dPitch * alpha,
                    Yaw   = (curRot.Yaw   or 0) + dYaw   * alpha,
                    Roll  = 0.0,
                }
                local okR = pcall(pc.SetControlRotation, pc, newRotTbl, "AimTouch")
                if not okR then
                    okR = pcall(pc.SetControlRotation, pc, Rot3(newRotTbl.Pitch, newRotTbl.Yaw, 0.0), "AimTouch")
                end
                if not okR then
                    okR = pcall(pc.SetControlRotation, pc, newRotTbl)
                end
                if okR then
                    Cryonex.State.diagAimSteps = Cryonex.State.diagAimSteps + 1
                end
            end)
        end
    end

    updateCounterWidget(canvas, realCount, botCount, locCx, offY)

    if now - Cryonex.State.lastDiagWrite > 3.0 then
        Cryonex.State.lastDiagWrite = now
        writeDiagStatus(string.format("ingame v=%s tick=%d pkg=%s canvas=%s gi=%s wpn=%s wall=%d aim=%d vp=%.0fx%.0f loc=%.1fx%.1f vps=%.3f off=%.1f,%.1f pawns=%d ply=%d bot=%d ui=%d err=%s",
            tostring(Cryonex.Version), Cryonex.State.tickCount, tostring(detectActivePkg()),
            tostring(isValidObj(canvas)), tostring(Cryonex.State.diagGiCmd), tostring(Cryonex.State.diagWpnOk),
            Cryonex.State.diagWallMeshes, Cryonex.State.diagAimSteps,
            vpW, vpH, locW, locH, vpScale or 0, offX or 0, offY or 0,
            #allPawns, realCount, botCount, uiIdx - 1, tostring(Cryonex.State.lastErr)))
    end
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
                return orig(...)
            end
        end
    end)
end

local CRYONEX_LOC_STRINGS = {
    [999000] = "CRYONEX v1.8.6",
    [999001] = "CRYONEX ESP",
    [999002] = "AIM & MAGIC",
    [999003] = "RECOIL & SPEED",
    [999004] = "VISUAL & WORLD",

    [999010] = "ESP Master",
    [999011] = "   Show Corner Box",
    [999053] = "   Show Skeleton",
    [999012] = "   Show Player Name",
    [999013] = "   Show Distance",
    [999014] = "   Enemy & Bot Counter",
    [999015] = "> Wallhack (Chams)",
    [999016] = "   Visible Color",
    [999017] = "   Behind-Wall Color",
    [999018] = "   Show Health Bar",
    [999019] = "   Show Tracer Line",
    [999050] = "   Show Ground Loot",
    [999051] = "   Show Vehicles",
    [999052] = "   Show Grenade / Smoke Alerts",

    [999020] = "> Enable Aimbot",
    [999021] = "   Aim Speed (60-400)",
    [999022] = "   Aim FOV Radius (40-320)",
    [999023] = "   Aim Target Bone",
    [999024] = "   Visibility Check",
    [999025] = "   Smoke Ray Check",
    [999026] = "   Ignore Knocked",
    [999027] = "> Magic Bullet",
    [999028] = "   Head Scale (1-4x)",
    [999029] = "   Show Aim FOV Circle",

    [999030] = "> No Recoil Control",
    [999031] = "   Recoil Reduction % (0-100)",
    [999032] = "   Per-Weapon Recoil Profile",
    [999033] = "> Speed Boost",
    [999034] = "   Run Speed % (100-260)",
    [999035] = "> Weapon HDR Glow",
    [999036] = "   Weapon Glow Color",
    [999037] = "> Fast Car Boost",
    [999038] = "   Car Speed % (100-220)",
    [999039] = "   Small Crosshair",

    [999040] = "Unlock 165 FPS",
    [999041] = "> iPad View",
    [999042] = "   Camera FOV (80-125)",
    [999043] = "> Small Scope FOV",
    [999044] = "   Scope FOV (30-120)",
    [999045] = "Remove Fog",
    [999046] = "Remove Grass",
    [999047] = "Remove Trees",
    [999048] = "Unlock VIP Emotes",
}

local function hookLocUtil()
    if Cryonex.State.locHooked then return true end
    local ok, done = pcall(function()
        local locUtil = _G.LocUtil or safeReq("client.common.LocUtil")
        if type(locUtil) ~= "table" then return false end
        if locUtil.__CRYONEX_LOC_HOOKED then
            Cryonex.State.locHooked = true
            return true
        end
        local methods = {
            "GetLocalizeResStr",
            "GetText",
            "GetTextByID",
            "GetLocalText",
            "GetLocalizeStr",
        }
        for _, m in ipairs(methods) do
            if type(locUtil[m]) == "function" then
                local orig = locUtil[m]
                locUtil[m] = function(a, b, ...)
                    local id = (a == locUtil) and b or a
                    local numId = id ~= nil and tonumber(id) or nil
                    if numId and CRYONEX_LOC_STRINGS[numId] then
                        return CRYONEX_LOC_STRINGS[numId]
                    end
                    return orig(a, b, ...)
                end
            end
        end
        locUtil.__CRYONEX_LOC_HOOKED = true
        Cryonex.State.locHooked = true
        return true
    end)
    return ok and done == true
end

local function buildModMenuPage(aliasMap)
    local switcherUI = aliasMap.Switcher
    local titleUI    = aliasMap.TitleSwitcher or switcherUI
    local compactUI  = aliasMap.CompactSwitcher or switcherUI
    local sliderUI   = aliasMap.Slider

    local colorTexts  = { "Red", "Green", "Cyan", "Yellow", "Pink", "White" }
    local colorValues = { 1, 2, 3, 4, 5, 6 }
    local boneTexts   = { "Head", "Body", "Leg" }
    local boneValues  = { 1, 2, 3 }

    local function mkBool(ui, key, locId, cfgKey, expandHandle, isTitle)
        local item = {
            Key = key,
            UI = ui,
            Text = locId,
            GetFunc = function()
                return Cryonex.Cfg[cfgKey] == true
            end,
            SetFunc = function(_, val)
                Cryonex.Cfg[cfgKey] = (val == true or val == 1)
                Cryonex.SaveSettings()
                return true
            end,
        }
        if isTitle then item.ExpandIndex = 0 end
        if expandHandle then item.ExpandHandle = expandHandle end
        return item
    end

    local function mkSlider(key, locId, cfgKey, minV, maxV, expandHandle)
        local item = {
            Key = key,
            UI = sliderUI,
            Text = locId,
            MinValue = minV, MaxValue = maxV,
            min = minV, max = maxV,
            Min = minV, Max = maxV,
            GetFunc = function()
                local cur = tonumber(Cryonex.Cfg[cfgKey]) or minV
                if cur < minV then cur = minV elseif cur > maxV then cur = maxV end
                return cur
            end,
            SetFunc = function(_, val)
                local n = tonumber(val) or minV
                if n < minV then n = minV elseif n > maxV then n = maxV end
                Cryonex.Cfg[cfgKey] = n
                Cryonex.SaveSettings()
                return true
            end,
        }
        if expandHandle then item.ExpandHandle = expandHandle end
        return item
    end

    local function mkChoice(ui, key, locId, texts, values, getFn, setFn, expandHandle)
        local item = {
            Key = key,
            UI = ui,
            Text = locId,
            SwitcherText = texts,
            SwitcherValue = values,
            GetFunc = getFn,
            SetFunc = function(_, val)
                setFn(val)
                Cryonex.SaveSettings()
                return true
            end,
        }
        if expandHandle then item.ExpandHandle = expandHandle end
        return item
    end

    local function mkNumPreset(key, locId, cfgKey, texts, values, defaultVal)
        return mkChoice(switcherUI, key, locId, texts, values,
            function()
                local cur = tonumber(Cryonex.Cfg[cfgKey]) or defaultVal
                local bestIdx, bestDiff = 1, 999999
                for i, val in ipairs(values) do
                    local d = math.abs(val - cur)
                    if d < bestDiff then bestDiff = d; bestIdx = i end
                end
                return values[bestIdx]
            end,
            function(v)
                Cryonex.Cfg[cfgKey] = tonumber(v) or defaultVal
            end)
    end

    local espStack = {
        mkBool(switcherUI, "Cx_EspMaster",  999010, "esp_master"),
        mkBool(switcherUI, "Cx_EspBox",     999011, "esp_box"),
        mkBool(switcherUI, "Cx_EspSkel",    999053, "esp_skeleton"),
        mkBool(switcherUI, "Cx_EspHealth",  999018, "esp_health"),
        mkBool(switcherUI, "Cx_EspLine",    999019, "esp_line"),
        mkBool(switcherUI, "Cx_EspName",    999012, "esp_name"),
        mkBool(switcherUI, "Cx_EspDist",    999013, "esp_dist"),
        mkBool(switcherUI, "Cx_EspCounter", 999014, "esp_counter"),
        mkBool(switcherUI, "Cx_EspItems",   999050, "esp_items"),
        mkBool(switcherUI, "Cx_EspVeh",     999051, "esp_vehicles"),
        mkBool(switcherUI, "Cx_EspHazards", 999052, "esp_hazards"),
        mkBool(switcherUI, "Cx_WallEx",     999015, "wall_enable"),
        mkChoice(switcherUI, "Cx_WallVisCol", 999016, colorTexts, colorValues,
            function() return Cryonex.Cfg.wall_vis_color or 3 end,
            function(v) Cryonex.Cfg.wall_vis_color = tonumber(v) or 3 end),
        mkChoice(switcherUI, "Cx_WallOccCol", 999017, colorTexts, colorValues,
            function() return Cryonex.Cfg.wall_occ_color or 1 end,
            function(v) Cryonex.Cfg.wall_occ_color = tonumber(v) or 1 end),
    }

    local aimStack = {
        mkBool(switcherUI, "Cx_AimEx",      999020, "aim_enable"),
        mkSlider("Cx_AimSpeed", 999021, "aim_speed", 60, 400),
        mkSlider("Cx_AimFov",   999022, "aim_fov",   40, 320),
        mkBool(switcherUI, "Cx_AimFovCirc", 999029, "aim_fov_circle"),
        mkChoice(switcherUI, "Cx_AimTarget", 999023, boneTexts, boneValues,
            function()
                if Cryonex.Cfg.aim_target == "Body" then return 2 end
                if Cryonex.Cfg.aim_target == "Leg" then return 3 end
                return 1
            end,
            function(v)
                local idx = tonumber(v) or 1
                Cryonex.Cfg.aim_target = (idx == 2 and "Body") or (idx == 3 and "Leg") or "Head"
            end),
        mkBool(switcherUI, "Cx_AimVis",     999024, "aim_vis_check"),
        mkBool(switcherUI, "Cx_AimSmoke",   999025, "aim_smoke_check"),
        mkBool(switcherUI, "Cx_AimKnock",   999026, "aim_ignore_knock"),
        mkBool(switcherUI, "Cx_MagicEx",    999027, "magic_bullet"),
        mkSlider("Cx_MagicScale", 999028, "magic_head_scale", 1, 4),
    }

    local combatStack = {
        mkBool(switcherUI, "Cx_RecoilEx",   999030, "no_recoil"),
        mkSlider("Cx_RecoilPct", 999031, "recoil_pct", 0, 100),
        mkBool(switcherUI, "Cx_PerWpnRec",  999032, "per_weapon_recoil"),
        mkBool(switcherUI, "Cx_Crosshair",  999039, "small_crosshair"),
        mkBool(switcherUI, "Cx_SpeedEx",    999033, "speed_boost"),
        mkSlider("Cx_SpeedPct", 999034, "speed_pct", 100, 260),
        mkBool(switcherUI, "Cx_FastCarEx",  999037, "fast_car"),
        mkSlider("Cx_FastCarSpd", 999038, "fast_car_speed", 100, 220),
        mkBool(switcherUI, "Cx_GlowEx",     999035, "weapon_glow"),
        mkChoice(switcherUI, "Cx_GlowCol",   999036, colorTexts, colorValues,
            function() return Cryonex.Cfg.weapon_glow_color or 3 end,
            function(v) Cryonex.Cfg.weapon_glow_color = tonumber(v) or 3 end),
    }

    local visualStack = {
        mkBool(switcherUI, "Cx_165Fps",     999040, "unlock_165fps"),
        mkBool(switcherUI, "Cx_IpadEx",     999041, "ipad_view"),
        mkSlider("Cx_IpadFov",  999042, "ipad_fov", 80, 125),
        mkBool(switcherUI, "Cx_ScopeEx",    999043, "ipad_scope"),
        mkSlider("Cx_ScopeFov", 999044, "ipad_scope_fov", 30, 120),
        mkBool(switcherUI, "Cx_NoFog",      999045, "remove_fog"),
        mkBool(switcherUI, "Cx_NoGrass",    999046, "remove_grass"),
        mkBool(switcherUI, "Cx_NoTrees",    999047, "remove_trees"),
        mkBool(switcherUI, "Cx_UnlEmotes",  999048, "unlock_emotes"),
    }

    return {
        Key = "ModMenu",
        Text = 999000,
        UIKey = "Setting_Page_Privacy",
        Category = {
            { Key = "Cat_CxESP",    Text = 999001, Stack = espStack },
            { Key = "Cat_CxAim",    Text = 999002, Stack = aimStack },
            { Key = "Cat_CxCombat", Text = 999003, Stack = combatStack },
            { Key = "Cat_CxVisual", Text = 999004, Stack = visualStack },
        },
    }
end

function Cryonex.HookInGameMenu()
    hookLocUtil()

    local pageDef = safeReq("client.logic.NewSetting.SettingPageDefine")
    local catalog = safeReq("client.logic.NewSetting.SettingCatalog")
    local aliasMap = safeReq("client.slua.umg.NewSetting.Item.AliasMap")

    if type(pageDef) == "table" and type(catalog) == "table" and type(aliasMap) == "table" and aliasMap.Switcher then
        pcall(function()
            if not pageDef.ModMenu then
                pageDef.ModMenu = buildModMenuPage(aliasMap)
            end
            local hasModMenu = false
            for _, item in ipairs(catalog) do
                if type(item) == "table" and item.Key == "ModMenu" then
                    hasModMenu = true
                    break
                end
            end
            if not hasModMenu then
                table.insert(catalog, 1, pageDef.ModMenu)
            end
            Cryonex.State.catalogInjected = true
        end)
    end

    if _G.UIManager and type(_G.UIManager.ShowUI) == "function" and not _G.UIManager.__CRYONEX_SHOWUI_HOOKED then
        pcall(function()
            local uiMgr = _G.UIManager
            local origShowUI = uiMgr.ShowUI
            local unpackFn = (table and table.unpack) or unpack
            uiMgr.ShowUI = function(arg1, ...)
                local argc = select("#", ...)
                local args = { ... }
                local isColon = (arg1 == uiMgr and args[1] ~= nil and type(args[1]) ~= "number")
                local panel = isColon and args[1] or arg1
                local listIdx = isColon and 2 or 1
                if panel and panel.keyName then
                    local lowerKey = string.lower(tostring(panel.keyName))
                    if string.find(lowerKey, "setting_main") and not string.find(lowerKey, "custom") then
                        local cfgList = args[listIdx]
                        if type(cfgList) == "table" and type(cfgList[1]) == "table" and cfgList[1].Key then
                            local found = false
                            for _, item in ipairs(cfgList) do
                                if type(item) == "table" and item.Key == "ModMenu" then
                                    found = true
                                    break
                                end
                            end
                            local pd = safeReq("client.logic.NewSetting.SettingPageDefine")
                            if not found and pd and pd.ModMenu then
                                table.insert(cfgList, 1, pd.ModMenu)
                            end
                        end
                    end
                end
                return origShowUI(arg1, unpackFn(args, 1, argc))
            end
            uiMgr.__CRYONEX_SHOWUI_HOOKED = true
            Cryonex.State.uiManagerHooked = true
        end)
    end

    if Cryonex.State.locHooked and Cryonex.State.catalogInjected and Cryonex.State.uiManagerHooked then
        Cryonex.State.menuHooked = true
    end
end

-- --- One-Time Consumed Launch Lease Verifier (HMAC-SHA256 + UID + Package + TTL) ---
local LEASE_K_MASKED = {
    0x5E, 0x5A, 0xBB, 0x96, 0x1A, 0x25, 0xC6, 0xCA,
    0x63, 0x87, 0x96, 0x94, 0x5B, 0x5D, 0xD6, 0xCC,
    0xB0, 0x64, 0x8F, 0xF7, 0xA8, 0x09, 0x47, 0x21,
    0x69, 0x5D, 0x93, 0x5D, 0x30, 0xF1, 0x84, 0xD7,
}

local SHA256_K = {
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
}

local function rrot32(x, n)
    return ((x >> n) | (x << (32 - n))) & 0xFFFFFFFF
end

local function sha256Raw(msg)
    local h0, h1, h2, h3 = 0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a
    local h4, h5, h6, h7 = 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19
    local len = #msg
    local bitLen = len * 8
    local padLen = (56 - ((len + 1) % 64)) % 64
    local padded = msg .. "\x80" .. string.rep("\0", padLen)
        .. string.char(
            (bitLen >> 56) & 0xFF, (bitLen >> 48) & 0xFF, (bitLen >> 40) & 0xFF, (bitLen >> 32) & 0xFF,
            (bitLen >> 24) & 0xFF, (bitLen >> 16) & 0xFF, (bitLen >> 8) & 0xFF, bitLen & 0xFF
        )
    local w = {}
    for blk = 1, #padded, 64 do
        for i = 0, 15 do
            local p = blk + i * 4
            local b1, b2, b3, b4 = padded:byte(p, p + 3)
            w[i + 1] = ((b1 << 24) | (b2 << 16) | (b3 << 8) | b4) & 0xFFFFFFFF
        end
        for i = 17, 64 do
            local x = w[i - 15]
            local s0 = rrot32(x, 7) ~ rrot32(x, 18) ~ (x >> 3)
            local y = w[i - 2]
            local s1 = rrot32(y, 17) ~ rrot32(y, 19) ~ (y >> 10)
            w[i] = (w[i - 16] + s0 + w[i - 7] + s1) & 0xFFFFFFFF
        end
        local a, b, c, d, e, f, g, h = h0, h1, h2, h3, h4, h5, h6, h7
        for i = 1, 64 do
            local S1 = rrot32(e, 6) ~ rrot32(e, 11) ~ rrot32(e, 25)
            local ch = (e & f) ~ ((~e & 0xFFFFFFFF) & g)
            local t1 = (h + S1 + ch + SHA256_K[i] + w[i]) & 0xFFFFFFFF
            local S0 = rrot32(a, 2) ~ rrot32(a, 13) ~ rrot32(a, 22)
            local maj = (a & b) ~ (a & c) ~ (b & c)
            local t2 = (S0 + maj) & 0xFFFFFFFF
            h = g; g = f; f = e; e = (d + t1) & 0xFFFFFFFF
            d = c; c = b; b = a; a = (t1 + t2) & 0xFFFFFFFF
        end
        h0 = (h0 + a) & 0xFFFFFFFF; h1 = (h1 + b) & 0xFFFFFFFF
        h2 = (h2 + c) & 0xFFFFFFFF; h3 = (h3 + d) & 0xFFFFFFFF
        h4 = (h4 + e) & 0xFFFFFFFF; h5 = (h5 + f) & 0xFFFFFFFF
        h6 = (h6 + g) & 0xFFFFFFFF; h7 = (h7 + h) & 0xFFFFFFFF
    end
    local hs = { h0, h1, h2, h3, h4, h5, h6, h7 }
    local out = {}
    for i = 1, 8 do
        local v = hs[i]
        out[#out + 1] = string.char((v >> 24) & 0xFF, (v >> 16) & 0xFF, (v >> 8) & 0xFF, v & 0xFF)
    end
    return table.concat(out)
end

local function hmacSha256Hex(key, msg)
    if #key > 64 then key = sha256Raw(key) end
    if #key < 64 then key = key .. string.rep("\0", 64 - #key) end
    local iPad, oPad = {}, {}
    for i = 1, 64 do
        local kb = key:byte(i)
        iPad[i] = string.char(kb ~ 0x36)
        oPad[i] = string.char(kb ~ 0x5C)
    end
    local inner = sha256Raw(table.concat(iPad) .. msg)
    local mac = sha256Raw(table.concat(oPad) .. inner)
    local hex = {}
    for i = 1, #mac do
        hex[i] = string.format("%02x", mac:byte(i))
    end
    return table.concat(hex)
end

local function ctEqual(a, b)
    if type(a) ~= "string" or type(b) ~= "string" or #a ~= #b then return false end
    local diff = 0
    for i = 1, #a do
        diff = diff | (a:byte(i) ~ b:byte(i))
    end
    return diff == 0
end

local function detectProcessUid()
    local uid = 0
    pcall(function()
        local f = io.open("/proc/self/status", "r")
        if f then
            local content = f:read("*a")
            f:close()
            if type(content) == "string" then
                local u = content:match("Uid:%s*(%d+)")
                if u then uid = tonumber(u) or 0 end
            end
        end
    end)
    return uid
end

local function verifyAndConsumeLaunchLease()
    local dir = detectCfgDir()
    if not dir then return false, "no_dir" end
    local leasePath = dir .. "cryonex_lease.dat"
    local f = io.open(leasePath, "rb")
    if not f then return false, "no_lease" end
    local raw = f:read(512)
    f:close()

    -- Immediately consume one-time launch token so reopening PUBG directly or copying files fails
    pcall(function()
        local wf = io.open(leasePath, "wb")
        if wf then wf:write(""); wf:close() end
    end)
    pcall(os.remove, leasePath)

    if type(raw) ~= "string" then return false, "empty" end
    raw = raw:gsub("%s+", "")
    local ver, lPkg, lUidStr, lExpStr, lNonce, lSig =
        raw:match("^(cxl1)|([^|]+)|(%d+)|(%d+)|([%x]+)|([%x]+)$")
    if not ver or not lSig or #lSig ~= 64 then return false, "fmt" end

    local myPkg = detectActivePkg()
    if myPkg and myPkg ~= "" and lPkg ~= myPkg then
        return false, "pkg"
    end

    local lUid = tonumber(lUidStr) or 0
    local myUid = detectProcessUid()
    if myUid > 0 and lUid > 0 and myUid ~= lUid then
        return false, "uid"
    end

    local now = (os and os.time) and os.time() or 0
    local lExp = tonumber(lExpStr) or 0
    if now <= 0 or lExp < (now - 30) or (lExp - now) > 900 then
        return false, "exp"
    end

    local kBytes = {}
    for i = 1, #LEASE_K_MASKED do
        kBytes[i] = string.char(LEASE_K_MASKED[i] ~ 0x6D)
    end
    local payload = ver .. "|" .. lPkg .. "|" .. lUidStr .. "|" .. lExpStr .. "|" .. lNonce
    local calcSig = hmacSha256Hex(table.concat(kBytes), payload)
    if not ctEqual(calcSig, lSig:lower()) then
        return false, "sig"
    end
    return true, "ok"
end

function Cryonex.Start()
    if Cryonex.State.initialized then return end
    local leaseOk, leaseReason = verifyAndConsumeLaunchLease()
    if not leaseOk then
        writeDiagStatus("lease_denied:" .. tostring(leaseReason))
        _G.__CRYONEX_LUA_ACTIVE = nil
        _G.CryonexLua = nil
        return
    end
    Cryonex.State.initialized = true
    Cryonex.LoadSettings(true)
    Cryonex.InstallSecurityGuards()
    Cryonex.ApplyOutfitUnlocker()
    Cryonex.HookInGameMenu()

    local ticker = safeReq("common.time_ticker")
    local loopOk = false
    if ticker and ticker.AddTimerLoop then
        local ok1 = pcall(ticker.AddTimerLoop, 0, function()
            if not Cryonex.State.menuHooked then
                pcall(Cryonex.HookInGameMenu)
            end
        end, -1, 0.5)
        local ok2 = pcall(ticker.AddTimerLoop, 0, function()
            local ok, err = pcall(tickMainLoop)
            if not ok and err then
                Cryonex.State.lastErr = tostring(err)
                writeDiagStatus("tick_err: " .. tostring(err))
            end
        end, -1, 0.033)
        loopOk = (ok1 and ok2)
    end

    writeDiagStatus("started loc=" .. tostring(Cryonex.State.locHooked)
        .. " cat=" .. tostring(Cryonex.State.catalogInjected)
        .. " ui=" .. tostring(Cryonex.State.uiManagerHooked)
        .. " loop=" .. tostring(loopOk))
end

Cryonex.Start()
return Cryonex
