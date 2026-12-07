"""capture — capture traffic to a PCAP file with tcpdump.

Needs root (or CAP_NET_RAW). Writes a .pcap under ./captures/ by default and
streams tcpdump's packet summaries live to the console.
"""
from __future__ import annotations

import datetime
import pathlib
from typing import AsyncIterator

from ..base import NetTool, run_subprocess
from ..models import Category, Danger, Event, Param, ParamType, ToolSpec

CAPTURE_DIR = pathlib.Path("captures")


class Capture(NetTool):
    spec = ToolSpec(
        id="capture",
        name="Packet Capture",
        category=Category.CAPTURE,
        danger=Danger.OFFENSIVE,
        summary="Capture live traffic to a PCAP file (tcpdump) with a BPF filter.",
        doc="""
        Captures live traffic on an interface to a .pcap file (under captures/ by
        default) using tcpdump, narrowed by a BPF filter such as `tcp port 80` or
        `host 192.168.1.10`. Stops after N packets, or runs until you cancel the job.
        Open the resulting file in Wireshark. Needs root. Most useful while `mitm` is
        redirecting a target's traffic through this host.
        """,
        requires=["tcpdump"],
        needs_root=True,
        params=[
            Param("interface", required=True, help="Interface to capture on.",
                  placeholder="en0 / eth0"),
            Param("filter", default="", help="BPF filter expression (optional).",
                  placeholder="tcp port 80 or host 192.168.1.10"),
            Param("count", ParamType.INT, default=200,
                  help="Stop after N packets (0 = until cancelled)."),
            Param("outfile", default="",
                  help="Output .pcap path (default: captures/<timestamp>.pcap)."),
        ],
    )

    async def run(self, **params) -> AsyncIterator[Event]:
        p = self._coerce(params)
        iface = p["interface"]
        if not iface:
            yield Event.error("interface is required")
            return

        out = p["outfile"]
        if not out:
            CAPTURE_DIR.mkdir(exist_ok=True)
            stamp = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
            out = str(CAPTURE_DIR / f"capture-{stamp}.pcap")

        cmd = ["tcpdump", "-i", iface, "-n", "-l", "-w", out, "-U"]
        if p["count"] and p["count"] > 0:
            cmd += ["-c", str(p["count"])]
        # Also print summaries to stdout so the console shows activity.
        cmd += ["-vv"]
        if p["filter"]:
            cmd.append(p["filter"])

        yield Event.line(f"; writing to {out}")
        async for ev in run_subprocess(cmd, timeout=None):
            yield ev
        yield Event.result({"pcap": out}, text=f"saved {out}")
