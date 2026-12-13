#!/usr/bin/env python3
"""
CryonexApp/tools/build_cryonex_pak.py
Assembles Cryonex's clean PUBG Mobile v4.7.0 `1.lua` (preserving stock BRPlayerCharacterBase
methods & DeclareFeature registration while removing GODXOP's obfuscated bloat, license lock,
and Victory Telegram screenshot exfiltration) and packages the Pak+Lua deployment assets into
CryonexApp/app/src/main/assets/pak_mode/.
"""

from __future__ import annotations

import argparse
import os
import re
import shutil
import struct
import sys
import zipfile

K32 = [
    0x11, 0x21, 0x36, 0x47, 0x46, 0x57, 0xA7, 0x8D,
    0x9D, 0x84, 0x90, 0xD8, 0xAB, 0x00, 0x8C, 0x35,
    0x26, 0x1A, 0xF7, 0xE4, 0x58, 0x05, 0xB8, 0xB3,
    0x15, 0x07, 0xD0, 0x2C, 0x1E, 0x8F, 0xF6, 0xC8,
]

# Standard Lua 5.3 opcodes -> PUBG Mobile v4.7.0 opcode permutation
# Standard 0..12  -> pubg 17..29 (+17)
# Standard 13..29 -> pubg 0..16  (-13)
# Standard 30..46 -> identity
def std2pubg(op: int) -> int:
    if op <= 12:
        return op + 17
    if op <= 29:
        return op - 13
    return op

OP_MOVE = 0
OP_LOADK = 1
OP_GETTABUP = 6
OP_GETTABLE = 7
OP_SETTABLE = 10
OP_NEWTABLE = 11
OP_CALL = 36

def enc_abc(std_op: int, a: int, b: int, c: int) -> int:
    op = std2pubg(std_op) & 0x3F
    return op | ((a & 0xFF) << 6) | ((c & 0x1FF) << 14) | ((b & 0x1FF) << 23)

def enc_abx(std_op: int, a: int, bx: int) -> int:
    op = std2pubg(std_op) & 0x3F
    return op | ((a & 0xFF) << 6) | ((bx & 0x3FFFF) << 14)

def xor_k32(raw: bytes) -> bytes:
    return bytes(raw[i] ^ K32[i % 32] for i in range(len(raw)))

def read_int(b: bytes, p: int) -> tuple[int, int]:
    return struct.unpack_from("<i", b, p)[0], p + 4

def read_str(b: bytes, p: int) -> tuple[bytes, int]:
    sz = b[p]
    p += 1
    if sz == 0xFF:
        sz = struct.unpack_from("<I", b, p)[0]
        p += 4
    if sz == 0:
        return b"", p
    return b[p : p + sz - 1], p + sz - 1

def write_str(s: bytes) -> bytes:
    if not s:
        return b"\x00"
    sz = len(s) + 1
    if sz < 0xFF:
        return bytes([sz]) + s
    return b"\xff" + struct.pack("<I", sz) + s

