ID = "ytdlp"
NAME = "Media Downloader"
VERSION = "1.0.0"
AUTHOR = "Rei"
DESCRIPTION = "Download YT, YTM, FB, or IG URLs (<url> .dl) with Save/Share overlay."
ENABLED = True
COMMANDS = ["dl"]
REQS = ["yt-dlp"]

import mimetypes
import os
import re
import tempfile
from urllib.parse import urlparse

import sdk
from sdk.errors import SdkError
from sdk.overlay import OverlayButton

s = sdk.app.session("*")

_URL_RE = re.compile(r"https?://[^\s<>\"']+", re.IGNORECASE)
_SUPPORTED_HOSTS = (
    "youtube.com",
    "youtu.be",
    "music.youtube.com",
    "facebook.com",
    "fb.watch",
    "m.facebook.com",
    "instagram.com",
    "instagr.am",
)
_NO_CAPTION_HOSTS = (
    "facebook.com",
    "fb.watch",
    "m.facebook.com",
    "instagram.com",
    "instagr.am",
)
_OVERLAY_ID = "ytdlp_dl"


def _host_matches(url: str, suffixes: tuple[str, ...]) -> bool:
    try:
        host = (urlparse(url).hostname or "").lower()
    except Exception:
        return False
    return any(host == h or host.endswith("." + h) for h in suffixes)


def _extract_last_url(text: str) -> str | None:
    matches = _URL_RE.findall(text or "")
    return matches[-1] if matches else None


def _safe_filename(path: str) -> str:
    name = os.path.basename(path) or "download.mp4"
    cleaned = re.sub(r"[^A-Za-z0-9._-]+", "_", name).strip("._")
    return cleaned or "download.mp4"


def _cleanup_mem(mem_id: str | None) -> None:
    if not mem_id:
        return
    try:
        sdk.mem.delete(mem_id)
    except SdkError:
        pass


@s.cmd("dl", match="end", suffix=None, auto_clear=False)
def download_media(ctx):
    source_text = f"{ctx.before} {ctx.message.input}".strip()
    url = _extract_last_url(source_text)
    if not url or not _host_matches(url, _SUPPORTED_HOSTS):
        sdk.toast("No supported YT / FB / IG URL found")
        return

    target_pkg = ctx.package
    strip_caption = _host_matches(url, _NO_CAPTION_HOSTS)

    # Clear both the URL and .dl command right after accepting.
    try:
        ctx.clear_input()
    except SdkError:
        pass

    sdk.overlay.show(
        _OVERLAY_ID,
        title="Downloading…",
        subtitle="Preparing stream",
        progress=(0, 100, True),
        anchor="top",
        timeout_ms=180_000,
    )

    try:
        import yt_dlp
    except ImportError:
        sdk.overlay.dismiss(_OVERLAY_ID)
        sdk.toast("Install yt-dlp in Settings → Python deps")
        return

    mem_id: str | None = None
    filename = "video.mp4"
    mime_type = "video/mp4"
    caption: str | None = None

    def _on_progress(d: dict) -> None:
        if d.get("status") != "downloading":
            return
        total = float(d.get("total_bytes") or d.get("total_bytes_estimate") or 0)
        done = float(d.get("downloaded_bytes") or 0)
        if total > 0:
            pct = min(99.0, (done / total) * 100.0)
            sdk.overlay.show(
                _OVERLAY_ID,
                title="Downloading…",
                subtitle=f"{int(pct)}%",
                progress=(pct, 100.0, False),
                anchor="top",
                timeout_ms=180_000,
            )

    try:
        with tempfile.TemporaryDirectory(prefix="rei_dl_") as tmpdir:
            opts = {
                "format": "best[ext=mp4]/best",
                "outtmpl": os.path.join(tmpdir, "%(title).60s.%(ext)s"),
                "noplaylist": True,
                "quiet": True,
                "no_warnings": True,
                "merge_output_format": None,
                "postprocessors": [],
                "progress_hooks": [_on_progress],
            }
            with yt_dlp.YoutubeDL(opts) as ydl:
                info = ydl.extract_info(url, download=True)
                file_path = ydl.prepare_filename(info)

            if not os.path.isfile(file_path):
                files = [os.path.join(tmpdir, f) for f in os.listdir(tmpdir)]
                file_path = files[0] if files else ""

            if not file_path or not os.path.isfile(file_path):
                raise RuntimeError("Downloaded file missing")

            filename = _safe_filename(file_path)
            mime_type = mimetypes.guess_type(filename)[0] or "video/mp4"
            with open(file_path, "rb") as fh:
                raw = fh.read()
            mem_id = sdk.mem.put_bytes(raw, mime_type=mime_type, display_name=filename)
            if not strip_caption:
                caption = None
    except Exception as exc:
        sdk.overlay.dismiss(_OVERLAY_ID)
        sdk.toast(f"Download failed: {exc}")
        return

    shared_out = False

    def _do_save() -> None:
        try:
            sdk.storage.write_media(f"Download/Rei/{filename}", mem_id)
            sdk.toast(f"Saved Download/Rei/{filename}")
        except SdkError as err:
            sdk.toast(f"Save failed: {err.reason}")
        finally:
            _cleanup_mem(mem_id)

    def _do_share() -> None:
        nonlocal shared_out
        try:
            # Prefer direct IME commitContent insert; fall back to Share sheet if unsupported.
            sdk.commit_media(mem_id, mime_type=mime_type, target_package=target_pkg, description=filename)
            _cleanup_mem(mem_id)
        except SdkError:
            try:
                # Keep mem_id alive in RAM until MemStore TTL expires so the target app can read the URI.
                shared_out = True
                sdk.mem.share(mem_id, target_package=target_pkg, caption=None if strip_caption else caption)
            except SdkError as err:
                shared_out = False
                _cleanup_mem(mem_id)
                sdk.toast(f"Share failed: {err.reason}")

    def _do_dismiss() -> None:
        if not shared_out:
            _cleanup_mem(mem_id)

    sdk.overlay.show(
        _OVERLAY_ID,
        title="Ready",
        subtitle=filename,
        buttons=[
            OverlayButton("Save", _do_save, id="save", style="tonal"),
            OverlayButton("Share", _do_share, id="share", style="filled"),
        ],
        on_dismiss=_do_dismiss,
        anchor="top",
        dismiss_on_action=True,
        timeout_ms=120_000,
    )
