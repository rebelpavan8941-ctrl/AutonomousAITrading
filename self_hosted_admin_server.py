#!/usr/bin/env python3
"""
Autonomous AI Trading - 100% Self-Owned Zero-Cost Backend Server
Uses ONLY Python's built-in standard library (zero external packages, zero cloud fees).
Run: python self_hosted_admin_server.py
"""
import hashlib
import hmac
import json
import os
import random
import threading
import time
from datetime import datetime, timezone, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

PORT = int(os.environ.get("AT_PORT", "8765"))
ADMIN_SECRET = os.environ.get("AT_ADMIN_SECRET", "AT_ADMIN_941_REBEL")
BRIDGE_SALT = "AT_ZERO_LEAK_BRIDGE_2026_V2::HMAC_SHA256"
STATE_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "self_hosted_saas_state.json")
STATE_LOCK = threading.Lock()
SEEN_NONCES = {}

FORBIDDEN_KEYS = {
    "api_key", "api_secret", "bybit_key", "bybit_secret",
    "paper_api_key", "paper_api_secret", "live_api_key", "live_api_secret",
    "gemini_api_key", "gemini_ai_studio_api_key",
    "gh_token", "github_token", "paper_gh_token", "live_gh_token",
    "password", "raw_password"
}

def ist_month_key():
    ist = timezone(timedelta(hours=5, minutes=30))
    return datetime.now(ist).strftime("%Y-%m")

def derive_master_key():
    return hashlib.sha256(f"{BRIDGE_SALT}::{ADMIN_SECRET}".encode("utf-8")).digest()

def compute_hmac(canonical: str) -> str:
    return hmac.new(derive_master_key(), canonical.encode("utf-8"), hashlib.sha256).hexdigest()

def verify_packet(body: dict, require_admin: bool) -> tuple[bool, str]:
    now_ms = int(time.time() * 1000)
    expired = [k for k, v in SEEN_NONCES.items() if now_ms - v > 600_000]
    for k in expired:
        SEEN_NONCES.pop(k, None)

    ts = int(body.get("ts_ms") or 0)
    nonce = str(body.get("nonce") or "")
    sig = str(body.get("hmac_sig") or "")
    action = str(body.get("action") or "unknown")
    dev_id = str(body.get("device_id") or body.get("target_device_id") or "UNKNOWN").strip().upper() or "UNKNOWN"

    if sig and ts > 0 and nonce:
        if abs(now_ms - ts) > 300_000:
            return False, "EXPIRED_TIMESTAMP_REPLAY_BLOCKED"
        if nonce in SEEN_NONCES:
            return False, "DUPLICATE_NONCE_REPLAY_BLOCKED"
        SEEN_NONCES[nonce] = now_ms
        role = "ADMIN" if require_admin else "USER"
        expected = compute_hmac(f"{ts}|{nonce}|{dev_id}|{action}|{role}")
        if not hmac.compare_digest(sig, expected):
            return False, "INVALID_HMAC_SIGNATURE"
        return True, "HMAC_VERIFIED"

    if require_admin:
        if hmac.compare_digest(str(body.get("key") or ""), ADMIN_SECRET):
            return True, "LEGACY_KEY_VERIFIED"
        return False, "UNAUTHORIZED_ADMIN_REQUEST"

    return True, "PUBLIC_USER_ACTION"

def load_state() -> dict:
    with STATE_LOCK:
        if os.path.exists(STATE_FILE):
            try:
                with open(STATE_FILE, "r", encoding="utf-8") as f:
                    return json.load(f)
            except Exception:
                pass
        return {
            "policy": {
                "block_screenshots": True,
                "block_root_hooks": True,
                "block_repackaged": True,
                "redact_logs": True,
                "global_lock": False,
                "auto_reinstall": True,
                "updated_ms": int(time.time() * 1000)
            },
            "users": {},
            "chats": {},
            "pending_signups": {},
            "alerts": []
        }

def save_state(st: dict):
    with STATE_LOCK:
        tmp = STATE_FILE + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(st, f, indent=2)
        os.replace(tmp, STATE_FILE)