def parse_proto(b: bytes, pos: int) -> tuple[dict, int]:
    start = pos
    source, pos = read_str(b, pos)
    linedefined, pos = read_int(b, pos)
    lastlinedefined, pos = read_int(b, pos)
    numparams, is_vararg, maxstacksize = b[pos], b[pos + 1], b[pos + 2]
    pos += 3

    sizecode, pos = read_int(b, pos)
    code = list(struct.unpack_from(f"<{sizecode}I", b, pos))
    pos += sizecode * 4

    sizek, pos = read_int(b, pos)
    consts = []
    for _ in range(sizek):
        t = b[pos]
        pos += 1
        if t == 0:
            consts.append(("nil", None))
        elif t == 1:
            v = b[pos]
            pos += 1
            consts.append(("bool", bool(v)))
        elif t == 3:
            v = struct.unpack_from("<d", b, pos)[0]
            pos += 8
            consts.append(("flt", v))
        elif t == 19:
            v = struct.unpack_from("<q", b, pos)[0]
            pos += 8
            consts.append(("int", v))
        elif t in (4, 20):
            s, pos = read_str(b, pos)
            consts.append(("str" if t == 4 else "lngstr", s))
        else:
            raise ValueError(f"Unsupported constant tag {t} at 0x{pos:x}")

    sizeupval, pos = read_int(b, pos)
    upvals = [(b[pos + 2 * i], b[pos + 2 * i + 1]) for i in range(sizeupval)]
    pos += sizeupval * 2

    sizep, pos = read_int(b, pos)
    protos = []
    for _ in range(sizep):
        child, pos = parse_proto(b, pos)
        protos.append(child)

    sizeline, pos = read_int(b, pos)
    lineinfo = list(struct.unpack_from(f"<{sizeline}i", b, pos))
    pos += sizeline * 4

    sizeloc, pos = read_int(b, pos)
    locvars = []
    for _ in range(sizeloc):
        vn, pos = read_str(b, pos)
        sp, ep = struct.unpack_from("<ii", b, pos)
        pos += 8
        locvars.append((vn, sp, ep))

    sizeupname, pos = read_int(b, pos)
    upvalnames = []
    for _ in range(sizeupname):
        un, pos = read_str(b, pos)
        upvalnames.append(un)

    extra_zero, pos = read_int(b, pos)

    return {
        "raw": b[start:pos],
        "source": source,
        "linedefined": linedefined,
        "lastlinedefined": lastlinedefined,
        "numparams": numparams,
        "is_vararg": is_vararg,
        "maxstacksize": maxstacksize,
        "code": code,
        "consts": consts,
        "upvals": upvals,
        "protos": protos,
        "lineinfo": lineinfo,
        "locvars": locvars,
        "upvalnames": upvalnames,
        "extra": extra_zero,
    }, pos

def serialize_proto(p: dict) -> bytes:
    out = bytearray()
    out += write_str(p["source"])
    out += struct.pack("<iiBBB", p["linedefined"], p["lastlinedefined"], p["numparams"], p["is_vararg"], p["maxstacksize"])
    out += struct.pack("<i", len(p["code"]))
    if p["code"]:
        out += struct.pack(f"<{len(p['code'])}I", *p["code"])
    out += struct.pack("<i", len(p["consts"]))
    for t, v in p["consts"]:
        if t == "nil":
            out.append(0)
        elif t == "bool":
            out.append(1)
            out.append(1 if v else 0)
        elif t == "flt":
            out.append(3)
            out += struct.pack("<d", v)
        elif t == "int":
            out.append(19)
            out += struct.pack("<q", v)
        elif t in ("str", "lngstr"):
            tag = 4 if len(v) <= 40 else 20
            out.append(tag)
            out += write_str(v)
        else:
            raise ValueError(f"Unknown const type {t}")
    out += struct.pack("<i", len(p["upvals"]))
    for instack, idx in p["upvals"]:
        out += bytes([instack, idx])
    out += struct.pack("<i", len(p["protos"]))
    for child in p["protos"]:
        # Re-emit verbatim raw slice when unmodified so child protos stay exact
        out += child["raw"] if "raw" in child else serialize_proto(child)
    out += struct.pack("<i", len(p["lineinfo"]))
    if p["lineinfo"]:
        out += struct.pack(f"<{len(p['lineinfo'])}i", *p["lineinfo"])
    out += struct.pack("<i", len(p["locvars"]))
    for vn, sp, ep in p["locvars"]:
        out += write_str(vn)
        out += struct.pack("<ii", sp, ep)
    out += struct.pack("<i", len(p["upvalnames"]))
    for un in p["upvalnames"]:
        out += write_str(un)
    out += struct.pack("<i", p["extra"])
    return bytes(out)

def build_pak_zip(pak_mode_dir: str, zip_path: str) -> None:
    """Packages Cryonex Pak+Lua assets into a standalone zip extracting to `files/UE4Game/...`."""
    prefix = "files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks"
    entries = [
        ("res_pufferpatch_jshF9Ad02_4.7.0.21799.pak", f"{prefix}/res_pufferpatch_jshF9Ad02_4.7.0.21799.pak"),
        ("1.lua", f"{prefix}/puffer_temp/1.lua"),
        ("cryonex_core.lua", f"{prefix}/puffer_temp/cryonex_core.lua"),
    ]
    for src_name, _ in entries:
        src_file = os.path.join(pak_mode_dir, src_name)
        if not os.path.isfile(src_file):
            raise FileNotFoundError(f"Missing pak_mode asset: {src_file}")

    zip_dir = os.path.dirname(os.path.abspath(zip_path))
    if zip_dir:
        os.makedirs(zip_dir, exist_ok=True)

    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        for src_name, arc_path in entries:
            zf.write(os.path.join(pak_mode_dir, src_name), arcname=arc_path)

    print(f"[OK] Packaged standalone {zip_path} ({os.path.getsize(zip_path):,} bytes)")
    with zipfile.ZipFile(zip_path, "r") as zf:
        for info in zf.infolist():
            print(f"     zip entry        : {info.filename} ({info.file_size:,} bytes)")


