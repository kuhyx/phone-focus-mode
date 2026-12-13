"""The earlier curfew start used once the wake alarm reaches 07:00."""

from __future__ import annotations

import datetime as dt
from typing import TYPE_CHECKING

import pytest

from focus_policy.export import policy_to_dict
from focus_policy.loader import load_policy
from focus_policy.model import CurfewWindow, PolicyError

if TYPE_CHECKING:
    from pathlib import Path


def test_seven_start_defaults_to_none() -> None:
    """A window without the setting has no earlier start."""
    assert CurfewWindow(start=dt.time(22, 30), end=dt.time(5, 0)).seven_start is None


def test_seven_start_may_equal_start() -> None:
    """Equal to start is allowed: no change, but not a shortening."""
    window = CurfewWindow(
        start=dt.time(22, 0), end=dt.time(5, 0), seven_start=dt.time(22, 0)
    )
    assert window.seven_start == dt.time(22, 0)


@pytest.mark.parametrize(
    ("start", "end", "seven"),
    [
        (dt.time(22, 30), dt.time(5, 0), dt.time(23, 0)),
        (dt.time(22, 30), dt.time(5, 0), dt.time(4, 0)),
        (dt.time(22, 30), dt.time(5, 0), dt.time(5, 0)),
        (dt.time(9, 0), dt.time(17, 0), dt.time(8, 0)),
    ],
)
def test_seven_start_that_shortens_is_rejected(
    start: dt.time, end: dt.time, seven: dt.time
) -> None:
    """Later than start, inside the morning part, or a non-wrapping window."""
    with pytest.raises(PolicyError, match="seven_start"):
        CurfewWindow(start=start, end=end, seven_start=seven)


def _config(tmp_path: Path, extra: str) -> Path:
    config = tmp_path / "config.sh"
    config.write_text(
        'export WHITELIST="com.a"\n'
        "export NIGHT_CURFEW_ENABLED=1\n"
        'export NIGHT_CURFEW_START="2230"\n'
        'export NIGHT_CURFEW_END="0500"\n' + extra,
        encoding="utf-8",
    )
    (tmp_path / "config_secrets.sh").write_text(
        "HOME_LAT=1.0\nHOME_LON=2.0\n", encoding="utf-8"
    )
    return config


def test_loader_reads_seven_start(tmp_path: Path) -> None:
    """NIGHT_CURFEW_SEVEN_START lands on the window."""
    policy = load_policy(_config(tmp_path, 'export NIGHT_CURFEW_SEVEN_START="2200"\n'))
    assert policy.curfew is not None
    assert policy.curfew.seven_start == dt.time(22, 0)


@pytest.mark.parametrize("extra", ["", 'export NIGHT_CURFEW_SEVEN_START=""\n'])
def test_loader_without_seven_start(tmp_path: Path, extra: str) -> None:
    """Unset or blank means no earlier start."""
    policy = load_policy(_config(tmp_path, extra))
    assert policy.curfew is not None
    assert policy.curfew.seven_start is None


def test_export_writes_seven_start(tmp_path: Path) -> None:
    """The asset carries seven_start only when it is set."""
    with_seven = load_policy(
        _config(tmp_path, 'export NIGHT_CURFEW_SEVEN_START="2200"\n')
    )
    assert policy_to_dict(with_seven)["curfew"] == {
        "start": "22:30",
        "end": "05:00",
        "seven_start": "22:00",
    }
    without = load_policy(_config(tmp_path, ""))
    assert policy_to_dict(without)["curfew"] == {"start": "22:30", "end": "05:00"}
