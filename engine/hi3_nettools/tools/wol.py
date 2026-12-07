"""wol — wake a host with a Wake-on-LAN magic packet (UDP broadcast)."""
from __future__ import annotations

import re
import socket
from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


def _normalize_mac(mac: str) -> bytes:
    hexonly = re.sub(r"[^0-9a-fA-F]", "", mac)
    if len(hexonly) != 12:
        raise ValueError(f"MAC must be 12 hex digits, got {len(hexonly)}")
    return bytes.fromhex(hexonly)


def _send(mac: str, broadcast: str, port: int, count: int) -> dict:
    mac_bytes = _normalize_mac(mac)
    packet = b"\xff" * 6 + mac_bytes * 16   # magic packet: FF*6 then MAC*16
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        for _ in range(count):
            sock.sendto(packet, (broadcast, port))
    return {"mac": ":".join(f"{b:02x}" for b in mac_bytes),
            "broadcast": broadcast, "port": port, "sent": count,
            "packet_len": len(packet)}


class Wol(NetTool):
    spec = ToolSpec(
        id="wol",
        name="Wake-on-LAN",
        category=Category.DISCOVERY,
        danger=Danger.ACTIVE,
        summary="Send a Wake-on-LAN magic packet to power on a host by MAC.",
        doc="""
        Builds a Wake-on-LAN magic packet (six 0xFF bytes followed by the target MAC
        repeated sixteen times) and broadcasts it over UDP. Use it to power on a
        machine that supports WoL and is wired to the same broadcast domain. The MAC
        accepts any separator (colon, dash, or none). To reach another subnet, set
        'broadcast' to that subnet's directed broadcast address.
        """,
        requires=[],
        params=[
            Param("mac", required=True, help="Target MAC address.",
                  placeholder="AA:BB:CC:DD:EE:FF"),
            Param("broadcast", default="255.255.255.255",
                  help="Broadcast address to send to.", placeholder="255.255.255.255"),
            Param("port", ParamType.INT, default=9, help="UDP port (commonly 7 or 9)."),
            Param("count", ParamType.INT, default=3, help="How many packets to send."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        if not p["mac"]:
            yield Event.error("mac is required")
            return
        try:
            r = await run_blocking(_send, p["mac"], p["broadcast"], int(p["port"]), int(p["count"]))
        except Exception as exc:
            yield Event.error(f"{type(exc).__name__}: {exc}")
            return
        yield Event.line(f"magic packet -> {r['mac']} via {r['broadcast']}:{r['port']}")
        yield Event.line(f"sent {r['sent']} packet(s), {r['packet_len']} bytes each")
        yield Event.result(r, text=f"woke {r['mac']}")
