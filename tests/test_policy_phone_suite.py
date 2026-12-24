"""Gate: kuhy's own phone, camera, recorder, calculator, files and diagnostics work in a workday lockdown.

kuhy, 2026-12-24, asked which of his foss-phone-suite apps should work then: "all of them", and later that day about
the diagnostics app: "yes it should". The phone app also takes his calls and texts ("yes it should"), so hiding it
would leave a locked-down phone that cannot ring. The lockdown list ignores the com.kuhy prefix, so each app needs
its exact name there. The clock is in test_policy_heliboard_clock.
"""

from __future__ import annotations

import pathlib

import pytest

from focus_policy.loader import load_policy

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
CONFIG = REPO_ROOT / "config.sh"


@pytest.mark.parametrize("app", ["phone", "camera", "recorder", "calculator", "files", "diagnostics"])
def test_phone_suite_app_is_always_allowed(tmp_path: pathlib.Path, app: str) -> None:
    """By day, in the curfew and in a workday lockdown."""
    secrets = tmp_path / "config_secrets.sh"
    secrets.write_text("export HOME_LAT=52.0\nexport HOME_LON=21.0\n", encoding="utf-8")
    policy = load_policy(CONFIG, secrets)
    package = f"com.kuhy.{app}"
    assert policy.is_allowed(package)
    assert policy.is_allowed(package, during_curfew=True)
    assert policy.lockdown_allowed_packages is not None
    assert package in policy.lockdown_allowed_packages
