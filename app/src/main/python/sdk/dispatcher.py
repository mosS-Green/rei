from __future__ import annotations

import asyncio
import inspect
import json
import threading
from collections.abc import Callable, Iterator
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass
from typing import Any

from . import _state
from .types import Event


@dataclass(frozen=True)
class CommandEntry:
    cmd_id: str
    module_id: str
    is_builtin: bool
    package: str
    name: str
    prefix: str
    suffix: str | None
    match_mode: str
    auto_clear: bool
    handler: Callable[..., Any]
    doc: str = ""
    pattern: str | None = None

    def __str__(self) -> str:
        info = dict(self.__dict__)
        info["handler"] = getattr(self.handler, "__name__", repr(self.handler))
        return json.dumps(info, indent=2, ensure_ascii=False, default=str)


@dataclass(frozen=True)
class EventEntry:
    module_id: str
    package: str
    event_name: str
    handler: Callable[..., Any]

    def __str__(self) -> str:
        info = dict(self.__dict__)
        info["handler"] = getattr(self.handler, "__name__", repr(self.handler))
        return json.dumps(info, indent=2, ensure_ascii=False, default=str)


_lock = threading.RLock()
_commands: dict[str, CommandEntry] = {}
_events: list[EventEntry] = []
_seq = 0
_reg_target: ContextVar[tuple[str, bool]] = ContextVar("rei_reg_target", default=("__repl__", False))


@contextmanager
def registration_scope(module_id: str, is_builtin: bool) -> Iterator[None]:
    token = _reg_target.set((module_id, is_builtin))
    try:
        yield
    finally:
        _reg_target.reset(token)


def current_registration_target() -> tuple[str, bool]:
    return _reg_target.get()


def clear_all() -> None:
    with _lock:
        _commands.clear()
        _events.clear()


def clear_module(module_id: str) -> None:
    with _lock:
        for cid in [k for k, v in _commands.items() if v.module_id == module_id]:
            del _commands[cid]
        _events[:] = [e for e in _events if e.module_id != module_id]


def register_command(
    *,
    module_id: str,
    is_builtin: bool,
    package: str,
    name: str,
    prefix: str,
    suffix: str | None,
    match_mode: str,
    auto_clear: bool,
    handler: Callable[..., Any],
    pattern: str | None = None,
) -> str:
    global _seq
    with _lock:
        _seq += 1
        cmd_id = f"{module_id}:{_seq}"
        _commands[cmd_id] = CommandEntry(
            cmd_id=cmd_id,
            module_id=module_id,
            is_builtin=is_builtin,
            package=package,
            name=name,
            prefix=prefix,
            suffix=suffix,
            match_mode=match_mode,
            auto_clear=auto_clear,
            handler=handler,
            doc=(handler.__doc__ or "").strip(),
            pattern=pattern,
        )
        return cmd_id


def register_event(
    *,
    module_id: str,
    package: str,
    event_name: str,
    handler: Callable[..., Any],
) -> None:
    with _lock:
        _events.append(EventEntry(module_id=module_id, package=package, event_name=event_name, handler=handler))


def build_index(global_prefix: str = ".") -> dict[str, Any]:
    with _lock:
        cmds = list(_commands.values())
        evs = list(_events)

    triggers: list[dict[str, Any]] = []
    for entry in cmds:
        effective_prefix = entry.prefix or global_prefix
        if not effective_prefix:
            continue
        full_trigger = effective_prefix + entry.name
        triggers.append(
            {
                "cmd_id": entry.cmd_id,
                "module_id": entry.module_id,
                "is_builtin": entry.is_builtin,
                "package": entry.package,
                "cmd": entry.name,
                "prefix": effective_prefix,
                "uses_global_prefix": not entry.prefix,
                "suffix": entry.suffix,
                "trigger": full_trigger,
                "match": entry.match_mode,
                "auto_clear": entry.auto_clear,
                "pattern": entry.pattern,
            }
        )
    triggers.sort(key=lambda item: len(item["trigger"]), reverse=True)

    events_map: dict[str, set[str]] = {}
    for ev in evs:
        events_map.setdefault(ev.package, set()).add(ev.event_name)
    events_out = {pkg: sorted(names) for pkg, names in events_map.items()}
    return {"triggers": triggers, "events": events_out}


def _invoke_handler(handler: Callable[..., Any], arg: Any) -> Any:
    if inspect.iscoroutinefunction(handler):
        return asyncio.run(handler(arg))
    result = handler(arg)
    if inspect.iscoroutine(result):
        return asyncio.run(result)
    return result


def dispatch_command(cmd_id: str, ctx_json: str) -> str:
    with _lock:
        entry = _commands.get(cmd_id)
    if entry is None:
        return json.dumps({"ok": False, "code": "missing_command", "error": f"Unknown command {cmd_id}"})

    from . import loader

    meta = json.loads(ctx_json)
    ctx_cls = loader.get_context_class(str(meta.get("package") or ""))
    ctx = ctx_cls(meta=meta, module_id=entry.module_id)
    scope = _state.CallScope(
        owner_id=ctx.id,
        module_id=entry.module_id,
        session_id=ctx.id,
        cmd=ctx.cmd,
        chat=ctx.chat.to_dict(),
        expected_package=ctx.package,
    )

    try:
        with _state.use_scope(scope, clear_refs=True):
            returned = _invoke_handler(entry.handler, ctx)
        return json.dumps(
            {
                "ok": True,
                "acted": ctx.acted,
                "returned": returned if isinstance(returned, str) else None,
            },
            ensure_ascii=False,
        )
    except Exception as exc:
        return _state.format_error_json(exc, include_err_type=True)


def _parse_event_payload(payload_json: str) -> Any:
    if not payload_json:
        return None
    try:
        return json.loads(payload_json)
    except Exception:
        return payload_json


def dispatch_event(package_name: str, event_name: str, payload_json: str) -> str:
    with _lock:
        targets = [
            e
            for e in _events
            if (e.package == package_name or (e.package == "*" and e.module_id)) and e.event_name == event_name
        ]
    if not targets:
        return json.dumps({"ok": True, "count": 0, "errors": []})

    event_obj = Event(
        package=package_name,
        type=event_name,
        payload=_parse_event_payload(payload_json),
        raw_payload=payload_json,
    )
    errors: list[dict[str, str]] = []
    for entry in targets:
        scope = _state.CallScope(
            owner_id=f"ev:{entry.module_id}:{event_name}",
            module_id=entry.module_id,
            cmd=event_name,
            expected_package=package_name,
        )
        try:
            with _state.use_scope(scope, clear_refs=True):
                _invoke_handler(entry.handler, event_obj)
        except Exception as exc:
            errors.append(
                {
                    "module_id": entry.module_id,
                    "error": f"{type(exc).__name__}: {exc}",
                }
            )
    return json.dumps({"ok": len(errors) == 0, "count": len(targets), "errors": errors}, ensure_ascii=False)
