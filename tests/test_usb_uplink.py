"""The PC's internet over the phone's USB cable (phone_link/usb_uplink.py), with a scripted line, phone and clock."""

from __future__ import annotations

import datetime as dt
import json

import pytest

from phone_link import other_dhcp, usb_pc, usb_uplink
from phone_link.usb_pc import blocks_broken
from phone_link.usb_uplink import Uplink


class FakePc:
    """A phone that shares while its two-minute lease lasts, and a line that is dead when `dead` says so."""

    def __init__(
        self,
        *,
        cable=True,
        broken="",
        day="2026-12-31T12:00",
        cuts=True,
        opens=(),
        reachable=True,
    ):
        self.t, self.cable, self.broken, self.day = 0.0, cable, broken, day
        self.cuts, self.opens, self.reachable = cuts, list(opens), reachable
        self.dead, self.until, self.told, self.healed = False, -1.0, [], 0
        self.lost = 0  # So many calls to the phone fail from now on.
        self.mute = False  # USB is there, but gives nothing until it is set up anew.

    def now(self):
        return self.t

    def today(self):
        return dt.datetime.fromisoformat(self.day) + dt.timedelta(seconds=self.t)

    def sleep(self, seconds):
        self.t += seconds

    def nic(self):
        shares = self.t < self.until or (self.until > 0 and not self.cuts)
        return "usb0" if shares and self.cable else ""

    def cable_in(self):
        return self.cable

    def online(self, nic):
        return not self.dead if nic == usb_uplink.LINE else not self.mute

    signal = True

    def phone_online(self):
        return self.signal

    modem = ""

    def other_dhcp(self):
        return self.modem

    def blocks_broken(self):
        return self.broken

    def lease(self, *, on):
        if self.lost:
            self.lost -= 1
            return
        self.until = self.t + 120 if on else -1.0

    def heal(self):
        self.healed += 1
        self.mute = False

    def kill_line(self):
        self.dead = True
        return True

    def free_line(self):
        self.dead = False

    def looks(self):
        def slow():
            self.t += 90
            return bool(self.nic()) or not self.dead

        return {
            "blocked sites that open": lambda: self.opens if self.dead else [],
            "git": slow,
            "download": slow,
        }

    def tell(self, title, text):
        self.told.append((title, text))
        return self.reachable


def uplink(tmp_path, pc, **state):
    (tmp_path / "s.json").write_text(json.dumps(state))
    return Uplink(pc, tmp_path / "s.json")


def steps(up, count):
    for _ in range(count):
        up.step()
        up.pc.sleep(usb_uplink.STEP_S)


def test_usb_comes_when_the_line_dies_and_goes_when_it_is_back(tmp_path):
    pc = FakePc()
    up = uplink(tmp_path, pc)
    steps(up, 5)
    assert not pc.nic()
    pc.dead = True
    steps(up, 2)
    assert not pc.nic(), "two lost checks are only a hiccup"
    steps(up, 100)
    assert pc.nic()
    pc.dead = False
    steps(up, 3)
    assert not pc.nic()


def test_usb_goes_at_once_also_when_the_phone_misses_the_first_call(tmp_path):
    pc = FakePc()
    up = uplink(tmp_path, pc)
    pc.dead = True
    steps(up, 5)
    pc.dead = False
    steps(up, 2)
    pc.lost = 2
    steps(up, 3)
    assert not pc.nic()


@pytest.mark.parametrize(("port", "name"), [("1-2", "usb:1-2"), ("", usb_pc.SERIAL)])
def test_adb_means_the_cable_while_it_is_in(monkeypatch, port, name):
    asked = []
    monkeypatch.setattr(usb_pc, "run", lambda *command: asked.append(command))
    monkeypatch.setattr(usb_pc.Pc, "port", lambda _self: port)
    usb_pc.Pc().shell("true")
    assert asked == [("adb", "-s", name, "shell", "true")]


def test_broken_blocks_get_no_internet_and_lose_it(tmp_path):
    pc = FakePc()
    up = uplink(tmp_path, pc)
    pc.dead = True
    steps(up, 5)
    assert pc.nic()
    pc.broken = "reddit.com is not blocked"
    steps(up, 25)
    assert not pc.nic()
    assert len(pc.told) == 1
    assert "reddit.com" in pc.told[0][1]


def test_without_the_cable_it_asks_for_it_once(tmp_path):
    pc = FakePc(cable=False)
    pc.dead = True
    steps(uplink(tmp_path, pc), 20)
    assert [title for title, _ in pc.told] == ["No internet"]


def test_usb_that_gives_nothing_is_set_up_anew_at_once(tmp_path):
    pc = FakePc()
    up = uplink(tmp_path, pc)
    pc.dead = pc.mute = True
    steps(up, 3)
    assert pc.healed == 0, "one failed check may be only a slow start"
    steps(up, 1)
    assert pc.healed == 1
    steps(up, 20)
    assert (pc.healed, up.offline) == (1, 0)


