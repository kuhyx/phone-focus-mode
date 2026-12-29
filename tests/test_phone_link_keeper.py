"""What keeps the phone in `adb devices` (phone_link/keeper.py) with a scripted adb, and the key both ends share."""

from __future__ import annotations

import asyncio
import hashlib
import os

import pytest

from phone_link.keeper import (
    ADB_PORT,
    GRANT,
    LINKED,
    RETRY_S,
    SERIAL,
    SHUT_S,
    STANDIN_MISS_S,
    STANDIN_S,
    WAKE_FIRST_S,
    Keeper,
    parse_devices,
    run_adb,
)
from phone_link.key import REMOTE, share
from phone_link.standin import ON_PHONE, SCRIPT, START


def test_reads_adb_devices():
    text = f"List of devices attached\n{SERIAL}\tdevice\n{LINKED}\toffline\n\n"
    assert parse_devices(text) == {SERIAL: "device", LINKED: "offline"}


class FakeRelay:
    def __init__(self, ports: list[int] | None = None) -> None:
        self.up, self.links, self.ports, self.wakes, self.rests = asyncio.Event(), 0, ports, 0, 0
        self.shut, self.held = True, False

    def link(self) -> None:
        self.up.set()
        self.links += 1

    def holding(self) -> bool:
        return self.held

    async def wake(self):
        self.wakes += 1
        return self.ports

    def rest(self) -> None:
        self.rests += 1

    async def from_adb(self, reader, writer, port):
        raise AssertionError("adb is scripted here")


class FakeAdb:
    """Knows which ports of the phone answer, and keeps the device list."""

    def __init__(self) -> None:
        self.devices: dict[str, str] = {}
        self.open = False
        self.wireless = True
        self.flakes = 0
        self.tcp_port = ""
        self.grant = "granted"
        self.standin = hashlib.md5(SCRIPT.read_bytes(), usedforsecurity=False).hexdigest() + f"  {ON_PHONE}"
        self.calls: list[tuple[str, ...]] = []

    async def __call__(self, *args: str) -> str:
        self.calls.append(args)
        if args == ("devices",):
            return "\n".join(f"{serial}\t{state}" for serial, state in self.devices.items())
        if args[0] == "disconnect":
            self.devices.pop(args[1], None)
        if args[0] == "connect" and args[1] != LINKED and self.flakes:
            self.flakes -= 1
        elif args[0] == "connect":
            self.devices[args[1]] = "device" if (self.open if args[1] == LINKED else self.wireless) else "offline"
        if args[2:] == ("tcpip", str(ADB_PORT)):
            self.open = True
        if args[-1] == GRANT:
            return self.grant
        if args[-1] == START:
            return self.standin
        return self.tcp_port if args[-1] == "service.adb.tcp.port" else ""

    def count(self, *start: str) -> int:
        return sum(call[: len(start)] == start for call in self.calls)


class Clock:
    now = 1000.0

    def __call__(self) -> float:
        return self.now


def make(ports: list[int] | None = None) -> tuple[Keeper, FakeRelay, FakeAdb, Clock]:
    relay, adb, clock = FakeRelay(ports), FakeAdb(), Clock()
    return Keeper(relay, adb, clock), relay, adb, clock


def test_connects_once_the_phone_is_linked_and_exempts_it_from_doze():
    keeper, relay, adb, _ = make()
    adb.open = True

    async def scenario():
        assert await keeper.step() is None
        assert adb.count("connect") == 0
        relay.link()
        assert await keeper.step() == STANDIN_S
        assert await keeper.step() == STANDIN_S

    asyncio.run(scenario())
    assert adb.devices == {LINKED: "device"}
    assert adb.count("connect") == 1
    assert adb.count("-s", LINKED, "shell", "dumpsys", "deviceidle") == 1


def test_a_cable_takes_over_and_opens_adbs_port_once():
    keeper, relay, adb, _ = make()
    adb.devices = {SERIAL: "device", LINKED: "device"}
    relay.link()

    async def scenario():
        await keeper.step()
        await keeper.step()

    asyncio.run(scenario())
    assert LINKED not in adb.devices
    assert adb.count("-s", SERIAL, "tcpip") == 1


def test_a_cable_leaves_an_open_port_alone():
    keeper, _, adb, _ = make()
    adb.devices, adb.tcp_port = {SERIAL: "device"}, str(ADB_PORT)
    asyncio.run(keeper.step())
    assert adb.count("-s", SERIAL, "tcpip") == 0


def test_grants_what_tests_without_adb_need_until_the_app_takes_it():
    keeper, relay, adb, _ = make()
    adb.open, adb.grant = True, "Exception occurred: has not requested permission"

    async def scenario():
        relay.link()
        await keeper.step()
        adb.grant = "granted"
        for _ in range(3):
            await keeper.step()

    asyncio.run(scenario())
    assert adb.count("-s", LINKED, "shell", GRANT) == 2


def test_a_cable_can_grant_too():
    keeper, _, adb, _ = make()
    adb.devices, adb.tcp_port = {SERIAL: "device"}, str(ADB_PORT)
    asyncio.run(keeper.step())
    assert adb.count("-s", SERIAL, "shell", GRANT) == 1


def test_each_new_connection_starts_the_stand_in_and_so_does_the_clock():
    keeper, relay, adb, clock = make()
    adb.open = True

    def starts() -> int:
        return adb.count("-s", LINKED, "shell", START)

    async def scenario():
        relay.link()
        await keeper.step()
        await keeper.step()
        assert starts() == 1
        adb.devices.clear()  # the phone started again
        await keeper.step()
        assert starts() == 2
        clock.now += STANDIN_S
        assert await keeper.step() == STANDIN_S
        assert starts() == 3
        clock.now += STANDIN_S
        adb.standin = ""
        assert await keeper.step() == STANDIN_MISS_S

    asyncio.run(scenario())


