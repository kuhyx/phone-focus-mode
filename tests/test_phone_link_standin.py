"""Focus mode's stand-in: the PC half (phone_link/standin.py) and the phone's script (standin.sh) in a fake phone."""

from __future__ import annotations

import asyncio
import hashlib
import os
import shutil
import subprocess
from pathlib import Path

import pytest

from phone_link.standin import ON_PHONE, SCRIPT, SPARE, START, stand_in

APP = "com.kuhy.focus_owner"
OURS = hashlib.md5(SCRIPT.read_bytes(), usedforsecurity=False).hexdigest()


class FakePhone:
    def __init__(self, script: str = "", *, app: bool = True) -> None:
        self.script, self.app = script, app
        self.calls: list[tuple[str, ...]] = []

    async def __call__(self, *args: str) -> str:
        assert args[:2] == ("-s", "phone")
        self.calls.append(args[2:])
        if args[2] == "push" and args[3] == str(SCRIPT):
            self.script = OURS
        if args[-1].endswith(START):
            return f"{self.script}  {ON_PHONE}\n" + ("" if self.app else "no app")
        return ""


def test_a_script_that_is_up_to_date_is_only_started(tmp_path):
    phone = FakePhone(OURS)
    assert asyncio.run(stand_in(phone, "phone", tmp_path))
    assert phone.calls == [("shell", START)]


def test_an_old_or_missing_script_is_replaced_in_one_move(tmp_path):
    phone = FakePhone("old")
    assert asyncio.run(stand_in(phone, "phone", tmp_path))
    assert phone.calls[1:] == [
        ("push", str(SCRIPT), f"{ON_PHONE}.new"),
        ("shell", f"mv {ON_PHONE}.new {ON_PHONE}; {START}"),
    ]


def test_a_phone_that_does_not_answer_is_a_miss(tmp_path):
    async def silent(*_args: str) -> str:
        return ""

    assert not asyncio.run(stand_in(silent, "phone", tmp_path))


def test_a_wiped_phone_gets_the_newest_app_from_the_store(tmp_path):
    for age, name in ((2, "a-2.apk"), (9, "z-1.apk")):
        (tmp_path / name).touch()
        os.utime(tmp_path / name, (1000 - age, 1000 - age))
    phone = FakePhone(OURS, app=False)
    asyncio.run(stand_in(phone, "phone", tmp_path))
    assert phone.calls[1:] == [
        ("push", str(tmp_path / "a-2.apk"), f"{SPARE}.new"),
        ("shell", f"mv {SPARE}.new {SPARE}"),
    ]


def test_an_empty_store_sends_nothing(tmp_path):
    phone = FakePhone(OURS, app=False)
    assert asyncio.run(stand_in(phone, "phone", tmp_path))
    assert phone.calls == [("shell", START)]


