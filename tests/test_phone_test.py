"""The PC's half of the test channel without adb (phone_link/phone_test.py), against a stand-in phone."""

from __future__ import annotations

import base64
import os
import socket
import subprocess
import threading

import pytest

from phone_link import phone_test
from phone_link.phone_test import main, sign


@pytest.fixture(scope="module")
def key(tmp_path_factory):
    path = tmp_path_factory.mktemp("adb") / "adbkey"
    subprocess.run(["openssl", "genrsa", "-out", path, "2048"], check=True, capture_output=True)
    return path


@pytest.fixture
def phone(key, monkeypatch):
    """Answers like PhoneTest.kt; the orders it got."""
    monkeypatch.setattr(phone_test.Phone.__init__, "__defaults__", (0, key))
    orders: list[str] = []
    door = socket.create_server(("127.0.0.1", 0))
    monkeypatch.setenv("PHONE_TEST_PORT", str(door.getsockname()[1]))
    monkeypatch.setenv("PHONE_TEST_ON_HIS_SCREEN", "1")

    def serve() -> None:
        pc, _ = door.accept()
        with pc, pc.makefile("rb") as lines:
            pc.sendall(b"phone-test abc\n")
            if lines.readline().decode().strip() != sign("abc", key):
                return
            for line in lines:
                orders.append(line.decode().rstrip("\n"))
                no = orders[-1].startswith("dump")
                answer = b"not granted" if no else b"\xff\xd8 a\npicture"
                pc.sendall(b"%s %d\n%s" % (b"no" if no else b"ok", len(answer), answer))

    threading.Thread(target=serve, daemon=True).start()
    yield orders
    door.close()


def test_signs_what_the_phone_checks(key, tmp_path):
    (tmp_path / "text").write_bytes(b"phone-test v1\nabc")  # The same text is in PhoneTestProtocolTest.kt.
    (tmp_path / "sign").write_bytes(base64.b64decode(sign("abc", key)))
    subprocess.run(["openssl", "rsa", "-in", key, "-pubout", "-out", tmp_path / "pub"], check=True, capture_output=True)
    check = ["openssl", "dgst", "-sha256", "-verify", tmp_path / "pub", "-signature", tmp_path / "sign"]
    subprocess.run([*check, tmp_path / "text"], check=True, capture_output=True)


def test_runs_the_orders_and_stops_at_the_first_no(phone, tmp_path, capsys):
    shot = tmp_path / "a.jpg"
    app = "com.kuhy.phone"
    assert main([f"launch {app}", "wait 0", f"hidden {app} shot {shot}", f"dump exits {app}", f"info {app}"]) == 1
    assert phone == [f"launch {app}", f"hidden {app} shot", f"dump exits {app}"]
    assert shot.read_bytes() == b"\xff\xd8 a\npicture"
    assert "phone_test: dump exits com.kuhy.phone: not granted" in capsys.readouterr().err


@pytest.mark.parametrize("order", ["tap 1 2", "swipe 1 2 3 4", "type a", "key home", "shot a.jpg", "tree"])
def test_never_reads_or_taps_his_screen(phone, capsys, order):
    assert main(["info com.kuhy.phone", order]) == 2  # Also with his yes, which the fixture gives.
    assert phone == []
    assert "no such order" in capsys.readouterr().err


def test_leaves_his_screen_alone(phone, monkeypatch, capsys):
    monkeypatch.delenv("PHONE_TEST_ON_HIS_SCREEN")
    assert main(["info com.kuhy.phone", "launch com.kuhy.phone"]) == 1
    assert phone == []  # Not even the orders before it: half a test helps nobody.
    assert "his own screen" in capsys.readouterr().err


def test_the_hidden_screen_needs_no_yes(phone, monkeypatch, tmp_path):
    monkeypatch.delenv("PHONE_TEST_ON_HIS_SCREEN")
    shot = tmp_path / "a shot b.jpg"
    app = "hidden com.kuhy.phone"
    assert main([f"{app} start", f"{app} shot {shot}", f"{app} type a shot b", f"{app} stop"]) == 0
    assert phone == [f"{app} start", f"{app} shot", f"{app} type a shot b", f"{app} stop"]
    assert shot.read_bytes() == b"\xff\xd8 a\npicture"


def test_says_so_when_the_phone_does_not_take_the_key(phone, monkeypatch, capsys):
    monkeypatch.setattr(phone_test, "sign", lambda *_: "AAAA")
    assert main(["info com.kuhy.phone"]) == 1
    assert "does not take this PC's adb key" in capsys.readouterr().err


def test_mobile_data_has_a_port_of_its_own(phone, monkeypatch):
    door = int(os.environ["PHONE_TEST_PORT"])
    monkeypatch.delenv("PHONE_TEST_PORT")
    monkeypatch.setattr(phone_test, "TEST_PORT", 1)
    monkeypatch.setattr(phone_test, "MOBILE_TEST_PORT", door)
    assert main(["info com.kuhy.phone"]) == 1
    assert main(["--mobile", "info com.kuhy.phone"]) == 0
    assert phone == ["info com.kuhy.phone"]


def test_says_so_when_the_phone_is_not_there(monkeypatch, capsys):
    with socket.create_server(("127.0.0.1", 0)) as door:
        monkeypatch.setenv("PHONE_TEST_PORT", str(door.getsockname()[1]))
        # The relay takes the call, then hangs up.
        threading.Thread(target=lambda: door.accept()[0].close(), daemon=True).start()
        assert main(["info com.kuhy.phone"]) == 1
    assert "off the link" in capsys.readouterr().err
    assert main(["info com.kuhy.phone"]) == 1
    assert "phone-link.service does not listen" in capsys.readouterr().err
