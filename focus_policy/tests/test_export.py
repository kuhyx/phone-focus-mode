"""Tests for the JSON policy exporter.

The guarantee under test is the one that cannot be recovered from on the device
itself: the enforcing app must never be rendered into a policy that would hide
it. Everything else here is shape, not safety.
"""

from __future__ import annotations

import dataclasses

import datetime as dt

from focus_policy.export import (
    ENFORCER_PACKAGE,
    policy_to_dict,
)
from focus_policy.model import CurfewWindow, FocusPolicy, HomeLocation

_DEFAULT_CURFEW = CurfewWindow(start=dt.time(23, 0), end=dt.time(5, 0))

WELLBEING = "com.google.android.apps.wellbeing"


def _policy(
    *,
    # The launcher must be allowed or the model rejects the policy outright.
    allowed_packages: frozenset[str] = frozenset({"pl.mbank", "com.launcher"}),
    night_allowed_packages: frozenset[str] = frozenset({"pl.mbank", "com.launcher"}),
    curfew: CurfewWindow | None = _DEFAULT_CURFEW,
    never_disable_prefixes: tuple[str, ...] = ("com.android.",),
    allowed_prefixes: tuple[str, ...] = (),
) -> FocusPolicy:
    """Build a policy with the enforcer deliberately absent from both lists."""
    return FocusPolicy(
        home=HomeLocation(
            latitude=52.2297,
            longitude=21.0122,
            radius_m=150.0,
            hysteresis_m=30.0,
        ),
        curfew=curfew,
        launcher_package="com.launcher",
        allowed_packages=allowed_packages,
        allowed_prefixes=allowed_prefixes,
        night_allowed_packages=night_allowed_packages,
        never_disable_prefixes=never_disable_prefixes,
        workout_unblock_domains=frozenset({"youtube.com"}),
        browser_packages=frozenset({"org.mozilla.firefox"}),
    )


def test_enforcer_is_injected_into_both_allowlists() -> None:
    """The app must be allowed even when the source config omits it.

    Regression guard for the on-device finding of 2026-08-09: the enforcer was
    in neither allowlist, so the decision layer placed it in the hide set on
    every enforcing pass, leaving one in-app check as the sole thing preventing
    the app from hiding itself.
    """
    payload = policy_to_dict(_policy())

    assert ENFORCER_PACKAGE in payload["allowed_packages"]
    assert ENFORCER_PACKAGE in payload["night_allowed_packages"]


def test_enforcer_is_not_duplicated_when_already_present() -> None:
    """Injection is a set union, so an explicit entry stays single."""
    payload = policy_to_dict(
        _policy(
            allowed_packages=frozenset({"pl.mbank", "com.launcher", ENFORCER_PACKAGE}),
            night_allowed_packages=frozenset({"com.launcher", ENFORCER_PACKAGE}),
        ),
    )

    assert payload["allowed_packages"].count(ENFORCER_PACKAGE) == 1
    assert payload["night_allowed_packages"].count(ENFORCER_PACKAGE) == 1


def test_blockable_system_packages_names_the_distraction_apps() -> None:
    """The sweep is default-deny for system apps; this is the opt-in.

    YouTube and Chrome ship with FLAG_SYSTEM, so without this list the Device
    Owner sweep skips exactly the apps it exists to block. Play is included
    because leaving it reachable makes every other removal a one-tap undo.
    """
    blockable = policy_to_dict(_policy())["blockable_system_packages"]

    assert "com.google.android.youtube" in blockable
    assert "com.android.chrome" in blockable
    assert "com.android.vending" in blockable


