"""The PC half of the phone link, over real loopback sockets with a stand-in phone and a scripted adb."""

from __future__ import annotations

import asyncio
import contextlib
import os
import time

import pytest

from phone_link import relay as relay_module
from phone_link import stream as stream_module
from phone_link.relay import MAX_SKEW_S, Gate, Relay, signature
from phone_link.stream import Stream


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


async def pump(reader: asyncio.StreamReader, writer: asyncio.StreamWriter, moved=lambda count: None) -> None:
    with contextlib.suppress(OSError):
        while data := await reader.read(65536):
            moved(len(data))
            writer.write(data)
            await writer.drain()
    writer.close()


class Network:
    """The phone's network: its lines can break, or go silent with no goodbye."""

    def __init__(self) -> None:
        self.lines: list[asyncio.StreamWriter] = []
        self.jobs: list[asyncio.Task] = []
        self.moved = 0
        self.cut_every = 0
        self.down = False

    async def serve(self, to: int) -> asyncio.Server:
        async def join(reader, writer):
            if self.down:
                writer.close()
                return
            far_reader, far_writer = await asyncio.open_connection("127.0.0.1", to)
            self.lines += [writer, far_writer]
            self.jobs += [
                asyncio.create_task(pump(reader, far_writer, self._count)),
                asyncio.create_task(pump(far_reader, writer, self._count)),
            ]

        return await asyncio.start_server(join, "127.0.0.1", 0)

    def _count(self, size: int) -> None:
        self.moved += size
        if self.cut_every and self.moved >= self.cut_every:
            self.moved = 0
            self.cut()

    def cut(self) -> None:
        for writer in self.lines:
            writer.transport.abort()
        self.lines.clear()

    def silence(self) -> None:
        """What is open now carries nothing any more, and nobody is told."""
        for job in self.jobs:
            job.cancel()
        self.jobs.clear()


