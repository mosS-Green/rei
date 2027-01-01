ID = "remind"
NAME = "Reminder Callback"
ENABLED = True

import sdk
from sdk.errors import SdkError
from sdk.notifications import NotificationButton

_SNOOZE_SECONDS = 600


def main(text: str) -> None:
    handle = None

    def _snooze() -> None:
        if handle is not None:
            try:
                handle.cancel()
            except SdkError:
                pass
        sdk.jobs.schedule("remind", args=[text], after_s=_SNOOZE_SECONDS, allow_multiple=True)
        sdk.toast("Snoozed for 10 min")

    handle = sdk.show_notification(
        title="Reminder",
        body=str(text),
        ongoing=False,
        auto_cancel=True,
        silent=False,
        buttons=[NotificationButton("Snooze 10m", _snooze, id="snooze_10m")],
    )