def test_a_cable_starts_the_stand_in_once_adbs_restart_is_over():
    keeper, _, adb, _ = make()
    adb.devices = {SERIAL: "device"}

    async def scenario():
        await keeper.step()
        assert adb.count("-s", SERIAL, "tcpip") == 1
        assert adb.count("-s", SERIAL, "shell", START) == 0
        adb.devices, adb.tcp_port = {}, str(ADB_PORT)
        await keeper.step()
        adb.devices = {SERIAL: "device"}
        assert await keeper.step() == STANDIN_S
        await keeper.step()

    asyncio.run(scenario())
    assert adb.count("-s", SERIAL, "shell", START) == 1


def test_a_lost_link_leaves_no_dead_device_behind_once_its_call_is_over():
    keeper, relay, adb, _ = make()
    adb.devices, relay.held = {LINKED: "device"}, True
    asyncio.run(keeper.step())
    assert adb.devices == {LINKED: "device"}
    relay.held = False
    asyncio.run(keeper.step())
    assert adb.devices == {}


def test_after_a_reboot_wireless_debugging_opens_the_port():
    keeper, relay, adb, _ = make([30001, 41000])
    relay.link()
    asyncio.run(keeper.step())
    assert adb.devices == {LINKED: "device"}
    assert (relay.wakes, relay.rests) == (1, 1)


@pytest.mark.parametrize(("shut", "waits"), [(True, SHUT_S), (False, RETRY_S)])
def test_misses_wait_and_a_new_link_tries_at_once(shut, waits):
    keeper, relay, adb, clock = make()
    relay.shut = shut

    async def scenario():
        relay.link()
        pauses = []
        for _ in range(len(waits) + 1):
            pauses.append(await keeper.step())
            before = adb.count("connect")
            await keeper.step()  # adb's own list changed: no new try yet
            assert adb.count("connect") == before
            clock.now += pauses[-1]
        assert pauses == [*waits, waits[-1]]
        assert adb.devices == {}
        assert bool(relay.wakes) == shut
        await keeper.step()
        before = adb.count("connect")
        relay.link()
        await keeper.step()
        assert adb.count("connect") == before + 1

    asyncio.run(scenario())


def test_a_wireless_connect_that_fails_for_no_reason_is_made_again():
    keeper, relay, adb, _ = make([41000])
    adb.flakes = 2
    relay.link()
    assert asyncio.run(keeper.step()) == STANDIN_S
    assert adb.devices == {LINKED: "device"}
    assert (relay.wakes, relay.rests) == (1, 1)


def test_a_question_on_the_phone_stays_until_kuhy_answers_it():
    keeper, relay, adb, clock = make([])
    relay.link()

    async def scenario():
        clock.now += await keeper.step()
        assert (relay.wakes, relay.rests) == (1, 0)
        relay.ports = [41000]  # he tapped Allow
        assert await keeper.step() == STANDIN_S

    asyncio.run(scenario())
    assert adb.devices == {LINKED: "device"}
    assert (relay.wakes, relay.rests) == (2, 1)


def test_a_question_left_open_ends_once_a_cable_opened_the_port():
    keeper, relay, adb, clock = make([])
    relay.link()

    async def scenario():
        clock.now += await keeper.step()
        adb.open = True
        assert await keeper.step() == STANDIN_S
        assert await keeper.step() == STANDIN_S

    asyncio.run(scenario())
    assert adb.devices == {LINKED: "device"}
    assert (relay.wakes, relay.rests) == (1, 1)


def test_a_phone_that_turns_adb_away_is_tried_less_and_less():
    keeper, relay, adb, clock = make([41000])
    adb.wireless = False
    relay.link()

    async def scenario():
        for _ in range(6 * 60):
            await keeper.step()
            clock.now += 60

    asyncio.run(scenario())
    assert relay.wakes == relay.rests == 7  # in 6 h: at 0, 5, 15, 35, 75, 155 and 315 minutes


def test_nothing_is_tried_while_the_phone_asks_to_allow_this_pc():
    keeper, relay, adb, clock = make([])
    relay.link()
    adb.devices = {LINKED: "unauthorized"}
    clock.now += WAKE_FIRST_S * 1000
    assert asyncio.run(keeper.step()) is None
    assert adb.count("connect") == 0


def test_adb_commands_take_turns(tmp_path, monkeypatch):
    fake = tmp_path / "adb"
    fake.write_text(f"#!/bin/sh\nmkdir {tmp_path}/busy || exit\nsleep 0.1\nrmdir {tmp_path}/busy\necho $1\n")
    fake.chmod(0o755)
    monkeypatch.setenv("PATH", f"{tmp_path}:{os.environ['PATH']}")

    async def scenario():
        return await asyncio.gather(run_adb("start-server"), run_adb("connect"))

    assert asyncio.run(scenario()) == ["start-server", "connect"]


class FakeStore(dict):
    get_file_text = dict.get

    def put_file_text(self, path, text, *, message):
        assert message
        self[path] = text


def test_the_key_is_made_once_and_the_phones_copy_follows_it(tmp_path):
    store, path = FakeStore(), tmp_path / "phone-link/key"
    share(store, path)
    key = path.read_text()
    assert len(key) == 64
    assert path.stat().st_mode & 0o777 == 0o600
    store[REMOTE] = "old"
    share(store, path)
    assert store == {REMOTE: path.read_text()} == {REMOTE: key}
