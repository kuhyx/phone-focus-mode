"""Gate: OsmAnd is visible during the day, like Google Maps, and hidden in the curfew.

kuhy on 2026-12-23: "whitelist it pls", about OsmAnd (`net.osmand`, from Play), which was on the phone but hidden.
"""

from __future__ import annotations

import pathlib

from focus_policy.loader import load_policy

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIG = REPO_ROOT / "config.sh"

OSMAND = "net.osmand"


def test_osmand_is_allowed_by_day_only(tmp_path: pathlib.Path) -> None:
    """Only the day list names it: nobody asked for it in the curfew or in a lockdown."""
    secrets = tmp_path / "config_secrets.sh"
    secrets.write_text("export HOME_LAT=52.0\nexport HOME_LON=21.0\n", encoding="utf-8")
    policy = load_policy(CONFIG, secrets)
    assert policy.is_allowed(OSMAND)
    assert not policy.is_allowed(OSMAND, during_curfew=True)
    assert OSMAND not in (policy.lockdown_allowed_packages or ())
