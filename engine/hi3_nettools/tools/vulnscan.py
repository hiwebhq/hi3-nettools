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
        doc="""
        Runs nmap's NSE scripts (default: the whole `vuln` category) to flag known
        vulnerabilities on a host's services. You can narrow `scripts` to a glob like
        http-vuln* or smb-vuln*. These checks can be slow and are active against the
        target — results stream in as each script finishes.
        """,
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