# --- Lua 5.3 Source Obfuscator for puffer_temp/cryonex_core.lua ---
_LUA_KEYWORDS = frozenset({
    "and", "break", "do", "else", "elseif", "end", "false", "for",
    "function", "goto", "if", "in", "local", "nil", "not", "or",
    "repeat", "return", "then", "true", "until", "while",
})

_PRIVATE_RENAME_IDENTS = [
    "Cryonex", "CRYONEX_LOC_STRINGS", "BLOCKED_HTTP_DOMAINS",
    "SECURITY_SS_MODS", "SUBSYSTEM_SHORT_NAMES", "NOOP_FALSE_METHODS",
    "NOOP_TRUE_METHODS", "InstallSecurityGuards", "UninstallSecurityGuards",
    "ApplyOutfitUnlocker", "HookInGameMenu", "LoadSettings", "SaveSettings",
    "applyWallToMesh", "applyWallToActor", "applyMagicToActor",
    "tickWeaponAndMovement", "tickGraphicsAndFov", "tickMainLoop",
    "verifyAndConsumeLaunchLease", "detectActivePkg", "detectCfgDir",
    "writeDiagStatus", "applyConfigLine", "isBlockedHttpUrl",
    "makeInertHttpRequest", "isDumpSaveBlocked", "recordAndPatch",
    "stubTableMethods", "buildModMenuPage", "hookLocUtil",
    "getWeaponRecoilFactor", "RECOIL_FIELDS", "isMagicBone", "rayIntersectsSmoke",
    "hookRenderTarget", "hookMeshMetatable",
    "PAK_BASES", "MAGIC_BONES", "LEASE_K_MASKED", "SHA256_K",
]

_SIMPLE_ESCAPES = {
    "a": 7, "b": 8, "f": 12, "n": 10, "r": 13, "t": 9, "v": 11,
    "\\": 92, '"': 34, "'": 39, "\n": 10,
}


def _unescape_lua_quoted(raw_inner: str) -> bytes:
    out = bytearray()
    i = 0
    n = len(raw_inner)
    while i < n:
        ch = raw_inner[i]
        if ch != "\\":
            out.extend(ch.encode("utf-8"))
            i += 1
            continue
        i += 1
        if i >= n:
            break
        esc = raw_inner[i]
        if esc == "\r":
            i += 1
            if i < n and raw_inner[i] == "\n":
                i += 1
            out.append(10)
        elif esc in _SIMPLE_ESCAPES:
            out.append(_SIMPLE_ESCAPES[esc])
            i += 1
        elif esc == "z":
            i += 1
            while i < n and raw_inner[i] in " \t\r\n\f\v":
                i += 1
        elif esc == "x" and i + 2 < n:
            out.append(int(raw_inner[i + 1 : i + 3], 16))
            i += 3
        elif esc == "u" and i + 1 < n and raw_inner[i + 1] == "{":
            end = raw_inner.find("}", i + 2)
            cp = int(raw_inner[i + 2 : end], 16)
            out.extend(chr(cp).encode("utf-8"))
            i = end + 1
        elif esc.isdigit():
            j = i
            while j < n and j < i + 3 and raw_inner[j].isdigit():
                j += 1
            out.append(int(raw_inner[i:j]) & 0xFF)
            i = j
        else:
            out.extend(esc.encode("utf-8"))
            i += 1
    return bytes(out)


def _match_long_bracket(src: str, pos: int) -> tuple[int, int] | None:
    if pos >= len(src) or src[pos] != "[":
        return None
    j = pos + 1
    while j < len(src) and src[j] == "=":
        j += 1
    if j < len(src) and src[j] == "[":
        return (j - pos - 1, j + 1)
    return None


