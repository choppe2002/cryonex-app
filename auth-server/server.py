#!/usr/bin/env python3
"""
CryonexApp/auth-server/server.py
Cryonex v1.8.5 Key-Based Auth Server & Admin Panel
Zero external dependencies (Python 3 stdlib only: http.server, sqlite3, hmac, hashlib, secrets).
- Built-in Free Key: CX-FREE2026-PV47 (always active, multi-device, toggleable by admin)
- Paid Keys: Admin-generated with custom valid-until expiry date, per-key disable/enable, global pause, device lock
- Admin Key: Always valid at any time (bypasses expiry, device lock, and pause toggles)
- Zero email/OTP system, zero live user watching/telemetry
"""
import base64
import datetime
import hashlib
import hmac
import json
import os
import re
import secrets
import socket
import sqlite3
import ssl
import sys
import threading
import time
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

APP_DIR = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.environ.get("CRYONEX_DB_PATH", "/data/cryonex.db")
HOST = os.environ.get("CRYONEX_HOST", "0.0.0.0")
PORT = int(os.environ.get("SERVER_PORT", os.environ.get("PORT", os.environ.get("CRYONEX_PORT", "8787"))))
ADMIN_PASSWORD = os.environ.get("CRYONEX_ADMIN_PASS", "").strip()

# Key System Constants
FREE_KEY_CODE = "CX-FREE2026-PV47"
ENV_ADMIN_KEY = os.environ.get("CRYONEX_ADMIN_KEY", "").strip().upper()
DEFAULT_ADMIN_KEY = ENV_ADMIN_KEY or "CX-ADMIN-2026-MASTER"
KEY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
KEY_RE = re.compile(r"^[A-Z0-9][A-Z0-9_\-]{3,63}$")

# Automatic Private GitHub Repo DB Backup + Auto-Restore on Empty DB Boot
GITHUB_BACKUP_TOKEN = os.environ.get("GITHUB_BACKUP_TOKEN", "").strip()
GITHUB_BACKUP_REPO = os.environ.get("GITHUB_BACKUP_REPO", "").strip()
GITHUB_BACKUP_PATH = os.environ.get("GITHUB_BACKUP_PATH", "cryonex_backup.json").strip().lstrip("/") or "cryonex_backup.json"
GITHUB_BACKUP_BRANCH = os.environ.get("GITHUB_BACKUP_BRANCH", "main").strip() or "main"
GITHUB_BACKUP_COOLDOWN = int(os.environ.get("CRYONEX_BACKUP_COOLDOWN", "20"))
_GH_BACKUP_LOCK = threading.Lock()
_LAST_GH_BACKUP_TS = 0
_GH_BACKUP_DEFERRED = False

# Provided via environment variable (must match CryonexApp/jni/auth_config.h)
_HMAC_HEX = os.environ.get("CRYONEX_HMAC_SECRET", "").strip()
HMAC_KEY = bytes.fromhex(_HMAC_HEX) if len(_HMAC_HEX) == 64 else b""

# Optional asymmetric Ed25519 signing seed (64 hex chars = 32-byte RFC 8032 private seed)
_ED25519_HEX = os.environ.get("CRYONEX_ED25519_PRIV", "").strip()
ED25519_SEED = bytes.fromhex(_ED25519_HEX) if len(_ED25519_HEX) == 64 else b""

DB_LOCK = threading.Lock()
ADMIN_TOKENS = {}  # token -> expiry_epoch
ADMIN_AUTH_LOCK = threading.Lock()
ADMIN_LOGIN_ATTEMPTS = {}  # client_ip -> list[failure_epoch]
ADMIN_LOGIN_MAX_FAILS = 5
ADMIN_LOGIN_WINDOW_SEC = 900  # 15 minutes


def github_backup_enabled() -> bool:
    return bool(GITHUB_BACKUP_TOKEN and GITHUB_BACKUP_REPO and "/" in GITHUB_BACKUP_REPO)


# ------------------------------------------------------------------
# Pure-stdlib RFC 8032 Ed25519 Signer (zero external dependencies)
# ------------------------------------------------------------------
_ED_P = (1 << 255) - 19
_ED_L = (1 << 252) + 27742317777372353535851937790883648493
_ED_D = (-121665 * pow(121666, _ED_P - 2, _ED_P)) % _ED_P
_ED_BY = (4 * pow(5, _ED_P - 2, _ED_P)) % _ED_P