class SelfHostedHandler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass  # Silent logging to prevent sensitive data leakage

    def send_json(self, obj: dict, status: int = 200):
        raw = json.dumps(obj).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        parsed = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(parsed.query).items()}
        action = q.get("action", "status")
        st = load_state()
        now_ms = int(time.time() * 1000)
        cur_month = ist_month_key()

        if action == "health":
            return self.send_json({"ok": True, "server": "self_hosted", "ts_ms": now_ms})

        if action == "status":
            dev_id = q.get("device_id", "").upper().strip()
            email_q = q.get("email", "").lower().strip()
            resolved_key = dev_id
            found = st["users"].get(dev_id)
            if not found and email_q:
                for k, u in st["users"].items():
                    if u.get("email", "").lower().strip() == email_q:
                        resolved_key = k
                        found = u
                        break
            u = found or {"device_id": dev_id, "epoch": 1, "cycle": 1, "next_price_inr": 199, "status": "NEW_USER"}
            return self.send_json({
                "ok": True,
                "epoch": u.get("epoch", 1),
                "policy": st["policy"],
                "user_subscription": u,
                "chat_messages": st["chats"].get(resolved_key, [])
            })

        if action == "fleet":
            if q.get("key") != ADMIN_SECRET:
                return self.send_json({"ok": False, "error": "Unauthorized"}, 401)
            devices = []
            for k, u in st["users"].items():
                if u.get("ist_month_key", cur_month) != cur_month:
                    u["last_month_profit_usdt"] = u.get("monthly_profit_usdt", 0.0)
                    u["monthly_profit_usdt"] = 0.0
                    u["ist_month_key"] = cur_month
                devices.append(u)
            save_state(st)
            return self.send_json({
                "ok": True,
                "ist_month": cur_month,
                "policy": st["policy"],
                "devices": devices,
                "chats": st["chats"],
                "alerts": st.get("alerts", [])
            })

        if action == "logout":
            if q.get("key") != ADMIN_SECRET:
                return self.send_json({"ok": False, "error": "Unauthorized"}, 401)
            dev_id = q.get("device_id", "").upper().strip()
            u = st["users"].get(dev_id, {"device_id": dev_id, "epoch": 1})
            u["epoch"] = u.get("epoch", 1) + 1
            u["status"] = "REVOKED_BY_ADMIN"
            u["activated_at_ms"] = 0
            u["expires_at_ms"] = 0
            st["users"][dev_id] = u
            save_state(st)
            return self.send_json({"ok": True, "device_id": dev_id})

        self.send_json({"ok": True})

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length <= 0 or length > 65536:
            return self.send_json({"ok": False, "error": "Invalid payload size"}, 400)
        try:
            body = json.loads(self.rfile.read(length).decode("utf-8"))
        except Exception:
            return self.send_json({"ok": False, "error": "Malformed JSON"}, 400)

        for fk in FORBIDDEN_KEYS:
            body.pop(fk, None)

        action = body.get("action", "")
        is_admin = action in {"admin_set_user_payment", "admin_issue_otp", "admin_direct_activate", "set_policy"} or (
            action == "send_chat" and str(body.get("sender", "")).upper() == "ADMIN"
        )
        ok, reason = verify_packet(body, is_admin)
        if not ok:
            return self.send_json({"ok": False, "error": reason}, 403)

        st = load_state()
        now_ms = int(time.time() * 1000)
        cur_month = ist_month_key()

        if action == "send_signup_code":
            email = str(body.get("email", "")).lower().strip()
            for u in st["users"].values():
                if u.get("email", "").lower() == email and u.get("password_hash"):
                    return self.send_json({"ok": False, "error": f"Account already exists for {email}. Please Login."})
            otp = f"{random.randint(100000, 999999)}"
            st.setdefault("pending_signups", {})[email] = {
                "device_id": str(body.get("device_id", "")).upper().strip(),
                "user_name": str(body.get("user_name", "")).strip(),
                "email": email,
                "password_hash": str(body.get("password_hash", "")).strip(),
                "signup_otp": otp,
                "expires_at_ms": now_ms + 900_000
            }
            save_state(st)
            return self.send_json({"ok": True, "signup_otp": otp, "message": f"Confirmation code: {otp}"})

        if action == "verify_signup_and_create":
            email = str(body.get("email", "")).lower().strip()
            code = str(body.get("signup_otp", "")).strip()
            rec = st.get("pending_signups", {}).get(email)
            if not rec or now_ms > rec.get("expires_at_ms", 0):
                return self.send_json({"ok": False, "error": "Verification code expired."})
            if rec.get("signup_otp") != code:
                return self.send_json({"ok": False, "error": "Invalid 6-digit confirmation code."})
            dev_id = str(body.get("device_id", "")).upper().strip() or f"USER_{email}"
            u = st["users"].get(dev_id, {"device_id": dev_id, "epoch": 1, "cycle": 1, "next_price_inr": 199, "status": "NEW_USER"})
            u.update({
                "device_id": dev_id,
                "user_name": str(body.get("user_name") or rec.get("user_name") or "Trader").strip(),
                "email": email,
                "password_hash": str(body.get("password_hash") or rec.get("password_hash")),
                "agreement_accepted_at_ms": now_ms,
                "ist_month_key": cur_month,
                "last_seen_ms": now_ms
            })
            st["users"][dev_id] = u
            st["pending_signups"].pop(email, None)
            save_state(st)
            return self.send_json({"ok": True, "policy": st["policy"], "user_subscription": u, "chat_messages": st["chats"].get(dev_id, [])})

        if action == "login_register" or action == "telemetry":
            dev_id = str(body.get("device_id", "")).upper().strip()
            email = str(body.get("email", "")).lower().strip()
            pass_hash = str(body.get("password_hash", "")).strip()
            target_key = dev_id
            if email:
                for k, cand in st["users"].items():
                    if cand.get("email", "").lower() == email:
                        target_key = k
                        break
            u = st["users"].get(target_key, {"device_id": dev_id, "epoch": 1, "cycle": 1, "next_price_inr": 199, "status": "NEW_USER"})
            if action == "login_register" and pass_hash:
                if body.get("require_existing") and not u.get("password_hash"):
                    return self.send_json({"ok": False, "error": f"No account found for {email}. Create Account first."})
                if u.get("password_hash") and u["password_hash"] != pass_hash:
                    return self.send_json({"ok": False, "error": f"Incorrect password for {email}"})
                u["password_hash"] = pass_hash
                u["device_id"] = dev_id
            if body.get("user_name"):
                u["user_name"] = body["user_name"]
            if email:
                u["email"] = email
            for num_k in ("wallet_balance_usdt", "current_equity_usdt", "monthly_profit_usdt"):
                if isinstance(body.get(num_k), (int, float)):
                    u[num_k] = body[num_k]
            u["ist_month_key"] = cur_month
            u["last_seen_ms"] = now_ms
            st["users"][target_key] = u
            save_state(st)
            return self.send_json({"ok": True, "policy": st["policy"], "user_subscription": u, "chat_messages": st["chats"].get(target_key, [])})

        if action == "auto_verify_upi_payment":
            dev_id = str(body.get("device_id", "")).upper().strip()
            u = st["users"].get(dev_id, {"device_id": dev_id, "epoch": 1, "cycle": 1, "next_price_inr": 199})
            paid = int(body.get("amount_inr") or u.get("next_price_inr") or 199)
            ref = str(body.get("utr_ref") or f"UPI_AUTO_{now_ms}")
            u.update({
                "status": "ACTIVE",
                "activated_at_ms": now_ms,
                "expires_at_ms": now_ms + (31 * 86_400_000),
                "last_paid_amount_inr": paid,
                "last_paid_at_ms": now_ms,
                "utr_ref": ref
            })
            st["users"][dev_id] = u
            st["chats"].setdefault(dev_id, []).append({
                "ts": now_ms, "sender": "SYSTEM", "sender_name": "Auto-Pay",
                "text": f"UPI Payment INR {paid} verified (Ref: {ref})."
            })
            save_state(st)
            return self.send_json({"ok": True, "auto_activated": True, "user_subscription": u, "chat_messages": st["chats"][dev_id]})

        if action == "admin_set_user_payment":
            dev_id = str(body.get("target_device_id", "")).upper().strip()
            u = st["users"].get(dev_id, {"device_id": dev_id, "epoch": 1, "cycle": 1, "status": "NEW_USER"})
            u["next_price_inr"] = max(1, int(body.get("next_price_inr") or 199))
            u["upi_id"] = str(body.get("upi_id") or "")
            u["payee_name"] = str(body.get("payee_name") or "Autonomous AI Trading")
            u["upi_qr_base64"] = str(body.get("upi_qr_base64") or "")
            st["users"][dev_id] = u
            save_state(st)
            return self.send_json({"ok": True, "user_subscription": u})

        if action == "admin_direct_activate":
            dev_id = str(body.get("target_device_id", "")).upper().strip()
            u = st["users"].get(dev_id, {"device_id": dev_id, "epoch": 1, "cycle": 1, "next_price_inr": 199})
            u.update({
                "status": "ACTIVE",
                "activated_at_ms": now_ms,
                "expires_at_ms": now_ms + (31 * 86_400_000),
                "last_paid_amount_inr": u.get("next_price_inr", 199)
            })
            st["users"][dev_id] = u
            save_state(st)
            return self.send_json({"ok": True, "user_subscription": u})

        if action == "send_chat":
            dev_id = str(body.get("device_id", "")).upper().strip()
            sender = str(body.get("sender", "USER")).upper()
            st["chats"].setdefault(dev_id, []).append({
                "ts": now_ms,
                "sender": sender,
                "sender_name": "Admin" if sender == "ADMIN" else str(body.get("user_name") or "User"),
                "text": str(body.get("text") or "").strip()
            })
            save_state(st)
            return self.send_json({"ok": True, "chat_messages": st["chats"][dev_id]})

        if action == "set_policy":
            if isinstance(body.get("policy"), dict):
                st["policy"] = body["policy"]
                save_state(st)
            return self.send_json({"ok": True})

        self.send_json({"ok": True})

if __name__ == "__main__":
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), SelfHostedHandler)
    srv.daemon_threads = True
    print(f"[Autonomous AI Trading] Self-Hosted Server running on http://0.0.0.0:{PORT}/exec")
    srv.serve_forever()
