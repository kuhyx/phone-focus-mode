"""Gate: Open Camera is visible during the day and hidden in the curfew.

kuhy on 2026-12-23: "Open Camera, whitelist it", about replacing Pixel Camera with Open Camera
(`net.sourceforge.opencamera`), which was on the phone but hidden.
"""

from __future__ import annotations

import pathlib

from focus_policy.loader import load_policy

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIG = REPO_ROOT / "config.sh"

OPEN_CAMERA = "net.sourceforge.opencamera"


def test_open_camera_is_allowed_by_day_only(tmp_path: pathlib.Path) -> None:
    """Only the day list names it: he was asked about daytime only."""
    secrets = tmp_path / "config_secrets.sh"
    secrets.write_text("export HOME_LAT=52.0\nexport HOME_LON=21.0\n", encoding="utf-8")
    policy = load_policy(CONFIG, secrets)
    assert policy.is_allowed(OPEN_CAMERA)
    assert not policy.is_allowed(OPEN_CAMERA, during_curfew=True)
    assert OPEN_CAMERA not in (policy.lockdown_allowed_packages or ())
