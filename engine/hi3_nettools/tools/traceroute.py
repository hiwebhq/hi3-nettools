"""traceroute — hop-by-hop path to a host (traceroute / tracert)."""
from __future__ import annotations

import platform
from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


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
        async for ev in run_subprocess(cmd, timeout=120):
            yield ev