# What the script calls on a phone. Files in $PHONE are its state: `answer` is what the app says, `role` that it is owner,
# `refusals` how often Android still refuses the role after the last account is gone, `is_off` the apps switched off.
FAKES = {
    "dumpsys": """case "$1" in
activity) echo dump >>"$PHONE/dumps"
if [ -e "$PHONE/role" ]; then echo 'owner 1'; cat "$PHONE/tether" 2>/dev/null; elif [ -e "$PHONE/app" ]; then cat "$PHONE/answer"; fi ;;
account) echo "  Accounts: $(cat "$PHONE/accounts")" ;;
esac""",
    "pm": """case "$1" in
path) [ -e "$PHONE/app" ] && echo "package:$PHONE/app" ;;
uninstall) echo "uninstall $2" >>"$PHONE/calls"; sed -i "/remove $2/d" "$PHONE/answer"; echo Success ;;
install) touch "$PHONE/app"; echo Success ;;
list) [ ! -e "$PHONE/no_list" ] || exit 1; sed 's/^/package:/' "$PHONE/is_off" ;;
suspend|unsuspend) echo "$1 $4" >>"$PHONE/calls" ;;
disable-user) echo "off $4" >>"$PHONE/calls"; echo "$4" >>"$PHONE/is_off" ;;
enable) echo "on $4" >>"$PHONE/calls"; sed -i "/^$4\\$/d" "$PHONE/is_off" ;;
esac; true""",
    "dpm": """n=$(cat "$PHONE/refusals")
if [ "$(cat "$PHONE/accounts")" != 0 ]; then echo 'x.Exception: no'
elif [ "$n" -gt 0 ]; then echo $((n - 1)) >"$PHONE/refusals"; echo 'x.Exception: no'
else touch "$PHONE/role"; echo Success; fi""",
    "sleep": """echo "$1" >>"$PHONE/turns"; n=$(wc -l <"$PHONE/turns")
[ ! -e "$PHONE/at$n" ] || . "$PHONE/at$n"
[ "$n" -lt 9 ] || kill -9 $PPID""",
    # An app from before the action STATE, or one whose service is down, answers without data.
    "am": """case "$*" in *action.STATE) ;; *) exit ;; esac
echo 'Broadcasting: Intent { act=com.kuhy.focus_owner.action.STATE }'
[ -e "$PHONE/state" ] || { echo 'Broadcast completed: result=0'; exit; }
echo 'Broadcast completed: result=0, data="'
if [ -e "$PHONE/role" ]; then echo 'owner 1'; else sed 's/^ *//' "$PHONE/answer"; fi
echo '"' """,
    "appops": "",
    "settings": """cat "$PHONE/wifi_on" """,
    "svc": """if [ "$1" = wifi ]; then echo "wifi $2" >>"$PHONE/calls"; [ "$2" = disable ]; echo $? >"$PHONE/wifi_on"; exit 0; fi
[ "$2" = setFunctions ] || exec cat "$PHONE/usb"
echo "$3" >"$PHONE/usb"; echo "usb $3" >>"$PHONE/calls" """,
    "cmd": """case "$1" in wifi|bluetooth_manager) echo "$1 $2" >>"$PHONE/calls" ;; esac
[ "$1" != notification ] || { shift $(($# - 1)); echo "$1" >>"$PHONE/told"; }""",
    "cksum": "echo same",
}


@pytest.fixture
def phone(tmp_path: Path) -> Path:
    tools = tmp_path / "bin"
    tools.mkdir()
    for name, body in FAKES.items():
        (tools / name).write_text(f"#!/bin/sh\n{body}\n")
        (tools / name).chmod(0o755)
    (tmp_path / "app").write_text("the app")
    (tmp_path / "accounts").write_text("7")
    (tmp_path / "refusals").write_text("0")
    (tmp_path / "is_off").touch()
    (tmp_path / "usb").write_text("mtp")
    (tmp_path / "wifi_on").write_text("0")
    (tmp_path / "answer").write_text("  owner 0\n  list 1\n  hide com.a\n  hide com.b\n  end\n")
    return tmp_path


def run(phone: Path, what: str = "run", **more: str) -> list[str]:
    """Run the loop until the role is back or nine turns are over; what it did to apps, in order."""
    shell = shutil.which("mksh") or shutil.which("bash") or "sh"
    env = {"PATH": f"{phone}/bin:{os.environ['PATH']}", "PHONE": str(phone), "STANDIN_DIR": str(phone / "dir"), **more}
    subprocess.run([shell, str(SCRIPT), what], env=env, timeout=30, check=False)
    calls = phone / "calls"
    return calls.read_text().splitlines() if calls.exists() else []


def held(phone: Path) -> list[str]:
    path = phone / "dir/held"
    return path.read_text().split() if path.exists() else []


BLOCKED = ["suspend com.a", "off com.a", "suspend com.b", "off com.b"]


def test_without_the_role_the_apps_are_blocked_and_leave_the_launcher(phone):
    assert run(phone) == BLOCKED
    assert held(phone) == ["com.a", "com.b"]


