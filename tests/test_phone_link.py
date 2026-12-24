"""The PC half of the phone link, over real loopback sockets with a stand-in phone and a scripted adb."""

from __future__ import annotations

import asyncio
import os
import time

from phone_link.keeper import ADB_PORT, LINKED, RETRY_S, SERIAL, WAKE_FIRST_S, Keeper, parse_devices, run_adb
from phone_link.key import REMOTE, share
from phone_link.relay import MAX_SKEW_S, Gate, Relay, pump, signature


def signed(path: str, secret: str = "pw", nonce: str = "n", now: float | None = None) -> dict[str, str]:
    stamp = str(int(time.time() if now is None else now))
    return {"x-stamp": stamp, "x-nonce": nonce, "x-sign": signature(secret, path, stamp, nonce)}


def test_signs_exactly_like_the_phone():
    # The same vector is in PhoneLinkProtocolTest.kt.
    assert signature("pw", "/link", "1700000000", "ab") == (
        "052f5c57d2c3f422bbe1174c4d9a10f4b968ea831c347d4fc74dc9f05ffe92b2"
    )


def test_gate_lets_a_fresh_signed_dial_in_through_once_and_says_why_not():
    gate, now = Gate("pw"), 1_700_000_000
    good = signed("/link", now=now)
    assert gate.refusal("/stream/1", good, now) == "wrong signature"
    assert gate.refusal("/link", signed("/link", "other", now=now), now) == "wrong signature"
    assert gate.refusal("/link", {}, now) == "no signature"
    assert gate.refusal("/link", {"x-why": "no sync login"}, now) == "no signature; no sync login"
    assert gate.refusal("/link", {**signed("/link", "other", now=now), "x-why": "own"}, now) == "wrong signature; own"
    assert gate.refusal("/link", good, now + MAX_SKEW_S + 1) == "its clock is off"
    assert gate.refusal("/link", good, now) == ""
    assert gate.refusal("/link", good, now + 1) == "used before"


