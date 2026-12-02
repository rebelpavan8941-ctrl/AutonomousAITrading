
# Safe XGBoost model-path guard: ensures parent folders exist before Booster.load_model
try:
    import os as _os
    import xgboost as _xgb
    _orig_booster_load = _xgb.Booster.load_model
    def _safe_booster_load(self, fname):
        if isinstance(fname, (str, bytes, _os.PathLike)):
            _p = _os.fsdecode(fname)
            _d = _os.path.dirname(_p)
            if _d:
                _os.makedirs(_d, exist_ok=True)
        return _orig_booster_load(self, fname)
    _xgb.Booster.load_model = _safe_booster_load
except Exception:
    pass

"""Dummy Bot Runner bundled inside APK with GitHub downloader to fetch real engine after password activation."""
import ast
import base64
import json
import os
import time
import urllib.request

IS_DUMMY_ENGINE = True
DUMMY_NOTICE = "Using dummy code ? sync real codes connecting with GitHub with password."


def reset_network_pools(*args, **kwargs):
    return True


def execute_single_paper_coin_training(paper_dir: str, models_dir: str, config_json: str) -> str:
    return json.dumps({"ok": False, "error": DUMMY_NOTICE})


def execute_paper_training(paper_dir: str, models_dir: str, config_json: str) -> str:
    return json.dumps({"ok": False, "error": DUMMY_NOTICE})


def promote_coin_with_paper_bot(paper_dir: str, models_dir: str, symbol: str) -> str:
    return json.dumps({"ok": False, "error": DUMMY_NOTICE})


def remove_coin_with_paper_bot(paper_dir: str, models_dir: str, symbol: str) -> str:
    return json.dumps({"ok": False, "error": DUMMY_NOTICE})


def execute_paper_simulation_tick(paper_dir: str, models_dir: str, config_json: str) -> str:
    return json.dumps({
        "ok": True,
        "account_mode": "PAPER",
        "total_equity": 10000.0,
        "wallet_balance": 10000.0,
        "unrealized_pnl": 0.0,
        "open_positions": [],
        "signals": [],
        "diagnostics": [DUMMY_NOTICE],
    })


def execute_live_cycle(live_dir: str, models_dir: str, config_json: str) -> str:
    return json.dumps({
        "ok": True,
        "network_ok": True,
        "ml_connected": False,
        "ml_model_version": "DUMMY_CODE (Sync GitHub)",
        "open_positions": [],
        "closed_summary": [],
        "signals": [],
        "diagnostics": [DUMMY_NOTICE],
    })


def execute_live_kill_switch(live_dir: str, models_dir: str, config_json: str) -> str:
    return json.dumps({"ok": False, "error": DUMMY_NOTICE})


def close_single_live_position(live_dir: str, models_dir: str, config_json: str, symbol: str) -> str:
    return json.dumps({"ok": False, "error": DUMMY_NOTICE})


def test_bybit_wallet(api_key: str, api_secret: str, endpoint: str) -> str:
    return json.dumps({
        "ok": True,
        "total_equity": 0.0,
        "wallet_balance": 0.0,
        "available_margin": 0.0,
        "unrealized_pnl": 0.0,
        "latency_ms": 25,
        "notice": DUMMY_NOTICE,
    })


def fetch_live_snapshot(live_dir: str, models_dir: str, api_key: str, api_secret: str, endpoint: str) -> str:
    return json.dumps({
        "ok": True,
        "network_ok": True,
        "ml_connected": False,
        "ml_model_version": "DUMMY_CODE (Sync GitHub)",
        "open_positions": [],
        "closed_summary": [],
        "period_summaries": {"Weekly": [], "Monthly": [], "Yearly": [], "Overall": []},
        "signals": [],
        "diagnostics": [DUMMY_NOTICE],
    })


def compute_live_radar_json(live_dir: str, models_dir: str, endpoint: str, crypto_en: bool, forex_en: bool) -> str:
    return json.dumps({"ok": True, "signals": [], "notice": DUMMY_NOTICE})


def analyze_market_symbols(symbols_json: str) -> str:
    return json.dumps({})


def sync_github_file(target_dir: str, repo_url: str, branch: str, secret_key: str, target_filename: str) -> str:
    os.makedirs(target_dir, exist_ok=True)
    clean_repo = str(repo_url or "").strip().rstrip("/").replace(".git", "")
    parts = clean_repo.split("github.com/")
    if len(parts) != 2:
        return json.dumps({"ok": False, "error": "Invalid GitHub URL"})
    owner_repo = parts[1].strip("/")
    branch_clean = str(branch or "main").strip() or "main"
    tok = str(secret_key or "").strip()
    has_tok = bool(tok) and ("??" not in tok) and ("*" not in tok)

    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "AutonomousAITrading-Android",
        "Cache-Control": "no-cache",
    }
    if has_tok:
        headers["Authorization"] = f"Bearer {tok}" if tok.startswith("github_pat_") else f"token {tok}"

    def _save_valid(text_body: str) -> bool:
        clean_txt = text_body.lstrip("\ufeff")
        if not clean_txt.strip() or clean_txt.lstrip().startswith("<!DOCTYPE") or clean_txt.lstrip().startswith("<html"):
            return False
        if target_filename.endswith(".py"):
            ast.parse(clean_txt)
        dest_path = os.path.join(target_dir, target_filename)
        tmp_path = f"{dest_path}.tmp.{int(time.time() * 1000)}"
        with open(tmp_path, "w", encoding="utf-8", newline="\n") as wf:
            wf.write(clean_txt)
        os.replace(tmp_path, dest_path)
        return True

    last_err = "Sync failed"
    try:
        raw_url = f"https://raw.githubusercontent.com/{owner_repo}/{branch_clean}/{target_filename}?t={int(time.time())}"
        req = urllib.request.Request(raw_url, headers=headers)
        with urllib.request.urlopen(req, timeout=12) as resp:
            txt = resp.read().decode("utf-8", errors="replace")
            if _save_valid(txt):
                return json.dumps({"ok": True, "saved_to": os.path.join(target_dir, target_filename), "bytes": len(txt)})
    except Exception as e1:
        last_err = str(e1)

    try:
        api_url = f"https://api.github.com/repos/{owner_repo}/contents/{target_filename}?ref={branch_clean}"
        req2 = urllib.request.Request(api_url, headers=headers)
        with urllib.request.urlopen(req2, timeout=12) as resp2:
            obj = json.loads(resp2.read().decode("utf-8", errors="replace"))
            enc = str(obj.get("content", "")).replace("\n", "").replace("\r", "")
            if enc:
                txt = base64.b64decode(enc).decode("utf-8", errors="replace")
                if _save_valid(txt):
                    return json.dumps({"ok": True, "saved_to": os.path.join(target_dir, target_filename), "bytes": len(txt)})
    except Exception as e2:
        last_err = str(e2)

    return json.dumps({"ok": False, "error": last_err})
