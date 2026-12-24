"""Gate: HeliBoard and kuhy's own clock are always visible: by day, in the curfew and in a workday lockdown.

They replace Gboard and Google Clock (foss-audit `scripts/phone_off.py`). With the Google app off, a hidden
HeliBoard leaves the phone with no keyboard for the unlock password, and a hidden clock rings no alarm. kuhy said
"yes to both" on 2026-12-24. The lockdown list ignores the com.kuhy prefix, so the clock needs its exact name there.
"""

from __future__ import annotations

import pathlib

import pytest

from focus_policy.loader import load_policy

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIG = REPO_ROOT / "config.sh"


@pytest.mark.parametrize("package", ["helium314.keyboard", "com.kuhy.clock"])
def test_replacement_is_always_allowed(tmp_path: pathlib.Path, package: str) -> None:
    """In the day, night and lockdown lists."""
    secrets = tmp_path / "config_secrets.sh"
    secrets.write_text("export HOME_LAT=52.0\nexport HOME_LON=21.0\n", encoding="utf-8")
    policy = load_policy(CONFIG, secrets)
    assert policy.is_allowed(package)
    assert policy.is_allowed(package, during_curfew=True)
    assert policy.lockdown_allowed_packages is not None
    assert package in policy.lockdown_allowed_packages