def test_the_app_is_asked_without_a_dump_as_that_wakes_all_frozen_apps(phone):
    (phone / "state").touch()
    (phone / "at2").write_text(r"""printf 'owner 0\nlist 1\nhide com.b\nend\n' >"$PHONE/answer" """)
    assert run(phone) == [*BLOCKED, "unsuspend com.a", "on com.a"]
    assert not (phone / "dumps").exists()


def test_an_app_that_does_not_know_the_question_is_dumped(phone):
    assert run(phone) == BLOCKED
    assert (phone / "dumps").exists()


def test_an_app_that_the_pass_allows_again_is_freed(phone):
    (phone / "at2").write_text(r"""printf 'owner 0\nlist 1\nhide com.b\nend\n' >"$PHONE/answer" """)
    assert run(phone) == [*BLOCKED, "unsuspend com.a", "on com.a"]
    assert held(phone) == ["com.b"]
    assert (phone / "dir/off").read_text().split() == ["com.b"]


def test_an_app_that_he_switched_off_himself_stays_off_when_it_is_freed(phone):
    (phone / "is_off").write_text("com.a\n")
    (phone / "at2").write_text(r"""printf 'owner 0\nlist 1\nhide com.b\nend\n' >"$PHONE/answer" """)
    assert run(phone) == ["suspend com.a", "suspend com.b", "off com.b", "unsuspend com.a"]
    assert (phone / "is_off").read_text().split() == ["com.a", "com.b"]


def test_what_a_script_before_this_one_only_suspended_is_switched_off_too(phone):
    (phone / "dir").mkdir()
    (phone / "dir/held").write_text("com.a\ncom.b\n")
    assert run(phone) == BLOCKED


def test_without_the_list_of_apps_that_are_off_it_only_suspends(phone):
    (phone / "no_list").touch()
    assert run(phone) == ["suspend com.a", "suspend com.b"]


@pytest.mark.parametrize("answer", ["owner 0\\nlist 0\\nend\\n", "owner 0\\nlist 1\\nhide com.b\\n", ""])
def test_an_answer_without_a_list_or_cut_off_frees_nothing(phone, answer):
    (phone / "at2").write_text(f"""printf '{answer}' >"$PHONE/answer" """)
    assert run(phone) == BLOCKED
    assert held(phone) == ["com.a", "com.b"]


def test_once_the_last_account_is_gone_the_app_takes_over(phone):
    (phone / "at2").write_text("""echo 0 >"$PHONE/accounts" """)
    assert run(phone) == [*BLOCKED, "unsuspend com.a", "on com.a", "unsuspend com.b", "on com.b"]
    assert (phone / "is_off").read_text() == ""
    assert (phone / "role").exists()
    assert held(phone) == []


def test_it_asks_again_soon_while_android_has_not_noticed_that_the_last_account_is_gone(phone):
    (phone / "at2").write_text("""echo 0 >"$PHONE/accounts"; echo 1 >"$PHONE/refusals" """)
    run(phone)
    assert (phone / "role").exists()
    assert held(phone) == []


def test_he_is_told_when_to_wait_and_when_to_add_his_accounts_again(phone):
    (phone / "at2").write_text("""echo 0 >"$PHONE/accounts"; echo 9 >"$PHONE/refusals" """)
    (phone / "at3").write_text("""echo 1 >"$PHONE/accounts" """)
    (phone / "at4").write_text("""echo 0 >"$PHONE/accounts"; echo 0 >"$PHONE/refusals" """)
    run(phone)
    told = (phone / "told").read_text().splitlines()
    assert [line.split()[0] for line in told] == ["No", "Too", "No", "The"]


def test_nobody_is_told_anything_while_the_accounts_stay(phone):
    run(phone)
    assert not (phone / "told").exists()


