#!/usr/bin/env python3
"""
Cryonex V1.6 Auth & Subscription Server + PC Admin Panel
Zero external dependencies (Python 3 stdlib only: http.server, sqlite3, hmac, hashlib, secrets).
"""
import base64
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
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

APP_DIR = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.environ.get("CRYONEX_DB_PATH", "/data/cryonex.db")
HOST = os.environ.get("CRYONEX_HOST", "0.0.0.0")
PORT = int(os.environ.get("SERVER_PORT", os.environ.get("PORT", os.environ.get("CRYONEX_PORT", "8787"))))
ADMIN_PASSWORD = os.environ.get("CRYONEX_ADMIN_PASS", "").strip()
TRIAL_DAYS = 7

# Email OTP Verification — supports Resend + Brevo with automatic failover
RESEND_API_KEY = os.environ.get("RESEND_API_KEY", "").strip()
RESEND_FROM_EMAIL = os.environ.get("RESEND_FROM_EMAIL", "Cryonex Auth <onboarding@resend.dev>").strip()
BREVO_API_KEY = os.environ.get("BREVO_API_KEY", "").strip()
BREVO_FROM_EMAIL = os.environ.get("BREVO_FROM_EMAIL", "").strip()
OTP_PROVIDER = os.environ.get("CRYONEX_OTP_PROVIDER", "resend").strip().lower()  # "resend" or "brevo"
OTP_TTL_SECONDS = int(os.environ.get("CRYONEX_OTP_TTL", "600"))
OTP_COOLDOWN_SECONDS = int(os.environ.get("CRYONEX_OTP_COOLDOWN", "60"))
OTP_MAX_ATTEMPTS = 5

# Automatic Private GitHub Repo DB Backup + Auto-Restore on Empty DB Boot
GITHUB_BACKUP_TOKEN = os.environ.get("GITHUB_BACKUP_TOKEN", "").strip()
GITHUB_BACKUP_REPO = os.environ.get("GITHUB_BACKUP_REPO", "").strip()  # e.g. "choppe2002/cryonex-backups"
GITHUB_BACKUP_PATH = os.environ.get("GITHUB_BACKUP_PATH", "cryonex_backup.json").strip().lstrip("/") or "cryonex_backup.json"
GITHUB_BACKUP_BRANCH = os.environ.get("GITHUB_BACKUP_BRANCH", "main").strip() or "main"
GITHUB_BACKUP_COOLDOWN = int(os.environ.get("CRYONEX_BACKUP_COOLDOWN", "20"))
_GH_BACKUP_LOCK = threading.Lock()
_LAST_GH_BACKUP_TS = 0
_GH_BACKUP_DEFERRED = False


def otp_enabled() -> bool:
    return bool(RESEND_API_KEY or BREVO_API_KEY)


def github_backup_enabled() -> bool:
    return bool(GITHUB_BACKUP_TOKEN and GITHUB_BACKUP_REPO and "/" in GITHUB_BACKUP_REPO)


def parse_sender_name_email(raw: str) -> tuple:
    s = (raw or "").strip()
    m = re.match(r"^(.*?)<([^<>@\s]+@[^<>@\s]+)>$", s)
    if m:
        name = m.group(1).strip().strip('"') or "Cryonex Auth"
        return name, m.group(2).strip()
    if "@" in s:
        return "Cryonex Auth", s
    return "Cryonex Auth", "noreply@digispot.web.id"

DEFAULT_ALLOWED_DOMAINS = {
    "gmail.com", "googlemail.com",
    "outlook.com", "hotmail.com", "live.com", "msn.com",
    "yahoo.com", "ymail.com", "rocketmail.com",
    "icloud.com", "me.com", "mac.com",
    "proton.me", "protonmail.com",
    "zoho.com", "gmx.com", "mail.com", "yandex.com",
}
_ENV_DOMAINS = os.environ.get("CRYONEX_ALLOWED_DOMAINS", "").strip()
if _ENV_DOMAINS == "*":
    ALLOWED_EMAIL_DOMAINS = {"*"}
elif _ENV_DOMAINS:
    ALLOWED_EMAIL_DOMAINS = {d.strip().lower() for d in _ENV_DOMAINS.split(",") if d.strip()}
else:
    ALLOWED_EMAIL_DOMAINS = DEFAULT_ALLOWED_DOMAINS

# Provided via encrypted environment variable (must match CryonexApp/jni/auth_config.h)
_HMAC_HEX = os.environ.get("CRYONEX_HMAC_SECRET", "").strip()
HMAC_KEY = bytes.fromhex(_HMAC_HEX) if len(_HMAC_HEX) == 64 else b""

# Optional asymmetric Ed25519 signing seed (64 hex chars = 32-byte RFC 8032 private seed).
# When configured, v1.6.23+ clients receive unforgeable Ed25519 tokens (`ed2:<b64url>`);
# legacy clients automatically continue receiving HMAC-SHA256 tokens during OTA rollout.
_ED25519_HEX = os.environ.get("CRYONEX_ED25519_PRIV", "").strip()
ED25519_SEED = bytes.fromhex(_ED25519_HEX) if len(_ED25519_HEX) == 64 else b""

EMAIL_RE = re.compile(r"^[a-z0-9._%+\-]+@[a-z0-9.\-]+\.[a-z]{2,}$")
DB_LOCK = threading.Lock()
ADMIN_TOKENS = {}  # token -> expiry_epoch
ADMIN_AUTH_LOCK = threading.Lock()
ADMIN_LOGIN_ATTEMPTS = {}  # client_ip -> list[failure_epoch]
ADMIN_LOGIN_MAX_FAILS = 5
ADMIN_LOGIN_WINDOW_SEC = 900  # 15 minutes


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
    "game_kr": False,
    "game_bgmi": False,
    "game_vn": False,
    "game_tw": False,
}

SHIELD_RULES_SETTING_KEY = "shield_rules_json"

