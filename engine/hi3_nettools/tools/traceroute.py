"""traceroute — hop-by-hop path to a host (traceroute / tracert)."""
from __future__ import annotations

import platform
import re
from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, EventType, Param, ParamType, ToolSpec
from ..view import stat, stats, table, view

_HOP_RE = re.compile(r"^\s*(\d+)\s+(.*)$")
_IP_RE = re.compile(r"(\d{1,3}(?:\.\d{1,3}){3})")
_RTT_RE = re.compile(r"([\d.]+)\s*ms")
_HOST_RE = re.compile(r"([A-Za-z0-9._-]+)\s+\(\d")


class Traceroute(NetTool):
    spec = ToolSpec(
        id="traceroute",
        name="Traceroute",
        category=Category.DISCOVERY,
        danger=Danger.SAFE,
        summary="Trace the network path and latency to each hop toward a host.",
        doc="""
        Shows each router (hop) between you and the target and the latency to it,
        by sending packets with increasing TTL. Useful for locating where a path
        breaks or slows, and for mapping the route to a target's network.
        """,
        requires=["traceroute"],
        params=[
            Param("target", required=True, help="Hostname or IP to trace.",
                  placeholder="example.com"),
            Param("max_hops", ParamType.INT, default=30, help="Maximum TTL / hop count."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        target = p["target"]
        if not target:
            yield Event.error("target is required")
            return
        hops = str(p["max_hops"])
        if platform.system() == "Windows":
            cmd = ["tracert", "-h", hops, target]
        else:
            cmd = ["traceroute", "-m", hops, target]
        rows: list[list[str]] = []
        async for ev in run_subprocess(cmd, timeout=120):
            yield ev
            if ev.type is EventType.LINE:
                m = _HOP_RE.match(ev.text)
                if not m:
                    continue
                hop_no, rest = m.group(1), m.group(2)
                ip_m = _IP_RE.search(rest)
                ip = ip_m.group(1) if ip_m else "*"
                host_m = _HOST_RE.search(rest)
                host = host_m.group(1) if host_m else ""
                rtt_m = _RTT_RE.search(rest)
                rtt = f"{rtt_m.group(1)} ms" if rtt_m else ""
                rows.append([hop_no, ip, host or rtt])
        if rows:
            yield Event.result(
                {"hops": rows,
                 "view": view(
                     stats(stat("Hops", len(rows))),
                     table(["Hop", "IP", "Host"], rows, title=f"Path to {target}", ip_col=1),
                 )},
                text=f"{len(rows)} hop(s)")
