"""discover — map a subnet and list live hosts (nmap ping sweep)."""
from __future__ import annotations

import re
from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, EventType, Param, ParamType, ToolSpec
from ..view import graph, host, host_map, node, stat, stats, table, view


def _map_block(cidr: str, rows: list[list[str]]) -> dict:
    """A subnet map: the whole address range, each live host a lit cell."""
    hosts = [
        host(ip, name=name, kind="gateway" if ip.endswith(".1") else "")
        for ip, name in rows
    ]
    return host_map(cidr, hosts, title="Subnet map")


def _graph_block(cidr: str, rows: list[list[str]]) -> dict:
    """A topology map: the subnet at the center, each live host a spoke node.
    The .1 host is marked as the likely gateway (a common convention, a hint)."""
    nodes = []
    for ip, host in rows:
        last = ip.rsplit(".", 1)[-1] if "." in ip else ip
        kind = "gateway" if ip.endswith(".1") else ""
        nodes.append(node(host or last, ip=ip, kind=kind))
    return graph(node(cidr), nodes, title="Topology")

# "Nmap scan report for host.name (192.168.1.5)" or "... for 192.168.1.5"
_REPORT_RE = re.compile(r"Nmap scan report for (?:(\S+) \(([\d.]+)\)|([\d.]+))")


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
        rows: list[list[str]] = []
        async for ev in run_subprocess(cmd, timeout=300):
            yield ev
            if ev.type is EventType.LINE:
                m = _REPORT_RE.search(ev.text)
                if m:
                    if m.group(2):          # host (ip)
                        rows.append([m.group(2), m.group(1)])
                    else:                   # bare ip
                        rows.append([m.group(3), ""])
        if rows:
            yield Event.result(
                {"hosts": rows,
                 "view": view(
                     stats(stat("Hosts up", len(rows))),
                     _map_block(cidr, rows),
                     _graph_block(cidr, rows),
                     table(["IP", "Hostname"], rows, title="Live hosts", ip_col=0),
                 )},
                text=f"{len(rows)} host(s) up")
