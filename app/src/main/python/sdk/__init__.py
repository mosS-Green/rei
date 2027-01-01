from __future__ import annotations

from typing import Any

from . import _state, deps, dialog, dispatcher, errors, loader, notifications, overlay
from .app import App, Session, app
from .context import Context, NotifyHandle
from .device import device
from .dialog import DialogButton, show_dialog
from .env import env
from .jobs import JobInfo, jobs
from .media import clipboard, commit_media, jobs_summary, mem, now_playing, toast
from .notifications import NotificationButton, NotificationHandle, show_notification
from .screen import (
    ACTIONS,
    GLOBAL,
    Node,
    Snapshot,
    dump,
    find,
    gesture,
    global_action,
    long_press,
    node_action,
    screenshot,
    sleep,
    sleep_ms,
    snapshot,
    swipe,
    tap,
    wait_for,
)
from .storage import storage
from .types import Bounds, Chat, ContextMatch, Event, MemEntry, Message, StorageEntry


def init(bridge: Any, root_dir: str) -> None:
    """Initialize the Python SDK against Kotlin's HostBridge and filesDir/python/ root."""
    _state.configure(bridge, root_dir)


__all__ = [
    "ACTIONS",
    "GLOBAL",
    "App",
    "Bounds",
    "Chat",
    "Context",
    "ContextMatch",
    "DialogButton",
    "Event",
    "JobInfo",
    "MemEntry",
    "Message",
    "Node",
    "NotificationButton",
    "NotificationHandle",
    "NotifyHandle",
    "Session",
    "Snapshot",
    "StorageEntry",
    "app",
    "clipboard",
    "commit_media",
    "deps",
    "device",
    "dialog",
    "dispatcher",
    "dump",
    "env",
    "errors",
    "find",
    "gesture",
    "global_action",
    "init",
    "jobs",
    "jobs_summary",
    "loader",
    "long_press",
    "mem",
    "node_action",
    "notifications",
    "now_playing",
    "overlay",
    "screenshot",
    "show_dialog",
    "show_notification",
    "sleep",
    "sleep_ms",
    "snapshot",
    "storage",
    "swipe",
    "tap",
    "toast",
    "wait_for",
]
