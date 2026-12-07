"""fingerprint — OS and service/version detection (nmap -O -sV)."""
from __future__ import annotations

from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


class Fingerprint(NetTool):
    spec = ToolSpec(
        id="fingerprint",
        name="Host Fingerprint",
        category=Category.MAPPING,
        danger=Danger.ACTIVE,
        summary="Identify a host's OS and the versions of services it runs.",
        doc="""
        Runs nmap service/version detection (-sV) and OS detection (-O) against a
        host to identify what software and operating system it runs. OS detection
        needs root (raw packets). Limit to specific ports to go faster. Use the
        versions it reports to drive vulnscan.
        """,
        requires=["nmap"],
        needs_root=True,  # OS detection (-O) needs raw sockets
        params=[
            Param("target", required=True, help="Host to fingerprint.",
                  placeholder="192.168.1.10"),
            Param("os_detect", ParamType.BOOL, default=True,
                  help="OS detection (-O). Needs root."),
            Param("version", ParamType.BOOL, default=True,
                  help="Service/version detection (-sV)."),
            Param("ports", default="", help="Limit to these ports (optional).",
                  placeholder="22,80,443"),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        target = p["target"]
        if not target:
            yield Event.error("target is required")
            return
        cmd = ["nmap"]
        if p["os_detect"]:
            cmd.append("-O")
        if p["version"]:
            cmd.append("-sV")
        if not p["os_detect"] and not p["version"]:
            yield Event.error("enable at least one of OS detection or version detection")
            return
        if p["ports"]:
            cmd += ["-p", p["ports"]]
        cmd.append(target)
        async for ev in run_subprocess(cmd, timeout=600):
            yield ev
