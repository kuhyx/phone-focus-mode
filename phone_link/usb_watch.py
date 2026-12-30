"""Judges kuhy's one-hour USB tethering test from the PC, so that he only plugs in the cable and starts the window.

It sees the window start, turns the phone's Wi-Fi off, checks the internet over USB, and sees whether USB is cut at
the end while the cable is still in. Then it turns Wi-Fi back on and tells him. It stops after one verdict, or when the
switch window may start. usb-window-watch.service runs it; ~/.local/state/usb-window-watch.json holds the result.
"""

from __future__ import annotations

import datetime as dt
import json
import os
import subprocess
import time
from dataclasses import dataclass
from pathlib import Path

SERIAL = "23181JEGR08034"
SERIALS = (SERIAL, f"{SERIAL}:15555")  # The cable, the phone link.
APP = "com.kuhy.focus_owner"
STATE = Path.home() / ".local/state/usb-window-watch.json"
NOTIFY = Path.home() / ".claude/scripts/phone_notify.sh"
LENGTH_S = 3600
SLACK_S = 60  # The window may be seen or cut a little late.
SEEN_LATE_S = 120
STEP_S = 2
ONLINE_EVERY_S = 20
STAYS_OFF_S = 60
REMIND = (dt.date(2027, 1, 3), dt.date(2027, 1, 8))
REMIND_HOUR = 18
SWITCH = dt.date(2027, 2, 9)


@dataclass
class Seen:
    """What the PC saw of one window."""

    lasted_s: float
    cable_in: bool
    online: int
    asked: int
    came_back: bool = False


def verdict(seen: Seen) -> str:
    """Return "" when the test passed, else the reason why it proves nothing."""
    if seen.lasted_s > LENGTH_S + SLACK_S:
        return "USB was still on after the hour"
    if seen.lasted_s < LENGTH_S - SEEN_LATE_S:
        return f"the window ended after {seen.lasted_s / 60:.0f} min"
    if not seen.cable_in:
        return "the cable was out at the end"
    if seen.came_back:
        return "USB came back after the hour"
    if seen.online < 0.9 * seen.asked or not seen.asked:
        return f"the internet worked in {seen.online} of {seen.asked} checks"
    return ""


class Pc:
    """The real PC and phone."""

    pc_told = ""  # Tried again for the phone, a message comes only once on the PC.

    def now(self) -> float:
        return time.clock_gettime(time.CLOCK_BOOTTIME)

    def today(self) -> dt.datetime:
        return dt.datetime.now().astimezone()

    def sleep(self, seconds: float) -> None:
        time.sleep(seconds)

    def nic(self) -> str:
        """Return the network card that the phone is while it shares over USB."""
        for card in Path("/sys/class/net").iterdir():
            if (card / "device/driver").resolve().name == "cdc_ncm":
                return card.name
        return ""

    def cable_in(self) -> bool:
        return any(SERIAL in f.read_text(errors="replace") for f in Path("/sys/bus/usb/devices").glob("*/serial"))

    def shell(self, *command: str) -> str:
        """Run it on the phone, over the cable or else over the phone link; "" without an answer."""
        for serial in SERIALS:
            try:
                done = subprocess.run(["adb", "-s", serial, "shell", *command], capture_output=True, text=True, timeout=15, check=False)
            except subprocess.TimeoutExpired:
                continue
            if done.returncode == 0:
                return done.stdout.strip()
        return ""

    def window(self) -> bool | None:
        """Return whether the app says that a USB window is open, None without an answer."""
        said = self.shell("dumpsys", "activity", "service", f"{APP}/.HomeWatchService").split("\n")
        lines = [line.strip() for line in said]
        return "usb 1" in lines if "end" in lines else None

    def online(self, nic: str) -> bool:
        url = "http://connectivitycheck.gstatic.com/generate_204"
        ask = ["curl", "-s", "--interface", nic, "-m", "10", "-o", "/dev/null", "-w", "%{http_code}", url]
        return subprocess.run(ask, capture_output=True, text=True, check=False).stdout == "204"

    def tell(self, title: str, text: str) -> bool:
        if self.pc_told != title:
            subprocess.run(["notify-send", "-a", "Focuser", title, text], check=False)
            self.pc_told = title
        return any(  # With the cable in, the phone may be there only under its own serial.
            subprocess.run(
                [str(NOTIFY), "usb_window", title, text, APP], env=os.environ | {"ADB_SERIAL": s}, capture_output=True, check=False
            ).returncode
            == 0
            for s in SERIALS
        )


