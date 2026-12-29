"""Starts focus mode's stand-in (standin.sh) on the phone, so that a lost device-owner role opens nothing."""

from __future__ import annotations

import hashlib
import logging
from collections.abc import Awaitable, Callable
from pathlib import Path

SCRIPT = Path(__file__).with_name("standin.sh")
ON_PHONE = "/data/local/tmp/focus_standin.sh"
# standin.sh installs this copy when the app is gone.
SPARE = "/data/local/tmp/focus_standin/app.apk"
SHELF = Path.home() / "data/cloud/apps/public/com.kuhy.focus_owner"
NO_APP = "no app"
START = f"md5sum {ON_PHONE}; sh {ON_PHONE} start"

log = logging.getLogger("phone_link")


async def stand_in(adb: Callable[..., Awaitable[str]], serial: str, shelf: Path = SHELF) -> bool:
    """Bring the phone's script up to date and start it; where it runs already, that changes nothing."""
    ours = hashlib.md5(SCRIPT.read_bytes(), usedforsecurity=False).hexdigest()
    said = await adb("-s", serial, "shell", START)
    if ours not in said:
        # Moved into place: the running one may read the file at any moment.
        await adb("-s", serial, "push", str(SCRIPT), f"{ON_PHONE}.new")
        said = await adb("-s", serial, "shell", f"mv {ON_PHONE}.new {ON_PHONE}; {START}")
        log.info("focus stand-in: %s", "new version started" if ours in said else said or "no answer")
    if NO_APP in said:
        await _spare(adb, serial, shelf)
    return ours in said


async def _spare(adb: Callable[..., Awaitable[str]], serial: str, shelf: Path) -> None:
    """A phone without the app, such as one just wiped, gets it from the store; standin.sh does the rest."""
    newest = max(shelf.glob("*.apk"), key=lambda apk: apk.stat().st_mtime, default=None)
    if newest is None:
        log.info("focus stand-in: the phone has no Focuser and %s has none either", shelf)
        return
    await adb("-s", serial, "push", str(newest), f"{SPARE}.new")
    await adb("-s", serial, "shell", f"mv {SPARE}.new {SPARE}")
    log.info("focus stand-in: the phone had no Focuser, sent %s", newest.name)