def test_an_allowed_system_package_stays_sweepable() -> None:
    """An allowed system package must stay in the sweep, or it freezes.

    Sweepable is not the same as hideable. This list decides which FLAG_SYSTEM
    packages are *eligible for a decision*; ``is_allowed`` is what then
    protects them. ``sweepablePackages`` in the Kotlin runner drops any system
    package absent from here, so an allowed-but-unsweepable package appears in
    neither ``packagesToHide`` nor ``packagesToShow`` and keeps whatever state
    it was last left in.

    Measured on device: Play was hidden, so subtracting the allowlist here
    would have stranded it hidden permanently the moment it was allowlisted.
    """
    payload = policy_to_dict(
        _policy(
            allowed_packages=frozenset(
                {"pl.mbank", "com.launcher", "com.android.vending"},
            ),
        ),
    )

    assert "com.android.vending" in payload["blockable_system_packages"]
    assert "com.android.vending" in payload["allowed_packages"]


def test_always_blocked_exempts_youtube_and_chrome_from_the_geofence() -> None:
    """The geofence must not become an off switch for these.

    Everything else is restored on the AWAY branch, which makes leaving the
    house a way to switch enforcement off -- the specific thing Device Owner
    was provisioned to remove.

    Play is deliberately absent, and that is NOT the same as Play being
    allowed: see the test below. It is hidden at home by being absent from
    both allowlists, and shown away because infakt cannot start without it.
    """
    always = policy_to_dict(_policy())["always_blocked_packages"]

    assert "com.google.android.youtube" in always
    assert "com.google.android.apps.youtube.music" in always
    assert "com.android.chrome" in always
    assert "com.android.vending" not in always


def test_play_is_hidden_at_home_but_available_away() -> None:
    """Play is geofenced, not allowed -- the distinction infakt forces.

    Measured 2026-08-24: infakt is PairIP-wrapped and binds
    ``com.android.vending.licensing.ILicensingService``, which lives inside the
    vending package. Hiding Play makes infakt refuse to start outright, so Play
    cannot be always-blocked. Blocking it AT HOME is what stops the
    browser-install bypass, and the AWAY branch is the window where infakt can
    be opened.

    Encoded as a test because the two facts that produce this behaviour are far
    apart -- absence from the allowlists, and absence from always-blocked --
    and adding Play to either list would silently undo it.
    """
    payload = policy_to_dict(_policy())

    # Absent from both allowlists => the AT_HOME and CURFEW branches hide it.
    assert "com.android.vending" not in payload["allowed_packages"]
    assert "com.android.vending" not in payload["night_allowed_packages"]
    # Absent from always-blocked => the AWAY branch shows it again.
    assert "com.android.vending" not in payload["always_blocked_packages"]
    # Sweepable, or it would freeze in whatever state it was last left in.
    assert "com.android.vending" in payload["blockable_system_packages"]

def test_always_on_vpn_requires_a_sweep_protected_provider() -> None:
    """Pinning a package the enforcer can hide is the worst failure mode.

    DISALLOW_CONFIG_VPN pointing at a hidden app costs general connectivity,
    not just the filter, so the field is emitted only when the provider is
    protected.
    """
    unprotected = policy_to_dict(_policy())["always_on_vpn_package"]
    protected = policy_to_dict(
        _policy(never_disable_prefixes=("com.kuhy.focus_owner",)),
    )["always_on_vpn_package"]

    assert unprotected == ""
    assert protected == "com.kuhy.focus_owner"


def test_camera_package_requires_an_allowed_camera() -> None:
    """Only an app the day list shows may answer other apps' photo requests.

    Pinned to a hidden camera, every "take a photo" button would do nothing.
    """
    hidden = policy_to_dict(_policy())["camera_package"]
    shown = policy_to_dict(
        _policy(
            allowed_packages=frozenset(
                {"pl.mbank", "com.launcher", "net.sourceforge.opencamera"},
            ),
        ),
    )["camera_package"]

    assert hidden == ""
    assert shown == "net.sourceforge.opencamera"


def test_camera_fallback_requires_a_camera_allowed_at_night() -> None:
    """The fallback stands in while the curfew hides the camera, so it must show then."""
    both = frozenset({"pl.mbank", "com.launcher", "com.kuhy.camera"})
    day_only = policy_to_dict(_policy(allowed_packages=both))
    day_and_night = policy_to_dict(
        _policy(allowed_packages=both, night_allowed_packages=both),
    )

    assert day_only["camera_fallback_package"] == ""
    assert day_and_night["camera_fallback_package"] == "com.kuhy.camera"