_NUM_RE = re.compile(
    r"(?:0[xX][0-9a-fA-F]+(?:\.[0-9a-fA-F]+)?(?:[pP][+-]?[0-9]+)?|(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?)"
)


def _lex_lua(src: str) -> list[tuple[str, object]]:
    tokens: list[tuple[str, object]] = []
    i = 0
    n = len(src)
    multi_ops = ("...", "..", "==", "~=", "<=", ">=", "::", "//", "<<", ">>")
    while i < n:
        ch = src[i]
        if ch in " \t\r\n\f\v":
            j = i + 1
            while j < n and src[j] in " \t\r\n\f\v":
                j += 1
            tokens.append(("WS", src[i:j]))
            i = j
            continue
        if ch == "-" and i + 1 < n and src[i + 1] == "-":
            lb = _match_long_bracket(src, i + 2)
            if lb is not None:
                eqs, start = lb
                closer = "]" + ("=" * eqs) + "]"
                end = src.find(closer, start)
                if end == -1:
                    raise ValueError(f"Unterminated block comment at {i}")
                i = end + len(closer)
            else:
                end = src.find("\n", i + 2)
                i = n if end == -1 else end + 1
            tokens.append(("WS", "\n"))
            continue
        if ch == "[":
            lb = _match_long_bracket(src, i)
            if lb is not None:
                eqs, start = lb
                closer = "]" + ("=" * eqs) + "]"
                end = src.find(closer, start)
                if end == -1:
                    raise ValueError(f"Unterminated long string at {i}")
                body = src[start:end]
                if body.startswith("\r\n"):
                    body = body[2:]
                elif body.startswith("\n"):
                    body = body[1:]
                tokens.append(("STRING", body.encode("utf-8")))
                i = end + len(closer)
                continue
        if ch in ('"', "'"):
            q = ch
            j = i + 1
            while j < n:
                c = src[j]
                if c == "\\":
                    j += 2
                elif c == q:
                    break
                else:
                    j += 1
            if j >= n:
                raise ValueError(f"Unterminated string literal at {i}")
            tokens.append(("STRING", _unescape_lua_quoted(src[i + 1 : j])))
            i = j + 1
            continue
        if ch.isdigit() or (ch == "." and i + 1 < n and src[i + 1].isdigit()):
            m = _NUM_RE.match(src, i)
            num_txt = m.group(0)
            tokens.append(("NUMBER", num_txt))
            i += len(num_txt)
            continue
        if ch.isalpha() or ch == "_":
            j = i + 1
            while j < n and (src[j].isalnum() or src[j] == "_"):
                j += 1
            ident = src[i:j]
            kind = "KW" if ident in _LUA_KEYWORDS else "IDENT"
            tokens.append((kind, ident))
            i = j
            continue
        matched_op = None
        for op in multi_ops:
            if src.startswith(op, i):
                matched_op = op
                break
        if matched_op:
            tokens.append(("OP", matched_op))
            i += len(matched_op)
        else:
            tokens.append(("OP", ch))
            i += 1
    return tokens


def _encode_str_words(raw: bytes) -> list[int]:
    enc = bytes(raw[p] ^ K32[p % 32] ^ ((p * 31 + 7) & 0xFF) for p in range(len(raw)))
    words = []
    for p in range(0, len(enc), 3):
        b0 = enc[p]
        b1 = enc[p + 1] if p + 1 < len(enc) else 0
        b2 = enc[p + 2] if p + 2 < len(enc) else 0
        words.append(b0 | (b1 << 8) | (b2 << 16))
    return words


def _decode_str_words(n: int, words: list[int]) -> bytes:
    out = bytearray()
    p = 0
    for w in words:
        for b in range(3):
            if p >= n:
                break
            x = ((w >> (b * 8)) & 0xFF) ^ K32[p % 32] ^ ((p * 31 + 7) & 0xFF)
            out.append(x)
            p += 1
    return bytes(out)


