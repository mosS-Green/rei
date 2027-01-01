from __future__ import annotations

import json
from typing import Any

from . import _state
from .types import MemEntry


class MemClient:
    def info(self, mem_id: str) -> MemEntry:
        data = _state.call_json("memInfo", mem_id, action="mem.info")
        return MemEntry.from_dict(data if isinstance(data, dict) else {"id": mem_id})

    def list(self) -> list[MemEntry]:
        raw = _state.call_json("memList", action="mem.list") or []
        return [MemEntry.from_dict(item) for item in raw if isinstance(item, dict)]

    def delete(self, mem_id: str) -> bool:
        return bool(_state.call_json("memDelete", mem_id, action="mem.delete"))

    def put_bytes(
        self,
        data: bytes,
        mime_type: str = "application/octet-stream",
        display_name: str = "media.bin",
    ) -> str:
        """Store raw bytes directly in RAM MemStore and return the mem_id."""
        import base64

        scope = _state.get_scope()
        b64 = base64.b64encode(data).decode("ascii")
        return str(
            _state.call_json(
                "memPut",
                scope.module_id,
                b64,
                str(mime_type),
                str(display_name),
                action="mem.put_bytes",
            )
        )

    def share_uri(self, mem_id: str, target_package: str | None = None) -> str:
        scope = _state.get_scope()
        return str(
            _state.call_json(
                "memShareUri",
                scope.module_id,
                mem_id,
                target_package,
                action="mem.share_uri",
            )
        )

    def share(
        self,
        mem_id: str,
        target_package: str | None = None,
        caption: str | None = None,
    ) -> bool:
        """Launch ACTION_SEND with a RAM-only MemStore entry and optional caption."""
        scope = _state.get_scope()
        return bool(
            _state.call_json(
                "memShareIntent",
                scope.module_id,
                mem_id,
                target_package,
                caption,
                action="mem.share",
            )
        )

    def render_card(
        self,
        title: str,
        subtitle: str = "",
        *,
        meta: str | None = None,
        badge: str | None = None,
        progress: float | None = None,
        total: float | None = None,
        time_left: str | None = None,
        time_right: str | None = None,
        art_mem_id: str | None = None,
        icon_mem_id: str | None = None,
        fallback_glyph: str | None = None,
        quality: int = 85,
        display_name: str | None = None,
        format: str = "jpeg",
        fit_square: int = 0,
        mime_type: str | None = None,
        max_bytes: int = 0,
    ) -> dict[str, Any]:
        """Render a generic RAM card (JPEG or WebP, optional square fit) from a JSON spec."""
        scope = _state.get_scope()
        fmt = str(format or "jpeg").lower()
        spec: dict[str, Any] = {
            "title": str(title),
            "subtitle": str(subtitle),
            "quality": int(quality),
            "format": fmt,
            "display_name": str(display_name) if display_name else ("card.webp" if fmt == "webp" else "card.jpg"),
        }
        if fit_square:
            spec["fit_square"] = int(fit_square)
        if mime_type:
            spec["mime_type"] = str(mime_type)
        if max_bytes > 0:
            spec["max_bytes"] = int(max_bytes)
        if meta is not None:
            spec["meta"] = str(meta)
        if badge is not None:
            spec["badge"] = str(badge)
        if progress is not None:
            spec["progress"] = float(progress)
        if total is not None:
            spec["total"] = float(total)
        if time_left is not None:
            spec["time_left"] = str(time_left)
        if time_right is not None:
            spec["time_right"] = str(time_right)
        if art_mem_id:
            spec["art_mem_id"] = str(art_mem_id)
        if icon_mem_id:
            spec["icon_mem_id"] = str(icon_mem_id)
        if fallback_glyph:
            spec["fallback_glyph"] = str(fallback_glyph)
        data = _state.call_json(
            "memRenderCard",
            scope.module_id,
            json.dumps(spec, ensure_ascii=False),
            action="mem.render_card",
        )
        return data if isinstance(data, dict) else {}

    def render_layers(
        self,
        layers: list[dict[str, Any]],
        *,
        width: int = 512,
        height: int = 512,
        radius: float = 0,
        bg: str | None = None,
        stroke: str | None = None,
        stroke_w: float = 2.0,
        dominant_from: str | None = None,
        format: str = "webp",
        quality: int = 80,
        display_name: str | None = None,
        mime_type: str | None = None,
        max_bytes: int = 0,
    ) -> dict[str, Any]:
        """Render a custom multi-layer card from pure Python bounds/style dicts (no APK rebuild)."""
        scope = _state.get_scope()
        fmt = str(format or "webp").lower()
        spec: dict[str, Any] = {
            "layers": layers,
            "width": int(width),
            "height": int(height),
            "radius": float(radius),
            "format": fmt,
            "quality": int(quality),
            "display_name": str(display_name) if display_name else ("card.webp" if fmt == "webp" else "card.jpg"),
        }
        if bg:
            spec["bg"] = str(bg)
        if stroke:
            spec["stroke"] = str(stroke)
            spec["stroke_w"] = float(stroke_w)
        if dominant_from:
            spec["dominant_from"] = str(dominant_from)
        if mime_type:
            spec["mime_type"] = str(mime_type)
        if max_bytes > 0:
            spec["max_bytes"] = int(max_bytes)
        data = _state.call_json(
            "memRenderCard",
            scope.module_id,
            json.dumps(spec, ensure_ascii=False),
            action="mem.render_layers",
        )
        return data if isinstance(data, dict) else {}


class ClipboardClient:
    def set(self, text: str) -> bool:
        scope = _state.get_scope()
        return bool(
            _state.call_json(
                "clipboardSet",
                scope.module_id,
                scope.session_id,
                str(text),
                action="clipboard.set",
            )
        )

    def last(self) -> str | None:
        return _state.call_json("clipboardLast", action="clipboard.last")


mem = MemClient()
clipboard = ClipboardClient()


def toast(message: Any) -> None:
    text = str(message)
    if text:
        _state.get_bridge().toast(text)


def jobs_summary() -> str:
    return str(_state.call_json("jobsSummary", action="sessions.summary") or "No active jobs")


def now_playing(include_art: bool = False) -> dict[str, Any] | None:
    """Read raw active media metadata (and optional MemStore art/icon handles)."""
    scope = _state.get_scope()
    data = _state.call_json(
        "nowPlaying",
        scope.module_id,
        bool(include_art),
        action="now_playing",
    )
    return data if isinstance(data, dict) else None


def commit_media(
    mem_id: str,
    mime_type: str = "image/webp.wasticker",
    target_package: str | None = None,
    description: str = "media",
) -> dict[str, Any]:
    """Swap to the headless Media IME, commit a MemStore URI via commitContent(), and revert."""
    scope = _state.get_scope()
    data = _state.call_json(
        "imeCommitMedia",
        scope.module_id,
        str(mem_id),
        str(mime_type),
        target_package,
        str(description),
        action="commit_media",
    )
    return data if isinstance(data, dict) else {}