def test_private_dns_host_is_exported_for_pinning() -> None:
    """The domain rules live on this resolver, not in the VPN app.

    Measured on 2026-08-11: the old VPN app's blocklists can be switched off from
    inside that app in a few taps, and no device owner API prevents it. A
    pinned Private DNS host moves the rules somewhere the phone cannot edit.
    """
    payload = policy_to_dict(_policy())

    # Empty until the resolver is reachable from the phone: pinning an
    # unreachable host means no DNS at all, and Android refuses it anyway
    # (PRIVATE_DNS_SET_ERROR_HOST_NOT_SERVING).
    assert payload["private_dns_host"] == ""
    # Lockdown is off: the VPN is our own on-device DNS filter, and a crash of
    # it must leave the phone online (2026-12-20).
    assert payload["vpn_lockdown"] is False


def test_dns_block_lists_are_exported_sorted() -> None:
    """The on-device DNS filter reads these two lists from the asset."""
    payload = policy_to_dict(
        dataclasses.replace(
            _policy(),
            dns_blocked_domains=frozenset({"b.pl", "a.pl"}),
            dns_blocked_exact_hosts=frozenset({"www.x.com"}),
        ),
    )

    assert payload["dns_blocked_domains"] == ["a.pl", "b.pl"]
    assert payload["dns_blocked_exact_hosts"] == ["www.x.com"]


def test_uninstall_blocked_packages_are_exported_for_pinning() -> None:
    """kuhy's running workout app is pinned against `pm uninstall` (2026-11-08).

    The Device Owner calls setUninstallBlocked(admin, pkg, true) for each name
    on every pass: the backstop under the phone_deploy exit-46 guard, for raw
    adb that never goes through a script.
    """
    payload = policy_to_dict(_policy())

    assert payload["uninstall_blocked_packages"] == _ENFORCEMENT_APPS


# The enforcement apps (2026-11-22): a long-press "Pause app" on WakeAlarm
# silenced the ring twice. All eight are pinned the same three ways.
_ENFORCEMENT_APPS = [
    "com.kuhy.book_guard_app",
    "com.kuhy.daily_limits",
    "com.kuhy.diet_guard_app",
    "com.kuhy.habit_stack",
    "com.kuhy.home_guard",
    "com.kuhy.leetcode_guard",
    "com.kuhy.wake_alarm_sync",
    "com.kuhy.workout_app",
]


def test_enforcement_apps_are_user_control_disabled() -> None:
    """setUserControlDisabledPackages refuses Pause, Force stop and Clear storage.

    The app store is there too: Android then keeps its background updates going.
    """
    payload = policy_to_dict(_policy())

    assert payload["user_control_disabled_packages"] == ["com.kuhy.app_store", *_ENFORCEMENT_APPS]


def test_calls_and_alarms_can_come_up_over_a_held_screen() -> None:
    """A held LeetCode problem must never swallow a call or an alarm."""
    payload = policy_to_dict(_policy())

    assert payload["lock_task_packages"] == [
        "com.google.android.dialer",
        "com.kuhy.clock",
        "com.kuhy.leetcode_guard",
        "com.kuhy.phone",
        "com.kuhy.tutor",
        "com.kuhy.wake_alarm_sync",
    ]


def test_enforcement_apps_get_their_alarm_permissions_pinned() -> None:
    """Notifications cannot be switched off for an enforcement app."""
    payload = policy_to_dict(_policy())

    assert payload["permission_pinned_packages"] == _ENFORCEMENT_APPS



def test_digital_wellbeing_is_hidden_everywhere() -> None:
    """Wellbeing's launcher "Pause app" silenced the alarm twice (2026-11).

    kuhy does not use it; hidden in every state, so its pause, timers and
    focus mode are gone with it. Being a system app, it must also be sweepable.
    """
    exported = policy_to_dict(_policy())

    assert WELLBEING in exported["blockable_system_packages"]
    assert WELLBEING in exported["always_blocked_packages"]
