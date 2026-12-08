"""inventory — ARP-scan a subnet into an asset list: IP, MAC, vendor, hostname.

Builds on `discover` by enriching each live host with its MAC vendor (OUI) and
reverse-DNS hostname, so you get an inventory rather than just a list of IPs.

Needs root (ARP requests). Local segment only.
"""
from __future__ import annotations

import socket
import urllib.request
from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..devid import guess_device_type
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec
from ..view import stat, stats, table, view


class Inventory(NetTool):
    spec = ToolSpec(
        id="inventory",
        name="Asset Inventory",
        category=Category.DISCOVERY,
        danger=Danger.ACTIVE,
        summary="ARP-scan a subnet and list each host's IP, MAC, vendor, and hostname.",
        requires=["scapy"],
        needs_root=True,
        doc="""
        Sends ARP requests across a subnet and, for every host that answers, resolves
        the MAC's hardware vendor (OUI) and the reverse-DNS hostname, producing an
        asset inventory. Vendor names come from scapy's local manufacturer database
        when present; enable online_vendor to fall back to macvendors.com for any the
        local DB misses (an external request per unknown MAC).

        Works only on your local L2 segment and needs root. Use it after `discover`
        to put names and makes to the live hosts.
        """,
        params=[
            Param("cidr", required=True, help="Subnet to scan.", placeholder="192.168.1.0/24"),
            Param("timeout", ParamType.INT, default=3, help="ARP reply wait, seconds."),
            Param("online_vendor", ParamType.BOOL, default=False,
                  help="Look unknown vendors up via macvendors.com (external)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        cidr = p["cidr"]
        if not cidr:
            yield Event.error("cidr is required")
            return
        try:
            from scapy.all import ARP, Ether, srp, conf  # type: ignore
        except ImportError:
            yield Event.error("scapy not installed — pip install scapy")
            return

        yield Event.line(f"; ARP-scanning {cidr} …")
        try:
            ans, _ = await run_blocking(
                lambda: srp(Ether(dst="ff:ff:ff:ff:ff:ff") / ARP(pdst=cidr),
                            timeout=p["timeout"], verbose=0)
            )
        except PermissionError:
            yield Event.error("permission denied — ARP scan needs root (sudo)")
            return
        except Exception as exc:  # noqa: BLE001
            yield Event.error(f"{type(exc).__name__}: {exc}")
            return

        hosts = []
        yield Event.line(f"{'IP':<16} {'MAC':<18} {'VENDOR':<22} {'TYPE':<18} HOSTNAME")
        for _, rcv in ans:
            ip, mac = rcv.psrc, rcv.hwsrc
            vendor = _vendor_local(conf, mac) or ""
            if not vendor and p["online_vendor"]:
                vendor = await run_blocking(_vendor_online, mac)
            hostname = await run_blocking(_reverse_dns, ip)
            dtype = guess_device_type(vendor=vendor, hostname=hostname)
            yield Event.line(
                f"{ip:<16} {mac:<18} {(vendor or '?'):<22} {(dtype or '-'):<18} {hostname or ''}")
            hosts.append({"ip": ip, "mac": mac, "vendor": vendor,
                          "type": dtype, "hostname": hostname})

        rows = [[h["ip"], h["mac"] or "", h["vendor"] or "?", h["type"] or "-",
                 h["hostname"] or ""] for h in hosts]
        yield Event.result(
            {"hosts": hosts,
             "view": view(
                 stats(stat("Hosts", len(hosts))),
                 table(["IP", "MAC", "Vendor", "Type", "Hostname"], rows,
                       title="Assets", ip_col=0),
             )},
            text=f"{len(hosts)} host(s)")


def _vendor_local(conf, mac: str) -> str:
    try:
        db = getattr(conf, "manufdb", None)
        if db is None:
            return ""
        # scapy's manuf DB: _get_manuf returns the manufacturer name.
        return db._get_manuf(mac) or ""
    except Exception:
        return ""


def _vendor_online(mac: str) -> str:
    try:
        req = urllib.request.Request(f"https://api.macvendors.com/{mac}",
                                     headers={"User-Agent": "hi3-nettools"})
        with urllib.request.urlopen(req, timeout=6) as r:  # noqa: S310
            return r.read().decode().strip()
    except Exception:
        return ""


def _reverse_dns(ip: str) -> str:
    try:
        return socket.gethostbyaddr(ip)[0]
    except Exception:
        return ""
