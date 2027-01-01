"""Tests kuhy's apps on his phone while adb is shut: on mobile data, also after a restart.

`python3 -m phone_link.phone_test [--mobile] ORDER...`, one quoted order per argument (see docs/DOCS-phone-link.md):

    info APP                 version, time of the last update, network, locked or not
    launch APP               start it
    dump package|notices|exits|crashes|battery APP
    dump usage|alarms|power      battery use by app, alarms and wake locks of the whole phone, since the last charge
    dump history                 the battery log; some MB of his mobile data, so only when the others do not tell
    wait SECONDS             on this PC
    hidden APP start|back|stop
    hidden APP shot FILE.jpg
    hidden APP tap X Y | swipe X Y X Y | type TEXT

`hidden` is the way to test: the app draws itself on a display nobody sees, also while the phone is locked or he
uses it. It shows his real data but only reads: a call, a message or a change is refused. It stays open for
10 minutes after the last order; `start` again loads new data. A swipe that ends where it starts is a long press.

`--mobile` sends this test over mobile data, also while the phone is on Wi-Fi, and fails when there is none. So nobody
has to wait until he leaves the house. His Wi-Fi stays as it is; one picture costs about 0.1 MB.

launch happens on the screen kuhy is looking at, so it is refused. PHONE_TEST_ON_HIS_SCREEN=1 lifts this, only after he
said yes to it. Nothing here reads or taps that screen: it takes an accessibility service, and his bank blocks over one.

The phone's half is PhoneTest.kt. It lets in only who holds adb's own key, like adbd does.
"""

from __future__ import annotations

import base64
import contextlib
import os
import re
import socket
import subprocess
import sys
import time
from pathlib import Path

TEST_PORT = 8148
MOBILE_TEST_PORT = 8149
ADB_KEY = Path.home() / ".android" / "adbkey"
ANSWER_S = 60
OFF_SCREEN = {"info", "dump", "wait", "hidden"}


class Refused(Exception):
    """The phone's own words on why not."""


def sign(nonce: str, key: Path = ADB_KEY) -> str:
    """Prove that this PC holds the key adb uses, for this one call only."""
    text = f"phone-test v1\n{nonce}".encode()
    done = subprocess.run(["openssl", "dgst", "-sha256", "-sign", key], input=text, capture_output=True, check=True)
    return base64.b64encode(done.stdout).decode()


class Phone:
    """One call to the phone; it takes any number of orders."""

    def __init__(self, port: int = TEST_PORT, key: Path = ADB_KEY) -> None:
        try:
            self._socket = socket.create_connection(("127.0.0.1", port), ANSWER_S)
        except ConnectionRefusedError:
            raise Refused("phone-link.service does not listen: systemctl --user status phone-link") from None
        self._file = self._socket.makefile("rb")
        try:
            greeting = self._file.readline().decode().split()
        except (TimeoutError, ConnectionError):
            greeting = []
        if greeting[:1] != ["phone-test"]:
            self.close()
            raise Refused("the phone does not answer: it is off the link, has no mobile data for --mobile, or an older Focuser")
        self._socket.sendall(f"{sign(greeting[1], key)}\n".encode())

    def __enter__(self) -> Phone:
        return self

    def __exit__(self, *_: object) -> None:
        self.close()

    def close(self) -> None:
        self._file.close()
        self._socket.close()

    def ask(self, order: str) -> bytes:
        """The phone's answer to one order; Refused when it says no."""
        head = []
        with contextlib.suppress(ConnectionError):
            self._socket.sendall(f"{order}\n".encode())
            head = self._file.readline().decode().split()
        if len(head) != 2:
            raise Refused("the phone hung up: it does not take this PC's adb key, or its app started again")
        answer = self._file.read(int(head[1]))
        if head[0] != "ok":
            raise Refused(answer.decode(errors="replace"))
        return answer


def carry_out(phone: Phone, order: str) -> str:
    """Do one order of the command line and say what came of it."""
    word, _, rest = order.partition(" ")
    if word == "wait":
        time.sleep(float(rest))
        return ""
    if shot := re.fullmatch(r"(hidden \S+ shot) (.+)", order):
        size = Path(shot[2]).write_bytes(phone.ask(shot[1]))
        return f"{shot[2]}: {size} bytes"
    return phone.ask(order).decode(errors="replace").rstrip()


def main(orders: list[str]) -> int:
    """Run the orders until one fails; 1 then."""
    mobile = orders[:1] == ["--mobile"]
    orders = orders[mobile:]
    if not orders or orders[0] in {"-h", "--help"}:
        print(__doc__)
        return 0 if orders else 2
    seen = [order for order in orders if order.partition(" ")[0] not in OFF_SCREEN]
    if gone := [order for order in seen if not order.startswith("launch ")]:
        print(f"phone_test: {gone[0]}: no such order. Use hidden APP ... (see --help)", file=sys.stderr)
        return 2
    if seen and os.environ.get("PHONE_TEST_ON_HIS_SCREEN") != "1":
        print(f"phone_test: {seen[0]}: this takes over his own screen. Use hidden APP ... (see --help)", file=sys.stderr)
        return 1
    try:
        with Phone(int(os.environ.get("PHONE_TEST_PORT", MOBILE_TEST_PORT if mobile else TEST_PORT))) as phone:
            for order in orders:
                try:
                    if said := carry_out(phone, order):
                        print(said, flush=True)
                except Refused as no:
                    print(f"phone_test: {order}: {no}", file=sys.stderr)
                    return 1
    except (Refused, OSError) as no:
        print(f"phone_test: {no}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