def obfuscate_lua_core(src: str) -> str:
    """Strips comments, encodes all string literals & Cryonex keys/symbols for dofile()."""
    tokens = [t for t in _lex_lua(src) if t[0] != "WS"]

    cfg_keys = set(re.findall(r"Cryonex\.Cfg\.([A-Za-z0-9_]+)", src))
    state_keys = set(re.findall(r"Cryonex\.State\.([A-Za-z0-9_]+)", src))
    table_ctor_keys = cfg_keys | state_keys | {"Cfg", "State", "Version"}
    field_to_str_keys = table_ctor_keys | {
        "CryonexLua", "__CRYONEX_LUA_ACTIVE", "__CRYONEX_FPS_HOOKED",
        "__CRYONEX_HOOKED", "__CRYONEX_LOC_HOOKED", "__CRYONEX_SHOWUI_HOOKED",
        "__recoilInfoScale",
        "VerifyMaterial", "GetDisableDepthTest", "GetBlendMode",
        "GetRenderCustomDepth", "IsRenderedOnCustomDepth",
        "GetCustomDepthStencilValue", "GetCustomDepthStencilWriteMask",
        "SaveStringToFile", "FHttpModule", "FFileHelper", "HttpRequest",
        "GameSafeCallbacks", "GameplayCallbacks", "EventSystem", "slua",
        "CreateRequest", "postEvent", "SetRenderCustomDepth",
        "SetCustomDepthStencilValue",
    }

    rename_map = {name: f"_x{idx:02d}" for idx, name in enumerate(_PRIVATE_RENAME_IDENTS, 1)}

    str_pool: list[bytes] = []
    str_idx_map: dict[bytes, int] = {}

    def intern_str(b: bytes) -> int:
        idx = str_idx_map.get(b)
        if idx is None:
            idx = len(str_pool) + 1
            str_pool.append(b)
            str_idx_map[b] = idx
        return idx

    # Rewrite tokens:
    # 1) .<field_to_str_key> -> [ _S[idx] ]
    # 2) table ctor { <table_ctor_key> = ... } -> { [ _S[idx] ] = ... }
    # 3) STRING -> _S[idx] (wrapped in parens if preceded by IDENT / ) / ])
    # 4) private identifiers -> _xNN
    out_toks: list[tuple[str, str]] = []
    bracket_stack: list[str] = []
    i = 0
    nt = len(tokens)
    while i < nt:
        kind, val = tokens[i]
        prev_kind, prev_val = out_toks[-1] if out_toks else ("", "")

        if kind == "OP" and val in ("{", "(", "["):
            bracket_stack.append(str(val))
            out_toks.append((kind, str(val)))
            i += 1
            continue
        if kind == "OP" and val in ("}", ")", "]"):
            if bracket_stack:
                bracket_stack.pop()
            out_toks.append((kind, str(val)))
            i += 1
            continue

        # .field -> [_S[idx]]
        if (
            kind == "OP"
            and val == "."
            and i + 1 < nt
            and tokens[i + 1][0] == "IDENT"
            and tokens[i + 1][1] in field_to_str_keys
        ):
            sidx = intern_str(str(tokens[i + 1][1]).encode("utf-8"))
            out_toks.extend([("OP", "["), ("IDENT", "_S"), ("OP", "["), ("NUMBER", str(sidx)), ("OP", "]"), ("OP", "]")])
            i += 2
            continue

        # { key = ... , key = ... } inside table constructor only
        if (
            kind == "IDENT"
            and val in table_ctor_keys
            and bracket_stack
            and bracket_stack[-1] == "{"
            and prev_kind == "OP"
            and prev_val in ("{", ",")
            and i + 1 < nt
            and tokens[i + 1] == ("OP", "=")
        ):
            sidx = intern_str(str(val).encode("utf-8"))
            out_toks.extend([("OP", "["), ("IDENT", "_S"), ("OP", "["), ("NUMBER", str(sidx)), ("OP", "]"), ("OP", "]")])
            i += 1
            continue

        if kind == "STRING":
            sidx = intern_str(val)  # type: ignore[arg-type]
            need_parens = (prev_kind == "IDENT") or (prev_kind == "OP" and prev_val in (")", "]"))
            if need_parens:
                out_toks.append(("OP", "("))
            out_toks.extend([("IDENT", "_S"), ("OP", "["), ("NUMBER", str(sidx)), ("OP", "]")])
            if need_parens:
                out_toks.append(("OP", ")"))
            i += 1
            continue

        if kind == "IDENT" and val in rename_map:
            out_toks.append(("IDENT", rename_map[str(val)]))
            i += 1
            continue

        out_toks.append((kind, str(val)))
        i += 1

    # Reconstruct minimal valid Lua 5.3 source from tokens
    body_parts: list[str] = []
    word_kinds = {"IDENT", "KW", "NUMBER"}
    for idx, (tk, tv) in enumerate(out_toks):
        if idx > 0:
            pk, pv = out_toks[idx - 1]
            if tk in word_kinds and pk in word_kinds:
                body_parts.append(" ")
            elif tk == "OP" and tv == "(" and pk == "KW":
                body_parts.append(" ")
            elif tk == "OP" and tv == "-" and pk == "OP" and pv == "-":
                body_parts.append(" ")
            elif tk == "OP" and tv.startswith(".") and pk == "NUMBER":
                body_parts.append(" ")
            elif tk == "OP" and tv in ("[", "=") and pk == "OP" and pv == "[":
                body_parts.append(" ")
            elif tk == "OP" and tv in ("=", "<", ">", "/", ":") and pk == "OP" and pv in ("=", "<", ">", "~", "/", ":"):
                body_parts.append(" ")
        body_parts.append(tv)

    # Emit compact pure-Lua 5.3 decoder header + encrypted string table
    k_lit = ",".join(str(x) for x in K32)
    header_lines = [
        f"local _k={{{k_lit}}}",
        "local _c,_t=string.char,table.concat",
        "local function _d(n,a)",
        "local o,p={},0",
        "for j=1,#a do",
        "local w=a[j]",
        "for b=0,2 do",
        "if p>=n then break end",
        "local x=((w>>(b*8))&255)~_k[(p%32)+1]~((p*31+7)&255)",
        "p=p+1",
        "o[p]=_c(x)",
        "end",
        "end",
        "return _t(o)",
        "end",
        "local _S={}",
    ]
    for sidx, raw_b in enumerate(str_pool, 1):
        words = _encode_str_words(raw_b)
        assert _decode_str_words(len(raw_b), words) == raw_b
        w_lit = ",".join(str(w) for w in words)
        header_lines.append(f"_S[{sidx}]=_d({len(raw_b)},{{{w_lit}}})")

    result = "\n".join(header_lines) + "\n" + "".join(body_parts) + "\n"

    # Verify zero leaked sensitive plaintext words remain on disk
    forbidden = (
        "cryonex", "aimbot", "wallhack", "magicbullet", "norecoil", "tsssdk",
        "anticheatexpert", "clientwallhackdetectionsubsystem", "verifymaterial",
        "disablepaksignaturecheck", "puffer_temp", "installsecurityguards",
    )
    low_res = result.lower()
    for word in forbidden:
        if word in low_res:
            raise AssertionError(f"Obfuscation leak: '{word}' found in generated cryonex_core.lua")

    return result

