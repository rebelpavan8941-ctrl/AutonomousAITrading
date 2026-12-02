"""Dummy AI Regime Copilot bundled inside APK until GitHub real code is synced."""
import json

IS_DUMMY_ENGINE = True
DUMMY_MSG = "Using dummy code ? sync real codes connecting with GitHub with password."

def discover_and_rank_online_strategies_json(existing_catalog_json: str) -> str:
    return existing_catalog_json if existing_catalog_json else "[]"

def evaluate_active_strategies_health_json(strategies_json: str) -> str:
    return strategies_json if strategies_json else "[]"

def export_full_state_bundle_json(paper_dir: str, live_dir: str, models_dir: str) -> str:
    return json.dumps({"ok": False, "error": DUMMY_MSG})

def import_full_state_bundle_json(base_files_dir: str, bundle_json: str) -> str:
    return json.dumps({"ok": False, "error": DUMMY_MSG})

def audit_bot_codes_for_upgrades(paper_dir: str, live_dir: str, models_dir: str, reset_epoch: int = 0) -> str:
    return json.dumps({"ok": True, "new_upgrades": [DUMMY_MSG]})

def discover_and_sync_gemini_strategies(api_key: str, paper_dir: str, live_dir: str) -> str:
    return json.dumps({"ok": False, "message": DUMMY_MSG})

def audit_live_coins(coins_json: str) -> str:
    return json.dumps({"remove": []})

def run_agentic_ai_supervisor(*args, **kwargs) -> str:
    return json.dumps({"ok": False, "skipped": True, "reasoning": DUMMY_MSG})

def evaluate_and_tune_parameters(mode_name: str, cfg_json: str, state_dir: str) -> str:
    return json.dumps({"changed": False, "fingerprint": "DUMMY", "summary": DUMMY_MSG})

def plan_daily_ai_portfolio(*args, **kwargs) -> str:
    return json.dumps({"ok": False, "reason": DUMMY_MSG})

def rank_coins_for_live_promotion(*args, **kwargs) -> str:
    return json.dumps({"promote_coins": []})

def cleanup_storage_and_artifacts(*args, **kwargs) -> dict:
    return {"removed_files": 0, "reclaimed_kb": 0.0}

def get_fast_reports_json(*args, **kwargs) -> str:
    return json.dumps({"ok": True, "paper_summary": {"portfolio": {}}, "live_summary": {"portfolio": {}}, "live_history": {"trades": []}})
