"""Gives the PC the phone's internet over the USB cable while its own line is dead, and takes it away again.

Focuser blocks tethering, because another computer on it would open every site. This PC does not: its hosts file blocks
the same sites on every link. So this asks Focuser for a lease (UsbLease.kt) while the line is dead, the cable is in and
that block is whole, and asks again all the time; without that the phone cuts USB by itself.

The first time the cable is in, it also proves the whole way once: it shuts the PC off from its own line for a few
minutes (a timer of its own undoes that), compares what works and what is blocked with before, and tells kuhy.
usb-uplink.service runs it; ~/.local/state/usb-uplink.json holds the result.
"""

from __future__ import annotations

import datetime as dt
import json
import os
from collections.abc import Callable
from pathlib import Path

from phone_link.usb_pc import LINE, ROUTER, TEST_LIMIT_S, Pc

STATE = Path.home() / ".local/state/usb-uplink.json"
STEP_S = 5
IDLE_S = 15
SURE = 3  # So many checks in a row must agree that the line is dead, or back.
HEAL_AFTER = 8  # So many steps without internet over USB, then USB is set up anew.
MUTE = 2  # So many are enough when USB is there and the phone itself has internet: a good start takes a second.
TRIES = 3
REMIND = (
    dt.date(2027, 1, 3),
    dt.date(2027, 1, 8),
)  # Orange must be cancelled by 9 January.
REMIND_HOUR = 18
MODEM_EVERY_S = 600


class Uplink:
    def __init__(self, pc: Pc, state: Path = STATE) -> None:
        self.pc = pc
        self.file = state
        self.state: dict = json.loads(state.read_text()) if state.exists() else {}
        self.agree = 0  # Checks in a row that say the other thing than `sharing`.
        self.sharing = False
        self.offline = 0
        self.mute = 0  # Checks in a row with USB there, but no internet over it.
        self.said = ""
        self.modem_at = 0.0  # When to look for a new modem again.

    def save(self, **more: object) -> None:
        self.state |= more
        self.file.parent.mkdir(parents=True, exist_ok=True)
        self.file.write_text(json.dumps(self.state))

    def say(self, title: str, text: str) -> None:
        """Tell him once, not at each step."""
        if self.said != title:
            self.said = title
            self.pc.tell(title, text)

    def step(self) -> None:
        pc = self.pc
        dead = not pc.online(LINE)
        self.agree = self.agree + 1 if dead != self.sharing else 0
        if self.agree >= SURE:
            self.sharing, self.agree, self.offline = dead, 0, 0
            if not dead:
                self.said = ""
        if not self.sharing:
            if pc.nic():  # Until it is gone: one lost call would leave USB on for the rest of the lease.
                pc.lease(on=False)
            return
        if not pc.cable_in():
            self.say(
                "No internet", "Plug the phone into the PC, the rest is automatic."
            )
        elif why := pc.blocks_broken():
            self.say("No USB internet", f"The site blocks are broken: {why}.")
        else:
            pc.lease(on=True)
            nic = pc.nic()
            if nic and pc.online(nic):
                self.offline = self.mute = 0
                return
            self.offline += 1
            self.mute = self.mute + 1 if nic else 0
            if self.offline >= HEAL_AFTER or (self.mute >= MUTE and pc.phone_online()):
                pc.heal()
                self.offline, self.mute = 1, 0

    def until(self, reached: Callable[[], bool]) -> int | None:
        """Go on as always until then; return the seconds, None if it takes too long."""
        start = self.pc.now()
        while (took := self.pc.now() - start) < TEST_LIMIT_S:
            if reached():
                return round(took)
            self.step()
            self.pc.sleep(STEP_S)
        return None

    def look(self) -> dict[str, object]:
        found = {}
        for what, ask in self.pc.looks().items():
            if self.sharing:
                self.pc.lease(
                    on=True
                )  # The lease is shorter than all of them together.
            found[what] = ask()
        return found

    def test(self) -> str:
        """Prove the whole way for real; return "" when it holds, else why not."""
        pc = self.pc
        before = self.look()
        self.save(cleanup=True)
        if not pc.kill_line():
            return "the PC could not be shut off from its own line"
        on_s = self.until(lambda: bool(pc.nic()) and pc.online(pc.nic()))
        if on_s is None:
            return "the phone gave no internet"
        during = self.look()
        self.save(before=before, during=during)
        if other := [what for what in before if before[what] != during[what]]:
            return "not the same as before: " + ", ".join(other)
        pc.free_line()
        off_s = self.until(lambda: not self.sharing and not pc.nic())
        self.save(on_s=on_s, off_s=off_s)
        if off_s is None:
            return "USB stayed on after the line was back"
        # A PC that says nothing more, such as one with another system, must lose it too. Here the line is alive.
        pc.lease(on=True)
        pc.sleep(60)
        if not pc.nic():
            return "USB did not come on for the last check"
        pc.sleep(120)
        return "the phone did not cut USB by itself" if pc.nic() else ""

    def clean_up(self) -> None:
        """Undo what the test changed; also after a restart in the middle of it."""
        if self.state.get("cleanup"):
            self.pc.free_line()
            self.pc.lease(on=False)
            self.sharing, self.agree = False, 0
            self.save(cleanup=False)

    def prove(self) -> None:
        tries = self.state.get("tries", 0) + 1
        self.save(tries=tries)
        try:
            why = self.test()
        finally:
            self.clean_up()
        self.save(why=why, passed=not why)
        if not why:
            title, text = (
                "USB test passed",
                "The PC works over the phone as before, with the same blocks. You can cancel Orange.",
            )
        elif tries >= TRIES:
            title, text = "USB test failed", f"Keep Orange for now: {why}."
        else:
            return
        self.save(told=self.pc.tell(title, text), message=[title, text])

    def remind(self) -> None:
        now = self.pc.today()
        day = now.date().isoformat()
        due = REMIND[0] <= now.date() <= REMIND[1] and now.hour >= REMIND_HOUR
        if (
            due
            and self.state.get("reminded") != day
            and self.pc.tell(
                "Test USB before 9 January",
                "Plug the phone into the PC for 15 minutes, the rest is automatic.",
            )
        ):
            self.save(reminded=day)

    def new_modem(self) -> None:
        """Tell him once a day what to set in a new modem, for as long as it needs it."""
        if self.pc.now() < self.modem_at:
            return
        self.modem_at = self.pc.now() + MODEM_EVERY_S
        day = self.pc.today().date().isoformat()
        if self.state.get("modem_told") == day or not (modem := self.pc.other_dhcp()):
            return
        # One word per thing (utils/repo_contract): the page, DHCP crossed out,
        # and the address to move the modem to when it holds another one.
        address = "" if modem == ROUTER else f" → {ROUTER}"
        text = f"http://{modem} DHCP ✕{address}"
        if self.pc.tell("Modem", text):
            self.save(modem_told=day)

    def turn(self) -> None:
        """One round of the service."""
        self.step()
        self.new_modem()
        if self.state.get("told") is False:
            self.save(told=self.pc.tell(*self.state["message"]))
        if (
            self.state.get("passed")
            or self.state.get("tries", 0) >= TRIES
            or self.sharing
            or self.agree
        ):
            return
        if self.pc.cable_in():
            self.prove()
        else:
            self.remind()

    def run(self) -> None:
        self.clean_up()
        while True:
            self.turn()
            # Each step wakes the phone, so only as often as the lease needs once all is well.
            self.pc.sleep(STEP_S if self.agree or self.offline else IDLE_S)


if __name__ == "__main__":
    os.environ.setdefault("LC_ALL", "C")
    Uplink(Pc()).run()