class Watch:
    def __init__(self, pc: Pc, state: Path = STATE) -> None:
        self.pc = pc
        self.file = state
        self.state: dict = json.loads(state.read_text()) if state.exists() else {}

    def save(self, **more: object) -> None:
        self.state |= more
        self.file.parent.mkdir(parents=True, exist_ok=True)
        self.file.write_text(json.dumps(self.state))

    def wifi_back(self) -> None:
        """Turn Wi-Fi on again, but only if this turned it off; also after a restart of the PC in the middle."""
        while self.state.get("wifi_off"):
            self.pc.shell("svc", "wifi", "enable")
            if self.pc.shell("settings", "get", "global", "wifi_on") not in ("", "0"):
                self.save(wifi_off=False)
            else:
                self.pc.sleep(STEP_S)

    def see(self) -> Seen:
        """Follow the open window to its end."""
        pc, start = self.pc, self.pc.now()
        if pc.shell("settings", "get", "global", "wifi_on") not in ("", "0"):
            self.save(wifi_off=True)
            pc.shell("svc", "wifi", "disable")
            pc.sleep(ONLINE_EVERY_S)
        online = asked = 0
        next_ask = 0.0
        while (lasted := pc.now() - start) <= LENGTH_S + SLACK_S:
            nic = pc.nic()
            if not nic and (pc.window() is False or lasted > LENGTH_S):
                break  # A pulled cable is no end: the phone shares again once it is back in.
            if nic and pc.now() >= next_ask:
                works = pc.online(nic)
                if works or pc.nic():  # A check that the end cut short says nothing.
                    asked, online = asked + 1, online + works
                next_ask = pc.now() + ONLINE_EVERY_S
            pc.sleep(STEP_S)
        pc.sleep(5)  # The phone leaves the bus for a moment when its USB mode changes.
        seen = Seen(lasted, pc.cable_in(), online, asked)
        until = pc.now() + STAYS_OFF_S
        while pc.now() < until:
            seen.came_back = seen.came_back or bool(pc.nic())
            pc.sleep(STEP_S)
        return seen

    def remind(self) -> None:
        now = self.pc.today()
        day = now.date().isoformat()
        due = REMIND[0] <= now.date() <= REMIND[1] and now.hour >= REMIND_HOUR
        if due and self.state.get("reminded") != day and self.pc.tell(
            "Test USB before 9 January", "Plug the phone into the PC, tap the arrow at 60 min, leave the cable in for an hour."
        ):
            self.save(reminded=day)

    def run(self) -> None:
        self.wifi_back()
        while "failed" not in self.state and self.pc.today().date() < SWITCH:
            if self.pc.nic() and self.pc.window():
                seen = self.see()
                self.wifi_back()
                why = verdict(seen)
                self.save(failed=why, seen=vars(seen))
            else:
                self.remind()
                self.pc.sleep(STEP_S)
        while "failed" in self.state and not self.state.get("told"):
            why = self.state["failed"]
            title = "USB test: not proven" if why else "USB test passed"
            text = f"Keep Orange for now: {why}." if why else "The PC was online for the hour, then USB was cut. You can cancel Orange."
            self.save(told=self.pc.tell(title, text))
            self.pc.sleep(ONLINE_EVERY_S)


if __name__ == "__main__":
    Watch(Pc()).run()
