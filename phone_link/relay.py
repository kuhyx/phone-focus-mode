"""The PC's end of the phone link: the phone dials in over HTTPS, adb goes back through it.

No VPN and no cable: the phone (focus_owner's PhoneLink.kt) opens one control connection to Caddy, which
hands the upgraded connection to this service on loopback. For each adb connection to ADB_PORT the relay
asks the phone, over the control connection, to dial in once more and join that call to its own adbd.
"""

from __future__ import annotations

import asyncio
import contextlib
import hashlib
import hmac
import itertools
import logging
import time
from collections.abc import Callable

UPGRADE = "phone-link"
MAX_SKEW_S = 300
PING_S = 240
ANSWER_S = 20
WAKE_S = 60
CHUNK = 65536
REFUSED_LOG_S = 60

log = logging.getLogger("phone_link")


def signature(passphrase: str, path: str, stamp: str, nonce: str) -> str:
    """Sign one dial-in; the key is derived, so the sync passphrase itself never signs anything."""
    key = hmac.new(passphrase.encode(), b"phone-link v1", hashlib.sha256).digest()
    return hmac.new(key, f"{path}\n{stamp}\n{nonce}".encode(), hashlib.sha256).hexdigest()


class Gate:
    """Lets a dial-in through once, when its signature is right and its time is now."""

    def __init__(self, passphrase: str) -> None:
        self._passphrase = passphrase
        self._seen: dict[str, float] = {}

    def refusal(self, path: str, headers: dict[str, str], now: float | None = None) -> str:
        """Why this dial-in may not come in; "" when it may."""
        now = time.time() if now is None else now
        stamp, nonce = headers.get("x-stamp", ""), headers.get("x-nonce", "")
        wanted = signature(self._passphrase, path, stamp, nonce)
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


async def pump(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
    """Copy one direction until it ends, then close the other side."""
    with contextlib.suppress(OSError):
        while data := await reader.read(CHUNK):
            writer.write(data)
            await writer.drain()
    writer.close()


class Relay:
    """Holds the phone's control connection and joins adb connections to the phone's streams."""

    def __init__(self, gate: Gate, changed: Callable[[], None] = lambda: None) -> None:
        self._gate = gate
        self._changed = changed
        self._streams: set[asyncio.StreamWriter] = set()
        self._ids = itertools.count(1)
        self._waiting: dict[str, asyncio.Future] = {}
        self._control: asyncio.StreamWriter | None = None
        self._ports: asyncio.Future | None = None
        self._refused_at = float("-inf")
        self.up = asyncio.Event()
        self.links = 0

    async def from_phone(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        """Take one dial-in that Caddy passed on: `/link` is the control one, `/stream/<id>` a call."""
        try:
            head = (await asyncio.wait_for(reader.readuntil(b"\r\n\r\n"), ANSWER_S)).decode("latin-1")
        except (TimeoutError, asyncio.IncompleteReadError, asyncio.LimitOverrunError):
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
            writer.write(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            writer.close()
            return
        writer.write(f"HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: {UPGRADE}\r\n\r\n".encode())
        # Only now: an unsigned request must not use up a call that waits.
        call = self._waiting.pop(path.removeprefix("/stream/"), None)
        if path == "/link":
            log.info("phone: linked from %s", caller)
            await self._hold(reader, writer)
        elif call is not None and not call.done():
            call.set_result((reader, writer))
        else:
            writer.close()

    async def _hold(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        """Keep the control connection; a newer one replaces it, two missed answers end it."""
        if self._control is not None:
            self._control.close()
        self._drop_streams()
        self._control = writer
        self.links += 1
        self.up.set()
        self._changed()
        pinging = asyncio.create_task(self._ping(writer))
        try:
            while line := await asyncio.wait_for(reader.readline(), 2 * PING_S + ANSWER_S):
                word, *rest = line.decode("latin-1").split() or [""]
                if word in {"ports", "away"} and self._ports is not None and not self._ports.done():
                    self._ports.set_result([int(p) for p in rest if p.isdecimal()] if word == "ports" else None)
        except (TimeoutError, OSError):
            pass
        finally:
            pinging.cancel()
            writer.close()
            if self._control is writer:
                self._control = None
                self.up.clear()
                log.info("phone: gone")
                self._drop_streams()
                self._changed()

    def _drop_streams(self) -> None:
        """End every joined call: a phone that changed networks says no goodbye, and adb would hang on it."""
        for writer in self._streams:
            writer.transport.abort()

    async def _ping(self, writer: asyncio.StreamWriter) -> None:
        while True:
            writer.write(b"ping\n")
            await asyncio.sleep(PING_S)

    async def call(self, port: int) -> tuple[asyncio.StreamReader, asyncio.StreamWriter]:
        """Ask the phone to join a new stream to its own loopback `port`."""
        if self._control is None:
            raise ConnectionError("the phone is not linked")
        name = str(next(self._ids))
        answer = self._waiting[name] = asyncio.get_running_loop().create_future()
        self._control.write(f"open {name} {port}\n".encode())
        try:
            return await asyncio.wait_for(answer, ANSWER_S)
        finally:
            self._waiting.pop(name, None)

    async def wake(self) -> list[int] | None:
        """Have the phone switch wireless debugging on; its open ports, or None away from home."""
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
        try:
            far_reader, far_writer = await self.call(port)
        except (ConnectionError, TimeoutError):
            writer.close()
            return
        self._streams |= {writer, far_writer}
        try:
            await asyncio.gather(pump(reader, far_writer), pump(far_reader, writer))
        finally:
            self._streams -= {writer, far_writer}
