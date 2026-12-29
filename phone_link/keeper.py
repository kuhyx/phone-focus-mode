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
from phone_link.standin import stand_in

SERIAL = "23181JEGR08034"
LINK_PORT = 15555
LINKED = f"{SERIAL}:{LINK_PORT}"
APP = "com.kuhy.focus_owner"
ADB_PORT = 5555
ADB_S = 30
# After a miss: on a poor network the next try may do; while the phone shuts adb's port only kuhy can help.
# Each try costs mobile data, so they get rare in the end.
RETRY_S = (5, 15, 30, 30, 30, 300)
SHUT_S = (15, 15, 15, 300)
# adb gives up on a handshake after 10 s, but a very slow line still completes it.
SETTLE_S = 30
# One in four connects to wireless debugging fails for no reason (Android 17, measured 2026-12-24).
WIRELESS_TRIES = 4
WAKE_FIRST_S = 300
WAKE_LAST_S = 6 * 3600
# A restart of the phone or of adbd ends the stand-in, so each new connection starts it. Android may also just kill it.
STANDIN_S = 900
STANDIN_MISS_S = 60
# What phone_test.py needs while adb is shut. Only adb can grant these; they outlive restarts and updates.
GRANTS = "DUMP PACKAGE_USAGE_STATS WRITE_SECURE_SETTINGS"
GRANT = f"for p in {GRANTS}; do pm grant {APP} android.permission.$p || exit; done; echo granted"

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
        self._granted = False
        self._link = 0
        self._misses = 0
        self._try_at = 0.0
        self._wake_at = 0.0
        self._wake_gap = WAKE_FIRST_S
        self._asking = False
        self._standin_at = 0.0

    async def step(self) -> float | None:
        """Do what is due; return the seconds until the next try, None when only a change matters."""
        devices = await self._devices()
        if SERIAL in devices:
            return await self._cabled(devices)
        self._cable_seen = False
        if not self._relay.up.is_set():
            # What runs on the phone waits for the next line; only a call that is over leaves a dead device.
            if LINKED in devices and not self._relay.holding():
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
            self._standin_at = 0.0
            state = await self._connect(LINKED)
            shut = state != "device" and self._relay.shut
            if shut and await self._recover():
                state = await self._connect(LINKED)
            if state == "unauthorized":
                return None
            if state != "device":
                pauses = SHUT_S if shut else RETRY_S
                pause = pauses[min(self._misses, len(pauses) - 1)]
                self._misses += 1
                self._try_at = self._clock() + pause
                # A dead entry would make every `adb` without -s say "more than one device".
                await self._adb("disconnect", LINKED)
                return pause
        self._misses, self._wake_at, self._wake_gap = 0, 0.0, WAKE_FIRST_S
        if self._asking:
            # A cable opened the port. Left on, wireless debugging would ask kuhy on each new Wi-Fi.
            self._relay.rest()
            self._asking = False
        if not self._awake_app:
            # Doze would cut the app off the network while the phone lies still.
            await self._adb("-s", LINKED, "shell", "dumpsys", "deviceidle", "whitelist", f"+{APP}")
            self._awake_app = True
        await self._grant(LINKED)
        return await self._stand_in(LINKED)

    async def _stand_in(self, serial: str) -> float:
        """Keep focus mode's stand-in running; the seconds until it is due again."""
        if self._clock() >= self._standin_at:
            # A miss tries again soon: until it runs, a phone without the role has everything open.
            ok = await stand_in(self._adb, serial)
            self._standin_at = self._clock() + (STANDIN_S if ok else STANDIN_MISS_S)
        return max(self._standin_at - self._clock(), 0.0)

    async def _grant(self, serial: str) -> None:
        """Until it works once: a version of the app from before phone_test.py does not ask for these."""
        if not self._granted:
            self._granted = await self._adb("-s", serial, "shell", GRANT) == "granted"

    async def _cabled(self, devices: dict[str, str]) -> float | None:
        if LINKED in devices:
            await self._adb("disconnect", LINKED)
        if devices[SERIAL] != "device":
            return None
        if not self._cable_seen:
            self._cable_seen = True
            self._standin_at = 0.0
            # Each reboot closes adb's network port; a cable is the moment to open it again.
            if await self._adb("-s", SERIAL, "shell", "getprop", "service.adb.tcp.port") != str(ADB_PORT):
                log.info("cable: opening adb's port for the link")
                await self._adb("-s", SERIAL, "tcpip", str(ADB_PORT))
                # That restarts adbd: the cable is seen anew, and the stand-in would not live through it.
                self._standin_at = self._clock() + ADB_S
            else:
                await self._grant(SERIAL)
        return await self._stand_in(SERIAL)

    async def _devices(self) -> dict[str, str]:
        return parse_devices(await self._adb("devices"))

    async def _connect(self, name: str) -> str:
        """Connect adb to `name`; the state it ends in, "device" when all is well."""
        await self._adb("disconnect", name)
        said = await self._adb("connect", name)
        late = self._clock() + SETTLE_S
        while (state := (await self._devices()).get(name, "")) in {"offline", "connecting"}:
            if not self._relay.holding() or self._clock() >= late:
                break
            await asyncio.sleep(1)
        log.info("connect %s: %s", name, "ok" if state == "device" else said)
        return state

    async def _recover(self) -> bool:
        """Open adb's port again after a reboot, through wireless debugging; Android has it on Wi-Fi only.

        On a Wi-Fi that is new to it, Android asks kuhy first. Until he allows it no port is open, and
        switching wireless debugging off would take the question away.
        """
        if self._clock() < self._wake_at:
            return False
        ports = await self._relay.wake()
        if ports is None:
            log.info("adb's port is shut since the phone restarted: it opens on any Wi-Fi or hotspot, or with a cable")
            return False
        if not ports:
            self._asking = True
            log.info("wake: no open port, the phone may be asking to allow wireless debugging on this Wi-Fi")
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
            self._asking = False
        return False

    async def _open_port(self, port: int) -> bool:
        server = await asyncio.start_server(partial(self._relay.from_adb, port=port), "127.0.0.1", 0)
        name = f"127.0.0.1:{server.sockets[0].getsockname()[1]}"
        try:
            for _ in range(WIRELESS_TRIES):
                if await self._connect(name) == "device":
                    await self._adb("-s", name, "tcpip", str(ADB_PORT))
                    return True
            return False
        finally:
            await self._adb("disconnect", name)
            server.close()
