"""ping — reachability and round-trip time, by wrapping the system `ping`."""
from __future__ import annotations

import platform
from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


class Ping(NetTool):
    spec = ToolSpec(
        id="ping",
        name="Ping",
        category=Category.DISCOVERY,
        danger=Danger.SAFE,
        summary="Check host reachability and measure round-trip time.",
        doc="""
        Sends ICMP echo requests to a host and reports each reply and its
        round-trip time, then a loss/latency summary. It is safe and needs no privileges.
        Use it first to confirm a target is up before scanning it.
        """,
        requires=["ping"],
        params=[
            Param("target", required=True, help="Hostname or IP to ping.",
                  placeholder="1.1.1.1"),
            Param("count", ParamType.INT, default=4, help="Number of echo requests."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        target = p["target"]
        if not target:
            yield Event.error("target is required")
            return
        count = str(p["count"])
        flag = "-n" if platform.system() == "Windows" else "-c"
        async for ev in run_subprocess(["ping", flag, count, target], timeout=60):
            yield ev
