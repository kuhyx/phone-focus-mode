"""Keeps the phone in `adb devices`: over the link while no cable is in, never twice at once.

The link's device is named SERIAL:LINK_PORT, and /etc/hosts maps SERIAL to loopback, so `adb -s SERIAL`
means the phone either way. Both at once would make that name ambiguous, so a cable ends the link's one.
"""

from __future__ import annotations

import asyncio
import logging
import time
from collections.abc import Awaitable, Callable
from functools import partial

from phone_link.relay import Relay

SERIAL = "23181JEGR08034"
LINK_PORT = 15555
LINKED = f"{SERIAL}:{LINK_PORT}"
APP = "com.kuhy.focus_owner"
ADB_PORT = 5555
ADB_S = 30
RETRY_S = (15, 15, 15, 300)
WAKE_FIRST_S = 300
WAKE_LAST_S = 6 * 3600

log = logging.getLogger("phone_link")
Adb = Callable[..., Awaitable[str]]


# Two commands at once would both start a missing adb server, and the slower one dumps core.
one_adb = asyncio.Lock()


async def run_adb(*args: str) -> str:
    """Run one adb command at a time; its output, or "" when it hangs."""
    async with one_adb:
        return await _run_adb(*args)


async def _run_adb(*args: str) -> str:
    process = await asyncio.create_subprocess_exec(
        "adb", *args, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.STDOUT
    )
    try:
        out, _ = await asyncio.wait_for(process.communicate(), ADB_S)
    except TimeoutError:
        process.kill()
        await process.wait()
        return ""
    return out.decode(errors="replace").strip()


def parse_devices(text: str) -> dict[str, str]:
    """`adb devices` output (or a track-devices frame) as serial -> state."""
    rows = (line.split("\t") for line in text.splitlines())
    return {row[0]: row[1].strip() for row in rows if len(row) == 2}


class Keeper:
    """Brings adb to the wanted state, one `step` at a time."""

    def __init__(self, relay: Relay, adb: Adb = run_adb, clock: Callable[[], float] = time.monotonic) -> None:
        self._relay = relay
        self._adb = adb
        self._clock = clock
        self._cable_seen = False
        self._awake_app = False
        self._link = 0
        self._misses = 0
        self._try_at = 0.0
        self._wake_at = 0.0
        self._wake_gap = WAKE_FIRST_S

    async def step(self) -> float | None:
        """Do what is due; return the seconds until the next try, None when only a change matters."""
        devices = await self._devices()
        if SERIAL in devices:
            return await self._cabled(devices)
        self._cable_seen = False
        if not self._relay.up.is_set():
            if LINKED in devices:
                await self._adb("disconnect", LINKED)
            return None
        if self._relay.links != self._link:
            self._link, self._misses, self._try_at = self._relay.links, 0, 0.0
        state = devices.get(LINKED)
        if state == "unauthorized":
            return None  # The phone is asking kuhy; a new connection would ask him again.
        if state != "device":
            # A failed connect changes adb's list too, which must not start the next one.
            if self._clock() < self._try_at:
                return self._try_at - self._clock()
            if not await self._connect(LINKED) and not (await self._recover() and await self._connect(LINKED)):
                pause = RETRY_S[min(self._misses, len(RETRY_S) - 1)]
                self._misses += 1
                self._try_at = self._clock() + pause
                if pause == RETRY_S[-1]:
                    # A dead entry would make every `adb` without -s say "more than one device".
                    await self._adb("disconnect", LINKED)
                return pause
        self._misses, self._wake_at, self._wake_gap = 0, 0.0, WAKE_FIRST_S
        if not self._awake_app:
            # Doze would cut the app off the network while the phone lies still.
            await self._adb("-s", LINKED, "shell", "dumpsys", "deviceidle", "whitelist", f"+{APP}")
            self._awake_app = True
        return None

    async def _cabled(self, devices: dict[str, str]) -> None:
        if LINKED in devices:
            await self._adb("disconnect", LINKED)
        if devices[SERIAL] != "device" or self._cable_seen:
            return
        self._cable_seen = True
        # Each reboot closes adb's network port; a cable is the moment to open it again.
        if await self._adb("-s", SERIAL, "shell", "getprop", "service.adb.tcp.port") != str(ADB_PORT):
            log.info("cable: opening adb's port for the link")
            await self._adb("-s", SERIAL, "tcpip", str(ADB_PORT))

    async def _devices(self) -> dict[str, str]:
        return parse_devices(await self._adb("devices"))

    async def _connect(self, name: str) -> bool:
        await self._adb("disconnect", name)
        said = await self._adb("connect", name)
        good = (await self._devices()).get(name) == "device"
        log.info("connect %s: %s", name, "ok" if good else said)
        return good

    async def _recover(self) -> bool:
        """Open adb's port again after a reboot, through wireless debugging; only works on home Wi-Fi.

        The first time, the phone asks kuhy to allow it on this network, so tries get rarer and rarer.
        """
        if self._clock() < self._wake_at:
            return False
        ports = await self._relay.wake()
        if ports is None:
            log.info("adb's port is shut since the phone restarted: it opens on home Wi-Fi, or with a cable")
            return False
        log.info("wake: %d open ports", len(ports))
        self._wake_at = self._clock() + self._wake_gap
        self._wake_gap = min(2 * self._wake_gap, WAKE_LAST_S)
        try:
            for port in ports:
                if await self._open_port(port):
                    return True
        finally:
            self._relay.rest()
        return False

    async def _open_port(self, port: int) -> bool:
        server = await asyncio.start_server(partial(self._relay.from_adb, port=port), "127.0.0.1", 0)
        name = f"127.0.0.1:{server.sockets[0].getsockname()[1]}"
        try:
            if not await self._connect(name):
                return False
            await self._adb("-s", name, "tcpip", str(ADB_PORT))
            return True
        finally:
            await self._adb("disconnect", name)
            server.close()
