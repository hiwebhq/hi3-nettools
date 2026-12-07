"""discover — map a subnet and list live hosts (nmap ping sweep)."""
from __future__ import annotations

from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec


class Discover(NetTool):
    spec = ToolSpec(
        id="discover",
        name="Network Discovery",
        category=Category.DISCOVERY,
        danger=Danger.ACTIVE,
        summary="Sweep a subnet for live hosts and build a map of what's up.",
        doc="""
        Ping-sweeps a subnet (nmap -sn) to list which hosts are up, without scanning
        ports. On the local link, ARP mode (-PR) is faster and more reliable but
        needs root. Start an engagement here, then portscan/fingerprint the hosts
        it finds.
        """,
        requires=["nmap"],
        params=[
            Param("cidr", required=True, help="Subnet in CIDR, or a host range.",
                  placeholder="192.168.1.0/24"),
            Param("arp", ParamType.BOOL, default=True,
                  help="Use ARP on the local link (faster, needs root)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        cidr = p["cidr"]
        if not cidr:
            yield Event.error("cidr is required")
            return
        # -sn: host discovery only (no port scan). -PR: ARP ping on local net.
        cmd = ["nmap", "-sn"]
        if p["arp"]:
            cmd.append("-PR")
        cmd.append(cidr)
        async for ev in run_subprocess(cmd, timeout=300):
            yield ev
