"""Gate: Oksigenia SOS is always visible: by day, in the curfew and in a workday lockdown.

kuhy on 2026-12-23 picked Oksigenia SOS (`com.oksigenia.oksigenia_sos`) to replace Personal Safety,
and answered the night question the same day: "oksigenia SHOULD work at night". Asked whether it should
also work during a workday lockdown, he said "yes": it is the emergency app.
"""

from __future__ import annotations

import pathlib

from focus_policy.loader import load_policy

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIG = REPO_ROOT / "config.sh"

OKSIGENIA = "com.oksigenia.oksigenia_sos"


def test_oksigenia_is_always_allowed(tmp_path: pathlib.Path) -> None:
    """In the day, night and lockdown lists."""
    secrets = tmp_path / "config_secrets.sh"
    secrets.write_text("export HOME_LAT=52.0\nexport HOME_LON=21.0\n", encoding="utf-8")
    policy = load_policy(CONFIG, secrets)
    assert policy.is_allowed(OKSIGENIA)
    assert policy.is_allowed(OKSIGENIA, during_curfew=True)
    assert policy.lockdown_allowed_packages is not None
    assert OKSIGENIA in policy.lockdown_allowed_packages
