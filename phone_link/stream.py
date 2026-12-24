"""One adb connection that outlives the phone's network.

adb's own socket stays open while the line to the phone is replaced under it. Each end counts the bytes it
got and keeps what the other end has not confirmed; a new line starts by sending that again.
Byte-compatible with focus_owner's LinkStream.kt.
"""

from __future__ import annotations

import asyncio
import contextlib
import logging
import struct
import time
from collections.abc import Callable

HEAD = struct.Struct(">BQ")
DATA, ACK, PING, BYE = range(4)
# Small, so that even a very slow line shows progress before QUIET_S is over.
FRAME = 8192
# How much one end sends ahead of what the other end confirmed.
WINDOW = 1024 * 1024
CHUNK = 65536

# A line that owes an answer and stays silent this long is dead.
QUIET_S = 15.0
# adb waits this long for a new line; then the call is over.
HOLD_S = 300.0
# How often the phone is asked to dial in while there is no line.
ASK_S = 10.0

log = logging.getLogger("phone_link")


def frame(kind: int, value: int = 0, data: bytes = b"") -> bytes:
    """One frame: its kind, a number (the length of `data`, or all bytes got so far), then `data`."""
    return HEAD.pack(kind, value) + data


class Stream:
    """The PC's end: `run` lives as long as the call, `carry` as long as one line of the phone."""

    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter, ask: Callable[[], None]) -> None:
        self._from_adb, self._to_adb = reader, writer
        self._ask = ask
        self._kept = bytearray()  # what adb said and the phone has not confirmed,
        self._base = 0  # and how much came before it
        self.got = 0  # bytes that came from the phone,
        self._given = 0  # and how many of them adb has taken
        self._inbox: asyncio.Queue[bytes] = asyncio.Queue()
        self._work, self._room, self._over = asyncio.Event(), asyncio.Event(), asyncio.Event()
        self._ended = False  # adb hung up
        self._line: asyncio.StreamWriter | None = None
        self._lost = self._asked = self._heard = self._since = time.monotonic()

    async def run(self) -> None:
        """Live until adb or the phone hangs up, or until no line came for HOLD_S."""
        jobs = [asyncio.create_task(job()) for job in (self._read_adb, self._deliver, self._watch)]
        self._ask()
        try:
            await self._over.wait()
        finally:
            for job in jobs:
                job.cancel()
            if self._line is not None:
                self._line.close()
            self._to_adb.close()

    def end(self) -> None:
        """Hang up on adb: the phone's half of this call is gone."""
        self._over.set()

    def cut(self) -> None:
        """Drop the line, not the call."""
        if self._line is not None:
            self._line.transport.abort()

    async def carry(
        self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter, confirmed: int, *, raw: bool = False
    ) -> None:
        """Use this line until it breaks or a newer one comes; the phone has got `confirmed` bytes."""
        # No await before the old line is out: a late frame from it would come twice.
        self.cut()
        self._line = writer
        self._heard = self._since = time.monotonic()
        if self.got or confirmed:
            log.info("adb: carries on after %.0f s without the phone", self._heard - self._lost)
        sending = None
        try:
            if confirmed < self._base:
                raise ValueError("the phone lost what it had confirmed")
            self._confirm(confirmed)
            sending = asyncio.create_task(self._send(writer, confirmed, raw))
            await (self._receive_raw(reader) if raw else self._receive(reader, writer))
        except ValueError as fault:
            log.warning("adb: hung up, %s", fault)
            self._over.set()
        except (OSError, asyncio.IncompleteReadError):
            pass
        finally:
            if sending is not None:
                sending.cancel()
            writer.close()
            if self._line is writer:
                self._line = None
                self._lost = time.monotonic()
                if self._ended or raw:
                    self._over.set()

    async def _read_adb(self) -> None:
        with contextlib.suppress(OSError):
            while data := await self._from_adb.read(CHUNK):
                if not self._kept:
                    self._since = time.monotonic()
                self._kept += data
                self._work.set()
                while len(self._kept) >= WINDOW:
                    self._room.clear()
                    await self._room.wait()
        self._ended = True
        self._work.set()
        if self._line is None:
            self._over.set()  # The phone hears it when it dials in and finds no such call.

    async def _deliver(self) -> None:
        """Hand the phone's bytes to adb; apart from `_receive`, so a busy adb never looks like a dead line."""
        while True:
            data = await self._inbox.get()
            with contextlib.suppress(OSError):
                self._to_adb.write(data)
                await self._to_adb.drain()
            self._given += len(data)
            self._inbox.task_done()
            self._work.set()

    async def _send(self, writer: asyncio.StreamWriter, sent: int, raw: bool) -> None:
        confirmed, said_bye = -1, False
        with contextlib.suppress(OSError):
            while True:
                self._work.clear()
                if confirmed != self._given and not raw:
                    confirmed = self._given
                    writer.write(frame(ACK, confirmed))
                if data := self._piece(sent):
                    sent += len(data)
                    writer.write(data if raw else frame(DATA, len(data), data))
                    if raw:
                        self._confirm(sent)
                elif self._ended and not said_bye:
                    said_bye, self._since = True, time.monotonic()
                    if raw:
                        writer.close()
                        return
                    writer.write(frame(BYE))
                else:
                    await self._work.wait()
                await writer.drain()

    def _piece(self, sent: int) -> bytes:
        start = sent - self._base
        return bytes(self._kept[start : start + FRAME])

    async def _receive_raw(self, reader: asyncio.StreamReader) -> None:
        while data := await reader.read(CHUNK):
            self._take(data)
        await self._inbox.join()

    async def _receive(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        while True:
            kind, value = HEAD.unpack(await reader.readexactly(HEAD.size))
            if kind > BYE or (kind == DATA and value > WINDOW):
                raise ValueError(f"the phone sent a broken frame ({kind}, {value})")
            data = await reader.readexactly(value) if kind == DATA else b""
            if self._line is not writer:
                return
            self._heard = time.monotonic()
            if kind == DATA:
                self._take(data)
            elif kind == ACK:
                self._confirm(value)
            elif kind == PING:
                writer.write(frame(ACK, self._given))
            else:
                writer.write(frame(BYE))
                await self._inbox.join()
                self._over.set()
                return

    def _take(self, data: bytes) -> None:
        self.got += len(data)
        self._inbox.put_nowait(data)

    def _confirm(self, total: int) -> None:
        """Forget what the phone has: `total` bytes from the start of the call."""
        if total > self._base + len(self._kept):
            raise ValueError("the phone confirmed more than it was sent")
        if total > self._base:
            del self._kept[: total - self._base]
            self._base = total
            self._room.set()

    async def _watch(self) -> None:
        """Cut a line that owes an answer; without a line ask for one, and give up in the end."""
        pinged = 0.0
        while True:
            await asyncio.sleep(QUIET_S / 10)
            now = time.monotonic()
            quiet = now - max(self._heard, self._since)
            if self._line is None:
                if now - self._lost >= HOLD_S:
                    log.info("adb: hung up, no line to the phone for %.0f s", HOLD_S)
                    self._over.set()
                elif now - max(self._asked, self._lost) >= ASK_S:
                    self._asked = now
                    self._ask()
            elif not self._kept and not self._ended:
                continue
            elif quiet >= QUIET_S:
                log.info("adb: the line to the phone is dead, waiting for a new one")
                self.cut()
            elif quiet >= QUIET_S / 3 and now - pinged >= QUIET_S / 3:
                # Data alone gets no answer while adbd is busy; a ping always does.
                pinged = now
                self._line.write(frame(PING))