def _ed_xrecover(y: int) -> int:
    xx = (y * y - 1) * pow(_ED_D * y * y + 1, _ED_P - 2, _ED_P) % _ED_P
    x = pow(xx, (_ED_P + 3) // 8, _ED_P)
    if (x * x - xx) % _ED_P != 0:
        x = (x * pow(2, (_ED_P - 1) // 4, _ED_P)) % _ED_P
    if x % 2 != 0:
        x = _ED_P - x
    return x


_ED_BX = _ed_xrecover(_ED_BY)
_ED_B = (_ED_BX % _ED_P, _ED_BY % _ED_P, 1, (_ED_BX * _ED_BY) % _ED_P)


def _ed_add(P: tuple, Q: tuple) -> tuple:
    X1, Y1, Z1, T1 = P
    X2, Y2, Z2, T2 = Q
    A = ((Y1 - X1) * (Y2 - X2)) % _ED_P
    B = ((Y1 + X1) * (Y2 + X2)) % _ED_P
    C = (2 * T1 * T2 * _ED_D) % _ED_P
    D = (2 * Z1 * Z2) % _ED_P
    E = (B - A) % _ED_P
    F = (D - C) % _ED_P
    G = (D + C) % _ED_P
    H = (B + A) % _ED_P
    return ((E * F) % _ED_P, (G * H) % _ED_P, (F * G) % _ED_P, (E * H) % _ED_P)


def _ed_scalarmult(P: tuple, e: int) -> tuple:
    Q = (0, 1, 1, 0)
    while e > 0:
        if e & 1:
            Q = _ed_add(Q, P)
        P = _ed_add(P, P)
        e >>= 1
    return Q


def _ed_encodepoint(P: tuple) -> bytes:
    X, Y, Z, _ = P
    zi = pow(Z, _ED_P - 2, _ED_P)
    x = (X * zi) % _ED_P
    y = (Y * zi) % _ED_P
    return (y | ((x & 1) << 255)).to_bytes(32, "little")


def ed25519_pubkey_from_seed(seed: bytes) -> bytes:
    h = hashlib.sha512(seed).digest()
    a = int.from_bytes(h[:32], "little")
    a &= (1 << 254) - 8
    a |= 1 << 254
    return _ed_encodepoint(_ed_scalarmult(_ED_B, a))


def ed25519_sign(seed: bytes, msg: bytes) -> bytes:
    h = hashlib.sha512(seed).digest()
    a = int.from_bytes(h[:32], "little")
    a &= (1 << 254) - 8
    a |= 1 << 254
    prefix = h[32:]
    pub = _ed_encodepoint(_ed_scalarmult(_ED_B, a))
    r = int.from_bytes(hashlib.sha512(prefix + msg).digest(), "little") % _ED_L
    R = _ed_encodepoint(_ed_scalarmult(_ED_B, r))
    k = int.from_bytes(hashlib.sha512(R + pub + msg).digest(), "little") % _ED_L
    S = (r + k * a) % _ED_L
    return R + S.to_bytes(32, "little")


ED25519_PUBKEY = ed25519_pubkey_from_seed(ED25519_SEED) if len(ED25519_SEED) == 32 else b""

# Remote App Feature Controls (True = Unlocked/Enabled, False = Locked by Admin)
DEFAULT_APP_CONFIG = {
    "mode_root": True,
    "mode_nonroot": True,
    "arch_64": True,
    "arch_32": False,
    "game_global": True,
    "game_flash": True,
    "game_kr": True,
    "game_bgmi": True,
    "game_vn": True,
    "game_tw": True,
}

KEY_SETTINGS_KEYS = ("free_key_enabled", "paid_keys_enabled", "admin_key")
SHIELD_RULES_SETTING_KEY = "shield_rules_json"

DEFAULT_SHIELD_RULES = {
    "version": 2,
    "domains": [
        "asia.csoversea.mbgame.anticheatexpert.com",
        "down.anticheatexpert.com",
        "acs.anticheatexpert.com",
        "api.anticheatexpert.com",
        "data.anticheatexpert.com",
        "anticheatexpert.com",
        "down.qq.com",
        "dl.listdl.com",
        "log.igamecj.com",
        "reportcomplaintpubgm.iegcom.com",
        "cloud.gsdk.proximabeta.com",
        "android.perfsight.wetest.net",
        "appsupport.qq.com",
        "tdm.oa.com",
        "android.bugly.qq.com",
        "crash.bugly.qq.com",
        "rqd.uu.qq.com",
        "crashsight.qq.com",
        "telemetry.crashsight.qq.com",
        "crashsight.wetest.net",
        "beacon.qq.com",
        "h.trace.qq.com",
        "otheve.beacon.qq.com",
        "othstr.beacon.qq.com",
    ],
    "ips": [
        "150.109.0.38",
        "119.29.29.99",
        "120.196.166.156",
    ],
    "deny_tcp_ports": [600, 8085, 8086, 9999],
    "deny_udp_ports": [],
    "lua_packets": [
        "TssSdkReport",
        "AntiCheatReport",
        "OperationalStats",
        "TssDataReport",
        "SendTssData",
        "ClientLogReport",
        "SecurityReport",
        "ReportCheat",
        "AnoSdk",
        "EagleEye",
        "ReportComplaint",
    ],
    "force_dot_quic": False,
}


def now_epoch() -> int:
    return int(time.time())


def get_db() -> sqlite3.Connection:
    conn = sqlite3.connect(DB_PATH, timeout=15.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA foreign_keys=ON;")
    return conn


def init_db() -> None:
    db_dir = os.path.dirname(os.path.abspath(DB_PATH))
    if db_dir:
        os.makedirs(db_dir, exist_ok=True)
    ts = now_epoch()
    with DB_LOCK:
        conn = get_db()
        try:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS license_keys (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    key_code TEXT UNIQUE NOT NULL,
                    key_type TEXT NOT NULL DEFAULT 'paid',
                    expires_at INTEGER NOT NULL DEFAULT 0,
                    disabled INTEGER NOT NULL DEFAULT 0,
                    device_lock INTEGER NOT NULL DEFAULT 1,
                    device_id TEXT NOT NULL DEFAULT '',
                    session_key TEXT NOT NULL DEFAULT '',
                    app_version TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    last_used INTEGER NOT NULL DEFAULT 0,
                    notes TEXT NOT NULL DEFAULT ''
                );

                CREATE TABLE IF NOT EXISTS audit_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts INTEGER NOT NULL,
                    actor TEXT NOT NULL,
                    action TEXT NOT NULL,
                    target_email TEXT NOT NULL DEFAULT '',
                    detail TEXT NOT NULL DEFAULT ''
                );

                CREATE TABLE IF NOT EXISTS app_settings (
                    key TEXT PRIMARY KEY,
                    value TEXT NOT NULL,
                    updated_at INTEGER NOT NULL DEFAULT 0
                );

                CREATE INDEX IF NOT EXISTS idx_keys_code ON license_keys(key_code);
                CREATE INDEX IF NOT EXISTS idx_keys_device ON license_keys(device_id);
                """
            )
            # Seed default key settings if missing
            defaults = [
                ("free_key_enabled", "1"),
                ("paid_keys_enabled", "1"),
                ("admin_key", DEFAULT_ADMIN_KEY),
            ]
            for k, v in defaults:
                conn.execute(
                    "INSERT OR IGNORE INTO app_settings (key, value, updated_at) VALUES (?, ?, ?)",
                    (k, v, ts),
                )
            conn.commit()
        finally:
            conn.close()


def clean_field(s: str, max_len: int) -> str:
    return (s or "").replace("|", "").replace("\r", "").replace("\n", "").strip()[:max_len]


def normalize_key(raw: str) -> str:
    return re.sub(r"\s+", "", clean_field(str(raw or ""), 64)).upper()


def generate_paid_key_code() -> str:
    parts = ["".join(secrets.choice(KEY_ALPHABET) for _ in range(4)) for _ in range(3)]
    return f"CX-{parts[0]}-{parts[1]}-{parts[2]}"


def make_stateless_session_key(prefix: str, key_code: str, device_id: str) -> str:
    mac = hmac.new(
        HMAC_KEY or b"cryonex-session-key",
        f"{prefix}:{key_code}:{device_id}".encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()[:36]
    return f"{prefix}:{mac}"


def verify_stateless_session_key(session_key: str, prefix: str, key_code: str, device_id: str) -> bool:
    if not session_key:
        return False
    expected = make_stateless_session_key(prefix, key_code, device_id)
    return hmac.compare_digest(session_key, expected)


def derive_pak_lease_key() -> bytes:
    return hashlib.sha256((HMAC_KEY or b"") + b"|cx-pak-lease-v1").digest()


def sign_pak_lease(game_pkg: str, game_uid: int, expires_at: int) -> str:
    safe_pkg = re.sub(r"[^a-zA-Z0-9._]", "", str(game_pkg or ""))[:64]
    uid_int = max(0, int(game_uid or 0))
    nonce = secrets.token_hex(8)
    payload = f"cxl1|{safe_pkg}|{uid_int}|{int(expires_at)}|{nonce}"
    sig = hmac.new(derive_pak_lease_key(), payload.encode("utf-8"), hashlib.sha256).hexdigest()
    return f"{payload}|{sig}"


def sign_token(subject: str, device_id: str, plan: str, expires_at: int, server_now: int, prefer_ed25519: bool = False) -> str:
    """
    Matches CryonexApp/jni/auth_crypto.h VerifySignedToken() byte-for-byte:
      - Ed25519: subject|deviceId|plan|expiresAt|serverNow|nonce|ed2:<86-char-b64url>
      - Legacy:  subject|deviceId|plan|expiresAt|serverNow|nonce|hmacHex64
    """
    sub = clean_field(subject.lower(), 64)
    dev = clean_field(device_id, 64)
    pl = clean_field(plan, 20) or "PAID"
    nonce = secrets.token_hex(6)
    payload = f"{sub}|{dev}|{pl}|{int(expires_at)}|{int(server_now)}|{nonce}"
    if prefer_ed25519 and len(ED25519_SEED) == 32:
        raw_sig = ed25519_sign(ED25519_SEED, payload.encode("utf-8"))
        b64_sig = base64.urlsafe_b64encode(raw_sig).decode("ascii").rstrip("=")
        return f"{payload}|ed2:{b64_sig}"
    sig = hmac.new(HMAC_KEY, payload.encode("utf-8"), hashlib.sha256).hexdigest()
    return f"{payload}|{sig}"


def parse_valid_until(body: dict, ts: int) -> tuple:
    """
    Parses expiry timestamp from either:
      - `expires_at` (epoch seconds)
      - `valid_date` ("YYYY-MM-DD" -> end of that day UTC 23:59:59, or "YYYY-MM-DDTHH:MM")
      - `days` (float days from now)
    Returns (ok, expires_at_int, err_msg).
    """
    if body.get("expires_at") is not None and str(body.get("expires_at")).strip() != "":
        try:
            exp = int(float(body["expires_at"]))
            if exp <= ts:
                return False, 0, "Expiry date must be in the future."
            if exp > ts + 3650 * 86400:
                return False, 0, "Expiry date cannot exceed 10 years."
            return True, exp, ""
        except (TypeError, ValueError):
            return False, 0, "Invalid expires_at timestamp."

    valid_date = str(body.get("valid_date", "") or "").strip()
    if valid_date:
        try:
            if "T" in valid_date:
                fmt = "%Y-%m-%dT%H:%M:%S" if valid_date.count(":") >= 2 else "%Y-%m-%dT%H:%M"
                dt = datetime.datetime.strptime(valid_date[:19], fmt)
                dt = dt.replace(tzinfo=datetime.timezone.utc)
            else:
                dt = datetime.datetime.strptime(valid_date[:10], "%Y-%m-%d").replace(
                    hour=23, minute=59, second=59, tzinfo=datetime.timezone.utc
                )
            exp = int(dt.timestamp())
            if exp <= ts:
                return False, 0, "Selected valid date must be in the future."
            if exp > ts + 3650 * 86400:
                return False, 0, "Selected valid date cannot exceed 10 years."
            return True, exp, ""
        except ValueError:
            return False, 0, "Invalid valid_date format (expected YYYY-MM-DD or YYYY-MM-DDTHH:MM)."

    try:
        days = float(body.get("days", 0) or 0)
    except (TypeError, ValueError):
        days = 0.0
    if days <= 0 or days > 3650:
        return False, 0, "Select a valid expiry date (or days between 1 and 3650)."
    return True, ts + int(days * 86400), ""


def log_audit(conn: sqlite3.Connection, actor: str, action: str, target_key: str = "", detail: str = "") -> None:
    conn.execute(
        "INSERT INTO audit_logs (ts, actor, action, target_email, detail) VALUES (?, ?, ?, ?, ?)",
        (now_epoch(), actor, action, target_key[:96], detail[:250]),
    )


def get_app_config(conn: sqlite3.Connection) -> dict:
    cfg = dict(DEFAULT_APP_CONFIG)
    rows = conn.execute("SELECT key, value FROM app_settings").fetchall()
    for r in rows:
        k = r["key"]
        if k in cfg:
            cfg[k] = str(r["value"]).strip().lower() in ("1", "true", "yes", "on")
    return cfg


def get_key_settings(conn: sqlite3.Connection) -> dict:
    res = {
        "free_key_code": FREE_KEY_CODE,
        "free_key_enabled": True,
        "paid_keys_enabled": True,
        "admin_key": DEFAULT_ADMIN_KEY,
    }
    rows = conn.execute(
        "SELECT key, value FROM app_settings WHERE key IN ('free_key_enabled', 'paid_keys_enabled', 'admin_key')"
    ).fetchall()
    for r in rows:
        k = r["key"]
        if k == "free_key_enabled":
            res["free_key_enabled"] = str(r["value"]).strip().lower() in ("1", "true", "yes", "on")
        elif k == "paid_keys_enabled":
            res["paid_keys_enabled"] = str(r["value"]).strip().lower() in ("1", "true", "yes", "on")
        elif k == "admin_key":
            v = normalize_key(r["value"])
            if v:
                res["admin_key"] = v
    return res


def is_admin_key_match(key_code: str, ks: dict) -> bool:
    if not key_code:
        return False
    db_adm = normalize_key(ks.get("admin_key", ""))
    if db_adm and hmac.compare_digest(key_code, db_adm):
        return True
    if ENV_ADMIN_KEY and hmac.compare_digest(key_code, ENV_ADMIN_KEY):
        return True
    return False


def compute_key_status(row: sqlite3.Row, ts: int) -> str:
    if int(row["disabled"] or 0):
        return "disabled"
    exp = int(row["expires_at"] or 0)
    if exp > 0 and exp <= ts:
        return "expired"
    return "active"


def sanitize_shield_rules(raw: dict, base_version: int = 1) -> dict:
    res = {
        "version": max(1, int(base_version)),
        "domains": list(DEFAULT_SHIELD_RULES["domains"]),
        "ips": list(DEFAULT_SHIELD_RULES["ips"]),
        "deny_tcp_ports": list(DEFAULT_SHIELD_RULES["deny_tcp_ports"]),
        "deny_udp_ports": list(DEFAULT_SHIELD_RULES["deny_udp_ports"]),
        "lua_packets": list(DEFAULT_SHIELD_RULES["lua_packets"]),
        "force_dot_quic": bool(DEFAULT_SHIELD_RULES["force_dot_quic"]),
    }
    if not isinstance(raw, dict):
        return res
    if "version" in raw:
        try:
            res["version"] = max(1, int(raw["version"]))
        except (TypeError, ValueError):
            pass
    if isinstance(raw.get("domains"), list):
        doms, seen = [], set()
        for d in raw["domains"]:
            s = re.sub(r"[^a-zA-Z0-9._-]", "", str(d or "").strip().lower())
            if len(s) >= 4 and "." in s and s not in seen:
                seen.add(s)
                doms.append(s[:128])
        res["domains"] = doms[:64]
    if isinstance(raw.get("ips"), list):
        ips, seen = [], set()
        for ip in raw["ips"]:
            s = re.sub(r"[^0-9a-fA-F.:/]", "", str(ip or "").strip())
            if s and len(s) <= 64 and s not in seen:
                seen.add(s)
                ips.append(s)
        res["ips"] = ips[:64]
    for key in ("deny_tcp_ports", "deny_udp_ports"):
        if isinstance(raw.get(key), list):
            ports, seen = [], set()
            for p in raw[key]:
                try:
                    pi = int(p)
                except (TypeError, ValueError):
                    continue
                if 1 <= pi <= 65535 and pi not in seen:
                    seen.add(pi)
                    ports.append(pi)
            res[key] = ports[:64]
    if isinstance(raw.get("lua_packets"), list):
        pkts, seen = [], set()
        for pk in raw["lua_packets"]:
            s = re.sub(r"[^a-zA-Z0-9_.-]", "", str(pk or "").strip())
            if s and s.lower() not in seen:
                seen.add(s.lower())
                pkts.append(s[:64])
        res["lua_packets"] = pkts[:64]
    if "force_dot_quic" in raw:
        v = raw["force_dot_quic"]
        res["force_dot_quic"] = v if isinstance(v, bool) else (str(v).strip().lower() in ("1", "true", "yes", "on"))
    return res


def get_shield_rules(conn: sqlite3.Connection) -> dict:
    row = conn.execute(
        "SELECT value FROM app_settings WHERE key = ?",
        (SHIELD_RULES_SETTING_KEY,),
    ).fetchone()
    if row is None or not row["value"]:
        return sanitize_shield_rules(DEFAULT_SHIELD_RULES, 1)
    try:
        parsed = json.loads(row["value"])
        return sanitize_shield_rules(parsed, int(parsed.get("version", 1) or 1))
    except Exception:
        return sanitize_shield_rules(DEFAULT_SHIELD_RULES, 1)


def build_backup_snapshot() -> dict:
    ts = now_epoch()
    with DB_LOCK:
        conn = get_db()
        try:
            keys = [dict(r) for r in conn.execute("SELECT * FROM license_keys ORDER BY id ASC").fetchall()]
            settings = [dict(r) for r in conn.execute("SELECT * FROM app_settings ORDER BY key ASC").fetchall()]
        finally:
            conn.close()

    active_paid = sum(1 for k in keys if compute_key_status(k, ts) == "active")
    disabled_paid = sum(1 for k in keys if int(k.get("disabled") or 0))
    return {
        "ok": True,
        "format": "cryonex-backup-v2",
        "exported_at": ts,
        "summary": {
            "total_keys": len(keys),
            "active_keys": active_paid,
            "disabled_keys": disabled_paid,
            "app_settings": len(settings),
        },
        "license_keys": keys,
        "app_settings": settings,
    }


def restore_backup_snapshot(payload: dict, mode: str = "merge") -> tuple:
    if not isinstance(payload, dict) or payload.get("format") not in ("cryonex-backup-v2", "cryonex-backup-v1"):
        return False, "Invalid backup file (expected cryonex-backup-v2 JSON).", {}

    keys = payload.get("license_keys", [])
    settings = payload.get("app_settings", [])
    if not isinstance(keys, list) or not isinstance(settings, list):
        return False, "Backup file structure is corrupted.", {}

    replace_all = (mode == "replace")
    restored_keys = 0
    restored_settings = 0
    ts = now_epoch()

    with DB_LOCK:
        conn = get_db()
        try:
            conn.execute("BEGIN IMMEDIATE")
            if replace_all:
                conn.execute("DELETE FROM license_keys")
                conn.execute("DELETE FROM app_settings")

            for k in keys:
                if not isinstance(k, dict):
                    continue
                code = normalize_key(str(k.get("key_code", "")))
                if not code or not KEY_RE.match(code):
                    continue
                conn.execute(
                    """INSERT INTO license_keys (key_code, key_type, expires_at, disabled, device_lock,
                       device_id, session_key, app_version, created_at, last_used, notes)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                       ON CONFLICT(key_code) DO UPDATE SET
                           key_type = excluded.key_type,
                           expires_at = excluded.expires_at,
                           disabled = excluded.disabled,
                           device_lock = excluded.device_lock,
                           device_id = excluded.device_id,
                           session_key = excluded.session_key,
                           app_version = excluded.app_version,
                           last_used = MAX(license_keys.last_used, excluded.last_used),
                           notes = excluded.notes""",
                    (
                        code,
                        clean_field(str(k.get("key_type", "paid")), 16) or "paid",
                        int(k.get("expires_at", 0) or 0),
                        1 if k.get("disabled") else 0,
                        1 if k.get("device_lock", 1) else 0,
                        clean_field(str(k.get("device_id", "")), 64),
                        clean_field(str(k.get("session_key", "")), 96),
                        clean_field(str(k.get("app_version", "")), 16),
                        int(k.get("created_at", ts) or ts),
                        int(k.get("last_used", 0) or 0),
                        clean_field(str(k.get("notes", "")), 200),
                    ),
                )
                restored_keys += 1

            for s in settings:
                if not isinstance(s, dict):
                    continue
                sk = str(s.get("key", "")).strip()
                if sk == SHIELD_RULES_SETTING_KEY:
                    try:
                        parsed_sr = json.loads(str(s.get("value", "{}")))
                        clean_sr = sanitize_shield_rules(parsed_sr, int(parsed_sr.get("version", 1) or 1))
                        conn.execute(
                            """INSERT INTO app_settings (key, value, updated_at)
                               VALUES (?, ?, ?)
                               ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at""",
                            (sk, json.dumps(clean_sr), int(s.get("updated_at", ts) or ts)),
                        )
                        restored_settings += 1
                    except Exception:
                        pass
                    continue
                if sk == "admin_key":
                    ak = normalize_key(str(s.get("value", "")))
                    if ak and KEY_RE.match(ak):
                        conn.execute(
                            """INSERT INTO app_settings (key, value, updated_at)
                               VALUES (?, ?, ?)
                               ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at""",
                            (sk, ak, int(s.get("updated_at", ts) or ts)),
                        )
                        restored_settings += 1
                    continue
                if sk in DEFAULT_APP_CONFIG or sk in ("free_key_enabled", "paid_keys_enabled"):
                    v = "1" if str(s.get("value", "0")).strip().lower() in ("1", "true", "yes", "on") else "0"
                    conn.execute(
                        """INSERT INTO app_settings (key, value, updated_at)
                           VALUES (?, ?, ?)
                           ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at""",
                        (sk, v, int(s.get("updated_at", ts) or ts)),
                    )
                    restored_settings += 1

            log_audit(conn, "admin", "RESTORE_BACKUP", "", f"mode={mode} keys={restored_keys} settings={restored_settings}")
            conn.commit()
        except Exception as e:
            conn.rollback()
            return False, f"Restore failed: {e}", {}
        finally:
            conn.close()

    stats = {"keys": restored_keys, "app_settings": restored_settings}
    return True, f"Restored {restored_keys} key(s) and {restored_settings} setting(s)!", stats


def _github_api_headers() -> dict:
    return {
        "Authorization": f"Bearer {GITHUB_BACKUP_TOKEN}",
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "CryonexAuth/1.8.5",
        "Content-Type": "application/json",
    }


def _github_contents_url() -> str:
    return f"https://api.github.com/repos/{GITHUB_BACKUP_REPO}/contents/{GITHUB_BACKUP_PATH}"


def fetch_github_backup() -> tuple:
    if not github_backup_enabled():
        return False, "GitHub backup not configured (set GITHUB_BACKUP_TOKEN & GITHUB_BACKUP_REPO).", {}

    url = f"{_github_contents_url()}?ref={GITHUB_BACKUP_BRANCH}"
    req = urllib.request.Request(url, method="GET", headers=_github_api_headers())
    try:
        ctx = ssl.create_default_context()
        with urllib.request.urlopen(req, timeout=15, context=ctx) as resp:
            meta = json.loads(resp.read().decode("utf-8"))
        content_b64 = meta.get("content", "")
        if content_b64:
            raw_txt = base64.b64decode(content_b64).decode("utf-8")
        elif meta.get("download_url"):
            dl_req = urllib.request.Request(meta["download_url"], method="GET", headers=_github_api_headers())
            with urllib.request.urlopen(dl_req, timeout=20, context=ctx) as r2:
                raw_txt = r2.read().decode("utf-8")
        else:
            return False, "GitHub backup file is empty.", {}
        snap = json.loads(raw_txt)
        return True, "OK", snap
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return False, f"No backup file found yet at {GITHUB_BACKUP_REPO}/{GITHUB_BACKUP_PATH}.", {}
        return False, f"GitHub API error (HTTP {e.code})."
    except Exception as e:
        return False, f"GitHub restore failed: {e}", {}


def push_github_offset_dump(package_name: str, game_version: str, payload: dict) -> tuple:
    if not github_backup_enabled():
        return False, "GitHub backup repo not configured on server."

    safe_pkg = re.sub(r"[^a-zA-Z0-9_.-]+", "_", package_name or "unknown").strip("_")[:64] or "unknown"
    safe_ver = re.sub(r"[^a-zA-Z0-9_.-]+", "_", game_version or "latest").strip("_")[:32] or "latest"
    rel_path = f"offsets/{safe_pkg}_{safe_ver}.json"
    url = f"https://api.github.com/repos/{GITHUB_BACKUP_REPO}/contents/{rel_path}"

    raw_bytes = json.dumps(payload, indent=2).encode("utf-8")
    commit_msg = (
        f"Offsets dump: {safe_pkg} ({safe_ver}) "
        f"GE={payload.get('gengine', '0x0')} GO={payload.get('gobjects', '0x0')} GN={payload.get('gnames', '0x0')}"
    )

    ctx = ssl.create_default_context()
    existing_sha = ""
    get_req = urllib.request.Request(
        f"{url}?ref={GITHUB_BACKUP_BRANCH}",
        method="GET",
        headers=_github_api_headers(),
    )
    try:
        with urllib.request.urlopen(get_req, timeout=12, context=ctx) as resp:
            meta = json.loads(resp.read().decode("utf-8"))
            existing_sha = str(meta.get("sha", ""))
    except urllib.error.HTTPError as e:
        if e.code != 404:
            return False, f"GitHub API error (HTTP {e.code})."
    except Exception as e:
        return False, f"GitHub unreachable: {e}"

    put_body = {
        "message": commit_msg,
        "content": base64.b64encode(raw_bytes).decode("ascii"),
        "branch": GITHUB_BACKUP_BRANCH,
    }
    if existing_sha:
        put_body["sha"] = existing_sha

    put_req = urllib.request.Request(
        url,
        data=json.dumps(put_body).encode("utf-8"),
        method="PUT",
        headers=_github_api_headers(),
    )
    try:
        with urllib.request.urlopen(put_req, timeout=15, context=ctx) as resp:
            if 200 <= getattr(resp, "status", 200) < 300:
                return True, f"Uploaded to GitHub: {GITHUB_BACKUP_REPO}/{rel_path}"
            return False, f"GitHub returned HTTP {getattr(resp, 'status', 500)}."
    except urllib.error.HTTPError as e:
        return False, f"GitHub upload failed (HTTP {e.code})."
    except Exception as e:
        return False, f"GitHub upload error: {e}"


def push_github_backup(reason: str = "manual", force: bool = False) -> tuple:
    global _LAST_GH_BACKUP_TS
    if not github_backup_enabled():
        return False, "GitHub backup not configured (set GITHUB_BACKUP_TOKEN & GITHUB_BACKUP_REPO)."

    with _GH_BACKUP_LOCK:
        now = now_epoch()
        if not force and (now - _LAST_GH_BACKUP_TS) < GITHUB_BACKUP_COOLDOWN:
            return True, "Deferred (recent backup already pushed)."

        snap = build_backup_snapshot()
        raw_bytes = json.dumps(snap, indent=2).encode("utf-8")
        s = snap["summary"]
        commit_msg = f"Cryonex backup ({reason}): {s['total_keys']} keys ({s['active_keys']} active)"

        ctx = ssl.create_default_context()
        existing_sha = ""
        get_req = urllib.request.Request(
            f"{_github_contents_url()}?ref={GITHUB_BACKUP_BRANCH}",
            method="GET",
            headers=_github_api_headers(),
        )
        try:
            with urllib.request.urlopen(get_req, timeout=12, context=ctx) as resp:
                meta = json.loads(resp.read().decode("utf-8"))
                existing_sha = str(meta.get("sha", ""))
        except urllib.error.HTTPError as e:
            if e.code != 404:
                return False, f"GitHub API error (HTTP {e.code})."
        except Exception as e:
            return False, f"GitHub unreachable: {e}"

        put_body = {
            "message": commit_msg,
            "content": base64.b64encode(raw_bytes).decode("ascii"),
            "branch": GITHUB_BACKUP_BRANCH,
        }
        if existing_sha:
            put_body["sha"] = existing_sha

        put_req = urllib.request.Request(
            _github_contents_url(),
            data=json.dumps(put_body).encode("utf-8"),
            method="PUT",
            headers=_github_api_headers(),
        )
        try:
            with urllib.request.urlopen(put_req, timeout=15, context=ctx) as resp:
                if 200 <= getattr(resp, "status", 200) < 300:
                    _LAST_GH_BACKUP_TS = now_epoch()
                    return True, f"Backed up to GitHub ({s['total_keys']} keys)!"
                return False, f"GitHub returned HTTP {getattr(resp, 'status', 500)}."
        except urllib.error.HTTPError as e:
            return False, f"GitHub push failed (HTTP {e.code})."
        except Exception as e:
            return False, f"GitHub backup failed: {e}"


def trigger_auto_backup(reason: str) -> None:
    global _GH_BACKUP_DEFERRED
    if not github_backup_enabled():
        return

    now = now_epoch()
    wait_sec = GITHUB_BACKUP_COOLDOWN - (now - _LAST_GH_BACKUP_TS)
    if wait_sec > 0:
        if _GH_BACKUP_DEFERRED:
            return
        _GH_BACKUP_DEFERRED = True

        def _delayed():
            global _GH_BACKUP_DEFERRED
            time.sleep(wait_sec + 1)
            _GH_BACKUP_DEFERRED = False
            ok, msg = push_github_backup(reason=f"batch:{reason}", force=True)
            if not ok:
                sys.stderr.write(f"[AUTO BACKUP] {reason}: {msg}\n")
                sys.stderr.flush()

        threading.Thread(target=_delayed, daemon=True).start()
        return

    def _run():
        ok, msg = push_github_backup(reason=reason, force=False)
        if not ok:
            sys.stderr.write(f"[AUTO BACKUP] {reason}: {msg}\n")
            sys.stderr.flush()

    threading.Thread(target=_run, daemon=True).start()


def auto_restore_from_github_if_empty() -> None:
    if not github_backup_enabled():
        return
    with DB_LOCK:
        conn = get_db()
        try:
            key_cnt = conn.execute("SELECT COUNT(*) FROM license_keys").fetchone()[0]
        finally:
            conn.close()
    if key_cnt > 0:
        return

    print(f"  [AUTO-RESTORE] Local key DB is empty — checking GitHub {GITHUB_BACKUP_REPO}/{GITHUB_BACKUP_PATH}...")
    ok, msg, snap = fetch_github_backup()
    if not ok:
        print(f"  [AUTO-RESTORE] {msg}")
        return
    r_ok, r_msg, _ = restore_backup_snapshot(snap, mode="merge")
    print(f"  [AUTO-RESTORE] {'SUCCESS: ' if r_ok else 'FAILED: '}{r_msg}")


def get_lan_ip() -> str:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("8.8.8.8", 80))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


class CryonexHTTPServer(ThreadingHTTPServer):
    request_queue_size = 64
    allow_reuse_address = True
    daemon_threads = True


class CryonexHandler(BaseHTTPRequestHandler):
    server_version = "CryonexAuth/1.8.5"

    def setup(self) -> None:
        super().setup()
        try:
            self.request.settimeout(15.0)
        except Exception:
            pass

    def log_message(self, fmt: str, *args) -> None:
        ts = time.strftime("%H:%M:%S")
        sys.stdout.write(f"[{ts}] {self.address_string()} {fmt % args}\n")
        sys.stdout.flush()

    def _send_json(self, code: int, data: dict) -> None:
        raw = json.dumps(data).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(raw)

    def _send_html(self, path: str) -> None:
        try:
            with open(path, "rb") as f:
                raw = f.read()
        except FileNotFoundError:
            self._send_json(404, {"ok": False, "message": "admin.html not found"})
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(raw)

    def _read_json(self, max_bytes: int = 65536) -> dict:
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            return {}
        if length <= 0 or length > max_bytes:
            return {}
        raw = self.rfile.read(length)
        try:
            obj = json.loads(raw.decode("utf-8"))
            return obj if isinstance(obj, dict) else {}
        except Exception:
            return {}

    def _client_ip(self) -> str:
        cf = (self.headers.get("CF-Connecting-IP") or "").strip()
        if cf:
            return cf[:64]
        xff = (self.headers.get("X-Forwarded-For") or "").strip()
        if xff:
            return xff.split(",")[0].strip()[:64]
        try:
            return str(self.client_address[0])[:64]
        except Exception:
            return "unknown"

    def _prune_admin_tokens_locked(self, ts: int) -> None:
        expired = [t for t, e in ADMIN_TOKENS.items() if e < ts]
        for t in expired:
            ADMIN_TOKENS.pop(t, None)

    def _require_admin(self) -> bool:
        auth = self.headers.get("Authorization", "")
        token = ""
        if auth.startswith("Bearer "):
            token = auth[7:].strip()
        ts = now_epoch()
        with ADMIN_AUTH_LOCK:
            self._prune_admin_tokens_locked(ts)
            exp = ADMIN_TOKENS.get(token, 0)
        if not token or exp < ts:
            self._send_json(401, {"ok": False, "message": "Admin authentication required"})
            return False
        return True

    def do_GET(self) -> None:
        try:
            self._dispatch_get()
        except Exception as exc:
            sys.stderr.write(f"[ERR] GET {self.path}: {exc}\n")
            try:
                self._send_json(500, {"ok": False, "message": "Internal server error"})
            except Exception:
                pass

    def _dispatch_get(self) -> None:
        parsed = urlparse(self.path)
        path = parsed.path

        if path in ("/", "/admin", "/admin/"):
            self._send_html(os.path.join(APP_DIR, "admin.html"))
            return

        if path in ("/health", "/api/health"):
            self._send_json(200, {"ok": True, "service": "CryonexAuth", "version": "1.8.5", "server_now": now_epoch()})
            return

        if path == "/api/app-config":
            self._handle_public_app_config()
            return

        if path == "/admin/api/app-config":
            if self._require_admin():
                self._handle_public_app_config()
            return

        if path == "/admin/api/shield-rules":
            if self._require_admin():
                self._handle_admin_get_shield_rules()
            return

        if path == "/admin/api/stats":
            if self._require_admin():
                self._handle_admin_stats()
            return

        if path == "/admin/api/keys":
            if self._require_admin():
                qs = parse_qs(parsed.query)
                q = (qs.get("q", [""])[0] or "").strip().lower()
                status_filter = (qs.get("status", ["all"])[0] or "all").strip().lower()
                self._handle_admin_keys(q, status_filter)
            return

        if path == "/admin/api/logs":
            if self._require_admin():
                self._handle_admin_logs()
            return

        if path == "/admin/api/backup":
            if self._require_admin():
                qs = parse_qs(parsed.query)
                as_download = (qs.get("download", ["0"])[0] == "1")
                self._handle_admin_backup(as_download)
            return

        self._send_json(404, {"ok": False, "message": "Not found"})

    def do_POST(self) -> None:
        try:
            self._dispatch_post()
        except Exception as exc:
            sys.stderr.write(f"[ERR] POST {self.path}: {exc}\n")
            try:
                self._send_json(500, {"ok": False, "message": "Internal server error"})
            except Exception:
                pass

    def _dispatch_post(self) -> None:
        path = urlparse(self.path).path
        max_len = 8 * 1024 * 1024 if path == "/admin/api/restore" else 65536
        body = self._read_json(max_bytes=max_len)

        if path in ("/api/key-login", "/api/login"):
            self._handle_key_login(body)
        elif path == "/api/verify":
            self._handle_verify(body)
        elif path == "/api/pak-lease":
            self._handle_pak_lease(body)
        elif path == "/api/submit-offsets":
            self._handle_submit_offsets(body)
        elif path == "/admin/api/login":
            self._handle_admin_login(body)
        elif path == "/admin/api/keys/create":
            if self._require_admin():
                self._handle_admin_create_key(body)
        elif path == "/admin/api/keys/toggle":
            if self._require_admin():
                self._handle_admin_toggle_key(body)
        elif path == "/admin/api/keys/update-expiry":
            if self._require_admin():
                self._handle_admin_update_expiry(body)
        elif path == "/admin/api/keys/reset-device":
            if self._require_admin():
                self._handle_admin_reset_device(body)
        elif path == "/admin/api/keys/delete":
            if self._require_admin():
                self._handle_admin_delete_key(body)
        elif path == "/admin/api/key-settings":
            if self._require_admin():
                self._handle_admin_key_settings(body)
        elif path == "/admin/api/app-config":
            if self._require_admin():
                self._handle_admin_update_app_config(body)
        elif path == "/admin/api/shield-rules":
            if self._require_admin():
                self._handle_admin_update_shield_rules(body)
        elif path == "/admin/api/restore":
            if self._require_admin():
                self._handle_admin_restore(body)
        elif path == "/admin/api/backup-github":
            if self._require_admin():
                self._handle_admin_backup_github()
        elif path == "/admin/api/restore-github":
            if self._require_admin():
                self._handle_admin_restore_github()
        else:
            self._send_json(404, {"ok": False, "message": "Endpoint not found"})

    # ------------------------------------------------------------------
    # Client Key-Auth Endpoints
    # ------------------------------------------------------------------
    def _handle_public_app_config(self) -> None:
        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                cfg = get_app_config(conn)
                shield_rules = get_shield_rules(conn)
            finally:
                conn.close()
        self._send_json(200, {"ok": True, "config": cfg, "shield_rules": shield_rules, "server_now": ts})

    def _handle_key_login(self, body: dict) -> None:
        raw_key = body.get("license_key") or body.get("key") or body.get("email") or ""
        key_code = normalize_key(str(raw_key))
        device_id = clean_field(str(body.get("device_id", "")), 64)
        legacy_device_id = clean_field(str(body.get("legacy_device_id", "")), 64)
        app_ver = clean_field(str(body.get("app_version", "")), 16)
        prefer_ed25519 = str(body.get("token_alg", "")).strip().lower() == "ed25519"

        if not key_code or len(device_id) < 8:
            self._send_json(400, {"ok": False, "message": "Enter a valid license key."})
            return

        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                ks = get_key_settings(conn)
                app_cfg = get_app_config(conn)

                # 1. Admin Key — always works at any time, bypasses all pauses/locks/expiry
                if is_admin_key_match(key_code, ks):
                    tok_exp = ts + 365 * 86400
                    skey = make_stateless_session_key("adm", key_code, device_id)
                    tok = sign_token("admin", device_id, "ADMIN", tok_exp, ts, prefer_ed25519=prefer_ed25519)
                    self._send_json(
                        200,
                        {
                            "ok": True,
                            "license_key": key_code,
                            "key_type": "admin",
                            "plan": "ADMIN",
                            "expires_at": 0,
                            "token_expires_at": tok_exp,
                            "server_now": ts,
                            "session_key": skey,
                            "token": tok,
                            "app_config": app_cfg,
                            "message": "Admin access granted!",
                        },
                    )
                    return

                # 2. Built-in Free Key (CX-FREE2026-PV47) — always works for all users unless paused
                if hmac.compare_digest(key_code, FREE_KEY_CODE):
                    if not ks["free_key_enabled"]:
                        self._send_json(
                            403,
                            {
                                "ok": False,
                                "disabled": True,
                                "license_key": FREE_KEY_CODE,
                                "plan": "FREE",
                                "server_now": ts,
                                "message": "Free key login is currently paused.",
                            },
                        )
                        return
                    tok_exp = ts + 365 * 86400
                    skey = make_stateless_session_key("free", FREE_KEY_CODE, device_id)
                    tok = sign_token(FREE_KEY_CODE.lower(), device_id, "FREE", tok_exp, ts, prefer_ed25519=prefer_ed25519)
                    self._send_json(
                        200,
                        {
                            "ok": True,
                            "license_key": FREE_KEY_CODE,
                            "key_type": "free",
                            "plan": "FREE",
                            "expires_at": 0,
                            "token_expires_at": tok_exp,
                            "server_now": ts,
                            "session_key": skey,
                            "token": tok,
                            "app_config": app_cfg,
                            "message": "Access unlocked!",
                        },
                    )
                    return

                # 3. Admin-Generated Paid Key
                row = conn.execute("SELECT * FROM license_keys WHERE key_code = ?", (key_code,)).fetchone()
                if row is None:
                    self._send_json(401, {"ok": False, "message": "Invalid license key."})
                    return

                if not ks["paid_keys_enabled"]:
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "disabled": True,
                            "license_key": key_code,
                            "plan": "PAID",
                            "expires_at": int(row["expires_at"] or 0),
                            "server_now": ts,
                            "message": "Paid key logins are currently paused by admin.",
                        },
                    )
                    return

                if int(row["disabled"] or 0):
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "disabled": True,
                            "license_key": key_code,
                            "plan": "PAID",
                            "expires_at": int(row["expires_at"] or 0),
                            "server_now": ts,
                            "message": "This key has been disabled by admin.",
                        },
                    )
                    return

                exp = int(row["expires_at"] or 0)
                if exp > 0 and exp <= ts:
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "expired": True,
                            "license_key": key_code,
                            "plan": "PAID",
                            "expires_at": exp,
                            "server_now": ts,
                            "message": "License key expired.",
                        },
                    )
                    return

                dev_lock = bool(int(row["device_lock"] if row["device_lock"] is not None else 1))
                bound_dev = str(row["device_id"] or "")
                migrated = bool(bound_dev and legacy_device_id and len(legacy_device_id) >= 8 and bound_dev == legacy_device_id and bound_dev != device_id)
                if dev_lock and bound_dev and bound_dev != device_id and not migrated:
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "license_key": key_code,
                            "message": "Key is bound to another device. Contact admin to reset device lock.",
                        },
                    )
                    return

                skey = secrets.token_hex(24) if dev_lock else make_stateless_session_key("paid", key_code, device_id)
                new_dev = device_id if dev_lock else bound_dev
                conn.execute(
                    "UPDATE license_keys SET device_id = ?, session_key = ?, app_version = ?, last_used = ? WHERE id = ?",
                    (new_dev, skey if dev_lock else "", app_ver, ts, row["id"]),
                )
                conn.commit()

                tok_exp = exp if exp > 0 else (ts + 365 * 86400)
                tok = sign_token(key_code.lower(), device_id, "PAID", tok_exp, ts, prefer_ed25519=prefer_ed25519)
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "license_key": key_code,
                        "key_type": "paid",
                        "plan": "PAID",
                        "expires_at": exp,
                        "token_expires_at": tok_exp,
                        "server_now": ts,
                        "session_key": skey,
                        "token": tok,
                        "app_config": app_cfg,
                        "message": "Access unlocked!",
                    },
                )
            finally:
                conn.close()

    def _handle_verify(self, body: dict) -> None:
        raw_key = body.get("license_key") or body.get("key") or body.get("email") or ""
        key_code = normalize_key(str(raw_key))
        session_key = clean_field(str(body.get("session_key", "")), 96)
        device_id = clean_field(str(body.get("device_id", "")), 64)
        legacy_device_id = clean_field(str(body.get("legacy_device_id", "")), 64)
        app_ver = clean_field(str(body.get("app_version", "")), 16)
        prefer_ed25519 = str(body.get("token_alg", "")).strip().lower() == "ed25519"

        if not key_code or not session_key or len(device_id) < 8:
            self._send_json(401, {"ok": False, "message": "Invalid session."})
            return

        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                ks = get_key_settings(conn)
                app_cfg = get_app_config(conn)

                # 1. Admin Key
                if is_admin_key_match(key_code, ks):
                    if not verify_stateless_session_key(session_key, "adm", key_code, device_id):
                        self._send_json(401, {"ok": False, "message": "Session expired. Please unlock again."})
                        return
                    tok_exp = ts + 365 * 86400
                    tok = sign_token("admin", device_id, "ADMIN", tok_exp, ts, prefer_ed25519=prefer_ed25519)
                    self._send_json(
                        200,
                        {
                            "ok": True,
                            "license_key": key_code,
                            "key_type": "admin",
                            "plan": "ADMIN",
                            "expires_at": 0,
                            "token_expires_at": tok_exp,
                            "server_now": ts,
                            "token": tok,
                            "app_config": app_cfg,
                            "message": "Verified",
                        },
                    )
                    return

                # 2. Free Key
                if hmac.compare_digest(key_code, FREE_KEY_CODE):
                    if not ks["free_key_enabled"]:
                        self._send_json(403, {"ok": False, "disabled": True, "license_key": FREE_KEY_CODE, "message": "Free key login is currently paused."})
                        return
                    if not verify_stateless_session_key(session_key, "free", FREE_KEY_CODE, device_id):
                        self._send_json(401, {"ok": False, "message": "Session expired. Please unlock again."})
                        return
                    tok_exp = ts + 365 * 86400
                    tok = sign_token(FREE_KEY_CODE.lower(), device_id, "FREE", tok_exp, ts, prefer_ed25519=prefer_ed25519)
                    self._send_json(
                        200,
                        {
                            "ok": True,
                            "license_key": FREE_KEY_CODE,
                            "key_type": "free",
                            "plan": "FREE",
                            "expires_at": 0,
                            "token_expires_at": tok_exp,
                            "server_now": ts,
                            "token": tok,
                            "app_config": app_cfg,
                            "message": "Verified",
                        },
                    )
                    return

                # 3. Paid Key
                row = conn.execute("SELECT * FROM license_keys WHERE key_code = ?", (key_code,)).fetchone()
                if row is None:
                    self._send_json(401, {"ok": False, "message": "Key not found. Please unlock again."})
                    return

                if not ks["paid_keys_enabled"]:
                    self._send_json(403, {"ok": False, "disabled": True, "license_key": key_code, "message": "Paid key logins are currently paused by admin."})
                    return

                if int(row["disabled"] or 0):
                    self._send_json(403, {"ok": False, "disabled": True, "license_key": key_code, "message": "This key has been disabled by admin."})
                    return

                dev_lock = bool(int(row["device_lock"] if row["device_lock"] is not None else 1))
                if dev_lock:
                    if not row["session_key"] or not hmac.compare_digest(str(row["session_key"]), session_key):
                        self._send_json(401, {"ok": False, "message": "Session expired. Please unlock again."})
                        return
                    bound_dev = str(row["device_id"] or "")
                    migrated = bool(bound_dev and legacy_device_id and len(legacy_device_id) >= 8 and bound_dev == legacy_device_id and bound_dev != device_id)
                    if bound_dev and bound_dev != device_id and not migrated:
                        self._send_json(403, {"ok": False, "message": "Device mismatch. Please unlock again."})
                        return
                    if migrated:
                        conn.execute("UPDATE license_keys SET device_id = ?, app_version = ?, last_used = ? WHERE id = ?", (device_id, app_ver, ts, row["id"]))
                    else:
                        conn.execute("UPDATE license_keys SET app_version = ?, last_used = ? WHERE id = ?", (app_ver, ts, row["id"]))
                    conn.commit()
                else:
                    if not verify_stateless_session_key(session_key, "paid", key_code, device_id):
                        self._send_json(401, {"ok": False, "message": "Session expired. Please unlock again."})
                        return

                exp = int(row["expires_at"] or 0)
                if exp > 0 and exp <= ts:
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "expired": True,
                            "license_key": key_code,
                            "plan": "PAID",
                            "expires_at": exp,
                            "server_now": ts,
                            "message": "License key expired.",
                        },
                    )
                    return

                tok_exp = exp if exp > 0 else (ts + 365 * 86400)
                tok = sign_token(key_code.lower(), device_id, "PAID", tok_exp, ts, prefer_ed25519=prefer_ed25519)
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "license_key": key_code,
                        "key_type": "paid",
                        "plan": "PAID",
                        "expires_at": exp,
                        "token_expires_at": tok_exp,
                        "server_now": ts,
                        "token": tok,
                        "app_config": app_cfg,
                        "message": "Verified",
                    },
                )
            finally:
                conn.close()

    def _handle_pak_lease(self, body: dict) -> None:
        raw_key = body.get("license_key") or body.get("key") or ""
        key_code = normalize_key(str(raw_key))
        session_key = clean_field(str(body.get("session_key", "")), 96)
        device_id = clean_field(str(body.get("device_id", "")), 64)
        game_pkg = re.sub(r"[^a-zA-Z0-9._]", "", str(body.get("game_pkg", "") or ""))[:64]
        try:
            game_uid = max(0, int(body.get("game_uid", 0) or 0))
        except (TypeError, ValueError):
            game_uid = 0

        if not key_code or not session_key or len(device_id) < 8 or not game_pkg:
            self._send_json(400, {"ok": False, "message": "Invalid lease request."})
            return

        ts = now_epoch()
        lease_ttl = 180  # 3-minute one-time launch token (consumed on PUBG startup)
        with DB_LOCK:
            conn = get_db()
            try:
                ks = get_key_settings(conn)

                # 1. Admin Key — always allowed
                if is_admin_key_match(key_code, ks):
                    if not verify_stateless_session_key(session_key, "adm", key_code, device_id):
                        self._send_json(401, {"ok": False, "message": "Session expired. Please unlock again."})
                        return
                    exp = ts + lease_ttl
                    self._send_json(200, {"ok": True, "lease": sign_pak_lease(game_pkg, game_uid, exp), "expires_at": exp, "server_now": ts})
                    return

                # 2. Free Key
                if hmac.compare_digest(key_code, FREE_KEY_CODE):
                    if not ks["free_key_enabled"]:
                        self._send_json(403, {"ok": False, "disabled": True, "message": "Free key login is currently paused."})
                        return
                    if not verify_stateless_session_key(session_key, "free", FREE_KEY_CODE, device_id):
                        self._send_json(401, {"ok": False, "message": "Session expired. Please unlock again."})
                        return
                    exp = ts + lease_ttl
                    self._send_json(200, {"ok": True, "lease": sign_pak_lease(game_pkg, game_uid, exp), "expires_at": exp, "server_now": ts})
                    return

                # 3. Paid Key
                row = conn.execute("SELECT * FROM license_keys WHERE key_code = ?", (key_code,)).fetchone()
                if row is None:
                    self._send_json(401, {"ok": False, "message": "Invalid license key."})
                    return
                if not ks["paid_keys_enabled"]:
                    self._send_json(403, {"ok": False, "disabled": True, "message": "Paid keys are currently paused by admin."})
                    return
                if int(row["disabled"] or 0):
                    self._send_json(403, {"ok": False, "disabled": True, "message": "This key has been disabled by admin."})
                    return
                key_exp = int(row["expires_at"] or 0)
                if key_exp > 0 and key_exp <= ts:
                    self._send_json(403, {"ok": False, "expired": True, "message": "License key expired."})
                    return

                dev_lock = bool(int(row["device_lock"] if row["device_lock"] is not None else 1))
                if dev_lock:
                    if not row["session_key"] or not hmac.compare_digest(str(row["session_key"]), session_key):
                        self._send_json(401, {"ok": False, "message": "Session expired. Please unlock again."})
                        return
                    bound_dev = str(row["device_id"] or "")
                    if bound_dev and bound_dev != device_id:
                        self._send_json(403, {"ok": False, "message": "Device mismatch."})
                        return
                else:
                    if not verify_stateless_session_key(session_key, "paid", key_code, device_id):
                        self._send_json(401, {"ok": False, "message": "Session expired. Please unlock again."})
                        return

                exp = ts + lease_ttl
                self._send_json(200, {"ok": True, "lease": sign_pak_lease(game_pkg, game_uid, exp), "expires_at": exp, "server_now": ts})
            finally:
                conn.close()

    def _handle_submit_offsets(self, body: dict) -> None:
        raw_key = body.get("license_key") or body.get("key") or body.get("email") or ""
        key_code = normalize_key(str(raw_key))
        session_key = clean_field(str(body.get("session_key", "")), 96)
        device_id = clean_field(str(body.get("device_id", "")), 64)
        if not key_code or not session_key:
            self._send_json(401, {"ok": False, "message": "Active key session required."})
            return

        ts = now_epoch()
        authed = False
        with DB_LOCK:
            conn = get_db()
            try:
                ks = get_key_settings(conn)
                if is_admin_key_match(key_code, ks) and verify_stateless_session_key(session_key, "adm", key_code, device_id):
                    authed = True
                elif hmac.compare_digest(key_code, FREE_KEY_CODE) and ks["free_key_enabled"] and verify_stateless_session_key(session_key, "free", FREE_KEY_CODE, device_id):
                    authed = True
                else:
                    row = conn.execute("SELECT disabled, expires_at, device_lock, session_key FROM license_keys WHERE key_code = ?", (key_code,)).fetchone()
                    if row and not int(row["disabled"] or 0):
                        exp = int(row["expires_at"] or 0)
                        if exp == 0 or exp > ts:
                            dev_lock = bool(int(row["device_lock"] if row["device_lock"] is not None else 1))
                            if dev_lock and row["session_key"] and hmac.compare_digest(str(row["session_key"]), session_key):
                                authed = True
                            elif not dev_lock and verify_stateless_session_key(session_key, "paid", key_code, device_id):
                                authed = True
            finally:
                conn.close()

        if not authed:
            self._send_json(401, {"ok": False, "message": "Invalid or expired session."})
            return

        pkg = str(body.get("package_name", "")).strip()[:64]
        game_ver = str(body.get("game_version", "")).strip()[:32]
        if not pkg:
            self._send_json(400, {"ok": False, "message": "Missing package_name."})
            return

        payload = {
            "package_name": pkg,
            "game_version": game_ver,
            "abi": str(body.get("abi", "")).strip()[:32],
            "gengine": str(body.get("gengine", "")).strip()[:32],
            "gobjects": str(body.get("gobjects", "")).strip()[:32],
            "gnames": str(body.get("gnames", "")).strip()[:32],
            "lua_rvas": str(body.get("lua_rvas", "")).strip()[:4096],
            "submitted_by": key_code,
            "device_id": device_id[:32],
            "submitted_at": ts,
            "submitted_iso": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "raw_report": str(body.get("raw_report", "")).strip()[:16384],
        }
        ok, msg = push_github_offset_dump(pkg, game_ver or "unknown", payload)
        with DB_LOCK:
            conn = get_db()
            try:
                log_audit(conn, "client", "SUBMIT_OFFSETS", key_code, f"pkg={pkg} ver={game_ver} ok={ok}")
                conn.commit()
            finally:
                conn.close()
        self._send_json(200 if ok else 502, {"ok": ok, "message": msg})

    # ------------------------------------------------------------------
    # Admin API Endpoints (Key Management Only — No User Watching)
    # ------------------------------------------------------------------
    def _handle_admin_login(self, body: dict) -> None:
        client_ip = self._client_ip() or "unknown"
        ts = now_epoch()
        cutoff = ts - ADMIN_LOGIN_WINDOW_SEC

        with ADMIN_AUTH_LOCK:
            self._prune_admin_tokens_locked(ts)
            if len(ADMIN_LOGIN_ATTEMPTS) > 256:
                stale_ips = [ip for ip, arr in ADMIN_LOGIN_ATTEMPTS.items() if not arr or arr[-1] < cutoff]
                for ip in stale_ips:
                    ADMIN_LOGIN_ATTEMPTS.pop(ip, None)
            fails = [t for t in ADMIN_LOGIN_ATTEMPTS.get(client_ip, []) if t >= cutoff]
            ADMIN_LOGIN_ATTEMPTS[client_ip] = fails
            if len(fails) >= ADMIN_LOGIN_MAX_FAILS:
                retry_after = max(1, (fails[0] + ADMIN_LOGIN_WINDOW_SEC) - ts)
                self._send_json(429, {"ok": False, "retry_after": retry_after, "message": f"Too many failed attempts. Try again in {retry_after}s."})
                return

        pw = str(body.get("password", ""))
        if not hmac.compare_digest(pw, ADMIN_PASSWORD):
            with ADMIN_AUTH_LOCK:
                fails = [t for t in ADMIN_LOGIN_ATTEMPTS.get(client_ip, []) if t >= cutoff]
                fails.append(ts)
                ADMIN_LOGIN_ATTEMPTS[client_ip] = fails
                remaining = max(0, ADMIN_LOGIN_MAX_FAILS - len(fails))
            self._send_json(401, {"ok": False, "message": f"Invalid admin password ({remaining} attempts left)."})
            return

        tok = secrets.token_hex(32)
        with ADMIN_AUTH_LOCK:
            ADMIN_LOGIN_ATTEMPTS.pop(client_ip, None)
            ADMIN_TOKENS[tok] = ts + 86400
        self._send_json(200, {"ok": True, "token": tok, "lan_url": f"http://{get_lan_ip()}:{PORT}"})

    def _handle_admin_stats(self) -> None:
        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                rows = conn.execute("SELECT expires_at, disabled FROM license_keys").fetchall()
                ks = get_key_settings(conn)
            finally:
                conn.close()

        active = 0
        disabled = 0
        expired = 0
        for r in rows:
            st = compute_key_status(r, ts)
            if st == "active":
                active += 1
            elif st == "disabled":
                disabled += 1
            else:
                expired += 1

        self._send_json(
            200,
            {
                "ok": True,
                "server_now": ts,
                "lan_url": f"http://{get_lan_ip()}:{PORT}",
                "github_backup_enabled": github_backup_enabled(),
                "github_backup_repo": GITHUB_BACKUP_REPO if github_backup_enabled() else "",
                "key_settings": ks,
                "stats": {
                    "total_keys": len(rows),
                    "active_keys": active,
                    "disabled_keys": disabled,
                    "expired_keys": expired,
                },
            },
        )

    def _handle_admin_keys(self, q: str, status_filter: str) -> None:
        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                rows = conn.execute("SELECT * FROM license_keys ORDER BY id DESC").fetchall()
            finally:
                conn.close()

        keys = []
        for r in rows:
            st = compute_key_status(r, ts)
            if status_filter != "all" and st != status_filter:
                continue
            if (
                q
                and q not in r["key_code"].lower()
                and q not in str(r["notes"] or "").lower()
                and q not in str(r["device_id"] or "").lower()
            ):
                continue
            exp = int(r["expires_at"] or 0)
            rem = max(0, exp - ts) if exp > 0 else -1
            keys.append(
                {
                    "id": r["id"],
                    "key_code": r["key_code"],
                    "key_type": r["key_type"],
                    "status": st,
                    "expires_at": exp,
                    "remaining_sec": rem,
                    "disabled": bool(r["disabled"]),
                    "device_lock": bool(r["device_lock"]),
                    "device_id": r["device_id"],
                    "created_at": int(r["created_at"] or 0),
                    "last_used": int(r["last_used"] or 0),
                    "notes": r["notes"],
                }
            )
        self._send_json(200, {"ok": True, "server_now": ts, "keys": keys})

    def _handle_admin_create_key(self, body: dict) -> None:
        ts = now_epoch()
        ok_exp, exp, err_msg = parse_valid_until(body, ts)
        if not ok_exp:
            self._send_json(400, {"ok": False, "message": err_msg})
            return

        custom_key = normalize_key(str(body.get("custom_key", "")))
        notes = clean_field(str(body.get("notes", "")), 200)
        device_lock = 1 if body.get("device_lock", True) else 0
        try:
            count = max(1, min(20, int(body.get("count", 1) or 1)))
        except (TypeError, ValueError):
            count = 1
        if custom_key:
            count = 1
            if not KEY_RE.match(custom_key):
                self._send_json(400, {"ok": False, "message": "Custom key must be 4-64 chars (A-Z, 0-9, -, _)."})
                return
            if hmac.compare_digest(custom_key, FREE_KEY_CODE):
                self._send_json(400, {"ok": False, "message": "Cannot overwrite the built-in free key."})
                return

        created = []
        with DB_LOCK:
            conn = get_db()
            try:
                ks = get_key_settings(conn)
                if custom_key and is_admin_key_match(custom_key, ks):
                    self._send_json(400, {"ok": False, "message": "Cannot use the admin key as a paid key."})
                    return

                for _ in range(count):
                    code = custom_key
                    if not code:
                        for _attempt in range(12):
                            cand = generate_paid_key_code()
                            exists = conn.execute("SELECT 1 FROM license_keys WHERE key_code = ?", (cand,)).fetchone()
                            if not exists:
                                code = cand
                                break
                    else:
                        exists = conn.execute("SELECT 1 FROM license_keys WHERE key_code = ?", (code,)).fetchone()
                        if exists:
                            self._send_json(409, {"ok": False, "message": f"Key {code} already exists."})
                            return

                    conn.execute(
                        """INSERT INTO license_keys (key_code, key_type, expires_at, disabled, device_lock,
                           device_id, session_key, app_version, created_at, last_used, notes)
                           VALUES (?, 'paid', ?, 0, ?, '', '', '', ?, 0, ?)""",
                        (code, exp, device_lock, ts, notes),
                    )
                    created.append(code)

                exp_str = time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime(exp))
                log_audit(conn, "admin", "CREATE_KEY", created[0] if len(created) == 1 else f"{len(created)} keys", f"valid_until={exp_str} lock={device_lock}")
                conn.commit()
            finally:
                conn.close()

        trigger_auto_backup(f"create_key:{len(created)}")
        self._send_json(
            200,
            {
                "ok": True,
                "keys": created,
                "expires_at": exp,
                "message": f"Created {len(created)} paid key(s)!",
            },
        )

    def _handle_admin_toggle_key(self, body: dict) -> None:
        code = normalize_key(str(body.get("key_code", "")))
        disabled = 1 if body.get("disabled", True) else 0
        with DB_LOCK:
            conn = get_db()
            try:
                if disabled:
                    cur = conn.execute(
                        "UPDATE license_keys SET disabled = 1, session_key = '' WHERE key_code = ?",
                        (code,),
                    )
                else:
                    cur = conn.execute(
                        "UPDATE license_keys SET disabled = 0 WHERE key_code = ?",
                        (code,),
                    )
                if cur.rowcount == 0:
                    self._send_json(404, {"ok": False, "message": "Key not found."})
                    return
                log_audit(conn, "admin", "DISABLE_KEY" if disabled else "ENABLE_KEY", code, "")
                conn.commit()
            finally:
                conn.close()
        trigger_auto_backup(f"toggle:{code}")
        self._send_json(200, {"ok": True, "message": f"{'Stopped' if disabled else 'Enabled'} key {code}"})

    def _handle_admin_update_expiry(self, body: dict) -> None:
        code = normalize_key(str(body.get("key_code", "")))
        ts = now_epoch()
        ok_exp, exp, err_msg = parse_valid_until(body, ts)
        if not ok_exp:
            self._send_json(400, {"ok": False, "message": err_msg})
            return
        with DB_LOCK:
            conn = get_db()
            try:
                cur = conn.execute(
                    "UPDATE license_keys SET expires_at = ? WHERE key_code = ?",
                    (exp, code),
                )
                if cur.rowcount == 0:
                    self._send_json(404, {"ok": False, "message": "Key not found."})
                    return
                exp_str = time.strftime("%Y-%m-%d %H:%M UTC", time.gmtime(exp))
                log_audit(conn, "admin", "UPDATE_EXPIRY", code, f"valid_until={exp_str}")
                conn.commit()
            finally:
                conn.close()
        trigger_auto_backup(f"expiry:{code}")
        self._send_json(200, {"ok": True, "expires_at": exp, "message": f"Updated expiry for {code}"})

    def _handle_admin_reset_device(self, body: dict) -> None:
        code = normalize_key(str(body.get("key_code", "")))
        with DB_LOCK:
            conn = get_db()
            try:
                cur = conn.execute(
                    "UPDATE license_keys SET device_id = '', session_key = '' WHERE key_code = ?",
                    (code,),
                )
                if cur.rowcount == 0:
                    self._send_json(404, {"ok": False, "message": "Key not found."})
                    return
                log_audit(conn, "admin", "RESET_DEVICE", code, "Device lock cleared")
                conn.commit()
            finally:
                conn.close()
        trigger_auto_backup(f"reset_dev:{code}")
        self._send_json(200, {"ok": True, "message": f"Device lock reset for {code}"})

    def _handle_admin_delete_key(self, body: dict) -> None:
        code = normalize_key(str(body.get("key_code", "")))
        with DB_LOCK:
            conn = get_db()
            try:
                cur = conn.execute("DELETE FROM license_keys WHERE key_code = ?", (code,))
                if cur.rowcount == 0:
                    self._send_json(404, {"ok": False, "message": "Key not found."})
                    return
                log_audit(conn, "admin", "DELETE_KEY", code, "")
                conn.commit()
            finally:
                conn.close()
        trigger_auto_backup(f"delete:{code}")
        self._send_json(200, {"ok": True, "message": f"Deleted key {code}"})

    def _handle_admin_key_settings(self, body: dict) -> None:
        ts = now_epoch()
        updates = {}
        for k in ("free_key_enabled", "paid_keys_enabled"):
            if k in body:
                v = body[k]
                b = v if isinstance(v, bool) else (str(v).strip().lower() in ("1", "true", "yes", "on"))
                updates[k] = "1" if b else "0"
        if "admin_key" in body:
            ak = normalize_key(str(body.get("admin_key", "")))
            if not ak or not KEY_RE.match(ak):
                self._send_json(400, {"ok": False, "message": "Admin key must be 4-64 chars (A-Z, 0-9, -, _)."})
                return
            if hmac.compare_digest(ak, FREE_KEY_CODE):
                self._send_json(400, {"ok": False, "message": "Admin key cannot match the free key."})
                return
            updates["admin_key"] = ak

        if not updates:
            self._send_json(400, {"ok": False, "message": "No valid key settings provided."})
            return

        with DB_LOCK:
            conn = get_db()
            try:
                for k, v in updates.items():
                    conn.execute(
                        """INSERT INTO app_settings (key, value, updated_at) VALUES (?, ?, ?)
                           ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at""",
                        (k, v, ts),
                    )
                detail = ", ".join(
                    f"{k}={'[UPDATED]' if k == 'admin_key' else ('ON' if v == '1' else 'OFF')}"
                    for k, v in updates.items()
                )
                log_audit(conn, "admin", "KEY_SETTINGS", "", detail)
                conn.commit()
                ks = get_key_settings(conn)
            finally:
                conn.close()
        trigger_auto_backup("key_settings")
        self._send_json(200, {"ok": True, "key_settings": ks, "message": "Key settings updated!"})

    def _handle_admin_update_app_config(self, body: dict) -> None:
        ts = now_epoch()
        updates = {}
        for k in DEFAULT_APP_CONFIG.keys():
            if k in body:
                v = body[k]
                updates[k] = v if isinstance(v, bool) else (str(v).strip().lower() in ("1", "true", "yes", "on"))
        if not updates:
            self._send_json(400, {"ok": False, "message": "No valid config keys provided."})
            return

        with DB_LOCK:
            conn = get_db()
            try:
                for k, val in updates.items():
                    conn.execute(
                        """INSERT INTO app_settings (key, value, updated_at) VALUES (?, ?, ?)
                           ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at""",
                        (k, "1" if val else "0", ts),
                    )
                detail = ", ".join(f"{k}={'UNLOCK' if v else 'LOCK'}" for k, v in updates.items())
                log_audit(conn, "admin", "APP_CONFIG", "", detail)
                conn.commit()
                cfg = get_app_config(conn)
            finally:
                conn.close()

        trigger_auto_backup("app_config")
        self._send_json(200, {"ok": True, "config": cfg, "message": "App lock controls updated!"})

    def _handle_admin_get_shield_rules(self) -> None:
        with DB_LOCK:
            conn = get_db()
            try:
                rules = get_shield_rules(conn)
            finally:
                conn.close()
        self._send_json(200, {"ok": True, "shield_rules": rules})

    def _handle_admin_update_shield_rules(self, body: dict) -> None:
        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                cur = get_shield_rules(conn)
                next_ver = int(cur.get("version", 1)) + 1
                merged = dict(cur)
                for k in ("domains", "ips", "deny_tcp_ports", "deny_udp_ports", "lua_packets", "force_dot_quic"):
                    if k in body:
                        merged[k] = body[k]
                clean = sanitize_shield_rules(merged, next_ver)
                clean["version"] = next_ver
                conn.execute(
                    """INSERT INTO app_settings (key, value, updated_at) VALUES (?, ?, ?)
                       ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at""",
                    (SHIELD_RULES_SETTING_KEY, json.dumps(clean), ts),
                )
                log_audit(conn, "admin", "SHIELD_RULES", "", f"v{next_ver}")
                conn.commit()
            finally:
                conn.close()
        trigger_auto_backup("shield_rules")
        self._send_json(200, {"ok": True, "shield_rules": clean, "message": f"OTA Shield Rules v{next_ver} pushed live!"})

    def _handle_admin_backup(self, as_download: bool) -> None:
        snap = build_backup_snapshot()
        raw = json.dumps(snap, indent=2).encode("utf-8")
        stamp = time.strftime("%Y%m%d_%H%M%S", time.gmtime(snap["exported_at"]))
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        if as_download:
            self.send_header("Content-Disposition", f'attachment; filename="cryonex_backup_{stamp}.json"')
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(raw)

    def _handle_admin_restore(self, body: dict) -> None:
        mode = str(body.get("mode", "merge")).strip().lower()
        if mode not in ("merge", "replace"):
            mode = "merge"
        snapshot = body.get("snapshot") if isinstance(body.get("snapshot"), dict) else body
        ok, msg, stats = restore_backup_snapshot(snapshot, mode=mode)
        self._send_json(200 if ok else 400, {"ok": ok, "message": msg, "restored": stats})

    def _handle_admin_backup_github(self) -> None:
        ok, msg = push_github_backup(reason="manual", force=True)
        self._send_json(200 if ok else 400, {"ok": ok, "message": msg})

    def _handle_admin_restore_github(self) -> None:
        ok, msg, snap = fetch_github_backup()
        if not ok:
            self._send_json(400, {"ok": False, "message": msg})
            return
        r_ok, r_msg, stats = restore_backup_snapshot(snap, mode="merge")
        self._send_json(200 if r_ok else 400, {"ok": r_ok, "message": r_msg, "restored": stats})

    def _handle_admin_logs(self) -> None:
        with DB_LOCK:
            conn = get_db()
            try:
                rows = conn.execute("SELECT * FROM audit_logs ORDER BY id DESC LIMIT 120").fetchall()
            finally:
                conn.close()
        logs = [dict(r) for r in rows]
        self._send_json(200, {"ok": True, "logs": logs})


def main() -> None:
    if "--gen-ed25519" in sys.argv:
        seed = secrets.token_bytes(32)
        pub = ed25519_pubkey_from_seed(seed)
        c_arr = ", ".join(f"0x{b:02X}" for b in pub)
        print("CRYONEX_ED25519_PRIV (set ONLY in Altare env vars, NEVER commit to git):")
        print(f"  {seed.hex()}")
        print("\nED25519_PUBKEY (paste into CryonexApp/jni/auth_config.h):")
        print(f"  inline constexpr uint8_t ED25519_PUBKEY[32] = {{ {c_arr} }};")
        return

    if not ADMIN_PASSWORD:
        print("ERROR: Set CRYONEX_ADMIN_PASS environment variable before starting.", file=sys.stderr)
        sys.exit(1)
    if len(HMAC_KEY) != 32:
        print("ERROR: Set CRYONEX_HMAC_SECRET (64 hex chars) environment variable before starting.", file=sys.stderr)
        sys.exit(1)
    init_db()
    auto_restore_from_github_if_empty()
    srv = CryonexHTTPServer((HOST, PORT), CryonexHandler)
    print("=" * 62)
    print("  CRYONEX V1.8.5 KEY AUTH SERVER & ADMIN PANEL")
    print("=" * 62)
    print(f"  Listening : {HOST}:{PORT}")
    print(f"  Database  : {DB_PATH}")
    print(f"  Free Key  : {FREE_KEY_CODE} (always active)")
    print(f"  Ed25519   : {'ENABLED (pub=' + ED25519_PUBKEY.hex()[:12] + '...)' if len(ED25519_SEED) == 32 else 'STANDBY (HMAC-SHA256 active)'}")
    print(f"  GH Backup : {'ENABLED (' + GITHUB_BACKUP_REPO + '/' + GITHUB_BACKUP_PATH + ')' if github_backup_enabled() else 'DISABLED'}")
    print("=" * 62)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\nShutting down Cryonex Auth Server...")
    finally:
        srv.server_close()


if __name__ == "__main__":
    main()
