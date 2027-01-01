from __future__ import annotations

import re
from collections.abc import Callable
from typing import Any

from . import dispatcher

_CMD_NAME_RE = re.compile(r"^[A-Za-z0-9_-]{1,48}$")
_VALID_MODES = frozenset({"start", "exact", "end", "any"})


def _normalize_prefixes(raw: str | list[str] | tuple[str, ...] | None) -> list[str]:
    if raw is None:
        return [""]
    if isinstance(raw, str):
        return [raw] if raw else [""]
    out = [p for p in raw if isinstance(p, str) and p]
    return out or [""]


class Session:
    """Package-scoped command and event registrar (Pyrogram-style)."""

    def __init__(self, package: str, module_id: str, is_builtin: bool) -> None:
        self.package = package
        self._module_id = module_id
        self._is_builtin = is_builtin

    def cmd(
        self,
        name: str,
        fn: Callable[..., Any] | None = None,
        *,
        prefix: str | list[str] | tuple[str, ...] | None = None,
        suffix: str | None = None,
        match: str = "start",
        auto_clear: bool = True,
        pattern: str | None = None,
    ) -> Callable[..., Any]:
        if not isinstance(name, str) or not _CMD_NAME_RE.match(name):
            raise ValueError(f"Invalid command name: {name!r}")
        mode = match.strip().lower() if isinstance(match, str) else "start"
        if mode not in _VALID_MODES:
            mode = "start"
        clean_suffix = suffix if (isinstance(suffix, str) and suffix) else None
        prefixes = _normalize_prefixes(prefix)

        def register(handler: Callable[..., Any]) -> Callable[..., Any]:
            if not callable(handler):
                raise TypeError("Command handler must be callable")
            for pfx in prefixes:
                dispatcher.register_command(
                    module_id=self._module_id,
                    is_builtin=self._is_builtin,
                    package=self.package,
                    name=name,
                    prefix=pfx,
                    suffix=clean_suffix,
                    match_mode=mode,
                    auto_clear=bool(auto_clear),
                    handler=handler,
                    pattern=pattern if (isinstance(pattern, str) and pattern) else None,
                )
            return handler

        if fn is not None:
            return register(fn)
        return register

    def on(
        self,
        event_name: str,
        fn: Callable[..., Any] | None = None,
    ) -> Callable[..., Any]:
        if not isinstance(event_name, str) or not event_name.strip():
            raise ValueError("event_name must be a non-empty string")
        clean_event = event_name.strip()

        def register(handler: Callable[..., Any]) -> Callable[..., Any]:
            if not callable(handler):
                raise TypeError("Event handler must be callable")
            dispatcher.register_event(
                module_id=self._module_id,
                package=self.package,
                event_name=clean_event,
                handler=handler,
            )
            return handler

        if fn is not None:
            return register(fn)
        return register


class App:
    def session(self, package: str) -> Session:
        if not isinstance(package, str) or not package.strip():
            raise ValueError("package must be a non-empty string")
        module_id, is_builtin = dispatcher.current_registration_target()
        return Session(package=package.strip(), module_id=module_id, is_builtin=is_builtin)


app = App()
