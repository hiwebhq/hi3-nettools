"""portscan — TCP/UDP port scan of a host or range (nmap)."""
from __future__ import annotations

from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


class PortScan(NetTool):
    spec = ToolSpec(
        id="portscan",
        name="Port Scan",
        category=Category.DISCOVERY,
        danger=Danger.ACTIVE,
        summary="Scan a host for open TCP (or UDP) ports.",
        doc="""
        Scans a host (or range) for open ports with nmap. `ports` accepts a range
        (1-1024), a list (22,80,443), or 'top' for nmap's common ports; `fast` (-F)
        trims to the most common. UDP scans need root and are slow. This tells you
        what's listening — follow with fingerprint for versions.
        """,
        requires=["nmap"],
        params=[
            Param("target", required=True, help="Host or range to scan.",
                  placeholder="192.168.1.10"),
            Param("ports", default="1-1024",
                  help="Port list/range, or 'top' for nmap's top ports.",
                  placeholder="1-1024, 80,443, or top"),
            Param("proto", ParamType.CHOICE, default="tcp", choices=["tcp", "udp"],
                  help="Transport protocol. UDP scans need root and are slow."),
            Param("fast", ParamType.BOOL, default=False,
                  help="Fast mode: scan fewer ports (-F)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        target = p["target"]
        if not target:
            yield Event.error("target is required")
            return
        cmd = ["nmap"]
        cmd.append("-sU" if p["proto"] == "udp" else "-sT")
        if p["fast"]:
            cmd.append("-F")
        elif p["ports"] and p["ports"].lower() != "top":
            cmd += ["-p", p["ports"]]
        cmd.append(target)
        async for ev in run_subprocess(cmd, timeout=600):
            yield ev
