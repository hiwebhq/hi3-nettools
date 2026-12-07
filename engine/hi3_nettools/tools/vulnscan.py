"""vulnscan — known-vulnerability checks via nmap's NSE `vuln` scripts."""
from __future__ import annotations

from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


class VulnScan(NetTool):
    spec = ToolSpec(
        id="vulnscan",
        name="Vulnerability Scan",
        category=Category.MAPPING,
        danger=Danger.ACTIVE,
        summary="Run nmap NSE 'vuln' scripts to flag known weaknesses on a host.",
        requires=["nmap"],
        params=[
            Param("target", required=True, help="Host to scan.",
                  placeholder="192.168.1.10"),
            Param("ports", default="", help="Limit to these ports (optional).",
                  placeholder="80,443"),
            Param("scripts", default="vuln",
                  help="NSE script or category to run.",
                  placeholder="vuln  (or e.g. http-vuln*, smb-vuln*)"),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        target = p["target"]
        if not target:
            yield Event.error("target is required")
            return
        cmd = ["nmap", "-sV", "--script", p["scripts"] or "vuln"]
        if p["ports"]:
            cmd += ["-p", p["ports"]]
        cmd.append(target)
        yield Event.line("; NSE vuln scripts can be slow — streaming as results arrive")
        async for ev in run_subprocess(cmd, timeout=1800):
            yield ev
