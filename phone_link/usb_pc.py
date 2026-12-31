"""The PC and the phone as usb_uplink.py sees them: the line, the cable, the site blocks, and what kuhy would notice."""

from __future__ import annotations

import datetime as dt
import filecmp
import random
import re
import socket
import subprocess
import time
from collections.abc import Callable
from pathlib import Path

SERIAL = "23181JEGR08034"
LINK = f"{SERIAL}:15555"  # The phone link, for messages; everything else goes over the cable.
APP = "com.kuhy.focus_owner"
LINE = "enp6s0"
ADDRESS, ROUTER = (
    "192.168.1.43",
    "192.168.1.1",
)  # This PC's fixed address, and the modem's that it expects.
NOTIFY = Path.home() / ".claude/scripts/phone_notify.sh"
HOSTS = Path("/etc/hosts")
LOCKED_HOSTS = Path("/usr/local/share/locked-hosts")
FEWEST_BLOCKED = 100_000
NOWHERE = {"0.0.0.0", "::", "127.0.0.1", "::1"}
TEST_LIMIT_S = 240
DEAD = "usb_uplink_test"
# As if the modem were gone, for this PC only: the other devices at home keep their internet and their DNS.
DEAD_RULES = f"""table inet {DEAD} {{
  chain out {{
    type filter hook output priority 10; policy accept;
    oifname "{LINE}" meta skuid != dnsmasq ip daddr 192.168.1.1 drop
    oifname "{LINE}" meta skuid != dnsmasq ip daddr != {{ 192.168.1.0/24, 224.0.0.0/4, 255.255.255.255 }} drop
  }}
}}"""


def run(*command: str, timeout: float = 20, feed: str | None = None) -> str | None:
    """Return what it printed, None if it failed."""
    try:
        done = subprocess.run(
            command,
            capture_output=True,
            text=True,
            timeout=timeout,
            check=False,
            input=feed,
        )
    except subprocess.TimeoutExpired:
        return None
    return done.stdout.strip() if done.returncode == 0 else None


def goes_nowhere(site: str) -> bool:
    """Whether this PC looks the site up as blocked, over IPv4 and IPv6."""
    try:
        return {str(found[4][0]) for found in socket.getaddrinfo(site, None)} <= NOWHERE
    except socket.gaierror:
        return True


def blocks_broken(
    hosts: Path = HOSTS,
    locked: Path = LOCKED_HOSTS,
    nowhere: Callable[[str], bool] = goes_nowhere,
) -> str:
    """Return "" while the block list is whole and used, else what is wrong with it."""
    if not filecmp.cmp(hosts, locked, shallow=False):
        return "the hosts file is not the locked one"
    sites = re.findall(
        r"^0\.0\.0\.0\s+(\S+)", hosts.read_text(errors="replace"), re.MULTILINE
    )
    if len(sites) < FEWEST_BLOCKED:
        return f"the hosts file blocks only {len(sites)} sites"
    opened = [
        site
        for site in ("reddit.com", "youtube.com", *random.sample(sites, 20))
        if not nowhere(site)
    ]
    return f"{opened[0]} is not blocked" if opened else ""


