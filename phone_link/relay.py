"""The PC's end of the phone link: the phone dials in over HTTPS, adb goes back through it.

No VPN and no cable: the phone (focus_owner's PhoneLink.kt) opens one control connection to Caddy, which
hands the upgraded connection to this service on loopback. For each adb connection to ADB_PORT the relay
asks the phone, over the control connection, to dial in once more and join that call to its own adbd.
On mobile data both kinds of line break often: a call lives on in stream.py until the phone dials in again.
"""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import itertools
import logging
import time
from collections.abc import Callable

from phone_link.stream import QUIET_S, Stream

UPGRADE = "phone-link"
SWITCH = "101 Switching Protocols"
MAX_SKEW_S = 300
PING_S = 240
ANSWER_S = 20
WAKE_S = 60
REFUSED_LOG_S = 60

log = logging.getLogger("phone_link")


def signature(secret: str, path: str, stamp: str, nonce: str) -> str:
    """Sign one dial-in; the shared key itself never signs anything."""
    key = hmac.new(secret.encode(), b"phone-link v1", hashlib.sha256).digest()
    return hmac.new(key, f"{path}\n{stamp}\n{nonce}".encode(), hashlib.sha256).hexdigest()


class Gate:
    """Lets a dial-in through once, when its signature is right and its time is now."""

    def __init__(self, secret: str) -> None:
        self._secret = secret
        self._seen: dict[str, float] = {}

    def refusal(self, path: str, headers: dict[str, str], now: float | None = None) -> str:
        """Why this dial-in may not come in; "" when it may."""
        now = time.time() if now is None else now
        stamp, nonce = headers.get("x-stamp", ""), headers.get("x-nonce", "")
        wanted = signature(self._secret, path, stamp, nonce)
        if not hmac.compare_digest(wanted.encode(), headers.get("x-sign", "").encode()):
            fault = "wrong signature" if "x-sign" in headers else "no signature"
            return "; ".join(filter(None, [fault, headers.get("x-why")]))
        if not stamp.isdecimal() or abs(now - int(stamp)) > MAX_SKEW_S:
            return "its clock is off"
        self._seen = {n: t for n, t in self._seen.items() if now - t <= 2 * MAX_SKEW_S}
        if nonce in self._seen:
            return "used before"
        self._seen[nonce] = now
        return ""


def answer(writer: asyncio.StreamWriter, status: str, got: int | None = None) -> None:
    """Take a dial-in (SWITCH; `got` is how much of its call came through so far) or turn it away."""
    if status == SWITCH:
        upgrade = f"Connection: Upgrade\r\nUpgrade: {UPGRADE}\r\n" + ("" if got is None else f"X-Got: {got}\r\n")
        writer.write(f"HTTP/1.1 {status}\r\n{upgrade}\r\n".encode())
        return
    writer.write(f"HTTP/1.1 {status}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".encode())
    writer.close()


