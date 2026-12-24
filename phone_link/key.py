"""`python3 -m phone_link.key`: make the link's own key once and share it with the phone.

It lives here in KEY and in kuhy's private Firebase at REMOTE, where the phone's app reads it with its
Google session (lib/sync/link_key.dart). It opens nothing but the link.
"""

from __future__ import annotations

import secrets
from pathlib import Path
from typing import Protocol

KEY = Path.home() / ".config/phone-link/key"
REMOTE = "phone-link/key"


class Store(Protocol):
    """The two calls this module needs from crdt_sync's Firebase client."""

    def get_file_text(self, path: str) -> str | None: ...

    def put_file_text(self, path: str, text: str, *, message: str) -> None: ...


def share(store: Store, path: Path = KEY) -> None:
    """Make the key if this PC has none, and bring the phone's copy up to date."""
    if not path.exists():
        path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        path.touch(mode=0o600)
        path.write_text(secrets.token_hex(32))
    key = path.read_text().strip()
    if store.get_file_text(REMOTE) != key:
        store.put_file_text(REMOTE, key, message="phone_link: key")


if __name__ == "__main__":
    from crdt_sync import firebase_client_for

    # The session of wake_alarm, whose sync space the phone's app already uses:
    # a session of its own would need one more Google sign-in by kuhy.
    share(firebase_client_for("wake_alarm"))