class Pc:
    """The real PC and phone."""

    def now(self) -> float:
        return time.clock_gettime(time.CLOCK_BOOTTIME)

    def today(self) -> dt.datetime:
        return dt.datetime.now().astimezone()

    def sleep(self, seconds: float) -> None:
        time.sleep(seconds)

    def nic(self) -> str:
        """Return the network card that the phone is while it shares over USB."""
        for card in Path("/sys/class/net").iterdir():
            if (card / "device/driver").resolve().name == "cdc_ncm":
                return card.name
        return ""

    def port(self) -> str:
        """Return the USB port that the phone is in, such as 1-2."""
        for serial in Path("/sys/bus/usb/devices").glob("*/serial"):
            if SERIAL in serial.read_text(errors="replace"):
                return serial.parent.name
        return ""

    def cable_in(self) -> bool:
        return bool(self.port())

    def online(self, nic: str) -> bool:
        """Whether the internet is there over this card, asked by address so that dead DNS does not matter."""
        asks = (
            [
                "curl",
                "-sm",
                "4",
                "--interface",
                nic,
                "-o",
                "/dev/null",
                f"https://{ip}/",
            ]
            for ip in ("1.1.1.1", "9.9.9.9")
        )
        return any(run(*ask) is not None for ask in asks)

    def blocks_broken(self) -> str:
        return blocks_broken()

    def other_dhcp(self) -> str:
        """Return the address of a modem that gives out addresses too, "" when there is none."""
        return (
            run("sudo", "-n", "python3", "-m", "phone_link.other_dhcp", LINE, ADDRESS)
            or ""
        )

    def shell(self, command: str) -> str | None:
        # By port: right after the phone changes its USB mode the phone link is there too, and then adb refuses SERIAL.
        port = self.port()
        return run("adb", "-s", f"usb:{port}" if port else SERIAL, "shell", command)

    def lease(self, *, on: bool) -> None:
        """Ask Focuser for USB, or give it back. standin.sh then switches the phone's USB mode and its Wi-Fi."""
        self.shell(
            f"am broadcast -n {APP}/.AdbReceiver -a {APP}.action.USB_LEASE --ez on {str(on).lower()}; "
            "sh /data/local/tmp/focus_standin.sh start"
        )

    def phone_online(self) -> bool:
        """Whether the phone itself has internet, so that only its USB network is at fault."""
        return self.shell("ping -c 1 -W 3 1.1.1.1 >/dev/null && echo yes") == "yes"

    def heal(self) -> None:
        """Set the phone's USB network up anew; detached, since that ends the adb shell."""
        self.shell(
            "setsid nohup sh /data/local/tmp/focus_standin.sh anew >/dev/null 2>&1 </dev/null &"
        )
        run("nmcli", "networking", "connectivity", "check")

    def kill_line(self) -> bool:
        """Shut this PC off from its own line. The timer comes first, so that nothing leaves it like that."""
        self.free_line()
        undo = ("nft", "delete", "table", "inet", DEAD)
        timer = run(
            "sudo",
            "-n",
            "systemd-run",
            f"--on-active={2 * TEST_LIMIT_S}",
            f"--unit={DEAD}",
            "--collect",
            *undo,
        )
        return (
            timer is not None
            and run("sudo", "-n", "nft", "-f", "-", feed=DEAD_RULES) is not None
        )

    def free_line(self) -> None:
        run("sudo", "-n", "nft", "delete", "table", "inet", DEAD)
        if DEAD not in (run("sudo", "-n", "nft", "list", "tables") or DEAD):
            # Else the timer of one try would end the next one.
            run("sudo", "-n", "systemctl", "stop", f"{DEAD}.timer")

    def looks(self) -> dict[str, Callable[[], object]]:
        """What kuhy would notice: what works, and what is blocked. The same over both links, or the test fails."""
        blocked = re.findall(
            r"^0\.0\.0\.0\s+(\S+)", HOSTS.read_text(errors="replace"), re.MULTILINE
        )
        sites = random.Random(1).sample(blocked, 300)

        def works(*command: str, timeout: float = 20) -> Callable[[], bool]:
            return lambda: run(*command, timeout=timeout) is not None

        def page(url: str, *more: str) -> Callable[[], bool]:
            return works("curl", "-sfLm", "15", "-o", "/dev/null", *more, url)

        web = (
            "github.com",
            "www.google.com",
            "en.wikipedia.org",
            "reddit.com",
            "youtube.com",
        )
        return {f"opens {site}": page(f"https://{site}") for site in web} | {
            "blocked sites that open": lambda: [
                site for site in sites if not goes_nowhere(site)
            ],
            "IPv6": page("https://ipv6.google.com", "-6"),
            "git": works("git", "ls-remote", "https://github.com/git/git", "HEAD"),
            "containers": works(
                "docker",
                "exec",
                "gitea-caddy",
                "wget",
                "-qT",
                "15",
                "-O",
                "/dev/null",
                "https://github.com",
            ),
            "a 25 MB download": works(
                "curl",
                "-sfm",
                "90",
                "-o",
                "/dev/null",
                "https://speed.cloudflare.com/__down?bytes=25000000",
                timeout=100,
            ),
        }

    def tell(self, title: str, text: str) -> bool:
        """Show it on the PC and the phone; return whether the phone has it."""
        run("notify-send", "-a", "Focuser", title, text)
        # With the cable in, the phone may be there only under its own serial.
        return any(
            run(
                "env",
                f"ADB_SERIAL={serial}",
                str(NOTIFY),
                "usb_uplink",
                title,
                text,
                APP,
                timeout=60,
            )
            is not None
            for serial in (SERIAL, LINK)
        )