class Phone:
    """Dials in like PhoneLink.kt and joins each call to an echo server standing in for adbd."""

    def __init__(self, port: int, adbd: int, wake: str = "ports 41000") -> None:
        self.port, self.adbd, self.wake = port, adbd, wake
        self.nonce = 0
        self.orders: list[str] = []
        self.jobs: list[asyncio.Task] = []

    async def dial(self, path: str, secret: str = "pw"):
        self.nonce += 1
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = "".join(f"{k}: {v}\r\n" for k, v in signed(path, secret, f"{id(self)}-{self.nonce}").items())
        writer.write(f"GET {path} HTTP/1.1\r\nHost: x\r\nUpgrade: phone-link\r\n{head}\r\n".encode())
        answer = await reader.readuntil(b"\r\n\r\n")
        return answer.split(b" ")[1], reader, writer

    async def link(self) -> asyncio.StreamWriter:
        status, reader, writer = await self.dial("/link")
        assert status == b"101"
        self.jobs.append(asyncio.create_task(self._obey(reader, writer)))
        return writer

    async def _obey(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        while line := (await reader.readline()).decode():
            self.orders.append(line.strip())
            if line.startswith("open "):
                self.jobs.append(asyncio.create_task(self._join(line.split()[1])))
            elif line == "wake\n":
                writer.write(f"{self.wake}\n".encode())

    async def _join(self, stream: str) -> None:
        _, reader, writer = await self.dial(f"/stream/{stream}")
        near_reader, near_writer = await asyncio.open_connection("127.0.0.1", self.adbd)
        await asyncio.gather(pump(reader, near_writer), pump(near_reader, writer))


def port_of(server: asyncio.Server) -> int:
    return server.sockets[0].getsockname()[1]


async def until(check) -> None:
    async with asyncio.timeout(5):
        while not check():
            await asyncio.sleep(0.01)


def linked(scenario) -> None:
    """Run `scenario(relay, phone, adb_port)` with everything listening."""

    async def run() -> None:
        async def echo(reader, writer):
            await pump(reader, writer)

        relay = Relay(Gate("pw"))
        phones = await asyncio.start_server(relay.from_phone, "127.0.0.1", 0)
        adbs = await asyncio.start_server(relay.from_adb, "127.0.0.1", 0)
        adbd = await asyncio.start_server(echo, "127.0.0.1", 0)
        phone = Phone(port_of(phones), port_of(adbd))
        await scenario(relay, phone, port_of(adbs))
        for job in phone.jobs:
            job.cancel()

    asyncio.run(run())


def test_a_wrong_key_gets_a_plain_404_and_one_line_in_the_log(caplog):
    async def scenario(relay, phone, _):
        for _ in range(2):
            status, _, _ = await phone.dial("/link", "wrong")
            assert status == b"404"
        assert not relay.up.is_set()

    with caplog.at_level("INFO", logger="phone_link"):
        linked(scenario)
    assert caplog.messages == ["refused '? app ?': 'wrong signature'"]


def test_adb_bytes_go_through_the_phone_and_back():
    async def scenario(relay, phone, adb_port):
        await phone.link()
        await relay.up.wait()
        big = bytes(range(256)) * 4000
        for _ in range(2):
            reader, writer = await asyncio.open_connection("127.0.0.1", adb_port)
            writer.write(big)
            assert await asyncio.wait_for(reader.readexactly(len(big)), 5) == big
            writer.close()
        assert [o for o in phone.orders if o != "ping"] == ["open 1 5555", "open 2 5555"]

    linked(scenario)


def test_without_a_phone_adb_is_hung_up_on():
    async def scenario(_relay, _phone, adb_port):
        reader, _ = await asyncio.open_connection("127.0.0.1", adb_port)
        assert await asyncio.wait_for(reader.read(), 5) == b""

    linked(scenario)


def test_a_new_link_ends_the_calls_of_the_old_one():
    async def scenario(relay, phone, adb_port):
        await phone.link()
        await relay.up.wait()
        reader, writer = await asyncio.open_connection("127.0.0.1", adb_port)
        writer.write(b"x")
        assert await asyncio.wait_for(reader.readexactly(1), 5) == b"x"
        await phone.link()
        await until(lambda: relay.links == 2)
        try:
            assert await asyncio.wait_for(reader.read(), 5) == b""
        except ConnectionResetError:
            pass
        assert relay.up.is_set()

    linked(scenario)


def test_wake_tells_open_ports_from_not_at_home():
    async def scenario(relay, phone, _):
        assert await relay.wake() is None
        await phone.link()
        await relay.up.wait()
        assert await relay.wake() == [41000]
        phone.wake = "ports"
        assert await relay.wake() == []
        phone.wake = "away"
        assert await relay.wake() is None

    linked(scenario)


def test_reads_adb_devices():
    text = f"List of devices attached\n{SERIAL}\tdevice\n{LINKED}\toffline\n\n"
    assert parse_devices(text) == {SERIAL: "device", LINKED: "offline"}


class FakeRelay:
    def __init__(self, ports: list[int] | None = None) -> None:
        self.up, self.links, self.ports, self.wakes, self.rests = asyncio.Event(), 0, ports, 0, 0

    def link(self) -> None:
        self.up.set()
        self.links += 1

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
        self.tcp_port = ""
        self.calls: list[tuple[str, ...]] = []

    async def __call__(self, *args: str) -> str:
        self.calls.append(args)
        if args == ("devices",):
            return "\n".join(f"{serial}\t{state}" for serial, state in self.devices.items())
        if args[0] == "disconnect":
            self.devices.pop(args[1], None)
        if args[0] == "connect":
            self.devices[args[1]] = "device" if (self.open if args[1] == LINKED else self.wireless) else "offline"
        if args[2:] == ("tcpip", str(ADB_PORT)):
            self.open = True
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
        assert await keeper.step() is None
        assert await keeper.step() is None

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


def test_a_lost_link_leaves_no_dead_device_behind():
    keeper, _, adb, _ = make()
    adb.devices = {LINKED: "offline"}
    asyncio.run(keeper.step())
    assert adb.devices == {}


def test_after_a_reboot_at_home_wireless_debugging_opens_the_port():
    keeper, relay, adb, _ = make([30001, 41000])
    relay.link()
    asyncio.run(keeper.step())
    assert adb.devices == {LINKED: "device"}
    assert (relay.wakes, relay.rests) == (1, 1)


def test_misses_wait_and_a_new_link_tries_at_once():
    keeper, relay, adb, clock = make()

    async def scenario():
        relay.link()
        pauses = []
        for _ in range(5):
            pauses.append(await keeper.step())
            before = adb.count("connect")
            await keeper.step()  # adb's own list changed: no new try yet
            assert adb.count("connect") == before
            clock.now += pauses[-1]
        assert pauses == [*RETRY_S, RETRY_S[-1]]
        assert adb.devices == {}
        await keeper.step()
        before = adb.count("connect")
        relay.link()
        await keeper.step()
        assert adb.count("connect") == before + 1

    asyncio.run(scenario())


def test_kuhy_is_not_asked_again_and_again():
    keeper, relay, adb, clock = make([])
    relay.link()

    async def scenario():
        for _ in range(6 * 60):
            await keeper.step()
            clock.now += 60

    asyncio.run(scenario())
    assert relay.wakes == 7  # in 6 h: at 0, 5, 15, 35, 75, 155 and 315 minutes
    adb.devices = {LINKED: "unauthorized"}
    before = adb.count("connect")
    clock.now += WAKE_FIRST_S * 1000
    assert asyncio.run(keeper.step()) is None
    assert adb.count("connect") == before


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
