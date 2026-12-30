"""The PC's judge of the one-hour USB tethering test (phone_link/usb_watch.py), with a scripted phone and clock."""

from __future__ import annotations

import datetime as dt
import json

import pytest

from phone_link.usb_watch import Watch


class FakePc:
    """A phone that shares over USB from second 10 on, for `length` s; `out` = when the cable is out."""

    def __init__(self, length=3595, out=(0, 0), net=True, back=False, day="2026-12-31T12:00", reachable=True):
        self.t, self.length, self.out, self.net, self.back = 0.0, length, out, net, back
        self.day, self.reachable, self.wifi, self.told, self.wifi_seen = day, reachable, "1", [], []

    def now(self):
        return self.t

    def today(self):
        return dt.datetime.fromisoformat(self.day) + dt.timedelta(seconds=self.t)

    def sleep(self, seconds):
        self.t += seconds
        assert self.t < 9e6, "it never ends"

    def cable_in(self):
        return not self.out[0] <= self.t < self.out[1]

    def window(self):
        return 10 <= self.t < 10 + self.length

    def nic(self):
        on = self.window() or (self.back and self.t > 10 + self.length + 20)
        return "usb0" if on and self.cable_in() else ""

    def online(self, _nic):
        self.wifi_seen.append(self.wifi)
        return self.net

    def shell(self, *command):
        if command[:2] == ("svc", "wifi"):
            self.wifi = "1" if command[2] == "enable" else "0"
        return self.wifi

    def tell(self, title, text):
        self.told.append((title, text))
        return self.reachable


def judged(tmp_path, pc):
    Watch(pc, tmp_path / "s.json").run()
    return pc.told[-1]


def test_a_full_hour_with_internet_and_a_cut_passes(tmp_path):
    pc = FakePc()
    assert judged(tmp_path, pc)[0] == "USB test passed"
    assert set(pc.wifi_seen) == {"0"}
    assert pc.wifi == "1"


def test_a_cable_that_was_out_for_a_while_does_not_end_the_test(tmp_path):
    assert judged(tmp_path, FakePc(out=(300, 400)))[0] == "USB test passed"


@pytest.mark.parametrize(
    ("pc", "why"),
    [
        (FakePc(length=1200), "ended after 20 min"),
        (FakePc(length=9000), "still on after the hour"),
        (FakePc(out=(2000, 9000)), "the cable was out"),
        (FakePc(back=True), "came back"),
        (FakePc(net=False), "worked in 0 of"),
    ],
)
def test_anything_else_keeps_orange(tmp_path, pc, why):
    title, text = judged(tmp_path, pc)
    assert title == "USB test: not proven"
    assert why in text
    assert pc.wifi == "1"


def test_a_restart_of_the_pc_in_the_middle_turns_wifi_back_on(tmp_path):
    (tmp_path / "s.json").write_text(json.dumps({"wifi_off": True, "failed": "", "told": True}))
    pc = FakePc()
    pc.wifi = "0"
    Watch(pc, tmp_path / "s.json").run()
    assert (pc.wifi, pc.told) == ("1", [])


def test_it_reminds_once_a_day_until_9_january_and_ends_at_the_switch(tmp_path):
    pc = FakePc(length=0, day="2027-01-01T12:00")
    pc.sleep = lambda _s: setattr(pc, "t", pc.t + 600)
    Watch(pc, tmp_path / "s.json").run()
    assert len(pc.told) == 6
