"""Fail closed before any hardware acceptance process is started."""
import os


def require_isolated_warp() -> None:
    if os.environ.get("USERNAME") != "WDAGUtilityAccount":
        raise RuntimeError("Refusing GPU acceptance outside Windows Sandbox")
    if os.environ.get("ONCRAFT_SANDBOX_CONFIRMED") != "1":
        raise RuntimeError("Missing ONCRAFT_SANDBOX_CONFIRMED=1")
    if os.environ.get("ONCRAFT_FORCE_WARP") != "1":
        raise RuntimeError("Missing ONCRAFT_FORCE_WARP=1")