def test_a_role_that_stays_refused_does_not_keep_the_phone_busy(phone):
    (phone / "accounts").write_text("0")
    (phone / "refusals").write_text("99")
    run(phone, STANDIN_SOON_TURNS="4")
    assert (phone / "turns").read_text().split() == ["2"] * 4 + ["20"] * 5
    assert (phone / "dir/log").read_text().count("role, 0 accounts") == 1


@pytest.mark.parametrize("listed", ["0", "1"])
def test_a_banned_app_is_uninstalled_once_even_before_the_first_pass(phone, listed):
    (phone / "answer").write_text(f"owner 0\nlist {listed}\nremove com.food\nend\n")
    assert run(phone) == ["uninstall com.food"]
    assert "uninstall com.food: Success" in (phone / "dir/log").read_text()


def test_it_frees_nothing_that_it_did_not_block_itself(phone):
    (phone / "role").touch()
    assert run(phone) == []


def test_a_removed_app_comes_back(phone):
    (phone / "at2").write_text("""rm "$PHONE/app" """)
    run(phone)
    assert (phone / "app").exists()
    assert "app gone: Success" in (phone / "dir/log").read_text()


USB_ON = "owner 0\\nlist 1\\nusb 1\\nend\\n"


@pytest.mark.parametrize("after", ["owner 0\\nlist 1\\nusb 0\\nend\\n", "owner 0\\nlist 1\\nusb 1\\n", ""])
def test_usb_tethering_runs_only_while_the_app_says_so(phone, after):
    (phone / "answer").write_text("owner 0\nlist 1\nusb 0\nend\n")
    (phone / "at2").write_text(f"""printf '{USB_ON}' >"$PHONE/answer" """)
    (phone / "at4").write_text(f"""printf '{after}' >"$PHONE/answer" """)
    assert run(phone) == ["usb ncm", "usb mtp"]


def test_the_pc_gets_the_mobile_internet_not_the_wifi_of_its_own_dead_line(phone):
    (phone / "wifi_on").write_text("1")
    (phone / "answer").write_text("owner 0\nlist 1\nusb 1\nend\n")
    # Switched on by hand meanwhile: that is his choice, so it stays.
    (phone / "at2").write_text("""echo 1 >"$PHONE/wifi_on" """)
    (phone / "at4").write_text("""printf 'owner 0\\nlist 1\\nusb 0\\nend\\n' >"$PHONE/answer" """)
    assert run(phone) == ["wifi disable", "usb ncm", "usb mtp", "wifi enable"]


@pytest.mark.parametrize(
    ("holds", "calls"),
    [(("usb", "wifi"), ["wifi disable", "usb mtp", "usb ncm"]), (("usb",), ["usb mtp", "usb ncm"]), ((), ["usb mtp"])],
)
def test_usb_is_set_up_anew_only_when_the_app_allowed_it(phone, holds, calls):
    (phone / "dir").mkdir()
    for name in holds:
        (phone / "dir" / name).touch()
    assert run(phone, "anew") == calls


def test_usb_tethering_comes_back_after_the_cable_was_out(phone):
    (phone / "answer").write_text("owner 0\nlist 1\nusb 1\nend\n")
    (phone / "at3").write_text("""echo mtp >"$PHONE/usb" """)
    assert run(phone) == ["usb ncm", "usb ncm"]


def test_with_the_role_it_stays_only_for_an_open_usb_window(phone):
    (phone / "role").touch()
    (phone / "tether").write_text("list 1\nusb 1\nend\n")
    (phone / "at3").write_text("""printf 'list 1\\nusb 0\\nend\\n' >"$PHONE/tether" """)
    assert run(phone) == ["usb ncm", "usb mtp"]
    assert len((phone / "turns").read_text().split()) == 3


def test_a_hotspot_from_before_he_came_home_is_ended(phone):
    (phone / "answer").write_text("owner 0\nlist 1\nusb 0\ncut wifi\ncut bluetooth\nend\n")
    assert run(phone)[:3] == ["wifi stop-softap", "bluetooth_manager disable", "bluetooth_manager enable"]
