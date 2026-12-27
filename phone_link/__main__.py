"""`python3 -m phone_link`: the service behind https://phone.kuhy.duckdns.org (see docs/DOCS-phone-link.md)."""

from __future__ import annotations

import asyncio
import contextlib
import logging
import os
from functools import partial

from phone_link.keeper import LINK_PORT, Keeper, run_adb
from phone_link.key import KEY
from phone_link.phone_test import MOBILE_TEST_PORT, TEST_PORT
from phone_link.relay import Gate, Relay

PHONE_PORT = 8147
ADB_SERVER = ("127.0.0.1", int(os.environ.get("ANDROID_ADB_SERVER_PORT", "5037")))
TRACK = b"0012host:track-devices"


async def watch_adb(changed: asyncio.Event) -> None:
    """Set `changed` whenever adb's device list changes; keep an adb server running."""
    while True:
        with contextlib.suppress(OSError, asyncio.IncompleteReadError, ValueError):
            reader, writer = await asyncio.open_connection(*ADB_SERVER)
            try:
                writer.write(TRACK)
                await reader.readexactly(4)
                while True:
                    await reader.readexactly(int(await reader.readexactly(4), 16))
                    changed.set()
            finally:
                writer.close()
        await run_adb("start-server")
        await asyncio.sleep(1)


async def main() -> None:
    """Serve the phone and adb, and keep the phone in adb's device list."""
    changed = asyncio.Event()
    relay = Relay(Gate(KEY.read_text().strip()), changed.set)
    keeper = Keeper(relay)
    await asyncio.start_server(relay.from_phone, "127.0.0.1", PHONE_PORT)
    await asyncio.start_server(relay.from_adb, "127.0.0.1", LINK_PORT)
    for port in (TEST_PORT, MOBILE_TEST_PORT):
        await asyncio.start_server(partial(relay.from_adb, port=port), "127.0.0.1", port)
    watching = asyncio.create_task(watch_adb(changed))
    while not watching.done():
        changed.clear()
        pause = await keeper.step()
        with contextlib.suppress(TimeoutError):
            await asyncio.wait_for(changed.wait(), pause)


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO, format="%(message)s")
    asyncio.run(main())
