"""netinfo — local network context: interfaces, gateway, DNS, routes, ARP.

Safe and unprivileged. Orients you on whatever network the host is attached to.
Optionally reports the public egress IP (an external lookup).
"""
from __future__ import annotations

import platform
import socket
import urllib.request
from typing import AsyncIterator

from ..base import NetTool, run_blocking, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec

_IS_WIN = platform.system() == "Windows"
_IS_MAC = platform.system() == "Darwin"


class NetInfo(NetTool):
    spec = ToolSpec(
        id="netinfo",
        name="Network Info",
        category=Category.DISCOVERY,
        danger=Danger.SAFE,
        summary="Show this host's interfaces, gateway, DNS, routes, and ARP table.",
        doc="""
        Gathers the local network context of the box nettools runs on: hostname,
        interface addresses, default gateway and routing table, configured DNS
        resolvers, and the current ARP neighbour table. Run it first on any new
        network to orient yourself before scanning.

        With public_ip set, it also fetches the public egress IP from an external
        service (api.ipify.org) — that reveals your public IP to that service, so
        turn it off on sensitive engagements.
        """,
        params=[
            Param("public_ip", ParamType.BOOL, default=True,
                  help="Also look up the public egress IP (external request)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)

        # Hostname / local IP (stdlib, no external traffic).
        host = socket.gethostname()
        yield Event.line(f"hostname: {host}")
        try:
            yield Event.line(f"fqdn:     {socket.getfqdn()}")
        except Exception:
            pass

        sections: list[tuple[str, list[str]]] = []
        if _IS_WIN:
            sections = [("interfaces / config", ["ipconfig", "/all"]),
                        ("routes", ["route", "print"]),
                        ("arp table", ["arp", "-a"])]
        elif _IS_MAC:
            sections = [("interfaces", ["ifconfig"]),
                        ("routes", ["netstat", "-rn"]),
                        ("dns", ["scutil", "--dns"]),
                        ("arp table", ["arp", "-an"])]
        else:  # linux
            sections = [("interfaces", ["ip", "-br", "addr"]),
                        ("routes", ["ip", "route"]),
                        ("arp table", ["ip", "neigh"])]

        for title, cmd in sections:
            yield Event.line("")
            yield Event.line(f"=== {title} ===")
            async for ev in run_subprocess(cmd, timeout=20):
                # Suppress the per-command "done" status; keep lines/errors.
                if ev.type.value == "status":
                    continue
                yield ev

        # DNS resolvers from resolv.conf on unix (scutil already covers macOS).
        if not _IS_WIN and not _IS_MAC:
            yield Event.line("")
            yield Event.line("=== dns (resolv.conf) ===")
            try:
                for line in open("/etc/resolv.conf"):
                    if line.startswith("nameserver"):
                        yield Event.line(line.strip())
            except OSError:
                yield Event.line("; /etc/resolv.conf unreadable")

        if p["public_ip"]:
            yield Event.line("")
            yield Event.line("=== public ip ===")
            try:
                ip = await run_blocking(_public_ip)
                yield Event.line(f"public ip: {ip}")
                yield Event.result({"hostname": host, "public_ip": ip})
            except Exception as exc:  # noqa: BLE001
                yield Event.line(f"; lookup failed: {exc}")


def _public_ip() -> str:
    req = urllib.request.Request("https://api.ipify.org",
                                 headers={"User-Agent": "hi3-nettools"})
    with urllib.request.urlopen(req, timeout=10) as r:  # noqa: S310 — fixed https host
        return r.read().decode().strip()
