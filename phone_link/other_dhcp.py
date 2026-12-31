"""Finds another DHCP server on the home network, such as a new modem's: this PC is the one that gives out addresses.

With two of them, a device can get the modem as its DNS and open the blocked sites. usb_uplink.py runs this as root (the
firewall drops the answers, so it reads them off the card) and tells kuhy. It prints the server's address, or nothing.
"""

from __future__ import annotations

import os
import socket
import struct
import sys
import time

COOKIE = b"\x63\x82\x53\x63"
WAIT_S = 6


def question(xid: bytes) -> bytes:
    """Return a DHCPDISCOVER of a made-up card, answered by broadcast."""
    mac = b"\x02" + os.urandom(5)
    head = struct.pack("!4B4sHH16x16s192x", 1, 1, 6, 0, xid, 0, 0x8000, mac)
    return head + COOKIE + b"\x35\x01\x01\xff"


def packed(data: bytes) -> bytes:
    """Return the IP packet that carries it from 0.0.0.0: a modem with other addresses drops one from this PC's."""
    udp = struct.pack("!4H", 68, 67, 8 + len(data), 0) + data
    ip = struct.pack(
        "!BBHHHBBH4x4s", 0x45, 0, 20 + len(udp), 0, 0, 64, 17, 0, b"\xff" * 4
    )
    total = sum(struct.unpack("!10H", ip))
    total = (total & 0xFFFF) + (total >> 16)
    return (
        ip[:10] + struct.pack("!H", ~(total + (total >> 16)) & 0xFFFF) + ip[12:] + udp
    )


def server(packet: bytes, xid: bytes) -> str:
    """Return who offers an address in this IP packet, "" when it is no answer to `xid`."""
    udp = packet[(packet[0] & 15) * 4 :] if packet else b""
    data = udp[8:]
    if (
        packet[9:10] != b"\x11"
        or udp[2:4] != b"\x00\x44"
        or data[4:8] != xid
        or data[236:240] != COOKIE
    ):
        return ""
    at = 240
    while at + 1 < len(data) and data[at] != 255:
        if data[at] == 0:
            at += 1
            continue
        if data[at] == 54:
            return socket.inet_ntoa(data[at + 2 : at + 6])
        at += 2 + data[at + 1]
    return ""


def find(nic: str, own: str) -> str:
    xid = os.urandom(4)
    with socket.socket(
        socket.AF_PACKET, socket.SOCK_DGRAM, socket.htons(0x0800)
    ) as card:
        card.bind((nic, 0x0800))
        card.sendto(packed(question(xid)), (nic, 0x0800, 0, 0, b"\xff" * 6))
        end = time.monotonic() + WAIT_S
        while (left := end - time.monotonic()) > 0:
            card.settimeout(left)
            try:
                found = server(card.recv(2048), xid)
            except TimeoutError:
                break
            if found and found != own:
                return found
    return ""


if __name__ == "__main__":
    print(find(*sys.argv[1:3]))