class Relay:
    """Holds the phone's control connection and joins adb connections to the phone's streams."""

    def __init__(self, gate: Gate, changed: Callable[[], None] = lambda: None) -> None:
        self._gate = gate
        self._changed = changed
        self._streams: dict[str, Stream] = {}
        # From the clock, so that a call of the relay before this one never gets a call of this one.
        self._ids = itertools.count(int(time.time() * 1000))
        self._control: asyncio.StreamWriter | None = None
        self._run = ""
        self._heard = 0.0
        self._probing: asyncio.Task | None = None
        self._ports: asyncio.Future | None = None
        self._refused_at = float("-inf")
        self.up = asyncio.Event()
        self.links = 0
        # The phone's last word on the port adb wants: nothing listens there.
        self.shut = False

    def holding(self) -> bool:
        """Whether an adb connection is open, with or without a line to the phone right now."""
        return bool(self._streams)

    async def from_phone(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        """Take one dial-in that Caddy passed on: `/link` is the control one, `/stream/<id>` a call."""
        try:
            head = (await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), ANSWER_S)).decode("latin-1")
        except (TimeoutError, OSError, asyncio.IncompleteReadError, asyncio.LimitOverrunError):
            writer.close()
            return
        request, *lines = head.split("\r\n")
        path = (request.split(" ") + [""])[1]
        headers = {k.strip().lower(): v.strip() for k, _, v in (line.partition(":") for line in lines)}
        # Anyone can send these two, so they reach the log short and escaped.
        caller = ascii(f"{headers.get('x-forwarded-for', '?')} app {headers.get('x-app', '?')}"[:80])
        refusal = self._gate.refusal(path, headers) if headers.get("upgrade") == UPGRADE else "not the phone"
        if refusal:
            if time.monotonic() - self._refused_at >= REFUSED_LOG_S:
                self._refused_at = time.monotonic()
                log.info("refused %s: %s", caller, ascii(refusal[:200]))
            answer(writer, "404 Not Found")
        elif path == "/link":
            log.info("phone: linked from %s", caller)
            answer(writer, SWITCH)
            await self._hold(reader, writer, headers.get("x-run", ""))
        elif stream := self._streams.get(path.removeprefix("/stream/")):
            self.shut = False
            answer(writer, SWITCH, stream.got)
            await stream.carry(reader, writer, int(headers.get("x-got", 0)))
        else:
            answer(writer, "410 Gone")

    async def _hold(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter, run: str) -> None:
        """Keep the control connection; a newer one replaces it, two missed answers end it."""
        if self._control is not None:
            self._control.close()
        if run != self._run:
            self._end_streams()  # The app started again: its half of each call is gone.
        self._cut_streams()
        self._control, self._run = writer, run
        self._heard = time.monotonic()
        self.links += 1
        self.up.set()
        self._changed()
        pinging = asyncio.create_task(self._ping(writer))
        try:
            while line := await asyncio.wait_for(reader.readline(), 2 * PING_S + ANSWER_S):
                self._heard = time.monotonic()
                word, *rest = line.decode("latin-1").split() or [""]
                if word in {"ports", "away"} and self._ports is not None and not self._ports.done():
                    self._ports.set_result([int(p) for p in rest if p.isdecimal()] if word == "ports" else None)
                elif word == "ping":
                    writer.write(b"pong\n")
                elif word in {"refused", "no-mobile"} and (stream := self._streams.get("".join(rest))):
                    self.shut = self.shut or word == "refused"
                    stream.end()
        except (TimeoutError, OSError):
            pass
        finally:
            pinging.cancel()
            writer.close()
            if self._control is writer:
                self._control = None
                self.up.clear()
                self._cut_streams()
                log.info("phone: gone")
                self._changed()

    def _end_streams(self) -> None:
        for stream in self._streams.values():
            stream.end()

    def _cut_streams(self) -> None:
        """What broke the control line broke theirs too, but a silent call never notices by itself."""
        for stream in self._streams.values():
            stream.cut()

    async def _ping(self, writer: asyncio.StreamWriter) -> None:
        while True:
            writer.write(b"ping\n")
            await asyncio.sleep(PING_S)

    def _open(self, name: str, port: int) -> None:
        """Ask the phone to dial in for this call, and find out whether it still hears us."""
        if self._control is None:
            return
        self._control.write(f"open {name} {port}\n".encode())
        if self._probing is None or self._probing.done():
            self._probing = asyncio.create_task(self._probe(self._control))

    async def _probe(self, writer: asyncio.StreamWriter) -> None:
        asked = time.monotonic()
        writer.write(b"ping\n")
        await asyncio.sleep(QUIET_S)
        if self._control is writer and self._heard < asked:
            log.info("phone: silent, its line is dead")
            writer.transport.abort()

    async def wake(self) -> list[int] | None:
        """Have the phone switch wireless debugging on; its open ports, or None when Android cannot start it."""
        if self._control is None:
            return None
        self._ports = asyncio.get_running_loop().create_future()
        self._control.write(b"wake\n")
        try:
            return await asyncio.wait_for(self._ports, WAKE_S)
        except TimeoutError:
            return None

    def rest(self) -> None:
        """Have the phone switch wireless debugging off again."""
        if self._control is not None:
            self._control.write(b"rest\n")

    async def from_adb(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter, port: int = 5555) -> None:
        """Join one local adb connection to the phone."""
        if self._control is None:
            writer.close()
            return
        name = str(next(self._ids))
        stream = self._streams[name] = Stream(reader, writer, lambda: self._open(name, port))
        try:
            await stream.run()
        finally:
            del self._streams[name]
            self._changed()