class Phone:
    """Dials in like PhoneLink.kt and joins each call to an echo server standing in for adbd."""

    def __init__(self, port: int, adbd: int, network: Network) -> None:
        self.port, self.adbd, self.network = port, adbd, network
        self.wake, self.run, self.no = "ports 41000", "1", "refused"
        self.nonce = 0
        self.orders: list[str] = []
        self.jobs: list[asyncio.Task] = []
        self.streams: dict[str, Stream] = {}
        self.control: asyncio.StreamWriter | None = None

    async def dial(self, path: str, secret: str = "pw", more: str = ""):
        self.nonce += 1
        reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
        head = "".join(f"{k}: {v}\r\n" for k, v in signed(path, secret, f"{id(self)}-{self.nonce}").items())
        writer.write(f"GET {path} HTTP/1.1\r\nHost: x\r\nUpgrade: phone-link\r\n{more}{head}\r\n".encode())
        answer = (await reader.readuntil(b"\r\n\r\n")).decode()
        return answer.split(" ")[1], int(answer.partition("X-Got: ")[2].strip() or 0), reader, writer

    async def link(self) -> None:
        status, _, reader, self.control = await self.dial("/link", more=f"X-Run: {self.run}\r\n")
        assert status == "101"
        self.start(self._obey(reader, self.control))

    def start(self, job) -> None:
        self.jobs.append(asyncio.create_task(job))

    async def _obey(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        while line := (await reader.readline()).decode():
            self.orders.append(line.strip())
            if line.startswith("open "):
                self.start(self._join(line.split()[1]))
            elif line in {"wake\n", "ping\n"}:
                writer.write(f"{self.wake if line == 'wake\n' else 'pong'}\n".encode())

    async def _join(self, name: str) -> None:
        if name in self.streams:
            return
        try:
            near = await asyncio.open_connection("127.0.0.1", self.adbd)
        except OSError:
            self.control.write(f"{self.no} {name}\n".encode())
            return
        stream = self.streams[name] = Stream(*near, lambda: self.start(self._carry(name)))
        await stream.run()

    async def _carry(self, name: str) -> None:
        stream = self.streams[name]
        with contextlib.suppress(OSError, asyncio.IncompleteReadError):
            status, got, reader, writer = await self.dial(f"/stream/{name}", more=f"X-Got: {stream.got}\r\n")
            if status == "101":
                await stream.carry(reader, writer, got)
            else:
                stream.end()


def port_of(server: asyncio.Server) -> int:
    return server.sockets[0].getsockname()[1]


async def until(check) -> None:
    async with asyncio.timeout(5):
        while not check():
            await asyncio.sleep(0.01)


@pytest.fixture(autouse=True)
def _quick(monkeypatch):
    monkeypatch.setattr(stream_module, "QUIET_S", 0.5)
    monkeypatch.setattr(relay_module, "QUIET_S", 0.5)
    monkeypatch.setattr(stream_module, "ASK_S", 0.1)
    monkeypatch.setattr(stream_module, "HOLD_S", 3)


def linked(scenario) -> None:
    """Run `scenario(relay, phone, adb_port)` with everything listening."""

    async def run() -> None:
        relay = Relay(Gate("pw"))
        phones = await asyncio.start_server(relay.from_phone, "127.0.0.1", 0)
        adbs = await asyncio.start_server(relay.from_adb, "127.0.0.1", 0)
        adbd = await asyncio.start_server(pump, "127.0.0.1", 0)
        network = Network()
        phone = Phone(port_of(await network.serve(port_of(phones))), port_of(adbd), network)
        await scenario(relay, phone, port_of(adbs))
        for job in phone.jobs:
            job.cancel()

    asyncio.run(run())


async def hung_up(reader: asyncio.StreamReader, within: float = 5) -> bool:
    with contextlib.suppress(ConnectionResetError):
        return await asyncio.wait_for(reader.read(), within) == b""
    return True


def test_a_wrong_key_gets_a_plain_404_and_one_line_in_the_log(caplog):
    async def scenario(relay, phone, _):
        for _ in range(2):
            status, *_ = await phone.dial("/link", "wrong")
            assert status == "404"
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
        first, second = [o.split() for o in phone.orders if o != "ping"]
        assert first[::2] == second[::2] == ["open", "5555"]
        assert int(second[1]) == int(first[1]) + 1 > time.time() * 999  # not a number of the relay before

    linked(scenario)


def test_without_a_phone_adb_is_hung_up_on():
    async def scenario(_relay, _phone, adb_port):
        reader, _ = await asyncio.open_connection("127.0.0.1", adb_port)
        assert await asyncio.wait_for(reader.read(), 5) == b""

    linked(scenario)


async def open_call(relay, phone, adb_port):
    """One adb connection that has carried a byte each way."""
    await phone.link()
    await relay.up.wait()
    reader, writer = await asyncio.open_connection("127.0.0.1", adb_port)
    writer.write(b"x")
    assert await asyncio.wait_for(reader.readexactly(1), 5) == b"x"
    return reader, writer


def test_a_transfer_survives_a_line_that_breaks_again_and_again():
    async def scenario(relay, phone, adb_port):
        reader, writer = await open_call(relay, phone, adb_port)
        phone.network.cut_every = 700_000
        big = os.urandom(3_000_000)
        writer.write(big)
        received = b""
        while len(received) < len(big):
            if not relay.up.is_set():
                with contextlib.suppress(OSError, asyncio.IncompleteReadError):
                    await phone.link()
            with contextlib.suppress(TimeoutError):
                received += await asyncio.wait_for(reader.read(65536), 0.2)
        assert received == big
        assert relay.links > 3

    linked(scenario)


def test_a_command_survives_a_line_that_goes_silent():
    async def scenario(relay, phone, adb_port):
        reader, writer = await open_call(relay, phone, adb_port)
        phone.network.silence()
        writer.write(b"typed into the void")
        await until(lambda: not relay.up.is_set())  # it asked, nobody answered
        assert relay.holding()
        await phone.link()
        assert await asyncio.wait_for(reader.readexactly(19), 5) == b"typed into the void"

    linked(scenario)


def test_adb_that_reads_slowly_is_no_dead_line(caplog):
    async def scenario(relay, phone, adb_port):
        reader, writer = await open_call(relay, phone, adb_port)
        big = bytes(12_000_000)

        async def send():
            writer.write(big)
            await writer.drain()

        sending = asyncio.create_task(send())
        await asyncio.sleep(1.5)  # three times what a dead line gets
        assert await asyncio.wait_for(reader.readexactly(len(big)), 20) == big
        await sending

    with caplog.at_level("INFO", logger="phone_link"):
        linked(scenario)
    assert not [m for m in caplog.messages if "dead" in m]


def test_a_phone_that_stays_away_is_given_up_in_the_end():
    async def scenario(relay, phone, adb_port):
        reader, _ = await open_call(relay, phone, adb_port)
        phone.network.down = True
        phone.network.cut()
        await until(lambda: not relay.up.is_set())
        with pytest.raises(TimeoutError):
            await asyncio.wait_for(reader.read(), 1.5)
        assert relay.holding()
        assert await hung_up(reader)
        await until(lambda: not relay.holding())

    linked(scenario)


@pytest.mark.parametrize("back", [True, False])
def test_a_silent_command_does_not_hang_on_a_dead_line(monkeypatch, back):
    """Nobody owes an answer on its line, so only the control line can tell that the phone went away."""
    monkeypatch.setattr(relay_module, "PING_S", 0.2)
    monkeypatch.setattr(relay_module, "ANSWER_S", 0.5)

    async def scenario(relay, phone, adb_port):
        reader, _ = await open_call(relay, phone, adb_port)
        await asyncio.sleep(0.1)  # until all is confirmed
        phone.network.silence()
        phone.streams.clear()  # the phone was away for so long that it gave the call up
        if back:
            await phone.link()
        assert await hung_up(reader, 1 if back else 6)
        assert relay.up.is_set() == back

    linked(scenario)


def test_a_new_link_keeps_the_calls_but_a_restarted_app_ends_them():
    async def scenario(relay, phone, adb_port):
        reader, writer = await open_call(relay, phone, adb_port)
        await phone.link()
        await until(lambda: relay.links == 2)
        writer.write(b"y")
        assert await asyncio.wait_for(reader.readexactly(1), 5) == b"y"
        phone.run = "2"
        await phone.link()
        assert await hung_up(reader, 1)
        assert relay.up.is_set()

    linked(scenario)


def test_a_shut_port_is_told_from_a_poor_network():
    async def scenario(relay, phone, adb_port):
        adbd, phone.adbd = phone.adbd, 1
        await phone.link()
        await relay.up.wait()
        reader, _ = await asyncio.open_connection("127.0.0.1", adb_port)
        assert await hung_up(reader, 1)
        assert relay.shut
        phone.adbd = adbd
        await open_call(relay, phone, adb_port)
        assert not relay.shut

    linked(scenario)


def test_no_mobile_data_for_a_test_says_nothing_about_adb():
    async def scenario(relay, phone, adb_port):
        phone.adbd, phone.no = 1, "no-mobile"
        await phone.link()
        await relay.up.wait()
        reader, _ = await asyncio.open_connection("127.0.0.1", adb_port)
        assert await hung_up(reader, 1)
        assert not relay.shut

    linked(scenario)


def test_when_one_side_hangs_up_the_other_hears_it():
    async def scenario(relay, phone, adb_port):
        _, writer = await open_call(relay, phone, adb_port)
        (stream,) = phone.streams.values()
        writer.close()
        await until(lambda: not relay.holding())
        await until(stream._over.is_set)
        status, *_ = await phone.dial(f"/stream/{next(iter(phone.streams))}", more="X-Got: 1\r\n")
        assert status == "410"

    linked(scenario)


def test_wake_tells_open_ports_from_no_wifi():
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