def main() -> int:
    parser = argparse.ArgumentParser(description="Build Cryonex Pak+Lua assets and standalone pak.zip.")
    parser.add_argument("--zip", default=None, help="Output path for standalone pak.zip (default: CryonexApp/pak.zip)")
    parser.add_argument("--zip-only", action="store_true", help="Package pak.zip directly from existing app/src/main/assets/pak_mode/")
    args = parser.parse_args()

    repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    cryo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
    out_dir = os.path.join(cryo_root, "app", "src", "main", "assets", "pak_mode")
    zip_out = os.path.abspath(args.zip) if args.zip else os.path.join(cryo_root, "pak.zip")

    if args.zip_only:
        build_pak_zip(out_dir, zip_out)
        return 0

    tpl_lua = os.path.join(
        repo_root,
        "PUBGHELP", "GODXOP", "files", "UE4Game", "ShadowTrackerExtra",
        "ShadowTrackerExtra", "Saved", "Paks", "puffer_temp", "1.lua",
    )
    tpl_pak = os.path.join(
        repo_root,
        "PUBGHELP", "GODXOP", "files", "UE4Game", "ShadowTrackerExtra",
        "ShadowTrackerExtra", "Saved", "Paks", "res_pufferpatch_jshF9Ad02_4.7.0.21799.pak",
    )
    core_lua_path = os.path.join(os.path.dirname(__file__), "cryonex_lua_core.lua")
    os.makedirs(out_dir, exist_ok=True)

    for p in (tpl_lua, tpl_pak, core_lua_path):
        if not os.path.isfile(p):
            print(f"[ERROR] Missing required input: {p}", file=sys.stderr)
            return 1

    raw_lua = open(tpl_lua, "rb").read()
    header = raw_lua[:34]
    root, endpos = parse_proto(raw_lua, 34)
    trailing = raw_lua[endpos:]

    core_src = open(core_lua_path, "rb").read()

    # Keep only stock dec_ints (ch[0]) + stock BRPlayerCharacterBase methods (ch[10..47])
    root["protos"] = root["protos"][:48]

    def add_k_str(plain: bytes) -> int:
        idx = len(root["consts"])
        enc = xor_k32(plain)
        root["consts"].append(("str" if len(enc) <= 40 else "lngstr", enc))
        return idx

    k_pcall = add_k_str(b"pcall")
    k_dofile = add_k_str(b"dofile")

    # Multi-version PUBG Mobile package list (Global, Flash, KR, BGMI, VN, TW + relative fallback).
    # Tencent slua blocks/fails `load(source)` at runtime, whereas `pcall(dofile, path)` executes
    # `puffer_temp/cryonex_core.lua` natively across all 6 variants (`_G.__CRYONEX_LUA_ACTIVE` guards re-entry).
    core_paths = [
        f"/storage/emulated/0/Android/data/{pkg}/files/UE4Game/ShadowTrackerExtra/ShadowTrackerExtra/Saved/Paks/puffer_temp/cryonex_core.lua".encode("utf-8")
        for pkg in (
            "com.tencent.ig",
            "com.tencent.igfit",
            "com.pubg.krmobile",
            "com.pubg.imobile",
            "com.vng.pubgmobile",
            "com.rekoo.pubgm",
        )
    ] + [b"Saved/Paks/puffer_temp/cryonex_core.lua"]

    loader_insts = []
    for path_bytes in core_paths:
        k_path = add_k_str(path_bytes)
        loader_insts.extend([
            enc_abx(OP_LOADK, 43, k_pcall),
            enc_abc(OP_GETTABUP, 43, 0, 43),      # R(43) = _ENV["pcall"]
            enc_abx(OP_LOADK, 44, k_dofile),
            enc_abc(OP_GETTABUP, 44, 0, 44),      # R(44) = _ENV["dofile"]
            enc_abx(OP_LOADK, 45, k_path),        # R(45) = cryonex_core.lua path
            enc_abc(OP_CALL, 43, 3, 1),           # pcall(dofile, path)
        ])
    loader_insts.append(enc_abc(OP_MOVE, 45, 2, 0))  # R(45) = BRPlayerCharacterBase table

    root["code"] = root["code"][:357] + loader_insts + root["code"][15219:]
    root["lineinfo"] = []
    root["locvars"] = []
    root["maxstacksize"] = max(root["maxstacksize"], 220)

    out_bytes = header + serialize_proto(root) + trailing
    out_lua_path = os.path.join(out_dir, "1.lua")
    with open(out_lua_path, "wb") as f:
        f.write(out_bytes)

    # Verify round-trip parse of generated 1.lua
    verify_root, verify_end = parse_proto(out_bytes, 34)
    assert len(verify_root["protos"]) == 48
    assert verify_end + len(trailing) == len(out_bytes)

    out_core_path = os.path.join(out_dir, "cryonex_core.lua")
    obf_core = obfuscate_lua_core(core_src.decode("utf-8"))
    with open(out_core_path, "w", encoding="utf-8", newline="\n") as f:
        f.write(obf_core)

    out_pak_path = os.path.join(out_dir, "res_pufferpatch_jshF9Ad02_4.7.0.21799.pak")
    shutil.copyfile(tpl_pak, out_pak_path)
    legacy_pak = os.path.join(out_dir, "res_pufferpatch_cryonex_4.7.0.21799.pak")
    if os.path.isfile(legacy_pak):
        os.remove(legacy_pak)

    print(f"[OK] Built Cryonex pak_mode assets in {out_dir}")
    print(f"     1.lua            : {len(out_bytes):,} bytes ({len(verify_root['code'])} insts, {len(verify_root['protos'])} protos)")
    print(f"     cryonex_core.lua : {len(obf_core.encode('utf-8')):,} bytes (obfuscated from {len(core_src):,} B)")
    print(f"     pak              : {os.path.getsize(out_pak_path):,} bytes")

    build_pak_zip(out_dir, zip_out)
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