DEFAULT_SHIELD_RULES = {
    "version": 1,
    "domains": [
        "android.bugly.qq.com",
        "rqd.uu.qq.com",
        "crashsight.qq.com",
        "telemetry.crashsight.qq.com",
        "beacon.qq.com",
        "h.trace.qq.com",
        "otheve.beacon.qq.com",
        "othstr.beacon.qq.com",
    ],
    "ips": [],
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
    with DB_LOCK:
        conn = get_db()
        try:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS users (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    email TEXT UNIQUE NOT NULL,
                    password_hash TEXT NOT NULL DEFAULT '',
                    salt TEXT NOT NULL DEFAULT '',
                    device_id TEXT NOT NULL DEFAULT '',
                    plan TEXT NOT NULL DEFAULT 'none',
                    expires_at INTEGER NOT NULL DEFAULT 0,
                    banned INTEGER NOT NULL DEFAULT 0,
                    session_key TEXT NOT NULL DEFAULT '',
                    app_version TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    last_seen INTEGER NOT NULL DEFAULT 0,
                    notes TEXT NOT NULL DEFAULT '',
                    exec_mode TEXT NOT NULL DEFAULT '',
                    game_client TEXT NOT NULL DEFAULT '',
                    play_state TEXT NOT NULL DEFAULT 'offline',
                    last_heartbeat INTEGER NOT NULL DEFAULT 0,
                    matches_played INTEGER NOT NULL DEFAULT 0,
                    shield_active INTEGER NOT NULL DEFAULT 0,
                    shield_blocked INTEGER NOT NULL DEFAULT 0,
                    live_players INTEGER NOT NULL DEFAULT 0
                );

                CREATE TABLE IF NOT EXISTS used_trial_devices (
                    device_id TEXT PRIMARY KEY,
                    first_email TEXT NOT NULL,
                    claimed_at INTEGER NOT NULL
                );

                CREATE TABLE IF NOT EXISTS audit_logs (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts INTEGER NOT NULL,
                    actor TEXT NOT NULL,
                    action TEXT NOT NULL,
                    target_email TEXT NOT NULL DEFAULT '',
                    detail TEXT NOT NULL DEFAULT ''
                );

                CREATE TABLE IF NOT EXISTS email_otps (
                    email TEXT PRIMARY KEY,
                    code_hash TEXT NOT NULL,
                    device_id TEXT NOT NULL,
                    expires_at INTEGER NOT NULL,
                    sent_at INTEGER NOT NULL,
                    attempts INTEGER NOT NULL DEFAULT 0
                );

                CREATE TABLE IF NOT EXISTS app_settings (
                    key TEXT PRIMARY KEY,
                    value TEXT NOT NULL,
                    updated_at INTEGER NOT NULL DEFAULT 0
                );

                CREATE INDEX IF NOT EXISTS idx_users_email ON users(email);
                CREATE INDEX IF NOT EXISTS idx_users_device ON users(device_id);
                CREATE INDEX IF NOT EXISTS idx_otps_device ON email_otps(device_id);
                """
            )
            # Zero-downtime column migrations for existing SQLite databases
            existing_cols = {row[1] for row in conn.execute("PRAGMA table_info(users)").fetchall()}
            migrations = [
                ("exec_mode", "TEXT NOT NULL DEFAULT ''"),
                ("game_client", "TEXT NOT NULL DEFAULT ''"),
                ("play_state", "TEXT NOT NULL DEFAULT 'offline'"),
                ("last_heartbeat", "INTEGER NOT NULL DEFAULT 0"),
                ("matches_played", "INTEGER NOT NULL DEFAULT 0"),
                ("shield_active", "INTEGER NOT NULL DEFAULT 0"),
                ("shield_blocked", "INTEGER NOT NULL DEFAULT 0"),
                ("live_players", "INTEGER NOT NULL DEFAULT 0"),
            ]
            for col_name, col_def in migrations:
                if col_name not in existing_cols:
                    conn.execute(f"ALTER TABLE users ADD COLUMN {col_name} {col_def}")
            conn.commit()
        finally:
            conn.close()


def hash_password(password: str, salt_hex: str) -> str:
    dk = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), bytes.fromhex(salt_hex), 120_000)
    return dk.hex()


def verify_password(password: str, salt_hex: str, stored_hash: str) -> bool:
    if not salt_hex or not stored_hash:
        return False
    calc = hash_password(password, salt_hex)
    return hmac.compare_digest(calc, stored_hash)


def clean_field(s: str, max_len: int) -> str:
    return (s or "").replace("|", "").replace("\r", "").replace("\n", "").strip()[:max_len]


def canonicalize_email(email: str) -> str:
    em = clean_field(email.lower(), 96)
    if "@" not in em:
        return em
    local, domain = em.rsplit("@", 1)
    if domain in ("gmail.com", "googlemail.com"):
        domain = "gmail.com"
        if "+" in local:
            local = local.split("+", 1)[0]
        local = local.replace(".", "")
    return f"{local}@{domain}"


def validate_email_policy(email: str) -> tuple:
    if not EMAIL_RE.match(email):
        return False, "Enter a valid email address."
    local, domain = email.rsplit("@", 1)
    if "*" not in ALLOWED_EMAIL_DOMAINS and domain not in ALLOWED_EMAIL_DOMAINS:
        return False, "Use a real email provider (Gmail, Outlook, Yahoo, iCloud, or Proton)."
    alnum = re.sub(r"[^a-z0-9]", "", local)
    if len(alnum) < 3 or (len(alnum) >= 4 and len(set(alnum)) <= 2):
        return False, "Please enter your real email address."
    return True, ""


def hash_otp(email: str, code: str) -> str:
    key = HMAC_KEY if HMAC_KEY else b"cryonex-otp-fallback"
    return hmac.new(key, f"otp:{email.lower()}:{code}".encode("utf-8"), hashlib.sha256).hexdigest()


def format_remaining_human(sec: int) -> str:
    if sec <= 0:
        return "expired"
    days = sec // 86400
    hrs = (sec % 86400) // 3600
    mins = (sec % 3600) // 60
    if days > 0:
        return f"{days}d {hrs}h left"
    if hrs > 0:
        return f"{hrs}h {mins}m left"
    return f"{max(1, mins)}m left"


def get_device_trial_hint(conn: sqlite3.Connection, device_id: str, ts: int) -> dict:
    if not device_id or len(device_id) < 8:
        return {
            "has_prior_trial": False,
            "trial_active": False,
            "hint_email": "",
            "hint_remaining": "",
            "hint_message": "",
        }

    trial_row = conn.execute(
        "SELECT first_email, claimed_at FROM used_trial_devices WHERE device_id = ?",
        (device_id,),
    ).fetchone()

    active_row = None
    if trial_row is not None:
        first_user = conn.execute(
            "SELECT email, plan, expires_at, banned FROM users WHERE email = ?",
            (trial_row["first_email"],),
        ).fetchone()
        if first_user is not None and not first_user["banned"] and int(first_user["expires_at"]) > ts:
            active_row = first_user

    if active_row is None:
        other_active = conn.execute(
            "SELECT email, plan, expires_at, banned FROM users WHERE device_id = ? AND banned = 0 AND expires_at > ? ORDER BY expires_at DESC LIMIT 1",
            (device_id, ts),
        ).fetchone()
        if other_active is not None:
            active_row = other_active

    if active_row is not None:
        hint_email = active_row["email"]
        rem_str = format_remaining_human(int(active_row["expires_at"]) - ts)
        msg = f"Trial already claimed on this device under {hint_email} ({rem_str}). Sign in with that email."
        return {
            "has_prior_trial": True,
            "trial_active": True,
            "hint_email": hint_email,
            "hint_remaining": rem_str,
            "hint_message": msg,
        }

    if trial_row is not None:
        hint_email = trial_row["first_email"]
        msg = f"Free trial already claimed on this device under {hint_email}. Purchase a plan on Telegram."
        return {
            "has_prior_trial": True,
            "trial_active": False,
            "hint_email": hint_email,
            "hint_remaining": "",
            "hint_message": msg,
        }

    return {
        "has_prior_trial": False,
        "trial_active": False,
        "hint_email": "",
        "hint_remaining": "",
        "hint_message": "",
    }


def build_otp_email_bodies(code: str) -> tuple:
    html_body = (
        "<div style='font-family:Segoe UI,Arial,sans-serif;background:#070a12;color:#f1f5f9;"
        "padding:28px;border-radius:12px;max-width:460px;margin:auto;border:1px solid #1e2c49;'>"
        "<h2 style='margin:0 0 8px;color:#38bdf8;letter-spacing:2px;'>CRYONEX</h2>"
        "<p style='color:#94a3b8;font-size:14px;margin:0 0 20px;'>Use the 6-digit verification code below to complete your account registration:</p>"
        f"<div style='background:#0e1424;border:1px solid #38bdf8;border-radius:10px;padding:16px;text-align:center;"
        f"font-size:32px;font-weight:800;letter-spacing:10px;color:#ffffff;'>{code}</div>"
        "<p style='color:#94a3b8;font-size:12px;margin:18px 0 0;'>This code expires in 10 minutes. If you did not request this, ignore this email.</p>"
        "</div>"
    )
    text_body = f"CRYONEX Verification Code: {code}\n\nThis code expires in 10 minutes."
    return html_body, text_body


def send_otp_via_resend(to_email: str, code: str) -> tuple:
    if not RESEND_API_KEY:
        return False, "Resend API key not configured."

    html_body, text_body = build_otp_email_bodies(code)
    payload = json.dumps(
        {
            "from": RESEND_FROM_EMAIL,
            "to": [to_email],
            "subject": f"Cryonex Verification Code: {code}",
            "html": html_body,
            "text": text_body,
        }
    ).encode("utf-8")

    req = urllib.request.Request(
        "https://api.resend.com/emails",
        data=payload,
        method="POST",
        headers={
            "Authorization": f"Bearer {RESEND_API_KEY}",
            "Content-Type": "application/json",
            "User-Agent": "CryonexAuth/1.6",
        },
    )
    try:
        ctx = ssl.create_default_context()
        with urllib.request.urlopen(req, timeout=12, context=ctx) as resp:
            status = getattr(resp, "status", 200)
            if 200 <= status < 300:
                return True, ""
            return False, f"Resend returned HTTP {status}."
    except urllib.error.HTTPError as e:
        err_body = ""
        try:
            err_body = e.read().decode("utf-8", errors="replace")[:300]
        except Exception:
            pass
        sys.stderr.write(f"[RESEND ERROR] HTTP {e.code} to={to_email}: {err_body}\n")
        sys.stderr.flush()
        if e.code == 403:
            return False, "Email sender domain not verified on Resend."
        if e.code == 429:
            return False, "Resend rate limit reached."
        return False, "Failed to send verification email via Resend."
    except Exception as e:
        sys.stderr.write(f"[RESEND EXCEPTION] to={to_email}: {e}\n")
        sys.stderr.flush()
        return False, "Resend temporarily unreachable."


def send_otp_via_brevo(to_email: str, code: str) -> tuple:
    if not BREVO_API_KEY:
        return False, "Brevo API key not configured."

    html_body, text_body = build_otp_email_bodies(code)
    sender_name, sender_email = parse_sender_name_email(BREVO_FROM_EMAIL or RESEND_FROM_EMAIL)
    payload = json.dumps(
        {
            "sender": {"name": sender_name, "email": sender_email},
            "to": [{"email": to_email}],
            "subject": f"Cryonex Verification Code: {code}",
            "htmlContent": html_body,
            "textContent": text_body,
        }
    ).encode("utf-8")

    req = urllib.request.Request(
        "https://api.brevo.com/v3/smtp/email",
        data=payload,
        method="POST",
        headers={
            "api-key": BREVO_API_KEY,
            "Content-Type": "application/json",
            "Accept": "application/json",
            "User-Agent": "CryonexAuth/1.6",
        },
    )
    try:
        ctx = ssl.create_default_context()
        with urllib.request.urlopen(req, timeout=12, context=ctx) as resp:
            status = getattr(resp, "status", 200)
            if 200 <= status < 300:
                return True, ""
            return False, f"Brevo returned HTTP {status}."
    except urllib.error.HTTPError as e:
        err_body = ""
        try:
            err_body = e.read().decode("utf-8", errors="replace")[:300]
        except Exception:
            pass
        sys.stderr.write(f"[BREVO ERROR] HTTP {e.code} to={to_email}: {err_body}\n")
        sys.stderr.flush()
        if e.code in (401, 403):
            return False, "Brevo API key or sender not verified."
        if e.code == 429:
            return False, "Brevo rate limit reached."
        return False, "Failed to send verification email via Brevo."
    except Exception as e:
        sys.stderr.write(f"[BREVO EXCEPTION] to={to_email}: {e}\n")
        sys.stderr.flush()
        return False, "Brevo temporarily unreachable."


def send_otp_email(to_email: str, code: str) -> tuple:
    """Send 6-digit OTP via primary provider with automatic failover to backup provider."""
    providers = []
    if OTP_PROVIDER == "brevo":
        if BREVO_API_KEY:
            providers.append(("brevo", send_otp_via_brevo))
        if RESEND_API_KEY:
            providers.append(("resend", send_otp_via_resend))
    else:
        if RESEND_API_KEY:
            providers.append(("resend", send_otp_via_resend))
        if BREVO_API_KEY:
            providers.append(("brevo", send_otp_via_brevo))

    if not providers:
        return False, "OTP service not configured on server.", ""

    last_err = "Failed to send verification email."
    for pname, fn in providers:
        ok, err = fn(to_email, code)
        if ok:
            return True, "", pname
        last_err = err
        sys.stderr.write(f"[OTP FAILOVER] provider={pname} failed for {to_email}: {err}\n")
        sys.stderr.flush()
    return False, last_err, ""


def sign_token(email: str, device_id: str, plan: str, expires_at: int, server_now: int, prefer_ed25519: bool = False) -> str:
    """
    Matches CryonexApp/jni/auth_crypto.h VerifySignedToken() byte-for-byte:
      - Ed25519 (when CRYONEX_ED25519_PRIV is set & client requests ed25519):
          email|deviceId|plan|expiresAt|serverNow|nonce|ed2:<86-char-b64url>
      - Legacy HMAC-SHA256 fallback:
          email|deviceId|plan|expiresAt|serverNow|nonce|hmacHex64
    """
    em = clean_field(email.lower(), 64)
    dev = clean_field(device_id, 64)
    pl = clean_field(plan, 20) or "pro"
    nonce = secrets.token_hex(6)  # 12 hex chars
    payload = f"{em}|{dev}|{pl}|{int(expires_at)}|{int(server_now)}|{nonce}"
    if prefer_ed25519 and len(ED25519_SEED) == 32:
        raw_sig = ed25519_sign(ED25519_SEED, payload.encode("utf-8"))
        b64_sig = base64.urlsafe_b64encode(raw_sig).decode("ascii").rstrip("=")
        return f"{payload}|ed2:{b64_sig}"
    sig = hmac.new(HMAC_KEY, payload.encode("utf-8"), hashlib.sha256).hexdigest()
    return f"{payload}|{sig}"


def log_audit(conn: sqlite3.Connection, actor: str, action: str, target_email: str = "", detail: str = "") -> None:
    conn.execute(
        "INSERT INTO audit_logs (ts, actor, action, target_email, detail) VALUES (?, ?, ?, ?, ?)",
        (now_epoch(), actor, action, target_email, detail[:250]),
    )


def get_app_config(conn: sqlite3.Connection) -> dict:
    cfg = dict(DEFAULT_APP_CONFIG)
    rows = conn.execute("SELECT key, value FROM app_settings").fetchall()
    for r in rows:
        k = r["key"]
        if k in cfg:
            cfg[k] = str(r["value"]).strip().lower() in ("1", "true", "yes", "on")
    return cfg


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
        doms = []
        seen = set()
        for d in raw["domains"]:
            s = re.sub(r"[^a-zA-Z0-9._-]", "", str(d or "").strip().lower())
            if len(s) >= 4 and "." in s and s not in seen:
                seen.add(s)
                doms.append(s[:128])
        res["domains"] = doms[:64]
    if isinstance(raw.get("ips"), list):
        ips = []
        seen = set()
        for ip in raw["ips"]:
            s = re.sub(r"[^0-9a-fA-F.:/]", "", str(ip or "").strip())
            if s and len(s) <= 64 and s not in seen:
                seen.add(s)
                ips.append(s)
        res["ips"] = ips[:64]
    for key in ("deny_tcp_ports", "deny_udp_ports"):
        if isinstance(raw.get(key), list):
            ports = []
            seen = set()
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
        pkts = []
        seen = set()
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
            users = [dict(r) for r in conn.execute("SELECT * FROM users ORDER BY id ASC").fetchall()]
            trials = [dict(r) for r in conn.execute("SELECT * FROM used_trial_devices ORDER BY claimed_at ASC").fetchall()]
            settings = [dict(r) for r in conn.execute("SELECT * FROM app_settings ORDER BY key ASC").fetchall()]
        finally:
            conn.close()

    active_paid = 0
    active_trial = 0
    for u in users:
        st = compute_user_status(u, ts)
        if st == "active":
            active_paid += 1
        elif st == "trial":
            active_trial += 1

    return {
        "ok": True,
        "format": "cryonex-backup-v1",
        "exported_at": ts,
        "summary": {
            "total_users": len(users),
            "active_paid": active_paid,
            "active_trial": active_trial,
            "trial_devices": len(trials),
            "app_settings": len(settings),
        },
        "users": users,
        "used_trial_devices": trials,
        "app_settings": settings,
    }


def restore_backup_snapshot(payload: dict, mode: str = "merge") -> tuple:
    if not isinstance(payload, dict) or payload.get("format") != "cryonex-backup-v1":
        return False, "Invalid backup file (expected cryonex-backup-v1 JSON).", {}

    users = payload.get("users")
    trials = payload.get("used_trial_devices", [])
    settings = payload.get("app_settings", [])
    if not isinstance(users, list) or not isinstance(trials, list) or not isinstance(settings, list):
        return False, "Backup file structure is corrupted.", {}

    replace_all = (mode == "replace")
    restored_users = 0
    restored_trials = 0
    restored_settings = 0
    ts = now_epoch()

    with DB_LOCK:
        conn = get_db()
        try:
            conn.execute("BEGIN IMMEDIATE")
            if replace_all:
                conn.execute("DELETE FROM users")
                conn.execute("DELETE FROM used_trial_devices")
                conn.execute("DELETE FROM app_settings")

            for u in users:
                if not isinstance(u, dict):
                    continue
                email = clean_field(str(u.get("email", "")).lower(), 96)
                if not email or "@" not in email:
                    continue
                conn.execute(
                    """INSERT INTO users (email, password_hash, salt, device_id, plan, expires_at,
                       banned, session_key, app_version, created_at, last_seen, notes,
                       exec_mode, game_client, matches_played)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                       ON CONFLICT(email) DO UPDATE SET
                           password_hash = excluded.password_hash,
                           salt = excluded.salt,
                           device_id = excluded.device_id,
                           plan = excluded.plan,
                           expires_at = excluded.expires_at,
                           banned = excluded.banned,
                           session_key = excluded.session_key,
                           app_version = excluded.app_version,
                           created_at = excluded.created_at,
                           last_seen = excluded.last_seen,
                           notes = excluded.notes,
                           exec_mode = CASE WHEN excluded.exec_mode != '' THEN excluded.exec_mode ELSE users.exec_mode END,
                           game_client = CASE WHEN excluded.game_client != '' THEN excluded.game_client ELSE users.game_client END,
                           matches_played = MAX(users.matches_played, excluded.matches_played)""",
                    (
                        email,
                        str(u.get("password_hash", "")),
                        str(u.get("salt", "")),
                        clean_field(str(u.get("device_id", "")), 64),
                        clean_field(str(u.get("plan", "none")), 20),
                        int(u.get("expires_at", 0) or 0),
                        1 if u.get("banned") else 0,
                        clean_field(str(u.get("session_key", "")), 96),
                        clean_field(str(u.get("app_version", "")), 16),
                        int(u.get("created_at", ts) or ts),
                        int(u.get("last_seen", 0) or 0),
                        clean_field(str(u.get("notes", "")), 200),
                        clean_field(str(u.get("exec_mode", "")), 16),
                        clean_field(str(u.get("game_client", "")), 16),
                        max(0, int(u.get("matches_played", 0) or 0)),
                    ),
                )
                restored_users += 1

            for t in trials:
                if not isinstance(t, dict):
                    continue
                dev = clean_field(str(t.get("device_id", "")), 64)
                first_em = clean_field(str(t.get("first_email", "")).lower(), 96)
                if not dev or not first_em:
                    continue
                conn.execute(
                    """INSERT INTO used_trial_devices (device_id, first_email, claimed_at)
                       VALUES (?, ?, ?)
                       ON CONFLICT(device_id) DO UPDATE SET
                           first_email = excluded.first_email,
                           claimed_at = excluded.claimed_at""",
                    (dev, first_em, int(t.get("claimed_at", ts) or ts)),
                )
                restored_trials += 1

            for s in settings:
                if not isinstance(s, dict):
                    continue
                k = str(s.get("key", "")).strip()
                if k == SHIELD_RULES_SETTING_KEY:
                    try:
                        parsed_sr = json.loads(str(s.get("value", "{}")))
                        clean_sr = sanitize_shield_rules(parsed_sr, int(parsed_sr.get("version", 1) or 1))
                        conn.execute(
                            """INSERT INTO app_settings (key, value, updated_at)
                               VALUES (?, ?, ?)
                               ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at""",
                            (k, json.dumps(clean_sr), int(s.get("updated_at", ts) or ts)),
                        )
                        restored_settings += 1
                    except Exception:
                        pass
                    continue
                if k not in DEFAULT_APP_CONFIG:
                    continue
                v = "1" if str(s.get("value", "0")).strip().lower() in ("1", "true", "yes", "on") else "0"
                conn.execute(
                    """INSERT INTO app_settings (key, value, updated_at)
                       VALUES (?, ?, ?)
                       ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at""",
                    (k, v, int(s.get("updated_at", ts) or ts)),
                )
                restored_settings += 1

            log_audit(
                conn,
                "admin",
                "RESTORE_BACKUP",
                "",
                f"mode={mode} users={restored_users} trials={restored_trials} settings={restored_settings}",
            )
            conn.commit()
        except Exception as e:
            conn.rollback()
            return False, f"Restore failed: {e}", {}
        finally:
            conn.close()

    stats = {"users": restored_users, "trial_devices": restored_trials, "app_settings": restored_settings}
    return True, f"Restored {restored_users} user(s), {restored_trials} device lock(s), {restored_settings} setting(s)!", stats


def _github_api_headers() -> dict:
    return {
        "Authorization": f"Bearer {GITHUB_BACKUP_TOKEN}",
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "CryonexAuth/1.6.1",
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
        err_txt = ""
        try:
            err_txt = e.read().decode("utf-8", errors="replace")[:200]
        except Exception:
            pass
        sys.stderr.write(f"[GH RESTORE ERROR] HTTP {e.code}: {err_txt}\n")
        sys.stderr.flush()
        return False, f"GitHub API error (HTTP {e.code}). Check token permissions & repo name.", {}
    except Exception as e:
        sys.stderr.write(f"[GH RESTORE EXCEPTION] {e}\n")
        sys.stderr.flush()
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
        commit_msg = (
            f"Cryonex backup ({reason}): {s['total_users']} users, "
            f"{s['active_paid']} paid, {s['active_trial']} trials"
        )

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
                err_txt = ""
                try:
                    err_txt = e.read().decode("utf-8", errors="replace")[:200]
                except Exception:
                    pass
                sys.stderr.write(f"[GH BACKUP GET ERROR] HTTP {e.code}: {err_txt}\n")
                sys.stderr.flush()
                return False, f"GitHub API error (HTTP {e.code}). Check token & repo."
        except Exception as e:
            sys.stderr.write(f"[GH BACKUP GET EXCEPTION] {e}\n")
            sys.stderr.flush()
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
                    return True, f"Backed up to GitHub {GITHUB_BACKUP_REPO}/{GITHUB_BACKUP_PATH} ({s['total_users']} users)!"
                return False, f"GitHub returned HTTP {getattr(resp, 'status', 500)}."
        except urllib.error.HTTPError as e:
            err_txt = ""
            try:
                err_txt = e.read().decode("utf-8", errors="replace")[:200]
            except Exception:
                pass
            sys.stderr.write(f"[GH BACKUP PUT ERROR] HTTP {e.code}: {err_txt}\n")
            sys.stderr.flush()
            return False, f"GitHub push failed (HTTP {e.code}). Ensure token has Contents: Read & Write."
        except Exception as e:
            sys.stderr.write(f"[GH BACKUP PUT EXCEPTION] {e}\n")
            sys.stderr.flush()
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
            user_cnt = conn.execute("SELECT COUNT(*) FROM users").fetchone()[0]
        finally:
            conn.close()
    if user_cnt > 0:
        return

    print(f"  [AUTO-RESTORE] Local DB is empty — checking GitHub {GITHUB_BACKUP_REPO}/{GITHUB_BACKUP_PATH}...")
    ok, msg, snap = fetch_github_backup()
    if not ok:
        print(f"  [AUTO-RESTORE] {msg}")
        return
    r_ok, r_msg, _ = restore_backup_snapshot(snap, mode="merge")
    print(f"  [AUTO-RESTORE] {'SUCCESS: ' if r_ok else 'FAILED: '}{r_msg}")


def compute_user_status(row: sqlite3.Row, ts: int) -> str:
    if row["banned"]:
        return "banned"
    if not row["password_hash"]:
        return "pending" if row["expires_at"] > ts else "expired"
    if row["expires_at"] > ts:
        return "trial" if row["plan"] == "trial" else "active"
    return "expired"


def format_plan_label(days: float, custom_label: str = "") -> str:
    if custom_label:
        return clean_field(custom_label, 16)
    d_int = int(round(days))
    if abs(days - d_int) < 0.01:
        if d_int == 1:
            return "1D_PRO"
        if d_int == 3:
            return "3D_PRO"
        if d_int == 7:
            return "7D_PRO"
        if d_int == 30:
            return "30D_PRO"
        return f"{d_int}D_PRO"
    return "PRO"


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
    server_version = "CryonexAuth/1.6"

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
            self._send_json(200, {"ok": True, "service": "CryonexAuth", "version": "1.6.1", "server_now": now_epoch()})
            return

        if path == "/api/app-config":
            self._handle_public_app_config()
            return

        if path == "/admin/api/app-config":
            if not self._require_admin():
                return
            self._handle_public_app_config()
            return

        if path == "/admin/api/shield-rules":
            if not self._require_admin():
                return
            self._handle_admin_get_shield_rules()
            return

        if path == "/admin/api/stats":
            if not self._require_admin():
                return
            self._handle_admin_stats()
            return

        if path == "/admin/api/users":
            if not self._require_admin():
                return
            qs = parse_qs(parsed.query)
            q = (qs.get("q", [""])[0] or "").strip().lower()
            status_filter = (qs.get("status", ["all"])[0] or "all").strip().lower()
            self._handle_admin_users(q, status_filter)
            return

        if path == "/admin/api/logs":
            if not self._require_admin():
                return
            self._handle_admin_logs()
            return

        if path == "/admin/api/backup":
            if not self._require_admin():
                return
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

        if path == "/api/device-status":
            self._handle_device_status(body)
        elif path == "/api/send-otp":
            self._handle_send_otp(body)
        elif path == "/api/register":
            self._handle_register(body)
        elif path == "/api/login":
            self._handle_login(body)
        elif path == "/api/verify":
            self._handle_verify(body)
        elif path == "/api/heartbeat":
            self._handle_heartbeat(body)
        elif path == "/api/submit-offsets":
            self._handle_submit_offsets(body)
        elif path == "/admin/api/login":
            self._handle_admin_login(body)
        elif path == "/admin/api/grant":
            if self._require_admin():
                self._handle_admin_grant(body)
        elif path == "/admin/api/revoke":
            if self._require_admin():
                self._handle_admin_revoke(body)
        elif path == "/admin/api/ban":
            if self._require_admin():
                self._handle_admin_ban(body)
        elif path == "/admin/api/reset-device":
            if self._require_admin():
                self._handle_admin_reset_device(body)
        elif path == "/admin/api/delete-user":
            if self._require_admin():
                self._handle_admin_delete_user(body)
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
    # Client Auth Endpoints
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

    def _handle_heartbeat(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        session_key = clean_field(str(body.get("session_key", "")), 96)
        if not email or not session_key:
            self._send_json(401, {"ok": False, "message": "Invalid session."})
            return

        app_ver = clean_field(str(body.get("app_version", "")), 16)
        raw_mode = clean_field(str(body.get("exec_mode", "")).upper(), 16)
        exec_mode = "ROOT" if raw_mode == "ROOT" else ("NON-ROOT" if raw_mode in ("NON-ROOT", "NONROOT", "VM") else "")
        game_client = clean_field(str(body.get("game_client", "")), 16)
        raw_state = clean_field(str(body.get("play_state", "idle")).lower(), 16)
        play_state = raw_state if raw_state in ("in_match", "lobby", "idle", "offline") else "idle"
        try:
            match_delta = max(0, min(1, int(body.get("match_delta", 0) or 0)))
        except (TypeError, ValueError):
            match_delta = 0
        shield_active = 1 if body.get("shield_active") else 0
        try:
            shield_blocked = max(0, int(body.get("shield_blocked", 0) or 0))
        except (TypeError, ValueError):
            shield_blocked = 0
        try:
            live_players = max(0, min(200, int(body.get("live_players", 0) or 0)))
        except (TypeError, ValueError):
            live_players = 0

        ts = now_epoch()
        hb_ts = 0 if play_state == "offline" else ts

        with DB_LOCK:
            conn = get_db()
            try:
                user = conn.execute(
                    "SELECT id, session_key, banned FROM users WHERE email = ?", (email,)
                ).fetchone()
                if user is None or not user["session_key"] or not hmac.compare_digest(user["session_key"], session_key):
                    self._send_json(401, {"ok": False, "message": "Session expired."})
                    return
                if user["banned"]:
                    self._send_json(403, {"ok": False, "banned": True, "message": "Account suspended."})
                    return

                conn.execute(
                    """UPDATE users SET
                           app_version = CASE WHEN ? != '' THEN ? ELSE app_version END,
                           exec_mode = CASE WHEN ? != '' THEN ? ELSE exec_mode END,
                           game_client = CASE WHEN ? != '' THEN ? ELSE game_client END,
                           play_state = ?,
                           last_heartbeat = ?,
                           last_seen = ?,
                           matches_played = matches_played + ?,
                           shield_active = ?,
                           shield_blocked = ?,
                           live_players = ?
                       WHERE id = ?""",
                    (
                        app_ver, app_ver,
                        exec_mode, exec_mode,
                        game_client, game_client,
                        play_state, hb_ts, ts, match_delta,
                        shield_active, shield_blocked, live_players,
                        user["id"],
                    ),
                )
                conn.commit()
            finally:
                conn.close()

        self._send_json(200, {"ok": True, "server_now": ts})

    def _handle_submit_offsets(self, body: dict) -> None:
        email = canonicalize_email(clean_field(str(body.get("email", "")), 96))
        session_key = str(body.get("session_key", "")).strip()
        device_id = str(body.get("device_id", "")).strip()
        if not email or not session_key:
            self._send_json(401, {"ok": False, "message": "Sign in required to upload offsets."})
            return

        with DB_LOCK:
            conn = get_db()
            try:
                user = conn.execute(
                    "SELECT email, session_key, banned FROM users WHERE email = ?", (email,)
                ).fetchone()
            finally:
                conn.close()

        if not user or user["banned"] or not hmac.compare_digest(str(user["session_key"] or ""), session_key):
            self._send_json(401, {"ok": False, "message": "Invalid or expired session."})
            return

        pkg = str(body.get("package_name", "")).strip()[:64]
        game_ver = str(body.get("game_version", "")).strip()[:32]
        abi = str(body.get("abi", "")).strip()[:32]
        ge = str(body.get("gengine", "")).strip()[:32]
        go = str(body.get("gobjects", "")).strip()[:32]
        gn = str(body.get("gnames", "")).strip()[:32]
        lua_rvas = str(body.get("lua_rvas", "")).strip()[:4096]
        raw_report = str(body.get("raw_report", "")).strip()[:16384]

        if not pkg:
            self._send_json(400, {"ok": False, "message": "Missing package_name."})
            return

        payload = {
            "package_name": pkg,
            "game_version": game_ver,
            "abi": abi,
            "gengine": ge,
            "gobjects": go,
            "gnames": gn,
            "lua_rvas": lua_rvas,
            "submitted_by": email,
            "device_id": device_id[:32],
            "submitted_at": now_epoch(),
            "submitted_iso": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "raw_report": raw_report,
        }
        ok, msg = push_github_offset_dump(pkg, game_ver or "unknown", payload)
        with DB_LOCK:
            conn = get_db()
            try:
                log_audit(conn, "client", "SUBMIT_OFFSETS", email, f"pkg={pkg} ver={game_ver} ok={ok} ip={self._client_ip()}")
                conn.commit()
            finally:
                conn.close()
        self._send_json(200 if ok else 502, {"ok": ok, "message": msg})

    def _handle_device_status(self, body: dict) -> None:
        device_id = clean_field(str(body.get("device_id", "")), 64)
        legacy_device_id = clean_field(str(body.get("legacy_device_id", "")), 64)
        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                hint = get_device_trial_hint(conn, device_id, ts)
                if not hint["has_prior_trial"] and legacy_device_id and len(legacy_device_id) >= 8 and legacy_device_id != device_id:
                    leg_hint = get_device_trial_hint(conn, legacy_device_id, ts)
                    if leg_hint["has_prior_trial"]:
                        hint = leg_hint
                app_cfg = get_app_config(conn)
            finally:
                conn.close()

        self._send_json(
            200,
            {
                "ok": True,
                "otp_required": otp_enabled(),
                "has_prior_trial": hint["has_prior_trial"],
                "trial_active_hint": hint["trial_active"],
                "hint_email": hint["hint_email"],
                "hint_remaining": hint["hint_remaining"],
                "hint_message": hint["hint_message"],
                "app_config": app_cfg,
                "message": hint["hint_message"] if hint["trial_active"] else "OK",
                "server_now": ts,
            },
        )

    def _handle_send_otp(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        device_id = clean_field(str(body.get("device_id", "")), 64)

        ok_em, em_err = validate_email_policy(email)
        if not ok_em:
            self._send_json(400, {"ok": False, "message": em_err})
            return
        if len(device_id) < 8:
            self._send_json(400, {"ok": False, "message": "Invalid device identifier."})
            return

        ts = now_epoch()
        canon = canonicalize_email(email)

        with DB_LOCK:
            conn = get_db()
            try:
                existing = conn.execute("SELECT * FROM users WHERE email = ?", (email,)).fetchone()
                is_preprovisioned = False
                if existing is not None:
                    if existing["password_hash"]:
                        self._send_json(409, {"ok": False, "message": "Account already exists. Please Sign In."})
                        return
                    if existing["banned"]:
                        self._send_json(403, {"ok": False, "banned": True, "email": email, "message": "Account suspended."})
                        return
                    is_preprovisioned = True

                # Check canonical Gmail duplicates (e.g. a.b+1@gmail.com == ab@gmail.com)
                if not is_preprovisioned and canon.endswith("@gmail.com"):
                    all_gmail = conn.execute("SELECT email, password_hash FROM users WHERE email LIKE '%@gmail.com' OR email LIKE '%@googlemail.com'").fetchall()
                    for r in all_gmail:
                        if canonicalize_email(r["email"]) == canon and r["email"] != email:
                            self._send_json(409, {"ok": False, "message": "This Gmail address is already registered. Please Sign In."})
                            return

                # Fetch device trial hint (still allow creating a new verified account without a 2nd trial)
                hint = get_device_trial_hint(conn, device_id, ts) if not is_preprovisioned else {
                    "has_prior_trial": False,
                    "trial_active": False,
                    "hint_email": "",
                    "hint_remaining": "",
                    "hint_message": "",
                }

                # If neither Resend nor Brevo API key is configured, let client register directly without OTP
                if not otp_enabled():
                    self._send_json(
                        200,
                        {
                            "ok": True,
                            "otp_required": False,
                            "trial_active_hint": hint["trial_active"],
                            "hint_email": hint["hint_email"],
                            "hint_remaining": hint["hint_remaining"],
                            "hint_message": hint["hint_message"],
                            "message": "Proceed to create account.",
                            "server_now": ts,
                        },
                    )
                    return

                # Cooldown per email (60s) & per device rate limit (max 5 OTPs / hour)
                prev_otp = conn.execute("SELECT sent_at FROM email_otps WHERE email = ?", (email,)).fetchone()
                if prev_otp is not None:
                    wait_sec = OTP_COOLDOWN_SECONDS - (ts - int(prev_otp["sent_at"]))
                    if wait_sec > 0:
                        self._send_json(
                            429,
                            {"ok": False, "otp_required": True, "message": f"Please wait {wait_sec}s before requesting another code."},
                        )
                        return

                recent_dev_otps = conn.execute(
                    "SELECT COUNT(*) FROM email_otps WHERE device_id = ? AND sent_at > ?",
                    (device_id, ts - 3600),
                ).fetchone()[0]
                if recent_dev_otps >= 5:
                    self._send_json(429, {"ok": False, "otp_required": True, "message": "Too many verification emails sent. Try again later."})
                    return

                code = f"{secrets.randbelow(1_000_000):06d}"
                code_hash = hash_otp(email, code)
            finally:
                conn.close()

        # Send email via Resend / Brevo (with automatic failover) OUTSIDE DB_LOCK
        sent_ok, send_err, used_provider = send_otp_email(email, code)
        if not sent_ok:
            self._send_json(502, {"ok": False, "otp_required": True, "message": send_err})
            return

        with DB_LOCK:
            conn = get_db()
            try:
                conn.execute(
                    """INSERT INTO email_otps (email, code_hash, device_id, expires_at, sent_at, attempts)
                       VALUES (?, ?, ?, ?, ?, 0)
                       ON CONFLICT(email) DO UPDATE SET
                           code_hash = excluded.code_hash,
                           device_id = excluded.device_id,
                           expires_at = excluded.expires_at,
                           sent_at = excluded.sent_at,
                           attempts = 0""",
                    (email, code_hash, device_id, ts + OTP_TTL_SECONDS, ts),
                )
                log_audit(conn, "client", "SEND_OTP", email, f"via={used_provider} device={device_id[:12]}")
                conn.commit()
            finally:
                conn.close()

        self._send_json(
            200,
            {
                "ok": True,
                "otp_required": True,
                "trial_active_hint": hint["trial_active"],
                "hint_email": hint["hint_email"],
                "hint_remaining": hint["hint_remaining"],
                "hint_message": hint["hint_message"],
                "message": f"6-digit verification code sent to {email}. Check Inbox or Spam.",
                "server_now": ts,
            },
        )

    def _handle_register(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        password = str(body.get("password", ""))
        device_id = clean_field(str(body.get("device_id", "")), 64)
        app_ver = clean_field(str(body.get("app_version", "")), 16)
        otp_code = clean_field(str(body.get("otp_code", "")), 12)

        ok_em, em_err = validate_email_policy(email)
        if not ok_em:
            self._send_json(400, {"ok": False, "message": em_err})
            return
        if len(password) < 6 or len(password) > 128:
            self._send_json(400, {"ok": False, "message": "Password must be 6-128 characters."})
            return
        if len(device_id) < 8:
            self._send_json(400, {"ok": False, "message": "Invalid device identifier."})
            return

        ts = now_epoch()
        canon = canonicalize_email(email)
        # Hash password OUTSIDE DB_LOCK so PBKDF2 never stalls concurrent requests
        salt = secrets.token_hex(16)
        pw_hash = hash_password(password, salt)
        session_key = secrets.token_hex(24)

        with DB_LOCK:
            conn = get_db()
            try:
                existing = conn.execute("SELECT * FROM users WHERE email = ?", (email,)).fetchone()
                is_preprovisioned = False
                if existing is not None:
                    if existing["password_hash"]:
                        self._send_json(409, {"ok": False, "message": "Account already exists. Please Sign In."})
                        return
                    if existing["banned"]:
                        self._send_json(403, {"ok": False, "banned": True, "email": email, "message": "Account suspended."})
                        return
                    is_preprovisioned = True

                # Block canonical Gmail duplicates
                if not is_preprovisioned and canon.endswith("@gmail.com"):
                    all_gmail = conn.execute("SELECT email FROM users WHERE email LIKE '%@gmail.com' OR email LIKE '%@googlemail.com'").fetchall()
                    for r in all_gmail:
                        if canonicalize_email(r["email"]) == canon and r["email"] != email:
                            self._send_json(409, {"ok": False, "message": "This Gmail address is already registered. Please Sign In."})
                            return

                # Verify 6-digit Email OTP when Resend or Brevo is active (always required for real email ownership)
                if otp_enabled():
                    if not otp_code or not otp_code.isdigit() or len(otp_code) != 6:
                        self._send_json(400, {"ok": False, "otp_required": True, "message": "Enter the 6-digit verification code sent to your email."})
                        return
                    otp_row = conn.execute("SELECT * FROM email_otps WHERE email = ?", (email,)).fetchone()
                    if otp_row is None:
                        self._send_json(400, {"ok": False, "otp_required": True, "message": "No verification code found. Tap Send Code first."})
                        return
                    if int(otp_row["expires_at"]) < ts:
                        conn.execute("DELETE FROM email_otps WHERE email = ?", (email,))
                        conn.commit()
                        self._send_json(400, {"ok": False, "otp_required": True, "message": "Verification code expired. Request a new code."})
                        return
                    if otp_row["device_id"] != device_id:
                        self._send_json(403, {"ok": False, "otp_required": True, "message": "Verification code must be used on the same device."})
                        return
                    if int(otp_row["attempts"]) >= OTP_MAX_ATTEMPTS:
                        conn.execute("DELETE FROM email_otps WHERE email = ?", (email,))
                        conn.commit()
                        self._send_json(429, {"ok": False, "otp_required": True, "message": "Too many wrong codes. Request a new code."})
                        return
                    expected_hash = hash_otp(email, otp_code)
                    if not hmac.compare_digest(expected_hash, otp_row["code_hash"]):
                        conn.execute("UPDATE email_otps SET attempts = attempts + 1 WHERE email = ?", (email,))
                        conn.commit()
                        left = OTP_MAX_ATTEMPTS - (int(otp_row["attempts"]) + 1)
                        self._send_json(400, {"ok": False, "otp_required": True, "message": f"Invalid 6-digit code ({max(0, left)} attempts left)."})
                        return
                    # OTP verified -> consume it
                    conn.execute("DELETE FROM email_otps WHERE email = ?", (email,))

                # Pre-provisioned by admin before user created a password -> complete setup seamlessly
                if is_preprovisioned:
                    conn.execute(
                        """UPDATE users SET password_hash = ?, salt = ?, device_id = ?, session_key = ?,
                           app_version = ?, last_seen = ? WHERE email = ?""",
                        (pw_hash, salt, device_id, session_key, app_ver, ts, email),
                    )
                    log_audit(conn, "client", "CLAIM_PREPROVISION", email, f"device={device_id[:12]}")
                    conn.commit()
                    trigger_auto_backup(f"claim:{email}")
                    exp = int(existing["expires_at"])
                    plan = existing["plan"]
                    if exp > ts:
                        prefer_ed = str(body.get("token_alg", "")).strip().lower() == "ed25519"
                        tok = sign_token(email, device_id, plan, exp, ts, prefer_ed25519=prefer_ed)
                        app_cfg = get_app_config(conn)
                        self._send_json(
                            200,
                            {
                                "ok": True,
                                "email": email,
                                "plan": plan,
                                "expires_at": exp,
                                "server_now": ts,
                                "session_key": session_key,
                                "token": tok,
                                "app_config": app_cfg,
                                "message": "Pre-activated subscription ready!",
                            },
                        )
                    else:
                        self._send_json(
                            403,
                            {
                                "ok": False,
                                "expired": True,
                                "email": email,
                                "plan": plan,
                                "expires_at": exp,
                                "server_now": ts,
                                "session_key": session_key,
                                "message": "Subscription expired. Renew on Telegram.",
                            },
                        )
                    return

                # Check device trial lock (both stable hardware ID & legacy pre-v1.6.23 ID)
                legacy_device_id = clean_field(str(body.get("legacy_device_id", "")), 64)
                prefer_ed25519 = str(body.get("token_alg", "")).strip().lower() == "ed25519"
                hint = get_device_trial_hint(conn, device_id, ts)
                if not hint["has_prior_trial"] and legacy_device_id and len(legacy_device_id) >= 8 and legacy_device_id != device_id:
                    leg_hint = get_device_trial_hint(conn, legacy_device_id, ts)
                    if leg_hint["has_prior_trial"]:
                        hint = leg_hint
                        conn.execute(
                            "UPDATE OR IGNORE used_trial_devices SET device_id = ? WHERE device_id = ?",
                            (device_id, legacy_device_id),
                        )
                if hint["has_prior_trial"]:
                    prior_email = hint["hint_email"]
                    conn.execute(
                        """INSERT INTO users (email, password_hash, salt, device_id, plan, expires_at,
                           banned, session_key, app_version, created_at, last_seen, notes)
                           VALUES (?, ?, ?, ?, 'none', 0, 0, ?, ?, ?, ?, ?)""",
                        (
                            email,
                            pw_hash,
                            salt,
                            device_id,
                            session_key,
                            app_ver,
                            ts,
                            ts,
                            f"Trial already used by {prior_email}",
                        ),
                    )
                    log_audit(
                        conn,
                        "client",
                        "TRIAL_BLOCKED",
                        email,
                        f"device={device_id[:12]} prior={prior_email}",
                    )
                    conn.commit()
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "expired": True,
                            "trial_blocked": True,
                            "trial_active_hint": hint["trial_active"],
                            "hint_email": prior_email,
                            "hint_remaining": hint["hint_remaining"],
                            "hint_message": hint["hint_message"],
                            "email": email,
                            "plan": "none",
                            "expires_at": 0,
                            "server_now": ts,
                            "session_key": session_key,
                            "message": hint["hint_message"],
                        },
                    )
                    return

                # Eligible for 7-day free trial!
                exp = ts + TRIAL_DAYS * 86400
                plan = "trial"
                conn.execute(
                    """INSERT INTO users (email, password_hash, salt, device_id, plan, expires_at,
                       banned, session_key, app_version, created_at, last_seen)
                       VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?)""",
                    (email, pw_hash, salt, device_id, plan, exp, session_key, app_ver, ts, ts),
                )
                conn.execute(
                    "INSERT INTO used_trial_devices (device_id, first_email, claimed_at) VALUES (?, ?, ?)",
                    (device_id, email, ts),
                )
                log_audit(conn, "client", "REGISTER_TRIAL", email, f"7d trial device={device_id[:12]}")
                conn.commit()
                trigger_auto_backup(f"register:{email}")
                tok = sign_token(email, device_id, plan, exp, ts, prefer_ed25519=prefer_ed25519)
                app_cfg = get_app_config(conn)
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "email": email,
                        "plan": plan,
                        "expires_at": exp,
                        "server_now": ts,
                        "session_key": session_key,
                        "token": tok,
                        "app_config": app_cfg,
                        "message": "Email verified! 7-Day Free Trial activated!",
                    },
                )
            finally:
                conn.close()

    def _handle_login(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        password = str(body.get("password", ""))
        device_id = clean_field(str(body.get("device_id", "")), 64)
        legacy_device_id = clean_field(str(body.get("legacy_device_id", "")), 64)
        app_ver = clean_field(str(body.get("app_version", "")), 16)
        prefer_ed25519 = str(body.get("token_alg", "")).strip().lower() == "ed25519"

        if not email or not password or len(device_id) < 8:
            self._send_json(400, {"ok": False, "message": "Email, password, and device ID required."})
            return

        ts = now_epoch()
        # Step 1: Read user + device trial hint quickly inside DB_LOCK
        with DB_LOCK:
            conn = get_db()
            try:
                user = conn.execute("SELECT * FROM users WHERE email = ?", (email,)).fetchone()
                hint = None
                if user is None:
                    hint = get_device_trial_hint(conn, device_id, ts)
                    if not hint["has_prior_trial"] and legacy_device_id and len(legacy_device_id) >= 8 and legacy_device_id != device_id:
                        leg_hint = get_device_trial_hint(conn, legacy_device_id, ts)
                        if leg_hint["has_prior_trial"]:
                            hint = leg_hint
            finally:
                conn.close()

        if user is None:
            if hint and hint["trial_active"]:
                self._send_json(
                    401,
                    {
                        "ok": False,
                        "trial_active_hint": True,
                        "hint_email": hint["hint_email"],
                        "hint_remaining": hint["hint_remaining"],
                        "hint_message": hint["hint_message"],
                        "message": f"Account not found. {hint['hint_message']}",
                    },
                )
            else:
                self._send_json(401, {"ok": False, "message": "Account not found. Tap New Account."})
            return

        if not user["password_hash"]:
            self._send_json(
                403,
                {
                    "ok": False,
                    "message": "Pre-activated account found! Switch to New Account to set your password.",
                },
            )
            return

        # Step 2: Verify PBKDF2 password OUTSIDE DB_LOCK so concurrent requests never stall
        if not verify_password(password, user["salt"], user["password_hash"]):
            self._send_json(401, {"ok": False, "message": "Incorrect email or password."})
            return

        if user["banned"]:
            self._send_json(
                403,
                {
                    "ok": False,
                    "banned": True,
                    "email": email,
                    "plan": user["plan"],
                    "expires_at": int(user["expires_at"]),
                    "server_now": ts,
                    "message": "Account suspended by administrator.",
                },
            )
            return

        bound_dev = user["device_id"]
        migrated_from_legacy = bool(bound_dev and legacy_device_id and len(legacy_device_id) >= 8 and bound_dev == legacy_device_id and bound_dev != device_id)
        if bound_dev and bound_dev != device_id and not migrated_from_legacy:
            self._send_json(
                403,
                {
                    "ok": False,
                    "email": email,
                    "message": "Account is locked to another device. Ask admin on Telegram to reset Device ID.",
                },
            )
            return

        # Step 3: Commit new session quickly inside DB_LOCK
        session_key = secrets.token_hex(24)
        with DB_LOCK:
            conn = get_db()
            try:
                conn.execute(
                    "UPDATE users SET device_id = ?, session_key = ?, app_version = ?, last_seen = ? WHERE id = ?",
                    (device_id, session_key, app_ver, ts, user["id"]),
                )
                if migrated_from_legacy:
                    conn.execute(
                        "UPDATE OR IGNORE used_trial_devices SET device_id = ? WHERE device_id = ?",
                        (device_id, legacy_device_id),
                    )
                    log_audit(conn, "system", "MIGRATE_DEVICE_ID", email, f"{legacy_device_id[:10]}->{device_id[:10]}")
                conn.commit()
                app_cfg = get_app_config(conn)
            finally:
                conn.close()

        exp = int(user["expires_at"])
        plan = user["plan"]
        if exp <= ts:
            self._send_json(
                403,
                {
                    "ok": False,
                    "expired": True,
                    "email": email,
                    "plan": plan,
                    "expires_at": exp,
                    "server_now": ts,
                    "session_key": session_key,
                    "message": "Subscription expired. Purchase 1D / 3D / 7D / 30D on Telegram.",
                },
            )
            return

        tok = sign_token(email, device_id, plan, exp, ts, prefer_ed25519=prefer_ed25519)
        self._send_json(
            200,
            {
                "ok": True,
                "email": email,
                "plan": plan,
                "expires_at": exp,
                "server_now": ts,
                "session_key": session_key,
                "token": tok,
                "app_config": app_cfg,
                "message": "Welcome back!",
            },
        )

    def _handle_verify(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        session_key = clean_field(str(body.get("session_key", "")), 96)
        device_id = clean_field(str(body.get("device_id", "")), 64)
        legacy_device_id = clean_field(str(body.get("legacy_device_id", "")), 64)
        app_ver = clean_field(str(body.get("app_version", "")), 16)
        prefer_ed25519 = str(body.get("token_alg", "")).strip().lower() == "ed25519"

        if not email or not session_key or len(device_id) < 8:
            self._send_json(401, {"ok": False, "message": "Invalid session."})
            return

        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                user = conn.execute("SELECT * FROM users WHERE email = ?", (email,)).fetchone()
                if user is None or not user["session_key"] or not hmac.compare_digest(user["session_key"], session_key):
                    self._send_json(401, {"ok": False, "message": "Session expired. Please Sign In again."})
                    return

                if user["banned"]:
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "banned": True,
                            "email": email,
                            "plan": user["plan"],
                            "expires_at": int(user["expires_at"]),
                            "server_now": ts,
                            "message": "Account suspended.",
                        },
                    )
                    return

                bound_dev = user["device_id"]
                migrated_from_legacy = bool(bound_dev and legacy_device_id and len(legacy_device_id) >= 8 and bound_dev == legacy_device_id and bound_dev != device_id)
                if bound_dev and bound_dev != device_id and not migrated_from_legacy:
                    self._send_json(403, {"ok": False, "message": "Device mismatch. Please Sign In again."})
                    return

                if migrated_from_legacy:
                    conn.execute(
                        "UPDATE users SET device_id = ?, app_version = ?, last_seen = ? WHERE id = ?",
                        (device_id, app_ver, ts, user["id"]),
                    )
                    conn.execute(
                        "UPDATE OR IGNORE used_trial_devices SET device_id = ? WHERE device_id = ?",
                        (device_id, legacy_device_id),
                    )
                    log_audit(conn, "system", "MIGRATE_DEVICE_ID", email, f"{legacy_device_id[:10]}->{device_id[:10]}")
                else:
                    conn.execute("UPDATE users SET app_version = ?, last_seen = ? WHERE id = ?", (app_ver, ts, user["id"]))
                conn.commit()

                exp = int(user["expires_at"])
                plan = user["plan"]
                if exp <= ts:
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "expired": True,
                            "email": email,
                            "plan": plan,
                            "expires_at": exp,
                            "server_now": ts,
                            "message": "Subscription expired.",
                        },
                    )
                    return

                tok = sign_token(email, device_id, plan, exp, ts, prefer_ed25519=prefer_ed25519)
                app_cfg = get_app_config(conn)
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "email": email,
                        "plan": plan,
                        "expires_at": exp,
                        "server_now": ts,
                        "token": tok,
                        "app_config": app_cfg,
                        "message": "Verified",
                    },
                )
            finally:
                conn.close()

    # ------------------------------------------------------------------
    # Admin API Endpoints
    # ------------------------------------------------------------------
    def _handle_admin_login(self, body: dict) -> None:
        client_ip = self._client_ip() or "unknown"
        ts = now_epoch()
        cutoff = ts - ADMIN_LOGIN_WINDOW_SEC

        with ADMIN_AUTH_LOCK:
            self._prune_admin_tokens_locked(ts)
            # Prune stale IP buckets periodically
            if len(ADMIN_LOGIN_ATTEMPTS) > 256:
                stale_ips = [ip for ip, arr in ADMIN_LOGIN_ATTEMPTS.items() if not arr or arr[-1] < cutoff]
                for ip in stale_ips:
                    ADMIN_LOGIN_ATTEMPTS.pop(ip, None)
            fails = [t for t in ADMIN_LOGIN_ATTEMPTS.get(client_ip, []) if t >= cutoff]
            ADMIN_LOGIN_ATTEMPTS[client_ip] = fails
            if len(fails) >= ADMIN_LOGIN_MAX_FAILS:
                retry_after = max(1, (fails[0] + ADMIN_LOGIN_WINDOW_SEC) - ts)
                self._send_json(
                    429,
                    {
                        "ok": False,
                        "retry_after": retry_after,
                        "message": f"Too many failed admin login attempts. Try again in {retry_after}s.",
                    },
                )
                return

        pw = str(body.get("password", ""))
        if not hmac.compare_digest(pw, ADMIN_PASSWORD):
            with ADMIN_AUTH_LOCK:
                fails = [t for t in ADMIN_LOGIN_ATTEMPTS.get(client_ip, []) if t >= cutoff]
                fails.append(ts)
                ADMIN_LOGIN_ATTEMPTS[client_ip] = fails
                remaining = max(0, ADMIN_LOGIN_MAX_FAILS - len(fails))
            self._send_json(
                401,
                {
                    "ok": False,
                    "message": f"Invalid admin password ({remaining} attempts left).",
                },
            )
            return

        tok = secrets.token_hex(32)
        with ADMIN_AUTH_LOCK:
            ADMIN_LOGIN_ATTEMPTS.pop(client_ip, None)
            ADMIN_TOKENS[tok] = ts + 86400
        self._send_json(200, {"ok": True, "token": tok, "lan_url": f"http://{get_lan_ip()}:{PORT}"})

    def _handle_admin_stats(self) -> None:
        ts = now_epoch()
        online_cutoff = ts - 55
        with DB_LOCK:
            conn = get_db()
            try:
                rows = conn.execute(
                    """SELECT plan, expires_at, banned, password_hash,
                              exec_mode, play_state, last_heartbeat, matches_played
                       FROM users"""
                ).fetchall()
                trial_devices = conn.execute("SELECT COUNT(*) FROM used_trial_devices").fetchone()[0]
            finally:
                conn.close()

        total = len(rows)
        active_paid = 0
        active_trial = 0
        expired = 0
        banned = 0
        pending = 0
        online_now = 0
        in_match_now = 0
        in_lobby_now = 0
        in_idle_now = 0
        root_online = 0
        nonroot_online = 0
        total_matches = 0
        for r in rows:
            st = compute_user_status(r, ts)
            if st == "banned":
                banned += 1
            elif st == "active":
                active_paid += 1
            elif st == "trial":
                active_trial += 1
            elif st == "pending":
                pending += 1
            else:
                expired += 1

            total_matches += int(r["matches_played"] or 0)
            hb = int(r["last_heartbeat"] or 0)
            ps = str(r["play_state"] or "offline")
            if hb >= online_cutoff and ps != "offline":
                online_now += 1
                if ps == "in_match":
                    in_match_now += 1
                elif ps == "lobby":
                    in_lobby_now += 1
                else:
                    in_idle_now += 1
                em = str(r["exec_mode"] or "").upper()
                if em == "ROOT":
                    root_online += 1
                elif em == "NON-ROOT":
                    nonroot_online += 1

        self._send_json(
            200,
            {
                "ok": True,
                "server_now": ts,
                "lan_url": f"http://{get_lan_ip()}:{PORT}",
                "github_backup_enabled": github_backup_enabled(),
                "github_backup_repo": GITHUB_BACKUP_REPO if github_backup_enabled() else "",
                "stats": {
                    "total_users": total,
                    "active_total": active_paid + active_trial + pending,
                    "active_paid": active_paid,
                    "active_trial": active_trial,
                    "pending": pending,
                    "expired": expired,
                    "banned": banned,
                    "trial_devices": trial_devices,
                    "online_now": online_now,
                    "in_match_now": in_match_now,
                    "in_lobby_now": in_lobby_now,
                    "in_idle_now": in_idle_now,
                    "root_online": root_online,
                    "nonroot_online": nonroot_online,
                    "total_matches_played": total_matches,
                },
            },
        )

    def _handle_admin_users(self, q: str, status_filter: str) -> None:
        ts = now_epoch()
        online_cutoff = ts - 55
        with DB_LOCK:
            conn = get_db()
            try:
                rows = conn.execute(
                    "SELECT * FROM users ORDER BY last_heartbeat DESC, last_seen DESC, id DESC"
                ).fetchall()
            finally:
                conn.close()

        users = []
        for r in rows:
            st = compute_user_status(r, ts)
            hb = int(r["last_heartbeat"] or 0)
            raw_ps = str(r["play_state"] or "offline")
            is_online = (hb >= online_cutoff and raw_ps != "offline")
            live_state = raw_ps if is_online else "offline"
            exec_mode = str(r["exec_mode"] or "")
            game_client = str(r["game_client"] or "")

            if status_filter == "online":
                if not is_online:
                    continue
            elif status_filter == "in_match":
                if live_state != "in_match":
                    continue
            elif status_filter == "lobby":
                if live_state != "lobby":
                    continue
            elif status_filter == "root":
                if exec_mode.upper() != "ROOT":
                    continue
            elif status_filter == "nonroot":
                if exec_mode.upper() != "NON-ROOT":
                    continue
            elif status_filter != "all" and st != status_filter:
                continue

            if (
                q
                and q not in r["email"].lower()
                and q not in r["device_id"].lower()
                and q not in r["notes"].lower()
                and q not in game_client.lower()
                and q not in exec_mode.lower()
            ):
                continue

            rem = max(0, int(r["expires_at"]) - ts)
            users.append(
                {
                    "id": r["id"],
                    "email": r["email"],
                    "device_id": r["device_id"],
                    "plan": r["plan"],
                    "status": st,
                    "expires_at": int(r["expires_at"]),
                    "remaining_sec": rem,
                    "banned": bool(r["banned"]),
                    "app_version": r["app_version"],
                    "created_at": int(r["created_at"]),
                    "last_seen": int(r["last_seen"]),
                    "notes": r["notes"],
                    "has_password": bool(r["password_hash"]),
                    "is_online": is_online,
                    "live_state": live_state,
                    "exec_mode": exec_mode,
                    "game_client": game_client,
                    "matches_played": int(r["matches_played"] or 0),
                    "shield_active": bool(r["shield_active"]),
                    "shield_blocked": int(r["shield_blocked"] or 0),
                    "live_players": int(r["live_players"] or 0),
                    "last_heartbeat": hb,
                    "seconds_since_hb": max(0, ts - hb) if hb > 0 else -1,
                }
            )

        self._send_json(200, {"ok": True, "server_now": ts, "users": users})

    def _handle_admin_grant(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        try:
            days = float(body.get("days", 0))
        except (TypeError, ValueError):
            days = 0.0
        mode = str(body.get("mode", "extend")).strip().lower()
        notes = clean_field(str(body.get("notes", "")), 200)
        custom_plan = clean_field(str(body.get("plan", "")), 16)

        if not EMAIL_RE.match(email):
            self._send_json(400, {"ok": False, "message": "Invalid email address."})
            return
        if days <= 0 or days > 3650:
            self._send_json(400, {"ok": False, "message": "Days must be between 1 and 3650."})
            return

        ts = now_epoch()
        add_sec = int(days * 86400)
        plan_label = format_plan_label(days, custom_plan)

        with DB_LOCK:
            conn = get_db()
            try:
                existing = conn.execute("SELECT * FROM users WHERE email = ?", (email,)).fetchone()
                if existing is None:
                    new_exp = ts + add_sec
                    conn.execute(
                        """INSERT INTO users (email, password_hash, salt, device_id, plan, expires_at,
                           banned, session_key, app_version, created_at, last_seen, notes)
                           VALUES (?, '', '', '', ?, ?, 0, '', '', ?, 0, ?)""",
                        (email, plan_label, new_exp, ts, notes or f"Pre-granted {plan_label}"),
                    )
                    log_audit(conn, "admin", "GRANT_NEW", email, f"+{days:g}d ({plan_label})")
                else:
                    cur_exp = int(existing["expires_at"])
                    base = max(ts, cur_exp) if mode == "extend" else ts
                    new_exp = base + add_sec
                    new_notes = notes if notes else existing["notes"]
                    conn.execute(
                        "UPDATE users SET plan = ?, expires_at = ?, banned = 0, notes = ? WHERE email = ?",
                        (plan_label, new_exp, new_notes, email),
                    )
                    log_audit(conn, "admin", "GRANT_SUB", email, f"{mode} +{days:g}d ({plan_label})")
                conn.commit()
            finally:
                conn.close()

        trigger_auto_backup(f"grant:{email}")
        self._send_json(200, {"ok": True, "message": f"Granted {days:g} day(s) ({plan_label}) to {email}", "expires_at": new_exp})

    def _handle_admin_revoke(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        with DB_LOCK:
            conn = get_db()
            try:
                cur = conn.execute(
                    "UPDATE users SET expires_at = 0, plan = 'revoked', session_key = '' WHERE email = ?",
                    (email,),
                )
                if cur.rowcount == 0:
                    self._send_json(404, {"ok": False, "message": "User not found."})
                    return
                log_audit(conn, "admin", "REVOKE", email, "Subscription revoked")
                conn.commit()
            finally:
                conn.close()
        trigger_auto_backup(f"revoke:{email}")
        self._send_json(200, {"ok": True, "message": f"Revoked subscription for {email}"})

    def _handle_admin_ban(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        banned = 1 if body.get("banned", True) else 0
        with DB_LOCK:
            conn = get_db()
            try:
                if banned:
                    cur = conn.execute("UPDATE users SET banned = 1, session_key = '' WHERE email = ?", (email,))
                else:
                    cur = conn.execute("UPDATE users SET banned = 0 WHERE email = ?", (email,))
                if cur.rowcount == 0:
                    self._send_json(404, {"ok": False, "message": "User not found."})
                    return
                log_audit(conn, "admin", "BAN" if banned else "UNBAN", email, "")
                conn.commit()
            finally:
                conn.close()
        trigger_auto_backup(f"ban:{email}")
        self._send_json(200, {"ok": True, "message": f"{'Banned' if banned else 'Unbanned'} {email}"})

    def _handle_admin_reset_device(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        with DB_LOCK:
            conn = get_db()
            try:
                cur = conn.execute("UPDATE users SET device_id = '', session_key = '' WHERE email = ?", (email,))
                if cur.rowcount == 0:
                    self._send_json(404, {"ok": False, "message": "User not found."})
                    return
                log_audit(conn, "admin", "RESET_DEVICE", email, "Device lock cleared (trial lock preserved)")
                conn.commit()
            finally:
                conn.close()
        self._send_json(200, {"ok": True, "message": f"Device ID reset for {email}"})

    def _handle_admin_delete_user(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        with DB_LOCK:
            conn = get_db()
            try:
                cur = conn.execute("DELETE FROM users WHERE email = ?", (email,))
                if cur.rowcount == 0:
                    self._send_json(404, {"ok": False, "message": "User not found."})
                    return
                log_audit(conn, "admin", "DELETE_USER", email, "User deleted (device trial lock kept)")
                conn.commit()
            finally:
                conn.close()
        trigger_auto_backup(f"delete:{email}")
        self._send_json(200, {"ok": True, "message": f"Deleted {email}"})

    def _handle_admin_update_app_config(self, body: dict) -> None:
        ts = now_epoch()
        updates = {}
        for k in DEFAULT_APP_CONFIG.keys():
            if k in body:
                v = body[k]
                if isinstance(v, bool):
                    updates[k] = v
                elif isinstance(v, (int, float)):
                    updates[k] = bool(v)
                else:
                    updates[k] = str(v).strip().lower() in ("1", "true", "yes", "on")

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
                detail = (
                    f"v{next_ver} dom={len(clean['domains'])} ip={len(clean['ips'])} "
                    f"tcp={len(clean['deny_tcp_ports'])} udp={len(clean['deny_udp_ports'])} "
                    f"lua={len(clean['lua_packets'])} dot_quic={clean['force_dot_quic']}"
                )
                log_audit(conn, "admin", "SHIELD_RULES", "", detail)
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
        if not ok:
            self._send_json(400, {"ok": False, "message": msg})
            return
        self._send_json(200, {"ok": True, "message": msg, "restored": stats})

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
    print("  CRYONEX V1.6.23 AUTH SERVER & ADMIN PANEL (DOCKER)")
    print("=" * 62)
    print(f"  Listening : {HOST}:{PORT}")
    print(f"  Database  : {DB_PATH}")
    print(f"  Ed25519   : {'ENABLED (pub=' + ED25519_PUBKEY.hex()[:12] + '...)' if len(ED25519_SEED) == 32 else 'STANDBY (HMAC-SHA256 active)'}")
    print(f"  Resend OTP: {'ENABLED (' + RESEND_FROM_EMAIL + ')' if RESEND_API_KEY else 'DISABLED'}")
    print(f"  Brevo  OTP: {'ENABLED (' + (BREVO_FROM_EMAIL or RESEND_FROM_EMAIL) + ')' if BREVO_API_KEY else 'DISABLED'}")
    print(f"  Primary   : {OTP_PROVIDER.upper()} (auto-failover enabled)")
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
