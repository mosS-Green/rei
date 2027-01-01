from __future__ import annotations

import json
import threading
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from . import _state

MAX_BUTTONS = 3
MAX_ITEMS = 24

_lock = threading.RLock()
_callbacks: dict[str, dict[str, Any]] = {}


@dataclass(frozen=True)
class OverlayButton:
    label: str
    callback: Callable[[], Any]
    id: str | None = None
    style: str = "tonal"  # "filled" | "tonal" | "text"


@dataclass(frozen=True)
class OverlayItem:
    id: str
    mem_id: str
    label: str = ""


class OverlayHandle:
    def __init__(self, overlay_id: str) -> None:
        self.id = str(overlay_id)

    def update(self, **kwargs: Any) -> OverlayHandle:
        return show(self.id, **kwargs)

    def dismiss(self) -> bool:
        return dismiss(self.id)


def can_draw() -> bool:
    """Return True if Display Over Other Apps (SYSTEM_ALERT_WINDOW) is granted."""
    try:
        return bool(_state.call_json("canDrawOverlay", action="overlay.can_draw"))
    except Exception:
        return False


def clear_module_callbacks(module_id: str) -> None:
    with _lock:
        stale = [oid for oid, entry in _callbacks.items() if entry.get("module_id") == module_id]
        for oid in stale:
            _callbacks.pop(oid, None)


def show(
    overlay_id: str,
    *,
    title: str = "",
    subtitle: str = "",
    progress: tuple[float, float, bool] | float | None = None,
    buttons: list[OverlayButton] | None = None,
    items: list[OverlayItem] | None = None,
    on_select: Callable[[str], Any] | None = None,
    on_dismiss: Callable[[], Any] | None = None,
    anchor: str = "bottom",
    dismiss_on_action: bool = True,
    timeout_ms: int = 60_000,
) -> OverlayHandle:
    """Show or update a minimal floating Material 3 Expressive overlay."""
    oid = str(overlay_id).strip()[:64]
    if not oid:
        raise ValueError("overlay_id must be non-empty")

    scope = _state.get_scope()
    btn_specs: list[dict[str, Any]] = []
    btn_map: dict[str, Callable[[], Any]] = {}
    if buttons:
        for idx, btn in enumerate(buttons[:MAX_BUTTONS]):
            action_id = str(btn.id or f"btn_{idx}").strip()
            btn_specs.append({"id": action_id, "label": str(btn.label), "style": str(btn.style or "tonal")})
            if callable(btn.callback):
                btn_map[action_id] = btn.callback

    item_specs: list[dict[str, str]] = []
    if items:
        for it in items[:MAX_ITEMS]:
            item_specs.append({"id": str(it.id), "mem_id": str(it.mem_id), "label": str(it.label)})

    spec: dict[str, Any] = {
        "id": oid,
        "title": str(title),
        "subtitle": str(subtitle),
        "anchor": str(anchor or "bottom").lower(),
        "dismiss_on_action": bool(dismiss_on_action),
        "timeout_ms": int(timeout_ms),
        "has_dismiss": callable(on_dismiss),
    }
    if progress is not None:
        if isinstance(progress, (int, float)):
            spec["progress"] = {"current": max(0.0, min(1.0, float(progress))) * 100.0, "max": 100.0, "indeterminate": False}
        elif isinstance(progress, tuple) and len(progress) == 3:
            cur, mx, indet = progress
            spec["progress"] = {"current": float(cur), "max": float(mx or 100.0), "indeterminate": bool(indet)}
    if btn_specs:
        spec["buttons"] = btn_specs
    if item_specs:
        spec["items"] = item_specs

    with _lock:
        _callbacks[oid] = {
            "module_id": scope.module_id,
            "expected_package": scope.expected_package,
            "buttons": btn_map,
            "on_select": on_select if callable(on_select) else None,
            "on_dismiss": on_dismiss if callable(on_dismiss) else None,
        }

    _state.invoke(
        "showOverlay",
        scope.module_id,
        json.dumps(spec, ensure_ascii=False),
        action="overlay.show",
        check_paused=True,
    )
    return OverlayHandle(oid)


def dismiss(overlay_id: str) -> bool:
    oid = str(overlay_id).strip()[:64]
    with _lock:
        _callbacks.pop(oid, None)
    return bool(_state.invoke("dismissOverlay", oid, action="overlay.dismiss"))


def dispatch_callback(overlay_id: str, event_kind: str, action_id: str = "") -> str:
    """Invoked by Kotlin PluginOverlay on a background thread."""
    oid = str(overlay_id)
    with _lock:
        entry = _callbacks.get(oid)
    if entry is None:
        return json.dumps({"ok": False, "code": "missing_callback"})

    if event_kind == "dismiss":
        cb = entry.get("on_dismiss")
        with _lock:
            _callbacks.pop(oid, None)
        args: tuple[Any, ...] = ()
    elif event_kind == "select":
        cb = entry.get("on_select")
        args = (action_id,)
    elif event_kind == "button":
        cb = (entry.get("buttons") or {}).get(action_id)
        args = ()
    else:
        return json.dumps({"ok": False, "code": "invalid_event"})

    if not callable(cb):
        return json.dumps({"ok": True, "called": False})

    scope = _state.CallScope(
        owner_id=f"overlay:{oid}",
        module_id=entry.get("module_id"),
        cmd=f"overlay:{event_kind}",
        expected_package=entry.get("expected_package"),
    )
    try:
        with _state.use_scope(scope, clear_refs=True):
            cb(*args)
        return json.dumps({"ok": True, "called": True})
    except Exception as exc:
        return _state.format_error_json(exc)
