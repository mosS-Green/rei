from __future__ import annotations

import json
from pathlib import Path
import shutil

from sdk import dispatcher, loader

BUILTINS_DIR = Path(__file__).resolve().parents[2] / "app" / "src" / "main" / "python" / "builtins"


def test_all_builtins_load_and_execute_smoke(fake_bridge, tmp_path: Path):
    for py_file in sorted(BUILTINS_DIR.glob("*.py")):
        shutil.copy2(py_file, tmp_path / "builtins" / py_file.name)

    res = json.loads(loader.reload_all("."))
    assert res["ok"] is True
    assert res["errors"] == {}
    assert len(res["builtins"]) == 9

    by_cmd = {t["cmd"]: t["cmd_id"] for t in res["triggers"]}
    for expected in ("ping", "undo", "copy", "cut", "paste", "replace", "dump", "py", "rn", "irn", "srn"):
        assert expected in by_cmd
    assert "fg" not in by_cmd
    assert "jobs" not in by_cmd

    ping_out = json.loads(
        dispatcher.dispatch_command(by_cmd["ping"], json.dumps({"id": "b1", "cmd": "ping", "text": "", "package": "com.whatsapp"}))
    )
    assert ping_out["ok"] is True
    assert any(c[0] == "ctxInsert" and "pong" in c[1][1] for c in fake_bridge.calls)

    exec_out = json.loads(
        dispatcher.dispatch_command(
            by_cmd["py"],
            json.dumps({"id": "b2", "cmd": "py", "text": "2 + 3", "package": "com.whatsapp", "chat": {"key": "c1"}}),
        )
    )
    assert exec_out["ok"] is True
    assert any(c[0] == "ctxInsert" and "5" in c[1][1] for c in fake_bridge.calls)


def test_exec_py_inserts_output_and_traceback_after_ctx_send(fake_bridge, tmp_path: Path):
    for py_file in sorted(BUILTINS_DIR.glob("*.py")):
        shutil.copy2(py_file, tmp_path / "builtins" / py_file.name)
    res = json.loads(loader.reload_all("."))
    by_cmd = {t["cmd"]: t["cmd_id"] for t in res["triggers"]}

    fake_bridge.calls.clear()
    out_ok = json.loads(
        dispatcher.dispatch_command(
            by_cmd["py"],
            json.dumps({
                "id": "b3",
                "cmd": "py",
                "text": "ctx.send('1')\nprint('after-send')",
                "package": "com.whatsapp",
                "chat": {"key": "Alice"},
            }),
        )
    )
    assert out_ok["ok"] is True
    assert any(c[0] == "ctxSend" and c[1][1] == "1" for c in fake_bridge.calls)
    assert any(c[0] == "ctxInsert" and "after-send" in c[1][1] for c in fake_bridge.calls)

    fake_bridge.calls.clear()
    out_err = json.loads(
        dispatcher.dispatch_command(
            by_cmd["py"],
            json.dumps({
                "id": "b4",
                "cmd": "py",
                "text": "ctx.send('1')\n1 / 0",
                "package": "com.whatsapp",
                "chat": {"key": "Alice"},
            }),
        )
    )
    assert out_err["ok"] is True
    assert any(c[0] == "ctxInsert" and "ZeroDivisionError" in c[1][1] for c in fake_bridge.calls)


def test_now_img_uses_non_sticker_mime_and_commit_media(fake_bridge, tmp_path: Path):
    for py_file in sorted(BUILTINS_DIR.glob("*.py")):
        shutil.copy2(py_file, tmp_path / "builtins" / py_file.name)
    res = json.loads(loader.reload_all("."))
    by_cmd = {t["cmd"]: t["cmd_id"] for t in res["triggers"]}

    fake_bridge.calls.clear()
    fake_bridge.next_responses["nowPlaying"] = fake_bridge._ok({
        "title": "Song",
        "artist": "Artist",
        "package": "com.spotify.music",
        "app_name": "Spotify",
        "state": "playing",
        "position_ms": 1000,
        "duration_ms": 60000,
    })
    fake_bridge.next_responses["memRenderCard"] = fake_bridge._ok({"mem_id": "card-1", "size": 12345})
    fake_bridge.next_responses["imeCommitMedia"] = fake_bridge._ok({"committed": True, "accepted_mimes": ["image/webp"]})
    out = json.loads(
        dispatcher.dispatch_command(
            by_cmd["irn"],
            json.dumps({
                "id": "n1",
                "cmd": "irn",
                "raw": ".irn",
                "text": "",
                "package": "com.whatsapp",
                "chat": {"key": "Alice"},
            }),
        )
    )
    assert out["ok"] is True
    render_spec = next(json.loads(c[1][1]) for c in fake_bridge.calls if c[0] == "memRenderCard")
    assert render_spec["mime_type"] == "image/webp"
    assert any(c[0] == "imeCommitMedia" and c[1][2] == "image/webp" for c in fake_bridge.calls)

    # Render failure must not raise UnboundLocalError inside except SdkError.
    fake_bridge.calls.clear()
    fake_bridge.next_responses["nowPlaying"] = fake_bridge._ok({"title": "Song"})
    fake_bridge.next_responses["memRenderCard"] = fake_bridge._err("action_failed", "render_failed")
    out_fail = json.loads(
        dispatcher.dispatch_command(
            by_cmd["srn"],
            json.dumps({
                "id": "n2",
                "cmd": "srn",
                "raw": ".srn",
                "text": "",
                "package": "com.whatsapp",
            }),
        )
    )
    assert out_fail["ok"] is True
    assert any(c[0] == "toast" and "Sticker failed" in c[1][0] for c in fake_bridge.calls)
