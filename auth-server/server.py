#!/usr/bin/env python3
"""
Cryonex V1.6 Auth & Subscription Server + PC Admin Panel
Zero external dependencies (Python 3 stdlib only: http.server, sqlite3, hmac, hashlib, secrets).
"""
import hashlib
import hmac
import json
import os
import re
import secrets
import socket
import sqlite3
import sys
import threading
import time
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

APP_DIR = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.environ.get("CRYONEX_DB_PATH", "/data/cryonex.db")
HOST = os.environ.get("CRYONEX_HOST", "0.0.0.0")
PORT = int(os.environ.get("SERVER_PORT", os.environ.get("PORT", os.environ.get("CRYONEX_PORT", "8787"))))
ADMIN_PASSWORD = os.environ.get("CRYONEX_ADMIN_PASS", "").strip()
TRIAL_DAYS = 7

# Provided via encrypted environment variable (must match CryonexApp/jni/auth_config.h)
_HMAC_HEX = os.environ.get("CRYONEX_HMAC_SECRET", "").strip()
HMAC_KEY = bytes.fromhex(_HMAC_HEX) if len(_HMAC_HEX) == 64 else b""

EMAIL_RE = re.compile(r"^[a-z0-9._%+\-]+@[a-z0-9.\-]+\.[a-z]{2,}$")
DB_LOCK = threading.Lock()
ADMIN_TOKENS = {}  # token -> expiry_epoch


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
                    notes TEXT NOT NULL DEFAULT ''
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

                CREATE INDEX IF NOT EXISTS idx_users_email ON users(email);
                CREATE INDEX IF NOT EXISTS idx_users_device ON users(device_id);
                """
            )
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


def sign_token(email: str, device_id: str, plan: str, expires_at: int, server_now: int) -> str:
    """
    Matches CryonexApp/jni/auth_crypto.h VerifySignedToken() byte-for-byte:
      email|deviceId|plan|expiresAt|serverNow|nonce|hmacHex64
    """
    em = clean_field(email.lower(), 96)
    dev = clean_field(device_id, 64)
    pl = clean_field(plan, 20) or "pro"
    nonce = secrets.token_hex(6)  # 12 hex chars
    payload = f"{em}|{dev}|{pl}|{int(expires_at)}|{int(server_now)}|{nonce}"
    sig = hmac.new(HMAC_KEY, payload.encode("utf-8"), hashlib.sha256).hexdigest()
    return f"{payload}|{sig}"


def log_audit(conn: sqlite3.Connection, actor: str, action: str, target_email: str = "", detail: str = "") -> None:
    conn.execute(
        "INSERT INTO audit_logs (ts, actor, action, target_email, detail) VALUES (?, ?, ?, ?, ?)",
        (now_epoch(), actor, action, target_email, detail[:250]),
    )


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


class CryonexHandler(BaseHTTPRequestHandler):
    server_version = "CryonexAuth/1.6"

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
        self.end_headers()
        self.wfile.write(raw)

    def _read_json(self) -> dict:
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            return {}
        if length <= 0 or length > 65536:
            return {}
        raw = self.rfile.read(length)
        try:
            obj = json.loads(raw.decode("utf-8"))
            return obj if isinstance(obj, dict) else {}
        except Exception:
            return {}

    def _require_admin(self) -> bool:
        auth = self.headers.get("Authorization", "")
        token = ""
        if auth.startswith("Bearer "):
            token = auth[7:].strip()
        exp = ADMIN_TOKENS.get(token, 0)
        if not token or exp < now_epoch():
            self._send_json(401, {"ok": False, "message": "Admin authentication required"})
            return False
        return True

    def do_GET(self) -> None:
        parsed = urlparse(self.path)
        path = parsed.path

        if path in ("/", "/admin", "/admin/"):
            self._send_html(os.path.join(APP_DIR, "admin.html"))
            return

        if path in ("/health", "/api/health"):
            self._send_json(200, {"ok": True, "service": "CryonexAuth", "version": "1.6", "server_now": now_epoch()})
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

        self._send_json(404, {"ok": False, "message": "Not found"})

    def do_POST(self) -> None:
        path = urlparse(self.path).path
        body = self._read_json()

        if path == "/api/register":
            self._handle_register(body)
        elif path == "/api/login":
            self._handle_login(body)
        elif path == "/api/verify":
            self._handle_verify(body)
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
        else:
            self._send_json(404, {"ok": False, "message": "Endpoint not found"})

    # ------------------------------------------------------------------
    # Client Auth Endpoints
    # ------------------------------------------------------------------
    def _handle_register(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        password = str(body.get("password", ""))
        device_id = clean_field(str(body.get("device_id", "")), 64)
        app_ver = clean_field(str(body.get("app_version", "")), 16)

        if not EMAIL_RE.match(email):
            self._send_json(400, {"ok": False, "message": "Enter a valid email address."})
            return
        if len(password) < 6 or len(password) > 128:
            self._send_json(400, {"ok": False, "message": "Password must be 6-128 characters."})
            return
        if len(device_id) < 8:
            self._send_json(400, {"ok": False, "message": "Invalid device identifier."})
            return

        ts = now_epoch()
        salt = secrets.token_hex(16)
        pw_hash = hash_password(password, salt)
        session_key = secrets.token_hex(24)

        with DB_LOCK:
            conn = get_db()
            try:
                existing = conn.execute("SELECT * FROM users WHERE email = ?", (email,)).fetchone()

                # Pre-provisioned by admin before user created a password -> complete setup seamlessly
                if existing is not None:
                    if existing["password_hash"]:
                        self._send_json(409, {"ok": False, "message": "Account already exists. Please Sign In."})
                        return
                    if existing["banned"]:
                        self._send_json(403, {"ok": False, "banned": True, "email": email, "message": "Account suspended."})
                        return
                    conn.execute(
                        """UPDATE users SET password_hash = ?, salt = ?, device_id = ?, session_key = ?,
                           app_version = ?, last_seen = ? WHERE email = ?""",
                        (pw_hash, salt, device_id, session_key, app_ver, ts, email),
                    )
                    log_audit(conn, "client", "CLAIM_PREPROVISION", email, f"device={device_id[:12]}")
                    conn.commit()
                    exp = int(existing["expires_at"])
                    plan = existing["plan"]
                    if exp > ts:
                        tok = sign_token(email, device_id, plan, exp, ts)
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

                # Check 1-free-trial-per-device lock
                trial_row = conn.execute(
                    "SELECT first_email, claimed_at FROM used_trial_devices WHERE device_id = ?",
                    (device_id,),
                ).fetchone()

                if trial_row is None:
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
                    tok = sign_token(email, device_id, plan, exp, ts)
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
                            "message": "7-Day Free Trial activated!",
                        },
                    )
                else:
                    # Device ALREADY claimed its 1-time free trial -> register without trial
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
                            f"Trial already used by {trial_row['first_email']}",
                        ),
                    )
                    log_audit(
                        conn,
                        "client",
                        "TRIAL_BLOCKED",
                        email,
                        f"device={device_id[:12]} prior={trial_row['first_email']}",
                    )
                    conn.commit()
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "expired": True,
                            "trial_blocked": True,
                            "email": email,
                            "plan": "none",
                            "expires_at": 0,
                            "server_now": ts,
                            "session_key": session_key,
                            "message": "Free trial already claimed on this device. Purchase a plan on Telegram.",
                        },
                    )
            finally:
                conn.close()

    def _handle_login(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        password = str(body.get("password", ""))
        device_id = clean_field(str(body.get("device_id", "")), 64)
        app_ver = clean_field(str(body.get("app_version", "")), 16)

        if not email or not password or len(device_id) < 8:
            self._send_json(400, {"ok": False, "message": "Email, password, and device ID required."})
            return

        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                user = conn.execute("SELECT * FROM users WHERE email = ?", (email,)).fetchone()
                if user is None:
                    self._send_json(401, {"ok": False, "message": "Account not found. Tap Create Account."})
                    return

                if not user["password_hash"]:
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "message": "Pre-activated account found! Switch to Create Account to set your password.",
                        },
                    )
                    return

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
                if bound_dev and bound_dev != device_id:
                    self._send_json(
                        403,
                        {
                            "ok": False,
                            "email": email,
                            "message": "Account is locked to another device. Ask admin on Telegram to reset Device ID.",
                        },
                    )
                    return

                session_key = secrets.token_hex(24)
                conn.execute(
                    "UPDATE users SET device_id = ?, session_key = ?, app_version = ?, last_seen = ? WHERE id = ?",
                    (device_id, session_key, app_ver, ts, user["id"]),
                )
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
                            "session_key": session_key,
                            "message": "Subscription expired. Purchase 1D / 3D / 7D / 30D on Telegram.",
                        },
                    )
                    return

                tok = sign_token(email, device_id, plan, exp, ts)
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
                        "message": "Welcome back!",
                    },
                )
            finally:
                conn.close()

    def _handle_verify(self, body: dict) -> None:
        email = clean_field(str(body.get("email", "")).lower(), 96)
        session_key = clean_field(str(body.get("session_key", "")), 96)
        device_id = clean_field(str(body.get("device_id", "")), 64)
        app_ver = clean_field(str(body.get("app_version", "")), 16)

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

                if user["device_id"] and user["device_id"] != device_id:
                    self._send_json(403, {"ok": False, "message": "Device mismatch. Please Sign In again."})
                    return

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

                tok = sign_token(email, device_id, plan, exp, ts)
                self._send_json(
                    200,
                    {
                        "ok": True,
                        "email": email,
                        "plan": plan,
                        "expires_at": exp,
                        "server_now": ts,
                        "token": tok,
                        "message": "Verified",
                    },
                )
            finally:
                conn.close()

    # ------------------------------------------------------------------
    # Admin API Endpoints
    # ------------------------------------------------------------------
    def _handle_admin_login(self, body: dict) -> None:
        pw = str(body.get("password", ""))
        if not hmac.compare_digest(pw, ADMIN_PASSWORD):
            self._send_json(401, {"ok": False, "message": "Invalid admin password."})
            return
        tok = secrets.token_hex(32)
        ADMIN_TOKENS[tok] = now_epoch() + 86400
        self._send_json(200, {"ok": True, "token": tok, "lan_url": f"http://{get_lan_ip()}:{PORT}"})

    def _handle_admin_stats(self) -> None:
        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                rows = conn.execute("SELECT plan, expires_at, banned, password_hash FROM users").fetchall()
                trial_devices = conn.execute("SELECT COUNT(*) FROM used_trial_devices").fetchone()[0]
            finally:
                conn.close()

        total = len(rows)
        active_paid = 0
        active_trial = 0
        expired = 0
        banned = 0
        pending = 0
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

        self._send_json(
            200,
            {
                "ok": True,
                "server_now": ts,
                "lan_url": f"http://{get_lan_ip()}:{PORT}",
                "stats": {
                    "total_users": total,
                    "active_total": active_paid + active_trial + pending,
                    "active_paid": active_paid,
                    "active_trial": active_trial,
                    "pending": pending,
                    "expired": expired,
                    "banned": banned,
                    "trial_devices": trial_devices,
                },
            },
        )

    def _handle_admin_users(self, q: str, status_filter: str) -> None:
        ts = now_epoch()
        with DB_LOCK:
            conn = get_db()
            try:
                rows = conn.execute("SELECT * FROM users ORDER BY last_seen DESC, id DESC").fetchall()
            finally:
                conn.close()

        users = []
        for r in rows:
            st = compute_user_status(r, ts)
            if status_filter != "all" and st != status_filter:
                continue
            if q and q not in r["email"].lower() and q not in r["device_id"].lower() and q not in r["notes"].lower():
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
        self._send_json(200, {"ok": True, "message": f"Deleted {email}"})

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
    if not ADMIN_PASSWORD:
        print("ERROR: Set CRYONEX_ADMIN_PASS environment variable before starting.", file=sys.stderr)
        sys.exit(1)
    if len(HMAC_KEY) != 32:
        print("ERROR: Set CRYONEX_HMAC_SECRET (64 hex chars) environment variable before starting.", file=sys.stderr)
        sys.exit(1)
    init_db()
    srv = ThreadingHTTPServer((HOST, PORT), CryonexHandler)
    print("=" * 62)
    print("  CRYONEX V1.6 AUTH SERVER & ADMIN PANEL (DOCKER)")
    print("=" * 62)
    print(f"  Listening : {HOST}:{PORT}")
    print(f"  Database  : {DB_PATH}")
    print("=" * 62)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\nShutting down Cryonex Auth Server...")
    finally:
        srv.server_close()


if __name__ == "__main__":
    main()
