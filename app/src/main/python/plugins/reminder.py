ID = "reminder"
NAME = "Reminder"
VERSION = "1.0.0"
AUTHOR = "Rei"
DESCRIPTION = "Set a reminder at end of text (HHMMr or HHMM+xr, no $ needed) with 10m snooze."
ENABLED = True
COMMANDS = []

import datetime
import re

import sdk
from sdk.errors import SdkError

s = sdk.app.session("*")

_TIME_RE = re.compile(r"^(\d{2})(\d{2})(?:\+(\d{1,3}))?r$")


def _compute_delay_seconds(hh: int, mm: int, days_ahead: int) -> tuple[float, datetime.datetime]:
    now = datetime.datetime.now()
    target = now.replace(hour=hh, minute=mm, second=0, microsecond=0) + datetime.timedelta(days=days_ahead)
    if days_ahead == 0 and target <= now:
        target += datetime.timedelta(days=1)
    return max(1.0, (target - now).total_seconds()), target


@s.cmd(
    "r",
    match="end",
    suffix="r",
    pattern=r"(\d{4}(?:\+\d{1,3})?r)$",
    auto_clear=False,
)
def set_reminder(ctx):
    token = (ctx.message.input or "").strip()
    m = _TIME_RE.match(token)
    if not m:
        return
    hh, mm = int(m.group(1)), int(m.group(2))
    days_ahead = int(m.group(3) or 0)
    if not (0 <= hh <= 23 and 0 <= mm <= 59):
        sdk.toast("Invalid time (use 24h HHMMr)")
        return

    body = (ctx.before or "").strip()
    if not body:
        sdk.toast("Add reminder text before time")
        return

    delay_s, target = _compute_delay_seconds(hh, mm, days_ahead)
    try:
        sdk.jobs.schedule("remind", args=[body], after_s=max(1, int(delay_s)), allow_multiple=True)
        ctx.clear_input()
        label = target.strftime("%H:%M") if target.date() == datetime.date.today() else target.strftime("%b %d %H:%M")
        sdk.toast(f"Reminder set for {label}")
    except SdkError as err:
        sdk.toast(f"Reminder failed: {err.reason}")
