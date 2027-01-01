ID = "transcribe"
NAME = "Voice Note Transcriber"
VERSION = "1.0.0"
AUTHOR = "Rei"
DESCRIPTION = "Auto-transcribe incoming WhatsApp voice notes via Gemini 3.1 Flash Lite with Copy notification."
ENABLED = True
COMMANDS = []
ENV = ["GEMINI_API_KEY"]

import base64
import json
import time
import urllib.error
import urllib.request

import sdk
from sdk.errors import SdkError
from sdk.notifications import NotificationButton

s = sdk.app.session("com.whatsapp")

_MODEL = "gemini-3.1-flash-lite"
_ENDPOINT = f"https://generativelanguage.googleapis.com/v1beta/models/{_MODEL}:generateContent"
_VOICE_DIRS = (
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes",
    "WhatsApp/Media/WhatsApp Voice Notes",
)
_AUDIO_EXTS = (".opus", ".ogg", ".m4a", ".aac", ".mp3", ".wav")
_RETRY_DELAYS = (3, 5)
_MAX_AUDIO_BYTES = 12 * 1024 * 1024


def _mime_for(path: str) -> str:
    low = path.lower()
    if low.endswith(".m4a"):
        return "audio/mp4"
    if low.endswith(".mp3"):
        return "audio/mpeg"
    if low.endswith(".wav"):
        return "audio/wav"
    if low.endswith(".aac"):
        return "audio/aac"
    return "audio/ogg"


def _find_latest_voice_note() -> str | None:
    newest_path = None
    newest_mtime = -1

    for base in _VOICE_DIRS:
        try:
            entries = sdk.storage.list(base)
        except SdkError:
            continue
        # WhatsApp groups voice notes inside weekly subfolders (e.g. 202701)
        dirs = [e.path for e in entries if e.dir]
        dirs.sort(key=lambda p: p, reverse=True)
        for sub in dirs[:3]:
            try:
                files = sdk.storage.list(sub)
            except SdkError:
                continue
            for f in files:
                if f.dir or not f.name.lower().endswith(_AUDIO_EXTS):
                    continue
                if f.mtime > newest_mtime:
                    newest_mtime = f.mtime
                    newest_path = f.path
        for f in entries:
            if not f.dir and f.name.lower().endswith(_AUDIO_EXTS) and f.mtime > newest_mtime:
                newest_mtime = f.mtime
                newest_path = f.path

    return newest_path


def _transcribe_gemini(audio_bytes: bytes, mime_type: str, api_key: str) -> str:
    payload = {
        "contents": [
            {
                "parts": [
                    {
                        "text": "Transcribe this voice note accurately. Return only the spoken transcript with no preamble or quotes."
                    },
                    {
                        "inline_data": {
                            "mime_type": mime_type,
                            "data": base64.b64encode(audio_bytes).decode("ascii"),
                        }
                    },
                ]
            }
        ],
        "generationConfig": {"temperature": 0.0},
    }
    body = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(
        _ENDPOINT,
        data=body,
        headers={
            "Content-Type": "application/json",
            "x-goog-api-key": api_key,
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=25) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    candidates = data.get("candidates") or []
    if not candidates:
        raise RuntimeError("Empty Gemini response")
    parts = ((candidates[0].get("content") or {}).get("parts") or [])
    text = "".join(str(p.get("text") or "") for p in parts).strip()
    if not text:
        raise RuntimeError("Empty transcript")
    return text


def _show_transcript_notification(transcript: str) -> None:
    handle = None

    def _copy_and_dismiss() -> None:
        try:
            sdk.clipboard.set(transcript)
            sdk.toast("Transcript copied")
        finally:
            if handle is not None:
                try:
                    handle.cancel()
                except SdkError:
                    pass

    preview = transcript if len(transcript) <= 120 else transcript[:117] + "…"
    handle = sdk.show_notification(
        title="Voice Note",
        body=preview,
        big_text=transcript,
        ongoing=False,
        auto_cancel=True,
        silent=False,
        buttons=[NotificationButton("Copy", _copy_and_dismiss, id="copy")],
    )


@s.on("whatsapp_voice_note")
def on_voice_note(event):
    api_key = (sdk.env.get("GEMINI_API_KEY") or "").strip()
    if not api_key:
        sdk.toast("Set GEMINI_API_KEY in Modules → transcribe → Env")
        return

    rel_path = _find_latest_voice_note()
    if not rel_path:
        return

    try:
        full_path = sdk.storage.resolve(rel_path)
        with open(full_path, "rb") as fh:
            audio_bytes = fh.read(_MAX_AUDIO_BYTES + 1)
    except Exception:
        return

    if not audio_bytes or len(audio_bytes) > _MAX_AUDIO_BYTES:
        return

    mime = _mime_for(rel_path)
    last_err = None
    attempts = (0,) + _RETRY_DELAYS
    for delay in attempts:
        if delay > 0:
            time.sleep(delay)
        try:
            transcript = _transcribe_gemini(audio_bytes, mime, api_key)
            _show_transcript_notification(transcript)
            return
        except (urllib.error.URLError, RuntimeError, ValueError, OSError) as exc:
            last_err = exc

    if last_err is not None:
        sdk.toast("Voice note transcription failed")
