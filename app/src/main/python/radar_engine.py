"""Dummy Radar Engine bundled inside APK until GitHub real code is synced."""

IS_DUMMY_ENGINE = True

def reset_network_pools(*args, **kwargs):
    return True

def get_fast_radar_signals(models_dir="", live_dir="", mode_name="LIVE", endpoint="Mainnet", crypto_en=True, forex_en=True, ttl_sec=20.0):
    return [], False, "DUMMY_CODE (Sync GitHub with Password)"
