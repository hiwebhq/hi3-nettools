"""inetcheck — internet reachability, public IP, ISP/ASN, and latency.

Answers "am I online, as whom, and how good is the link?" It fetches your public
IP and ISP from a public lookup (ipinfo.io) and times TCP connects to well-known
anycast resolvers. Only the lookup request leaves the network; no identifying
data is sent.
"""
from __future__ import annotations

import json
import socket
import time
import urllib.request
from typing import AsyncIterator

from ..base import NetTool, run_blocking
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec
from ..view import card, field, stat, stats, table, view

# (label, host, port) targets for a quick reachability + latency read.
_TARGETS = [
    ("Cloudflare 1.1.1.1", "1.1.1.1", 443),
    ("Google 8.8.8.8", "8.8.8.8", 443),
    ("Quad9 9.9.9.9", "9.9.9.9", 443),
]


def _tcp_ms(host: str, port: int, timeout: float) -> float | None:
    t0 = time.perf_counter()
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return (time.perf_counter() - t0) * 1000
    except OSError:
        return None


def _public_info() -> dict:
    req = urllib.request.Request("https://ipinfo.io/json")
    with urllib.request.urlopen(req, timeout=10) as r:
        return json.loads(r.read().decode("utf-8", "replace"))


class InetCheck(NetTool):
    spec = ToolSpec(
        id="inetcheck",
        name="Internet Check",
        category=Category.DIAGNOSTICS,
        danger=Danger.SAFE,
        summary="Check connectivity, public IP, ISP/ASN, and latency to major resolvers.",
        doc="""
        A quick read on your internet uplink: whether you can reach the internet,
        your public IP and the ISP/ASN it belongs to, and the round-trip latency
        to Cloudflare, Google, and Quad9. Useful for spotting an outage, a captive
        portal, or a slow uplink, and for noting which ISP a site is on. The public
        IP and ISP come from ipinfo.io; the latency is a direct TCP connect time.
        """,
        params=[
            Param("timeout", ParamType.INT, default=5,
                  help="Per-target connect timeout in seconds."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        timeout = max(1, int(p["timeout"]))

        reachable = 0
        latencies: dict[str, float] = {}
        yield Event.line("=== latency / reachability ===")
        for label, host, port in _TARGETS:
            ms = await run_blocking(_tcp_ms, host, port, float(timeout))
            if ms is None:
                yield Event.line(f"  {label}: unreachable")
            else:
                reachable += 1
                latencies[host] = round(ms, 1)
                yield Event.line(f"  {label}: {ms:.0f} ms")

        online = reachable > 0
        yield Event.line("")
        yield Event.line(f"internet: {'reachable' if online else 'NOT reachable'} "
                         f"({reachable}/{len(_TARGETS)} targets)")

        info = {}
        if online:
            yield Event.line("")
            yield Event.line("=== public identity ===")
            try:
                info = await run_blocking(_public_info)
                ip = info.get("ip", "?")
                org = info.get("org", "?")
                loc = ", ".join(x for x in (info.get("city"), info.get("region"),
                                            info.get("country")) if x)
                yield Event.line(f"  public IP: {ip}")
                yield Event.line(f"  ISP/ASN : {org}")
                if loc:
                    yield Event.line(f"  location : {loc}")
            except Exception as e:  # noqa: BLE001
                yield Event.line(f"  public lookup failed: {e}")

        lat_rows = []
        for label, host, _ in _TARGETS:
            ms = latencies.get(host)
            lat_rows.append([label, f"{ms:.0f} ms" if ms is not None else "unreachable"])
        blocks = [stats(
            stat("Internet", "online" if online else "offline", "good" if online else "bad"),
            stat("Reachable", f"{reachable}/{len(_TARGETS)}",
                 "good" if reachable == len(_TARGETS) else ("warn" if online else "bad")),
        )]
        id_fields = []
        if info.get("ip"):
            id_fields.append(field("Public IP", info.get("ip")))
        if info.get("org"):
            id_fields.append(field("ISP / ASN", info.get("org")))
        loc = ", ".join(x for x in (info.get("city"), info.get("region"),
                                    info.get("country")) if x)
        if loc:
            id_fields.append(field("Location", loc))
        if id_fields:
            blocks.append(card("Uplink", id_fields))
        blocks.append(table(["Target", "Latency"], lat_rows, title="Resolver latency"))
        yield Event.result(
            {"online": online, "reachable": reachable, "latency_ms": latencies,
             "public_ip": info.get("ip"), "isp": info.get("org"), "view": view(*blocks)},
            text="online" if online else "offline",
        )
        yield Event.status("done")