def test_a_phone_without_signal_is_not_set_up_anew_all_the_time(tmp_path):
    pc = FakePc()
    pc.signal = False
    pc.online = lambda _nic: False
    steps(uplink(tmp_path, pc), 24)
    assert pc.healed == 3


def test_usb_that_does_not_come_is_set_up_anew_too(tmp_path):
    pc = FakePc()
    pc.dead, pc.nic = True, lambda: ""
    steps(uplink(tmp_path, pc), 12)
    assert pc.healed == 1


def test_the_cable_starts_the_proof_and_a_pass_is_told_once(tmp_path):
    pc = FakePc()
    up = uplink(tmp_path, pc)
    for _ in range(5):
        up.turn()
    assert [title for title, _ in pc.told] == ["USB test passed"]
    assert (pc.dead, pc.nic()) == (False, "")


@pytest.mark.parametrize(
    ("pc", "why"),
    [
        (FakePc(opens=["reddit.com"]), "blocked sites that open"),
        (FakePc(broken="the hosts file is not the locked one"), "no internet"),
        (FakePc(cuts=False), "did not cut USB by itself"),
    ],
)
def test_a_failure_keeps_orange_after_three_tries_and_leaves_nothing_changed(
    tmp_path, pc, why
):
    up = uplink(tmp_path, pc)
    for _ in range(6):
        up.turn()
    title, text = pc.told[-1]
    assert title == "USB test failed"
    assert why in text
    assert (pc.dead, up.state["tries"]) == (False, 3)


def test_a_restart_in_the_middle_of_the_test_undoes_it(tmp_path):
    pc = FakePc()
    pc.dead = True
    uplink(tmp_path, pc, cleanup=True).clean_up()
    assert not pc.dead


def test_a_result_that_did_not_reach_the_phone_is_told_again(tmp_path):
    pc = FakePc()
    up = uplink(
        tmp_path, pc, passed=True, told=False, message=["USB test passed", "ok"]
    )
    up.turn()
    up.turn()
    assert pc.told == [("USB test passed", "ok")]


def test_it_reminds_once_a_day_until_9_january(tmp_path):
    pc = FakePc(cable=False, day="2027-01-01T12:00")
    up = uplink(tmp_path, pc)
    for _ in range(24 * 14):
        up.turn()
        pc.sleep(3600)
    assert len(pc.told) == 6


def test_the_blocks_must_be_whole_locked_and_used(tmp_path, monkeypatch):
    monkeypatch.setattr(usb_pc, "FEWEST_BLOCKED", 25)
    hosts, locked = tmp_path / "hosts", tmp_path / "locked"
    whole = "".join(f"0.0.0.0 s{i}.com\n" for i in range(30))
    hosts.write_text(whole)
    locked.write_text(whole)
    assert not blocks_broken(hosts, locked, lambda _site: True)
    assert "is not blocked" in blocks_broken(
        hosts, locked, lambda site: site != "youtube.com"
    )
    hosts.write_text(whole + "# edited\n")
    assert "not the locked one" in blocks_broken(hosts, locked, lambda _site: True)
    hosts.write_text("0.0.0.0 one.com\n")
    locked.write_text("0.0.0.0 one.com\n")
    assert "only 1 sites" in blocks_broken(hosts, locked, lambda _site: True)


@pytest.mark.parametrize(
    ("modem", "moves"), [("192.168.1.1", False), ("192.168.0.1", True)]
)
def test_a_new_modem_is_told_once_a_day_until_it_is_set_up(tmp_path, modem, moves):
    pc = FakePc(cable=False)
    pc.modem = modem
    up = uplink(tmp_path, pc)
    for hour in range(48):
        pc.modem = modem if hour < 30 else ""
        up.turn()
        pc.sleep(3600)
    assert [title for title, _ in pc.told] == ["Set up the new modem"] * 2
    assert f"http://{modem} " in pc.told[0][1]
    assert ("set its address" in pc.told[0][1]) == moves


def test_only_an_answer_to_the_question_names_a_dhcp_server():
    offer = (
        other_dhcp.question(b"abcd")[:240]
        + b"\x35\x01\x02\x00\x36\x04\xc0\xa8\x00\x01\xff"
    )
    packet = (
        b"\x45"
        + bytes(8)
        + b"\x11"
        + bytes(10)
        + b"\x00\x43\x00\x44"
        + bytes(4)
        + offer
    )
    assert other_dhcp.server(packet, b"abcd") == "192.168.0.1"
    assert not other_dhcp.server(packet, b"efgh")
    assert not other_dhcp.server(b"", b"abcd")
    assert not other_dhcp.server(packet[:250], b"abcd")
