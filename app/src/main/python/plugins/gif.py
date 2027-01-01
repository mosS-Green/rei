ID = "gif"
NAME = "GIF & Sticker Search"
VERSION = "1.0.0"
AUTHOR = "Rei"
DESCRIPTION = "Search GIFs/stickers with .gif <query>. (no $ needed) using Klipy or Giphy."
ENABLED = True
COMMANDS = ["gif"]
ENV = ["KLIPY_API_KEY", "GIPHY_API_KEY"]

import json
import urllib.parse
import urllib.request

import sdk
from sdk.errors import SdkError
from sdk.overlay import OverlayItem

s = sdk.app.session("*")

_OVERLAY_ID = "gif_picker"
_MAX_RESULTS = 8
_TIMEOUT_S = 6


def _fetch_json(url: str) -> dict:
    req = urllib.request.Request(url, headers={"User-Agent": "Rei/1.0"})
    with urllib.request.urlopen(req, timeout=_TIMEOUT_S) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _fetch_bytes(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "Rei/1.0"})
    with urllib.request.urlopen(req, timeout=_TIMEOUT_S) as resp:
        return resp.read()


def _search_klipy(query: str, key: str) -> list[dict[str, str]]:
    params = urllib.parse.urlencode({"q": query, "per_page": _MAX_RESULTS})
    data = _fetch_json(f"https://api.klipy.com/api/v1/{urllib.parse.quote(key, safe='')}/gifs/search?{params}")
    raw_items = (data.get("data") or {}).get("data") if isinstance(data.get("data"), dict) else data.get("data")
    results: list[dict[str, str]] = []
    for item in raw_items or []:
        files = item.get("file") or {}
        sm = (files.get("sm") or {}).get("gif") or (files.get("xs") or {}).get("gif") or {}
        hd = (files.get("hd") or {}).get("gif") or (files.get("md") or {}).get("gif") or sm
        thumb = sm.get("url")
        full = hd.get("url") or thumb
        if thumb and full:
            results.append({"id": str(item.get("slug") or item.get("id") or len(results)), "thumb": thumb, "url": full, "label": item.get("title") or query})
    return results


def _search_giphy(query: str, key: str) -> list[dict[str, str]]:
    params = urllib.parse.urlencode({"q": query, "api_key": key, "limit": _MAX_RESULTS, "rating": "pg-13"})
    data = _fetch_json(f"https://api.giphy.com/v1/gifs/search?{params}")
    results: list[dict[str, str]] = []
    for item in data.get("data") or []:
        imgs = item.get("images") or {}
        thumb = (imgs.get("fixed_width_small") or imgs.get("preview_gif") or {}).get("url")
        full = (imgs.get("fixed_width") or imgs.get("original") or {}).get("url") or thumb
        if thumb and full:
            results.append({"id": str(item.get("id") or len(results)), "thumb": thumb, "url": full, "label": item.get("title") or query})
    return results


def _search(query: str) -> tuple[list[dict[str, str]], str | None]:
    klipy_key = (sdk.env.get("KLIPY_API_KEY") or "").strip()
    giphy_key = (sdk.env.get("GIPHY_API_KEY") or "").strip()
    if klipy_key:
        try:
            return _search_klipy(query, klipy_key), None
        except Exception as exc:
            if not giphy_key:
                return [], f"Klipy error: {exc}"
    if giphy_key:
        try:
            return _search_giphy(query, giphy_key), None
        except Exception as exc:
            return [], f"Giphy error: {exc}"
    return [], "Set KLIPY_API_KEY or GIPHY_API_KEY in Modules → gif → Env"


@s.cmd("gif", match="end", suffix=None, auto_clear=False)
def open_gif_picker(ctx):
    sdk.overlay.show(
        _OVERLAY_ID,
        title="GIF Search",
        subtitle="Type a query and end with . to search",
        anchor="input",
        timeout_ms=90_000,
    )


@s.cmd(
    "gif_search",
    match="end",
    suffix=".",
    pattern=r"(?:^|\s)(?:[^A-Za-z0-9\s]+)gif\s+(.+)\.$",
    auto_clear=False,
)
def search_gifs(ctx):
    query = (ctx.message.input or "").strip()
    if not query:
        return
    keep_before = (ctx.before or "")
    target_pkg = ctx.package

    # Remove only the trailing period so the query stays visible while picking.
    raw_without_dot = (ctx.message.text or "").rstrip(".")
    try:
        ctx.set_text(f"{keep_before}{raw_without_dot}")
    except SdkError:
        pass

    sdk.overlay.show(
        _OVERLAY_ID,
        title=f"Searching “{query}”",
        subtitle="Loading GIFs…",
        progress=(0, 100, True),
        anchor="input",
        timeout_ms=90_000,
    )

    results, err = _search(query)
    if err or not results:
        sdk.overlay.show(
            _OVERLAY_ID,
            title="GIF Search",
            subtitle=err or "No results found",
            anchor="input",
            timeout_ms=45_000,
        )
        return

    thumb_mem_ids: list[str] = []
    by_id: dict[str, dict[str, str]] = {}
    items: list[OverlayItem] = []

    for r in results:
        try:
            raw = _fetch_bytes(r["thumb"])
            mid = sdk.mem.put_bytes(raw, mime_type="image/gif", display_name=f"thumb_{r['id']}.gif")
            thumb_mem_ids.append(mid)
            by_id[r["id"]] = r
            items.append(OverlayItem(id=r["id"], mem_id=mid, label=r["label"]))
        except Exception:
            continue

    def _cleanup_thumbs() -> None:
        for mid in thumb_mem_ids:
            try:
                sdk.mem.delete(mid)
            except SdkError:
                pass

    if not items:
        sdk.overlay.show(
            _OVERLAY_ID,
            title="GIF Search",
            subtitle="Could not load thumbnails",
            anchor="input",
            timeout_ms=30_000,
        )
        return

    def _on_select(item_id: str) -> None:
        picked = by_id.get(item_id)
        _cleanup_thumbs()
        if not picked:
            return
        full_mid = None
        try:
            data = _fetch_bytes(picked["url"])
            full_mid = sdk.mem.put_bytes(data, mime_type="image/gif", display_name=f"{item_id}.gif")
            try:
                sdk.commit_media(full_mid, mime_type="image/gif", target_package=target_pkg, description=picked["label"])
            except SdkError:
                sdk.mem.share(full_mid, target_package=target_pkg, caption=None)
            # Clear .gif and everything after it, keeping any draft before .gif.
            ctx.set_text(keep_before.rstrip())
        except SdkError as err2:
            sdk.toast(f"GIF failed: {err2.reason}")
        finally:
            if full_mid:
                try:
                    sdk.mem.delete(full_mid)
                except SdkError:
                    pass

    sdk.overlay.show(
        _OVERLAY_ID,
        title=f"GIFs for “{query}”",
        subtitle="Tap to send • add . to refresh",
        items=items,
        on_select=_on_select,
        on_dismiss=_cleanup_thumbs,
        anchor="input",
        dismiss_on_action=True,
        timeout_ms=120_000,
    )
